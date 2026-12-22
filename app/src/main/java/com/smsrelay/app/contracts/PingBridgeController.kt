package com.smsrelay.app.contracts

import kotlinx.coroutines.flow.StateFlow

enum class BridgeStatus {
    DISABLED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    ERROR
}

data class BridgeConnectionState(
    val status: BridgeStatus = BridgeStatus.DISABLED,
    val channelId: String? = null,
    val endpoint: String = "",
    val lastConnectedAt: Long? = null,
    val lastPongAt: Long? = null,
    val lastError: String? = null
)

interface PingBridgeController {
    val state: StateFlow<BridgeConnectionState>
    fun start()
    fun stop()
    fun reconnectNow()
    fun onWakeupPulse()
}
