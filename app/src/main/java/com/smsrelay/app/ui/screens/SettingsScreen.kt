package com.smsrelay.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.smsrelay.app.BuildConfig
import com.smsrelay.app.contracts.ImportSummary
import com.smsrelay.app.contracts.SimSlotInfo
import com.smsrelay.app.model.AppSettings
import com.smsrelay.app.model.ForwardRule
import com.smsrelay.app.model.ThemeMode
import com.smsrelay.app.ui.components.PillSegmentedSelector
import com.smsrelay.app.ui.components.SectionCard
import com.smsrelay.app.ui.components.SectionHeaderRow
import com.smsrelay.app.ui.components.copyToClipboard
import com.smsrelay.app.ui.theme.MonospaceCodeStyle
import com.smsrelay.app.ui.theme.SmsRelayThemeTokens
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    simSlots: List<SimSlotInfo> = emptyList(),
    onBack: () -> Unit,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onClearLogs: () -> Unit,
    onExportConfigJson: suspend (redactSecrets: Boolean) -> Result<String>,
    onImportConfigJson: suspend (String) -> Result<ImportSummary>,
    onShowMessage: (String, Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ext = SmsRelayThemeTokens.colors

    var aliasDraft by remember(settings.deviceAlias) { mutableStateOf(settings.deviceAlias) }
    var sim1AliasDraft by remember(settings.sim1Alias) { mutableStateOf(settings.sim1Alias) }
    var sim2AliasDraft by remember(settings.sim2Alias) { mutableStateOf(settings.sim2Alias) }
    var showClearLogsDialog by remember { mutableStateOf(false) }
    var showBackupDialog by remember { mutableStateOf(false) }
    var redactSecrets by remember { mutableStateOf(true) }
    var backupJsonText by remember { mutableStateOf("") }
    var backupError by remember { mutableStateOf<String?>(null) }

    val exportFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            onExportConfigJson(redactSecrets).onSuccess { json ->
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { stream ->
                        stream.write(json.toByteArray(Charsets.UTF_8))
                    } ?: error("无法打开输出文件")
                }.onSuccess {
                    onShowMessage("配置已导出为 JSON 文件", false)
                }.onFailure { err ->
                    onShowMessage("写入文件失败：${err.message}", true)
                }
            }.onFailure { err ->
                onShowMessage("生成配置失败：${err.message}", true)
            }
        }
    }

    val importFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    stream.bufferedReader(Charsets.UTF_8).readText()
                } ?: error("无法读取所选文件")
            }.onSuccess { content ->
                backupJsonText = content
                backupError = null
                onImportConfigJson(content).onFailure { err ->
                    backupError = err.message ?: "配置格式无效"
                }.onSuccess {
                    showBackupDialog = false
                }
            }.onFailure { err ->
                onShowMessage("读取文件失败：${err.message}", true)
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("设置", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { SectionHeaderRow(title = "设备标识") }
            item {
                val sim1Detected = simSlots.firstOrNull { it.slotIndex == ForwardRule.SIM_SLOT_1 }
                    ?.let { it.carrierName.ifBlank { it.displayName }.trim() }
                    .orEmpty()
                val sim2Detected = simSlots.firstOrNull { it.slotIndex == ForwardRule.SIM_SLOT_2 }
                    ?.let { it.carrierName.ifBlank { it.displayName }.trim() }
                    .orEmpty()

                SectionCard(contentPadding = PaddingValues(16.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(
                            value = aliasDraft,
                            onValueChange = {
                                aliasDraft = it
                                onUpdateSettings { s -> s.copy(deviceAlias = it) }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("设备备注名") },
                            supportingText = { Text("用于区分多台备用机，会显示在转发消息模板 {device} 中") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp)
                        )

                        HorizontalDivider(color = ext.cardBorder)

                        OutlinedTextField(
                            value = sim1AliasDraft,
                            onValueChange = {
                                sim1AliasDraft = it
                                onUpdateSettings { s -> s.copy(sim1Alias = it) }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("SIM 1 自定义名称") },
                            placeholder = { Text("例如：主卡 / 工作号") },
                            supportingText = {
                                Text(
                                    if (sim1Detected.isNotBlank()) {
                                        "留空默认显示：SIM 1 · $sim1Detected"
                                    } else {
                                        "留空使用系统识别的卡槽名称，将显示在 {sim} 与日志中"
                                    }
                                )
                            },
                            trailingIcon = if (sim1AliasDraft.isNotEmpty()) {
                                {
                                    IconButton(
                                        onClick = {
                                            sim1AliasDraft = ""
                                            onUpdateSettings { s -> s.copy(sim1Alias = "") }
                                        }
                                    ) {
                                        Icon(Icons.Rounded.Close, contentDescription = "清除 SIM 1 自定义名称")
                                    }
                                }
                            } else {
                                null
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp)
                        )

                        OutlinedTextField(
                            value = sim2AliasDraft,
                            onValueChange = {
                                sim2AliasDraft = it
                                onUpdateSettings { s -> s.copy(sim2Alias = it) }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("SIM 2 自定义名称") },
                            placeholder = { Text("例如：副卡 / 银行卡号") },
                            supportingText = {
                                Text(
                                    if (sim2Detected.isNotBlank()) {
                                        "留空默认显示：SIM 2 · $sim2Detected"
                                    } else {
                                        "留空使用系统识别的卡槽名称，将显示在 {sim} 与日志中"
                                    }
                                )
                            },
                            trailingIcon = if (sim2AliasDraft.isNotEmpty()) {
                                {
                                    IconButton(
                                        onClick = {
                                            sim2AliasDraft = ""
                                            onUpdateSettings { s -> s.copy(sim2Alias = "") }
                                        }
                                    ) {
                                        Icon(Icons.Rounded.Close, contentDescription = "清除 SIM 2 自定义名称")
                                    }
                                }
                            } else {
                                null
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp)
                        )
                    }
                }
            }

            item { SectionHeaderRow(title = "监听事件") }
            item {
                SectionCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
                    SettingSwitchRow(
                        title = "监听短信 (SMS)",
                        subtitle = "接收多段合并短信并识别 SIM 卡槽",
                        checked = settings.captureSms,
                        onCheckedChange = { checked -> onUpdateSettings { it.copy(captureSms = checked) } }
                    )
                    HorizontalDivider(color = ext.cardBorder)
                    SettingSwitchRow(
                        title = "监听来电与未接来电",
                        subtitle = "来电响铃与未接挂断自动提醒",
                        checked = settings.captureCalls,
                        onCheckedChange = { checked -> onUpdateSettings { it.copy(captureCalls = checked) } }
                    )
                    HorizontalDivider(color = ext.cardBorder)
                    SettingSwitchRow(
                        title = "监听电量与充电状态",
                        subtitle = "低电量告警及开始/停止充电通知",
                        checked = settings.captureBattery,
                        onCheckedChange = { checked -> onUpdateSettings { it.copy(captureBattery = checked) } }
                    )
                    HorizontalDivider(color = ext.cardBorder)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("低电量提醒阈值", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(
                                text = "${settings.lowBatteryThreshold}%",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Slider(
                            value = settings.lowBatteryThreshold.toFloat(),
                            onValueChange = { valPct ->
                                onUpdateSettings { it.copy(lowBatteryThreshold = valPct.roundToInt().coerceIn(5, 50)) }
                            },
                            valueRange = 5f..50f,
                            steps = 8
                        )
                    }
                }
            }

            item { SectionHeaderRow(title = "可靠性与防重") }
            item {
                SectionCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)) {
                    SettingSwitchRow(
                        title = "熄屏防休眠守护",
                        subtitle = "黑屏期间保持 CPU 轻量唤醒与定时心跳，解决华为/荣耀黑屏不转发问题（不亮屏，轻微增加待机耗电）",
                        checked = settings.screenOffKeepAlive,
                        onCheckedChange = { checked -> onUpdateSettings { it.copy(screenOffKeepAlive = checked) } }
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp), color = ext.cardBorder)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("失败自动重试次数", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(
                                "断网恢复后由后台任务指数退避重发",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = {
                                    onUpdateSettings { it.copy(maxRetries = (it.maxRetries - 1).coerceAtLeast(0)) }
                                }
                            ) {
                                Icon(Icons.Rounded.Remove, contentDescription = "减少重试次数")
                            }
                            Text(
                                text = "${settings.maxRetries}",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(horizontal = 6.dp)
                            )
                            IconButton(
                                onClick = {
                                    onUpdateSettings { it.copy(maxRetries = (it.maxRetries + 1).coerceAtMost(6)) }
                                }
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = "增加重试次数")
                            }
                        }
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = ext.cardBorder)

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("重复消息去重窗口", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(
                                text = if (settings.dedupeWindowSeconds == 0) "已关闭" else "${settings.dedupeWindowSeconds} 秒",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Slider(
                            value = settings.dedupeWindowSeconds.toFloat(),
                            onValueChange = { sec ->
                                onUpdateSettings { it.copy(dedupeWindowSeconds = sec.roundToInt().coerceIn(0, 30)) }
                            },
                            valueRange = 0f..30f
                        )
                    }
                }
            }

            item { SectionHeaderRow(title = "外观主题") }
            item {
                SectionCard(contentPadding = PaddingValues(16.dp)) {
                    PillSegmentedSelector(
                        options = ThemeMode.entries,
                        selected = settings.themeMode,
                        onSelect = { mode -> onUpdateSettings { it.copy(themeMode = mode) } },
                        labelProvider = { it.displayName }
                    )
                }
            }

            item { SectionHeaderRow(title = "数据与备份") }
            item {
                SectionCard(contentPadding = PaddingValues(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                backupError = null
                                showBackupDialog = true
                                scope.launch {
                                    onExportConfigJson(redactSecrets).onSuccess { json ->
                                        backupJsonText = json
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f).height(46.dp),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Rounded.Upload, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("导入 / 导出")
                        }
                        OutlinedButton(
                            onClick = { showClearLogsDialog = true },
                            modifier = Modifier.weight(1f).height(46.dp),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(
                                Icons.Rounded.DeleteSweep,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("清空日志", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }

            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = ext.textTertiary,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "信递 SmsRelay v${BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.labelLarge,
                            color = ext.textTertiary
                        )
                    }
                    Text(
                        text = "轻量、稳定、本地优先的多通道消息转发工具",
                        style = MaterialTheme.typography.bodySmall,
                        color = ext.textTertiary
                    )
                }
            }
        }
    }

    if (showClearLogsDialog) {
        AlertDialog(
            onDismissRequest = { showClearLogsDialog = false },
            title = { Text("清空转发日志") },
            text = { Text("确定清空所有本地转发记录吗？此操作无法撤销，不会影响通道与规则配置。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onClearLogs()
                        showClearLogsDialog = false
                    }
                ) {
                    Text("确认清空", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearLogsDialog = false }) { Text("取消") }
            }
        )
    }

    if (showBackupDialog) {
        AlertDialog(
            onDismissRequest = { showBackupDialog = false },
            title = { Text("配置导入与导出") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("脱敏导出密钥", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = redactSecrets,
                            onCheckedChange = { checked ->
                                redactSecrets = checked
                                scope.launch {
                                    onExportConfigJson(checked).onSuccess { json ->
                                        backupJsonText = json
                                    }
                                }
                            }
                        )
                    }
                    OutlinedTextField(
                        value = backupJsonText,
                        onValueChange = { backupJsonText = it; backupError = null },
                        modifier = Modifier.fillMaxWidth().height(160.dp),
                        label = { Text("配置 JSON（可编辑粘贴）") },
                        textStyle = MonospaceCodeStyle,
                        shape = RoundedCornerShape(12.dp)
                    )
                    backupError?.let { err ->
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                if (backupJsonText.isNotBlank()) {
                                    copyToClipboard(context, "SmsRelay配置", backupJsonText)
                                    onShowMessage("配置 JSON 已复制到剪贴板", false)
                                }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp)
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("复制")
                        }
                        OutlinedButton(
                            onClick = { exportFileLauncher.launch("smsrelay-config.json") },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp)
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("存文件")
                        }
                        OutlinedButton(
                            onClick = { importFileLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp)
                        ) {
                            Icon(Icons.Rounded.Upload, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("读文件")
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (backupJsonText.isBlank()) {
                            backupError = "请先粘贴或选择配置文件内容"
                            return@Button
                        }
                        scope.launch {
                            onImportConfigJson(backupJsonText)
                                .onSuccess { showBackupDialog = false }
                                .onFailure { err -> backupError = err.message ?: "导入失败，请检查 JSON 格式" }
                        }
                    }
                ) {
                    Text("导入文本配置")
                }
            },
            dismissButton = {
                TextButton(onClick = { showBackupDialog = false }) { Text("关闭") }
            }
        )
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
