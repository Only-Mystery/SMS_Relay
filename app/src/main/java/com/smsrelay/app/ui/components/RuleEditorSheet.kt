package com.smsrelay.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.smsrelay.app.model.ChannelConfig
import com.smsrelay.app.model.EventType
import com.smsrelay.app.model.ForwardRule
import com.smsrelay.app.model.MatchField
import com.smsrelay.app.model.MatchMode
import com.smsrelay.app.ui.theme.MonospaceCodeStyle
import com.smsrelay.app.ui.theme.SmsRelayThemeTokens
import java.util.UUID

private val EditableEventTypes = listOf(
    EventType.SMS,
    EventType.CALL_INCOMING,
    EventType.CALL_MISSED,
    EventType.BATTERY_LOW,
    EventType.BATTERY_CHARGING,
    EventType.BATTERY_DISCHARGING
)

private data class RuleMatchPreview(
    val matches: Boolean,
    val label: String,
    val isError: Boolean = false
)

private fun evaluateLivePreview(
    matchMode: MatchMode,
    matchField: MatchField,
    pattern: String,
    isRegex: Boolean,
    sampleSender: String,
    sampleContent: String
): RuleMatchPreview {
    if (matchMode == MatchMode.ALL) {
        return RuleMatchPreview(matches = true, label = "全部匹配：满足事件与 SIM 条件即可命中")
    }
    val trimmedPattern = pattern.trim()
    if (trimmedPattern.isEmpty()) {
        return RuleMatchPreview(matches = false, label = "请输入关键词或正则表达式进行预览")
    }
    val targetText = when (matchField) {
        MatchField.SENDER -> sampleSender
        MatchField.CONTENT -> sampleContent
        MatchField.BOTH -> "$sampleSender\n$sampleContent"
    }
    val patternHit = if (isRegex) {
        runCatching { Regex(trimmedPattern, RegexOption.IGNORE_CASE).containsMatchIn(targetText) }
            .getOrElse {
                return RuleMatchPreview(matches = false, label = "正则语法错误：${it.message}", isError = true)
            }
    } else {
        val keywords = trimmedPattern.split('|', '\n', ',', '，')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        keywords.any { targetText.contains(it, ignoreCase = true) }
    }
    return when (matchMode) {
        MatchMode.WHITELIST -> if (patternHit) {
            RuleMatchPreview(true, "白名单命中：此事件将会被转发")
        } else {
            RuleMatchPreview(false, "未命中白名单关键词：不会触发此规则")
        }
        MatchMode.BLACKLIST -> if (patternHit) {
            RuleMatchPreview(true, "黑名单命中：此事件将被拦截丢弃")
        } else {
            RuleMatchPreview(false, "未命中黑名单：此事件允许继续转发")
        }
        MatchMode.ALL -> RuleMatchPreview(true, "全部匹配")
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RuleEditorSheet(
    existing: ForwardRule? = null,
    availableChannels: List<ChannelConfig>,
    sim1Alias: String = "",
    sim2Alias: String = "",
    onSave: (ForwardRule) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val draftId = remember(existing) { existing?.id ?: UUID.randomUUID().toString() }

    var name by remember(existing) { mutableStateOf(existing?.name ?: "") }
    var enabled by remember(existing) { mutableStateOf(existing?.enabled ?: true) }
    var eventTypes by remember(existing) {
        mutableStateOf(existing?.eventTypes?.ifEmpty { setOf(EventType.SMS) } ?: setOf(EventType.SMS))
    }
    var simSlotFilter by remember(existing) { mutableIntStateOf(existing?.simSlotFilter ?: ForwardRule.SIM_SLOT_ALL) }
    var matchMode by remember(existing) { mutableStateOf(existing?.matchMode ?: MatchMode.WHITELIST) }
    var matchField by remember(existing) { mutableStateOf(existing?.matchField ?: MatchField.BOTH) }
    var pattern by remember(existing) { mutableStateOf(existing?.pattern ?: "") }
    var isRegex by remember(existing) { mutableStateOf(existing?.isRegex ?: false) }
    var targetChannelIds by remember(existing) {
        mutableStateOf(
            existing?.targetChannelIds
                ?: availableChannels.filter { it.enabled }.map { it.id }.toSet()
        )
    }
    var priority by remember(existing) { mutableIntStateOf(existing?.priority ?: 10) }

    var sampleSender by remember { mutableStateOf("95555") }
    var sampleContent by remember { mutableStateOf("【招商银行】您的验证码为 482916，请在 5 分钟内使用。") }
    var validationError by remember { mutableStateOf<String?>(null) }

    val preview = remember(matchMode, matchField, pattern, isRegex, sampleSender, sampleContent) {
        evaluateLivePreview(matchMode, matchField, pattern, isRegex, sampleSender, sampleContent)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (existing == null) "新建转发规则" else "编辑转发规则",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "支持多关键词、正则表达式及分卡精准路由",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = enabled, onCheckedChange = { enabled = it })
            }

            HorizontalDivider(color = SmsRelayThemeTokens.colors.cardBorder)

            OutlinedTextField(
                value = name,
                onValueChange = { name = it; validationError = null },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("规则名称") },
                placeholder = { Text("例如：银行验证码优先转发") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp)
            )

            // Event types
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("触发事件", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    EditableEventTypes.forEach { type ->
                        val selected = type in eventTypes
                        FilterChip(
                            selected = selected,
                            onClick = {
                                eventTypes = if (selected && eventTypes.size > 1) {
                                    eventTypes - type
                                } else {
                                    eventTypes + type
                                }
                            },
                            label = { Text(type.displayName) }
                        )
                    }
                }
            }

            // SIM filter
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("SIM 卡筛选", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                PillSegmentedSelector(
                    options = listOf(ForwardRule.SIM_SLOT_ALL, ForwardRule.SIM_SLOT_1, ForwardRule.SIM_SLOT_2),
                    selected = simSlotFilter,
                    onSelect = { simSlotFilter = it },
                    labelProvider = {
                        when (it) {
                            ForwardRule.SIM_SLOT_1 -> sim1Alias.trim().let { a -> if (a.isNotEmpty()) "SIM 1 ($a)" else "SIM 1" }
                            ForwardRule.SIM_SLOT_2 -> sim2Alias.trim().let { a -> if (a.isNotEmpty()) "SIM 2 ($a)" else "SIM 2" }
                            else -> "全部卡槽"
                        }
                    }
                )
            }

            // Match mode
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("匹配模式", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                PillSegmentedSelector(
                    options = MatchMode.entries,
                    selected = matchMode,
                    onSelect = { matchMode = it; validationError = null },
                    labelProvider = {
                        when (it) {
                            MatchMode.ALL -> "全部"
                            MatchMode.WHITELIST -> "白名单"
                            MatchMode.BLACKLIST -> "黑名单"
                        }
                    }
                )
            }

            AnimatedVisibility(visible = matchMode != MatchMode.ALL) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("匹配字段", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        PillSegmentedSelector(
                            options = MatchField.entries,
                            selected = matchField,
                            onSelect = { matchField = it },
                            labelProvider = {
                                when (it) {
                                    MatchField.SENDER -> "发送方"
                                    MatchField.CONTENT -> "内容"
                                    MatchField.BOTH -> "两者皆可"
                                }
                            }
                        )
                    }

                    OutlinedTextField(
                        value = pattern,
                        onValueChange = { pattern = it; validationError = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(if (isRegex) "正则表达式" else "关键词（多个可用 | 或逗号分隔）") },
                        placeholder = {
                            Text(if (isRegex) "例如：(955\\d{2}|验证码)" else "例如：验证码|银行|取件码")
                        },
                        textStyle = if (isRegex) MonospaceCodeStyle else MaterialTheme.typography.bodyMedium,
                        minLines = 2,
                        maxLines = 4,
                        shape = RoundedCornerShape(14.dp)
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("启用 Regex 正则匹配", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                "开启后按不区分大小写的正则表达式匹配",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = isRegex, onCheckedChange = { isRegex = it })
                    }

                    // Live test sandbox
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, SmsRelayThemeTokens.colors.cardBorder)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "即时匹配测试",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            OutlinedTextField(
                                value = sampleSender,
                                onValueChange = { sampleSender = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("测试发送方") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp)
                            )
                            OutlinedTextField(
                                value = sampleContent,
                                onValueChange = { sampleContent = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("测试内容") },
                                minLines = 2,
                                maxLines = 3,
                                shape = RoundedCornerShape(12.dp)
                            )
                            val ext = SmsRelayThemeTokens.colors
                            val isGood = preview.matches && !preview.isError
                            val bg = when {
                                preview.isError -> ext.dangerContainer
                                isGood && matchMode == MatchMode.BLACKLIST -> ext.warningContainer
                                isGood -> ext.successContainer
                                else -> ext.neutralContainer
                            }
                            val fg = when {
                                preview.isError -> ext.danger
                                isGood && matchMode == MatchMode.BLACKLIST -> ext.warning
                                isGood -> ext.success
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(bg)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = when {
                                        preview.isError -> Icons.Rounded.ErrorOutline
                                        preview.matches -> Icons.Rounded.CheckCircle
                                        else -> Icons.Rounded.Close
                                    },
                                    contentDescription = null,
                                    tint = fg,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = preview.label,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = fg,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }

            // Target channels (hidden for blacklist)
            AnimatedVisibility(visible = matchMode != MatchMode.BLACKLIST) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("转发目标通道", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (availableChannels.isEmpty()) {
                        Text(
                            text = "暂无已配置通道，请先前往「通道」页添加。",
                            style = MaterialTheme.typography.bodySmall,
                            color = SmsRelayThemeTokens.colors.warning
                        )
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            availableChannels.forEach { channel ->
                                val selected = channel.id in targetChannelIds
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        targetChannelIds = if (selected) targetChannelIds - channel.id else targetChannelIds + channel.id
                                    },
                                    label = {
                                        Text(
                                            text = if (channel.enabled) channel.name else "${channel.name} (已停用)"
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Priority stepper
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("规则优先级", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text(
                        "数值越大越优先执行",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { priority = (priority - 1).coerceAtLeast(0) }) {
                        Icon(Icons.Rounded.Remove, contentDescription = "降低优先级")
                    }
                    Text(
                        text = priority.toString(),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 8.dp)
                    )
                    IconButton(onClick = { priority = (priority + 1).coerceAtMost(999) }) {
                        Icon(Icons.Rounded.Add, contentDescription = "提高优先级")
                    }
                }
            }

            validationError?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f).height(50.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text("取消")
                }
                Button(
                    onClick = {
                        val trimmedName = name.trim()
                        if (trimmedName.isEmpty()) {
                            validationError = "请输入规则名称"
                            return@Button
                        }
                        if (matchMode != MatchMode.ALL && pattern.isBlank()) {
                            validationError = "请填写匹配关键词或正则表达式"
                            return@Button
                        }
                        if (isRegex && matchMode != MatchMode.ALL) {
                            val valid = runCatching { Regex(pattern.trim()) }.isSuccess
                            if (!valid) {
                                validationError = "正则表达式语法无效，请检查"
                                return@Button
                            }
                        }
                        onSave(
                            ForwardRule(
                                id = draftId,
                                name = trimmedName,
                                enabled = enabled,
                                eventTypes = eventTypes,
                                simSlotFilter = simSlotFilter,
                                matchMode = matchMode,
                                matchField = matchField,
                                pattern = pattern.trim(),
                                isRegex = isRegex,
                                targetChannelIds = if (matchMode == MatchMode.BLACKLIST) emptySet() else targetChannelIds,
                                priority = priority
                            )
                        )
                    },
                    modifier = Modifier.weight(1.4f).height(50.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text(if (existing == null) "创建规则" else "保存规则", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
