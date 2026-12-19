package com.smsrelay.app.push

import com.smsrelay.app.model.ChannelPayload
import com.smsrelay.app.model.EventType
import com.smsrelay.app.model.FeishuBotMsgType
import com.smsrelay.app.model.RelayEvent
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class FeishuBotSenderTest {

    private lateinit var server: MockWebServer
    private lateinit var sender: FeishuBotSender
    private val fixedTs = 1700000000L

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        sender = FeishuBotSender(clockSeconds = { fixedTs })
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `computes exact hmac sha256 signature and sends interactive card with otp banner`() = runTest {
        server.enqueue(MockResponse().setBody("""{"code":0,"msg":"success"}"""))
        val secret = "my-feishu-secret"
        val expectedMac = Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec("$fixedTs\n$secret".toByteArray(Charsets.UTF_8), "HmacSHA256"))
        }
        val expectedSign = Base64.getEncoder().encodeToString(expectedMac.doFinal(ByteArray(0)))

        val event = RelayEvent(
            id = "e1",
            type = EventType.SMS,
            title = "银行短信",
            content = "您的验证码为 482913",
            sender = "95555",
            otpCode = "482913",
            deviceAlias = "备用机"
        )

        val result = sender.send(
            config = ChannelPayload.FeishuBot(
                webhookUrl = server.url("/open-apis/bot/v2/hook/test").toString(),
                signSecret = secret,
                msgType = FeishuBotMsgType.INTERACTIVE
            ),
            formattedTitle = "[备用机] 短信 · 95555",
            formattedContent = "您的验证码为 482913",
            event = event
        )

        assertTrue(result.success)
        val body = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals(fixedTs.toString(), body.getString("timestamp"))
        assertEquals(expectedSign, body.getString("sign"))
        assertEquals("interactive", body.getString("msg_type"))

        val card = body.getJSONObject("card")
        assertEquals("blue", card.getJSONObject("header").getString("template"))
        val firstElemContent = card.getJSONArray("elements")
            .getJSONObject(0)
            .getJSONObject("text")
            .getString("content")
        assertTrue(firstElemContent.contains("482913"))
    }

    @Test
    fun `maps event colors and accepts v1 StatusCode 0`() = runTest {
        assertEquals("blue", FeishuBotSender.headerColorForEvent(EventType.SMS))
        assertEquals("orange", FeishuBotSender.headerColorForEvent(EventType.CALL_INCOMING))
        assertEquals("orange", FeishuBotSender.headerColorForEvent(EventType.CALL_MISSED))
        assertEquals("red", FeishuBotSender.headerColorForEvent(EventType.BATTERY_LOW))
        assertEquals("indigo", FeishuBotSender.headerColorForEvent(EventType.BATTERY_CHARGING))
        assertEquals("indigo", FeishuBotSender.headerColorForEvent(EventType.BATTERY_DISCHARGING))
        assertEquals("green", FeishuBotSender.headerColorForEvent(EventType.TEST))

        server.enqueue(MockResponse().setBody("""{"StatusCode":0,"StatusMessage":"success"}"""))
        val event = RelayEvent(
            id = "e2",
            type = EventType.BATTERY_LOW,
            title = "低电量",
            content = "电量 15%"
        )
        val result = sender.send(
            config = ChannelPayload.FeishuBot(
                webhookUrl = server.url("/hook").toString(),
                msgType = FeishuBotMsgType.TEXT
            ),
            formattedTitle = "低电量",
            formattedContent = "电量 15%",
            event = event
        )
        assertTrue(result.success)
        val body = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals("text", body.getString("msg_type"))
        assertFalse(body.has("sign"))
    }

    @Test
    fun `reports friendly error when signature fails`() = runTest {
        server.enqueue(MockResponse().setBody("""{"code":19021,"msg":"sign match fail"}"""))
        val result = sender.send(
            config = ChannelPayload.FeishuBot(
                webhookUrl = server.url("/hook").toString(),
                signSecret = "wrong"
            ),
            formattedTitle = "t",
            formattedContent = "c",
            event = RelayEvent(id = "e3", type = EventType.TEST, title = "t", content = "c")
        )
        assertFalse(result.success)
        assertTrue(result.errorMessage!!.contains("签名校验失败"))
    }
}
