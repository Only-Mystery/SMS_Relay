package com.smsrelay.app.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.smsrelay.app.AppContainerHolder
import com.smsrelay.app.model.EventType
import com.smsrelay.app.model.ForwardRule
import com.smsrelay.app.model.RelayEvent
import kotlinx.coroutines.launch
import java.util.UUID

class SmsNotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i(TAG, "SmsNotificationListenerService connected")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        try {
            if (sbn == null) return
            val pkg = sbn.packageName ?: return
            if (pkg !in SMS_PACKAGE_ALLOWLIST) return
            if (sbn.isOngoing) return

            val notification = sbn.notification ?: return
            if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

            val extras = notification.extras ?: return
            val sender = extras.getCharSequence(Notification.EXTRA_TITLE)
                ?.toString()?.trim().orEmpty()
                .ifBlank { "未知号码" }

            val body = extractBody(extras)
            if (body.isBlank() || isHiddenPlaceholder(body)) {
                Log.i(TAG, "SmsNotificationListener ignored placeholder/blank notification from $pkg")
                return
            }

            val container = AppContainerHolder.instance
            if (container == null) {
                Log.e(TAG, "SmsNotificationListener: AppContainerHolder.instance is null; dropping notification")
                return
            }

            Log.i(
                TAG,
                "SmsNotificationListener captured SMS pkg=$pkg senderLen=${sender.length} bodyLen=${body.length}"
            )

            val event = RelayEvent(
                id = UUID.randomUUID().toString(),
                type = EventType.SMS,
                title = "短信 · $sender",
                content = body,
                sender = sender,
                simSlot = ForwardRule.SIM_SLOT_ALL,
                simLabel = "",
                timestamp = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis(),
                deviceAlias = ""
            )

            val wakeLock = WakeLockGuard.acquireTimedWakeLock(
                context = applicationContext,
                tag = NOTIF_WAKE_LOCK_TAG,
                timeoutMs = NOTIF_WAKE_LOCK_TIMEOUT_MS
            )
            container.appScope.launch {
                try {
                    container.eventPipeline.submitEvent(event)
                } catch (t: Throwable) {
                    Log.e(TAG, "SmsNotificationListener dispatch error: ${t.message}", t)
                } finally {
                    WakeLockGuard.releaseQuietly(wakeLock)
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "SmsNotificationListener onNotificationPosted error: ${t.message}", t)
        }
    }

    private fun extractBody(extras: android.os.Bundle): String {
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        if (bigText.isNotBlank()) return bigText

        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (text.isNotBlank()) return text

        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        if (!lines.isNullOrEmpty()) {
            val joined = lines.mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
                .joinToString("\n")
            if (joined.isNotBlank()) return joined
        }
        return ""
    }

    private fun isHiddenPlaceholder(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.lowercase() in HIDDEN_PLACEHOLDERS) return true
        return HIDDEN_PLACEHOLDER_REGEX.matches(trimmed)
    }

    companion object {
        private const val TAG = "SmsRelay"
        private const val NOTIF_WAKE_LOCK_TAG = "SmsRelay:NotifWakeLock"
        private const val NOTIF_WAKE_LOCK_TIMEOUT_MS = 35_000L

        private val SMS_PACKAGE_ALLOWLIST = setOf(
            "com.android.mms",
            "com.huawei.mms",
            "com.hihonor.mms",
            "com.google.android.apps.messaging",
            "com.android.messaging",
            "com.samsung.android.messaging",
            "com.miui.mms",
            "com.oplus.mms",
            "com.oneplus.mms",
            "com.vivo.mms",
            "com.meizu.mms",
            "com.sonyericsson.conversations"
        )

        private val HIDDEN_PLACEHOLDERS = setOf(
            "新信息",
            "收到一条新信息",
            "1条新信息",
            "new message"
        )

        private val HIDDEN_PLACEHOLDER_REGEX = Regex("^\\d+\\s*条新信息$")
    }
}
