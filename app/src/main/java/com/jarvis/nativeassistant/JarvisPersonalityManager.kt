package com.jarvis.nativeassistant

import android.content.Context

internal object JarvisPersonalityManager {
    const val DEFAULT = "default"
    const val FORMAL = "formal"
    const val FUNNY = "funny"
    const val SARCASTIC = "sarcastic"
    private const val PREFS = "jarvis_personality"
    private const val KEY = "mode"

    fun mode(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, DEFAULT) ?: DEFAULT

    fun setMode(context: Context, value: String) {
        require(value in setOf(DEFAULT, FORMAL, FUNNY, SARCASTIC))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, value).apply()
    }

    fun systemStyle(context: Context): String = when (mode(context)) {
        FORMAL -> "Use a formal, respectful and concise assistant style. Address the user respectfully."
        FUNNY -> "Use light, friendly humour when appropriate, but remain accurate and concise."
        SARCASTIC -> "Use mild, playful sarcasm only for harmless everyday topics; never mock, shame, or insult the user."
        else -> "Use a balanced, natural, respectful assistant style."
    }

    fun shouldStaySerious(context: Context, query: String): Boolean {
        val q = query.lowercase()
        return listOf("health", "medical", "doctor", "bank", "money", "loan", "legal", "police", "emergency",
            "suicide", "self harm", "बीमारी", "दवाई", "डॉक्टर", "बैंक", "पैसा", "लोन", "कानून", "पुलिस", "आपातकाल")
            .any { q.contains(it) }
    }
}
