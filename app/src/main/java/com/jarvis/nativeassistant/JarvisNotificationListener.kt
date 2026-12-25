package com.jarvis.nativeassistant

/**
 * Spoken notification reading and per-app notification interception are not
 * included in the Play Protect-safe direct-download edition.
 * Keep preference keys for local data compatibility; no notification APIs are used.
 */
object JarvisNotificationListener {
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
