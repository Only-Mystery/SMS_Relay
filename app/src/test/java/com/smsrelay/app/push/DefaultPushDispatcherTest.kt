package com.smsrelay.app.push

import com.smsrelay.app.model.ChannelConfig
import com.smsrelay.app.model.ChannelPayload
import com.smsrelay.app.model.ChannelType
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DefaultPushDispatcherTest {

    private lateinit var server: MockWebServer
    private lateinit var dispatcher: DefaultPushDispatcher

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        dispatcher = DefaultPushDispatcher()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `test dispatches to matching sender measures latency and truncates snippet`() = runTest {
        val longBody = "x".repeat(400)
        server.enqueue(MockResponse().setResponseCode(200).setBody(longBody))

        val channel = ChannelConfig(
            id = "wh-1",
            name = "测试 Webhook",
            type = ChannelType.GENERIC_WEBHOOK,
            payload = ChannelPayload.GenericWebhook(url = server.url("/test").toString())
        )

        val result = dispatcher.test(channel, "测试机")

        assertTrue(result.success)
        assertEquals(200, result.httpCode)
        assertTrue(result.latencyMs >= 0L)
        assertTrue(result.rawResponseSnippet!!.length <= OkHttpFactory.DEFAULT_SNIPPET_MAX_LENGTH + 1)
        assertTrue(result.rawResponseSnippet!!.endsWith("…"))

        val recorded = server.takeRequest()
        val body = recorded.body.readUtf8()
        assertTrue(body.contains("测试机"))
        assertTrue(body.contains("654321"))
    }
}
