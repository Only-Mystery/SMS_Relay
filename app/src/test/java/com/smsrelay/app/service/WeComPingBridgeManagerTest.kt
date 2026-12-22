package com.smsrelay.app.service

import android.content.Context
import com.smsrelay.app.contracts.BatterySnapshot
import com.smsrelay.app.contracts.BridgeStatus
import com.smsrelay.app.contracts.DeviceHealthProvider
import com.smsrelay.app.contracts.HealthReport
import com.smsrelay.app.contracts.ImportSummary
import com.smsrelay.app.contracts.NetworkSnapshot
import com.smsrelay.app.contracts.RelayRepository
import com.smsrelay.app.contracts.RelayStats
import com.smsrelay.app.contracts.SimSlotInfo
import com.smsrelay.app.model.AppSettings
import com.smsrelay.app.model.ChannelConfig
import com.smsrelay.app.model.ChannelDeliveryResult
import com.smsrelay.app.model.ChannelPayload
import com.smsrelay.app.model.ChannelType
import com.smsrelay.app.model.ForwardLog
import com.smsrelay.app.model.ForwardRule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class WeComPingBridgeManagerTest {

    private lateinit var server: MockWebServer
    private lateinit var testScope: CoroutineScope
    private lateinit var testClient: OkHttpClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        testClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    @After
    fun tearDown() {
        testScope.cancel()
        testClient.dispatcher.executorService.shutdown()
        testClient.connectionPool.evictAll()
        server.shutdown()
    }

    private class FakeBridgeRepository(
        initialChannels: List<ChannelConfig> = emptyList(),
        initialSettings: AppSettings = AppSettings(deviceAlias = "CN"),
        initialStats: RelayStats = RelayStats(todayTotal = 3, todaySuccess = 3, todayFailed = 0, enabledChannelCount = 1)
    ) : RelayRepository {
        private val _channels = MutableStateFlow(initialChannels)
        override val channels: StateFlow<List<ChannelConfig>> = _channels.asStateFlow()

        private val _rules = MutableStateFlow<List<ForwardRule>>(emptyList())
        override val rules: StateFlow<List<ForwardRule>> = _rules.asStateFlow()

        private val _logs = MutableStateFlow<List<ForwardLog>>(emptyList())
        override val logs: StateFlow<List<ForwardLog>> = _logs.asStateFlow()

        private val _settings = MutableStateFlow(initialSettings)
        override val settings: StateFlow<AppSettings> = _settings.asStateFlow()

        private val _stats = MutableStateFlow(initialStats)
        override val stats: StateFlow<RelayStats> = _stats.asStateFlow()

        fun setChannels(list: List<ChannelConfig>) {
            _channels.value = list
        }

        fun setSettings(newSettings: AppSettings) {
            _settings.value = newSettings
        }

        override suspend fun upsertChannel(channel: ChannelConfig) {
            _channels.value = _channels.value.filterNot { it.id == channel.id } + channel
        }

        override suspend fun deleteChannel(channelId: String) {
            _channels.value = _channels.value.filterNot { it.id == channelId }
        }

        override suspend fun setChannelEnabled(channelId: String, enabled: Boolean) {
            _channels.value = _channels.value.map { if (it.id == channelId) it.copy(enabled = enabled) else it }
        }

        override suspend fun updateChannelTestResult(
            channelId: String,
            success: Boolean,
            latencyMs: Long,
            message: String?,
            testedAt: Long
        ) = Unit

        override suspend fun upsertRule(rule: ForwardRule) = Unit
        override suspend fun deleteRule(ruleId: String) = Unit
        override suspend fun setRuleEnabled(ruleId: String, enabled: Boolean) = Unit
        override suspend fun updateSettings(settings: AppSettings) {
            _settings.value = settings
        }

        override suspend fun recordLog(log: ForwardLog) {
            _logs.value = listOf(log) + _logs.value
        }

        override suspend fun updateDeliveryResult(logId: String, result: ChannelDeliveryResult) = Unit
        override suspend fun getLogById(logId: String): ForwardLog? = null
        override suspend fun clearLogs() {
            _logs.value = emptyList()
        }

        override suspend fun exportConfigJson(redactSecrets: Boolean): String = "{}"
        override suspend fun importConfigJson(json: String): Result<ImportSummary> =
            Result.success(ImportSummary(0, 0, false))
    }

    private class StubHealthProvider : DeviceHealthProvider {
        override fun checkHealth(): HealthReport = HealthReport(
            permissions = emptyList(),
            ignoringBatteryOptimizations = true,
            notificationsEnabled = true,
            serviceRunning = true,
            simSlots = listOf(
                SimSlotInfo(
                    slotIndex = 0,
                    subscriptionId = 1,
                    carrierName = "中国移动",
                    displayName = "CMCC",
                    simState = SimSlotInfo.SIM_STATE_READY,
                    networkType = "5G",
                    active = true
                )
            ),
            battery = BatterySnapshot(levelPercent = 90, isCharging = true, chargingSource = "USB", temperatureCelsius = 29.5f),
            isHuaweiOrHonor = false,
            manufacturer = "HUAWEI",
            model = "P40",
            androidVersion = "Android 12 (API 31)",
            notificationListenerEnabled = true,
            isPowerSaveMode = false
        )

        override fun readSimSlots(): List<SimSlotInfo> = checkHealth().simSlots
        override fun readBatterySnapshot(): BatterySnapshot = checkHealth().battery
        override fun readNetworkSnapshot(): NetworkSnapshot = NetworkSnapshot(type = "Wi-Fi", connected = true)
        override fun openHuaweiStartupManager(context: Context): Boolean = false
        override fun openBatteryOptimizationSettings(context: Context): Boolean = false
        override fun openNotificationListenerSettings(context: Context): Boolean = false
        override fun openPowerSettings(context: Context): Boolean = false
    }

    private fun wsEndpointUrl(): String =
        server.url("/ws").toString().replaceFirst("http://", "ws://")

    private fun weComChannel(
        id: String = "ch-wecom",
        enabled: Boolean = true,
        pingEnabled: Boolean = true,
        wsUrl: String = wsEndpointUrl(),
        secret: String = "secret-xyz"
    ) = ChannelConfig(
        id = id,
        name = "企微通道",
        type = ChannelType.WECOM_APP,
        enabled = enabled,
        payload = ChannelPayload.WeComApp(
            corpId = "ww123",
            agentId = "1000001",
            corpSecret = "corp-sec",
            apiBaseUrl = "https://qyapi.weixin.qq.com",
            pingEnabled = pingEnabled,
            bridgeWsUrl = wsUrl,
            bridgeSecret = secret
        )
    )

    private fun createManager(
        repo: FakeBridgeRepository,
        backoffDelaysMs: List<Long> = listOf(100L, 200L),
        authFailureBackoffMs: Long = 5_000L
    ): WeComPingBridgeManager {
        val collector = TelemetryCollector(
            repository = repo,
            deviceHealthProvider = StubHealthProvider(),
            deviceIdProvider = { "dev-uuid-001" },
            appVersion = "1.0.1",
            serviceStartedAtProvider = { System.currentTimeMillis() - 60_000L }
        )
        return WeComPingBridgeManager(
            context = null,
            repository = repo,
            telemetryCollector = collector,
            deviceIdProvider = { "dev-uuid-001" },
            deviceModelProvider = { "HUAWEI P40" },
            appVersion = "1.0.1",
            scope = testScope,
            baseClient = testClient,
            backoffDelaysMs = backoffDelaysMs,
            authFailureBackoffMs = authFailureBackoffMs,
            logger = {}
        )
    }

    private fun waitForCondition(timeoutMs: Long = 5_000L, predicate: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return true
            Thread.sleep(25)
        }
        return predicate()
    }

    @Test
    fun connectsWithBearerAuthRegistersRespondsPongUpdatesMetaAndUnregistersOnDisable() {
        val receivedMessages = LinkedBlockingQueue<String>()
        val serverSocketRef = AtomicReference<WebSocket?>()
        val closedLatch = CountDownLatch(1)

        server.enqueue(
            MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    serverSocketRef.set(webSocket)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    receivedMessages.offer(text)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(code, reason)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    closedLatch.countDown()
                }
            })
        )

        val repo = FakeBridgeRepository(
            initialChannels = listOf(weComChannel(secret = "my-bridge-secret")),
            initialSettings = AppSettings(deviceAlias = "CN", masterEnabled = true)
        )
        val manager = createManager(repo)

        try {
            manager.start()

            // 1. Verify Bearer Authorization header on upgrade request.
            val request = server.takeRequest(5, TimeUnit.SECONDS)
            assertNotNull(request)
            assertEquals("Bearer my-bridge-secret", request!!.getHeader("Authorization"))

            // 2. Verify register frame.
            val registerRaw = receivedMessages.poll(5, TimeUnit.SECONDS)
            assertNotNull("Expected register frame", registerRaw)
            val register = JSONObject(registerRaw!!)
            assertEquals("register", register.getString("type"))
            assertEquals("dev-uuid-001", register.getString("deviceId"))
            assertEquals("CN", register.getString("deviceAlias"))
            assertEquals("HUAWEI P40", register.getString("model"))
            assertEquals("1.0.1", register.getString("appVersion"))
            assertTrue(register.getLong("sentAt") > 0L)

            assertTrue(waitForCondition { manager.state.value.status == BridgeStatus.CONNECTED })

            // 3. Send ping from server -> expect pong with telemetry.
            val pingSentAt = 1_766_401_200_000L
            serverSocketRef.get()!!.send(
                JSONObject()
                    .put("type", "ping")
                    .put("requestId", "req-42")
                    .put("detail", "full")
                    .put("sentAt", pingSentAt)
                    .toString()
            )
            val pongRaw = receivedMessages.poll(5, TimeUnit.SECONDS)
            assertNotNull("Expected pong frame", pongRaw)
            val pong = JSONObject(pongRaw!!)
            assertEquals("pong", pong.getString("type"))
            assertEquals("req-42", pong.getString("requestId"))
            assertEquals(pingSentAt, pong.getLong("sentAt"))
            assertTrue(pong.getLong("repliedAt") > 0L)
            val telemetry = pong.getJSONObject("telemetry")
            assertEquals("dev-uuid-001", telemetry.getString("deviceId"))
            assertEquals("CN", telemetry.getString("deviceAlias"))
            assertTrue(telemetry.getBoolean("masterEnabled"))
            assertEquals(90, telemetry.getJSONObject("battery").getInt("levelPercent"))
            assertEquals(1, telemetry.getJSONArray("sims").length())
            assertTrue(repo.logs.value.isEmpty())
            assertTrue(waitForCondition { manager.state.value.lastPongAt != null })

            // 4. Pause masterEnabled -> WS must STAY connected and next ping reports masterEnabled=false.
            repo.setSettings(repo.settings.value.copy(masterEnabled = false))
            Thread.sleep(150)
            assertEquals(BridgeStatus.CONNECTED, manager.state.value.status)

            serverSocketRef.get()!!.send(
                JSONObject()
                    .put("type", "ping")
                    .put("requestId", "req-paused")
                    .put("detail", "summary")
                    .put("sentAt", pingSentAt + 1000L)
                    .toString()
            )
            val pausedPong = JSONObject(receivedMessages.poll(5, TimeUnit.SECONDS)!!)
            assertEquals("req-paused", pausedPong.getString("requestId"))
            assertFalse(pausedPong.getJSONObject("telemetry").getBoolean("masterEnabled"))

            // 5. Update deviceAlias while connected -> sends update_meta without disconnecting.
            repo.setSettings(repo.settings.value.copy(deviceAlias = "JP-Backup"))
            val metaRaw = receivedMessages.poll(5, TimeUnit.SECONDS)
            assertNotNull("Expected update_meta frame", metaRaw)
            val meta = JSONObject(metaRaw!!)
            assertEquals("update_meta", meta.getString("type"))
            assertEquals("dev-uuid-001", meta.getString("deviceId"))
            assertEquals("JP-Backup", meta.getString("deviceAlias"))
            assertEquals("HUAWEI P40", meta.getString("model"))
            assertEquals("1.0.1", meta.getString("appVersion"))
            assertEquals(BridgeStatus.CONNECTED, manager.state.value.status)

            // 6. Disable ping -> gracefully sends unregister before closing WS.
            repo.setChannels(listOf(weComChannel(pingEnabled = false)))
            val unregisterRaw = receivedMessages.poll(5, TimeUnit.SECONDS)
            assertNotNull("Expected unregister frame", unregisterRaw)
            val unregister = JSONObject(unregisterRaw!!)
            assertEquals("unregister", unregister.getString("type"))
            assertEquals("dev-uuid-001", unregister.getString("deviceId"))
            assertTrue(unregister.getLong("sentAt") > 0L)
            assertTrue("Expected WS to close cleanly", closedLatch.await(5, TimeUnit.SECONDS))
            assertTrue(waitForCondition { manager.state.value.status == BridgeStatus.DISABLED })
        } finally {
            manager.stop()
            Thread.sleep(100)
        }
    }

    @Test
    fun reconnectsAutomaticallyAfterServerDropsConnection() {
        val firstMessages = LinkedBlockingQueue<String>()
        val secondMessages = LinkedBlockingQueue<String>()
        val firstServerWs = AtomicReference<WebSocket?>()

        server.enqueue(
            MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    firstServerWs.set(webSocket)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    firstMessages.offer(text)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(code, reason)
                }
            })
        )
        server.enqueue(
            MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    secondMessages.offer(text)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(code, reason)
                }
            })
        )

        val repo = FakeBridgeRepository(initialChannels = listOf(weComChannel()))
        val manager = createManager(repo, backoffDelaysMs = listOf(80L, 150L))

        try {
            manager.start()

            val firstRegister = firstMessages.poll(5, TimeUnit.SECONDS)
            assertNotNull(firstRegister)
            assertEquals("register", JSONObject(firstRegister!!).getString("type"))
            assertTrue(waitForCondition { manager.state.value.status == BridgeStatus.CONNECTED })

            // Server drops connection unexpectedly.
            firstServerWs.get()!!.close(1011, "server restart")

            // Client should automatically reconnect and register again.
            val secondRegister = secondMessages.poll(5, TimeUnit.SECONDS)
            assertNotNull("Expected client to reconnect and re-register", secondRegister)
            assertEquals("register", JSONObject(secondRegister!!).getString("type"))
            assertTrue(waitForCondition { manager.state.value.status == BridgeStatus.CONNECTED })
        } finally {
            manager.stop()
            Thread.sleep(100)
        }
    }

    @Test
    fun setsErrorStateOnHttp401AndMissingConfig() {
        server.enqueue(MockResponse().setResponseCode(401).setBody("Unauthorized"))

        val repo = FakeBridgeRepository(initialChannels = listOf(weComChannel(secret = "wrong-secret")))
        val manager = createManager(repo, authFailureBackoffMs = 60_000L)

        try {
            manager.start()
            assertTrue(
                waitForCondition {
                    manager.state.value.status == BridgeStatus.ERROR &&
                        manager.state.value.lastError == WeComPingBridgeManager.AUTH_ERROR_MESSAGE
                }
            )

            // Missing secret when pingEnabled=true -> ERROR with helpful message.
            repo.setChannels(listOf(weComChannel(secret = "")))
            assertTrue(
                waitForCondition {
                    manager.state.value.status == BridgeStatus.ERROR &&
                        manager.state.value.lastError?.contains("密钥") == true
                }
            )

            // Missing WS URL (using default qyapi host with empty bridgeWsUrl) -> ERROR with helpful message.
            repo.setChannels(listOf(weComChannel(wsUrl = "", secret = "ok-secret")))
            assertTrue(
                waitForCondition {
                    manager.state.value.status == BridgeStatus.ERROR &&
                        manager.state.value.lastError?.contains("地址") == true
                }
            )
        } finally {
            manager.stop()
            Thread.sleep(100)
        }
    }
}
