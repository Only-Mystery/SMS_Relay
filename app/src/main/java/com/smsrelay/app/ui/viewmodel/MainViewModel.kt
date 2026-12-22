package com.smsrelay.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.smsrelay.app.AppContainer
import com.smsrelay.app.AppContainerHolder
import com.smsrelay.app.contracts.BatterySnapshot
import com.smsrelay.app.contracts.BridgeConnectionState
import com.smsrelay.app.contracts.HealthReport
import com.smsrelay.app.contracts.ImportSummary
import com.smsrelay.app.contracts.RelayStats
import com.smsrelay.app.model.AppSettings
import com.smsrelay.app.model.ChannelConfig
import com.smsrelay.app.model.DeliveryStatus
import com.smsrelay.app.model.EventType
import com.smsrelay.app.model.ForwardLog
import com.smsrelay.app.model.ForwardRule
import com.smsrelay.app.model.ThemeMode
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class LogFilter(val label: String) {
    ALL("全部"),
    SUCCESS("成功"),
    FAILED("失败"),
    SMS("短信"),
    CALL("来电"),
    BATTERY("电量")
}

sealed interface ChannelTestState {
    data object Idle : ChannelTestState
    data object Testing : ChannelTestState
    data class Success(val latencyMs: Long, val message: String) : ChannelTestState
    data class Failure(val latencyMs: Long, val message: String) : ChannelTestState
}

sealed interface UiEvent {
    data class Message(val text: String, val isError: Boolean = false) : UiEvent
}

class MainViewModel(
    private val container: AppContainer?
) : ViewModel() {

    val channels: StateFlow<List<ChannelConfig>> =
        container?.repository?.channels ?: MutableStateFlow(emptyList())

    val rules: StateFlow<List<ForwardRule>> =
        container?.repository?.rules ?: MutableStateFlow(emptyList())

    val logs: StateFlow<List<ForwardLog>> =
        container?.repository?.logs ?: MutableStateFlow(emptyList())

    val settings: StateFlow<AppSettings> =
        container?.repository?.settings ?: MutableStateFlow(AppSettings())

    val stats: StateFlow<RelayStats> =
        container?.repository?.stats ?: MutableStateFlow(RelayStats())

    val bridgeState: StateFlow<BridgeConnectionState> =
        container?.pingBridgeController?.state ?: MutableStateFlow(BridgeConnectionState())

    private val _healthReport = MutableStateFlow<HealthReport?>(null)
    val healthReport: StateFlow<HealthReport?> = _healthReport.asStateFlow()

    private val _channelTestStates = MutableStateFlow<Map<String, ChannelTestState>>(emptyMap())
    val channelTestStates: StateFlow<Map<String, ChannelTestState>> = _channelTestStates.asStateFlow()

    private val _isSimulating = MutableStateFlow(false)
    val isSimulating: StateFlow<Boolean> = _isSimulating.asStateFlow()

    private val _isRefreshingHealth = MutableStateFlow(false)
    val isRefreshingHealth: StateFlow<Boolean> = _isRefreshingHealth.asStateFlow()

    private val _logSearchQuery = MutableStateFlow("")
    val logSearchQuery: StateFlow<String> = _logSearchQuery.asStateFlow()

    private val _selectedLogFilter = MutableStateFlow(LogFilter.ALL)
    val selectedLogFilter: StateFlow<LogFilter> = _selectedLogFilter.asStateFlow()

    private val _retryingLogIds = MutableStateFlow<Set<String>>(emptySet())
    val retryingLogIds: StateFlow<Set<String>> = _retryingLogIds.asStateFlow()

    private val _uiEvents = MutableSharedFlow<UiEvent>(extraBufferCapacity = 16)
    val uiEvents: SharedFlow<UiEvent> = _uiEvents.asSharedFlow()

    val filteredLogs: StateFlow<List<ForwardLog>> =
        combine(logs, _logSearchQuery, _selectedLogFilter) { allLogs, query, filter ->
            val trimmed = query.trim().lowercase()
            allLogs.filter { log ->
                val matchesFilter = when (filter) {
                    LogFilter.ALL -> true
                    LogFilter.SUCCESS -> log.overallStatus == DeliveryStatus.SUCCESS
                    LogFilter.FAILED -> log.overallStatus == DeliveryStatus.FAILED
                    LogFilter.SMS -> log.event.type == EventType.SMS
                    LogFilter.CALL -> log.event.type == EventType.CALL_INCOMING || log.event.type == EventType.CALL_MISSED
                    LogFilter.BATTERY -> log.event.type == EventType.BATTERY_LOW ||
                        log.event.type == EventType.BATTERY_CHARGING ||
                        log.event.type == EventType.BATTERY_DISCHARGING
                }
                if (!matchesFilter) return@filter false
                if (trimmed.isEmpty()) return@filter true

                log.event.sender.lowercase().contains(trimmed) ||
                    log.event.title.lowercase().contains(trimmed) ||
                    log.event.content.lowercase().contains(trimmed) ||
                    (log.event.otpCode?.lowercase()?.contains(trimmed) == true) ||
                    log.event.simLabel.lowercase().contains(trimmed) ||
                    log.deliveries.any { it.channelName.lowercase().contains(trimmed) } ||
                    log.matchedRuleNames.any { it.lowercase().contains(trimmed) }
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        refreshHealth(silent = true)
    }

    fun emitMessage(text: String, isError: Boolean = false) {
        _uiEvents.tryEmit(UiEvent.Message(text, isError))
    }

    fun refreshHealth(silent: Boolean = false) {
        val provider = container?.deviceHealthProvider ?: return
        viewModelScope.launch {
            _isRefreshingHealth.value = true
            runCatching { provider.checkHealth() }
                .onSuccess { report ->
                    _healthReport.value = report
                    if (!silent) {
                        emitMessage("设备状态已刷新")
                    }
                }
                .onFailure { err ->
                    if (!silent) {
                        emitMessage("刷新状态失败：${err.message ?: "未知错误"}", isError = true)
                    }
                }
            _isRefreshingHealth.value = false
        }
    }

    fun reconnectPingBridge() {
        val controller = container?.pingBridgeController ?: return
        controller.reconnectNow()
        emitMessage("正在重连企微 Ping 服务")
    }

    fun updateMasterEnabled(enabled: Boolean) {
        updateSettings { it.copy(masterEnabled = enabled) }
        emitMessage(if (enabled) "转发服务已开启" else "转发服务已暂停")
    }

    fun updateGlobalForwardEnabled(enabled: Boolean) {
        updateSettings { it.copy(globalForwardEnabled = enabled) }
    }

    fun updateThemeMode(mode: ThemeMode) {
        updateSettings { it.copy(themeMode = mode) }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val repo = container?.repository ?: return
        val updated = transform(settings.value)
        viewModelScope.launch {
            runCatching { repo.updateSettings(updated) }
                .onFailure { emitMessage("保存设置失败：${it.message}", isError = true) }
        }
    }

    fun saveChannel(channel: ChannelConfig, onSaved: (() -> Unit)? = null) {
        val repo = container?.repository ?: return
        viewModelScope.launch {
            runCatching { repo.upsertChannel(channel) }
                .onSuccess {
                    emitMessage("通道「${channel.name}」已保存")
                    onSaved?.invoke()
                }
                .onFailure { emitMessage("保存通道失败：${it.message}", isError = true) }
        }
    }

    fun setChannelEnabled(channelId: String, enabled: Boolean) {
        val repo = container?.repository ?: return
        viewModelScope.launch {
            runCatching { repo.setChannelEnabled(channelId, enabled) }
                .onFailure { emitMessage("更新通道状态失败：${it.message}", isError = true) }
        }
    }

    fun deleteChannel(channel: ChannelConfig) {
        val repo = container?.repository ?: return
        viewModelScope.launch {
            runCatching { repo.deleteChannel(channel.id) }
                .onSuccess { emitMessage("已删除通道「${channel.name}」") }
                .onFailure { emitMessage("删除通道失败：${it.message}", isError = true) }
        }
    }

    fun testChannel(channel: ChannelConfig, persistResult: Boolean = true) {
        val dispatcher = container?.pushDispatcher ?: run {
            emitMessage("推送引擎尚未就绪", isError = true)
            return
        }
        val repo = container.repository
        viewModelScope.launch {
            _channelTestStates.update { it + (channel.id to ChannelTestState.Testing) }
            val result = runCatching {
                dispatcher.test(channel, settings.value.deviceAlias.ifBlank { AppSettings.DEFAULT_DEVICE_ALIAS })
            }.getOrElse { err ->
                com.smsrelay.app.contracts.PushResult(
                    success = false,
                    errorMessage = err.message ?: "测试请求异常"
                )
            }

            if (result.success) {
                val msg = "连通成功 · ${result.latencyMs}ms"
                _channelTestStates.update {
                    it + (channel.id to ChannelTestState.Success(result.latencyMs, msg))
                }
                if (persistResult && channels.value.any { it.id == channel.id }) {
                    runCatching {
                        repo.updateChannelTestResult(
                            channelId = channel.id,
                            success = true,
                            latencyMs = result.latencyMs,
                            message = msg
                        )
                    }
                }
                emitMessage("「${channel.name}」测试成功（${result.latencyMs}ms）")
            } else {
                val msg = result.errorMessage?.takeIf { it.isNotBlank() }
                    ?: result.httpCode?.let { "HTTP $it 请求失败" }
                    ?: "发送失败"
                _channelTestStates.update {
                    it + (channel.id to ChannelTestState.Failure(result.latencyMs, msg))
                }
                if (persistResult && channels.value.any { it.id == channel.id }) {
                    runCatching {
                        repo.updateChannelTestResult(
                            channelId = channel.id,
                            success = false,
                            latencyMs = result.latencyMs,
                            message = msg
                        )
                    }
                }
                emitMessage("「${channel.name}」测试失败：$msg", isError = true)
            }
        }
    }

    fun clearChannelTestState(channelId: String) {
        _channelTestStates.update { it - channelId }
    }

    fun saveRule(rule: ForwardRule, onSaved: (() -> Unit)? = null) {
        val repo = container?.repository ?: return
        viewModelScope.launch {
            runCatching { repo.upsertRule(rule) }
                .onSuccess {
                    emitMessage("规则「${rule.name}」已保存")
                    onSaved?.invoke()
                }
                .onFailure { emitMessage("保存规则失败：${it.message}", isError = true) }
        }
    }

    fun setRuleEnabled(ruleId: String, enabled: Boolean) {
        val repo = container?.repository ?: return
        viewModelScope.launch {
            runCatching { repo.setRuleEnabled(ruleId, enabled) }
                .onFailure { emitMessage("更新规则状态失败：${it.message}", isError = true) }
        }
    }

    fun deleteRule(rule: ForwardRule) {
        val repo = container?.repository ?: return
        viewModelScope.launch {
            runCatching { repo.deleteRule(rule.id) }
                .onSuccess { emitMessage("已删除规则「${rule.name}」") }
                .onFailure { emitMessage("删除规则失败：${it.message}", isError = true) }
        }
    }

    fun updateLogSearchQuery(query: String) {
        _logSearchQuery.value = query
    }

    fun selectLogFilter(filter: LogFilter) {
        _selectedLogFilter.value = filter
    }

    fun triggerSimulatedSms() {
        val pipeline = container?.eventPipeline ?: run {
            emitMessage("事件管道尚未就绪", isError = true)
            return
        }
        viewModelScope.launch {
            _isSimulating.value = true
            runCatching { pipeline.triggerSimulatedSms() }
                .onSuccess {
                    emitMessage("已触发模拟短信转发，请在日志中查看结果")
                }
                .onFailure { err ->
                    emitMessage("模拟测试失败：${err.message ?: "未知错误"}", isError = true)
                }
            _isSimulating.value = false
        }
    }

    fun retryLog(logId: String) {
        val pipeline = container?.eventPipeline ?: return
        viewModelScope.launch {
            _retryingLogIds.update { it + logId }
            runCatching { pipeline.retryLog(logId) }
                .onSuccess { emitMessage("已发起整条记录重发") }
                .onFailure { emitMessage("重发失败：${it.message}", isError = true) }
            _retryingLogIds.update { it - logId }
        }
    }

    fun retryFailedChannel(logId: String, channelId: String) {
        val pipeline = container?.eventPipeline ?: return
        viewModelScope.launch {
            _retryingLogIds.update { it + "$logId:$channelId" }
            runCatching { pipeline.retryFailedChannel(logId, channelId) }
                .onSuccess { emitMessage("已重发该通道") }
                .onFailure { emitMessage("重发失败：${it.message}", isError = true) }
            _retryingLogIds.update { it - "$logId:$channelId" }
        }
    }

    fun clearLogs() {
        val repo = container?.repository ?: return
        viewModelScope.launch {
            runCatching { repo.clearLogs() }
                .onSuccess { emitMessage("转发日志已清空") }
                .onFailure { emitMessage("清空日志失败：${it.message}", isError = true) }
        }
    }

    suspend fun exportConfigJson(redactSecrets: Boolean): Result<String> {
        val repo = container?.repository
            ?: return Result.failure(IllegalStateException("仓库尚未初始化"))
        return runCatching { repo.exportConfigJson(redactSecrets) }
    }

    suspend fun importConfigJson(json: String): Result<ImportSummary> {
        val repo = container?.repository
            ?: return Result.failure(IllegalStateException("仓库尚未初始化"))
        return repo.importConfigJson(json).onSuccess { summary ->
            emitMessage("导入成功：${summary.channelsImported} 个通道，${summary.rulesImported} 条规则")
        }
    }

    fun openHuaweiStartupManager(context: android.content.Context) {
        val opened = container?.deviceHealthProvider?.openHuaweiStartupManager(context) ?: false
        if (!opened) {
            emitMessage("未能直接打开启动管理，请在系统设置 → 应用启动管理中手动配置")
        }
    }

    fun openBatteryOptimizationSettings(context: android.content.Context) {
        val opened = container?.deviceHealthProvider?.openBatteryOptimizationSettings(context) ?: false
        if (!opened) {
            emitMessage("未能打开电池优化设置，请前往系统设置手动忽略电池优化")
        }
    }

    fun openNotificationListenerSettings(context: android.content.Context) {
        val opened = container?.deviceHealthProvider?.openNotificationListenerSettings(context) ?: false
        if (!opened) {
            emitMessage("未能打开通知使用权设置，请前往系统设置手动开启")
        }
    }

    fun openPowerSettings(context: android.content.Context) {
        val opened = container?.deviceHealthProvider?.openPowerSettings(context) ?: false
        if (!opened) {
            emitMessage("未能打开省电模式设置，请前往系统设置手动关闭")
        }
    }

    companion object {
        fun provideFactory(): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val container = runCatching { AppContainerHolder.requireContainer() }.getOrNull()
                return MainViewModel(container) as T
            }
        }

        fun previewBattery(): BatterySnapshot = BatterySnapshot(
            levelPercent = 82,
            isCharging = true,
            chargingSource = "USB"
        )
    }
}
