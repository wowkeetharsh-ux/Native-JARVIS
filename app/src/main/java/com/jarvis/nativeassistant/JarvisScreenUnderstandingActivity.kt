package com.jarvis.nativeassistant

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** User-approved screen capture launcher and result viewer. */
class JarvisScreenUnderstandingActivity : Activity() {
    private val requestCode = 7201
    private lateinit var resultText: TextView
    private var receiverRegistered = false

    private val resultReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            resultText.text = intent.getStringExtra(JarvisScreenCaptureService.EXTRA_DESCRIPTION)
                ?: intent.getStringExtra(JarvisScreenCaptureService.EXTRA_ERROR)
                ?: "Screen analysis complete."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!JarvisSubscriptionManager.isPremium(this)) { startActivity(Intent(this, JarvisSubscriptionActivity::class.java)); finish(); return }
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
            text = "अभी कोई screen capture नहीं हुआ है।"
            textSize = 14f; setTextColor(0xffe4edf9.toInt()); setPadding(0, 18, 0, 0)
        }
        root.addView(resultText)
        root.addView(Button(this).apply { text = "CLOSE"; setOnClickListener { finish() } })
        JarvisUi.styleTree(root)
        setContentView(ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(0xff07111f.toInt())
            addView(root)
        })
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(JarvisScreenCaptureService.ACTION_RESULT)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(resultReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else {
            @Suppress("DEPRECATION")
            registerReceiver(resultReceiver, filter)
        }
        receiverRegistered = true
    }

    override fun onStop() {
        if (receiverRegistered) {
            runCatching { unregisterReceiver(resultReceiver) }
            receiverRegistered = false
        }
        super.onStop()
    }

    @Deprecated("Deprecated by Android, retained for broad API compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != this.requestCode) return
        if (resultCode != RESULT_OK || data == null) {
            resultText.text = "Screen capture अनुमति नहीं मिली। कोई screenshot नहीं लिया गया।"
            return
        }
        try {
            val serviceIntent = Intent(this, JarvisScreenCaptureService::class.java)
                .putExtra(JarvisScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
                .putExtra(JarvisScreenCaptureService.EXTRA_RESULT_DATA, data)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(serviceIntent) else startService(serviceIntent)
            resultText.text = "Android-approved capture शुरू हुआ। JARVIS screen पढ़ रहा है…"
        } catch (error: Exception) {
            resultText.text = "Capture service शुरू नहीं हो सका: ${error.message}"
        }
    }
}
