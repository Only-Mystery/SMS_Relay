package com.smsrelay.app.domain

import com.smsrelay.app.model.AppSettings
import com.smsrelay.app.model.EventType
import com.smsrelay.app.model.ForwardRule
import com.smsrelay.app.model.RelayEvent
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

object TemplateRenderer {

    private val TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    private val DOUBLE_BRACE_REGEX = Regex("""\{\{\s*([a-zA-Z_]+)\s*\}\}""")
    private val SINGLE_BRACE_REGEX = Regex("""\{\s*([a-zA-Z_]+)\s*\}""")
    private val EMPTY_OPTIONAL_LINE_REGEX = Regex(
        """^\s*(?:来源|发件人|号码|卡槽|SIM|验证码|提取码|电量|电池|Sender|SIM|OTP)\s*[:：]\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val MULTIPLE_BLANK_LINES_REGEX = Regex("""\n{3,}""")

    fun formatTimestamp(timestampMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String {
        return Instant.ofEpochMilli(timestampMs).atZone(zoneId).format(TIME_FORMATTER)
    }

    fun buildTitle(event: RelayEvent, deviceAlias: String = ""): String {
        if (event.title.isNotBlank()) return event.title.trim()

        val alias = event.deviceAlias.ifBlank { deviceAlias }.trim()
        val prefix = if (alias.isNotEmpty()) "[$alias] " else ""
        val base = "$prefix${event.type.displayName}"
        return when (event.type) {
            EventType.SMS, EventType.CALL_INCOMING, EventType.CALL_MISSED -> {
                if (event.sender.isNotBlank()) "$base · ${event.sender.trim()}" else base
            }
            EventType.BATTERY_LOW, EventType.BATTERY_CHARGING, EventType.BATTERY_DISCHARGING -> {
                if (event.batteryLevel != null) "$base · ${event.batteryLevel}%" else base
            }
            EventType.TEST -> base
        }
    }

    fun formatSimLabel(event: RelayEvent, settings: AppSettings? = null): String {
        val customAlias = settings?.simAliasForSlot(event.simSlot).orEmpty()
        if (customAlias.isNotEmpty()) return customAlias
        if (event.simLabel.isNotBlank()) return event.simLabel.trim()
        return when (event.simSlot) {
            ForwardRule.SIM_SLOT_1 -> "SIM 1"
            ForwardRule.SIM_SLOT_2 -> "SIM 2"
            else -> ""
        }
    }

    fun buildReplacements(
        event: RelayEvent,
        formattedTitle: String = "",
        formattedContent: String = "",
        deviceAlias: String = "",
        zoneId: ZoneId = ZoneId.systemDefault(),
        settings: AppSettings? = null
    ): Map<String, String> {
        val effectiveDevice = event.deviceAlias.ifBlank { deviceAlias }.trim()
        val effectiveTitle = formattedTitle.ifBlank { buildTitle(event, effectiveDevice) }
        val effectiveContent = formattedContent.ifBlank { event.content }
        val simText = formatSimLabel(event, settings)
        val batteryText = event.batteryLevel?.let { "$it%" }.orEmpty()
        return mapOf(
            "title" to effectiveTitle,
            "content" to effectiveContent,
            "sender" to event.sender,
            "sim" to simText,
            "otp" to event.otpCode.orEmpty(),
            "time" to formatTimestamp(event.timestamp, zoneId),
            "event" to event.type.displayName,
            "event_type" to event.type.name,
            "device" to effectiveDevice,
            "battery" to batteryText
        )
    }

    fun render(
        event: RelayEvent,
        settings: AppSettings,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String {
        val template = settings.messageTemplate.ifBlank { AppSettings.DEFAULT_MESSAGE_TEMPLATE }
        val replacements = buildReplacements(
            event = event,
            deviceAlias = settings.deviceAlias,
            zoneId = zoneId,
            settings = settings
        )

        val substitutedLines = template.replace("\r\n", "\n").split('\n').mapNotNull { rawLine ->
            val hadOptionalPlaceholder = rawLine.contains('{') && (
                rawLine.contains("sim", ignoreCase = true) ||
                    rawLine.contains("otp", ignoreCase = true) ||
                    rawLine.contains("sender", ignoreCase = true) ||
                    rawLine.contains("battery", ignoreCase = true)
                )

            val renderedLine = substitutePlaceholders(rawLine, replacements)
                .replace("[] ", "")
                .replace("[]", "")

            if (hadOptionalPlaceholder && EMPTY_OPTIONAL_LINE_REGEX.matches(renderedLine)) {
                null
            } else {
                renderedLine.trimEnd()
            }
        }

        val joined = substitutedLines.joinToString("\n")
        return MULTIPLE_BLANK_LINES_REGEX.replace(joined, "\n\n").trim()
    }

    fun substitutePlaceholders(
        template: String,
        replacements: Map<String, String>,
        valueEncoder: (String) -> String = { it }
    ): String {
        val afterDouble = DOUBLE_BRACE_REGEX.replace(template) { match ->
            val key = match.groupValues[1].lowercase()
            val value = replacements[key]
            if (value != null) valueEncoder(value) else match.value
        }
        return SINGLE_BRACE_REGEX.replace(afterDouble) { match ->
            val key = match.groupValues[1].lowercase()
            val value = replacements[key]
            if (value != null) valueEncoder(value) else match.value
        }
    }
}
