package com.jarvis.nativeassistant

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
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
            .firstOrNull { it.packageName == packageName }?.totalTimeInForeground ?: 0L
    }

    fun exceeded(packageName: String): Boolean {
        val rule = store.focusRules().firstOrNull { it.packageName == packageName && it.enabled } ?: return false
        return usageToday(packageName) >= rule.dailyLimitMinutes * 60_000L
    }

    fun openUsageAccessSettings() {
        context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
