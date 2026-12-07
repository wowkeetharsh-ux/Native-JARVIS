package com.jarvis.nativeassistant

import android.app.Activity
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.hardware.display.DisplayManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** One-shot, user-approved screen understanding. Captured pixels are never written to disk. */
class JarvisScreenUnderstandingActivity : Activity() {
    private val requestCode = 7201
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var resultText: TextView
    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var virtualDisplay: android.hardware.display.VirtualDisplay? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 20, 20, 20)
            setBackgroundColor(0xff07101f.toInt())
        }
        root.addView(TextView(this).apply {
            text = "SCREEN UNDERSTANDING"
            textSize = 21f; setTextColor(0xffe8f3ff.toInt())
        })
        root.addView(TextView(this).apply {
            text = "Capture सिर्फ आपके Start now दबाने के बाद होगा। Screenshot disk/gallery में save नहीं होगा; image analysis के लिए configured JARVIS backend को भेजा जाएगा।"
            textSize = 13f; setTextColor(0xffb0c2d8.toInt())
        })
        root.addView(Button(this).apply {
            text = "CAPTURE & UNDERSTAND"
            setOnClickListener {
                val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                startActivityForResult(manager.createScreenCaptureIntent(), requestCode)
            }
        })
        resultText = TextView(this).apply {
            textSize = 14f; setTextColor(0xffe4edf9.toInt()); setPadding(0, 18, 0, 0)
        }
        root.addView(resultText)
        root.addView(Button(this).apply { text = "CLOSE"; setOnClickListener { finish() } })
        setContentView(ScrollView(this).apply { addView(root) })
    }

    @Deprecated("Deprecated by Android, retained for broad API compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != this.requestCode) return
        if (resultCode != RESULT_OK || data == null) {
            resultText.text = "Screen capture अनुमति नहीं मिली। कोई screenshot नहीं लिया गया।"
            return
        }
        try {
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, data)
            captureOneFrame()
        } catch (error: Exception) {
            resultText.text = "Capture शुरू नहीं हो सका: ${error.message}"
            cleanup()
        }
    }

    private fun captureOneFrame() {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val density = metrics.densityDpi
        reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        virtualDisplay = projection?.createVirtualDisplay(
            "JARVIS-OneShot-Screen", width, height, density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader?.surface, null, handler
        )
        resultText.text = "Screen capture हो रहा है…"
        handler.postDelayed({
            val image = reader?.acquireLatestImage()
            if (image == null) {
                resultText.text = "Screen frame उपलब्ध नहीं हुआ। दोबारा कोशिश करें।"
                cleanup()
                return@postDelayed
            }
            val bitmap = try {
                val plane = image.planes[0]
                val buffer: ByteBuffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * width
                val padded = Bitmap.createBitmap(width + rowPadding / pixelStride, height, Bitmap.Config.ARGB_8888)
                padded.copyPixelsFromBuffer(buffer)
                Bitmap.createBitmap(padded, 0, 0, width, height).also { padded.recycle() }
            } catch (error: Exception) {
                image.close()
                resultText.text = "Image convert नहीं हुई: ${error.message}"
                cleanup()
                return@postDelayed
            }
            image.close()
            val output = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 78, output)
            bitmap.recycle()
            cleanup()
            sendForAnalysis(output.toByteArray())
        }, 850L)
    }

    private fun sendForAnalysis(jpeg: ByteArray) {
        resultText.text = "JARVIS screen को पढ़ रहा है…"
        Thread {
            try {
                val description = AssistantBackendClient.analyzeScreen(
                    JarvisAiSettings.endpoint(this), JarvisAiSettings.token(this), jpeg
                )
                runOnUiThread { resultText.text = description }
            } catch (error: Exception) {
                runOnUiThread { resultText.text = "Analysis failed: ${error.message}" }
            }
        }.start()
    }

    private fun cleanup() {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { reader?.close() }
        reader = null
        runCatching { projection?.stop() }
        projection = null
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        cleanup()
        super.onDestroy()
    }
}
