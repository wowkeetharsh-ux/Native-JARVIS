package com.jarvis.nativeassistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.media.AudioAttributes
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale

class JarvisAlarmPlaybackService : Service() {
    private var engine: TextToSpeech? = null
    private var ready = false
    private var pendingMessage = ""
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        pendingMessage = intent?.getStringExtra(EXTRA_MESSAGE).orEmpty().ifBlank { "अलार्म बज रहा है।" }
        ensureChannel()
        val open = PendingIntent.getActivity(
            this, 8801, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("JARVIS • आपका अलार्म")
            .setContentText(pendingMessage.take(120))
            .setContentIntent(open)
            .setCategory(Notification.CATEGORY_ALARM)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else startForeground(NOTIFICATION_ID, notification)

        try {
            wakeLock = getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "JARVIS:CustomAlarm")
                ?.apply { setReferenceCounted(false); acquire(60_000L) }
        } catch (e: Exception) {
            Log.w(TAG, "Alarm wake lock unavailable", e)
        }

        if (ready) speakPending() else if (engine == null) {
            engine = TextToSpeech(this) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ready = true
                    configureVoice()
                    speakPending()
                } else stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "JARVIS custom alarms", NotificationManager.IMPORTANCE_HIGH)
        )
    }

    private fun configureVoice() {
        val tts = engine ?: return
        tts.setAudioAttributes(AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build())
        val name = getSharedPreferences(JarvisService.PROFILE_PREFS, MODE_PRIVATE)
            .getString(JarvisService.PREF_TTS_VOICE, "").orEmpty()
        val selected = tts.voices?.firstOrNull { it.name == name }
        if (selected != null) tts.setVoice(selected)
    }

    private fun speakPending() {
        val tts = engine ?: return
        val hindi = pendingMessage.any { it.code in 0x0900..0x097F }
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
        val result = tts.speak(pendingMessage, TextToSpeech.QUEUE_FLUSH, null, "jarvis-custom-alarm")
        if (result == TextToSpeech.ERROR) stopSelf()
    }

    override fun onDestroy() {
        try { engine?.stop(); engine?.shutdown() } catch (_: Exception) {}
        engine = null
        try { wakeLock?.release() } catch (_: Exception) {}
        wakeLock = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_SPEAK = "com.jarvis.nativeassistant.SPEAK_CUSTOM_ALARM"
        const val EXTRA_MESSAGE = "alarm_message"
        const val CHANNEL_ID = "jarvis_custom_alarm_v1"
        private const val NOTIFICATION_ID = 8810
        private const val TAG = "JarvisAlarmPlayback"
    }
}