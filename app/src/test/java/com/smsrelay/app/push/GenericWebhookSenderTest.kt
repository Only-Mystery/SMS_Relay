package com.smsrelay.app.push

import com.smsrelay.app.model.ChannelPayload
import com.smsrelay.app.model.EventType
import com.smsrelay.app.model.HttpMethod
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

class GenericWebhookSenderTest {

    private lateinit var server: MockWebServer
    private lateinit var sender: GenericWebhookSender

    private val event = RelayEvent(
        id = "evt-1",
        type = EventType.SMS,
        title = "银行\"提醒\"",
        content = "第一行\n第二行 \"quotes\" \\ slash",
        sender = "95555",
        simSlot = 1,
        simLabel = "SIM 2 联通",
        otpCode = "567890",
        timestamp = 1735787045000L,
        deviceAlias = "备用机",
        batteryLevel = 76
    )

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        sender = GenericWebhookSender()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `posts json body with safe escaping and custom headers`() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))

        val template =
            """{"title":"{{title}}","content":"{{content}}","sender":"{{sender}}","sim":"{{sim}}","otp":"{{otp}}","event_type":"{{event_type}}","device":"{{device}}","battery":"{{battery}}"}"""

        val result = sender.send(
            config = ChannelPayload.GenericWebhook(
                url = server.url("/webhook").toString(),
                method = HttpMethod.POST,
                headersJson = """{"X-Auth":"token-123"}""",
                bodyTemplate = template
            ),
            formattedTitle = event.title,
            formattedContent = event.content,
            event = event
        )

        assertTrue(result.success)
        val recorded = server.takeRequest()
        assertEquals("POST", recorded.method)
        assertEquals("token-123", recorded.getHeader("X-Auth"))
        val json = JSONObject(recorded.body.readUtf8())
        assertEquals("银行\"提醒\"", json.getString("title"))
        assertEquals("第一行\n第二行 \"quotes\" \\ slash", json.getString("content"))
        assertEquals("95555", json.getString("sender"))
        assertEquals("SIM 2 联通", json.getString("sim"))
        assertEquals("567890", json.getString("otp"))
        assertEquals("SMS", json.getString("event_type"))
        assertEquals("备用机", json.getString("device"))
        assertEquals("76%", json.getString("battery"))
    }

    @Test
    fun `sends get request with url-encoded query placeholders`() = runTest {
        server.enqueue(MockResponse().setResponseCode(204))
        val url = server.url("/notify").toString() + "?title={{title}}&otp={otp}&sender={sender}"

        val result = sender.send(
            config = ChannelPayload.GenericWebhook(
                url = url,
                method = HttpMethod.GET
            ),
            formattedTitle = "Hello World&More",
            formattedContent = "ignored",
            event = event
        )

        assertTrue(result.success)
        val recorded = server.takeRequest()
        assertEquals("GET", recorded.method)
        val path = recorded.path!!
        assertTrue(path.contains("title=Hello%20World%26More"))
        assertTrue(path.contains("otp=567890"))
        assertTrue(path.contains("sender=95555"))
    }

    @Test
    fun `returns error for invalid headers json`() = runTest {
        val result = sender.send(
            config = ChannelPayload.GenericWebhook(
                url = server.url("/hook").toString(),
                headersJson = "{broken"
            ),
            formattedTitle = "t",
            formattedContent = "c",
            event = event
        )
        assertFalse(result.success)
        assertTrue(result.errorMessage!!.contains("JSON"))
    }
}
