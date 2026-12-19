package com.smsrelay.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.smsrelay.app.service.RelayForegroundService
import com.smsrelay.app.service.WakeLockGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class ScreenOffWakeupReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val wakeLock = WakeLockGuard.acquireTimedWakeLock(
            context = appContext,
            tag = WAKE_LOCK_TAG,
            timeoutMs = WAKE_LOCK_TIMEOUT_MS
        )

        val pendingResult = goAsync()
        pulseScope.launch {
            try {
                withTimeoutOrNull(PULSE_TIMEOUT_MS) {
                    RelayForegroundService.onWakeupPulseAndAwait(appContext)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "ScreenOffWakeupReceiver pulse error: ${t.message}")
            } finally {
                WakeLockGuard.releaseQuietly(wakeLock)
                try {
                    pendingResult.finish()
                } catch (_: Exception) {
                    // Already finished.
                }
            }
        }
    }

    companion object {
        private const val TAG = "SmsRelay"
        private const val WAKE_LOCK_TAG = "SmsRelay:AlarmWakeLock"
        private const val WAKE_LOCK_TIMEOUT_MS = 12_000L
        private const val PULSE_TIMEOUT_MS = 10_000L
        private val pulseScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
