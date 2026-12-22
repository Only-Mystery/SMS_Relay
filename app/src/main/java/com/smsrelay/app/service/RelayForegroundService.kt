package com.smsrelay.app.service

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Telephony
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.smsrelay.app.AppContainerHolder
import com.smsrelay.app.R
import com.smsrelay.app.contracts.RelayStats
import com.smsrelay.app.model.AppSettings
import com.smsrelay.app.receiver.ScreenOffWakeupReceiver
import com.smsrelay.app.receiver.SmsReceiver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class RelayForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lockMonitor = Any()

    private var batteryMonitor: BatteryMonitor? = null
    private var dynamicSmsReceiver: SmsReceiver? = null
    private var smsContentObserver: SmsContentObserver? = null
    private var screenStateReceiver: BroadcastReceiver? = null

    @Volatile
    private var keepAliveActive = false
    private var screenOffWakeLock: PowerManager.WakeLock? = null
    private var wifiGuardLock: WifiManager.WifiLock? = null
    private var wakeLockRenewJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        serviceStartedAtMs = System.currentTimeMillis()
        _isServiceRunning.value = true
        ensureNotificationChannel()
        startForegroundInternal(buildNotification(RelayStats(), AppSettings()))

        // Ensure remote WeCom Ping/Pong bridge stays active alongside the service.
        AppContainerHolder.instance?.pingBridgeController?.start()

        // Layer 1 (backup to manifest receiver): dynamic SMS_RECEIVED BroadcastReceiver.
        try {
            val receiver = SmsReceiver()
            val filter = IntentFilter(Telephony.Sms.Intents.SMS_RECEIVED_ACTION).apply {
                priority = 999
            }
            ContextCompat.registerReceiver(
                this,
                receiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
            dynamicSmsReceiver = receiver
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to register dynamic SmsReceiver: ${t.message}", t)
        }

        // Layer 2: ContentObserver watching content://sms + 5s sweep coroutine.
        val observer = SmsContentObserver(this)
        observer.register()
        smsContentObserver = observer
        serviceScope.launch {
            while (isActive) {
                delay(SMS_SWEEP_INTERVAL_MS)
                observer.scanNewMessages()
            }
        }

        // Monitor ACTION_SCREEN_OFF / ACTION_SCREEN_ON for immediate lock refresh & catch-up scan.
        registerScreenStateReceiver()

        val monitor = BatteryMonitor(
            settingsProvider = {
                AppContainerHolder.instance?.repository?.settings?.value ?: AppSettings()
            },
            onBatteryEvent = { event ->
                serviceScope.launch {
                    AppContainerHolder.instance?.eventPipeline?.submitEvent(event)
                }
            }
        )
        monitor.register(this)
        batteryMonitor = monitor

        val initialSettings = AppContainerHolder.instance?.repository?.settings?.value ?: AppSettings()
        updateScreenOffKeepAlive(initialSettings.masterEnabled && initialSettings.screenOffKeepAlive)

        observeStatsForNotification()
        Log.i(
            TAG,
            "RelayForegroundService started (dynamic SmsReceiver + SmsContentObserver + screenOffKeepAlive=$keepAliveActive)"
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val repo = AppContainerHolder.instance?.repository
        val settings = repo?.settings?.value ?: AppSettings()
        updateScreenOffKeepAlive(settings.masterEnabled && settings.screenOffKeepAlive)
        val notification = buildNotification(
            stats = repo?.stats?.value ?: RelayStats(),
            settings = settings
        )
        startForegroundInternal(notification)
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        updateScreenOffKeepAlive(false)

        screenStateReceiver?.let { receiver ->
            try {
                unregisterReceiver(receiver)
            } catch (_: Throwable) {
                // Already unregistered.
            }
        }
        screenStateReceiver = null

        dynamicSmsReceiver?.let { receiver ->
            try {
                unregisterReceiver(receiver)
            } catch (_: Throwable) {
                // Receiver already unregistered.
            }
        }
        dynamicSmsReceiver = null

        smsContentObserver?.unregister()
        smsContentObserver = null

        batteryMonitor?.unregister(this)
        batteryMonitor = null

        serviceScope.cancel()
        if (activeInstance === this) {
            activeInstance = null
            serviceStartedAtMs = 0L
        }
        _isServiceRunning.value = false
        super.onDestroy()
    }

    private fun registerScreenStateReceiver() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        if (keepAliveActive) {
                            renewScreenOffWakeLock()
                            ensureWifiGuardLock()
                            scheduleWakeupAlarm(this@RelayForegroundService)
                        }
                    }

                    Intent.ACTION_SCREEN_ON -> {
                        serviceScope.launch {
                            smsContentObserver?.scanNewMessages()
                        }
                    }
                }
            }
        }
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            }
            ContextCompat.registerReceiver(
                this,
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            screenStateReceiver = receiver
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to register screen state receiver: ${t.message}")
        }
    }

    private fun observeStatsForNotification() {
        val repo = AppContainerHolder.instance?.repository ?: return
        serviceScope.launch {
            combine(repo.stats, repo.settings) { stats, settings ->
                stats to settings
            }.collect { (stats, settings) ->
                updateScreenOffKeepAlive(settings.masterEnabled && settings.screenOffKeepAlive)
                updateNotification(buildNotification(stats, settings))
            }
        }
    }

    private fun updateScreenOffKeepAlive(enabled: Boolean) {
        synchronized(lockMonitor) {
            if (enabled == keepAliveActive) {
                if (enabled) {
                    if (screenOffWakeLock?.isHeld != true) renewScreenOffWakeLockLocked()
                    if (wifiGuardLock?.isHeld != true) ensureWifiGuardLockLocked()
                }
                return
            }
            keepAliveActive = enabled
            if (enabled) {
                renewScreenOffWakeLockLocked()
                ensureWifiGuardLockLocked()
                scheduleWakeupAlarm(this)
                startWakeLockRenewLoopLocked()
            } else {
                wakeLockRenewJob?.cancel()
                wakeLockRenewJob = null
                WakeLockGuard.releaseQuietly(screenOffWakeLock)
                screenOffWakeLock = null
                WakeLockGuard.releaseQuietly(wifiGuardLock)
                wifiGuardLock = null
                cancelWakeupAlarm(this)
            }
        }
    }

    private fun renewScreenOffWakeLock() {
        synchronized(lockMonitor) {
            if (!keepAliveActive) return
            renewScreenOffWakeLockLocked()
        }
    }

    private fun renewScreenOffWakeLockLocked() {
        // Acquire new lock BEFORE releasing old lock so there is zero unguarded window.
        val newLock = WakeLockGuard.acquireTimedWakeLock(
            context = this,
            tag = SCREEN_OFF_WAKE_LOCK_TAG,
            timeoutMs = SCREEN_OFF_WAKE_LOCK_TIMEOUT_MS
        )
        val oldLock = screenOffWakeLock
        screenOffWakeLock = newLock
        if (oldLock != null && oldLock !== newLock) {
            WakeLockGuard.releaseQuietly(oldLock)
        }
    }

    private fun ensureWifiGuardLock() {
        synchronized(lockMonitor) {
            if (!keepAliveActive) return
            ensureWifiGuardLockLocked()
        }
    }

    private fun ensureWifiGuardLockLocked() {
        if (wifiGuardLock?.isHeld == true) return
        val newWifiLock = WakeLockGuard.acquireWifiLock(this, WIFI_GUARD_LOCK_TAG)
        val oldWifiLock = wifiGuardLock
        wifiGuardLock = newWifiLock
        if (oldWifiLock != null && oldWifiLock !== newWifiLock) {
            WakeLockGuard.releaseQuietly(oldWifiLock)
        }
    }

    private fun startWakeLockRenewLoopLocked() {
        wakeLockRenewJob?.cancel()
        wakeLockRenewJob = serviceScope.launch {
            while (isActive && keepAliveActive) {
                delay(SCREEN_OFF_WAKE_LOCK_RENEW_INTERVAL_MS)
                if (!keepAliveActive) break
                renewScreenOffWakeLock()
                ensureWifiGuardLock()
                scheduleWakeupAlarm(this@RelayForegroundService)
            }
        }
    }

    private suspend fun handleWakeupPulseAndAwait() {
        val settings = AppContainerHolder.instance?.repository?.settings?.value ?: AppSettings()
        val shouldKeepAlive = settings.masterEnabled && settings.screenOffKeepAlive
        updateScreenOffKeepAlive(shouldKeepAlive)
        if (shouldKeepAlive) {
            renewScreenOffWakeLock()
            ensureWifiGuardLock()
            scheduleWakeupAlarm(this)
        }
        smsContentObserver?.scanNewMessages()
        AppContainerHolder.instance?.pingBridgeController?.onWakeupPulse()
    }

    private fun startForegroundInternal(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Exception) {
            // Avoid crashing if restricted by OS policy.
        }
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = CHANNEL_DESCRIPTION
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)
    }

    private fun updateNotification(notification: Notification) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (_: Exception) {
            // Ignore notification update errors if permission revoked.
        }
    }

    private fun buildNotification(stats: RelayStats, settings: AppSettings): Notification {
        val launchIntent = Intent().apply {
            setClassName(this@RelayForegroundService, MAIN_ACTIVITY_CLASS)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (settings.masterEnabled) {
            "信递正在后台运行"
        } else {
            "信递监听已暂停"
        }
        val suffix = if (settings.masterEnabled && settings.screenOffKeepAlive) " · 熄屏守护中" else ""
        val text = "已启用 ${stats.enabledChannelCount} 个通道 · 今日已转发 ${stats.todayTotal} 条$suffix"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    companion object {
        private const val TAG = "SmsRelay"
        private const val SMS_SWEEP_INTERVAL_MS = 5_000L
        private const val SCREEN_OFF_WAKE_LOCK_TAG = "SmsRelay:ScreenOffGuard"
        private const val WIFI_GUARD_LOCK_TAG = "SmsRelay:WifiGuard"
        private const val SCREEN_OFF_WAKE_LOCK_TIMEOUT_MS = 4 * 60_000L
        private const val SCREEN_OFF_WAKE_LOCK_RENEW_INTERVAL_MS = 3 * 60_000L
        private const val WAKEUP_ALARM_INTERVAL_MS = 60_000L
        private const val WAKEUP_ALARM_REQUEST_CODE = 2001

        const val CHANNEL_ID = "relay_service_channel"
        const val CHANNEL_NAME = "后台转发监听"
        const val CHANNEL_DESCRIPTION = "保持信递在后台稳定监听短信、来电与电量事件"
        const val NOTIFICATION_ID = 1001
        const val ACTION_STOP = "com.smsrelay.app.action.STOP_SERVICE"
        private const val MAIN_ACTIVITY_CLASS = "com.smsrelay.app.MainActivity"

        @Volatile
        private var activeInstance: RelayForegroundService? = null

        @Volatile
        var serviceStartedAtMs: Long = 0L
            private set

        private val _isServiceRunning = MutableStateFlow(false)
        val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

        fun start(context: Context): Boolean {
            val appContext = context.applicationContext
            val intent = Intent(appContext, RelayForegroundService::class.java)
            return try {
                ContextCompat.startForegroundService(appContext, intent)
                true
            } catch (_: Exception) {
                false
            }
        }

        fun stop(context: Context) {
            val appContext = context.applicationContext
            try {
                cancelWakeupAlarm(appContext)
                appContext.stopService(Intent(appContext, RelayForegroundService::class.java))
            } catch (_: Exception) {
                // Ignore if service cannot be stopped.
            }
        }

        fun onWakeupPulse(context: Context) {
            val instance = activeInstance
            if (instance != null) {
                instance.serviceScope.launch {
                    try {
                        instance.handleWakeupPulseAndAwait()
                    } catch (t: Throwable) {
                        Log.w(TAG, "RelayForegroundService pulse error: ${t.message}")
                    }
                }
            } else {
                val masterEnabled = AppContainerHolder.instance?.repository?.settings?.value?.masterEnabled ?: false
                if (masterEnabled) {
                    start(context)
                }
            }
        }

        suspend fun onWakeupPulseAndAwait(context: Context) {
            val instance = activeInstance
            if (instance != null) {
                instance.handleWakeupPulseAndAwait()
            } else {
                val masterEnabled = AppContainerHolder.instance?.repository?.settings?.value?.masterEnabled ?: false
                if (masterEnabled) {
                    start(context)
                }
            }
        }

        private fun buildWakeupPendingIntent(context: Context): PendingIntent {
            val intent = Intent(context.applicationContext, ScreenOffWakeupReceiver::class.java)
            return PendingIntent.getBroadcast(
                context.applicationContext,
                WAKEUP_ALARM_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun scheduleWakeupAlarm(context: Context) {
            val alarmManager = context.applicationContext.getSystemService(Context.ALARM_SERVICE)
                as? AlarmManager ?: return
            val triggerAt = SystemClock.elapsedRealtime() + WAKEUP_ALARM_INTERVAL_MS
            val pendingIntent = buildWakeupPendingIntent(context)
            try {
                val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                    alarmManager.canScheduleExactAlarms()
                if (canExact) {
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        triggerAt,
                        pendingIntent
                    )
                } else {
                    alarmManager.setAndAllowWhileIdle(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        triggerAt,
                        pendingIntent
                    )
                }
            } catch (_: SecurityException) {
                try {
                    alarmManager.setAndAllowWhileIdle(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        triggerAt,
                        pendingIntent
                    )
                } catch (_: Throwable) {
                    // Ignore OEM alarm restriction.
                }
            } catch (_: Throwable) {
                // Ignore OEM alarm restriction.
            }
        }

        private fun cancelWakeupAlarm(context: Context) {
            val alarmManager = context.applicationContext.getSystemService(Context.ALARM_SERVICE)
                as? AlarmManager ?: return
            try {
                alarmManager.cancel(buildWakeupPendingIntent(context))
            } catch (_: Throwable) {
                // Ignore if alarm was not scheduled.
            }
        }
    }
}
