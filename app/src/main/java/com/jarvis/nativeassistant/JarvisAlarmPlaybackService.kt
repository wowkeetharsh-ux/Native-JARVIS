package com.jarvis.nativeassistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.io.File
import java.util.Locale

class JarvisAlarmPlaybackService : Service() {
    private var engine: TextToSpeech? = null
    private var ready = false
    private var pendingMessage = ""
    private var pendingAudioPath = ""
    private var deleteAudioWhenDone = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var mediaPlayer: MediaPlayer? = null
    private var playbackInterrupted = false
    private var fallbackRingtone: Ringtone? = null
    private var defaultEngineFallbackAttempted = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            playbackInterrupted = true
            stopPlayback()
            getSharedPreferences(ALARM_PREFS, MODE_PRIVATE).edit()
                .putBoolean(PREF_ACTIVE, false).apply()
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }
        pendingMessage = intent?.getStringExtra(EXTRA_MESSAGE).orEmpty()
        pendingAudioPath = intent?.getStringExtra(EXTRA_AUDIO_PATH).orEmpty()
        deleteAudioWhenDone = intent?.getBooleanExtra(EXTRA_DELETE_AUDIO, false) ?: false
        playbackInterrupted = false
        getSharedPreferences(ALARM_PREFS, MODE_PRIVATE).edit()
            .putBoolean(PREF_ACTIVE, true)
            .putString(PREF_MESSAGE, pendingMessage)
            .apply()
        ensureChannel()
        val stop = PendingIntent.getService(
            this, 8802, Intent(this, JarvisAlarmPlaybackService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val open = PendingIntent.getActivity(
            this, 8801, Intent(this, AlarmCenterActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val enableVoice = PendingIntent.getActivity(
            this, 8803,
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_AUTO_START_VOICE_FROM_ALARM, true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val description = if (pendingAudioPath.isNotBlank()) "आपका चुना हुआ alarm audio चल रहा है।"
            else pendingMessage.ifBlank { "आपका JARVIS alarm बज रहा है।" }
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("JARVIS • आपका अलार्म")
            .setContentText(description.take(120))
            .setContentIntent(open)
            .setCategory(Notification.CATEGORY_ALARM)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "STOP", stop)
            .addAction(android.R.drawable.ic_btn_speak_now, "VOICE REPLY", enableVoice)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else startForeground(NOTIFICATION_ID, notification)
        } catch (error: Exception) {
            Log.e(TAG, "Alarm media foreground service could not start", error)
            postFallbackAlarmNotification(description, open, enableVoice)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        try {
            wakeLock = getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "JARVIS:CustomAlarm")
                ?.apply { setReferenceCounted(false); acquire(30 * 60 * 1000L) }
        } catch (e: Exception) {
            Log.w(TAG, "Alarm wake lock unavailable", e)
        }

        if (pendingAudioPath.isNotBlank()) playAttachedAudio() else startLocalSpeech()
        return START_NOT_STICKY
    }

    private fun postFallbackAlarmNotification(
        message: String,
        openIntent: PendingIntent,
        voiceIntent: PendingIntent
    ) {
        runCatching {
            val fallbackChannel = "jarvis_custom_alarm_fallback_v2"
            val manager = getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                val attributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                manager.createNotificationChannel(
                    NotificationChannel(fallbackChannel, "JARVIS alarm fallback", NotificationManager.IMPORTANCE_HIGH)
                        .apply {
                            setSound(alarmUri, attributes)
                            enableVibration(true)
                            description = "Fallback audible alert for JARVIS custom alarms"
                        }
                )
            }
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                Notification.Builder(this, fallbackChannel)
            else @Suppress("DEPRECATION") Notification.Builder(this)
            manager.notify(NOTIFICATION_ID, builder
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("JARVIS • आपका अलार्म")
                .setContentText(message.take(120))
                .setContentIntent(openIntent)
                .addAction(android.R.drawable.ic_btn_speak_now, "VOICE REPLY", voiceIntent)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_ALARM)
                .setDefaults(Notification.DEFAULT_ALL)
                .build())
        }.onFailure { Log.e(TAG, "Fallback alarm notification could not be posted", it) }
    }

    private fun startLocalSpeech() {
        if (ready) {
            runCatching { speakPending() }.onFailure {
                Log.e(TAG, "Alarm TTS playback failed; using alarm tone fallback", it)
                playFallbackAlarmTone()
            }
            return
        }
        if (engine != null) return
        val profile = getSharedPreferences(JarvisService.PROFILE_PREFS, MODE_PRIVATE)
        val enginePackage = profile.getString(JarvisService.PREF_TTS_ENGINE_PACKAGE, "").orEmpty().trim()
        createSpeechEngine(enginePackage.ifBlank { null })
    }

    private fun createSpeechEngine(preferredPackage: String?) {
        val listener = TextToSpeech.OnInitListener { status ->
            if (status == TextToSpeech.SUCCESS) {
                ready = true
                val configured = runCatching {
                    configureVoice()
                    speakPending()
                }.isSuccess
                if (!configured) {
                    Log.w(TAG, "Selected TTS voice could not speak the alarm; using alarm tone fallback")
                    playFallbackAlarmTone()
                }
            } else if (!preferredPackage.isNullOrBlank() && !defaultEngineFallbackAttempted) {
                defaultEngineFallbackAttempted = true
                Log.w(TAG, "Saved TTS engine failed to initialize; retrying with Android default")
                getSharedPreferences(JarvisService.PROFILE_PREFS, MODE_PRIVATE).edit()
                    .remove(JarvisService.PREF_TTS_ENGINE_PACKAGE).apply()
                runCatching { engine?.shutdown() }
                engine = null
                createSpeechEngine(null)
            } else {
                Log.e(TAG, "Android TTS engine could not initialize; playing alarm tone instead")
                playFallbackAlarmTone()
            }
        }
        try {
            engine = if (preferredPackage.isNullOrBlank()) TextToSpeech(this, listener)
            else TextToSpeech(this, listener, preferredPackage)
        } catch (error: Exception) {
            Log.w(TAG, "TTS engine construction failed", error)
            runCatching { engine?.shutdown() }
            engine = null
            if (!preferredPackage.isNullOrBlank() && !defaultEngineFallbackAttempted) {
                defaultEngineFallbackAttempted = true
                getSharedPreferences(JarvisService.PROFILE_PREFS, MODE_PRIVATE).edit()
                    .remove(JarvisService.PREF_TTS_ENGINE_PACKAGE).apply()
                createSpeechEngine(null)
            } else {
                playFallbackAlarmTone()
            }
        }
    }

    private fun playFallbackAlarmTone() {
        if (fallbackRingtone?.isPlaying == true) return
        try {
            val uri = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            if (uri == null) {
                Log.e(TAG, "No default Android alarm ringtone is configured")
                return
            }
            val ring = RingtoneManager.getRingtone(this, uri)
                ?: throw IllegalStateException("Android alarm ringtone could not be loaded.")
            ring.setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) ring.isLooping = true
            fallbackRingtone = ring
            ring.play()
        } catch (error: Exception) {
            Log.e(TAG, "Could not play Android fallback alarm tone", error)
        }
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "JARVIS custom alarms", NotificationManager.IMPORTANCE_HIGH)
        )
    }

    private fun playAttachedAudio() {
        val file = File(pendingAudioPath)
        if (!file.isFile || !file.canRead()) {
            Log.e(TAG, "Saved alarm audio is missing or unreadable; using voice/tone fallback")
            startLocalSpeech()
            return
        }
        try {
            mediaPlayer?.release()
            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build())
                setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
                setDataSource(file.absolutePath)
                setOnPreparedListener { player -> player.start() }
                setOnCompletionListener {
                    if (!playbackInterrupted && pendingMessage.isNotBlank()) {
                        // Play the attached recording first, then speak the user's optional wake-up prompt.
                        startLocalSpeech()
                    } else {
                        stopSelf()
                    }
                }
                setOnErrorListener { _, what, extra ->
                    Log.e(TAG, "Alarm audio playback error: " + what + "/" + extra)
                    if (pendingMessage.isNotBlank()) startLocalSpeech() else playFallbackAlarmTone()
                    true
                }
                prepareAsync()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Unable to play saved alarm audio; using voice/tone fallback", e)
            if (pendingMessage.isNotBlank()) startLocalSpeech() else playFallbackAlarmTone()
        }
    }

    private fun configureVoice() {
        val tts = engine ?: throw IllegalStateException("Android TTS engine is not available.")
        tts.setAudioAttributes(AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build())
    }

    private fun speakPending() {
        val tts = engine ?: throw IllegalStateException("Android TTS engine is not available.")
        val message = pendingMessage.ifBlank { "आपका JARVIS अलार्म बज रहा है।" }
        val hindi = message.any { it.code in 0x0900..0x097F }
        val locale = if (hindi) Locale("hi", "IN") else Locale("en", "IN")
        tts.setLanguage(locale)
        val savedName = getSharedPreferences(JarvisService.PROFILE_PREFS, MODE_PRIVATE)
            .getString(JarvisService.PREF_TTS_VOICE, "").orEmpty()
        val expectedLanguage = if (pendingMessage.any { it.code in 0x0900..0x097F }) "hi" else "en"
        val profile = getSharedPreferences(JarvisService.PROFILE_PREFS, MODE_PRIVATE)
        val savedVoice = if (expectedLanguage == "hi") {
            profile.getString(JarvisService.PREF_TTS_VOICE_HI, "").orEmpty()
                .ifBlank { savedName }
        } else {
            profile.getString(JarvisService.PREF_TTS_VOICE_EN, "").orEmpty()
                .ifBlank { savedName }
        }
        val selected = tts.voices?.firstOrNull {
            it.name == savedVoice && it.locale.language == expectedLanguage
        }
        if (selected != null) tts.setVoice(selected)
        tts.setPitch(profile.getFloat(JarvisService.PREF_TTS_PITCH, 1.0f).coerceIn(0.5f, 1.5f))
        tts.setSpeechRate(profile.getFloat(JarvisService.PREF_TTS_RATE, 1.0f).coerceIn(0.5f, 2.0f))
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { stopSelf() }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                Log.w(TAG, "TTS utterance failed; switching to Android alarm ringtone")
                playFallbackAlarmTone()
            }
        })
        val result = tts.speak(message, TextToSpeech.QUEUE_FLUSH, null, "jarvis-custom-alarm")
        if (result == TextToSpeech.ERROR) {
            throw IllegalStateException("Android TTS refused to speak the alarm.")
        }
    }

    private fun stopPlayback() {
        try { mediaPlayer?.stop() } catch (_: Exception) {}
        try { engine?.stop() } catch (_: Exception) {}
        try { fallbackRingtone?.stop() } catch (_: Exception) {}
        fallbackRingtone = null
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE)
        else @Suppress("DEPRECATION") stopForeground(true)
    }

    override fun onDestroy() {
        try { mediaPlayer?.stop() } catch (_: Exception) {}
        try { mediaPlayer?.release() } catch (_: Exception) {}
        mediaPlayer = null
        try { engine?.stop(); engine?.shutdown() } catch (_: Exception) {}
        engine = null
        try { fallbackRingtone?.stop() } catch (_: Exception) {}
        fallbackRingtone = null
        if (deleteAudioWhenDone && pendingAudioPath.isNotBlank()) {
            try { File(pendingAudioPath).delete() } catch (_: Exception) {}
        }
        try { wakeLock?.release() } catch (_: Exception) {}
        wakeLock = null
        getSharedPreferences(ALARM_PREFS, MODE_PRIVATE).edit()
            .putBoolean(PREF_ACTIVE, false).apply()
        // Tell an already-running voice core to drop the temporary alarm-stop keywords.
        // If the user interrupted the alarm, it keeps the live AI conversation active.
        // Never trust a persisted "running" flag after a process death. Starting a new
        // microphone FGS from this background service is restricted on Android 14+.
        val voiceIsRunning = JarvisService.isRunningInCurrentProcess()
        if (voiceIsRunning) {
            try {
                startService(Intent(this, JarvisService::class.java)
                    .setAction(JarvisService.ACTION_ALARM_FINISHED))
            } catch (e: Exception) {
                Log.w(TAG, "Could not restore normal wake-word mode after alarm", e)
            }
        }
        stopForegroundCompat()
        super.onDestroy()
    }

    companion object {
        const val ACTION_SPEAK = "com.jarvis.nativeassistant.SPEAK_CUSTOM_ALARM"
        const val ACTION_STOP = "com.jarvis.nativeassistant.STOP_CUSTOM_ALARM"
        const val EXTRA_MESSAGE = "alarm_message"
        const val EXTRA_AUDIO_PATH = "alarm_audio_path"
        const val EXTRA_DELETE_AUDIO = "delete_audio_when_done"
        const val CHANNEL_ID = "jarvis_custom_alarm_v1"
        const val ALARM_PREFS = "jarvis_alarm_session"
        const val PREF_ACTIVE = "active"
        const val PREF_MESSAGE = "message"
        private const val NOTIFICATION_ID = 8810
        private const val TAG = "JarvisAlarmPlayback"
    }
}