package com.jarvis.nativeassistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class JarvisReminderManagerTest {
    @Test fun parsesRelativeMinuteReminder() {
        val now = 1_800_000_000_000L
        val result = JarvisReminderManager.parse("remind me in 20 minutes to call home", now)!!
        assertEquals(now + 20 * 60_000L, result.atMillis)
        assertEquals("to call home", result.title)
    }

    @Test fun parsesHindiRelativeReminder() {
        val now = 1_800_000_000_000L
        val result = JarvisReminderManager.parse("20 मिनट में दवाई लेना", now)!!
        assertEquals(now + 20 * 60_000L, result.atMillis)
    }

    @Test fun parsesTomorrowEveningReminder() {
        val now = java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.DECEMBER, 7, 10, 0, 0)
        }.timeInMillis
        val result = JarvisReminderManager.parse("remind me tomorrow at 5 pm to study", now)
        assertNotNull(result)
        val calendar = java.util.Calendar.getInstance().apply { timeInMillis = result!!.atMillis }
        assertEquals(17, calendar.get(java.util.Calendar.HOUR_OF_DAY))
        assertEquals(8, calendar.get(java.util.Calendar.DAY_OF_MONTH))
    }
}
