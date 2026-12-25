package com.jarvis.nativeassistant

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.telephony.PhoneNumberUtils

/**
 * Prepares a WhatsApp message for the user.
 * JARVIS opens the selected chat with a draft; the user reviews it and presses Send.
 * No Accessibility click, background send, or automatic delivery verification is performed.
 */
internal object JarvisWhatsAppSendFlow {
    private const val WHATSAPP = "com.whatsapp"
    private const val WHATSAPP_BUSINESS = "com.whatsapp.w4b"
    private const val MAX_MESSAGE_LENGTH = 1000

    fun start(context: Context, rawPhone: String, rawMessage: String): String? {
        val recipient = EmergencySos.recipients(rawPhone).firstOrNull()
            ?: return "WhatsApp number सही नहीं है। Country code सहित पूरा number बोलें।"
        val digits = recipient.filter(Char::isDigit)
        if (digits.length !in 10..15 || PhoneNumberUtils.isEmergencyNumber(digits)) {
            return "यह number WhatsApp message के लिए सुरक्षित नहीं है।"
        }

        val message = rawMessage.trim()
        if (message.isBlank() || message.length > MAX_MESSAGE_LENGTH) {
            return "Message खाली है या 1000 characters से बड़ा है।"
        }
        if (Regex("""\\b(otp|one time password|password|passcode|pin|cvv|security code)\\b|ओटीपी|पासवर्ड|पिन|सीवीवी""", RegexOption.IGNORE_CASE)
                .containsMatchIn(message)
        ) {
            return "OTP, password, PIN या CVV जैसे secret message में शामिल नहीं करूँगा।"
        }

        val packageName = chooseInstalledPackage(context)
            ?: return "इस phone में WhatsApp या WhatsApp Business install नहीं है।"
        val uri = Uri.parse("https://wa.me/$digits?text=" + Uri.encode(message))
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage(packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (runCatching { context.startActivity(intent) }.isSuccess) null
        else "WhatsApp chat नहीं खुल सकी। WhatsApp install और screen unlock जाँचें।"
    }

    private fun chooseInstalledPackage(context: Context): String? =
        listOf(WHATSAPP, WHATSAPP_BUSINESS).firstOrNull { packageName ->
            runCatching { context.packageManager.getApplicationInfo(packageName, 0) }.isSuccess
        }
}
