package com.smsrelay.app.ui.theme

import androidx.compose.ui.graphics.Color
import com.smsrelay.app.model.ChannelType
import com.smsrelay.app.model.DeliveryStatus
import com.smsrelay.app.model.EventType

// Brand — Cool Indigo & Cyan-Teal
val BrandIndigo = Color(0xFF2563EB)
val BrandIndigoDeep = Color(0xFF1D4ED8)
val BrandIndigoSoft = Color(0xFFDBEAFE)
val BrandCyan = Color(0xFF0891B2)
val BrandCyanBright = Color(0xFF06B6D4)
val BrandCyanSoft = Color(0xFFCFFAFE)

// Light surfaces
val LightBackground = Color(0xFFF6F8FC)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceElevated = Color(0xFFF0F4FA)
val LightSurfaceVariant = Color(0xFFE8EEF7)
val LightOutline = Color(0xFFD6DFEC)
val LightOutlineSubtle = Color(0xFFE6ECF5)
val LightTextPrimary = Color(0xFF0F172A)
val LightTextSecondary = Color(0xFF475569)
val LightTextTertiary = Color(0xFF64748B)

// Dark surfaces
val DarkBackground = Color(0xFF0B1120)
val DarkSurface = Color(0xFF131C31)
val DarkSurfaceElevated = Color(0xFF1A2540)
val DarkSurfaceVariant = Color(0xFF223052)
val DarkOutline = Color(0xFF2B3B5E)
val DarkOutlineSubtle = Color(0xFF1E2B47)
val DarkTextPrimary = Color(0xFFF1F5F9)
val DarkTextSecondary = Color(0xFF94A3B8)
val DarkTextTertiary = Color(0xFF64748B)

// Semantic status colors
val StatusEmerald = Color(0xFF10B981)
val StatusEmeraldSoft = Color(0xFFD1FAE5)
val StatusEmeraldDarkSoft = Color(0xFF064E3B)

val StatusAmber = Color(0xFFF59E0B)
val StatusAmberSoft = Color(0xFFFEF3C7)
val StatusAmberDarkSoft = Color(0xFF451A03)

val StatusRose = Color(0xFFEF4444)
val StatusRoseSoft = Color(0xFFFEE2E2)
val StatusRoseDarkSoft = Color(0xFF450A0A)

val StatusSlate = Color(0xFF64748B)
val StatusSlateSoft = Color(0xFFE2E8F0)
val StatusSlateDarkSoft = Color(0xFF1E293B)

// Channel brand colors
val ChannelTelegram = Color(0xFF229ED9)
val ChannelWeCom = Color(0xFF07C160)
val ChannelFeishu = Color(0xFF3370FF)
val ChannelWebhook = Color(0xFF7C3AED)

fun channelBrandColor(type: ChannelType): Color = when (type) {
    ChannelType.TELEGRAM -> ChannelTelegram
    ChannelType.WECOM_APP -> ChannelWeCom
    ChannelType.WECOM_BOT -> Color(0xFF059669)
    ChannelType.FEISHU_BOT -> ChannelFeishu
    ChannelType.GENERIC_WEBHOOK -> ChannelWebhook
}

fun deliveryStatusColor(status: DeliveryStatus): Color = when (status) {
    DeliveryStatus.SUCCESS -> StatusEmerald
    DeliveryStatus.FAILED -> StatusRose
    DeliveryStatus.RETRYING -> StatusAmber
    DeliveryStatus.PENDING -> StatusSlate
}

fun eventAccentColor(type: EventType): Color = when (type) {
    EventType.SMS -> BrandIndigo
    EventType.CALL_INCOMING -> StatusEmerald
    EventType.CALL_MISSED -> StatusAmber
    EventType.BATTERY_LOW -> StatusRose
    EventType.BATTERY_CHARGING -> StatusEmerald
    EventType.BATTERY_DISCHARGING -> StatusSlate
    EventType.TEST -> BrandCyan
}
