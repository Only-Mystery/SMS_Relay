package com.smsrelay.app.service

import com.smsrelay.app.contracts.ImportSummary
import com.smsrelay.app.contracts.MatchResult
import com.smsrelay.app.contracts.PushDispatcher
import com.smsrelay.app.contracts.PushResult
import com.smsrelay.app.contracts.RelayRepository
import com.smsrelay.app.contracts.RelayStats
import com.smsrelay.app.contracts.RuleEngine
import com.smsrelay.app.model.AppSettings
import com.smsrelay.app.model.ChannelConfig
import com.smsrelay.app.model.ChannelDeliveryResult
import com.smsrelay.app.model.ChannelPayload
import com.smsrelay.app.model.ChannelType
import com.smsrelay.app.model.DeliveryStatus
import com.smsrelay.app.model.EventType
import com.smsrelay.app.model.ForwardLog
import com.smsrelay.app.model.ForwardRule
import com.smsrelay.app.model.RelayEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EventPipelineTest {

    private class FakeRepository(
        initialChannels: List<ChannelConfig> = emptyList(),
        initialSettings: AppSettings = AppSettings()
    ) : RelayRepository {
        private val _channels = MutableStateFlow(initialChannels)
        override val channels: StateFlow<List<ChannelConfig>> = _channels.asStateFlow()

        private val _rules = MutableStateFlow<List<ForwardRule>>(emptyList())
        override val rules: StateFlow<List<ForwardRule>> = _rules.asStateFlow()

        private val _logs = MutableStateFlow<List<ForwardLog>>(emptyList())
        override val logs: StateFlow<List<ForwardLog>> = _logs.asStateFlow()

        private val _settings = MutableStateFlow(initialSettings)
        override val settings: StateFlow<AppSettings> = _settings.asStateFlow()

        private val _stats = MutableStateFlow(RelayStats())
        override val stats: StateFlow<RelayStats> = _stats.asStateFlow()

        override suspend fun upsertChannel(channel: ChannelConfig) {
            _channels.value = _channels.value.filterNot { it.id == channel.id } + channel
        }

        override suspend fun deleteChannel(channelId: String) {
            _channels.value = _channels.value.filterNot { it.id == channelId }
        }

        override suspend fun setChannelEnabled(channelId: String, enabled: Boolean) {
            _channels.value = _channels.value.map { if (it.id == channelId) it.copy(enabled = enabled) else it }
        }

        override suspend fun updateChannelTestResult(
            channelId: String,
            success: Boolean,
            latencyMs: Long,
            message: String?,
            testedAt: Long
        ) = Unit

        override suspend fun upsertRule(rule: ForwardRule) = Unit
        override suspend fun deleteRule(ruleId: String) = Unit
        override suspend fun setRuleEnabled(ruleId: String, enabled: Boolean) = Unit

        override suspend fun updateSettings(settings: AppSettings) {
            _settings.value = settings
        }

        override suspend fun recordLog(log: ForwardLog) {
            _logs.value = listOf(log) + _logs.value.filterNot { it.id == log.id }
        }

        override suspend fun updateDeliveryResult(logId: String, result: ChannelDeliveryResult) {
            _logs.value = _logs.value.map { log ->
                if (log.id != logId) return@map log
                val deliveries = log.deliveries.filterNot { it.channelId == result.channelId } + result
                val status = when {
                    deliveries.isEmpty() -> DeliveryStatus.PENDING
                    deliveries.all { it.status == DeliveryStatus.SUCCESS } -> DeliveryStatus.SUCCESS
                    else -> DeliveryStatus.FAILED
                }
                log.copy(deliveries = deliveries, overallStatus = status)
            }
        }

        override suspend fun getLogById(logId: String): ForwardLog? =
            _logs.value.firstOrNull { it.id == logId }

        override suspend fun clearLogs() {
            _logs.value = emptyList()
        }

        override suspend fun exportConfigJson(redactSecrets: Boolean): String = "{}"
        override suspend fun importConfigJson(json: String): Result<ImportSummary> =
            Result.success(ImportSummary(0, 0, false))
    }

    private class GlobalFallbackRuleEngine : RuleEngine {
        override fun evaluate(
            event: RelayEvent,
            rules: List<ForwardRule>,
            channels: List<ChannelConfig>,
            settings: AppSettings
        ): MatchResult {
            val enabled = channels.filter { it.enabled }
            return MatchResult(
                matchedRules = emptyList(),
                targetChannels = if (settings.globalForwardEnabled) enabled else emptyList(),
                usedGlobalFallback = settings.globalForwardEnabled && enabled.isNotEmpty()
            )
        }

        override fun matchesRule(event: RelayEvent, rule: ForwardRule): Boolean = true
    }

    private class CountingPushDispatcher : PushDispatcher {
        val sentEvents = mutableListOf<RelayEvent>()

        override suspend fun send(
            channel: ChannelConfig,
            event: RelayEvent,
            formattedTitle: String,
            formattedContent: String
        ): PushResult {
            sentEvents.add(event)
            return PushResult(success = true, httpCode = 200, latencyMs = 42L)
        }

        override suspend fun test(channel: ChannelConfig, deviceAlias: String): PushResult =
            PushResult(success = true, httpCode = 200, latencyMs = 10L)
    }

    private fun testChannel(id: String = "ch-1", enabled: Boolean = true) = ChannelConfig(
        id = id,
        name = "测试通道",
        type = ChannelType.GENERIC_WEBHOOK,
        enabled = enabled,
        payload = ChannelPayload.GenericWebhook(url = "https://example.com/hook")
    )

    @Test
    fun crossLayerSmsDeduplicationDispatchesOnce() = runTest {
        var now = 1_700_000_000_000L
        val repo = FakeRepository(
            initialChannels = listOf(testChannel()),
            initialSettings = AppSettings(dedupeWindowSeconds = 5)
        )
        val dispatcher = CountingPushDispatcher()
        val pipeline = EventPipeline(
            context = null,
            repository = repo,
            ruleEngine = GlobalFallbackRuleEngine(),
            pushDispatcher = dispatcher,
            enqueueRetry = { _, _, _ -> },
            clock = { now },
            logger = {}
        )

        val broadcastEvent = RelayEvent(
            id = "e1",
            type = EventType.SMS,
            title = "短信 · 95555",
            content = "【招商银行】您的验证码是 123456，5分钟内有效。",
            sender = "95555"
        )
        val observerEvent = RelayEvent(
            id = "e2",
            type = EventType.SMS,
            title = "短信 · 95555",
            content = "【招商银行】您的验证码是  123456，5分钟内有效。",
            sender = "95555"
        )
        val notificationEvent = RelayEvent(
            id = "e3",
            type = EventType.SMS,
            title = "短信 · 招商银行",
            content = "【招商银行】您的验证码是 123456，5分钟内有效。",
            sender = "招商银行"
        )

        pipeline.submitEvent(broadcastEvent)
        now += 2_000L
        pipeline.submitEvent(observerEvent)
        now += 8_000L // 10s elapsed — still inside 15s SMS cross-layer window
        pipeline.submitEvent(notificationEvent)

        assertEquals(1, dispatcher.sentEvents.size)
        assertEquals(1, repo.logs.value.size)
        assertEquals(DeliveryStatus.SUCCESS, repo.logs.value.first().overallStatus)

        // After 15s cross-layer window expires, a new identical SMS dispatches again.
        now += 10_000L // 20s since first event
        pipeline.submitEvent(broadcastEvent.copy(id = "e4"))
        assertEquals(2, dispatcher.sentEvents.size)
    }

    @Test
    fun differentSmsBodiesFromSameSenderBothDispatch() = runTest {
        var now = 1_700_000_000_000L
        val repo = FakeRepository(initialChannels = listOf(testChannel()))
        val dispatcher = CountingPushDispatcher()
        val pipeline = EventPipeline(
            context = null,
            repository = repo,
            ruleEngine = GlobalFallbackRuleEngine(),
            pushDispatcher = dispatcher,
            enqueueRetry = { _, _, _ -> },
            clock = { now },
            logger = {}
        )

        pipeline.submitEvent(
            RelayEvent(
                id = "e1",
                type = EventType.SMS,
                title = "短信 · 95555",
                content = "【招商银行】您的验证码是 111222，请勿泄露。",
                sender = "95555"
            )
        )
        now += 1_000L
        pipeline.submitEvent(
            RelayEvent(
                id = "e2",
                type = EventType.SMS,
                title = "短信 · 95555",
                content = "【招商银行】您的验证码是 333444，请勿泄露。",
                sender = "95555"
            )
        )

        assertEquals(2, dispatcher.sentEvents.size)
        assertEquals(2, repo.logs.value.size)
    }

    @Test
    fun realSmsWithZeroEnabledChannelsRecordsFailedLog() = runTest {
        val repo = FakeRepository(
            initialChannels = listOf(testChannel(enabled = false)),
            initialSettings = AppSettings(masterEnabled = true, captureSms = true)
        )
        val dispatcher = CountingPushDispatcher()
        val pipeline = EventPipeline(
            context = null,
            repository = repo,
            ruleEngine = GlobalFallbackRuleEngine(),
            pushDispatcher = dispatcher,
            enqueueRetry = { _, _, _ -> },
            logger = {}
        )

        pipeline.submitEvent(
            RelayEvent(
                id = "e1",
                type = EventType.SMS,
                title = "短信 · 10086",
                content = "尊敬的客户，您的验证码为 654321。",
                sender = "10086"
            )
        )

        assertTrue(dispatcher.sentEvents.isEmpty())
        assertEquals(1, repo.logs.value.size)
        val log = repo.logs.value.first()
        assertEquals(DeliveryStatus.FAILED, log.overallStatus)
        assertTrue(log.matchedRuleNames.contains("未配置启用通道"))
        assertTrue(log.deliveries.isEmpty())
    }

    @Test
    fun customSimAliasAppliedToEventLogAndDispatchedEvent() = runTest {
        val repo = FakeRepository(
            initialChannels = listOf(testChannel()),
            initialSettings = AppSettings(
                masterEnabled = true,
                captureSms = true,
                sim2Alias = "工作副卡"
            )
        )
        val dispatcher = CountingPushDispatcher()
        val pipeline = EventPipeline(
            context = null,
            repository = repo,
            ruleEngine = GlobalFallbackRuleEngine(),
            pushDispatcher = dispatcher,
            enqueueRetry = { _, _, _ -> },
            logger = {}
        )

        pipeline.submitEvent(
            RelayEvent(
                id = "e-sim2",
                type = EventType.SMS,
                title = "短信 · 95555",
                content = "您的验证码是 112233",
                sender = "95555",
                simSlot = ForwardRule.SIM_SLOT_2,
                simLabel = "SIM 2 · 中国联通"
            )
        )

        assertEquals(1, dispatcher.sentEvents.size)
        assertEquals("工作副卡", dispatcher.sentEvents.first().simLabel)
        assertEquals("工作副卡", repo.logs.value.first().event.simLabel)
    }
}
