package com.smsrelay.app.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import android.telephony.SubscriptionManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.smsrelay.app.AppContainerHolder
import com.smsrelay.app.model.EventType
import com.smsrelay.app.model.ForwardRule
import com.smsrelay.app.model.RelayEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

class SmsContentObserver(
    context: Context
) : ContentObserver(Handler(Looper.getMainLooper())) {

    private val appContext = context.applicationContext
    private val scanMutex = Mutex()
    private var observerScope: CoroutineScope? = null
    private var debounceJob: Job? = null
    private var registered = false

    @Volatile
    private var baselineInitialized = false

    @Volatile
    private var lastSeenSmsId = 0L

    @Volatile
    private var startedAtMs = 0L

    fun register() {
        if (registered) return
        startedAtMs = System.currentTimeMillis()
        observerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        initializeBaselineIfPermitted()
        try {
            appContext.contentResolver.registerContentObserver(
                Telephony.Sms.CONTENT_URI,
                true,
                this
            )
            registered = true
            Log.i(
                TAG,
                "SmsContentObserver registered (baselineInitialized=$baselineInitialized, lastSeenSmsId=$lastSeenSmsId)"
            )
        } catch (t: Throwable) {
            Log.e(TAG, "SmsContentObserver failed to register: ${t.message}", t)
            registered = false
        }
    }

    fun unregister() {
        if (!registered) {
            debounceJob?.cancel()
            observerScope?.cancel()
            observerScope = null
            return
        }
        try {
            appContext.contentResolver.unregisterContentObserver(this)
        } catch (_: Throwable) {
            // Already unregistered.
        } finally {
            registered = false
            debounceJob?.cancel()
            debounceJob = null
            observerScope?.cancel()
            observerScope = null
            Log.i(TAG, "SmsContentObserver unregistered")
        }
    }

    override fun onChange(selfChange: Boolean) {
        onChange(selfChange, null)
    }

    override fun onChange(selfChange: Boolean, uri: Uri?) {
        val scope = observerScope ?: return
        val wakeLock = WakeLockGuard.acquireTimedWakeLock(
            context = appContext,
            tag = OBSERVER_WAKE_LOCK_TAG,
            timeoutMs = OBSERVER_WAKE_LOCK_TIMEOUT_MS
        )
        debounceJob?.cancel()
        debounceJob = scope.launch {
            try {
                delay(ON_CHANGE_DEBOUNCE_MS)
                scanNewMessages()
            } finally {
                WakeLockGuard.releaseQuietly(wakeLock)
            }
        }
    }

    suspend fun scanNewMessages() {
        scanMutex.withLock {
            if (!hasReadSmsPermission()) return

            // If READ_SMS was not granted yet at register() time, snapshot baseline now
            // so historical SMS messages are never replayed.
            if (!baselineInitialized) {
                initializeBaselineIfPermitted()
                if (baselineInitialized) {
                    Log.i(
                        TAG,
                        "SmsContentObserver deferred baseline initialized (lastSeenSmsId=$lastSeenSmsId)"
                    )
                }
                return
            }

            val container = AppContainerHolder.instance ?: return
            val captured = mutableListOf<RelayEvent>()

            try {
                appContext.contentResolver.query(
                    Telephony.Sms.CONTENT_URI,
                    null,
                    "${Telephony.Sms.TYPE} = ? AND ${Telephony.Sms._ID} > ?",
                    arrayOf(Telephony.Sms.MESSAGE_TYPE_INBOX.toString(), lastSeenSmsId.toString()),
                    "${Telephony.Sms._ID} ASC"
                )?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(Telephony.Sms._ID)
                    val addrIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                    val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
                    val dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE)

                    while (cursor.moveToNext()) {
                        val id = if (idIdx >= 0) cursor.getLong(idIdx) else -1L
                        if (id > lastSeenSmsId) {
                            lastSeenSmsId = id
                        }
                        val date = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L
                        if (date != 0L && date < startedAtMs - MAX_CLOCK_SKEW_LOOKBACK_MS) {
                            continue
                        }
                        val sender = if (addrIdx >= 0) {
                            cursor.getString(addrIdx)?.trim().orEmpty()
                        } else {
                            ""
                        }.ifBlank { "未知号码" }
                        val body = if (bodyIdx >= 0) cursor.getString(bodyIdx).orEmpty() else ""
                        if (body.isBlank()) continue

                        val simResolution = resolveSimFromCursor(cursor)
                        Log.i(
                            TAG,
                            "SmsContentObserver captured SMS id=$id senderLen=${sender.length} bodyLen=${body.length} sim=${simResolution.label.ifBlank { "unknown" }}"
                        )

                        captured.add(
                            RelayEvent(
                                id = UUID.randomUUID().toString(),
                                type = EventType.SMS,
                                title = "短信 · $sender",
                                content = body,
                                sender = sender,
                                simSlot = simResolution.slotIndex,
                                simLabel = simResolution.label,
                                timestamp = if (date > 0L) date else System.currentTimeMillis(),
                                deviceAlias = ""
                            )
                        )
                    }
                }
            } catch (se: SecurityException) {
                Log.w(TAG, "SmsContentObserver SecurityException reading SMS: ${se.message}")
            } catch (t: Throwable) {
                Log.e(TAG, "SmsContentObserver query failed: ${t.message}", t)
            }

            if (captured.isNotEmpty()) {
                val dispatchLock = WakeLockGuard.acquireTimedWakeLock(
                    context = appContext,
                    tag = OBSERVER_DISPATCH_LOCK_TAG,
                    timeoutMs = OBSERVER_DISPATCH_LOCK_TIMEOUT_MS
                )
                container.appScope.launch {
                    try {
                        for (event in captured) {
                            try {
                                container.eventPipeline.submitEvent(event)
                            } catch (t: Throwable) {
                                Log.e(TAG, "SmsContentObserver submitEvent failed: ${t.message}", t)
                            }
                        }
                    } finally {
                        WakeLockGuard.releaseQuietly(dispatchLock)
                    }
                }
            }
        }
    }

    private fun initializeBaselineIfPermitted() {
        if (!hasReadSmsPermission()) return
        try {
            var maxId = 0L
            appContext.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                arrayOf(Telephony.Sms._ID),
                "${Telephony.Sms.TYPE} = ?",
                arrayOf(Telephony.Sms.MESSAGE_TYPE_INBOX.toString()),
                "${Telephony.Sms._ID} DESC"
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idIdx = cursor.getColumnIndex(Telephony.Sms._ID)
                    if (idIdx >= 0) {
                        maxId = cursor.getLong(idIdx)
                    }
                }
            }
            lastSeenSmsId = maxId
            baselineInitialized = true
        } catch (se: SecurityException) {
            Log.w(TAG, "SmsContentObserver baseline SecurityException: ${se.message}")
        } catch (t: Throwable) {
            Log.e(TAG, "SmsContentObserver baseline error: ${t.message}", t)
        }
    }

    private fun hasReadSmsPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.READ_SMS
        ) == PackageManager.PERMISSION_GRANTED

    private data class SimResolution(
        val slotIndex: Int,
        val label: String
    )

    private fun resolveSimFromCursor(cursor: Cursor): SimResolution {
        val candidateColumns = arrayOf("sub_id", "sim_id", "slot_id", "phone_id")
        val rawValues = mutableListOf<Pair<String, Int>>()
        for (col in candidateColumns) {
            val idx = cursor.getColumnIndex(col)
            if (idx >= 0 && !cursor.isNull(idx)) {
                val value = try {
                    cursor.getInt(idx)
                } catch (_: Throwable) {
                    cursor.getString(idx)?.toIntOrNull() ?: -1
                }
                if (value >= 0) {
                    rawValues.add(col to value)
                }
            }
        }
        if (rawValues.isEmpty()) {
            return SimResolution(ForwardRule.SIM_SLOT_ALL, "")
        }

        val hasPhoneState = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED

        if (hasPhoneState) {
            try {
                val subManager = appContext.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE)
                    as? SubscriptionManager
                val activeList = subManager?.activeSubscriptionInfoList.orEmpty()

                for ((col, value) in rawValues) {
                    val matched = when (col) {
                        "sub_id" -> activeList.firstOrNull { it.subscriptionId == value }
                        "slot_id", "phone_id" -> activeList.firstOrNull { it.simSlotIndex == value }
                        else -> activeList.firstOrNull { it.subscriptionId == value }
                            ?: activeList.firstOrNull { it.simSlotIndex == value }
                    }
                    if (matched != null) {
                        val slot = matched.simSlotIndex
                        val carrier = matched.carrierName?.toString()?.trim().orEmpty()
                            .ifBlank { matched.displayName?.toString()?.trim().orEmpty() }
                        val label = if (carrier.isNotBlank()) {
                            "SIM ${slot + 1} · $carrier"
                        } else {
                            "SIM ${slot + 1}"
                        }
                        return SimResolution(slot, label)
                    }
                }
            } catch (_: SecurityException) {
                // Fall back to slot heuristic below.
            } catch (_: Throwable) {
                // Fall back to slot heuristic below.
            }
        }

        val slotFallback = rawValues
            .firstOrNull { (col, value) -> col != "sub_id" && value in 0..1 }
            ?.second
        return if (slotFallback != null) {
            SimResolution(slotFallback, "SIM ${slotFallback + 1}")
        } else {
            SimResolution(ForwardRule.SIM_SLOT_ALL, "")
        }
    }

    companion object {
        private const val TAG = "SmsRelay"
        private const val ON_CHANGE_DEBOUNCE_MS = 350L
        private const val OBSERVER_WAKE_LOCK_TAG = "SmsRelay:ObserverWakeLock"
        private const val OBSERVER_WAKE_LOCK_TIMEOUT_MS = 10_000L
        private const val OBSERVER_DISPATCH_LOCK_TAG = "SmsRelay:ObserverDispatchLock"
        private const val OBSERVER_DISPATCH_LOCK_TIMEOUT_MS = 35_000L
        private const val MAX_CLOCK_SKEW_LOOKBACK_MS = 120_000L
    }
}
