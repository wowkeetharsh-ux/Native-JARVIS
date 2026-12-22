package com.jarvis.nativeassistant

import android.app.Activity
import android.app.TimePickerDialog
import android.content.Intent
import android.graphics.Color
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
    private var selectedAlarmMode = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(7, 13, 27)
        window.navigationBarColor = Color.rgb(7, 13, 27)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(7, 13, 27))
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(root)
        }
        root.setPadding(dp(16), dp(14), dp(16), dp(24))

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(button("← BACK", false) { finish() }, LinearLayout.LayoutParams(dp(86), dp(44)))
        val heading = column()
        heading.addView(text("ALARM CENTER", 20f, Color.WHITE, true))
        heading.addView(text("Alarm सेट करने के 3 आसान तरीके", 11f, MUTED, false))
        top.addView(heading, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
        root.addView(top)

        alarmChoices = column()
        alarmChoices.addView(alarmChoice("1", "System Alarm", "फोन की Clock App से सामान्य alarm सेट करें।"), margins(top = 16, bottom = 7))
        alarmChoices.addView(alarmChoice("2", "Voice Alarm", "अपना message लिखें, J.A.R.V.I.S उसे बोलेगा।"), margins(bottom = 7))
        alarmChoices.addView(alarmChoice("3", "Audio Alarm", "अपनी MP3 / WAV / M4A audio file लगाएँ।"), margins(bottom = 10))
        root.addView(alarmChoices)

        alarmFormContainer = column()
        root.addView(alarmFormContainer)
        renderAlarmForm()

        root.addView(text("SAVED ALARMS", 11f, ACCENT, true), margins(top = 16, bottom = 7))
        savedList = column()
        root.addView(panel(savedList), margins(bottom = 7))
        refreshSavedList()

        root.addView(button("CLEAR SAVED JARVIS ALARMS", false) {
            val removed = JarvisAlarmScheduler.clearAll(this)
            removed.forEach { item -> if (item.audioPath.isNotBlank()) File(item.audioPath).delete() }
            refreshSavedList()
            Toast.makeText(this, "J.A.R.V.I.S के सभी custom alarms हटा दिए गए।", Toast.LENGTH_LONG).show()
        }, margins(bottom = 10))

        val permissionToggle = button("ALARM PERMISSION  •  Exact time alerts", false) { requestExactAlarmAccess() }
        root.addView(permissionToggle, margins(top = 4))
        root.addView(text(
            "समय पर alarm बजाने के लिए Android की “Alarms & reminders” permission Allow करें। Xiaomi में J.A.R.V.I.S को background में चलने दें।",
            11f, MUTED, false
        ), margins(top = 6))

        JarvisUi.styleTree(root)
        setContentView(scroll)
    }

    private fun alarmChoice(number: String, title: String, description: String): View {
        val selected = selectedAlarmMode == number.toInt() - 1
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(11), dp(12), dp(11))
            background = rounded(
                if (selected) Color.rgb(8, 53, 78) else CARD,
                15,
                if (selected) ACCENT else Color.rgb(42, 91, 119)
            )
            isClickable = true
            isFocusable = true
        }
        val badge = text(number, 18f, Color.BLACK, true).apply {
            gravity = Gravity.CENTER
            background = rounded(if (selected) ACCENT else Color.rgb(19, 57, 80), 22, ACCENT)
        }
        card.addView(badge, LinearLayout.LayoutParams(dp(36), dp(36)))
        val words = column().apply {
            addView(text(title, 15f, Color.WHITE, true))
            addView(text(description, 11f, MUTED, false), margins(top = 3))
        }
        card.addView(words, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(11) })
        card.addView(text("›", 25f, ACCENT, true))
        card.setOnClickListener {
            selectedAlarmMode = number.toInt() - 1
            refreshAlarmChoices()
            renderAlarmForm()
        }
        return card
    }

    private fun refreshAlarmChoices() {
        alarmChoices.removeAllViews()
        alarmChoices.addView(alarmChoice("1", "System Alarm", "फोन की Clock App से सामान्य alarm सेट करें।"), margins(bottom = 7))
        alarmChoices.addView(alarmChoice("2", "Voice Alarm", "अपना message लिखें, J.A.R.V.I.S उसे बोलेगा।"), margins(bottom = 7))
        alarmChoices.addView(alarmChoice("3", "Audio Alarm", "अपनी MP3 / WAV / M4A audio file लगाएँ।"), margins(bottom = 10))
    }

    private fun renderAlarmForm() {
        if (!::alarmFormContainer.isInitialized) return
        alarmFormContainer.removeAllViews()
        val form = when (selectedAlarmMode) {
            0 -> systemAlarmCard()
            1 -> spokenAlarmCard()
            else -> audioAlarmCard()
        }
        alarmFormContainer.addView(form)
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
        refreshSavedList()
        if (JarvisAlarmScheduler.canScheduleExact(this)) {
            Toast.makeText(this, "Alarm सेव और schedule हो गया।", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, "Alarm सेव है, लेकिन exact-time permission अभी Allow नहीं है।", Toast.LENGTH_LONG).show()
            requestExactAlarmAccess()
        }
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

    override fun onResume() {
        super.onResume()
        JarvisAlarmScheduler.scheduleAll(this)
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