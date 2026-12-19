package com.smsrelay.app.model

data class RelayEvent(
    val id: String,
    val type: EventType,
    val title: String,
    val content: String,
    val sender: String = "",
    val simSlot: Int = ForwardRule.SIM_SLOT_ALL,
    val simLabel: String = "",
    val otpCode: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
    val deviceAlias: String = "",
    val batteryLevel: Int? = null
)
