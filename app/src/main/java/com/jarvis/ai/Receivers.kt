package com.jarvis.ai

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

internal object Alerts {
    private const val icon = android.R.drawable.ic_popup_reminder

    private fun channel(c: Context): String {
        val sound = Store.get(c, "alert_sound", "true") == "true"
        val vibrate = Store.get(c, "vibration", "true") == "true"
        val id = if (sound && vibrate) "jarrven_alerts" else "jarrven_alerts_v2_" + sound + "_" + vibrate
        if (Build.VERSION.SDK_INT < 26) return id
        val ring = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val channel = NotificationChannel(id, "Jarrven reminders", NotificationManager.IMPORTANCE_HIGH).apply {
            enableVibration(vibrate)
            setSound(if (sound) ring else null, AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION).build())
        }
        c.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        return id
    }

    fun allowed(c: Context): Boolean {
        if (!NotificationManagerCompat.from(c).areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT < 26) return true
        return c.getSystemService(NotificationManager::class.java).getNotificationChannel(channel(c))?.importance !=
            NotificationManager.IMPORTANCE_NONE
    }

    private fun open(c: Context) = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java)
        .putExtra("screen", "Planner").addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun action(c: Context, r: Reminder, name: String): PendingIntent =
        PendingIntent.getBroadcast(c, 0, Store.alarmIntent(c, r.id, name)
            .putExtra("title", r.title).putExtra("msg", r.msg),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun post(c: Context, r: Reminder) {
        Store.recordAlert(c, r)
        if (!allowed(c)) return
        val builder = NotificationCompat.Builder(c, channel(c)).setSmallIcon(icon)
            .setContentTitle(r.title).setContentText(r.msg).setStyle(NotificationCompat.BigTextStyle().bigText(r.msg))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setContentIntent(open(c)).setAutoCancel(true)
            .addAction(0, Store.localized(c, "Snooze 10 min", "10 నిమిషాలు వాయిదా"), action(c, r, "snooze"))
            .addAction(0, Store.localized(c, "Done", "పూర్తయింది"), action(c, r, "done"))
            .addAction(0, Store.localized(c, "Dismiss", "మూసివేయి"), action(c, r, "dismiss"))
        if (Build.VERSION.SDK_INT < 26) {
            builder.setPriority(NotificationCompat.PRIORITY_HIGH)
            if (Store.get(c, "alert_sound", "true") == "true") {
                builder.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))
            }
            if (Store.get(c, "vibration", "true") == "true") {
                builder.setVibrate(longArrayOf(0, 250, 150, 250))
            }
        }
        try {
            c.getSystemService(NotificationManager::class.java).notify(r.id, 1, builder.build())
        } catch (_: SecurityException) {
            return
        }
        if (Store.get(c, "spoken_alerts", "true") == "true" && r.msg.isNotBlank()) {
            try {
                ContextCompat.startForegroundService(c, Intent(c, ReminderSpeechService::class.java)
                    .putExtra("speech", r.msg))
            } catch (_: IllegalStateException) {
                Store.set(c, "alert_voice_error", "Android blocked background speech for this reminder.")
            } catch (_: SecurityException) {
                Store.set(c, "alert_voice_error", "Android denied background speech for this reminder.")
            }
        }
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        val id = intent.data?.lastPathSegment ?: return
        when (intent.action?.substringAfterLast('.')) {
            "fire" -> Store.takeDue(c, id)?.let { Alerts.post(c, it) }
            "snooze", "done", "dismiss" -> {
                c.getSystemService(NotificationManager::class.java).cancel(id, 1)
                if (intent.action?.endsWith(".snooze") == true) {
                    Store.save(c, Reminder(title = intent.getStringExtra("title").orEmpty(),
                        msg = intent.getStringExtra("msg").orEmpty(), at = System.currentTimeMillis() + 600_000L))
                }
                if (intent.action?.endsWith(".done") == true) {
                    Store.set(c, "last_completed_reminder", intent.getStringExtra("title").orEmpty())
                }
            }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> Store.restore(c, discardMissed = true)
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED" -> Store.restore(c)
        }
    }
}

class ReminderSpeechService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var speech: Speech? = null
    private val pending = ArrayDeque<String>()
    private var playing = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val channel = "jarrven_spoken_reminder_playback"
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(channel, "Spoken reminder playback", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val stop = PendingIntent.getService(this, 1, Intent(this, ReminderSpeechService::class.java).setAction("stop"),
            PendingIntent.FLAG_IMMUTABLE)
        startForeground(2102, NotificationCompat.Builder(this, channel).setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("Jarrven is reading a reminder").setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .addAction(0, "Stop", stop).setOngoing(true).build())
        if (intent?.action == "stop") {
            stopSelf()
            return START_NOT_STICKY
        }
        intent?.getStringExtra("speech")?.takeIf { it.isNotBlank() }?.let { pending.addLast(it) }
        if (!playing) next()
        return START_NOT_STICKY
    }

    private fun next() {
        handler.removeCallbacksAndMessages(null)
        val message = pending.removeFirstOrNull() ?: run { stopSelf(); return }
        if (speech == null) {
            speech = Speech(this, AudioAttributes.USAGE_ALARM) { value ->
                if (value != "Starting voice…" && value != "Speaking") {
                    Store.set(this, "alert_voice_error", if (value == "Ready") "" else value)
                    handler.post { next() }
                }
            }
        }
        playing = true
        handler.postDelayed({
            speech?.stop(false)
            Store.set(this, "alert_voice_error", "Android voice playback timed out.")
            next()
        }, 45_000)
        speech?.speak(message)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        speech?.close()
        super.onDestroy()
    }
}
