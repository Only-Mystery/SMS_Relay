package com.smsrelay.app.push

import com.smsrelay.app.model.ChannelPayload
import com.smsrelay.app.model.EventType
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

class WeComAppSenderTest {

    private lateinit var server: MockWebServer
    private var fakeNowMs: Long = 1_000_000L
    private lateinit var sender: WeComAppSender

    private val event = RelayEvent(
        id = "evt-1",
        type = EventType.SMS,
        title = "SMS",
        content = "Hello",
        otpCode = "123456"
    )

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        fakeNowMs = 1_000_000L
        sender = WeComAppSender(clock = { fakeNowMs })
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `caches token and refreshes automatically when less than 120s remaining`() = runTest {
        val baseUrl = server.url("").toString()
        val config = ChannelPayload.WeComApp(
            corpId = "ww123",
            agentId = "1000002",
            corpSecret = "secret",
            apiBaseUrl = baseUrl
        )

        // First call fetches token1 and sends message.
        server.enqueue(MockResponse().setBody("""{"errcode":0,"access_token":"token1","expires_in":7200}"""))
        server.enqueue(MockResponse().setBody("""{"errcode":0,"errmsg":"ok"}"""))
        // Second call within valid window reuses token1.
        server.enqueue(MockResponse().setBody("""{"errcode":0,"errmsg":"ok"}"""))
        // Third call with < 120s remaining fetches token2 and sends message.
        server.enqueue(MockResponse().setBody("""{"errcode":0,"access_token":"token2","expires_in":7200}"""))
        server.enqueue(MockResponse().setBody("""{"errcode":0,"errmsg":"ok"}"""))

        assertTrue(sender.send(config, "T1", "C1", event).success)
        fakeNowMs += 7_000_000L // 200s remaining >= 120s
        assertTrue(sender.send(config, "T2", "C2", event).success)
        fakeNowMs += 100_000L // 100s remaining < 120s -> refresh
        assertTrue(sender.send(config, "T3", "C3", event).success)

        val r1 = server.takeRequest()
        assertTrue(r1.path!!.startsWith("/cgi-bin/gettoken"))
        val r2 = server.takeRequest()
        assertTrue(r2.path!!.contains("access_token=token1"))
        val sendBody = JSONObject(r2.body.readUtf8())
        assertEquals(1000002, sendBody.getInt("agentid"))
        assertEquals("@all", sendBody.getString("touser"))

        val r3 = server.takeRequest()
        assertTrue(r3.path!!.contains("access_token=token1"))

        val r4 = server.takeRequest()
        assertTrue(r4.path!!.startsWith("/cgi-bin/gettoken"))
        val r5 = server.takeRequest()
        assertTrue(r5.path!!.contains("access_token=token2"))
    }

    @Test
    fun `retries once with refreshed token on errcode 40014 and 42001`() = runTest {
        val baseUrl = server.url("").toString().trimEnd('/')
        val config = ChannelPayload.WeComApp(
            corpId = "ww123",
            agentId = "1000002",
            corpSecret = "secret",
            apiBaseUrl = baseUrl
        )

        server.enqueue(MockResponse().setBody("""{"errcode":0,"access_token":"stale","expires_in":7200}"""))
        server.enqueue(MockResponse().setBody("""{"errcode":40014,"errmsg":"invalid access_token"}"""))
        server.enqueue(MockResponse().setBody("""{"errcode":0,"access_token":"fresh","expires_in":7200}"""))
        server.enqueue(MockResponse().setBody("""{"errcode":0,"errmsg":"ok"}"""))

        val result = sender.send(config, "Title", "Body", event)
        assertTrue(result.success)

        assertEquals(4, server.requestCount)
        server.takeRequest() // gettoken stale
        assertTrue(server.takeRequest().path!!.contains("access_token=stale"))
        server.takeRequest() // gettoken fresh
        assertTrue(server.takeRequest().path!!.contains("access_token=fresh"))

        // Also verify 42001 triggers refresh.
        server.enqueue(MockResponse().setBody("""{"errcode":42001,"errmsg":"access_token expired"}"""))
        server.enqueue(MockResponse().setBody("""{"errcode":0,"access_token":"fresh2","expires_in":7200}"""))
        server.enqueue(MockResponse().setBody("""{"errcode":0,"errmsg":"ok"}"""))

        assertTrue(sender.send(config, "Title2", "Body2", event).success)
        assertTrue(server.takeRequest().path!!.contains("access_token=fresh"))
        server.takeRequest() // gettoken fresh2
        assertTrue(server.takeRequest().path!!.contains("access_token=fresh2"))
    }

    @Test
    fun `returns helpful chinese hint on errcode 60020`() = runTest {
        val baseUrl = server.url("").toString().trimEnd('/')
        val config = ChannelPayload.WeComApp(
            corpId = "ww123",
            agentId = "1000002",
            corpSecret = "secret",
            apiBaseUrl = baseUrl
        )

        server.enqueue(MockResponse().setBody("""{"errcode":0,"access_token":"tok","expires_in":7200}"""))
        server.enqueue(MockResponse().setBody("""{"errcode":60020,"errmsg":"not allow to access from your ip"}"""))

        val result = sender.send(config, "Title", "Body", event)
        assertFalse(result.success)
        assertEquals(
            "企业微信拦截了当前出口 IP，请配置自定义反代地址或在企微后台添加可信 IP",
            result.errorMessage
        )
    }
}
