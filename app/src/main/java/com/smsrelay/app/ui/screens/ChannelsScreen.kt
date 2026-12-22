package com.smsrelay.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.smsrelay.app.contracts.BridgeConnectionState
import com.smsrelay.app.contracts.BridgeStatus
import com.smsrelay.app.model.ChannelConfig
import com.smsrelay.app.model.ChannelPayload
import com.smsrelay.app.ui.components.ChannelBadge
import com.smsrelay.app.ui.components.ChannelIconBox
import com.smsrelay.app.ui.components.EmptyStateCard
import com.smsrelay.app.ui.components.SectionCard
import com.smsrelay.app.ui.components.StatusPill
import com.smsrelay.app.ui.components.channelTargetSummary
import com.smsrelay.app.ui.components.formatTimeShort
import com.smsrelay.app.ui.theme.SmsRelayThemeTokens
import com.smsrelay.app.ui.viewmodel.ChannelTestState

@Composable
fun ChannelsScreen(
    channels: List<ChannelConfig>,
    testStates: Map<String, ChannelTestState>,
    bridgeState: BridgeConnectionState = BridgeConnectionState(),
    onAddChannel: () -> Unit,
    onEditChannel: (ChannelConfig) -> Unit,
    onToggleChannel: (String, Boolean) -> Unit,
    onTestChannel: (ChannelConfig) -> Unit,
    onDeleteChannel: (ChannelConfig) -> Unit,
    modifier: Modifier = Modifier
) {
    var pendingDelete by remember { mutableStateOf<ChannelConfig?>(null) }
    val enabledCount = channels.count { it.enabled }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 12.dp,
            bottom = 96.dp
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "已配置推送通道",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "支持 Telegram、企微应用/群、飞书及通用 Webhook",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StatusPill(
                        text = "$enabledCount / ${channels.size} 启用",
                        color = MaterialTheme.colorScheme.primary,
                        backgroundColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                    )
                }
            }
        }

        if (channels.isEmpty()) {
            item {
                EmptyStateCard(
                    icon = Icons.Rounded.Hub,
                    title = "还没有推送通道",
                    description = "添加至少一个通道即可开始转发短信、来电与低电量提醒。",
                    actionLabel = "添加第一个通道",
                    onAction = onAddChannel
                )
            }
        } else {
            items(channels, key = { it.id }) { channel ->
                ChannelCard(
                    channel = channel,
                    testState = testStates[channel.id] ?: ChannelTestState.Idle,
                    bridgeState = bridgeState,
                    onToggle = { onToggleChannel(channel.id, it) },
                    onTest = { onTestChannel(channel) },
                    onEdit = { onEditChannel(channel) },
                    onDelete = { pendingDelete = channel }
                )
            }
        }
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
            },
            title = { Text("删除推送通道") },
            text = { Text("确定要删除「${target.name}」吗？相关规则将不再向该通道发送消息。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteChannel(target)
                        pendingDelete = null
                    }
                ) {
                    Text("删除", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChannelCard(
    channel: ChannelConfig,
    testState: ChannelTestState,
    bridgeState: BridgeConnectionState,
    onToggle: (Boolean) -> Unit,
    onTest: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val ext = SmsRelayThemeTokens.colors
    SectionCard(contentPadding = PaddingValues(16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ChannelIconBox(type = channel.type, size = 44.dp)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = channel.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    ChannelBadge(type = channel.type)
                }
                Text(
                    text = channelTargetSummary(channel),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Switch(checked = channel.enabled, onCheckedChange = onToggle)
        }

        // Last test result pill row
        val statusText: String?
        val isSuccess: Boolean?
        when (testState) {
            is ChannelTestState.Success -> {
                statusText = testState.message
                isSuccess = true
            }
            is ChannelTestState.Failure -> {
                statusText = testState.message
                isSuccess = false
            }
            ChannelTestState.Testing -> {
                statusText = "正在发送测试消息..."
                isSuccess = null
            }
            ChannelTestState.Idle -> {
                isSuccess = channel.lastTestSuccess
                statusText = when (channel.lastTestSuccess) {
                    true -> "上次测试成功 · ${channel.lastTestLatencyMs ?: 0}ms" +
                        (channel.lastTestAt?.let { " · ${formatTimeShort(it)}" } ?: "")
                    false -> "上次测试失败：${channel.lastTestMessage ?: "未知错误"}"
                    null -> null
                }
            }
        }

        val weComPayload = channel.payload as? ChannelPayload.WeComApp
        val showPingStatus = weComPayload != null &&
            weComPayload.pingEnabled &&
            channel.enabled &&
            bridgeState.channelId == channel.id &&
            bridgeState.status != BridgeStatus.DISABLED

        if (statusText != null || showPingStatus) {
            Spacer(modifier = Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (statusText != null) {
                    StatusPill(
                        text = statusText,
                        color = when (isSuccess) {
                            true -> ext.success
                            false -> ext.danger
                            null -> MaterialTheme.colorScheme.primary
                        },
                        backgroundColor = when (isSuccess) {
                            true -> ext.successContainer
                            false -> ext.dangerContainer
                            null -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                        },
                        leadingIcon = when (isSuccess) {
                            true -> Icons.Rounded.CheckCircle
                            false -> Icons.Rounded.ErrorOutline
                            null -> null
                        }
                    )
                }
                if (showPingStatus) {
                    val (pingLabel, pingFg, pingBg, pingIcon) = when (bridgeState.status) {
                        BridgeStatus.CONNECTED -> Quadruple(
                            "Ping 已连接",
                            ext.success,
                            ext.successContainer,
                            Icons.Rounded.Wifi
                        )
                        BridgeStatus.CONNECTING -> Quadruple(
                            "Ping 连接中",
                            ext.onNeutralContainer,
                            ext.neutralContainer,
                            Icons.Rounded.Sync
                        )
                        BridgeStatus.RECONNECTING -> Quadruple(
                            "Ping 重连中",
                            ext.warning,
                            ext.warningContainer,
                            Icons.Rounded.Sync
                        )
                        BridgeStatus.ERROR -> Quadruple(
                            "Ping 异常",
                            ext.danger,
                            ext.dangerContainer,
                            Icons.Rounded.ErrorOutline
                        )
                        BridgeStatus.DISABLED -> Quadruple(
                            "",
                            ext.onNeutralContainer,
                            ext.neutralContainer,
                            Icons.Rounded.Sync
                        )
                    }
                    StatusPill(
                        text = pingLabel,
                        color = pingFg,
                        backgroundColor = pingBg,
                        leadingIcon = pingIcon
                    )
                }
            }
            if (showPingStatus &&
                bridgeState.status == BridgeStatus.ERROR &&
                !bridgeState.lastError.isNullOrBlank()
            ) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = bridgeState.lastError,
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.danger,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        HorizontalDivider(color = ext.cardBorder)
        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onTest,
                enabled = testState !is ChannelTestState.Testing,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                modifier = Modifier.height(38.dp)
            ) {
                if (testState is ChannelTestState.Testing) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                } else {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text("测试", style = MaterialTheme.typography.labelLarge)
            }
            Spacer(modifier = Modifier.weight(1f))
            TextButton(onClick = onEdit, contentPadding = PaddingValues(horizontal = 10.dp)) {
                Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("编辑")
            }
            TextButton(onClick = onDelete, contentPadding = PaddingValues(horizontal = 10.dp)) {
                Icon(
                    Icons.Rounded.DeleteOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("删除", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

private data class Quadruple<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D
)
