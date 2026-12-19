package com.smsrelay.app

import com.smsrelay.app.contracts.DeviceHealthProvider
import com.smsrelay.app.contracts.EventPipelineContract
import com.smsrelay.app.contracts.PushDispatcher
import com.smsrelay.app.contracts.RelayRepository
import com.smsrelay.app.contracts.RuleEngine

/**
 * Dependency container shared across Application, Services, Receivers, Workers, and UI.
 * Concrete implementations will be wired in Wave 2.5.
 */
interface AppContainer {
    val repository: RelayRepository
    val pushDispatcher: PushDispatcher
    val ruleEngine: RuleEngine
    val deviceHealthProvider: DeviceHealthProvider
    val eventPipeline: EventPipelineContract
}

object AppContainerHolder {
    @Volatile
    var instance: AppContainer? = null

    fun requireContainer(): AppContainer =
        checkNotNull(instance) { "AppContainer has not been initialized yet." }
}
