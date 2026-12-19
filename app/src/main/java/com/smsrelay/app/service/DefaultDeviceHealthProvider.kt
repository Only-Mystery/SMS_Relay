package com.smsrelay.app.service

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.telephony.SubscriptionManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.smsrelay.app.contracts.BatterySnapshot
import com.smsrelay.app.contracts.DeviceHealthProvider
import com.smsrelay.app.contracts.HealthReport
import com.smsrelay.app.contracts.PermissionStatus
import com.smsrelay.app.contracts.SimSlotInfo

class DefaultDeviceHealthProvider(
    context: Context
) : DeviceHealthProvider {

    private val appContext = context.applicationContext

    override fun checkHealth(): HealthReport {
        val notificationsEnabled = try {
            NotificationManagerCompat.from(appContext).areNotificationsEnabled()
        } catch (_: Exception) {
            true
        }

        val permissions = buildList {
            add(
                PermissionStatus(
                    key = Manifest.permission.RECEIVE_SMS,
                    label = "接收短信",
                    description = "监听并实时捕获新收到的短信与验证码",
                    granted = isGranted(Manifest.permission.RECEIVE_SMS),
                    required = true
                )
            )
            add(
                PermissionStatus(
                    key = Manifest.permission.READ_SMS,
                    label = "读取短信",
                    description = "读取完整长短信内容与发送方信息",
                    granted = isGranted(Manifest.permission.READ_SMS),
                    required = true
                )
            )
            add(
                PermissionStatus(
                    key = Manifest.permission.READ_PHONE_STATE,
                    label = "读取电话与卡槽状态",
                    description = "识别双卡 SIM 1 / SIM 2 归属及监听来电/未接来电",
                    granted = isGranted(Manifest.permission.READ_PHONE_STATE),
                    required = true
                )
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(
                    PermissionStatus(
                        key = Manifest.permission.POST_NOTIFICATIONS,
                        label = "通知权限",
                        description = "展示后台常驻监听状态通知，防止系统回收",
                        granted = isGranted(Manifest.permission.POST_NOTIFICATIONS),
                        required = true
                    )
                )
            } else {
                add(
                    PermissionStatus(
                        key = Manifest.permission.POST_NOTIFICATIONS,
                        label = "通知权限",
                        description = "展示后台常驻监听状态通知，防止系统回收",
                        granted = notificationsEnabled,
                        required = false
                    )
                )
            }
        }

        val ignoringBattery = try {
            val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isIgnoringBatteryOptimizations(appContext.packageName) ?: false
        } catch (_: Exception) {
            false
        }

        val manufacturer = Build.MANUFACTURER ?: ""
        val brand = Build.BRAND ?: ""
        val isHuaweiOrHonor = manufacturer.contains("huawei", ignoreCase = true) ||
            manufacturer.contains("honor", ignoreCase = true) ||
            brand.contains("huawei", ignoreCase = true) ||
            brand.contains("honor", ignoreCase = true)

        return HealthReport(
            permissions = permissions,
            ignoringBatteryOptimizations = ignoringBattery,
            notificationsEnabled = notificationsEnabled,
            serviceRunning = RelayForegroundService.isServiceRunning.value,
            simSlots = readSimSlots(),
            battery = readBatterySnapshot(),
            isHuaweiOrHonor = isHuaweiOrHonor,
            manufacturer = manufacturer,
            model = Build.MODEL ?: "",
            androidVersion = "Android ${Build.VERSION.RELEASE ?: ""} (API ${Build.VERSION.SDK_INT})",
            notificationListenerEnabled = isNotificationListenerEnabled(),
            isPowerSaveMode = isDeviceInPowerSaveMode()
        )
    }

    private fun isDeviceInPowerSaveMode(): Boolean {
        return try {
            val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val androidPowerSave = pm?.isPowerSaveMode ?: false
            val huaweiPowerSave = Settings.System.getInt(
                appContext.contentResolver,
                "power_saving_on",
                0
            ) == 1
            androidPowerSave || huaweiPowerSave
        } catch (_: Exception) {
            false
        }
    }

    private fun isNotificationListenerEnabled(): Boolean {
        return try {
            val flat = Settings.Secure.getString(
                appContext.contentResolver,
                "enabled_notification_listeners"
            ).orEmpty()
            if (flat.isBlank()) return false
            val pkg = appContext.packageName
            flat.split(":").any { entry ->
                val component = ComponentName.unflattenFromString(entry)
                component?.packageName == pkg || entry.contains(pkg)
            }
        } catch (_: Exception) {
            false
        }
    }

    override fun readSimSlots(): List<SimSlotInfo> {
        if (!isGranted(Manifest.permission.READ_PHONE_STATE)) {
            return emptyList()
        }
        return try {
            val subManager = appContext.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE)
                as? SubscriptionManager ?: return emptyList()
            val list = subManager.activeSubscriptionInfoList ?: return emptyList()
            list.sortedBy { it.simSlotIndex }.map { info ->
                val number = readPhoneNumberSafely(subManager, info.subscriptionId) ?: run {
                    @Suppress("DEPRECATION")
                    info.number ?: ""
                }
                SimSlotInfo(
                    slotIndex = info.simSlotIndex,
                    subscriptionId = info.subscriptionId,
                    carrierName = info.carrierName?.toString().orEmpty(),
                    displayName = info.displayName?.toString().orEmpty(),
                    number = number
                )
            }
        } catch (_: SecurityException) {
            emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    override fun readBatterySnapshot(): BatterySnapshot = BatteryMonitor.readSnapshot(appContext)

    override fun openHuaweiStartupManager(context: Context): Boolean {
        val candidates = listOf(
            ComponentName(
                "com.huawei.systemmanager",
                "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"
            ),
            ComponentName(
                "com.huawei.systemmanager",
                "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity"
            ),
            ComponentName(
                "com.huawei.systemmanager",
                "com.huawei.systemmanager.optimize.process.ProtectActivity"
            ),
            ComponentName(
                "com.huawei.systemmanager",
                "com.huawei.systemmanager.power.ui.HwPowerManagerActivity"
            ),
            ComponentName(
                "com.hihonor.systemmanager",
                "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"
            ),
            ComponentName(
                "com.hihonor.systemmanager",
                "com.hihonor.systemmanager.appcontrol.activity.StartupAppControlActivity"
            )
        )

        for (component in candidates) {
            val intent = Intent().apply {
                this.component = component
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (tryStartActivity(context, intent)) {
                return true
            }
        }

        return openAppDetailsSettings(context)
    }

    override fun openBatteryOptimizationSettings(context: Context): Boolean {
        val directIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (tryStartActivity(context, directIntent)) return true

        val listIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (tryStartActivity(context, listIntent)) return true

        return openAppDetailsSettings(context)
    }

    override fun openNotificationListenerSettings(context: Context): Boolean {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (tryStartActivity(context, intent)) return true

        return openAppDetailsSettings(context)
    }

    override fun openPowerSettings(context: Context): Boolean {
        val candidates = listOf(
            Intent().apply {
                component = ComponentName(
                    "com.huawei.systemmanager",
                    "com.huawei.systemmanager.power.ui.HwPowerManagerActivity"
                )
            },
            Intent().apply {
                component = ComponentName(
                    "com.hihonor.systemmanager",
                    "com.hihonor.systemmanager.power.ui.HwPowerManagerActivity"
                )
            },
            Intent(Intent.ACTION_POWER_USAGE_SUMMARY),
            Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
        )
        for (intent in candidates) {
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (tryStartActivity(context, intent)) return true
        }
        return openAppDetailsSettings(context)
    }

    private fun openAppDetailsSettings(context: Context): Boolean {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return tryStartActivity(context, intent)
    }

    private fun tryStartActivity(context: Context, intent: Intent): Boolean {
        return try {
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun isGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(appContext, permission) == PackageManager.PERMISSION_GRANTED

    private fun readPhoneNumberSafely(
        subManager: SubscriptionManager,
        subscriptionId: Int
    ): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        return try {
            subManager.getPhoneNumber(subscriptionId)
        } catch (_: SecurityException) {
            null
        } catch (_: Exception) {
            null
        }
    }
}
