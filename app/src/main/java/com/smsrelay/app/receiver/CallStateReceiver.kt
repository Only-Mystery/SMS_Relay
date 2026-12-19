package com.smsrelay.app.receiver

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.smsrelay.app.AppContainerHolder
import com.smsrelay.app.model.EventType
import com.smsrelay.app.model.RelayEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

class CallStateReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return

        val stateStr = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
        val incomingNumber = readIncomingNumberSafely(context, intent)
        val now = System.currentTimeMillis()

        val transitionEvent = synchronized(stateLock) {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val prevState = prefs.getString(KEY_LAST_STATE, TelephonyManager.EXTRA_STATE_IDLE)
                ?: TelephonyManager.EXTRA_STATE_IDLE
            val savedNumber = prefs.getString(KEY_LAST_NUMBER, "").orEmpty()
            val lastEventTime = prefs.getLong(KEY_LAST_EVENT_TIME, 0L)

            val effectiveNumber = incomingNumber.ifBlank { savedNumber }.ifBlank { "未知号码" }

            when (stateStr) {
                TelephonyManager.EXTRA_STATE_RINGING -> {
                    // Android often emits duplicate RINGING broadcasts (first without number, second with number).
                    if (incomingNumber.isNotBlank()) {
                        prefs.edit()
                            .putString(KEY_LAST_STATE, stateStr)
                            .putString(KEY_LAST_NUMBER, incomingNumber)
                            .putLong(KEY_LAST_EVENT_TIME, now)
                            .apply()
                    } else if (prevState != TelephonyManager.EXTRA_STATE_RINGING) {
                        prefs.edit()
                            .putString(KEY_LAST_STATE, stateStr)
                            .putString(KEY_LAST_NUMBER, "")
                            .putLong(KEY_LAST_EVENT_TIME, now)
                            .apply()
                    }
                    null
                }

                TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                    prefs.edit()
                        .putString(KEY_LAST_STATE, stateStr)
                        .putString(KEY_LAST_NUMBER, if (prevState == TelephonyManager.EXTRA_STATE_RINGING) effectiveNumber else "")
                        .putLong(KEY_LAST_EVENT_TIME, now)
                        .apply()

                    if (prevState == TelephonyManager.EXTRA_STATE_RINGING &&
                        now - lastEventTime > DUPLICATE_DEBOUNCE_MS
                    ) {
                        CallTransition(type = EventType.CALL_INCOMING, number = effectiveNumber, timestamp = now)
                    } else if (prevState == TelephonyManager.EXTRA_STATE_RINGING &&
                        savedNumber.isBlank() && incomingNumber.isNotBlank()
                    ) {
                        CallTransition(type = EventType.CALL_INCOMING, number = effectiveNumber, timestamp = now)
                    } else if (prevState == TelephonyManager.EXTRA_STATE_RINGING) {
                        // Normal quick pick-up right after RINGING should still be reported.
                        CallTransition(type = EventType.CALL_INCOMING, number = effectiveNumber, timestamp = now)
                    } else {
                        null
                    }
                }

                TelephonyManager.EXTRA_STATE_IDLE -> {
                    val missed = prevState == TelephonyManager.EXTRA_STATE_RINGING
                    prefs.edit()
                        .putString(KEY_LAST_STATE, TelephonyManager.EXTRA_STATE_IDLE)
                        .putString(KEY_LAST_NUMBER, "")
                        .putLong(KEY_LAST_EVENT_TIME, now)
                        .apply()

                    if (missed) {
                        CallTransition(type = EventType.CALL_MISSED, number = effectiveNumber, timestamp = now)
                    } else {
                        null
                    }
                }

                else -> null
            }
        } ?: return

        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(RECEIVER_TIMEOUT_MS) {
                    val container = AppContainerHolder.instance ?: return@withTimeoutOrNull
                    val deviceAlias = container.repository.settings.value.deviceAlias
                    val title = when (transitionEvent.type) {
                        EventType.CALL_MISSED -> "未接来电 · ${transitionEvent.number}"
                        EventType.CALL_INCOMING -> "已接来电 · ${transitionEvent.number}"
                        else -> "来电 · ${transitionEvent.number}"
                    }
                    val content = when (transitionEvent.type) {
                        EventType.CALL_MISSED -> "收到来自 ${transitionEvent.number} 的未接来电。"
                        EventType.CALL_INCOMING -> "已接听来自 ${transitionEvent.number} 的来电。"
                        else -> "来自 ${transitionEvent.number} 的来电。"
                    }
                    val event = RelayEvent(
                        id = UUID.randomUUID().toString(),
                        type = transitionEvent.type,
                        title = title,
                        content = content,
                        sender = transitionEvent.number,
                        timestamp = transitionEvent.timestamp,
                        deviceAlias = deviceAlias
                    )
                    container.eventPipeline.submitEvent(event)
                }
            } catch (_: Exception) {
                // Prevent receiver crash.
            } finally {
                try {
                    pendingResult.finish()
                } catch (_: Exception) {
                    // Already finished.
                }
            }
        }
    }

    private fun readIncomingNumberSafely(context: Context, intent: Intent): String {
        val hasPhoneState = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPhoneState) return ""
        return try {
            @Suppress("DEPRECATION")
            intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)?.trim().orEmpty()
        } catch (_: SecurityException) {
            ""
        } catch (_: Exception) {
            ""
        }
    }

    private data class CallTransition(
        val type: EventType,
        val number: String,
        val timestamp: Long
    )

    companion object {
        private const val PREFS_NAME = "call_state_tracker"
        private const val KEY_LAST_STATE = "last_state"
        private const val KEY_LAST_NUMBER = "last_number"
        private const val KEY_LAST_EVENT_TIME = "last_event_time"
        private const val DUPLICATE_DEBOUNCE_MS = 500L
        private const val RECEIVER_TIMEOUT_MS = 8_500L
        private val stateLock = Any()
    }
}
