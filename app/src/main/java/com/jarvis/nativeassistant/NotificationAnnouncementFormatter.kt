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
        if (category == "call" || Regex("(?i)\\b(incoming call|call from|is calling)\\b|इनकमिंग कॉल|कॉल आ रही").containsMatchIn(details)) {
            val caller = speaker.ifBlank { title.trim() }
            val genericCaller = caller.isBlank() || caller.equals("phone", true) ||
                caller.equals("dialer", true) || caller.equals("incoming", true) ||
                caller.equals("incoming call", true) || caller.equals("call incoming", true) ||
                caller.equals("फोन", true) || caller.equals("कॉल", true)
            return if (genericCaller) "$prefix, आपके फोन पर कॉल आ रही है।"
                else "$prefix, $caller की कॉल आ रही है।"
        }

        val source = when (packageName) {
            "com.whatsapp", "com.whatsapp.w4b" -> "WhatsApp"
            "com.google.android.youtube" -> "YouTube"
            else -> appLabel.ifBlank { "एक app" }
        }
        val safeBody = redactSensitiveText(body)
        val redacted = safeBody != body.trim()
        val hasMessageText = body.trim().isNotBlank()
        val spokenBody = if (redacted) safeBody else safeBody.take(220)
        return when {
            packageName == "com.whatsapp" || packageName == "com.whatsapp.w4b" -> {
                if (readNotificationContent && hasMessageText) {
                    val sender = speaker.ifBlank { "किसी contact" }
                    if (redacted) "$prefix, $sender ने WhatsApp पर मैसेज भेजा है। सुरक्षा कारणों से message का text नहीं पढ़ा गया।"
                    else "$prefix, $sender ने WhatsApp पर मैसेज भेजा है: $spokenBody"
                } else {
                    val sender = speaker.ifBlank { "किसी contact" }
                    "$prefix, $sender के नाम से WhatsApp पर नया मैसेज आया है।"
                }
            }
            readNotificationContent && hasMessageText -> {
                val sender = speaker.ifBlank { source }
                if (redacted) "$prefix, $sender ने $source पर notification भेजा है। सुरक्षा कारणों से message का text नहीं पढ़ा गया।"
                else "$prefix, $sender ने $source पर notification भेजा है: $spokenBody"
            }
            speaker.isNotBlank() && speaker != source ->
                "$prefix, $speaker के नाम से $source पर नया notification आया है।"
            else -> "$prefix, $source का नया notification आया है।"
        }
    }

    /** Redacts one-time codes and financial/account verification content before speech. */
    fun redactSensitiveText(text: String): String {
        val value = text.trim()
        if (value.isBlank()) return value
        val lower = value.lowercase()
        val securityCue = Regex("""\b(otp|one[- ]time password|verification code|security code|authentication code|login code|cvv|cvc)\b|ओटीपी|वन टाइम पासवर्ड|सत्यापन कोड|वेरिफिकेशन कोड""")
            .containsMatchIn(lower)
        val financialCue = Regex("""\b(bank|banking|upi|debit|credit|account|transaction|card|net banking|sbi|hdfc|icici|axis)\b|बैंक|यूपीआई|लेनदेन|खाता|डेबिट|क्रेडिट""")
            .containsMatchIn(lower)
        val longCode = Regex("""(?<!\d)\d{4,8}(?!\d)""").containsMatchIn(value)
        return if (securityCue || (financialCue && longCode) || longCode) {
            "सुरक्षा कारणों से message का text नहीं पढ़ा गया।"
        } else value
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
