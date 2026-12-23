package com.jarvis.nativeassistant

import android.content.Context
import org.json.JSONObject
import java.util.UUID

internal object JarvisSubscriptionManager {
    private const val PREFS = "jarvis_premium_subscription"
    private const val DEVICE_ID = "installation_id"
    private const val ACTIVE = "active"
    private const val PLAN = "plan"
    private const val EXPIRY = "expires_at_epoch_ms"
    private const val LIFETIME = "lifetime"

    fun deviceId(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = prefs.getString(DEVICE_ID, "").orEmpty()
        if (saved.isNotBlank()) return saved
        val created = UUID.randomUUID().toString()
        prefs.edit().putString(DEVICE_ID, created).commit()
        return created
    }

    fun isPremium(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(ACTIVE, false)) return false
        if (prefs.getBoolean(LIFETIME, false)) return true
        return prefs.getLong(EXPIRY, 0L) > System.currentTimeMillis()
    }

    fun plan(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(PLAN, "").orEmpty()

    fun expiresAt(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(EXPIRY, 0L)

    fun applyServerStatus(context: Context, json: JSONObject) {
        val active = json.optBoolean("active", false)
        val plan = json.optString("plan", "")
        val lifetime = json.optBoolean("lifetime", false)
        val expiry = if (json.isNull("expiresAtEpochMs")) 0L else json.optLong("expiresAtEpochMs", 0L)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(ACTIVE, active)
            .putString(PLAN, if (active) plan else "")
            .putBoolean(LIFETIME, active && lifetime)
            .putLong(EXPIRY, if (active) expiry else 0L)
            .apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(ACTIVE, false).remove(PLAN).remove(EXPIRY).putBoolean(LIFETIME, false).apply()
    }
}
