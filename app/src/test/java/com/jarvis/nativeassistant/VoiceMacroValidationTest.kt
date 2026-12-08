package com.jarvis.nativeassistant

import org.junit.Assert.*
import org.junit.Test

class VoiceMacroValidationTest {
    @Test fun macrosAreValidatedAndRestrictedToSafeActions() {
        assertTrue(VoiceCommandCodeManager.isValidMacro("113", "Call home", "call_number", "+919876543210"))
        assertTrue(VoiceCommandCodeManager.isValidMacro("114", "Start recording", "start_recording", ""))
        assertTrue(VoiceCommandCodeManager.isValidMacro("115", "Open YouTube", "open_app", "YouTube"))
        assertFalse(VoiceCommandCodeManager.isValidMacro("1", "Call", "call_number", "9876543210"))
        assertFalse(VoiceCommandCodeManager.isValidMacro("116", "Call", "call_number", "not a phone"))
        assertFalse(VoiceCommandCodeManager.isValidMacro("117", "Run shell", "shell", "rm -rf /"))
    }
}
