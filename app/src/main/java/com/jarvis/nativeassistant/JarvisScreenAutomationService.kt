package com.jarvis.nativeassistant

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.app.KeyguardManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.Executor

/**
 * User-enabled accessibility bridge for voice-driven, semantic screen actions.
 * It reads the active UI tree and may process a temporary redacted in-memory screenshot; screenshots are never saved to disk.
 */
class JarvisScreenAutomationService : AccessibilityService() {
    private var overlayManager: WindowManager? = null
    private var overlayButton: TextView? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var lastTapAt = 0L
    private var downRawX = 0f
    private var downRawY = 0f
    private var downWindowX = 0
    private var downWindowY = 0
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeService = this
        showFloatingButton()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun showFloatingButton() {
        if (overlayButton != null) return
        val manager = getSystemService(WINDOW_SERVICE) as WindowManager
        val button = TextView(this).apply {
            text = "J"
            textSize = 21f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            contentDescription = "JARVIS screen reader; double tap to read"
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(13, 93, 148))
                setStroke(dp(2), Color.rgb(93, 218, 255))
            }
            elevation = dp(8).toFloat()
        }
        val params = WindowManager.LayoutParams(
            dp(54), dp(54),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12)
            y = dp(240)
        }
        button.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    downWindowX = params.x
                    downWindowY = params.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (kotlin.math.abs(dx) > dp(5) || kotlin.math.abs(dy) > dp(5)) {
                        params.x = (downWindowX + dx).coerceAtLeast(0)
                        params.y = (downWindowY + dy).coerceAtLeast(0)
                        runCatching { manager.updateViewLayout(view, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val moved = kotlin.math.abs(event.rawX - downRawX) > dp(8).toFloat() ||
                        kotlin.math.abs(event.rawY - downRawY) > dp(8).toFloat()
                    if (!moved) {
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastTapAt in 1L..420L) {
                            lastTapAt = 0L
                            view.animate().scaleX(1.38f).scaleY(1.38f).alpha(0.72f)
                                .setDuration(120).withEndAction {
                                    view.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(140).start()
                                    requestScreenText()
                                }.start()
                        } else {
                            lastTapAt = now
                        }
                    }
                    true
                }
                else -> true
            }
        }
        runCatching { manager.addView(button, params) }.onSuccess {
            overlayManager = manager
            overlayButton = button
            overlayParams = params
        }
    }

    private fun requestScreenText(): Boolean {
        if (!JarvisSubscriptionManager.isPremium(this)) return false
        if (isDeviceLocked()) {
            deliverScreenAnalysis("SCREEN_READ_ERROR: पहले phone unlock करें, फिर screen पढ़ें।")
            return true
        }
        val root = activeWindowRoot() ?: run {
            deliverScreenAnalysis("SCREEN_READ_ERROR: Active app का accessibility window नहीं मिला। Target app सामने रखें और JARVIS Screen Control ON करें।")
            return true
        }
        val parts = mutableListOf<String>()
        collectScreenText(root, parts, linkedSetOf(), 0)
        val screenText = parts.joinToString("\n").take(8500)
        if (screenText.length >= 60) {
            val sent = runCatching {
                startService(Intent(this, JarvisService::class.java)
                    .setAction(JarvisService.ACTION_SCREEN_CONTEXT)
                    .putExtra(JarvisService.EXTRA_SCREEN_TEXT, screenText))
            }.isSuccess
            if (!sent) deliverScreenAnalysis("SCREEN_READ_ERROR: JARVIS service को screen text नहीं भेजा जा सका।")
            return sent
        }
        return captureScreenForAnalysis(root)
    }

    private fun activeWindowRoot(): AccessibilityNodeInfo? {
        runCatching { rootInActiveWindow }.getOrNull()?.let { return it }
        runCatching { windows.firstOrNull { it.isActive }?.root }.getOrNull()?.let { return it }
        return runCatching { windows.firstOrNull { it.isFocused }?.root }.getOrNull()
    }

    private fun collectSensitiveBounds(node: AccessibilityNodeInfo, output: MutableList<Rect>, depth: Int) {
        if (depth > 32 || !node.isVisibleToUser) return
        if (node.isPassword || node.isEditable) {
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            if (!bounds.isEmpty) output.add(bounds)
        }
        for (index in 0 until node.childCount) {
            val child = runCatching { node.getChild(index) }.getOrNull() ?: continue
            collectSensitiveBounds(child, output, depth + 1)
        }
    }

    private fun captureScreenForAnalysis(root: AccessibilityNodeInfo): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            deliverScreenAnalysis("SCREEN_READ_ERROR: इस Android version में visual screenshot fallback उपलब्ध नहीं है।")
            return true
        }
        val redactions = mutableListOf<Rect>()
        collectSensitiveBounds(root, redactions, 0)
        val executor = Executor { command -> mainHandler.post { command.run() } }
        val callback = object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                val buffer = screenshot.hardwareBuffer
                val bitmap = try {
                    Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                        ?.copy(Bitmap.Config.ARGB_8888, true)
                        ?: throw IllegalStateException("Screenshot bitmap unavailable")
                } catch (error: Exception) {
                    deliverScreenAnalysis("SCREEN_READ_ERROR: Screenshot convert नहीं हुई: " + error.message)
                    return
                } finally {
                    buffer.close()
                }
                try {
                    val canvas = Canvas(bitmap)
                    val redactionPaint = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL }
                    redactions.forEach { sourceBounds ->
                        val bounds = Rect(sourceBounds)
                        if (bounds.intersect(0, 0, bitmap.width, bitmap.height)) {
                            canvas.drawRect(bounds, redactionPaint)
                        }
                    }
                    val scale = minOf(1f, 1400f / maxOf(bitmap.width, bitmap.height).toFloat())
                    val scaled = if (scale < 1f) Bitmap.createScaledBitmap(
                        bitmap,
                        (bitmap.width * scale).toInt().coerceAtLeast(1),
                        (bitmap.height * scale).toInt().coerceAtLeast(1),
                        true
                    ) else bitmap
                    val output = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, 78, output)
                    if (scaled !== bitmap) scaled.recycle()
                    val jpeg = output.toByteArray()
                    if (jpeg.isEmpty() || jpeg.size > 3_500_000) {
                        deliverScreenAnalysis("SCREEN_READ_ERROR: Screenshot image आकार सीमा से बाहर है।")
                    } else {
                        analyzeScreenImage(jpeg)
                    }
                } catch (error: Exception) {
                    deliverScreenAnalysis("SCREEN_READ_ERROR: Screenshot processing failed: " + error.message)
                } finally {
                    bitmap.recycle()
                }
            }

            override fun onFailure(errorCode: Int) {
                deliverScreenAnalysis("SCREEN_READ_ERROR: Android screenshot capture नहीं कर पाया (code " +
                    errorCode + ")। App ने capture block किया हो सकता है या screen protected हो सकती है।")
            }
        }
        return try {
            if (Build.VERSION.SDK_INT >= 34) {
                takeScreenshotOfWindow(root.windowId, executor, callback)
            } else {
                takeScreenshot(Display.DEFAULT_DISPLAY, executor, callback)
            }
            true
        } catch (error: Exception) {
            deliverScreenAnalysis("SCREEN_READ_ERROR: Screenshot fallback शुरू नहीं हुआ: " + error.message)
            true
        }
    }

    private fun analyzeScreenImage(jpeg: ByteArray) {
        Thread {
            try {
                val result = AssistantBackendClient.analyzeScreen(
                    JarvisAiSettings.endpoint(this), JarvisAiSettings.token(this), jpeg
                )
                deliverScreenAnalysis(result)
            } catch (error: Exception) {
                deliverScreenAnalysis("SCREEN_READ_ERROR: AI visual analysis failed: " + error.message)
            }
        }.start()
    }

    private fun deliverScreenAnalysis(description: String) {
        runCatching {
            startService(Intent(this, JarvisService::class.java)
                .setAction(JarvisService.ACTION_SCREEN_IMAGE_RESULT)
                .putExtra(JarvisService.EXTRA_SCREEN_ANALYSIS, description.take(7000)))
        }.onFailure {
            android.util.Log.e("JarvisScreenReader", "Could not return screen result", it)
        }
    }

    private fun collectScreenText(
        node: AccessibilityNodeInfo,
        output: MutableList<String>,
        seen: MutableSet<String>,
        depth: Int
    ) {
        if (depth > 32 || output.size >= 80 || !node.isVisibleToUser) return
        if (!node.isPassword && !node.isEditable) {
            val value = node.text?.toString()?.trim().orEmpty()
                .ifBlank { node.contentDescription?.toString()?.trim().orEmpty() }
            if (value.isNotBlank() && value.length <= 800 && seen.add(value)) {
                output.add(value)
            }
        }
        for (index in 0 until node.childCount) {
            val child = runCatching { node.getChild(index) }.getOrNull() ?: continue
            collectScreenText(child, output, seen, depth + 1)
            if (output.size >= 80) break
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!JarvisSubscriptionManager.isPremium(this)) return
        if (event != null) {
            EmergencyWhatsAppFlow.onAccessibilityEvent(this, event)
            JarvisWhatsAppSendFlow.onAccessibilityEvent(this, event)
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        overlayButton?.let { button -> runCatching { overlayManager?.removeView(button) } }
        overlayButton = null
        overlayParams = null
        overlayManager = null
        if (activeService === this) activeService = null
        super.onDestroy()
    }

    private fun clickByLabel(rawLabel: String): String {
        if (isDeviceLocked()) return "Screen पर click करने से पहले device unlock करें।"
        val expected = normalize(rawLabel)
        if (expected.isBlank()) return "किस बटन या विकल्प पर क्लिक करना है, उसका नाम बोलें।"
        val root = runCatching { rootInActiveWindow }.getOrNull()
            ?: return "अभी active screen का control tree उपलब्ध नहीं है। पहले target app को सामने रखें।"
        val rows = mutableListOf<NodeLabel>()
        collect(root, rows, 0)
        val exact = rows.filter { normalize(it.label) == expected }
        val candidates = if (exact.isNotEmpty()) exact else rows.filter {
            normalize(it.label).contains(expected)
        }
        val unique = candidates.distinctBy {
            val bounds = Rect()
            it.node.getBoundsInScreen(bounds)
            bounds.toShortString() + ":" + it.label
        }
        if (unique.isEmpty()) {
            return "Screen पर '" + rawLabel + "' नाम का कोई visible option नहीं मिला। पहले visible options पढ़ने को कहें।"
        }
        if (unique.size > 1) {
            val names = unique.take(4).joinToString(", ") { it.label }
            return "इस नाम के कई विकल्प मिले: " + names + "। थोड़ा पूरा नाम बोलें।"
        }
        val clickable = clickableAncestor(unique.first().node)
        val clicked = clickable?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        return if (clicked) {
            "'" + unique.first().label + "' पर क्लिक कर दिया।"
        } else {
            "'" + unique.first().label + "' दिख रहा है, लेकिन Android ने उस control पर click स्वीकार नहीं किया।"
        }
    }

    private fun scroll(forward: Boolean): String {
        val root = runCatching { rootInActiveWindow }.getOrNull()
            ?: return "Active screen उपलब्ध नहीं है।"
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        collectScrollable(root, nodes, 0)
        val success = nodes.any { it.performAction(action) } || root.performAction(action)
        return if (success) {
            if (forward) "नीचे scroll कर दिया।" else "ऊपर scroll कर दिया।"
        } else {
            "इस screen पर scroll करने योग्य area नहीं मिला।"
        }
    }

    private fun typeIntoFocusedField(value: String): String {
        if (isDeviceLocked()) return "Screen पर text डालने से पहले device unlock करें।"
        if (value.isBlank()) return "क्या text लिखना है?"
        val root = runCatching { rootInActiveWindow }.getOrNull()
            ?: return "Active screen उपलब्ध नहीं है।"
        val focused = runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
            ?.takeIf { it.isEditable && it.isEnabled }
        val target = focused ?: findEditable(root, 0)
        if (target == null) return "पहले जिस text field में लिखना है, उसे tap करके focus करें।"
        val nodeLabel = (target.text?.toString().orEmpty() + " " + target.contentDescription?.toString().orEmpty()).lowercase(Locale.ROOT)
        if (target.isPassword || Regex("""\b(otp|one time password|password|passcode|pin|cvv|security code)\b|ओटीपी|पासवर्ड|पिन|सीवीवी""")
                .containsMatchIn(nodeLabel)
        ) return "OTP, password, PIN और CVV वाले fields में JARVIS text नहीं डालेगा।"
        val existing = target.text?.toString().orEmpty()
        val start = target.textSelectionStart.takeIf { it >= 0 } ?: existing.length
        val end = target.textSelectionEnd.takeIf { it >= 0 } ?: start
        val safeStart = start.coerceIn(0, existing.length)
        val safeEnd = end.coerceIn(safeStart, existing.length)
        val updated = existing.substring(0, safeStart) + value + existing.substring(safeEnd)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, updated)
        }
        if (!target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            return "इस text field में Android ने text entry स्वीकार नहीं की।"
        }
        val newCursor = safeStart + value.length
        val selection = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, newCursor)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, newCursor)
        }
        target.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selection)
        return "Focused text field में cursor पर text जोड़ दिया।"
    }

    private fun visibleElements(): String {
        val root = runCatching { rootInActiveWindow }.getOrNull()
            ?: return "Active screen उपलब्ध नहीं है।"
        val rows = mutableListOf<NodeLabel>()
        collect(root, rows, 0)
        val labels = rows.map { it.label.trim() }.filter { it.isNotBlank() }.distinct().take(40)
        return if (labels.isEmpty()) {
            "इस screen से कोई readable button या label नहीं मिला।"
        } else {
            "Screen पर दिख रहे labels: " + labels.joinToString("। ")
        }
    }

    private fun isDeviceLocked(): Boolean =
        (getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isDeviceLocked == true

    private fun globalBack(): String {
        return if (performGlobalAction(GLOBAL_ACTION_BACK)) "एक step वापस चला गया।"
        else "Android ने Back action स्वीकार नहीं किया।"
    }

    private fun globalHome(): String {
        return if (performGlobalAction(GLOBAL_ACTION_HOME)) "Home screen खोल दी।"
        else "Android ने Home action स्वीकार नहीं किया।"
    }

    private data class NodeLabel(val node: AccessibilityNodeInfo, val label: String)

    private fun collect(node: AccessibilityNodeInfo, output: MutableList<NodeLabel>, depth: Int) {
        if (depth > 28 || !node.isVisibleToUser) return
        val text = node.text?.toString()?.trim().orEmpty()
        val description = node.contentDescription?.toString()?.trim().orEmpty()
        val label = if (text.isNotBlank()) text else description
        if (label.isNotBlank()) output.add(NodeLabel(node, label))
        for (index in 0 until node.childCount) {
            val child = runCatching { node.getChild(index) }.getOrNull() ?: continue
            collect(child, output, depth + 1)
        }
    }

    private fun collectScrollable(
        node: AccessibilityNodeInfo,
        output: MutableList<AccessibilityNodeInfo>,
        depth: Int
    ) {
        if (depth > 28 || !node.isVisibleToUser) return
        if (node.isScrollable) output.add(node)
        for (index in 0 until node.childCount) {
            val child = runCatching { node.getChild(index) }.getOrNull() ?: continue
            collectScrollable(child, output, depth + 1)
        }
    }

    private fun findEditable(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
        if (depth > 28 || !node.isVisibleToUser) return null
        if (node.isEditable && node.isEnabled) return node
        for (index in 0 until node.childCount) {
            val child = runCatching { node.getChild(index) }.getOrNull() ?: continue
            findEditable(child, depth + 1)?.let { return it }
        }
        return null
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

    private fun normalize(value: String): String = JarvisTextTokenizer.normalize(value)

    companion object {
        @Volatile private var activeService: JarvisScreenAutomationService? = null

        fun isAccessibilityEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
            val expected = ComponentName(context, JarvisScreenAutomationService::class.java)
            return enabled.split(':').mapNotNull { ComponentName.unflattenFromString(it) }.any {
                it.packageName == expected.packageName && it.className == expected.className
            }
        }

        fun launchWhatsApp(intent: Intent): Boolean {
            val service = activeService ?: return false
            return runCatching {
                service.startActivity(intent)
                true
            }.getOrDefault(false)
        }

        fun click(context: Context, label: String): String {
            if (!isAccessibilityEnabled(context)) return "पहले Android Settings में JARVIS Screen Control Accessibility service ON करें।"
            return activeService?.clickByLabel(label)
                ?: "Screen Control service अभी connect हो रही है। JARVIS को एक बार दोबारा खोलें।"
        }

        fun scroll(context: Context, forward: Boolean): String {
            if (!isAccessibilityEnabled(context)) return "पहले Android Settings में JARVIS Screen Control Accessibility service ON करें।"
            return activeService?.scroll(forward)
                ?: "Screen Control service अभी connect नहीं हुई।"
        }

        fun typeText(context: Context, value: String): String {
            if (!isAccessibilityEnabled(context)) return "पहले Android Settings में JARVIS Screen Control Accessibility service ON करें।"
            return activeService?.typeIntoFocusedField(value)
                ?: "Screen Control service अभी connect नहीं हुई।"
        }

        fun readVisibleElements(context: Context): String {
            if (!isAccessibilityEnabled(context)) return "पहले Android Settings में JARVIS Screen Control Accessibility service ON करें।"
            return activeService?.visibleElements()
                ?: "Screen Control service अभी connect नहीं हुई।"
        }

        fun requestScreenRead(context: Context): Boolean {
            if (!isAccessibilityEnabled(context)) return false
            return activeService?.requestScreenText() == true
        }

        fun goBack(context: Context): String {
            if (!isAccessibilityEnabled(context)) return "पहले Android Settings में JARVIS Screen Control Accessibility service ON करें।"
            return activeService?.globalBack()
                ?: "Screen Control service अभी connect नहीं हुई।"
        }

        fun goHome(context: Context): String {
            if (!isAccessibilityEnabled(context)) return "पहले Android Settings में JARVIS Screen Control Accessibility service ON करें।"
            return activeService?.globalHome()
                ?: "Screen Control service अभी connect नहीं हुई।"
        }
    }
}
