package com.jarvis.nativeassistant

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

internal object JarvisAlarmScheduler {
    private const val PREFS = "jarvis_custom_alarms"
    private const val KEY_ITEMS = "items"
    const val ACTION_FIRE = "com.jarvis.nativeassistant.ACTION_CUSTOM_ALARM"
    const val EXTRA_ID = "alarm_id"

    data class AlarmItem(
        val id: Int,
        val atMillis: Long,
        val message: String,
        val daily: Boolean,
        val audioPath: String = ""
    ) {
        val isAudio: Boolean get() = audioPath.isNotBlank()
    }

    fun canScheduleExact(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val manager = context.getSystemService(AlarmManager::class.java) ?: return false
        return manager.canScheduleExactAlarms()
    }

    fun add(context: Context, atMillis: Long, message: String, daily: Boolean, audioPath: String = ""): Int {
        val items = load(context).toMutableList()
        var id = (System.nanoTime() and 0x7fffffff).toInt()
        while (id < 0 || items.any { it.id == id }) id = (id + 1) and 0x7fffffff
        val item = AlarmItem(id, atMillis, message.trim(), daily, audioPath)
        items.add(item)
        save(context, items)
        // Even without exact-alarm access, keep a best-effort inexact alarm scheduled.
        scheduleOne(context, item)
        return id
    }

    fun all(context: Context): List<AlarmItem> = load(context).sortedBy { it.atMillis }

    fun remove(context: Context, id: Int): AlarmItem? {
        val items = load(context).toMutableList()
        val removed = items.firstOrNull { it.id == id } ?: return null
        getManager(context)?.cancel(operation(context, id))
        items.removeAll { it.id == id }
        save(context, items)
        return removed
    }

    fun scheduleAll(context: Context): Boolean {
        val exactAllowed = canScheduleExact(context)
        load(context).filter { it.atMillis > System.currentTimeMillis() }
            .forEach { scheduleOne(context, it) }
        return exactAllowed
    }

    fun clearAll(context: Context): List<AlarmItem> {
        val manager = getManager(context)
        val items = load(context)
        items.forEach { manager?.cancel(operation(context, it.id)) }
        save(context, emptyList())
        return items
    }

    fun fire(context: Context, id: Int): AlarmItem? {
        val items = load(context).toMutableList()
        val index = items.indexOfFirst { it.id == id }
        if (index < 0) return null
        val item = items[index]
        if (item.daily) {
            val next = Calendar.getInstance().apply {
                timeInMillis = item.atMillis
                do { add(Calendar.DAY_OF_YEAR, 1) } while (timeInMillis <= System.currentTimeMillis())
            }
            val updated = item.copy(atMillis = next.timeInMillis)
            items[index] = updated
            save(context, items)
            scheduleOne(context, updated)
        } else {
            items.removeAt(index)
            save(context, items)
        }
        return item
    }

    private fun scheduleOne(context: Context, item: AlarmItem) {
        val manager = getManager(context) ?: return
        val showIntent = PendingIntent.getActivity(
            context, item.id xor 0x13579, Intent(context, AlarmCenterActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val pending = operation(context, item.id)
        try {
            if (canScheduleExact(context)) {
                manager.setAlarmClock(AlarmManager.AlarmClockInfo(item.atMillis, showIntent), pending)
            } else {
                // Best-effort fallback: Android may delay this without Alarms & reminders access.
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.atMillis, pending)
            }
        } catch (error: SecurityException) {
            android.util.Log.w("JarvisAlarmScheduler", "Exact alarm access changed while scheduling; using inexact fallback", error)
            runCatching { manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.atMillis, pending) }
                .onFailure { android.util.Log.e("JarvisAlarmScheduler", "Inexact alarm fallback also failed", it) }
        } catch (error: Exception) {
            android.util.Log.e("JarvisAlarmScheduler", "Alarm could not be scheduled", error)
        }
    }

    private fun operation(context: Context, id: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context, id,
            Intent(context, JarvisAlarmReceiver::class.java)
                .setAction(ACTION_FIRE)
                .putExtra(EXTRA_ID, id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun getManager(context: Context): AlarmManager? =
        context.getSystemService(AlarmManager::class.java)

    private fun load(context: Context): List<AlarmItem> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_ITEMS, "[]") ?: "[]"
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val obj = array.optJSONObject(index) ?: return@mapNotNull null
                val id = obj.optInt("id", -1)
                val at = obj.optLong("at", 0L)
                val message = obj.optString("message", "").trim()
                val audioPath = obj.optString("audioPath", "")
                if (id < 0 || at <= 0L || (message.isBlank() && audioPath.isBlank())) null
                else AlarmItem(id, at, message, obj.optBoolean("daily", false), audioPath)
            }
        } catch (_: Exception) { emptyList() }
    }

    private fun save(context: Context, items: List<AlarmItem>) {
        val array = JSONArray()
        items.forEach { item ->
            array.put(JSONObject()
                .put("id", item.id)
                .put("at", item.atMillis)
                .put("message", item.message)
                .put("daily", item.daily)
                .put("audioPath", item.audioPath))
        }
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_ITEMS, array.toString()).commit()
        if (!saved) android.util.Log.e("JarvisAlarmScheduler", "Alarm list could not be committed to disk")
    }
}

class JarvisAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != JarvisAlarmScheduler.ACTION_FIRE) return
        val id = intent.getIntExtra(JarvisAlarmScheduler.EXTRA_ID, -1)
        if (id < 0) return
        val item = JarvisAlarmScheduler.fire(context, id) ?: return
        // Publish alarm context for the playback notification and a later user-initiated voice reply.
        context.getSharedPreferences(JarvisAlarmPlaybackService.ALARM_PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(JarvisAlarmPlaybackService.PREF_ACTIVE, true)
            .putString(JarvisAlarmPlaybackService.PREF_MESSAGE, item.message)
            .apply()

        // Android 14+ forbids creating a microphone foreground service from this background
        // alarm receiver. The exact-alarm exemption permits the alarm playback service, but
        // it does NOT grant while-in-use microphone access. Only message a voice service that
        // is already foreground in this same process; never launch a new microphone FGS here.
        if (JarvisService.isRunningInCurrentProcess()) {
            val voice = Intent(context, JarvisService::class.java)
                .setAction(JarvisService.ACTION_ALARM_SESSION)
                .putExtra(JarvisService.EXTRA_ALARM_CONTEXT, item.message)
            try {
                context.startService(voice)
            } catch (error: Exception) {
                android.util.Log.w("JarvisAlarmReceiver", "Could not notify the already-running voice core about the alarm", error)
            }
        } else {
            android.util.Log.i("JarvisAlarmReceiver", "Voice core is not active; keeping alarm playback independent. Tap VOICE REPLY to start listening.")
        }

        val play = Intent(context, JarvisAlarmPlaybackService::class.java)
            .setAction(JarvisAlarmPlaybackService.ACTION_SPEAK)
            .putExtra(JarvisAlarmPlaybackService.EXTRA_MESSAGE, item.message)
            .putExtra(JarvisAlarmPlaybackService.EXTRA_AUDIO_PATH, item.audioPath)
            .putExtra(JarvisAlarmPlaybackService.EXTRA_DELETE_AUDIO, !item.daily && item.audioPath.isNotBlank())
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(play)
            else context.startService(play)
        } catch (error: Exception) {
            android.util.Log.e("JarvisAlarmReceiver", "Alarm playback service could not start", error)
            runCatching {
                val manager = context.getSystemService(android.app.NotificationManager::class.java)
                val fallbackChannel = "jarvis_custom_alarm_fallback_v2"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val alarmUri = android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_ALARM)
                        ?: android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION)
                    val attributes = android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_ALARM)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                    manager?.createNotificationChannel(
                        android.app.NotificationChannel(
                            fallbackChannel,
                            "JARVIS alarm fallback",
                            android.app.NotificationManager.IMPORTANCE_HIGH
                        ).apply {
                            setSound(alarmUri, attributes)
                            enableVibration(true)
                        }
                    )
                }
                val reply = PendingIntent.getActivity(
                    context, id xor 0x2468,
                    Intent(context, MainActivity::class.java)
                        .putExtra(MainActivity.EXTRA_AUTO_START_VOICE_FROM_ALARM, true)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                    android.app.Notification.Builder(context, fallbackChannel)
                else @Suppress("DEPRECATION") android.app.Notification.Builder(context)
                val notification = builder
                    .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                    .setContentTitle("JARVIS Alarm")
                    .setContentText(item.message.ifBlank { "आपका audio alarm बजने का समय हो गया है।" })
                    .setContentIntent(reply)
                    .setAutoCancel(true)
                    .addAction(android.R.drawable.ic_btn_speak_now, "VOICE REPLY", reply)
                    .setCategory(android.app.Notification.CATEGORY_ALARM)
                    .build()
                manager?.notify(id, notification)
            }.onFailure { android.util.Log.e("JarvisAlarmReceiver", "Fallback alarm notification failed", it) }
        }
    }
}

class JarvisAlarmBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> {
                JarvisAlarmScheduler.scheduleAll(context)
            }
        }
    }
}