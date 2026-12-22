package com.smsrelay.app.service

import com.smsrelay.app.contracts.DeviceHealthProvider
import com.smsrelay.app.contracts.RelayRepository
import com.smsrelay.app.contracts.SimSlotInfo
import com.smsrelay.app.model.AppSettings
import com.smsrelay.app.model.ForwardRule
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

data class BatteryTelemetry(
    val levelPercent: Int,
    val isCharging: Boolean,
    val chargingSource: String,
    val temperatureCelsius: Double?
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("levelPercent", levelPercent)
        put("isCharging", isCharging)
        put("chargingSource", chargingSource)
        if (temperatureCelsius != null) {
            put("temperatureCelsius", temperatureCelsius)
        } else {
            put("temperatureCelsius", JSONObject.NULL)
        }
    }
}

data class NetworkTelemetry(
    val type: String,
    val connected: Boolean
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("type", type)
        put("connected", connected)
    }
}

data class SimTelemetry(
    val slotIndex: Int,
    val displayName: String,
    val carrierName: String,
    val simState: String,
    val networkType: String,
    val active: Boolean
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("slotIndex", slotIndex)
        put("displayName", displayName)
        put("carrierName", carrierName)
        put("simState", simState)
        put("networkType", networkType)
        put("active", active)
    }
}

data class TodayStatsTelemetry(
    val total: Int,
    val success: Int,
    val failed: Int,
    val lastSuccessAt: Long?
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("total", total)
        put("success", success)
        put("failed", failed)
        if (lastSuccessAt != null) {
            put("lastSuccessAt", lastSuccessAt)
        } else {
            put("lastSuccessAt", JSONObject.NULL)
        }
    }
}

data class HealthTelemetry(
    val tripleCaptureActive: Boolean,
    val notificationListenerEnabled: Boolean,
    val ignoringBatteryOptimizations: Boolean,
    val screenOffKeepAlive: Boolean,
    val isPowerSaveMode: Boolean,
    val enabledChannelCount: Int,
    val warnings: List<String>
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("tripleCaptureActive", tripleCaptureActive)
        put("notificationListenerEnabled", notificationListenerEnabled)
        put("ignoringBatteryOptimizations", ignoringBatteryOptimizations)
        put("screenOffKeepAlive", screenOffKeepAlive)
        put("isPowerSaveMode", isPowerSaveMode)
        put("enabledChannelCount", enabledChannelCount)
        put("warnings", JSONArray(warnings))
    }
}

data class DeviceTelemetry(
    val deviceId: String,
    val deviceAlias: String,
    val model: String,
    val appVersion: String,
    val masterEnabled: Boolean,
    val serviceRunning: Boolean,
    val uptimeSeconds: Long,
    val battery: BatteryTelemetry,
    val network: NetworkTelemetry,
    val sims: List<SimTelemetry>,
    val todayStats: TodayStatsTelemetry,
    val health: HealthTelemetry
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("deviceId", deviceId)
        put("deviceAlias", deviceAlias)
        put("model", model)
        put("appVersion", appVersion)
        put("masterEnabled", masterEnabled)
        put("serviceRunning", serviceRunning)
        put("uptimeSeconds", uptimeSeconds)
        put("battery", battery.toJson())
        put("network", network.toJson())
        put("sims", JSONArray().apply { sims.forEach { put(it.toJson()) } })
        put("todayStats", todayStats.toJson())
        put("health", health.toJson())
    }
}

class TelemetryCollector(
    private val repository: RelayRepository,
    private val deviceHealthProvider: DeviceHealthProvider,
    private val deviceIdProvider: () -> String,
    private val appVersion: String,
    private val serviceStartedAtProvider: () -> Long = { RelayForegroundService.serviceStartedAtMs },
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    fun collect(): DeviceTelemetry {
        val now = clock()
        val settings = repository.settings.value
        val stats = repository.stats.value
        val health = deviceHealthProvider.checkHealth()
        val network = deviceHealthProvider.readNetworkSnapshot()

        val startedAt = serviceStartedAtProvider()
        val uptimeSeconds = if (health.serviceRunning && startedAt > 0L) {
            ((now - startedAt) / 1000L).coerceAtLeast(0L)
        } else {
            0L
        }

        val batteryTemp = health.battery.temperatureCelsius?.let { raw ->
            (raw * 10f).roundToInt() / 10.0
        }

        val sims = buildSimTelemetry(health.simSlots, settings)
        val warnings = buildWarnings(settings, health, stats.todayFailed)
        val tripleCaptureActive = health.serviceRunning &&
            settings.masterEnabled &&
            health.notificationListenerEnabled

        return DeviceTelemetry(
            deviceId = deviceIdProvider(),
            deviceAlias = settings.deviceAlias.trim().ifBlank { AppSettings.DEFAULT_DEVICE_ALIAS },
            model = formatDeviceModel(health.manufacturer, health.model),
            appVersion = appVersion,
            masterEnabled = settings.masterEnabled,
            serviceRunning = health.serviceRunning,
            uptimeSeconds = uptimeSeconds,
            battery = BatteryTelemetry(
                levelPercent = health.battery.levelPercent,
                isCharging = health.battery.isCharging,
                chargingSource = health.battery.chargingSource,
                temperatureCelsius = batteryTemp
            ),
            network = NetworkTelemetry(
                type = network.type,
                connected = network.connected
            ),
            sims = sims,
            todayStats = TodayStatsTelemetry(
                total = stats.todayTotal,
                success = stats.todaySuccess,
                failed = stats.todayFailed,
                lastSuccessAt = stats.lastSuccessAt
            ),
            health = HealthTelemetry(
                tripleCaptureActive = tripleCaptureActive,
                notificationListenerEnabled = health.notificationListenerEnabled,
                ignoringBatteryOptimizations = health.ignoringBatteryOptimizations,
                screenOffKeepAlive = settings.screenOffKeepAlive,
                isPowerSaveMode = health.isPowerSaveMode,
                enabledChannelCount = stats.enabledChannelCount,
                warnings = warnings
            )
        )
    }

    private fun buildSimTelemetry(
        activeSlots: List<SimSlotInfo>,
        settings: AppSettings
    ): List<SimTelemetry> {
        val result = mutableListOf<SimTelemetry>()
        val presentSlotIndices = mutableSetOf<Int>()

        for (slot in activeSlots) {
            presentSlotIndices.add(slot.slotIndex)
            val fallback = slot.carrierName.ifBlank { slot.displayName }
            result.add(
                SimTelemetry(
                    slotIndex = slot.slotIndex,
                    displayName = settings.formatSimDisplayName(slot.slotIndex, fallback),
                    carrierName = slot.carrierName,
                    simState = slot.simState.ifBlank { SimSlotInfo.SIM_STATE_UNKNOWN },
                    networkType = slot.networkType,
                    active = slot.active
                )
            )
        }

        if (ForwardRule.SIM_SLOT_1 !in presentSlotIndices && settings.sim1Alias.isNotBlank()) {
            result.add(
                SimTelemetry(
                    slotIndex = ForwardRule.SIM_SLOT_1,
                    displayName = settings.formatSimDisplayName(ForwardRule.SIM_SLOT_1),
                    carrierName = "",
                    simState = SimSlotInfo.SIM_STATE_ABSENT,
                    networkType = "",
                    active = false
                )
            )
        }

        if (ForwardRule.SIM_SLOT_2 !in presentSlotIndices && settings.sim2Alias.isNotBlank()) {
            result.add(
                SimTelemetry(
                    slotIndex = ForwardRule.SIM_SLOT_2,
                    displayName = settings.formatSimDisplayName(ForwardRule.SIM_SLOT_2),
                    carrierName = "",
                    simState = SimSlotInfo.SIM_STATE_ABSENT,
                    networkType = "",
                    active = false
                )
            )
        }

        return result.sortedBy { it.slotIndex }
    }

    private fun buildWarnings(
        settings: AppSettings,
        health: com.smsrelay.app.contracts.HealthReport,
        todayFailed: Int
    ): List<String> = buildList {
        if (!settings.masterEnabled) {
            add("监听总开关已暂停")
        } else if (!health.serviceRunning) {
            add("后台服务未运行")
        }
        if (health.permissions.any { it.required && !it.granted }) {
            add("缺少必要权限")
        }
        if (health.isPowerSaveMode) {
            add("省电模式已开")
        }
        if (!health.ignoringBatteryOptimizations) {
            add("未忽略电池优化")
        }
        if (!health.notificationListenerEnabled) {
            add("通知兜底未开启")
        }
        if (todayFailed > 0) {
            add("今日失败 $todayFailed 条")
        }
    }

    companion object {
        fun formatDeviceModel(manufacturer: String, model: String): String {
            val cleanManufacturer = manufacturer.trim()
            val cleanModel = model.trim()
            if (cleanModel.isEmpty()) return cleanManufacturer.ifEmpty { "Android" }
            if (cleanManufacturer.isEmpty() || cleanModel.startsWith(cleanManufacturer, ignoreCase = true)) {
                return cleanModel
            }
            return "$cleanManufacturer $cleanModel"
        }
    }
}
