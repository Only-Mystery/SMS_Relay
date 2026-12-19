package com.smsrelay.app.receiver

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.PowerManager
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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

class SmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        val messages = try {
            Telephony.Sms.Intents.getMessagesFromIntent(intent)
        } catch (t: Throwable) {
            Log.e(TAG, "SmsReceiver failed to parse PDUs: ${t.message}", t)
            null
        }
        if (messages.isNullOrEmpty()) {
            Log.i(TAG, "SmsReceiver received SMS_RECEIVED with 0 PDUs")
            return
        }

        // Concatenate multi-part SMS grouped by originating address while preserving arrival order.
        val groupedBodies = LinkedHashMap<String, StringBuilder>()
        val groupedTimestamps = HashMap<String, Long>()

        for (sms in messages) {
            val sender = sms?.displayOriginatingAddress?.takeIf { it.isNotBlank() }
                ?: sms?.originatingAddress?.takeIf { it.isNotBlank() }
                ?: "未知号码"
            val bodyPart = sms?.displayMessageBody ?: sms?.messageBody ?: ""
            val builder = groupedBodies.getOrPut(sender) { StringBuilder() }
            builder.append(bodyPart)
            val ts = sms?.timestampMillis ?: 0L
            if (ts > 0L) {
                val existing = groupedTimestamps[sender]
                if (existing == null || ts < existing) {
                    groupedTimestamps[sender] = ts
                }
            }
        }

        if (groupedBodies.isEmpty()) return

        val simResolution = resolveSimSlotAndLabel(context, intent)
        val container = AppContainerHolder.instance
        if (container == null) {
            Log.e(TAG, "SmsReceiver: AppContainerHolder.instance is null; dropping ${groupedBodies.size} SMS")
            return
        }

        Log.i(
            TAG,
            "SmsReceiver received ${messages.size} PDU(s) -> ${groupedBodies.size} SMS, sim=${simResolution.label.ifBlank { "unknown" }}"
        )

        val wakeLock = acquireWakeLock(context.applicationContext)
        val now = System.currentTimeMillis()
        val events = groupedBodies.map { (sender, contentBuilder) ->
            val content = contentBuilder.toString()
            Log.i(
                TAG,
                "SmsReceiver dispatch senderLen=${sender.length} bodyLen=${content.length} slot=${simResolution.slotIndex}"
            )
            RelayEvent(
                id = UUID.randomUUID().toString(),
                type = EventType.SMS,
                title = "短信 · $sender",
                content = content,
                sender = sender,
                simSlot = simResolution.slotIndex,
                simLabel = simResolution.label,
                timestamp = groupedTimestamps[sender] ?: now,
                deviceAlias = ""
            )
        }

        // Dispatch on appScope so HTTP forwarding is NOT cancelled when goAsync() finishes.
        val dispatchJob = container.appScope.launch {
            try {
                for (event in events) {
                    container.eventPipeline.submitEvent(event)
                }
            } catch (t: Throwable) {
                Log.e(TAG, "SmsReceiver dispatch error: ${t.message}", t)
            } finally {
                releaseWakeLock(wakeLock)
            }
        }

        val pendingResult = goAsync()
        waiterScope.launch {
            try {
                withTimeoutOrNull(GO_ASYNC_WAIT_MS) {
                    dispatchJob.join()
                }
            } finally {
                try {
                    pendingResult.finish()
                } catch (_: Exception) {
                    // Already finished.
                }
            }
        }
    }

    private fun acquireWakeLock(appContext: Context): PowerManager.WakeLock? {
        return try {
            val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return null
            pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
                setReferenceCounted(false)
                acquire(WAKE_LOCK_TIMEOUT_MS)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "SmsReceiver failed to acquire wakelock: ${t.message}")
            null
        }
    }

    private fun releaseWakeLock(wakeLock: PowerManager.WakeLock?) {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock.release()
            }
        } catch (_: Throwable) {
            // Already released.
        }
    }

    private data class SimResolution(
        val slotIndex: Int,
        val label: String
    )

    private fun resolveSimSlotAndLabel(context: Context, intent: Intent): SimResolution {
        val extras = intent.extras
        var subId = -1
        var rawSlot = -1

        if (extras != null) {
            subId = readIntExtra(extras, "subscription")
                .takeIf { it >= 0 }
                ?: readIntExtra(extras, "android.telephony.extra.SUBSCRIPTION_INDEX")
                    .takeIf { it >= 0 }
                ?: -1

            rawSlot = readIntExtra(extras, "slot")
                .takeIf { it >= 0 }
                ?: readIntExtra(extras, "simId")
                    .takeIf { it >= 0 }
                ?: readIntExtra(extras, "simSlot")
                    .takeIf { it >= 0 }
                ?: -1
        }

        val hasPhoneState = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED

        if (hasPhoneState) {
            try {
                val subManager = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE)
                    as? SubscriptionManager
                val activeList = subManager?.activeSubscriptionInfoList.orEmpty()

                val matchedInfo = when {
                    subId >= 0 -> activeList.firstOrNull { it.subscriptionId == subId }
                    rawSlot >= 0 -> activeList.firstOrNull { it.simSlotIndex == rawSlot }
                    else -> null
                }

                if (matchedInfo != null) {
                    val slot = matchedInfo.simSlotIndex
                    val carrier = matchedInfo.carrierName?.toString()?.trim().orEmpty()
                        .ifBlank { matchedInfo.displayName?.toString()?.trim().orEmpty() }
                    val label = if (carrier.isNotBlank()) {
                        "SIM ${slot + 1} · $carrier"
                    } else {
                        "SIM ${slot + 1}"
                    }
                    return SimResolution(slotIndex = slot, label = label)
                }
            } catch (_: SecurityException) {
                // Fall back to raw slot extra below.
            } catch (_: Exception) {
                // Fall back to raw slot extra below.
            }
        }

        return if (rawSlot in 0..1) {
            SimResolution(slotIndex = rawSlot, label = "SIM ${rawSlot + 1}")
        } else {
            SimResolution(slotIndex = ForwardRule.SIM_SLOT_ALL, label = "")
        }
    }

    @Suppress("DEPRECATION")
    private fun readIntExtra(bundle: android.os.Bundle, key: String): Int {
        if (!bundle.containsKey(key)) return -1
        return try {
            when (val value = bundle.get(key)) {
                is Int -> value
                is Long -> value.toInt()
                is String -> value.toIntOrNull() ?: -1
                else -> -1
            }
        } catch (_: Exception) {
            -1
        }
    }

    companion object {
        private const val TAG = "SmsRelay"
        private const val WAKE_LOCK_TAG = "SmsRelay:SmsWakeLock"
        private const val WAKE_LOCK_TIMEOUT_MS = 30_000L
        private const val GO_ASYNC_WAIT_MS = 7_000L
        private val waiterScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
