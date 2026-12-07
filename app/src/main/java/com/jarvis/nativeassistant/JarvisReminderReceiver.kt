package com.jarvis.nativeassistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

class JarvisReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra("reminder_id", -1L)
        val title = intent.getStringExtra("title").orEmpty().ifBlank { "JARVIS Reminder" }
        if (id > 0) JarvisFeatureStore(context).completeReminder(id)
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
            NotificationChannel("jarvis_memory_reminders", "JARVIS reminders", NotificationManager.IMPORTANCE_HIGH)
        )
        val notification = Notification.Builder(context, "jarvis_memory_reminders")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("JARVIS Reminder")
            .setContentText(title)
            .setAutoCancel(true)
            .build()
        manager.notify((id % Int.MAX_VALUE).toInt(), notification)
    }
}
