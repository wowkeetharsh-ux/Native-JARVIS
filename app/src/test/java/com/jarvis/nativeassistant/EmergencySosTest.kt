package com.jarvis.nativeassistant

import org.junit.Assert.assertEquals
import org.junit.Test

class EmergencySosTest {
    @Test fun recipientListIsNormalizedAndLimitedToFive() {
        assertEquals(listOf("+919876543210", "9876543210"),
            EmergencySos.recipients("+91 98765-43210, (98765) 43210"))
        assertEquals(5, EmergencySos.recipients(
            "9876543210,9876543211,9876543212,9876543213,9876543214,9876543215"
        ).size)
        assertEquals(emptyList<String>(), EmergencySos.recipients("not a phone"))
    }
}