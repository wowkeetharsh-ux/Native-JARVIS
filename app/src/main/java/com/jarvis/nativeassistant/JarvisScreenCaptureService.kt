package com.jarvis.nativeassistant

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** Android 14-compliant foreground MediaProjection service for one user-approved frame. */
class JarvisScreenCaptureService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    @Volatile private var finished = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        startForeground(NOTIFICATION_ID, Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("JARVIS Screen Understanding")
            .setContentText("User-approved one-time screen analysis is active")
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOngoing(true)
            .build())

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val resultData = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        if (resultCode != Activity.RESULT_OK || resultData == null) {
            finishWithError("Android screen-capture consent data was missing.")
            return START_NOT_STICKY
        }
        try {
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, resultData)
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { cleanupProjection() }
            }, handler)
            captureOneFrame()
        } catch (error: Exception) {
            finishWithError("Screen capture शुरू नहीं हो सका: ${error.message}")
        }
        return START_NOT_STICKY
    }

    private fun captureOneFrame() {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        virtualDisplay = projection?.createVirtualDisplay(
            "JARVIS-OneShot-Screen", width, height, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader?.surface, null, handler
        ) ?: throw IllegalStateException("Virtual display could not be created.")

        handler.postDelayed({
            if (finished) return@postDelayed
            val image = reader?.acquireLatestImage()
            if (image == null) {
                finishWithError("Screen frame उपलब्ध नहीं हुआ। दोबारा कोशिश करें।")
                return@postDelayed
            }
            val bitmap = try {
                val plane = image.planes[0]
                val buffer: ByteBuffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowPadding = plane.rowStride - pixelStride * width
                val padded = Bitmap.createBitmap(width + rowPadding / pixelStride, height, Bitmap.Config.ARGB_8888)
                padded.copyPixelsFromBuffer(buffer)
                Bitmap.createBitmap(padded, 0, 0, width, height).also { padded.recycle() }
            } catch (error: Exception) {
                image.close()
                finishWithError("Screen image convert नहीं हुई: ${error.message}")
                return@postDelayed
            }
            image.close()
            val output = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 78, output)
            bitmap.recycle()
            cleanupProjection()
            sendForAnalysis(output.toByteArray())
        }, 850L)
    }

    private fun sendForAnalysis(jpeg: ByteArray) {
        Thread {
            try {
                val directKey = JarvisAiSettings.geminiApiKey(this)
                val result = if (directKey.isNotBlank()) {
                    GeminiDirectClient.analyzeScreen(directKey, JarvisAiSettings.geminiModel(this), jpeg)
                } else {
                    AssistantBackendClient.analyzeScreen(
                        JarvisAiSettings.endpoint(this), JarvisAiSettings.token(this), jpeg
                    )
                }
                finishWithResult(result)
            } catch (error: Exception) {
                finishWithError("Screen analysis failed: ${error.message}")
            }
        }.start()
    }

    private fun finishWithResult(value: String) {
        if (finished) return
        finished = true
        sendBroadcast(Intent(ACTION_RESULT).setPackage(packageName).putExtra(EXTRA_DESCRIPTION, value))
        stopSelf()
    }

    private fun finishWithError(value: String) {
        if (finished) return
        finished = true
        cleanupProjection()
        sendBroadcast(Intent(ACTION_RESULT).setPackage(packageName).putExtra(EXTRA_ERROR, value))
        stopSelf()
    }

    private fun cleanupProjection() {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { reader?.close() }
        reader = null
        val activeProjection = projection
        projection = null
        runCatching { activeProjection?.stop() }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "JARVIS screen understanding", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onDestroy() {
        cleanupProjection()
        handler.removeCallbacksAndMessages(null)
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
        else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        super.onDestroy()
    }

    companion object {
        const val ACTION_RESULT = "com.jarvis.nativeassistant.SCREEN_UNDERSTANDING_RESULT"
        const val EXTRA_DESCRIPTION = "description"
        const val EXTRA_ERROR = "error"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "jarvis_screen_understanding"
        private const val NOTIFICATION_ID = 9301
    }
}
