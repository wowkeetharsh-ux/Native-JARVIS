package com.jarvis.nativeassistant

import org.junit.Assert.*
import org.junit.Test

class JarvisSensitiveDataGuardTest {
    @Test fun credentialsAreNeverAllowedIntoMemory() {
        assertTrue(JarvisSensitiveDataGuard.containsCredentials("My OTP is 483921"))
        assertTrue(JarvisSensitiveDataGuard.containsCredentials("remember my password"))
        assertTrue(JarvisSensitiveDataGuard.containsCredentials("मेरा पिन 1234"))
        assertFalse(JarvisSensitiveDataGuard.containsCredentials("मेरा लक्ष्य पढ़ाई करना है"))
    }
}
