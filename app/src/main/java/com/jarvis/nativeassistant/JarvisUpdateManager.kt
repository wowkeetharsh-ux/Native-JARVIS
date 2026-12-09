package com.jarvis.nativeassistant

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Checks published GitHub releases and downloads a newer APK without uninstalling the app. */
internal object JarvisUpdateManager {
    private const val PREFS = "jarvis_app_updates"
    private const val KEY_LAST_CHECK = "last_check_at"
    const val KEY_DOWNLOAD_ID = "download_id"
    const val KEY_DOWNLOAD_VERSION = "download_version"
    private const val CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L
    private const val OWNER = "wowkeetharsh-ux"
    private const val REPOSITORY = "Native-JARVIS"
    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/$OWNER/$REPOSITORY/releases/latest"
    private const val RELEASE_ASSET_PREFIX =
        "https://github.com/$OWNER/$REPOSITORY/releases/download/"

    private data class ReleaseAsset(
        val version: String,
        val url: String,
        val fileName: String,
        val size: Long
    )

    fun checkForUpdates(activity: Activity, force: Boolean = false) {
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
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
                val savedDownloadId = prefs.getLong(KEY_DOWNLOAD_ID, -1L)
                val downloadedVersion = prefs.getString(KEY_DOWNLOAD_VERSION, "").orEmpty()
                if (downloadedVersion == result.version && isDownloadSuccessful(activity, savedDownloadId)) {
                    showInstallReadyDialog(activity, savedDownloadId, result.version)
                } else {
                    showUpdateDialog(activity, result)
                }
            }
        }, "Jarvis-Release-Update-Check").start()
    }

    private fun fetchLatestRelease(): ReleaseAsset? {
        val connection = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 10000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "JARVIS-Android-Updater")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        }
        try {
            val status = connection.responseCode
            if (status !in 200..299) return null
            val raw = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val release = JSONObject(raw)
            if (release.optBoolean("draft", false) || release.optBoolean("prerelease", false)) return null
            val tag = release.optString("tag_name").trim()
            val version = Regex("\\d+(?:\\.\\d+){1,3}").find(tag)?.value ?: return null
            val assets = release.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name").trim()
                val url = asset.optString("browser_download_url").trim()
                val size = asset.optLong("size", 0L)
                if (name.equals("JARVIS-$version.apk", ignoreCase = true) &&
                    url.startsWith(RELEASE_ASSET_PREFIX) &&
                    url.endsWith("/$name") && size in 1L..100_000_000L
                ) {
                    return ReleaseAsset(version, url, name, size)
                }
            }
            return null
        } finally {
            connection.disconnect()
        }
    }

    private fun compareVersions(left: String, right: String): Int {
        val a = Regex("\\d+").findAll(left).mapNotNull { it.value.toIntOrNull() }.toList()
        val b = Regex("\\d+").findAll(right).mapNotNull { it.value.toIntOrNull() }.toList()
        val length = maxOf(a.size, b.size)
        for (index in 0 until length) {
            val x = a.getOrElse(index) { 0 }
            val y = b.getOrElse(index) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    private fun showUpdateDialog(activity: Activity, release: ReleaseAsset) {
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        AlertDialog.Builder(activity)
            .setTitle("JARVIS ${release.version} is available")
            .setMessage(
                "नया version ready है। Update download करें। आपकी app settings, voice codes और saved music collections uninstall किए बिना बने रहेंगे.\n\n" +
                    "Download size: ${release.size / (1024 * 1024)} MB"
            )
            .setPositiveButton("DOWNLOAD UPDATE") { _, _ -> download(activity, release) }
            .setNegativeButton("LATER", null)
            .setCancelable(true)
            .show()
    }

    private fun download(activity: Activity, release: ReleaseAsset) {
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val previousId = prefs.getLong(KEY_DOWNLOAD_ID, -1L)
        if (previousId > 0L && isDownloadActive(activity, previousId)) {
            Toast.makeText(activity, "JARVIS update पहले से download हो रहा है। Notification देखें।", Toast.LENGTH_LONG).show()
            return
        }

        val request = DownloadManager.Request(Uri.parse(release.url)).apply {
            setTitle("JARVIS update ${release.version}")
            setDescription("Downloading the official JARVIS Android update")
            setMimeType("application/vnd.android.package-archive")
            setAllowedOverMetered(true)
            setAllowedOverRoaming(false)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalFilesDir(activity, Environment.DIRECTORY_DOWNLOADS, release.fileName)
        }
        runCatching {
            val manager = activity.getSystemService(DownloadManager::class.java)
            val id = manager.enqueue(request)
            prefs.edit()
                .putLong(KEY_DOWNLOAD_ID, id)
                .putString(KEY_DOWNLOAD_VERSION, release.version)
                .apply()
            Toast.makeText(activity, "JARVIS ${release.version} download शुरू हो गया। पूरा होने पर notification खोलें।", Toast.LENGTH_LONG).show()
        }.onFailure {
            Toast.makeText(activity, "Update download शुरू नहीं हुआ: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun showInstallReadyDialog(activity: Activity, id: Long, version: String) {
        AlertDialog.Builder(activity)
            .setTitle("JARVIS $version download complete")
            .setMessage("नया APK डाउनलोड हो चुका है। Android installer में UPDATE दबाकर इसे install करें।")
            .setPositiveButton("INSTALL UPDATE") { _, _ ->
                activity.startActivity(
                    android.content.Intent(activity, JarvisApkInstallActivity::class.java)
                        .putExtra(JarvisApkInstallActivity.EXTRA_DOWNLOAD_ID, id)
                )
            }
            .setNegativeButton("LATER", null)
            .show()
    }

    private fun isDownloadSuccessful(context: Context, id: Long): Boolean {
        if (id <= 0L) return false
        val manager = context.getSystemService(DownloadManager::class.java)
        return runCatching {
            manager.query(DownloadManager.Query().setFilterById(id)).use { cursor ->
                cursor.moveToFirst() && cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) ==
                    DownloadManager.STATUS_SUCCESSFUL
            }
        }.getOrDefault(false)
    }

    private fun isDownloadActive(context: Context, id: Long): Boolean {
        val manager = context.getSystemService(DownloadManager::class.java)
        return runCatching {
            manager.query(DownloadManager.Query().setFilterById(id)).use { cursor ->
                cursor.moveToFirst() && cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) in
                    setOf(DownloadManager.STATUS_PENDING, DownloadManager.STATUS_RUNNING, DownloadManager.STATUS_PAUSED)
            }
        }.getOrDefault(false)
    }
}
