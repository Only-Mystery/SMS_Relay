package com.smsrelay.app.domain

import com.smsrelay.app.contracts.MatchResult
import com.smsrelay.app.contracts.RuleEngine
import com.smsrelay.app.model.AppSettings
import com.smsrelay.app.model.ChannelConfig
import com.smsrelay.app.model.ForwardRule
import com.smsrelay.app.model.MatchField
import com.smsrelay.app.model.MatchMode
import com.smsrelay.app.model.RelayEvent

class DefaultRuleEngine : RuleEngine {

    override fun evaluate(
        event: RelayEvent,
        rules: List<ForwardRule>,
        channels: List<ChannelConfig>,
        settings: AppSettings
    ): MatchResult {
        if (!settings.masterEnabled) {
            return MatchResult(emptyList(), emptyList(), usedGlobalFallback = false)
        }

        val enabledChannels = channels.filter { it.enabled }
        if (enabledChannels.isEmpty()) {
            return MatchResult(emptyList(), emptyList(), usedGlobalFallback = false)
        }
        val enabledById = enabledChannels.associateBy { it.id }

        val sortedEnabledRules = rules
            .filter { it.enabled }
            .sortedByDescending { it.priority }

        val blockedChannelIds = LinkedHashSet<String>()
        var globallyBlocked = false

        val matchedPositiveRules = mutableListOf<ForwardRule>()
        val targetChannelIds = LinkedHashSet<String>()

        for (rule in sortedEnabledRules) {
            if (!matchesRule(event, rule)) continue

            when (rule.matchMode) {
                MatchMode.BLACKLIST -> {
                    if (rule.targetChannelIds.isEmpty()) {
                        globallyBlocked = true
                    } else {
                        blockedChannelIds.addAll(rule.targetChannelIds)
                    }
                }
                MatchMode.ALL, MatchMode.WHITELIST -> {
                    matchedPositiveRules.add(rule)
                    if (rule.targetChannelIds.isEmpty()) {
                        targetChannelIds.addAll(enabledById.keys)
                    } else {
                        rule.targetChannelIds.forEach { channelId ->
                            if (enabledById.containsKey(channelId)) {
                                targetChannelIds.add(channelId)
                            }
                        }
                    }
                }
            }
        }

        if (globallyBlocked) {
            return MatchResult(emptyList(), emptyList(), usedGlobalFallback = false)
        }

        if (matchedPositiveRules.isNotEmpty()) {
            val resolvedChannels = targetChannelIds
                .filterNot { it in blockedChannelIds }
                .mapNotNull { enabledById[it] }
            return MatchResult(
                matchedRules = matchedPositiveRules,
                targetChannels = resolvedChannels,
                usedGlobalFallback = false
            )
        }

        if (settings.globalForwardEnabled) {
            val fallbackChannels = enabledChannels.filterNot { it.id in blockedChannelIds }
            return MatchResult(
                matchedRules = emptyList(),
                targetChannels = fallbackChannels,
                usedGlobalFallback = fallbackChannels.isNotEmpty()
            )
        }

        return MatchResult(emptyList(), emptyList(), usedGlobalFallback = false)
    }

    override fun matchesRule(event: RelayEvent, rule: ForwardRule): Boolean {
        if (!rule.enabled) return false
        if (rule.eventTypes.isNotEmpty() && event.type !in rule.eventTypes) return false
        if (rule.simSlotFilter != ForwardRule.SIM_SLOT_ALL && event.simSlot != rule.simSlotFilter) {
            return false
        }

        return when (rule.matchMode) {
            MatchMode.ALL -> true
            MatchMode.WHITELIST -> matchesPattern(event, rule)
            MatchMode.BLACKLIST -> matchesPattern(event, rule)
        }
    }

    private fun matchesPattern(event: RelayEvent, rule: ForwardRule): Boolean {
        val rawPattern = rule.pattern.trim()
        if (rawPattern.isEmpty()) return false

        val fieldsToCheck = when (rule.matchField) {
            MatchField.SENDER -> listOf(event.sender)
            MatchField.CONTENT -> listOf(event.content)
            MatchField.BOTH -> listOf(event.sender, event.content)
        }

        return if (rule.isRegex) {
            val regex = try {
                Regex(rawPattern, RegexOption.IGNORE_CASE)
            } catch (_: IllegalArgumentException) {
                return false
            }
            fieldsToCheck.any { text -> regex.containsMatchIn(text) }
        } else {
            val keywords = rawPattern
                .split('|', '\n', '\r', ',', '，')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (keywords.isEmpty()) return false
            fieldsToCheck.any { text ->
                keywords.any { kw -> text.contains(kw, ignoreCase = true) }
            }
        }
    }
}
