package com.jarvis.nativeassistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class NotificationAnnouncementFormatterTest {
    @Test fun redactsOneTimePasscodesAndBankVerificationText() {
        val safe = NotificationAnnouncementFormatter.redactSensitiveText("Your OTP is 483921 for SBI bank verification")
        assertFalse(safe.contains("483921"))
        assertTrue(safe.contains("सुरक्षा कारणों"))
    }

    @Test fun whatsappDefaultAnnouncesSenderAndAppOnly() {
        assertEquals(
            "Boss, Vikash Kumar के नाम से WhatsApp पर नया मैसेज आया है।",
            NotificationAnnouncementFormatter.format(
                "com.whatsapp", "msg", "Family", "secret", "WhatsApp", "Boss",
                false, "Vikash Kumar"
            )
        )
    }

    @Test fun whatsappCanReadMessageOnlyWhenSelected() {
        assertEquals(
            "Boss, Vikash Kumar ने WhatsApp पर मैसेज भेजा है: Meeting at 5",
            NotificationAnnouncementFormatter.format(
                "com.whatsapp", "msg", "Family", "Meeting at 5", "WhatsApp", "Boss",
                true, "Vikash Kumar"
            )
        )
    }

    @Test fun whatsappUsesTitleWhenSenderMetadataIsMissing() {
        assertEquals(
            "Boss, Family के नाम से WhatsApp पर नया मैसेज आया है।",
            NotificationAnnouncementFormatter.format(
                "com.whatsapp", "msg", "Family", "secret", "WhatsApp", "Boss"
            )
        )
    }

    @Test fun youtubeIncludesNotificationTitleWithoutReadingBodyByDefault() {
        assertEquals(
            "Boss, Video के नाम से YouTube पर नया notification आया है।",
            NotificationAnnouncementFormatter.format(
                "com.google.android.youtube", "recommendation", "Video", "private", "YouTube", "Boss"
            )
        )
    }

    @Test fun incomingAndMissedCallRemainDistinct() {
        assertEquals(
            "Boss, आपके फोन पर कॉल आ रही है।",
            NotificationAnnouncementFormatter.format(
                "com.android.dialer", "call", "Incoming", "", "Phone", "Boss"
            )
        )
        assertEquals(
            "Boss, आपकी एक missed call आई है।",
            NotificationAnnouncementFormatter.format(
                "com.android.phone", "msg", "Missed call", "", "Phone", "Boss"
            )
        )
    }

    @Test fun sameNotificationEventGetsSamePersistentKey() {
        val first = NotificationAnnouncementFormatter.eventKey(
            "com.whatsapp", "tag", 42, 1_700_000_000_000L,
            "Vikash Kumar", "Family", "Hello"
        )
        val duplicate = NotificationAnnouncementFormatter.eventKey(
            "com.whatsapp", "tag", 42, 1_700_000_000_000L,
            "Vikash Kumar", "Family", "Hello"
        )
        assertEquals(first, duplicate)
    }

    @Test fun differentNewMessageGetsDifferentKey() {
        val first = NotificationAnnouncementFormatter.eventKey(
            "com.whatsapp", "tag", 42, 1_700_000_000_000L,
            "Vikash Kumar", "Family", "Hello"
        )
        val second = NotificationAnnouncementFormatter.eventKey(
            "com.whatsapp", "tag", 42, 1_700_000_000_001L,
            "Vikash Kumar", "Family", "Hello"
        )
        val third = NotificationAnnouncementFormatter.eventKey(
            "com.whatsapp", "tag", 42, 1_700_000_000_000L,
            "Vikash Kumar", "Family", "New message"
        )
        assertNotEquals(first, second)
        assertNotEquals(first, third)
    }
}
