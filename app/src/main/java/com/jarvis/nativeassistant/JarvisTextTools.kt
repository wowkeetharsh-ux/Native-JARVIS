package com.jarvis.nativeassistant

import java.text.Normalizer
import java.util.Locale

internal object JarvisTextTokenizer {
    fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFC)
            .lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{M}\\p{N}]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    fun tokens(text: String): List<String> =
        normalize(text).split(' ').filter { it.isNotBlank() }

    fun containsPhrase(text: String, phrase: String): Boolean {
        val normalized = normalize(text)
        val target = normalize(phrase)
        if (normalized.isBlank() || target.isBlank()) return false
        val expression = target.split(' ').joinToString("\\s+") { Regex.escape(it) }
        return Regex("(?<![\\p{L}\\p{M}\\p{N}])$expression(?![\\p{L}\\p{M}\\p{N}])")
            .containsMatchIn(normalized)
    }
}

internal object JarvisSpeechPersonalizer {
    fun applyTitle(text: String, preferredTitle: String): String {
        val title = preferredTitle.trim()
        if (title.isBlank()) return text
        val honorific = Regex("""(?i)(?<![\p{L}\p{M}\p{N}])(?:सर|sir)(?![\p{L}\p{M}\p{N}])""")
        return honorific.replace(text, title)
    }
}
