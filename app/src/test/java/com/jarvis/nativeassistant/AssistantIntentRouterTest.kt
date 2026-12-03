package com.jarvis.nativeassistant

import org.junit.Assert.assertEquals
import org.junit.Test

class AssistantIntentRouterTest {
    @Test fun recognizesEnglishFlashlightCommands() {
        assertEquals(AssistantIntentRouter.Kind.FLASHLIGHT_ON, AssistantIntentRouter.classify("Jarvis light on").kind)
        assertEquals(AssistantIntentRouter.Kind.FLASHLIGHT_OFF, AssistantIntentRouter.classify("switch off torch").kind)
    }

    @Test fun recognizesHindiAndHinglishFlashlightCommands() {
        assertEquals(AssistantIntentRouter.Kind.FLASHLIGHT_ON, AssistantIntentRouter.classify("टॉर्च जला दो").kind)
        assertEquals(AssistantIntentRouter.Kind.FLASHLIGHT_OFF, AssistantIntentRouter.classify("लाइट बंद करो").kind)
        assertEquals(AssistantIntentRouter.Kind.FLASHLIGHT_ON, AssistantIntentRouter.classify("room mein andhera hai").kind)
    }

    @Test fun recognizesKnownAndUnknownAppLaunchRequests() {
        assertEquals("whatsapp", AssistantIntentRouter.classify("Open WhatsApp").target)
        assertEquals(AssistantIntentRouter.Kind.OPEN_APP, AssistantIntentRouter.classify("WhatsApp खोलो").kind)
        assertEquals(AssistantIntentRouter.Kind.UNKNOWN_ACTION, AssistantIntentRouter.classify("please open Spotify").kind)
        assertEquals(AssistantIntentRouter.Kind.UNKNOWN_ACTION, AssistantIntentRouter.classify("Netflix kholo").kind)
        assertEquals(AssistantIntentRouter.Kind.OPEN_APP, AssistantIntentRouter.classify("WhatsApp kholo").kind)
    }

    @Test fun separatesQuestionsConversationAndMath() {
        assertEquals(AssistantIntentRouter.Kind.QUESTION, AssistantIntentRouter.classify("Who is the Prime Minister of India?").kind)
        assertEquals(AssistantIntentRouter.Kind.CONVERSATION, AssistantIntentRouter.classify("How are you").kind)
        assertEquals(AssistantIntentRouter.Kind.CONVERSATION, AssistantIntentRouter.classify("Please update the app").kind)
        assertEquals(AssistantIntentRouter.Kind.CONVERSATION, AssistantIntentRouter.classify("flight information").kind)
        assertEquals(AssistantIntentRouter.Kind.TIME, AssistantIntentRouter.classify("Tell me the time").kind)
        assertEquals(AssistantIntentRouter.Kind.DATE, AssistantIntentRouter.classify("What is today's date?").kind)
        assertEquals(AssistantIntentRouter.Kind.MATH, AssistantIntentRouter.classify("2016 times 2015").kind)
    }
}
