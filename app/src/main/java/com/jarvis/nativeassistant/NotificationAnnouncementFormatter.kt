package com.jarvis.nativeassistant
internal object NotificationAnnouncementFormatter {
    fun format(packageName: String, category: String?, title: String, body: String, appLabel: String, salutation: String = "बॉस", readNotificationContent: Boolean = false): String? {
        val prefix = salutation.trim().ifBlank { "बॉस" }
        val details = "$title $body"
        if (Regex("(?i)\\b(missed call|missed voice call)\\b|मिस्ड कॉल|छूटी हुई कॉल").containsMatchIn(details))
            return "$prefix, आपकी एक missed call आई है।"
        if (category == "call" || Regex("(?i)\\b(incoming call|call from|is calling)\\b|इनकमिंग कॉल|कॉल आ रही").containsMatchIn(details))
            return "$prefix, आपके फोन पर कॉल आ रही है।"
        if (readNotificationContent) {
            val content = listOf(title.trim(), body.trim()).filter { it.isNotBlank() }.distinct().joinToString(": ").take(220)
            if (content.isNotBlank()) {
                val source = when (packageName) {
                    "com.whatsapp", "com.whatsapp.w4b" -> "WhatsApp"
                    "com.google.android.youtube" -> "YouTube"
                    else -> appLabel.ifBlank { "एक app" }
                }
                return "$prefix, $source से notification: $content"
            }
        }
        return when (packageName) {
            "com.whatsapp", "com.whatsapp.w4b" -> "$prefix, WhatsApp से नया मैसेज आया है।"
            "com.google.android.youtube" -> "$prefix, YouTube का नोटिफिकेशन आया है।"
            else -> "$prefix, ${appLabel.ifBlank { "एक app" }} का नोटिफिकेशन आया है।"
        }
    }
}
