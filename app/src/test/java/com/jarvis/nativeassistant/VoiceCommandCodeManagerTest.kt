package com.jarvis.nativeassistant

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceCommandCodeManagerTest {
    @Test
    fun convertsNumericAndEnglishDigitByDigitCodes() {
        assertEquals("112", VoiceCommandCodeManager.spokenCodeToDigits("Jarvis 112"))
        assertEquals("112", VoiceCommandCodeManager.spokenCodeToDigits("Jarvis one one two"))
    }

    @Test
    fun convertsHindiDigitByDigitCodes() {
        assertEquals("112", VoiceCommandCodeManager.spokenCodeToDigits("जार्विस एक एक दो"))
    }

    @Test
    fun rejectsUnconfiguredNaturalLanguage() {
        assertEquals("", VoiceCommandCodeManager.spokenCodeToDigits("start recording now"))
    }
}
