package com.jarvis.nativeassistant

import android.app.Activity
import android.app.DownloadManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/** Posts a dedicated install action after the DownloadManager has completed the APK. */
class JarvisUpdateDownloadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
        val completedId = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
        val prefs = context.getSharedPreferences("jarvis_app_updates", Context.MODE_PRIVATE)
        val expectedId = prefs.getLong(JarvisUpdateManager.KEY_DOWNLOAD_ID, -1L)
        if (completedId <= 0L || completedId != expectedId) return

        val manager = context.getSystemService(DownloadManager::class.java)
        val successful = runCatching {
            manager.query(DownloadManager.Query().setFilterById(completedId)).use { cursor ->
                cursor.moveToFirst() &&
                    cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) == DownloadManager.STATUS_SUCCESSFUL
            }
        }.getOrDefault(false)
        if (!successful) return

        val version = prefs.getString(JarvisUpdateManager.KEY_DOWNLOAD_VERSION, "").orEmpty()
        val notificationManager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            notificationManager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "JARVIS App Updates", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val openInstall = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            Intent(context, JarvisApkInstallActivity::class.java)
                .putExtra(JarvisApkInstallActivity.EXTRA_DOWNLOAD_ID, completedId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }.setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("JARVIS update downloaded")
            .setContentText("Version $version is ready. Tap to install.")
            .setContentIntent(openInstall)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .build()
        runCatching { notificationManager.notify(NOTIFICATION_ID, notification) }
    }

    companion object {
        private const val CHANNEL_ID = "jarvis_app_updates"
        private const val NOTIFICATION_ID = 6201
    }
}

/** Opens Android's package installer for the APK downloaded by JarvisUpdateManager. */
class JarvisApkInstallActivity : Activity() {
    private var waitingForSourcePermission = false
    private var downloadId = -1L

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        downloadId = intent.getLongExtra(EXTRA_DOWNLOAD_ID, -1L)
        showMessage("Preparing JARVIS update installer…")
        continueInstall()
    }

    private fun continueInstall() {
        if (downloadId <= 0L) {
            showMessage("Update download नहीं मिला। JARVIS को फिर से खोलकर update check करें।")
            return
        }
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            waitingForSourcePermission = true
            showMessage("Android में JARVIS के लिए Install unknown apps की अनुमति दें।")
            startActivityForResult(
                Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                    .setData(android.net.Uri.parse("package:$packageName")),
                REQUEST_SOURCE_PERMISSION
            )
            return
        }
        openPackageInstaller()
    }

    private fun openPackageInstaller() {
        val uri = runCatching {
            getSystemService(DownloadManager::class.java).getUriForDownloadedFile(downloadId)
        }.getOrNull()
        if (uri == null) {
            showMessage("Downloaded APK नहीं मिला। दोबारा update download करें।")
            return
        }
        val installer = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(Intent.EXTRA_RETURN_RESULT, true)
        }
        try {
            showMessage("Android installer खुल रहा है। UPDATE दबाएँ — app data delete नहीं होगा।")
            startActivityForResult(installer, REQUEST_INSTALL)
        } catch (error: Exception) {
            showMessage("Android installer नहीं खुला: ${error.message}")
        }
    }

    private fun showMessage(message: String) {
        val root = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(28, 32, 28, 28)
            setBackgroundColor(0xff07111f.toInt())
            addView(android.widget.TextView(this@JarvisApkInstallActivity).apply {
                text = "J.A.R.V.I.S • APP UPDATE"
                textSize = 20f
                setTextColor(0xffedf6ff.toInt())
            })
            addView(android.widget.TextView(this@JarvisApkInstallActivity).apply {
                text = message
                textSize = 14f
                setTextColor(0xff9bafc5.toInt())
                setPadding(0, 18, 0, 18)
            })
            addView(android.widget.Button(this@JarvisApkInstallActivity).apply {
                text = "CONTINUE"
                setOnClickListener { continueInstall() }
            })
            addView(android.widget.Button(this@JarvisApkInstallActivity).apply {
                text = "CLOSE"
                setOnClickListener { finish() }
            })
        }
        JarvisUi.styleTree(root)
        setContentView(root)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQUEST_SOURCE_PERMISSION -> {
                waitingForSourcePermission = false
                if (Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls()) {
                    openPackageInstaller()
                } else {
                    showMessage("Install unknown apps अनुमति अभी बंद है। Android Settings में इसे ON करें और CONTINUE दबाएँ।")
                }
            }
            REQUEST_INSTALL -> {
                // Android's installer returns after the user confirms or cancels.
                finish()
            }
        }
    }

    companion object {
        const val EXTRA_DOWNLOAD_ID = "jarvis_update_download_id"
        private const val REQUEST_SOURCE_PERMISSION = 6202
        private const val REQUEST_INSTALL = 6203
    }
}
