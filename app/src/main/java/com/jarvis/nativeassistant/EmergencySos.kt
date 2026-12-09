package com.jarvis.nativeassistant

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/** Explicitly configured SOS permissions and recipient normalization. */
internal object EmergencySos {
    fun hasRequiredPermissions(context: Context): Boolean {
        val sms = context.checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
        val fine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val background = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        return sms && (fine || coarse) && background
    }

    fun recipients(raw: String): List<String> = raw.split(",")
        .map { value -> value.trim().filter { it.isDigit() || it == '+' } }
        .filter { Regex("\\+?\\d{7,15}").matches(it) }
        .distinct()
        .take(5)
}