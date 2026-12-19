package com.smsrelay.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.automirrored.rounded.AltRoute
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.smsrelay.app.model.AppSettings
import com.smsrelay.app.model.ChannelConfig
import com.smsrelay.app.model.ForwardRule
import com.smsrelay.app.model.MatchMode
import com.smsrelay.app.ui.components.EmptyStateCard
import com.smsrelay.app.ui.components.SectionCard
import com.smsrelay.app.ui.components.SectionHeaderRow
import com.smsrelay.app.ui.components.StatusPill
import com.smsrelay.app.ui.theme.MonospaceCodeStyle
import com.smsrelay.app.ui.theme.SmsRelayThemeTokens

private val TemplateVariables = listOf(
    "{otp}" to "验证码",
    "{sender}" to "来源",
    "{content}" to "内容",
    "{sim}" to "卡槽",
    "{time}" to "时间",
    "{device}" to "设备",
    "{event}" to "事件",
    "{battery}" to "电量"
)

private fun renderTemplatePreview(template: String, settings: AppSettings): String {
    val replacements = mapOf(
        "otp" to "482916",
        "sender" to "95555",
        "content" to "【招商银行】您的验证码为 482916，请在 5 分钟内完成验证，切勿泄露。",
        "sim" to settings.formatSimDisplayName(ForwardRule.SIM_SLOT_1, "SIM 1 · 中国移动"),
        "time" to "2026-12-20 09:30:18",
        "device" to settings.deviceAlias.ifBlank { AppSettings.DEFAULT_DEVICE_ALIAS },
        "event" to "短信",
        "event_type" to "SMS",
        "battery" to "86%",
        "title" to "验证码 482916 · 95555"
    )
    var rendered = template.ifBlank { AppSettings.DEFAULT_MESSAGE_TEMPLATE }
    replacements.forEach { (key, value) ->
        rendered = rendered
            .replace("{{$key}}", value)
            .replace("{$key}", value)
    }
    return rendered
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RulesScreen(
    rules: List<ForwardRule>,
    channels: List<ChannelConfig>,
    settings: AppSettings,
    onToggleGlobalForward: (Boolean) -> Unit,
    onToggleOtpExtract: (Boolean) -> Unit,
    onUpdateTemplate: (String) -> Unit,
    onAddRule: () -> Unit,
    onEditRule: (ForwardRule) -> Unit,
    onToggleRule: (String, Boolean) -> Unit,
    onDeleteRule: (ForwardRule) -> Unit,
    modifier: Modifier = Modifier
) {
    var pendingDelete by remember { mutableStateOf<ForwardRule?>(null) }
    val channelMap = remember(channels) { channels.associateBy { it.id } }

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
        // Default Global Forward Card
        item {
            SectionCard(contentPadding = PaddingValues(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "默认全量转发",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "未命中任何规则时，自动将事件转发到所有已启用通道；黑名单规则仍可正常拦截。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.globalForwardEnabled,
                        onCheckedChange = onToggleGlobalForward
                    )
                }
            }
        }

        // Rules List Header
        item {
            SectionHeaderRow(
                title = "自定义路由规则（${rules.size}）"
            )
        }

        if (rules.isEmpty()) {
            item {
                EmptyStateCard(
                    icon = Icons.AutoMirrored.Rounded.AltRoute,
                    title = "暂无自定义规则",
                    description = "当前采用开箱即用的全量转发。如需过滤营销短信或按卡槽分流，可新建白名单 / 黑名单规则。",
                    actionLabel = "新建规则",
                    onAction = onAddRule
                )
            }
        } else {
            items(rules, key = { it.id }) { rule ->
                RuleCard(
                    rule = rule,
                    channelMap = channelMap,
                    settings = settings,
                    onToggle = { onToggleRule(rule.id, it) },
                    onEdit = { onEditRule(rule) },
                    onDelete = { pendingDelete = rule }
                )
            }
        }

        // Template & OTP Extraction Card
        item {
            Spacer(modifier = Modifier.height(4.dp))
            SectionHeaderRow(
                title = "消息模板与验证码",
                trailing = {
                    TextButton(
                        onClick = { onUpdateTemplate(AppSettings.DEFAULT_MESSAGE_TEMPLATE) },
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("恢复默认")
                    }
                }
            )
        }

        item {
            SectionCard(contentPadding = PaddingValues(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(19.dp)
                        )
                        Column {
                            Text(
                                text = "智能识别验证码 (OTP)",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "自动提取 4–8 位验证码并在标题与卡片高亮",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Switch(
                        checked = settings.otpExtractEnabled,
                        onCheckedChange = onToggleOtpExtract
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = settings.messageTemplate,
                    onValueChange = onUpdateTemplate,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("转发正文模板") },
                    textStyle = MonospaceCodeStyle,
                    minLines = 3,
                    maxLines = 7,
                    shape = RoundedCornerShape(14.dp)
                )

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "点击插入变量",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    TemplateVariables.forEach { (token, desc) ->
                        AssistChip(
                            onClick = { onUpdateTemplate(settings.messageTemplate + token) },
                            label = {
                                Text(
                                    text = "$desc $token",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                val previewText = remember(
                    settings.messageTemplate,
                    settings.deviceAlias,
                    settings.sim1Alias,
                    settings.sim2Alias
                ) {
                    renderTemplatePreview(settings.messageTemplate, settings)
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, SmsRelayThemeTokens.colors.cardBorder)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StatusPill(
                            text = "实时效果预览（模拟银行验证码）",
                            color = MaterialTheme.colorScheme.primary,
                            backgroundColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        )
                        Text(
                            text = previewText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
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
            title = { Text("删除转发规则") },
            text = { Text("确定要删除规则「${target.name}」吗？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteRule(target)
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
private fun RuleCard(
    rule: ForwardRule,
    channelMap: Map<String, ChannelConfig>,
    settings: AppSettings,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val ext = SmsRelayThemeTokens.colors
    val modeColor = when (rule.matchMode) {
        MatchMode.BLACKLIST -> ext.danger
        MatchMode.WHITELIST -> MaterialTheme.colorScheme.primary
        MatchMode.ALL -> ext.success
    }
    val modeBg = when (rule.matchMode) {
        MatchMode.BLACKLIST -> ext.dangerContainer
        MatchMode.WHITELIST -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
        MatchMode.ALL -> ext.successContainer
    }
    val simText = when (rule.simSlotFilter) {
        ForwardRule.SIM_SLOT_1 -> settings.sim1Alias.trim().let { if (it.isNotEmpty()) "SIM 1 ($it)" else "SIM 1" }
        ForwardRule.SIM_SLOT_2 -> settings.sim2Alias.trim().let { if (it.isNotEmpty()) "SIM 2 ($it)" else "SIM 2" }
        else -> "全卡槽"
    }

    SectionCard(contentPadding = PaddingValues(16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = rule.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    StatusPill(text = rule.matchMode.displayName, color = modeColor, backgroundColor = modeBg)
                }
                Text(
                    text = "优先级 ${rule.priority} · $simText · ${rule.eventTypes.joinToString(" / ") { it.displayName }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Switch(checked = rule.enabled, onCheckedChange = onToggle)
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Visual flow summary: 当 [条件] -> 转发至 [通道]
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = if (rule.matchMode == MatchMode.ALL) {
                    "当全部符合条件"
                } else {
                    val modeTag = if (rule.isRegex) "正则" else "含"
                    "当${rule.matchField.displayName}$modeTag「${rule.pattern.take(24)}」"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = null,
                tint = SmsRelayThemeTokens.colors.textTertiary,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = if (rule.matchMode == MatchMode.BLACKLIST) {
                    "拦截不转发"
                } else {
                    val names = rule.targetChannelIds.mapNotNull { channelMap[it]?.name }
                    if (names.isEmpty()) "全部启用通道" else names.joinToString("、")
                },
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = if (rule.matchMode == MatchMode.BLACKLIST) ext.danger else MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        HorizontalDivider(color = ext.cardBorder)
        Spacer(modifier = Modifier.height(4.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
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
