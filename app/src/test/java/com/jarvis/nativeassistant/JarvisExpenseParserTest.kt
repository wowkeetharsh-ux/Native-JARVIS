package com.jarvis.nativeassistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JarvisExpenseParserTest {
    @Test fun parsesHindiChaiExpense() {
        val result = JarvisExpenseParser.parse("200 rupaye chai pe")!!
        assertEquals(20_000L, result.amountPaise)
        assertEquals("Food", result.category)
    }

    @Test fun parsesRupeeFuelExpense() {
        val result = JarvisExpenseParser.parse("₹85 petrol")!!
        assertEquals(8_500L, result.amountPaise)
        assertEquals("Fuel", result.category)
    }

    @Test fun rejectsNonExpenseText() {
        assertNull(JarvisExpenseParser.parse("open YouTube"))
    }
}
