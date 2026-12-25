package com.jarvis.nativeassistant

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Checks GitHub for a newer version, then opens the public JARVIS Store.
 * The app never downloads or installs APK packages itself.
 */
internal object JarvisUpdateManager {
    private const val PREFS = "jarvis_app_updates"
    private const val KEY_LAST_CHECK = "last_check_at"
    private const val CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L
    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/wowkeetharsh-ux/Native-JARVIS/releases/latest"
    private const val STORE_URL = "https://jarvis-ai-backend-us.onrender.com/store"

    private data class ReleaseInfo(val version: String, val url: String)

    fun checkForUpdates(activity: Activity, force: Boolean = false) {
        val prefs = activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong(KEY_LAST_CHECK, 0L) < CHECK_INTERVAL_MS) return
        prefs.edit().putLong(KEY_LAST_CHECK, now).apply()

        Thread({
            val result = runCatching { fetchLatestRelease() }.getOrNull()
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (result == null) {
                    if (force) Toast.makeText(activity, "Update check नहीं हो पाया। Internet जाँचें।", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val currentVersion = BuildConfig.VERSION_NAME
                if (compareVersions(result.version, currentVersion) <= 0) {
                    if (force) Toast.makeText(activity, "JARVIS पहले से latest version पर है • $currentVersion", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                AlertDialog.Builder(activity)
                    .setTitle("JARVIS ${result.version} is available")
                    .setMessage(
                        "नया version उपलब्ध है। JARVIS Store खुलेगा, जहाँ से APK डाउनलोड कर सकते हैं। " +
                            "डाउनलोड की गई APK को Android installer में देखकर खुद Update दबाएँ।"
                    )
                    .setPositiveButton("OPEN JARVIS STORE") { _, _ -> openStore(activity) }
                    .setNegativeButton("LATER", null)
                    .setCancelable(true)
                    .show()
            }
        }, "Jarvis-Release-Update-Check").start()
    }

    private fun fetchLatestRelease(): ReleaseInfo? {
        val connection = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 10000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "JARVIS-Android-Update-Checker")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        }
        try {
            if (connection.responseCode !in 200..299) return null
            val raw = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val release = JSONObject(raw)
            if (release.optBoolean("draft", false) || release.optBoolean("prerelease", false)) return null
            val tag = release.optString("tag_name").trim()
            val version = Regex("\\d+(?:\\.\\d+){1,3}").find(tag)?.value ?: return null
            val url = release.optString("html_url").trim()
            if (!url.startsWith("https://github.com/wowkeetharsh-ux/Native-JARVIS/releases/")) return null
            return ReleaseInfo(version, url)
        } finally {
            connection.disconnect()
        }
    }

    private fun compareVersions(left: String, right: String): Int {
        val a = Regex("\\d+").findAll(left).mapNotNull { it.value.toIntOrNull() }.toList()
        val b = Regex("\\d+").findAll(right).mapNotNull { it.value.toIntOrNull() }.toList()
        for (index in 0 until maxOf(a.size, b.size)) {
            val comparison = a.getOrElse(index) { 0 }.compareTo(b.getOrElse(index) { 0 })
            if (comparison != 0) return comparison
        }
        return 0
    }

    private fun openStore(activity: Activity) {
        runCatching {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(STORE_URL)))
        }.onFailure {
            Toast.makeText(activity, "JARVIS Store नहीं खुल सका।", Toast.LENGTH_LONG).show()
        }
    }
}
