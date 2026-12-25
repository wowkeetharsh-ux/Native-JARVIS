package com.jarvis.nativeassistant

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.ToneGenerator
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.provider.Settings
import android.provider.MediaStore
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.PhoneNumberUtils
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import edu.cmu.pocketsphinx.Hypothesis
import edu.cmu.pocketsphinx.RecognitionListener as PocketRecognitionListener
import edu.cmu.pocketsphinx.SpeechRecognizer as PocketSpeechRecognizer
import edu.cmu.pocketsphinx.SpeechRecognizerSetup
import java.io.File
import java.io.FileOutputStream
import java.math.BigDecimal
import java.math.MathContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONObject
import org.json.JSONArray
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class JarvisService : Service(), TextToSpeech.OnInitListener {
    private val handler = Handler(Looper.getMainLooper())
    private val handlingWakeWord = AtomicBoolean(false)
    @Volatile private var stopped = false
    @Volatile private var premiumBlocked = false
    @Volatile private var backendAuthWarningShown = false
    @Volatile private var initializing = false
    @Volatile private var pocketRecognizer: PocketSpeechRecognizer? = null
    private var commandRecognizer: SpeechRecognizer? = null
    @Volatile private var englishFallbackAttempted = false
    @Volatile private var requestedCommandLocale = "hi-IN"
    @Volatile private var torchEnabled = false
    @Volatile private var conversationSessionActive = false
    @Volatile private var listeningPulseActive = false
    private var listeningToneGenerator: ToneGenerator? = null
    private var voiceRecorder: JarvisVoiceRecorder? = null
    private var pendingEmergencyRecipients: List<String> = emptyList()
    private var pendingEmergencyLabel: String = "Emergency"
    private var pendingEmergencyCode: String = ""
    private var emergencySosInProgress = false
    private val emergencyLocationTimeout = Runnable { completeEmergencySos(lastKnownEmergencyLocation()) }
    private val focusMonitorTask = object : Runnable {
        override fun run() {
            if (stopped) return
            val flags = getSharedPreferences("jarvis_feature_flags", MODE_PRIVATE)
            if (flags.getBoolean("focus_enabled", false) && voiceRecorder?.isRecording != true &&
                !handlingWakeWord.get() && speechQueue.isEmpty()) {
                runCatching {
                    val store = JarvisFeatureStore(this@JarvisService)
                    val controller = JarvisFocusController(this@JarvisService, store)
                    val foreground = controller.foregroundPackage()
                    if (foreground != null && foreground != packageName && controller.exceeded(foreground) && controller.shouldNudge()) {
                        controller.recordNudge()
                        val mode = JarvisPersonalityManager.mode(this@JarvisService)
                        val line = when (mode) {
                            JarvisPersonalityManager.FORMAL -> "आपका निर्धारित app time पूरा हो चुका है। कृपया अपने काम पर लौटें।"
                            JarvisPersonalityManager.FUNNY -> "Boss, app ने आपका काफी समय ले लिया। अब असली mission पर लौटें?"
                            JarvisPersonalityManager.SARCASTIC -> "Scrolling का quota पूरा हुआ। अब कुछ productive भी कर लें?"
                            else -> "Boss, इस app की daily limit पूरी हो गई है। अब अपने जरूरी काम पर लौटें।"
                        }
                        speakThen(line) { restartWakeWordEngine(500) }
                    }
                }.onFailure { Log.w(TAG, "Focus monitor check failed", it) }
            }
            handler.postDelayed(this, 60_000L)
        }
    }

    private val listeningPulseTask = object : Runnable {
        override fun run() {
            if (!listeningPulseActive || stopped) return
            runCatching { listeningToneGenerator?.startTone(ToneGenerator.TONE_PROP_BEEP, 65) }
            handler.postDelayed(this, 2400L)
        }
    }
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var hindiTtsAvailable = false
    private var englishTtsAvailable = false
    private var wakeLock: PowerManager.WakeLock? = null
    private val speechQueue = ArrayDeque<SpeechRequest>()
    private val conversationHistory = ArrayDeque<JSONObject>()
    private val conversationHistoryFile: File by lazy { File(filesDir, "jarvis_conversation_history.json") }
    @Volatile private var alarmSessionActive = false
    @Volatile private var alarmConversationPending = false
    @Volatile private var alarmConversationMode = false
    @Volatile private var alarmSessionContext = ""
    @Volatile private var recognizerRetries = 0
    @Volatile private var commandCaptureRetries = 0
    @Volatile private var wakeDetectedAtMs = 0L
    @Volatile private var lastVisualBroadcastAtMs = 0L

    // One single, cancellable "re-enable wake word" task. Old code posted a new anonymous task every time,
    // so a stale task could fire in the middle of a command and steal the microphone.
    private val restartTask = Runnable {
        if (!stopped) {
            handlingWakeWord.set(false)
            initializePocketSphinx()
        }
    }

    private data class SpeechRequest(val text: String, val after: (() -> Unit)?)

    private val pocketListener = object : PocketRecognitionListener {
        override fun onBeginningOfSpeech() {
            sendStatus("स्थिति: Jarvis सुन रहा है", "Wake word सुनने के लिए बोलें: Jarvis")
            sendVisualState("LISTENING", 0.16f)
        }

        override fun onEndOfSpeech() {}

        override fun onError(error: Exception) {
            Log.e(TAG, "PocketSphinx recognition error", error)
            handler.post {
                if (!stopped && !handlingWakeWord.get()) {
                    sendStatus("स्थिति: Wake-word engine में त्रुटि", error.message ?: "PocketSphinx error")
                    restartWakeWordEngine(1500)
                }
            }
        }

        override fun onTimeout() {
            handler.post {
                if (!stopped && !handlingWakeWord.get()) {
                    try { pocketRecognizer?.startListening(SEARCH_NAME) } catch (e: Exception) {
                        Log.e(TAG, "PocketSphinx timeout restart failed", e)
                    }
                }
            }
        }

        override fun onPartialResult(hypothesis: Hypothesis?) {
            handleWakeHypothesis(hypothesis)
        }

        // Some PocketSphinx sessions deliver the matched phrase only as the final
        // hypothesis. Check it too; the AtomicBoolean prevents duplicate triggers.
        override fun onResult(hypothesis: Hypothesis?) {
            handleWakeHypothesis(hypothesis)
        }
    }

    override fun onCreate() {
        super.onCreate()
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(PREF_RUNNING, false).apply()
        if (!JarvisSubscriptionManager.isPremium(this)) {
            premiumBlocked = true
            sendStatus("स्थिति: Premium locked", "J.A.R.V.I.S Voice Core चलाने के लिए Premium subscription activate करें।")
            stopSelf()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            sendStatus("स्थिति: Microphone permission नहीं मिली", "Android Settings में Microphone permission Allow करें।")
            stopSelf()
            return
        }

        restoreConversationHistory()
        val alarmPrefs = getSharedPreferences(JarvisAlarmPlaybackService.ALARM_PREFS, MODE_PRIVATE)
        alarmSessionActive = alarmPrefs.getBoolean(JarvisAlarmPlaybackService.PREF_ACTIVE, false)
        alarmSessionContext = alarmPrefs.getString(JarvisAlarmPlaybackService.PREF_MESSAGE, "").orEmpty()
        if (alarmSessionActive && alarmSessionContext.isNotBlank()) {
            addAlarmContextToHistory()
        }
        try {
            createNotificationChannel()
            startForegroundCompat()
        } catch (error: Exception) {
            Log.e(TAG, "Microphone foreground service could not start safely", error)
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(PREF_RUNNING, false).apply()
            sendStatus("स्थिति: Microphone service शुरू नहीं हुई", "Android ने background microphone access रोका। JARVIS खोलकर Start Voice Core दबाएँ।")
            stopSelf()
            return
        }
        acquireWakeLock()
        handler.postDelayed(focusMonitorTask, 60_000L)

        initializeTextToSpeechEngine()
        // Let onStartCommand() apply alarm/session mode before the first keyword list is built.
        handler.postDelayed({ if (!stopped) initializePocketSphinx() }, 300)
    }

    private var defaultTtsFallbackAttempted = false

    private fun initializeTextToSpeechEngine() {
        val profile = getSharedPreferences(PROFILE_PREFS, MODE_PRIVATE)
        val selectedPackage = profile.getString(PREF_TTS_ENGINE_PACKAGE, "").orEmpty().trim()
        try {
            tts = if (selectedPackage.isBlank()) TextToSpeech(this, this)
            else TextToSpeech(this, this, selectedPackage)
        } catch (error: Exception) {
            Log.w(TAG, "Saved TTS engine could not be created; falling back to Android default", error)
            profile.edit().remove(PREF_TTS_ENGINE_PACKAGE).apply()
            defaultTtsFallbackAttempted = true
            try {
                tts = TextToSpeech(this, this)
            } catch (fallbackError: Exception) {
                Log.e(TAG, "Android default TTS engine could not be created", fallbackError)
                tts = null
                ttsReady = false
                sendStatus("स्थिति: Voice output उपलब्ध नहीं", "Default Android TTS engine भी शुरू नहीं हुआ। Android Text-to-speech settings में engine चुनें।")
            }
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "JARVIS microphone service", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun buildNotification(title: String, text: String): Notification {
        val stopIntent = Intent(this, JarvisService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(
            this, 71, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openPending = PendingIntent.getActivity(
            this, 72, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openPending)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOngoing(true)
        if (voiceRecorder?.isRecording == true) {
            val recordingStopIntent = Intent(this, JarvisService::class.java).setAction(ACTION_STOP_RECORDING)
            val recordingStopPending = PendingIntent.getService(
                this, 73, recordingStopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(android.R.drawable.ic_media_pause, "SAVE & STOP", recordingStopPending)
        }
        builder.addAction(android.R.drawable.ic_delete, "Stop JARVIS", stopPending)
        return builder.build()
    }

    private fun startForegroundCompat() {
        val notification = buildNotification(
            "J.A.R.V.I.S is starting",
            "Preparing microphone and offline wake-word engine…"
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(PREF_RUNNING, true).apply()
        serviceAliveInProcess = true
        sendStatus("स्थिति: JARVIS शुरू हो रहा है…", "Microphone foreground service शुरू हो गई है।")
    }

    private fun acquireWakeLock() {
        try {
            val manager = getSystemService(PowerManager::class.java)
            wakeLock = manager?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$TAG:AudioLoop")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Wake lock unavailable", e)
            sendStatus("स्थिति: JARVIS चल रहा है", "Power management lock नहीं मिला: ${e.message}")
        }
    }

    private fun normalizeWakePhrase(value: String): String =
        value.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .replace(Regex("\\b(charvis|jervis|jarviss)\\b"), "jarvis")

    private fun customWakeNames(enabledOnly: Boolean = true): List<String> {
        val raw = getSharedPreferences(PROFILE_PREFS, MODE_PRIVATE)
            .getString(PREF_CUSTOM_WAKE_NAMES, "[]").orEmpty()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val name = item.optString("name").trim().lowercase(Locale.ROOT)
                    .replace(Regex("[^a-z ]"), " ")
                    .replace(Regex("\\s+"), " ").trim()
                if (name.length !in 2..32 || (enabledOnly && !item.optBoolean("enabled", true))) null else name
            }.distinct()
        }.getOrDefault(emptyList())
    }

    private fun customWakePronunciations(): Map<String, String> {
        val raw = getSharedPreferences(PROFILE_PREFS, MODE_PRIVATE)
            .getString(PREF_CUSTOM_WAKE_NAMES, "[]").orEmpty()
        return runCatching {
            val array = JSONArray(raw)
            val result = mutableMapOf<String, String>()
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val name = item.optString("name").trim().uppercase(Locale.ROOT)
                val phones = item.optString("pronunciation").trim().uppercase(Locale.ROOT)
                val validPhones = phones.matches(Regex("[A-Z]{1,2}[0-2]?(\\s+[A-Z]{1,2}[0-2]?)*")) &&
                    Regex("""\b[A-Z]{1,2}[012]\b""").containsMatchIn(phones)
                if (name.matches(Regex("[A-Z]{2,24}")) && validPhones) result[name] = phones
            }
            result
        }.getOrDefault(emptyMap())
    }

    private fun enabledWakePhrases(): Set<String> {
        val prefs = getSharedPreferences(PROFILE_PREFS, MODE_PRIVATE)
        val enabled = linkedSetOf<String>()
        if (prefs.getBoolean("wake_phrase_jarvis", true)) enabled.add("jarvis")
        if (prefs.getBoolean("wake_phrase_hello_jarvis", true)) enabled.add("hello jarvis")
        if (prefs.getBoolean("wake_phrase_hi_jarvis", true)) enabled.add("hi jarvis")
        if (prefs.getBoolean("wake_phrase_hey_jarvis", true)) enabled.add("hey jarvis")
        if (prefs.getBoolean("wake_phrase_wake_up_jarvis", true)) {
            enabled.add("wake up jarvis")
            enabled.add("wake jarvis")
        }
        customWakeNames().forEach { enabled.add(normalizeWakePhrase(it)) }
        return enabled
    }

    private fun isAlarmStopPhrase(value: String): Boolean {
        val phrase = normalizeWakePhrase(value)
        return phrase in setOf(
            "stop", "stop jarvis", "jarvis stop", "stop alarm",
            "stop the alarm", "alarm stop", "hey jarvis stop"
        ) || phrase.endsWith(" stop jarvis") || phrase.endsWith(" stop the alarm")
    }

    private fun handleWakeHypothesis(hypothesis: Hypothesis?) {
        val words = hypothesis?.hypstr?.trim().orEmpty()
        if (words.isBlank()) return
        val phrase = normalizeWakePhrase(words)
        val normalWakePhrases = enabledWakePhrases()
        val alarmStopPhrases = if (alarmSessionActive ||
            getSharedPreferences(JarvisAlarmPlaybackService.ALARM_PREFS, MODE_PRIVATE)
                .getBoolean(JarvisAlarmPlaybackService.PREF_ACTIVE, false)
        ) setOf("stop", "stop jarvis", "jarvis stop", "stop alarm", "stop the alarm", "alarm stop", "hey jarvis stop")
        else emptySet()
        val accepted = normalWakePhrases + customWakeNames() + alarmStopPhrases
        val matched = phrase in accepted || accepted.any { phrase.endsWith(" $it") }
        if (matched && handlingWakeWord.compareAndSet(false, true)) {
            Log.i(TAG, "Approved wake phrase matched: $phrase")
            handler.post { handleWakeWord(phrase) }
        }
    }

    private fun interruptAlarmAndListen() {
        if (stopped) return
        val context = alarmSessionContext.ifBlank {
            getSharedPreferences(JarvisAlarmPlaybackService.ALARM_PREFS, MODE_PRIVATE)
                .getString(JarvisAlarmPlaybackService.PREF_MESSAGE, "").orEmpty()
        }.trim()
        if (context.isNotBlank()) {
            addConversationMessage("assistant", "Alarm reminder being discussed: $context")
        }
        alarmConversationPending = true
        alarmConversationMode = true
        alarmSessionActive = false
        getSharedPreferences(JarvisAlarmPlaybackService.ALARM_PREFS, MODE_PRIVATE).edit()
            .putBoolean(JarvisAlarmPlaybackService.PREF_ACTIVE, false).apply()
        stopService(Intent(this, JarvisAlarmPlaybackService::class.java)
            .setAction(JarvisAlarmPlaybackService.ACTION_STOP))
        handler.removeCallbacks(restartTask)
        finishCommandRecognizer()
        pausePocketRecognizer()
        sendStatus(
            "स्थिति: Alarm रुक गया — अब आपसे बात कर रहा हूँ",
            "अलार्म रोक दिया। अपना जवाब बोलें; JARVIS alarm message और पिछली बातचीत का संदर्भ AI को देगा।"
        )
        updateNotification("Alarm stopped — listening for your response")
        recognizerRetries = 0
        commandCaptureRetries = 0
        englishFallbackAttempted = false
        requestedCommandLocale = "hi-IN"
        wakeDetectedAtMs = SystemClock.elapsedRealtime()
        handler.postDelayed({
            if (!stopped) {
                handlingWakeWord.set(true)
                startCommandRecognition()
            }
        }, 180)
    }

    private fun handleWakeWord(words: String) {
        if (stopped) return
        val phrase = normalizeWakePhrase(words)
        Log.i(TAG, "Wake phrase detected: $phrase")
        handler.removeCallbacks(restartTask)
        pausePocketRecognizer()

        if ((alarmSessionActive || getSharedPreferences(JarvisAlarmPlaybackService.ALARM_PREFS, MODE_PRIVATE)
                .getBoolean(JarvisAlarmPlaybackService.PREF_ACTIVE, false)) && isAlarmStopPhrase(phrase)
        ) {
            interruptAlarmAndListen()
            return
        }
        if (phrase in setOf("stop jarvis", "jarvis stop")) {
            speakThen("ठीक है सर। JARVIS बंद किया जा रहा है।") { stopSelf() }
            return
        }

        englishFallbackAttempted = false
        requestedCommandLocale = "hi-IN"
        recognizerRetries = 0
        commandCaptureRetries = 0
        wakeDetectedAtMs = SystemClock.elapsedRealtime()
        sendStatus("स्थिति: JARVIS ने wake phrase सुन लिया — अब command सुन रहा है", "अभी अपना सवाल या command बोलें।")
        updateNotification("Wake phrase heard — listening for your command")
        handler.postDelayed({
            if (!stopped && handlingWakeWord.get()) startCommandRecognition()
        }, 120)
    }

    private fun addWakeAliasPronunciations(dictionary: File) {
        val originalLines = dictionary.readLines()
        val overrides = customWakePronunciations()
        val retainedLines = originalLines.filterNot { line ->
            overrides.keys.any { word -> line.startsWith("$word ") || line.startsWith("$word(") }
        }
        val existing = retainedLines.joinToString("\n", postfix = "\n")
        val additions = mutableListOf(
            "JERVIS JH AA1 R V IH0 S",
            "CHARVIS JH AA1 R V IH0 S",
            "JARVISS JH AA1 R V IH0 S"
        )
        overrides.forEach { (word, phones) -> additions.add("$word $phones") }
        val letterPhones = mapOf(
            'a' to "AE1", 'b' to "B IY1", 'c' to "S IY1", 'd' to "D IY1",
            'e' to "IY1", 'f' to "EH1 F", 'g' to "JH IY1", 'h' to "EY1 CH",
            'i' to "AY1", 'j' to "JH EY1", 'k' to "K EY1", 'l' to "EH1 L",
            'm' to "EH1 M", 'n' to "EH1 N", 'o' to "OW1", 'p' to "P IY1",
            'q' to "K Y UW1", 'r' to "AA1 R", 's' to "EH1 S", 't' to "T IY1",
            'u' to "Y UW1", 'v' to "V IY1", 'w' to "D AH1 B AH0 L Y UW0",
            'x' to "EH1 K S", 'y' to "W AY1", 'z' to "Z IY1"
        )
        val wordsAlreadyDefined = retainedLines.mapNotNull {
            it.substringBefore(" ").takeIf { word -> word.isNotBlank() }
        }.toSet()
        customWakeNames().flatMap { it.split(" ") }.distinct().forEach { word ->
            val upper = word.uppercase(Locale.ROOT)
            if (word.matches(Regex("[a-z]{2,24}")) && upper !in wordsAlreadyDefined && upper !in overrides) {
                // Prefer CMUdict pronunciations; use spelling fallback only when no CMU entry exists.
                val fallback = word.mapNotNull { letterPhones[it] }.joinToString(" ")
                if (fallback.isNotBlank()) additions.add("$upper $fallback")
            }
        }
        val missing = additions.distinct().filter { entry ->
            val word = entry.substringBefore(" ")
            !Regex("(?m)^" + Regex.escape(word) + "\\s").containsMatchIn(existing)
        }
        dictionary.writeText(existing + missing.joinToString("\n", postfix = if (missing.isEmpty()) "" else "\n"))
    }

    private fun buildWakeKeywordFile(): File {
        val prefs = getSharedPreferences(PROFILE_PREFS, MODE_PRIVATE)
        val alarmActive = alarmSessionActive ||
            getSharedPreferences(JarvisAlarmPlaybackService.ALARM_PREFS, MODE_PRIVATE)
                .getBoolean(JarvisAlarmPlaybackService.PREF_ACTIVE, false)
        val sensitivity = prefs.getInt(PREF_WAKE_SENSITIVITY, 2).coerceIn(0, 2)
        // PocketSphinx: smaller KWS threshold = more sensitive and more false positives.
        val singleWordThreshold = listOf("1e-24", "1e-27", "1e-30")[sensitivity]
        val phraseThreshold = listOf("1e-27", "1e-30", "1e-33")[sensitivity]
        val aliasesEnabled = prefs.getBoolean("wake_phrase_phonetic_aliases", true)
        val phrases = mutableListOf<String>()

        if (prefs.getBoolean("wake_phrase_jarvis", true)) {
            phrases.add("jarvis /$singleWordThreshold/")
            if (aliasesEnabled) {
                phrases.add("jervis /$singleWordThreshold/")
                phrases.add("charvis /$singleWordThreshold/")
                phrases.add("jarviss /$singleWordThreshold/")
            }
        }
        if (prefs.getBoolean("wake_phrase_hello_jarvis", true)) {
            phrases.add("hello jarvis /$phraseThreshold/")
            if (aliasesEnabled) phrases.add("hello charvis /$phraseThreshold/")
        }
        if (prefs.getBoolean("wake_phrase_hi_jarvis", true)) {
            phrases.add("hi jarvis /$phraseThreshold/")
            if (aliasesEnabled) phrases.add("hi charvis /$phraseThreshold/")
        }
        if (prefs.getBoolean("wake_phrase_wake_up_jarvis", true)) {
            phrases.add("wake up jarvis /$phraseThreshold/")
            if (aliasesEnabled) phrases.add("wake up charvis /$phraseThreshold/")
            phrases.add("wake jarvis /$phraseThreshold/")
        }
        if (prefs.getBoolean("wake_phrase_hey_jarvis", true)) {
            phrases.add("hey jarvis /$phraseThreshold/")
            if (aliasesEnabled) phrases.add("hey charvis /$phraseThreshold/")
        }
        if (alarmActive) {
            phrases.add("stop jarvis /$phraseThreshold/")
            phrases.add("jarvis stop /$phraseThreshold/")
            phrases.add("stop alarm /$phraseThreshold/")
            phrases.add("stop the alarm /$phraseThreshold/")
            phrases.add("alarm stop /$phraseThreshold/")
        }
        if (phrases.isEmpty()) phrases.add("jarvis /$singleWordThreshold/")
        customWakeNames().forEach { name -> phrases.add(name + " /$phraseThreshold/") }
        val file = File(filesDir, "jarvis-wake-keywords.list")
        file.writeText(phrases.distinct().joinToString("\n", postfix = "\n"))
        return file
    }

    // Copy model assets ourselves instead of relying on PocketSphinx Assets.syncAssets(),
    // which failed on some Android 14/15 devices while resolving sync/cmudict-en-us.dict.
    private fun copyBundledModelFiles(): File {
        val root = File(filesDir, "jarvis-model")
        val files = listOf(
            "cmudict-en-us.dict",
            "en-us-ptm/feat.params",
            "en-us-ptm/mdef",
            "en-us-ptm/means",
            "en-us-ptm/noisedict",
            "en-us-ptm/sendump",
            "en-us-ptm/transition_matrices",
            "en-us-ptm/variances"
        )
        for (relative in files) {
            val destination = File(root, relative)
            val assetPath = "sync/$relative"
            assets.open(assetPath).use { input -> if (input.read() < 0) throw IllegalStateException("Packaged model asset is empty: $assetPath") }
            if (destination.isFile && destination.length() > 0L) continue
            destination.parentFile?.mkdirs()
            val temporary = File(destination.parentFile, destination.name + ".tmp")
            try {
                assets.open("sync/$relative").use { input ->
                    FileOutputStream(temporary).use { output -> input.copyTo(output) }
                }
                if (!temporary.isFile || temporary.length() == 0L) {
                    throw IllegalStateException("Model file खाली है: $relative")
                }
                if (destination.exists()) destination.delete()
                if (!temporary.renameTo(destination)) {
                    temporary.copyTo(destination, overwrite = true)
                    temporary.delete()
                }
            } catch (e: Exception) {
                temporary.delete()
                throw IllegalStateException("Model asset copy failed: sync/$relative — ${e.message}", e)
            }
        }
        return root
    }

    private fun initializePocketSphinx() {
        if (stopped || initializing || handlingWakeWord.get()) return
        val existing = pocketRecognizer
        if (existing != null) {
            try {
                var started = existing.startListening(SEARCH_NAME)
                if (!started) {
                    existing.cancel()
                    started = existing.startListening(SEARCH_NAME)
                }
                if (!started) throw IllegalStateException("PocketSphinx startListening returned false")
                sendStatus("स्थिति: JARVIS सक्रिय है — “Jarvis” बोलें", "Wake-word listener फिर से चालू है। अगली command के लिए Jarvis बोलें।")
                updateNotification("Listening — say Jarvis")
                return
            } catch (e: Exception) {
                Log.w(TAG, "Reusing PocketSphinx failed; rebuilding recognizer", e)
                releasePocketRecognizer()
            }
        }
        initializing = true
        sendStatus("स्थिति: Offline wake-word model लोड हो रहा है", "पहली बार model files तैयार होने में कुछ सेकंड लग सकते हैं।")

        Thread {
            var newRecognizer: PocketSpeechRecognizer? = null
            try {
                val assetDirectory = copyBundledModelFiles()
                val modelDirectory = File(assetDirectory, "en-us-ptm")
                val dictionary = File(assetDirectory, "cmudict-en-us.dict")
                if (!modelDirectory.isDirectory || !dictionary.isFile) {
                    throw IllegalStateException("Offline model/dictionary files नहीं मिले: $assetDirectory")
                }

                addWakeAliasPronunciations(dictionary)
                val keywordFile = buildWakeKeywordFile()
                val wakeSensitivity = getSharedPreferences(PROFILE_PREFS, MODE_PRIVATE)
                    .getInt(PREF_WAKE_SENSITIVITY, 2).coerceIn(0, 2)
                val keywordThreshold = listOf(1e-24f, 1e-27f, 1e-30f)[wakeSensitivity]
                newRecognizer = SpeechRecognizerSetup.defaultSetup()
                    .setAcousticModel(modelDirectory)
                    .setDictionary(dictionary)
                    .setKeywordThreshold(keywordThreshold)
                    .getRecognizer()

                newRecognizer.addListener(pocketListener)
                newRecognizer.addKeywordSearch(SEARCH_NAME, keywordFile)

                val readyRecognizer = newRecognizer
                handler.post {
                    initializing = false
                    if (stopped || handlingWakeWord.get()) {
                        try { readyRecognizer.shutdown() } catch (_: Exception) {}
                    } else {
                        pocketRecognizer = readyRecognizer
                        try {
                            readyRecognizer.startListening(SEARCH_NAME)
                            sendStatus("स्थिति: JARVIS सक्रिय है — “Jarvis” बोलें", "Offline wake-word detection चालू है। Home दबाने या screen lock करने के बाद भी notification दिखनी चाहिए।")
                            updateNotification("Offline wake word ready — say Jarvis")
                            Log.i(TAG, "PocketSphinx listening for $WAKE_WORD")
                        } catch (e: Exception) {
                            Log.e(TAG, "Could not start PocketSphinx", e)
                            sendStatus("स्थिति: Wake-word listener फिर शुरू हो रहा है", e.message ?: "PocketSphinx startListening failed")
                            releasePocketRecognizer()
                            speakThen("Wake word listener दोबारा शुरू कर रहा हूँ।") { restartWakeWordEngine(1200) }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "PocketSphinx setup failed", e)
                handler.post {
                    initializing = false
                    try { newRecognizer?.shutdown() } catch (_: Exception) {}
                    sendStatus("स्थिति: Wake-word engine retry हो रहा है", e.message ?: "Model setup failed")
                    speakThen("Wake word engine दोबारा शुरू कर रहा हूँ।") { restartWakeWordEngine(2000) }
                }
            }
        }.start()
    }

    private fun pausePocketRecognizer() {
        val current = pocketRecognizer ?: return
        try { current.stop() } catch (e: Exception) {
            Log.w(TAG, "Could not pause PocketSphinx", e)
        }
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

    private fun startCommandRecognition(
        localeTag: String = "hi-IN",
        isFallback: Boolean = false,
        forceOnline: Boolean = false
    ) {
        if (stopped) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            sendStatus("स्थिति: Android Speech Recognition उपलब्ध नहीं", "Google app / Speech Services install या enable करें।")
            speakThen("Android की आवाज़ पहचान सेवा उपलब्ध नहीं है। Google speech service चालू करें।") {
                restartWakeWordEngine(700)
            }
            return
        }

        try {
            commandRecognizer?.destroy()
            val onDeviceAvailable = !forceOnline &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(this) }.getOrDefault(false)
            var usingOnDeviceRecognizer = false
            val recognizer = if (onDeviceAvailable) {
                runCatching {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(this).also {
                        usingOnDeviceRecognizer = true
                    }
                }.getOrElse {
                    Log.w(TAG, "On-device speech recognizer unavailable; using system recognizer", it)
                    SpeechRecognizer.createSpeechRecognizer(this)
                }
            } else {
                SpeechRecognizer.createSpeechRecognizer(this)
            }
            commandRecognizer = recognizer
            Log.i(TAG, "Command recognizer: ${if (usingOnDeviceRecognizer) "on-device" else "system"} / $localeTag")
            requestedCommandLocale = localeTag
            sendStatus("स्थिति: Hindi + English command सुन रहा हूँ", "अब Hindi या English में बोलें। Speech service इंटरनेट माँग सकती है।")

            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    val elapsed = if (wakeDetectedAtMs > 0L) SystemClock.elapsedRealtime() - wakeDetectedAtMs else -1L
                    Log.i(TAG, "Command microphone ready ${elapsed}ms after wake word")
                    sendStatus("स्थिति: अब बोलिए — JARVIS सुन रहा है", "अपना सवाल या command पूरा बोलें।")
                    sendVisualState("LISTENING", 0.08f)
                    updateNotification("Listening for your question or command")
                    startListeningPulse()
                    runCatching {
                        val vibrator = getSystemService(Vibrator::class.java)
                        if (vibrator?.hasVibrator() == true) {
                            vibrator.vibrate(VibrationEffect.createOneShot(45L, VibrationEffect.DEFAULT_AMPLITUDE))
                        }
                    }
                }

                override fun onBeginningOfSpeech() {
                    startListeningPulse()
                    sendVisualState("LISTENING", 0.30f)
                }
                override fun onRmsChanged(rmsdB: Float) {
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastVisualBroadcastAtMs >= 55L) {
                        lastVisualBroadcastAtMs = now
                        val level = ((rmsdB + 2f) / 14f).coerceIn(0f, 1f)
                        sendVisualState("LISTENING", level)
                    }
                }
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    stopListeningPulse()
                    sendVisualState("THINKING", 0.12f)
                    sendStatus("स्थिति: आपकी आवाज़ समझ रहा हूँ", "Speech recognition परिणाम का इंतज़ार है।")
                }

                override fun onError(error: Int) {
                    if (commandRecognizer !== recognizer) return // stale callback from an old recognizer
                    Log.w(TAG, "Android speech recognizer error: $error")
                    finishCommandRecognizer()
                    if (error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT && conversationSessionActive && !alarmConversationMode) {
                        conversationSessionActive = false
                        sendStatus("स्थिति: Conversation pause", "अभी कोई जवाब नहीं आया। Wake word फिर से सुन रहा हूँ।")
                        restartWakeWordEngine(250)
                        return
                    }
                    if ((error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT) && recognizerRetries < 2) {
                        recognizerRetries++
                        sendStatus("स्थिति: Speech service दोबारा शुरू हो रही है", "Speech service अभी व्यस्त थी; थोड़ी देर में फिर सुन रहा हूँ।")
                        handler.postDelayed({ startCommandRecognition(localeTag, isFallback, forceOnline) }, 450)
                        return
                    }

                    // Prefer local speech recognition when the device has the language model.
                    // If that model cannot recognize this utterance/language, retry once with
                    // Android's regular recognizer instead of leaving the user stuck.
                    val canFallbackOnline = usingOnDeviceRecognizer && error in setOf(
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
                        SpeechRecognizer.ERROR_NETWORK,
                        SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                        SpeechRecognizer.ERROR_SERVER,
                        SpeechRecognizer.ERROR_SERVER_DISCONNECTED
                    )
                    if (canFallbackOnline) {
                        sendStatus("स्थिति: Online speech fallback", "Offline voice model ने command नहीं पहचानी; अब system recognition इस्तेमाल कर रहा हूँ।")
                        handler.postDelayed({ startCommandRecognition(localeTag, isFallback, forceOnline = true) }, 100)
                        return
                    }
                    if (error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT && commandCaptureRetries < 1) {
                        commandCaptureRetries++
                        sendStatus("स्थिति: फिर से सुन रहा हूँ", "आवाज़ नहीं मिली। अभी command बोलें — Jarvis दोबारा बोलने की जरूरत नहीं।")
                        handler.postDelayed({ startCommandRecognition(localeTag, isFallback, forceOnline) }, 180)
                        return
                    }
                    if (!isFallback && localeTag == "hi-IN" && (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED || error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)) {
                        englishFallbackAttempted = true
                        sendStatus("स्थिति: English recognition fallback", "Hindi में command नहीं मिली; अब English recognition भी कोशिश कर रहा हूँ।")
                        handler.postDelayed({ startCommandRecognition("en-IN", true, forceOnline) }, 120)
                        return
                    }
                    val message = when (error) {
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission नहीं मिली।"
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER, SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "Speech service को इंटरनेट या network access चाहिए।"
                        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Hindi/English voice model उपलब्ध नहीं है। Google Speech Services में Hindi और English voice data जोड़ें।"
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "आवाज़ समझ नहीं आई। फिर से Jarvis बोलें।"
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech service व्यस्त है। फिर से Jarvis बोलें।"
                        else -> "आवाज़ पहचानने में समस्या हुई। फिर से Jarvis बोलें।"
                    }
                    sendStatus("स्थिति: Command पहचान नहीं हुई", message)
                    speakThen(message) { restartWakeWordEngine(500) }
                }

                override fun onResults(results: Bundle?) {
                    if (commandRecognizer !== recognizer) return
                    val candidates = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    // Android already orders alternatives by confidence. Do not skip the best
                    // transcript merely because it does not contain one of a hard-coded keywords.
                    val spoken = candidates?.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                    sendVisualState("THINKING", 0.24f)
                    finishCommandRecognizer()
                    commandCaptureRetries = 0
                    wakeDetectedAtMs = 0L
                    if (spoken.isBlank()) {
                        sendStatus("स्थिति: कोई command नहीं मिली", "फिर से “Jarvis” बोलकर आदेश दें।")
                        speakThen("आपकी आवाज़ समझ नहीं आई।") { restartWakeWordEngine(500) }
                    } else {
                        sendStatus("स्थिति: Command मिल गई", "आपने कहा: $spoken")
                        try {
                            answerCommand(spoken)
                        } catch (e: Exception) {
                            Log.e(TAG, "Voice command execution failed", e)
                            val message = e.message ?: "कमांड पूरी नहीं हो सकी।"
                            sendStatus("स्थिति: Command चलाने में त्रुटि", message)
                            speakThen(message) { resumeAfterAssistantSpeak() }
                        }
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                    if (partial.isNotBlank()) {
                        sendVisualState("LISTENING", 0.28f)
                        sendStatus("स्थिति: आपकी बात सुन रहा हूँ", "अभी तक सुना: $partial")
                    }
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, usingOnDeviceRecognizer)
                if (Build.VERSION.SDK_INT >= 33) {
                    putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_LATENCY)
                }
                if (Build.VERSION.SDK_INT >= 34) {
                    putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_QUICK_RESPONSE)
                    putStringArrayListExtra("android.speech.extra.LANGUAGE_SWITCH_ALLOWED_LANGUAGES", arrayListOf("hi-IN", "en-IN"))
                    putStringArrayListExtra("android.speech.extra.LANGUAGE_DETECTION_ALLOWED_LANGUAGES", arrayListOf("hi-IN", "en-IN"))
                }
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(
                    RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,
                    when { alarmConversationMode -> 5000L; conversationSessionActive -> 6000L; else -> 1000L }
                )
                putExtra(
                    RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                    when { alarmConversationMode -> 3500L; conversationSessionActive -> 4000L; else -> 700L }
                )
                // Do not force offline mode: many tablets do not have an offline Hindi model installed.
            }
            recognizer.startListening(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Could not start command recognition", e)
            finishCommandRecognizer()
            val message = "Command सुनने में समस्या हुई: ${e.message ?: "Speech service error"}"
            sendStatus("स्थिति: Speech Recognition error", message)
            speakThen(message) { restartWakeWordEngine(700) }
        }
    }

    private fun setFlashlight(enabled: Boolean): String? {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            return "टॉर्च के लिए Camera permission दें। JARVIS app settings में Camera Allow करें।"
        }
        return try {
            val manager = getSystemService(CameraManager::class.java)
            val cameraId = manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return "इस टैबलेट में CameraManager ने LED flash नहीं बताया।"
            manager.setTorchMode(cameraId, enabled)
            torchEnabled = enabled
            Log.i(TAG, "Torch set to " + enabled + " on " + cameraId)
            null
        } catch (e: Exception) {
            Log.e(TAG, "Torch command failed", e)
            if (enabled) "टॉर्च चालू नहीं हुई। Camera व्यस्त हो सकता है या flash नहीं है।"
            else "टॉर्च बंद नहीं हुई। Camera service ने command अस्वीकार की।"
        }
    }

    private fun openSystemSettings(primary: String, fallback: String) {
        try {
            launchOrNotify("JARVIS • Android Settings", "Tap to open the requested system settings", Intent(primary))
        } catch (first: Exception) {
            try {
                launchOrNotify("JARVIS • Android Settings", "Tap to open system settings", Intent(fallback))
            } catch (second: Exception) {
                Log.e(TAG, "Unable to open system settings", second)
                throw IllegalStateException("Android Settings screen नहीं खुल सकी।", second)
            }
        }
    }

    private fun normalizeSpokenDigits(spoken: String): String {
        val words = mapOf("शून्य" to "0", "जीरो" to "0", "zero" to "0",
            "एक" to "1", "one" to "1", "दो" to "2", "two" to "2",
            "तीन" to "3", "three" to "3", "चार" to "4", "four" to "4",
            "पांच" to "5", "पाँच" to "5", "five" to "5", "छह" to "6", "six" to "6",
            "सात" to "7", "seven" to "7", "आठ" to "8", "eight" to "8",
            "नौ" to "9", "nine" to "9", "दस" to "10", "ten" to "10",
            "ग्यारह" to "11", "eleven" to "11", "बारह" to "12", "twelve" to "12",
            "पंद्रह" to "15", "fifteen" to "15", "बीस" to "20", "twenty" to "20",
            "तीस" to "30", "thirty" to "30", "चालीस" to "40", "forty" to "40",
            "पचास" to "50", "fifty" to "50", "साठ" to "60", "sixty" to "60")
        return spoken.lowercase(Locale.ROOT).split(Regex("\\s+"))
            .joinToString(" ") { token -> words[token] ?: token }
    }

    private fun parsePhoneNumber(spoken: String): String? {
        val normalized = normalizeSpokenDigits(spoken)
        val match = Regex("""(?:\+?\d[\d\s-]{8,16}\d)""").find(normalized) ?: return null
        val digits = match.value.filter { it.isDigit() }
        return digits.takeIf { it.length in 10..15 }
    }

    private fun launchClockAction(target: Intent, title: String, description: String): Boolean {
        return try {
            target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(target)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Direct Clock action unavailable; falling back to notification", e)
            launchOrNotify(title, description, target)
        }
    }

    private fun launchOrNotify(title: String, description: String, target: Intent): Boolean {
        val intent = target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val uiPrefs = getSharedPreferences("jarvis_ui_state", MODE_PRIVATE)
        val visible = uiPrefs.getBoolean("visible", false) &&
            uiPrefs.getInt("visible_pid", -1) == android.os.Process.myPid()
        if (visible) {
            startActivity(intent)
            return true
        }
        val pending = PendingIntent.getActivity(this, (System.nanoTime() % 100000).toInt(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(title)
            .setContentText(description)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(8002, notification)
        sendStatus("स्थिति: खोलने के लिए notification टैप करें", description)
        return false
    }

    // null = app is not installed; "direct" = launched; "notification" = Android requires a tap.
    private fun openInstalledPackage(packageNames: List<String>, appLabel: String): String? {
        for (packageName in packageNames) {
            val launchIntent = packageManager.getLaunchIntentForPackage(packageName) ?: continue
            return if (launchOrNotify("JARVIS • $appLabel", "Tap to open $appLabel", launchIntent)) "direct" else "notification"
        }
        return null
    }

    private fun openPackageOrUrl(packageName: String, fallbackUrl: String): Boolean {
        try {
            val intent = packageManager.getLaunchIntentForPackage(packageName)
                ?: Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl))
            return launchOrNotify("JARVIS • $packageName", "Tap to open $packageName", intent)
        } catch (e: Exception) {
            Log.e(TAG, "Could not open $packageName", e)
            throw IllegalStateException("$packageName app open नहीं हो सकी।", e)
        }
    }

    private fun parseMessageCommand(spoken: String): Pair<String, String>? {
        val digitWords = mapOf("शून्य" to "0", "जीरो" to "0", "zero" to "0", "एक" to "1", "one" to "1", "दो" to "2", "two" to "2", "तीन" to "3", "three" to "3", "चार" to "4", "four" to "4", "पांच" to "5", "पाँच" to "5", "five" to "5", "छह" to "6", "six" to "6", "सात" to "7", "seven" to "7", "आठ" to "8", "eight" to "8", "नौ" to "9", "nine" to "9")
        var normalized = normalizeSpokenDigits(spoken)
        val match = Regex("""(?:\+?\d[\d\s-]{8,16}\d)""").find(normalized) ?: return null
        val phone = match.value
        var message = normalized.substring(match.range.last + 1).trim()
        val fillerPrefix = Regex("""^(whatsapp पर|whatsapp|पर|को|में|message|मैसेज|संदेश|भेजो|भेजना|भेज दो|भेज|send|please send|करो|कहना|लिखो)\s+""")
        while (true) {
            val next = message.replace(fillerPrefix, "").trim()
            if (next == message) break
            message = next
        }
        if (message.startsWith("कि ")) message = message.removePrefix("कि ").trim()
        if (message.isBlank()) return null
        return phone to message
    }
    private fun handleVoiceCodeConfirmation(rawText: String, query: String): Boolean {
        val prefs = getSharedPreferences("jarvis_voice_code_pending", MODE_PRIVATE)
        val action = prefs.getString("action", null) ?: return false
        if (System.currentTimeMillis() > prefs.getLong("expires", 0L)) {
            prefs.edit().clear().apply()
            return false
        }
        val yes = setOf("yes", "हाँ", "हां", "जी हाँ", "जी हां", "confirm", "पुष्टि")
        val no = setOf("no", "नहीं", "नही", "cancel", "रद्द")
        if (query !in yes && query !in no) {
            prefs.edit().clear().apply()
            return false
        }
        val target = prefs.getString("target", "").orEmpty()
        val label = prefs.getString("label", "Voice command").orEmpty()
        prefs.edit().clear().apply()
        if (query in no) {
            speakThen("ठीक है, command cancel कर दी।") { restartWakeWordEngine(450) }
            return true
        }
        val keyguard = getSystemService(android.app.KeyguardManager::class.java)
        if (keyguard?.isKeyguardLocked == true) {
            speakThen("Device unlock करें। सुरक्षा के लिए यह action नहीं चलाया।") { restartWakeWordEngine(450) }
            return true
        }
        when (action) {
            "call_number" -> {
                val digits = target.filter(Char::isDigit)
                if (digits.length !in 7..15 || PhoneNumberUtils.isEmergencyNumber(digits)) {
                    speakThen("यह number call के लिए सुरक्षित नहीं है।") { restartWakeWordEngine(450) }
                } else {
                    val intent = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", target, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    val opened = launchOrNotify("JARVIS • Call review", "Review ${label} and press Call", intent)
                    speakThen(if (opened) "Dialer खुल गया है। Number जाँचकर Call खुद दबाएँ।"
                        else "Call review खोलने के लिए JARVIS notification टैप करें।") { restartWakeWordEngine(500) }
                }
            }
        }
        return true
    }

    private fun launchEmergencySos(macro: VoiceCommandCodeManager.VoiceMacro) {
        if (!EmergencySos.hasRequiredPermissions(this)) {
            speakThen("Emergency WhatsApp तैयार नहीं है। Voice Codes में Background Location Allow करें।") {
                restartWakeWordEngine(500)
            }
            return
        }
        val recipients = EmergencySos.recipients(macro.target)
        if (recipients.isEmpty()) {
            speakThen("Emergency WhatsApp contacts save नहीं हैं। Voice Codes में contacts चुनकर code दोबारा save करें।") {
                restartWakeWordEngine(500)
            }
            return
        }
        if (emergencySosInProgress) {
            speakThen("Emergency alert पहले से भेजी जा रही है।") { restartWakeWordEngine(500) }
            return
        }
        val prefs = getSharedPreferences("jarvis_emergency_sos", MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val lastTrigger = prefs.getLong("last_trigger_at", 0L)
        if (now - lastTrigger in 0L..30_000L) {
            speakThen("Emergency alert अभी हाल में trigger हुई थी। Duplicate emergency alert रोक दिया है।") {
                restartWakeWordEngine(500)
            }
            return
        }
        prefs.edit().putLong("last_trigger_at", now).apply()
        pendingEmergencyRecipients = recipients
        pendingEmergencyLabel = macro.label
        pendingEmergencyCode = macro.code
        emergencySosInProgress = true
        val manager = getSystemService(LocationManager::class.java)
        val hasFineLocation = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val providers = if (hasFineLocation) listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            else listOf(LocationManager.NETWORK_PROVIDER)
        val provider = providers.firstOrNull { name -> runCatching { manager.isProviderEnabled(name) }.getOrDefault(false) }
        if (provider == null) {
            completeEmergencySos(lastKnownEmergencyLocation())
            return
        }
        handler.removeCallbacks(emergencyLocationTimeout)
        handler.postDelayed(emergencyLocationTimeout, 12_000L)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                manager.getCurrentLocation(
                    provider,
                    null,
                    java.util.concurrent.Executor { command -> handler.post { command.run() } }
                ) { location ->
                    if (location != null) handler.post { completeEmergencySos(location) }
                }
            } else {
                @Suppress("DEPRECATION")
                manager.requestSingleUpdate(provider, object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        completeEmergencySos(location)
                    }
                    @Deprecated("Deprecated by Android")
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                    override fun onProviderEnabled(provider: String) = Unit
                    override fun onProviderDisabled(provider: String) = Unit
                }, Looper.getMainLooper())
            }
            sendStatus("स्थिति: Emergency alert तैयार हो रही है", "Location लेकर फोन में मौजूद WhatsApp या WhatsApp Business में message तैयार किया जाएगा।")
        } catch (error: SecurityException) {
            Log.e(TAG, "Emergency location permission changed", error)
            completeEmergencySos(lastKnownEmergencyLocation())
        } catch (error: Exception) {
            Log.e(TAG, "Emergency location request failed", error)
            completeEmergencySos(lastKnownEmergencyLocation())
        }
    }

    private fun lastKnownEmergencyLocation(): Location? {
        val manager = getSystemService(LocationManager::class.java)
        return listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .mapNotNull { provider -> runCatching { manager.getLastKnownLocation(provider) }.getOrNull() }
            .maxByOrNull { it.time }
    }

    private fun completeEmergencySos(location: Location?) {
        if (!emergencySosInProgress) return
        emergencySosInProgress = false
        handler.removeCallbacks(emergencyLocationTimeout)
        val recipients = pendingEmergencyRecipients
        pendingEmergencyRecipients = emptyList()
        val commandLabel = pendingEmergencyLabel.ifBlank { "Emergency" }
        val commandCode = pendingEmergencyCode
        pendingEmergencyLabel = "Emergency"
        pendingEmergencyCode = ""
        val locationUrl = if (location == null) {
            ""
        } else {
            val coordinate = String.format(Locale.US, "%.6f,%.6f", location.latitude, location.longitude)
            "https://maps.google.com/?q=" + coordinate
        }

        val error = EmergencyWhatsAppFlow.start(this, recipients, commandLabel, commandCode, locationUrl)
        if (error != null) {
            sendStatus("स्थिति: WhatsApp emergency alert शुरू नहीं हुई", error)
            speakThen("Boss, $commandLabel code $commandCode failed. $error") {
                restartWakeWordEngine(650)
            }
        } else {
            sendStatus(
                "स्थिति: WhatsApp emergency draft तैयार है",
                "पहले saved contact की WhatsApp chat खुल गई है। नंबर और location जाँचकर Send आप खुद दबाएँ। बाकी contacts के लिए voice code दोबारा चलाएँ।"
            )
            speakThen("Boss, emergency WhatsApp draft तैयार है। नंबर और location जाँचकर Send आप खुद दबाएँ।") {
                restartWakeWordEngine(700)
            }
        }
    }

    private fun executeVoiceCodeCall(macro: VoiceCommandCodeManager.VoiceMacro) {
        val number = macro.target.trim()
        val digits = number.filter(Char::isDigit)
        if (digits.length !in 7..15 || PhoneNumberUtils.isEmergencyNumber(digits)) {
            speakThen("Boss, इस नंबर पर saved direct call नहीं की जा सकती।") { restartWakeWordEngine(500) }
            return
        }
        if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            speakThen("Boss, direct call के लिए Phone permission चाहिए। Voice Codes में एक बार permission Allow करें।") {
                restartWakeWordEngine(500)
            }
            return
        }
        try {
            val call = Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(call)
            speakThen("Boss, ${macro.label} पर call लगाने का आदेश चला दिया है।") {
                restartWakeWordEngine(900)
            }
        } catch (error: SecurityException) {
            Log.e(TAG, "Saved direct call permission denied", error)
            speakThen("Boss, Android ने direct call रोक दी। Phone permission Settings में जाँचें।") {
                restartWakeWordEngine(500)
            }
        } catch (error: Exception) {
            Log.e(TAG, "Saved direct call failed", error)
            speakThen("Boss, call शुरू नहीं हो सकी। SIM और network जाँचें।") {
                restartWakeWordEngine(500)
            }
        }
    }

    private fun handleEverydayVoiceCommand(text: String, query: String): Boolean {
        val q = query.lowercase(Locale.ROOT)
        val hasAny = { words: List<String> -> words.any { q.contains(it) } }
        val timeWords = listOf("current time", "what time", "समय बताओ", "अभी कितने बजे", "टाइम बताओ")
        val dateWords = listOf("current date", "today date", "आज की तारीख", "तारीख बताओ", "आज कौन सी तारीख")
        if (hasAny(timeWords)) {
            val reply = "अभी समय है " + SimpleDateFormat("hh:mm a", Locale("hi", "IN")).format(Date())
            speakThen(reply) { restartWakeWordEngine(450) }; return true
        }
        if (hasAny(dateWords)) {
            val reply = "आज " + SimpleDateFormat("EEEE, d MMMM yyyy", Locale("hi", "IN")).format(Date())
            speakThen(reply) { restartWakeWordEngine(450) }; return true
        }
        if (hasAny(listOf("battery status", "battery level", "बैटरी स्टेटस", "बैटरी कितनी", "बैटरी बताओ"))) {
            val level = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                ?.getIntExtra("level", -1) ?: -1
            val reply = if (level >= 0) "Boss, battery ${level} percent है।" else "Battery status उपलब्ध नहीं है।"
            speakThen(reply) { restartWakeWordEngine(450) }; return true
        }
        if (hasAny(listOf("start recording", "record audio", "रिकॉर्डिंग शुरू", "रिकॉर्डिंग चालू", "रिकॉर्ड करना शुरू"))) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                speakThen("Boss, audio recording के लिए Microphone permission दें।") { restartWakeWordEngine(450) }
            } else startVoiceRecording()
            return true
        }
        if (hasAny(listOf("stop recording", "recording stop", "रिकॉर्डिंग बंद", "रिकॉर्डिंग रोक", "रिकॉर्ड करना बंद"))) {
            stopVoiceRecording(); return true
        }
        if (hasAny(listOf("play latest recording", "latest recording play", "सबसे नई रिकॉर्डिंग", "लेटेस्ट रिकॉर्डिंग चलाओ", "आखिरी रिकॉर्डिंग चलाओ"))) {
            JarvisMusicPlaybackService.playLatest(this)
            speakThen("Boss, latest recording चलाने की कोशिश कर रहा हूँ।") { restartWakeWordEngine(500) }
            return true
        }
        if (hasAny(listOf("open spotify", "spotify खोल", "स्पॉटिफाई खोल"))) {
            val state = openInstalledPackage(listOf("com.spotify.music"), "Spotify")
            val reply = when (state) {
                "direct" -> "Boss, Spotify खोल दिया।"
                "notification" -> "Boss, Spotify खोलने के लिए JARVIS notification टैप करें।"
                else -> "Boss, Spotify इस device में install नहीं है।"
            }
            speakThen(reply) { restartWakeWordEngine(450) }; return true
        }
        if (hasAny(listOf("next song", "next track", "next", "अगला गाना", "अगला song", "अगला", "नेक्स्ट"))) {
            JarvisMusicPlaybackService.control(this, JarvisMusicPlaybackService.ACTION_NEXT)
            speakThen("Boss, अगला गाना।") { restartWakeWordEngine(350) }; return true
        }
        if (hasAny(listOf("previous song", "previous track", "previous", "पिछला गाना", "पिछला song", "पिछला"))) {
            JarvisMusicPlaybackService.control(this, JarvisMusicPlaybackService.ACTION_PREVIOUS)
            speakThen("Boss, पिछला गाना।") { restartWakeWordEngine(350) }; return true
        }
        if (hasAny(listOf("pause music", "music pause", "pause", "गाना रोक", "म्यूजिक रोक", "पॉज म्यूजिक"))) {
            JarvisMusicPlaybackService.control(this, JarvisMusicPlaybackService.ACTION_PAUSE)
            speakThen("Boss, music pause कर दिया।") { restartWakeWordEngine(350) }; return true
        }
        if (hasAny(listOf("resume music", "continue music", "continue", "resume", "music resume", "गाना फिर चलाओ", "म्यूजिक चालू"))) {
            JarvisMusicPlaybackService.control(this, JarvisMusicPlaybackService.ACTION_RESUME)
            speakThen("Boss, music फिर शुरू कर दिया।") { restartWakeWordEngine(350) }; return true
        }
        if (hasAny(listOf("stop music", "music stop", "गाना बंद", "म्यूजिक बंद"))) {
            JarvisMusicPlaybackService.control(this, JarvisMusicPlaybackService.ACTION_STOP)
            speakThen("Boss, music बंद कर दिया।") { restartWakeWordEngine(350) }; return true
        }
        if (hasAny(listOf("play ", "chalao", "bajao", "चलाओ", "बजाओ", "प्ले "))) {
            val playlist = JarvisMusicLibraryStore.findPlaylist(this, q)
            if (playlist != null && playlist.tracks.isNotEmpty()) {
                JarvisMusicPlaybackService.playLibrary(this, playlist.name)
                speakThen("Boss, ${playlist.name} library चला दी है।") { restartWakeWordEngine(450) }
                return true
            }
            val track = JarvisMusicLibraryStore.findTrack(this, q)
            if (track != null) {
                JarvisMusicPlaybackService.playTrack(this, track.title, track.uri)
                speakThen("Boss, ${track.title} चला दिया है।") { restartWakeWordEngine(450) }
                return true
            }
        }
        if (hasAny(listOf("cancel timer", "stop timer", "timer cancel", "टाइमर बंद", "टाइमर कैंसिल", "टाइमर रोक"))) {
            val active = JarvisTaskScheduler.active(this)
            active.forEach { JarvisTaskScheduler.cancel(this, it.id) }
            val reply = if (active.isEmpty()) "Boss, कोई active JARVIS timer नहीं मिला।"
                else "Boss, ${active.size} active timer बंद कर दिए।"
            speakThen(reply) { restartWakeWordEngine(450) }; return true
        }
        if (hasAny(listOf("set alarm", "wake me", "alarm at", "अलार्म लगाओ", "अलार्म सेट", "का अलार्म"))) {
            val normalized = normalizeSpokenDigits(q)
            val match = Regex("""(?:at|for|को|बजे)?\s*(\d{1,2})(?::(\d{2}))?\s*(am|pm)?\b""")
                .find(normalized)
            val hourRaw = match?.groupValues?.get(1)?.toIntOrNull()
            val minute = match?.groupValues?.get(2)?.toIntOrNull() ?: 0
            val meridiem = match?.groupValues?.get(3).orEmpty()
            val hour = when {
                hourRaw == null -> -1
                meridiem == "pm" && hourRaw in 1..11 -> hourRaw + 12
                meridiem == "am" && hourRaw == 12 -> 0
                else -> hourRaw
            }
            if (hour !in 0..23 || minute !in 0..59) {
                speakThen("Boss, alarm का सही समय बताइए। जैसे Jarvis, set alarm at 6 AM.") { restartWakeWordEngine(450) }
            } else {
                val alarm = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(AlarmClock.EXTRA_HOUR, hour)
                    putExtra(AlarmClock.EXTRA_MINUTES, minute)
                    putExtra(AlarmClock.EXTRA_MESSAGE, "JARVIS voice alarm")
                    putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val opened = launchClockAction(alarm, "JARVIS • Alarm", "Set alarm")
                val spokenTime = String.format(Locale.US, "%02d:%02d", hour, minute)
                speakThen(if (opened) "Boss, $spokenTime का alarm set करने का आदेश भेज दिया।"
                    else "Boss, alarm set करने के लिए JARVIS notification टैप करें।") { restartWakeWordEngine(500) }
            }
            return true
        }
        if (hasAny(listOf("create calendar event", "add calendar event", "calendar event", "कैलेंडर इवेंट", "कैलेंडर में जोड़"))) {
            val title = text.replace(Regex("(?i)jarvis|create|add|calendar|event|please|कैलेंडर|इवेंट|बनाओ|जोड़ो|जोड़ना"), " ")
                .replace(Regex("\\s+"), " ").trim().take(100).ifBlank { "JARVIS Event" }
            val event = Intent(Intent.ACTION_INSERT).setData(android.provider.CalendarContract.Events.CONTENT_URI)
                .putExtra(android.provider.CalendarContract.Events.TITLE, title)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val opened = launchOrNotify("JARVIS • Calendar", "Review and save calendar event", event)
            speakThen(if (opened) "Boss, calendar event तैयार है। Calendar में Save दबाएँ।"
                else "Boss, calendar खोलने के लिए JARVIS notification टैप करें।") { restartWakeWordEngine(500) }
            return true
        }
        if (hasAny(listOf("read latest notification", "read notifications", "notification पढ़", "नोटिफिकेशन पढ़", "आखिरी नोटिफिकेशन"))) {
            val phrase = getSharedPreferences(JarvisNotificationListener.PREFS_NAME, MODE_PRIVATE)
                .getString("latest_notification_announcement", "").orEmpty()
            val reply = phrase.ifBlank { "Boss, अभी कोई नया notification text सेव नहीं है। Notification Access ON करें।" }
            speakThen(reply) { restartWakeWordEngine(600) }; return true
        }
        if (hasAny(listOf("announce app notifications", "announce notifications", "notifications announce", "ऐप नोटिफिकेशन सुनाओ", "नोटिफिकेशन एनाउंस"))) {
            getSharedPreferences(JarvisNotificationListener.PREFS_NAME, MODE_PRIVATE).edit()
                .putBoolean(JarvisNotificationListener.PREF_ENABLED, true).apply()
            val settings = Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val opened = launchOrNotify("JARVIS • Notification Access", "Enable spoken app notifications", settings)
            speakThen(if (opened) "Boss, app notifications announce करने के लिए JARVIS Notification Access ON करें।"
                else "Boss, Notification Access settings खोलने के लिए notification टैप करें।") { restartWakeWordEngine(500) }
            return true
        }
        if (hasAny(listOf("announce incoming caller", "caller announce", "incoming caller", "कॉल करने वाले का नाम बताओ", "इनकमिंग कॉलर"))) {
            getSharedPreferences(JarvisNotificationListener.PREFS_NAME, MODE_PRIVATE).edit()
                .putBoolean(JarvisNotificationListener.PREF_ENABLED, true).apply()
            val settings = Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val opened = launchOrNotify("JARVIS • Caller Announcement", "Enable Phone notification access", settings)
            speakThen(if (opened) "Boss, incoming caller name announce करने के लिए Phone notifications सहित JARVIS Notification Access ON करें।"
                else "Boss, Notification Access settings खोलने के लिए notification टैप करें।") { restartWakeWordEngine(500) }
            return true
        }
        return false
    }

    private fun startVoiceRecording() {
        if (voiceRecorder?.isRecording == true) {
            sendStatus("स्थिति: Recording पहले से चालू है", "इसे रोकने के लिए JARVIS notification में Stop recording दबाएँ।")
            return
        }
        handler.removeCallbacks(restartTask)
        finishCommandRecognizer()
        releasePocketRecognizer()
        stopListeningPulse()
        handlingWakeWord.set(true)

        val recorder = JarvisVoiceRecorder(this) { message ->
            handler.post {
                val active = voiceRecorder?.isRecording == true
                sendStatus(
                    if (active) "स्थिति: Audio recording चालू है" else "स्थिति: Recording status",
                    message
                )
                updateNotification(
                    if (active) "RECORDING • Audio file हर 5 मिनट में सेव होगी" else message
                )
            }
        }
        voiceRecorder = recorder
        if (!recorder.start()) {
            voiceRecorder = null
            handlingWakeWord.set(false)
            sendStatus("स्थिति: Recording शुरू नहीं हुई", "Microphone permission और उपलब्ध storage जाँचें।")
            restartWakeWordEngine(700)
            return
        }
        sendStatus(
            "स्थिति: AUDIO RECORDING चालू है",
            "Android का microphone indicator और ongoing notification दिखाई देंगे। हर 5 मिनट में Music/JARVIS Recordings में अलग file सेव होगी। रोकने के लिए notification में Stop recording दबाएँ।"
        )
        updateNotification("RECORDING • 5-minute audio segments • Tap Stop recording to finish")
    }

    private fun stopVoiceRecording() {
        val activeRecorder = voiceRecorder
        if (activeRecorder == null) {
            sendStatus("स्थिति: कोई recording चालू नहीं है", "JARVIS wake-word listening पर वापस जा रहा है।")
            handlingWakeWord.set(false)
            restartWakeWordEngine(450)
            return
        }
        val count = activeRecorder.stop()
        voiceRecorder = null
        sendStatus(
            "स्थिति: Audio recording बंद",
            "$count audio segment सेव हुई। Android Files app के Music/JARVIS Recordings folder में देखें।"
        )
        updateNotification("JARVIS listening — say Jarvis")
        speakThen("Recording बंद कर दी है बॉस। $count audio files सेव हो गई हैं।") {
            handlingWakeWord.set(false)
            restartWakeWordEngine(650)
        }
    }

    private fun startListeningPulse() {
        stopListeningPulse()
        listeningToneGenerator = listeningToneGenerator ?: runCatching {
            ToneGenerator(AudioManager.STREAM_NOTIFICATION, 12)
        }.getOrNull()
        if (listeningToneGenerator == null) return
        listeningPulseActive = true
        runCatching { listeningToneGenerator?.startTone(ToneGenerator.TONE_PROP_BEEP, 65) }
        handler.postDelayed(listeningPulseTask, 2400L)
    }

    private fun stopListeningPulse() {
        listeningPulseActive = false
        handler.removeCallbacks(listeningPulseTask)
        runCatching { listeningToneGenerator?.stopTone() }
    }

    private fun answerIncomingCall(): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return "इस Android version पर direct call pickup उपलब्ध नहीं है।"
        }
        if (checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) {
            return "Incoming call उठाने की permission नहीं मिली। Settings > Permission Center में INCOMING CALL ANSWER Allow करें।"
        }
        return try {
            val telecom = getSystemService(TelecomManager::class.java)
                ?: return "Android Phone call service उपलब्ध नहीं है।"
            @Suppress("DEPRECATION")
            telecom.acceptRingingCall()
            "जी, incoming call उठाने का आदेश भेज दिया है।"
        } catch (e: SecurityException) {
            Log.w(TAG, "Android rejected incoming call answer permission", e)
            "Android ने call उठाने की अनुमति नहीं दी। Permission Center में Incoming Call Answer permission जाँचें।"
        } catch (e: Exception) {
            Log.e(TAG, "Could not answer incoming call", e)
            "इस incoming call को उठाना संभव नहीं हुआ। फोन की calling service जाँचें।"
        }
    }

    private fun finishCommandRecognizer() {
        stopListeningPulse()
        try { commandRecognizer?.cancel() } catch (_: Exception) {}
        try { commandRecognizer?.destroy() } catch (_: Exception) {}
        commandRecognizer = null
    }


    private fun calculateVoiceMath(spoken: String): String? = VoiceMathEngine.calculate(spoken)

    // Whole-word match, so "hi" does not match "Delhi"/"this" and "date" does not match "update".
    private fun has(query: String, word: String): Boolean =
        Regex("\\b" + Regex.escape(word) + "\\b").containsMatchIn(query)

    // Speech services write the same Hindi word with or without nukta (आवाज़ / आवाज, बढ़ा / बढा).
    private fun stripNukta(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace("\u093C", "")

    // "Jarvis time batao" -> "time batao"; a lone "Jarvis" -> "" (so it is not searched on Wikipedia).
    private fun stripWakeWord(text: String): String {
        val builtins = listOf(
            "jarvis", "jervis", "charvis", "jarviss", "जार्विस", "जारविस",
            "जार्वीस", "जारवीस", "चार्विस", "hello jarvis", "hi jarvis",
            "hey jarvis", "wake up jarvis"
        )
        val names = (builtins + customWakeNames()).distinct()
            .sortedByDescending { it.length }
            .joinToString("|") { Regex.escape(it) }
        return text.replace(
            Regex("(?i)^\\s*(?:(?:hello|hi|hey|wake\\s+up)\\s+)?(?:$names)[,।!.?]*\\s*"),
            ""
        ).trim()
    }

    private fun isStopCommand(query: String): Boolean {
        val q = query.replace(Regex("[,।!?]"), " ").replace(Regex("\\s+"), " ")
        // "लाइट बंद हो जाओ" is a torch command, not "stop JARVIS".
        if (listOf("टॉर्च", "torch", "light", "रोशनी").any { q.contains(it) }) return false
        return listOf(
            "बंद हो जा", "stop listening", "stop jarvis", "shutdown jarvis", "shut down jarvis",
            "band ho jao", "jarvis बंद", "jarvis band", "jarvis stop", "जार्विस बंद", "जारविस बंद"
        ).any { q.contains(it) }
    }

    // 1 = volume up, -1 = volume down, 0 = not a volume command
    private fun volumeDirection(query: String): Int {
        val q = stripNukta(query)
        if (!(q.contains("आवाज") || q.contains("वॉल्यूम") || q.contains("वोल्यूम") || q.contains("volume"))) return 0
        val up = listOf("बढ", "तेज", "ज्यादा", "up", "increase", "raise", "louder")
        val down = listOf("कम", "घटा", "धीम", "down", "decrease", "lower", "quieter")
        return when {
            up.any { q.contains(it) } -> 1
            down.any { q.contains(it) } -> -1
            else -> 0
        }
    }

    private fun canonicalizeCommand(spoken: String): String {
        return spoken.lowercase(Locale.ROOT)
            .replace("you tube", "youtube")
            .replace("what's app", "whatsapp")
            .replace("whats app", "whatsapp")
            .replace("what app", "whatsapp")
            .replace("what is app", "whatsapp")
            .replace("whatsap", "whatsapp")
            .replace("what sap", "whatsapp")
            .replace("व्हाट्स ऐप", "whatsapp")
            .replace("व्हाट्सएप", "whatsapp")
            .replace("व्हाट्सअप", "whatsapp")
            .replace("flash light", "flashlight")
            .replace("wi-fi", "wifi")
            .replace("wi fi", "wifi")
            .replace("वाई-फाई", "wifi")
            .replace("वाई फाई", "wifi")
            .replace("वाईफाई", "wifi")
            .replace("blue tooth", "bluetooth")
            .replace("ब्लू टूथ", "ब्लूटूथ")
            .replace("air plane", "airplane")
            .replace("यू ट्यूब", "यूट्यूब")
            .replace("वाट्सएप", "whatsapp")
            .replace("वाट्सऐप", "whatsapp")
            .replace("वॉट्सएप", "whatsapp")
            .replace("वॉट्सऐप", "whatsapp")
            .replace("व्हाट्सऐप", "whatsapp")
            .replace("टोर्च", "टॉर्च")
            .replace("ओपन", "open")
            .replace("खोल दो", "खोलो")
            .replace("लाइट", "light")
            .trim()
    }
    private fun researchQuestion(question: String) {
        sendStatus("स्थिति: Online research चल रही है…", "Online source खोज रहा हूँ: $question")
        Thread {
            var answer: String? = null
            var source: String? = null
            try {
                val isHindi = question.any { it.code in 0x0900..0x097F }
                val host = if (isHindi) "hi.wikipedia.org" else "en.wikipedia.org"
                val encodedQuery = URLEncoder.encode(question, "UTF-8")
                val searchUrl = URL("https://$host/w/api.php?action=query&list=search&format=json&utf8=1&srsearch=$encodedQuery")
                val search = searchUrl.openConnection() as HttpURLConnection
                search.connectTimeout = 8000
                search.readTimeout = 10000
                search.setRequestProperty("User-Agent", "JARVISVoiceAssistant/1.6 (Android)")
                val searchJson = search.inputStream.bufferedReader().use { JSONObject(it.readText()) }
                search.disconnect()
                val hits = searchJson.optJSONObject("query")?.optJSONArray("search")
                if (hits != null && hits.length() > 0) {
                    val title = hits.getJSONObject(0).optString("title")
                    val page = Uri.encode(title.replace(" ", "_"))
                    val summaryUrl = URL("https://$host/api/rest_v1/page/summary/$page")
                    val summary = summaryUrl.openConnection() as HttpURLConnection
                    summary.connectTimeout = 8000
                    summary.readTimeout = 10000
                    summary.setRequestProperty("User-Agent", "JARVISVoiceAssistant/1.6 (Android)")
                    val json = summary.inputStream.bufferedReader().use { JSONObject(it.readText()) }
                    summary.disconnect()
                    val extract = json.optString("extract").trim()
                    if (extract.isNotBlank()) {
                        answer = if (extract.length > 500) extract.take(500).substringBeforeLast(" ") + "…" else extract
                        source = json.optJSONObject("content_urls")?.optJSONObject("desktop")?.optString("page")
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Online research failed", e)
            }
            handler.post {
                val found = answer
                if (!found.isNullOrBlank()) {
                    val sourceLine = if (source.isNullOrBlank()) "" else "\nSource: " + source
                    sendStatus("स्थिति: Research answer मिला", found + sourceLine)
                    speakThen(found) { resumeAfterAssistantSpeak() }
                } else {
                    sendStatus("स्थिति: Online summary नहीं मिली", question)
                    speakThen("इस प्रश्न का भरोसेमंद छोटा उत्तर नहीं मिला। AI backend जोड़कर दोबारा पूछें।") { resumeAfterAssistantSpeak() }
                }
            }
        }.start()
    }


    private fun restoreConversationHistory() {
        if (!conversationHistory.isEmpty() || !conversationHistoryFile.isFile) return
        try {
            val stored = JSONArray(conversationHistoryFile.readText())
            val start = (stored.length() - 60).coerceAtLeast(0)
            for (index in start until stored.length()) {
                val item = stored.optJSONObject(index) ?: continue
                val role = item.optString("role")
                val value = item.optString("text")
                if (role in setOf("user", "assistant") && value.isNotBlank()) {
                    conversationHistory.addLast(JSONObject().put("role", role).put("text", value.take(1200)))
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Saved conversation history could not be restored", e)
        }
    }

    private fun persistConversationHistoryLocked() {
        try {
            val array = JSONArray()
            conversationHistory.forEach { array.put(JSONObject(it.toString())) }
            val temp = File(filesDir, "jarvis_conversation_history.tmp")
            temp.writeText(array.toString())
            if (conversationHistoryFile.exists()) conversationHistoryFile.delete()
            if (!temp.renameTo(conversationHistoryFile)) {
                temp.copyTo(conversationHistoryFile, overwrite = true)
                temp.delete()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Conversation history could not be saved", e)
        }
    }

    private fun addAlarmContextToHistory() {
        val context = alarmSessionContext.trim()
        if (context.isBlank()) return
        val savedLine = "Alarm reminder: $context"
        val alreadySaved = synchronized(conversationHistory) {
            conversationHistory.any { it.optString("text") == savedLine }
        }
        if (!alreadySaved) addConversationMessage("assistant", savedLine)
    }

    private fun addConversationMessage(role: String, value: String) {
        if (value.isBlank()) return
        synchronized(conversationHistory) {
            conversationHistory.addLast(JSONObject().put("role", role).put("text", value.take(1200)))
            while (conversationHistory.size > 60) conversationHistory.removeFirst()
            persistConversationHistoryLocked()
        }
    }

    private fun conversationHistorySnapshot(): JSONArray = JSONArray().also { array ->
        synchronized(conversationHistory) {
            val recent = conversationHistory.toList().takeLast(8)
            recent.forEach { array.put(JSONObject(it.toString())) }
        }
    }

    private fun requestAssistantBackend(
        userText: String,
        alarmContextOverride: String = "",
        allowActions: Boolean = true
    ): Boolean {
        val directGeminiKey = JarvisAiSettings.geminiApiKey(this)
        val endpoint = JarvisAiSettings.endpoint(this)
        if (directGeminiKey.isBlank() && endpoint.isBlank()) return false
        val useDirectGemini = directGeminiKey.isNotBlank()
        speakThen("जी बॉस, समझ गया।")
        val token = if (useDirectGemini) "" else JarvisAiSettings.token(this)
        val history = conversationHistorySnapshot()
        sendStatus("स्थिति: JARVIS AI समझ रहा है…", "आपकी बात का अर्थ और पिछला संदर्भ समझ रहा हूँ।")
        updateNotification("AI assistant is thinking")
        Thread({
            try {
                val profile = getSharedPreferences(PROFILE_PREFS, MODE_PRIVATE)
                val savedName = profile.getString(PREF_USER_NAME, "").orEmpty().trim()
                val savedTitle = profile.getString(PREF_USER_TITLE, "").orEmpty().trim()
                val profiledRequest = if (savedName.isNotBlank() || savedTitle.isNotBlank()) {
                    "User profile: name is " + savedName.ifBlank { "not provided" } +
                        "; preferred form of address is " + savedTitle.ifBlank { "not provided" } +
                        ". Use the preferred form naturally when speaking to the user.\nUser request: " + userText
                } else userText
                val savedMemory = profile.getString(PREF_AI_MEMORY, "").orEmpty().trim()
                val memoryParts = mutableListOf<String>()
                if (savedName.isNotBlank()) memoryParts.add("User name: $savedName")
                if (savedTitle.isNotBlank()) memoryParts.add("Preferred form of address: $savedTitle")
                if (savedMemory.isNotBlank()) memoryParts.add(savedMemory)
                val featurePrefs = getSharedPreferences("jarvis_feature_flags", MODE_PRIVATE)
                if (featurePrefs.getBoolean("personality_enabled", true)) {
                    val serious = JarvisPersonalityManager.shouldStaySerious(this@JarvisService, userText)
                    memoryParts.add(if (serious) "Use a serious, calm and respectful tone for this sensitive topic."
                        else JarvisPersonalityManager.systemStyle(this@JarvisService))
                }
                if (featurePrefs.getBoolean("memory_enabled", true)) {
                    val localMemory = JarvisFeatureStore(this@JarvisService).memoryContext(userText)
                    if (localMemory.isNotBlank()) memoryParts.add("Relevant local memories (non-sensitive):\n" + localMemory.take(1800))
                }
                val documentContext = if (featurePrefs.getBoolean("documents_enabled", true)) {
                    JarvisDocumentIndexer(this@JarvisService, JarvisFeatureStore(this@JarvisService)).retrieve(userText)
                } else JarvisDocumentIndexer.AnswerContext("", emptyList())
                val groundedRequest = if (documentContext.text.isNotBlank()) {
                    profiledRequest + "\n\nRelevant passages from the user's local document library (use these as source material and cite the page/section labels):\n" +
                        documentContext.text.take(5000) + "\n\nIf the passages do not contain the answer, say that clearly."
                } else profiledRequest
                val alarmContext = alarmContextOverride.ifBlank {
                    if (alarmConversationPending) alarmSessionContext else ""
                }
                val memoryContext = memoryParts.joinToString("\n").take(2500)
                val personalityStyle = if (featurePrefs.getBoolean("personality_enabled", true)) {
                    if (JarvisPersonalityManager.shouldStaySerious(this@JarvisService, userText))
                        "Serious, calm, respectful, no humour or sarcasm."
                    else JarvisPersonalityManager.systemStyle(this@JarvisService)
                } else ""
                val response = if (useDirectGemini) {
                    GeminiDirectClient.ask(
                        directGeminiKey,
                        JarvisAiSettings.geminiModel(this@JarvisService),
                        groundedRequest,
                        history,
                        memoryContext,
                        alarmContext,
                        personalityStyle
                    )
                } else {
                    AssistantBackendClient.ask(
                        endpoint, token, groundedRequest, history,
                        memoryContext, alarmContext, personalityStyle
                    )
                }
                handler.post {
                    if (!stopped) handleAssistantBackendResponse(userText, response, allowActions)
                }
            } catch (e: Exception) {
                if (useDirectGemini) {
                    // Never print credential-bearing request context or provider response to logcat.
                    Log.w(TAG, "Direct Gemini request failed; provider details withheld.")
                } else {
                    Log.e(TAG, "AI backend request failed", e)
                }
                handler.post {
                    if (!stopped) {
                        val errorText = e.message.orEmpty()
                        val authRejected = errorText.contains("HTTP 401") ||
                            errorText.contains("client_token_rejected", ignoreCase = true) ||
                            errorText.contains("token is incorrect", ignoreCase = true)
                        val message = when {
                            authRejected && !backendAuthWarningShown -> {
                                backendAuthWarningShown = true
                                "Boss, AI connection verify नहीं हुआ। Settings में VERIFY BACKEND TOKEN चलाएँ।"
                            }
                            authRejected ->
                                "AI अभी उपलब्ध नहीं है। Settings में backend check करें।"
                            errorText.contains("429") ->
                                "JARVIS AI की request limit पूरी हो गई है। थोड़ी देर बाद कोशिश करें।"
                            errorText.contains("GEMINI_API_KEY", ignoreCase = true) ->
                                "AI server setup अधूरा है। Settings में connection details देखें।"
                            errorText.contains("HTTPS") ->
                                "AI backend URL HTTPS होना चाहिए।"
                            errorText.contains("timed out", ignoreCase = true) || errorText.contains("timeout", ignoreCase = true) ->
                                "AI backend जवाब नहीं दे रहा। Internet जाँचें।"
                            else ->
                                "AI connection अभी उपलब्ध नहीं है। बाद में फिर कोशिश करें।"
                        }
                        sendStatus("स्थिति: AI connection error", if (authRejected)
                            "Backend access verify नहीं हुआ। Settings > AI Connection में token test करें."
                            else e.message ?: message)
                        speakThen(message) { resumeAfterAssistantSpeak() }
                    }
                }
            }
        }, "Jarvis-AI-Request").start()
        return true
    }

    private fun handleAssistantBackendResponse(userText: String, result: JSONObject, allowActions: Boolean = true) {
        backendAuthWarningShown = false
        val intent = result.optString("intent", "chat")
        val action = result.optString("action", "none")
        val target = result.optString("target", "")
        val parameters = result.optJSONObject("parameters") ?: JSONObject()
        val generatedReply = result.optString("reply", "").trim()
        val reply = if (allowActions && intent == "action" && action != "none") {
            executeAssistantAction(action, target, parameters)
                ?: "मैं इस device action को सुरक्षित रूप से पूरा नहीं कर पाया।"
        } else {
            generatedReply.ifBlank { "मैं आपकी बात समझ नहीं पाया। कृपया एक बार और बताइए।" }
        }
        addConversationMessage("user", userText)
        addConversationMessage("assistant", reply)
        val sourceArray = result.optJSONArray("sources")
        val sourceDetails = if (sourceArray == null || sourceArray.length() == 0) "" else {
            (0 until sourceArray.length()).mapNotNull { index ->
                sourceArray.optString(index).takeIf { it.startsWith("https://") }
            }.take(5).joinToString("\n")
        }
        val details = if (sourceDetails.isBlank()) reply else "$reply\n\nSources:\n$sourceDetails"
        sendStatus("स्थिति: JARVIS जवाब दे रहा है", details)
        speakThen(reply) { resumeAfterAssistantSpeak() }
    }

    private fun resumeAfterAssistantSpeak() {
        if (alarmConversationMode && !stopped) {
            handler.postDelayed({
                if (!stopped && alarmConversationMode) {
                    finishCommandRecognizer()
                    handlingWakeWord.set(true)
                    startCommandRecognition()
                }
            }, 220)
        } else if (conversationSessionActive && !stopped) {
            handler.postDelayed({
                if (!stopped && conversationSessionActive) {
                    finishCommandRecognizer()
                    handlingWakeWord.set(true)
                    recognizerRetries = 0
                    commandCaptureRetries = 0
                    englishFallbackAttempted = false
                    requestedCommandLocale = "hi-IN"
                    wakeDetectedAtMs = SystemClock.elapsedRealtime()
                    sendStatus(
                        "स्थिति: Conversation जारी — अब सीधे बोलिए",
                        "JARVIS का जवाब पूरा हुआ। अगली बात के लिए wake name दोहराने की जरूरत नहीं है।"
                    )
                    startCommandRecognition()
                }
            }, 260)
        } else {
            restartWakeWordEngine(500)
        }
    }

    private data class ContactPhone(val name: String, val number: String, val primary: Boolean)

    private fun normalizeContactName(value: String): String =
        stripNukta(value.lowercase(Locale.ROOT))
            .replace(Regex("[^a-z0-9\\u0900-\\u097f]"), "")

    private fun extractCallContactTarget(spoken: String): String? {
        val value = canonicalizeCommand(spoken).trim()
        if (value.isBlank()) return null
        val patterns = listOf(
            Regex("""^(?:please\s+)?(?:call|phone|dial)\s+(.+)$""", RegexOption.IGNORE_CASE),
            Regex("""^(.+?)\s+(?:ko\s+)?(?:call|phone)\s*(?:karo|kar|lagao|milao).*$""", RegexOption.IGNORE_CASE),
            Regex("""^(.+?)\s+को\s+(?:कॉल|फोन)\s*(?:करो|कर|लगाओ|मिलाओ|निकालो|निकल).*$"""),
            Regex("""^(?:कॉल|फोन)\s*(?:करो|कर|लगाओ|मिलाओ|निकालो|निकल)\s+(.+)$"""),
            Regex("""^(?:कॉल|फोन)\s+(.+)$""")
        )
        val target = patterns.firstNotNullOfOrNull { pattern ->
            pattern.find(value)?.groupValues?.getOrNull(1)?.trim()
        } ?: return null
        val cleaned = target
            .replace(Regex("""(?i)\s+(please|now|ko|se|par|पर|को|से|कृपया|अभी|करो|लगाओ)$"""), "")
            .trim(' ', ',', '.', '!', '?', '।')
        if (cleaned.isBlank() || cleaned.length > 80 || cleaned.any { it.isDigit() }) return null
        return cleaned
    }

    private fun callContactByName(requestedName: String): String {
        val prefs = getSharedPreferences(PROFILE_PREFS, MODE_PRIVATE)
        if (!prefs.getBoolean(PREF_DIRECT_CALLS_ENABLED, false)) {
            return "Hands-free calling चालू नहीं है। Settings में इसे enable करके Contacts और Phone permissions दें।"
        }
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return "Contacts permission नहीं मिली। JARVIS Settings में Contacts permission Allow करें।"
        }
        if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            return "Phone permission नहीं मिली। JARVIS Settings में Phone permission Allow करें।"
        }

        val requestedKey = normalizeContactName(requestedName)
        if (requestedKey.length < 2) return "किस contact को call करना है? पूरा नाम बोलिए।"
        val contacts = mutableListOf<ContactPhone>()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.IS_PRIMARY
        )
        try {
            contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " COLLATE LOCALIZED ASC"
            )?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numberIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val primaryIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.IS_PRIMARY)
                while (cursor.moveToNext()) {
                    val name = if (nameIndex >= 0) cursor.getString(nameIndex).orEmpty() else ""
                    val number = if (numberIndex >= 0) cursor.getString(numberIndex).orEmpty() else ""
                    val primary = primaryIndex >= 0 && cursor.getInt(primaryIndex) == 1
                    if (name.isNotBlank() && number.isNotBlank()) contacts.add(ContactPhone(name, number, primary))
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Unable to read phone contacts", e)
            return "फोन की contact list पढ़ने में समस्या हुई। Contacts permission जाँचें।"
        }
        if (contacts.isEmpty()) return "फोन की contact list खाली है या उसमें कोई phone number सेव नहीं है।"

        val exact = contacts.filter { normalizeContactName(it.name) == requestedKey }
        val candidates = if (exact.isNotEmpty()) exact else {
            if (requestedKey.length < 4) emptyList() else contacts.filter {
                val key = normalizeContactName(it.name)
                key.startsWith(requestedKey) ||
                    (requestedKey.length >= 5 && key.length >= 5 && levenshteinDistance(key, requestedKey) <= 1)
            }
        }
        if (candidates.isEmpty()) return "$requestedName नाम का contact नहीं मिला। नाम फिर से बोलिए।"

        val byContact = candidates.distinctBy { normalizeContactName(it.name) }
        if (byContact.size > 1) {
            val names = byContact.take(3).joinToString(", ") { it.name }
            return "$requestedName से मिलते-जुलते कई contacts मिले: $names। पूरा नाम बोलिए।"
        }
        val contactName = byContact.first().name
        val phoneOptions = candidates.filter { normalizeContactName(it.name) == normalizeContactName(contactName) }
            .distinctBy { it.number.filter(Char::isDigit) }
        val selected = when {
            phoneOptions.size == 1 -> phoneOptions.first()
            phoneOptions.count { it.primary } == 1 -> phoneOptions.first { it.primary }
            else -> return "$contactName के कई phone numbers सेव हैं। पहले contact में एक primary number चुनें या number स्पष्ट करें।"
        }
        val digits = selected.number.filter(Char::isDigit)
        if (digits.length !in 7..15 || PhoneNumberUtils.isEmergencyNumber(digits)) {
            return "$contactName का नंबर सुरक्षित रूप से call करने योग्य नहीं है।"
        }
        return try {
            val telecom = getSystemService(TelecomManager::class.java)
                ?: return "इस डिवाइस पर Phone calling service उपलब्ध नहीं है।"
            telecom.placeCall(Uri.fromParts("tel", selected.number.trim(), null), Bundle())
            val response = "जी, $contactName को कॉल लगा रहा हूँ।"
            addConversationMessage("user", "Call contact: $contactName")
            addConversationMessage("assistant", response)
            response
        } catch (e: SecurityException) {
            Log.e(TAG, "Direct call permission was rejected", e)
            "सीधे call करने की Phone permission Android ने नहीं दी। Settings में Phone permission Allow करें।"
        } catch (e: Exception) {
            Log.e(TAG, "Could not place contact call", e)
            "$contactName को call नहीं लग सकी। Phone app और SIM जाँचें।"
        }
    }

    private fun levenshteinDistance(left: String, right: String): Int {
        if (left == right) return 0
        if (left.isEmpty()) return right.length
        if (right.isEmpty()) return left.length
        var previous = IntArray(right.length + 1) { it }
        for (i in left.indices) {
            val current = IntArray(right.length + 1)
            current[0] = i + 1
            for (j in right.indices) {
                val cost = if (left[i] == right[j]) 0 else 1
                current[j + 1] = minOf(
                    current[j] + 1,
                    previous[j + 1] + 1,
                    previous[j] + cost
                )
            }
            previous = current
        }
        return previous[right.length]
    }

    /**
     * Execute only a strict local allow-list. The model can suggest an intent, but it never
     * receives Android permissions and cannot launch arbitrary URLs or perform hidden sends/calls.
     */
    private fun executeAssistantAction(action: String, target: String, args: JSONObject): String? {
        return when (action) {
            "flashlight_on", "flashlight_off" -> {
                val turnOn = action == "flashlight_on"
                val error = setFlashlight(turnOn)
                error ?: if (turnOn) "जी सर, टॉर्च चालू कर दी।" else "जी सर, टॉर्च बंद कर दी।"
            }
            "open_app" -> openAppByName(args.optString("app").ifBlank { target })
            "open_settings" -> {
                val setting = args.optString("setting").ifBlank { target }.lowercase(Locale.ROOT)
                when (setting) {
                    "wifi", "internet" -> openSystemSettings(
                        if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIFI_SETTINGS,
                        Settings.ACTION_WIFI_SETTINGS
                    )
                    "bluetooth" -> openSystemSettings(Settings.ACTION_BLUETOOTH_SETTINGS, Settings.ACTION_SETTINGS)
                    "airplane" -> openSystemSettings(Settings.ACTION_AIRPLANE_MODE_SETTINGS, Settings.ACTION_SETTINGS)
                    "display" -> openSystemSettings(Settings.ACTION_DISPLAY_SETTINGS, Settings.ACTION_SETTINGS)
                    "sound", "audio" -> openSystemSettings(Settings.ACTION_SOUND_SETTINGS, Settings.ACTION_SETTINGS)
                    else -> openSystemSettings(Settings.ACTION_SETTINGS, Settings.ACTION_SETTINGS)
                }
                "जी सर, ${setting} settings खोल दी हैं।"
            }
            "get_time" -> "अभी समय है " + SimpleDateFormat("hh:mm a", Locale("hi", "IN")).format(Date())
            "get_date" -> "आज " + SimpleDateFormat("EEEE, d MMMM yyyy", Locale("hi", "IN")).format(Date())
            "get_battery" -> {
                val level = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                    ?.getIntExtra("level", -1) ?: -1
                if (level >= 0) "बैटरी $level प्रतिशत है।" else "बैटरी की जानकारी उपलब्ध नहीं है।"
            }
            "set_alarm" -> {
                val time = args.optString("time")
                val match = Regex("""^(\d{1,2}):(\d{2})$""").find(time)
                val hour = match?.groupValues?.get(1)?.toIntOrNull()
                val minute = match?.groupValues?.get(2)?.toIntOrNull()
                if (hour == null || minute == null || hour !in 0..23 || minute !in 0..59) {
                    "अलार्म का समय स्पष्ट नहीं है। समय फिर से बताइए।"
                } else {
                    val alarm = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                        putExtra(AlarmClock.EXTRA_HOUR, hour)
                        putExtra(AlarmClock.EXTRA_MINUTES, minute)
                        putExtra(AlarmClock.EXTRA_MESSAGE, "JARVIS alarm")
                        putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    }
                    val started = launchClockAction(alarm, "JARVIS • Alarm", "$time का alarm")
                    if (started) "जी, $time बजे का alarm Clock app में सीधे set करने का आदेश भेज दिया है।"
                    else "$time बजे का alarm तैयार है। JARVIS notification टैप करें।"
                }
            }
            "set_timer" -> {
                val minutes = args.optString("minutes").toIntOrNull()
                if (minutes == null || minutes !in 1..1440) "Timer की अवधि स्पष्ट नहीं है। मिनट बताइए।"
                else {
                    val timer = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                        putExtra(AlarmClock.EXTRA_LENGTH, minutes * 60)
                        putExtra(AlarmClock.EXTRA_MESSAGE, "JARVIS timer")
                        putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    }
                    val started = launchClockAction(timer, "JARVIS • Timer", "$minutes मिनट का timer")
                    if (started) "जी, $minutes मिनट का timer सीधे start करने का आदेश भेज दिया है।"
                    else "$minutes मिनट का timer तैयार है। JARVIS notification टैप करें।"
                }
            }
            "open_dialer" -> {
                val phone = args.optString("phone").filter { it.isDigit() || it == '+' }
                val dial = if (phone.isBlank()) Intent(Intent.ACTION_DIAL) else Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone"))
                launchOrNotify("JARVIS • Phone", "Tap to review the number and place the call", dial)
                if (phone.isBlank()) "Phone dialer खोल रहा हूँ।" else "$phone नंबर dialer में तैयार है। Call दबाने से पहले जाँच लें।"
            }
            "prepare_whatsapp_message" -> {
                val phone = args.optString("phone").filter { it.isDigit() }
                val message = args.optString("message").trim()
                if (phone.length !in 10..15 || message.isBlank()) "नंबर या message स्पष्ट नहीं है।"
                else {
                    val link = Uri.parse("https://wa.me/$phone?text=${Uri.encode(message)}")
                    launchOrNotify("JARVIS • WhatsApp message", "Tap to review the recipient and message", Intent(Intent.ACTION_VIEW, link))
                    "WhatsApp message तैयार है। भेजने से पहले recipient और message जाँचकर Send दबाएँ।"
                }
            }
            else -> null
        }
    }

    private fun extractYoutubeSearchQuery(spoken: String): String? {
        val q = canonicalizeCommand(spoken)
        val mentionsYoutube = q.contains("youtube") || q.contains("यूट्यूब")
        val filmRequest = listOf("film", "movie", "फिल्म", "मूवी").any { q.contains(it) } &&
            listOf("dekh", "देख", "play", "watch", "चलाओ", "चला", "open", "खोल").any { q.contains(it) }
        val episodeRequest = listOf("episode", "cartoon", "show", "एपिसोड", "कार्टून", "शो").any { q.contains(it) } &&
            listOf("dekh", "देख", "play", "watch", "चलाओ", "चला", "open", "खोल", "search", "ढूंढ").any { q.contains(it) }
        val explicitVideoPlay = listOf("play ", "watch ", "देखना", "देखनी", "चलाओ", "चला दो", "दिखाओ").any { q.contains(it) }
        if (!mentionsYoutube && !filmRequest && !episodeRequest && !explicitVideoPlay) return null

        val wantsFilm = filmRequest
        val wantsEpisode = episodeRequest
        val cleaned = q
            .replace(Regex("(?i)\\b(jarvis|youtube|you tube|search|play|watch|open|launch|start|please|and|for|me|i|want|to|see|a|an|any|one|movie|film|episode|cartoon|show|video)\\b"), " ")
            .replace(Regex("(यूट्यूब|सर्च|खोजो|खोज|ढूंढो|ढूँढो|करो|पे|पर|खोलो|खोलकर|खोल के|में|मुझे|मेरे लिए|और|कोई सा भी|कोई भी|किसी भी|कोई|एक|की|का|की|फिल्म|मूवी|एपिसोड|कार्टून|वीडियो|शो|देखना है|देखनी है|देखना|देखनी|दिखाओ|चलाओ|चला दो|चालू करो|ओपन करो|शुरू करो)"), " ")
            .replace(Regex("\\s+"), " ").trim()
        if (cleaned.isBlank()) return ""
        val suffix = when {
            wantsFilm -> " full movie"
            wantsEpisode -> " episode"
            else -> ""
        }
        return (cleaned + suffix).trim().take(120)
    }

    private fun openAppByName(requestedName: String): String {
        val name = requestedName.trim()
        if (name.isBlank()) return "कौन-सा app खोलना है?"
        val key = name.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")
        val known = when (key) {
            "whatsapp", "whatsappbusiness" -> openInstalledPackage(listOf("com.whatsapp", "com.whatsapp.w4b"), "WhatsApp")
            "youtube" -> openInstalledPackage(listOf("com.google.android.youtube"), "YouTube")
            "chrome", "googlechrome" -> openInstalledPackage(listOf("com.android.chrome"), "Chrome")
            "camera" -> return try {
                launchOrNotify("JARVIS • Camera", "Tap to open Camera", Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
                "Camera खोल रहा हूँ।"
            } catch (_: Exception) { "Camera app उपलब्ध नहीं है।" }
            "settings", "setting" -> {
                openSystemSettings(Settings.ACTION_SETTINGS, Settings.ACTION_SETTINGS)
                return "Android Settings खोल रहा हूँ।"
            }
            "phone", "dialer" -> {
                launchOrNotify("JARVIS • Phone", "Tap to open the phone dialer", Intent(Intent.ACTION_DIAL))
                return "Phone dialer खोल रहा हूँ।"
            }
            else -> null
        }
        if (known != null) return when (known) {
            "direct" -> "$name खोल रहा हूँ।"
            "notification" -> "$name खोलने के लिए JARVIS notification टैप करें।"
            else -> "$name app install नहीं है। मैंने Chrome या Google Search नहीं खोला।"
        }

        return try {
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val activities = packageManager.queryIntentActivities(launcher, PackageManager.MATCH_DEFAULT_ONLY)
            fun normalizeLabel(value: String) = value.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")
            val target = normalizeLabel(name)
            val exact = activities.filter { normalizeLabel(it.loadLabel(packageManager).toString()) == target }
            val partial = activities.filter { normalizeLabel(it.loadLabel(packageManager).toString()).contains(target) || target.contains(normalizeLabel(it.loadLabel(packageManager).toString())) }
            val matches = if (exact.isNotEmpty()) exact else partial.distinctBy { it.activityInfo.packageName }
            if (matches.size != 1) {
                if (matches.isEmpty()) "$name app install नहीं है।"
                else "$name नाम के कई apps मिले। कृपया पूरा app नाम बताइए।"
            } else {
                val app = matches.first()
                val intent = packageManager.getLaunchIntentForPackage(app.activityInfo.packageName)
                    ?: return "$name को खोलने का तरीका उपलब्ध नहीं है।"
                if (launchOrNotify("JARVIS • $name", "Tap to open $name", intent)) "$name खोल रहा हूँ।"
                else "$name खोलने के लिए JARVIS notification टैप करें।"
            }
        } catch (e: Exception) {
            Log.e(TAG, "Generic app launch failed for $name", e)
            "$name app नहीं खुल सकी।"
        }
    }

    private fun createVoiceTaskTimer(spoken: String): String? {
        val q = canonicalizeCommand(spoken)
        val timerRequest = listOf("timer", "टाइमर", "task", "टास्क", "countdown").any { q.contains(it) }
        if (!timerRequest) return null

        val normalized = normalizeSpokenDigits(q)
        val match = Regex("""(\d{1,4})\s*(seconds?|secs?|sec|minutes?|mins?|min|hours?|hrs?|hr|सेकंड|सेकण्ड|सेकेंड|मिनट|मिन|घंटे|घंटा|घंटों)(?:\s|$)""")
            .find(normalized)
        if (match == null) {
            return "बॉस, कितने मिनट या सेकंड का timer लगाना है? उदाहरण: 10 मिनट का timer।"
        }
        val amount = match.groupValues[1].toLongOrNull() ?: return "Timer का समय समझ नहीं आया।"
        val unit = match.groupValues[2].lowercase(Locale.ROOT)
        val seconds = when {
            unit.startsWith("hour") || unit.startsWith("hr") || unit.startsWith("घंट") -> amount * 3600L
            unit.startsWith("min") || unit.startsWith("मिन") -> amount * 60L
            else -> amount
        }
        if (seconds !in 1L..604800L) return "बॉस, timer 1 सेकंड से 7 दिन तक सेट कर सकते हैं।"

        val title = normalized.replace(match.value, " ")
            .replace(Regex("(?i)\\b(jarvis|timer|task|countdown|start|set|please|for|the|a|an|minute|minutes|second|seconds|hour|hours)\\b"), " ")
            .replace(Regex("(टाइमर|टास्क|कार्य|रिमाइंडर|लगाओ|लगाना|शुरू करो|चालू करो|कर दो|करो|मिनट|सेकंड|घंटा|घंटे|का|की|के लिए|मेरे लिए|दस|पंद्रह|बीस)"), " ")
            .replace(Regex("\\s+"), " ").trim()
            .take(50).ifBlank { "Voice Task" }
        return try {
            JarvisTaskScheduler.create(this, title, seconds, "", true)
            val spokenDuration = when {
                seconds >= 3600 && seconds % 3600L == 0L -> (seconds / 3600L).toString() + " घंटे"
                seconds >= 60 && seconds % 60L == 0L -> (seconds / 60L).toString() + " मिनट"
                else -> seconds.toString() + " सेकंड"
            }
            "बॉस, $title का $spokenDuration timer शुरू कर दिया है। आखिरी 10 सेकंड में countdown होगा और फिर आपका saved completion audio बजेगा।"
        } catch (error: Exception) {
            Log.e(TAG, "Could not create voice task timer", error)
            "बॉस, timer सेव नहीं हो पाया। Task Center में जाकर exact alarm permission जाँचें।"
        }
    }

    private fun handleScreenAutomationCommand(rawText: String, query: String): Boolean {
        val flags = getSharedPreferences("jarvis_feature_flags", MODE_PRIVATE)
        if (!flags.getBoolean("plugins_enabled", false) ||
            !flags.getBoolean("screen_automation_enabled", false)
        ) return false

        val pending = getSharedPreferences("jarvis_pending_actions", MODE_PRIVATE)
        val pendingTarget = pending.getString("screen_click_confirm", null)
        val positive = query.trim() in setOf("yes", "confirm", "do it", "haan", "ha", "हाँ", "हां", "कर दो", "क्लिक करो")
        val negative = query.trim() in setOf("no", "cancel", "नहीं", "ना", "रद्द करो", "मत करो")
        if (pendingTarget != null) {
            if (positive) {
                pending.edit().remove("screen_click_confirm").apply()
                val result = JarvisScreenAutomationService.click(this, pendingTarget)
                speakThen(result) { restartWakeWordEngine(500) }
            } else if (negative) {
                pending.edit().remove("screen_click_confirm").apply()
                speakThen("ठीक है, उस screen option पर क्लिक नहीं किया।") { restartWakeWordEngine(450) }
            } else {
                speakThen("यह sensitive action pending है। आगे बढ़ने के लिए हाँ या cancel बोलें।") {
                    restartWakeWordEngine(450)
                }
            }
            return true
        }

        val command = query.trim()
        val englishClick = Regex("""^(?:please\s+)?(?:click|tap|press|select)\s+(?:on\s+)?(?:the\s+)?(.+)$""")
            .find(command)?.groupValues?.get(1)
        val hindiClick = Regex("""^(.+?)\s*(?:पर\s*)?(?:क्लिक|टैप|दबाओ|दबा दो|चुनो)(?:\s*(?:करो|कर दो))?$""")
            .find(command)?.groupValues?.get(1)
        if (englishClick != null || hindiClick != null) {
            val target = (englishClick ?: hindiClick.orEmpty())
                .replace(Regex("""^(?:the|this|that|इस|उस|ये|यह)\s+""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\s+(?:button|option|tab|बटन|ऑप्शन|विकल्प|पर|को)$""", RegexOption.IGNORE_CASE), "")
                .trim()
            if (target.isBlank() || target in setOf(
                    "this", "that", "button", "option", "ये", "यह", "इस बटन", "इस ऑप्शन", "बटन", "ऑप्शन", "विकल्प"
                )
            ) {
                val visible = JarvisScreenAutomationService.readVisibleElements(this)
                speakThen(visible + "। जिस option पर क्लिक करना है, उसका exact नाम बोलें।") {
                    restartWakeWordEngine(600)
                }
                return true
            }
            if (Regex("""\b(pay|payment|buy|purchase|order|delete|remove|send|submit|transfer|bank|upi|otp|password|pin|subscribe|confirm|allow|permission)\b|भुगतान|पेमेंट|खरीद|ऑर्डर|आर्डर|हटाओ|डिलीट|भेजो|भेज दो|ट्रांसफर|बैंक|ओटीपी|पासवर्ड|पिन|अनुमति|सब्सक्राइब""")
                    .containsMatchIn(target.lowercase(Locale.ROOT))
            ) {
                pending.edit().putString("screen_click_confirm", target).apply()
                speakThen("'" + target + "' sensitive action हो सकता है। क्या आप इसे क्लिक करवाना चाहते हैं? हाँ या नहीं बोलें।") {
                    restartWakeWordEngine(500)
                }
            } else {
                val result = JarvisScreenAutomationService.click(this, target)
                speakThen(result) { restartWakeWordEngine(500) }
            }
            return true
        }

        if (listOf("scroll down", "नीचे स्क्रॉल", "नीचे scroll", "आगे स्क्रॉल").any { command.contains(it) }) {
            speakThen(JarvisScreenAutomationService.scroll(this, true)) { restartWakeWordEngine(450) }
            return true
        }
        if (listOf("scroll up", "ऊपर स्क्रॉल", "ऊपर scroll", "पीछे स्क्रॉल").any { command.contains(it) }) {
            speakThen(JarvisScreenAutomationService.scroll(this, false)) { restartWakeWordEngine(450) }
            return true
        }

        val englishType = Regex("""^(?:type|enter text|write)\s+(.+)$""", RegexOption.IGNORE_CASE)
            .find(rawText.trim())?.groupValues?.get(1)
        val hindiType = Regex("""^(?:लिखो|लिख दो|टाइप करो|टाइप कर दो)\s+(.+)$""")
            .find(rawText.trim())?.groupValues?.get(1)
        val textToType = englishType ?: hindiType
        if (textToType != null) {
            if (Regex("""\b(otp|password|passcode|pin|cvv)\b|ओटीपी|पासवर्ड|पिन|सीवीवी""", RegexOption.IGNORE_CASE)
                    .containsMatchIn(textToType)
            ) {
                speakThen("OTP, password और PIN जैसे secret text को JARVIS से type नहीं करूँगा। इसे खुद manually भरें।") {
                    restartWakeWordEngine(500)
                }
            } else {
                speakThen(JarvisScreenAutomationService.typeText(this, textToType)) {
                    restartWakeWordEngine(500)
                }
            }
            return true
        }

        if (listOf(
                "screen read", "read screen", "read this screen", "screen padh", "screen padho",
                "screen samjho", "स्क्रीन पढ़ो", "स्क्रीन रीड", "स्क्रीन समझाओ", "स्क्रीन समझो"
            ).any { command.contains(it) }) {
            if (!JarvisScreenAutomationService.requestScreenRead(this)) {
                speakThen("Screen read के लिए JARVIS Screen Control Accessibility ON करें और screen पर दोबारा कोशिश करें।") {
                    restartWakeWordEngine(500)
                }
            }
            return true
        }

        if (listOf(
                "read buttons", "screen options", "what can i click", "available buttons",
                "visible options", "बटन पढ़ो", "स्क्रीन विकल्प", "कौन से बटन हैं", "दिख रहे ऑप्शन"
            ).any { command.contains(it) }) {
            speakThen(JarvisScreenAutomationService.readVisibleElements(this)) {
                restartWakeWordEngine(600)
            }
            return true
        }
        if (command in setOf("go back", "back", "वापस जाओ", "पीछे जाओ")) {
            speakThen(JarvisScreenAutomationService.goBack(this)) { restartWakeWordEngine(450) }
            return true
        }
        if (command in setOf("go home", "home screen", "होम स्क्रीन खोलो", "होम पर जाओ")) {
            speakThen(JarvisScreenAutomationService.goHome(this)) { restartWakeWordEngine(450) }
            return true
        }
        return false
    }

    private fun answerCommand(rawText: String) {
        val fullQuery = canonicalizeCommand(rawText)
        if (alarmSessionActive && isAlarmStopPhrase(fullQuery)) {
            interruptAlarmAndListen()
            return
        }
        // Stop Core only when this is not an active alarm interruption.
        if (isStopCommand(fullQuery)) {
            speakThen("ठीक है सर। JARVIS बंद किया जा रहा है।") { stopSelf() }
            return
        }
        // Drop an optional wake phrase from the spoken command itself.
        val text = stripWakeWord(rawText)
        if (text.isBlank()) {
            sendStatus("स्थिति: कोई command नहीं मिली", "फिर से “Jarvis” बोलकर आदेश दें।")
            speakThen("आपने कोई command नहीं बोली।") { restartWakeWordEngine(500) }
            return
        }
        val query = canonicalizeCommand(text)
        val screenContextPrefs = getSharedPreferences("jarvis_screen_context", MODE_PRIVATE)
        val savedScreenText = screenContextPrefs.getString("last_screen_text", "").orEmpty()
        val screenAge = System.currentTimeMillis() - screenContextPrefs.getLong("saved_at", 0L)
        val asksForScreenAnswer = listOf(
            "इसका जवाब", "इसका उत्तर", "इस सवाल का जवाब", "इस सवाल का उत्तर",
            "इस क्वेश्चन का जवाब", "इस question का जवाब", "इस question का answer",
            "क्या जवाब दूँ", "क्या उत्तर दूँ", "मुझे क्या लिखना चाहिए",
            "answer kya du", "question ka answer", "jawab kya du",
            "what should i answer", "how should i reply", "answer this question"
        ).any { query.contains(it) }
        if (savedScreenText.isNotBlank() && screenAge in 0..600_000L && asksForScreenAnswer) {
            val screenPrompt = "The user double-tapped the JARVIS screen reader. Here is the visible screen text:\n" +
                savedScreenText.take(6500) + "\n\nUser asks: " + text +
                "\nExplain the question in simple Hindi and draft a suitable answer the user can review. " +
                "Do not submit, send, click, or make up personal facts; use clear placeholders where needed."
            if (requestAssistantBackend(screenPrompt, allowActions = false)) return
        }
        if (handleVoiceCodeConfirmation(text, query)) return
        val featurePrefs = getSharedPreferences("jarvis_feature_flags", MODE_PRIVATE)
        val featureStore = JarvisFeatureStore(this)
        if (handleScreenAutomationCommand(text, query)) return
        if (JarvisMediaPluginController.isEnabled(this, "spotify") && query.contains("spotify") &&
            listOf("play", "bajao", "chalao", "चलाओ", "बजाओ", "चलाना").any { query.contains(it) }) {
            val trackQuery = text.replace(Regex("(?i)\\b(jarvis|play|spotify|on|please|bajao|chalao)\\b|चलाओ|बजाओ|पर"), " ")
                .replace(Regex("\\s+"), " ").trim()
            if (trackQuery.isBlank()) {
                speakThen("कौन सा song Spotify पर चलाना है?") { restartWakeWordEngine(450) }
            } else {
                speakThen("Spotify पर song खोज रहा हूँ।")
                Thread {
                    try {
                        val result = AssistantBackendClient.pluginPost(
                            JarvisAiSettings.endpoint(this), JarvisAiSettings.token(this),
                            "/api/plugins/spotify/play", JSONObject().put("query", trackQuery)
                        )
                        val reply = "Spotify पर ${result.optString("name")} by ${result.optString("artist")} चला दिया।"
                        handler.post { if (!stopped) speakThen(reply) { restartWakeWordEngine(500) } }
                    } catch (error: Exception) {
                        handler.post { if (!stopped) speakThen("Spotify command पूरी नहीं हुई। ${error.message}") { restartWakeWordEngine(500) } }
                    }
                }.start()
            }
            return
        }
        if (JarvisMediaPluginController.isEnabled(this, "spotify") && query.contains("spotify") &&
            listOf("pause", "stop", "रोक", "बंद").any { query.contains(it) }) {
            val reply = JarvisMediaPluginController.dispatch(
                this, JarvisMediaPluginController.MediaAction.PAUSE
            )
            speakThen(reply) { restartWakeWordEngine(450) }
            return
        }
        val mediaAction = JarvisMediaPluginController.parseAction(query)
        if (mediaAction != null) {
            val provider = when {
                query.contains("spotify") -> "spotify"
                query.contains("youtube") || query.contains("यूट्यूब") -> "youtube"
                JarvisMediaPluginController.isEnabled(this, "spotify") -> "spotify"
                JarvisMediaPluginController.isEnabled(this, "youtube") -> "youtube"
                else -> ""
            }
            if (provider.isBlank()) {
                speakThen("Spotify या YouTube plugin को Feature Center में ON करें।") {
                    restartWakeWordEngine(500)
                }
            } else if (!JarvisMediaPluginController.isEnabled(this, provider)) {
                speakThen(provider + " plugin अभी OFF है। Feature Center में इसे ON करें।") {
                    restartWakeWordEngine(500)
                }
            } else {
                speakThen(JarvisMediaPluginController.dispatch(this, mediaAction)) {
                    restartWakeWordEngine(450)
                }
            }
            return
        }
        if (featurePrefs.getBoolean("plugins_enabled", false) &&
            (query.contains("watch later") || query.contains("बाद में देखना"))) {
            val url = Regex("https?://\\S+", RegexOption.IGNORE_CASE).find(text)?.value
            if (url != null) {
                runCatching { featureStore.addWatchLater(text.removePrefix(url).trim().ifBlank { "Saved link" }, url) }
                    .onSuccess { speakThen("Watch Later में सेव कर दिया।") { restartWakeWordEngine(450) } }
                    .onFailure { speakThen("Link सेव नहीं हो पाया।") { restartWakeWordEngine(450) } }
            } else {
                val latest = featureStore.watchLater().take(5)
                val reply = if (latest.isEmpty()) "Watch Later में अभी कोई link नहीं है।"
                    else "आपकी saved links: " + latest.joinToString("। ") { it.title }
                speakThen(reply) { restartWakeWordEngine(450) }
            }
            return
        }
        if (getSharedPreferences("jarvis_feature_flags", MODE_PRIVATE).getBoolean("screen_enabled", true) &&
            listOf("understand screen", "read my screen", "what is on screen", "screen par kya hai", "screen samjho", "स्क्रीन समझो", "स्क्रीन पर क्या है")
                .any { query.contains(it) }) {
            try {
                startActivity(Intent(this, JarvisScreenUnderstandingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                speakThen("Android screen capture permission approve करें, फिर मैं screen पढ़ूँगा।") { restartWakeWordEngine(700) }
            } catch (error: Exception) {
                speakThen("Screen understanding window नहीं खुल सकी। JARVIS app खोलकर Feature Center से शुरू करें।") { restartWakeWordEngine(500) }
            }
            return
        }
        val pendingMemory = getSharedPreferences("jarvis_pending_actions", MODE_PRIVATE)
        val affirmative = listOf("yes", "confirm", "save it", "haan", "हां", "हाँ", "सेव करो", "ठीक है").any { query == it || query.contains(it) }

        if (pendingMemory.getString("sensitive_memory", null) != null && affirmative) {
            val pending = pendingMemory.getString("sensitive_memory", "").orEmpty()
            pendingMemory.edit().remove("sensitive_memory").apply()
            if (featurePrefs.getBoolean("memory_enabled", true)) {
                featureStore.addMemory(pending, sensitive = true)
                speakThen("Sensitive memory आपकी confirmation के बाद इस device पर save कर दी है।") { restartWakeWordEngine(450) }
            } else speakThen("Memory feature अभी OFF है।") { restartWakeWordEngine(450) }
            return
        }
        if (pendingMemory.getBoolean("confirm_delete_memory", false) && affirmative) {
            pendingMemory.edit().remove("confirm_delete_memory").apply()
            val latest = featureStore.memories(includeSensitive = true).firstOrNull()
            if (latest != null) featureStore.deleteMemory(latest.id)
            speakThen(if (latest != null) "आखिरी saved memory delete कर दी है।" else "Delete करने के लिए memory नहीं मिली।") { restartWakeWordEngine(450) }
            return
        }
        if (listOf("yaad rakhna", "remember that", "remember this", "याद रखना", "इसे याद रखना")
                .any { query.contains(it) }) {
            val memoryText = text.replace(Regex("(?i)remember that|remember this|yaad rakhna|याद रखना|इसे याद रखना"), "").trim()
            if (memoryText.isBlank()) {
                speakThen("क्या याद रखना है बॉस?") { restartWakeWordEngine(400) }
                return
            }
            if (!featurePrefs.getBoolean("memory_enabled", true)) {
                speakThen("Long-term memory अभी OFF है। Feature Center में इसे ON करें।") { restartWakeWordEngine(450) }
                return
            }
            val sensitive = listOf("password", "passcode", "otp", "pin number", "bank account", "card number",
                "medical", "diagnosis", "दवाई", "बीमारी", "ओटीपी", "पासवर्ड", "पिन नंबर", "बैंक अकाउंट")
                .any { memoryText.contains(it, ignoreCase = true) }
            if (sensitive) {
                pendingMemory.edit().putString("sensitive_memory", memoryText).apply()
                speakThen("इसमें sensitive जानकारी हो सकती है। क्या इसे इस device पर save करूँ? हाँ या नहीं बोलें।") { restartWakeWordEngine(450) }
            } else {
                featureStore.addMemory(memoryText)
                speakThen("याद रख लिया बॉस। यह जानकारी आपके device पर save है।") { restartWakeWordEngine(450) }
            }
            return
        }
        if (listOf("mere baare mein kya pata", "what do you know about me", "मेरे बारे में क्या पता", "मेरे बारे में क्या जानते")
                .any { query.contains(it) }) {
            val items = featureStore.memories(includeSensitive = false).take(8)
            val reply = if (items.isEmpty()) "अभी long-term memory में कोई सामान्य जानकारी save नहीं है।"
                else "मुझे आपके बारे में यह बातें याद हैं: " + items.joinToString("। ") { it.text }
            speakThen(reply) { restartWakeWordEngine(500) }
            return
        }
        if (listOf("ye bhool jao", "forget that", "forget this", "इसे भूल जाओ", "ये भूल जाओ", "यह भूल जाओ")
                .any { query.contains(it) }) {
            pendingMemory.edit().putBoolean("confirm_delete_memory", true).apply()
            speakThen("क्या आप आखिरी saved memory delete करना चाहते हैं? हाँ या नहीं बोलें।") { restartWakeWordEngine(450) }
            return
        }
        if (listOf("no", "नहीं", "cancel", "रद्द").any { query == it } &&
            (pendingMemory.contains("sensitive_memory") || pendingMemory.getBoolean("confirm_delete_memory", false))) {
            pendingMemory.edit().clear().apply()
            speakThen("ठीक है, कुछ save या delete नहीं किया।") { restartWakeWordEngine(450) }
            return
        }
        if (featurePrefs.getBoolean("expenses_enabled", true)) {
            if (listOf("undo last expense", "undo expense", "पिछला खर्च हटाओ", "आखिरी खर्च हटाओ").any { query.contains(it) }) {
                val latest = featureStore.expenses(limit = 1).firstOrNull()
                if (latest != null) featureStore.deleteExpense(latest.id)
                speakThen(if (latest != null) "आखिरी expense entry हटा दी।" else "कोई expense entry नहीं मिली।") { restartWakeWordEngine(450) }
                return
            }
            if (listOf("set budget", "budget set", "बजट सेट", "बजट लगाओ").any { query.contains(it) }) {
                val amount = Regex("(\\\\d+(?:[.,]\\\\d{1,2})?)").find(text)?.value?.replace(",", ".")?.toDoubleOrNull()
                val category = when {
                    listOf("food", "chai", "खाना", "चाय").any { query.contains(it) } -> "Food"
                    listOf("fuel", "petrol", "पेट्रोल").any { query.contains(it) } -> "Fuel"
                    listOf("travel", "यात्रा", "ट्रैवल").any { query.contains(it) } -> "Travel"
                    listOf("bill", "बिल", "recharge").any { query.contains(it) } -> "Bills"
                    else -> "Other"
                }
                if (amount != null && amount > 0) {
                    featureStore.setBudget(category, (amount * 100).toLong())
                    speakThen("$category का budget ₹${amount.toLong()} सेट कर दिया।") { restartWakeWordEngine(450) }
                } else speakThen("Budget amount साफ़ नहीं मिला।") { restartWakeWordEngine(450) }
                return
            }
            if (listOf("expense total", "total expenses", "kitna kharch", "कितना खर्च", "कुल खर्च").any { query.contains(it) }) {
                val total = featureStore.expenseTotal() / 100.0
                speakThen("आपका recorded खर्च कुल ₹" + String.format(Locale.US, "%.2f", total) + " है।") { restartWakeWordEngine(450) }
                return
            }
            val parsedExpense = JarvisExpenseParser.parse(text)
            if (parsedExpense != null && (query.contains("rup") || query.contains("₹") ||
                query.contains("chai") || query.contains("tea") || query.contains("petrol") ||
                query.contains("रुप") || query.contains("खर्च"))) {
                featureStore.addExpense(parsedExpense.amountPaise, parsedExpense.category, parsedExpense.note)
                speakThen("₹" + String.format(Locale.US, "%.2f", parsedExpense.amountPaise / 100.0) +
                    " का " + parsedExpense.category + " खर्च save कर दिया।") { restartWakeWordEngine(450) }
                return
            }
        }
        VoiceCommandCodeManager.matchingMacro(this, text)?.let { macro ->
            when (macro.action) {
                "call_number" -> executeVoiceCodeCall(macro)
                "start_recording" -> startVoiceRecording()
                "emergency_sos", "emergency_whatsapp" -> launchEmergencySos(macro)
                "play_music_library" -> {
                    val playlist = JarvisMusicLibraryStore.playlists(this)
                        .firstOrNull { it.name.equals(macro.target.trim(), true) }
                    if (playlist == null || playlist.tracks.isEmpty()) {
                        speakThen("Boss, ${macro.target} music library खाली है या नहीं मिली।") { restartWakeWordEngine(500) }
                    } else {
                        JarvisMusicPlaybackService.playLibrary(this, playlist.name)
                        speakThen("Boss, ${playlist.name} music library चला दी है।") { restartWakeWordEngine(500) }
                    }
                }
                "play_song" -> {
                    val track = JarvisMusicLibraryStore.findTrack(this, macro.target)
                    if (track == null) speakThen("Boss, ${macro.target} नाम का song library में नहीं मिला।") { restartWakeWordEngine(500) }
                    else {
                        JarvisMusicPlaybackService.playTrack(this, track.title, track.uri)
                        speakThen("Boss, ${track.title} चला दिया है।") { restartWakeWordEngine(500) }
                    }
                }
                "open_app" -> {
                    val launch = packageManager.getLaunchIntentForPackage(macro.target.trim())
                    if (launch != null) {
                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        val opened = launchOrNotify("JARVIS • ${macro.label}", "Tap to open ${macro.label}", launch)
                        speakThen(if (opened) "${macro.label} खोल रहा हूँ।" else "${macro.label} खोलने के लिए notification टैप करें।") {
                            restartWakeWordEngine(450)
                        }
                    } else speakThen("यह app इस device में install नहीं है।") { restartWakeWordEngine(450) }
                }
            }
            return
        }
        if (VoiceCommandCodeManager.matchesStartRecordingCode(this, text)) {
            startVoiceRecording()
            return
        }
        if (handleEverydayVoiceCommand(text, query)) return

        if (listOf("end conversation", "stop conversation", "conversation stop", "बातचीत बंद", "कन्वर्सेशन बंद", "बात खत्म")
                .any { query.contains(it) }) {
            conversationSessionActive = false
            speakThen("ठीक है बॉस, बातचीत रोक रहा हूँ। फिर से बुलाइएगा।") { restartWakeWordEngine(350) }
            return
        }

        // Local contact calling takes priority, including when the wake-up conversation is active.
        val callTarget = extractCallContactTarget(text)
        if (callTarget != null) {
            val reply = callContactByName(callTarget)
            addConversationMessage("user", text)
            addConversationMessage("assistant", reply)
            speakThen(reply) {
                if (alarmConversationMode) resumeAfterAssistantSpeak() else restartWakeWordEngine(650)
            }
            return
        }

        if (listOf("remind me", "reminder", "yaad dilana", "याद दिलाना", "रिमाइंडर").any { query.contains(it) }) {
            val parsedReminder = JarvisReminderManager.parse(text)
            if (parsedReminder != null && parsedReminder.atMillis > System.currentTimeMillis()) {
                JarvisReminderManager.schedule(this, featureStore, parsedReminder.title, parsedReminder.atMillis)
                val whenText = java.text.SimpleDateFormat("dd MMM, hh:mm a", Locale.US).format(java.util.Date(parsedReminder.atMillis))
                speakThen("ठीक है बॉस, reminder $whenText के लिए लगा दिया।") { restartWakeWordEngine(450) }
            } else {
                speakThen("Reminder का समय साफ़ नहीं समझ आया। बोलें: remind me in 20 minutes to call home, या remind me tomorrow at 5 pm to study।") { restartWakeWordEngine(450) }
            }
            return
        }
        val timerReply = createVoiceTaskTimer(text)
        if (timerReply != null) {
            addConversationMessage("user", text)
            addConversationMessage("assistant", timerReply)
            speakThen(timerReply) { restartWakeWordEngine(500) }
            return
        }

        // After an alarm interrupt, the first reply is routed straight to Gemini with the
        // saved alarm message and recent history, so it responds as a continuation.
        if (alarmConversationPending) {
            val alarmContext = alarmSessionContext
            alarmConversationPending = false
            if (requestAssistantBackend(text, alarmContext)) return
            val reply = "अलार्म का संदेश याद है, लेकिन AI backend अभी connected नहीं है। AI / URL में connection चालू करें।"
            addConversationMessage("user", text)
            addConversationMessage("assistant", reply)
            speakThen(reply) { restartWakeWordEngine(500) }
            return
        }

        if (alarmConversationMode && requestAssistantBackend(text)) return
        if (listOf("what is my name", "what's my name", "mera naam kya", "मेरा नाम क्या", "मुझे क्या बुलाते").any { query.contains(it) }) {
            val profile = getSharedPreferences(PROFILE_PREFS, MODE_PRIVATE)
            val savedName = profile.getString(PREF_USER_NAME, "").orEmpty().trim()
            val savedTitle = profile.getString(PREF_USER_TITLE, "").orEmpty().trim()
            val answer = when {
                savedName.isNotBlank() && savedTitle.isNotBlank() -> "आपका नाम $savedName है। और मैं आपको $savedTitle कहकर बुलाऊँगा।"
                savedName.isNotBlank() -> "आपका नाम $savedName है।"
                savedTitle.isNotBlank() -> "आपने कहा है कि मैं आपको $savedTitle कहकर बुलाऊँ।"
                else -> "अभी आपने अपना नाम सेव नहीं किया है। JARVIS में Personal Profile खोलकर सेव करें।"
            }
            speakThen(answer) { restartWakeWordEngine(400) }
            return
        }
        val youtubeQuery = extractYoutubeSearchQuery(text)
        if (youtubeQuery != null) {
            val targetUrl = if (youtubeQuery.isBlank()) "https://www.youtube.com" else
                "https://www.youtube.com/results?search_query=" + URLEncoder.encode(youtubeQuery, "UTF-8")
            val youtubeInstalled = packageManager.getLaunchIntentForPackage("com.google.android.youtube") != null
            val searchIntent = if (youtubeQuery.isNotBlank() && youtubeInstalled) {
                Intent("com.google.android.youtube.action.SEARCH")
                    .setPackage("com.google.android.youtube")
                    .putExtra("query", youtubeQuery)
                    .putExtra(Intent.EXTRA_TEXT, youtubeQuery)
            } else {
                Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
                    if (youtubeInstalled) setPackage("com.google.android.youtube")
                }
            }
            val opened = launchOrNotify(
                "JARVIS • YouTube",
                if (youtubeQuery.isBlank()) "Open YouTube" else "YouTube results: $youtubeQuery",
                searchIntent
            )
            val reply = when {
                !opened -> "बॉस, YouTube खोलने के लिए JARVIS notification टैप करें।"
                youtubeQuery.isBlank() -> "बॉस, YouTube खोल दिया।"
                else -> "बॉस, YouTube पर $youtubeQuery के results खोल दिए। सही वीडियो चुनते ही वहाँ playback शुरू कर सकते हैं।"
            }
            speakThen(reply) { restartWakeWordEngine(500) }
            return
        }
        val route = AssistantIntentRouter.classify(text)
        when (route.kind) {
            AssistantIntentRouter.Kind.VOLUME_SET -> {
                val level = route.target.toIntOrNull()?.coerceIn(0, 10) ?: 10
                val audio = getSystemService(AudioManager::class.java)
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val target = ((max * level + 5) / 10).coerceIn(0, max)
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                speakThen("Media sound $level out of 10, यानी लगभग ${level * 10} प्रतिशत कर दिया।") {
                    resumeAfterAssistantSpeak()
                }
                return
            }
            AssistantIntentRouter.Kind.VOLUME_UP -> {
                getSystemService(AudioManager::class.java).adjustStreamVolume(
                    AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0
                )
                speakThen("Media volume बढ़ा दिया।") { resumeAfterAssistantSpeak() }
                return
            }
            AssistantIntentRouter.Kind.VOLUME_DOWN -> {
                getSystemService(AudioManager::class.java).adjustStreamVolume(
                    AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0
                )
                speakThen("Media volume कम कर दिया।") { resumeAfterAssistantSpeak() }
                return
            }
            AssistantIntentRouter.Kind.ANSWER_CALL -> {
                val reply = answerIncomingCall()
                speakThen(reply) { resumeAfterAssistantSpeak() }
                return
            }
            AssistantIntentRouter.Kind.FLASHLIGHT_ON -> {
                val error = setFlashlight(true)
                val reply = error ?: "जी सर, टॉर्च चालू कर दी।"
                speakThen(reply) { restartWakeWordEngine(500) }
                return
            }
            AssistantIntentRouter.Kind.FLASHLIGHT_OFF -> {
                val error = setFlashlight(false)
                val reply = error ?: "जी सर, टॉर्च बंद कर दी।"
                speakThen(reply) { restartWakeWordEngine(500) }
                return
            }
            AssistantIntentRouter.Kind.ASK_FLASHLIGHT -> {
                speakThen("लाइट चालू करनी है या बंद?") { restartWakeWordEngine(500) }
                return
            }
            AssistantIntentRouter.Kind.OPEN_APP -> {
                val reply = openAppByName(route.target)
                speakThen(reply) { restartWakeWordEngine(350) }
                return
            }
            AssistantIntentRouter.Kind.DEVICE_SETTINGS -> {
                val message = when (route.target) {
                    "wifi" -> {
                        val action = if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIFI_SETTINGS
                        openSystemSettings(action, Settings.ACTION_WIFI_SETTINGS)
                        "Internet और Wi-Fi settings खोल दी हैं।"
                    }
                    "bluetooth_on" -> {
                        val enableIntent = Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE)
                        val opened = launchOrNotify("JARVIS • Bluetooth", "Confirm Bluetooth activation", enableIntent)
                        if (opened) "Bluetooth ON करने की system अनुमति माँगी है। पुष्टि करें।" else "Bluetooth ON करने के लिए JARVIS notification टैप करें।"
                    }
                    "bluetooth_off" -> {
                        openSystemSettings(Settings.ACTION_BLUETOOTH_SETTINGS, Settings.ACTION_SETTINGS)
                        "Android सुरक्षा के कारण Bluetooth OFF करने के लिए system settings खोल रहा हूँ।"
                    }
                    "bluetooth" -> {
                        openSystemSettings(Settings.ACTION_BLUETOOTH_SETTINGS, Settings.ACTION_SETTINGS)
                        "Bluetooth settings खोल दी हैं।"
                    }
                    "airplane" -> {
                        openSystemSettings(Settings.ACTION_AIRPLANE_MODE_SETTINGS, Settings.ACTION_SETTINGS)
                        "Airplane mode settings खोल दी हैं।"
                    }
                    "display" -> {
                        openSystemSettings(Settings.ACTION_DISPLAY_SETTINGS, Settings.ACTION_SETTINGS)
                        "Display और brightness settings खोल दी हैं।"
                    }
                    "battery_settings" -> {
                        openSystemSettings(Settings.ACTION_BATTERY_SAVER_SETTINGS, Settings.ACTION_SETTINGS)
                        "Battery Saver settings खोल दी हैं।"
                    }
                    "sound" -> {
                        openSystemSettings(Settings.ACTION_SOUND_SETTINGS, Settings.ACTION_SETTINGS)
                        "Sound और volume settings खोल दी हैं।"
                    }
                    "location" -> {
                        openSystemSettings(Settings.ACTION_LOCATION_SOURCE_SETTINGS, Settings.ACTION_SETTINGS)
                        "Location settings खोल दी हैं।"
                    }
                    "notifications" -> {
                        val opened = launchOrNotify(
                            "JARVIS • Notifications",
                            "Tap to open JARVIS notification settings",
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                        )
                        if (opened) "Notification settings खोल दी हैं।" else "Notification settings खोलने के लिए JARVIS notification टैप करें।"
                    }
                    "privacy" -> {
                        openSystemSettings(Settings.ACTION_PRIVACY_SETTINGS, Settings.ACTION_SETTINGS)
                        "Privacy settings खोल दी हैं।"
                    }
                    "security" -> {
                        openSystemSettings(Settings.ACTION_SECURITY_SETTINGS, Settings.ACTION_SETTINGS)
                        "Security settings खोल दी हैं।"
                    }
                    "storage" -> {
                        openSystemSettings(Settings.ACTION_INTERNAL_STORAGE_SETTINGS, Settings.ACTION_SETTINGS)
                        "Storage settings खोल दी हैं।"
                    }
                    "language" -> {
                        openSystemSettings(Settings.ACTION_INPUT_METHOD_SETTINGS, Settings.ACTION_SETTINGS)
                        "Language और keyboard input settings खोल दी हैं।"
                    }
                    "apps" -> {
                        openSystemSettings(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS, Settings.ACTION_SETTINGS)
                        "Installed apps की settings खोल दी हैं।"
                    }
                    else -> {
                        openSystemSettings(Settings.ACTION_SETTINGS, Settings.ACTION_SETTINGS)
                        "Android Settings खोल दी हैं।"
                    }
                }
                speakThen(message) { restartWakeWordEngine(350) }
                return
            }
            AssistantIntentRouter.Kind.UNKNOWN_ACTION -> {
                val isAppLaunch = Regex("\\b(open|launch|start)\\b").containsMatchIn(route.normalized) ||
                    listOf("खोल", "khol", "open").any { route.normalized.contains(it) }
                if (isAppLaunch && route.target.isNotBlank()) {
                    val reply = openAppByName(route.target)
                    speakThen(reply) { restartWakeWordEngine(500) }
                    return
                }
                if (requestAssistantBackend(text)) return
                val reply = "यह device command अभी उपलब्ध नहीं है। AI backend जोड़ने के बाद मैं इसे समझने की कोशिश करूँगा।"
                speakThen(reply) { restartWakeWordEngine(500) }
                return
            }
            AssistantIntentRouter.Kind.QUESTION,
            AssistantIntentRouter.Kind.CONVERSATION -> {
                conversationSessionActive = true
                val quickReply = when {
                    listOf("who are you", "what is your name", "your name", "tum kaun ho", "aap kaun ho", "tumhara naam", "apna naam").any(query::contains) ->
                        "मैं JARVIS हूँ, आपका personal voice assistant."
                    listOf("how are you", "how r u", "kaise ho", "tum kaise ho", "kya haal").any(query::contains) ->
                        "मैं बढ़िया हूँ सर। आपका आदेश सुनने के लिए तैयार हूँ।"
                    listOf("what can you do", "tum kya kar sakte ho", "kya kar sakte ho").any(query::contains) ->
                        "मैं टॉर्च, apps, Wi-Fi settings, volume, alarm, timer, call और WhatsApp message में मदद कर सकता हूँ। सवालों के जवाब के लिए AI भी इस्तेमाल करता हूँ।"
                    listOf("hello", "hi", "नमस्ते", "हेलो", "नमस्कार", "good morning", "good evening").any(query::contains) ->
                        "नमस्ते सर। मैं आपकी मदद के लिए तैयार हूँ।"
                    listOf("thank you", "thanks", "धन्यवाद", "शुक्रिया").any(query::contains) ->
                        "आपका स्वागत है सर।"
                    else -> null
                }
                if (quickReply != null) {
                    speakThen(quickReply) { resumeAfterAssistantSpeak() }
                    return
                }
                if (requestAssistantBackend(text)) return
                if (route.kind == AssistantIntentRouter.Kind.QUESTION) {
                    researchQuestion(text)
                } else {
                    val reply = "मेरी AI conversation service अभी connect नहीं है। App में AI Backend URL और access token सेट करें।"
                    speakThen(reply) { resumeAfterAssistantSpeak() }
                }
                return
            }
            else -> Unit
        }
        // 3) Phone numbers / alarm / timer / message commands contain digits and "-" — never treat them as maths.
        val mathBlockers = listOf("कॉल", "call", "डायल", "dial", "alarm", "अलार्म", "timer", "टाइमर", "मैसेज", "message", "संदेश", "whatsapp")
        val mathAnswer = if (mathBlockers.any { query.contains(it) }) null else calculateVoiceMath(text)
        if (mathAnswer != null) {
            speakThen(mathAnswer) { restartWakeWordEngine(500) }
            return
        }
        val response = when {
            query.contains("टॉर्च") || query.contains("torch") || query.contains("torchlight") ||
                query.contains("flashlight") || query.contains("flash light") ||
                query.contains("light") || query.contains("रोशनी") -> {
                val turnOff = query.contains("बंद") || query.contains("बन्द") || query.contains("बुझा") ||
                    query.contains("बुझाओ") || query.contains("ऑफ") || query.contains("ओफ") ||
                    Regex("""\b(switch off|turn off|off)\b""").containsMatchIn(query)
                val turnOn = query.contains("चालू") || query.contains("जलाओ") || query.contains("शुरू") ||
                    query.contains("जला दो") || query.contains("ऑन") || query.contains("ओन") ||
                    Regex("""\b(switch on|turn on|on)\b""").containsMatchIn(query)
                when {
                    !turnOff && !turnOn -> "लाइट चालू करनी है या बंद?"
                    else -> {
                        val error = setFlashlight(!turnOff)
                        if (error != null) error else if (turnOff) "लाइट बंद कर दी।" else "लाइट चालू कर दी।"
                    }
                }
            }
            query.contains("airplane") || query.contains("एयरप्लेन") || query.contains("हवाई जहाज") -> {
                openSystemSettings(Settings.ACTION_AIRPLANE_MODE_SETTINGS, Settings.ACTION_SETTINGS)
                "Airplane mode settings खोल दी हैं। Android में mode बदलने के लिए वहाँ switch दबाएँ।"
            }
            query.contains("wifi") || query.contains("वाई फाई") || query.contains("वाईफाई") || query.contains("internet settings") -> {
                val action = if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIFI_SETTINGS
                openSystemSettings(action, Settings.ACTION_WIFI_SETTINGS)
                "Internet और Wi-Fi settings खोल दी हैं।"
            }
            query.contains("bluetooth") || query.contains("ब्लूटूथ") -> {
                openSystemSettings(Settings.ACTION_BLUETOOTH_SETTINGS, Settings.ACTION_SETTINGS)
                "Bluetooth settings खोल दी हैं। Android वहाँ आपको इसे चालू या बंद करने देगा।"
            }
            volumeDirection(query) == 1 -> {
                getSystemService(AudioManager::class.java).adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                "Media volume बढ़ा दिया।"
            }
            volumeDirection(query) == -1 -> {
                getSystemService(AudioManager::class.java).adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                "Media volume कम कर दिया।"
            }
            query.contains("फोन खोलो") || query.contains("डायलर खोलो") || query.contains("open dialer") -> {
                try {
                    launchOrNotify("JARVIS • Phone", "Tap to open the dialer", Intent(Intent.ACTION_DIAL))
                    "Phone dialer खोल रहा हूँ।"
                } catch (e: Exception) {
                    "इस डिवाइस पर Dialer app उपलब्ध नहीं है।"
                }
            }
            query.contains("कॉल") || has(query, "call") || query.contains("फोन लग") || query.contains("डायल") -> {
                val number = parsePhoneNumber(text)
                if (number == null) "किस नंबर पर कॉल करनी है? नंबर बोलिए।"
                else {
                    try {
                        launchOrNotify("JARVIS • Call", "Tap to review and call $number", Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")))
                        "Dialer में $number नंबर तैयार है। कॉल करने के लिए Call दबाएँ।"
                    } catch (e: Exception) {
                        "इस डिवाइस पर Phone या Dialer app उपलब्ध नहीं है।"
                    }
                }
            }
            query.contains("समय") ||
                (query.contains("टाइम") && !query.contains("टाइमर")) ||
                (has(query, "time") && !query.contains("timer")) ->
                "अभी समय है " + SimpleDateFormat("hh:mm a", Locale("hi", "IN")).format(Date())
            query.contains("तारीख") || has(query, "date") ->
                "आज " + SimpleDateFormat("EEEE, d MMMM yyyy", Locale("hi", "IN")).format(Date())
            query.contains("बैटरी") || query.contains("battery") -> {
                val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                    ?.getIntExtra("level", -1) ?: -1
                "बैटरी $battery प्रतिशत है।"
            }
            query.contains("alarm") || query.contains("अलार्म") -> {
                val normalizedTime = normalizeSpokenDigits(query)
                val match = Regex("""(\d{1,2})[:.](\d{2})""").find(normalizedTime)
                var hour = match?.groupValues?.get(1)?.toIntOrNull()
                    ?: Regex("""\b(\d{1,2})\b""").find(normalizedTime)?.groupValues?.get(1)?.toIntOrNull()
                val minute = match?.groupValues?.get(2)?.toIntOrNull() ?: when {
                    query.contains("साढ़े") || query.contains("half") -> 30
                    query.contains("सवा") || query.contains("quarter past") -> 15
                    query.contains("पौने") || query.contains("quarter to") -> 45
                    else -> 0
                }
                if (hour != null && query.contains("पौने")) hour = (hour + 11) % 12
                if (hour != null && hour in 1..11 && (query.contains("शाम") || query.contains("रात") || query.contains("pm") || query.contains("दोपहर"))) hour += 12
                val finalHour = hour
                if (finalHour == null || finalHour !in 0..23 || minute !in 0..59) {
                    "अलार्म का समय स्पष्ट नहीं हुआ। उदाहरण: 07:30 पर अलार्म लगाओ।"
                } else {
                    try {
                        val alarmIntent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                            putExtra(AlarmClock.EXTRA_HOUR, finalHour)
                            putExtra(AlarmClock.EXTRA_MINUTES, minute)
                            putExtra(AlarmClock.EXTRA_MESSAGE, "JARVIS alarm")
                            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        launchOrNotify("JARVIS • Alarm", "Tap to finish setting the alarm", alarmIntent)
                        "Clock app में $finalHour बजकर $minute मिनट का alarm तैयार कर रहा हूँ।"
                    } catch (e: Exception) { "इस टैबलेट पर Clock app नहीं मिली।" }
                }
            }
            query.contains("timer") || query.contains("टाइमर") -> {
                val normalizedTimer = normalizeSpokenDigits(query)
                val amount = Regex("""\b(\d{1,3})\b""").find(normalizedTimer)?.groupValues?.get(1)?.toIntOrNull()
                if (amount == null || amount !in 1..1440) {
                    "Timer का समय बताइए, जैसे 10 मिनट का timer।"
                } else {
                    val seconds = when {
                        query.contains("सेकंड") || query.contains("second") -> amount
                        query.contains("घंट") || query.contains("hour") -> (amount * 3600).coerceAtMost(86400)
                        else -> amount * 60
                    }
                    try {
                        val timerIntent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                            putExtra(AlarmClock.EXTRA_MESSAGE, "JARVIS timer")
                            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        launchOrNotify("JARVIS • Timer", "Tap to start the timer", timerIntent)
                        "$amount का timer Clock app में तैयार है।"
                    } catch (e: Exception) {
                        "इस टैबलेट पर Timer app उपलब्ध नहीं है।"
                    }
                }
            }
            query.contains("camera") || query.contains("कैमरा") -> {
                try {
                    launchOrNotify("JARVIS • Camera", "Tap to open Camera", Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
                    "Camera खोल रहा हूँ।"
                } catch (e: Exception) { "Camera app उपलब्ध नहीं है।" }
            }
            query.contains("chrome") || query.contains("क्रोम") -> when (openInstalledPackage(listOf("com.android.chrome"), "Chrome")) {
                "direct" -> "Chrome खोल रहा हूँ।"
                "notification" -> "Chrome खोलने के लिए JARVIS notification टैप करें।"
                else -> "इस डिवाइस में Chrome app install नहीं है।"
            }
            query.contains("settings") || query.contains("सेटिंग") -> {
                openSystemSettings(Settings.ACTION_SETTINGS, Settings.ACTION_SETTINGS)
                "Android Settings खोल रहा हूँ।"
            }
            query.contains("youtube") || query.contains("यूट्यूब") -> when (openInstalledPackage(listOf("com.google.android.youtube"), "YouTube")) {
                "direct" -> "YouTube खोल रहा हूँ।"
                "notification" -> "YouTube खोलने के लिए JARVIS notification टैप करें।"
                else -> "YouTube app install नहीं है। मैंने Chrome में search नहीं किया।"
            }
            query.contains("whatsapp") &&
                !query.contains("मैसेज") && !query.contains("message") && !query.contains("संदेश") -> when (openInstalledPackage(listOf("com.whatsapp", "com.whatsapp.w4b"), "WhatsApp")) {
                "direct" -> "WhatsApp खोल रहा हूँ।"
                "notification" -> "WhatsApp खोलने के लिए JARVIS notification टैप करें।"
                else -> "WhatsApp app install नहीं है। मैंने Chrome में search नहीं किया।"
            }
            query.contains("मैसेज") || query.contains("message") || query.contains("संदेश") -> {
                val parsed = parseMessageCommand(text)
                if (parsed == null) "नंबर और message स्पष्ट नहीं समझ आया।"
                else {
                    val (phone, message) = parsed
                    val digits = phone.filter { it.isDigit() }
                    if (digits.length !in 10..15 || message.isBlank()) "नंबर या message सही नहीं समझ आया।"
                    else {
                        val explicitSend = listOf("send", "bhej", "भेज", "भेजो", "भेज दो").any { query.contains(it) }
                        val directSendEnabled = getSharedPreferences(PROFILE_PREFS, MODE_PRIVATE)
                            .getBoolean(PREF_DIRECT_WHATSAPP_ENABLED, false)
                        if (explicitSend && directSendEnabled) {
                            val flowError = JarvisWhatsAppSendFlow.start(this, phone, message)
                            if (flowError == null) {
                                "WhatsApp chat में message draft खुल गया है। नंबर और message जाँचकर Send आप खुद दबाएँ। JARVIS अपने-आप message नहीं भेजेगा।"
                            } else {
                                "WhatsApp auto-send शुरू नहीं हुआ: $flowError"
                            }
                        } else {
                            val link = Uri.parse("https://wa.me/$digits?text=${Uri.encode(message)}")
                            try {
                                launchOrNotify("JARVIS • WhatsApp message", "Tap to review the recipient and message", Intent(Intent.ACTION_VIEW, link))
                                "WhatsApp chat तैयार है। नंबर और message जाँचकर Send आप खुद दबाएँ। JARVIS अपने-आप message नहीं भेजेगा।"
                            } catch (e: Exception) { "WhatsApp message screen नहीं खुल सकी।" }
                        }
                    }
                }
            }
            query.contains("नमस्ते") || query.contains("हेलो") || has(query, "hello") || has(query, "hi") ->
                "नमस्ते सर। मैं आपकी मदद के लिए तैयार हूँ।"
            query.contains("तुम कौन") || query.contains("कौन हो") || query.contains("who are you") ->
                "मैं JARVIS हूँ, आपका voice assistant."
            isStopCommand(query) ->
                "ठीक है सर। JARVIS बंद किया जा रहा है।"
            else -> {
                val actionWords = listOf("open ", "launch ", "start ", "turn on", "turn off", "switch on", "switch off", "खोलो", "खोल ", "चालू", "बंद करो", "ओपन")
                if (actionWords.any { query.startsWith(it) }) {
                    "यह app या device command अभी configured नहीं है। Supported commands में WhatsApp, YouTube, Chrome और Light शामिल हैं।"
                } else {
                    researchQuestion(text)
                    return
                }
            }
        }

        val stopRequested = query.contains("बंद हो जाओ") ||
            query.contains("jarvis बंद") ||
            query.contains("stop listening") ||
            query.contains("stop jarvis") ||
            query.contains("band karo") ||
            query.contains("shutdown jarvis")
        if (stopRequested) {
            speakThen(response) { stopSelf() }
        } else {
            speakThen(response) { restartWakeWordEngine(500) }
        }
    }

    private fun restartWakeWordEngine(delayMs: Long) {
        alarmConversationMode = false
        alarmConversationPending = false
        conversationSessionActive = false
        stopListeningPulse()
        handler.removeCallbacks(restartTask)
        handler.postDelayed(restartTask, delayMs)
    }

    private fun speakThen(text: String, after: (() -> Unit)? = null) {
        val preferredTitle = getSharedPreferences(PROFILE_PREFS, MODE_PRIVATE)
            .getString(PREF_USER_TITLE, "").orEmpty().trim()
        val personalizedText = if (preferredTitle.isBlank()) text else
            text.replace(Regex("""(?i)सर|\bsir\b"""), preferredTitle)
        handler.post {
            if (stopped) {
                after?.invoke()
            } else if (!ttsReady) {
                speechQueue.addLast(SpeechRequest(personalizedText, after))
            } else {
                speakNow(personalizedText, after)
            }
        }
    }

    private fun speakNow(text: String, after: (() -> Unit)?) {
        val engine = tts
        if (engine == null || !ttsReady) {
            sendStatus("स्थिति: आवाज़ सेवा तैयार नहीं", "Android Text-to-Speech अभी उपलब्ध नहीं है।")
            after?.invoke()
            return
        }

        val hasHindiText = text.any { it.code in 0x0900..0x097F }
        val speech = when {
            hasHindiText && hindiTtsAvailable -> {
                engine.setLanguage(Locale("hi", "IN"))
                text
            }
            !hasHindiText && englishTtsAvailable -> {
                val enIn = engine.setLanguage(Locale("en", "IN"))
                if (enIn < TextToSpeech.LANG_AVAILABLE) engine.setLanguage(Locale.US)
                text
            }
            hindiTtsAvailable -> {
                engine.setLanguage(Locale("hi", "IN"))
                text
            }
            else -> {
                engine.setLanguage(Locale.US)
                fallbackSpeech(text)
            }
        }
        val profile = getSharedPreferences(PROFILE_PREFS, MODE_PRIVATE)
        val expectedLanguage = if (hasHindiText) "hi" else "en"
        val savedVoiceName = if (expectedLanguage == "hi") {
            profile.getString(PREF_TTS_VOICE_HI, "").orEmpty()
                .ifBlank { profile.getString(PREF_TTS_VOICE, "").orEmpty() }
        } else {
            profile.getString(PREF_TTS_VOICE_EN, "").orEmpty()
                .ifBlank { profile.getString(PREF_TTS_VOICE, "").orEmpty() }
        }
        val matchingVoice = engine.voices?.firstOrNull {
            it.name == savedVoiceName && it.locale.language == expectedLanguage
        }
        if (matchingVoice != null) {
            try { engine.setVoice(matchingVoice) }
            catch (e: Exception) { Log.w(TAG, "Saved Android TTS voice could not be selected", e) }
        }
        val pitch = profile.getFloat(PREF_TTS_PITCH, 1.0f).coerceIn(0.5f, 1.5f)
        val rate = profile.getFloat(PREF_TTS_RATE, 1.0f).coerceIn(0.5f, 2.0f)
        engine.setPitch(pitch)
        engine.setSpeechRate(rate)
        val audioManager = getSystemService(AudioManager::class.java)
        val musicVolume = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: -1
        if (musicVolume == 0) {
            sendStatus("स्थिति: Media volume बंद है", "टैबलेट का Media volume बढ़ाएँ; JARVIS की आवाज़ उसी से निकलती है।")
        } else {
            sendStatus("स्थिति: JARVIS बोल रहा है", "आवाज़: $speech")
        }

        val utteranceId = "jarvis-${System.nanoTime()}"
        if (after != null) {
            speechCallbacks[utteranceId] = after
            val callbackTimeoutMs = (speech.length * 90L).coerceIn(4000L, 45000L)
            handler.postDelayed({
                val fallbackCallback = speechCallbacks.remove(utteranceId)
                if (fallbackCallback != null && !stopped) {
                    Log.w(TAG, "TTS completion callback timed out; resuming wake-word listener")
                    fallbackCallback.invoke()
                }
            }, callbackTimeoutMs)
        }
        val result = try {
            // QUEUE_ADD prevents a later queued response from cancelling the prompt already speaking.
            engine.speak(speech, TextToSpeech.QUEUE_ADD, null, utteranceId)
        } catch (e: Exception) {
            TextToSpeech.ERROR
        }
        if (result == TextToSpeech.ERROR) {
            speechCallbacks.remove(utteranceId)
            sendStatus("स्थिति: Text-to-Speech ने आवाज़ शुरू नहीं की", "TTS speak() ने ERROR लौटाया। Default Text-to-Speech engine और voice data जाँचें।")
            handler.postDelayed({ after?.invoke() }, 500)
        }
    }

    private val speechCallbacks = mutableMapOf<String, () -> Unit>()

    private fun fallbackSpeech(text: String): String = when {
        text == "जी सर?" -> "Yes sir?"
        text == "फिर से बोलिए।" -> "Please say that again."
        text == "आपने कोई command नहीं बोली।" -> "I did not hear a command."
        text.contains("समय") -> "The current time is " + SimpleDateFormat("hh:mm a", Locale.US).format(Date())
        text.contains("तारीख") -> "Today is " + SimpleDateFormat("EEEE, d MMMM yyyy", Locale.US).format(Date())
        text.contains("बैटरी") -> "The battery level is " + (registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra("level", -1) ?: -1) + " percent."
        text.startsWith("मैंने सुना:") -> "I heard your command. " + text.removePrefix("मैंने सुना:")
        else -> "I heard you. Please check the JARVIS app for details."
    }

    override fun onInit(status: Int) {
        handler.post {
            if (status != TextToSpeech.SUCCESS && !defaultTtsFallbackAttempted) {
                val profile = getSharedPreferences(PROFILE_PREFS, MODE_PRIVATE)
                val customPackage = profile.getString(PREF_TTS_ENGINE_PACKAGE, "").orEmpty().isNotBlank()
                if (customPackage) {
                    defaultTtsFallbackAttempted = true
                    Log.w(TAG, "Saved TTS engine failed to initialize; retrying with Android default")
                    profile.edit().remove(PREF_TTS_ENGINE_PACKAGE).apply()
                    try {
                        tts?.shutdown()
                        tts = TextToSpeech(this@JarvisService, this@JarvisService)
                        return@post
                    } catch (error: Exception) {
                        Log.e(TAG, "Default TTS engine fallback could not start", error)
                        tts = null
                    }
                }
            }
            if (status == TextToSpeech.SUCCESS) {
                val engine = tts
                val hindiResult = engine?.setLanguage(Locale("hi", "IN")) ?: TextToSpeech.LANG_NOT_SUPPORTED
                hindiTtsAvailable = hindiResult >= TextToSpeech.LANG_AVAILABLE
                val englishIndiaResult = engine?.setLanguage(Locale("en", "IN")) ?: TextToSpeech.LANG_NOT_SUPPORTED
                val englishUsResult = if (englishIndiaResult >= TextToSpeech.LANG_AVAILABLE) englishIndiaResult else engine?.setLanguage(Locale.US) ?: TextToSpeech.LANG_NOT_SUPPORTED
                englishTtsAvailable = englishUsResult >= TextToSpeech.LANG_AVAILABLE
                when {
                    hindiTtsAvailable && englishTtsAvailable -> {
                        engine?.setLanguage(Locale("hi", "IN"))
                        sendStatus("स्थिति: Hindi + English voice तैयार", "जवाब की भाषा के अनुसार Hindi या English voice चुनी जाएगी।")
                    }
                    hindiTtsAvailable -> {
                        engine?.setLanguage(Locale("hi", "IN"))
                        sendStatus("स्थिति: Hindi voice तैयार", "English voice data नहीं मिली।")
                    }
                    englishTtsAvailable -> {
                        engine?.setLanguage(Locale.US)
                        sendStatus("स्थिति: English voice तैयार", "Hindi voice data नहीं मिली; Hindi जवाब के लिए English fallback होगा।")
                    }
                    else -> {
                        sendStatus("स्थिति: कोई बोलने वाली voice उपलब्ध नहीं", "Android Settings > Text-to-speech output में Google Speech Services और Hindi/English voice data install करें।")
                    }
                }
                tts?.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        handler.post {
                            sendVisualState("SPEAKING", 0.28f)
                            sendStatus("स्थिति: JARVIS बोल रहा है", "Text-to-Speech ने आवाज़ शुरू कर दी है।")
                        }
                    }

                    override fun onAudioAvailable(utteranceId: String?, audio: ByteArray?) {
                        val pcm = audio ?: return
                        if (pcm.size < 2) return
                        var sumSquares = 0.0
                        var samples = 0
                        var index = 0
                        while (index + 1 < pcm.size) {
                            val sample = ((pcm[index + 1].toInt() shl 8) or (pcm[index].toInt() and 0xff)).toShort().toInt()
                            sumSquares += sample.toDouble() * sample.toDouble()
                            samples++
                            index += 2
                        }
                        if (samples > 0) {
                            val rms = kotlin.math.sqrt(sumSquares / samples.toDouble()).toFloat()
                            val level = (rms / 11000f).coerceIn(0.06f, 1f)
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastVisualBroadcastAtMs >= 55L) {
                                lastVisualBroadcastAtMs = now
                                sendVisualState("SPEAKING", level)
                            }
                        }
                    }

                    override fun onDone(utteranceId: String?) {
                        handler.post {
                            sendVisualState("IDLE", 0f)
                            sendStatus("स्थिति: JARVIS ने जवाब बोल दिया", "अगला आदेश देने के लिए “Jarvis” बोलें।")
                            if (utteranceId != null) {
                                val callback = speechCallbacks.remove(utteranceId)
                                if (callback != null) callback.invoke()
                            }
                        }
                    }

                    override fun onError(utteranceId: String?) {
                        handler.post {
                            sendVisualState("IDLE", 0f)
                            sendStatus("स्थिति: आवाज़ निकालने में त्रुटि", "Android TTS ने इस वाक्य को बोलने से मना किया। Hindi/English voice data और Media volume जाँचें।")
                            if (utteranceId != null) {
                                val callback = speechCallbacks.remove(utteranceId)
                                if (callback != null) callback.invoke()
                            }
                        }
                    }
                })
                ttsReady = true
                while (speechQueue.isNotEmpty()) {
                    val request = speechQueue.removeFirst()
                    speakNow(request.text, request.after)
                }
            } else {
                ttsReady = false
                sendStatus("स्थिति: Voice output उपलब्ध नहीं", "TextToSpeech.onInit FAILED. Android Settings > System > Languages & input > Text-to-speech output में engine चुनें और voice data install करें।")
                while (speechQueue.isNotEmpty()) {
                    speechQueue.removeFirst().after?.invoke()
                }
            }
        }
    }

    private fun updateNotification(message: String) {
        val notification = buildNotification("J.A.R.V.I.S voice core", message)
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }

    private fun sendVisualState(mode: String, level: Float = 0f) {
        val intent = Intent(ACTION_VISUAL).setPackage(packageName)
            .putExtra(EXTRA_VISUAL_MODE, mode)
            .putExtra(EXTRA_VISUAL_LEVEL, level.coerceIn(0f, 1f))
        sendBroadcast(intent)
    }

    private fun sendStatus(state: String, description: String) {
        val lowerState = state.lowercase(Locale.ROOT)
        val visualMode = when {
            state.contains("बोल रहा") -> "SPEAKING"
            state.contains("सुन रहा") || state.contains("सक्रिय") -> "LISTENING"
            state.contains("समझ") || state.contains("जवाब दे रहा") || state.contains("Command मिल गई") ||
                lowerState.contains("research") || lowerState.contains("processing") || state.contains("लोड हो रहा") -> "THINKING"
            else -> "IDLE"
        }
        sendVisualState(visualMode, if (visualMode == "LISTENING") 0.06f else if (visualMode == "THINKING") 0.10f else 0f)
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString(PREF_STATUS, state)
            .putString(PREF_DETAIL, description)
            .apply()
        val intent = Intent(ACTION_STATUS).setPackage(packageName)
            .putExtra(EXTRA_STATUS, state)
            .putExtra(EXTRA_DETAIL, description)
        sendBroadcast(intent)
        if (state.contains("सक्रिय") || state.contains("सुन रहा")) {
            updateNotification(description)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (premiumBlocked || !JarvisSubscriptionManager.isPremium(this)) {
            if (intent?.action != ACTION_STOP && intent?.action != ACTION_STOP_RECORDING) {
                sendStatus("स्थिति: Premium locked", "इस feature के लिए Premium subscription चाहिए।")
                stopSelf()
                return START_NOT_STICKY
            }
        }
        if (intent?.action == ACTION_WHATSAPP_SEND_RESULT) {
            val success = intent.getBooleanExtra(EXTRA_WHATSAPP_SEND_SUCCESS, false)
            val detail = intent.getStringExtra(EXTRA_WHATSAPP_SEND_DETAIL).orEmpty()
            handler.post {
                if (!stopped) {
                    handler.removeCallbacks(restartTask)
                    finishCommandRecognizer()
                    pausePocketRecognizer()
                    handlingWakeWord.set(true)
                    sendStatus(
                        if (success) "स्थिति: WhatsApp message sent" else "स्थिति: WhatsApp send की पुष्टि नहीं हुई",
                        detail
                    )
                    speakThen(if (success) "Boss, WhatsApp message भेज दिया गया।" else "Boss, WhatsApp message भेजने की पुष्टि नहीं हुई। $detail") {
                        restartWakeWordEngine(650)
                    }
                }
            }
            return START_STICKY
        }
        if (intent?.action == ACTION_EMERGENCY_WHATSAPP_RESULT) {
            val success = intent.getBooleanExtra(EXTRA_EMERGENCY_SUCCESS, false)
            val sent = intent.getIntExtra(EXTRA_EMERGENCY_SENT, 0)
            val total = intent.getIntExtra(EXTRA_EMERGENCY_TOTAL, 0)
            val detail = intent.getStringExtra(EXTRA_EMERGENCY_DETAIL).orEmpty()
            handler.post {
                if (!stopped) {
                    handler.removeCallbacks(restartTask)
                    finishCommandRecognizer()
                    pausePocketRecognizer()
                    handlingWakeWord.set(true)
                    when {
                        success -> {
                            sendStatus("स्थिति: WhatsApp emergency alert successful", detail)
                            speakThen("Boss, emergency WhatsApp alert successful. $sent of $total messages sent.") {
                                restartWakeWordEngine(700)
                            }
                        }
                        sent > 0 -> {
                            sendStatus("स्थिति: WhatsApp alert partially sent", detail)
                            speakThen("Boss, emergency alert partially successful. $sent of $total messages verified. बाकी नहीं भेजे जा सके।") {
                                restartWakeWordEngine(700)
                            }
                        }
                        else -> {
                            sendStatus("स्थिति: WhatsApp emergency alert failed", detail)
                            speakThen("Boss, emergency WhatsApp alert failed. $detail") {
                                restartWakeWordEngine(700)
                            }
                        }
                    }
                }
            }
            return START_STICKY
        }
        if (intent?.action == ACTION_SCREEN_CONTEXT) {
            val screenText = intent.getStringExtra(EXTRA_SCREEN_TEXT).orEmpty().trim().take(8500)
            handler.post {
                if (!stopped) {
                    handler.removeCallbacks(restartTask)
                    finishCommandRecognizer()
                    releasePocketRecognizer()
                    handlingWakeWord.set(true)
                    if (screenText.isBlank()) {
                        speakThen("इस screen से पढ़ने योग्य text नहीं मिला।") { restartWakeWordEngine(500) }
                    } else {
                        getSharedPreferences("jarvis_screen_context", MODE_PRIVATE).edit()
                            .putString("last_screen_text", screenText)
                            .putLong("saved_at", System.currentTimeMillis())
                            .apply()
                        sendStatus("स्थिति: JARVIS स्क्रीन पढ़ रहा है", screenText.take(5000))
                        val prompt = "नीचे फोन की वर्तमान स्क्रीन पर दिखाई दे रहा text है। इसे सरल और स्पष्ट हिंदी में समझाएँ, " +
                            "बताएँ कि स्क्रीन किस चीज़ के बारे में है और उपयोगकर्ता से कौन-सा सवाल या action माँगा जा रहा है। " +
                            "अंत में पूछें कि उपयोगकर्ता आगे क्या करना चाहते हैं। कोई button न दबाएँ, form submit न करें और कोई message न भेजें।\n\n" +
                            "SCREEN TEXT:\n" + screenText
                        if (!requestAssistantBackend(prompt, allowActions = false)) {
                            speakThen("Screen का text पढ़ लिया है, लेकिन AI backend connected नहीं है। Settings में AI connection चालू करें।") {
                                restartWakeWordEngine(500)
                            }
                        }
                    }
                }
            }
            return START_STICKY
        }
        if (intent?.action == ACTION_SCREEN_IMAGE_RESULT) {
            val analysis = intent.getStringExtra(EXTRA_SCREEN_ANALYSIS).orEmpty().trim()
            handler.post {
                if (!stopped) {
                    handler.removeCallbacks(restartTask)
                    finishCommandRecognizer()
                    releasePocketRecognizer()
                    handlingWakeWord.set(true)
                    if (analysis.isBlank()) {
                        speakThen("Screen का visual result खाली आया। दोबारा कोशिश करें।") { restartWakeWordEngine(500) }
                    } else if (analysis.startsWith("SCREEN_READ_ERROR:")) {
                        val message = analysis.removePrefix("SCREEN_READ_ERROR:").trim()
                        sendStatus("स्थिति: Screen reading में समस्या", message)
                        speakThen(message) { restartWakeWordEngine(600) }
                    } else {
                        getSharedPreferences("jarvis_screen_context", MODE_PRIVATE).edit()
                            .putString("last_screen_text", analysis)
                            .putLong("saved_at", System.currentTimeMillis())
                            .apply()
                        sendStatus("स्थिति: JARVIS ने screen पढ़ ली", analysis)
                        speakThen(analysis.take(2400)) { restartWakeWordEngine(700) }
                    }
                }
            }
            return START_STICKY
        }
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_START_RECORDING) {
            handler.post { if (!stopped) startVoiceRecording() }
            return START_STICKY
        }
        if (intent?.action == ACTION_STOP_RECORDING) {
            handler.post { if (!stopped) stopVoiceRecording() }
            return START_STICKY
        }
        if (intent?.action == ACTION_NOTIFICATION_ANNOUNCEMENT) {
            val announcement = intent.getStringExtra(EXTRA_NOTIFICATION_ANNOUNCEMENT).orEmpty().trim()
            if (announcement.isNotBlank()) handler.post {
                if (!stopped) {
                    handler.removeCallbacks(restartTask)
                    finishCommandRecognizer()
                    pausePocketRecognizer()
                    handlingWakeWord.set(true)
                    sendStatus("स्थिति: Notification सुनाया जा रहा है", announcement)
                    speakThen(announcement) {
                        handlingWakeWord.set(false)
                        restartWakeWordEngine(450)
                    }
                }
            }
        }
        if (intent?.action == ACTION_ALARM_FINISHED) {
            alarmSessionActive = false
            if (!alarmConversationPending && !alarmConversationMode && !stopped) {
                handler.post {
                    handler.removeCallbacks(restartTask)
                    releasePocketRecognizer()
                    handlingWakeWord.set(false)
                    if (!initializing) initializePocketSphinx()
                    else handler.postDelayed({ if (!stopped) initializePocketSphinx() }, 900)
                }
            }
        }
        if (intent?.action == ACTION_ALARM_SESSION) {
            alarmSessionActive = true
            alarmConversationPending = false
            alarmSessionContext = intent.getStringExtra(EXTRA_ALARM_CONTEXT).orEmpty().trim()
                .ifBlank {
                    getSharedPreferences(JarvisAlarmPlaybackService.ALARM_PREFS, MODE_PRIVATE)
                        .getString(JarvisAlarmPlaybackService.PREF_MESSAGE, "").orEmpty().trim()
                }
            if (alarmSessionContext.isNotBlank()) {
                addAlarmContextToHistory()
            }
            handler.post {
                handler.removeCallbacks(restartTask)
                finishCommandRecognizer()
                handlingWakeWord.set(false)
                releasePocketRecognizer()
                if (!initializing) initializePocketSphinx()
                else handler.postDelayed({ if (!stopped) initializePocketSphinx() }, 900)
                sendStatus("स्थिति: Alarm voice-interrupt चालू", "Alarm बजते समय “Stop Jarvis” या “Stop alarm” बोलें।")
            }
        }
        if (intent?.action == ACTION_MANUAL_LISTEN) {
            handler.post {
                handler.removeCallbacks(restartTask)
                finishCommandRecognizer()
                pausePocketRecognizer()
                handlingWakeWord.set(true)
                startCommandRecognition()
            }
        }
        if (intent?.action == ACTION_QUICK_COMMAND) {
            val command = intent.getStringExtra(EXTRA_COMMAND).orEmpty()
            handler.post {
                try {
                    handler.removeCallbacks(restartTask)
                    finishCommandRecognizer()
                    pausePocketRecognizer()
                    handlingWakeWord.set(true)
                    answerCommand(command)
                } catch (e: Exception) {
                    Log.e(TAG, "Quick action failed", e)
                    sendStatus("स्थिति: Command नहीं चली", e.message ?: "Action failed")
                    speakThen("यह command पूरी नहीं हो सकी।") { restartWakeWordEngine(500) }
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopped = true
        handler.removeCallbacks(focusMonitorTask)
        voiceRecorder?.stop()
        voiceRecorder = null
        speechQueue.clear()
        speechCallbacks.clear()
        try { commandRecognizer?.cancel() } catch (_: Exception) {}
        try { commandRecognizer?.destroy() } catch (_: Exception) {}
        commandRecognizer = null
        releasePocketRecognizer()
        stopListeningPulse()
        runCatching { listeningToneGenerator?.release() }
        listeningToneGenerator = null
        try { tts?.stop() } catch (_: Exception) {}
        try { tts?.shutdown() } catch (_: Exception) {}
        tts = null
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) {}
        wakeLock = null
        serviceAliveInProcess = false
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(PREF_RUNNING, false).apply()
        sendStatus("स्थिति: JARVIS बंद है", "Listening बंद है। दोबारा शुरू करने के लिए app खोलें।")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        @Volatile private var serviceAliveInProcess: Boolean = false

        /** True only after this process has successfully promoted the microphone service to foreground. */
        fun isRunningInCurrentProcess(): Boolean = serviceAliveInProcess

        private const val TAG = "JarvisService"
        private const val CHANNEL_ID = "jarvis_mic_foreground_v2"
        private const val NOTIFICATION_ID = 7001
        private const val SEARCH_NAME = "JARVIS_WAKE_SEARCH"
        private const val WAKE_WORD = "jarvis"

        const val ACTION_STATUS = "com.jarvis.nativeassistant.ACTION_STATUS"
        const val ACTION_VISUAL = "com.jarvis.nativeassistant.ACTION_VISUAL"
        const val EXTRA_VISUAL_MODE = "visual_mode"
        const val EXTRA_VISUAL_LEVEL = "visual_level"
        const val ACTION_STOP = "com.jarvis.nativeassistant.ACTION_STOP"
        const val ACTION_START_RECORDING = "com.jarvis.nativeassistant.ACTION_START_RECORDING"
        const val ACTION_STOP_RECORDING = "com.jarvis.nativeassistant.ACTION_STOP_RECORDING"
        const val ACTION_EMERGENCY_WHATSAPP_RESULT = "com.jarvis.nativeassistant.ACTION_EMERGENCY_WHATSAPP_RESULT"
        const val ACTION_WHATSAPP_SEND_RESULT = "com.jarvis.nativeassistant.ACTION_WHATSAPP_SEND_RESULT"
        const val EXTRA_WHATSAPP_SEND_SUCCESS = "whatsapp_send_success"
        const val EXTRA_WHATSAPP_SEND_DETAIL = "whatsapp_send_detail"
        const val EXTRA_EMERGENCY_SUCCESS = "emergency_success"
        const val EXTRA_EMERGENCY_SENT = "emergency_sent"
        const val EXTRA_EMERGENCY_TOTAL = "emergency_total"
        const val EXTRA_EMERGENCY_DETAIL = "emergency_detail"
        const val ACTION_SCREEN_CONTEXT = "com.jarvis.nativeassistant.ACTION_SCREEN_CONTEXT"
        const val EXTRA_SCREEN_TEXT = "screen_text"
        const val ACTION_SCREEN_IMAGE_RESULT = "com.jarvis.nativeassistant.ACTION_SCREEN_IMAGE_RESULT"
        const val EXTRA_SCREEN_ANALYSIS = "screen_analysis"
        const val ACTION_QUICK_COMMAND = "com.jarvis.nativeassistant.ACTION_QUICK_COMMAND"
        const val ACTION_MANUAL_LISTEN = "com.jarvis.nativeassistant.ACTION_MANUAL_LISTEN"
        const val ACTION_ALARM_SESSION = "com.jarvis.nativeassistant.ACTION_ALARM_SESSION"
        const val ACTION_ALARM_FINISHED = "com.jarvis.nativeassistant.ACTION_ALARM_FINISHED"
        const val ACTION_NOTIFICATION_ANNOUNCEMENT = "com.jarvis.nativeassistant.ACTION_NOTIFICATION_ANNOUNCEMENT"
        const val EXTRA_NOTIFICATION_ANNOUNCEMENT = "notification_announcement"
        const val EXTRA_ALARM_CONTEXT = "alarm_context"
        const val PREF_AI_MEMORY = "ai_memory_notes"
        const val PREF_DIRECT_CALLS_ENABLED = "direct_calls_enabled"
        const val PREF_DIRECT_WHATSAPP_ENABLED = "direct_whatsapp_enabled"
        const val PREF_WAKE_SENSITIVITY = "wake_sensitivity"
        const val PREF_CUSTOM_WAKE_NAMES = "custom_wake_phrases"
        const val EXTRA_COMMAND = "command"
        const val EXTRA_STATUS = "status"
        const val EXTRA_DETAIL = "detail"
        const val PREFS = "jarvis_state"
        const val PREF_STATUS = "status"
        const val PREF_DETAIL = "detail"
        const val PREF_RUNNING = "running"
        const val AI_PREFS = "jarvis_ai_settings"
        const val PROFILE_PREFS = "jarvis_profile"
        const val PREF_USER_NAME = "user_name"
        const val PREF_USER_TITLE = "preferred_title"
        const val PREF_TTS_VOICE = "tts_voice_name"
        const val PREF_TTS_ENGINE_PACKAGE = "tts_engine_package"
        const val PREF_TTS_VOICE_HI = "tts_voice_hindi"
        const val PREF_TTS_VOICE_EN = "tts_voice_english"
        const val PREF_TTS_PITCH = "tts_pitch"
        const val PREF_TTS_RATE = "tts_speech_rate"
    }
}
