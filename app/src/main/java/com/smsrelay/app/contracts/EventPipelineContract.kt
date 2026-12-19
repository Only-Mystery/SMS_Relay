package com.smsrelay.app.contracts

import com.smsrelay.app.model.RelayEvent

interface EventPipelineContract {
    suspend fun submitEvent(event: RelayEvent)
    suspend fun retryLog(logId: String)
    suspend fun retryFailedChannel(logId: String, channelId: String)
    suspend fun triggerSimulatedSms()
}
