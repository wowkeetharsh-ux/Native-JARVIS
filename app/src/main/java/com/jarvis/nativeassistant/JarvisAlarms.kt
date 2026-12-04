package com.jarvis.nativeassistant

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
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
        val daily: Boolean
    )

    fun canScheduleExact(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val manager = context.getSystemService(AlarmManager::class.java) ?: return false
        return manager.canScheduleExactAlarms()
    }

    fun add(context: Context, atMillis: Long, message: String, daily: Boolean): Int {
        val id = (System.currentTimeMillis() and 0x7fffffff).toInt()
        val items = load(context).toMutableList()
        items.add(AlarmItem(id, atMillis, message.trim(), daily))
        save(context, items)
        if (canScheduleExact(context)) scheduleOne(context, items.last())
        return id
    }

    fun all(context: Context): List<AlarmItem> = load(context).sortedBy { it.atMillis }

    fun scheduleAll(context: Context): Boolean {
        if (!canScheduleExact(context)) return false
        load(context).filter { it.atMillis > System.currentTimeMillis() }
            .forEach { scheduleOne(context, it) }
        return true
    }

    fun clearAll(context: Context) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        load(context).forEach { item ->
            manager.cancel(operation(context, item.id))
        }
        save(context, emptyList())
    }

    fun fire(context: Context, id: Int): String? {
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
            if (canScheduleExact(context)) scheduleOne(context, updated)
        } else {
            items.removeAt(index)
            save(context, items)
        }
        return item.message
    }

    private fun scheduleOne(context: Context, item: AlarmItem) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        if (!canScheduleExact(context)) return
        val showIntent = PendingIntent.getActivity(
            context, item.id xor 0x13579, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        manager.setAlarmClock(
            AlarmManager.AlarmClockInfo(item.atMillis, showIntent),
            operation(context, item.id)
        )
    }

    private fun operation(context: Context, id: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context, id,
            Intent(context, JarvisAlarmReceiver::class.java)
                .setAction(ACTION_FIRE)
                .putExtra(EXTRA_ID, id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun load(context: Context): List<AlarmItem> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_ITEMS, "[]")
            ?: "[]"
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val obj = array.optJSONObject(index) ?: return@mapNotNull null
                val id = obj.optInt("id", -1)
                val at = obj.optLong("at", 0L)
                val message = obj.optString("message", "").trim()
                if (id < 0 || at <= 0L || message.isBlank()) null
                else AlarmItem(id, at, message, obj.optBoolean("daily", false))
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
                .put("daily", item.daily))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_ITEMS, array.toString()).apply()
    }
}

class JarvisAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != JarvisAlarmScheduler.ACTION_FIRE) return
        val id = intent.getIntExtra(JarvisAlarmScheduler.EXTRA_ID, -1)
        if (id < 0) return
        val message = JarvisAlarmScheduler.fire(context, id) ?: return
        val play = Intent(context, JarvisAlarmPlaybackService::class.java)
            .setAction(JarvisAlarmPlaybackService.ACTION_SPEAK)
            .putExtra(JarvisAlarmPlaybackService.EXTRA_MESSAGE, message)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(play)
            else context.startService(play)
        } catch (_: Exception) {
            val notification = android.app.Notification.Builder(context, JarvisAlarmPlaybackService.CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("JARVIS Alarm")
                .setContentText(message)
                .setAutoCancel(true)
                .build()
            val manager = context.getSystemService(android.app.NotificationManager::class.java)
            manager?.notify(id, notification)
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