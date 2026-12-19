package com.smsrelay.app.model

enum class EventType(val displayName: String) {
    SMS("短信"),
    CALL_INCOMING("来电"),
    CALL_MISSED("未接来电"),
    BATTERY_LOW("低电量"),
    BATTERY_CHARGING("开始充电"),
    BATTERY_DISCHARGING("停止充电"),
    TEST("测试消息");

    companion object {
        fun fromNameOrDefault(name: String?, default: EventType = SMS): EventType {
            if (name.isNullOrBlank()) return default
            return entries.firstOrNull { it.name == name } ?: default
        }
    }
}
