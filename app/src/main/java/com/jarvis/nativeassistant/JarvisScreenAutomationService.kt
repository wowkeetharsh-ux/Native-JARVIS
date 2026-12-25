package com.jarvis.nativeassistant

import android.content.Context

/**
 * Android Accessibility-based Screen Control is intentionally not part of
 * the Play Protect-safe direct-download edition. One-shot Screen Understanding
 * remains available separately through explicit Android MediaProjection consent.
 */
object JarvisScreenAutomationService {
    fun isAccessibilityEnabled(context: Context): Boolean = false
}
