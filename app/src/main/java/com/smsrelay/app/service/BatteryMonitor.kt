package com.smsrelay.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import com.smsrelay.app.contracts.BatterySnapshot
import com.smsrelay.app.model.AppSettings
import com.smsrelay.app.model.EventType
import com.smsrelay.app.model.RelayEvent
import java.util.UUID

class BatteryMonitor(
    private val settingsProvider: () -> AppSettings,
    private val onBatteryEvent: (RelayEvent) -> Unit
) {
    private var registered = false
    private var lowBatteryAlertSent = false
    private var lastLowAlertAt = 0L
    private var lastChargingState: Boolean? = null
    private var lastPowerEventAt = 0L

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val now = System.currentTimeMillis()
            val settings = settingsProvider()
            when (intent.action) {
                Intent.ACTION_BATTERY_CHANGED -> handleBatteryChanged(intent, settings, now)
                Intent.ACTION_POWER_CONNECTED -> handlePowerStateChanged(
                    context = context,
                    charging = true,
                    settings = settings,
                    now = now
                )
                Intent.ACTION_POWER_DISCONNECTED -> handlePowerStateChanged(
                    context = context,
                    charging = false,
                    settings = settings,
                    now = now
                )
            }
        }
    }

    fun register(context: Context) {
        if (registered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        try {
            ContextCompat.registerReceiver(
                context.applicationContext,
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            registered = true
        } catch (_: Exception) {
            registered = false
        }
    }

    fun unregister(context: Context) {
        if (!registered) return
        try {
            context.applicationContext.unregisterReceiver(receiver)
        } catch (_: Exception) {
            // Receiver already unregistered.
        } finally {
            registered = false
        }
    }

    private fun handleBatteryChanged(intent: Intent, settings: AppSettings, now: Long) {
        val snapshot = parseBatteryIntent(intent, now)
        if (snapshot.levelPercent < 0) return

        // Track initial charging state silently without emitting a spurious event on startup.
        if (lastChargingState == null) {
            lastChargingState = snapshot.isCharging
        }

        val threshold = settings.lowBatteryThreshold.coerceIn(5, 50)
        val resetLevel = (threshold + HYSTERESIS_OFFSET).coerceAtMost(100)

        if (snapshot.isCharging || snapshot.levelPercent >= resetLevel) {
            lowBatteryAlertSent = false
        }

        if (!snapshot.isCharging && snapshot.levelPercent <= threshold) {
            val cooldownElapsed = now - lastLowAlertAt >= LOW_BATTERY_COOLDOWN_MS
            if (!lowBatteryAlertSent && cooldownElapsed) {
                lowBatteryAlertSent = true
                lastLowAlertAt = now
                onBatteryEvent(
                    RelayEvent(
                        id = UUID.randomUUID().toString(),
                        type = EventType.BATTERY_LOW,
                        title = "低电量提醒 (${snapshot.levelPercent}%)",
                        content = "当前设备电量仅剩 ${snapshot.levelPercent}%，低于提醒阈值 ${threshold}%，请及时充电。",
                        sender = "系统电量",
                        timestamp = now,
                        deviceAlias = settings.deviceAlias,
                        batteryLevel = snapshot.levelPercent
                    )
                )
            }
        }
    }

    private fun handlePowerStateChanged(
        context: Context,
        charging: Boolean,
        settings: AppSettings,
        now: Long
    ) {
        if (lastChargingState == charging) return
        if (now - lastPowerEventAt < POWER_EVENT_COOLDOWN_MS) return

        lastChargingState = charging
        lastPowerEventAt = now

        val snapshot = readSnapshot(context)
        val type = if (charging) EventType.BATTERY_CHARGING else EventType.BATTERY_DISCHARGING
        val sourceText = snapshot.chargingSource.takeIf { it.isNotBlank() }?.let { "（$it）" } ?: ""
        val title = if (charging) {
            "开始充电 (${snapshot.levelPercent}%)"
        } else {
            "停止充电 (${snapshot.levelPercent}%)"
        }
        val content = if (charging) {
            "设备已连接电源$sourceText，当前电量 ${snapshot.levelPercent}%。"
        } else {
            "设备已断开电源，当前电量 ${snapshot.levelPercent}%。"
        }

        if (charging) {
            lowBatteryAlertSent = false
        }

        onBatteryEvent(
            RelayEvent(
                id = UUID.randomUUID().toString(),
                type = type,
                title = title,
                content = content,
                sender = "系统电源",
                timestamp = now,
                deviceAlias = settings.deviceAlias,
                batteryLevel = snapshot.levelPercent.takeIf { it >= 0 }
            )
        )
    }

    companion object {
        const val HYSTERESIS_OFFSET = 5
        const val LOW_BATTERY_COOLDOWN_MS = 30 * 60 * 1000L
        const val POWER_EVENT_COOLDOWN_MS = 5_000L

        fun readSnapshot(context: Context): BatterySnapshot {
            val intent = try {
                context.applicationContext.registerReceiver(
                    null,
                    IntentFilter(Intent.ACTION_BATTERY_CHANGED)
                )
            } catch (_: Exception) {
                null
            }
            return if (intent != null) {
                parseBatteryIntent(intent, System.currentTimeMillis())
            } else {
                BatterySnapshot(levelPercent = -1, isCharging = false)
            }
        }

        internal fun parseBatteryIntent(intent: Intent, now: Long): BatterySnapshot {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            val percent = if (level >= 0 && scale > 0) {
                ((level * 100f) / scale.toFloat()).toInt().coerceIn(0, 100)
            } else {
                -1
            }

            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
            val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL ||
                plugged != 0

            val source = when (plugged) {
                BatteryManager.BATTERY_PLUGGED_AC -> "AC 充电器"
                BatteryManager.BATTERY_PLUGGED_USB -> "USB"
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> "无线充电"
                else -> ""
            }

            val rawTemp = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            val tempC = if (rawTemp != Int.MIN_VALUE && rawTemp > -1000 && rawTemp < 1500) {
                rawTemp / 10f
            } else {
                null
            }

            return BatterySnapshot(
                levelPercent = percent,
                isCharging = isCharging,
                chargingSource = source,
                temperatureCelsius = tempC,
                updatedAt = now
            )
        }
    }
}
