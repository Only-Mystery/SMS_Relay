package com.smsrelay.app.model

enum class TelegramParseMode(val wireValue: String) {
    HTML("HTML"),
    MARKDOWN_V2("MarkdownV2"),
    PLAIN("PLAIN");

    companion object {
        fun fromValue(value: String?): TelegramParseMode =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) || it.wireValue.equals(value, ignoreCase = true) }
                ?: HTML
    }
}

enum class ProxyType(val wireValue: String) {
    NONE("NONE"),
    HTTP("HTTP"),
    SOCKS("SOCKS");

    companion object {
        fun fromValue(value: String?): ProxyType =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) || it.wireValue.equals(value, ignoreCase = true) }
                ?: NONE
    }
}

enum class WeComBotMsgType(val wireValue: String) {
    MARKDOWN("markdown"),
    TEXT("text");

    companion object {
        fun fromValue(value: String?): WeComBotMsgType =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) || it.wireValue.equals(value, ignoreCase = true) }
                ?: MARKDOWN
    }
}

enum class FeishuBotMsgType(val wireValue: String) {
    INTERACTIVE("interactive"),
    TEXT("text");

    companion object {
        fun fromValue(value: String?): FeishuBotMsgType =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) || it.wireValue.equals(value, ignoreCase = true) }
                ?: INTERACTIVE
    }
}

enum class HttpMethod(val wireValue: String) {
    POST("POST"),
    GET("GET");

    companion object {
        fun fromValue(value: String?): HttpMethod =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) || it.wireValue.equals(value, ignoreCase = true) }
                ?: POST
    }
}

sealed interface ChannelPayload {
    val channelType: ChannelType

    data class Telegram(
        val botToken: String = "",
        val chatId: String = "",
        val parseMode: TelegramParseMode = TelegramParseMode.HTML,
        val apiBaseUrl: String = DEFAULT_API_BASE_URL,
        val proxyType: ProxyType = ProxyType.NONE,
        val proxyHost: String = "",
        val proxyPort: Int = 0,
        val proxyUsername: String = "",
        val proxyPassword: String = "",
        val disableNotification: Boolean = false
    ) : ChannelPayload {
        override val channelType: ChannelType get() = ChannelType.TELEGRAM

        companion object {
            const val DEFAULT_API_BASE_URL = "https://api.telegram.org"
        }
    }

    data class WeComApp(
        val corpId: String = "",
        val agentId: String = "",
        val corpSecret: String = "",
        val toUser: String = DEFAULT_TO_USER,
        val apiBaseUrl: String = DEFAULT_API_BASE_URL,
        val pingEnabled: Boolean = false,
        val bridgeWsUrl: String = "",
        val bridgeSecret: String = ""
    ) : ChannelPayload {
        override val channelType: ChannelType get() = ChannelType.WECOM_APP

        fun resolveBridgeWsUrl(): String {
            val explicit = bridgeWsUrl.trim().trimEnd('/')
            if (explicit.isNotEmpty()) {
                val explicitHost = try {
                    java.net.URI(explicit).host
                } catch (_: Exception) {
                    null
                }
                if (explicitHost != null && explicitHost.equals(OFFICIAL_WECOM_HOST, ignoreCase = true)) {
                    return ""
                }
                return explicit
            }
            val base = apiBaseUrl.trim().trimEnd('/')
            if (base.isEmpty() || base.equals(DEFAULT_API_BASE_URL, ignoreCase = true)) {
                return ""
            }
            return try {
                val uri = java.net.URI(base)
                val scheme = uri.scheme?.lowercase() ?: return ""
                val host = uri.host?.takeIf { it.isNotBlank() } ?: return ""
                if (host.equals(OFFICIAL_WECOM_HOST, ignoreCase = true)) {
                    return ""
                }
                val wsScheme = when (scheme) {
                    "https", "wss" -> "wss"
                    "http", "ws" -> "ws"
                    else -> return ""
                }
                val portPart = if (uri.port != -1) ":${uri.port}" else ""
                "$wsScheme://$host$portPart/ws"
            } catch (_: Exception) {
                ""
            }
        }

        companion object {
            const val DEFAULT_TO_USER = "@all"
            const val DEFAULT_API_BASE_URL = "https://qyapi.weixin.qq.com"
            private const val OFFICIAL_WECOM_HOST = "qyapi.weixin.qq.com"
        }
    }

    data class WeComBot(
        val webhookUrl: String = "",
        val msgType: WeComBotMsgType = WeComBotMsgType.MARKDOWN
    ) : ChannelPayload {
        override val channelType: ChannelType get() = ChannelType.WECOM_BOT
    }

    data class FeishuBot(
        val webhookUrl: String = "",
        val signSecret: String = "",
        val msgType: FeishuBotMsgType = FeishuBotMsgType.INTERACTIVE
    ) : ChannelPayload {
        override val channelType: ChannelType get() = ChannelType.FEISHU_BOT
    }

    data class GenericWebhook(
        val url: String = "",
        val method: HttpMethod = HttpMethod.POST,
        val headersJson: String = "{}",
        val bodyTemplate: String = DEFAULT_BODY_TEMPLATE
    ) : ChannelPayload {
        override val channelType: ChannelType get() = ChannelType.GENERIC_WEBHOOK

        companion object {
            const val DEFAULT_BODY_TEMPLATE =
                """{"title":"{title}","content":"{content}","sender":"{sender}","otp":"{otp}","sim":"{sim}","device":"{device}","event":"{event}","time":"{time}"}"""
        }
    }
}

data class ChannelConfig(
    val id: String,
    val name: String,
    val type: ChannelType,
    val enabled: Boolean = true,
    val payload: ChannelPayload,
    val createdAt: Long = System.currentTimeMillis(),
    val lastTestSuccess: Boolean? = null,
    val lastTestLatencyMs: Long? = null,
    val lastTestMessage: String? = null,
    val lastTestAt: Long? = null
)
