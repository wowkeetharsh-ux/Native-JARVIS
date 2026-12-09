package com.jarvis.nativeassistant

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.PhoneNumberUtils

/** Explicitly configured SOS permissions and recipient normalization. */
internal object EmergencySos {
    fun hasRequiredPermissions(context: Context): Boolean {
        val fine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val background = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        return (fine || coarse) && background
    }

    fun recipients(raw: String): List<String> = raw.split(",")
        .mapNotNull { rawNumber ->
            val compact = rawNumber.trim().filter { it.isDigit() || it == '+' }
            val e164 = when {
                compact.startsWith("+") -> compact
                compact.length == 10 -> "+91$compact"
                compact.length == 12 && compact.startsWith("91") -> "+$compact"
                else -> if (compact.length in 8..15 && compact.all { it.isDigit() }) PhoneNumberUtils.formatNumberToE164(compact, "IN") else null
            }
            e164?.takeIf { Regex("\\+[1-9]\\d{7,14}").matches(it) }
        }
        .distinct()
        .take(5)
}