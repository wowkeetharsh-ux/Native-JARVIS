package com.jarvis.nativeassistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.util.Log
import edu.cmu.pocketsphinx.Assets
import edu.cmu.pocketsphinx.Hypothesis
import edu.cmu.pocketsphinx.RecognitionListener as PocketRecognitionListener
import edu.cmu.pocketsphinx.SpeechRecognizer as PocketSpeechRecognizer
import edu.cmu.pocketsphinx.SpeechRecognizerSetup
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class JarvisService : Service(), TextToSpeech.OnInitListener {
    private val handler = Handler(Looper.getMainLooper())
    private val handlingWakeWord = AtomicBoolean(false)
    @Volatile private var stopped = false
    @Volatile private var pocketRecognizer: PocketSpeechRecognizer? = null
    private var commandRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null

    private val pocketListener = object : PocketRecognitionListener {
        override fun onBeginningOfSpeech() {}
        override fun onEndOfSpeech() {}
        override fun onResult(hypothesis: Hypothesis?) {}
        override fun onError(error: Exception) {
            Log.e(TAG, "PocketSphinx recognition error", error)
        }
        override fun onTimeout() {}
        override fun onPartialResult(hypothesis: Hypothesis?) {
            val words = hypothesis?.hypstr ?: return
            if (words.contains(WAKE_WORD, ignoreCase = true) &&
                handlingWakeWord.compareAndSet(false, true)
            ) {
                Log.i(TAG, "Wake word detected: $words")
                releasePocketRecognizer()
                handler.post {
                    speak("जी सर?")
                    handler.postDelayed({ startCommandRecognition() }, 700)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("JARVIS is listening")
            .setContentText("Offline wake word: Jarvis")
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        tts = TextToSpeech(this, this)
        initializePocketSphinx()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "JARVIS listening", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun initializePocketSphinx() {
        Thread {
            try {
                val assetDirectory = Assets(this).syncAssets()
                val newRecognizer = SpeechRecognizerSetup.defaultSetup()
                    .setAcousticModel(File(assetDirectory, "en-us-ptm"))
                    .setDictionary(File(assetDirectory, "cmudict-en-us.dict"))
                    .setKeywordThreshold(1e-20f)
                    .getRecognizer()

                newRecognizer.addListener(pocketListener)
                newRecognizer.addKeyphraseSearch(SEARCH_NAME, WAKE_WORD)

                handler.post {
                    if (stopped || handlingWakeWord.get()) {
                        try { newRecognizer.shutdown() } catch (_: Exception) {}
                    } else {
                        pocketRecognizer = newRecognizer
                        try {
                            newRecognizer.startListening(SEARCH_NAME)
                            Log.i(TAG, "Listening for wake word: $WAKE_WORD")
                        } catch (e: Exception) {
                            Log.e(TAG, "Could not start PocketSphinx", e)
                            speak("Wake word engine शुरू नहीं हुआ।")
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "PocketSphinx setup failed", e)
                handler.post {
                    speak("Offline wake word engine शुरू नहीं हो सका।")
                    stopSelf()
                }
            }
        }.start()
    }

    private fun releasePocketRecognizer() {
        val current = pocketRecognizer
        pocketRecognizer = null
        if (current != null) {
            try { current.removeListener(pocketListener) } catch (_: Exception) {}
            try { current.cancel() } catch (_: Exception) {}
            try { current.stop() } catch (_: Exception) {}
            try { current.shutdown() } catch (_: Exception) {}
        }
    }

    private fun startCommandRecognition() {
        if (stopped) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            speak("आवाज़ पहचान सेवा उपलब्ध नहीं है।")
            restartWakeWordEngine(1800)
            return
        }

        try {
            commandRecognizer?.destroy()
            commandRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
            commandRecognizer?.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onError(error: Int) {
                    Log.w(TAG, "Android speech recognizer error: $error")
                    commandRecognizer?.destroy()
                    commandRecognizer = null
                    speak("माफ़ कीजिए, दोबारा बोलिए।")
                    restartWakeWordEngine(1800)
                }
                override fun onResults(results: Bundle?) {
                    val spoken = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    commandRecognizer?.destroy()
                    commandRecognizer = null
                    answerCommand(spoken)
                    restartWakeWordEngine(2400)
                }
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            }
            commandRecognizer?.startListening(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Could not start command recognition", e)
            commandRecognizer?.destroy()
            commandRecognizer = null
            speak("आदेश सुनने में समस्या हुई।")
            restartWakeWordEngine(1800)
        }
    }

    private fun answerCommand(text: String) {
        val query = text.lowercase(Locale.ROOT)
        val response = when {
            query.isBlank() -> "आपकी आवाज़ समझ नहीं आई।"
            query.contains("समय") || query.contains("टाइम") || query.contains("time") ->
                "अभी समय है " + SimpleDateFormat("hh:mm a", Locale("hi", "IN")).format(Date())
            query.contains("तारीख") || query.contains("date") ->
                "आज " + SimpleDateFormat("EEEE, d MMMM yyyy", Locale("hi", "IN")).format(Date())
            query.contains("बैटरी") || query.contains("battery") -> {
                val battery = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                    ?.getIntExtra("level", -1) ?: -1
                "बैटरी $battery प्रतिशत है।"
            }
            else -> "मैंने सुना: $text"
        }
        speak(response)
    }

    private fun restartWakeWordEngine(delayMs: Long) {
        handler.postDelayed({
            if (!stopped) {
                handlingWakeWord.set(false)
                initializePocketSphinx()
            }
        }, delayMs)
    }

    private fun speak(text: String) {
        handler.post {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis-reply")
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val result = tts?.setLanguage(Locale("hi", "IN"))
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts?.language = Locale.US
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    override fun onDestroy() {
        stopped = true
        try { commandRecognizer?.destroy() } catch (_: Exception) {}
        commandRecognizer = null
        releasePocketRecognizer()
        tts?.stop()
        tts?.shutdown()
        tts = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "JarvisService"
        private const val CHANNEL_ID = "jarvis_offline_channel"
        private const val NOTIFICATION_ID = 7
        private const val SEARCH_NAME = "JARVIS_WAKE_SEARCH"
        private const val WAKE_WORD = "jarvis"
    }
}
