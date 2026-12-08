package com.jarvis.nativeassistant

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.graphics.Rect
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale

/**
 * User-enabled accessibility bridge for voice-driven, semantic screen actions.
 * It only acts on the currently visible UI tree and never captures or stores screenshots.
 */
class JarvisScreenAutomationService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        activeService = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (activeService === this) activeService = null
        super.onDestroy()
    }

    private fun clickByLabel(rawLabel: String): String {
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
        if (value.isBlank()) return "क्या text लिखना है?"
        val root = runCatching { rootInActiveWindow }.getOrNull()
            ?: return "Active screen उपलब्ध नहीं है।"
        val focused = runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
            ?.takeIf { it.isEditable && it.isEnabled }
        val target = focused ?: findEditable(root, 0)
        if (target == null) return "पहले जिस text field में लिखना है, उसे tap करके focus करें।"
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        }
        return if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            "Focused text field में text भर दिया।"
        } else {
            "इस text field में Android ने text entry स्वीकार नहीं की।"
        }
    }

    private fun visibleElements(): String {
        val root = runCatching { rootInActiveWindow }.getOrNull()
            ?: return "Active screen उपलब्ध नहीं है।"
        val rows = mutableListOf<NodeLabel>()
        collect(root, rows, 0)
        val labels = rows.map { it.label.trim() }.filter { it.isNotBlank() }.distinct().take(12)
        return if (labels.isEmpty()) {
            "इस screen से कोई readable button या label नहीं मिला।"
        } else {
            "Screen पर दिख रहे labels: " + labels.joinToString("। ")
        }
    }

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

    private fun normalize(value: String): String = value.lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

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
