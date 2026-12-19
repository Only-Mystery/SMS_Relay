package com.smsrelay.app.model

enum class ChannelType(val displayName: String, val shortLabel: String) {
    TELEGRAM("Telegram 机器人", "Telegram"),
    WECOM_APP("企业微信应用", "企微应用"),
    WECOM_BOT("企业微信群机器人", "企微群"),
    FEISHU_BOT("飞书群机器人", "飞书"),
    GENERIC_WEBHOOK("通用 Webhook", "Webhook");

    companion object {
        fun fromNameOrDefault(name: String?, default: ChannelType = GENERIC_WEBHOOK): ChannelType {
            if (name.isNullOrBlank()) return default
            return entries.firstOrNull { it.name == name } ?: default
        }
    }
}
