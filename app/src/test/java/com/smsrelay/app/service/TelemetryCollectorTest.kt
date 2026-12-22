package com.smsrelay.app.service

import android.content.Context
import com.smsrelay.app.contracts.BatterySnapshot
import com.smsrelay.app.contracts.DeviceHealthProvider
import com.smsrelay.app.contracts.HealthReport
import com.smsrelay.app.contracts.ImportSummary
import com.smsrelay.app.contracts.NetworkSnapshot
import com.smsrelay.app.contracts.PermissionStatus
import com.smsrelay.app.contracts.RelayRepository
import com.smsrelay.app.contracts.RelayStats
import com.smsrelay.app.contracts.SimSlotInfo
import com.smsrelay.app.model.AppSettings
import com.smsrelay.app.model.ChannelConfig
import com.smsrelay.app.model.ChannelDeliveryResult
import com.smsrelay.app.model.ForwardLog
import com.smsrelay.app.model.ForwardRule
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TelemetryCollectorTest {

    private class FakeTelemetryRepository(
        initialSettings: AppSettings = AppSettings(),
        initialStats: RelayStats = RelayStats()
    ) : RelayRepository {
        var recordLogCalls = 0
            private set

        private val _channels = MutableStateFlow<List<ChannelConfig>>(emptyList())
        override val channels: StateFlow<List<ChannelConfig>> = _channels.asStateFlow()

        private val _rules = MutableStateFlow<List<ForwardRule>>(emptyList())
        override val rules: StateFlow<List<ForwardRule>> = _rules.asStateFlow()

        private val _logs = MutableStateFlow<List<ForwardLog>>(emptyList())
        override val logs: StateFlow<List<ForwardLog>> = _logs.asStateFlow()

        private val _settings = MutableStateFlow(initialSettings)
        override val settings: StateFlow<AppSettings> = _settings.asStateFlow()

        private val _stats = MutableStateFlow(initialStats)
        override val stats: StateFlow<RelayStats> = _stats.asStateFlow()

        override suspend fun upsertChannel(channel: ChannelConfig) = Unit
        override suspend fun deleteChannel(channelId: String) = Unit
        override suspend fun setChannelEnabled(channelId: String, enabled: Boolean) = Unit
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
            recordLogCalls++
        }

        override suspend fun updateDeliveryResult(logId: String, result: ChannelDeliveryResult) = Unit
        override suspend fun getLogById(logId: String): ForwardLog? = null
        override suspend fun clearLogs() = Unit
        override suspend fun exportConfigJson(redactSecrets: Boolean): String = "{}"
        override suspend fun importConfigJson(json: String): Result<ImportSummary> =
            Result.success(ImportSummary(0, 0, false))
    }

    private class FakeHealthProvider(
        private val report: HealthReport,
        private val network: NetworkSnapshot = NetworkSnapshot(type = "Wi-Fi", connected = true)
    ) : DeviceHealthProvider {
        override fun checkHealth(): HealthReport = report
        override fun readSimSlots(): List<SimSlotInfo> = report.simSlots
        override fun readBatterySnapshot(): BatterySnapshot = report.battery
        override fun readNetworkSnapshot(): NetworkSnapshot = network
        override fun openHuaweiStartupManager(context: Context): Boolean = false
        override fun openBatteryOptimizationSettings(context: Context): Boolean = false
        override fun openNotificationListenerSettings(context: Context): Boolean = false
        override fun openPowerSettings(context: Context): Boolean = false
    }

    private fun healthyReport(
        serviceRunning: Boolean = true,
        simSlots: List<SimSlotInfo> = listOf(
            SimSlotInfo(
                slotIndex = 0,
                subscriptionId = 1,
                carrierName = "中国移动",
                displayName = "CMCC",
                simState = SimSlotInfo.SIM_STATE_READY,
                networkType = "5G",
                active = true
            )
        ),
        battery: BatterySnapshot = BatterySnapshot(
            levelPercent = 86,
            isCharging = true,
            chargingSource = "AC 充电器",
            temperatureCelsius = 30.5f
        ),
        ignoringBatteryOptimizations: Boolean = true,
        notificationListenerEnabled: Boolean = true,
        isPowerSaveMode: Boolean = false,
        permissions: List<PermissionStatus> = listOf(
            PermissionStatus("RECEIVE_SMS", "接收短信", "", granted = true, required = true)
        )
    ) = HealthReport(
        permissions = permissions,
        ignoringBatteryOptimizations = ignoringBatteryOptimizations,
        notificationsEnabled = true,
        serviceRunning = serviceRunning,
        simSlots = simSlots,
        battery = battery,
        isHuaweiOrHonor = true,
        manufacturer = "HUAWEI",
        model = "P40",
        androidVersion = "Android 12 (API 31)",
        notificationListenerEnabled = notificationListenerEnabled,
        isPowerSaveMode = isPowerSaveMode
    )

    @Test
    fun collectProducesExactWireJsonForHealthyDevice() {
        val now = 1_766_500_000_000L
        val startedAt = now - 184_320_000L
        val repo = FakeTelemetryRepository(
            initialSettings = AppSettings(
                deviceAlias = "CN",
                masterEnabled = true,
                screenOffKeepAlive = true,
                sim1Alias = "主卡-移动"
            ),
            initialStats = RelayStats(
                todayTotal = 14,
                todaySuccess = 14,
                todayFailed = 0,
                enabledChannelCount = 2,
                lastSuccessAt = 1_766_401_200_000L
            )
        )
        val collector = TelemetryCollector(
            repository = repo,
            deviceHealthProvider = FakeHealthProvider(healthyReport()),
            deviceIdProvider = { "device-uuid-123" },
            appVersion = "1.0.1",
            serviceStartedAtProvider = { startedAt },
            clock = { now }
        )

        val telemetry = collector.collect()
        val json = telemetry.toJson()

        assertEquals("device-uuid-123", json.getString("deviceId"))
        assertEquals("CN", json.getString("deviceAlias"))
        assertEquals("HUAWEI P40", json.getString("model"))
        assertEquals("1.0.1", json.getString("appVersion"))
        assertTrue(json.getBoolean("masterEnabled"))
        assertTrue(json.getBoolean("serviceRunning"))
        assertEquals(184320L, json.getLong("uptimeSeconds"))

        val battery = json.getJSONObject("battery")
        assertEquals(86, battery.getInt("levelPercent"))
        assertTrue(battery.getBoolean("isCharging"))
        assertEquals("AC 充电器", battery.getString("chargingSource"))
        assertEquals(30.5, battery.getDouble("temperatureCelsius"), 0.001)

        val network = json.getJSONObject("network")
        assertEquals("Wi-Fi", network.getString("type"))
        assertTrue(network.getBoolean("connected"))

        val sims = json.getJSONArray("sims")
        assertEquals(1, sims.length())
        val sim0 = sims.getJSONObject(0)
        assertEquals(0, sim0.getInt("slotIndex"))
        assertEquals("主卡-移动", sim0.getString("displayName"))
        assertEquals("中国移动", sim0.getString("carrierName"))
        assertEquals("READY", sim0.getString("simState"))
        assertEquals("5G", sim0.getString("networkType"))
        assertTrue(sim0.getBoolean("active"))

        val todayStats = json.getJSONObject("todayStats")
        assertEquals(14, todayStats.getInt("total"))
        assertEquals(14, todayStats.getInt("success"))
        assertEquals(0, todayStats.getInt("failed"))
        assertEquals(1_766_401_200_000L, todayStats.getLong("lastSuccessAt"))

        val health = json.getJSONObject("health")
        assertTrue(health.getBoolean("tripleCaptureActive"))
        assertTrue(health.getBoolean("notificationListenerEnabled"))
        assertTrue(health.getBoolean("ignoringBatteryOptimizations"))
        assertTrue(health.getBoolean("screenOffKeepAlive"))
        assertFalse(health.getBoolean("isPowerSaveMode"))
        assertEquals(2, health.getInt("enabledChannelCount"))
        assertEquals(0, health.getJSONArray("warnings").length())

        // Telemetry collection must never record logs or alter stats.
        assertEquals(0, repo.recordLogCalls)
    }

    @Test
    fun collectIncludesInactiveConfiguredSimSlotsSortedBySlotIndex() {
        val repo = FakeTelemetryRepository(
            initialSettings = AppSettings(
                deviceAlias = "HK",
                sim1Alias = "港卡主号",
                sim2Alias = "备用联通"
            )
        )
        val report = healthyReport(
            simSlots = listOf(
                SimSlotInfo(
                    slotIndex = 1,
                    subscriptionId = 2,
                    carrierName = "中国联通",
                    displayName = "CUCC",
                    simState = SimSlotInfo.SIM_STATE_READY,
                    networkType = "4G",
                    active = true
                )
            )
        )
        val collector = TelemetryCollector(
            repository = repo,
            deviceHealthProvider = FakeHealthProvider(report),
            deviceIdProvider = { "dev-2" },
            appVersion = "1.0.1"
        )

        val telemetry = collector.collect()
        assertEquals(2, telemetry.sims.size)

        val sim0 = telemetry.sims[0]
        assertEquals(0, sim0.slotIndex)
        assertEquals("港卡主号", sim0.displayName)
        assertEquals("", sim0.carrierName)
        assertEquals("ABSENT", sim0.simState)
        assertEquals("", sim0.networkType)
        assertFalse(sim0.active)

        val sim1 = telemetry.sims[1]
        assertEquals(1, sim1.slotIndex)
        assertEquals("备用联通", sim1.displayName)
        assertEquals("中国联通", sim1.carrierName)
        assertEquals("READY", sim1.simState)
        assertEquals("4G", sim1.networkType)
        assertTrue(sim1.active)
    }

    @Test
    fun collectPopulatesWarningsAndPausedStateAndNullables() {
        val repo = FakeTelemetryRepository(
            initialSettings = AppSettings(
                deviceAlias = "备机A",
                masterEnabled = false,
                screenOffKeepAlive = false
            ),
            initialStats = RelayStats(
                todayTotal = 5,
                todaySuccess = 2,
                todayFailed = 3,
                enabledChannelCount = 1,
                lastSuccessAt = null
            )
        )
        val report = healthyReport(
            serviceRunning = false,
            simSlots = emptyList(),
            battery = BatterySnapshot(
                levelPercent = 22,
                isCharging = false,
                chargingSource = "",
                temperatureCelsius = null
            ),
            ignoringBatteryOptimizations = false,
            notificationListenerEnabled = false,
            isPowerSaveMode = true,
            permissions = listOf(
                PermissionStatus("RECEIVE_SMS", "接收短信", "", granted = false, required = true)
            )
        )
        val collector = TelemetryCollector(
            repository = repo,
            deviceHealthProvider = FakeHealthProvider(
                report = report,
                network = NetworkSnapshot(type = "蜂窝网络", connected = true)
            ),
            deviceIdProvider = { "dev-paused" },
            appVersion = "1.0.1",
            serviceStartedAtProvider = { 0L }
        )

        val telemetry = collector.collect()
        val json = telemetry.toJson()

        assertFalse(telemetry.masterEnabled)
        assertFalse(telemetry.serviceRunning)
        assertEquals(0L, telemetry.uptimeSeconds)
        assertFalse(telemetry.health.tripleCaptureActive)
        assertTrue(json.getJSONObject("battery").isNull("temperatureCelsius"))
        assertTrue(json.getJSONObject("todayStats").isNull("lastSuccessAt"))

        val warnings = telemetry.health.warnings
        assertTrue(warnings.contains("监听总开关已暂停"))
        assertTrue(warnings.contains("缺少必要权限"))
        assertTrue(warnings.contains("省电模式已开"))
        assertTrue(warnings.contains("未忽略电池优化"))
        assertTrue(warnings.contains("通知兜底未开启"))
        assertTrue(warnings.contains("今日失败 3 条"))
    }
}
