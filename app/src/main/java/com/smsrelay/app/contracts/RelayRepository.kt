package com.smsrelay.app.contracts

import com.smsrelay.app.model.AppSettings
import com.smsrelay.app.model.ChannelConfig
import com.smsrelay.app.model.ChannelDeliveryResult
import com.smsrelay.app.model.ForwardLog
import com.smsrelay.app.model.ForwardRule
import kotlinx.coroutines.flow.StateFlow

data class RelayStats(
    val todayTotal: Int = 0,
    val todaySuccess: Int = 0,
    val todayFailed: Int = 0,
    val totalLogs: Int = 0,
    val enabledChannelCount: Int = 0,
    val enabledRuleCount: Int = 0,
    val averageLatencyMs: Long = 0L,
    val lastSuccessAt: Long? = null
)

data class ImportSummary(
    val channelsImported: Int,
    val rulesImported: Int,
    val settingsUpdated: Boolean
)

interface RelayRepository {
    val channels: StateFlow<List<ChannelConfig>>
    val rules: StateFlow<List<ForwardRule>>
    val logs: StateFlow<List<ForwardLog>>
    val settings: StateFlow<AppSettings>
    val stats: StateFlow<RelayStats>

    suspend fun upsertChannel(channel: ChannelConfig)
    suspend fun deleteChannel(channelId: String)
    suspend fun setChannelEnabled(channelId: String, enabled: Boolean)
    suspend fun updateChannelTestResult(
        channelId: String,
        success: Boolean,
        latencyMs: Long,
        message: String?,
        testedAt: Long = System.currentTimeMillis()
    )

    suspend fun upsertRule(rule: ForwardRule)
    suspend fun deleteRule(ruleId: String)
    suspend fun setRuleEnabled(ruleId: String, enabled: Boolean)

    suspend fun updateSettings(settings: AppSettings)

    suspend fun recordLog(log: ForwardLog)
    suspend fun updateDeliveryResult(logId: String, result: ChannelDeliveryResult)
    suspend fun getLogById(logId: String): ForwardLog?
    suspend fun clearLogs()

    suspend fun exportConfigJson(redactSecrets: Boolean = false): String
    suspend fun importConfigJson(json: String): Result<ImportSummary>
}
