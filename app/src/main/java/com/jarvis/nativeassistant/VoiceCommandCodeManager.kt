package com.jarvis.nativeassistant

import android.content.Context
import java.text.Normalizer
import java.util.Locale

/** Voice-triggered numeric macros. Only the explicitly configured start code is recognized. */
internal object VoiceCommandCodeManager {
    private const val PREFS = "jarvis_profile"
    private const val START_RECORDING_CODE = "voice_code_start_recording"

    fun startRecordingCode(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(START_RECORDING_CODE, "112").orEmpty()

    fun saveStartRecordingCode(context: Context, code: String): Boolean {
        val clean = code.filter(Char::isDigit)
        if (clean.length !in 2..8) return false
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(START_RECORDING_CODE, clean).apply()
        return true
    }

    fun matchesStartRecordingCode(context: Context, spoken: String): Boolean {
        val configured = startRecordingCode(context)
        val heard = spokenCodeToDigits(spoken)
        return configured.isNotBlank() && heard == configured
    }

    internal fun spokenCodeToDigits(spoken: String): String {
        val normalized = Normalizer.normalize(spoken.lowercase(Locale.ROOT), Normalizer.Form.NFKC)
            .replace(Regex("[,।.!?]"), " ")
            .replace(Regex("jarvis|jervis|charvis|जार्विस|जर्विस|code|कोड"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        Regex("(?<!\\d)(\\d{2,8})(?!\\d)").find(normalized)?.let { return it.groupValues[1] }

        val digits = mapOf(
            "zero" to "0", "oh" to "0", "shunya" to "0", "shoonya" to "0", "शून्य" to "0", "जीरो" to "0", "ज़ीरो" to "0",
            "one" to "1", "ek" to "1", "एक" to "1",
            "two" to "2", "do" to "2", "दो" to "2",
            "three" to "3", "teen" to "3", "तीन" to "3",
            "four" to "4", "char" to "4", "chaar" to "4", "चार" to "4",
            "five" to "5", "paanch" to "5", "panch" to "5", "पांच" to "5", "पाँच" to "5",
            "six" to "6", "chhe" to "6", "cheh" to "6", "छह" to "6", "छः" to "6",
            "seven" to "7", "saat" to "7", "सात" to "7",
            "eight" to "8", "aath" to "8", "आठ" to "8",
            "nine" to "9", "nau" to "9", "नौ" to "9"
        )
        val tokens = normalized.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.isEmpty() || tokens.any { it !in digits }) return ""
        return tokens.joinToString("") { digits.getValue(it) }.takeIf { it.length in 2..8 }.orEmpty()
    }
}
