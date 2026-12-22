package com.smsrelay.app.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import com.smsrelay.app.contracts.BridgeConnectionState
import com.smsrelay.app.contracts.BridgeStatus
import com.smsrelay.app.contracts.PingBridgeController
import com.smsrelay.app.contracts.RelayRepository
import com.smsrelay.app.model.AppSettings
import com.smsrelay.app.model.ChannelConfig
import com.smsrelay.app.model.ChannelPayload
import com.smsrelay.app.model.ChannelType
import com.smsrelay.app.push.OkHttpFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class WeComPingBridgeManager(
    private val context: Context?,
    private val repository: RelayRepository,
    private val telemetryCollector: TelemetryCollector,
    private val deviceIdProvider: () -> String,
    private val deviceModelProvider: () -> String,
    private val appVersion: String,
    private val scope: CoroutineScope,
    baseClient: OkHttpClient = OkHttpFactory.baseClient,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val backoffDelaysMs: List<Long> = DEFAULT_BACKOFF_DELAYS_MS,
    private val authFailureBackoffMs: Long = AUTH_FAILURE_BACKOFF_MS,
    private val logger: (String) -> Unit = { msg -> runCatching { Log.i(TAG, msg) } }
) : PingBridgeController {

    private sealed interface TargetResolution {
        data object Disabled : TargetResolution
        data class Invalid(
            val channelId: String,
            val endpoint: String,
            val errorMessage: String
        ) : TargetResolution

        data class Active(
            val channelId: String,
            val wsUrl: String,
            val secret: String
        ) : TargetResolution
    }

    private val wsClient: OkHttpClient = baseClient.newBuilder()
        .pingInterval(PING_INTERVAL_SECONDS, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val stateLock = Any()

    private val _state = MutableStateFlow(BridgeConnectionState())
    override val state: StateFlow<BridgeConnectionState> = _state.asStateFlow()

    private var started = false
    private var observerJob: Job? = null
    private var reconnectJob: Job? = null
    private var activeTarget: TargetResolution.Active? = null
    private var currentWebSocket: WebSocket? = null
    private var isConnected = false
    private var isConnecting = false
    private var reconnectAttempt = 0
    private var lastSentAlias: String? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun start() {
        synchronized(stateLock) {
            if (started) return
            started = true
            registerNetworkCallbackLocked()
            observerJob = scope.launch {
                combine(repository.channels, repository.settings) { channels, settings ->
                    channels to settings
                }.collect { (channels, settings) ->
                    handleConfigurationChanged(channels, settings)
                }
            }
        }
    }

    override fun stop() {
        synchronized(stateLock) {
            if (!started) return
            started = false
            observerJob?.cancel()
            observerJob = null
            unregisterNetworkCallbackLocked()
            disconnectLocked(sendUnregister = false, reason = "stopped")
            activeTarget = null
            reconnectAttempt = 0
            _state.value = BridgeConnectionState(status = BridgeStatus.DISABLED)
        }
    }

    override fun reconnectNow() {
        synchronized(stateLock) {
            if (!started) return
            val target = activeTarget ?: return
            reconnectAttempt = 0
            reconnectJob?.cancel()
            reconnectJob = null
            if (currentWebSocket != null) {
                disconnectLocked(sendUnregister = false, reason = "manual_reconnect")
            }
            openSocketLocked(target, isReconnect = false)
        }
    }

    override fun onWakeupPulse() {
        synchronized(stateLock) {
            if (!started) return
            val target = activeTarget ?: return
            if (!isConnected && !isConnecting) {
                reconnectAttempt = 0
                reconnectJob?.cancel()
                reconnectJob = null
                openSocketLocked(target, isReconnect = true)
            }
        }
    }

    private fun handleConfigurationChanged(
        channels: List<ChannelConfig>,
        settings: AppSettings
    ) {
        val resolution = resolveTarget(channels)
        val currentAlias = settings.deviceAlias.trim().ifBlank { AppSettings.DEFAULT_DEVICE_ALIAS }

        synchronized(stateLock) {
            if (!started) return
            when (resolution) {
                is TargetResolution.Disabled -> {
                    val hadTarget = activeTarget != null || currentWebSocket != null
                    if (hadTarget) {
                        disconnectLocked(sendUnregister = true, reason = "disabled")
                    } else {
                        reconnectJob?.cancel()
                        reconnectJob = null
                    }
                    activeTarget = null
                    reconnectAttempt = 0
                    _state.value = BridgeConnectionState(status = BridgeStatus.DISABLED)
                }

                is TargetResolution.Invalid -> {
                    val hadTarget = activeTarget != null || currentWebSocket != null
                    if (hadTarget) {
                        disconnectLocked(sendUnregister = true, reason = "invalid_config")
                    } else {
                        reconnectJob?.cancel()
                        reconnectJob = null
                    }
                    activeTarget = null
                    reconnectAttempt = 0
                    _state.value = BridgeConnectionState(
                        status = BridgeStatus.ERROR,
                        channelId = resolution.channelId,
                        endpoint = resolution.endpoint,
                        lastError = resolution.errorMessage
                    )
                }

                is TargetResolution.Active -> {
                    val previous = activeTarget
                    if (previous != resolution) {
                        val endpointChanged = previous != null && previous.wsUrl != resolution.wsUrl
                        disconnectLocked(sendUnregister = endpointChanged, reason = "reconfigured")
                        activeTarget = resolution
                        reconnectAttempt = 0
                        openSocketLocked(resolution, isReconnect = false)
                    } else if (isConnected && lastSentAlias != null && lastSentAlias != currentAlias) {
                        val ws = currentWebSocket
                        if (ws != null) {
                            val payload = buildMetaPayload(type = "update_meta", deviceAlias = currentAlias)
                            if (runCatching { ws.send(payload.toString()) }.getOrDefault(false)) {
                                lastSentAlias = currentAlias
                                logger("WeComPingBridge sent update_meta alias=$currentAlias")
                            }
                        }
                    }
                }
            }
        }
    }

    private fun resolveTarget(channels: List<ChannelConfig>): TargetResolution {
        val candidates = channels.filter { channel ->
            channel.enabled &&
                channel.type == ChannelType.WECOM_APP &&
                (channel.payload as? ChannelPayload.WeComApp)?.pingEnabled == true
        }
        if (candidates.isEmpty()) {
            return TargetResolution.Disabled
        }

        for (candidate in candidates) {
            val payload = candidate.payload as ChannelPayload.WeComApp
            val wsUrl = payload.resolveBridgeWsUrl()
            val secret = payload.bridgeSecret.trim()
            if (isValidWsUrl(wsUrl) && secret.isNotEmpty()) {
                return TargetResolution.Active(
                    channelId = candidate.id,
                    wsUrl = wsUrl,
                    secret = secret
                )
            }
        }

        val first = candidates.first()
        val payload = first.payload as ChannelPayload.WeComApp
        val wsUrl = payload.resolveBridgeWsUrl()
        val secret = payload.bridgeSecret.trim()
        val errorMessage = when {
            wsUrl.isBlank() -> "未配置 Bridge WebSocket 地址，请填写自定义反代地址或 Bridge WS 地址"
            !isValidWsUrl(wsUrl) -> "Bridge WebSocket 地址无效，需以 ws:// 或 wss:// 开头"
            secret.isEmpty() -> "未填写 Bridge 通信密钥"
            else -> "Bridge 配置不完整"
        }
        return TargetResolution.Invalid(
            channelId = first.id,
            endpoint = wsUrl,
            errorMessage = errorMessage
        )
    }

    private fun openSocketLocked(target: TargetResolution.Active, isReconnect: Boolean) {
        reconnectJob?.cancel()
        reconnectJob = null
        isConnected = false
        isConnecting = true

        _state.update { prev ->
            val preserveTimestamps = prev.channelId == target.channelId && prev.endpoint == target.wsUrl
            BridgeConnectionState(
                status = if (isReconnect) BridgeStatus.RECONNECTING else BridgeStatus.CONNECTING,
                channelId = target.channelId,
                endpoint = target.wsUrl,
                lastConnectedAt = if (preserveTimestamps) prev.lastConnectedAt else null,
                lastPongAt = if (preserveTimestamps) prev.lastPongAt else null,
                lastError = if (isReconnect) prev.lastError else null
            )
        }

        val request = try {
            Request.Builder()
                .url(target.wsUrl)
                .header("Authorization", "Bearer ${target.secret}")
                .build()
        } catch (t: Throwable) {
            isConnecting = false
            _state.update { prev ->
                prev.copy(
                    status = BridgeStatus.ERROR,
                    channelId = target.channelId,
                    endpoint = target.wsUrl,
                    lastError = "Bridge 地址格式错误：${t.message ?: "无效 URL"}"
                )
            }
            return
        }

        logger("WeComPingBridge connecting to ${target.wsUrl} (reconnect=$isReconnect)")
        currentWebSocket = wsClient.newWebSocket(request, BridgeSocketListener(target))
    }

    private fun disconnectLocked(sendUnregister: Boolean, reason: String) {
        reconnectJob?.cancel()
        reconnectJob = null
        val ws = currentWebSocket
        val wasConnected = isConnected
        currentWebSocket = null
        isConnected = false
        isConnecting = false
        lastSentAlias = null

        if (ws != null) {
            if (sendUnregister && wasConnected) {
                val unregisterPayload = JSONObject().apply {
                    put("type", "unregister")
                    put("deviceId", deviceIdProvider())
                    put("sentAt", clock())
                }
                runCatching { ws.send(unregisterPayload.toString()) }
                logger("WeComPingBridge sent unregister before closing ($reason)")
            }
            runCatching { ws.close(WS_CLOSE_NORMAL, reason) }
        }
    }

    private fun scheduleReconnectLocked(
        target: TargetResolution.Active,
        delayMs: Long,
        status: BridgeStatus,
        errorMessage: String?
    ) {
        if (!started || activeTarget != target) return
        _state.update { prev ->
            prev.copy(
                status = status,
                channelId = target.channelId,
                endpoint = target.wsUrl,
                lastError = errorMessage
            )
        }
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(delayMs)
            synchronized(stateLock) {
                if (!started || activeTarget != target || isConnected || isConnecting) {
                    return@synchronized
                }
                openSocketLocked(target, isReconnect = true)
            }
        }
    }

    private fun nextBackoffDelayLocked(): Long {
        val list = if (backoffDelaysMs.isEmpty()) DEFAULT_BACKOFF_DELAYS_MS else backoffDelaysMs
        val index = reconnectAttempt.coerceAtMost(list.lastIndex)
        reconnectAttempt++
        return list[index]
    }

    private fun buildMetaPayload(type: String, deviceAlias: String): JSONObject = JSONObject().apply {
        put("type", type)
        put("deviceId", deviceIdProvider())
        put("deviceAlias", deviceAlias)
        put("model", deviceModelProvider())
        put("appVersion", appVersion)
        put("sentAt", clock())
    }

    private fun handlePingMessage(webSocket: WebSocket, json: JSONObject) {
        val requestId = json.optString("requestId").orEmpty()
        val pingSentAt = if (json.has("sentAt") && !json.isNull("sentAt")) {
            json.optLong("sentAt", clock())
        } else {
            clock()
        }

        scope.launch {
            val wakeLock = context?.let {
                WakeLockGuard.acquireTimedWakeLock(
                    context = it,
                    tag = PING_WAKE_LOCK_TAG,
                    timeoutMs = PING_WAKE_LOCK_TIMEOUT_MS
                )
            }
            try {
                val telemetry = telemetryCollector.collect()
                val repliedAt = clock()
                val pongPayload = JSONObject().apply {
                    put("type", "pong")
                    put("requestId", requestId)
                    put("sentAt", pingSentAt)
                    put("repliedAt", repliedAt)
                    put("telemetry", telemetry.toJson())
                }
                val sent = synchronized(stateLock) {
                    if (webSocket === currentWebSocket && isConnected) {
                        runCatching { webSocket.send(pongPayload.toString()) }.getOrDefault(false)
                    } else {
                        false
                    }
                }
                if (sent) {
                    _state.update { prev -> prev.copy(lastPongAt = repliedAt) }
                    logger("WeComPingBridge replied pong requestId=$requestId")
                }
            } catch (t: Throwable) {
                logger("WeComPingBridge failed to handle ping: ${t.message}")
            } finally {
                WakeLockGuard.releaseQuietly(wakeLock)
            }
        }
    }

    private fun registerNetworkCallbackLocked() {
        val appContext = context?.applicationContext ?: return
        if (networkCallback != null) return
        try {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    synchronized(stateLock) {
                        if (!started) return
                        val target = activeTarget ?: return
                        reconnectAttempt = 0
                        if (!isConnected && !isConnecting) {
                            reconnectJob?.cancel()
                            reconnectJob = null
                            openSocketLocked(target, isReconnect = true)
                        }
                    }
                }
            }
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(request, callback)
            networkCallback = callback
        } catch (t: Throwable) {
            logger("WeComPingBridge registerNetworkCallback failed: ${t.message}")
        }
    }

    private fun unregisterNetworkCallbackLocked() {
        val appContext = context?.applicationContext ?: return
        val callback = networkCallback ?: return
        networkCallback = null
        try {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return
            cm.unregisterNetworkCallback(callback)
        } catch (_: Throwable) {
            // Already unregistered or unavailable.
        }
    }

    private inner class BridgeSocketListener(
        private val target: TargetResolution.Active
    ) : WebSocketListener() {

        override fun onOpen(webSocket: WebSocket, response: Response) {
            synchronized(stateLock) {
                if (webSocket !== currentWebSocket || !started || activeTarget != target) {
                    runCatching { webSocket.close(WS_CLOSE_NORMAL, "stale") }
                    return
                }
                isConnecting = false
                isConnected = true
                reconnectAttempt = 0
                val alias = repository.settings.value.deviceAlias.trim()
                    .ifBlank { AppSettings.DEFAULT_DEVICE_ALIAS }
                val registerPayload = buildMetaPayload(type = "register", deviceAlias = alias)
                runCatching { webSocket.send(registerPayload.toString()) }
                lastSentAlias = alias

                val now = clock()
                _state.update { prev ->
                    prev.copy(
                        status = BridgeStatus.CONNECTED,
                        channelId = target.channelId,
                        endpoint = target.wsUrl,
                        lastConnectedAt = now,
                        lastError = null
                    )
                }
                logger("WeComPingBridge connected and registered alias=$alias")
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val isCurrent = synchronized(stateLock) {
                webSocket === currentWebSocket && started
            }
            if (!isCurrent) return

            val json = try {
                JSONObject(text)
            } catch (_: Throwable) {
                return
            }

            when (json.optString("type")) {
                "ping" -> handlePingMessage(webSocket, json)
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            synchronized(stateLock) {
                if (webSocket === currentWebSocket) {
                    runCatching { webSocket.close(WS_CLOSE_NORMAL, null) }
                }
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            synchronized(stateLock) {
                if (webSocket !== currentWebSocket) return
                currentWebSocket = null
                isConnected = false
                isConnecting = false
                lastSentAlias = null
                if (!started || activeTarget != target) return
                val delayMs = nextBackoffDelayLocked()
                logger("WeComPingBridge closed (code=$code), reconnecting in ${delayMs}ms")
                scheduleReconnectLocked(
                    target = target,
                    delayMs = delayMs,
                    status = BridgeStatus.RECONNECTING,
                    errorMessage = "连接已断开，正在重连"
                )
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            synchronized(stateLock) {
                if (webSocket !== currentWebSocket) return
                currentWebSocket = null
                isConnected = false
                isConnecting = false
                lastSentAlias = null
                if (!started || activeTarget != target) return

                val httpCode = response?.code
                if (httpCode == HTTP_UNAUTHORIZED) {
                    logger("WeComPingBridge auth failed (401), backing off ${authFailureBackoffMs}ms")
                    scheduleReconnectLocked(
                        target = target,
                        delayMs = authFailureBackoffMs,
                        status = BridgeStatus.ERROR,
                        errorMessage = AUTH_ERROR_MESSAGE
                    )
                } else {
                    val delayMs = nextBackoffDelayLocked()
                    val errorMsg = httpCode?.let { "Bridge 连接失败（HTTP $it）" }
                        ?: OkHttpFactory.friendlyNetworkError(t)
                    logger("WeComPingBridge failure: $errorMsg, reconnecting in ${delayMs}ms")
                    scheduleReconnectLocked(
                        target = target,
                        delayMs = delayMs,
                        status = BridgeStatus.RECONNECTING,
                        errorMessage = errorMsg
                    )
                }
            }
        }
    }

    companion object {
        private const val TAG = "SmsRelay"
        private const val PING_INTERVAL_SECONDS = 45L
        private const val PING_WAKE_LOCK_TAG = "SmsRelay:PingPong"
        private const val PING_WAKE_LOCK_TIMEOUT_MS = 10_000L
        private const val WS_CLOSE_NORMAL = 1000
        private const val HTTP_UNAUTHORIZED = 401
        const val AUTH_ERROR_MESSAGE = "Bridge 密钥校验失败"
        const val AUTH_FAILURE_BACKOFF_MS = 60_000L
        val DEFAULT_BACKOFF_DELAYS_MS = listOf(2_000L, 5_000L, 15_000L, 30_000L, 60_000L)

        internal fun isValidWsUrl(url: String): Boolean {
            val trimmed = url.trim()
            return trimmed.startsWith("ws://", ignoreCase = true) ||
                trimmed.startsWith("wss://", ignoreCase = true)
        }
    }
}
