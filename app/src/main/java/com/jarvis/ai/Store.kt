package com.jarvis.ai

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

internal val india = ZoneId.of("Asia/Kolkata")
internal data class Reminder(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val msg: String,
    val at: Long,
    val daily: String = ""
)

internal object Store {
    internal fun prefs(c: Context) = c.getSharedPreferences("jarrven_prefs", Context.MODE_PRIVATE)
    fun get(c: Context, key: String, default: String = "") = prefs(c).getString(key, default) ?: default
    fun set(c: Context, key: String, value: String) = prefs(c).edit().putString(key, value).apply()
    fun array(c: Context, key: String): JSONArray = runCatching { JSONArray(get(c, key, "[]")) }.getOrElse { JSONArray() }

    fun reminders(c: Context): List<Reminder> {
        val values = array(c, "alarms")
        return (0 until values.length()).mapNotNull { index ->
            val item = values.optJSONObject(index) ?: return@mapNotNull null
            val at = item.optLong("at")
            if (at <= 0L) return@mapNotNull null
            val id = item.optString("id")
            if (id.isBlank()) return@mapNotNull null
            Reminder(id, item.optString("title", "Jarrven reminder"), item.optString("msg"), at, item.optString("daily"))
        }.sortedBy { it.at }
    }

    fun next(time: String, now: Long = System.currentTimeMillis()): Long {
        val date = Instant.ofEpochMilli(now).atZone(india).toLocalDate()
        val today = date.atTime(LocalTime.parse(time)).atZone(india)
        val target = if (today.toInstant().toEpochMilli() > now) today else today.plusDays(1)
        return target.toInstant().toEpochMilli()
    }

    private fun manager(c: Context) = c.getSystemService(AlarmManager::class.java)
    fun exact(c: Context) = Build.VERSION.SDK_INT < 31 || manager(c).canScheduleExactAlarms()

    fun alarmIntent(c: Context, id: String, action: String = "fire") =
        Intent(c, AlarmReceiver::class.java).setAction("com.jarvis.ai.$action")
            .setData(Uri.Builder().scheme("jarrven").authority("reminder").appendPath(id).build())

    fun pending(c: Context, id: String, action: String = "fire"): PendingIntent =
        PendingIntent.getBroadcast(c, 0, alarmIntent(c, id, action), PendingIntent.FLAG_IMMUTABLE)

    @Synchronized
    fun save(c: Context, new: Reminder) {
        replace(c, reminders(c).filter { it.id != new.id } + new)
        schedule(c, new)
    }

    @Synchronized
    fun remove(c: Context, id: String) {
        replace(c, reminders(c).filter { it.id != id })
        manager(c).cancel(pending(c, id))
    }

    private fun replace(c: Context, reminders: List<Reminder>) {
        val data = JSONArray()
        reminders.forEach {
            data.put(JSONObject().put("id", it.id).put("title", it.title).put("msg", it.msg)
                .put("at", it.at).put("daily", it.daily))
        }
        check(prefs(c).edit().putString("alarms", data.toString()).commit())
    }

    @SuppressLint("ScheduleExactAlarm")
    private fun schedule(c: Context, r: Reminder) {
        val alarm = manager(c)
        val intent = pending(c, r.id)
        if (exact(c)) {
            try {
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, intent)
                return
            } catch (_: SecurityException) {
                // Access may change between the check and scheduling.
            }
        }
        alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, intent)
    }

    @Synchronized
    fun restore(c: Context, discardMissed: Boolean = false) {
        val now = System.currentTimeMillis()
        val old = reminders(c)
        val migrated = get(c, "native_reminders_migrated") == "true"
        val restored = old.mapNotNull {
            when {
                it.at > now || (migrated && !discardMissed) -> it
                it.daily.isNotBlank() -> runCatching { it.copy(at = next(it.daily, now)) }.getOrNull()
                else -> null
            }
        }
        if (restored != old) replace(c, restored)
        restored.forEach { schedule(c, it) }
        if (!migrated) {
            old.forEach {
                val legacy = PendingIntent.getBroadcast(c, it.id.hashCode(), Intent(c, AlarmReceiver::class.java),
                    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
                if (legacy != null) manager(c).cancel(legacy)
            }
            set(c, "native_reminders_migrated", "true")
        }
    }

    @Synchronized
    fun takeDue(c: Context, id: String): Reminder? {
        val entry = reminders(c).firstOrNull { it.id == id && it.at <= System.currentTimeMillis() } ?: return null
        if (entry.daily.isBlank()) remove(c, id) else save(c, entry.copy(at = next(entry.daily)))
        return entry
    }

    @Synchronized
    fun recordAlert(c: Context, r: Reminder) {
        val old = array(c, "notification_history")
        val recent = JSONArray().put(JSONObject().put("title", r.title).put("msg", r.msg)
            .put("at", System.currentTimeMillis()))
        for (index in 0 until minOf(old.length(), 99)) recent.put(old.opt(index))
        set(c, "notification_history", recent.toString())
    }

    fun localized(c: Context, english: String, telugu: String) =
        if (get(c, "language", "te") == "te") telugu else english
}
