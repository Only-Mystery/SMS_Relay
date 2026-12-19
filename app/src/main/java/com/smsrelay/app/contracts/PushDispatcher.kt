package com.smsrelay.app.contracts

import com.smsrelay.app.model.ChannelConfig
import com.smsrelay.app.model.RelayEvent

data class PushResult(
    val success: Boolean,
    val httpCode: Int? = null,
    val latencyMs: Long = 0L,
    val errorMessage: String? = null,
    val rawResponseSnippet: String? = null
)

interface PushDispatcher {
    suspend fun send(
        channel: ChannelConfig,
        event: RelayEvent,
        formattedTitle: String,
        formattedContent: String
    ): PushResult

    suspend fun test(
        channel: ChannelConfig,
        deviceAlias: String
    ): PushResult
}
