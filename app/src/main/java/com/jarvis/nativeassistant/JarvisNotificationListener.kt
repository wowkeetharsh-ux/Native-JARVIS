package com.jarvis.nativeassistant

import android.app.Notification
import android.content.ComponentName
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import org.json.JSONArray
import java.util.ArrayDeque
import java.util.LinkedHashSet
import java.util.Locale

class JarvisNotificationListener : NotificationListenerService(), TextToSpeech.OnInitListener {
    private val handler = Handler(Looper.getMainLooper())
    private val queue = ArrayDeque<QueuedAnnouncement>()
    private var activeNotificationPlayer: MediaPlayer? = null
    private val recentlyAnnounced = LinkedHashSet<String>()
    private var tts: TextToSpeech? = null
    @Volatile private var ready = false
    @Volatile private var listenerConnected = false
    private var retryPosted = false

    private data class QueuedAnnouncement(val phrase: String, val packageName: String)

    private data class NotificationDetails(
        val title: String,
        val sender: String,
        val body: String,
        val messageTimestamp: Long,
        val eventTimestamp: Long
    )

    private data class ParsedMessage(
        val sender: String,
        val body: String,
        val timestamp: Long
    )

    override fun onCreate() {
        super.onCreate()
        loadSeenEventKeys()
        val p = getSharedPreferences(JarvisService.PROFILE_PREFS, MODE_PRIVATE)
        val engine = p.getString(JarvisService.PREF_TTS_ENGINE_PACKAGE, "").orEmpty()
        tts = if (engine.isBlank()) TextToSpeech(this, this) else TextToSpeech(this, this, engine)
    }

    /**
     * Android may reconnect the listener and expose notifications that were already
     * sitting in the shade. Save those as baseline; never speak them as new messages.
     */
    override fun onListenerConnected() {
        super.onListenerConnected()
        listenerConnected = false
        try {
            getActiveNotifications()?.forEach { sbn ->
                if (sbn.packageName != packageName) {
                    createDetails(sbn)?.let { (details, key) -> rememberEvent(key) }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not baseline active notifications", e)
        }
        listenerConnected = true
        Log.i(TAG, "Notification listener connected; existing notifications marked as already seen")
    }

    override fun onListenerDisconnected() {
        listenerConnected = false
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!JarvisSubscriptionManager.isPremium(this)) return
        if (!listenerConnected || sbn.packageName == packageName) return
        try {
            if (!getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getBoolean(PREF_ENABLED, true)) return
            if (!shouldAnnouncePackage(sbn.packageName) || isWithinQuietHours()) return
            val prepared = createDetails(sbn) ?: return
            val (details, key) = prepared

            // Persist the event key before speaking. Duplicate callbacks/restarts can
            // therefore never enqueue the same message a second time.
            if (!rememberEvent(key)) return
            // Ignore messages whose original event time is older than one day. This
            // prevents a delayed/rebuilt notification from replaying stale unread chat history.
            if (details.eventTimestamp > 0L &&
                System.currentTimeMillis() - details.eventTimestamp > MAX_NOTIFICATION_AGE_MS) return

            val n = sbn.notification ?: return
            val category = n.category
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
            val readContent = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean(PREF_READ_CONTENT, false)
            val phrase = NotificationAnnouncementFormatter.format(
                sbn.packageName,
                category,
                details.title,
                details.body,
                label,
                salutation,
                readContent,
                details.sender
            ) ?: return

            getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .putString("latest_notification_announcement", phrase)
                .putLong("latest_notification_at", System.currentTimeMillis())
                .apply()

            handler.post {
                // Keep a short queue of genuinely new events only. The queue is never
                // populated from active notifications or historic MessagingStyle items.
                if (queue.size >= MAX_PENDING_ANNOUNCEMENTS) queue.removeFirst()
                queue.addLast(QueuedAnnouncement(phrase, sbn.packageName))
                deliverNext()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Notification processing failed", e)
        }
    }

    private fun shouldAnnouncePackage(packageName: String): Boolean {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val denied = prefs.getString(PREF_DENIED_PACKAGES, "").orEmpty()
            .split(',', ';', '\n').map { it.trim() }.filter { it.isNotBlank() }.toSet()
        if (packageName in denied) return false
        val allowed = prefs.getString(PREF_ALLOWED_PACKAGES, "").orEmpty()
            .split(',', ';', '\n').map { it.trim() }.filter { it.isNotBlank() }.toSet()
        return allowed.isEmpty() || packageName in allowed
    }

    private fun isWithinQuietHours(): Boolean {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        if (!prefs.getBoolean(PREF_QUIET_HOURS_ENABLED, false)) return false
        val start = prefs.getInt(PREF_QUIET_START_HOUR, 22).coerceIn(0, 23)
        val end = prefs.getInt(PREF_QUIET_END_HOUR, 7).coerceIn(0, 23)
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        return if (start == end) true else if (start < end) hour in start until end else hour >= start || hour < end
    }

    /**
     * Read only the newest MessagingStyle message; historic messages are deliberately
     * ignored. On apps without MessagingStyle, use the current notification text only.
     */
    @Suppress("DEPRECATION")
    private fun createDetails(sbn: StatusBarNotification): Pair<NotificationDetails, String>? {
        val n = sbn.notification ?: return null
        val extras = n.extras ?: Bundle()
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        // EXTRA_BIG_TEXT can contain a full accumulated conversation preview.
        // Use only the short current notification text when no MessagingStyle item exists.
        val body = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().trim()

        val latestMessage = runCatching {
            val bundles = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
            val parsed = bundles.orEmpty().mapNotNull { parcel ->
                val messageBundle = parcel as? Bundle ?: return@mapNotNull null
                val senderPersonName = if (android.os.Build.VERSION.SDK_INT >= 28) {
                    (messageBundle.getParcelable("sender_person") as? android.app.Person)
                        ?.name?.toString().orEmpty()
                } else ""
                val senderName = senderPersonName.ifBlank {
                    messageBundle.getCharSequence("sender")?.toString().orEmpty()
                }
                ParsedMessage(
                    sender = senderName.trim(),
                    body = messageBundle.getCharSequence("text")?.toString().orEmpty().trim(),
                    timestamp = messageBundle.getLong("time", 0L)
                )
            }
            val newestTimestamp = parsed.maxOfOrNull { it.timestamp } ?: 0L
            parsed.lastOrNull { it.timestamp == newestTimestamp } ?: parsed.lastOrNull()
        }.getOrNull()

        val messageSender = latestMessage?.sender.orEmpty()
        val sender = messageSender.ifBlank { title }
        val messageBody = latestMessage?.body.orEmpty().ifBlank { body }
        val messageTimestamp = latestMessage?.timestamp ?: 0L
        val eventTimestamp = when {
            messageTimestamp > 0L -> messageTimestamp
            n.`when` > 0L -> n.`when`
            else -> sbn.postTime
        }
        val details = NotificationDetails(title, sender, messageBody, messageTimestamp, eventTimestamp)

        val full = "${details.title} ${details.sender} ${details.body}"
        val isCall = n.category == Notification.CATEGORY_CALL ||
            Regex("(?i)\\b(incoming call|missed call|call from|is calling)\\b|इनकमिंग कॉल|मिस्ड कॉल|कॉल आ रही")
                .containsMatchIn(full)
        val isWhatsApp = sbn.packageName == "com.whatsapp" || sbn.packageName == "com.whatsapp.w4b"
        val isYouTube = sbn.packageName == "com.google.android.youtube"
        val isMessage = n.category == Notification.CATEGORY_MESSAGE ||
            n.category == Notification.CATEGORY_EMAIL ||
            n.category == Notification.CATEGORY_SOCIAL ||
            n.category == "msg"
        val hasCustomAppAudio = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .contains(PREF_APP_AUDIO_URI_PREFIX + sbn.packageName)
        // If the user attached a sound to this app, announce every new eligible
        // notification from it, not only message/social notification categories.
        if (!isCall && !isMessage && !isWhatsApp && !isYouTube && !hasCustomAppAudio) return null
        if ((n.flags and Notification.FLAG_ONGOING_EVENT) != 0 && !isCall) return null

        // Group summary cards often contain counts/old conversation previews. Individual
        // child notifications are the event to announce, so ignore summaries entirely.
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0 && !isCall) return null

        val key = NotificationAnnouncementFormatter.eventKey(
            sbn.packageName,
            sbn.tag,
            sbn.id,
            details.eventTimestamp,
            details.sender,
            details.title,
            details.body
        )
        return details to key
    }

    private fun loadSeenEventKeys() {
        val saved = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .getString(PREF_SEEN_EVENT_KEYS, "[]").orEmpty()
        runCatching {
            val array = JSONArray(saved)
            synchronized(recentlyAnnounced) {
                for (i in 0 until array.length()) {
                    val key = array.optString(i)
                    if (key.isNotBlank()) recentlyAnnounced.add(key)
                }
                while (recentlyAnnounced.size > MAX_REMEMBERED_EVENTS) {
                    recentlyAnnounced.remove(recentlyAnnounced.first())
                }
            }
        }.onFailure { Log.w(TAG, "Could not restore notification de-duplication cache", it) }
    }

    private fun rememberEvent(key: String): Boolean {
        synchronized(recentlyAnnounced) {
            if (key in recentlyAnnounced) return false
            recentlyAnnounced.add(key)
            while (recentlyAnnounced.size > MAX_REMEMBERED_EVENTS) {
                recentlyAnnounced.remove(recentlyAnnounced.first())
            }
            val array = JSONArray()
            recentlyAnnounced.forEach { array.put(it) }
            // commit() makes the dedupe record durable before the TTS queue is touched.
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit().putString(PREF_SEEN_EVENT_KEYS, array.toString()).commit()
            return true
        }
    }

    private fun coreBusy(): Boolean {
        val p = getSharedPreferences(JarvisService.PREFS, MODE_PRIVATE)
        if (!p.getBoolean(JarvisService.PREF_RUNNING, false)) return false
        val state = p.getString(JarvisService.PREF_STATUS, "").orEmpty()
        return listOf("अब बोलिए", "command सुन", "बात सुन रहा", "आवाज़ समझ", "AI समझ", "बोल रहा", "Notification सुनाया").any(state::contains)
    }

    private fun deliverNext() {
        if (!JarvisSubscriptionManager.isPremium(this)) { queue.clear(); return }
        if (queue.isEmpty()) return
        if (coreBusy()) {
            if (!retryPosted) {
                retryPosted = true
                handler.postDelayed({ retryPosted = false; deliverNext() }, 900L)
            }
            return
        }
        val announcement = queue.removeFirst()
        if (!ready || tts == null) {
            queue.addFirst(announcement)
            return
        }

        val customUri = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .getString(PREF_APP_AUDIO_URI_PREFIX + announcement.packageName, null)
            ?.takeIf { it.isNotBlank() }
            ?.let(Uri::parse)

        if (customUri != null && playCustomNotificationAudio(customUri, announcement)) return
        speakAnnouncement(announcement)
    }

    /**
     * Plays a user-selected ElevenLabs/local audio file for this app, then preserves
     * the existing sender/app spoken announcement. An unreadable file safely falls
     * back to the normal JARVIS speech.
     */
    private fun playCustomNotificationAudio(uri: Uri, announcement: QueuedAnnouncement): Boolean {
        return try {
            activeNotificationPlayer?.release()
            val player = MediaPlayer()
            activeNotificationPlayer = player
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            player.setDataSource(this, uri)
            player.setOnPreparedListener { readyPlayer ->
                try {
                    readyPlayer.start()
                } catch (e: Exception) {
                    Log.w(TAG, "Custom notification audio could not start", e)
                    releaseNotificationPlayer(readyPlayer)
                    handler.post { speakAnnouncement(announcement) }
                }
            }
            player.setOnCompletionListener { completed ->
                releaseNotificationPlayer(completed)
                handler.post {
                    if (shouldSpeakAfterCustomAudio(announcement.packageName)) {
                        speakAnnouncement(announcement)
                    } else {
                        deliverNext()
                    }
                }
            }
            player.setOnErrorListener { failed, what, extra ->
                Log.w(TAG, "Custom notification audio failed ($what/$extra); using speech fallback")
                releaseNotificationPlayer(failed)
                handler.post { speakAnnouncement(announcement) }
                true
            }
            player.prepareAsync()
            true
        } catch (e: Exception) {
            Log.w(TAG, "Custom notification audio URI is unavailable; using speech fallback", e)
            activeNotificationPlayer?.let { releaseNotificationPlayer(it) }
            false
        }
    }

    private fun shouldSpeakAfterCustomAudio(appPackage: String): Boolean {
        return getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getBoolean(
            PREF_APP_TTS_AFTER_AUDIO_PREFIX + appPackage,
            true
        )
    }

    private fun releaseNotificationPlayer(player: MediaPlayer) {
        runCatching { player.reset() }
        runCatching { player.release() }
        if (activeNotificationPlayer === player) activeNotificationPlayer = null
    }

    private fun speakAnnouncement(announcement: QueuedAnnouncement) {
        // A preference may survive process death. Only hand off speech when the microphone
        // foreground service is confirmed alive in this process; otherwise use local TTS.
        val running = JarvisService.isRunningInCurrentProcess()
        if (running) {
            try {
                startService(Intent(this, JarvisService::class.java)
                    .setAction(JarvisService.ACTION_NOTIFICATION_ANNOUNCEMENT)
                    .putExtra(JarvisService.EXTRA_NOTIFICATION_ANNOUNCEMENT, announcement.phrase))
                handler.postDelayed({ deliverNext() }, 1800L)
                return
            } catch (e: Exception) {
                Log.w(TAG, "Voice core handoff failed", e)
            }
        }
        if (!ready || tts == null) {
            queue.addFirst(announcement)
            return
        }
        if (tts?.speak(
                announcement.phrase,
                TextToSpeech.QUEUE_ADD,
                null,
                "jarvis-notification-" + System.nanoTime()
            ) == TextToSpeech.ERROR
        ) {
            Log.w(TAG, "TTS rejected notification announcement")
        }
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
        listenerConnected = false
        handler.removeCallbacksAndMessages(null)
        queue.clear()
        ready = false
        activeNotificationPlayer?.let { releaseNotificationPlayer(it) }
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "JarvisNotification"
        private const val MAX_REMEMBERED_EVENTS = 600
        private const val MAX_PENDING_ANNOUNCEMENTS = 5
        private const val MAX_NOTIFICATION_AGE_MS = 24L * 60L * 60L * 1000L
        private const val PREF_SEEN_EVENT_KEYS = "seen_notification_event_keys"
        const val PREFS_NAME = "jarvis_notification_preferences"
        const val PREF_ENABLED = "spoken_notifications_enabled"
        const val PREF_READ_CONTENT = "spoken_notification_read_content"
        const val PREF_ALLOWED_PACKAGES = "spoken_notification_allowed_packages"
        const val PREF_DENIED_PACKAGES = "spoken_notification_denied_packages"
        const val PREF_QUIET_HOURS_ENABLED = "spoken_notification_quiet_hours_enabled"
        const val PREF_QUIET_START_HOUR = "spoken_notification_quiet_start_hour"
        const val PREF_QUIET_END_HOUR = "spoken_notification_quiet_end_hour"
        const val PREF_APP_AUDIO_URI_PREFIX = "app_notification_audio_uri:"
        const val PREF_APP_TTS_AFTER_AUDIO_PREFIX = "app_notification_tts_after_audio:"
    }
}
