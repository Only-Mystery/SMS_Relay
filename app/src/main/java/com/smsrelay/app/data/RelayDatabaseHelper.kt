package com.smsrelay.app.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.smsrelay.app.model.AppSettings
import com.smsrelay.app.model.ChannelConfig
import com.smsrelay.app.model.ChannelType
import com.smsrelay.app.model.DeliveryStatus
import com.smsrelay.app.model.EventType
import com.smsrelay.app.model.ForwardLog
import com.smsrelay.app.model.ForwardRule
import com.smsrelay.app.model.MatchField
import com.smsrelay.app.model.MatchMode
import com.smsrelay.app.model.RelayEvent
import org.json.JSONObject

class RelayDatabaseHelper(
    context: Context
) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_CHANNELS (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                type TEXT NOT NULL,
                enabled INTEGER NOT NULL,
                payload_json TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                last_test_success INTEGER,
                last_test_latency_ms INTEGER,
                last_test_message TEXT,
                last_test_at INTEGER
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_RULES (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                enabled INTEGER NOT NULL,
                event_types_json TEXT NOT NULL,
                sim_slot_filter INTEGER NOT NULL,
                match_mode TEXT NOT NULL,
                match_field TEXT NOT NULL,
                pattern TEXT NOT NULL,
                is_regex INTEGER NOT NULL,
                target_channel_ids_json TEXT NOT NULL,
                priority INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_LOGS (
                id TEXT PRIMARY KEY,
                event_id TEXT NOT NULL,
                event_type TEXT NOT NULL,
                title TEXT NOT NULL,
                content TEXT NOT NULL,
                sender TEXT NOT NULL,
                sim_slot INTEGER NOT NULL,
                sim_label TEXT NOT NULL,
                otp_code TEXT,
                event_timestamp INTEGER NOT NULL,
                device_alias TEXT NOT NULL,
                battery_level INTEGER,
                matched_rule_names_json TEXT NOT NULL,
                deliveries_json TEXT NOT NULL,
                overall_status TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_logs_created_at ON $TABLE_LOGS(created_at DESC)"
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_APP_SETTINGS (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Future schema migrations go here.
    }

    fun getAllChannels(): List<ChannelConfig> {
        val list = mutableListOf<ChannelConfig>()
        readableDatabase.query(
            TABLE_CHANNELS,
            null,
            null,
            null,
            null,
            null,
            "created_at ASC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(cursor.toChannelConfig())
            }
        }
        return list
    }

    fun upsertChannel(channel: ChannelConfig) {
        val values = channel.toContentValues()
        writableDatabase.insertWithOnConflict(
            TABLE_CHANNELS,
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    fun upsertChannelsBatch(channels: List<ChannelConfig>) {
        if (channels.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            channels.forEach { channel ->
                db.insertWithOnConflict(
                    TABLE_CHANNELS,
                    null,
                    channel.toContentValues(),
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun deleteChannel(channelId: String) {
        writableDatabase.delete(TABLE_CHANNELS, "id = ?", arrayOf(channelId))
    }

    fun updateChannelEnabled(channelId: String, enabled: Boolean) {
        val values = ContentValues().apply {
            put("enabled", if (enabled) 1 else 0)
        }
        writableDatabase.update(TABLE_CHANNELS, values, "id = ?", arrayOf(channelId))
    }

    fun updateChannelTestResult(
        channelId: String,
        success: Boolean,
        latencyMs: Long,
        message: String?,
        testedAt: Long
    ) {
        val values = ContentValues().apply {
            put("last_test_success", if (success) 1 else 0)
            put("last_test_latency_ms", latencyMs)
            if (message != null) put("last_test_message", message) else putNull("last_test_message")
            put("last_test_at", testedAt)
        }
        writableDatabase.update(TABLE_CHANNELS, values, "id = ?", arrayOf(channelId))
    }

    fun getAllRules(): List<ForwardRule> {
        val list = mutableListOf<ForwardRule>()
        readableDatabase.query(
            TABLE_RULES,
            null,
            null,
            null,
            null,
            null,
            "priority DESC, name ASC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(cursor.toForwardRule())
            }
        }
        return list
    }

    fun upsertRule(rule: ForwardRule) {
        writableDatabase.insertWithOnConflict(
            TABLE_RULES,
            null,
            rule.toContentValues(),
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    fun upsertRulesBatch(rules: List<ForwardRule>) {
        if (rules.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            rules.forEach { rule ->
                db.insertWithOnConflict(
                    TABLE_RULES,
                    null,
                    rule.toContentValues(),
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun deleteRule(ruleId: String) {
        writableDatabase.delete(TABLE_RULES, "id = ?", arrayOf(ruleId))
    }

    fun updateRuleEnabled(ruleId: String, enabled: Boolean) {
        val values = ContentValues().apply {
            put("enabled", if (enabled) 1 else 0)
        }
        writableDatabase.update(TABLE_RULES, values, "id = ?", arrayOf(ruleId))
    }

    fun getRecentLogs(limit: Int = MAX_LOG_COUNT): List<ForwardLog> {
        val list = mutableListOf<ForwardLog>()
        readableDatabase.query(
            TABLE_LOGS,
            null,
            null,
            null,
            null,
            null,
            "created_at DESC",
            limit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(cursor.toForwardLog())
            }
        }
        return list
    }

    fun getLogById(logId: String): ForwardLog? {
        readableDatabase.query(
            TABLE_LOGS,
            null,
            "id = ?",
            arrayOf(logId),
            null,
            null,
            null,
            "1"
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.toForwardLog() else null
        }
    }

    fun upsertLog(log: ForwardLog) {
        writableDatabase.insertWithOnConflict(
            TABLE_LOGS,
            null,
            log.toContentValues(),
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    fun pruneLogsBeyond(maxCount: Int = MAX_LOG_COUNT) {
        writableDatabase.execSQL(
            """
            DELETE FROM $TABLE_LOGS
            WHERE id NOT IN (
                SELECT id FROM $TABLE_LOGS
                ORDER BY created_at DESC
                LIMIT ?
            )
            """.trimIndent(),
            arrayOf(maxCount)
        )
    }

    fun clearLogs() {
        writableDatabase.delete(TABLE_LOGS, null, null)
    }

    fun getSettings(): AppSettings? {
        readableDatabase.query(
            TABLE_APP_SETTINGS,
            arrayOf("value"),
            "key = ?",
            arrayOf(KEY_SETTINGS_JSON),
            null,
            null,
            null,
            "1"
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            val raw = cursor.getString(0) ?: return null
            return try {
                ConfigJsonCodec.decodeSettings(JSONObject(raw))
            } catch (_: Exception) {
                null
            }
        }
    }

    fun saveSettings(settings: AppSettings) {
        val values = ContentValues().apply {
            put("key", KEY_SETTINGS_JSON)
            put("value", ConfigJsonCodec.encodeSettings(settings).toString())
        }
        writableDatabase.insertWithOnConflict(
            TABLE_APP_SETTINGS,
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    private fun ChannelConfig.toContentValues(): ContentValues = ContentValues().apply {
        put("id", id)
        put("name", name)
        put("type", type.name)
        put("enabled", if (enabled) 1 else 0)
        put("payload_json", ConfigJsonCodec.encodePayload(payload))
        put("created_at", createdAt)
        if (lastTestSuccess != null) {
            put("last_test_success", if (lastTestSuccess == true) 1 else 0)
        } else {
            putNull("last_test_success")
        }
        if (lastTestLatencyMs != null) {
            put("last_test_latency_ms", lastTestLatencyMs)
        } else {
            putNull("last_test_latency_ms")
        }
        if (lastTestMessage != null) {
            put("last_test_message", lastTestMessage)
        } else {
            putNull("last_test_message")
        }
        if (lastTestAt != null) {
            put("last_test_at", lastTestAt)
        } else {
            putNull("last_test_at")
        }
    }

    private fun ForwardRule.toContentValues(): ContentValues = ContentValues().apply {
        put("id", id)
        put("name", name)
        put("enabled", if (enabled) 1 else 0)
        put("event_types_json", ConfigJsonCodec.encodeEventTypes(eventTypes))
        put("sim_slot_filter", simSlotFilter)
        put("match_mode", matchMode.name)
        put("match_field", matchField.name)
        put("pattern", pattern)
        put("is_regex", if (isRegex) 1 else 0)
        put("target_channel_ids_json", ConfigJsonCodec.encodeStringCollection(targetChannelIds))
        put("priority", priority)
    }

    private fun ForwardLog.toContentValues(): ContentValues = ContentValues().apply {
        put("id", id)
        put("event_id", event.id)
        put("event_type", event.type.name)
        put("title", event.title)
        put("content", event.content)
        put("sender", event.sender)
        put("sim_slot", event.simSlot)
        put("sim_label", event.simLabel)
        if (event.otpCode != null) put("otp_code", event.otpCode) else putNull("otp_code")
        put("event_timestamp", event.timestamp)
        put("device_alias", event.deviceAlias)
        if (event.batteryLevel != null) put("battery_level", event.batteryLevel) else putNull("battery_level")
        put("matched_rule_names_json", ConfigJsonCodec.encodeStringCollection(matchedRuleNames))
        put("deliveries_json", ConfigJsonCodec.encodeDeliveries(deliveries))
        put("overall_status", overallStatus.name)
        put("created_at", createdAt)
    }

    private fun Cursor.toChannelConfig(): ChannelConfig {
        val type = ChannelType.fromNameOrDefault(getString(getColumnIndexOrThrow("type")))
        val payloadJson = getString(getColumnIndexOrThrow("payload_json")) ?: "{}"
        val payload = try {
            ConfigJsonCodec.decodePayload(type, payloadJson)
        } catch (_: Exception) {
            ConfigJsonCodec.decodePayload(type, "{}")
        }
        val testSuccessIdx = getColumnIndexOrThrow("last_test_success")
        val testLatencyIdx = getColumnIndexOrThrow("last_test_latency_ms")
        val testMsgIdx = getColumnIndexOrThrow("last_test_message")
        val testAtIdx = getColumnIndexOrThrow("last_test_at")
        return ChannelConfig(
            id = getString(getColumnIndexOrThrow("id")),
            name = getString(getColumnIndexOrThrow("name")),
            type = type,
            enabled = getInt(getColumnIndexOrThrow("enabled")) != 0,
            payload = payload,
            createdAt = getLong(getColumnIndexOrThrow("created_at")),
            lastTestSuccess = if (isNull(testSuccessIdx)) null else getInt(testSuccessIdx) != 0,
            lastTestLatencyMs = if (isNull(testLatencyIdx)) null else getLong(testLatencyIdx),
            lastTestMessage = if (isNull(testMsgIdx)) null else getString(testMsgIdx),
            lastTestAt = if (isNull(testAtIdx)) null else getLong(testAtIdx)
        )
    }

    private fun Cursor.toForwardRule(): ForwardRule = ForwardRule(
        id = getString(getColumnIndexOrThrow("id")),
        name = getString(getColumnIndexOrThrow("name")),
        enabled = getInt(getColumnIndexOrThrow("enabled")) != 0,
        eventTypes = ConfigJsonCodec.decodeEventTypes(
            getString(getColumnIndexOrThrow("event_types_json")) ?: ""
        ),
        simSlotFilter = getInt(getColumnIndexOrThrow("sim_slot_filter")),
        matchMode = MatchMode.fromNameOrDefault(getString(getColumnIndexOrThrow("match_mode"))),
        matchField = MatchField.fromNameOrDefault(getString(getColumnIndexOrThrow("match_field"))),
        pattern = getString(getColumnIndexOrThrow("pattern")) ?: "",
        isRegex = getInt(getColumnIndexOrThrow("is_regex")) != 0,
        targetChannelIds = ConfigJsonCodec.decodeStringSet(
            getString(getColumnIndexOrThrow("target_channel_ids_json")) ?: ""
        ),
        priority = getInt(getColumnIndexOrThrow("priority"))
    )

    private fun Cursor.toForwardLog(): ForwardLog {
        val otpIdx = getColumnIndexOrThrow("otp_code")
        val batteryIdx = getColumnIndexOrThrow("battery_level")
        val event = RelayEvent(
            id = getString(getColumnIndexOrThrow("event_id")),
            type = EventType.fromNameOrDefault(getString(getColumnIndexOrThrow("event_type"))),
            title = getString(getColumnIndexOrThrow("title")) ?: "",
            content = getString(getColumnIndexOrThrow("content")) ?: "",
            sender = getString(getColumnIndexOrThrow("sender")) ?: "",
            simSlot = getInt(getColumnIndexOrThrow("sim_slot")),
            simLabel = getString(getColumnIndexOrThrow("sim_label")) ?: "",
            otpCode = if (isNull(otpIdx)) null else getString(otpIdx),
            timestamp = getLong(getColumnIndexOrThrow("event_timestamp")),
            deviceAlias = getString(getColumnIndexOrThrow("device_alias")) ?: "",
            batteryLevel = if (isNull(batteryIdx)) null else getInt(batteryIdx)
        )
        return ForwardLog(
            id = getString(getColumnIndexOrThrow("id")),
            event = event,
            matchedRuleNames = ConfigJsonCodec.decodeStringList(
                getString(getColumnIndexOrThrow("matched_rule_names_json")) ?: ""
            ),
            deliveries = ConfigJsonCodec.decodeDeliveries(
                getString(getColumnIndexOrThrow("deliveries_json")) ?: ""
            ),
            overallStatus = DeliveryStatus.fromNameOrDefault(
                getString(getColumnIndexOrThrow("overall_status"))
            ),
            createdAt = getLong(getColumnIndexOrThrow("created_at"))
        )
    }

    companion object {
        const val DB_NAME = "sms_relay.db"
        const val DB_VERSION = 1
        const val MAX_LOG_COUNT = 500

        private const val TABLE_CHANNELS = "channels"
        private const val TABLE_RULES = "rules"
        private const val TABLE_LOGS = "logs"
        private const val TABLE_APP_SETTINGS = "app_settings"
        private const val KEY_SETTINGS_JSON = "settings_json"
    }
}
