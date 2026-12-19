package com.smsrelay.app.contracts

import android.content.Context

data class PermissionStatus(
    val key: String,
    val label: String,
    val description: String,
    val granted: Boolean,
    val required: Boolean = true
)

data class SimSlotInfo(
    val slotIndex: Int,
    val subscriptionId: Int,
    val carrierName: String,
    val displayName: String,
    val number: String = ""
)

data class BatterySnapshot(
    val levelPercent: Int,
    val isCharging: Boolean,
    val chargingSource: String = "",
    val temperatureCelsius: Float? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

data class HealthReport(
    val permissions: List<PermissionStatus>,
    val ignoringBatteryOptimizations: Boolean,
    val notificationsEnabled: Boolean,
    val serviceRunning: Boolean,
    val simSlots: List<SimSlotInfo>,
    val battery: BatterySnapshot,
    val isHuaweiOrHonor: Boolean,
    val manufacturer: String,
    val model: String,
    val androidVersion: String,
    val checkedAt: Long = System.currentTimeMillis(),
    val notificationListenerEnabled: Boolean = false,
    val isPowerSaveMode: Boolean = false
)

interface DeviceHealthProvider {
    fun checkHealth(): HealthReport
    fun readSimSlots(): List<SimSlotInfo>
    fun readBatterySnapshot(): BatterySnapshot
    fun openHuaweiStartupManager(context: Context): Boolean
    fun openBatteryOptimizationSettings(context: Context): Boolean
    fun openNotificationListenerSettings(context: Context): Boolean
    fun openPowerSettings(context: Context): Boolean
}
