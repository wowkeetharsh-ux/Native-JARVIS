package com.jarvis.nativeassistant

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** Shared dark JARVIS UI primitives. Existing activity logic and saved settings stay untouched. */
object JarvisUi {
    private val background = Color.rgb(7, 13, 27)
    private val cardColor = Color.rgb(15, 27, 49)
    private val accent = Color.rgb(74, 199, 224)
    private val muted = Color.rgb(158, 177, 200)
    private val inputColor = Color.rgb(7, 13, 27)

    fun screenScaffold(context: Context, title: String, subtitle: String): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 18), dp(context, 16), dp(context, 18), dp(context, 24))
            setBackgroundColor(this@JarvisUi.background)
            addView(TextView(context).apply {
                text = title
                textSize = 22f
                setTextColor(Color.WHITE)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            addView(TextView(context).apply {
                text = subtitle
                textSize = 12f
                setTextColor(muted)
                setPadding(0, dp(context, 4), 0, dp(context, 12))
            })
        }
    }

    fun sectionHeader(context: Context, title: String): TextView = TextView(context).apply {
        text = title
        textSize = 11f
        setTextColor(accent)
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        minHeight = dp(context, 36)
        gravity = Gravity.CENTER_VERTICAL
    }

    fun card(context: Context): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 14))
        background = rounded(cardColor, dp(context, 16), Color.rgb(31, 75, 105), dp(context, 1))
    }

    fun primaryButton(context: Context, label: String, onClick: () -> Unit): Button =
        styledButton(context, label, true, onClick)

    fun secondaryButton(context: Context, label: String, onClick: () -> Unit): Button =
        styledButton(context, label, false, onClick)

    private fun styledButton(context: Context, label: String, primary: Boolean, onClick: () -> Unit) =
        Button(context).apply {
            tag = if (primary) "jarvis_primary" else "jarvis_secondary"
            text = label
            textSize = 12f
            setTextColor(Color.WHITE)
            isAllCaps = false
            minHeight = dp(context, 48)
            minimumHeight = dp(context, 48)
            setPadding(dp(context, 10), dp(context, 8), dp(context, 10), dp(context, 8))
            background = if (primary) rounded(Color.rgb(0, 126, 165), dp(context, 14), accent, dp(context, 1))
                else rounded(Color.rgb(19, 35, 58), dp(context, 14), Color.rgb(42, 91, 119), dp(context, 1))
            setOnClickListener { onClick() }
        }

    fun settingRow(context: Context, title: String, subtitle: String, onClick: () -> Unit): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12))
            background = rounded(cardColor, dp(context, 14), Color.rgb(31, 75, 105), dp(context, 1))
            isClickable = true
            isFocusable = true
            contentDescription = "$title. $subtitle"
            setOnClickListener { onClick() }
            addView(TextView(context).apply {
                text = title
                textSize = 14f
                setTextColor(Color.WHITE)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            addView(TextView(context).apply {
                text = subtitle
                textSize = 11f
                setTextColor(muted)
                setPadding(0, dp(context, 3), 0, 0)
            })
        }

    fun toggleRow(context: Context, title: String, checked: Boolean, onChange: (Boolean) -> Unit): CheckBox =
        CheckBox(context).apply {
            text = title
            textSize = 13f
            setTextColor(Color.WHITE)
            isChecked = checked
            minHeight = dp(context, 48)
            setOnCheckedChangeListener { _, value -> onChange(value) }
        }

    fun statusBadge(context: Context, label: String): TextView = TextView(context).apply {
        text = label
        textSize = 11f
        setTextColor(accent)
        gravity = Gravity.CENTER
        setPadding(dp(context, 12), dp(context, 9), dp(context, 12), dp(context, 9))
        background = rounded(Color.rgb(11, 27, 41), dp(context, 12), Color.rgb(42, 113, 138), dp(context, 1))
        minHeight = dp(context, 40)
    }

    fun segmentedTabs(
        context: Context,
        labels: List<String>,
        selectedIndex: Int,
        onSelected: (Int) -> Unit
    ): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        labels.forEachIndexed { index, label ->
            addView(if (index == selectedIndex) primaryButton(context, label) { onSelected(index) }
                else secondaryButton(context, label) { onSelected(index) },
                LinearLayout.LayoutParams(0, dp(context, 48), 1f).apply {
                    if (index > 0) marginStart = dp(context, 3)
                    if (index < labels.lastIndex) marginEnd = dp(context, 3)
                })
        }
    }

    /** Restyles legacy platform Buttons so older screens share the same touch targets and palette. */
    fun styleTree(root: View) {
        when (root) {
            is Button -> {
                root.textSize = 12f
                root.setTextColor(Color.WHITE)
                root.isAllCaps = false
                root.minHeight = dp(root.context, 48)
                root.minimumHeight = dp(root.context, 48)
                root.setPadding(dp(root.context, 10), dp(root.context, 8), dp(root.context, 10), dp(root.context, 8))
                val destructive = root.text?.toString()?.contains("DELETE", true) == true ||
                    root.text?.toString()?.contains("REMOVE", true) == true
                if (root.tag != "jarvis_primary" && root.tag != "jarvis_secondary") {
                    root.background = if (destructive) rounded(Color.rgb(75, 28, 37), dp(root.context, 13), Color.rgb(190, 75, 85), dp(root.context, 1))
                        else rounded(Color.rgb(19, 35, 58), dp(root.context, 13), Color.rgb(42, 91, 119), dp(root.context, 1))
                }
            }
            is EditText -> {
                root.textSize = maxOf(root.textSize, 12f)
                root.setTextColor(Color.WHITE)
                root.setHintTextColor(muted)
                root.minHeight = dp(root.context, 48)
                root.background = rounded(inputColor, dp(root.context, 10), Color.rgb(43, 80, 108), dp(root.context, 1))
                root.setPadding(dp(root.context, 11), dp(root.context, 9), dp(root.context, 11), dp(root.context, 9))
            }
        }
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) styleTree(root.getChildAt(index))
        }
    }

    private fun rounded(fill: Int, radius: Int, stroke: Int, width: Int) =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radius.toFloat()
            setStroke(width, stroke)
        }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()
}
