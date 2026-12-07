package com.jarvis.nativeassistant

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.app.usage.UsageEvents
import android.content.Context
import android.content.Intent
import android.os.Process
import android.provider.Settings

/** UsageStats-based daily app limit calculations; requires user-granted Usage Access. */
internal class JarvisFocusController(private val context: Context, private val store: JarvisFeatureStore) {
    fun hasUsageAccess(): Boolean {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (android.os.Build.VERSION.SDK_INT >= 29) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun usageToday(packageName: String): Long {
        if (!hasUsageAccess()) return 0L
        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val start = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        return manager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, now)
            .filter { it.packageName == packageName }.sumOf { it.totalTimeInForeground }
    }

    fun exceeded(packageName: String): Boolean {
        val rule = store.focusRules().firstOrNull { it.packageName == packageName && it.enabled } ?: return false
        return usageToday(packageName) >= rule.dailyLimitMinutes * 60_000L
    }


    fun foregroundPackage(): String? {
        if (!hasUsageAccess()) return null
        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val startOfDay = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        val events = manager.queryEvents(startOfDay, System.currentTimeMillis())
        val event = UsageEvents.Event()
        var latest: String? = null
        var latestTime = 0L
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND ||
                event.eventType == UsageEvents.Event.ACTIVITY_RESUMED) {
                if (event.timeStamp >= latestTime) {
                    latestTime = event.timeStamp
                    latest = event.packageName
                }
            } else if ((event.eventType == UsageEvents.Event.MOVE_TO_BACKGROUND ||
                event.eventType == UsageEvents.Event.ACTIVITY_PAUSED) && event.packageName == latest &&
                event.timeStamp >= latestTime) {
                latestTime = event.timeStamp
                latest = null
            }
        }
        return latest
    }

    fun shouldNudge(): Boolean {
        val settings = context.getSharedPreferences("jarvis_focus_policy", Context.MODE_PRIVATE)
        if (settings.getLong("snooze_until", 0L) > System.currentTimeMillis()) return false
        val now = System.currentTimeMillis()
        val recent = settings.getString("nudge_times", "").orEmpty().split(",")
            .mapNotNull { it.toLongOrNull() }.filter { now - it < 60 * 60 * 1000L }
        return recent.size < settings.getInt("max_nudges_per_hour", 2).coerceIn(0, 12)
    }

    fun recordNudge() {
        val settings = context.getSharedPreferences("jarvis_focus_policy", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val recent = settings.getString("nudge_times", "").orEmpty().split(",")
            .mapNotNull { it.toLongOrNull() }.filter { now - it < 60 * 60 * 1000L }
        settings.edit().putString("nudge_times", (recent + now).joinToString(",")).apply()
    }

    fun snooze(minutes: Int = 30) {
        context.getSharedPreferences("jarvis_focus_policy", Context.MODE_PRIVATE).edit()
            .putLong("snooze_until", System.currentTimeMillis() + minutes.coerceIn(5, 240) * 60_000L).apply()
    }

    fun setHourlyNudgeLimit(limit: Int) {
        context.getSharedPreferences("jarvis_focus_policy", Context.MODE_PRIVATE).edit()
            .putInt("max_nudges_per_hour", limit.coerceIn(0, 12)).apply()
    }

    fun openUsageAccessSettings() {
        context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
