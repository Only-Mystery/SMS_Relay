package com.smsrelay.app

import android.content.Context
import com.smsrelay.app.contracts.DeviceHealthProvider
import com.smsrelay.app.contracts.EventPipelineContract
import com.smsrelay.app.contracts.PushDispatcher
import com.smsrelay.app.contracts.RelayRepository
import com.smsrelay.app.contracts.RuleEngine
import com.smsrelay.app.data.DefaultRelayRepository
import com.smsrelay.app.domain.DefaultRuleEngine
import com.smsrelay.app.domain.OtpExtractor
import com.smsrelay.app.domain.TemplateRenderer
import com.smsrelay.app.push.DefaultPushDispatcher
import com.smsrelay.app.service.DefaultDeviceHealthProvider
import com.smsrelay.app.service.EventPipeline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Dependency container shared across Application, Services, Receivers, Workers, and UI.
 */
interface AppContainer {
    val appScope: CoroutineScope
    val repository: RelayRepository
    val pushDispatcher: PushDispatcher
    val ruleEngine: RuleEngine
    val deviceHealthProvider: DeviceHealthProvider
    val eventPipeline: EventPipelineContract
}

class DefaultAppContainer(context: Context) : AppContainer {
    private val appContext = context.applicationContext

    override val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val relayRepository: DefaultRelayRepository by lazy {
        DefaultRelayRepository(appContext)
    }

    override val repository: RelayRepository
        get() = relayRepository

    override val pushDispatcher: PushDispatcher by lazy {
        DefaultPushDispatcher()
    }

    override val ruleEngine: RuleEngine by lazy {
        DefaultRuleEngine()
    }

    override val deviceHealthProvider: DeviceHealthProvider by lazy {
        DefaultDeviceHealthProvider(appContext)
    }

    override val eventPipeline: EventPipelineContract by lazy {
        EventPipeline(
            context = appContext,
            repository = repository,
            ruleEngine = ruleEngine,
            pushDispatcher = pushDispatcher,
            otpExtractor = { event -> OtpExtractor.extract(event.content) },
            templateRenderer = { event, settings ->
                TemplateRenderer.buildTitle(event, settings.deviceAlias) to
                    TemplateRenderer.render(event, settings)
            }
        )
    }
}

object AppContainerHolder {
    @Volatile
    var instance: AppContainer? = null

    fun requireContainer(): AppContainer =
        checkNotNull(instance) { "AppContainer has not been initialized yet." }
}
