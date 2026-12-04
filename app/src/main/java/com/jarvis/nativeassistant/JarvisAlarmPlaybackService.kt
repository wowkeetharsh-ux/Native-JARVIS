package com.jarvis.nativeassistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.Handler
import android.os.Looper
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
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopPlayback()
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }
        pendingMessage = intent?.getStringExtra(EXTRA_MESSAGE).orEmpty()
        pendingAudioPath = intent?.getStringExtra(EXTRA_AUDIO_PATH).orEmpty()
        deleteAudioWhenDone = intent?.getBooleanExtra(EXTRA_DELETE_AUDIO, false) ?: false
        ensureChannel()
        val stop = PendingIntent.getService(
            this, 8802, Intent(this, JarvisAlarmPlaybackService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val open = PendingIntent.getActivity(
            this, 8801, Intent(this, AlarmCenterActivity::class.java),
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
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else startForeground(NOTIFICATION_ID, notification)

        try {
            wakeLock = getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "JARVIS:CustomAlarm")
                ?.apply { setReferenceCounted(false); acquire(30 * 60 * 1000L) }
        } catch (e: Exception) {
            Log.w(TAG, "Alarm wake lock unavailable", e)
        }

        if (pendingAudioPath.isNotBlank()) {
            playAttachedAudio()
        } else {
            val profile = getSharedPreferences(JarvisService.PROFILE_PREFS, MODE_PRIVATE)
            val voiceMode = profile.getString(JarvisService.PREF_TTS_MODE, "device").orEmpty()
            val voiceId = profile.getString(JarvisService.PREF_ELEVEN_VOICE_ID, "").orEmpty()
            if (voiceMode == "elevenlabs" && voiceId.isNotBlank()) {
                prepareElevenLabsAlarm(voiceId)
            } else {
                startLocalSpeech()
            }
        }
        return START_NOT_STICKY
    }

    private fun startLocalSpeech() {
        if (ready) {
            speakPending()
        } else if (engine == null) {
            engine = TextToSpeech(this) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ready = true
                    configureVoice()
                    speakPending()
                } else stopSelf()
            }
        }
    }

    private fun prepareElevenLabsAlarm(voiceId: String) {
        val audioFile = File(cacheDir, "jarvis_alarm_voice_" + System.nanoTime() + ".mp3")
        Thread({
            try {
                AssistantBackendClient.synthesizeElevenLabs(
                    JarvisAiSettings.endpoint(this),
                    JarvisAiSettings.token(this),
                    pendingMessage.ifBlank { "आपका अलार्म बज रहा है।" },
                    voiceId,
                    audioFile
                )
                mainHandler.post {
                    pendingAudioPath = audioFile.absolutePath
                    deleteAudioWhenDone = true
                    playAttachedAudio()
                }
            } catch (e: Exception) {
                Log.e(TAG, "ElevenLabs alarm voice failed; falling back to device TTS", e)
                audioFile.delete()
                mainHandler.post {
                    pendingAudioPath = ""
                    deleteAudioWhenDone = false
                    val alert = Notification.Builder(this, CHANNEL_ID)
                        .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                        .setContentTitle("JARVIS • ElevenLabs voice unavailable")
                        .setContentText("Alarm voice बनाने में समस्या हुई। चुनी हुई voice नहीं चली।")
                        .setAutoCancel(true)
                        .build()
                    getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID + 1, alert)
                    stopSelf()
                }
            }
        }, "Jarvis-Alarm-ElevenLabs").start()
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
            Log.e(TAG, "Saved alarm audio is missing or unreadable")
            stopSelf()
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
                setOnCompletionListener { stopSelf() }
                setOnErrorListener { _, what, extra ->
                    Log.e(TAG, "Alarm audio playback error: " + what + "/" + extra)
                    stopSelf()
                    true
                }
                prepareAsync()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Unable to play saved alarm audio", e)
            stopSelf()
        }
    }

    private fun configureVoice() {
        val tts = engine ?: return
        tts.setAudioAttributes(AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build())
    }

    private fun speakPending() {
        val tts = engine ?: return
        val message = pendingMessage.ifBlank { "आपका JARVIS अलार्म बज रहा है।" }
        val hindi = message.any { it.code in 0x0900..0x097F }
        val locale = if (hindi) Locale("hi", "IN") else Locale("en", "IN")
        tts.setLanguage(locale)
        val savedName = getSharedPreferences(JarvisService.PROFILE_PREFS, MODE_PRIVATE)
            .getString(JarvisService.PREF_TTS_VOICE, "").orEmpty()
        val selected = tts.voices?.firstOrNull {
            it.name == savedName && it.locale.language == locale.language
        }
        if (selected != null) tts.setVoice(selected)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { stopSelf() }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { stopSelf() }
        })
        val result = tts.speak(message, TextToSpeech.QUEUE_FLUSH, null, "jarvis-custom-alarm")
        if (result == TextToSpeech.ERROR) stopSelf()
    }

    private fun stopPlayback() {
        try { mediaPlayer?.stop() } catch (_: Exception) {}
        try { engine?.stop() } catch (_: Exception) {}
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
        if (deleteAudioWhenDone && pendingAudioPath.isNotBlank()) {
            try { File(pendingAudioPath).delete() } catch (_: Exception) {}
        }
        try { wakeLock?.release() } catch (_: Exception) {}
        wakeLock = null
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
        private const val NOTIFICATION_ID = 8810
        private const val TAG = "JarvisAlarmPlayback"
    }
}