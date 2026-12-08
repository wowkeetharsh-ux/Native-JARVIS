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
        assertEquals(AssistantIntentRouter.Kind.UNKNOWN_ACTION, AssistantIntentRouter.classify("Netflix kholo").kind)
        val spotify = AssistantIntentRouter.classify("please open Spotify")
        assertEquals(AssistantIntentRouter.Kind.UNKNOWN_ACTION, spotify.kind)
        assertEquals("spotify", spotify.target)
        val netflix = AssistantIntentRouter.classify("Netflix kholo")
        assertEquals(AssistantIntentRouter.Kind.UNKNOWN_ACTION, netflix.kind)
        assertEquals("netflix", netflix.target)
        val hinglish = AssistantIntentRouter.classify("mujhe Spotify khol ke do")
        assertEquals(AssistantIntentRouter.Kind.UNKNOWN_ACTION, hinglish.kind)
        assertEquals("spotify", hinglish.target)
        assertEquals(AssistantIntentRouter.Kind.OPEN_APP, AssistantIntentRouter.classify("WhatsApp kholo").kind)
    }

    @Test fun routesFastLocalCommandsBeforeAi() {
        val brightness = AssistantIntentRouter.classify("brightness badhao")
        assertEquals(AssistantIntentRouter.Kind.DEVICE_SETTINGS, brightness.kind)
        assertEquals("display", brightness.target)

        assertEquals(AssistantIntentRouter.Kind.VOLUME_SET, AssistantIntentRouter.classify("volume full").kind)
        assertEquals("10", AssistantIntentRouter.classify("volume full").target)
        assertEquals(AssistantIntentRouter.Kind.VOLUME_SET, AssistantIntentRouter.classify("Jarvis sound 2").kind)
        assertEquals("2", AssistantIntentRouter.classify("Jarvis sound 2").target)
        assertEquals(AssistantIntentRouter.Kind.VOLUME_SET, AssistantIntentRouter.classify("Jarvis sound 10").kind)
        assertEquals("10", AssistantIntentRouter.classify("Jarvis sound 10").target)
        assertEquals(AssistantIntentRouter.Kind.VOLUME_SET, AssistantIntentRouter.classify("Jarvis sound 20 percent").kind)
        assertEquals("2", AssistantIntentRouter.classify("Jarvis sound 20 percent").target)
        assertEquals(AssistantIntentRouter.Kind.ANSWER_CALL, AssistantIntentRouter.classify("Jarvis pick up the call").kind)
        assertEquals(AssistantIntentRouter.Kind.VOLUME_DOWN, AssistantIntentRouter.classify("volume mute").kind)
        assertEquals(AssistantIntentRouter.Kind.CONVERSATION, AssistantIntentRouter.classify("who are you").kind)
    }

    @Test fun substringWordsDoNotTriggerLightOrBandActions() {
        assertEquals(AssistantIntentRouter.Kind.CONVERSATION, AssistantIntentRouter.classify("flight information").kind)
        assertEquals(AssistantIntentRouter.Kind.CONVERSATION, AssistantIntentRouter.classify("my husband likes music").kind)
        assertEquals(AssistantIntentRouter.Kind.QUESTION, AssistantIntentRouter.classify("which machine is used in China?").kind)
    }

    @Test fun routesBluetoothToggleRequests() {
        assertEquals("bluetooth_on", AssistantIntentRouter.classify("Bluetooth on karo").target)
        assertEquals("bluetooth_off", AssistantIntentRouter.classify("Bluetooth band karo").target)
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
