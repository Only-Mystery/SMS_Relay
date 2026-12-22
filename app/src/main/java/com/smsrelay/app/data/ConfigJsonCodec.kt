package com.smsrelay.app.data

import com.smsrelay.app.model.AppSettings
import com.smsrelay.app.model.ChannelConfig
import com.smsrelay.app.model.ChannelDeliveryResult
import com.smsrelay.app.model.ChannelPayload
import com.smsrelay.app.model.ChannelType
import com.smsrelay.app.model.DeliveryStatus
import com.smsrelay.app.model.EventType
import com.smsrelay.app.model.FeishuBotMsgType
import com.smsrelay.app.model.ForwardRule
import com.smsrelay.app.model.HttpMethod
import com.smsrelay.app.model.MatchField
import com.smsrelay.app.model.MatchMode
import com.smsrelay.app.model.ProxyType
import com.smsrelay.app.model.TelegramParseMode
import com.smsrelay.app.model.ThemeMode
import com.smsrelay.app.model.WeComBotMsgType
import org.json.JSONArray
import org.json.JSONObject

data class ConfigBundle(
    val version: Int = ConfigJsonCodec.CURRENT_BUNDLE_VERSION,
    val exportedAt: Long = System.currentTimeMillis(),
    val channels: List<ChannelConfig> = emptyList(),
    val rules: List<ForwardRule> = emptyList(),
    val settings: AppSettings? = null
)

object ConfigJsonCodec {
    const val CURRENT_BUNDLE_VERSION = 1
    const val REDACTED_PLACEHOLDER = "***REDACTED***"

    private val SENSITIVE_HEADER_MARKERS = listOf(
        "authorization",
        "proxy-authorization",
        "cookie",
        "set-cookie",
        "token",
        "secret",
        "api-key",
        "apikey",
        "x-api-key",
        "signature",
        "sign",
        "password",
        "bearer"
    )

    fun isRedactedValue(value: String?): Boolean = value == REDACTED_PLACEHOLDER

    fun encodePayload(payload: ChannelPayload, redactSecrets: Boolean = false): String =
        payloadToJson(payload, redactSecrets).toString()

    fun decodePayload(type: ChannelType, json: String): ChannelPayload {
        if (json.isBlank()) return defaultPayloadFor(type)
        return payloadFromJson(type, JSONObject(json))
    }

    fun payloadToJson(payload: ChannelPayload, redactSecrets: Boolean = false): JSONObject {
        val obj = JSONObject()
        when (payload) {
            is ChannelPayload.Telegram -> {
                obj.put("botToken", maybeRedact(payload.botToken, redactSecrets))
                obj.put("chatId", payload.chatId)
                obj.put("parseMode", payload.parseMode.name)
                obj.put("apiBaseUrl", payload.apiBaseUrl)
                obj.put("proxyType", payload.proxyType.name)
                obj.put("proxyHost", payload.proxyHost)
                obj.put("proxyPort", payload.proxyPort)
                obj.put("proxyUsername", payload.proxyUsername)
                obj.put("proxyPassword", maybeRedact(payload.proxyPassword, redactSecrets))
                obj.put("disableNotification", payload.disableNotification)
            }

            is ChannelPayload.WeComApp -> {
                obj.put("corpId", payload.corpId)
                obj.put("agentId", payload.agentId)
                obj.put("corpSecret", maybeRedact(payload.corpSecret, redactSecrets))
                obj.put("toUser", payload.toUser)
                obj.put("apiBaseUrl", payload.apiBaseUrl)
                obj.put("pingEnabled", payload.pingEnabled)
                obj.put("bridgeWsUrl", payload.bridgeWsUrl)
                obj.put("bridgeSecret", maybeRedact(payload.bridgeSecret, redactSecrets))
            }

            is ChannelPayload.WeComBot -> {
                obj.put("webhookUrl", payload.webhookUrl)
                obj.put("msgType", payload.msgType.name)
            }

            is ChannelPayload.FeishuBot -> {
                obj.put("webhookUrl", payload.webhookUrl)
                obj.put("signSecret", maybeRedact(payload.signSecret, redactSecrets))
                obj.put("msgType", payload.msgType.name)
            }

            is ChannelPayload.GenericWebhook -> {
                obj.put("url", payload.url)
                obj.put("method", payload.method.name)
                obj.put(
                    "headersJson",
                    if (redactSecrets) redactHeadersJson(payload.headersJson) else payload.headersJson
                )
                obj.put("bodyTemplate", payload.bodyTemplate)
            }
        }
        return obj
    }

    fun payloadFromJson(type: ChannelType, obj: JSONObject): ChannelPayload = when (type) {
        ChannelType.TELEGRAM -> ChannelPayload.Telegram(
            botToken = obj.optCleanString("botToken"),
            chatId = obj.optCleanString("chatId"),
            parseMode = TelegramParseMode.fromValue(obj.optStringOrNull("parseMode")),
            apiBaseUrl = obj.optCleanString("apiBaseUrl", ChannelPayload.Telegram.DEFAULT_API_BASE_URL)
                .ifBlank { ChannelPayload.Telegram.DEFAULT_API_BASE_URL },
            proxyType = ProxyType.fromValue(obj.optStringOrNull("proxyType")),
            proxyHost = obj.optCleanString("proxyHost"),
            proxyPort = obj.optInt("proxyPort", 0),
            proxyUsername = obj.optCleanString("proxyUsername"),
            proxyPassword = obj.optCleanString("proxyPassword"),
            disableNotification = obj.optBoolean("disableNotification", false)
        )

        ChannelType.WECOM_APP -> ChannelPayload.WeComApp(
            corpId = obj.optCleanString("corpId"),
            agentId = obj.optCleanString("agentId"),
            corpSecret = obj.optCleanString("corpSecret"),
            toUser = obj.optCleanString("toUser", ChannelPayload.WeComApp.DEFAULT_TO_USER)
                .ifBlank { ChannelPayload.WeComApp.DEFAULT_TO_USER },
            apiBaseUrl = obj.optCleanString("apiBaseUrl", ChannelPayload.WeComApp.DEFAULT_API_BASE_URL)
                .ifBlank { ChannelPayload.WeComApp.DEFAULT_API_BASE_URL },
            pingEnabled = obj.optBoolean("pingEnabled", false),
            bridgeWsUrl = obj.optCleanString("bridgeWsUrl"),
            bridgeSecret = obj.optCleanString("bridgeSecret")
        )

        ChannelType.WECOM_BOT -> ChannelPayload.WeComBot(
            webhookUrl = obj.optCleanString("webhookUrl"),
            msgType = WeComBotMsgType.fromValue(obj.optStringOrNull("msgType"))
        )

        ChannelType.FEISHU_BOT -> ChannelPayload.FeishuBot(
            webhookUrl = obj.optCleanString("webhookUrl"),
            signSecret = obj.optCleanString("signSecret"),
            msgType = FeishuBotMsgType.fromValue(obj.optStringOrNull("msgType"))
        )

        ChannelType.GENERIC_WEBHOOK -> ChannelPayload.GenericWebhook(
            url = obj.optCleanString("url"),
            method = HttpMethod.fromValue(obj.optStringOrNull("method")),
            headersJson = obj.optCleanString("headersJson", "{}").ifBlank { "{}" },
            bodyTemplate = obj.optCleanString(
                "bodyTemplate",
                ChannelPayload.GenericWebhook.DEFAULT_BODY_TEMPLATE
            )
        )
    }

    fun restoreRedactedSecrets(incoming: ChannelPayload, existing: ChannelPayload?): ChannelPayload {
        if (existing == null || incoming.channelType != existing.channelType) return incoming
        return when {
            incoming is ChannelPayload.Telegram && existing is ChannelPayload.Telegram -> incoming.copy(
                botToken = if (isRedactedValue(incoming.botToken)) existing.botToken else incoming.botToken,
                proxyPassword = if (isRedactedValue(incoming.proxyPassword)) existing.proxyPassword else incoming.proxyPassword
            )

            incoming is ChannelPayload.WeComApp && existing is ChannelPayload.WeComApp -> incoming.copy(
                corpSecret = if (isRedactedValue(incoming.corpSecret)) existing.corpSecret else incoming.corpSecret,
                bridgeSecret = if (isRedactedValue(incoming.bridgeSecret)) existing.bridgeSecret else incoming.bridgeSecret
            )

            incoming is ChannelPayload.FeishuBot && existing is ChannelPayload.FeishuBot -> incoming.copy(
                signSecret = if (isRedactedValue(incoming.signSecret)) existing.signSecret else incoming.signSecret
            )

            incoming is ChannelPayload.GenericWebhook && existing is ChannelPayload.GenericWebhook -> incoming.copy(
                headersJson = restoreRedactedHeadersJson(incoming.headersJson, existing.headersJson)
            )

            else -> incoming
        }
    }

    fun redactHeadersJson(headersJson: String): String {
        if (headersJson.isBlank()) return "{}"
        return try {
            val source = JSONObject(headersJson)
            val result = JSONObject()
            val keys = source.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val value = if (source.isNull(key)) "" else source.optString(key, "")
                if (isSensitiveHeaderName(key) && value.isNotBlank()) {
                    result.put(key, REDACTED_PLACEHOLDER)
                } else {
                    result.put(key, source.get(key))
                }
            }
            result.toString()
        } catch (_: Exception) {
            "{}"
        }
    }

    private fun restoreRedactedHeadersJson(incomingJson: String, existingJson: String): String {
        return try {
            val incoming = JSONObject(incomingJson.ifBlank { "{}" })
            val existing = JSONObject(existingJson.ifBlank { "{}" })
            val keys = incoming.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val value = incoming.optStringOrNull(key)
                if (isRedactedValue(value) && existing.has(key) && !existing.isNull(key)) {
                    incoming.put(key, existing.get(key))
                }
            }
            incoming.toString()
        } catch (_: Exception) {
            incomingJson
        }
    }

    private fun isSensitiveHeaderName(headerName: String): Boolean {
        val normalized = headerName.trim().lowercase()
        return SENSITIVE_HEADER_MARKERS.any { normalized.contains(it) }
    }

    private fun maybeRedact(value: String, redactSecrets: Boolean): String =
        if (redactSecrets && value.isNotBlank()) REDACTED_PLACEHOLDER else value

    fun encodeDeliveries(deliveries: List<ChannelDeliveryResult>): String {
        val arr = JSONArray()
        deliveries.forEach { delivery ->
            val obj = JSONObject()
            obj.put("channelId", delivery.channelId)
            obj.put("channelName", delivery.channelName)
            obj.put("channelType", delivery.channelType.name)
            obj.put("status", delivery.status.name)
            obj.put("latencyMs", delivery.latencyMs)
            if (delivery.httpCode != null) {
                obj.put("httpCode", delivery.httpCode)
            } else {
                obj.put("httpCode", JSONObject.NULL)
            }
            if (delivery.errorMessage != null) {
                obj.put("errorMessage", delivery.errorMessage)
            } else {
                obj.put("errorMessage", JSONObject.NULL)
            }
            obj.put("attemptCount", delivery.attemptCount)
            obj.put("timestamp", delivery.timestamp)
            arr.put(obj)
        }
        return arr.toString()
    }

    fun decodeDeliveries(json: String): List<ChannelDeliveryResult> {
        if (json.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(
                        ChannelDeliveryResult(
                            channelId = obj.optCleanString("channelId"),
                            channelName = obj.optCleanString("channelName"),
                            channelType = ChannelType.fromNameOrDefault(obj.optStringOrNull("channelType")),
                            status = DeliveryStatus.fromNameOrDefault(obj.optStringOrNull("status")),
                            latencyMs = obj.optLong("latencyMs", 0L),
                            httpCode = obj.optIntOrNull("httpCode"),
                            errorMessage = obj.optStringOrNull("errorMessage"),
                            attemptCount = obj.optInt("attemptCount", 1),
                            timestamp = obj.optLong("timestamp", 0L)
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun encodeChannel(channel: ChannelConfig, redactSecrets: Boolean = false): JSONObject {
        val obj = JSONObject()
        obj.put("id", channel.id)
        obj.put("name", channel.name)
        obj.put("type", channel.type.name)
        obj.put("enabled", channel.enabled)
        obj.put("payload", payloadToJson(channel.payload, redactSecrets))
        obj.put("createdAt", channel.createdAt)
        if (channel.lastTestSuccess != null) obj.put("lastTestSuccess", channel.lastTestSuccess)
        if (channel.lastTestLatencyMs != null) obj.put("lastTestLatencyMs", channel.lastTestLatencyMs)
        if (channel.lastTestMessage != null) obj.put("lastTestMessage", channel.lastTestMessage)
        if (channel.lastTestAt != null) obj.put("lastTestAt", channel.lastTestAt)
        return obj
    }

    fun decodeChannel(obj: JSONObject): ChannelConfig {
        val type = ChannelType.fromNameOrDefault(obj.optStringOrNull("type"))
        val payloadObj = obj.optJSONObject("payload") ?: run {
            val raw = obj.optStringOrNull("payloadJson")
            if (!raw.isNullOrBlank()) JSONObject(raw) else JSONObject()
        }
        return ChannelConfig(
            id = obj.optCleanString("id"),
            name = obj.optCleanString("name"),
            type = type,
            enabled = obj.optBoolean("enabled", true),
            payload = payloadFromJson(type, payloadObj),
            createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
            lastTestSuccess = obj.optBooleanOrNull("lastTestSuccess"),
            lastTestLatencyMs = obj.optLongOrNull("lastTestLatencyMs"),
            lastTestMessage = obj.optStringOrNull("lastTestMessage"),
            lastTestAt = obj.optLongOrNull("lastTestAt")
        )
    }

    fun encodeRule(rule: ForwardRule): JSONObject {
        val obj = JSONObject()
        obj.put("id", rule.id)
        obj.put("name", rule.name)
        obj.put("enabled", rule.enabled)
        obj.put("eventTypes", JSONArray(rule.eventTypes.map { it.name }))
        obj.put("simSlotFilter", rule.simSlotFilter)
        obj.put("matchMode", rule.matchMode.name)
        obj.put("matchField", rule.matchField.name)
        obj.put("pattern", rule.pattern)
        obj.put("isRegex", rule.isRegex)
        obj.put("targetChannelIds", JSONArray(rule.targetChannelIds.toList()))
        obj.put("priority", rule.priority)
        return obj
    }

    fun decodeRule(obj: JSONObject): ForwardRule {
        val eventTypesArr = obj.optJSONArray("eventTypes")
        val eventTypes = if (eventTypesArr != null) {
            buildSet {
                for (i in 0 until eventTypesArr.length()) {
                    val raw = eventTypesArr.optString(i)
                    if (raw.isNotBlank()) add(EventType.fromNameOrDefault(raw))
                }
            }
        } else {
            setOf(EventType.SMS)
        }
        val targetArr = obj.optJSONArray("targetChannelIds")
        val targetIds = if (targetArr != null) {
            buildSet {
                for (i in 0 until targetArr.length()) {
                    val raw = targetArr.optString(i)
                    if (raw.isNotBlank()) add(raw)
                }
            }
        } else {
            emptySet()
        }
        return ForwardRule(
            id = obj.optCleanString("id"),
            name = obj.optCleanString("name"),
            enabled = obj.optBoolean("enabled", true),
            eventTypes = eventTypes,
            simSlotFilter = obj.optInt("simSlotFilter", ForwardRule.SIM_SLOT_ALL),
            matchMode = MatchMode.fromNameOrDefault(obj.optStringOrNull("matchMode")),
            matchField = MatchField.fromNameOrDefault(obj.optStringOrNull("matchField")),
            pattern = obj.optCleanString("pattern"),
            isRegex = obj.optBoolean("isRegex", false),
            targetChannelIds = targetIds,
            priority = obj.optInt("priority", 0)
        )
    }

    fun encodeSettings(settings: AppSettings): JSONObject {
        val obj = JSONObject()
        obj.put("deviceAlias", settings.deviceAlias)
        obj.put("masterEnabled", settings.masterEnabled)
        obj.put("captureSms", settings.captureSms)
        obj.put("captureCalls", settings.captureCalls)
        obj.put("captureBattery", settings.captureBattery)
        obj.put("lowBatteryThreshold", settings.lowBatteryThreshold)
        obj.put("globalForwardEnabled", settings.globalForwardEnabled)
        obj.put("otpExtractEnabled", settings.otpExtractEnabled)
        obj.put("messageTemplate", settings.messageTemplate)
        obj.put("maxRetries", settings.maxRetries)
        obj.put("dedupeWindowSeconds", settings.dedupeWindowSeconds)
        obj.put("themeMode", settings.themeMode.name)
        obj.put("screenOffKeepAlive", settings.screenOffKeepAlive)
        obj.put("sim1Alias", settings.sim1Alias)
        obj.put("sim2Alias", settings.sim2Alias)
        return obj
    }

    fun decodeSettings(obj: JSONObject): AppSettings = AppSettings(
        deviceAlias = obj.optCleanString("deviceAlias", AppSettings.DEFAULT_DEVICE_ALIAS)
            .ifBlank { AppSettings.DEFAULT_DEVICE_ALIAS },
        masterEnabled = obj.optBoolean("masterEnabled", true),
        captureSms = obj.optBoolean("captureSms", true),
        captureCalls = obj.optBoolean("captureCalls", true),
        captureBattery = obj.optBoolean("captureBattery", true),
        lowBatteryThreshold = obj.optInt("lowBatteryThreshold", AppSettings.DEFAULT_LOW_BATTERY_THRESHOLD)
            .coerceIn(5, 50),
        globalForwardEnabled = obj.optBoolean("globalForwardEnabled", true),
        otpExtractEnabled = obj.optBoolean("otpExtractEnabled", true),
        messageTemplate = obj.optCleanString("messageTemplate", AppSettings.DEFAULT_MESSAGE_TEMPLATE)
            .ifBlank { AppSettings.DEFAULT_MESSAGE_TEMPLATE },
        maxRetries = obj.optInt("maxRetries", AppSettings.DEFAULT_MAX_RETRIES).coerceIn(0, 6),
        dedupeWindowSeconds = obj.optInt("dedupeWindowSeconds", AppSettings.DEFAULT_DEDUPE_WINDOW_SECONDS)
            .coerceIn(0, 60),
        themeMode = ThemeMode.fromNameOrDefault(obj.optStringOrNull("themeMode")),
        screenOffKeepAlive = obj.optBoolean("screenOffKeepAlive", true),
        sim1Alias = obj.optCleanString("sim1Alias"),
        sim2Alias = obj.optCleanString("sim2Alias")
    )

    fun encodeBundle(bundle: ConfigBundle, redactSecrets: Boolean = false): String {
        val root = JSONObject()
        root.put("version", bundle.version)
        root.put("exportedAt", bundle.exportedAt)
        val channelsArr = JSONArray()
        bundle.channels.forEach { channelsArr.put(encodeChannel(it, redactSecrets)) }
        root.put("channels", channelsArr)
        val rulesArr = JSONArray()
        bundle.rules.forEach { rulesArr.put(encodeRule(it)) }
        root.put("rules", rulesArr)
        if (bundle.settings != null) {
            root.put("settings", encodeSettings(bundle.settings))
        }
        return root.toString(2)
    }

    fun decodeBundle(json: String): ConfigBundle {
        require(json.isNotBlank()) { "配置内容为空" }
        val root = JSONObject(json)
        val channelsArr = root.optJSONArray("channels")
        val channels = if (channelsArr != null) {
            buildList(channelsArr.length()) {
                for (i in 0 until channelsArr.length()) {
                    val obj = channelsArr.optJSONObject(i) ?: continue
                    val decoded = decodeChannel(obj)
                    if (decoded.id.isNotBlank() && decoded.name.isNotBlank()) {
                        add(decoded)
                    }
                }
            }
        } else {
            emptyList()
        }
        val rulesArr = root.optJSONArray("rules")
        val rules = if (rulesArr != null) {
            buildList(rulesArr.length()) {
                for (i in 0 until rulesArr.length()) {
                    val obj = rulesArr.optJSONObject(i) ?: continue
                    val decoded = decodeRule(obj)
                    if (decoded.id.isNotBlank() && decoded.name.isNotBlank()) {
                        add(decoded)
                    }
                }
            }
        } else {
            emptyList()
        }
        val settingsObj = root.optJSONObject("settings")
        val settings = settingsObj?.let { decodeSettings(it) }
        return ConfigBundle(
            version = root.optInt("version", CURRENT_BUNDLE_VERSION),
            exportedAt = root.optLong("exportedAt", 0L),
            channels = channels,
            rules = rules,
            settings = settings
        )
    }

    fun encodeEventTypes(eventTypes: Set<EventType>): String =
        JSONArray(eventTypes.map { it.name }).toString()

    fun decodeEventTypes(json: String): Set<EventType> {
        if (json.isBlank()) return emptySet()
        return try {
            val arr = JSONArray(json)
            buildSet {
                for (i in 0 until arr.length()) {
                    val name = arr.optString(i)
                    if (name.isNotBlank()) add(EventType.fromNameOrDefault(name))
                }
            }
        } catch (_: Exception) {
            emptySet()
        }
    }

    fun encodeStringCollection(items: Collection<String>): String =
        JSONArray(items.toList()).toString()

    fun decodeStringList(json: String): List<String> {
        if (json.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val value = arr.optString(i)
                    if (value.isNotBlank()) add(value)
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun decodeStringSet(json: String): Set<String> = decodeStringList(json).toSet()

    private fun defaultPayloadFor(type: ChannelType): ChannelPayload = when (type) {
        ChannelType.TELEGRAM -> ChannelPayload.Telegram()
        ChannelType.WECOM_APP -> ChannelPayload.WeComApp()
        ChannelType.WECOM_BOT -> ChannelPayload.WeComBot()
        ChannelType.FEISHU_BOT -> ChannelPayload.FeishuBot()
        ChannelType.GENERIC_WEBHOOK -> ChannelPayload.GenericWebhook()
    }

    private fun JSONObject.optStringOrNull(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key)
    }

    private fun JSONObject.optCleanString(key: String, default: String = ""): String =
        optStringOrNull(key) ?: default

    private fun JSONObject.optIntOrNull(key: String): Int? {
        if (!has(key) || isNull(key)) return null
        return optInt(key)
    }

    private fun JSONObject.optLongOrNull(key: String): Long? {
        if (!has(key) || isNull(key)) return null
        return optLong(key)
    }

    private fun JSONObject.optBooleanOrNull(key: String): Boolean? {
        if (!has(key) || isNull(key)) return null
        return optBoolean(key)
    }
}
