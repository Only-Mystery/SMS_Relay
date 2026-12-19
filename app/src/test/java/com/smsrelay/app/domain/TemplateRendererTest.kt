package com.smsrelay.app.domain

import com.smsrelay.app.model.AppSettings
import com.smsrelay.app.model.EventType
import com.smsrelay.app.model.RelayEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class TemplateRendererTest {

    private val utc = ZoneId.of("UTC")

    @Test
    fun `formats timestamp as yyyy-MM-dd HH mm ss`() {
        assertEquals("2025-01-02 03:04:05", TemplateRenderer.formatTimestamp(1735787045000L, utc))
    }

    @Test
    fun `renders default single-brace template and omits blank optional lines`() {
        val event = RelayEvent(
            id = "e1",
            type = EventType.BATTERY_LOW,
            title = "",
            content = "当前电量 15%，请及时充电",
            sender = "",
            simSlot = -1,
            simLabel = "",
            otpCode = null,
            timestamp = 1735787045000L,
            deviceAlias = "备用机A",
            batteryLevel = 15
        )
        val settings = AppSettings(deviceAlias = "默认机")

        val rendered = TemplateRenderer.render(event, settings, utc)

        assertTrue(rendered.contains("[备用机A] 低电量"))
        assertTrue(rendered.contains("内容：当前电量 15%，请及时充电"))
        assertTrue(rendered.contains("时间：2025-01-02 03:04:05"))
        assertFalse(rendered.contains("来源："))
        assertFalse(rendered.contains("卡槽："))
    }

    @Test
    fun `supports double-brace placeholders and battery and event_type`() {
        val event = RelayEvent(
            id = "e2",
            type = EventType.SMS,
            title = "银行短信",
            content = "验证码 123456",
            sender = "95555",
            simSlot = 0,
            simLabel = "",
            otpCode = "123456",
            timestamp = 1735787045000L,
            deviceAlias = "Pixel",
            batteryLevel = 88
        )
        val settings = AppSettings(
            messageTemplate = "{{device}}|{{event_type}}|{{sender}}|{{sim}}|{{otp}}|{{battery}}|{{time}}|{{content}}"
        )

        val rendered = TemplateRenderer.render(event, settings, utc)

        assertEquals(
            "Pixel|SMS|95555|SIM 1|123456|88%|2025-01-02 03:04:05|验证码 123456",
            rendered
        )
    }

    @Test
    fun `builds clean titles for sms and battery events`() {
        val smsEvent = RelayEvent(
            id = "s1",
            type = EventType.SMS,
            title = "",
            content = "hi",
            sender = "10086"
        )
        val batteryEvent = RelayEvent(
            id = "b1",
            type = EventType.BATTERY_LOW,
            title = "",
            content = "low",
            batteryLevel = 12
        )
        assertEquals("[备用机] 短信 · 10086", TemplateRenderer.buildTitle(smsEvent, "备用机"))
        assertEquals("[备用机] 低电量 · 12%", TemplateRenderer.buildTitle(batteryEvent, "备用机"))
    }

    @Test
    fun `custom sim alias overrides raw carrier label and falls back when blank`() {
        val event = RelayEvent(
            id = "e3",
            type = EventType.SMS,
            title = "银行短信",
            content = "验证码 654321",
            sender = "95555",
            simSlot = 1,
            simLabel = "SIM 2 · 中国联通",
            timestamp = 1735787045000L
        )
        val customized = AppSettings(
            messageTemplate = "卡槽：{sim}",
            sim2Alias = "副卡-银行验证"
        )
        assertEquals("卡槽：副卡-银行验证", TemplateRenderer.render(event, customized, utc))

        val blankAlias = AppSettings(messageTemplate = "卡槽：{sim}", sim2Alias = "   ")
        assertEquals("卡槽：SIM 2 · 中国联通", TemplateRenderer.render(event, blankAlias, utc))
    }
}
