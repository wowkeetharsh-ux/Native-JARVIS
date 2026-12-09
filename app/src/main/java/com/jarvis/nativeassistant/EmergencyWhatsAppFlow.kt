package com.jarvis.nativeassistant

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray

/**
 * Uses the WhatsApp app already installed on the phone. No Meta/WhatsApp API,
 * server token, or cloud message endpoint is used.
 *
 * Sending is allowed only after the user enables JARVIS Screen Control in
 * Android Accessibility settings. The phone must be unlocked and WhatsApp
 * must expose the prefilled chat and Send control to Accessibility.
 */
internal object EmergencyWhatsAppFlow {
    private const val PREFS = "jarvis_emergency_whatsapp"
    private const val KEY_ACTIVE = "active"
    private const val KEY_RECIPIENTS = "recipients"
    private const val KEY_INDEX = "index"
    private const val KEY_MESSAGE = "message"
    private const val KEY_PACKAGE = "package"
    private const val KEY_STAGE = "stage"
    private const val KEY_SENT = "sent"
    private const val KEY_TOTAL = "total"
    private const val KEY_LAST_PACKAGE = "last_used_package"

    private const val WHATSAPP = "com.whatsapp"
    private const val WHATSAPP_BUSINESS = "com.whatsapp.w4b"
    private val handler = Handler(Looper.getMainLooper())
    private var timeoutRunnable: Runnable? = null
    private var verifyRunnable: Runnable? = null
    private var verifyAttempts = 0

    fun start(
        context: Context,
        recipients: List<String>,
        commandLabel: String,
        commandCode: String,
        locationUrl: String
    ): String? {
        if (!JarvisScreenAutomationService.isAccessibilityEnabled(context)) {
            return "पहले Android Settings > Accessibility में JARVIS Screen Control ON करें।"
        }
        if (isDeviceLocked(context)) return "फोन unlock करें। WhatsApp में emergency message भेजने के लिए screen खुली होनी चाहिए।"
        if (recipients.isEmpty()) return "Emergency WhatsApp contact save नहीं है।"
        val chosenPackage = chooseInstalledPackage(context) ?: return "इस फोन में WhatsApp या WhatsApp Business install नहीं है।"

        val locationLine = locationUrl.ifBlank { "Location unavailable" }
        val message = "Emergency alert: $commandLabel (code $commandCode). I need help. Current location: $locationLine"
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(KEY_ACTIVE, true)
            .putString(KEY_RECIPIENTS, JSONArray(recipients).toString())
            .putInt(KEY_INDEX, 0)
            .putInt(KEY_SENT, 0)
            .putInt(KEY_TOTAL, recipients.size)
            .putString(KEY_MESSAGE, message)
            .putString(KEY_PACKAGE, chosenPackage)
            .putString(KEY_STAGE, "opening")
            .apply()

        cancelTimers()
        if (!launchCurrent(context, prefs)) {
            prefs.edit().putBoolean(KEY_ACTIVE, false).apply()
            return "WhatsApp chat नहीं खुल पाया। WhatsApp install और default app settings जाँचें।"
        }
        scheduleTimeout(context)
        return null
    }

    fun onAccessibilityEvent(service: JarvisScreenAutomationService, event: AccessibilityEvent) {
        val packageName = event.packageName?.toString().orEmpty()
        if (packageName != WHATSAPP && packageName != WHATSAPP_BUSINESS) return

        val prefs = service.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_LAST_PACKAGE, packageName).apply()
        if (!prefs.getBoolean(KEY_ACTIVE, false)) return
        if (isDeviceLocked(service)) {
            finish(service, false, "फोन lock हो गया; WhatsApp send रोक दिया।")
            return
        }
        if (packageName != prefs.getString(KEY_PACKAGE, "")) return

        when (prefs.getString(KEY_STAGE, "opening")) {
            "opening" -> tryPressSend(service, prefs)
            "verifying" -> scheduleVerification(service, prefs)
        }
    }

    private fun chooseInstalledPackage(context: Context): String? {
        val installed = listOf(WHATSAPP, WHATSAPP_BUSINESS).filter { pkg ->
            runCatching { context.packageManager.getApplicationInfo(pkg, 0) }.isSuccess
        }
        if (installed.isEmpty()) return null
        val lastUsed = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LAST_PACKAGE, "").orEmpty()
        return lastUsed.takeIf { it in installed } ?: installed.first()
    }

    private fun currentRecipient(prefs: android.content.SharedPreferences): String? {
        val raw = runCatching { JSONArray(prefs.getString(KEY_RECIPIENTS, "[]")) }.getOrNull() ?: return null
        val index = prefs.getInt(KEY_INDEX, 0)
        return raw.optString(index).takeIf { it.isNotBlank() }
    }

    private fun launchCurrent(context: Context, prefs: android.content.SharedPreferences): Boolean {
        val recipient = currentRecipient(prefs)?.filter { it.isDigit() } ?: return false
        val packageName = prefs.getString(KEY_PACKAGE, "").orEmpty()
        if (packageName != WHATSAPP && packageName != WHATSAPP_BUSINESS) return false
        val message = prefs.getString(KEY_MESSAGE, "").orEmpty()
        if (message.isBlank()) return false
        val uri = Uri.parse("https://wa.me/$recipient?text=" + Uri.encode(message))
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage(packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun tryPressSend(service: JarvisScreenAutomationService, prefs: android.content.SharedPreferences) {
        val root = runCatching { service.rootInActiveWindow }.getOrNull() ?: return
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        collectNodes(root, nodes, 0)
        val message = prefs.getString(KEY_MESSAGE, "").orEmpty()
        val requiredPrefix = message.take(28)
        val draftVisible = nodes.any { node ->
            val label = nodeLabel(node)
            label.contains(requiredPrefix, ignoreCase = true)
        }
        if (!draftVisible) return

        val sendNode = nodes.firstOrNull { node ->
            if (!node.isVisibleToUser || !node.isEnabled) return@firstOrNull false
            val label = (nodeLabel(node) + " " + node.viewIdResourceName.orEmpty()).lowercase()
            node.isClickable && (
                label.contains("send") ||
                label.contains("भेज") ||
                label.contains("senden") ||
                label.contains("envoyer")
            )
        } ?: return

        val clickTarget = clickableAncestor(sendNode) ?: sendNode
        if (clickTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            prefs.edit().putString(KEY_STAGE, "verifying").apply()
            verifyAttempts = 0
            scheduleVerification(service, prefs)
        }
    }

    private fun scheduleVerification(service: JarvisScreenAutomationService, prefs: android.content.SharedPreferences) {
        if (verifyRunnable != null) return
        verifyRunnable = Runnable {
            verifyRunnable = null
            verifySentMessage(service, prefs)
        }.also { handler.postDelayed(it, 900L) }
    }

    private fun verifySentMessage(service: JarvisScreenAutomationService, prefs: android.content.SharedPreferences) {
        if (!prefs.getBoolean(KEY_ACTIVE, false)) return
        if (isDeviceLocked(service)) {
            finish(service, false, "फोन lock हो गया; भेजे गए message की पुष्टि नहीं हो सकी।")
            return
        }
        val root = runCatching { service.rootInActiveWindow }.getOrNull()
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        if (root != null) collectNodes(root, nodes, 0)
        val message = prefs.getString(KEY_MESSAGE, "").orEmpty()
        val bubbleVisible = nodes.any { node ->
            val label = nodeLabel(node)
            label == message || label.contains(message.take(48), ignoreCase = true)
        }
        val composerCleared = nodes.any { node ->
            node.isEditable && node.text?.toString().orEmpty().isBlank()
        }

        if (bubbleVisible && composerCleared) {
            val sent = prefs.getInt(KEY_SENT, 0) + 1
            val nextIndex = prefs.getInt(KEY_INDEX, 0) + 1
            val total = prefs.getInt(KEY_TOTAL, 0)
            prefs.edit().putInt(KEY_SENT, sent).putInt(KEY_INDEX, nextIndex).apply()
            if (nextIndex >= total) {
                finish(service, true, "WhatsApp में $sent/$total message sent दिखा और verify हुआ।")
            } else {
                prefs.edit().putString(KEY_STAGE, "opening").apply()
                verifyAttempts = 0
                if (launchCurrent(service, prefs)) {
                    scheduleTimeout(service)
                } else {
                    finish(service, false, "अगला WhatsApp contact chat नहीं खुल पाया।")
                }
            }
            return
        }

        verifyAttempts++
        if (verifyAttempts >= 10) {
            finish(service, false, "Send दबाया गया, लेकिन WhatsApp chat में message sent होने की पुष्टि नहीं मिली।")
        } else {
            scheduleVerification(service, prefs)
        }
    }

    private fun scheduleTimeout(context: Context) {
        timeoutRunnable?.let { handler.removeCallbacks(it) }
        timeoutRunnable = Runnable {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (prefs.getBoolean(KEY_ACTIVE, false) && prefs.getString(KEY_STAGE, "") == "opening") {
                finish(context, false, "WhatsApp में prefilled message या Send button नहीं मिला।")
            }
        }.also { handler.postDelayed(it, 35_000L) }
    }

    private fun finish(context: Context, success: Boolean, detail: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_ACTIVE, false)) return
        val sent = prefs.getInt(KEY_SENT, 0)
        val total = prefs.getInt(KEY_TOTAL, 0)
        prefs.edit().putBoolean(KEY_ACTIVE, false).putString(KEY_STAGE, "complete").apply()
        cancelTimers()
        runCatching {
            context.startService(
                Intent(context, JarvisService::class.java)
                    .setAction(JarvisService.ACTION_EMERGENCY_WHATSAPP_RESULT)
                    .putExtra(JarvisService.EXTRA_EMERGENCY_SUCCESS, success)
                    .putExtra(JarvisService.EXTRA_EMERGENCY_SENT, sent)
                    .putExtra(JarvisService.EXTRA_EMERGENCY_TOTAL, total)
                    .putExtra(JarvisService.EXTRA_EMERGENCY_DETAIL, detail.take(240))
            )
        }
    }

    private fun cancelTimers() {
        timeoutRunnable?.let { handler.removeCallbacks(it) }
        verifyRunnable?.let { handler.removeCallbacks(it) }
        timeoutRunnable = null
        verifyRunnable = null
    }

    private fun collectNodes(node: AccessibilityNodeInfo, output: MutableList<AccessibilityNodeInfo>, depth: Int) {
        if (depth > 32 || !node.isVisibleToUser || output.size >= 300) return
        output.add(node)
        for (index in 0 until node.childCount) {
            val child = runCatching { node.getChild(index) }.getOrNull() ?: continue
            collectNodes(child, output, depth + 1)
        }
    }

    private fun nodeLabel(node: AccessibilityNodeInfo): String =
        node.text?.toString()?.trim().orEmpty()
            .ifBlank { node.contentDescription?.toString()?.trim().orEmpty() }

    private fun clickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < 8) {
            if (current.isClickable && current.isEnabled) return current
            current = current.parent
            depth++
        }
        return null
    }

    private fun isDeviceLocked(context: Context): Boolean =
        (context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isDeviceLocked == true
}
