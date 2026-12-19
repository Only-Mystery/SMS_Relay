package com.smsrelay.app.push

import com.smsrelay.app.model.ChannelPayload
import com.smsrelay.app.model.EventType
import com.smsrelay.app.model.RelayEvent
import com.smsrelay.app.model.TelegramParseMode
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

class TelegramSenderTest {

    private lateinit var server: MockWebServer
    private lateinit var sender: TelegramSender

    private val sampleEvent = RelayEvent(
        id = "evt-1",
        type = EventType.SMS,
        title = "银行短信",
        content = "金额 <100 & >50",
        sender = "95555",
        otpCode = "482913"
    )

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        sender = TelegramSender()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `sends html escaped payload and strips trailing slash from custom baseUrl`() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true,"result":{"message_id":1}}"""))
        val baseUrl = server.url("").toString() + "//"

        val result = sender.send(
            config = ChannelPayload.Telegram(
                botToken = "123:ABC",
                chatId = "987654",
                parseMode = TelegramParseMode.HTML,
                apiBaseUrl = baseUrl,
                disableNotification = true
            ),
            formattedTitle = "A < B & C > D",
            formattedContent = "验证码 <482913> & 测试",
            event = sampleEvent
        )

        assertTrue(result.success)
        assertEquals(200, result.httpCode)

        val recorded = server.takeRequest()
        assertEquals("/bot123:ABC/sendMessage", recorded.path)
        val body = JSONObject(recorded.body.readUtf8())
        assertEquals("987654", body.getString("chat_id"))
        assertEquals("HTML", body.getString("parse_mode"))
        assertTrue(body.getBoolean("disable_notification"))
        val text = body.getString("text")
        assertTrue(text.contains("<b>A &lt; B &amp; C &gt; D</b>"))
        assertTrue(text.contains("<code>482913</code>"))
        assertTrue(text.contains("&lt;482913&gt; &amp; 测试"))
    }

    @Test
    fun `escapes markdown v2 special characters`() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))
        val result = sender.send(
            config = ChannelPayload.Telegram(
                botToken = "123:ABC",
                chatId = "1",
                parseMode = TelegramParseMode.MARKDOWN_V2,
                apiBaseUrl = server.url("").toString().trimEnd('/')
            ),
            formattedTitle = "Title_1 [ok]!",
            formattedContent = "a+b=c (1.0) #tag",
            event = sampleEvent.copy(otpCode = null)
        )

        assertTrue(result.success)
        val body = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals("MarkdownV2", body.getString("parse_mode"))
        val text = body.getString("text")
        assertTrue(text.contains("*Title\\_1 \\[ok\\]\\!*"))
        assertTrue(text.contains("a\\+b\\=c \\(1\\.0\\) \\#tag"))
    }

    @Test
    fun `maps 401 and 429 to friendly chinese errors`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"ok":false,"error_code":401,"description":"Unauthorized"}""")
        )
        val r401 = sender.send(
            config = ChannelPayload.Telegram(
                botToken = "bad",
                chatId = "1",
                apiBaseUrl = server.url("").toString()
            ),
            formattedTitle = "t",
            formattedContent = "c",
            event = sampleEvent
        )
        assertFalse(r401.success)
        assertEquals(401, r401.httpCode)
        assertTrue(r401.errorMessage!!.contains("Token"))

        server.enqueue(
            MockResponse()
                .setResponseCode(429)
                .setBody("""{"ok":false,"error_code":429,"description":"Too Many Requests","parameters":{"retry_after":12}}""")
        )
        val r429 = sender.send(
            config = ChannelPayload.Telegram(
                botToken = "ok",
                chatId = "1",
                apiBaseUrl = server.url("").toString()
            ),
            formattedTitle = "t",
            formattedContent = "c",
            event = sampleEvent
        )
        assertFalse(r429.success)
        assertTrue(r429.errorMessage!!.contains("12"))
    }
}
