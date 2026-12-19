package com.smsrelay.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.provider.Telephony
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.smsrelay.app.AppContainerHolder
import com.smsrelay.app.R
import com.smsrelay.app.contracts.RelayStats
import com.smsrelay.app.model.AppSettings
import com.smsrelay.app.receiver.SmsReceiver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
    private var batteryMonitor: BatteryMonitor? = null
    private var dynamicSmsReceiver: SmsReceiver? = null
    private var smsContentObserver: SmsContentObserver? = null

    override fun onCreate() {
        super.onCreate()
        _isServiceRunning.value = true
        ensureNotificationChannel()
        startForegroundInternal(buildNotification(RelayStats(), AppSettings()))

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

        observeStatsForNotification()
        Log.i(TAG, "RelayForegroundService started with dynamic SmsReceiver + SmsContentObserver")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val repo = AppContainerHolder.instance?.repository
        val notification = buildNotification(
            stats = repo?.stats?.value ?: RelayStats(),
            settings = repo?.settings?.value ?: AppSettings()
        )
        startForegroundInternal(notification)
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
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
        _isServiceRunning.value = false
        super.onDestroy()
    }

    private fun observeStatsForNotification() {
        val repo = AppContainerHolder.instance?.repository ?: return
        serviceScope.launch {
            combine(repo.stats, repo.settings) { stats, settings ->
                stats to settings
            }.collect { (stats, settings) ->
                updateNotification(buildNotification(stats, settings))
            }
        }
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
        val text = "已启用 ${stats.enabledChannelCount} 个通道 · 今日已转发 ${stats.todayTotal} 条"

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
        const val CHANNEL_ID = "relay_service_channel"
        const val CHANNEL_NAME = "后台转发监听"
        const val CHANNEL_DESCRIPTION = "保持信递在后台稳定监听短信、来电与电量事件"
        const val NOTIFICATION_ID = 1001
        const val ACTION_STOP = "com.smsrelay.app.action.STOP_SERVICE"
        private const val MAIN_ACTIVITY_CLASS = "com.smsrelay.app.MainActivity"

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
                appContext.stopService(Intent(appContext, RelayForegroundService::class.java))
            } catch (_: Exception) {
                // Ignore if service cannot be stopped.
            }
        }
    }
}
