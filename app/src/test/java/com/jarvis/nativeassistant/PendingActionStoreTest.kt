package com.jarvis.nativeassistant

import org.junit.Assert.*
import org.junit.Test

class PendingActionStoreTest {
    @Test fun confirmationsRequireAnExactShortAnswer() {
        assertTrue(PendingActionStore.isAffirmative("हाँ"))
        assertTrue(PendingActionStore.isAffirmative("yes"))
        assertFalse(PendingActionStore.isAffirmative("yes please"))
        assertFalse(PendingActionStore.isAffirmative("yesterday"))
        assertTrue(PendingActionStore.isNegative("नहीं"))
        assertFalse(PendingActionStore.isNegative("no problem, do it"))
    }

    @Test fun ttlIsFifteenSeconds() {
        assertEquals(15_000L, PendingActionStore.TTL_MS)
    }
}
