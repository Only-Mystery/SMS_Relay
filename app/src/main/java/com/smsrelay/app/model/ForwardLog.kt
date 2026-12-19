package com.smsrelay.app.model

enum class DeliveryStatus(val displayName: String) {
    PENDING("待发送"),
    SUCCESS("成功"),
    FAILED("失败"),
    RETRYING("重试中");

    companion object {
        fun fromNameOrDefault(name: String?, default: DeliveryStatus = PENDING): DeliveryStatus {
            if (name.isNullOrBlank()) return default
            return entries.firstOrNull { it.name == name } ?: default
        }
    }
}

data class ChannelDeliveryResult(
    val channelId: String,
    val channelName: String,
    val channelType: ChannelType,
    val status: DeliveryStatus,
    val latencyMs: Long = 0L,
    val httpCode: Int? = null,
    val errorMessage: String? = null,
    val attemptCount: Int = 1,
    val timestamp: Long = System.currentTimeMillis()
)

data class ForwardLog(
    val id: String,
    val event: RelayEvent,
    val matchedRuleNames: List<String> = emptyList(),
    val deliveries: List<ChannelDeliveryResult> = emptyList(),
    val overallStatus: DeliveryStatus = DeliveryStatus.PENDING,
    val createdAt: Long = System.currentTimeMillis()
)
