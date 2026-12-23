package com.jarvis.nativeassistant

import android.app.Activity
import android.app.AlertDialog
import android.Manifest
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.provider.Settings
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
    private lateinit var chooseContactsButton: Button
    private lateinit var grantSosButton: Button
    private lateinit var accessibilityButton: Button
    private lateinit var sosNotice: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!JarvisSubscriptionManager.isPremium(this)) { startActivity(Intent(this, JarvisSubscriptionActivity::class.java)); finish(); return }
        val recordingsOnly = intent.getBooleanExtra("show_recordings", false)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 16, 16, 20)
            setBackgroundColor(0xff07101f.toInt())
        }
        root.addView(TextView(this).apply {
            text = if (recordingsOnly) "J.A.R.V.I.S • RECORDINGS" else "J.A.R.V.I.S • VOICE CODES"
            textSize = 19f
            setTextColor(0xffe8f3ff.toInt())
        })
        root.addView(TextView(this).apply {
            text = "हर code अलग command चलाएगा। Emergency code में setup के दौरान contacts और Android permissions चुनें; trigger पर हर बार confirmation नहीं माँगी जाएगी।"
            textSize = 12f
            setTextColor(0xffa9bbd2.toInt())
            setPadding(0, 8, 0, 12)
        })
        if (!recordingsOnly) {
        root.addView(TextView(this).apply { text = "ADD A NEW VOICE CODE  +"; setTextColor(0xff63d7ee.toInt()) })
        code = field("Code (2–8 digits)", true)
        label = field("Command name, e.g. Call Home", false)
        root.addView(code)
        root.addView(label)
        action = Spinner(this).apply {
            adapter = ArrayAdapter(this@VoiceCodeRecordingActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Call saved number (direct)", "Open app by package name", "Start audio recording", "Emergency WhatsApp + current location", "Play music library", "Play song by name"))
        }
        root.addView(action)
        target = field("Phone number (+91...) or app package (com.whatsapp)", false)
        root.addView(target)
        chooseContactsButton = Button(this).apply {
            text = "CHOOSE WHATSAPP CONTACTS"
            visibility = android.view.View.GONE
            setOnClickListener { chooseEmergencyContacts() }
        }
        root.addView(chooseContactsButton)
        grantSosButton = Button(this).apply {
            text = "ALLOW BACKGROUND LOCATION"
            visibility = android.view.View.GONE
            setOnClickListener { requestEmergencyPermissions() }
        }
        root.addView(grantSosButton)
        accessibilityButton = Button(this).apply {
            text = "ENABLE JARVIS WHATSAPP SEND PERMISSION"
            visibility = android.view.View.GONE
            setOnClickListener { startActivity(android.content.Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        root.addView(accessibilityButton)
        sosNotice = TextView(this).apply {
            text = "JARVIS फोन में मौजूद WhatsApp या WhatsApp Business को खुद पहचानकर chat खोलेगा और Accessibility permission से Send दबाएगा। दोनों install हों तो हाल में इस्तेमाल किया ऐप चुनेगा। फोन unlocked और screen खुली रहनी चाहिए। एक current Google Maps location pin भेजा जाएगा।"
            textSize = 11f
            setTextColor(0xffffcc80.toInt())
            visibility = android.view.View.GONE
            setPadding(0, 6, 0, 8)
        }
        root.addView(sosNotice)
        action.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                target.hint = when (position) {
                    0 -> "Phone number, e.g. +919876543210"
                    1 -> "Installed app package, e.g. com.whatsapp"
                    2 -> "No value needed for recording"
                    3 -> "Selected WhatsApp numbers (country code सहित)"
                    4 -> "Music library name, e.g. Happy"
                    else -> "Exact or partial saved song title"
                }
                target.isEnabled = position != 2
                chooseContactsButton.visibility = if (position == 3) android.view.View.VISIBLE else android.view.View.GONE
                grantSosButton.visibility = if (position == 3) android.view.View.VISIBLE else android.view.View.GONE
                sosNotice.visibility = if (position == 3) android.view.View.VISIBLE else android.view.View.GONE
                accessibilityButton.visibility = if (position == 3) android.view.View.VISIBLE else android.view.View.GONE
                if (position == 3) {
                    if (code.text.isNullOrBlank()) code.setText("115")
                    if (label.text.isNullOrBlank()) label.setText("Emergency Call")
                }
            }
        }
        root.addView(Button(this).apply {
            text = "SAVE VOICE CODE"
            setOnClickListener {
                val actionKey = when (action.selectedItemPosition) {
                    0 -> "call_number"
                    1 -> "open_app"
                    2 -> "start_recording"
                    3 -> "emergency_whatsapp"
                    4 -> "play_music_library"
                    else -> "play_song"
                }
                if (actionKey == "call_number" &&
                    checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(Manifest.permission.CALL_PHONE), REQUEST_CALL_PERMISSION)
                    Toast.makeText(this@VoiceCodeRecordingActivity,
                        "Phone permission setup के लिए Allow करें, फिर SAVE VOICE CODE दबाएँ।",
                        Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                if (actionKey == "emergency_whatsapp" && !EmergencySos.hasRequiredPermissions(this@VoiceCodeRecordingActivity)) {
                    Toast.makeText(this@VoiceCodeRecordingActivity, "पहले Background Location permission Allow करें।", Toast.LENGTH_LONG).show()
                    requestEmergencyPermissions()
                    return@setOnClickListener
                }
                if (actionKey == "emergency_whatsapp" &&
                    !JarvisScreenAutomationService.isAccessibilityEnabled(this@VoiceCodeRecordingActivity)) {
                    AlertDialog.Builder(this@VoiceCodeRecordingActivity)
                        .setTitle("Allow JARVIS to send WhatsApp emergency alerts")
                        .setMessage("Android Settings > Accessibility में JARVIS Screen Control को ON करें। इसके बाद JARVIS फोन में मौजूद WhatsApp/WhatsApp Business में Send button दबा सकेगा।")
                        .setNegativeButton("CANCEL", null)
                        .setPositiveButton("OPEN SETTINGS") { _, _ ->
                            startActivity(android.content.Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        }
                        .show()
                    return@setOnClickListener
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
        }
        if (!recordingsOnly) {
            val focusAction = intent.getIntExtra("focus_action", -1)
            if (focusAction in 0..5) action.setSelection(focusAction)
        }
        if (recordingsOnly) {
        root.addView(Button(this).apply {
            text = "STOP ACTIVE RECORDING"
            setOnClickListener {
                startService(android.content.Intent(this@VoiceCodeRecordingActivity, JarvisService::class.java)
                    .setAction(JarvisService.ACTION_STOP_RECORDING))
                Toast.makeText(this@VoiceCodeRecordingActivity, "Recording stop request भेज दी।", Toast.LENGTH_SHORT).show()
            }
        })
        root.addView(TextView(this).apply {
            text = "RECORDING LIBRARY • MUSIC/JARVIS RECORDINGS"
            setTextColor(0xff63d7ee.toInt()); setPadding(0, 18, 0, 6)
        })
        root.addView(Button(this).apply { text = "REFRESH RECORDINGS"; setOnClickListener { refreshRecordings() } })
        recordingsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(recordingsContainer)
        root.addView(Button(this).apply { text = "STOP PLAYBACK"; setOnClickListener { stopPlayer() } })
        }
        root.addView(Button(this).apply { text = "BACK"; setOnClickListener { finish() } })
        JarvisUi.styleTree(root)
        setContentView(ScrollView(this).apply { addView(root) })
        if (recordingsOnly) refreshRecordings() else refreshCodes()
    }

    private fun requestEmergencyPermissions() {
        val required = arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        val missing = required.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), REQUEST_SOS_PERMISSIONS)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            AlertDialog.Builder(this)
                .setTitle("Allow background location for WhatsApp Emergency")
                .setMessage("JARVIS Voice Core background में चलता है। WhatsApp Emergency alert में location लेने के लिए Android App permissions में Location को 'Allow all the time' चुनें।")
                .setNegativeButton("CANCEL", null)
                .setPositiveButton("OPEN APP SETTINGS") { _, _ ->
                    startActivity(android.content.Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                }.show()
            return
        }
        Toast.makeText(this, "Background location तैयार है। अब WhatsApp emergency code save करें।", Toast.LENGTH_LONG).show()
    }

    private fun chooseEmergencyContacts() {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQUEST_CONTACTS)
            return
        }
        val names = mutableListOf<String>()
        val numbers = mutableListOf<String>()
        val seen = linkedSetOf<String>()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection, null, null,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC"
        )?.use { cursor ->
            val nameColumn = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numberColumn = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext() && names.size < 100) {
                val name = cursor.getString(nameColumn).orEmpty().ifBlank { "Unnamed contact" }
                val number = cursor.getString(numberColumn).orEmpty().trim()
                val normalized = number.filter { it.isDigit() || it == '+' }
                if (normalized.matches(Regex("\\+?\\d{7,15}")) && seen.add(normalized)) {
                    names.add("$name • $number")
                    numbers.add(number)
                }
            }
        }
        if (numbers.isEmpty()) {
            Toast.makeText(this, "कोई valid phone contact नहीं मिला।", Toast.LENGTH_LONG).show()
            return
        }
        val selected = linkedSetOf<Int>()
        val dialog = AlertDialog.Builder(this).setTitle("Emergency contacts (maximum 5)")
            .setMultiChoiceItems(names.toTypedArray(), BooleanArray(names.size)) { listDialog, index, checked ->
                val list = (listDialog as AlertDialog).listView
                if (checked && selected.size >= 5) {
                    list.setItemChecked(index, false)
                    Toast.makeText(this, "अधिकतम 5 contacts चुनें।", Toast.LENGTH_SHORT).show()
                } else if (checked) selected.add(index) else selected.remove(index)
            }
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("USE SELECTED") { _, _ ->
                target.setText(selected.map { numbers[it] }.joinToString(", "))
            }.create()
        dialog.show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            REQUEST_CONTACTS -> if (checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
                chooseEmergencyContacts()
            } else {
                Toast.makeText(this, "Contacts permission नहीं मिली।", Toast.LENGTH_LONG).show()
            }
            REQUEST_SOS_PERMISSIONS -> {
                val ready = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                    checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                if (ready) requestEmergencyPermissions()
                else Toast.makeText(this, "WhatsApp emergency alert के लिए Background Location permission जरूरी है।", Toast.LENGTH_LONG).show()
            }
            REQUEST_CALL_PERMISSION -> {
                Toast.makeText(this,
                    if (checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED)
                        "Phone permission मिल गई। अब SAVE VOICE CODE दबाएँ।"
                    else "Phone permission नहीं मिली। Direct call code काम नहीं करेगा।",
                    Toast.LENGTH_LONG).show()
            }
        }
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
                text = "${macro.code} • ${macro.label}\n${macro.action}: ${macro.target}"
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
            try {
                val selection = "${MediaStore.Audio.Media.RELATIVE_PATH}=?"
                val sortOrder = "${MediaStore.Audio.Media.DATE_MODIFIED} DESC"
                contentResolver.query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    projection,
                    selection,
                    arrayOf(Environment.DIRECTORY_MUSIC + "/JARVIS Recordings/"),
                    sortOrder
                )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)
                    while (cursor.moveToNext()) {
                        val uri = ContentUris.withAppendedId(
                            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cursor.getLong(idCol)
                        )
                        entries += Recording(cursor.getString(nameCol), uri, cursor.getLong(sizeCol), cursor.getLong(dateCol))
                    }
                }
            } catch (error: Exception) {
                android.util.Log.e("VoiceCodeRecording", "MediaStore recording query failed", error)
                recordingsContainer.addView(TextView(this).apply {
                    text = "Recording Library नहीं खुल पाई: ${error.message ?: "MediaStore error"}"
                    textSize = 12f
                    setTextColor(0xffffb4a9.toInt())
                })
                return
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

    companion object {
        private const val REQUEST_CONTACTS = 8401
        private const val REQUEST_SOS_PERMISSIONS = 8402
        private const val REQUEST_CALL_PERMISSION = 8403
    }
}
