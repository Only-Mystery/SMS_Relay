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
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigJsonCodecTest {

    @Test
    fun roundTripAllFiveChannelPayloads() {
        val payloads = listOf(
            ChannelPayload.Telegram(
                botToken = "123456:ABCDEF-token",
                chatId = "-10099887766",
                parseMode = TelegramParseMode.MARKDOWN_V2,
                apiBaseUrl = "https://tg-proxy.example.com",
                proxyType = ProxyType.SOCKS,
                proxyHost = "127.0.0.1",
                proxyPort = 10808,
                proxyUsername = "relayuser",
                proxyPassword = "super-secret-proxy-password",
                disableNotification = true
            ),
            ChannelPayload.WeComApp(
                corpId = "ww1234567890abcdef",
                agentId = "1000002",
                corpSecret = "wecom-corp-secret-xyz",
                toUser = "zhangsan|lisi",
                apiBaseUrl = "https://wecom-proxy.example.com",
                pingEnabled = true,
                bridgeWsUrl = "wss://bridge.example.com/ws",
                bridgeSecret = "bridge-secret-12345"
            ),
            ChannelPayload.WeComBot(
                webhookUrl = "https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=abc",
                msgType = WeComBotMsgType.TEXT
            ),
            ChannelPayload.FeishuBot(
                webhookUrl = "https://open.feishu.cn/open-apis/bot/v2/hook/xyz",
                signSecret = "feishu-hmac-secret",
                msgType = FeishuBotMsgType.INTERACTIVE
            ),
            ChannelPayload.GenericWebhook(
                url = "https://api.day.app/mykey",
                method = HttpMethod.POST,
                headersJson = """{"Content-Type":"application/json","Authorization":"Bearer abc123","X-Custom":"hello"}""",
                bodyTemplate = """{"title":"{title}","body":"{content}"}"""
            )
        )

        for (payload in payloads) {
            val encoded = ConfigJsonCodec.encodePayload(payload, redactSecrets = false)
            val decoded = ConfigJsonCodec.decodePayload(payload.channelType, encoded)
            assertEquals("Payload mismatch for ${payload.channelType}", payload, decoded)
        }
    }

    @Test
    fun roundTripDeliveriesWithNullables() {
        val deliveries = listOf(
            ChannelDeliveryResult(
                channelId = "ch-1",
                channelName = "主力 Telegram",
                channelType = ChannelType.TELEGRAM,
                status = DeliveryStatus.SUCCESS,
                latencyMs = 245L,
                httpCode = 200,
                errorMessage = null,
                attemptCount = 1,
                timestamp = 1700000000000L
            ),
            ChannelDeliveryResult(
                channelId = "ch-2",
                channelName = "备用 Webhook",
                channelType = ChannelType.GENERIC_WEBHOOK,
                status = DeliveryStatus.FAILED,
                latencyMs = 1200L,
                httpCode = null,
                errorMessage = "连接超时",
                attemptCount = 3,
                timestamp = 1700000001000L
            )
        )

        val encoded = ConfigJsonCodec.encodeDeliveries(deliveries)
        val decoded = ConfigJsonCodec.decodeDeliveries(encoded)

        assertEquals(deliveries, decoded)
        assertNull(decoded[0].errorMessage)
        assertNull(decoded[1].httpCode)
    }

    @Test
    fun decodeDeliveriesHandlesBlankAndInvalidJson() {
        assertTrue(ConfigJsonCodec.decodeDeliveries("").isEmpty())
        assertTrue(ConfigJsonCodec.decodeDeliveries("   ").isEmpty())
        assertTrue(ConfigJsonCodec.decodeDeliveries("{not valid json").isEmpty())
    }

    @Test
    fun roundTripRulesAndSettingsAndFullBundle() {
        val channels = listOf(
            ChannelConfig(
                id = "ch-tg",
                name = "Telegram",
                type = ChannelType.TELEGRAM,
                enabled = true,
                payload = ChannelPayload.Telegram(
                    botToken = "111:secret",
                    chatId = "222",
                    proxyType = ProxyType.HTTP,
                    proxyHost = "10.0.0.2",
                    proxyPort = 7890,
                    proxyPassword = "pw"
                ),
                createdAt = 100L,
                lastTestSuccess = true,
                lastTestLatencyMs = 180L,
                lastTestMessage = "测试成功",
                lastTestAt = 200L
            ),
            ChannelConfig(
                id = "ch-feishu",
                name = "飞书提醒",
                type = ChannelType.FEISHU_BOT,
                enabled = false,
                payload = ChannelPayload.FeishuBot(
                    webhookUrl = "https://open.feishu.cn/hook/1",
                    signSecret = "fs-secret"
                ),
                createdAt = 150L
            )
        )
        val rules = listOf(
            ForwardRule(
                id = "r-1",
                name = "银行验证码",
                enabled = true,
                eventTypes = setOf(EventType.SMS, EventType.CALL_MISSED),
                simSlotFilter = ForwardRule.SIM_SLOT_1,
                matchMode = MatchMode.WHITELIST,
                matchField = MatchField.BOTH,
                pattern = "验证码|95555",
                isRegex = true,
                targetChannelIds = setOf("ch-tg", "ch-feishu"),
                priority = 10
            )
        )
        val settings = AppSettings(
            deviceAlias = "Mate30 备用机",
            masterEnabled = true,
            captureSms = true,
            captureCalls = false,
            captureBattery = true,
            lowBatteryThreshold = 15,
            globalForwardEnabled = false,
            otpExtractEnabled = true,
            messageTemplate = "[{device}] {otp} {content}",
            maxRetries = 4,
            dedupeWindowSeconds = 8,
            themeMode = ThemeMode.DARK,
            screenOffKeepAlive = false,
            sim1Alias = "主卡-工作",
            sim2Alias = "副卡-银行"
        )

        val bundle = ConfigBundle(
            version = 1,
            exportedAt = 1700001234567L,
            channels = channels,
            rules = rules,
            settings = settings
        )

        val json = ConfigJsonCodec.encodeBundle(bundle, redactSecrets = false)
        val decoded = ConfigJsonCodec.decodeBundle(json)

        assertEquals(bundle.version, decoded.version)
        assertEquals(bundle.exportedAt, decoded.exportedAt)
        assertEquals(bundle.channels, decoded.channels)
        assertEquals(bundle.rules, decoded.rules)
        assertEquals(bundle.settings, decoded.settings)
    }

    @Test
    fun decodeSettingsDefaultsScreenOffKeepAliveToTrueWhenMissing() {
        val legacyJson = JSONObject()
            .put("deviceAlias", "老设备")
            .put("masterEnabled", true)
        val decoded = ConfigJsonCodec.decodeSettings(legacyJson)
        assertTrue(decoded.screenOffKeepAlive)
        assertEquals("", decoded.sim1Alias)
        assertEquals("", decoded.sim2Alias)
    }

    @Test
    fun redactSecretsMasksSensitiveFieldsAndPreservesNonSensitiveFields() {
        val channels = listOf(
            ChannelConfig(
                id = "ch-tg",
                name = "TG",
                type = ChannelType.TELEGRAM,
                payload = ChannelPayload.Telegram(
                    botToken = "999:TOP_SECRET",
                    chatId = "12345",
                    apiBaseUrl = "https://proxy.tg.local",
                    proxyType = ProxyType.HTTP,
                    proxyHost = "127.0.0.1",
                    proxyPort = 7890,
                    proxyUsername = "user1",
                    proxyPassword = "my-proxy-password"
                )
            ),
            ChannelConfig(
                id = "ch-wecom",
                name = "WeCom",
                type = ChannelType.WECOM_APP,
                payload = ChannelPayload.WeComApp(
                    corpId = "ww123",
                    agentId = "1000001",
                    corpSecret = "wecom-top-secret",
                    toUser = "@all",
                    apiBaseUrl = "https://wecom-proxy.example.com",
                    pingEnabled = true,
                    bridgeWsUrl = "wss://wecom-proxy.example.com/ws",
                    bridgeSecret = "bridge-top-secret"
                )
            ),
            ChannelConfig(
                id = "ch-feishu",
                name = "Feishu",
                type = ChannelType.FEISHU_BOT,
                payload = ChannelPayload.FeishuBot(
                    webhookUrl = "https://open.feishu.cn/hook/test",
                    signSecret = "feishu-top-secret"
                )
            ),
            ChannelConfig(
                id = "ch-hook",
                name = "Webhook",
                type = ChannelType.GENERIC_WEBHOOK,
                payload = ChannelPayload.GenericWebhook(
                    url = "https://example.com/hook",
                    headersJson = """{"Content-Type":"application/json","Authorization":"Bearer secret-jwt","Cookie":"sid=xyz","X-Auth-Token":"tok123","X-Trace-Id":"trace-1"}"""
                )
            )
        )

        val redactedJson = ConfigJsonCodec.encodeBundle(
            ConfigBundle(channels = channels),
            redactSecrets = true
        )
        assertFalse(redactedJson.contains("999:TOP_SECRET"))
        assertFalse(redactedJson.contains("my-proxy-password"))
        assertFalse(redactedJson.contains("wecom-top-secret"))
        assertFalse(redactedJson.contains("bridge-top-secret"))
        assertFalse(redactedJson.contains("feishu-top-secret"))
        assertFalse(redactedJson.contains("Bearer secret-jwt"))
        assertFalse(redactedJson.contains("sid=xyz"))
        assertFalse(redactedJson.contains("tok123"))

        val decoded = ConfigJsonCodec.decodeBundle(redactedJson)
        val tg = decoded.channels[0].payload as ChannelPayload.Telegram
        assertEquals(ConfigJsonCodec.REDACTED_PLACEHOLDER, tg.botToken)
        assertEquals(ConfigJsonCodec.REDACTED_PLACEHOLDER, tg.proxyPassword)
        assertEquals("12345", tg.chatId)
        assertEquals("https://proxy.tg.local", tg.apiBaseUrl)
        assertEquals("user1", tg.proxyUsername)

        val wecom = decoded.channels[1].payload as ChannelPayload.WeComApp
        assertEquals(ConfigJsonCodec.REDACTED_PLACEHOLDER, wecom.corpSecret)
        assertEquals(ConfigJsonCodec.REDACTED_PLACEHOLDER, wecom.bridgeSecret)
        assertEquals("ww123", wecom.corpId)
        assertTrue(wecom.pingEnabled)
        assertEquals("wss://wecom-proxy.example.com/ws", wecom.bridgeWsUrl)

        val feishu = decoded.channels[2].payload as ChannelPayload.FeishuBot
        assertEquals(ConfigJsonCodec.REDACTED_PLACEHOLDER, feishu.signSecret)
        assertEquals("https://open.feishu.cn/hook/test", feishu.webhookUrl)

        val hook = decoded.channels[3].payload as ChannelPayload.GenericWebhook
        val headers = JSONObject(hook.headersJson)
        assertEquals("application/json", headers.getString("Content-Type"))
        assertEquals("trace-1", headers.getString("X-Trace-Id"))
        assertEquals(ConfigJsonCodec.REDACTED_PLACEHOLDER, headers.getString("Authorization"))
        assertEquals(ConfigJsonCodec.REDACTED_PLACEHOLDER, headers.getString("Cookie"))
        assertEquals(ConfigJsonCodec.REDACTED_PLACEHOLDER, headers.getString("X-Auth-Token"))

        // Verify restoreRedactedSecrets preserves existing values on re-import.
        val restoredTg = ConfigJsonCodec.restoreRedactedSecrets(tg, channels[0].payload) as ChannelPayload.Telegram
        assertEquals("999:TOP_SECRET", restoredTg.botToken)
        assertEquals("my-proxy-password", restoredTg.proxyPassword)

        val restoredWeCom = ConfigJsonCodec.restoreRedactedSecrets(wecom, channels[1].payload) as ChannelPayload.WeComApp
        assertEquals("wecom-top-secret", restoredWeCom.corpSecret)
        assertEquals("bridge-top-secret", restoredWeCom.bridgeSecret)

        val restoredHook = ConfigJsonCodec.restoreRedactedSecrets(hook, channels[3].payload) as ChannelPayload.GenericWebhook
        val restoredHeaders = JSONObject(restoredHook.headersJson)
        assertEquals("Bearer secret-jwt", restoredHeaders.getString("Authorization"))
        assertEquals("sid=xyz", restoredHeaders.getString("Cookie"))
        assertEquals("tok123", restoredHeaders.getString("X-Auth-Token"))
        assertEquals("trace-1", restoredHeaders.getString("X-Trace-Id"))
    }

    @Test
    fun decodeLegacyWeComAppDefaultsPingFields() {
        val legacyJson = JSONObject()
            .put("corpId", "ww-legacy")
            .put("agentId", "1000009")
            .put("corpSecret", "legacy-secret")
            .put("toUser", "@all")
            .put("apiBaseUrl", "https://wecom.example.com")

        val decoded = ConfigJsonCodec.payloadFromJson(ChannelType.WECOM_APP, legacyJson) as ChannelPayload.WeComApp
        assertFalse(decoded.pingEnabled)
        assertEquals("", decoded.bridgeWsUrl)
        assertEquals("", decoded.bridgeSecret)
    }

    @Test
    fun weComAppResolveBridgeWsUrlHandlesExplicitDerivedAndOfficialHosts() {
        assertEquals(
            "wss://custom.bridge.example.com/ws",
            ChannelPayload.WeComApp(
                apiBaseUrl = "https://other.example.com",
                bridgeWsUrl = "  wss://custom.bridge.example.com/ws/  "
            ).resolveBridgeWsUrl()
        )
        assertEquals(
            "wss://wecom.example.com/ws",
            ChannelPayload.WeComApp(
                apiBaseUrl = "https://wecom.example.com/anything/path"
            ).resolveBridgeWsUrl()
        )
        assertEquals(
            "ws://192.168.1.10:8080/ws",
            ChannelPayload.WeComApp(
                apiBaseUrl = "http://192.168.1.10:8080"
            ).resolveBridgeWsUrl()
        )
        assertEquals(
            "ws://bridge.local:8787/ws",
            ChannelPayload.WeComApp(
                apiBaseUrl = "http://bridge.local:8787/proxy/"
            ).resolveBridgeWsUrl()
        )
        assertEquals(
            "",
            ChannelPayload.WeComApp(
                apiBaseUrl = ChannelPayload.WeComApp.DEFAULT_API_BASE_URL
            ).resolveBridgeWsUrl()
        )
        assertEquals(
            "",
            ChannelPayload.WeComApp(
                apiBaseUrl = "https://qyapi.weixin.qq.com/cgi-bin"
            ).resolveBridgeWsUrl()
        )
        assertEquals(
            "",
            ChannelPayload.WeComApp(
                apiBaseUrl = "https://wecom.example.com",
                bridgeWsUrl = "wss://qyapi.weixin.qq.com/ws"
            ).resolveBridgeWsUrl()
        )
        assertEquals(
            "",
            ChannelPayload.WeComApp(
                apiBaseUrl = ""
            ).resolveBridgeWsUrl()
        )
    }
}
