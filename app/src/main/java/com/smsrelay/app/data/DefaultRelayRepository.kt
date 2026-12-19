package com.smsrelay.app.data

import android.content.Context
import com.smsrelay.app.contracts.ImportSummary
import com.smsrelay.app.contracts.RelayRepository
import com.smsrelay.app.contracts.RelayStats
import com.smsrelay.app.model.AppSettings
import com.smsrelay.app.model.ChannelConfig
import com.smsrelay.app.model.ChannelDeliveryResult
import com.smsrelay.app.model.DeliveryStatus
import com.smsrelay.app.model.ForwardLog
import com.smsrelay.app.model.ForwardRule
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Calendar

class DefaultRelayRepository(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : RelayRepository {

    private val dbHelper = RelayDatabaseHelper(context.applicationContext)
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val stateMutex = Mutex()
    @Volatile
    private var loaded = false

    private val _channels = MutableStateFlow<List<ChannelConfig>>(emptyList())
    override val channels: StateFlow<List<ChannelConfig>> = _channels.asStateFlow()

    private val _rules = MutableStateFlow<List<ForwardRule>>(emptyList())
    override val rules: StateFlow<List<ForwardRule>> = _rules.asStateFlow()

    private val _logs = MutableStateFlow<List<ForwardLog>>(emptyList())
    override val logs: StateFlow<List<ForwardLog>> = _logs.asStateFlow()

    private val _settings = MutableStateFlow(AppSettings())
    override val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _stats = MutableStateFlow(RelayStats())
    override val stats: StateFlow<RelayStats> = _stats.asStateFlow()

    init {
        scope.launch {
            ensureLoaded()
        }
    }

    suspend fun ensureLoaded() {
        if (loaded) return
        stateMutex.withLock {
            if (loaded) return
            withContext(ioDispatcher) {
                val loadedChannels = dbHelper.getAllChannels()
                val loadedRules = dbHelper.getAllRules()
                val loadedLogs = dbHelper.getRecentLogs(RelayDatabaseHelper.MAX_LOG_COUNT)
                val loadedSettings = dbHelper.getSettings() ?: AppSettings()
                _channels.value = loadedChannels
                _rules.value = loadedRules
                _logs.value = loadedLogs
                _settings.value = loadedSettings
                recomputeStatsLocked()
                loaded = true
            }
        }
    }

    override suspend fun upsertChannel(channel: ChannelConfig) {
        ensureLoaded()
        stateMutex.withLock {
            withContext(ioDispatcher) {
                dbHelper.upsertChannel(channel)
            }
            val current = _channels.value.toMutableList()
            val idx = current.indexOfFirst { it.id == channel.id }
            if (idx >= 0) {
                current[idx] = channel
            } else {
                current.add(channel)
            }
            _channels.value = current.sortedBy { it.createdAt }
            recomputeStatsLocked()
        }
    }

    override suspend fun deleteChannel(channelId: String) {
        ensureLoaded()
        stateMutex.withLock {
            withContext(ioDispatcher) {
                dbHelper.deleteChannel(channelId)
            }
            _channels.value = _channels.value.filterNot { it.id == channelId }
            recomputeStatsLocked()
        }
    }

    override suspend fun setChannelEnabled(channelId: String, enabled: Boolean) {
        ensureLoaded()
        stateMutex.withLock {
            withContext(ioDispatcher) {
                dbHelper.updateChannelEnabled(channelId, enabled)
            }
            _channels.value = _channels.value.map { ch ->
                if (ch.id == channelId) ch.copy(enabled = enabled) else ch
            }
            recomputeStatsLocked()
        }
    }

    override suspend fun updateChannelTestResult(
        channelId: String,
        success: Boolean,
        latencyMs: Long,
        message: String?,
        testedAt: Long
    ) {
        ensureLoaded()
        stateMutex.withLock {
            withContext(ioDispatcher) {
                dbHelper.updateChannelTestResult(channelId, success, latencyMs, message, testedAt)
            }
            _channels.value = _channels.value.map { ch ->
                if (ch.id == channelId) {
                    ch.copy(
                        lastTestSuccess = success,
                        lastTestLatencyMs = latencyMs,
                        lastTestMessage = message,
                        lastTestAt = testedAt
                    )
                } else {
                    ch
                }
            }
        }
    }

    override suspend fun upsertRule(rule: ForwardRule) {
        ensureLoaded()
        stateMutex.withLock {
            withContext(ioDispatcher) {
                dbHelper.upsertRule(rule)
            }
            val current = _rules.value.toMutableList()
            val idx = current.indexOfFirst { it.id == rule.id }
            if (idx >= 0) {
                current[idx] = rule
            } else {
                current.add(rule)
            }
            _rules.value = current.sortedWith(
                compareByDescending<ForwardRule> { it.priority }.thenBy { it.name }
            )
            recomputeStatsLocked()
        }
    }

    override suspend fun deleteRule(ruleId: String) {
        ensureLoaded()
        stateMutex.withLock {
            withContext(ioDispatcher) {
                dbHelper.deleteRule(ruleId)
            }
            _rules.value = _rules.value.filterNot { it.id == ruleId }
            recomputeStatsLocked()
        }
    }

    override suspend fun setRuleEnabled(ruleId: String, enabled: Boolean) {
        ensureLoaded()
        stateMutex.withLock {
            withContext(ioDispatcher) {
                dbHelper.updateRuleEnabled(ruleId, enabled)
            }
            _rules.value = _rules.value.map { rule ->
                if (rule.id == ruleId) rule.copy(enabled = enabled) else rule
            }
            recomputeStatsLocked()
        }
    }

    override suspend fun updateSettings(settings: AppSettings) {
        ensureLoaded()
        stateMutex.withLock {
            withContext(ioDispatcher) {
                dbHelper.saveSettings(settings)
            }
            _settings.value = settings
        }
    }

    override suspend fun recordLog(log: ForwardLog) {
        ensureLoaded()
        stateMutex.withLock {
            withContext(ioDispatcher) {
                dbHelper.upsertLog(log)
                dbHelper.pruneLogsBeyond(RelayDatabaseHelper.MAX_LOG_COUNT)
            }
            val updated = _logs.value.toMutableList()
            val idx = updated.indexOfFirst { it.id == log.id }
            if (idx >= 0) {
                updated[idx] = log
            } else {
                updated.add(0, log)
            }
            _logs.value = updated
                .sortedByDescending { it.createdAt }
                .take(RelayDatabaseHelper.MAX_LOG_COUNT)
            recomputeStatsLocked()
        }
    }

    override suspend fun updateDeliveryResult(logId: String, result: ChannelDeliveryResult) {
        ensureLoaded()
        stateMutex.withLock {
            val existing = _logs.value.firstOrNull { it.id == logId }
                ?: withContext(ioDispatcher) { dbHelper.getLogById(logId) }
                ?: return@withLock

            val updatedDeliveries = existing.deliveries.toMutableList()
            val idx = updatedDeliveries.indexOfFirst { it.channelId == result.channelId }
            if (idx >= 0) {
                updatedDeliveries[idx] = result
            } else {
                updatedDeliveries.add(result)
            }
            val updatedLog = existing.copy(
                deliveries = updatedDeliveries,
                overallStatus = computeOverallStatus(updatedDeliveries)
            )
            withContext(ioDispatcher) {
                dbHelper.upsertLog(updatedLog)
            }
            val list = _logs.value.toMutableList()
            val logIdx = list.indexOfFirst { it.id == logId }
            if (logIdx >= 0) {
                list[logIdx] = updatedLog
                _logs.value = list
            }
            recomputeStatsLocked()
        }
    }

    override suspend fun getLogById(logId: String): ForwardLog? {
        ensureLoaded()
        return _logs.value.firstOrNull { it.id == logId }
            ?: withContext(ioDispatcher) { dbHelper.getLogById(logId) }
    }

    override suspend fun clearLogs() {
        ensureLoaded()
        stateMutex.withLock {
            withContext(ioDispatcher) {
                dbHelper.clearLogs()
            }
            _logs.value = emptyList()
            recomputeStatsLocked()
        }
    }

    override suspend fun exportConfigJson(redactSecrets: Boolean): String {
        ensureLoaded()
        return stateMutex.withLock {
            val bundle = ConfigBundle(
                version = ConfigJsonCodec.CURRENT_BUNDLE_VERSION,
                exportedAt = System.currentTimeMillis(),
                channels = _channels.value,
                rules = _rules.value,
                settings = _settings.value
            )
            ConfigJsonCodec.encodeBundle(bundle, redactSecrets = redactSecrets)
        }
    }

    override suspend fun importConfigJson(json: String): Result<ImportSummary> = runCatching {
        ensureLoaded()
        val bundle = ConfigJsonCodec.decodeBundle(json)
        stateMutex.withLock {
            val existingById = _channels.value.associateBy { it.id }
            val mergedChannels = bundle.channels.map { incoming ->
                val existing = existingById[incoming.id]
                val restoredPayload = ConfigJsonCodec.restoreRedactedSecrets(
                    incoming = incoming.payload,
                    existing = existing?.payload
                )
                incoming.copy(payload = restoredPayload)
            }
            withContext(ioDispatcher) {
                if (mergedChannels.isNotEmpty()) {
                    dbHelper.upsertChannelsBatch(mergedChannels)
                }
                if (bundle.rules.isNotEmpty()) {
                    dbHelper.upsertRulesBatch(bundle.rules)
                }
                if (bundle.settings != null) {
                    dbHelper.saveSettings(bundle.settings)
                }
            }
            if (mergedChannels.isNotEmpty()) {
                val map = _channels.value.associateBy { it.id }.toMutableMap()
                mergedChannels.forEach { map[it.id] = it }
                _channels.value = map.values.sortedBy { it.createdAt }
            }
            if (bundle.rules.isNotEmpty()) {
                val map = _rules.value.associateBy { it.id }.toMutableMap()
                bundle.rules.forEach { map[it.id] = it }
                _rules.value = map.values.sortedWith(
                    compareByDescending<ForwardRule> { it.priority }.thenBy { it.name }
                )
            }
            if (bundle.settings != null) {
                _settings.value = bundle.settings
            }
            recomputeStatsLocked()
            ImportSummary(
                channelsImported = mergedChannels.size,
                rulesImported = bundle.rules.size,
                settingsUpdated = bundle.settings != null
            )
        }
    }

    private fun recomputeStatsLocked() {
        val currentLogs = _logs.value
        val currentChannels = _channels.value
        val currentRules = _rules.value
        val startOfToday = startOfTodayMillis()

        val todayLogs = currentLogs.filter { it.createdAt >= startOfToday }
        val todaySuccess = todayLogs.count { it.overallStatus == DeliveryStatus.SUCCESS }
        val todayFailed = todayLogs.count { it.overallStatus == DeliveryStatus.FAILED }

        val successfulDeliveries = currentLogs
            .flatMap { it.deliveries }
            .filter { it.status == DeliveryStatus.SUCCESS }

        val avgLatency = if (successfulDeliveries.isEmpty()) {
            0L
        } else {
            successfulDeliveries.map { it.latencyMs }.average().toLong()
        }
        val lastSuccessAt = successfulDeliveries.maxOfOrNull { it.timestamp }

        _stats.value = RelayStats(
            todayTotal = todayLogs.size,
            todaySuccess = todaySuccess,
            todayFailed = todayFailed,
            totalLogs = currentLogs.size,
            enabledChannelCount = currentChannels.count { it.enabled },
            enabledRuleCount = currentRules.count { it.enabled },
            averageLatencyMs = avgLatency,
            lastSuccessAt = lastSuccessAt
        )
    }

    private fun startOfTodayMillis(): Long {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun computeOverallStatus(deliveries: List<ChannelDeliveryResult>): DeliveryStatus {
        if (deliveries.isEmpty()) return DeliveryStatus.PENDING
        if (deliveries.any { it.status == DeliveryStatus.RETRYING }) return DeliveryStatus.RETRYING
        if (deliveries.any { it.status == DeliveryStatus.PENDING }) return DeliveryStatus.PENDING
        if (deliveries.all { it.status == DeliveryStatus.SUCCESS }) return DeliveryStatus.SUCCESS
        return DeliveryStatus.FAILED
    }
}
