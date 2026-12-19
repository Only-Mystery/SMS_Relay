package com.smsrelay.app.model

enum class MatchMode(val displayName: String) {
    ALL("全部匹配"),
    WHITELIST("白名单包含"),
    BLACKLIST("黑名单排除");

    companion object {
        fun fromNameOrDefault(name: String?, default: MatchMode = ALL): MatchMode {
            if (name.isNullOrBlank()) return default
            return entries.firstOrNull { it.name == name } ?: default
        }
    }
}

enum class MatchField(val displayName: String) {
    SENDER("发送方"),
    CONTENT("内容"),
    BOTH("发送方或内容");

    companion object {
        fun fromNameOrDefault(name: String?, default: MatchField = BOTH): MatchField {
            if (name.isNullOrBlank()) return default
            return entries.firstOrNull { it.name == name } ?: default
        }
    }
}

data class ForwardRule(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val eventTypes: Set<EventType> = setOf(EventType.SMS),
    val simSlotFilter: Int = SIM_SLOT_ALL,
    val matchMode: MatchMode = MatchMode.ALL,
    val matchField: MatchField = MatchField.BOTH,
    val pattern: String = "",
    val isRegex: Boolean = false,
    val targetChannelIds: Set<String> = emptySet(),
    val priority: Int = 0
) {
    companion object {
        const val SIM_SLOT_ALL = -1
        const val SIM_SLOT_1 = 0
        const val SIM_SLOT_2 = 1
    }
}
