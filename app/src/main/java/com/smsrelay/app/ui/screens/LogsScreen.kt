package com.smsrelay.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.smsrelay.app.model.ChannelDeliveryResult
import com.smsrelay.app.model.DeliveryStatus
import com.smsrelay.app.model.ForwardLog
import com.smsrelay.app.ui.components.ChannelBadge
import com.smsrelay.app.ui.components.DeliveryStatusPill
import com.smsrelay.app.ui.components.EmptyStateCard
import com.smsrelay.app.ui.components.OtpChip
import com.smsrelay.app.ui.components.SectionCard
import com.smsrelay.app.ui.components.StatusPill
import com.smsrelay.app.ui.components.eventIcon
import com.smsrelay.app.ui.components.formatDateTimeFull
import com.smsrelay.app.ui.components.formatTimeShort
import com.smsrelay.app.ui.theme.SmsRelayThemeTokens
import com.smsrelay.app.ui.theme.TabularMetricSmallStyle
import com.smsrelay.app.ui.theme.eventAccentColor
import com.smsrelay.app.ui.viewmodel.LogFilter

@Composable
fun LogsScreen(
    logs: List<ForwardLog>,
    searchQuery: String,
    selectedFilter: LogFilter,
    retryingLogIds: Set<String>,
    onSearchQueryChange: (String) -> Unit,
    onSelectFilter: (LogFilter) -> Unit,
    onRetryLog: (String) -> Unit,
    onRetryChannel: (String, String) -> Unit,
    onOtpCopied: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var expandedIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("搜索发件人、内容、验证码或通道名") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        IconButton(onClick = { onSearchQueryChange("") }) {
                            Icon(Icons.Rounded.Close, contentDescription = "清除搜索")
                        }
                    }
                } else null,
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedBorderColor = SmsRelayThemeTokens.colors.cardBorder
                )
            )
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LogFilter.entries.forEach { filter ->
                    FilterChip(
                        selected = filter == selectedFilter,
                        onClick = { onSelectFilter(filter) },
                        label = { Text(filter.label) }
                    )
                }
            }
        }

        if (logs.isEmpty()) {
            item {
                Spacer(modifier = Modifier.height(16.dp))
                EmptyStateCard(
                    icon = Icons.Rounded.History,
                    title = if (searchQuery.isBlank() && selectedFilter == LogFilter.ALL) "还没有转发日志" else "没有匹配的日志",
                    description = if (searchQuery.isBlank() && selectedFilter == LogFilter.ALL) {
                        "短信、来电和电量事件触发转发后，每条记录及各通道耗时与状态都会展示在这里。"
                    } else {
                        "可以尝试切换筛选标签或清空搜索关键词。"
                    }
                )
            }
        } else {
            items(logs, key = { it.id }) { log ->
                val expanded = log.id in expandedIds
                LogCard(
                    log = log,
                    expanded = expanded,
                    retryingLogIds = retryingLogIds,
                    onToggleExpand = {
                        expandedIds = if (expanded) expandedIds - log.id else expandedIds + log.id
                    },
                    onRetryLog = { onRetryLog(log.id) },
                    onRetryChannel = { channelId -> onRetryChannel(log.id, channelId) },
                    onOtpCopied = onOtpCopied
                )
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

@Composable
private fun LogCard(
    log: ForwardLog,
    expanded: Boolean,
    retryingLogIds: Set<String>,
    onToggleExpand: () -> Unit,
    onRetryLog: () -> Unit,
    onRetryChannel: (String) -> Unit,
    onOtpCopied: (String) -> Unit
) {
    val ext = SmsRelayThemeTokens.colors
    val accent = eventAccentColor(log.event.type)
    val hasFailed = log.overallStatus == DeliveryStatus.FAILED ||
        log.deliveries.any { it.status == DeliveryStatus.FAILED }
    val isRetryingAll = log.id in retryingLogIds

    SectionCard(
        contentPadding = PaddingValues(14.dp),
        onClick = onToggleExpand
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.13f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = eventIcon(log.event.type),
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(20.dp)
                )
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = log.event.sender.ifBlank { log.event.title.ifBlank { log.event.type.displayName } },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    DeliveryStatusPill(status = log.overallStatus)
                }

                // Meta tags row
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StatusPill(
                        text = log.event.type.displayName,
                        color = accent,
                        backgroundColor = accent.copy(alpha = 0.11f)
                    )
                    if (log.event.simLabel.isNotBlank()) {
                        StatusPill(
                            text = log.event.simLabel,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            backgroundColor = ext.neutralContainer
                        )
                    }
                    Text(
                        text = formatTimeShort(log.createdAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = ext.textTertiary
                    )
                }

                Text(
                    text = log.event.content,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (expanded) Int.MAX_VALUE else 2,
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
                        if (log.deliveries.isNotEmpty()) {
                            val okCount = log.deliveries.count { it.status == DeliveryStatus.SUCCESS }
                            Text(
                                text = "通道 $okCount/${log.deliveries.size} 成功",
                                style = MaterialTheme.typography.labelSmall,
                                color = ext.textTertiary
                            )
                        }
                    }
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (expanded) "收起" else "展开详情",
                        tint = ext.textTertiary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                HorizontalDivider(color = ext.cardBorder)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "时间：${formatDateTimeFull(log.createdAt)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = ext.textTertiary
                    )
                    if (log.event.deviceAlias.isNotBlank()) {
                        Text(
                            text = "设备：${log.event.deviceAlias}",
                            style = MaterialTheme.typography.labelSmall,
                            color = ext.textTertiary
                        )
                    }
                }

                if (log.matchedRuleNames.isNotEmpty()) {
                    Text(
                        text = "命中规则：${log.matchedRuleNames.joinToString("、")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (log.deliveries.isEmpty()) {
                    Text(
                        text = "未分发至任何通道（可能被黑名单拦截或当前无启用通道）",
                        style = MaterialTheme.typography.bodySmall,
                        color = ext.textTertiary
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        log.deliveries.forEach { delivery ->
                            DeliveryDetailRow(
                                result = delivery,
                                isRetrying = "${log.id}:${delivery.channelId}" in retryingLogIds,
                                onRetry = { onRetryChannel(delivery.channelId) }
                            )
                        }
                    }
                }

                if (hasFailed) {
                    OutlinedButton(
                        onClick = onRetryLog,
                        enabled = !isRetryingAll,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(42.dp)
                    ) {
                        if (isRetryingAll) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(17.dp))
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("一键重发失败通道", fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
private fun DeliveryDetailRow(
    result: ChannelDeliveryResult,
    isRetrying: Boolean,
    onRetry: () -> Unit
) {
    val ext = SmsRelayThemeTokens.colors
    val statusColor = when (result.status) {
        DeliveryStatus.SUCCESS -> ext.success
        DeliveryStatus.FAILED -> ext.danger
        DeliveryStatus.RETRYING -> ext.warning
        DeliveryStatus.PENDING -> ext.textTertiary
    }
    val statusIcon = when (result.status) {
        DeliveryStatus.SUCCESS -> Icons.Rounded.CheckCircle
        DeliveryStatus.FAILED -> Icons.Rounded.ErrorOutline
        DeliveryStatus.RETRYING, DeliveryStatus.PENDING -> Icons.Rounded.Schedule
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = statusIcon,
                    contentDescription = null,
                    tint = statusColor,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = result.channelName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                ChannelBadge(type = result.channelType)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                result.httpCode?.let { code ->
                    Text(
                        text = "HTTP $code",
                        style = TabularMetricSmallStyle,
                        color = ext.textTertiary
                    )
                }
                if (result.latencyMs > 0) {
                    Text(
                        text = "${result.latencyMs}ms",
                        style = TabularMetricSmallStyle,
                        color = statusColor
                    )
                }
            }
        }
        if (!result.errorMessage.isNullOrBlank()) {
            Text(
                text = result.errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = ext.danger
            )
        }
        if (result.status == DeliveryStatus.FAILED) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "已尝试 ${result.attemptCount} 次",
                    style = MaterialTheme.typography.labelSmall,
                    color = ext.textTertiary
                )
                TextButton(
                    onClick = onRetry,
                    enabled = !isRetrying,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                ) {
                    if (isRetrying) {
                        CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp)
                    } else {
                        Text("单独重发", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}
