package com.jarvis.nativeassistant

import android.content.Context
import android.media.AudioManager
import android.view.KeyEvent
import android.os.SystemClock
import java.util.Locale

/** App-independent transport controls for the active Android media session. */
internal object JarvisMediaPluginController {
    enum class MediaAction { PAUSE, RESUME, NEXT, PREVIOUS }

    fun isEnabled(context: Context, provider: String): Boolean {
        if (provider !in setOf("spotify", "youtube")) return false
        val prefs = context.getSharedPreferences("jarvis_feature_flags", Context.MODE_PRIVATE)
        val masterEnabled = prefs.getBoolean("plugins_enabled", false)
        return masterEnabled && prefs.getBoolean("plugin_" + provider + "_enabled", masterEnabled)
    }

    fun parseAction(rawQuery: String): MediaAction? {
        val q = rawQuery.lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")
            .trim()
        val mediaContext = listOf(
            "spotify", "youtube", "यूट्यूब", "music", "song", "track", "म्यूजिक",
            "गाना", "गाने", "संगीत"
        ).any { q.contains(it) } || q in setOf("next song", "previous song", "अगला गाना", "पिछला गाना")
        if (!mediaContext) return null

        if (listOf("previous", "prev", "back song", "पिछला गाना", "पिछला", "पीछे वाला").any { q.contains(it) }) {
            return MediaAction.PREVIOUS
        }
        if (listOf("next", "skip", "अगला गाना", "अगला song", "अगला ट्रैक").any { q.contains(it) }) {
            return MediaAction.NEXT
        }
        if (listOf("pause", "stop", "रोक दो", "रोक दो", "रोक", "बंद करो", "बंद कर दो", "पॉज़").any { q.contains(it) }) {
            return MediaAction.PAUSE
        }
        if (listOf("resume", "continue", "फिर से चलाओ", "दोबारा चलाओ", "जारी रखो").any { q.contains(it) }) {
            return MediaAction.RESUME
        }
        return null
    }

    fun dispatch(context: Context, action: MediaAction): String {
        val keyCode = when (action) {
            MediaAction.PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE
            MediaAction.RESUME -> KeyEvent.KEYCODE_MEDIA_PLAY
            MediaAction.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
            MediaAction.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
        }
        return runCatching {
            val audio = context.getSystemService(AudioManager::class.java)
                ?: return "Android media controller उपलब्ध नहीं है।"
            val downTime = SystemClock.uptimeMillis()
            audio.dispatchMediaKeyEvent(KeyEvent(downTime, downTime, KeyEvent.ACTION_DOWN, keyCode, 0))
            audio.dispatchMediaKeyEvent(KeyEvent(downTime, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, keyCode, 0))
            when (action) {
                MediaAction.PAUSE -> "Pause command active media player को भेज दिया।"
                MediaAction.RESUME -> "Play command active media player को भेज दिया।"
                MediaAction.NEXT -> "Next-track command active media player को भेज दिया।"
                MediaAction.PREVIOUS -> "Previous-track command active media player को भेज दिया।"
            }
        }.getOrElse { "Media command भेजने में समस्या हुई: " + (it.message ?: "unknown error") }
    }
}
