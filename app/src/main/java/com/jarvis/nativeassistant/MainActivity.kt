package com.jarvis.nativeassistant

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 36, 28, 24)
        }

        layout.addView(TextView(this).apply {
            text = "J.A.R.V.I.S"
            textSize = 30f
        })
        layout.addView(TextView(this).apply {
            text = "Free native voice assistant • Xiaomi Pad 6\nOffline wake word: Jarvis\nNo company email, AccessKey, or subscription required."
            textSize = 16f
        })

        status = TextView(this).apply {
            text = "स्थिति: बंद"
            textSize = 16f
            setPadding(0, 24, 0, 16)
        }
        layout.addView(status)

        layout.addView(Button(this).apply {
            text = "START LISTENING"
            setOnClickListener { requestMicAndStart() }
        })
        layout.addView(Button(this).apply {
            text = "STOP JARVIS"
            setOnClickListener {
                stopService(Intent(this@MainActivity, JarvisService::class.java))
                status.text = "स्थिति: बंद"
            }
        })

        layout.addView(TextView(this).apply {
            text = "\nनोट: Wake word पहचान फोन पर offline होती है। हिंदी आदेशों की पहचान Android की speech service से होगी; इसके लिए offline Hindi voice pack उपलब्ध होना चाहिए या इंटरनेट लग सकता है।"
            textSize = 13f
        })

        setContentView(layout)
    }

    private fun requestMicAndStart() {
        val missing = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), REQUEST_PERMISSIONS)
            return
        }
        startJarvisService()
    }

    private fun startJarvisService() {
        val intent = Intent(this, JarvisService::class.java)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
            status.text = "स्थिति: JARVIS चालू है — “Jarvis” बोलें"
        } catch (e: Exception) {
            Toast.makeText(this, "JARVIS शुरू नहीं हुआ: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_PERMISSIONS) {
            val micGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (micGranted) {
                startJarvisService()
            } else {
                Toast.makeText(this, "JARVIS के लिए Microphone permission जरूरी है।", Toast.LENGTH_LONG).show()
            }
        }
    }

    companion object {
        private const val REQUEST_PERMISSIONS = 44
    }
}
