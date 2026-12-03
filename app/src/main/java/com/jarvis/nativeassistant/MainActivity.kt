package com.jarvis.nativeassistant

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var detail: TextView
    private var testTts: TextToSpeech? = null
    private var receiverRegistered = false

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != JarvisService.ACTION_STATUS) return
            status.text = intent.getStringExtra(JarvisService.EXTRA_STATUS) ?: "स्थिति उपलब्ध नहीं"
            detail.text = intent.getStringExtra(JarvisService.EXTRA_DETAIL) ?: ""
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(24), dp(18), dp(24))
        }

        content.addView(TextView(this).apply {
            text = "J.A.R.V.I.S"
            textSize = 30f
        })
        content.addView(TextView(this).apply {
            text = "Native voice assistant • Xiaomi Pad 6\nOffline wake word: Jarvis\nHindi commands use Android Speech Recognition (internet may be needed)."
            textSize = 15f
            setPadding(0, dp(4), 0, dp(12))
        })

        status = TextView(this).apply {
            text = "स्थिति: बंद"
            textSize = 17f
            setPadding(0, dp(10), 0, dp(8))
        }
        content.addView(status)

        detail = TextView(this).apply {
            text = "शुरू करने के लिए Microphone permission दें और START LISTENING दबाएँ।"
            textSize = 14f
            setPadding(0, 0, 0, dp(12))
        }
        content.addView(detail)

        content.addView(makeButton("START LISTENING") { requestMicAndStart() })
        content.addView(makeButton("STOP JARVIS") {
            stopService(Intent(this, JarvisService::class.java))
            status.text = "स्थिति: बंद"
            detail.text = "JARVIS बंद कर दिया गया।"
        })
        content.addView(makeButton("TEST SPEAKER") { testSpeaker() })
        content.addView(makeButton("ALLOW BACKGROUND RUNNING") { requestBackgroundAllowance() })
        content.addView(makeButton("OPEN APP SETTINGS") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        })

        content.addView(TextView(this).apply {
            text = "\nBackground setup (Xiaomi):\n1. Allow Microphone permission.\n2. Allow notifications.\n3. Tap ALLOW BACKGROUND RUNNING and approve the battery prompt.\n4. Settings > Apps > Manage apps > J.A.R.V.I.S > Battery saver > No restrictions.\n5. Enable Autostart if your Xiaomi software shows that option.\n6. Start JARVIS while this screen is open; then you can go Home or lock the screen. Keep the persistent JARVIS notification visible.\n\nWake word is offline. Hindi command recognition uses the installed Android speech service; it may need internet. A force-stop, reboot, or Android/OEM mic restriction can stop listening; open the app and start it again."
            textSize = 13f
            setPadding(0, dp(16), 0, dp(8))
        })

        val scroll = ScrollView(this).apply { addView(content) }
        setContentView(scroll)
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(JarvisService.ACTION_STATUS)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(statusReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(statusReceiver, filter)
        }
        receiverRegistered = true

        val prefs = getSharedPreferences(JarvisService.PREFS, Context.MODE_PRIVATE)
        status.text = prefs.getString(JarvisService.PREF_STATUS, "स्थिति: बंद") ?: "स्थिति: बंद"
        detail.text = prefs.getString(JarvisService.PREF_DETAIL, "") ?: ""
    }

    override fun onStop() {
        if (receiverRegistered) {
            unregisterReceiver(statusReceiver)
            receiverRegistered = false
        }
        super.onStop()
    }

    private fun makeButton(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { action() }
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
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status.text = "Microphone permission नहीं मिली"
            return
        }

        val serviceIntent = Intent(this, JarvisService::class.java)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent)
            } else {
                startService(serviceIntent)
            }
            status.text = "स्थिति: JARVIS शुरू हो रहा है…"
            detail.text = "Wake-word engine और microphone तैयार हो रहे हैं।"
        } catch (e: SecurityException) {
            status.text = "स्थिति: Android ने microphone service रोक दी"
            detail.text = e.message ?: "Permission या system restriction जाँचें।"
            Toast.makeText(this, "Microphone permission और app settings जाँचें।", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            status.text = "स्थिति: JARVIS शुरू नहीं हुआ"
            detail.text = e.message ?: "अज्ञात त्रुटि"
        }
    }

    private fun testSpeaker() {
        detail.text = "Text-to-Speech engine शुरू हो रहा है…"
        testTts?.stop()
        testTts?.shutdown()
        testTts = TextToSpeech(this) { result ->
            runOnUiThread {
                val engine = testTts
                if (result != TextToSpeech.SUCCESS || engine == null) {
                    detail.text = "TTS INIT FAILED ($result). Settings > Text-to-speech output में engine enable करें।"
                    return@runOnUiThread
                }

                engine.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                val hindiResult = engine.setLanguage(Locale("hi", "IN"))
                val phrase = if (hindiResult >= TextToSpeech.LANG_AVAILABLE) {
                    "नमस्ते, मैं जार्विस हूँ। मेरी आवाज़ काम कर रही है।"
                } else {
                    val englishResult = engine.setLanguage(Locale.US)
                    if (englishResult < TextToSpeech.LANG_AVAILABLE) {
                        detail.text = "Hindi और English दोनों voice data उपलब्ध नहीं। Settings > Text-to-speech output में voice data install करें।"
                        return@runOnUiThread
                    }
                    "Hello. JARVIS speaker test is working."
                }

                val audio = getSystemService(AudioManager::class.java)
                val currentVolume = audio?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: -1
                val maxVolume = audio?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: -1
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        runOnUiThread { detail.text = "TTS ने बोलना शुरू किया। Media volume: $currentVolume/$maxVolume" }
                    }
                    override fun onDone(utteranceId: String?) {
                        runOnUiThread { detail.text = "Speaker test पूरा हुआ। अगर आवाज़ नहीं आई, Media volume और TTS engine जाँचें।" }
                    }
                    override fun onError(utteranceId: String?) {
                        runOnUiThread { detail.text = "TTS SPEAK ERROR. Android voice engine/voice data जाँचें।" }
                    }
                })
                detail.text = "Voice ready. भाषा: ${if (hindiResult >= TextToSpeech.LANG_AVAILABLE) "Hindi" else "English"} • Media volume: $currentVolume/$maxVolume"
                val speakResult = engine.speak(phrase, TextToSpeech.QUEUE_FLUSH, null, "jarvis-main-test")
                if (speakResult == TextToSpeech.ERROR) {
                    detail.text = "TTS ने speak() पर ERROR दिया। Voice data/engine ठीक करें।"
                }
            }
        }
    }

    private fun requestBackgroundAllowance() {
        val power = getSystemService(PowerManager::class.java)
        if (Build.VERSION.SDK_INT >= 23 && power != null && !power.isIgnoringBatteryOptimizations(packageName)) {
            try {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                        .setData(Uri.parse("package:$packageName"))
                )
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        } else {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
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
                status.text = "स्थिति: Microphone permission अस्वीकार"
                detail.text = "Android Settings में J.A.R.V.I.S के लिए Microphone permission Allow करें।"
                Toast.makeText(this, "JARVIS के लिए Microphone permission जरूरी है।", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onDestroy() {
        testTts?.stop()
        testTts?.shutdown()
        testTts = null
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQUEST_PERMISSIONS = 44
    }
}
