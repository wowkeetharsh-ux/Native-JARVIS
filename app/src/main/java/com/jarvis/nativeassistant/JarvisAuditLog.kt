package com.jarvis.nativeassistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object JarvisAuditLog {
    private const val PREFS = "jarvis_security_audit"
    private const val KEY = "events"
    private const val MAX_EVENTS = 100
    data class Event(val timestamp: Long, val action: String, val result: String)

    fun record(context: Context, action: String, result: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = runCatching { JSONArray(prefs.getString(KEY, "[]")) }.getOrDefault(JSONArray())
        val next = JSONArray()
        val start = (current.length() - MAX_EVENTS + 1).coerceAtLeast(0)
        for (i in start until current.length()) current.optJSONObject(i)?.let { next.put(it) }
        next.put(JSONObject().put("timestamp", System.currentTimeMillis()).put("action", action.take(80)).put("result", result.take(100)))
        prefs.edit().putString(KEY, next.toString()).apply()
    }

    fun events(context: Context): List<Event> {
        val array = runCatching {
            JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]"))
        }.getOrDefault(JSONArray())
        return (0 until array.length()).mapNotNull { index ->
            array.optJSONObject(index)?.let {
                Event(it.optLong("timestamp"), it.optString("action"), it.optString("result"))
            }
        }.reversed()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }

    fun format(event: Event): String {
        val date = SimpleDateFormat("dd MMM, hh:mm:ss a", Locale.getDefault()).format(Date(event.timestamp))
        return date + " • " + event.action + " • " + event.result
    }
}
