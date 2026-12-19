package com.smsrelay.app.domain

import com.smsrelay.app.model.AppSettings
import com.smsrelay.app.model.ChannelConfig
import com.smsrelay.app.model.ChannelPayload
import com.smsrelay.app.model.ChannelType
import com.smsrelay.app.model.EventType
import com.smsrelay.app.model.ForwardRule
import com.smsrelay.app.model.MatchField
import com.smsrelay.app.model.MatchMode
import com.smsrelay.app.model.RelayEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultRuleEngineTest {

    private val engine = DefaultRuleEngine()

    private val chTg = ChannelConfig(
        id = "tg",
        name = "Telegram",
        type = ChannelType.TELEGRAM,
        enabled = true,
        payload = ChannelPayload.Telegram(botToken = "t", chatId = "c")
    )
    private val chFeishu = ChannelConfig(
        id = "feishu",
        name = "Feishu",
        type = ChannelType.FEISHU_BOT,
        enabled = true,
        payload = ChannelPayload.FeishuBot(webhookUrl = "https://example.com")
    )
    private val chDisabled = ChannelConfig(
        id = "off",
        name = "Disabled",
        type = ChannelType.WECOM_BOT,
        enabled = false,
        payload = ChannelPayload.WeComBot(webhookUrl = "https://example.com")
    )

    private val allChannels = listOf(chTg, chFeishu, chDisabled)

    private fun sms(
        sender: String = "95555",
        content: String = "您的验证码为123456",
        simSlot: Int = ForwardRule.SIM_SLOT_1
    ) = RelayEvent(
        id = "evt-1",
        type = EventType.SMS,
        title = "短信",
        content = content,
        sender = sender,
        simSlot = simSlot
    )

    @Test
    fun `global fallback routes to all enabled channels when no rules exist`() {
        val result = engine.evaluate(
            event = sms(),
            rules = emptyList(),
            channels = allChannels,
            settings = AppSettings(masterEnabled = true, globalForwardEnabled = true)
        )
        assertTrue(result.usedGlobalFallback)
        assertEquals(listOf("tg", "feishu"), result.targetChannels.map { it.id })
    }

    @Test
    fun `master disabled blocks everything`() {
        val result = engine.evaluate(
            event = sms(),
            rules = emptyList(),
            channels = allChannels,
            settings = AppSettings(masterEnabled = false, globalForwardEnabled = true)
        )
        assertTrue(result.targetChannels.isEmpty())
        assertFalse(result.usedGlobalFallback)
    }

    @Test
    fun `global blacklist blocks forwarding even when global fallback is enabled`() {
        val blacklist = ForwardRule(
            id = "bl-1",
            name = "屏蔽广告",
            eventTypes = setOf(EventType.SMS),
            matchMode = MatchMode.BLACKLIST,
            matchField = MatchField.CONTENT,
            pattern = "退订|广告\n促销,优惠券",
            targetChannelIds = emptySet()
        )
        val blockedResult = engine.evaluate(
            event = sms(content = "双十一促销活动来啦"),
            rules = listOf(blacklist),
            channels = allChannels,
            settings = AppSettings(masterEnabled = true, globalForwardEnabled = true)
        )
        assertTrue(blockedResult.targetChannels.isEmpty())
        assertFalse(blockedResult.usedGlobalFallback)

        val allowedResult = engine.evaluate(
            event = sms(content = "您的银行验证码是 654321"),
            rules = listOf(blacklist),
            channels = allChannels,
            settings = AppSettings(masterEnabled = true, globalForwardEnabled = true)
        )
        assertTrue(allowedResult.usedGlobalFallback)
        assertEquals(listOf("tg", "feishu"), allowedResult.targetChannels.map { it.id })
    }

    @Test
    fun `channel-scoped blacklist removes only targeted channel`() {
        val blacklist = ForwardRule(
            id = "bl-tg",
            name = "不推TG",
            matchMode = MatchMode.BLACKLIST,
            matchField = MatchField.CONTENT,
            pattern = "快递",
            targetChannelIds = setOf("tg")
        )
        val result = engine.evaluate(
            event = sms(content = "您的快递已送达"),
            rules = listOf(blacklist),
            channels = allChannels,
            settings = AppSettings(globalForwardEnabled = true)
        )
        assertEquals(listOf("feishu"), result.targetChannels.map { it.id })
    }

    @Test
    fun `whitelist matches multi-keyword sender or regex and orders by priority desc`() {
        val low = ForwardRule(
            id = "r-low",
            name = "低优",
            priority = 1,
            matchMode = MatchMode.WHITELIST,
            matchField = MatchField.SENDER,
            pattern = "10086|95555",
            targetChannelIds = setOf("feishu")
        )
        val high = ForwardRule(
            id = "r-high",
            name = "高优",
            priority = 10,
            matchMode = MatchMode.WHITELIST,
            matchField = MatchField.CONTENT,
            pattern = "验证码\\s*\\d{6}",
            isRegex = true,
            targetChannelIds = setOf("tg")
        )
        val invalidRegex = ForwardRule(
            id = "r-bad",
            name = "坏正则",
            priority = 99,
            matchMode = MatchMode.WHITELIST,
            matchField = MatchField.CONTENT,
            pattern = "[unclosed(",
            isRegex = true,
            targetChannelIds = setOf("feishu")
        )

        val result = engine.evaluate(
            event = sms(sender = "95555", content = "验证码 123456"),
            rules = listOf(low, high, invalidRegex),
            channels = allChannels,
            settings = AppSettings(globalForwardEnabled = false)
        )
        assertFalse(result.usedGlobalFallback)
        assertEquals(listOf("r-high", "r-low"), result.matchedRules.map { it.id })
        assertEquals(listOf("tg", "feishu"), result.targetChannels.map { it.id })
    }

    @Test
    fun `respects simSlotFilter and disabled rules`() {
        val sim2Only = ForwardRule(
            id = "r-sim2",
            name = "仅卡2",
            simSlotFilter = ForwardRule.SIM_SLOT_2,
            matchMode = MatchMode.ALL,
            targetChannelIds = setOf("tg")
        )
        assertFalse(engine.matchesRule(sms(simSlot = ForwardRule.SIM_SLOT_1), sim2Only))
        assertTrue(engine.matchesRule(sms(simSlot = ForwardRule.SIM_SLOT_2), sim2Only))
        assertFalse(engine.matchesRule(sms(simSlot = ForwardRule.SIM_SLOT_2), sim2Only.copy(enabled = false)))
    }
}
