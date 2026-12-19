package com.smsrelay.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.Business
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.automirrored.rounded.PhoneMissed
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Webhook
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smsrelay.app.model.ChannelConfig
import com.smsrelay.app.model.ChannelPayload
import com.smsrelay.app.model.ChannelType
import com.smsrelay.app.model.DeliveryStatus
import com.smsrelay.app.model.EventType
import com.smsrelay.app.ui.theme.MonospaceCodeStyle
import com.smsrelay.app.ui.theme.SmsRelayThemeTokens
import com.smsrelay.app.ui.theme.TabularNumberStyle
import com.smsrelay.app.ui.theme.channelBrandColor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun copyToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}

fun formatTimeShort(timestamp: Long): String {
    if (timestamp <= 0L) return "—"
    val now = System.currentTimeMillis()
    val diff = now - timestamp
    return when {
        diff in 0 until 60_000L -> "刚刚"
        diff in 60_000L until 3_600_000L -> "${diff / 60_000L} 分钟前"
        else -> SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))
    }
}

fun formatDateTimeFull(timestamp: Long): String {
    if (timestamp <= 0L) return "—"
    return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(timestamp))
}

fun channelIcon(type: ChannelType): ImageVector = when (type) {
    ChannelType.TELEGRAM -> Icons.AutoMirrored.Rounded.Send
    ChannelType.WECOM_APP -> Icons.Rounded.Business
    ChannelType.WECOM_BOT -> Icons.Rounded.Groups
    ChannelType.FEISHU_BOT -> Icons.Rounded.Forum
    ChannelType.GENERIC_WEBHOOK -> Icons.Rounded.Webhook
}

fun eventIcon(type: EventType): ImageVector = when (type) {
    EventType.SMS -> Icons.Rounded.Sms
    EventType.CALL_INCOMING -> Icons.Rounded.Call
    EventType.CALL_MISSED -> Icons.AutoMirrored.Rounded.PhoneMissed
    EventType.BATTERY_LOW -> Icons.Rounded.BatteryAlert
    EventType.BATTERY_CHARGING -> Icons.Rounded.BatteryChargingFull
    EventType.BATTERY_DISCHARGING -> Icons.Rounded.BatteryStd
    EventType.TEST -> Icons.Rounded.Science
}

fun maskSecret(raw: String, visiblePrefix: Int = 4, visibleSuffix: Int = 4): String {
    if (raw.isBlank()) return "未配置"
    if (raw.length <= visiblePrefix + visibleSuffix + 2) return "••••••"
    return "${raw.take(visiblePrefix)}••••${raw.takeLast(visibleSuffix)}"
}

fun channelTargetSummary(channel: ChannelConfig): String = when (val p = channel.payload) {
    is ChannelPayload.Telegram -> {
        val chat = p.chatId.ifBlank { "未填写 Chat ID" }
        val custom = if (p.apiBaseUrl.isNotBlank() && p.apiBaseUrl != ChannelPayload.Telegram.DEFAULT_API_BASE_URL) " · 反代" else ""
        val proxy = if (p.proxyType.name != "NONE") " · ${p.proxyType.name}" else ""
        "Chat: $chat$custom$proxy"
    }
    is ChannelPayload.WeComApp -> {
        val agent = p.agentId.ifBlank { "未填写" }
        val user = p.toUser.ifBlank { "@all" }
        "Agent: $agent · → $user"
    }
    is ChannelPayload.WeComBot -> {
        val host = extractHost(p.webhookUrl)
        if (host.isBlank()) "未填写 Webhook" else "$host · ${p.msgType.wireValue}"
    }
    is ChannelPayload.FeishuBot -> {
        val host = extractHost(p.webhookUrl)
        val signed = if (p.signSecret.isNotBlank()) " · 已加签" else ""
        if (host.isBlank()) "未填写 Webhook" else "$host$signed"
    }
    is ChannelPayload.GenericWebhook -> {
        val host = extractHost(p.url)
        if (host.isBlank()) "未填写 URL" else "${p.method.wireValue} · $host"
    }
}

private fun extractHost(url: String): String {
    if (url.isBlank()) return ""
    return url.removePrefix("https://")
        .removePrefix("http://")
        .substringBefore('/')
        .substringBefore('?')
        .take(32)
}

@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    borderColor: Color = SmsRelayThemeTokens.colors.cardBorder,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(20.dp)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) Modifier.clip(shape).clickable(onClick = onClick) else Modifier
            ),
        shape = shape,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            content = content
        )
    }
}

@Composable
fun StatusPill(
    text: String,
    color: Color,
    backgroundColor: Color,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(backgroundColor)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(13.dp)
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = color,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun DeliveryStatusPill(
    status: DeliveryStatus,
    modifier: Modifier = Modifier
) {
    val ext = SmsRelayThemeTokens.colors
    val (fg, bg) = when (status) {
        DeliveryStatus.SUCCESS -> ext.success to ext.successContainer
        DeliveryStatus.FAILED -> ext.danger to ext.dangerContainer
        DeliveryStatus.RETRYING -> ext.warning to ext.warningContainer
        DeliveryStatus.PENDING -> MaterialTheme.colorScheme.onSurfaceVariant to ext.neutralContainer
    }
    StatusPill(
        text = status.displayName,
        color = fg,
        backgroundColor = bg,
        modifier = modifier
    )
}

@Composable
fun ChannelBadge(
    type: ChannelType,
    label: String = type.shortLabel,
    modifier: Modifier = Modifier
) {
    val brand = channelBrandColor(type)
    val bg = brand.copy(alpha = if (SmsRelayThemeTokens.colors.isDark) 0.22f else 0.12f)
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = channelIcon(type),
            contentDescription = null,
            tint = brand,
            modifier = Modifier.size(12.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = brand,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun ChannelIconBox(
    type: ChannelType,
    size: Dp = 42.dp,
    modifier: Modifier = Modifier
) {
    val brand = channelBrandColor(type)
    val bg = brand.copy(alpha = if (SmsRelayThemeTokens.colors.isDark) 0.22f else 0.12f)
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(14.dp))
            .background(bg),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = channelIcon(type),
            contentDescription = type.displayName,
            tint = brand,
            modifier = Modifier.size(size * 0.52f)
        )
    }
}

@Composable
fun OtpChip(
    code: String,
    onCopied: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val primary = MaterialTheme.colorScheme.primary
    val container = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(container)
            .border(1.dp, primary.copy(alpha = 0.28f), RoundedCornerShape(10.dp))
            .clickable {
                copyToClipboard(context, "验证码", code)
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCopied?.invoke(code)
            }
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(
            text = "码 $code",
            style = MonospaceCodeStyle.copy(fontWeight = FontWeight.Bold, fontSize = 12.5.sp),
            color = primary,
            maxLines = 1
        )
        Icon(
            imageVector = Icons.Rounded.ContentCopy,
            contentDescription = "复制验证码",
            tint = primary,
            modifier = Modifier.size(13.dp)
        )
    }
}

@Composable
fun AnimatedLiveDot(
    isLive: Boolean,
    liveColor: Color = SmsRelayThemeTokens.colors.success,
    idleColor: Color = SmsRelayThemeTokens.colors.textTertiary,
    size: Dp = 10.dp,
    modifier: Modifier = Modifier
) {
    if (!isLive) {
        Box(
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .background(idleColor.copy(alpha = 0.6f))
        )
        return
    }
    val transition = rememberInfiniteTransition(label = "liveDotPulse")
    val scale by transition.animateFloat(
        initialValue = 1f,
        targetValue = 2.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulseScale"
    )
    val alpha by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulseAlpha"
    )

    Box(
        modifier = modifier.size(size * 2f),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .scale(scale)
                .alpha(alpha)
                .clip(CircleShape)
                .background(liveColor)
        )
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(liveColor)
        )
    }
}

@Composable
fun MetricTile(
    label: String,
    value: String,
    subValue: String? = null,
    accentColor: Color = MaterialTheme.colorScheme.onSurface,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, SmsRelayThemeTokens.colors.cardBorder)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = TabularNumberStyle,
                color = accentColor,
                maxLines = 1,
                softWrap = false
            )
            if (!subValue.isNullOrBlank()) {
                Text(
                    text = subValue,
                    style = MaterialTheme.typography.labelSmall,
                    color = SmsRelayThemeTokens.colors.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun EmptyStateCard(
    icon: ImageVector,
    title: String,
    description: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    SectionCard(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 32.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp)
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (actionLabel != null && onAction != null) {
                Spacer(modifier = Modifier.height(18.dp))
                Button(
                    onClick = onAction,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary
                    ),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)
                ) {
                    Text(text = actionLabel, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
fun SecretOutlinedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    supportingText: String? = null,
    isError: Boolean = false
) {
    var visible by rememberSaveable { mutableStateOf(false) }

    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it, color = SmsRelayThemeTokens.colors.textTertiary) } },
        supportingText = supportingText?.let { { Text(it) } },
        isError = isError,
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(
                    imageVector = if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = if (visible) "隐藏密钥" else "显示密钥",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline
        )
    )
}

@Composable
fun <T> PillSegmentedSelector(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    labelProvider: (T) -> String,
    modifier: Modifier = Modifier
) {
    val containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(containerColor)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isSelected) MaterialTheme.colorScheme.surface else Color.Transparent)
                    .clickable { onSelect(option) }
                    .padding(vertical = 8.dp, horizontal = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = labelProvider(option),
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                    ),
                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun SectionHeaderRow(
    title: String,
    trailing: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
        if (trailing != null) {
            Spacer(modifier = Modifier.width(8.dp))
            trailing()
        }
    }
}
