package com.jarvis.nativeassistant

/** Blocks credentials from ever entering the personal memory store. */
internal object JarvisSensitiveDataGuard {
    fun containsCredentials(text: String): Boolean {
        val value = text.lowercase()
        return Regex("""\b(otp|one[- ]time password|password|passcode|pin|cvv|cvc|security code|card number)\b|ओटीपी|वन टाइम पासवर्ड|पासवर्ड|पिन|सीवीवी""")
            .containsMatchIn(value)
    }

    fun containsFinancialVerification(text: String): Boolean {
        val value = text.lowercase()
        return containsCredentials(value) ||
            Regex("""\b(bank|bank account|upi|transaction|debit card|credit card|net banking)\b|बैंक|यूपीआई|लेनदेन""")
                .containsMatchIn(value)
    }
}
