package com.smsrelay.app.service

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.smsrelay.app.contracts.BatterySnapshot
import com.smsrelay.app.contracts.DeviceHealthProvider
import com.smsrelay.app.contracts.HealthReport
import com.smsrelay.app.contracts.NetworkSnapshot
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
            val telephonyManager = appContext.getSystemService(Context.TELEPHONY_SERVICE)
                as? TelephonyManager
            val list = subManager.activeSubscriptionInfoList ?: return emptyList()
            list.sortedBy { it.simSlotIndex }.map { info ->
                val number = readPhoneNumberSafely(subManager, info.subscriptionId) ?: run {
                    @Suppress("DEPRECATION")
                    info.number ?: ""
                }
                val simState = readSimStateSafely(telephonyManager, info.simSlotIndex)
                val networkType = readDataNetworkTypeSafely(telephonyManager, info.subscriptionId)
                SimSlotInfo(
                    slotIndex = info.simSlotIndex,
                    subscriptionId = info.subscriptionId,
                    carrierName = info.carrierName?.toString().orEmpty(),
                    displayName = info.displayName?.toString().orEmpty(),
                    number = number,
                    simState = simState,
                    networkType = networkType,
                    active = true
                )
            }
        } catch (_: SecurityException) {
            emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    override fun readBatterySnapshot(): BatterySnapshot = BatteryMonitor.readSnapshot(appContext)

    override fun readNetworkSnapshot(): NetworkSnapshot {
        return try {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE)
                as? ConnectivityManager ?: return NetworkSnapshot()
            val activeNetwork = cm.activeNetwork ?: return NetworkSnapshot()
            val caps = cm.getNetworkCapabilities(activeNetwork) ?: return NetworkSnapshot()
            val connected = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            if (!connected) {
                return NetworkSnapshot(type = "未连接", connected = false)
            }
            val type = when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "蜂窝网络"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "以太网"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
                else -> "其他网络"
            }
            NetworkSnapshot(type = type, connected = true)
        } catch (_: Throwable) {
            NetworkSnapshot(type = "未连接", connected = false)
        }
    }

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

    private fun readSimStateSafely(
        telephonyManager: TelephonyManager?,
        slotIndex: Int
    ): String {
        if (telephonyManager == null || slotIndex < 0) return SimSlotInfo.SIM_STATE_UNKNOWN
        return try {
            mapSimState(telephonyManager.getSimState(slotIndex))
        } catch (_: SecurityException) {
            SimSlotInfo.SIM_STATE_UNKNOWN
        } catch (_: Throwable) {
            SimSlotInfo.SIM_STATE_UNKNOWN
        }
    }

    private fun readDataNetworkTypeSafely(
        telephonyManager: TelephonyManager?,
        subscriptionId: Int
    ): String {
        if (telephonyManager == null) return ""
        return try {
            val subTelephony = telephonyManager.createForSubscriptionId(subscriptionId)
            mapNetworkType(subTelephony.dataNetworkType)
        } catch (_: SecurityException) {
            ""
        } catch (_: Throwable) {
            ""
        }
    }

    companion object {
        internal fun mapSimState(state: Int): String = when (state) {
            TelephonyManager.SIM_STATE_READY -> SimSlotInfo.SIM_STATE_READY
            TelephonyManager.SIM_STATE_ABSENT -> SimSlotInfo.SIM_STATE_ABSENT
            TelephonyManager.SIM_STATE_NOT_READY -> SimSlotInfo.SIM_STATE_NOT_READY
            TelephonyManager.SIM_STATE_PIN_REQUIRED,
            TelephonyManager.SIM_STATE_PUK_REQUIRED,
            TelephonyManager.SIM_STATE_NETWORK_LOCKED,
            TelephonyManager.SIM_STATE_PERM_DISABLED -> SimSlotInfo.SIM_STATE_LOCKED
            TelephonyManager.SIM_STATE_CARD_IO_ERROR,
            TelephonyManager.SIM_STATE_CARD_RESTRICTED -> SimSlotInfo.SIM_STATE_ERROR
            else -> SimSlotInfo.SIM_STATE_UNKNOWN
        }

        @Suppress("DEPRECATION")
        internal fun mapNetworkType(networkType: Int): String = when (networkType) {
            TelephonyManager.NETWORK_TYPE_NR -> "5G"
            TelephonyManager.NETWORK_TYPE_LTE,
            TelephonyManager.NETWORK_TYPE_IWLAN,
            19 -> "4G" // 19 = hidden NETWORK_TYPE_LTE_CA
            TelephonyManager.NETWORK_TYPE_UMTS,
            TelephonyManager.NETWORK_TYPE_EVDO_0,
            TelephonyManager.NETWORK_TYPE_EVDO_A,
            TelephonyManager.NETWORK_TYPE_HSDPA,
            TelephonyManager.NETWORK_TYPE_HSUPA,
            TelephonyManager.NETWORK_TYPE_HSPA,
            TelephonyManager.NETWORK_TYPE_EVDO_B,
            TelephonyManager.NETWORK_TYPE_EHRPD,
            TelephonyManager.NETWORK_TYPE_HSPAP,
            TelephonyManager.NETWORK_TYPE_TD_SCDMA -> "3G"
            TelephonyManager.NETWORK_TYPE_GPRS,
            TelephonyManager.NETWORK_TYPE_EDGE,
            TelephonyManager.NETWORK_TYPE_CDMA,
            TelephonyManager.NETWORK_TYPE_1xRTT,
            TelephonyManager.NETWORK_TYPE_IDEN,
            TelephonyManager.NETWORK_TYPE_GSM -> "2G"
            else -> ""
        }
    }
}
