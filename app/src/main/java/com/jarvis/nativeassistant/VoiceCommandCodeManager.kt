package com.jarvis.nativeassistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

/** Numeric voice macros with a strict allow-list of built-in actions. */
internal object VoiceCommandCodeManager {
    private const val PREFS = "jarvis_profile"
    private const val START_RECORDING_CODE = "voice_code_start_recording"
    private const val MACRO_LIST = "voice_command_macros_v2"
    private const val MAX_MACROS = 60

    data class VoiceMacro(val code: String, val label: String, val action: String, val target: String)

    fun startRecordingCode(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(START_RECORDING_CODE, "").orEmpty()

    fun saveStartRecordingCode(context: Context, code: String): Boolean {
        val clean = code.filter(Char::isDigit)
        if (clean.length !in 2..8 || macros(context).any { it.code == clean }) return false
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(START_RECORDING_CODE, clean).apply()
        return true
    }

    fun matchesStartRecordingCode(context: Context, spoken: String): Boolean {
        val configured = startRecordingCode(context)
        val heard = spokenCodeToDigits(spoken)
        return configured.isNotBlank() && heard == configured
    }

    fun macros(context: Context): List<VoiceMacro> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(MACRO_LIST, "[]").orEmpty()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                val macro = VoiceMacro(
                    item.optString("code"),
                    item.optString("label"),
                    item.optString("action"),
                    item.optString("target")
                )
                macro.takeIf { isValidMacro(it.code, it.label, it.action, it.target) }
            }.distinctBy { it.code }
        }.getOrDefault(emptyList())
    }

    fun saveMacro(context: Context, code: String, label: String, action: String, target: String): Boolean {
        val macro = VoiceMacro(code.filter(Char::isDigit), label.trim().take(50), action, target.trim().take(600))
        if (!isValidMacro(macro.code, macro.label, macro.action, macro.target)) return false
        if (startRecordingCode(context) == macro.code) return false
        val current = macros(context).toMutableList()
        if (current.any { it.code == macro.code }) return false
        if (current.size >= MAX_MACROS) return false
        current.add(macro)
        val array = JSONArray()
        current.forEach { array.put(JSONObject()
            .put("code", it.code).put("label", it.label).put("action", it.action).put("target", it.target)) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(MACRO_LIST, array.toString()).apply()
        return true
    }

    fun removeMacro(context: Context, code: String): Boolean {
        val remaining = macros(context).filterNot { it.code == code }
        if (remaining.size == macros(context).size) return false
        val array = JSONArray()
        remaining.forEach { array.put(JSONObject()
            .put("code", it.code).put("label", it.label).put("action", it.action).put("target", it.target)) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(MACRO_LIST, array.toString()).apply()
        return true
    }

    fun matchingMacro(context: Context, spoken: String): VoiceMacro? {
        val code = spokenCodeToDigits(spoken)
        return macros(context).firstOrNull { it.code == code }
    }

    fun isValidMacro(code: String, label: String, action: String, target: String): Boolean {
        if (!code.matches(Regex("""\d{2,8}""")) || label.isBlank()) return false
        return when (action) {
            "start_recording" -> target.isBlank()
            "call_number" -> {
                val digits = target.filter(Char::isDigit)
                digits.length in 7..15 && (target.startsWith("+") || target.all { it.isDigit() || it.isWhitespace() || it == '-' })
            }
            "open_app" -> target.isNotBlank() && target.length <= 80
            "play_music_library", "play_song" -> target.isNotBlank() && target.length <= 120
            "emergency_sos", "emergency_whatsapp" -> {
                val numbers = target.split(",").map { value -> value.trim().filter { it.isDigit() || it == '+' } }
                numbers.size in 1..5 && numbers.all { Regex("\\+?\\d{7,15}").matches(it) }
            }
            else -> false
        }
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
