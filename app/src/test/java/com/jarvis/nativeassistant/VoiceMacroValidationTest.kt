package com.jarvis.nativeassistant

import org.junit.Assert.*
import org.junit.Test

class VoiceMacroValidationTest {
    @Test fun macrosAreValidatedAndRestrictedToSafeActions() {
        assertTrue(VoiceCommandCodeManager.isValidMacro("113", "Call home", "call_number", "+919876543210"))
        assertTrue(VoiceCommandCodeManager.isValidMacro("114", "Start recording", "start_recording", ""))
        assertTrue(VoiceCommandCodeManager.isValidMacro("115", "Open WhatsApp", "open_app", "com.whatsapp"))
        assertTrue(VoiceCommandCodeManager.isValidMacro("116", "Emergency Call", "emergency_sos", "+919876543210, 9876543210"))
        assertTrue(VoiceCommandCodeManager.isValidMacro("120", "Emergency WhatsApp", "emergency_whatsapp", "9876543210, +919876543211"))
        assertFalse(VoiceCommandCodeManager.isValidMacro("117", "Emergency", "emergency_sos", ""))
        assertFalse(VoiceCommandCodeManager.isValidMacro("118", "Emergency", "emergency_sos", "not a phone"))
        assertFalse(VoiceCommandCodeManager.isValidMacro("119", "Emergency", "emergency_sos", "+919876543210, +919876543211, +919876543212, +919876543213, +919876543214, +919876543215"))
        assertFalse(VoiceCommandCodeManager.isValidMacro("1", "Call", "call_number", "9876543210"))
        assertFalse(VoiceCommandCodeManager.isValidMacro("116", "Call", "call_number", "not a phone"))
        assertFalse(VoiceCommandCodeManager.isValidMacro("117", "Run shell", "shell", "rm -rf /"))
        assertFalse(VoiceCommandCodeManager.isValidMacro("112", "Emergency", "call_number", "112"))
    }

    @Test fun spokenNumericCodesNormalizeHindiAndEnglish() {
        assertEquals("112", VoiceCommandCodeManager.spokenCodeToDigits("Jarvis one one two"))
        assertEquals("113", VoiceCommandCodeManager.spokenCodeToDigits("जार्विस एक एक तीन"))
        assertEquals("", VoiceCommandCodeManager.spokenCodeToDigits("Jarvis start recording"))
    }
}
