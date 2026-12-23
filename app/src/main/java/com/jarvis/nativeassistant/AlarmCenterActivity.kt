package com.jarvis.nativeassistant

import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.database.Cursor
import android.provider.OpenableColumns
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Switch
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class AlarmCenterActivity : Activity() {
    private var spokenHour = 5
    private var spokenMinute = 0
    private var audioHour = 5
    private var audioMinute = 0
    private var systemHour = 7
    private var systemMinute = 0
    private var stagedAudioPath = ""
    private var stagedAudioName = ""
    private lateinit var spokenTimeButton: TextView
    private lateinit var audioTimeButton: TextView
    private lateinit var systemTimeButton: TextView
    private lateinit var audioNameLabel: TextView
    private lateinit var savedList: LinearLayout
    private lateinit var alarmFormContainer: LinearLayout
    private lateinit var alarmChoices: LinearLayout
    private var selectedAlarmMode = -1
    private var currentScreen = "home"
    private var exactPermissionSwitch: Switch? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!JarvisSubscriptionManager.isPremium(this)) { startActivity(Intent(this, JarvisSubscriptionActivity::class.java)); finish(); return }
        window.statusBarColor = Color.rgb(2, 7, 17)
        window.navigationBarColor = Color.rgb(2, 7, 17)
        window.decorView.systemUiVisibility = 0
        showHomeScreen()
    }

    private fun makeScreen(): Pair<ScrollView, LinearLayout> {
        val body = column().apply {
            setBackgroundColor(Color.rgb(2, 7, 17))
            setPadding(dp(18), dp(10), dp(18), dp(10))
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            setBackgroundColor(Color.rgb(2, 7, 17))
            addView(body)
        }
        return scroll to body
    }

    private fun brandHeader(showBack: Boolean, backAction: () -> Unit): View {
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val back = TextView(this).apply {
            text = "←"
            textSize = 26f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(93, 224, 255))
            background = rounded(Color.rgb(5, 26, 46), 15, Color.rgb(17, 150, 201))
            setOnClickListener { backAction() }
            visibility = if (showBack) View.VISIBLE else View.INVISIBLE
        }
        top.addView(back, LinearLayout.LayoutParams(dp(48), dp(46)))
        val left = View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.rgb(30, 190, 248), Color.TRANSPARENT))
        }
        top.addView(left, LinearLayout.LayoutParams(0, dp(2), 1f).apply {
            marginStart = dp(7); marginEnd = dp(5)
        })
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val logo = TextView(this).apply {
            text = "⬡"
            textSize = 38f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(79, 229, 255))
        }
        brand.addView(logo, LinearLayout.LayoutParams(dp(40), dp(44)))
        val words = column()
        words.addView(text("J.A.R.V.I.S", 22f, Color.WHITE, true))
        words.addView(text("PERSONAL AI ASSISTANT", 8f, Color.rgb(166, 229, 248), true))
        brand.addView(words, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(3) })
        top.addView(brand)
        val right = View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.RIGHT_LEFT,
                intArrayOf(Color.rgb(30, 190, 248), Color.TRANSPARENT))
        }
        top.addView(right, LinearLayout.LayoutParams(0, dp(2), 1f).apply {
            marginStart = dp(5); marginEnd = dp(4)
        })
        top.addView(View(this), LinearLayout.LayoutParams(dp(4), dp(46)))
        return top
    }

    private fun showHomeScreen() {
        currentScreen = "home"
        selectedAlarmMode = -1
        val (scroll, root) = makeScreen()
        root.addView(brandHeader(false) { finish() })
        root.addView(AlarmBellIconView(this), LinearLayout.LayoutParams(-1, dp(142)).apply { topMargin = dp(4) })
        root.addView(text("Alarm Center", 30f, Color.WHITE, true).apply { gravity = Gravity.CENTER })
        root.addView(text("Alarm सेट करने के 3 तरीके", 16f, Color.rgb(235, 247, 255), true).apply {
            gravity = Gravity.CENTER
        }, margins(top = 2, bottom = 12))

        root.addView(alarmOption("1", "◷", "System Alarm",
            "फोन की Clock App से सामान्य Alarm सेट करें।") { showModeScreen(0) }, margins(bottom = 9))
        root.addView(alarmOption("2", "♩", "Voice Alarm",
            "अपना Message लिखें, J.A.R.V.I.S आवाज़ में बोलेगा।") { showModeScreen(1) }, margins(bottom = 9))
        root.addView(alarmOption("3", "♫", "Audio Alarm",
            "अपनी Audio File (MP3/WAV/M4A) लगाकर Alarm सेट करें।") { showModeScreen(2) }, margins(bottom = 12))

        val bottomActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        bottomActions.addView(secondaryAlarmAction("☷", "Saved Alarms", "बनाए गए अलार्म देखें") {
            showSavedScreen()
        }, LinearLayout.LayoutParams(0, dp(76), 1f).apply { marginEnd = dp(5) })
        bottomActions.addView(secondaryAlarmAction("▤", "Clear All Alarms", "सभी अलार्म हटाएँ") {
            confirmClearAll()
        }, LinearLayout.LayoutParams(0, dp(76), 1f).apply { marginStart = dp(5) })
        root.addView(bottomActions)

        val permissionPanel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(13), dp(10), dp(13), dp(10))
            background = rounded(Color.rgb(5, 31, 49), 17, Color.rgb(25, 163, 213))
        }
        permissionPanel.addView(text("◇", 32f, Color.rgb(121, 225, 255), true),
            LinearLayout.LayoutParams(dp(54), dp(54)))
        val permissionWords = column()
        permissionWords.addView(text("Alarm Permission", 15f, Color.WHITE, true))
        permissionWords.addView(text("सही समय पर Alarm बजाने की अनुमति दें", 11f, Color.rgb(187, 210, 230), false),
            margins(top = 3))
        permissionPanel.addView(permissionWords, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(7) })
        exactPermissionSwitch = Switch(this).apply {
            isChecked = JarvisAlarmScheduler.canScheduleExact(this@AlarmCenterActivity)
            thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            trackTintList = android.content.res.ColorStateList.valueOf(Color.rgb(0, 160, 222))
            setOnClickListener {
                if (!JarvisAlarmScheduler.canScheduleExact(this@AlarmCenterActivity)) requestExactAlarmAccess()
                else Toast.makeText(this@AlarmCenterActivity, "Exact Alarm permission चालू है।", Toast.LENGTH_SHORT).show()
            }
        }
        permissionPanel.addView(exactPermissionSwitch)
        permissionPanel.setOnClickListener {
            if (!JarvisAlarmScheduler.canScheduleExact(this)) requestExactAlarmAccess()
            else Toast.makeText(this, "Exact Alarm permission चालू है।", Toast.LENGTH_SHORT).show()
        }
        root.addView(permissionPanel, margins(top = 11))
        root.addView(text("समय पर अलार्म चलाने के लिए Android की “Alarms & reminders” अनुमति Allow करें। Xiaomi में J.A.R.V.I.S को background में चलने दें।",
            10f, MUTED, false), margins(top = 6, bottom = 2))
        root.addView(AlarmFooterRingView(this), LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(1) })
        setContentView(scroll)
        JarvisUi.styleTree(root)
    }

    private fun showModeScreen(mode: Int) {
        currentScreen = "form"
        selectedAlarmMode = mode
        val (scroll, root) = makeScreen()
        root.addView(brandHeader(true) { showHomeScreen() })
        root.addView(text("Alarm Center", 25f, Color.WHITE, true).apply { gravity = Gravity.CENTER },
            margins(top = 14))
        root.addView(text(
            when (mode) {
                0 -> "System Alarm • Clock App"
                1 -> "Voice Alarm • JARVIS Message"
                else -> "Audio Alarm • Your Audio File"
            }, 13f, ACCENT, true
        ).apply { gravity = Gravity.CENTER }, margins(top = 3, bottom = 13))
        root.addView(when (mode) {
            0 -> systemAlarmCard()
            1 -> spokenAlarmCard()
            else -> audioAlarmCard()
        })
        root.addView(text("SAVED ALARMS", 11f, ACCENT, true), margins(top = 18, bottom = 7))
        savedList = column()
        root.addView(panel(savedList))
        refreshSavedList()
        root.addView(button("VIEW ALL SAVED ALARMS", false) { showSavedScreen() }, margins(top = 9))
        root.addView(AlarmFooterRingView(this), LinearLayout.LayoutParams(-1, dp(38)).apply { topMargin = dp(7) })
        setContentView(scroll)
        JarvisUi.styleTree(root)
    }

    private fun showSavedScreen() {
        currentScreen = "saved"
        val (scroll, root) = makeScreen()
        root.addView(brandHeader(true) { showHomeScreen() })
        root.addView(text("Saved Alarms", 25f, Color.WHITE, true), margins(top = 16))
        root.addView(text("आपके सभी बनाए गए J.A.R.V.I.S alarms", 12f, MUTED, false), margins(top = 3, bottom = 12))
        savedList = column()
        root.addView(panel(savedList))
        refreshSavedList()
        root.addView(button("CLEAR ALL ALARMS", false) { confirmClearAll() }, margins(top = 10))
        root.addView(AlarmFooterRingView(this), LinearLayout.LayoutParams(-1, dp(38)).apply { topMargin = dp(8) })
        setContentView(scroll)
        JarvisUi.styleTree(root)
    }

    private fun alarmOption(number: String, icon: String, title: String, description: String, action: () -> Unit): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(11), dp(13), dp(11))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(4, 49, 76), Color.rgb(3, 20, 39))).apply {
                cornerRadius = dp(19).toFloat()
                setStroke(dp(2), Color.rgb(0, 190, 239))
            }
            elevation = dp(5).toFloat()
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }
        val iconBox = FrameLayout(this).apply {
            background = rounded(Color.rgb(3, 36, 60), 16, Color.rgb(0, 166, 221))
        }
        iconBox.addView(text(icon, 38f, Color.rgb(115, 231, 255), true).apply { gravity = Gravity.CENTER })
        card.addView(iconBox, LinearLayout.LayoutParams(dp(72), dp(72)))
        card.addView(text(number, 19f, Color.rgb(1, 22, 39), true).apply {
            gravity = Gravity.CENTER
            background = rounded(Color.rgb(0, 202, 243), dp(30), Color.rgb(0, 202, 243))
        }, LinearLayout.LayoutParams(dp(36), dp(36)).apply {
            marginStart = dp(11); marginEnd = dp(9)
        })
        val words = column()
        words.addView(text(title, 17f, Color.WHITE, true))
        words.addView(text(description, 11f, Color.rgb(220, 239, 251), false), margins(top = 3))
        card.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(text("›", 32f, Color.rgb(204, 243, 255), true))
        return card
    }

    private fun secondaryAlarmAction(icon: String, title: String, subtitle: String, action: () -> Unit): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(8), dp(8))
            background = rounded(Color.rgb(5, 31, 49), 17, Color.rgb(20, 175, 230))
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }
        card.addView(text(icon, 26f, Color.rgb(125, 228, 255), true), LinearLayout.LayoutParams(dp(38), -2))
        val words = column()
        words.addView(text(title, 13f, Color.WHITE, true))
        words.addView(text(subtitle, 10f, MUTED, false), margins(top = 3))
        card.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
        return card
    }

    private fun confirmClearAll() {
        val alarms = JarvisAlarmScheduler.all(this)
        if (alarms.isEmpty()) {
            Toast.makeText(this, "हटाने के लिए कोई saved alarm नहीं है।", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Clear all alarms?")
            .setMessage("सभी " + alarms.size + " custom alarms हट जाएँगे।")
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("CLEAR ALL") { _, _ ->
                val removed = JarvisAlarmScheduler.clearAll(this)
                removed.forEach { item -> if (item.audioPath.isNotBlank()) File(item.audioPath).delete() }
                Toast.makeText(this, "सभी saved alarms हटा दिए गए।", Toast.LENGTH_LONG).show()
                when (currentScreen) {
                    "saved" -> showSavedScreen()
                    "form" -> showModeScreen(selectedAlarmMode)
                    else -> showHomeScreen()
                }
            }.show()
    }

    private inner class AlarmBellIconView(context: Activity) : View(context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val r = minOf(width, height) * 0.36f
            for (i in 0..2) {
                p.style = Paint.Style.STROKE
                p.strokeWidth = dp(1.6f)
                p.color = Color.argb(145 - i * 35, 0, 195, 255)
                canvas.drawCircle(cx, cy, r + dp(i * 9 + 6), p)
            }
            val bell = android.graphics.Path().apply {
                moveTo(cx - r * 0.42f, cy + r * 0.34f)
                quadTo(cx - r * 0.32f, cy + r * 0.05f, cx - r * 0.30f, cy - r * 0.32f)
                quadTo(cx - r * 0.23f, cy - r * 0.75f, cx, cy - r * 0.78f)
                quadTo(cx + r * 0.23f, cy - r * 0.75f, cx + r * 0.30f, cy - r * 0.32f)
                quadTo(cx + r * 0.32f, cy + r * 0.05f, cx + r * 0.42f, cy + r * 0.34f)
                close()
            }
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(5f)
            p.strokeCap = Paint.Cap.ROUND
            p.strokeJoin = Paint.Join.ROUND
            p.color = Color.rgb(164, 240, 255)
            canvas.drawPath(bell, p)
            canvas.drawLine(cx - r * 0.45f, cy + r * 0.38f, cx + r * 0.45f, cy + r * 0.38f, p)
            p.style = Paint.Style.FILL
            canvas.drawCircle(cx, cy + r * 0.52f, r * 0.09f, p)
            canvas.drawCircle(cx, cy - r * 0.90f, r * 0.09f, p)
        }
    }

    private inner class AlarmFooterRingView(context: Activity) : View(context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height * 0.65f
            val bounds = RectF(cx - width * 0.38f, cy - height * 0.75f,
                cx + width * 0.38f, cy + height * 0.35f)
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(4f)
            p.shader = android.graphics.LinearGradient(0f, cy, width.toFloat(), cy,
                intArrayOf(Color.TRANSPARENT, Color.rgb(0, 149, 255), Color.rgb(48, 225, 255), Color.rgb(0, 149, 255), Color.TRANSPARENT),
                null, Shader.TileMode.CLAMP)
            canvas.drawArc(bounds, 185f, 170f, false, p)
            p.shader = null
            p.strokeWidth = dp(1.5f)
            p.color = Color.argb(90, 0, 164, 255)
            canvas.drawArc(RectF(bounds.left - dp(10), bounds.top + dp(8),
                bounds.right + dp(10), bounds.bottom + dp(22)), 185f, 170f, false, p)
        }
    }

    private fun systemAlarmCard(): View {
        val box = column()
        box.addView(text("यह Android के Clock app में सामान्य alarm set करेगा।", 12f, MUTED, false))
        systemTimeButton = button("07:00 AM • CHOOSE TIME", false) {
            TimePickerDialog(this, { _, hour, minute ->
                systemHour = hour
                systemMinute = minute
                systemTimeButton.text = formatTime(hour, minute) + " • CHOOSE TIME"
            }, systemHour, systemMinute, false).show()
        }
        box.addView(systemTimeButton, margins(top = 9))
        box.addView(button("SET SYSTEM CLOCK ALARM", true) {
            val intent = Intent(android.provider.AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(android.provider.AlarmClock.EXTRA_HOUR, systemHour)
                putExtra(android.provider.AlarmClock.EXTRA_MINUTES, systemMinute)
                putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, "JARVIS system alarm")
                putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true)
            }
            try {
                startActivity(intent)
                Toast.makeText(this, "Clock app को " + formatTime(systemHour, systemMinute) + " alarm set करने का command भेज दिया।", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(this, "Android Clock app उपलब्ध नहीं है: " + (e.message ?: ""), Toast.LENGTH_LONG).show()
            }
        }, margins(top = 9))
        return panel(box)
    }

    private fun spokenAlarmCard(): View {
        val box = column()
        box.addView(text("समय चुनें और वह message लिखें जिसे JARVIS alarm बजने पर बोलेगा।", 12f, MUTED, false))
        spokenTimeButton = button("05:00 AM • CHOOSE TIME", false) {
            TimePickerDialog(this, { _, hour, minute ->
                spokenHour = hour
                spokenMinute = minute
                spokenTimeButton.text = formatTime(hour, minute) + " • CHOOSE TIME"
            }, spokenHour, spokenMinute, false).show()
        }
        box.addView(spokenTimeButton, margins(top = 9))
        val note = EditText(this).apply {
            hint = "Boss, उठिए! सुबह हो गई है। चाय पीजिए, आज का काम शुरू करने का समय हो गया है।"
            setHintTextColor(MUTED)
            setTextColor(Color.WHITE)
            textSize = 14f
            minLines = 3
            maxLines = 5
            gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            background = rounded(INPUT, 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        box.addView(label("WHAT SHOULD JARVIS SAY?"), margins(top = 10, bottom = 5))
        box.addView(note, LinearLayout.LayoutParams(-1, dp(108)))
        val daily = repeatCheckbox()
        box.addView(daily, margins(top = 6))
        box.addView(button("SAVE VOICE NOTE ALARM", true) {
            val message = note.text?.toString().orEmpty().trim()
            if (message.isBlank()) {
                Toast.makeText(this, "पहले alarm message लिखें।", Toast.LENGTH_LONG).show()
                return@button
            }
            val at = nextOccurrence(spokenHour, spokenMinute)
            JarvisAlarmScheduler.add(this, at, message, daily.isChecked)
            note.text?.clear()
            refreshSavedList()
            showSavedResult()
        }, margins(top = 10))
        return panel(box)
    }

    private fun audioAlarmCard(): View {
        val box = column()
        box.addView(text("अपनी MP3 / WAV / M4A फ़ाइल attach करें। चाहें तो ऐसा message भी लिखें जिसे audio खत्म होने के बाद JARVIS बोलेगा।", 12f, MUTED, false))
        audioTimeButton = button("05:00 AM • CHOOSE TIME", false) {
            TimePickerDialog(this, { _, hour, minute ->
                audioHour = hour
                audioMinute = minute
                audioTimeButton.text = formatTime(hour, minute) + " • CHOOSE TIME"
            }, audioHour, audioMinute, false).show()
        }
        box.addView(audioTimeButton, margins(top = 9))
        box.addView(button("ATTACH AUDIO FILE", false) { chooseAudioFile() }, margins(top = 9))
        audioNameLabel = text("अभी कोई audio file नहीं चुनी गई।", 12f, MUTED, false)
        box.addView(audioNameLabel, margins(top = 7))
        val prompt = EditText(this).apply {
            hint = "उदाहरण: Boss, उठिए। सुबह हो गई है। आज काम शुरू करने का समय है।"
            setHintTextColor(MUTED)
            setTextColor(Color.WHITE)
            textSize = 14f
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            background = rounded(INPUT, 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        box.addView(label("OPTIONAL JARVIS SPOKEN PROMPT"), margins(top = 12, bottom = 5))
        box.addView(prompt, LinearLayout.LayoutParams(-1, dp(88)))
        val daily = repeatCheckbox()
        box.addView(daily, margins(top = 6))
        box.addView(button("SAVE AUDIO ALARM", true) {
            if (stagedAudioPath.isBlank() || !File(stagedAudioPath).isFile) {
                Toast.makeText(this, "पहले audio file attach करें।", Toast.LENGTH_LONG).show()
                return@button
            }
            try {
                val at = nextOccurrence(audioHour, audioMinute)
                val alarmDir = File(filesDir, "jarvis_alarms").apply { mkdirs() }
                val ext = stagedAudioName.substringAfterLast('.', "mp3").lowercase(Locale.ROOT)
                    .replace(Regex("[^a-z0-9]"), "").take(6).ifBlank { "mp3" }
                val savedAudio = File(alarmDir, "alarm_" + System.currentTimeMillis() + "." + ext)
                File(stagedAudioPath).copyTo(savedAudio, overwrite = false)
                JarvisAlarmScheduler.add(this, at, prompt.text?.toString().orEmpty().trim(), daily.isChecked, savedAudio.absolutePath)
                File(stagedAudioPath).delete()
                stagedAudioPath = ""
                stagedAudioName = ""
                audioNameLabel.text = "अभी कोई audio file नहीं चुनी गई।"
                prompt.text?.clear()
                refreshSavedList()
                showSavedResult()
            } catch (e: Exception) {
                Toast.makeText(this, "Audio सेव नहीं हुई: " + (e.message ?: "फ़ाइल error"), Toast.LENGTH_LONG).show()
            }
        }, margins(top = 10))
        return panel(box)
    }

    private fun chooseAudioFile() {
        val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try { startActivityForResult(picker, REQUEST_AUDIO) }
        catch (e: Exception) {
            Toast.makeText(this, "Audio picker नहीं खुला: " + (e.message ?: ""), Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_AUDIO || resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        try {
            val name = displayName(uri) ?: "ElevenLabs-audio.mp3"
            val stagingDir = File(cacheDir, "alarm_audio").apply { mkdirs() }
            val ext = name.substringAfterLast('.', "mp3").lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9]"), "").take(6).ifBlank { "mp3" }
            val tempFile = File(stagingDir, "picked_" + System.currentTimeMillis() + "." + ext)
            val input = contentResolver.openInputStream(uri) ?: throw IllegalStateException("फ़ाइल पढ़ी नहीं जा सकी।")
            input.use { source ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val count = source.read(buffer)
                        if (count <= 0) break
                        total += count
                        if (total > MAX_AUDIO_BYTES) throw IllegalArgumentException("Audio फ़ाइल 50 MB से बड़ी है।")
                        output.write(buffer, 0, count)
                    }
                }
            }
            if (tempFile.length() <= 0L) throw IllegalArgumentException("Audio फ़ाइल खाली है।")
            if (stagedAudioPath.isNotBlank()) File(stagedAudioPath).delete()
            stagedAudioPath = tempFile.absolutePath
            stagedAudioName = name
            audioNameLabel.text = "Attached: " + name + " • " + humanSize(tempFile.length())
        } catch (e: Exception) {
            Toast.makeText(this, "Audio attach नहीं हुई: " + (e.message ?: "फ़ाइल error"), Toast.LENGTH_LONG).show()
        }
    }

    private fun displayName(uri: Uri): String? {
        var cursor: Cursor? = null
        return try {
            cursor = contentResolver.query(uri, null, null, null, null)
            if (cursor != null && cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) cursor.getString(index) else null
            } else null
        } catch (_: Exception) { null }
        finally { cursor?.close() }
    }

    private fun refreshSavedList() {
        if (!::savedList.isInitialized) return
        savedList.removeAllViews()
        val alarms = JarvisAlarmScheduler.all(this)
        if (alarms.isEmpty()) {
            savedList.addView(text("अभी कोई JARVIS alarm सेव नहीं है।", 12f, MUTED, false).apply {
                setPadding(dp(12), dp(12), dp(12), dp(12))
            })
            return
        }
        alarms.forEach { alarm ->
            val card = column().apply {
                background = rounded(INPUT, 12)
                setPadding(dp(11), dp(9), dp(11), dp(9))
            }
            val time = SimpleDateFormat("EEE, dd MMM • hh:mm a", Locale.getDefault()).format(Date(alarm.atMillis))
            val repeat = if (alarm.daily) "DAILY" else "ONCE"
            val type = if (alarm.isAudio) "ELEVENLABS AUDIO" else "VOICE NOTE"
            card.addView(text(time + " • " + repeat + " • " + type, 11f, ACCENT, true))
            val detail = if (alarm.isAudio) {
                File(alarm.audioPath).name + if (alarm.message.isNotBlank()) "\\nJARVIS note: " + alarm.message else "\\nNo spoken note"
            } else alarm.message
            card.addView(text(detail, 12f, Color.WHITE, false), margins(top = 5))
            card.addView(button("DELETE THIS ALARM", false) {
                val removed = JarvisAlarmScheduler.remove(this, alarm.id)
                if (removed?.audioPath?.isNotBlank() == true) File(removed.audioPath).delete()
                refreshSavedList()
            }, margins(top = 7))
            savedList.addView(card, margins(top = 5))
        }
    }

    private fun showSavedResult() {
        if (JarvisAlarmScheduler.canScheduleExact(this)) {
            Toast.makeText(this, "Alarm सेव और schedule हो गया।", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, "Alarm सेव है, लेकिन exact-time permission Allow करें।", Toast.LENGTH_LONG).show()
        }
        showSavedScreen()
        if (!JarvisAlarmScheduler.canScheduleExact(this)) requestExactAlarmAccess()
    }

    private fun requestExactAlarmAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !JarvisAlarmScheduler.canScheduleExact(this)) {
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + packageName)))
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + packageName)))
            }
        }
    }

    private fun nextOccurrence(hour: Int, minute: Int): Long =
        Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
        }.timeInMillis

    private fun repeatCheckbox() = CheckBox(this).apply {
        text = "हर दिन इसी समय दोहराएँ"
        textSize = 13f
        setTextColor(Color.WHITE)
        buttonTintList = android.content.res.ColorStateList.valueOf(ACCENT)
    }

    private fun panel(child: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(CARD, 16)
        setPadding(dp(13), dp(12), dp(13), dp(13))
        addView(child)
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun label(value: String) = text(value, 10f, ACCENT, true)
    private fun text(value: String, size: Float, color: Int, bold: Boolean) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.create("sans-serif", Typeface.BOLD)
        }
    private fun button(value: String, primary: Boolean, action: () -> Unit) =
        TextView(this).apply {
            text = value
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = rounded(if (primary) Color.rgb(0, 112, 157) else Color.rgb(19, 35, 58), 13)
            setPadding(dp(9), dp(12), dp(9), dp(12))
            setOnClickListener { action() }
        }
    private fun rounded(fill: Int, radius: Int, stroke: Int = Color.rgb(42, 91, 119)) =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radius).toFloat()
            setStroke(dp(1), stroke)
        }
    private fun margins(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top); bottomMargin = dp(bottom) }
    private fun formatTime(hour: Int, minute: Int) = String.format(Locale.US, "%02d:%02d", hour, minute)
    private fun humanSize(bytes: Long): String =
        if (bytes >= 1024 * 1024) String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        else (bytes / 1024).toString() + " KB"
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun dp(value: Float): Float = value * resources.displayMetrics.density

    override fun onResume() {
        super.onResume()
        JarvisAlarmScheduler.scheduleAll(this)
        exactPermissionSwitch?.isChecked = JarvisAlarmScheduler.canScheduleExact(this)
        refreshSavedList()
    }

    override fun onDestroy() {
        if (stagedAudioPath.isNotBlank()) File(stagedAudioPath).delete()
        super.onDestroy()
    }

    companion object {
        private const val REQUEST_AUDIO = 5107
        private const val MAX_AUDIO_BYTES = 50L * 1024L * 1024L
        private val ACCENT = Color.rgb(74, 199, 224)
        private val MUTED = Color.rgb(158, 177, 200)
        private val CARD = Color.rgb(15, 27, 49)
        private val INPUT = Color.rgb(7, 13, 27)
    }
}