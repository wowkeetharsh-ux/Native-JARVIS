package com.jarvis.nativeassistant

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceMathEngineTest {
    @Test fun calculatesLargeIntegerMultiplication() {
        assertEquals("2,016 × 2,015 = 4,062,240", VoiceMathEngine.calculate("2016 times 2015"))
        assertEquals("2,016 × 2,015 = 4,062,240", VoiceMathEngine.calculate("2016 गुने 2015"))
    }

    @Test fun calculatesAdditionSubtractionAndDivision() {
        assertEquals("250 + 750 = 1,000", VoiceMathEngine.calculate("250 plus 750"))
        assertEquals("1,000 − 350 = 650", VoiceMathEngine.calculate("1000 mein se 350 minus karo"))
        assertEquals("5,000 ÷ 25 = 200", VoiceMathEngine.calculate("5000 divided by 25"))
    }

    @Test fun parsesSpokenEnglishAndHindiNumbers() {
        assertEquals("250 × 2 = 500", VoiceMathEngine.calculate("two hundred and fifty times two"))
        assertEquals("120 × 3 = 360", VoiceMathEngine.calculate("एक सौ बीस गुना तीन"))
    }

    @Test fun calculatesPercentagesAndDecimals() {
        assertEquals("20% of 500 = 100", VoiceMathEngine.calculate("20 percent of 500"))
        assertEquals("20% of 500 = 100", VoiceMathEngine.calculate("500 ka 20 percent"))
        assertEquals("2.5 + 1.5 = 4", VoiceMathEngine.calculate("two point five plus one point five"))
        assertEquals("2 + 3 × 4 = 14", VoiceMathEngine.calculate("2 plus 3 times 4"))
        assertEquals("50% of 200 = 100", VoiceMathEngine.calculate("200 का 50 प्रतिशत"))
    }

    @Test fun doesNotTreatOrdinaryLightQuestionsAsTorchActions() {
        assertEquals(AssistantIntentRouter.Kind.QUESTION, AssistantIntentRouter.classify("What is the speed of light?").kind)
        assertEquals(AssistantIntentRouter.Kind.FLASHLIGHT_ON, AssistantIntentRouter.classify("turn on the light").kind)
        assertEquals(AssistantIntentRouter.Kind.MATH, AssistantIntentRouter.classify("What is 2 plus 2?").kind)
    }

    @Test fun handlesDivisionByZero() {
        assertEquals("शून्य से भाग नहीं किया जा सकता।", VoiceMathEngine.calculate("10 divided by 0"))
    }
}
