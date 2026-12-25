package com.jarvis.nativeassistant

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Opens a pre-filled WhatsApp emergency message for one saved contact.
 * The user must review the recipient/message and press Send themselves.
 * JARVIS never clicks WhatsApp's Send button or sends to contacts in the background.
 */
internal object EmergencyWhatsAppFlow {
    private const val WHATSAPP = "com.whatsapp"
    private const val WHATSAPP_BUSINESS = "com.whatsapp.w4b"

    fun start(
        context: Context,
        recipients: List<String>,
        commandLabel: String,
        commandCode: String,
        locationUrl: String
    ): String? {
        val recipient = recipients.firstOrNull()?.filter { it.isDigit() }
            ?.takeIf { it.length in 10..15 }
            ?: return "Emergency WhatsApp contact save नहीं है।"
        if ((context.getSystemService(android.content.Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager)
                ?.isDeviceLocked == true
        ) return "फोन unlock करें। WhatsApp में emergency draft खोलने के लिए screen खुली होनी चाहिए।"

        val packageName = chooseInstalledPackage(context)
            ?: return "इस फोन में WhatsApp या WhatsApp Business install नहीं है।"
        val locationLine = locationUrl.ifBlank { "Location unavailable" }
        val message = "Emergency alert: $commandLabel (code $commandCode). I need help. Current location: $locationLine"
        val uri = Uri.parse("https://wa.me/$recipient?text=" + Uri.encode(message))
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage(packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (runCatching { context.startActivity(intent) }.isSuccess) null
        else "WhatsApp chat नहीं खुल पाई। WhatsApp install और screen unlock जाँचें।"
    }

    private fun chooseInstalledPackage(context: Context): String? =
        listOf(WHATSAPP, WHATSAPP_BUSINESS).firstOrNull { packageName ->
            runCatching { context.packageManager.getApplicationInfo(packageName, 0) }.isSuccess
        }
}
