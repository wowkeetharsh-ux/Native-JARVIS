package com.jarvis.nativeassistant

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentUris
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.widget.*
import java.io.File
import java.text.DateFormat
import java.util.Date

/** Manages numeric voice macros and plays saved five-minute audio segments. */
class VoiceCodeRecordingActivity : Activity() {
    private var player: MediaPlayer? = null
    private lateinit var codeList: LinearLayout
    private lateinit var recordingsContainer: LinearLayout
    private lateinit var code: EditText
    private lateinit var label: EditText
    private lateinit var target: EditText
    private lateinit var action: Spinner

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 16, 16, 20)
            setBackgroundColor(0xff07101f.toInt())
        }
        root.addView(TextView(this).apply {
            text = "J.A.R.V.I.S • VOICE CODES & RECORDINGS"
            textSize = 19f
            setTextColor(0xffe8f3ff.toInt())
        })
        root.addView(TextView(this).apply {
            text = "हर code अलग command चलाएगा। Call और recording जैसे high-risk actions पर 15 सेकंड में बोलकर पुष्टि जरूरी है। Call पहले dialer में review होगा।"
            textSize = 12f
            setTextColor(0xffa9bbd2.toInt())
            setPadding(0, 8, 0, 12)
        })
        root.addView(TextView(this).apply { text = "ADD A NEW VOICE CODE  +"; setTextColor(0xff63d7ee.toInt()) })
        code = field("Code (2–8 digits)", true)
        label = field("Command name, e.g. Call Home", false)
        root.addView(code)
        root.addView(label)
        action = Spinner(this).apply {
            adapter = ArrayAdapter(this@VoiceCodeRecordingActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Call saved number", "Open app by package name", "Start audio recording"))
        }
        root.addView(action)
        target = field("Phone number (+91...) or app package (com.whatsapp)", false)
        root.addView(target)
        action.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                target.hint = when (position) {
                    0 -> "Phone number, e.g. +919876543210"
                    1 -> "Installed app package, e.g. com.whatsapp"
                    else -> "No value needed for recording"
                }
                target.isEnabled = position != 2
            }
        }
        root.addView(Button(this).apply {
            text = "SAVE VOICE CODE"
            setOnClickListener {
                val actionKey = when (action.selectedItemPosition) {
                    0 -> "call_number"
                    1 -> "open_app"
                    else -> "start_recording"
                }
                val saved = VoiceCommandCodeManager.saveMacro(
                    this@VoiceCodeRecordingActivity, code.text.toString(), label.text.toString(),
                    actionKey, if (actionKey == "start_recording") "" else target.text.toString()
                )
                Toast.makeText(this@VoiceCodeRecordingActivity,
                    if (saved) "Voice code save हो गया।" else "Code, नाम या target जाँचें। Duplicate code नहीं चलेगा।",
                    Toast.LENGTH_LONG).show()
                if (saved) { code.text.clear(); label.text.clear(); target.text.clear(); refreshCodes() }
            }
        })
        root.addView(TextView(this).apply {
            text = "SAVED COMMAND CODES"; setTextColor(0xff63d7ee.toInt()); setPadding(0, 18, 0, 6)
        })
        codeList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(codeList)
        root.addView(TextView(this).apply {
            text = "RECORDING LIBRARY • MUSIC/JARVIS RECORDINGS"
            setTextColor(0xff63d7ee.toInt()); setPadding(0, 18, 0, 6)
        })
        root.addView(Button(this).apply { text = "REFRESH RECORDINGS"; setOnClickListener { refreshRecordings() } })
        recordingsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(recordingsContainer)
        root.addView(Button(this).apply { text = "STOP PLAYBACK"; setOnClickListener { stopPlayer() } })
        root.addView(Button(this).apply { text = "BACK"; setOnClickListener { finish() } })
        setContentView(ScrollView(this).apply { addView(root) })
        refreshCodes()
        refreshRecordings()
    }

    private fun field(hintText: String, numeric: Boolean) = EditText(this).apply {
        hint = hintText
        setSingleLine(true)
        inputType = if (numeric) android.text.InputType.TYPE_CLASS_NUMBER else android.text.InputType.TYPE_CLASS_TEXT
        setTextColor(0xfff0f5fc.toInt())
        setHintTextColor(0xff8da3bf.toInt())
        setPadding(12, 8, 12, 8)
    }

    private fun refreshCodes() {
        codeList.removeAllViews()
        VoiceCommandCodeManager.macros(this).forEach { macro ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(TextView(this).apply {
                text = "\${macro.code} • \${macro.label}\\n\${macro.action}: \${macro.target}"
                textSize = 12f; setTextColor(0xffe4edf9.toInt())
            }, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(Button(this).apply {
                text = "DELETE"
                setOnClickListener { VoiceCommandCodeManager.removeMacro(this@VoiceCodeRecordingActivity, macro.code); refreshCodes() }
            })
            codeList.addView(row)
        }
        if (codeList.childCount == 0) codeList.addView(TextView(this).apply {
            text = "अभी कोई extra code सेव नहीं है।"; setTextColor(0xffa9bbd2.toInt())
        })
    }

    private data class Recording(val name: String, val uri: Uri, val size: Long, val modified: Long)

    private fun refreshRecordings() {
        recordingsContainer.removeAllViews()
        val entries = mutableListOf<Recording>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val projection = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DATE_MODIFIED)
            contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, projection,
                "\${MediaStore.Audio.Media.RELATIVE_PATH}=?",
                arrayOf(Environment.DIRECTORY_MUSIC + "/JARVIS Recordings/"),
                "\${MediaStore.Audio.Media.DATE_MODIFIED} DESC")?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)
                while (cursor.moveToNext()) {
                    val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cursor.getLong(idCol))
                    entries += Recording(cursor.getString(nameCol), uri, cursor.getLong(sizeCol), cursor.getLong(dateCol))
                }
            }
        } else {
            val dir = File(getExternalFilesDir(Environment.DIRECTORY_MUSIC), "JARVIS Recordings")
            dir.listFiles()?.filter { it.isFile && it.extension.equals("m4a", true) }?.forEach {
                entries += Recording(it.name, Uri.fromFile(it), it.length(), it.lastModified() / 1000)
            }
        }
        if (entries.isEmpty()) {
            recordingsContainer.addView(TextView(this).apply {
                text = "अभी कोई recording file नहीं मिली। Recording बंद होने के बाद REFRESH दबाएँ।"
                textSize = 12f; setTextColor(0xffa9bbd2.toInt())
            })
            return
        }
        entries.forEach { entry ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(8, 8, 8, 8) }
            row.addView(TextView(this).apply {
                text = entry.name + "\\n" + DateFormat.getDateTimeInstance().format(Date(entry.modified * 1000)) +
                    " • " + String.format(java.util.Locale.US, "%.1f MB", entry.size / 1048576.0)
                textSize = 11f; setTextColor(0xffe4edf9.toInt())
            })
            val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            controls.addView(Button(this).apply { text = "▶ PLAY"; setOnClickListener { play(entry.uri) } },
                LinearLayout.LayoutParams(0, -2, 1f))
            controls.addView(Button(this).apply {
                text = "DELETE"
                setOnClickListener {
                    AlertDialog.Builder(this@VoiceCodeRecordingActivity).setTitle("Recording delete करें?")
                        .setMessage(entry.name).setNegativeButton("CANCEL", null)
                        .setPositiveButton("DELETE") { _, _ ->
                            stopPlayer()
                            val deleted = if (entry.uri.scheme == "file") File(entry.uri.path.orEmpty()).delete()
                                else contentResolver.delete(entry.uri, null, null) > 0
                            if (deleted) refreshRecordings()
                        }.show()
                }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(controls)
            recordingsContainer.addView(row)
        }
    }

    private fun play(uri: Uri) {
        stopPlayer()
        runCatching {
            player = MediaPlayer().apply {
                setDataSource(this@VoiceCodeRecordingActivity, uri)
                setOnCompletionListener { stopPlayer() }
                prepare()
                start()
            }
            Toast.makeText(this, "Recording चल रही है।", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(this, "Audio file नहीं चल सकी: \${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun stopPlayer() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
    }

    override fun onDestroy() {
        stopPlayer()
        super.onDestroy()
    }
}
