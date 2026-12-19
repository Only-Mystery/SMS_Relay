package com.smsrelay.app.model

enum class ThemeMode(val displayName: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色");

    companion object {
        fun fromNameOrDefault(name: String?, default: ThemeMode = SYSTEM): ThemeMode {
            if (name.isNullOrBlank()) return default
            return entries.firstOrNull { it.name == name } ?: default
        }
    }
}

data class AppSettings(
    val deviceAlias: String = DEFAULT_DEVICE_ALIAS,
    val masterEnabled: Boolean = true,
    val captureSms: Boolean = true,
    val captureCalls: Boolean = true,
    val captureBattery: Boolean = true,
    val lowBatteryThreshold: Int = DEFAULT_LOW_BATTERY_THRESHOLD,
    val globalForwardEnabled: Boolean = true,
    val otpExtractEnabled: Boolean = true,
    val messageTemplate: String = DEFAULT_MESSAGE_TEMPLATE,
    val maxRetries: Int = DEFAULT_MAX_RETRIES,
    val dedupeWindowSeconds: Int = DEFAULT_DEDUPE_WINDOW_SECONDS,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val screenOffKeepAlive: Boolean = true,
    val sim1Alias: String = "",
    val sim2Alias: String = ""
) {
    fun simAliasForSlot(slotIndex: Int): String = when (slotIndex) {
        ForwardRule.SIM_SLOT_1 -> sim1Alias.trim()
        ForwardRule.SIM_SLOT_2 -> sim2Alias.trim()
        else -> ""
    }

    fun formatSimDisplayName(slotIndex: Int, fallbackLabel: String = ""): String {
        val custom = simAliasForSlot(slotIndex)
        if (custom.isNotEmpty()) return custom
        val fallback = fallbackLabel.trim()
        if (fallback.isNotEmpty()) return fallback
        return when (slotIndex) {
            ForwardRule.SIM_SLOT_1 -> "SIM 1"
            ForwardRule.SIM_SLOT_2 -> "SIM 2"
            else -> ""
        }
    }

    companion object {
        const val DEFAULT_DEVICE_ALIAS = "备用机"
        const val DEFAULT_LOW_BATTERY_THRESHOLD = 20
        const val DEFAULT_MAX_RETRIES = 3
        const val DEFAULT_DEDUPE_WINDOW_SECONDS = 5
        const val DEFAULT_MESSAGE_TEMPLATE =
            "[{device}] {event}\n来源：{sender}\n卡槽：{sim}\n内容：{content}\n时间：{time}"
    }
}
