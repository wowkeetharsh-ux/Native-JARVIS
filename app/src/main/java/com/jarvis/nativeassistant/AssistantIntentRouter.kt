package com.jarvis.nativeassistant

import java.text.Normalizer
import java.util.Locale

/**
 * Deterministic first-pass routing for actions that should never fall through to web search.
 * The AI backend handles natural phrasing and conversation only after these safe local checks.
 */
internal object AssistantIntentRouter {
    enum class Kind {
        FLASHLIGHT_ON, FLASHLIGHT_OFF, ASK_FLASHLIGHT,
        OPEN_APP, DEVICE_SETTINGS,
        TIME, DATE, BATTERY, VOLUME_SET, VOLUME_UP, VOLUME_DOWN, ANSWER_CALL,
        MATH, ALARM, TIMER, DIALER, CAMERA, MESSAGE, STOP_LISTENING,
        QUESTION, CONVERSATION, UNKNOWN_ACTION, UNKNOWN
    }

    data class Route(val kind: Kind, val target: String = "", val normalized: String = "")

    fun classify(raw: String): Route {
        val q = normalize(raw)
        if (q.isBlank()) return Route(Kind.UNKNOWN, normalized = q)

        if (isStop(q)) return Route(Kind.STOP_LISTENING, normalized = q)

        val greetingOrConversation = listOf(
            "how are you", "how r u", "kaise ho", "tum kaise ho", "kya haal",
            "good morning", "good evening", "thank you", "thanks",
            "who are you", "what is your name", "your name", "what can you do",
            "tum kaun ho", "aap kaun ho", "tumhara naam", "apna naam"
        ).any { JarvisTextTokenizer.containsPhrase(q, it) }
        if (greetingOrConversation) return Route(Kind.CONVERSATION, normalized = q)

        val answerCall = listOf(
            "pick up the call", "pick up call", "answer the call", "answer call",
            "accept the call", "accept call", "call uthao", "call utha lo",
            "कॉल उठाओ", "कॉल उठा लो", "फोन उठाओ", "फोन उठा लो", "कॉल रिसीव करो"
        ).any { q.contains(it) }
        if (answerCall) return Route(Kind.ANSWER_CALL, normalized = q)

        val englishTorchMention = listOf("torch", "torchlight", "flashlight", "flash light").any { JarvisTextTokenizer.containsPhrase(q, it) }
        val hindiTorchMention = listOf("टॉर्च", "टोर्च").any { q.contains(it) }
        val explicitLightAction = JarvisTextTokenizer.containsPhrase(q, "light") && listOf(
            "turn on", "switch on", "light on", "turn off", "switch off", "light off",
            "chalu", "jala", "band", "bujha", "चालू", "जलाओ", "जला", "बंद", "बुझा", "ऑफ", "ऑन"
        ).any { q.contains(it) }
        val questionCue = Regex("""\b(what|who|why|when|where|how|explain|define)\b""").containsMatchIn(q) ||
            listOf("क्या", "कौन", "क्यों", "कैसे", "कहाँ", "कब", "समझाओ").any { q.contains(it) }
        val impliesTorch = !questionCue && (q.contains("dark") || q.contains("andhera") || q.contains("अंधेरा")) &&
            (q.contains("room") || q.contains("kamra") || q.contains("कमरा") || q.contains("यहाँ") || q.contains("here"))
        if (VoiceMathEngine.isMathRequest(q)) return Route(Kind.MATH, normalized = q)
        val casualConversation = listOf("how are you", "how r u", "kaise ho", "tum kaise ho", "kya haal", "good morning", "good evening", "thank you", "thanks").any { q.contains(it) }
        if (casualConversation) return Route(Kind.CONVERSATION, normalized = q)
        if (questionCue && !explicitLightAction && (englishTorchMention || hindiTorchMention)) return Route(Kind.QUESTION, normalized = q)
        if (englishTorchMention || hindiTorchMention || explicitLightAction || impliesTorch) {
            val off = listOf("turn off", "switch off", "light off", "torch off", "band", "bujha", "बंद", "बुझा", "ऑफ").any { JarvisTextTokenizer.containsPhrase(q, it) }
            val on = listOf("turn on", "switch on", "light on", "torch on", "chalu", "jala", "चालू", "जलाओ", "जला", "ऑन").any { JarvisTextTokenizer.containsPhrase(q, it) }
            return when {
                off -> Route(Kind.FLASHLIGHT_OFF, normalized = q)
                on || impliesTorch -> Route(Kind.FLASHLIGHT_ON, normalized = q)
                else -> Route(Kind.ASK_FLASHLIGHT, normalized = q)
            }
        }

        val asksForSettings = listOf("settings", "setting", "सेटिंग", "सेटिंग्स").any { q.contains(it) }
        if (asksForSettings) {
            val settingsTarget = when {
                q.contains("battery") || q.contains("बैटरी") || q.contains("power") -> "battery_settings"
                q.contains("sound") || q.contains("audio") || q.contains("ध्वनि") || q.contains("आवाज") || q.contains("आवाज़") -> "sound"
                q.contains("location") || q.contains("लोकेशन") -> "location"
                q.contains("notification") || q.contains("notifications") || q.contains("नोटिफिकेशन") -> "notifications"
                q.contains("privacy") || q.contains("प्राइवेसी") -> "privacy"
                q.contains("security") || q.contains("सुरक्षा") -> "security"
                q.contains("storage") || q.contains("स्टोरेज") -> "storage"
                q.contains("language") || q.contains("keyboard") || q.contains("भाषा") || q.contains("कीबोर्ड") -> "language"
                q.contains("apps") || q.contains("applications") || q.contains("ऐप्स") -> "apps"
                else -> ""
            }
            if (settingsTarget.isNotBlank()) return Route(Kind.DEVICE_SETTINGS, settingsTarget, q)
        }

        if (q.contains("battery") || q.contains("बैटरी") || q.contains("charge kitna") || q.contains("charge कितना")) {
            return Route(Kind.BATTERY, normalized = q)
        }
        if (q.contains("समय") || q.contains("वक्त") || q.contains("samay") || Regex("""\b(time|clock)\b""").containsMatchIn(q)) {
            return Route(Kind.TIME, normalized = q)
        }
        if (q.contains("तारीख") || q.contains("आज कौन सा दिन") || q.contains("aaj ki date") || Regex("""\b(date|day)\b""").containsMatchIn(q)) {
            return Route(Kind.DATE, normalized = q)
        }

        val mentionsVolume = listOf("volume", "वॉल्यूम", "वोल्यूम", "sound", "साउंड", "audio", "आवाज", "आवाज़", "ध्वनि")
            .any { q.contains(it) }
        if (mentionsVolume) {
            val level = volumeLevel(q)
            if (level != null) return Route(Kind.VOLUME_SET, level.toString(), q)
            if (listOf("increase", "raise", "louder", "up", "full", "maximum", "max", "फुल", "पूरा", "बढ़", "बढ", "तेज", "ज्यादा")
                    .any { q.contains(it) }) return Route(Kind.VOLUME_UP, normalized = q)
            if (listOf("decrease", "lower", "quieter", "down", "minimum", "mute", "zero", "कम", "घटा", "धीम", "म्यूट")
                    .any { q.contains(it) }) return Route(Kind.VOLUME_DOWN, normalized = q)
        }

        if (q.contains("timer") || q.contains("टाइमर") || q.contains("countdown")) return Route(Kind.TIMER, normalized = q)
        if (q.contains("alarm") || q.contains("अलार्म")) return Route(Kind.ALARM, normalized = q)
        if (q.contains("message") || q.contains("मैसेज") || q.contains("संदेश")) {
            return Route(Kind.MESSAGE, normalized = q)
        }
        if (q.contains("call") || q.contains("कॉल") || q.contains("डायल") || q.contains("फोन लग")) {
            return Route(Kind.DIALER, normalized = q)
        }

        if (q.contains("brightness") || q.contains("ब्राइटनेस") || q.contains("चमक") ||
            q.contains("screen light") || q.contains("display settings")) {
            return Route(Kind.DEVICE_SETTINGS, "display", q)
        }

        if (q.contains("wifi") || q.contains("वाईफाई") || q.contains("वाई फाई")) {
            return Route(Kind.DEVICE_SETTINGS, "wifi", q)
        }
        if (q.contains("bluetooth") || q.contains("ब्लूटूथ")) {
            val turnOn = listOf("on", "enable", "चालू", "ऑन", "कर दो").any { q.contains(it) }
            val turnOff = listOf("off", "disable", "band", "बंद", "ऑफ").any { q.contains(it) }
            return Route(Kind.DEVICE_SETTINGS, if (turnOn) "bluetooth_on" else if (turnOff) "bluetooth_off" else "bluetooth", q)
        }
        if (q.contains("airplane") || q.contains("एयरप्लेन") || q.contains("हवाई जहाज")) {
            return Route(Kind.DEVICE_SETTINGS, "airplane", q)
        }

        val app = detectApp(q)
        val hasOpenVerb = Regex("\\b(open|launch|start)\\b").containsMatchIn(q) || listOf("खोल", "खोलो", "ओपन", "kholo", "khol", "chalao", "चला दो", "चला").any { JarvisTextTokenizer.containsPhrase(q, it) }
        if (app.isNotBlank() && hasOpenVerb) return Route(Kind.OPEN_APP, app, q)
        if (q.contains("camera") || q.contains("कैमरा")) return Route(Kind.CAMERA, normalized = q)

        if (looksLikeMath(q)) return Route(Kind.MATH, normalized = q)

        val actionPhrase = Regex("\\b(open|launch|start)\\b").containsMatchIn(q) ||
            listOf("turn on", "turn off", "switch on", "switch off", "set ", "play ", "खोलो", "खोल ", "khol", "kholo", "ओपन", "चालू", "बंद करो", "लगाओ", "चला दो").any { q.contains(it) } ||
            q.startsWith("खोल")
        if (actionPhrase) {
            val target = q.replace(Regex("\\b(open|launch|start|set|play|please|mujhe|jara|zara|can you|could you)\\b"), " ")
                .replace(Regex("\\b(khol|kholo|chalao)\\b"), " ")
                .replace(Regex("\\b(app|ko|please)\\b"), " ")
                .replace(Regex("\\s+"), " ").trim()
            return Route(Kind.UNKNOWN_ACTION, target, q)
        }

        val question = q.contains("?") ||
            listOf("who", "what", "why", "when", "where", "how", "which", "tell me", "explain", "kya", "kaun", "kyun", "kab", "kahan", "kaise", "batao", "बताओ", "कौन", "क्या", "क्यों", "कैसे", "कहाँ", "कब").any { JarvisTextTokenizer.containsPhrase(q, it) }
        return if (question) Route(Kind.QUESTION, normalized = q) else Route(Kind.CONVERSATION, normalized = q)
    }

    // Volume commands use a 1–10 scale: 2 = about 20%, 10 = maximum.
    private fun volumeLevel(q: String): Int? {
        if (listOf("full", "maximum", "max", "फुल", "पूरा", "पूरी आवाज").any { q.contains(it) }) return 10
        val percent = Regex("""(?:^|\s)(100|[1-9]?\d)\s*(?:percent|%)""").find(q)
            ?.groupValues?.get(1)?.toIntOrNull()
        if (percent != null) return ((percent + 5) / 10).coerceIn(0, 10)
        Regex("""(?<!\d)(10|[1-9])(?!\d)""").find(q)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        val numberWords = mapOf(
            "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5,
            "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10,
            "ek" to 1, "do" to 2, "teen" to 3, "char" to 4, "chaar" to 4,
            "paanch" to 5, "panch" to 5, "chhe" to 6, "cheh" to 6, "saat" to 7,
            "aath" to 8, "nau" to 9, "das" to 10,
            "एक" to 1, "दो" to 2, "तीन" to 3, "चार" to 4, "पांच" to 5, "पाँच" to 5,
            "छह" to 6, "छः" to 6, "सात" to 7, "आठ" to 8, "नौ" to 9, "दस" to 10
        )
        return q.split(Regex("\\s+")).firstNotNullOfOrNull { numberWords[it] }
    }

    private fun detectApp(q: String): String {
        val aliases = linkedMapOf(
            "whatsapp" to listOf("whatsapp", "what's app", "whats app", "what app", "what sap", "व्हाट्सएप", "व्हाट्स ऐप", "वाट्सएप"),
            "youtube" to listOf("youtube", "you tube", "यूट्यूब"),
            "chrome" to listOf("chrome", "क्रोम"),
            "camera" to listOf("camera", "कैमरा"),
            "settings" to listOf("settings", "setting", "सेटिंग"),
            "dialer" to listOf("dialer", "phone app", "फोन", "डायलर")
        )
        return aliases.entries.firstOrNull { (_, words) -> words.any { q.contains(it) } }?.key ?: ""
    }

    private fun looksLikeMath(q: String): Boolean = VoiceMathEngine.isMathRequest(q)

    private fun isStop(q: String): Boolean =
        listOf("stop listening", "stop jarvis", "shutdown jarvis", "बंद हो जाओ", "बंद हो जा", "जार्विस बंद", "jarvis band", "jarvis stop").any { JarvisTextTokenizer.containsPhrase(q, it) }

    private fun normalize(value: String): String {
        return Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFC)
            .replace("what's app", "whatsapp")
            .replace("whats app", "whatsapp")
            .replace("what app", "whatsapp")
            .replace("what sap", "whatsapp")
            .replace("व्हाट्स ऐप", "whatsapp")
            .replace("व्हाट्सएप", "whatsapp")
            .replace("flash light", "flashlight")
            .replace("you tube", "youtube")
            .replace("jarvish", "jarvis")
            .replace("pick up call", "pick up the call")
            .replace("pick up the phone", "pick up the call")
            .replace("answer phone", "answer call")
            .replace("sound ko", "sound")
            .replace("wi-fi", "wifi")
            .replace("wi fi", "wifi")
            .replace("वाई-फाई", "wifi")
            .replace("वाई फाई", "wifi")
            .replace("वाईफाई", "wifi")
            .replace("ओपन", "open")
            .replace("खोल दो", "खोलो")
            .replace("khol ke do", "open")
            .replace("khol kar do", "open")
            .replace("khol do", "open")
            .replace("kholo", "open")
            .replace("mujhe ", "")
            .replace("please ", "")
            .replace("लाइट", "light")
            .replace(Regex("[,।!]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
