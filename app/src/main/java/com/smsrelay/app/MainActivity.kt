package com.smsrelay.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.automirrored.rounded.AltRoute
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smsrelay.app.model.ChannelConfig
import com.smsrelay.app.model.ChannelType
import com.smsrelay.app.model.ForwardRule
import com.smsrelay.app.ui.components.AnimatedLiveDot
import com.smsrelay.app.ui.components.ChannelEditorSheet
import com.smsrelay.app.ui.components.ChannelTypePickerSheet
import com.smsrelay.app.ui.components.RuleEditorSheet
import com.smsrelay.app.ui.screens.ChannelsScreen
import com.smsrelay.app.ui.screens.LogsScreen
import com.smsrelay.app.ui.screens.OverviewScreen
import com.smsrelay.app.ui.screens.RulesScreen
import com.smsrelay.app.ui.screens.SettingsScreen
import com.smsrelay.app.ui.theme.SmsRelayTheme
import com.smsrelay.app.ui.theme.SmsRelayThemeTokens
import com.smsrelay.app.ui.viewmodel.ChannelTestState
import com.smsrelay.app.ui.viewmodel.MainViewModel
import com.smsrelay.app.ui.viewmodel.UiEvent

private enum class MainTab(val label: String, val icon: ImageVector, val title: String) {
    OVERVIEW("总览", Icons.Rounded.Dashboard, "信递"),
    CHANNELS("通道", Icons.Rounded.Hub, "推送通道"),
    RULES("规则", Icons.AutoMirrored.Rounded.AltRoute, "转发规则"),
    LOGS("日志", Icons.Rounded.History, "转发日志")
}

private const val RELAY_SERVICE_CLASS = "com.smsrelay.app.service.RelayForegroundService"

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels { MainViewModel.provideFactory() }

    private val permissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val deniedCount = results.values.count { !it }
        viewModel.refreshHealth(silent = true)
        if (deniedCount == 0) {
            viewModel.emitMessage("所需权限已全部授予")
        } else {
            viewModel.emitMessage("仍有 $deniedCount 项权限未授予，部分事件可能无法捕获", isError = true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()

            LaunchedEffect(settings.masterEnabled) {
                syncRelayService(this@MainActivity, settings.masterEnabled)
            }

            SmsRelayTheme(themeMode = settings.themeMode) {
                SmsRelayApp(
                    viewModel = viewModel,
                    onRequestPermissions = { requestRequiredPermissions() },
                    onToggleMaster = { enabled ->
                        viewModel.updateMasterEnabled(enabled)
                        syncRelayService(this@MainActivity, enabled)
                        viewModel.refreshHealth(silent = true)
                    },
                    onOpenBatterySettings = {
                        viewModel.openBatteryOptimizationSettings(this@MainActivity)
                    },
                    onOpenHuaweiStartup = {
                        viewModel.openHuaweiStartupManager(this@MainActivity)
                    },
                    onOpenNotificationListener = {
                        viewModel.openNotificationListenerSettings(this@MainActivity)
                    },
                    onOpenPowerSettings = {
                        viewModel.openPowerSettings(this@MainActivity)
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshHealth(silent = true)
    }

    private fun requestRequiredPermissions() {
        val perms = buildList {
            add(Manifest.permission.RECEIVE_SMS)
            add(Manifest.permission.READ_SMS)
            add(Manifest.permission.READ_PHONE_STATE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        permissionsLauncher.launch(perms.toTypedArray())
    }

    private fun syncRelayService(context: Context, shouldRun: Boolean) {
        val intent = Intent().setClassName(context, RELAY_SERVICE_CLASS)
        runCatching {
            if (shouldRun) {
                ContextCompat.startForegroundService(context, intent)
            } else {
                context.stopService(intent)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SmsRelayApp(
    viewModel: MainViewModel,
    onRequestPermissions: () -> Unit,
    onToggleMaster: (Boolean) -> Unit,
    onOpenBatterySettings: () -> Unit,
    onOpenHuaweiStartup: () -> Unit,
    onOpenNotificationListener: () -> Unit,
    onOpenPowerSettings: () -> Unit
) {
    val channels by viewModel.channels.collectAsStateWithLifecycle()
    val rules by viewModel.rules.collectAsStateWithLifecycle()
    val filteredLogs by viewModel.filteredLogs.collectAsStateWithLifecycle()
    val allLogs by viewModel.logs.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val stats by viewModel.stats.collectAsStateWithLifecycle()
    val bridgeState by viewModel.bridgeState.collectAsStateWithLifecycle()
    val healthReport by viewModel.healthReport.collectAsStateWithLifecycle()
    val channelTestStates by viewModel.channelTestStates.collectAsStateWithLifecycle()
    val isSimulating by viewModel.isSimulating.collectAsStateWithLifecycle()
    val isRefreshingHealth by viewModel.isRefreshingHealth.collectAsStateWithLifecycle()
    val logSearchQuery by viewModel.logSearchQuery.collectAsStateWithLifecycle()
    val selectedLogFilter by viewModel.selectedLogFilter.collectAsStateWithLifecycle()
    val retryingLogIds by viewModel.retryingLogIds.collectAsStateWithLifecycle()

    var currentTab by rememberSaveable { mutableStateOf(MainTab.OVERVIEW) }
    var showSettings by rememberSaveable { mutableStateOf(false) }

    // Sheet states
    var showChannelTypePicker by remember { mutableStateOf(false) }
    var editorChannelType by remember { mutableStateOf<ChannelType?>(null) }
    var editingChannel by remember { mutableStateOf<ChannelConfig?>(null) }
    var activeEditorTestId by remember { mutableStateOf<String?>(null) }

    var showRuleEditor by remember { mutableStateOf(false) }
    var editingRule by remember { mutableStateOf<ForwardRule?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.uiEvents.collect { event ->
            when (event) {
                is UiEvent.Message -> {
                    snackbarHostState.showSnackbar(
                        message = event.text,
                        duration = if (event.isError) SnackbarDuration.Long else SnackbarDuration.Short
                    )
                }
            }
        }
    }

    if (showSettings) {
        SettingsScreen(
            settings = settings,
            simSlots = healthReport?.simSlots.orEmpty(),
            onBack = { showSettings = false },
            onUpdateSettings = { transform -> viewModel.updateSettings(transform) },
            onClearLogs = { viewModel.clearLogs() },
            onExportConfigJson = { redact -> viewModel.exportConfigJson(redact) },
            onImportConfigJson = { json -> viewModel.importConfigJson(json) },
            onShowMessage = { msg, isErr -> viewModel.emitMessage(msg, isErr) }
        )
        return
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    shape = RoundedCornerShape(14.dp),
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            }
        },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = currentTab.title,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        if (currentTab == MainTab.OVERVIEW) {
                            Spacer(modifier = Modifier.width(8.dp))
                            AnimatedLiveDot(
                                isLive = settings.masterEnabled,
                                size = 7.dp
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { showSettings = true }) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "设置",
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp
            ) {
                MainTab.entries.forEach { tab ->
                    val selected = tab == currentTab
                    NavigationBarItem(
                        selected = selected,
                        onClick = { currentTab = tab },
                        icon = {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.label
                            )
                        },
                        label = {
                            Text(
                                text = tab.label,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                            unselectedIconColor = SmsRelayThemeTokens.colors.textTertiary,
                            unselectedTextColor = SmsRelayThemeTokens.colors.textTertiary
                        )
                    )
                }
            }
        },
        floatingActionButton = {
            when (currentTab) {
                MainTab.CHANNELS -> {
                    ExtendedFloatingActionButton(
                        onClick = { showChannelTypePicker = true },
                        icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                        text = { Text("添加通道", fontWeight = FontWeight.SemiBold) },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        shape = RoundedCornerShape(18.dp)
                    )
                }
                MainTab.RULES -> {
                    ExtendedFloatingActionButton(
                        onClick = {
                            editingRule = null
                            showRuleEditor = true
                        },
                        icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                        text = { Text("新建规则", fontWeight = FontWeight.SemiBold) },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        shape = RoundedCornerShape(18.dp)
                    )
                }
                else -> Unit
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (currentTab) {
                MainTab.OVERVIEW -> OverviewScreen(
                    settings = settings,
                    stats = stats,
                    healthReport = healthReport,
                    recentLogs = allLogs,
                    isSimulating = isSimulating,
                    isRefreshingHealth = isRefreshingHealth,
                    bridgeState = bridgeState,
                    onToggleMaster = onToggleMaster,
                    onRequestPermissions = onRequestPermissions,
                    onOpenBatterySettings = onOpenBatterySettings,
                    onOpenHuaweiStartup = onOpenHuaweiStartup,
                    onOpenNotificationListener = onOpenNotificationListener,
                    onOpenPowerSettings = onOpenPowerSettings,
                    onTriggerSimulatedSms = { viewModel.triggerSimulatedSms() },
                    onRefreshHealth = { viewModel.refreshHealth() },
                    onReconnectPingBridge = { viewModel.reconnectPingBridge() },
                    onNavigateToLogs = { currentTab = MainTab.LOGS },
                    onNavigateToChannels = { currentTab = MainTab.CHANNELS },
                    onOtpCopied = { code -> viewModel.emitMessage("已复制验证码 $code") }
                )

                MainTab.CHANNELS -> ChannelsScreen(
                    channels = channels,
                    testStates = channelTestStates,
                    bridgeState = bridgeState,
                    onAddChannel = { showChannelTypePicker = true },
                    onEditChannel = { ch ->
                        editingChannel = ch
                        editorChannelType = ch.type
                        activeEditorTestId = ch.id
                    },
                    onToggleChannel = { id, enabled -> viewModel.setChannelEnabled(id, enabled) },
                    onTestChannel = { ch -> viewModel.testChannel(ch) },
                    onDeleteChannel = { ch -> viewModel.deleteChannel(ch) }
                )

                MainTab.RULES -> RulesScreen(
                    rules = rules,
                    channels = channels,
                    settings = settings,
                    onToggleGlobalForward = { enabled -> viewModel.updateGlobalForwardEnabled(enabled) },
                    onToggleOtpExtract = { enabled -> viewModel.updateSettings { it.copy(otpExtractEnabled = enabled) } },
                    onUpdateTemplate = { template -> viewModel.updateSettings { it.copy(messageTemplate = template) } },
                    onAddRule = {
                        editingRule = null
                        showRuleEditor = true
                    },
                    onEditRule = { rule ->
                        editingRule = rule
                        showRuleEditor = true
                    },
                    onToggleRule = { id, enabled -> viewModel.setRuleEnabled(id, enabled) },
                    onDeleteRule = { rule -> viewModel.deleteRule(rule) }
                )

                MainTab.LOGS -> LogsScreen(
                    logs = filteredLogs,
                    searchQuery = logSearchQuery,
                    selectedFilter = selectedLogFilter,
                    retryingLogIds = retryingLogIds,
                    onSearchQueryChange = { viewModel.updateLogSearchQuery(it) },
                    onSelectFilter = { viewModel.selectLogFilter(it) },
                    onRetryLog = { id -> viewModel.retryLog(id) },
                    onRetryChannel = { logId, chId -> viewModel.retryFailedChannel(logId, chId) },
                    onOtpCopied = { code -> viewModel.emitMessage("已复制验证码 $code") }
                )
            }
        }
    }

    // Channel Type Picker Sheet
    if (showChannelTypePicker) {
        ChannelTypePickerSheet(
            onSelectType = { type ->
                showChannelTypePicker = false
                editingChannel = null
                activeEditorTestId = null
                editorChannelType = type
            },
            onDismiss = { showChannelTypePicker = false }
        )
    }

    // Channel Editor Sheet
    editorChannelType?.let { type ->
        val editorTestState = activeEditorTestId?.let { channelTestStates[it] } ?: ChannelTestState.Idle
        ChannelEditorSheet(
            initialType = type,
            existing = editingChannel,
            testState = editorTestState,
            onTestChannel = { draft ->
                activeEditorTestId = draft.id
                viewModel.testChannel(draft, persistResult = editingChannel != null)
            },
            onSave = { saved ->
                viewModel.saveChannel(saved) {
                    editorChannelType = null
                    editingChannel = null
                    activeEditorTestId = null
                }
            },
            onDismiss = {
                activeEditorTestId?.let { if (editingChannel == null) viewModel.clearChannelTestState(it) }
                editorChannelType = null
                editingChannel = null
                activeEditorTestId = null
            }
        )
    }

    // Rule Editor Sheet
    if (showRuleEditor) {
        RuleEditorSheet(
            existing = editingRule,
            availableChannels = channels,
            sim1Alias = settings.sim1Alias,
            sim2Alias = settings.sim2Alias,
            onSave = { rule ->
                viewModel.saveRule(rule) {
                    showRuleEditor = false
                    editingRule = null
                }
            },
            onDismiss = {
                showRuleEditor = false
                editingRule = null
            }
        )
    }
}
