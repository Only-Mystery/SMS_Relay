package com.smsrelay.app.push

import com.smsrelay.app.model.ChannelPayload
import com.smsrelay.app.model.EventType
import com.smsrelay.app.model.RelayEvent
import com.smsrelay.app.model.WeComBotMsgType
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

class WeComBotSenderTest {

    private lateinit var server: MockWebServer
    private lateinit var sender: WeComBotSender

    private val event = RelayEvent(
        id = "e1",
        type = EventType.SMS,
        title = "SMS",
        content = "验证码 998877",
        otpCode = "998877"
    )

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        sender = WeComBotSender()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `sends markdown payload with otp highlight`() = runTest {
        server.enqueue(MockResponse().setBody("""{"errcode":0,"errmsg":"ok"}"""))
        val result = sender.send(
            config = ChannelPayload.WeComBot(
                webhookUrl = server.url("/cgi-bin/webhook/send?key=abc").toString(),
                msgType = WeComBotMsgType.MARKDOWN
            ),
            formattedTitle = "银行短信",
            formattedContent = "内容详情",
            event = event
        )
        assertTrue(result.success)
        val body = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals("markdown", body.getString("msgtype"))
        val md = body.getJSONObject("markdown").getString("content")
        assertTrue(md.contains("### 银行短信"))
        assertTrue(md.contains("998877"))
    }

    @Test
    fun `sends text payload and checks errcode`() = runTest {
        server.enqueue(MockResponse().setBody("""{"errcode":93000,"errmsg":"invalid webhook url"}"""))
        val result = sender.send(
            config = ChannelPayload.WeComBot(
                webhookUrl = server.url("/cgi-bin/webhook/send?key=bad").toString(),
                msgType = WeComBotMsgType.TEXT
            ),
            formattedTitle = "标题",
            formattedContent = "正文",
            event = event
        )
        assertFalse(result.success)
        assertTrue(result.errorMessage!!.contains("Webhook Key"))
        val body = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals("text", body.getString("msgtype"))
        assertTrue(body.getJSONObject("text").getString("content").contains("标题"))
    }
}
