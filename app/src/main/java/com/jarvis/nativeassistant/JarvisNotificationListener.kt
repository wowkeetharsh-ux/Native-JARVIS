package com.jarvis.nativeassistant

import android.app.Notification
import android.content.Intent
import android.media.AudioAttributes
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.ArrayDeque
import java.util.LinkedHashMap
import java.util.Locale

class JarvisNotificationListener : NotificationListenerService(), TextToSpeech.OnInitListener {
    private val handler = Handler(Looper.getMainLooper())
    private val queue = ArrayDeque<String>()
    private val seen = LinkedHashMap<String, Long>()
    private var tts: TextToSpeech? = null
    @Volatile private var ready = false
    private var retryPosted = false

    override fun onCreate() {
        super.onCreate()
        val p = getSharedPreferences(JarvisService.PROFILE_PREFS, MODE_PRIVATE)
        val engine = p.getString(JarvisService.PREF_TTS_ENGINE_PACKAGE, "").orEmpty()
        tts = if (engine.isBlank()) TextToSpeech(this, this) else TextToSpeech(this, this, engine)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        try {
            if (sbn.packageName == packageName) return
            if (!getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getBoolean(PREF_ENABLED, true)) return
            val n = sbn.notification ?: return
            val category = n.category
            val extras = n.extras ?: Bundle()
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val body = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            val big = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
            val full = "$title $body $big"
            val wa = sbn.packageName == "com.whatsapp" || sbn.packageName == "com.whatsapp.w4b"
            val yt = sbn.packageName == "com.google.android.youtube"
            val call = category == Notification.CATEGORY_CALL ||
                Regex("(?i)\\b(incoming call|missed call|call from|is calling)\\b|इनकमिंग कॉल|मिस्ड कॉल|कॉल आ रही").containsMatchIn(full)
            val message = category == Notification.CATEGORY_MESSAGE || category == Notification.CATEGORY_EMAIL ||
                category == Notification.CATEGORY_SOCIAL || category == "msg"
            if (!call && !message && !wa && !yt) return
            if ((n.flags and Notification.FLAG_ONGOING_EVENT) != 0 && !call) return
            val label = when (sbn.packageName) {
                "com.whatsapp", "com.whatsapp.w4b" -> "WhatsApp"
                "com.google.android.youtube" -> "YouTube"
                else -> runCatching {
                    val info = packageManager.getApplicationInfo(sbn.packageName, 0)
                    packageManager.getApplicationLabel(info).toString()
                }.getOrDefault("एक app")
            }
            val salutation = getSharedPreferences(JarvisService.PROFILE_PREFS, MODE_PRIVATE)
                .getString(JarvisService.PREF_USER_TITLE, "बॉस").orEmpty().ifBlank { "बॉस" }
            val readContent = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getBoolean(PREF_READ_CONTENT, false)
            val notificationContent = listOf(body, big).filter { it.isNotBlank() }.distinct().joinToString(". ")
            val phrase = NotificationAnnouncementFormatter.format(
                sbn.packageName, category, title, notificationContent, label, salutation, readContent
            ) ?: return
            val key = sbn.packageName + "|" + sbn.id + "|" + category.orEmpty() + "|" + title.hashCode() + "|" + body.hashCode() + "|" + big.hashCode()
            val now = SystemClock.elapsedRealtime()
            synchronized(seen) {
                val old = seen[key]
                if (old != null && now - old < 8000L) return
                seen[key] = now
                val iterator = seen.entries.iterator()
                while (iterator.hasNext()) if (now - iterator.next().value > 300000L) iterator.remove()
                while (seen.size > 80) seen.remove(seen.entries.first().key)
            }
            handler.post {
                if (queue.size >= 5) queue.removeFirst()
                queue.addLast(phrase)
                deliverNext()
            }
        } catch (e: Exception) { Log.w("JarvisNotification", "Notification processing failed", e) }
    }

    private fun coreBusy(): Boolean {
        val p = getSharedPreferences(JarvisService.PREFS, MODE_PRIVATE)
        if (!p.getBoolean(JarvisService.PREF_RUNNING, false)) return false
        val state = p.getString(JarvisService.PREF_STATUS, "").orEmpty()
        return listOf("अब बोलिए", "command सुन", "बात सुन रहा", "आवाज़ समझ", "AI समझ", "बोल रहा", "Notification सुनाया").any(state::contains)
    }

    private fun deliverNext() {
        if (queue.isEmpty()) return
        if (coreBusy()) {
            if (!retryPosted) {
                retryPosted = true
                handler.postDelayed({ retryPosted = false; deliverNext() }, 900L)
            }
            return
        }
        val phrase = queue.removeFirst()
        if (getSharedPreferences(JarvisService.PREFS, MODE_PRIVATE).getBoolean(JarvisService.PREF_RUNNING, false)) {
            try {
                startService(Intent(this, JarvisService::class.java)
                    .setAction(JarvisService.ACTION_NOTIFICATION_ANNOUNCEMENT)
                    .putExtra(JarvisService.EXTRA_NOTIFICATION_ANNOUNCEMENT, phrase))
                handler.postDelayed({ deliverNext() }, 1800L)
                return
            } catch (e: Exception) { Log.w("JarvisNotification", "Voice core handoff failed", e) }
        }
        if (!ready || tts == null) { queue.addFirst(phrase); return }
        if (tts?.speak(phrase, TextToSpeech.QUEUE_ADD, null, "jarvis-notification-" + System.nanoTime()) == TextToSpeech.ERROR)
            Log.w("JarvisNotification", "TTS rejected notification announcement")
        handler.postDelayed({ deliverNext() }, 2500L)
    }

    override fun onInit(status: Int) {
        handler.post {
            if (status != TextToSpeech.SUCCESS) return@post
            val engine = tts ?: return@post
            val p = getSharedPreferences(JarvisService.PROFILE_PREFS, MODE_PRIVATE)
            if (engine.setLanguage(Locale("hi", "IN")) < TextToSpeech.LANG_AVAILABLE) engine.setLanguage(Locale("en", "IN"))
            val voice = p.getString(JarvisService.PREF_TTS_VOICE_HI, "").orEmpty()
                .ifBlank { p.getString(JarvisService.PREF_TTS_VOICE, "").orEmpty() }
            engine.voices?.firstOrNull { it.name == voice }?.let { runCatching { engine.setVoice(it) } }
            engine.setPitch(p.getFloat(JarvisService.PREF_TTS_PITCH, 1f).coerceIn(0.5f, 1.5f))
            engine.setSpeechRate(p.getFloat(JarvisService.PREF_TTS_RATE, 1f).coerceIn(0.5f, 2f))
            engine.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { handler.post { deliverNext() } }
                override fun onError(id: String?) { handler.post { deliverNext() } }
            })
            ready = true
            deliverNext()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        queue.clear()
        ready = false
        runCatching { tts?.stop() }; runCatching { tts?.shutdown() }
        tts = null
        super.onDestroy()
    }

    companion object {
        const val PREFS_NAME = "jarvis_notification_preferences"
        const val PREF_ENABLED = "spoken_notifications_enabled"
        const val PREF_READ_CONTENT = "spoken_notification_read_content"
    }
}
