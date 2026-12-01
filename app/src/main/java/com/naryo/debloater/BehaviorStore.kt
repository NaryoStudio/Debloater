package com.naryo.debloater

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject

internal data class BehaviorEvent(val id: Long, val pkg: String, val op: String, val at: Long,
    val background: Boolean, val denied: Boolean, val retained: Boolean,
    val stateKnown: Boolean = true, val source: String = "snapshot", val kind: String = "noted", val eventKey: String = "")

internal class BehaviorStore(context: Context) : SQLiteOpenHelper(context, "behavior.db", null, 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE events(id INTEGER PRIMARY KEY, pkg TEXT NOT NULL, uid INTEGER NOT NULL, op TEXT NOT NULL, at INTEGER NOT NULL, background INTEGER NOT NULL, denied INTEGER NOT NULL, retained INTEGER NOT NULL, stateKnown INTEGER NOT NULL DEFAULT 1, source TEXT NOT NULL DEFAULT 'snapshot', eventKey TEXT NOT NULL DEFAULT '', kind TEXT NOT NULL DEFAULT 'noted', UNIQUE(pkg,uid,op,at,background,denied,source,eventKey))")
        db.execSQL("CREATE INDEX events_package_time ON events(pkg,at DESC)")
        db.execSQL("CREATE TABLE IF NOT EXISTS coverage(pkg TEXT NOT NULL, at INTEGER NOT NULL, PRIMARY KEY(pkg,at))")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE events RENAME TO events_v1")
            db.execSQL("DROP INDEX IF EXISTS events_package_time")
            onCreate(db)
            db.execSQL("INSERT INTO events(id,pkg,uid,op,at,background,denied,retained) SELECT id,pkg,uid,op,at,background,denied,retained FROM events_v1")
            db.execSQL("DROP TABLE events_v1")
        }
    }
    fun importSnapshot(name: String, text: String, started: Long) {
        val root = JSONObject(text)
        val rows = root.getJSONArray("events")
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            for (i in 0 until rows.length()) {
                val e = rows.getJSONObject(i)
                require(e.getString("pkg") == name)
                val at = e.getLong("at")
                if (at < now - RETENTION || at > now + 60_000) continue
                if (e.optString("source") == "live") {
                    require(e.getString("eventKey").length in 3..100)
                    db.execSQL("INSERT OR IGNORE INTO events(pkg,uid,op,at,background,denied,retained,stateKnown,source,eventKey,kind) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                        arrayOf(name, e.getInt("uid"), e.getString("op"), at, 0,
                            if(e.getBoolean("denied")) 1 else 0, 0, 0, "live", e.getString("eventKey"), e.optString("kind","noted")))
                } else db.execSQL("INSERT OR IGNORE INTO events(pkg,uid,op,at,background,denied,retained) VALUES(?,?,?,?,?,?,?)",
                    arrayOf(name, e.getInt("uid"), e.getString("op"), at,
                        if(e.getBoolean("background")) 1 else 0, if(e.getBoolean("denied")) 1 else 0, if(e.optBoolean("retained", at < started)) 1 else 0))
            }
            db.execSQL("INSERT OR IGNORE INTO coverage VALUES(?,?)", arrayOf(name, now))
            db.execSQL("DELETE FROM events WHERE at < ?", arrayOf(now - RETENTION))
            db.execSQL("DELETE FROM coverage WHERE at < ?", arrayOf(now - RETENTION))
            db.execSQL("DELETE FROM events WHERE id IN (SELECT id FROM events ORDER BY at DESC LIMIT -1 OFFSET 50000)")
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    fun events(name: String, from: Long): List<BehaviorEvent> {
        writableDatabase.delete("events", "at < ?", arrayOf((System.currentTimeMillis() - RETENTION).toString()))
        writableDatabase.delete("coverage", "at < ?", arrayOf((System.currentTimeMillis() - RETENTION).toString()))
        val out = ArrayList<BehaviorEvent>()
        readableDatabase.rawQuery("SELECT id,pkg,op,at,background,denied,retained,stateKnown,source,kind,eventKey FROM events WHERE pkg=? AND at>=? ORDER BY at DESC LIMIT 5000", arrayOf(name, maxOf(from, System.currentTimeMillis() - RETENTION).toString())).use { c ->
            while(c.moveToNext()) out += BehaviorEvent(c.getLong(0),c.getString(1),c.getString(2),c.getLong(3),c.getInt(4)!=0,c.getInt(5)!=0,c.getInt(6)!=0,c.getInt(7)!=0,c.getString(8),c.getString(9),c.getString(10))
        }
        return out
    }
    fun coverage(name: String, from: Long): Int = readableDatabase.rawQuery(
        "SELECT COUNT(*) FROM coverage WHERE pkg=? AND at>=?", arrayOf(name, from.toString())).use { it.moveToFirst(); it.getInt(0) }
    fun clear(name: String) {
        writableDatabase.beginTransaction()
        try {
            writableDatabase.delete("events", "pkg=?", arrayOf(name))
            writableDatabase.delete("coverage", "pkg=?", arrayOf(name))
            writableDatabase.setTransactionSuccessful()
        } finally { writableDatabase.endTransaction() }
    }
    companion object { const val RETENTION = 30L * 24 * 60 * 60 * 1000 }
}

internal object BehaviorCategories {
    fun key(op: String): String = when (op.removePrefix("android:")) {
        "fine_location", "coarse_location", "gps", "monitor_location", "monitor_high_power_location" -> "location"
        "camera" -> "camera"
        "record_audio", "record_audio_hotword", "phone_call_microphone" -> "microphone"
        "read_clipboard", "write_clipboard" -> "clipboard"
        "read_contacts", "write_contacts", "get_accounts" -> "contacts"
        "read_sms", "receive_sms", "send_sms", "receive_mms", "receive_wap_push" -> "messages"
        "read_call_log", "write_call_log", "call_phone", "read_phone_state", "read_phone_numbers" -> "phone"
        "read_calendar", "write_calendar" -> "calendar"
        "read_external_storage", "write_external_storage", "read_media_images", "read_media_video", "read_media_audio", "manage_external_storage" -> "files"
        "body_sensors", "activity_recognition" -> "sensors"
        "wifi_scan", "bluetooth_scan", "nearby_wifi_devices" -> "nearby"
        else -> "other"
    }
    fun description(context: Context, key: String): String = context.getString(when(key) {
        "location" -> R.string.behavior_explain_location
        "camera" -> R.string.behavior_explain_camera
        "microphone" -> R.string.behavior_explain_microphone
        "clipboard" -> R.string.behavior_explain_clipboard
        "contacts" -> R.string.behavior_explain_contacts
        "messages" -> R.string.behavior_explain_messages
        "phone" -> R.string.behavior_explain_phone
        "calendar" -> R.string.behavior_explain_calendar
        "files" -> R.string.behavior_explain_files
        "sensors" -> R.string.behavior_explain_sensors
        "nearby" -> R.string.behavior_explain_nearby
        else -> R.string.behavior_explain_other
    })
    fun title(context: Context, key: String): String = context.getString(when(key) {
        "location" -> R.string.behavior_location
        "camera" -> R.string.behavior_camera
        "microphone" -> R.string.behavior_microphone
        "clipboard" -> R.string.behavior_clipboard
        "contacts" -> R.string.behavior_contacts
        "messages" -> R.string.behavior_messages
        "phone" -> R.string.behavior_phone
        "calendar" -> R.string.behavior_calendar
        "files" -> R.string.behavior_files
        "sensors" -> R.string.behavior_sensors
        "nearby" -> R.string.behavior_nearby
        else -> R.string.behavior_other
    })
}
