package com.jarvis.nativeassistant

import org.junit.Assert.assertEquals
import org.junit.Test

class AssistantSettingsIntentTest {
    @Test fun routesCommonSettingsCommandsLocally() {
        assertEquals("battery_settings", AssistantIntentRouter.classify("open battery settings").target)
        assertEquals("sound", AssistantIntentRouter.classify("open sound settings").target)
        assertEquals("location", AssistantIntentRouter.classify("open location settings").target)
        assertEquals("notifications", AssistantIntentRouter.classify("open notification settings").target)
        assertEquals("privacy", AssistantIntentRouter.classify("open privacy settings").target)
        assertEquals("security", AssistantIntentRouter.classify("open security settings").target)
        assertEquals("storage", AssistantIntentRouter.classify("open storage settings").target)
        assertEquals("language", AssistantIntentRouter.classify("open language settings").target)
        assertEquals("apps", AssistantIntentRouter.classify("open apps settings").target)
    }

    @Test fun batteryLevelQueryIsNotMisroutedToSettings() {
        assertEquals(AssistantIntentRouter.Kind.BATTERY, AssistantIntentRouter.classify("battery level").kind)
    }
}
