package com.smsrelay.app

import android.app.Application
import com.smsrelay.app.service.RelayForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class SmsRelayApplication : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    lateinit var container: DefaultAppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = DefaultAppContainer(this)
        AppContainerHolder.instance = container

        appScope.launch {
            try {
                container.relayRepository.ensureLoaded()
                container.pingBridgeController.start()
                if (container.repository.settings.value.masterEnabled) {
                    RelayForegroundService.start(this@SmsRelayApplication)
                }
            } catch (_: Exception) {
                // Ignore background foreground-service start restrictions on cold start.
            }
        }
    }
}
