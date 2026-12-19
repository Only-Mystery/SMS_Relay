package com.smsrelay.app.service

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.util.Log

object WakeLockGuard {
    private const val TAG = "SmsRelay"

    fun acquireTimedWakeLock(
        context: Context,
        tag: String,
        timeoutMs: Long = 35_000L
    ): PowerManager.WakeLock? {
        return try {
            val pm = context.applicationContext.getSystemService(Context.POWER_SERVICE)
                as? PowerManager ?: return null
            pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag).apply {
                setReferenceCounted(false)
                acquire(timeoutMs)
            }
        } catch (t: Throwable) {
            runCatching { Log.w(TAG, "WakeLockGuard failed to acquire WakeLock($tag): ${t.message}") }
            null
        }
    }

    fun acquireWifiLock(
        context: Context,
        tag: String
    ): WifiManager.WifiLock? {
        return try {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE)
                as? WifiManager ?: return null
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiManager.createWifiLock(mode, tag).apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (t: Throwable) {
            runCatching { Log.w(TAG, "WakeLockGuard failed to acquire WifiLock($tag): ${t.message}") }
            null
        }
    }

    fun releaseQuietly(wakeLock: PowerManager.WakeLock?) {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock.release()
            }
        } catch (_: Throwable) {
            // Already released or timed out.
        }
    }

    fun releaseQuietly(wifiLock: WifiManager.WifiLock?) {
        try {
            if (wifiLock?.isHeld == true) {
                wifiLock.release()
            }
        } catch (_: Throwable) {
            // Already released.
        }
    }

    suspend fun <T> withDispatchLocks(
        context: Context?,
        tag: String,
        timeoutMs: Long = 35_000L,
        block: suspend () -> T
    ): T {
        if (context == null) return block()
        val wakeLock = acquireTimedWakeLock(context, tag, timeoutMs)
        val wifiLock = acquireWifiLock(context, "${tag}:Wifi")
        return try {
            block()
        } finally {
            releaseQuietly(wifiLock)
            releaseQuietly(wakeLock)
        }
    }
}
