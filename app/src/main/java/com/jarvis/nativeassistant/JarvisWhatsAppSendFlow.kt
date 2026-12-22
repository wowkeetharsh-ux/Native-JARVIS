package com.jarvis.nativeassistant

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.telephony.PhoneNumberUtils
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Opt-in, voice-command initiated WhatsApp sending.
 * Requires the user to enable the feature, enable JARVIS Screen Control in Android
 * Accessibility settings, and keep the phone unlocked. It only sends after an explicit
 * send command with a directly spoken phone number and message.
 */
internal object JarvisWhatsAppSendFlow {
    private const val PREFS = "jarvis_whatsapp_direct_send"
    private const val KEY_ACTIVE = "active"
    private const val KEY_RECIPIENT = "recipient"
    private const val KEY_MESSAGE = "message"
    private const val KEY_PACKAGE = "package"
    private const val KEY_STAGE = "stage"
    private const val KEY_ATTEMPTS = "attempts"
    private const val WHATSAPP = "com.whatsapp"
    private const val WHATSAPP_BUSINESS = "com.whatsapp.w4b"
    private const val MAX_MESSAGE_LENGTH = 1000
    private val handler = Handler(Looper.getMainLooper())
    private var timeoutRunnable: Runnable? = null
    private var verifyRunnable: Runnable? = null

    fun start(context: Context, rawPhone: String, rawMessage: String): String? {
        val profile = context.getSharedPreferences(JarvisService.PROFILE_PREFS, Context.MODE_PRIVATE)
        if (!profile.getBoolean(JarvisService.PREF_DIRECT_WHATSAPP_ENABLED, false)) {
            return "WhatsApp direct-send बंद है। Assistant settings में इसे पहले ON करें।"
        }
        if (!JarvisScreenAutomationService.isAccessibilityEnabled(context)) {
            return "WhatsApp direct-send के लिए Android Settings में JARVIS Screen Control ON करें।"
        }
        if (isDeviceLocked(context)) return "फोन unlock करें, फिर WhatsApp message दोबारा बोलें।"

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
        if (Regex("""\b(otp|one time password|password|passcode|pin|cvv|security code)\b|ओटीपी|पासवर्ड|पिन|सीवीवी""", RegexOption.IGNORE_CASE)
                .containsMatchIn(message)
        ) {
            return "OTP, password, PIN या CVV जैसे secret WhatsApp पर auto-send नहीं करूँगा।"
        }

        val chosenPackage = chooseInstalledPackage(context)
            ?: return "इस phone में WhatsApp या WhatsApp Business install नहीं है।"
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_ACTIVE, false)) {
            return "पहला WhatsApp message अभी process हो रहा है। उसके बाद दूसरा message बोलें।"
        }
        prefs.edit()
            .putBoolean(KEY_ACTIVE, true)
            .putString(KEY_RECIPIENT, recipient)
            .putString(KEY_MESSAGE, message)
            .putString(KEY_PACKAGE, chosenPackage)
            .putString(KEY_STAGE, "opening")
            .putInt(KEY_ATTEMPTS, 0)
            .apply()

        if (!launchChat(context, prefs)) {
            prefs.edit().putBoolean(KEY_ACTIVE, false).apply()
            return "WhatsApp chat नहीं खुल सकी। WhatsApp install और screen unlock जाँचें।"
        }
        scheduleTimeout(context)
        return null
    }

    fun onAccessibilityEvent(service: JarvisScreenAutomationService, event: AccessibilityEvent) {
        val packageName = event.packageName?.toString().orEmpty()
        if (packageName != WHATSAPP && packageName != WHATSAPP_BUSINESS) return
        val prefs = service.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_ACTIVE, false) || packageName != prefs.getString(KEY_PACKAGE, "")) return
        if (isDeviceLocked(service)) {
            finish(service, false, "फोन lock हो गया; WhatsApp message नहीं भेजा।")
            return
        }
        when (prefs.getString(KEY_STAGE, "opening")) {
            "opening" -> tryPressSend(service, prefs)
            "verifying" -> scheduleVerification(service, prefs)
        }
    }

    private fun chooseInstalledPackage(context: Context): String? {
        val installed = listOf(WHATSAPP, WHATSAPP_BUSINESS).filter { packageName ->
            runCatching { context.packageManager.getApplicationInfo(packageName, 0) }.isSuccess
        }
        if (installed.isEmpty()) return null
        val lastUsed = context.getSharedPreferences("jarvis_emergency_whatsapp", Context.MODE_PRIVATE)
            .getString("last_used_package", "").orEmpty()
        return lastUsed.takeIf { it in installed } ?: installed.first()
    }

    private fun launchChat(context: Context, prefs: android.content.SharedPreferences): Boolean {
        val recipient = prefs.getString(KEY_RECIPIENT, "").orEmpty().filter(Char::isDigit)
        val message = prefs.getString(KEY_MESSAGE, "").orEmpty()
        val packageName = prefs.getString(KEY_PACKAGE, "").orEmpty()
        if (recipient.isBlank() || message.isBlank() || packageName !in setOf(WHATSAPP, WHATSAPP_BUSINESS)) return false
        val uri = Uri.parse("https://wa.me/$recipient?text=" + Uri.encode(message))
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage(packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return JarvisScreenAutomationService.launchWhatsApp(intent)
    }

    private fun tryPressSend(service: JarvisScreenAutomationService, prefs: android.content.SharedPreferences) {
        if (!prefs.getBoolean(KEY_ACTIVE, false) || prefs.getString(KEY_STAGE, "") != "opening") return
        val root = runCatching { service.rootInActiveWindow }.getOrNull() ?: return
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        collectNodes(root, nodes, 0)
        val message = prefs.getString(KEY_MESSAGE, "").orEmpty()
        val draftVisible = nodes.any { node ->
            node.isEditable && node.isVisibleToUser &&
                node.text?.toString().orEmpty().contains(message.take(24), ignoreCase = true)
        } || nodes.any { node ->
            node.isVisibleToUser && node.text?.toString().orEmpty().contains(message.take(24), ignoreCase = true)
        }
        if (!draftVisible) return

        val sendNodes = nodes.filter { node ->
            if (!node.isVisibleToUser || !node.isEnabled || !node.isClickable) return@filter false
            val label = (node.text?.toString().orEmpty() + " " +
                node.contentDescription?.toString().orEmpty() + " " +
                node.viewIdResourceName.orEmpty()).lowercase()
            label.contains("send") || label.contains("भेज") || label.contains("senden") || label.contains("envoyer")
        }
        if (sendNodes.size != 1) return
        val target = clickableAncestor(sendNodes.single()) ?: sendNodes.single()
        if (target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            prefs.edit().putString(KEY_STAGE, "verifying").putInt(KEY_ATTEMPTS, 0).apply()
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
            finish(service, false, "फोन lock हो गया; message delivery verify नहीं हो सकी।")
            return
        }
        val root = runCatching { service.rootInActiveWindow }.getOrNull()
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        if (root != null) collectNodes(root, nodes, 0)
        val message = prefs.getString(KEY_MESSAGE, "").orEmpty()
        val bubbleVisible = nodes.any { node ->
            node.isVisibleToUser && node.text?.toString().orEmpty().contains(message.take(40), ignoreCase = true)
        }
        val composerCleared = nodes.any { node -> node.isEditable && node.text?.toString().orEmpty().isBlank() }
        if (bubbleVisible && composerCleared) {
            finish(service, true, "WhatsApp chat में message sent दिखा और verify हुआ।")
            return
        }
        val attempts = prefs.getInt(KEY_ATTEMPTS, 0) + 1
        prefs.edit().putInt(KEY_ATTEMPTS, attempts).apply()
        if (attempts >= 10) finish(service, false, "WhatsApp ने message भेजने की पुष्टि नहीं दी। Chat जाँचें।")
        else scheduleVerification(service, prefs)
    }

    private fun scheduleTimeout(context: Context) {
        timeoutRunnable?.let { handler.removeCallbacks(it) }
        timeoutRunnable = Runnable {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (prefs.getBoolean(KEY_ACTIVE, false) && prefs.getString(KEY_STAGE, "") == "opening") {
                finish(context, false, "WhatsApp में सही draft या Send button नहीं मिला।")
            }
        }.also { handler.postDelayed(it, 35_000L) }
    }

    private fun finish(context: Context, success: Boolean, detail: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_ACTIVE, false)) return
        prefs.edit().putBoolean(KEY_ACTIVE, false).putString(KEY_STAGE, "complete").apply()
        cancelTimers()
        runCatching {
            context.startService(
                Intent(context, JarvisService::class.java)
                    .setAction(JarvisService.ACTION_WHATSAPP_SEND_RESULT)
                    .putExtra(JarvisService.EXTRA_WHATSAPP_SEND_SUCCESS, success)
                    .putExtra(JarvisService.EXTRA_WHATSAPP_SEND_DETAIL, detail.take(240))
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
