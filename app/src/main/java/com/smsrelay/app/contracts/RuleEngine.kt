package com.smsrelay.app.contracts

import com.smsrelay.app.model.AppSettings
import com.smsrelay.app.model.ChannelConfig
import com.smsrelay.app.model.ForwardRule
import com.smsrelay.app.model.RelayEvent

data class MatchResult(
    val matchedRules: List<ForwardRule>,
    val targetChannels: List<ChannelConfig>,
    val usedGlobalFallback: Boolean = false
)

interface RuleEngine {
    fun evaluate(
        event: RelayEvent,
        rules: List<ForwardRule>,
        channels: List<ChannelConfig>,
        settings: AppSettings
    ): MatchResult

    fun matchesRule(event: RelayEvent, rule: ForwardRule): Boolean
}
