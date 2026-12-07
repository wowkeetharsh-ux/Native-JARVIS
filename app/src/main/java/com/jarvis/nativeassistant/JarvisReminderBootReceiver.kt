package com.jarvis.nativeassistant

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class JarvisReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val store = JarvisFeatureStore(context)
        store.pendingReminders().forEach { item ->
            JarvisReminderManager.scheduleExisting(context, item.first, item.second.first, item.second.second)
        }
    }
}
