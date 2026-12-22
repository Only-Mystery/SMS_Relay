package com.smsrelay.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SimCard
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.smsrelay.app.contracts.BridgeConnectionState
import com.smsrelay.app.contracts.BridgeStatus
import com.smsrelay.app.contracts.HealthReport
import com.smsrelay.app.contracts.RelayStats
import com.smsrelay.app.model.AppSettings
import com.smsrelay.app.model.DeliveryStatus
import com.smsrelay.app.model.ForwardLog
import com.smsrelay.app.ui.components.AnimatedLiveDot
import com.smsrelay.app.ui.components.DeliveryStatusPill
import com.smsrelay.app.ui.components.EmptyStateCard
import com.smsrelay.app.ui.components.MetricTile
import com.smsrelay.app.ui.components.OtpChip
import com.smsrelay.app.ui.components.SectionCard
import com.smsrelay.app.ui.components.SectionHeaderRow
import com.smsrelay.app.ui.components.StatusPill
import com.smsrelay.app.ui.components.eventIcon
import com.smsrelay.app.ui.components.formatTimeShort
import com.smsrelay.app.ui.theme.BrandCyan
import com.smsrelay.app.ui.theme.BrandIndigo
import com.smsrelay.app.ui.theme.BrandIndigoDeep
import com.smsrelay.app.ui.theme.SmsRelayThemeTokens
import com.smsrelay.app.ui.theme.eventAccentColor

@Composable
fun OverviewScreen(
    settings: AppSettings,
    stats: RelayStats,
    healthReport: HealthReport?,
    recentLogs: List<ForwardLog>,
    isSimulating: Boolean,
    isRefreshingHealth: Boolean,
    bridgeState: BridgeConnectionState = BridgeConnectionState(),
    onToggleMaster: (Boolean) -> Unit,
    onRequestPermissions: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onOpenHuaweiStartup: () -> Unit,
    onOpenNotificationListener: () -> Unit = {},
    onOpenPowerSettings: () -> Unit = {},
    onTriggerSimulatedSms: () -> Unit,
    onRefreshHealth: () -> Unit,
    onReconnectPingBridge: () -> Unit = {},
    onNavigateToLogs: () -> Unit,
    onNavigateToChannels: () -> Unit,
    onOtpCopied: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = SmsRelayThemeTokens.colors
    val successRate = if (stats.todayTotal > 0) {
        "${((stats.todaySuccess * 100f) / stats.todayTotal).toInt()}%"
    } else {
        "—"
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Hero Service Status Card
        item {
            HeroServiceCard(
                masterEnabled = settings.masterEnabled,
                serviceRunning = healthReport?.serviceRunning ?: false,
                notificationListenerEnabled = healthReport?.notificationListenerEnabled ?: false,
                screenOffKeepAlive = settings.screenOffKeepAlive,
                deviceAlias = settings.deviceAlias,
                activeChannels = stats.enabledChannelCount,
                activeRules = stats.enabledRuleCount,
                bridgeState = bridgeState,
                onToggleMaster = onToggleMaster,
                onReconnectPingBridge = onReconnectPingBridge
            )
        }

        // 3-Column Metrics Strip
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    label = "今日转发",
                    value = stats.todayTotal.toString(),
                    subValue = if (stats.todayFailed > 0) "${stats.todayFailed} 条失败" else "运行平稳",
                    accentColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "累计记录",
                    value = stats.totalLogs.toString(),
                    subValue = when {
                        stats.averageLatencyMs > 0 -> "均延 ${stats.averageLatencyMs}ms"
                        stats.lastSuccessAt != null -> "上次成功 ${formatTimeShort(stats.lastSuccessAt)}"
                        stats.totalLogs > 0 -> "尚无成功记录"
                        else -> "暂无记录"
                    },
                    accentColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "成功率",
                    value = successRate,
                    subValue = when {
                        stats.todayTotal == 0 -> "待触发"
                        stats.todaySuccess == 0 -> "失败 ${stats.todayFailed} 条"
                        else -> "今日 ${stats.todaySuccess} 条"
                    },
                    accentColor = if (stats.todayFailed == 0 && stats.todaySuccess > 0) ext.success else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Device SIM + Battery Status Strip
        item {
            DeviceStatusStrip(healthReport = healthReport, settings = settings)
        }

        // Quick Action Row
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onTriggerSimulatedSms,
                    enabled = !isSimulating,
                    modifier = Modifier.weight(1.2f).height(48.dp),
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp)
                ) {
                    if (isSimulating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Science,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isSimulating) "发送中..." else "模拟短信测试",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                OutlinedButton(
                    onClick = onRefreshHealth,
                    enabled = !isRefreshingHealth,
                    modifier = Modifier.weight(0.9f).height(48.dp),
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp)
                ) {
                    if (isRefreshingHealth) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("刷新状态", maxLines = 1, softWrap = false)
                }
            }
        }

        // Prompt if no enabled channels yet
        if (stats.enabledChannelCount == 0) {
            item {
                SectionCard(
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
                    borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
                    onClick = onNavigateToChannels
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.RocketLaunch,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "尚未启用任何推送通道",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "点击前往添加 Telegram、企微、飞书或 Webhook",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        // Permissions & Keep-alive Health Card
        item {
            HealthCheckCard(
                healthReport = healthReport,
                onRequestPermissions = onRequestPermissions,
                onOpenBatterySettings = onOpenBatterySettings,
                onOpenNotificationListener = onOpenNotificationListener,
                onOpenPowerSettings = onOpenPowerSettings,
                onOpenHuaweiStartup = onOpenHuaweiStartup
            )
        }

        // Recent Forward Preview
        item {
            SectionHeaderRow(
                title = "最近转发",
                trailing = if (recentLogs.isNotEmpty()) {
                    {
                        TextButton(onClick = onNavigateToLogs, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Text("查看全部")
                        }
                    }
                } else null
            )
        }

        if (recentLogs.isEmpty()) {
            item {
                EmptyStateCard(
                    icon = Icons.Rounded.Science,
                    title = "暂无转发记录",
                    description = "点击上方「模拟短信测试」，立即体验完整转发链路与验证码识别效果。"
                )
            }
        } else {
            item {
                SectionCard(contentPadding = PaddingValues(vertical = 4.dp)) {
                    recentLogs.take(4).forEachIndexed { index, log ->
                        RecentLogRow(
                            log = log,
                            onClick = onNavigateToLogs,
                            onOtpCopied = onOtpCopied
                        )
                        if (index < recentLogs.take(4).lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                color = SmsRelayThemeTokens.colors.cardBorder
                            )
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun HeroServiceCard(
    masterEnabled: Boolean,
    serviceRunning: Boolean,
    notificationListenerEnabled: Boolean,
    screenOffKeepAlive: Boolean,
    deviceAlias: String,
    activeChannels: Int,
    activeRules: Int,
    bridgeState: BridgeConnectionState,
    onToggleMaster: (Boolean) -> Unit,
    onReconnectPingBridge: () -> Unit
) {
    val gradient = if (masterEnabled) {
        Brush.linearGradient(colors = listOf(BrandIndigoDeep, BrandIndigo, BrandCyan))
    } else {
        Brush.linearGradient(colors = listOf(Color(0xFF334155), Color(0xFF475569)))
    }
    val baseCaptureLabel = if (notificationListenerEnabled) {
        "广播 + 短信库 + 通知 三重监听"
    } else {
        "广播 + 短信库 双重监听"
    }
    val captureModeLabel = if (screenOffKeepAlive) {
        "$baseCaptureLabel · 熄屏守护中"
    } else {
        baseCaptureLabel
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(gradient)
            .padding(20.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AnimatedLiveDot(
                        isLive = masterEnabled,
                        liveColor = Color(0xFF34D399),
                        idleColor = Color(0xFFCBD5E1),
                        size = 9.dp
                    )
                    Column {
                        Text(
                            text = if (masterEnabled) {
                                if (serviceRunning) "后台监听运行中" else "已开启 · 等待服务启动"
                            } else {
                                "转发服务已暂停"
                            },
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White
                        )
                        Text(
                            text = if (masterEnabled) {
                                captureModeLabel
                            } else {
                                "${deviceAlias.ifBlank { AppSettings.DEFAULT_DEVICE_ALIAS }} · $activeChannels 个通道 · $activeRules 条规则"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.88f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Switch(
                    checked = masterEnabled,
                    onCheckedChange = onToggleMaster,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = BrandIndigoDeep,
                        checkedTrackColor = Color.White,
                        uncheckedThumbColor = Color.White,
                        uncheckedTrackColor = Color.White.copy(alpha = 0.28f),
                        uncheckedBorderColor = Color.Transparent
                    )
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                HeroBadge(
                    text = if (masterEnabled) {
                        "${deviceAlias.ifBlank { AppSettings.DEFAULT_DEVICE_ALIAS }} · $activeChannels 通道 · $activeRules 规则"
                    } else {
                        "开启开关后恢复实时监听"
                    }
                )
                HeroBadge(text = "信递 SmsRelay")
            }

            if (bridgeState.status != BridgeStatus.DISABLED) {
                val canReconnect = bridgeState.status == BridgeStatus.ERROR ||
                    bridgeState.status == BridgeStatus.RECONNECTING
                val dotColor = when (bridgeState.status) {
                    BridgeStatus.CONNECTED -> Color(0xFF34D399)
                    BridgeStatus.CONNECTING -> Color(0xFFCBD5E1)
                    BridgeStatus.RECONNECTING -> Color(0xFFFBBF24)
                    BridgeStatus.ERROR -> Color(0xFFF87171)
                    BridgeStatus.DISABLED -> Color.Transparent
                }
                val pingStatusText = when (bridgeState.status) {
                    BridgeStatus.CONNECTED -> "企微 Ping：已连接"
                    BridgeStatus.CONNECTING -> "企微 Ping：连接中"
                    BridgeStatus.RECONNECTING -> "企微 Ping：重连中"
                    BridgeStatus.ERROR -> {
                        val detail = bridgeState.lastError?.takeIf { it.isNotBlank() }
                        if (detail != null) "企微 Ping：异常 · $detail" else "企微 Ping：异常"
                    }
                    BridgeStatus.DISABLED -> ""
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.White.copy(alpha = 0.14f))
                        .then(
                            if (canReconnect) Modifier.clickable(onClick = onReconnectPingBridge) else Modifier
                        )
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    Text(
                        text = pingStatusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.95f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (canReconnect) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "重连企微 Ping",
                                tint = Color.White,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "重连",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroBadge(text: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color.White.copy(alpha = 0.16f))
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = 0.95f),
            maxLines = 1
        )
    }
}

@Composable
private fun DeviceStatusStrip(
    healthReport: HealthReport?,
    settings: AppSettings
) {
    val ext = SmsRelayThemeTokens.colors
    val sims = healthReport?.simSlots.orEmpty()
    val battery = healthReport?.battery

    SectionCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.SimCard,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                if (sims.isEmpty()) {
                    Text(
                        text = "未读取到 SIM 信息（授予电话权限后显示）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        sims.take(2).forEach { sim ->
                            val customAlias = settings.simAliasForSlot(sim.slotIndex)
                            val label = if (customAlias.isNotEmpty()) {
                                "SIM${sim.slotIndex + 1} · ${customAlias.take(8)}"
                            } else {
                                buildString {
                                    append("SIM${sim.slotIndex + 1} ")
                                    append(sim.carrierName.ifBlank { sim.displayName }.take(6))
                                }
                            }
                            StatusPill(
                                text = label,
                                color = MaterialTheme.colorScheme.primary,
                                backgroundColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                            )
                        }
                    }
                }
            }

            if (battery != null) {
                val batteryColor = when {
                    battery.isCharging -> ext.success
                    battery.levelPercent <= 20 -> ext.danger
                    else -> MaterialTheme.colorScheme.onSurface
                }
                val icon = when {
                    battery.isCharging -> Icons.Rounded.BatteryChargingFull
                    battery.levelPercent <= 20 -> Icons.Rounded.BatteryAlert
                    else -> Icons.Rounded.BatteryFull
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier.padding(start = 8.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = batteryColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "${battery.levelPercent}%",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = batteryColor
                    )
                }
            }
        }
    }
}

@Composable
private fun HealthCheckCard(
    healthReport: HealthReport?,
    onRequestPermissions: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onOpenNotificationListener: () -> Unit,
    onOpenPowerSettings: () -> Unit,
    onOpenHuaweiStartup: () -> Unit
) {
    val ext = SmsRelayThemeTokens.colors
    val permissions = healthReport?.permissions.orEmpty()
    val missingCount = permissions.count { !it.granted } +
        (if (healthReport?.ignoringBatteryOptimizations == false) 1 else 0) +
        (if (healthReport?.notificationListenerEnabled == false) 1 else 0) +
        (if (healthReport?.isPowerSaveMode == true) 1 else 0)

    SectionCard(contentPadding = PaddingValues(16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Shield,
                    contentDescription = null,
                    tint = if (missingCount == 0 && healthReport != null) ext.success else ext.warning,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = "权限与保活体检",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            if (healthReport != null) {
                StatusPill(
                    text = if (missingCount == 0) "全部就绪" else "$missingCount 项待处理",
                    color = if (missingCount == 0) ext.success else ext.warning,
                    backgroundColor = if (missingCount == 0) ext.successContainer else ext.warningContainer
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (permissions.isEmpty()) {
            Text(
                text = "正在检测系统权限与后台保活状态...",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            permissions.forEachIndexed { idx, perm ->
                HealthItemRow(
                    title = perm.label,
                    subtitle = perm.description,
                    granted = perm.granted,
                    actionLabel = "去授权",
                    onAction = onRequestPermissions
                )
                if (idx < permissions.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = ext.cardBorder
                    )
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = ext.cardBorder)

            HealthItemRow(
                title = "忽略电池优化",
                subtitle = "避免系统休眠中断后台转发",
                granted = healthReport?.ignoringBatteryOptimizations ?: false,
                actionLabel = "去设置",
                onAction = onOpenBatterySettings
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = ext.cardBorder)

            HealthItemRow(
                title = "通知使用权（短信兜底）",
                subtitle = "系统拦截广播时自动从短信通知提取转发",
                granted = healthReport?.notificationListenerEnabled ?: false,
                actionLabel = "去开启",
                onAction = onOpenNotificationListener
            )

            if (healthReport?.isPowerSaveMode == true) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = ext.cardBorder)
                HealthItemRow(
                    title = "系统省电模式已开启",
                    subtitle = "省电模式会在黑屏后冻结后台与延迟短信广播，建议关闭",
                    granted = false,
                    actionLabel = "去关闭",
                    onAction = onOpenPowerSettings,
                    subtitleMaxLines = 2
                )
            }
        }

        if (healthReport?.isHuaweiOrHonor == true) {
            Spacer(modifier = Modifier.height(12.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = ext.warningContainer,
                border = BorderStroke(1.dp, ext.warning.copy(alpha = 0.35f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = ext.warning,
                        modifier = Modifier.size(18.dp).padding(top = 1.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "华为/荣耀验证码短信收不到？",
                            style = MaterialTheme.typography.titleSmall,
                            color = ext.onWarningContainer,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "请前往系统「信息 → 右上角设置 → 高级 → 关闭“验证码安全保护”」，并开启上方「通知使用权」兜底监听。",
                            style = MaterialTheme.typography.bodySmall,
                            color = ext.onWarningContainer
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Dedicated Huawei / Honor startup management shortcut
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .clickable(onClick = onOpenHuaweiStartup),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, ext.cardBorder)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (healthReport?.isHuaweiOrHonor == true) "华为应用启动管理（保活必设）" else "后台自启与保活助手",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = if (healthReport?.isHuaweiOrHonor == true) {
                            "设为「手动管理」并开启自启动、关联启动与后台活动"
                        } else {
                            "快捷跳转系统启动管理 / 应用详情防止被杀后台"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun HealthItemRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
    subtitleMaxLines: Int = 1
) {
    val ext = SmsRelayThemeTokens.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                contentDescription = null,
                tint = if (granted) ext.success else ext.warning,
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = subtitleMaxLines,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (!granted) {
            TextButton(
                onClick = onAction,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(actionLabel, style = MaterialTheme.typography.labelLarge, color = ext.warning)
            }
        } else {
            Text(
                text = "已就绪",
                style = MaterialTheme.typography.labelMedium,
                color = ext.success,
                modifier = Modifier.padding(end = 6.dp)
            )
        }
    }
}

@Composable
private fun RecentLogRow(
    log: ForwardLog,
    onClick: () -> Unit,
    onOtpCopied: (String) -> Unit
) {
    val accent = eventAccentColor(log.event.type)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.13f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = eventIcon(log.event.type),
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(19.dp)
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = log.event.sender.ifBlank { log.event.title.ifBlank { log.event.type.displayName } },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                DeliveryStatusPill(status = log.overallStatus)
            }
            Text(
                text = log.event.content,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!log.event.otpCode.isNullOrBlank()) {
                        OtpChip(code = log.event.otpCode, onCopied = onOtpCopied)
                    }
                    if (log.overallStatus == DeliveryStatus.FAILED) {
                        Text(
                            text = "点击查看失败详情",
                            style = MaterialTheme.typography.labelSmall,
                            color = SmsRelayThemeTokens.colors.danger
                        )
                    }
                }
                Text(
                    text = formatTimeShort(log.createdAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = SmsRelayThemeTokens.colors.textTertiary
                )
            }
        }
    }
}
