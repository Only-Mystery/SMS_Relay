package com.smsrelay.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.smsrelay.app.model.ChannelConfig
import com.smsrelay.app.model.ChannelPayload
import com.smsrelay.app.model.ChannelType
import com.smsrelay.app.model.FeishuBotMsgType
import com.smsrelay.app.model.HttpMethod
import com.smsrelay.app.model.ProxyType
import com.smsrelay.app.model.TelegramParseMode
import com.smsrelay.app.model.WeComBotMsgType
import com.smsrelay.app.ui.theme.MonospaceCodeStyle
import com.smsrelay.app.ui.theme.SmsRelayThemeTokens
import com.smsrelay.app.ui.theme.channelBrandColor
import com.smsrelay.app.ui.viewmodel.ChannelTestState
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelTypePickerSheet(
    onSelectType: (ChannelType) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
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
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "选择推送通道类型",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "支持多通道并发转发，配置完成后可立即发送测试消息",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(4.dp))

            val descriptors = listOf(
                ChannelType.TELEGRAM to "支持反代地址、HTTP/SOCKS5 代理及富文本格式",
                ChannelType.WECOM_APP to "微信直接收信，支持反代地址绕过 IP 白名单",
                ChannelType.WECOM_BOT to "Webhook 即配即用，支持 Markdown 卡片",
                ChannelType.FEISHU_BOT to "支持 HMAC 加签与彩色交互式验证码卡片",
                ChannelType.GENERIC_WEBHOOK to "内置 Bark / Server酱 / 钉钉 / PushPlus 预设"
            )

            descriptors.forEach { (type, desc) ->
                val brand = channelBrandColor(type)
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .clickable { onSelectType(type) },
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, SmsRelayThemeTokens.colors.cardBorder)
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        ChannelIconBox(type = type, size = 44.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = type.displayName,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = brand.copy(alpha = 0.8f)
                        )
                    }
                }
            }
        }
    }
}

private data class WebhookPreset(
    val label: String,
    val url: String,
    val method: HttpMethod,
    val headersJson: String,
    val bodyTemplate: String,
    val defaultName: String
)

private val WebhookPresets = listOf(
    WebhookPreset(
        label = "Bark",
        url = "https://api.day.app/你的DeviceKey/{title}/{content}",
        method = HttpMethod.GET,
        headersJson = "{}",
        bodyTemplate = "",
        defaultName = "Bark 推送"
    ),
    WebhookPreset(
        label = "Server酱",
        url = "https://sctapi.ftqq.com/你的SendKey.send",
        method = HttpMethod.POST,
        headersJson = """{"Content-Type":"application/json"}""",
        bodyTemplate = """{"title":"{title}","desp":"{content}"}""",
        defaultName = "Server酱"
    ),
    WebhookPreset(
        label = "钉钉机器人",
        url = "https://oapi.dingtalk.com/robot/send?access_token=你的Token",
        method = HttpMethod.POST,
        headersJson = """{"Content-Type":"application/json"}""",
        bodyTemplate = """{"msgtype":"text","text":{"content":"{title}\n{content}"}}""",
        defaultName = "钉钉群机器人"
    ),
    WebhookPreset(
        label = "PushPlus",
        url = "https://www.pushplus.plus/send",
        method = HttpMethod.POST,
        headersJson = """{"Content-Type":"application/json"}""",
        bodyTemplate = """{"token":"你的Token","title":"{title}","content":"{content}","template":"txt"}""",
        defaultName = "PushPlus"
    )
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChannelEditorSheet(
    initialType: ChannelType,
    existing: ChannelConfig? = null,
    testState: ChannelTestState = ChannelTestState.Idle,
    onTestChannel: (ChannelConfig) -> Unit,
    onSave: (ChannelConfig) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val draftId = remember(existing) { existing?.id ?: UUID.randomUUID().toString() }
    val channelType = existing?.type ?: initialType

    var name by remember(existing, initialType) {
        mutableStateOf(existing?.name ?: defaultChannelName(channelType))
    }
    var enabled by remember(existing) { mutableStateOf(existing?.enabled ?: true) }
    var validationError by remember { mutableStateOf<String?>(null) }

    // Telegram fields
    val initTg = existing?.payload as? ChannelPayload.Telegram
    var tgToken by remember(existing) { mutableStateOf(initTg?.botToken ?: "") }
    var tgChatId by remember(existing) { mutableStateOf(initTg?.chatId ?: "") }
    var tgParseMode by remember(existing) { mutableStateOf(initTg?.parseMode ?: TelegramParseMode.HTML) }
    var tgDisableNotify by remember(existing) { mutableStateOf(initTg?.disableNotification ?: false) }
    var tgApiBaseUrl by remember(existing) { mutableStateOf(initTg?.apiBaseUrl ?: ChannelPayload.Telegram.DEFAULT_API_BASE_URL) }
    var tgProxyType by remember(existing) { mutableStateOf(initTg?.proxyType ?: ProxyType.NONE) }
    var tgProxyHost by remember(existing) { mutableStateOf(initTg?.proxyHost ?: "") }
    var tgProxyPort by remember(existing) { mutableStateOf(if ((initTg?.proxyPort ?: 0) > 0) initTg!!.proxyPort.toString() else "") }
    var tgProxyUser by remember(existing) { mutableStateOf(initTg?.proxyUsername ?: "") }
    var tgProxyPass by remember(existing) { mutableStateOf(initTg?.proxyPassword ?: "") }
    var showTgAdvanced by remember(existing) {
        mutableStateOf(
            initTg != null && (
                initTg.proxyType != ProxyType.NONE ||
                    initTg.apiBaseUrl != ChannelPayload.Telegram.DEFAULT_API_BASE_URL
                )
        )
    }

    // WeCom App fields
    val initWeComApp = existing?.payload as? ChannelPayload.WeComApp
    var wcCorpId by remember(existing) { mutableStateOf(initWeComApp?.corpId ?: "") }
    var wcAgentId by remember(existing) { mutableStateOf(initWeComApp?.agentId ?: "") }
    var wcCorpSecret by remember(existing) { mutableStateOf(initWeComApp?.corpSecret ?: "") }
    var wcToUser by remember(existing) { mutableStateOf(initWeComApp?.toUser ?: ChannelPayload.WeComApp.DEFAULT_TO_USER) }
    var wcApiBaseUrl by remember(existing) { mutableStateOf(initWeComApp?.apiBaseUrl ?: ChannelPayload.WeComApp.DEFAULT_API_BASE_URL) }
    var wcPingEnabled by remember(existing) { mutableStateOf(initWeComApp?.pingEnabled ?: false) }
    var wcBridgeWsUrl by remember(existing) { mutableStateOf(initWeComApp?.bridgeWsUrl ?: "") }
    var wcBridgeSecret by remember(existing) { mutableStateOf(initWeComApp?.bridgeSecret ?: "") }
    var showWcPingSection by remember(existing) {
        mutableStateOf(initWeComApp?.pingEnabled == true)
    }

    // WeCom Bot fields
    val initWeComBot = existing?.payload as? ChannelPayload.WeComBot
    var wcbUrl by remember(existing) { mutableStateOf(initWeComBot?.webhookUrl ?: "") }
    var wcbMsgType by remember(existing) { mutableStateOf(initWeComBot?.msgType ?: WeComBotMsgType.MARKDOWN) }

    // Feishu Bot fields
    val initFeishu = existing?.payload as? ChannelPayload.FeishuBot
    var fsUrl by remember(existing) { mutableStateOf(initFeishu?.webhookUrl ?: "") }
    var fsSecret by remember(existing) { mutableStateOf(initFeishu?.signSecret ?: "") }
    var fsMsgType by remember(existing) { mutableStateOf(initFeishu?.msgType ?: FeishuBotMsgType.INTERACTIVE) }

    // Generic Webhook fields
    val initHook = existing?.payload as? ChannelPayload.GenericWebhook
    var hkUrl by remember(existing) { mutableStateOf(initHook?.url ?: "") }
    var hkMethod by remember(existing) { mutableStateOf(initHook?.method ?: HttpMethod.POST) }
    var hkHeaders by remember(existing) { mutableStateOf(initHook?.headersJson ?: """{"Content-Type":"application/json"}""") }
    var hkBody by remember(existing) { mutableStateOf(initHook?.bodyTemplate ?: ChannelPayload.GenericWebhook.DEFAULT_BODY_TEMPLATE) }

    fun buildChannel(): ChannelConfig? {
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) {
            validationError = "请输入通道名称"
            return null
        }
        val payload: ChannelPayload = when (channelType) {
            ChannelType.TELEGRAM -> {
                if (tgToken.isBlank() || tgChatId.isBlank()) {
                    validationError = "请填写 Bot Token 和 Chat ID"
                    return null
                }
                val portNum = tgProxyPort.trim().toIntOrNull() ?: 0
                if (tgProxyType != ProxyType.NONE && (tgProxyHost.isBlank() || portNum !in 1..65535)) {
                    validationError = "启用代理时请填写有效的主机地址和端口 (1–65535)"
                    return null
                }
                ChannelPayload.Telegram(
                    botToken = tgToken.trim(),
                    chatId = tgChatId.trim(),
                    parseMode = tgParseMode,
                    apiBaseUrl = tgApiBaseUrl.trim().ifBlank { ChannelPayload.Telegram.DEFAULT_API_BASE_URL },
                    proxyType = tgProxyType,
                    proxyHost = tgProxyHost.trim(),
                    proxyPort = portNum,
                    proxyUsername = tgProxyUser.trim(),
                    proxyPassword = tgProxyPass,
                    disableNotification = tgDisableNotify
                )
            }
            ChannelType.WECOM_APP -> {
                if (wcCorpId.isBlank() || wcAgentId.isBlank() || wcCorpSecret.isBlank()) {
                    validationError = "请填写 CorpID、AgentId 和 Secret"
                    return null
                }
                val effectiveApiBaseUrl = wcApiBaseUrl.trim().ifBlank { ChannelPayload.WeComApp.DEFAULT_API_BASE_URL }
                val trimmedBridgeWsUrl = wcBridgeWsUrl.trim()
                val trimmedBridgeSecret = wcBridgeSecret.trim()
                val candidatePayload = ChannelPayload.WeComApp(
                    corpId = wcCorpId.trim(),
                    agentId = wcAgentId.trim(),
                    corpSecret = wcCorpSecret.trim(),
                    toUser = wcToUser.trim().ifBlank { ChannelPayload.WeComApp.DEFAULT_TO_USER },
                    apiBaseUrl = effectiveApiBaseUrl,
                    pingEnabled = wcPingEnabled,
                    bridgeWsUrl = trimmedBridgeWsUrl,
                    bridgeSecret = trimmedBridgeSecret
                )
                if (wcPingEnabled) {
                    if (trimmedBridgeSecret.isBlank()) {
                        validationError = "启用远程 Ping 请填写 Bridge 鉴权密钥"
                        return null
                    }
                    val resolvedWs = candidatePayload.resolveBridgeWsUrl()
                    if (!resolvedWs.startsWith("ws://", ignoreCase = true) &&
                        !resolvedWs.startsWith("wss://", ignoreCase = true)
                    ) {
                        validationError = "请填写有效的自定义反代域名或 Bridge WebSocket 地址 (ws:// 或 wss://)"
                        return null
                    }
                }
                candidatePayload
            }
            ChannelType.WECOM_BOT -> {
                if (!wcbUrl.trim().startsWith("http")) {
                    validationError = "请填写有效的企业微信群机器人 Webhook 地址"
                    return null
                }
                ChannelPayload.WeComBot(
                    webhookUrl = wcbUrl.trim(),
                    msgType = wcbMsgType
                )
            }
            ChannelType.FEISHU_BOT -> {
                if (!fsUrl.trim().startsWith("http")) {
                    validationError = "请填写有效的飞书群机器人 Webhook 地址"
                    return null
                }
                ChannelPayload.FeishuBot(
                    webhookUrl = fsUrl.trim(),
                    signSecret = fsSecret.trim(),
                    msgType = fsMsgType
                )
            }
            ChannelType.GENERIC_WEBHOOK -> {
                if (!hkUrl.trim().startsWith("http")) {
                    validationError = "请填写有效的 HTTP/HTTPS 请求地址"
                    return null
                }
                ChannelPayload.GenericWebhook(
                    url = hkUrl.trim(),
                    method = hkMethod,
                    headersJson = hkHeaders.trim().ifBlank { "{}" },
                    bodyTemplate = hkBody
                )
            }
        }
        validationError = null
        return ChannelConfig(
            id = draftId,
            name = trimmedName,
            type = channelType,
            enabled = enabled,
            payload = payload,
            createdAt = existing?.createdAt ?: System.currentTimeMillis(),
            lastTestSuccess = existing?.lastTestSuccess,
            lastTestLatencyMs = existing?.lastTestLatencyMs,
            lastTestMessage = existing?.lastTestMessage,
            lastTestAt = existing?.lastTestAt
        )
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Sheet header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ChannelIconBox(type = channelType, size = 44.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (existing == null) "新增 ${channelType.displayName}" else "编辑 ${channelType.displayName}",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "保存前建议先发送一条测试消息确认连通性",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = { enabled = it }
                )
            }

            HorizontalDivider(color = SmsRelayThemeTokens.colors.cardBorder)

            OutlinedTextField(
                value = name,
                onValueChange = { name = it; validationError = null },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("通道名称") },
                placeholder = { Text("例如：我的 Telegram") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp)
            )

            // Type-specific fields
            when (channelType) {
                ChannelType.TELEGRAM -> {
                    SecretOutlinedTextField(
                        value = tgToken,
                        onValueChange = { tgToken = it; validationError = null },
                        label = "Bot Token",
                        placeholder = "123456789:AAH..."
                    )
                    OutlinedTextField(
                        value = tgChatId,
                        onValueChange = { tgChatId = it; validationError = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Chat ID") },
                        placeholder = { Text("例如：123456789 或 -1001234567890") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "消息格式",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        PillSegmentedSelector(
                            options = TelegramParseMode.entries,
                            selected = tgParseMode,
                            onSelect = { tgParseMode = it },
                            labelProvider = {
                                when (it) {
                                    TelegramParseMode.HTML -> "HTML"
                                    TelegramParseMode.MARKDOWN_V2 -> "MarkdownV2"
                                    TelegramParseMode.PLAIN -> "纯文本"
                                }
                            }
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("静默发送", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                "开启后 Telegram 收到消息不响铃提示",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = tgDisableNotify, onCheckedChange = { tgDisableNotify = it })
                    }

                    // Collapsible advanced proxy & base URL section
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, SmsRelayThemeTokens.colors.cardBorder)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showTgAdvanced = !showTgAdvanced }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "高级网络与代理设置",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Icon(
                                    imageVector = if (showTgAdvanced) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            AnimatedVisibility(visible = showTgAdvanced) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp)
                                        .padding(bottom = 14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    OutlinedTextField(
                                        value = tgApiBaseUrl,
                                        onValueChange = { tgApiBaseUrl = it },
                                        modifier = Modifier.fillMaxWidth(),
                                        label = { Text("自定义 API 反代地址") },
                                        placeholder = { Text(ChannelPayload.Telegram.DEFAULT_API_BASE_URL) },
                                        supportingText = { Text("国内直连可填写 Cloudflare Worker 等反代域名") },
                                        singleLine = true,
                                        shape = RoundedCornerShape(14.dp)
                                    )
                                    Text(
                                        text = "代理协议",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    PillSegmentedSelector(
                                        options = ProxyType.entries,
                                        selected = tgProxyType,
                                        onSelect = { tgProxyType = it },
                                        labelProvider = {
                                            when (it) {
                                                ProxyType.NONE -> "不使用"
                                                ProxyType.HTTP -> "HTTP"
                                                ProxyType.SOCKS -> "SOCKS5"
                                            }
                                        }
                                    )
                                    AnimatedVisibility(visible = tgProxyType != ProxyType.NONE) {
                                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                OutlinedTextField(
                                                    value = tgProxyHost,
                                                    onValueChange = { tgProxyHost = it },
                                                    modifier = Modifier.weight(2f),
                                                    label = { Text("代理主机") },
                                                    placeholder = { Text("127.0.0.1") },
                                                    singleLine = true,
                                                    shape = RoundedCornerShape(14.dp)
                                                )
                                                OutlinedTextField(
                                                    value = tgProxyPort,
                                                    onValueChange = { input -> tgProxyPort = input.filter { it.isDigit() }.take(5) },
                                                    modifier = Modifier.weight(1f),
                                                    label = { Text("端口") },
                                                    placeholder = { Text("7890") },
                                                    singleLine = true,
                                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                                    shape = RoundedCornerShape(14.dp)
                                                )
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                OutlinedTextField(
                                                    value = tgProxyUser,
                                                    onValueChange = { tgProxyUser = it },
                                                    modifier = Modifier.weight(1f),
                                                    label = { Text("用户名 (可选)") },
                                                    singleLine = true,
                                                    shape = RoundedCornerShape(14.dp)
                                                )
                                                OutlinedTextField(
                                                    value = tgProxyPass,
                                                    onValueChange = { tgProxyPass = it },
                                                    modifier = Modifier.weight(1f),
                                                    label = { Text("密码 (可选)") },
                                                    singleLine = true,
                                                    shape = RoundedCornerShape(14.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                ChannelType.WECOM_APP -> {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp).padding(top = 1.dp)
                            )
                            Text(
                                text = "手机流量出口 IP 会动态变化，若遇 errcode 60020 拦截，可在下方填写自建固定 IP 反代地址以绕过企微 IP 白名单限制。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    OutlinedTextField(
                        value = wcCorpId,
                        onValueChange = { wcCorpId = it; validationError = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("企业 ID (CorpID)") },
                        placeholder = { Text("ww...") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = wcAgentId,
                            onValueChange = { wcAgentId = it; validationError = null },
                            modifier = Modifier.weight(1f),
                            label = { Text("AgentId") },
                            placeholder = { Text("1000002") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(14.dp)
                        )
                        OutlinedTextField(
                            value = wcToUser,
                            onValueChange = { wcToUser = it },
                            modifier = Modifier.weight(1f),
                            label = { Text("接收人") },
                            placeholder = { Text("@all") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp)
                        )
                    }
                    SecretOutlinedTextField(
                        value = wcCorpSecret,
                        onValueChange = { wcCorpSecret = it; validationError = null },
                        label = "应用 Secret"
                    )
                    OutlinedTextField(
                        value = wcApiBaseUrl,
                        onValueChange = { wcApiBaseUrl = it; validationError = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("API 地址（支持反代）") },
                        placeholder = { Text(ChannelPayload.WeComApp.DEFAULT_API_BASE_URL) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp)
                    )

                    // Collapsible remote Ping / Pong inspection section
                    val effectiveWcApiBase = wcApiBaseUrl.trim().ifBlank { ChannelPayload.WeComApp.DEFAULT_API_BASE_URL }
                    val derivedBridgeWsUrl = ChannelPayload.WeComApp(
                        apiBaseUrl = effectiveWcApiBase,
                        bridgeWsUrl = ""
                    ).resolveBridgeWsUrl()
                    val resolvedBridgeWsUrl = ChannelPayload.WeComApp(
                        apiBaseUrl = effectiveWcApiBase,
                        bridgeWsUrl = wcBridgeWsUrl
                    ).resolveBridgeWsUrl()
                    val hasValidResolvedWs = resolvedBridgeWsUrl.startsWith("ws://", ignoreCase = true) ||
                        resolvedBridgeWsUrl.startsWith("wss://", ignoreCase = true)

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, SmsRelayThemeTokens.colors.cardBorder)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showWcPingSection = !showWcPingSection }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "远程 Ping / Pong 巡检",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (wcPingEnabled) {
                                        StatusPill(
                                            text = "已启用",
                                            color = SmsRelayThemeTokens.colors.success,
                                            backgroundColor = SmsRelayThemeTokens.colors.successContainer
                                        )
                                    }
                                }
                                Icon(
                                    imageVector = if (showWcPingSection) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            AnimatedVisibility(visible = showWcPingSection) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp)
                                        .padding(bottom = 14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "启用企微远程 Ping 巡检",
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = "开启后在企微微信插件发送 Ping 或 Ping <设备名> 可实时查看本机状态",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Switch(
                                            checked = wcPingEnabled,
                                            onCheckedChange = {
                                                wcPingEnabled = it
                                                validationError = null
                                            }
                                        )
                                    }

                                    AnimatedVisibility(visible = wcPingEnabled) {
                                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                            SecretOutlinedTextField(
                                                value = wcBridgeSecret,
                                                onValueChange = { wcBridgeSecret = it; validationError = null },
                                                label = "Bridge 鉴权密钥",
                                                placeholder = "与 VPS Bridge 的 BRIDGE_SECRET 一致"
                                            )
                                            OutlinedTextField(
                                                value = wcBridgeWsUrl,
                                                onValueChange = { wcBridgeWsUrl = it; validationError = null },
                                                modifier = Modifier.fillMaxWidth(),
                                                label = { Text("Bridge WebSocket 地址（可选）") },
                                                placeholder = {
                                                    Text(
                                                        text = derivedBridgeWsUrl.ifBlank { "wss://wecom.example.com/ws" },
                                                        color = SmsRelayThemeTokens.colors.textTertiary
                                                    )
                                                },
                                                supportingText = {
                                                    when {
                                                        hasValidResolvedWs -> {
                                                            Text(
                                                                text = "生效地址：$resolvedBridgeWsUrl",
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                        }
                                                        wcBridgeWsUrl.isBlank() -> {
                                                            Text(
                                                                text = "当前 API 为官方域名 qyapi.weixin.qq.com，请填写自定义反代域名或上方 Bridge WebSocket 地址",
                                                                color = SmsRelayThemeTokens.colors.warning
                                                            )
                                                        }
                                                        else -> {
                                                            Text(
                                                                text = "请填写有效的非官方域名 Bridge WebSocket 地址（以 ws:// 或 wss:// 开头）",
                                                                color = MaterialTheme.colorScheme.error
                                                            )
                                                        }
                                                    }
                                                },
                                                singleLine = true,
                                                shape = RoundedCornerShape(14.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                ChannelType.WECOM_BOT -> {
                    OutlinedTextField(
                        value = wcbUrl,
                        onValueChange = { wcbUrl = it; validationError = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("群机器人 Webhook URL") },
                        placeholder = { Text("https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=...") },
                        maxLines = 3,
                        shape = RoundedCornerShape(14.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "消息类型",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        PillSegmentedSelector(
                            options = WeComBotMsgType.entries,
                            selected = wcbMsgType,
                            onSelect = { wcbMsgType = it },
                            labelProvider = {
                                when (it) {
                                    WeComBotMsgType.MARKDOWN -> "Markdown"
                                    WeComBotMsgType.TEXT -> "纯文本"
                                }
                            }
                        )
                    }
                }

                ChannelType.FEISHU_BOT -> {
                    OutlinedTextField(
                        value = fsUrl,
                        onValueChange = { fsUrl = it; validationError = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("飞书机器人 Webhook URL") },
                        placeholder = { Text("https://open.feishu.cn/open-apis/bot/v2/hook/...") },
                        maxLines = 3,
                        shape = RoundedCornerShape(14.dp)
                    )
                    SecretOutlinedTextField(
                        value = fsSecret,
                        onValueChange = { fsSecret = it },
                        label = "签名校验密钥 (可选)",
                        supportingText = "若飞书机器人开启了「签名校验」，请填入 Secret"
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "消息类型",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        PillSegmentedSelector(
                            options = FeishuBotMsgType.entries,
                            selected = fsMsgType,
                            onSelect = { fsMsgType = it },
                            labelProvider = {
                                when (it) {
                                    FeishuBotMsgType.INTERACTIVE -> "交互式卡片"
                                    FeishuBotMsgType.TEXT -> "纯文本"
                                }
                            }
                        )
                    }
                }

                ChannelType.GENERIC_WEBHOOK -> {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "一键套用预设",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            WebhookPresets.forEach { preset ->
                                FilterChip(
                                    selected = hkUrl.contains(preset.url.removePrefix("https://").substringBefore('/')),
                                    onClick = {
                                        hkUrl = preset.url
                                        hkMethod = preset.method
                                        hkHeaders = preset.headersJson
                                        hkBody = preset.bodyTemplate
                                        if (name == defaultChannelName(ChannelType.GENERIC_WEBHOOK) || name.isBlank()) {
                                            name = preset.defaultName
                                        }
                                        validationError = null
                                    },
                                    label = { Text(preset.label) }
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = hkUrl,
                        onValueChange = { hkUrl = it; validationError = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("请求 URL") },
                        placeholder = { Text("https://example.com/hook") },
                        maxLines = 3,
                        shape = RoundedCornerShape(14.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "请求方法",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        PillSegmentedSelector(
                            options = HttpMethod.entries,
                            selected = hkMethod,
                            onSelect = { hkMethod = it },
                            labelProvider = { it.wireValue }
                        )
                    }
                    OutlinedTextField(
                        value = hkHeaders,
                        onValueChange = { hkHeaders = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("请求头 (JSON)") },
                        textStyle = MonospaceCodeStyle,
                        minLines = 2,
                        maxLines = 4,
                        shape = RoundedCornerShape(14.dp)
                    )
                    AnimatedVisibility(visible = hkMethod == HttpMethod.POST) {
                        OutlinedTextField(
                            value = hkBody,
                            onValueChange = { hkBody = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Body 模板") },
                            supportingText = { Text("可用变量：{title} {content} {sender} {otp} {sim} {device} {event} {time}") },
                            textStyle = MonospaceCodeStyle,
                            minLines = 3,
                            maxLines = 6,
                            shape = RoundedCornerShape(14.dp)
                        )
                    }
                }
            }

            // Inline validation or test feedback
            validationError?.let { err ->
                FeedbackBanner(text = err, isError = true)
            }

            when (testState) {
                is ChannelTestState.Success -> FeedbackBanner(text = testState.message, isError = false)
                is ChannelTestState.Failure -> FeedbackBanner(text = testState.message, isError = true)
                else -> Unit
            }

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { buildChannel()?.let(onTestChannel) },
                    enabled = testState !is ChannelTestState.Testing,
                    modifier = Modifier.weight(1f).height(50.dp),
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp)
                ) {
                    if (testState is ChannelTestState.Testing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("测试中...")
                    } else {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("发送测试")
                    }
                }
                Button(
                    onClick = { buildChannel()?.let(onSave) },
                    modifier = Modifier.weight(1.2f).height(50.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text(
                        text = if (existing == null) "保存并启用" else "保存修改",
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun FeedbackBanner(text: String, isError: Boolean) {
    val ext = SmsRelayThemeTokens.colors
    val bg = if (isError) ext.dangerContainer else ext.successContainer
    val fg = if (isError) ext.danger else ext.success
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = if (isError) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = if (isError) ext.onDangerContainer else ext.onSuccessContainer
        )
    }
}

private fun defaultChannelName(type: ChannelType): String = when (type) {
    ChannelType.TELEGRAM -> "Telegram 机器人"
    ChannelType.WECOM_APP -> "企业微信应用"
    ChannelType.WECOM_BOT -> "企微群机器人"
    ChannelType.FEISHU_BOT -> "飞书机器人"
    ChannelType.GENERIC_WEBHOOK -> "自定义 Webhook"
}
