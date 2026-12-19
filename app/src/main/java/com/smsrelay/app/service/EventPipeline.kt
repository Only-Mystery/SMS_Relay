package com.smsrelay.app.service

import android.content.Context
import android.util.Log
import com.smsrelay.app.contracts.EventPipelineContract
import com.smsrelay.app.contracts.PushDispatcher
import com.smsrelay.app.contracts.RelayRepository
import com.smsrelay.app.contracts.RuleEngine
import com.smsrelay.app.data.DefaultRelayRepository
import com.smsrelay.app.model.AppSettings
import com.smsrelay.app.model.ChannelConfig
import com.smsrelay.app.model.ChannelDeliveryResult
import com.smsrelay.app.model.DeliveryStatus
import com.smsrelay.app.model.EventType
import com.smsrelay.app.model.ForwardLog
import com.smsrelay.app.model.ForwardRule
import com.smsrelay.app.model.RelayEvent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

class EventPipeline(
    private val context: Context? = null,
    private val repository: RelayRepository,
    private val ruleEngine: RuleEngine,
    private val pushDispatcher: PushDispatcher,
    private val otpExtractor: (event: RelayEvent) -> String? = { null },
    private val templateRenderer: (event: RelayEvent, settings: AppSettings) -> Pair<String, String> = { event, _ ->
        event.title to event.content
    },
    private val enqueueRetry: (logId: String, channelId: String, attemptCount: Int) -> Unit = { logId, channelId, attemptCount ->
        if (context != null) {
            ForwardWorker.enqueue(context, logId, channelId, attemptCount)
        }
    },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val logger: (String) -> Unit = { message ->
        runCatching { Log.i(TAG, message) }
    }
) : EventPipelineContract {

    private val dedupeMutex = Mutex()
    private val recentEventTimestamps = LinkedHashMap<String, Long>()

    override suspend fun submitEvent(event: RelayEvent) {
        WakeLockGuard.withDispatchLocks(
            context = context,
            tag = DISPATCH_LOCK_TAG,
            timeoutMs = DISPATCH_LOCK_TIMEOUT_MS
        ) {
            processEvent(event = event, skipDedupe = false, logWhenNoChannels = false)
        }
    }

    override suspend fun triggerSimulatedSms() {
        val now = clock()
        val settings = repository.settings.value
        val sampleCode = (100000..999999).random().toString()
        val simulatedEvent = RelayEvent(
            id = UUID.randomUUID().toString(),
            type = EventType.SMS,
            title = "模拟短信 · 95555",
            content = "【招商银行】您尾号8868的储蓄卡验证码为 $sampleCode，5分钟内有效。请勿向任何人泄露验证码，如非本人操作请忽略。",
            sender = "95555",
            simSlot = ForwardRule.SIM_SLOT_1,
            simLabel = settings.formatSimDisplayName(ForwardRule.SIM_SLOT_1, "SIM 1"),
            timestamp = now,
            deviceAlias = settings.deviceAlias
        )
        processEvent(
            event = simulatedEvent,
            skipDedupe = true,
            logWhenNoChannels = true,
            ignoreMasterSwitch = true
        )
    }

    override suspend fun retryLog(logId: String) {
        WakeLockGuard.withDispatchLocks(
            context = context,
            tag = DISPATCH_LOCK_TAG,
            timeoutMs = DISPATCH_LOCK_TIMEOUT_MS
        ) {
            (repository as? DefaultRelayRepository)?.ensureLoaded()
            val log = repository.getLogById(logId) ?: return@withDispatchLocks
            val settings = repository.settings.value
            val channelsById = repository.channels.value.associateBy { it.id }

            val targetDeliveries = log.deliveries.filter {
                it.status == DeliveryStatus.FAILED || it.status == DeliveryStatus.RETRYING
            }
            if (targetDeliveries.isEmpty()) return@withDispatchLocks

            coroutineScope {
                targetDeliveries.map { delivery ->
                    async(ioDispatcher) {
                        val channel = channelsById[delivery.channelId] ?: return@async
                        if (!channel.enabled) return@async
                        dispatchAndRecord(
                            logId = log.id,
                            channel = channel,
                            event = log.event,
                            settings = settings,
                            attemptCount = delivery.attemptCount + 1,
                            scheduleRetryOnFailure = false
                        )
                    }
                }.awaitAll()
            }
        }
    }

    override suspend fun retryFailedChannel(logId: String, channelId: String) {
        WakeLockGuard.withDispatchLocks(
            context = context,
            tag = DISPATCH_LOCK_TAG,
            timeoutMs = DISPATCH_LOCK_TIMEOUT_MS
        ) {
            (repository as? DefaultRelayRepository)?.ensureLoaded()
            val log = repository.getLogById(logId) ?: return@withDispatchLocks
            val channel = repository.channels.value.firstOrNull { it.id == channelId }
                ?: return@withDispatchLocks
            if (!channel.enabled) return@withDispatchLocks

            val settings = repository.settings.value
            val existingAttempt = log.deliveries.firstOrNull { it.channelId == channelId }?.attemptCount ?: 0

            dispatchAndRecord(
                logId = log.id,
                channel = channel,
                event = log.event,
                settings = settings,
                attemptCount = existingAttempt + 1,
                scheduleRetryOnFailure = false
            )
        }
    }

    suspend fun executeWorkerRetry(
        logId: String,
        channelId: String,
        currentAttempt: Int,
        maxRetries: Int
    ): WorkerRetryOutcome = WakeLockGuard.withDispatchLocks(
        context = context,
        tag = DISPATCH_LOCK_TAG,
        timeoutMs = DISPATCH_LOCK_TIMEOUT_MS
    ) {
        (repository as? DefaultRelayRepository)?.ensureLoaded()
        val log = repository.getLogById(logId) ?: return@withDispatchLocks WorkerRetryOutcome.TERMINAL_FAILURE
        val channel = repository.channels.value.firstOrNull { it.id == channelId }
            ?: return@withDispatchLocks WorkerRetryOutcome.TERMINAL_FAILURE
        if (!channel.enabled) {
            return@withDispatchLocks WorkerRetryOutcome.TERMINAL_FAILURE
        }

        val settings = repository.settings.value
        val (formattedTitle, formattedContent) = templateRenderer(log.event, settings)
        val pushResult = pushDispatcher.send(
            channel = channel,
            event = log.event,
            formattedTitle = formattedTitle,
            formattedContent = formattedContent
        )

        val retriesRemaining = !pushResult.success && currentAttempt < (maxRetries + 1)
        val status = when {
            pushResult.success -> DeliveryStatus.SUCCESS
            retriesRemaining -> DeliveryStatus.RETRYING
            else -> DeliveryStatus.FAILED
        }

        repository.updateDeliveryResult(
            logId = log.id,
            result = ChannelDeliveryResult(
                channelId = channel.id,
                channelName = channel.name,
                channelType = channel.type,
                status = status,
                latencyMs = pushResult.latencyMs,
                httpCode = pushResult.httpCode,
                errorMessage = pushResult.errorMessage,
                attemptCount = currentAttempt,
                timestamp = clock()
            )
        )

        when {
            pushResult.success -> WorkerRetryOutcome.SUCCESS
            retriesRemaining -> WorkerRetryOutcome.RETRY
            else -> WorkerRetryOutcome.TERMINAL_FAILURE
        }
    }

    private suspend fun processEvent(
        event: RelayEvent,
        skipDedupe: Boolean,
        logWhenNoChannels: Boolean,
        ignoreMasterSwitch: Boolean = false
    ) {
        (repository as? DefaultRelayRepository)?.ensureLoaded()
        val settings = repository.settings.value

        if (!ignoreMasterSwitch && !settings.masterEnabled && event.type != EventType.TEST) {
            logger("EventPipeline skipped ${event.type}: master switch disabled")
            return
        }
        if (!isCaptureEnabled(event.type, settings)) {
            logger("EventPipeline skipped ${event.type}: capture disabled")
            return
        }

        if (!skipDedupe && event.type != EventType.TEST) {
            val effectiveWindowSeconds = effectiveDedupeWindowSeconds(event.type, settings.dedupeWindowSeconds)
            if (effectiveWindowSeconds > 0 && isDuplicate(event, effectiveWindowSeconds)) {
                logger("EventPipeline deduped ${event.type} senderLen=${event.sender.length} bodyLen=${event.content.length}")
                return
            }
        }

        val withAlias = if (event.deviceAlias.isBlank()) {
            event.copy(deviceAlias = settings.deviceAlias)
        } else {
            event
        }

        val customSimAlias = settings.simAliasForSlot(withAlias.simSlot)
        val withSimAlias = if (customSimAlias.isNotEmpty()) {
            withAlias.copy(simLabel = customSimAlias)
        } else {
            withAlias
        }

        val enrichedEvent = if (settings.otpExtractEnabled && withSimAlias.otpCode.isNullOrBlank()) {
            val extracted = try {
                otpExtractor(withSimAlias)
            } catch (_: Exception) {
                null
            }
            if (!extracted.isNullOrBlank()) withSimAlias.copy(otpCode = extracted) else withSimAlias
        } else {
            withSimAlias
        }

        val allChannels = repository.channels.value
        val matchResult = ruleEngine.evaluate(
            event = enrichedEvent,
            rules = repository.rules.value,
            channels = allChannels,
            settings = settings
        )

        val matchedRuleNames = when {
            matchResult.matchedRules.isNotEmpty() -> matchResult.matchedRules.map { it.name }
            matchResult.usedGlobalFallback -> listOf("默认全量转发")
            else -> emptyList()
        }

        if (matchResult.targetChannels.isEmpty()) {
            val noEnabledChannels = allChannels.none { it.enabled }
            val shouldRecordZeroDrop = logWhenNoChannels || (event.type == EventType.SMS && noEnabledChannels)
            if (shouldRecordZeroDrop) {
                logger("EventPipeline recorded ${event.type} with no enabled channels (zero-silent-drop)")
                repository.recordLog(
                    ForwardLog(
                        id = UUID.randomUUID().toString(),
                        event = enrichedEvent,
                        matchedRuleNames = if (matchedRuleNames.isEmpty()) {
                            listOf("未配置启用通道")
                        } else {
                            matchedRuleNames + "未配置启用通道"
                        },
                        deliveries = emptyList(),
                        overallStatus = DeliveryStatus.FAILED,
                        createdAt = clock()
                    )
                )
            } else {
                logger("EventPipeline skipped ${event.type}: 0 target channels matched")
            }
            return
        }

        logger("EventPipeline dispatching ${event.type} to ${matchResult.targetChannels.size} channel(s)")

        val now = clock()
        val initialDeliveries = matchResult.targetChannels.map { channel ->
            ChannelDeliveryResult(
                channelId = channel.id,
                channelName = channel.name,
                channelType = channel.type,
                status = DeliveryStatus.PENDING,
                attemptCount = 1,
                timestamp = now
            )
        }

        val log = ForwardLog(
            id = UUID.randomUUID().toString(),
            event = enrichedEvent,
            matchedRuleNames = matchedRuleNames,
            deliveries = initialDeliveries,
            overallStatus = DeliveryStatus.PENDING,
            createdAt = now
        )
        repository.recordLog(log)

        coroutineScope {
            matchResult.targetChannels.map { channel ->
                async(ioDispatcher) {
                    dispatchAndRecord(
                        logId = log.id,
                        channel = channel,
                        event = enrichedEvent,
                        settings = settings,
                        attemptCount = 1,
                        scheduleRetryOnFailure = settings.maxRetries > 0
                    )
                }
            }.awaitAll()
        }
    }

    private suspend fun dispatchAndRecord(
        logId: String,
        channel: ChannelConfig,
        event: RelayEvent,
        settings: AppSettings,
        attemptCount: Int,
        scheduleRetryOnFailure: Boolean
    ) {
        val (formattedTitle, formattedContent) = try {
            templateRenderer(event, settings)
        } catch (_: Exception) {
            event.title to event.content
        }

        val pushResult = pushDispatcher.send(
            channel = channel,
            event = event,
            formattedTitle = formattedTitle,
            formattedContent = formattedContent
        )

        val willRetry = !pushResult.success && scheduleRetryOnFailure
        val status = when {
            pushResult.success -> DeliveryStatus.SUCCESS
            willRetry -> DeliveryStatus.RETRYING
            else -> DeliveryStatus.FAILED
        }

        logger(
            "EventPipeline channel=${channel.name}(${channel.type}) status=$status http=${pushResult.httpCode} latency=${pushResult.latencyMs}ms"
        )

        repository.updateDeliveryResult(
            logId = logId,
            result = ChannelDeliveryResult(
                channelId = channel.id,
                channelName = channel.name,
                channelType = channel.type,
                status = status,
                latencyMs = pushResult.latencyMs,
                httpCode = pushResult.httpCode,
                errorMessage = pushResult.errorMessage,
                attemptCount = attemptCount,
                timestamp = clock()
            )
        )

        if (willRetry) {
            enqueueRetry(logId, channel.id, attemptCount)
        }
    }

    private fun isCaptureEnabled(type: EventType, settings: AppSettings): Boolean = when (type) {
        EventType.SMS -> settings.captureSms
        EventType.CALL_INCOMING, EventType.CALL_MISSED -> settings.captureCalls
        EventType.BATTERY_LOW, EventType.BATTERY_CHARGING, EventType.BATTERY_DISCHARGING -> settings.captureBattery
        EventType.TEST -> true
    }

    internal fun effectiveDedupeWindowSeconds(type: EventType, configuredSeconds: Int): Int =
        if (type == EventType.SMS) {
            maxOf(configuredSeconds, MIN_SMS_CROSS_LAYER_DEDUPE_SECONDS)
        } else {
            configuredSeconds
        }

    internal fun normalizeContent(content: String): String =
        content.trim().replace(WHITESPACE_REGEX, " ")

    private suspend fun isDuplicate(event: RelayEvent, windowSeconds: Int): Boolean {
        val normalized = normalizeContent(event.content)
        val exactKey = "${event.type.name}|${event.sender.trim()}|$normalized"
        val contentOnlyKey = if (
            event.type == EventType.SMS && normalized.length >= MIN_CONTENT_KEY_LENGTH
        ) {
            "${event.type.name}|$normalized"
        } else {
            null
        }
        val windowMs = windowSeconds * 1000L
        val now = clock()
        return dedupeMutex.withLock {
            // Prune entries older than 60s (or windowMs * 2 if larger).
            val retentionMs = maxOf(60_000L, windowMs * 2)
            val iterator = recentEventTimestamps.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (now - entry.value > retentionMs) {
                    iterator.remove()
                }
            }
            val exactSeen = recentEventTimestamps[exactKey]
            val contentSeen = contentOnlyKey?.let { recentEventTimestamps[it] }
            val isDup = (exactSeen != null && now - exactSeen < windowMs) ||
                (contentSeen != null && now - contentSeen < windowMs)
            if (isDup) {
                true
            } else {
                recentEventTimestamps[exactKey] = now
                if (contentOnlyKey != null) {
                    recentEventTimestamps[contentOnlyKey] = now
                }
                false
            }
        }
    }

    companion object {
        private const val TAG = "SmsRelay"
        private const val DISPATCH_LOCK_TAG = "SmsRelay:DispatchLock"
        private const val DISPATCH_LOCK_TIMEOUT_MS = 45_000L
        const val MIN_SMS_CROSS_LAYER_DEDUPE_SECONDS = 15
        const val MIN_CONTENT_KEY_LENGTH = 6
        private val WHITESPACE_REGEX = Regex("\\s+")
    }
}
