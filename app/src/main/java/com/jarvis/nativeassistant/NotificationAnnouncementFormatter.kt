package com.jarvis.nativeassistant

import java.security.MessageDigest

internal object NotificationAnnouncementFormatter {
    fun format(
        packageName: String,
        category: String?,
        title: String,
        body: String,
        appLabel: String,
        salutation: String = "बॉस",
        readNotificationContent: Boolean = false,
        senderName: String = ""
    ): String? {
        val prefix = salutation.trim().ifBlank { "बॉस" }
        val speaker = senderName.trim().ifBlank { title.trim() }
        val details = "$title $body $speaker"
        if (Regex("(?i)\\b(missed call|missed voice call)\\b|मिस्ड कॉल|छूटी हुई कॉल").containsMatchIn(details))
            return "$prefix, आपकी एक missed call आई है।"
        if (category == "call" || Regex("(?i)\\b(incoming call|call from|is calling)\\b|इनकमिंग कॉल|कॉल आ रही").containsMatchIn(details))
            return "$prefix, आपके फोन पर कॉल आ रही है।"

        val source = when (packageName) {
            "com.whatsapp", "com.whatsapp.w4b" -> "WhatsApp"
            "com.google.android.youtube" -> "YouTube"
            else -> appLabel.ifBlank { "एक app" }
        }
        val hasMessageText = body.trim().isNotBlank()
        return when {
            packageName == "com.whatsapp" || packageName == "com.whatsapp.w4b" -> {
                if (readNotificationContent && hasMessageText) {
                    val sender = speaker.ifBlank { "किसी contact" }
                    "$prefix, $sender ने WhatsApp पर मैसेज भेजा है: ${body.trim().take(220)}"
                } else {
                    val sender = speaker.ifBlank { "किसी contact" }
                    "$prefix, $sender के नाम से WhatsApp पर नया मैसेज आया है।"
                }
            }
            readNotificationContent && hasMessageText -> {
                val sender = speaker.ifBlank { source }
                "$prefix, $sender ने $source पर notification भेजा है: ${body.trim().take(220)}"
            }
            speaker.isNotBlank() && speaker != source ->
                "$prefix, $speaker के नाम से $source पर नया notification आया है।"
            else -> "$prefix, $source का नया notification आया है।"
        }
    }

    fun eventKey(
        packageName: String,
        notificationTag: String?,
        notificationId: Int,
        eventTimestamp: Long,
        senderName: String,
        title: String,
        body: String
    ): String {
        val raw = listOf(
            packageName,
            notificationTag.orEmpty(),
            notificationId.toString(),
            eventTimestamp.toString(),
            senderName.trim(),
            title.trim(),
            body.trim()
        ).joinToString("\u0000")
        return MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}
