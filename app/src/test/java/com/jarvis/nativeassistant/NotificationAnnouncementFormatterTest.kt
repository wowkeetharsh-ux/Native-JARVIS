package com.jarvis.nativeassistant
import org.junit.Assert.assertEquals
import org.junit.Test
class NotificationAnnouncementFormatterTest {
    @Test fun whatsappMessageDoesNotReadBody() {
        assertEquals("Boss, WhatsApp से नया मैसेज आया है।",
            NotificationAnnouncementFormatter.format("com.whatsapp", "msg", "Family", "secret", "WhatsApp", "Boss"))
    }

    @Test fun notificationContentIsOnlyReadWhenOptedIn() {
        assertEquals("Boss, WhatsApp से notification: Family: Meeting at 5",
            NotificationAnnouncementFormatter.format("com.whatsapp", "msg", "Family", "Meeting at 5", "WhatsApp", "Boss", true))
    }
    @Test fun youtubeAlert() {
        assertEquals("Boss, YouTube का नोटिफिकेशन आया है।",
            NotificationAnnouncementFormatter.format("com.google.android.youtube", "recommendation", "Video", "private", "YouTube", "Boss"))
    }
    @Test fun incomingAndMissedCall() {
        assertEquals("Boss, आपके फोन पर कॉल आ रही है।",
            NotificationAnnouncementFormatter.format("com.android.dialer", "call", "Incoming", "", "Phone", "Boss"))
        assertEquals("Boss, आपकी एक missed call आई है।",
            NotificationAnnouncementFormatter.format("com.android.phone", "msg", "Missed call", "", "Phone", "Boss"))
    }
}
