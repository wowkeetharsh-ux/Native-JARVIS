package com.jarvis.nativeassistant

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal object JarvisTaskScheduler {
    private const val STORE_FILE = "jarvis_tasks.json"
    const val ACTION_FIRE = "com.jarvis.nativeassistant.ACTION_TASK_TIMER"
    const val EXTRA_TASK_ID = "task_id"
    const val EXTRA_COUNTDOWN = "countdown"

    data class TaskItem(
        val id: Int,
        val title: String,
        val createdAt: Long,
        val endsAt: Long,
        val durationSeconds: Long,
        val audioPath: String,
        val countdown: Boolean,
        val completed: Boolean = false
    )

    fun all(context: Context): List<TaskItem> = load(context).sortedByDescending { it.createdAt }

    fun active(context: Context): List<TaskItem> = all(context).filter { !it.completed }

    fun completed(context: Context): List<TaskItem> = all(context).filter { it.completed }

    fun create(
        context: Context,
        title: String,
        durationSeconds: Long,
        audioPath: String = "",
        countdown: Boolean = true
    ): TaskItem {
        require(durationSeconds in 1..(7L * 24L * 60L * 60L)) { "Timer must be between 1 second and 7 days." }
        val now = System.currentTimeMillis()
        val defaultAudio = context.getSharedPreferences(
            TaskCenterActivity.TASK_PREFS, Context.MODE_PRIVATE
        ).getString(TaskCenterActivity.PREF_DEFAULT_AUDIO, "").orEmpty()
        val item = TaskItem(
            id = (System.nanoTime() and 0x7fffffff).toInt(),
            title = title.trim().ifBlank { "Voice Timer" }.take(80),
            createdAt = now,
            endsAt = now + durationSeconds * 1000L,
            durationSeconds = durationSeconds,
            audioPath = audioPath.ifBlank { defaultAudio },
            countdown = countdown
        )
        val tasks = load(context).toMutableList()
        tasks.removeAll { it.id == item.id }
        tasks.add(item)
        save(context, tasks.takeLast(100))
        schedule(context, item)
        return item
    }

    fun cancel(context: Context, id: Int): TaskItem? {
        val item = load(context).firstOrNull { it.id == id && !it.completed } ?: return null
        cancelPending(context, id)
        save(context, load(context).filterNot { it.id == id })
        return item
    }

    fun markCompleted(context: Context, id: Int) {
        val tasks = load(context)
        save(context, tasks.map { if (it.id == id) it.copy(completed = true) else it })
        cancelPending(context, id)
    }

    fun rescheduleAll(context: Context) {
        load(context).filter { !it.completed && it.endsAt > System.currentTimeMillis() }
            .forEach { schedule(context, it) }
    }

    private fun schedule(context: Context, item: TaskItem) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val now = System.currentTimeMillis()
        val countdownAt = item.endsAt - 10_000L
        val useCountdown = item.countdown && item.durationSeconds > 10L && countdownAt > now
        val triggerAt = if (useCountdown) countdownAt else item.endsAt
        val intent = Intent(context, JarvisTaskReceiver::class.java)
            .setAction(ACTION_FIRE)
            .putExtra(EXTRA_TASK_ID, item.id)
            .putExtra(EXTRA_COUNTDOWN, useCountdown)
        val pending = PendingIntent.getBroadcast(
            context, item.id, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()) {
                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
                } else {
                    alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
                }
            } else {
                alarmManager.setExact(AlarmManager.RTC_WAKEUP, triggerAt, pending)
            }
        } catch (_: SecurityException) {
            try { alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending) }
            catch (_: Exception) { /* Task remains saved for the next schedule restore. */ }
        }
    }

    private fun cancelPending(context: Context, id: Int) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(context, JarvisTaskReceiver::class.java).setAction(ACTION_FIRE)
        val pending = PendingIntent.getBroadcast(
            context, id, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        manager.cancel(pending)
        pending.cancel()
    }

    private fun load(context: Context): List<TaskItem> {
        val file = File(context.filesDir, STORE_FILE)
        if (!file.isFile) return emptyList()
        return try {
            val array = JSONArray(file.readText())
            (0 until array.length()).mapNotNull { index ->
                val row = array.optJSONObject(index) ?: return@mapNotNull null
                val id = row.optInt("id", -1)
                val title = row.optString("title", "").trim()
                val created = row.optLong("createdAt", 0L)
                val ends = row.optLong("endsAt", 0L)
                val duration = row.optLong("durationSeconds", 0L)
                if (id < 0 || title.isBlank() || created <= 0L || ends <= 0L || duration <= 0L) null
                else TaskItem(
                    id, title, created, ends, duration,
                    row.optString("audioPath", ""),
                    row.optBoolean("countdown", true),
                    row.optBoolean("completed", false)
                )
            }
        } catch (_: Exception) { emptyList() }
    }

    private fun save(context: Context, items: List<TaskItem>) {
        val array = JSONArray()
        items.forEach { item ->
            array.put(JSONObject()
                .put("id", item.id)
                .put("title", item.title)
                .put("createdAt", item.createdAt)
                .put("endsAt", item.endsAt)
                .put("durationSeconds", item.durationSeconds)
                .put("audioPath", item.audioPath)
                .put("countdown", item.countdown)
                .put("completed", item.completed))
        }
        val destination = File(context.filesDir, STORE_FILE)
        val temporary = File(context.filesDir, "$STORE_FILE.tmp")
        temporary.writeText(array.toString())
        if (destination.exists()) destination.delete()
        if (!temporary.renameTo(destination)) {
            temporary.copyTo(destination, overwrite = true)
            temporary.delete()
        }
    }
}

class JarvisTaskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != JarvisTaskScheduler.ACTION_FIRE) return
        val id = intent.getIntExtra(JarvisTaskScheduler.EXTRA_TASK_ID, -1)
        if (id < 0) return
        val task = JarvisTaskScheduler.active(context).firstOrNull { it.id == id } ?: return
        val countdown = intent.getBooleanExtra(JarvisTaskScheduler.EXTRA_COUNTDOWN, false)
        val play = Intent(context, JarvisTaskTimerService::class.java)
            .setAction(if (countdown) JarvisTaskTimerService.ACTION_COUNTDOWN else JarvisTaskTimerService.ACTION_COMPLETE)
            .putExtra(JarvisTaskTimerService.EXTRA_TASK_ID, task.id)
            .putExtra(JarvisTaskTimerService.EXTRA_TASK_TITLE, task.title)
            .putExtra(JarvisTaskTimerService.EXTRA_AUDIO_PATH, task.audioPath)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(play)
            else context.startService(play)
        } catch (error: Exception) {
            android.util.Log.e("JarvisTaskReceiver", "Could not start task completion service; posting fallback notification", error)
            runCatching {
                val manager = context.getSystemService(android.app.NotificationManager::class.java)
                val channelId = "jarvis_task_timer_fallback_v1"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    manager?.createNotificationChannel(
                        android.app.NotificationChannel(
                            channelId, "JARVIS task timer fallback alerts",
                            android.app.NotificationManager.IMPORTANCE_HIGH
                        ).apply { enableVibration(true) }
                    )
                }
                val open = PendingIntent.getActivity(
                    context, task.id xor 0x55AA,
                    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                    android.app.Notification.Builder(context, channelId)
                else @Suppress("DEPRECATION") android.app.Notification.Builder(context)
                manager?.notify(task.id, builder
                    .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                    .setContentTitle("JARVIS • Task complete")
                    .setContentText(task.title + " • Timer finished")
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .setDefaults(android.app.Notification.DEFAULT_ALL)
                    .setCategory(android.app.Notification.CATEGORY_ALARM)
                    .build())
            }.onFailure { android.util.Log.e("JarvisTaskReceiver", "Fallback task notification failed", it) }
            JarvisTaskScheduler.markCompleted(context, task.id)
        }
    }
}

class JarvisTaskBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> {
                JarvisTaskScheduler.rescheduleAll(context)
            }
        }
    }
}
