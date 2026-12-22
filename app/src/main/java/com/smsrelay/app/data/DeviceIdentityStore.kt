package com.smsrelay.app.data

import android.content.Context
import java.util.UUID

/**
 * Persists a stable per-install device UUID in a dedicated SharedPreferences file,
 * intentionally excluded from JSON config export/import so migrating config between
 * phones never duplicates deviceId.
 */
class DeviceIdentityStore(context: Context) {

    private val appContext = context.applicationContext
    private val lock = Any()

    @Volatile
    private var cachedDeviceId: String? = null

    fun getOrCreateDeviceId(): String {
        cachedDeviceId?.let { return it }
        synchronized(lock) {
            cachedDeviceId?.let { return it }
            val resolved = try {
                val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val existing = prefs.getString(KEY_DEVICE_ID, null)?.trim().orEmpty()
                if (existing.isNotEmpty()) {
                    existing
                } else {
                    val generated = UUID.randomUUID().toString()
                    prefs.edit().putString(KEY_DEVICE_ID, generated).apply()
                    generated
                }
            } catch (_: Throwable) {
                UUID.randomUUID().toString()
            }
            cachedDeviceId = resolved
            return resolved
        }
    }

    companion object {
        const val PREFS_NAME = "smsrelay_device_identity"
        private const val KEY_DEVICE_ID = "device_id"
    }
}
