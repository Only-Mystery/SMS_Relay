package com.smsrelay.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.smsrelay.app.AppContainerHolder
import com.smsrelay.app.data.DefaultRelayRepository
import com.smsrelay.app.service.RelayForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != ACTION_QUICKBOOT_POWERON) {
            return
        }

        val pendingResult = goAsync()
        val appContext = context.applicationContext

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(BOOT_TIMEOUT_MS) {
                    val repo = AppContainerHolder.instance?.repository
                    (repo as? DefaultRelayRepository)?.ensureLoaded()
                    val shouldStart = repo?.settings?.value?.masterEnabled ?: true
                    if (shouldStart) {
                        RelayForegroundService.start(appContext)
                    }
                }
            } catch (_: Exception) {
                // Gracefully ignore background launch restrictions on OEM devices.
            } finally {
                try {
                    pendingResult.finish()
                } catch (_: Exception) {
                    // Already finished.
                }
            }
        }
    }

    companion object {
        const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
        private const val BOOT_TIMEOUT_MS = 8_500L
    }
}
