package com.jarvis.nativeassistant

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import java.util.Calendar

internal object JarvisReminderManager {
    data class Parsed(val title: String, val atMillis: Long)

    fun parse(text: String, now: Long = System.currentTimeMillis()): Parsed? {
        val relative = Regex("(?:in|after)\\s+(\\d{1,4})\\s*(minutes?|mins?|hours?|hrs?)|(\\d{1,4})\\s*(मिनट|घंटे)\\s*में")
            .find(text, 0) 
        if (relative != null) {
            val n = (relative.groupValues[1].ifBlank { relative.groupValues[3] }).toLongOrNull() ?: return null
            val unit = relative.groupValues[2].ifBlank { relative.groupValues[4] }
            val multiplier = if (unit.startsWith("h", true) || unit.contains("घंट")) 3_600_000L else 60_000L
            val title = text.replace(relative.value, "").replace(Regex("(?i)remind me|reminder|yaad dilana|याद दिलाना|रिमाइंडर"), "").trim()
            return Parsed(title.ifBlank { "JARVIS Reminder" }, now + n * multiplier)
        }
        val tomorrow = Regex("(?:tomorrow|kal|कल)\\s+(?:at|ko|को)?\\s*(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?", RegexOption.IGNORE_CASE).find(text)
        if (tomorrow != null) {
            val hourRaw = tomorrow.groupValues[1].toIntOrNull() ?: return null
            val minute = tomorrow.groupValues[2].toIntOrNull() ?: 0
            val meridiem = tomorrow.groupValues[3].lowercase()
            val hour = when (meridiem) { "pm" -> if (hourRaw == 12) 12 else hourRaw + 12; "am" -> if (hourRaw == 12) 0 else hourRaw; else -> hourRaw }
            if (hour !in 0..23 || minute !in 0..59) return null
            val calendar = Calendar.getInstance().apply {
                timeInMillis = now
                add(Calendar.DAY_OF_YEAR, 1)
                set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }
            val title = text.replace(tomorrow.value, "").replace(Regex("(?i)remind me|reminder|yaad dilana|याद दिलाना|रिमाइंडर"), "").trim()
            return Parsed(title.ifBlank { "JARVIS Reminder" }, calendar.timeInMillis)
        }
        return null
    }

    fun schedule(context: Context, store: JarvisFeatureStore, title: String, atMillis: Long): Long {
        val id = store.addReminder(title, atMillis)
        scheduleExisting(context, id, title, atMillis)
        return id
    }

    fun scheduleExisting(context: Context, id: Long, title: String, atMillis: Long) {
        if (atMillis <= System.currentTimeMillis()) return
        val intent = Intent(context, JarvisReminderReceiver::class.java).putExtra("reminder_id", id).putExtra("title", title)
        val pending = PendingIntent.getBroadcast(context, id.toInt(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        try {
            if (android.os.Build.VERSION.SDK_INT >= 31 && !alarm.canScheduleExactAlarms()) {
                alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pending)
            } else if (android.os.Build.VERSION.SDK_INT >= 23) {
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pending)
            } else {
                alarm.setExact(AlarmManager.RTC_WAKEUP, atMillis, pending)
            }
        } catch (error: SecurityException) {
            android.util.Log.w("JarvisReminderManager", "Exact reminder access was revoked; using inexact alarm", error)
            runCatching { alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pending) }
                .onFailure { android.util.Log.e("JarvisReminderManager", "Inexact reminder scheduling failed", it) }
        } catch (error: Exception) {
            android.util.Log.e("JarvisReminderManager", "Reminder scheduling failed", error)
        }
    }
}
