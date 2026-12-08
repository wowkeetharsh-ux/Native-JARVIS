package com.jarvis.nativeassistant

import org.junit.Assert.*
import org.junit.Test

class JarvisTextToolsTest {
    @Test fun hindiMatrasStayAttachedToTheirWords() {
        val tokens = JarvisTextTokenizer.tokens("मेरी किताब कहाँ है")
        assertTrue(tokens.contains("मेरी"))
        assertTrue(tokens.contains("किताब"))
        assertTrue(tokens.contains("कहाँ"))
    }

    @Test fun matchingUsesWholeWordsForEnglishAndHindi() {
        assertFalse(JarvisTextTokenizer.containsPhrase("which machine china", "hi"))
        assertFalse(JarvisTextTokenizer.containsPhrase("flight information", "light"))
        assertFalse(JarvisTextTokenizer.containsPhrase("my husband likes music", "band"))
        assertTrue(JarvisTextTokenizer.containsPhrase("please say hi", "hi"))
        assertTrue(JarvisTextTokenizer.containsPhrase("मेरी किताब कहाँ है", "किताब"))
    }

    @Test fun titleReplacementDoesNotChangeWordsContainingHonorific() {
        val source = "सरकार, सरल और सर्दी। सर आइए, sir please."
        assertEquals(
            "सरकार, सरल और सर्दी। Boss आइए, Boss please.",
            JarvisSpeechPersonalizer.applyTitle(source, "Boss")
        )
    }
}
