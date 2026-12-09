package com.jarvis.nativeassistant

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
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
import java.util.Date
import java.util.Locale

class TaskCenterActivity : Activity() {
    private lateinit var taskName: EditText
    private lateinit var minutes: EditText
    private lateinit var seconds: EditText
    private lateinit var countdown: CheckBox
    private lateinit var attachedLabel: TextView
    private lateinit var defaultAudioLabel: TextView
    private lateinit var activeList: LinearLayout
    private lateinit var historyList: LinearLayout
    private var stagedTaskAudio = ""
    private var pickerTarget = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(7, 13, 27)
        window.navigationBarColor = Color.rgb(7, 13, 27)
        val root = column().apply { setBackgroundColor(BG); setPadding(dp(18), dp(16), dp(18), dp(26)) }
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(root) }

        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(button("← BACK", false) { finish() }, LinearLayout.LayoutParams(dp(90), dp(44)))
        val heading = column().apply {
            addView(text("TASKS & TIMERS", 19f, Color.WHITE, true))
            addView(text("Voice timers • mission audio • countdown", 11f, MUTED, false))
        }
        top.addView(heading, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        root.addView(top)

        root.addView(section("CREATE A NEW TASK TIMER"), margins(top = 22, bottom = 8))
        val form = panel(column())
        val content = form.getChildAt(0) as LinearLayout
        taskName = field("Task name (example: Study, Tea break, Wowkeet work)", false)
        content.addView(label("TASK NAME"), margins(bottom = 5))
        content.addView(taskName)
        val durationRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        minutes = field("10", true)
        seconds = field("0", true)
        val minutesColumn = column().apply {
            addView(label("MINUTES"), margins(bottom = 5))
            addView(minutes)
        }
        val secondsColumn = column().apply {
            addView(label("SECONDS"), margins(bottom = 5))
            addView(seconds)
        }
        durationRow.addView(minutesColumn, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
        durationRow.addView(secondsColumn, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6) })
        content.addView(durationRow, margins(top = 12))

        countdown = CheckBox(this).apply {
            text = "आखिरी 10 सेकंड में countdown: 10, 9, 8 … 1"
            textSize = 13f
            setTextColor(Color.WHITE)
            buttonTintList = android.content.res.ColorStateList.valueOf(ACCENT)
            isChecked = true
        }
        content.addView(countdown, margins(top = 10))
        content.addView(button("＋  ATTACH COMPLETION AUDIO", false) {
            pickerTarget = 0
            chooseAudio()
        }, margins(top = 9))
        attachedLabel = text("इस task के लिए अलग audio नहीं चुना गया।", 11f, MUTED, false)
        content.addView(attachedLabel, margins(top = 6))
        content.addView(button("START TIMER & SAVE TASK", true) { createTask() }, margins(top = 13))
        root.addView(form)

        root.addView(section("DEFAULT MISSION COMPLETE AUDIO"), margins(top = 20, bottom = 8))
        val defaultBox = panel(column())
        val defaultContent = defaultBox.getChildAt(0) as LinearLayout
        defaultContent.addView(text(
            "Voice command से बनाए timer में यही audio बजेगा। किसी task पर अलग audio लगाया हो तो वही इस्तेमाल होगा।",
            12f, MUTED, false
        ))
        defaultContent.addView(button("＋  CHOOSE DEFAULT COMPLETION AUDIO", false) {
            pickerTarget = 1
            chooseAudio()
        }, margins(top = 9))
        defaultAudioLabel = text("", 11f, MUTED, false)
        defaultContent.addView(defaultAudioLabel, margins(top = 6))
        defaultContent.addView(button("REMOVE DEFAULT AUDIO", false) {
            val prefs = getSharedPreferences(TASK_PREFS, MODE_PRIVATE)
            val old = prefs.getString(PREF_DEFAULT_AUDIO, "").orEmpty()
            prefs.edit().remove(PREF_DEFAULT_AUDIO).apply()
            if (old.isNotBlank()) File(old).delete()
            updateDefaultAudioLabel()
        }, margins(top = 8))
        root.addView(defaultBox)

        root.addView(section("ACTIVE TASK TIMERS"), margins(top = 20, bottom = 8))
        activeList = column()
        root.addView(panel(activeList))
        root.addView(section("COMPLETED TASK HISTORY"), margins(top = 20, bottom = 8))
        historyList = column()
        root.addView(panel(historyList))
        root.addView(button("ALLOW EXACT TIMER ALERTS", false) { requestExactAlarmAccess() }, margins(top = 15))
        JarvisUi.styleTree(root)
        setContentView(scroll)
        updateDefaultAudioLabel()
        refreshTasks()
    }

    private fun createTask() {
        val minuteValue = minutes.text?.toString()?.toLongOrNull() ?: 0L
        val secondValue = seconds.text?.toString()?.toLongOrNull() ?: 0L
        val duration = minuteValue * 60L + secondValue
        if (duration !in 1..604800) {
            Toast.makeText(this, "Timer 1 second से 7 दिन तक रखें।", Toast.LENGTH_LONG).show()
            return
        }
        val title = taskName.text?.toString().orEmpty().trim().ifBlank { "Task timer" }
        try {
            JarvisTaskScheduler.create(this, title, duration, stagedTaskAudio, countdown.isChecked)
            stagedTaskAudio = ""
            attachedLabel.text = "इस task के लिए अलग audio नहीं चुना गया।"
            taskName.text?.clear()
            minutes.setText("10")
            seconds.setText("0")
            refreshTasks()
            val exact = canScheduleExact()
            Toast.makeText(this, if (exact) "Task timer सेव और schedule हो गया।" else "Task सेव है। Exact alarm permission Allow करें।", Toast.LENGTH_LONG).show()
            if (!exact) requestExactAlarmAccess()
        } catch (error: Exception) {
            Toast.makeText(this, "Task सेव नहीं हुआ: " + (error.message ?: "error"), Toast.LENGTH_LONG).show()
        }
    }

    private fun chooseAudio() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try { startActivityForResult(intent, REQUEST_AUDIO) }
        catch (error: Exception) {
            Toast.makeText(this, "Audio picker नहीं खुला: " + (error.message ?: ""), Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_AUDIO || resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        try {
            val name = queryDisplayName(uri)
            val directory = File(filesDir, "jarvis_task_audio").apply { mkdirs() }
            val ext = name.substringAfterLast('.', "mp3").lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9]"), "").take(6).ifBlank { "mp3" }
            val destination = File(directory, "task_audio_" + System.currentTimeMillis() + "." + ext)
            val input = contentResolver.openInputStream(uri) ?: throw IllegalStateException("Audio file पढ़ी नहीं जा सकी।")
            var total = 0L
            input.use { source ->
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = source.read(buffer)
                        if (count <= 0) break
                        total += count
                        if (total > 50L * 1024L * 1024L) throw IllegalArgumentException("Audio file 50 MB से बड़ी है।")
                        output.write(buffer, 0, count)
                    }
                }
            }
            if (total <= 0L) throw IllegalArgumentException("Audio file खाली है।")
            if (pickerTarget == 1) {
                val prefs = getSharedPreferences(TASK_PREFS, MODE_PRIVATE)
                val previous = prefs.getString(PREF_DEFAULT_AUDIO, "").orEmpty()
                prefs.edit().putString(PREF_DEFAULT_AUDIO, destination.absolutePath).apply()
                if (previous.isNotBlank() && previous != destination.absolutePath) File(previous).delete()
                updateDefaultAudioLabel()
            } else {
                if (stagedTaskAudio.isNotBlank()) File(stagedTaskAudio).delete()
                stagedTaskAudio = destination.absolutePath
                attachedLabel.text = "Attached: " + name
            }
        } catch (error: Exception) {
            Toast.makeText(this, "Audio attach नहीं हुई: " + (error.message ?: ""), Toast.LENGTH_LONG).show()
        }
    }

    private fun queryDisplayName(uri: Uri): String =
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull() ?: "mission-complete.mp3"

    private fun updateDefaultAudioLabel() {
        val path = getSharedPreferences(TASK_PREFS, MODE_PRIVATE).getString(PREF_DEFAULT_AUDIO, "").orEmpty()
        defaultAudioLabel.text = if (path.isNotBlank() && File(path).isFile) "Saved: " + File(path).name
            else "अभी default completion audio नहीं चुना गया।"
    }

    private fun refreshTasks() {
        if (!::activeList.isInitialized) return
        activeList.removeAllViews()
        val active = JarvisTaskScheduler.active(this)
        if (active.isEmpty()) activeList.addView(text("कोई active timer नहीं है।", 12f, MUTED, false))
        active.forEach { task ->
            val card = column().apply {
                background = rounded(INPUT, 12)
                setPadding(dp(11), dp(10), dp(11), dp(10))
            }
            val left = ((task.endsAt - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
            card.addView(text(task.title, 14f, Color.WHITE, true))
            val remainingText = "बाकी समय: " + (left / 60) + "m " + (left % 60) + "s • End: " +
                SimpleDateFormat("hh:mm:ss a", Locale.getDefault()).format(Date(task.endsAt))
            card.addView(text(remainingText, 11f, ACCENT, false), margins(top = 4))
            card.addView(button("CANCEL TIMER", false) {
                JarvisTaskScheduler.cancel(this, task.id)
                refreshTasks()
            }, margins(top = 8))
            activeList.addView(card, margins(bottom = 6))
        }
        historyList.removeAllViews()
        val recent = JarvisTaskScheduler.completed(this).take(20)
        if (recent.isEmpty()) historyList.addView(text("अभी कोई completed task नहीं है।", 12f, MUTED, false))
        recent.forEach { task ->
            val line = "✓  " + task.title + " • " +
                SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(Date(task.endsAt))
            historyList.addView(text(line, 12f, Color.WHITE, false).apply {
                setPadding(dp(6), dp(7), dp(6), dp(7))
            })
        }
    }

    private fun canScheduleExact(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return getSystemService(android.app.AlarmManager::class.java)?.canScheduleExactAlarms() == true
    }

    private fun requestExactAlarmAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !canScheduleExact()) {
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + packageName)))
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + packageName)))
            }
        }
    }

    private fun field(hintText: String, number: Boolean) = EditText(this).apply {
        hint = hintText
        setHintTextColor(MUTED)
        setTextColor(Color.WHITE)
        textSize = 14f
        if (number) { inputType = InputType.TYPE_CLASS_NUMBER; setSingleLine(true) }
        else { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; setSingleLine(true) }
        background = rounded(INPUT, 11)
        setPadding(dp(11), dp(10), dp(11), dp(10))
    }

    private fun section(value: String) = text(value, 11f, ACCENT, true)
    private fun label(value: String) = text(value, 10f, ACCENT, true)
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun panel(child: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(CARD, 16)
        setPadding(dp(13), dp(12), dp(13), dp(13))
        addView(child)
    }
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
    private fun rounded(fill: Int, radius: Int) =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radius).toFloat()
            setStroke(dp(1), Color.rgb(42, 91, 119))
        }
    private fun margins(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top); bottomMargin = dp(bottom) }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onResume() {
        super.onResume()
        JarvisTaskScheduler.rescheduleAll(this)
        refreshTasks()
        updateDefaultAudioLabel()
    }

    companion object {
        const val TASK_PREFS = "jarvis_task_settings"
        const val PREF_DEFAULT_AUDIO = "default_completion_audio"
        private const val REQUEST_AUDIO = 921
        private val BG = Color.rgb(7, 13, 27)
        private val CARD = Color.rgb(15, 27, 49)
        private val INPUT = Color.rgb(7, 13, 27)
        private val ACCENT = Color.rgb(73, 224, 243)
        private val MUTED = Color.rgb(158, 177, 200)
    }
}
