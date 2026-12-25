package com.jarvis.nativeassistant

import android.Manifest
import android.app.Activity
import android.app.TimePickerDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.provider.OpenableColumns
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ArrayAdapter
import android.widget.AdapterView
import android.widget.CheckBox
import android.widget.Spinner
import android.widget.SeekBar
import android.widget.EditText
import android.widget.FrameLayout
import android.text.InputType
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.widget.LinearLayout
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.widget.PopupMenu
import java.util.Locale
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import org.json.JSONArray

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var detail: TextView
    private lateinit var orb: VoiceOrbView
    private lateinit var micButton: TextView
    private var testTts: TextToSpeech? = null
    private var voiceSettingsTts: TextToSpeech? = null
    private var alarmListContainer: LinearLayout? = null
    private var receiverRegistered = false
    private var serviceActive = false
    private lateinit var pageHost: FrameLayout
    private lateinit var bottomNav: LinearLayout
    private val navItems = mutableListOf<View>()
    private val pageViews = mutableMapOf<Int, View>()
    private var activePage = 0
    private var subScreenOpen = false
    private var notificationAccessStatus: TextView? = null
    private var permissionCenterStatus: TextView? = null
    private var pendingNotificationAudioPackage: String? = null
    private var notificationAudioPreviewPlayer: MediaPlayer? = null
    private var welcomePlayer: MediaPlayer? = null
    private var lockedPromptPlayer: MediaPlayer? = null
    private var pendingQuickCommand: String? = null
    private var lastKnownAccountState: String? = null

    private fun inferOrbModeFromStatus(state: String): String {
        return when {
            state.contains("बोल रहा") || state.contains("TTS playback") -> "SPEAKING"
            state.contains("सुन रहा") || state.contains("सक्रिय") || state.contains("Listening") -> "LISTENING"
            state.contains("समझ") || state.contains("जवाब दे रहा") || state.contains("Command मिल गई") ||
                state.contains("Research") || state.contains("research") || state.contains("लोड हो रहा") -> "THINKING"
            state.contains("बंद") || state.contains("त्रुटि") -> "IDLE"
            else -> "IDLE"
        }
    }

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                JarvisService.ACTION_VISUAL -> {
                    orb.setVisualState(
                        intent.getStringExtra(JarvisService.EXTRA_VISUAL_MODE) ?: "IDLE",
                        intent.getFloatExtra(JarvisService.EXTRA_VISUAL_LEVEL, 0f)
                    )
                    return
                }
                JarvisService.ACTION_STATUS -> Unit
                else -> return
            }
            val state = intent.getStringExtra(JarvisService.EXTRA_STATUS) ?: "स्थिति उपलब्ध नहीं"
            status.text = state
            detail.text = intent.getStringExtra(JarvisService.EXTRA_DETAIL) ?: ""
            serviceActive = JarvisService.isRunningInCurrentProcess()
            orb.setVisualState(inferOrbModeFromStatus(state), 0f)
            micButton.text = if (serviceActive) "■" else "🎙"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!JarvisAccountManager.isSignedIn(this)) {
            val login = Intent(this, JarvisGoogleLoginActivity::class.java)
                .putExtra(JarvisGoogleLoginActivity.EXTRA_FORCE_LOGIN, true)
            if (intent?.getBooleanExtra(EXTRA_AUTO_START_VOICE_FROM_ALARM, false) == true) {
                login.putExtra(EXTRA_AUTO_START_VOICE_FROM_ALARM, true)
            }
            startActivity(login)
            finish()
            return
        }
        // Clear stale service status left behind if Android killed the previous process.
        if (!JarvisService.isRunningInCurrentProcess()) {
            getSharedPreferences(JarvisService.PREFS, MODE_PRIVATE).edit()
                .putBoolean(JarvisService.PREF_RUNNING, false).apply()
        }
        window.statusBarColor = Color.rgb(2, 7, 17)
        window.navigationBarColor = Color.rgb(2, 7, 17)
        window.decorView.systemUiVisibility = 0

        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(2, 7, 17))
            clipToPadding = false
        }
        pageHost = FrameLayout(this)
        shell.addView(pageHost, LinearLayout.LayoutParams(-1, 0, 1f))

        bottomNav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(7), dp(5), dp(7), dp(5))
            background = rounded(Color.rgb(5, 17, 33), dp(24), Color.rgb(22, 119, 157), dp(1))
        }
        shell.addView(bottomNav, LinearLayout.LayoutParams(-1, dp(76)).apply {
            leftMargin = dp(18)
            rightMargin = dp(18)
            topMargin = dp(5)
            bottomMargin = dp(6)
        })
        setContentView(shell)
        setupBottomNavigation()
        showPage(0)
        playWelcomeVoiceOnce()
        if (intent?.getBooleanExtra(EXTRA_AUTO_START_VOICE_FROM_ALARM, false) == true) {
            window.decorView.post { requestPermissionsAndStart() }
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent?.getBooleanExtra(EXTRA_AUTO_START_VOICE_FROM_ALARM, false) == true) {
            window.decorView.post { requestPermissionsAndStart() }
        }
    }

    private fun setupBottomNavigation() {
        bottomNav.removeAllViews()
        navItems.clear()
        val premium = JarvisSubscriptionManager.isPremium(this)
        val items = listOf(
            Triple("⌂", "Home", 0),
            Triple("▦", "Tools", 1),
            Triple("≋", "Assistant", 2),
            Triple("◇", "Memory", 3),
            Triple("♧", "Apps Notification", 4),
            Triple("⚙", "Settings", 5)
        )
        items.forEach { (icon, label, index) ->
            val item = column().apply {
                gravity = Gravity.CENTER
                setPadding(dp(2), dp(4), dp(2), dp(4))
                background = rounded(Color.TRANSPARENT, dp(13), Color.TRANSPARENT, 0)
                setOnClickListener { showPage(index) }
                isClickable = true
                isFocusable = true
            }
            val iconHolder = FrameLayout(this)
            iconHolder.addView(text(icon, 22f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER
            }, FrameLayout.LayoutParams(-1, -1))
            if (index in 1..4 && !premium) {
                val lock = text("🔒", 8f, Color.rgb(255, 202, 40), true).apply {
                    gravity = Gravity.CENTER
                    setShadowLayer(dp(3).toFloat(), 0f, 0f, Color.rgb(255, 177, 0))
                }
                iconHolder.addView(lock, FrameLayout.LayoutParams(dp(14), dp(14), Gravity.TOP or Gravity.END).apply {
                    topMargin = dp(0)
                    rightMargin = dp(0)
                })
            }
            item.addView(iconHolder, LinearLayout.LayoutParams(dp(32), dp(28)))
            item.addView(text(label, if (label == "Apps Notification") 7.4f else 9.5f,
                Color.rgb(158, 177, 200), true).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(0, dp(2), 0, 0)
            })
            navItems.add(item)
            bottomNav.addView(item, LinearLayout.LayoutParams(0, -1, 1f))
        }
    }

    private fun showPage(index: Int) {
        val requestedPage = index.coerceIn(0, 5)
        if (requestedPage in 1..4 && !requirePremium()) return
        activePage = requestedPage
        subScreenOpen = false
        bottomNav.visibility = View.VISIBLE
        pageHost.removeAllViews()
        val page = pageViews.getOrPut(activePage) {
            when (activePage) {
                0 -> homePage()
                1 -> toolsHubPage()
                2 -> assistantHubPage()
                3 -> memoryPage()
                4 -> appsNotificationPage()
                else -> settingsPage()
            }
        }
        pageHost.addView(page, FrameLayout.LayoutParams(-1, -1))
        navItems.forEachIndexed { i, view ->
            view.background = rounded(
                if (i == activePage) Color.rgb(17, 54, 76) else Color.TRANSPARENT,
                dp(13),
                if (i == activePage) Color.rgb(42, 151, 180) else Color.TRANSPARENT,
                if (i == activePage) dp(1) else 0
            )
            val item = view as LinearLayout
            (item.getChildAt(0) as? TextView)?.setTextColor(if (i == activePage) Color.rgb(73, 224, 243) else Color.WHITE)
            (item.getChildAt(1) as? TextView)?.setTextColor(if (i == activePage) Color.WHITE else Color.rgb(158, 177, 200))
        }
    }

    private fun premiumGatePage(): View = page(
        "PREMIUM LOCKED",
        "J.A.R.V.I.S की पूरी ताकत इस्तेमाल करने के लिए Premium चुनें।"
    ) { body ->
        body.addView(text(
            "Voice Core, Torch, Tools, Assistant, Memory और बाकी advanced features Premium subscription के बाद खुलेंगे।",
            13f, Color.rgb(177, 195, 216), false
        ), marginParams(bottom = 14))
        body.addView(actionButton("VIEW PREMIUM PLANS", true) {
            startActivity(Intent(this, JarvisSubscriptionActivity::class.java))
        }, marginParams(bottom = 9))
        body.addView(actionButton("OPEN APPS NOTIFICATION SETUP", false) {
            showPage(4)
        })
    }

    private fun playWelcomeVoiceOnce() {
        val prefs = getSharedPreferences("jarvis_first_run_audio", MODE_PRIVATE)
        if (prefs.getBoolean("welcome_voice_played", false)) return
        val audioResource = resources.getIdentifier("jarvis_welcome", "raw", packageName)
        if (audioResource == 0) return
        val player = runCatching { MediaPlayer.create(this, audioResource) }.getOrNull() ?: return
        welcomePlayer?.release()
        welcomePlayer = player
        prefs.edit().putBoolean("welcome_voice_played", true).apply()
        player.setOnCompletionListener { completed ->
            runCatching { completed.release() }
            if (welcomePlayer === completed) welcomePlayer = null
        }
        player.setOnErrorListener { failed, _, _ ->
            runCatching { failed.release() }
            if (welcomePlayer === failed) welcomePlayer = null
            true
        }
        player.start()
    }

    private fun playPremiumLockedPrompt() {
        val audioResource = resources.getIdentifier("jarvis_premium_locked", "raw", packageName)
        if (audioResource == 0) return
        val player = runCatching { MediaPlayer.create(this, audioResource) }.getOrNull() ?: return
        lockedPromptPlayer?.let { runCatching { it.stop() }; runCatching { it.release() } }
        lockedPromptPlayer = player
        player.setOnCompletionListener { completed ->
            runCatching { completed.release() }
            if (lockedPromptPlayer === completed) lockedPromptPlayer = null
        }
        player.setOnErrorListener { failed, _, _ ->
            runCatching { failed.release() }
            if (lockedPromptPlayer === failed) lockedPromptPlayer = null
            true
        }
        player.start()
    }

    private fun requirePremium(): Boolean {
        if (!JarvisAccountManager.isSignedIn(this)) {
            startActivity(Intent(this, JarvisGoogleLoginActivity::class.java))
            return false
        }
        if (JarvisSubscriptionManager.isPremium(this)) return true
        startActivity(Intent(this, JarvisSubscriptionActivity::class.java))
        return false
    }

    private fun notificationAccessGuideCard(): View {
        val card = column().apply {
            background = rounded(Color.rgb(7, 18, 34), dp(16), Color.rgb(31, 126, 159), dp(1))
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        card.addView(sectionTitle("HOW TO ENABLE NOTIFICATION ACCESS"))
        card.addView(text(
            "तीन steps follow करें: Restricted settings Allow करें, J.A.R.V.I.S चुनें और Notification access ON करें।",
            11f, Color.rgb(158, 177, 200), false
        ), marginParams(bottom = 8))
        val guide = ImageView(this).apply {
            setImageResource(R.drawable.notification_access_guide)
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            contentDescription = "JARVIS notification access three-step setup guide"
        }
        val guideWidth = minOf(dp(350), resources.displayMetrics.widthPixels - dp(72)).coerceAtLeast(dp(180))
        val guideHeight = (guideWidth * 744f / 420f).toInt()
        card.addView(guide, LinearLayout.LayoutParams(guideWidth, guideHeight).apply {
            gravity = android.view.Gravity.CENTER_HORIZONTAL
        })
        return card
    }

    private fun refreshSubscriptionFromServer() {
        val endpoint = JarvisAiSettings.endpoint(this)
        val sessionToken = JarvisAccountManager.sessionToken(this)
        if (sessionToken.isBlank()) {
            JarvisSubscriptionManager.clear(this)
            return
        }
        if (endpoint.isBlank()) return
        Thread {
            val result = runCatching {
                JarvisSubscriptionApi.status(endpoint, sessionToken)
            }.getOrNull() ?: return@Thread
            runOnUiThread {
                val wasPremium = JarvisSubscriptionManager.isPremium(this)
                JarvisSubscriptionManager.applyServerStatus(this, result)
                val isPremium = JarvisSubscriptionManager.isPremium(this)
                if (wasPremium != isPremium) {
                    pageViews.clear()
                    setupBottomNavigation()
                    val destination = if (!isPremium && activePage in 1..4) 0 else activePage
                    showPage(destination)
                }
            }
        }.start()
    }

    private fun openSubScreen(title: String, subtitle: String, build: (LinearLayout) -> Unit) {
        // Keep configuration screens reachable; Premium checks remain on protected actions.
        subScreenOpen = true
        bottomNav.visibility = View.GONE
        pageHost.removeAllViews()
        val screen = page(title, subtitle) { body ->
            body.addView(actionButton("← BACK", false) { showPage(activePage) }, marginParams(bottom = 12))
            build(body)
        }
        pageHost.addView(screen, FrameLayout.LayoutParams(-1, -1))
    }

    private fun settingRowView(title: String, subtitle: String, onClick: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(12), dp(12))
            background = rounded(Color.rgb(15, 27, 49), dp(15), Color.rgb(31, 75, 105), dp(1))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        val words = column()
        words.addView(text(title, 14f, Color.WHITE, true))
        words.addView(text(subtitle, 11f, Color.rgb(158, 177, 200), false), marginParams(top = 3))
        row.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(text("›", 24f, Color.rgb(74, 199, 224), true))
        return row
    }

    private fun moduleToggleRow(title: String, key: String, defaultValue: Boolean): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = rounded(Color.rgb(15, 27, 49), dp(13), Color.rgb(31, 75, 105), dp(1))
        }
        row.addView(text(title, 13f, Color.WHITE, true), LinearLayout.LayoutParams(0, -2, 1f))
        val flags = getSharedPreferences("jarvis_feature_flags", MODE_PRIVATE)
        row.addView(CheckBox(this).apply {
            isChecked = flags.getBoolean(key, defaultValue)
            setOnCheckedChangeListener { _, checked -> flags.edit().putBoolean(key, checked).apply() }
            contentDescription = "$title module"
            minimumHeight = dp(48)
            minimumWidth = dp(48)
        })
        return row
    }

    private fun toolTile(title: String, subtitle: String, prefKey: String, defaultValue: Boolean, section: String): View {
        val tile = column().apply {
            background = rounded(Color.rgb(15, 27, 49), dp(16), Color.rgb(31, 75, 105), dp(1))
            setPadding(dp(12), dp(11), dp(12), dp(12))
        }
        tile.addView(text(title, 14f, Color.WHITE, true))
        tile.addView(text(subtitle, 11f, Color.rgb(158, 177, 200), false), marginParams(top = 4, bottom = 5))
        val flags = getSharedPreferences("jarvis_feature_flags", MODE_PRIVATE)
        val toggle = CheckBox(this).apply {
            text = "MODULE ON"
            textSize = 11f
            setTextColor(Color.rgb(190, 212, 226))
            isChecked = flags.getBoolean(prefKey, defaultValue)
            minimumHeight = dp(48)
            setOnCheckedChangeListener { _, checked -> flags.edit().putBoolean(prefKey, checked).apply() }
        }
        tile.addView(toggle)
        tile.addView(actionButton("OPEN", false) { openToolSection(section) }, marginParams(top = 3))
        return tile
    }

    private fun openToolSection(section: String) {
        if (section == "memory") {
            openSubScreen("MEMORY", "AI memory behaviour और long-term memory।") { content ->
                content.addView(aiMemoryCard(), marginParams(bottom = 12))
                content.addView(actionButton("OPEN LONG-TERM MEMORY", false) {
                    openFeatureSection("memory")
                })
            }
        } else {
            openFeatureSection(section)
        }
    }

    private fun openFeatureSection(section: String) {
        if (!requirePremium()) return
        startActivity(Intent(this, JarvisFeatureCenterActivity::class.java).putExtra("feature_section", section))
    }

    private fun setupHealthBadge(): View {
        val missing = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) missing.add("Microphone")
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) missing.add("Notifications")
        if (!hasNotificationAccess()) missing.add("Notification access")
        val badge = text(
            if (missing.isEmpty()) "✓ SETUP READY" else "${missing.size} SETUP ITEMS NEED ATTENTION  →",
            11f, Color.rgb(74, 199, 224), true
        ).apply {
            gravity = Gravity.CENTER
            setPadding(dp(13), dp(10), dp(13), dp(10))
            background = rounded(Color.rgb(11, 27, 41), dp(13), Color.rgb(42, 113, 138), dp(1))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                openSubScreen("PERMISSIONS & DIAGNOSTICS", "Android permissions का एकमात्र setup center।") { content ->
                    content.addView(permissionCenterCard(), marginParams(bottom = 12))
                    content.addView(actionButton("TEST SPEAKER", false) { testSpeaker() }, marginParams(bottom = 7))
                    content.addView(actionButton("ALLOW BACKGROUND RUNNING", false) { requestBackgroundAllowance() })
                }
            }
        }
        return badge
    }

    private fun timeHubPage(): View = page(
        "समय",
        "Alarms, task timers और saved reminders।"
    ) { body ->
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val content = column()
        lateinit var selectTab: (Int) -> Unit
        selectTab = { selected ->
            tabs.removeAllViews()
            listOf("Alarms", "Timers & Tasks", "Reminders").forEachIndexed { index, label ->
                tabs.addView(actionButton(label, selected == index) { selectTab(index) },
                    LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                        if (index > 0) marginStart = dp(3)
                        if (index < 2) marginEnd = dp(3)
                    })
            }
            content.removeAllViews()
            when (selected) {
                0 -> {
                    content.addView(alarmPlannerCard(), marginParams(top = 10))
                    content.addView(text("System Clock, JARVIS Voice Note और Audio + Text alarms यहाँ manage करें।",
                        12f, Color.rgb(158, 177, 200), false), marginParams(top = 8))
                }
                1 -> {
                    content.addView(taskPlannerCard(), marginParams(top = 10))
                    content.addView(text("Countdown, task duration और completion audio settings यहाँ मिलेंगी।",
                        12f, Color.rgb(158, 177, 200), false), marginParams(top = 8))
                }
                else -> {
                    val reminders = JarvisFeatureStore(this).pendingReminders()
                    if (reminders.isEmpty()) {
                        content.addView(text("अभी कोई reminder नहीं है।",
                            13f, Color.rgb(158, 177, 200), false), marginParams(top = 14))
                    } else {
                        reminders.forEach { reminder ->
                            val title = reminder.second.first
                            val at = reminder.second.second
                            val row = column().apply {
                                background = rounded(Color.rgb(15, 27, 49), dp(13), Color.rgb(31, 75, 105), dp(1))
                                setPadding(dp(12), dp(10), dp(12), dp(10))
                            }
                            row.addView(text(title, 13f, Color.WHITE, true))
                            row.addView(text(SimpleDateFormat("EEE, dd MMM • hh:mm a", Locale.getDefault()).format(Date(at)),
                                11f, Color.rgb(158, 177, 200), false), marginParams(top = 4))
                            content.addView(row, marginParams(top = 7))
                        }
                    }
                }
            }
        }
        body.addView(tabs)
        body.addView(content, marginParams(top = 5))
        selectTab(0)
    }

    private fun toolsHubPage(): View = page(
        "Tools",
        "अपने tools, alarms और timers एक जगह खोलें।"
    ) { body ->
        body.addView(settingRowView("Alarm Center", "System, Voice और Audio alarm सेट करें") {
            startActivity(Intent(this, AlarmCenterActivity::class.java))
        }, marginParams(bottom = 8))
        body.addView(settingRowView("Tasks & Timers", "Timer, named task और countdown सेट करें") {
            startActivity(Intent(this, TaskCenterActivity::class.java))
        }, marginParams(bottom = 12))
        body.addView(toolTile("Memory", "Long-term memory और AI behaviour", "memory_enabled", true, "memory"), marginParams(bottom = 9))
        body.addView(toolTile("Expenses", "खर्च, category budgets और CSV export", "expenses_enabled", true, "expenses"), marginParams(bottom = 9))
        body.addView(toolTile("Documents", "PDF / TXT library और document Q&A", "documents_enabled", true, "documents"), marginParams(bottom = 9))
        body.addView(toolTile("Screen Understanding", "स्क्रीन को user consent के साथ समझें", "screen_enabled", true, "screen"), marginParams(bottom = 9))
        body.addView(toolTile("Focus", "App usage limits और focus nudges", "focus_enabled", false, "focus"), marginParams(bottom = 9))
        body.addView(toolTile("Plugins & Accounts", "Spotify, YouTube, Drive, Notion और sync", "plugins_enabled", false, "plugins"), marginParams(bottom = 9))
        val music = column().apply {
            background = rounded(Color.rgb(15, 27, 49), dp(16), Color.rgb(31, 75, 105), dp(1))
            setPadding(dp(12), dp(11), dp(12), dp(12))
        }
        music.addView(text("Music & Recordings", 14f, Color.WHITE, true))
        music.addView(text("Playlists, downloaded audio और five-minute recording files।", 11f, Color.rgb(158, 177, 200), false), marginParams(top = 4, bottom = 8))
        music.addView(actionButton("OPEN MUSIC LIBRARY", false) {
            startActivity(Intent(this, MusicLibraryActivity::class.java))
        }, marginParams(bottom = 6))
        music.addView(actionButton("OPEN RECORDINGS", false) {
            openVoiceCodes(recordingsOnly = true)
        })
        body.addView(music)
    }

    private fun assistantHubPage(): View = page(
        "Assistant",
        "Voice Codes, Emergency SOS, hands-free calling और screen controls।"
    ) { body ->
        body.addView(settingRowView("Voice Codes", "Command code बनाएं और manage करें") {
            openVoiceCodes()
        }, marginParams(bottom = 9))
        body.addView(settingRowView("Emergency • WhatsApp SOS", "Trusted contacts और emergency message setup") {
            openVoiceCodes(focusAction = 3)
        }, marginParams(bottom = 9))
        body.addView(settingRowView("Hands-free Calling", "Saved contacts पर voice-call controls") {
            openSubScreen("CALLING", "Hands-free contact calling setup।") { content ->
                content.addView(phoneCallingCard())
            }
        }, marginParams(bottom = 9))
        body.addView(settingRowView("Device Shortcuts", "Wi-Fi, Bluetooth, display, sound और अन्य system settings") {
            openSubScreen("DEVICE SHORTCUTS", "Android system settings shortcuts।") { content ->
                content.addView(powerActionsCard())
            }
        })
    }

    private fun memoryPage(): View = page(
        "Memory",
        "J.A.R.V.I.S की saved preferences और long-term memory।"
    ) { body ->
        body.addView(aiMemoryCard(), marginParams(bottom = 10))
        body.addView(settingRowView("Long-term Memory", "Saved facts, search और memory management") {
            openFeatureSection("memory")
        })
    }

    private fun appsNotificationPage(): View = page(
        "Apps Notification",
        "Notification announcements और हर app के लिए custom audio।"
    ) { body ->
        body.addView(notificationAnnouncementsCard(), marginParams(bottom = 12))
        body.addView(appStoreEntryCard(), marginParams(bottom = 12))
        body.addView(sectionTitle("APP UPDATES"), marginParams(bottom = 5))
        body.addView(text(
            "JARVIS official GitHub release की जाँच कर सकता है। Update मिले तो Android installer से install करें।",
            11f, Color.rgb(158, 177, 200), false
        ), marginParams(bottom = 7))
        body.addView(actionButton("CHECK FOR UPDATES NOW", false) {
            JarvisUpdateManager.checkForUpdates(this@MainActivity, force = true)
        }, marginParams(bottom = 12))
        body.addView(notificationAccessGuideCard())
    }

    private fun openVoiceCodes(focusAction: Int? = null, recordingsOnly: Boolean = false) {
        if (!requirePremium()) return
        val launch = Intent(this, VoiceCodeRecordingActivity::class.java)
        if (focusAction != null) launch.putExtra("focus_action", focusAction)
        if (recordingsOnly) launch.putExtra("show_recordings", true)
        startActivity(launch)
    }

        private fun page(title: String, subtitle: String, build: (LinearLayout) -> Unit): View {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
        }
        val body = column().apply {
            setPadding(dp(18), dp(14), dp(18), dp(24))
        }
        body.addView(text(title, 23f, Color.WHITE, true))
        body.addView(text(subtitle, 12f, Color.rgb(158, 177, 200), false), marginParams(top = 4, bottom = 14))
        build(body)
        scroll.addView(body)
        return scroll
    }

    private fun homePage(): View =
        if (JarvisSubscriptionManager.isPremium(this)) assistantHomePage() else premiumRequiredHomePage()

    private fun premiumRequiredHomePage(): View {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setBackgroundColor(Color.rgb(1, 6, 16))
        }
        val body = column().apply {
            setPadding(dp(14), dp(7), dp(14), dp(12))
            setBackgroundColor(Color.rgb(1, 6, 16))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val menu = homeIconButton("☰") { showHomeMenu(header) }
        header.addView(menu, LinearLayout.LayoutParams(dp(43), dp(43)))
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        brand.addView(JarvisLogoView(this), LinearLayout.LayoutParams(dp(39), dp(39)))
        val words = column()
        words.addView(text("J.A.R.V.I.S", 22f, Color.WHITE, true))
        words.addView(text("PERSONAL AI ASSISTANT", 8f, Color.rgb(0, 218, 235), true))
        brand.addView(words, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(5) })
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f).apply {
            gravity = Gravity.CENTER
        })
        val notify = homeIconButton("♧") { showPage(4) }
        header.addView(notify, LinearLayout.LayoutParams(dp(43), dp(43)))
        body.addView(header)

        val orbStage = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }
        orb = VoiceOrbView(this)
        orb.setVisualState("IDLE", 0f)
        orbStage.addView(orb, FrameLayout.LayoutParams(-1, -1))
        body.addView(orbStage, LinearLayout.LayoutParams(-1, dp(208)).apply {
            topMargin = dp(0)
        })

        body.addView(text("🔒", 26f, Color.rgb(255, 204, 35), true).apply {
            gravity = Gravity.CENTER
            setShadowLayer(dp(8).toFloat(), 0f, 0f, Color.rgb(255, 178, 0))
        }, marginParams(top = 0, bottom = 0))
        body.addView(text("Premium Required", 24f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
        }, marginParams(top = 0, bottom = 2))
        body.addView(text(
            "Subscribe to unlock J.A.R.V.I.S and use voice commands",
            11.5f, Color.rgb(228, 238, 250), false
        ).apply {
            gravity = Gravity.CENTER
            maxLines = 2
        }, marginParams(bottom = 6))

        val micStage = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }
        micStage.addView(HomeWaveformView(this), FrameLayout.LayoutParams(-1, dp(55), Gravity.CENTER))
        micButton = TextView(this).apply {
            text = "🎙"
            textSize = 34f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(162, 183, 201))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(4, 16, 31))
                setStroke(dp(2), Color.rgb(110, 195, 224))
            }
            elevation = dp(6).toFloat()
            contentDescription = "Premium locked microphone"
            isClickable = true
            isFocusable = true
            setOnClickListener { requirePremium() }
        }
        micStage.addView(micButton, FrameLayout.LayoutParams(dp(76), dp(76), Gravity.CENTER))
        body.addView(micStage, LinearLayout.LayoutParams(-1, dp(78)))
        body.addView(text("🔒  PREMIUM REQUIRED", 11f, Color.rgb(255, 215, 49), true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(22), dp(7), dp(22), dp(7))
            background = rounded(Color.rgb(24, 21, 8), dp(22), Color.rgb(244, 202, 27), dp(1))
            isClickable = true
            setOnClickListener { requirePremium() }
        }, marginParams(top = 0, bottom = 9))

        val features = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val featureSpecs = listOf(
            Triple("🔦", "Torch", Color.rgb(196, 222, 255)),
            Triple("▶", "YouTube", Color.rgb(255, 80, 75)),
            Triple("☏", "WhatsApp", Color.rgb(65, 225, 151)),
            Triple("◷", "Alarm", Color.rgb(255, 210, 45))
        )
        featureSpecs.forEachIndexed { index, spec ->
            features.addView(premiumLockedFeature(spec.first, spec.second, spec.third),
                LinearLayout.LayoutParams(0, dp(78), 1f).apply {
                    if (index > 0) marginStart = dp(5)
                    if (index < featureSpecs.lastIndex) marginEnd = dp(2)
                })
        }
        body.addView(features, marginParams(bottom = 9))

        val subscription = column().apply {
            setPadding(dp(11), dp(10), dp(11), dp(11))
            background = rounded(Color.rgb(4, 18, 34), dp(23), Color.rgb(0, 194, 255), dp(2))
            elevation = dp(4).toFloat()
        }
        val heading = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        heading.addView(text("👑", 31f, Color.rgb(255, 210, 40), true),
            LinearLayout.LayoutParams(dp(58), dp(54)))
        val headingWords = column()
        headingWords.addView(text("J.A.R.V.I.S Premium Subscription", 16f, Color.WHITE, true))
        headingWords.addView(text(
            "सभी Advanced Features का उपयोग करने के लिए Subscription लें।",
            10.5f, Color.rgb(220, 230, 243), false
        ), marginParams(top = 2))
        heading.addView(headingWords, LinearLayout.LayoutParams(0, -2, 1f))
        subscription.addView(heading)
        val goldLine = View(this).apply { setBackgroundColor(Color.rgb(0, 171, 218)) }
        subscription.addView(goldLine, LinearLayout.LayoutParams(-1, dp(1)).apply {
            topMargin = dp(5)
            bottomMargin = dp(8)
        })

        val plans = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val planSpecs = listOf(
            Triple("1 Month", "₹21", "/ Month"),
            Triple("1 Year", "₹49", "/ Year"),
            Triple("Lifetime", "₹99", "/ One Time")
        )
        planSpecs.forEachIndexed { index, plan ->
            val planCard = column().apply {
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(8), dp(4), dp(8))
                background = rounded(
                    if (index == 2) Color.rgb(23, 21, 10) else Color.rgb(5, 25, 43),
                    dp(14),
                    if (index == 2) Color.rgb(255, 196, 20) else Color.rgb(0, 185, 233),
                    dp(if (index == 2) 2 else 1)
                )
                isClickable = true
                setOnClickListener { startActivity(Intent(this@MainActivity, JarvisSubscriptionActivity::class.java)) }
            }
            planCard.addView(text(plan.first, 10f, Color.WHITE, true).apply { gravity = Gravity.CENTER })
            planCard.addView(text(plan.second, 22f,
                if (index == 2) Color.rgb(255, 219, 62) else Color.WHITE, true).apply {
                gravity = Gravity.CENTER
            }, marginParams(top = 3))
            planCard.addView(text(plan.third, 8.5f, Color.rgb(190, 205, 221), false).apply {
                gravity = Gravity.CENTER
            }, marginParams(top = 1))
            plans.addView(planCard, LinearLayout.LayoutParams(0, dp(88), 1f).apply {
                if (index > 0) marginStart = dp(5)
            })
        }
        subscription.addView(plans, marginParams(bottom = 9))
        subscription.addView(actionButton("👑  SUBSCRIBE NOW  »", true) {
            startActivity(Intent(this, JarvisSubscriptionActivity::class.java))
        })
        body.addView(subscription, marginParams(bottom = 8))

        body.addView(HomeHorizonView(this), LinearLayout.LayoutParams(-1, dp(38)))
        status = text("", 1f, Color.TRANSPARENT, false).apply { visibility = View.GONE }
        detail = text("", 1f, Color.TRANSPARENT, false).apply { visibility = View.GONE }
        scroll.addView(body)
        return scroll
    }

    private fun premiumLockedFeature(icon: String, label: String, tint: Int): View {
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(3), dp(5), dp(3), dp(5))
            background = rounded(Color.rgb(4, 19, 35), dp(17), Color.rgb(0, 183, 226), dp(1))
            elevation = dp(2).toFloat()
            isClickable = true
            isFocusable = true
            setOnClickListener { requirePremium() }
        }
        val iconHolder = FrameLayout(this)
        iconHolder.addView(text(icon, 25f, tint, true).apply {
            gravity = Gravity.CENTER
        }, FrameLayout.LayoutParams(-1, -1))
        iconHolder.addView(text("🔒", 9f, Color.rgb(255, 202, 35), true).apply {
            gravity = Gravity.CENTER
            setShadowLayer(dp(3).toFloat(), 0f, 0f, Color.rgb(255, 184, 0))
        }, FrameLayout.LayoutParams(dp(17), dp(17), Gravity.TOP or Gravity.END))
        tile.addView(iconHolder, LinearLayout.LayoutParams(-1, dp(43)))
        tile.addView(text(label, 10.5f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
        })
        return tile
    }

    private fun assistantHomePage(): View {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            setBackgroundColor(Color.rgb(2, 7, 17))
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val body = column().apply {
            setPadding(dp(15), dp(9), dp(15), dp(8))
            setBackgroundColor(Color.rgb(2, 7, 17))
        }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val menuButton = homeIconButton("☰") { }
        menuButton.setOnClickListener { showHomeMenu(menuButton) }
        top.addView(menuButton, LinearLayout.LayoutParams(dp(48), dp(46)))
        val leftLine = View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.rgb(29, 195, 255), Color.TRANSPARENT))
        }
        top.addView(leftLine, LinearLayout.LayoutParams(0, dp(2), 0.55f).apply {
            marginStart = dp(6); marginEnd = dp(4)
        })
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        brand.addView(JarvisLogoView(this), LinearLayout.LayoutParams(dp(42), dp(42)))
        val brandWords = column()
        brandWords.addView(text("J.A.R.V.I.S", 23f, Color.WHITE, true))
        brandWords.addView(text("PERSONAL AI ASSISTANT", 8.5f, Color.rgb(61, 208, 239), true))
        brand.addView(brandWords, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
        top.addView(brand, LinearLayout.LayoutParams(-2, -2))
        val rightLine = View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.RIGHT_LEFT,
                intArrayOf(Color.rgb(29, 195, 255), Color.TRANSPARENT))
        }
        top.addView(rightLine, LinearLayout.LayoutParams(0, dp(2), 0.55f).apply {
            marginStart = dp(4); marginEnd = dp(6)
        })
        val bellHolder = FrameLayout(this)
        val bellButton = homeIconButton("♧") { showPage(4) }
        bellHolder.addView(bellButton, FrameLayout.LayoutParams(dp(48), dp(46)))
        val badge = TextView(this).apply {
            text = "•"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = rounded(Color.rgb(238, 38, 59), dp(20), Color.rgb(238, 38, 59), dp(1))
        }
        bellHolder.addView(badge, FrameLayout.LayoutParams(dp(15), dp(15), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(1); rightMargin = dp(1)
        })
        top.addView(bellHolder, LinearLayout.LayoutParams(dp(48), dp(46)))
        body.addView(top)

        val orbStage = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            clipChildren = false
            clipToPadding = false
        }
        orb = VoiceOrbView(this)
        orbStage.addView(orb, FrameLayout.LayoutParams(-1, -1))
        body.addView(orbStage, LinearLayout.LayoutParams(-1, dp(276)).apply {
            topMargin = dp(1)
        })

        val userName = getSharedPreferences(JarvisService.PROFILE_PREFS, MODE_PRIVATE)
            .getString(JarvisService.PREF_USER_NAME, "Nikhil").orEmpty().trim().ifBlank { "Boss" }
        val greeting = text("Hello, $userName  👋", 25f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
        }
        val greetingLine = SpannableStringBuilder("Hello, ")
            .append(SpannableString(userName).apply {
                setSpan(android.text.style.ForegroundColorSpan(Color.rgb(0, 190, 239)), 0, userName.length, 0)
            })
            .append("  👋")
        greeting.text = greetingLine
        body.addView(greeting, marginParams(top = 0))
        body.addView(text("I'm J.A.R.V.I.S, your personal assistant", 13f, Color.rgb(180, 204, 231), false).apply {
            gravity = Gravity.CENTER
        }, marginParams(top = 2, bottom = 4))

        body.addView(HomeWaveformView(this), LinearLayout.LayoutParams(-1, dp(26)).apply {
            topMargin = dp(1); bottomMargin = dp(2)
        })

        val micStage = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }
        micStage.addView(HomeWaveformView(this),
            FrameLayout.LayoutParams(-1, dp(68), Gravity.CENTER))
        micButton = TextView(this).apply {
            text = "🎙"
            textSize = 36f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(3, 45, 77), Color.rgb(1, 12, 28))).apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(4), Color.rgb(0, 194, 255))
            }
            elevation = dp(8).toFloat()
            contentDescription = "Start or stop JARVIS Voice Core"
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (serviceActive) stopJarvisService() else requestPermissionsAndStart()
            }
        }
        micStage.addView(micButton, FrameLayout.LayoutParams(dp(82), dp(82), Gravity.CENTER))
        body.addView(micStage, LinearLayout.LayoutParams(-1, dp(86)).apply { topMargin = dp(1) })
        val tapLabel = TextView(this).apply {
            text = "Tap to Talk"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = rounded(Color.rgb(6, 26, 45), dp(25), Color.rgb(28, 148, 208), dp(1))
            setPadding(dp(28), dp(7), dp(28), dp(7))
            setOnClickListener { startManualListening() }
        }
        val tapRow = LinearLayout(this).apply { gravity = Gravity.CENTER }
        tapRow.addView(tapLabel, LinearLayout.LayoutParams(dp(164), dp(38)))
        body.addView(tapRow, marginParams(bottom = 11))

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        actions.addView(homeQuickAction("🔦", "Torch", Color.rgb(174, 224, 255)) {
            sendQuickCommand("टॉर्च चालू करो")
        }, LinearLayout.LayoutParams(0, dp(82), 1f).apply { marginEnd = dp(5) })
        actions.addView(homeQuickAction("▶", "YouTube", Color.rgb(255, 65, 65)) {
            sendQuickCommand("YouTube खोलो")
        }, LinearLayout.LayoutParams(0, dp(82), 1f).apply { marginStart = dp(3); marginEnd = dp(3) })
        actions.addView(homeQuickAction("☏", "WhatsApp", Color.rgb(65, 225, 151)) {
            sendQuickCommand("WhatsApp खोलो")
        }, LinearLayout.LayoutParams(0, dp(82), 1f).apply { marginStart = dp(3); marginEnd = dp(3) })
        actions.addView(homeQuickAction("◷", "Alarm", Color.rgb(255, 196, 91)) {
            startActivity(Intent(this, AlarmCenterActivity::class.java))
        }, LinearLayout.LayoutParams(0, dp(82), 1f).apply { marginStart = dp(5) })
        body.addView(actions, marginParams(bottom = 0))
        body.addView(HomeHorizonView(this), LinearLayout.LayoutParams(-1, dp(46)))
        status = text("स्थिति: बंद", 1f, Color.TRANSPARENT, false).apply { visibility = View.GONE }
        detail = text("", 1f, Color.TRANSPARENT, false).apply { visibility = View.GONE }
        scroll.addView(body)
        return scroll
    }

    private fun homeIconButton(glyph: String, action: () -> Unit): TextView =
        TextView(this).apply {
            text = glyph
            textSize = 23f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = rounded(Color.rgb(4, 27, 46), dp(17), Color.rgb(22, 180, 224), dp(1))
            elevation = dp(3).toFloat()
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }

    private fun menuButtonPlaceholder(): View = View(this)

    private fun showHomeMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add("Home").setOnMenuItemClickListener { showPage(0); true }
        menu.menu.add("Tools").setOnMenuItemClickListener { showPage(1); true }
        menu.menu.add("Assistant").setOnMenuItemClickListener { showPage(2); true }
        menu.menu.add("Memory").setOnMenuItemClickListener { showPage(3); true }
        menu.menu.add("Apps Notification").setOnMenuItemClickListener { showPage(4); true }
        menu.menu.add("Settings").setOnMenuItemClickListener { showPage(5); true }
        menu.menu.add("Alarm Center").setOnMenuItemClickListener {
            startActivity(Intent(this, AlarmCenterActivity::class.java)); true
        }
        menu.menu.add("Tasks & Timers").setOnMenuItemClickListener {
            startActivity(Intent(this, TaskCenterActivity::class.java)); true
        }
        menu.show()
    }

    private fun homeQuickAction(icon: String, title: String, tint: Int, action: () -> Unit): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(7), dp(4), dp(6))
            background = rounded(Color.rgb(4, 21, 38), dp(18), Color.rgb(0, 171, 220), dp(1))
            elevation = dp(3).toFloat()
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }
        card.addView(text(icon, 28f, tint, true).apply { gravity = Gravity.CENTER })
        card.addView(text(title, 12f, Color.WHITE, true).apply { gravity = Gravity.CENTER })
        return card
    }

    private inner class HomeWaveformView(context: Context) : View(context) {
        private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val centerX = width / 2f
            val centerY = height / 2f
            val maxBars = 39
            val gap = dp(5).toFloat()
            val barWidth = resources.displayMetrics.density * 1.4f
            val usable = width * 0.78f
            val total = (maxBars * barWidth) + ((maxBars - 1) * gap)
            val left = centerX - minOf(total, usable) / 2f
            for (i in 0 until maxBars) {
                val balance = 1f - kotlin.math.abs((i - (maxBars - 1) / 2f) / ((maxBars - 1) / 2f))
                val wave = 0.18f + balance * (0.25f + kotlin.math.abs(kotlin.math.sin(i * 1.73f)) * 0.72f)
                val barHeight = minOf(height * 0.94f, height * wave)
                wavePaint.color = Color.argb((125 + balance * 110).toInt(), 29, 203, 255)
                wavePaint.strokeWidth = barWidth
                wavePaint.strokeCap = Paint.Cap.ROUND
                val x = left + i * (barWidth + gap)
                canvas.drawLine(x, centerY - barHeight / 2f, x, centerY + barHeight / 2f, wavePaint)
            }
            wavePaint.color = Color.argb(125, 13, 144, 201)
            wavePaint.strokeWidth = dp(1).toFloat()
            canvas.drawLine(width * 0.08f, centerY, width * 0.92f, centerY, wavePaint)
        }
    }

    private inner class HomeHorizonView(context: Context) : View(context) {
        private val horizonPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val y = height * 0.95f
            val rect = RectF(-width * 0.18f, y - height * 0.68f, width * 1.18f, y + height * 0.88f)
            horizonPaint.style = Paint.Style.STROKE
            horizonPaint.strokeWidth = dp(2).toFloat()
            horizonPaint.shader = LinearGradient(0f, y, width.toFloat(), y,
                intArrayOf(Color.TRANSPARENT, Color.rgb(0, 151, 255), Color.rgb(44, 231, 255), Color.rgb(0, 151, 255), Color.TRANSPARENT),
                null, Shader.TileMode.CLAMP)
            canvas.drawArc(rect, 185f, 170f, false, horizonPaint)
            horizonPaint.shader = null
            horizonPaint.style = Paint.Style.FILL
            horizonPaint.shader = RadialGradient(cx, y, width * 0.52f,
                intArrayOf(Color.argb(100, 0, 137, 225), Color.argb(24, 0, 88, 160), Color.TRANSPARENT),
                null, Shader.TileMode.CLAMP)
            canvas.drawOval(RectF(0f, y - height * 0.22f, width.toFloat(), height.toFloat()), horizonPaint)
            horizonPaint.shader = null
        }
    }

    private fun alarmPage(): View = page(
        "ALARM CENTER",
        "अलार्म, attached audio और बोलकर जगाने वाले संदेश अलग से सेट करें।"
    ) { body ->
        val card = column().apply {
            background = rounded(Color.rgb(15, 27, 49), dp(17), Color.rgb(31, 75, 105), dp(1))
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        card.addView(text("⏰  YOUR ALARMS", 16f, Color.WHITE, true))
        card.addView(text(
            "System Clock, JARVIS Voice Note और Audio + Text alarms अलग-अलग सेट करें। Alarm के दौरान बोलकर रोकने के लिए Voice Core पहले से चालू रखें।",
            12f, Color.rgb(158, 177, 200), false
        ), marginParams(top = 7, bottom = 12))
        card.addView(actionButton("OPEN ALARM CENTER  →", true) {
            startActivity(Intent(this, AlarmCenterActivity::class.java))
        })
        body.addView(card)
        body.addView(text("ध्यान दें", 11f, Color.rgb(74, 199, 224), true), marginParams(top = 16, bottom = 5))
        body.addView(text(
            "Alarm की आवाज़ के बीच “Stop Jarvis” बोलने पर playback रुकेगा और JARVIS अगली बात सुनने के लिए command listening खोलेगा। यह सुविधा तभी काम करेगी जब Voice Core चालू हो।",
            12f, Color.rgb(158, 177, 200), false
        ))
    }

    private fun voiceHubPage(): View = page(
        "VOICE",
        "Voice Studio, wake word, custom names, voice codes और आपकी music library।"
    ) { body ->
        body.addView(sectionTitle("VOICE STUDIO"))
        body.addView(voiceSettingsCard(), marginParams(bottom = 14))
        body.addView(sectionTitle("WAKE WORD & CUSTOM NAMES"))
        body.addView(wakeWordsCard(), marginParams(bottom = 14))
        body.addView(sectionTitle("VOICE CODES & RECORDINGS"))
        body.addView(voiceCodeRecordingCard(), marginParams(bottom = 14))
        body.addView(sectionTitle("MUSIC LIBRARY"))
        val music = column().apply {
            background = rounded(Color.rgb(15, 27, 49), dp(16), Color.rgb(31, 75, 105), dp(1))
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        music.addView(text("अपनी downloaded audio/MP4 files को Sad, Happy, Romantic जैसी playlists में रखें। Voice Code से पूरी playlist चलाएँ।", 12f, Color.rgb(158, 177, 200), false))
        music.addView(actionButton("OPEN MUSIC LIBRARY  →", true) {
            startActivity(Intent(this, MusicLibraryActivity::class.java))
        }, marginParams(top = 10))
        body.addView(music)
    }

    private fun plannerHubPage(): View = page(
        "PRODUCTIVITY / PLANNER",
        "Alarms, reminders, task timers और calendar planning एक जगह।"
    ) { body ->
        body.addView(sectionTitle("ALARMS"))
        body.addView(alarmPlannerCard(), marginParams(bottom = 14))
        body.addView(sectionTitle("TASKS & TIMERS"))
        body.addView(taskPlannerCard(), marginParams(bottom = 14))
        body.addView(sectionTitle("VOICE REMINDERS"))
        body.addView(text("बोलें: “Jarvis, remind me to drink water in 30 minutes” या “Jarvis, create calendar event meeting tomorrow”.", 12f, Color.rgb(158, 177, 200), false))
    }

    private fun alarmPlannerCard(): View {
        val card = column().apply {
            background = rounded(Color.rgb(15, 27, 49), dp(16), Color.rgb(31, 75, 105), dp(1))
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        card.addView(text("⏰  ALARM CENTER", 16f, Color.WHITE, true))
        card.addView(text("System Clock, JARVIS Voice Note और Audio + Text alarms manage करें।", 12f, Color.rgb(158, 177, 200), false), marginParams(top = 6))
        card.addView(actionButton("OPEN ALARM CENTER  →", true) {
            startActivity(Intent(this, AlarmCenterActivity::class.java))
        }, marginParams(top = 10))
        return card
    }

    private fun taskPlannerCard(): View {
        val card = column().apply {
            background = rounded(Color.rgb(15, 27, 49), dp(16), Color.rgb(31, 75, 105), dp(1))
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        card.addView(text("◷  TASKS & TIMERS", 16f, Color.WHITE, true))
        card.addView(text("Countdown, task duration और completion audio manage करें।", 12f, Color.rgb(158, 177, 200), false), marginParams(top = 6))
        card.addView(actionButton("OPEN TASK CENTER  →", true) {
            startActivity(Intent(this, TaskCenterActivity::class.java))
        }, marginParams(top = 10))
        return card
    }

    private fun featuresHubPage(): View = page(
        "FEATURES",
        "AI intelligence, connected services, screen tools और app integrations।"
    ) { body ->
        body.addView(sectionTitle("AI BRAIN & BACKEND"))
        body.addView(aiSettingsCard(), marginParams(bottom = 14))
        body.addView(sectionTitle("FEATURE CENTER"))
        body.addView(featureCenterEntryCard(), marginParams(bottom = 14))
        body.addView(sectionTitle("APP STORE & NOTIFICATION AUDIO"))
        body.addView(appStoreEntryCard(), marginParams(bottom = 14))
    }

    private fun voicePage(): View = page(
        "VOICE STUDIO",
        "फोन में installed आवाज़ें चुनें, sample सुनें और Hindi / English अलग सेव करें।"
    ) { body ->
        body.addView(voiceSettingsCard())
    }

    private fun aiPage(): View = page(
        "AI BRAIN  •  BACKEND URL",
        "Gemini connection और backend HTTPS URL यहाँ अलग रखे गए हैं।"
    ) { body ->
        body.addView(aiSettingsCard())
    }

    private fun taskPage(): View = page(
        "TASKS & TIMERS",
        "अलग-अलग कामों के लिए timer बनाओ, completion audio सेव करो और countdown चलाओ।"
    ) { body ->
        val card = column().apply {
            background = rounded(Color.rgb(15, 27, 49), dp(17), Color.rgb(31, 75, 105), dp(1))
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        card.addView(text("✅  TASK TIMER CENTER", 16f, Color.WHITE, true))
        card.addView(text(
            "Voice command से 10, 15 या 20 मिनट का timer लगाओ। आखिरी 10 सेकंड JARVIS गिनती बोलेगा और अंत में तुम्हारा saved ElevenLabs audio चलाएगा।",
            12f, Color.rgb(158, 177, 200), false
        ), marginParams(top = 7, bottom = 12))
        card.addView(actionButton("OPEN TASK CENTER  →", true) {
            startActivity(Intent(this, TaskCenterActivity::class.java))
        })
        body.addView(card)
        body.addView(text(
            "Voice examples: “Jarvis, 10 मिनट का timer लगाओ”, “Jarvis, Study task 15 मिनट के लिए शुरू करो”, “Jarvis, 20 सेकंड का countdown लगाओ।” ",
            12f, Color.rgb(125, 190, 170), false
        ), marginParams(top = 12))
    }

    private fun settingsPage(): View = page(
        "सेटिंग",
        "सेटअप और रोज़मर्रा के controls अलग-अलग समूहों में।"
    ) { body ->
        val signedInEmail = JarvisAccountManager.email(this)
        val signedIn = JarvisAccountManager.isSignedIn(this)
        body.addView(settingRowView(
            "Google Account",
            if (!signedIn) "Continue with Google / Gmail login" else "Signed in • $signedInEmail"
        ) {
            startActivity(Intent(this, JarvisGoogleLoginActivity::class.java))
        }, marginParams(bottom = 9))
        body.addView(settingRowView("Premium Subscription", "₹21 monthly • ₹49 yearly • ₹99 lifetime") {
            startActivity(Intent(this, JarvisSubscriptionActivity::class.java))
        }, marginParams(bottom = 9))
        body.addView(settingRowView("Profile & Wake Words", "नाम, profile और wake phrase बदलें") {
            openSubScreen("PROFILE & WAKE WORDS", "JARVIS का नाम और wake-word विकल्प।") { content ->
                content.addView(profileCard(), marginParams(bottom = 14))
                content.addView(wakeWordsCard())
            }
        }, marginParams(bottom = 9))
        body.addView(settingRowView("Voice & Personality", "TTS आवाज़, Hindi / English और बोलने का अंदाज़") {
            openSubScreen("VOICE & PERSONALITY", "Voice Studio और response personality।") { content ->
                content.addView(voiceSettingsCard(), marginParams(bottom = 12))
                content.addView(actionButton("OPEN PERSONALITY MODES", false) {
                    openFeatureSection("personality")
                })
            }
        }, marginParams(bottom = 9))
        body.addView(settingRowView("AI Connection", "Backend URL और AI connection test") {
            openSubScreen("AI CONNECTION", "Gemini connection और backend URL।") { content ->
                content.addView(aiSettingsCard())
            }
        }, marginParams(bottom = 9))
        body.addView(settingRowView("Notifications & App Store", "Spoken notifications और per-app audio") {
            openSubScreen("NOTIFICATIONS & APP STORE", "Notification बोलने और custom audio की सेटिंग।") { content ->
                content.addView(notificationAnnouncementsCard(), marginParams(bottom = 14))
                content.addView(appStoreEntryCard(), marginParams(bottom = 12))
                content.addView(sectionTitle("APP UPDATES"), marginParams(bottom = 5))
                content.addView(text(
                    "JARVIS हर 6 घंटे में नया GitHub release check करेगा। Update मिले तो APK download करके Android installer में खोल सकता है।",
                    11f, Color.rgb(158, 177, 200), false
                ), marginParams(bottom = 7))
                content.addView(actionButton("CHECK FOR UPDATES NOW", false) {
                    JarvisUpdateManager.checkForUpdates(this@MainActivity, force = true)
                }, marginParams(bottom = 12))
                content.addView(notificationAccessGuideCard())
            }
        }, marginParams(bottom = 9))
        body.addView(settingRowView("Permissions & Diagnostics", "Microphone, background, notifications और device access") {
            openSubScreen("PERMISSIONS & DIAGNOSTICS", "Android permissions का एकमात्र setup center।") { content ->
                content.addView(permissionCenterCard(), marginParams(bottom = 12))
                content.addView(sectionTitle("SPEAKER & BACKGROUND CHECKS"), marginParams(bottom = 6))
                content.addView(actionButton("TEST SPEAKER", false) { testSpeaker() }, marginParams(bottom = 7))
                content.addView(actionButton("ALLOW BACKGROUND RUNNING", false) { requestBackgroundAllowance() })
            }
        }, marginParams(bottom = 9))
        body.addView(settingRowView("Modules", "Memory, Expenses, Documents, Screen, Focus और Plugins") {
            openSubScreen("MODULES", "सात optional modules को एक जगह ON या OFF करें।") { content ->
                content.addView(moduleToggleRow("Long-term Memory", "memory_enabled", true), marginParams(bottom = 7))
                content.addView(moduleToggleRow("Personality", "personality_enabled", true), marginParams(bottom = 7))
                content.addView(moduleToggleRow("Expenses", "expenses_enabled", true), marginParams(bottom = 7))
                content.addView(moduleToggleRow("Documents", "documents_enabled", true), marginParams(bottom = 7))
                content.addView(moduleToggleRow("Screen Understanding", "screen_enabled", true), marginParams(bottom = 7))
                content.addView(moduleToggleRow("Focus Mode", "focus_enabled", false), marginParams(bottom = 7))
                content.addView(moduleToggleRow("Plugins & Sync", "plugins_enabled", false), marginParams(bottom = 12))
                content.addView(actionButton("OPEN DETAILED MODULE SETTINGS", false) {
                    startActivity(Intent(this, JarvisFeatureCenterActivity::class.java))
                })
            }
        }, marginParams(bottom = 9))
        body.addView(settingRowView("Privacy & About", "डेटा, permissions और Android app settings") {
            openSubScreen("PRIVACY & ABOUT", "JARVIS privacy और device information।") { content ->
                content.addView(text(
                    "Wake-word detection फोन पर local चलता है। AI features इस्तेमाल करने पर voice transcript और चुना हुआ conversation context configured Gemini/backend service को भेजा जा सकता है। Optional voice recording Music/JARVIS Recordings में 5-minute files के रूप में save होती है और Android mic indicator व ongoing notification दिखते हैं। Emergency voice code पर JARVIS एक बार current/last-known location लेकर WhatsApp में pre-filled draft खोलता है; message आप खुद review करके Send करते हैं। Screen Control अलग optional Accessibility feature है: screen read/screenshot केवल explicit tap या command पर होता है; screenshot phone में save नहीं होता और configured AI endpoint को भेजा जा सकता है। Camera केवल flashlight feature के लिए है; Contacts/Phone, Notification Access और Usage Access अपने संबंधित optional features के लिए हैं।",
                    12f, Color.rgb(158, 177, 200), false
                ), marginParams(bottom = 12))
                content.addView(actionButton("READ PRIVACY POLICY", false) {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wowkeetharsh-ux.github.io/Native-JARVIS/privacy-policy.html")))
                }, marginParams(bottom = 8))
                content.addView(actionButton("OPEN ANDROID APP SETTINGS", false) {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                })
            }
        })
    }



    private fun featureCenterEntryCard(): View {
        val box = column().apply {
            background = rounded(Color.rgb(15, 27, 49), dp(16), Color.rgb(31, 75, 105), dp(1))
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        box.addView(text(
            "Long-term memory, personality, expense tracker, document Q&A, screen understanding, focus mode और plugins/sync को अलग-अलग manage करें।",
            12f, Color.rgb(158, 177, 200), false
        ))
        box.addView(actionButton("OPEN FEATURE CENTER  →", true) {
            startActivity(Intent(this, JarvisFeatureCenterActivity::class.java))
        }, marginParams(top = 10))
        return box
    }

    private fun voiceCodeRecordingCard(): View {
        val box = column().apply {
            background = rounded(Color.rgb(15, 27, 49), dp(16), Color.rgb(31, 75, 105), dp(1))
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        box.addView(text(
            "अपना numeric voice code सेट करें। उदाहरण: “Jarvis 112” बोलने पर audio recording शुरू होगी।",
            12f, Color.rgb(158, 177, 200), false
        ))
        val code = EditText(this).apply {
            setSingleLine(true)
            hint = "112"
            setText(VoiceCommandCodeManager.startRecordingCode(this@MainActivity))
            inputType = InputType.TYPE_CLASS_NUMBER
            textSize = 18f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(110, 132, 158))
            background = rounded(Color.rgb(7, 13, 27), dp(10), Color.rgb(43, 80, 108), dp(1))
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        box.addView(text("START RECORDING CODE (2–8 DIGITS)", 10f, Color.rgb(74, 199, 224), true),
            marginParams(top = 10, bottom = 5))
        box.addView(code, LinearLayout.LayoutParams(-1, dp(48)))
        box.addView(actionButton("SAVE VOICE CODE", true) {
            val saved = VoiceCommandCodeManager.saveStartRecordingCode(this@MainActivity, code.text?.toString().orEmpty())
            Toast.makeText(
                this@MainActivity,
                if (saved) "Recording voice code सेव हो गया।" else "2 से 8 अंकों का code डालें।",
                Toast.LENGTH_LONG
            ).show()
        }, marginParams(top = 9))
        box.addView(text(
            "112 की audio सीधे phone storage में Files / File Manager → Internal storage → Music → JARVIS Recordings में सेव होती है। हर 5 मिनट में अलग M4A file दिखाई देगी; current segment को तुरंत दिखाने के लिए SAVE & STOP दबाएँ। Android mic indicator और ongoing notification चालू रहेंगे।",
            11f, Color.rgb(205, 172, 122), false
        ), marginParams(top = 10))
        box.addView(actionButton("MANAGE EXTRA VOICE CODES  +", true) {
            startActivity(Intent(this@MainActivity, VoiceCodeRecordingActivity::class.java))
        }, marginParams(top = 10))
        box.addView(actionButton("OPEN RECORDING LIBRARY  ▶", false) {
            startActivity(Intent(this@MainActivity, VoiceCodeRecordingActivity::class.java).putExtra("show_recordings", true))
        }, marginParams(top = 8))
        box.addView(actionButton("SAVE & STOP RECORDING", false) {
            startService(Intent(this@MainActivity, JarvisService::class.java).setAction(JarvisService.ACTION_STOP_RECORDING))
        }, marginParams(top = 9))
        return box
    }

    private fun appStoreEntryCard(): View {
        val box = column().apply {
            background = rounded(Color.rgb(15, 27, 49), dp(16), Color.rgb(31, 75, 105), dp(1))
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        box.addView(text(
            "अपने installed apps के लिए अलग ElevenLabs notification audio चुनें। हर app की audio और उसके बाद JARVIS की voice अलग से control करें।",
            12f, Color.rgb(158, 177, 200), false
        ))
        box.addView(actionButton("OPEN APP AUDIO LIBRARY  →", true) {
            if (requirePremium()) openAppStoreScreen()
        }, marginParams(top = 10))
        return box
    }

    private fun openAppStoreScreen() {
        if (!requirePremium()) return
        openSubScreen("APP AUDIO LIBRARY", "किस app पर कौन-सी notification audio बजेगी।") { content ->
            content.addView(appNotificationAudioCard())
        }
    }

    private fun notificationAnnouncementsCard(): View {
        val box = column().apply {
            background = rounded(Color.rgb(15, 27, 49), dp(16), Color.rgb(31, 75, 105), dp(1))
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        box.addView(text(
            "हर नए notification पर JARVIS भेजने वाले का नाम और app बताएगा। पहले से मौजूद/पुराने notifications दोबारा नहीं पढ़ेगा। एक ही notification update या duplicate callback दूसरी बार नहीं बोला जाएगा।",
            12f, Color.rgb(158, 177, 200), false
        ))
        val preferences = getSharedPreferences(JarvisNotificationListener.PREFS_NAME, MODE_PRIVATE)
        val enabled = CheckBox(this).apply {
            text = "बोलकर notifications बताना चालू रखें"
            textSize = 13f
            setTextColor(Color.WHITE)
            buttonTintList = android.content.res.ColorStateList.valueOf(Color.rgb(73, 224, 243))
            isChecked = preferences.getBoolean(JarvisNotificationListener.PREF_ENABLED, true)
            setOnCheckedChangeListener { _, checked ->
                preferences.edit().putBoolean(JarvisNotificationListener.PREF_ENABLED, checked).apply()
                if (checked && !hasNotificationAccess()) {
                    Toast.makeText(this@MainActivity, "Android में JARVIS के लिए Notification access Allow करें।", Toast.LENGTH_LONG).show()
                    openNotificationAccessSettings()
                }
            }
        }
        box.addView(enabled, marginParams(top = 8))

        box.addView(text("NOTIFICATION ANNOUNCEMENT MODE", 10f, Color.rgb(74, 199, 224), true),
            marginParams(top = 12, bottom = 5))
        val modes = listOf(
            "सिर्फ भेजने वाले का नाम + App बताओ (Default)",
            "भेजने वाले का नाम + पूरा Message पढ़ो"
        )
        val modeSpinner = Spinner(this)
        modeSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, modes)
        modeSpinner.setSelection(if (preferences.getBoolean(JarvisNotificationListener.PREF_READ_CONTENT, false)) 1 else 0)
        modeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) {}
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                preferences.edit()
                    .putBoolean(JarvisNotificationListener.PREF_READ_CONTENT, position == 1)
                    .apply()
            }
        }
        box.addView(modeSpinner, LinearLayout.LayoutParams(-1, dp(48)))
        box.addView(text(
            "Default mode में उदाहरण: “बॉस, विकास कुमार के नाम से WhatsApp पर नया मैसेज आया है।” दूसरा mode चुनने पर message का text भी पढ़ेगा।",
            11f, Color.rgb(158, 177, 200), false
        ), marginParams(top = 7))

        notificationAccessStatus = text("", 11f, Color.rgb(125, 190, 174), false)
        box.addView(notificationAccessStatus, marginParams(top = 8, bottom = 8))
        refreshNotificationAccessStatus()
        box.addView(actionButton("ENABLE / OPEN NOTIFICATION ACCESS", true) { openNotificationAccessSettings() })
        return box
    }


    private data class NotificationAudioApp(val packageName: String, val label: String)

    private fun appNotificationAudioCard(): View {
        val box = column().apply {
            background = rounded(Color.rgb(15, 27, 49), dp(16), Color.rgb(31, 75, 105), dp(1))
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        box.addView(text(
            "हर installed app के लिए अलग MP3/WAV/M4A audio चुनें। Custom audio के बाद JARVIS की आवाज़ भी ON/OFF कर सकते हैं।",
            12f, Color.rgb(158, 177, 200), false
        ))
        box.addView(text(
            "AUDIO LIBRARY • हर app के लिए अलग file • Test / Change / Remove",
            10f, Color.rgb(74, 199, 224), true
        ), marginParams(top = 10, bottom = 7))

        val prefs = getSharedPreferences(JarvisNotificationListener.PREFS_NAME, MODE_PRIVATE)
        val apps = installedLaunchableApps()
        if (apps.isEmpty()) {
            box.addView(text("इस device पर launchable apps की सूची नहीं मिली।", 12f, Color.WHITE, false))
            return box
        }

        val list = column()
        apps.forEach { app ->
            val key = JarvisNotificationListener.PREF_APP_AUDIO_URI_PREFIX + app.packageName
            val uriText = prefs.getString(key, null).orEmpty()
            val row = column().apply {
                background = rounded(Color.rgb(7, 13, 27), dp(11), Color.rgb(43, 80, 108), dp(1))
                setPadding(dp(10), dp(8), dp(10), dp(9))
            }
            row.addView(text(app.label, 14f, Color.WHITE, true))
            val state = text(
                if (uriText.isBlank()) "Default JARVIS voice • No custom audio"
                else "Custom audio attached • ${notificationAudioDisplayName(Uri.parse(uriText))}",
                10f,
                if (uriText.isBlank()) Color.rgb(145, 162, 183) else Color.rgb(105, 222, 180),
                false
            )
            row.addView(state, marginParams(top = 3, bottom = 7))

            val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            buttons.addView(actionButton(if (uriText.isBlank()) "ATTACH AUDIO" else "CHANGE AUDIO", true) {
                chooseNotificationAudio(app.packageName)
            }, LinearLayout.LayoutParams(0, dp(42), 1.25f).apply { marginEnd = dp(4) })
            buttons.addView(actionButton("TEST", false) {
                playNotificationAudioPreview(app.packageName)
            }.apply { isEnabled = uriText.isNotBlank(); alpha = if (uriText.isBlank()) 0.45f else 1f },
                LinearLayout.LayoutParams(0, dp(42), 0.7f).apply { marginStart = dp(2); marginEnd = dp(2) })
            buttons.addView(actionButton("REMOVE", false) {
                removeNotificationAudio(app.packageName)
                openAppStoreScreen()
            }.apply { isEnabled = uriText.isNotBlank(); alpha = if (uriText.isBlank()) 0.45f else 1f },
                LinearLayout.LayoutParams(0, dp(42), 0.8f).apply { marginStart = dp(4) })
            row.addView(buttons)

            val speakAfterAudio = CheckBox(this).apply {
                text = "Custom audio के बाद JARVIS की TTS voice भी बोले"
                textSize = 11f
                setTextColor(Color.rgb(202, 215, 231))
                buttonTintList = android.content.res.ColorStateList.valueOf(Color.rgb(73, 224, 243))
                isChecked = prefs.getBoolean(
                    JarvisNotificationListener.PREF_APP_TTS_AFTER_AUDIO_PREFIX + app.packageName,
                    true
                )
                isEnabled = uriText.isNotBlank()
                alpha = if (uriText.isBlank()) 0.45f else 1f
                setOnCheckedChangeListener { _, checked ->
                    prefs.edit().putBoolean(
                        JarvisNotificationListener.PREF_APP_TTS_AFTER_AUDIO_PREFIX + app.packageName,
                        checked
                    ).apply()
                }
            }
            row.addView(speakAfterAudio, marginParams(top = 5))
            list.addView(row, marginParams(top = 7))
        }
        box.addView(list)
        box.addView(text(
            "ध्यान दें: audio का access JARVIS में सुरक्षित URI permission से सेव होगा। App uninstall करने पर saved audio mappings हट जाएँगी।",
            10f, Color.rgb(205, 172, 122), false
        ), marginParams(top = 9))
        return box
    }

    private fun installedLaunchableApps(): List<NotificationAudioApp> {
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return runCatching {
            packageManager.queryIntentActivities(launcherIntent, 0)
                .mapNotNull { resolve ->
                    val info = resolve.activityInfo ?: return@mapNotNull null
                    val appPackage = info.packageName ?: return@mapNotNull null
                    if (appPackage == packageName) return@mapNotNull null
                    NotificationAudioApp(
                        appPackage,
                        info.loadLabel(packageManager)?.toString()?.trim().orEmpty().ifBlank { appPackage }
                    )
                }
                .distinctBy { it.packageName }
                .sortedBy { it.label.lowercase(Locale.ROOT) }
        }.getOrDefault(emptyList())
    }

    private fun chooseNotificationAudio(appPackage: String) {
        pendingNotificationAudioPackage = appPackage
        val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try {
            startActivityForResult(picker, REQUEST_NOTIFICATION_AUDIO)
        } catch (e: Exception) {
            pendingNotificationAudioPackage = null
            Toast.makeText(this, "Audio picker नहीं खुला: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun notificationAudioDisplayName(uri: Uri): String {
        return runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst()) cursor.getString(index).orEmpty() else ""
            }.orEmpty()
        }.getOrDefault("").ifBlank { "Custom audio file" }
    }

    private fun playNotificationAudioPreview(appPackage: String) {
        val uriText = getSharedPreferences(JarvisNotificationListener.PREFS_NAME, MODE_PRIVATE)
            .getString(JarvisNotificationListener.PREF_APP_AUDIO_URI_PREFIX + appPackage, null)
            ?: return
        stopNotificationAudioPreview()
        try {
            val player = MediaPlayer()
            notificationAudioPreviewPlayer = player
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            player.setDataSource(this, Uri.parse(uriText))
            player.setOnPreparedListener { it.start() }
            player.setOnCompletionListener {
                it.release()
                if (notificationAudioPreviewPlayer === it) notificationAudioPreviewPlayer = null
                Toast.makeText(this, "Notification audio test पूरा हुआ।", Toast.LENGTH_SHORT).show()
            }
            player.setOnErrorListener { failed, _, _ ->
                runCatching { failed.release() }
                if (notificationAudioPreviewPlayer === failed) notificationAudioPreviewPlayer = null
                Toast.makeText(this, "यह audio file चल नहीं पाई। दूसरी MP3/WAV file चुनें।", Toast.LENGTH_LONG).show()
                true
            }
            player.prepareAsync()
        } catch (e: Exception) {
            stopNotificationAudioPreview()
            Toast.makeText(this, "Audio play नहीं हुआ: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun stopNotificationAudioPreview() {
        notificationAudioPreviewPlayer?.let { player ->
            runCatching { player.stop() }
            runCatching { player.release() }
        }
        notificationAudioPreviewPlayer = null
    }

    private fun removeNotificationAudio(appPackage: String) {
        val prefs = getSharedPreferences(JarvisNotificationListener.PREFS_NAME, MODE_PRIVATE)
        val key = JarvisNotificationListener.PREF_APP_AUDIO_URI_PREFIX + appPackage
        val old = prefs.getString(key, null)
        prefs.edit().remove(key).apply()
        if (!old.isNullOrBlank()) {
            runCatching {
                contentResolver.releasePersistableUriPermission(
                    Uri.parse(old), Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
        Toast.makeText(this, "इस app का custom notification audio हटा दिया।", Toast.LENGTH_SHORT).show()
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_NOTIFICATION_AUDIO) return
        val appPackage = pendingNotificationAudioPackage
        pendingNotificationAudioPackage = null
        if (resultCode != Activity.RESULT_OK || appPackage.isNullOrBlank()) return
        val uri = data?.data ?: return
        try {
            val grantedFlags = data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION
            contentResolver.takePersistableUriPermission(
                uri,
                if (grantedFlags != 0) grantedFlags else Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            val prefs = getSharedPreferences(JarvisNotificationListener.PREFS_NAME, MODE_PRIVATE)
            val audioKey = JarvisNotificationListener.PREF_APP_AUDIO_URI_PREFIX + appPackage
            val previousUri = prefs.getString(audioKey, null)
            if (!previousUri.isNullOrBlank() && previousUri != uri.toString()) {
                runCatching {
                    contentResolver.releasePersistableUriPermission(
                        Uri.parse(previousUri), Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
            }
            prefs.edit().putString(audioKey, uri.toString()).apply()
            Toast.makeText(this, "Custom notification audio इस app से attach हो गया।", Toast.LENGTH_LONG).show()
            openAppStoreScreen()
        } catch (e: Exception) {
            Toast.makeText(this, "Audio permission सेव नहीं हुई: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun permissionSetupCard(): View {
        val box = column().apply {
            background = rounded(Color.rgb(15, 27, 49), dp(16), Color.rgb(31, 75, 105), dp(1))
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        box.addView(text("पहली बार setup: Voice Core के लिए Microphone और Android notifications की अनुमति दें। Camera/Torch, Contacts, Calls, Location, Notification Access और Screen Control केवल संबंधित optional feature के लिए अलग से enable करें।", 12f, Color.rgb(158, 177, 200), false))
        box.addView(actionButton("ONE-TAP CORE PERMISSIONS", true) { requestCorePermissions() }, marginParams(top = 10))
        box.addView(actionButton("OPEN FULL PERMISSION CENTER  →", false) { showPage(4) }, marginParams(top = 7))
        return box
    }

    private fun permissionCenterCard(): View {
        val box = column().apply {
            background = rounded(Color.rgb(15, 27, 49), dp(16), Color.rgb(31, 75, 105), dp(1))
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        box.addView(text("यहाँ JARVIS की सभी मुख्य permissions और system capabilities का status है। हर Android special permission का अंतिम switch आपको खुद Allow करना होगा; JARVIS इन्हें bypass नहीं कर सकता।", 12f, Color.rgb(158, 177, 200), false))
        permissionCenterStatus = text("", 11f, Color.WHITE, false).apply {
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = rounded(Color.rgb(7, 13, 27), dp(10), Color.rgb(43, 80, 108), dp(1))
        }
        box.addView(permissionCenterStatus, marginParams(top = 9, bottom = 8))
        box.addView(text(
            "SCREEN CONTROL (OPTIONAL): Android Accessibility केवल तभी enable करें जब screen read/control इस्तेमाल करना हो। JARVIS “J” button double-tap या explicit voice command पर ही visible screen content पढ़ता है; password/editable fields text extraction से exclude और screenshot में redact होते हैं। Screenshot phone में save नहीं होता; visual analysis के लिए configured AI endpoint को भेजा जा सकता है। Accessibility service background में screen-content-change events collect नहीं करती।",
            11f, Color.rgb(205, 172, 122), false
        ), marginParams(bottom = 6))
        box.addView(actionButton("ALLOW CAMERA FOR FLASHLIGHT", false) { requestCameraPermission() },
            marginParams(bottom = 10))
        refreshPermissionCenterStatus()

        val actions = listOf(
            "ALLOW CORE PERMISSIONS" to { requestCorePermissions() },
            "CONTACTS + DIRECT CALL" to { requestPhonePermissions() },
            "INCOMING CALL ANSWER" to { requestIncomingCallPermission() },
            "NOTIFICATION ACCESS" to { openNotificationAccessSettings() },
            "BATTERY / BACKGROUND" to { requestBackgroundAllowance() },
            "EXACT ALARM ACCESS" to { requestExactAlarmAccess() },
            "XIAOMI AUTOSTART" to { openXiaomiAutostartSettings() },
            "APP NOTIFICATION SETTINGS" to { openAppNotificationSettings() },
            "SCREEN CONTROL / FLOATING BUTTON" to { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
            "APP INFO / PERMISSIONS" to { openAppInfoSettings() }
        )
        actions.chunked(2).forEachIndexed { groupIndex, group ->
            val sectionTitle = when (groupIndex) {
                0 -> "CORE PERMISSIONS & CONTACTS"
                1 -> "CALLS & NOTIFICATION ACCESS"
                2 -> "BACKGROUND & ALARM ACCESS"
                3 -> "DEVICE SETTINGS"
                4 -> "SCREEN ACCESS & APP PERMISSIONS"
                else -> null
            }
            if (sectionTitle != null) {
                box.addView(text(sectionTitle, 10f, Color.rgb(74, 199, 224), true),
                    marginParams(top = 12, bottom = 2))
            }
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            group.forEachIndexed { index, item ->
                row.addView(actionButton(item.first, index == 0 && group.first() == item) { item.second() },
                    LinearLayout.LayoutParams(0, dp(46), 1f).apply {
                        if (row.childCount == 0) marginEnd = dp(4) else marginStart = dp(4)
                    })
            }
            if (group.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, dp(46), 1f))
            box.addView(row, marginParams(top = 6))
        }
        box.addView(text(
            "ALARM + BACKGROUND RELIABILITY CHECKLIST\n" +
                "1. Android Settings → Apps → Special app access → Alarms & reminders → J.A.R.V.I.S Allow करें।\n" +
                "2. Xiaomi Settings → Apps → Permissions → Background autostart → J.A.R.V.I.S ON करें।\n" +
                "3. Settings → Apps → Manage apps → J.A.R.V.I.S → Battery saver → No restrictions चुनें।\n" +
                "4. Recent apps में JARVIS को lock रखें और app को Force stop न करें।\n" +
                "5. Android 14+ में alarm बजते समय background से microphone चालू नहीं किया जा सकता। Alarm अपने आप बजेगा; voice reply के लिए alarm notification में VOICE REPLY दबाएँ।",
            11f, Color.rgb(235, 219, 193), false
        ), marginParams(top = 12))
        return box
    }

    private fun refreshPermissionCenterStatus() {
        val microphone = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val camera = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val notifications = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val contacts = checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        val calls = checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        val answerCalls = checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED
        val power = getSystemService(PowerManager::class.java)
        val batteryFree = Build.VERSION.SDK_INT < 23 || (power?.isIgnoringBatteryOptimizations(packageName) == true)
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || JarvisAlarmScheduler.canScheduleExact(this)
        fun mark(value: Boolean) = if (value) "ALLOWED ✓" else "NEEDS ACTION"
        val rows = listOf(
            "1. Microphone / voice wake — " + mark(microphone),
            "2. Camera hardware / torch — " + mark(camera),
            "3. Android notifications — " + mark(notifications),
            "4. Contacts access — " + mark(contacts) + " (optional)",
            "5. Direct phone calls — " + mark(calls) + " (optional)",
            "6. Incoming call answer — " + mark(answerCalls) + " (optional)",
            "7. Notification listener — " + mark(hasNotificationAccess()),
            "8. Notification readout mode — " + if (getSharedPreferences(JarvisNotificationListener.PREFS_NAME, MODE_PRIVATE).getBoolean(JarvisNotificationListener.PREF_READ_CONTENT, false)) "SENDER + MESSAGE TEXT" else "SENDER + APP ONLY (DEFAULT)",
            "9. Battery optimisation exemption — " + mark(batteryFree),
            "10. Exact alarm scheduling — " + mark(exact),
            "11. Screen Control Accessibility — " + mark(JarvisScreenAutomationService.isAccessibilityEnabled(this)),
            "12. Boot receiver for saved alarms/tasks — DECLARED",
            "13. Foreground microphone service — DECLARED",
            "14. Foreground media playback service — DECLARED",
            "15. Internet access — DECLARED",
            "16. Network status access — DECLARED",
            "17. Wake lock / keep CPU awake — DECLARED",
            "18. Vibration feedback — DECLARED",
            "19. Android Clock alarm integration — DECLARED",
            "20. Xiaomi autostart — DEVICE SETTING"
        )
        permissionCenterStatus?.text = rows.joinToString("\n")
    }

    private fun requestCorePermissions() {
        val requested = mutableListOf(
            Manifest.permission.RECORD_AUDIO
        )
        if (Build.VERSION.SDK_INT >= 33) requested.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = requested.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) {
            Toast.makeText(this, "Core permissions पहले से Allow हैं।", Toast.LENGTH_LONG).show()
            refreshPermissionCenterStatus()
        } else {
            requestPermissions(missing.toTypedArray(), REQUEST_SETUP_PERMISSIONS)
        }
    }

    private fun requestCameraPermission() {
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Flashlight camera permission पहले से Allow है।", Toast.LENGTH_LONG).show()
            refreshPermissionCenterStatus()
            return
        }
        requestPermissions(arrayOf(Manifest.permission.CAMERA), REQUEST_SETUP_PERMISSIONS)
    }

    private fun openAppInfoSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun openAppNotificationSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        } catch (_: Exception) {
            openAppInfoSettings()
        }
    }

    private fun openXiaomiAutostartSettings() {
        val candidates = listOf(
            Intent().setComponent(android.content.ComponentName(
                "com.miui.securitycenter",
                "com.miui.permcenter.autostart.AutoStartManagementActivity"
            )),
            Intent("miui.intent.action.OP_AUTO_START").setPackage("com.miui.securitycenter")
        )
        for (candidate in candidates) {
            try {
                startActivity(candidate)
                return
            } catch (_: Exception) { }
        }
        Toast.makeText(this, "Xiaomi Autostart screen नहीं खुली। App info में Battery और Autostart विकल्प देखें।", Toast.LENGTH_LONG).show()
        openAppInfoSettings()
    }

    private fun openSettingsScreen(action: String, fallback: String = Settings.ACTION_SETTINGS) {
        try {
            startActivity(Intent(action))
        } catch (_: Exception) {
            try { startActivity(Intent(fallback)) }
            catch (_: Exception) { openAppInfoSettings() }
        }
    }

    private fun powerActionsCard(): View {
        val box = column().apply {
            background = rounded(Color.rgb(15, 27, 49), dp(16), Color.rgb(31, 75, 105), dp(1))
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        box.addView(text("14 extra system shortcuts — settings खुलेंगी; सुरक्षित switches Android के control में रहेंगे।", 11f, Color.rgb(158, 177, 200), false))
        val shortcuts = listOf<Pair<String, () -> Unit>>(
            "WI-FI / INTERNET" to { openSettingsScreen(if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIFI_SETTINGS, Settings.ACTION_WIFI_SETTINGS) },
            "BLUETOOTH" to { openSettingsScreen(Settings.ACTION_BLUETOOTH_SETTINGS) },
            "AIRPLANE MODE" to { openSettingsScreen(Settings.ACTION_AIRPLANE_MODE_SETTINGS) },
            "DISPLAY / BRIGHTNESS" to { openSettingsScreen(Settings.ACTION_DISPLAY_SETTINGS) },
            "SOUND / VOLUME" to { openSettingsScreen(Settings.ACTION_SOUND_SETTINGS) },
            "LOCATION" to { openSettingsScreen(Settings.ACTION_LOCATION_SOURCE_SETTINGS) },
            "BATTERY SAVER" to { openSettingsScreen(Settings.ACTION_BATTERY_SAVER_SETTINGS) },
            "APP NOTIFICATIONS" to { openAppNotificationSettings() },
            "PRIVACY" to { openSettingsScreen(Settings.ACTION_PRIVACY_SETTINGS) },
            "SECURITY" to { openSettingsScreen(Settings.ACTION_SECURITY_SETTINGS) },
            "STORAGE" to { openSettingsScreen(Settings.ACTION_INTERNAL_STORAGE_SETTINGS, Settings.ACTION_SETTINGS) },
            "ALL APPS" to { openSettingsScreen(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS) },
            "LANGUAGE / INPUT" to { openSettingsScreen(Settings.ACTION_INPUT_METHOD_SETTINGS) },
            "APP INFO" to { openAppInfoSettings() }
        )
        shortcuts.chunked(2).forEach { group ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            group.forEach { item ->
                row.addView(actionButton(item.first, false) { item.second() },
                    LinearLayout.LayoutParams(0, dp(46), 1f).apply {
                        if (row.childCount == 0) marginEnd = dp(4) else marginStart = dp(4)
                    })
            }
            if (group.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, dp(46), 1f))
            box.addView(row, marginParams(top = 6))
        }
        return box
    }

    private fun hasNotificationAccess(): Boolean {
        val enabledListeners = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty()
        return enabledListeners.split(':').any { component ->
            android.content.ComponentName.unflattenFromString(component)?.packageName == packageName
        }
    }

    private fun refreshNotificationAccessStatus() {
        notificationAccessStatus?.text = if (hasNotificationAccess()) "ACCESS ENABLED ✓  JARVIS notification access चालू है।"
        else "ACCESS NOT ENABLED • Android settings में JARVIS को Allow करें।"
    }

    private fun openNotificationAccessSettings() {
        try { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        catch (problem: Exception) {
            Toast.makeText(this, "Notification access settings नहीं खुलीं। App settings खोलें।", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    private fun aiMemoryCard(): View {
        val box = column().apply {
            background = rounded(Color.rgb(15, 27, 49), dp(16), Color.rgb(31, 75, 105), dp(1))
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        box.addView(text(
            "यहाँ अपने बारे में उपयोगी बातें और JARVIS का व्यवहार लिखें। उदाहरण: सुबह मुझे सख्ती से लेकिन सम्मान से जगाना; मेरे काम और लक्ष्य याद रखना; जवाब छोटे Hindi/Hinglish में देना।",
            12f, Color.rgb(158, 177, 200), false
        ))
        val prefs = getSharedPreferences(JarvisService.PROFILE_PREFS, MODE_PRIVATE)
        val notes = EditText(this).apply {
            hint = "मेरे लक्ष्य, रोज़ का routine, पसंद, महत्वपूर्ण बातें और JARVIS के लिए व्यवहार निर्देश…"
            setText(prefs.getString(JarvisService.PREF_AI_MEMORY, ""))
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(110, 132, 158))
            textSize = 13f
            minLines = 5
            maxLines = 10
            gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            background = rounded(Color.rgb(7, 13, 27), dp(10), Color.rgb(43, 80, 108), dp(1))
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        box.addView(notes, marginParams(top = 10))
        box.addView(actionButton("SAVE AI MEMORY", true) {
            prefs.edit().putString(JarvisService.PREF_AI_MEMORY, notes.text?.toString().orEmpty().trim().take(4000)).apply()
            Toast.makeText(this, "JARVIS की AI memory सेव हो गई।", Toast.LENGTH_LONG).show()
        }, marginParams(top = 10))
        box.addView(text(
            "Conversation history फोन के private storage में सेव होगी। AI को saved notes और हाल की बातचीत ही भेजी जाएगी; फोन की बाकी files अपने-आप नहीं पढ़ी जाएँगी।",
            10f, Color.rgb(125, 145, 170), false
        ), marginParams(top = 8))
        return box
    }

    private fun phoneCallingCard(): View {
        val box = column().apply {
            background = rounded(Color.rgb(15, 27, 49), dp(16), Color.rgb(31, 75, 105), dp(1))
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        val prefs = getSharedPreferences(JarvisService.PROFILE_PREFS, MODE_PRIVATE)
        val enabled = CheckBox(this).apply {
            text = "नाम बोलते ही matching contact को सीधे call करें"
            textSize = 13f
            setTextColor(Color.WHITE)
            buttonTintList = android.content.res.ColorStateList.valueOf(Color.rgb(73, 224, 243))
            isChecked = prefs.getBoolean(JarvisService.PREF_DIRECT_CALLS_ENABLED, false)
            setOnCheckedChangeListener { _, checked ->
                if (!checked) prefs.edit().putBoolean(JarvisService.PREF_DIRECT_CALLS_ENABLED, false).apply()
                else {
                    isChecked = false
                    requestPhonePermissions()
                }
            }
        }
        box.addView(enabled)
        box.addView(text(
            "एक ही contact साफ़ match हुआ तो दोबारा confirmation नहीं माँगेगा। एक से अधिक matching contact हुए तो नाम स्पष्ट करवाएगा। Emergency numbers पर call नहीं करेगा।",
            11f, Color.rgb(158, 177, 200), false
        ), marginParams(top = 6, bottom = 10))

        val directWhatsApp = CheckBox(this).apply {
            text = "WhatsApp message draft तैयार करें (Send आप दबाएँ)"
            textSize = 13f
            setTextColor(Color.WHITE)
            buttonTintList = android.content.res.ColorStateList.valueOf(Color.rgb(73, 224, 243))
            isChecked = prefs.getBoolean(JarvisService.PREF_DIRECT_WHATSAPP_ENABLED, false)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(JarvisService.PREF_DIRECT_WHATSAPP_ENABLED, checked).apply()
            }
        }
        box.addView(directWhatsApp, marginParams(top = 7))
        box.addView(text(
            "ON करने के बाद स्पष्ट ‘WhatsApp message भेजो’ command, बोला हुआ पूरा number और message लेकर chat में draft खोलेगा। नंबर और message जाँचकर Send आप खुद दबाएँगे; JARVIS कभी auto-send नहीं करेगा।",
            11f, Color.rgb(158, 177, 200), false
        ), marginParams(top = 4, bottom = 8))
        box.addView(actionButton("OPEN SCREEN CONTROL ACCESSIBILITY", false) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }, marginParams(bottom = 8))
        box.addView(actionButton("GRANT CONTACTS + PHONE PERMISSION", false) {
            requestPhonePermissions()
        }, marginParams(bottom = 7))
        box.addView(actionButton("GRANT INCOMING CALL ANSWER", false) {
            requestIncomingCallPermission()
        })
        return box
    }

    private fun requestPhonePermissions() {
        val needed = arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE)
        val missing = needed.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) {
            getSharedPreferences(JarvisService.PROFILE_PREFS, MODE_PRIVATE).edit()
                .putBoolean(JarvisService.PREF_DIRECT_CALLS_ENABLED, true).apply()
            Toast.makeText(this, "Hands-free contact calling चालू है।", Toast.LENGTH_LONG).show()
            pageViews.remove(activePage)
            showPage(activePage)
        } else {
            requestPermissions(missing.toTypedArray(), REQUEST_PHONE_PERMISSIONS)
        }
    }

    private fun requestIncomingCallPermission() {
        if (checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Incoming call answer permission पहले से Allow है।", Toast.LENGTH_LONG).show()
            refreshPermissionCenterStatus()
        } else {
            requestPermissions(arrayOf(Manifest.permission.ANSWER_PHONE_CALLS), REQUEST_INCOMING_CALL_PERMISSION)
        }
    }

    private fun startManualListening() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissionsAndStart()
            return
        }
        val intent = Intent(this, JarvisService::class.java).setAction(JarvisService.ACTION_MANUAL_LISTEN)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
            serviceActive = true
            orb.setListening(true)
            micButton.text = "■"
            status.text = "स्थिति: Manual listening…"
            detail.text = "अब अपना command बोलिए।"
        } catch (e: Exception) {
            detail.text = "Manual microphone शुरू नहीं हुआ: ${e.message}"
            Toast.makeText(this, "Microphone service शुरू नहीं हुई।", Toast.LENGTH_LONG).show()
        }
    }

    private fun aiSettingsCard(): View {
        val box = column().apply {
            background = rounded(Color.rgb(6, 21, 39), dp(17), Color.rgb(16, 155, 204), dp(1))
            setPadding(dp(14), dp(13), dp(14), dp(14))
        }
        // Keep the API-key entry screen out of screenshots, screen recordings and Recents previews.
        box.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            }
            override fun onViewDetachedFromWindow(view: View) {
                window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            }
        })

        box.addView(text(
            "Gemini API Key सीधे यहाँ डालें। Verify होने के बाद J.A.R.V.I.S voice AI सीधे Google Gemini से जुड़ेगा।",
            12f, Color.rgb(184, 211, 232), false
        ))

        val apiKeyField = EditText(this).apply {
            setSingleLine(true)
            hint = "अपनी Gemini API Key यहाँ paste करें"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(119, 150, 180))
            textSize = 13f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            setTextIsSelectable(false)
            background = rounded(Color.rgb(3, 11, 24), dp(11), Color.rgb(34, 132, 175), dp(1))
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val keyRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        keyRow.addView(apiKeyField, LinearLayout.LayoutParams(0, dp(50), 1f))
        val showHide = TextView(this).apply {
            text = "SHOW"
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(65, 219, 244))
            setPadding(dp(9), 0, dp(3), 0)
            setOnClickListener {
                val reveal = text == "SHOW"
                val cursor = apiKeyField.selectionStart.coerceAtLeast(0)
                apiKeyField.inputType = InputType.TYPE_CLASS_TEXT or
                    (if (reveal) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_TEXT_VARIATION_PASSWORD) or
                    InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                apiKeyField.setSelection(cursor.coerceAtMost(apiKeyField.text?.length ?: 0))
                text = if (reveal) "HIDE" else "SHOW"
            }
        }
        keyRow.addView(showHide, LinearLayout.LayoutParams(dp(54), dp(50)))
        box.addView(text("GEMINI API KEY", 10f, Color.rgb(63, 217, 241), true), marginParams(top = 11, bottom = 5))
        box.addView(keyRow)

        val directStatus = text("", 11f, Color.rgb(129, 212, 184), false).apply {
            setPadding(0, dp(8), 0, dp(7))
        }
        fun refreshDirectStatus() {
            directStatus.text = when {
                JarvisAiSettings.hasUnreadableGeminiApiKey(this@MainActivity) ->
                    "Saved Gemini key इस install पर unlock नहीं हुई। नई API Key दोबारा verify करें।"
                JarvisAiSettings.hasGeminiApiKey(this@MainActivity) ->
                    "SECURE KEY SAVED ✓  Direct Gemini mode • model: " + JarvisAiSettings.geminiModel(this@MainActivity)
                else -> "API Key अभी save नहीं है। पहले Google AI Studio से key लें।"
            }
        }
        refreshDirectStatus()
        box.addView(directStatus)

        box.addView(actionButton("SAVE & VERIFY GEMINI API KEY", true) {
            var candidateKey = apiKeyField.text?.toString().orEmpty().trim()
            if (candidateKey.isBlank()) candidateKey = JarvisAiSettings.geminiApiKey(this@MainActivity)
            if (candidateKey.isBlank()) {
                directStatus.text = "पहले अपनी Gemini API Key paste करें।"
                Toast.makeText(this@MainActivity, "Gemini API Key दर्ज करें।", Toast.LENGTH_LONG).show()
                return@actionButton
            }
            val shouldSaveNewKey = apiKeyField.text?.isNotBlank() == true
            directStatus.text = "Google Gemini से secure connection जाँचा जा रहा है…"
            Thread({
                try {
                    val clipboardSecret = if (shouldSaveNewKey) candidateKey else ""
                    val model = GeminiDirectClient.verifyApiKey(candidateKey)
                    val saved = if (shouldSaveNewKey) {
                        JarvisAiSettings.saveGeminiApiKey(this@MainActivity, candidateKey, model)
                    } else {
                        true
                    }
                    candidateKey = ""
                    if (!saved) throw IllegalStateException("API Key Android Keystore में secure save नहीं हुई।")
                    runOnUiThread {
                        if (clipboardSecret.isNotBlank()) {
                            runCatching {
                                val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                val copiedText = clipboard.primaryClip?.takeIf { it.itemCount > 0 }
                                    ?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString()?.trim().orEmpty()
                                if (copiedText == clipboardSecret) {
                                    if (Build.VERSION.SDK_INT >= 28) clipboard.clearPrimaryClip()
                                    else clipboard.setPrimaryClip(android.content.ClipData.newPlainText("", ""))
                                }
                            }
                        }
                        apiKeyField.text?.clear()
                        showHide.text = "SHOW"
                        apiKeyField.inputType = InputType.TYPE_CLASS_TEXT or
                            InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                        refreshDirectStatus()
                        Toast.makeText(this@MainActivity,
                            "Gemini API connected ✓  Model: " + model, Toast.LENGTH_LONG).show()
                    }
                } catch (error: Exception) {
                    candidateKey = ""
                    val message = error.message?.take(350).orEmpty().ifBlank { "Gemini API verification असफल हुई।" }
                    runOnUiThread {
                        directStatus.text = message
                        Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
                    }
                }
            }, "Jarvis-Gemini-Key-Verify").start()
        }, LinearLayout.LayoutParams(-1, dp(50)))

        box.addView(actionButton("GOOGLE AI STUDIO खोलें  ↗", false) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/app/apikey")))
            } catch (_: Exception) {
                Toast.makeText(this@MainActivity, "Google AI Studio link नहीं खुल पाया। Browser में aistudio.google.com/app/apikey खोलें।",
                    Toast.LENGTH_LONG).show()
            }
        }, marginParams(top = 8))

        box.addView(actionButton("CLEAR SAVED GEMINI API KEY", false) {
            android.app.AlertDialog.Builder(this@MainActivity)
                .setTitle("Gemini API Key हटाएँ?")
                .setMessage("इस device से encrypted Gemini API Key और चुना हुआ model हट जाएगा। JARVIS फिर optional backend connection इस्तेमाल करेगा।")
                .setNegativeButton("CANCEL", null)
                .setPositiveButton("CLEAR KEY") { _, _ ->
                    JarvisAiSettings.clearGeminiApiKey(this@MainActivity)
                    apiKeyField.text?.clear()
                    refreshDirectStatus()
                    Toast.makeText(this@MainActivity, "Gemini API Key इस device से हटा दी गई।", Toast.LENGTH_LONG).show()
                }.show()
        }, marginParams(top = 7))

        val steps = column().apply {
            background = rounded(Color.rgb(239, 249, 253), dp(13), Color.rgb(168, 220, 235), dp(1))
            setPadding(dp(12), dp(11), dp(12), dp(11))
        }
        steps.addView(text("GEMINI API KEY कैसे पाएँ?", 15f, Color.rgb(4, 24, 42), true))
        steps.addView(text("1. ऊपर Google AI Studio खोलें।", 12f, Color.rgb(8, 29, 48), true), marginParams(top = 8))
        steps.addView(text("2. अपने Google Account से sign in करें और Get API key → Create API key दबाएँ।", 12f, Color.rgb(8, 29, 48), false), marginParams(top = 4))
        steps.addView(text("3. बनी हुई key Copy करें, J.A.R.V.I.S में वापस आएँ और ऊपर वाले बॉक्स में Paste करें।", 12f, Color.rgb(8, 29, 48), false), marginParams(top = 4))
        steps.addView(text("4. SAVE & VERIFY दबाएँ। “SECURE KEY SAVED” आने पर Direct Gemini mode तैयार है।", 12f, Color.rgb(8, 29, 48), false), marginParams(top = 4))
        box.addView(steps, marginParams(top = 12))

        val privacy = column().apply {
            background = rounded(Color.rgb(27, 20, 16), dp(11), Color.rgb(179, 108, 58), dp(1))
            setPadding(dp(11), dp(9), dp(11), dp(9))
        }
        privacy.addView(text("SECURITY & PRIVACY", 11f, Color.rgb(255, 195, 125), true))
        privacy.addView(text(
            "• Key Android Keystore की non-exportable AES-GCM key से encrypt होकर private app storage में रहती है।\n" +
            "• Key APK, GitHub, Render, logs या Android backup में नहीं जाती; save के बाद input खाली हो जाता है।\n" +
            "• इस screen पर screenshot और screen recording रोकी जाती है। Key केवल secure HTTPS header में Google को भेजी जाती है।\n" +
            "• 100% hack-proof कोई on-device key नहीं होती। Rooted/tampered phone से runtime में key misuse हो सकती है; Google Cloud में API restriction और usage limits लगाएँ।",
            10f, Color.rgb(244, 229, 214), false
        ), marginParams(top = 5))
        box.addView(privacy, marginParams(top = 10))

        val backendToggle = actionButton("OPTIONAL BACKEND CONNECTION  ▾", false) { }
        val backendBox = column().apply {
            background = rounded(Color.rgb(15, 27, 49), dp(14), Color.rgb(31, 75, 105), dp(1))
            setPadding(dp(12), dp(11), dp(12), dp(12))
            visibility = View.GONE
        }
        backendBox.addView(text(
            "यह connection PDF/Document import, Plugins/OAuth और cloud sync जैसी server सुविधाओं के लिए है। Direct Gemini Key से voice AI और user-approved Screen Understanding सीधे Google से चलते हैं।",
            11f, Color.rgb(158, 177, 200), false
        ))
        val endpoint = EditText(this).apply {
            setSingleLine(true)
            hint = "अपना HTTPS backend URL यहाँ paste करें"
            setText(JarvisAiSettings.endpoint(this@MainActivity))
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(110, 132, 158))
            textSize = 13f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            background = rounded(Color.rgb(7, 13, 27), dp(10), Color.rgb(43, 80, 108), dp(1))
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        backendBox.addView(text("BACKEND HTTPS URL", 10f, Color.rgb(74, 199, 224), true), marginParams(top = 9, bottom = 4))
        backendBox.addView(endpoint, LinearLayout.LayoutParams(-1, dp(46)))
        val backendToken = EditText(this).apply {
            setSingleLine(true)
            hint = "Saved backend token hidden • paste to replace"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(110, 132, 158))
            textSize = 12f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            background = rounded(Color.rgb(7, 13, 27), dp(10), Color.rgb(43, 80, 108), dp(1))
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        backendBox.addView(text("BACKEND ACCESS TOKEN", 10f, Color.rgb(74, 199, 224), true), marginParams(top = 9, bottom = 4))
        backendBox.addView(backendToken, LinearLayout.LayoutParams(-1, dp(46)))
        val backendStatus = text("", 11f, Color.rgb(125, 190, 174), false).apply {
            setPadding(0, dp(6), 0, dp(6))
        }
        fun refreshBackendStatus() {
            backendStatus.text = when {
                JarvisAiSettings.hasUnreadableSavedToken(this@MainActivity) -> "Saved backend token unlock नहीं हुआ। Current token दोबारा paste करें।"
                JarvisAiSettings.endpoint(this@MainActivity).isBlank() -> "Optional backend URL अभी दर्ज नहीं है।"
                JarvisAiSettings.hasToken(this@MainActivity) -> "Backend app token इस device पर encrypted save है।"
                else -> "Backend URL दर्ज है; app token अभी save नहीं है।"
            }
        }
        refreshBackendStatus()
        backendBox.addView(backendStatus)
        backendBox.addView(actionButton("SAVE BACKEND SETTINGS", false) {
            val newEndpoint = endpoint.text?.toString().orEmpty()
            val newToken = backendToken.text?.toString().orEmpty()
            if (newToken.isBlank() && !JarvisAiSettings.hasToken(this@MainActivity)) {
                Toast.makeText(this@MainActivity, "Render का JARVIS_CLIENT_TOKEN paste करें।", Toast.LENGTH_LONG).show()
            } else if (JarvisAiSettings.save(this@MainActivity, newEndpoint, newToken)) {
                backendToken.text?.clear()
                refreshBackendStatus()
                Toast.makeText(this@MainActivity, "Optional backend settings saved.", Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this@MainActivity, "Valid HTTPS backend URL दर्ज करें।", Toast.LENGTH_LONG).show()
            }
        }, marginParams(top = 7))
        backendBox.addView(actionButton("VERIFY BACKEND TOKEN", false) {
            val endpointValue = endpoint.text?.toString().orEmpty().trim()
            val tokenValue = backendToken.text?.toString().orEmpty().trim()
                .ifBlank { JarvisAiSettings.token(this@MainActivity) }
            if (!endpointValue.startsWith("https://", ignoreCase = true) || tokenValue.isBlank()) {
                Toast.makeText(this@MainActivity, "HTTPS URL और JARVIS_CLIENT_TOKEN दोनों दर्ज करें।", Toast.LENGTH_LONG).show()
            } else {
                backendStatus.text = "Backend token verify हो रहा है…"
                Thread({
                    try {
                        val result = AssistantBackendClient.testConnection(endpointValue, tokenValue)
                        runOnUiThread {
                            backendStatus.text = if (result.optBoolean("aiConfigured", false))
                                "BACKEND TOKEN ACCEPTED ✓  AI backend configured है।"
                            else "TOKEN ACCEPTED ✓  Render में GEMINI_API_KEY configure नहीं है।"
                            backendToken.text?.clear()
                        }
                    } catch (error: Exception) {
                        val message = error.message.orEmpty().take(300).ifBlank { "Backend token verify नहीं हुआ।" }
                        runOnUiThread { backendStatus.text = message }
                    }
                }, "Jarvis-Backend-Token-Check").start()
            }
        }, marginParams(top = 6))
        backendBox.addView(actionButton("CLEAR SAVED BACKEND TOKEN", false) {
            android.app.AlertDialog.Builder(this@MainActivity)
                .setTitle("Backend token हटाएँ?")
                .setMessage("यह केवल इस device पर saved app token हटाएगा।")
                .setNegativeButton("CANCEL", null)
                .setPositiveButton("CLEAR") { _, _ ->
                    JarvisAiSettings.clearToken(this@MainActivity)
                    refreshBackendStatus()
                }.show()
        }, marginParams(top = 6))

        backendToggle.setOnClickListener {
            val expand = backendBox.visibility != View.VISIBLE
            backendBox.visibility = if (expand) View.VISIBLE else View.GONE
            backendToggle.text = if (expand) "OPTIONAL BACKEND CONNECTION  ▴" else "OPTIONAL BACKEND CONNECTION  ▾"
        }
        box.addView(backendToggle, marginParams(top = 12))
        box.addView(backendBox)
        return box
    }

    private fun profileCard(): View {
        val box = column()
        val prefs = getSharedPreferences(JarvisService.PROFILE_PREFS, MODE_PRIVATE)
        val name = EditText(this).apply {
            setSingleLine(true)
            hint = "उदाहरण: Nikhil"
            setText(prefs.getString(JarvisService.PREF_USER_NAME, ""))
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(110, 132, 158))
            textSize = 14f
            background = rounded(Color.rgb(7, 13, 27), dp(10), Color.rgb(43, 80, 108), dp(1))
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val title = EditText(this).apply {
            setSingleLine(true)
            hint = "मुझे क्या कहकर बुलाना है? जैसे Boss / बॉस"
            setText(prefs.getString(JarvisService.PREF_USER_TITLE, ""))
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(110, 132, 158))
            textSize = 14f
            background = rounded(Color.rgb(7, 13, 27), dp(10), Color.rgb(43, 80, 108), dp(1))
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        box.addView(text("YOUR NAME", 10f, Color.rgb(74, 199, 224), true))
        box.addView(name, LinearLayout.LayoutParams(-1, dp(48)))
        box.addView(text("PREFERRED WAY TO ADDRESS YOU", 10f, Color.rgb(74, 199, 224), true), marginParams(top = 10, bottom = 4))
        box.addView(title, LinearLayout.LayoutParams(-1, dp(48)))
        box.addView(text("नाम और संबोधन सेव करें। JARVIS अगली बातचीत में इसी नाम से बुलाएगा।", 11f, Color.rgb(158, 177, 200), false), marginParams(top = 8))
        box.addView(actionButton("SAVE MY PROFILE", true) {
            prefs.edit()
                .putString(JarvisService.PREF_USER_NAME, name.text?.toString().orEmpty().trim())
                .putString(JarvisService.PREF_USER_TITLE, title.text?.toString().orEmpty().trim())
                .apply()
            Toast.makeText(this, "आपका नाम और संबोधन सेव हो गया।", Toast.LENGTH_LONG).show()
        }, marginParams(top = 10))
        return box
    }

    private fun wakeWordsCard(): View {
        val box = column().apply {
            background = rounded(Color.rgb(15, 27, 49), dp(16), Color.rgb(31, 75, 105), dp(1))
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        box.addView(text(
            "किस नाम से JARVIS को सुनना है, कौन-सा बंद रखना है और अपना नया wake name भी कभी भी जोड़ें या बदलें।",
            12f, Color.rgb(158, 177, 200), false
        ))
        val prefs = getSharedPreferences(JarvisService.PROFILE_PREFS, MODE_PRIVATE)
        val options = listOf(
            "Jarvis" to "wake_phrase_jarvis",
            "Hello Jarvis" to "wake_phrase_hello_jarvis",
            "Hi Jarvis" to "wake_phrase_hi_jarvis",
            "Wake up Jarvis" to "wake_phrase_wake_up_jarvis",
            "Hey Jarvis" to "wake_phrase_hey_jarvis"
        )
        val checks = options.map { (label, key) ->
            CheckBox(this).apply {
                text = label
                textSize = 14f
                setTextColor(Color.WHITE)
                buttonTintList = android.content.res.ColorStateList.valueOf(Color.rgb(73, 224, 243))
                isChecked = prefs.getBoolean(key, true)
            }.also { box.addView(it, marginParams(top = 4)) }
        }
        val aliases = CheckBox(this).apply {
            text = "Jervis / Charvis जैसे pronunciation variants भी पहचानें"
            textSize = 12f
            setTextColor(Color.WHITE)
            buttonTintList = android.content.res.ColorStateList.valueOf(Color.rgb(73, 224, 243))
            isChecked = prefs.getBoolean("wake_phrase_phonetic_aliases", true)
        }
        box.addView(aliases, marginParams(top = 8))

        box.addView(text("CUSTOM WAKE NAMES", 10f, Color.rgb(74, 199, 224), true), marginParams(top = 14, bottom = 5))
        box.addView(text(
            "English letters में छोटा नाम लिखें। उदाहरण: Friday, Athena, Boss Assistant. नाम बदलना हो तो नीचे edit करके Save करें।",
            11f, Color.rgb(158, 177, 200), false
        ))
        val savedRows = column()
        val rowEditors = mutableListOf<Triple<EditText, EditText, CheckBox>>()

        fun addCustomRow(name: String, enabled: Boolean, pronunciation: String = "") {
            val rowContainer = column()
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(Color.rgb(7, 13, 27), dp(10), Color.rgb(43, 80, 108), dp(1))
                setPadding(dp(7), dp(4), dp(7), dp(4))
            }
            val entry = EditText(this).apply {
                setSingleLine(true)
                hint = "Wake name"
                setText(name)
                setTextColor(Color.WHITE)
                setHintTextColor(Color.rgb(110, 132, 158))
                textSize = 13f
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
                background = null
                isEnabled = true
            }
            val active = CheckBox(this).apply {
                text = "ON"
                textSize = 10f
                setTextColor(Color.WHITE)
                buttonTintList = android.content.res.ColorStateList.valueOf(Color.rgb(73, 224, 243))
                isChecked = enabled
            }
            val remove = actionButton("×", false) {
                rowEditors.removeAll { it.first === entry }
                savedRows.removeView(rowContainer)
            }.apply { textSize = 19f; setPadding(dp(10), dp(5), dp(10), dp(5)) }
            row.addView(entry, LinearLayout.LayoutParams(0, dp(44), 1f))
            row.addView(active)
            row.addView(remove, LinearLayout.LayoutParams(dp(42), dp(42)))
            rowContainer.addView(row)
            val pronunciationInput = EditText(this).apply {
                setSingleLine(true)
                hint = "Optional phonetic phones, e.g. JH AA1 R V IH0 S"
                setText(pronunciation)
                setTextColor(Color.WHITE)
                setHintTextColor(Color.rgb(110, 132, 158))
                textSize = 11f
                inputType = InputType.TYPE_CLASS_TEXT
                background = rounded(Color.rgb(7, 13, 27), dp(8), Color.rgb(43, 80, 108), dp(1))
                setPadding(dp(10), dp(7), dp(10), dp(7))
            }
            rowContainer.addView(pronunciationInput, marginParams(top = 4))
            savedRows.addView(rowContainer, marginParams(top = 7))
            rowEditors.add(Triple(entry, pronunciationInput, active))
        }

        val storedNames = runCatching {
            val array = JSONArray(prefs.getString(JarvisService.PREF_CUSTOM_WAKE_NAMES, "[]"))
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val name = item.optString("name").trim()
                if (name.isBlank()) null else Triple(name, item.optBoolean("enabled", true), item.optString("pronunciation"))
            }
        }.getOrDefault(emptyList())
        storedNames.forEach { addCustomRow(it.first, it.second, it.third) }
        box.addView(savedRows)

        val newName = EditText(this).apply {
            hint = "नया wake name लिखें (जैसे Friday)"
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(110, 132, 158))
            textSize = 13f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            background = rounded(Color.rgb(7, 13, 27), dp(10), Color.rgb(43, 80, 108), dp(1))
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val addRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        addRow.addView(newName, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(7) })
        addRow.addView(actionButton("＋", true) {
            val value = newName.text?.toString().orEmpty().trim()
                .replace(Regex("[^A-Za-z ]"), " ")
                .replace(Regex("\\s+"), " ").trim()
            if (value.length !in 2..32) {
                Toast.makeText(this, "2 से 32 English letters का नाम लिखें।", Toast.LENGTH_LONG).show()
            } else if (rowEditors.any { it.first.text.toString().equals(value, true) }) {
                Toast.makeText(this, "यह नाम पहले से जुड़ा है।", Toast.LENGTH_SHORT).show()
            } else {
                addCustomRow(value, true)
                newName.text?.clear()
            }
        }, LinearLayout.LayoutParams(dp(54), dp(48)))
        box.addView(addRow, marginParams(top = 8))
        val newPronunciation = EditText(this).apply {
            hint = "Optional phonetic phones: JH AA1 R V IH0 S"
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(110, 132, 158))
            textSize = 12f
            inputType = InputType.TYPE_CLASS_TEXT
            background = rounded(Color.rgb(7, 13, 27), dp(10), Color.rgb(43, 80, 108), dp(1))
            setPadding(dp(12), dp(9), dp(12), dp(9))
        }
        box.addView(newPronunciation, marginParams(top = 6))
        box.addView(text(
            "Pronunciation केवल single-word wake name के लिए है। CMU phoneme format में लिखें; उदाहरण: Athena = AH0 TH IY1 N AH0. खाली छोड़ने पर CMU dictionary का उच्चारण इस्तेमाल होगा।",
            10f, Color.rgb(158, 177, 200), false
        ), marginParams(top = 5))

        val sensitivityLabel = text("", 11f, Color.WHITE, true)
        val sensitivity = SeekBar(this).apply {
            max = 2
            progress = prefs.getInt(JarvisService.PREF_WAKE_SENSITIVITY, 2).coerceIn(0, 2)
        }
        fun updateSensitivityLabel() {
            sensitivityLabel.text = when (sensitivity.progress) {
                0 -> "WAKE SENSITIVITY: CONSERVATIVE"
                2 -> "WAKE SENSITIVITY: SENSITIVE • false activation बढ़ सकती है"
                else -> "WAKE SENSITIVITY: NORMAL"
            }
        }
        sensitivity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) = updateSensitivityLabel()
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        updateSensitivityLabel()
        box.addView(sensitivityLabel, marginParams(top = 12, bottom = 4))
        box.addView(sensitivity, LinearLayout.LayoutParams(-1, dp(42)))
        box.addView(actionButton("SAVE WAKE SETTINGS", true) {
            if (checks.none { it.isChecked } && rowEditors.none { it.third.isChecked }) {
                Toast.makeText(this, "कम से कम एक wake name चालू रखें।", Toast.LENGTH_LONG).show()
                return@actionButton
            }
            val newPron = newPronunciation.text?.toString().orEmpty().trim().uppercase(Locale.ROOT)
            val newWakeName = newName.text?.toString().orEmpty().trim()
            val pronunciationPattern = Regex("[A-Z]{1,2}[0-2]?(\\s+[A-Z]{1,2}[0-2]?)*")
            val invalidPronunciation = rowEditors.any { (entry, pronField, _) ->
                val rowName = entry.text?.toString().orEmpty().trim()
                val pron = pronField.text?.toString().orEmpty().trim().uppercase(Locale.ROOT)
                pron.isNotBlank() && (rowName.contains(" ") || !pron.matches(pronunciationPattern))
            } || (newPron.isNotBlank() &&
                (newWakeName.contains(" ") || !newPron.matches(pronunciationPattern)))
            if (invalidPronunciation) {
                Toast.makeText(this, "Pronunciation के लिए एक शब्द का नाम और CMU phones लिखें, जैसे AH0 TH IY1 N AH0।", Toast.LENGTH_LONG).show()
                return@actionButton
            }
            val custom = JSONArray()
            rowEditors.forEach { (entry, pronField, active) ->
                val name = entry.text?.toString().orEmpty().trim()
                    .replace(Regex("[^A-Za-z ]"), " ")
                    .replace(Regex("\\s+"), " ").trim()
                if (name.length in 2..32) {
                    custom.put(org.json.JSONObject()
                        .put("name", name)
                        .put("enabled", active.isChecked)
                        .put("pronunciation", pronField.text?.toString().orEmpty().trim().uppercase(Locale.ROOT)))
                }
            }
            val editor = prefs.edit()
            options.forEachIndexed { index, pair -> editor.putBoolean(pair.second, checks[index].isChecked) }
            editor.putBoolean("wake_phrase_phonetic_aliases", aliases.isChecked)
            editor.putInt(JarvisService.PREF_WAKE_SENSITIVITY, sensitivity.progress)
            editor.putString(JarvisService.PREF_CUSTOM_WAKE_NAMES, custom.toString())
            editor.apply()
            pageViews.remove(4)
            val wasRunning = getSharedPreferences(JarvisService.PREFS, MODE_PRIVATE)
                .getBoolean(JarvisService.PREF_RUNNING, false)
            if (wasRunning) {
                stopService(Intent(this, JarvisService::class.java))
                val restart = Intent(this, JarvisService::class.java)
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(restart) else startService(restart)
                } catch (error: Exception) {
                    Toast.makeText(this, "Wake names सेव हैं। Voice Core को manually restart करें।", Toast.LENGTH_LONG).show()
                    return@actionButton
                }
            }
            Toast.makeText(this, "Wake names और phonetic pronunciation सेव हो गए; Voice Core update हो रहा है।", Toast.LENGTH_LONG).show()
        }, marginParams(top = 10))
        return box
    }

    private fun voiceSettingsCard(): View {
        val box = column()
        val prefs = getSharedPreferences(JarvisService.PROFILE_PREFS, MODE_PRIVATE)
        box.addView(text(
            "सिर्फ आपके फोन में installed TTS engines और voice data इस्तेमाल होंगे। कोई cloud API या paid voice service नहीं।",
            12f, Color.rgb(158, 177, 200), false
        ))

        val engineSpinner = Spinner(this)
        val engineOptions = mutableListOf<TextToSpeech.EngineInfo?>()
        val engineLabels = mutableListOf("System default engine")
        engineOptions.add(null)
        engineSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, engineLabels)
        box.addView(text("PHONE TTS ENGINE", 10f, Color.rgb(74, 199, 224), true), marginParams(top = 10, bottom = 4))
        box.addView(engineSpinner, LinearLayout.LayoutParams(-1, dp(50)))

        val languageSpinner = Spinner(this)
        languageSpinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item,
            listOf("Hindi voices", "English voices", "All languages")
        )
        box.addView(text("LANGUAGE", 10f, Color.rgb(74, 199, 224), true), marginParams(top = 8, bottom = 4))
        box.addView(languageSpinner, LinearLayout.LayoutParams(-1, dp(46)))

        val genderSpinner = Spinner(this)
        genderSpinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item,
            listOf("All system voices", "Male (only if engine labels it)", "Female (only if engine labels it)")
        )
        box.addView(text("VOICE CHARACTER FILTER", 10f, Color.rgb(74, 199, 224), true), marginParams(top = 8, bottom = 4))
        box.addView(genderSpinner, LinearLayout.LayoutParams(-1, dp(46)))

        val voiceSpinner = Spinner(this)
        voiceSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, listOf("Load voices first"))
        box.addView(text("INSTALLED VOICES", 10f, Color.rgb(74, 199, 224), true), marginParams(top = 8, bottom = 4))
        box.addView(voiceSpinner, LinearLayout.LayoutParams(-1, dp(50)))
        val state = text("फोन के TTS engines की सूची पढ़ी जा रही है…", 11f, Color.rgb(158, 177, 200), false)
        box.addView(state, marginParams(top = 7))

        val pitchLabel = text("", 11f, Color.WHITE, true)
        box.addView(pitchLabel, marginParams(top = 10))
        val pitchSeek = SeekBar(this).apply {
            max = 18
            progress = (((prefs.getFloat(JarvisService.PREF_TTS_PITCH, 1.0f) - 0.6f) / 0.05f).toInt()).coerceIn(0, 18)
        }
        box.addView(pitchSeek, LinearLayout.LayoutParams(-1, dp(40)))
        val rateLabel = text("", 11f, Color.WHITE, true)
        box.addView(rateLabel, marginParams(top = 4))
        val rateSeek = SeekBar(this).apply {
            max = 12
            progress = (((prefs.getFloat(JarvisService.PREF_TTS_RATE, 1.0f) - 0.7f) / 0.05f).toInt()).coerceIn(0, 12)
        }
        box.addView(rateSeek, LinearLayout.LayoutParams(-1, dp(40)))
        fun pitchValue() = 0.6f + pitchSeek.progress * 0.05f
        fun rateValue() = 0.7f + rateSeek.progress * 0.05f
        fun updateSliders() {
            pitchLabel.text = "VOICE PITCH: " + String.format(Locale.US, "%.2f", pitchValue()) +
                if (pitchValue() < 0.95f) " • lower/deeper tone (not a new male character)" else " • normal / higher"
            rateLabel.text = "SPEAKING SPEED: " + String.format(Locale.US, "%.2f", rateValue())
        }
        pitchSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) = updateSliders()
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        rateSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) = updateSliders()
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        updateSliders()

        val availableVoices = mutableListOf<Voice>()
        var activeEnginePackage = ""
        var loadedEnginePackage = ""
        var shownVoices = mutableListOf<Voice>()
        var engineListLoaded = false

        fun voiceGender(voice: Voice): String {
            val metadata = (voice.name + " " + voice.features.joinToString(" ")).lowercase(Locale.ROOT)
            return when {
                Regex("""(^|[^a-z])female([^a-z]|$)""").containsMatchIn(metadata) -> "female"
                Regex("""(^|[^a-z])male([^a-z]|$)""").containsMatchIn(metadata) -> "male"
                else -> "unknown"
            }
        }

        fun renderVoiceList() {
            val langMode = languageSpinner.selectedItemPosition
            val genderMode = genderSpinner.selectedItemPosition
            val filtered = availableVoices.filter { voice ->
                val languageOk = when (langMode) {
                    0 -> voice.locale.language == "hi"
                    1 -> voice.locale.language == "en"
                    else -> true
                }
                val gender = voiceGender(voice)
                val genderOk = when (genderMode) {
                    1 -> gender == "male"
                    2 -> gender == "female"
                    else -> true
                }
                languageOk && genderOk
            }.sortedWith(compareBy<Voice>({ it.locale.displayName }, { it.name }))
            shownVoices = filtered.toMutableList()
            val labels = filtered.map { voice ->
                val gender = when (voiceGender(voice)) {
                    "male" -> "MALE"
                    "female" -> "FEMALE"
                    else -> "GENDER NOT PROVIDED"
                }
                val quality = if (voice.quality >= Voice.QUALITY_HIGH) "High quality" else "Standard"
                voice.locale.displayName + " • " + gender + " • " + voice.name + " • " + quality
            }.ifEmpty {
                listOf(if (genderMode == 1 || genderMode == 2)
                    "इस engine ने gender label वाली voice नहीं दी। All system voices चुनें और sample सुनें।"
                else "इस भाषा के लिए कोई installed voice नहीं मिली। Voice data install करें।")
            }
            voiceSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
            val savedHi = prefs.getString(JarvisService.PREF_TTS_VOICE_HI, "").orEmpty()
            val savedEn = prefs.getString(JarvisService.PREF_TTS_VOICE_EN, "").orEmpty()
            val saved = if (langMode == 1) savedEn else savedHi
            val savedIndex = filtered.indexOfFirst { it.name == saved }
            if (savedIndex >= 0) voiceSpinner.setSelection(savedIndex)
            state.text = if (filtered.isEmpty()) {
                "इस filter में matching voice नहीं मिली। Android सभी engines के लिए gender label देना अनिवार्य नहीं करता।"
            } else {
                filtered.size.toString() + " installed voice(s) मिलीं। हर आवाज़ का sample सुनें, फिर Save करें।"
            }
        }

        fun loadEngine(enginePackage: String) {
            if (loadedEnginePackage.isNotBlank() && activeEnginePackage == enginePackage && voiceSettingsTts != null && loadedEnginePackage == enginePackage) {
                renderVoiceList()
                return
            }
            voiceSettingsTts?.stop()
            voiceSettingsTts?.shutdown()
            voiceSettingsTts = null
            activeEnginePackage = enginePackage
            loadedEnginePackage = ""
            state.text = "Selected phone TTS engine load हो रहा है…"
            val listener = TextToSpeech.OnInitListener { result ->
                window.decorView.post {
                    val tts = voiceSettingsTts
                    if (activeEnginePackage != enginePackage || tts == null) return@post
                    if (result != TextToSpeech.SUCCESS) {
                        state.text = "यह TTS engine शुरू नहीं हुआ। System default engine चुनें।"
                        loadedEnginePackage = ""
                        return@post
                    }
                    loadedEnginePackage = enginePackage
                    availableVoices.clear()
                    availableVoices.addAll(tts.voices.orEmpty())
                    renderVoiceList()
                    if (availableVoices.isEmpty()) {
                        state.text = "इस engine ने voice data नहीं दी। Android TTS settings में voice data install करें।"
                    }
                }
            }
            voiceSettingsTts = if (enginePackage.isBlank()) TextToSpeech(this, listener)
            else TextToSpeech(this, listener, enginePackage)
        }

        fun loadInstalledEngines(tts: TextToSpeech) {
            engineOptions.clear()
            engineOptions.add(null)
            engineOptions.addAll(tts.engines.orEmpty().sortedBy { it.label.toString() })
            engineLabels.clear()
            engineLabels.add("System default engine")
            engineOptions.drop(1).forEach { info ->
                if (info != null) engineLabels.add(info.label.toString() + " • " + info.name)
            }
            engineSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, engineLabels.toList())
            val savedPackage = prefs.getString(JarvisService.PREF_TTS_ENGINE_PACKAGE, "").orEmpty()
            val savedIndex = engineOptions.indexOfFirst { it?.name == savedPackage }.let { if (it < 0) 0 else it }
            engineSpinner.setSelection(savedIndex)
            engineListLoaded = true
            state.text = engineLabels.size.toString() + " installed TTS engine option(s) found. Select an engine and load its voices."
        }

        voiceSettingsTts = TextToSpeech(this) { result ->
            window.decorView.post {
                val tts = voiceSettingsTts
                if (result == TextToSpeech.SUCCESS && tts != null && !engineListLoaded) {
                    loadInstalledEngines(tts)
                } else if (result != TextToSpeech.SUCCESS) {
                    state.text = "Android TTS initialize नहीं हुआ। Voice data install करके फिर खोलें।"
                }
            }
        }

        engineSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                loadedEnginePackage = ""
                val engine = engineOptions.getOrNull(position)
                state.text = "Selected engine: " + (engine?.label?.toString() ?: "System default")
            }
        }
        languageSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (loadedEnginePackage == activeEnginePackage) renderVoiceList()
            }
        }
        genderSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (loadedEnginePackage == activeEnginePackage) renderVoiceList()
            }
        }

        box.addView(actionButton("LOAD SELECTED ENGINE VOICES", false) {
            if (!engineListLoaded) {
                state.text = "Installed engine list अभी लोड हो रही है।"
                return@actionButton
            }
            val packageName = engineOptions.getOrNull(engineSpinner.selectedItemPosition)?.name.orEmpty()
            loadEngine(packageName)
        }, marginParams(top = 8))

        box.addView(actionButton("PREVIEW SELECTED VOICE", false) {
            if (loadedEnginePackage != activeEnginePackage || voiceSettingsTts == null) {
                Toast.makeText(this, "पहले LOAD SELECTED ENGINE VOICES दबाएँ।", Toast.LENGTH_LONG).show()
                return@actionButton
            }
            val voice = shownVoices.getOrNull(voiceSpinner.selectedItemPosition)
            if (voice == null) {
                Toast.makeText(this, "पहले सूची में से voice चुनें।", Toast.LENGTH_LONG).show()
                return@actionButton
            }
            try {
                val tts = voiceSettingsTts ?: return@actionButton
                tts.stop()
                tts.setLanguage(voice.locale)
                tts.setVoice(voice)
                tts.setPitch(pitchValue())
                tts.setSpeechRate(rateValue())
                val sample = if (voice.locale.language == "hi")
                    "नमस्ते बॉस। मैं आपका जार्विस हूँ। बताइए, मैं आपकी क्या मदद कर सकता हूँ?"
                else "Hello Boss. I am your JARVIS assistant. How can I help you?"
                tts.speak(sample, TextToSpeech.QUEUE_FLUSH, null, "jarvis-native-voice-preview")
                state.text = "अब सुनें: " + voice.locale.displayName + " • " + voice.name
            } catch (e: Exception) {
                state.text = "Voice preview नहीं चल सकी: " + (e.message ?: "TTS error")
            }
        }, marginParams(top = 8))

        box.addView(actionButton("SAVE AS JARVIS DEFAULT VOICE", true) {
            if (loadedEnginePackage != activeEnginePackage || voiceSettingsTts == null) {
                Toast.makeText(this, "पहले engine की voices load करें।", Toast.LENGTH_LONG).show()
                return@actionButton
            }
            val voice = shownVoices.getOrNull(voiceSpinner.selectedItemPosition)
            if (voice == null) {
                Toast.makeText(this, "पहले installed voice चुनें।", Toast.LENGTH_LONG).show()
                return@actionButton
            }
            val selectedPackage = voiceSettingsTts?.defaultEngine ?: activeEnginePackage
            val editor = prefs.edit()
                .putString(JarvisService.PREF_TTS_ENGINE_PACKAGE, selectedPackage)
                .putFloat(JarvisService.PREF_TTS_PITCH, pitchValue())
                .putFloat(JarvisService.PREF_TTS_RATE, rateValue())
            if (voice.locale.language == "hi") editor.putString(JarvisService.PREF_TTS_VOICE_HI, voice.name)
            if (voice.locale.language == "en") editor.putString(JarvisService.PREF_TTS_VOICE_EN, voice.name)
            editor.apply()
            Toast.makeText(this, "Phone की selected voice सेव हो गई। JARVIS Voice Core restart करें।", Toast.LENGTH_LONG).show()
            state.text = "Saved: " + voice.locale.displayName + " • " + voice.name +
                ". Voice Core restart करने के बाद यह JARVIS replies और spoken alarms में लगेगी।"
        }, marginParams(top = 8))

        box.addView(actionButton("INSTALL / UPDATE PHONE VOICE DATA", false) {
            try {
                startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA))
            } catch (e: Exception) {
                state.text = "Voice data installer उपलब्ध नहीं। Android Settings में Text-to-speech output खोलें।"
                try { startActivity(Intent("com.android.settings.TTS_SETTINGS")) } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_SETTINGS))
                }
            }
        }, marginParams(top = 8))
        box.addView(text(
            "महत्वपूर्ण: Android का standard Voice API हर voice का male/female gender field नहीं देता। इसलिए Male/Female filter तभी result दिखाएगा जब installed engine अपने voice name/features में gender बताए। All voices में sample सुनकर सही character चुनें। Pitch कम करने से आवाज़ भारी लगेगी, लेकिन वह नया male character नहीं बनती।",
            10f, Color.rgb(132, 154, 180), false
        ), marginParams(top = 10))
        return box
    }

    private fun smartAlarmsCard(): View {
        val box = column()
        var hour = 5
        var minute = 0
        lateinit var chooseTime: TextView
        chooseTime = actionButton("05:00 AM • CHOOSE TIME", false) {
            TimePickerDialog(this, { _, h, m ->
                hour = h
                minute = m
                chooseTime.text = String.format(Locale.US, "%02d:%02d • CHOOSE TIME", hour, minute)
            }, hour, minute, false).show()
        }
        box.addView(text("ALARM TIME", 10f, Color.rgb(74, 199, 224), true), marginParams(bottom = 4))
        box.addView(chooseTime, LinearLayout.LayoutParams(-1, dp(48)))
        val message = EditText(this).apply {
            hint = "जैसे: बॉस उठिए, सुबह हो गई है। चाय पीजिए और काम शुरू कीजिए।"
            setHintTextColor(Color.rgb(110, 132, 158))
            setTextColor(Color.WHITE)
            textSize = 14f
            minLines = 3
            maxLines = 5
            gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            background = rounded(Color.rgb(7, 13, 27), dp(10), Color.rgb(43, 80, 108), dp(1))
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        box.addView(text("WHAT SHOULD JARVIS SAY?", 10f, Color.rgb(74, 199, 224), true), marginParams(top = 10, bottom = 4))
        box.addView(message, LinearLayout.LayoutParams(-1, dp(100)))
        val daily = CheckBox(this).apply {
            text = "हर दिन इसी समय दोहराएँ"
            setTextColor(Color.WHITE)
            textSize = 13f
            buttonTintList = android.content.res.ColorStateList.valueOf(Color.rgb(57, 224, 255))
        }
        box.addView(daily, marginParams(top = 6))
        box.addView(text("यह JARVIS का अलग alarm है। तय समय पर आपकी चुनी हुई आवाज़ में यह message बोलेगा। फोन restart के बाद भी सेव alarm दोबारा schedule होगा।", 11f, Color.rgb(158, 177, 200), false), marginParams(top = 4))
        box.addView(actionButton("SAVE JARVIS ALARM", true) {
            val spokenMessage = message.text?.toString().orEmpty().trim()
            if (spokenMessage.isBlank()) {
                Toast.makeText(this, "पहले alarm message लिखें।", Toast.LENGTH_LONG).show()
                return@actionButton
            }
            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
            }
            JarvisAlarmScheduler.add(this, cal.timeInMillis, spokenMessage, daily.isChecked)
            refreshAlarmList()
            if (JarvisAlarmScheduler.canScheduleExact(this)) {
                Toast.makeText(this, "JARVIS alarm सेव और schedule हो गया।", Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, "Alarm सेव है। सही समय पर बजने के लिए Exact alarm permission दें।", Toast.LENGTH_LONG).show()
                requestExactAlarmAccess()
            }
        }, marginParams(top = 10))
        box.addView(text("SAVED JARVIS ALARMS", 10f, Color.rgb(74, 199, 224), true), marginParams(top = 14, bottom = 4))
        val listContainer = column()
        alarmListContainer = listContainer
        box.addView(listContainer)
        box.addView(actionButton("CLEAR ALL JARVIS ALARMS", false) {
            JarvisAlarmScheduler.clearAll(this)
            refreshAlarmList()
            Toast.makeText(this, "सभी JARVIS alarms हटा दिए गए।", Toast.LENGTH_LONG).show()
        }, marginParams(top = 8))
        refreshAlarmList()
        return box
    }

    private fun refreshAlarmList() {
        val container = alarmListContainer ?: return
        container.removeAllViews()
        val alarms = JarvisAlarmScheduler.all(this)
        if (alarms.isEmpty()) {
            container.addView(text("अभी कोई custom alarm सेव नहीं है।", 11f, Color.rgb(158, 177, 200), false))
            return
        }
        alarms.forEach { alarm ->
            val whenText = SimpleDateFormat("EEE, dd MMM • hh:mm a", Locale.getDefault()).format(Date(alarm.atMillis))
            val repeat = if (alarm.daily) " • Daily" else " • Once"
            container.addView(text(whenText + repeat + "\n" + alarm.message, 12f, Color.WHITE, false).apply {
                background = rounded(Color.rgb(7, 13, 27), dp(10), Color.rgb(43, 80, 108), dp(1))
                setPadding(dp(10), dp(8), dp(10), dp(8))
            }, marginParams(top = 4))
        }
    }

    private fun requestExactAlarmAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !JarvisAlarmScheduler.canScheduleExact(this)) {
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
        }
    }

    private fun actionGrid(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val actions = listOf(
            "🔦" to ("Torch" to { sendQuickCommand("टॉर्च चालू करो") }),
            "▶" to ("YouTube" to { sendQuickCommand("YouTube खोलो") }),
            "☏" to ("WhatsApp" to { sendQuickCommand("WhatsApp खोलो") }),
            "◷" to ("Alarm" to { startActivity(Intent(this, AlarmCenterActivity::class.java)) })
        )
        actions.forEachIndexed { index, item ->
            row.addView(homeQuickAction(item.first, item.second.first, Color.rgb(73, 224, 243), item.second.second),
                LinearLayout.LayoutParams(0, dp(82), 1f).apply {
                    if (index > 0) marginStart = dp(4)
                })
        }
        return row
    }

    private fun stopJarvisService() {
        stopService(Intent(this, JarvisService::class.java))
        status.text = "स्थिति: JARVIS बंद है"
        detail.text = "Voice Core रोक दिया गया।"
        serviceActive = false
        orb.setListening(false)
        micButton.text = "🎙"
    }

    private fun sendQuickCommand(command: String) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingQuickCommand = command
            requestPermissionsAndStart()
            return
        }
        runQuickCommand(command)
    }

    private fun runQuickCommand(command: String) {
        if (!requirePremium()) return
        val intent = Intent(this, JarvisService::class.java)
            .setAction(JarvisService.ACTION_QUICK_COMMAND)
            .putExtra(JarvisService.EXTRA_COMMAND, command)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Quick action शुरू नहीं हुई: ${e.message ?: "Android error"}", Toast.LENGTH_LONG).show()
        }
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean): TextView =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.create("sans-serif", Typeface.BOLD)
        }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun pill(label: String) = TextView(this).apply {
        text = label
        textSize = 9f
        letterSpacing = 0.08f
        setTextColor(Color.rgb(73, 224, 243))
        background = rounded(Color.rgb(9, 50, 70), dp(24), Color.rgb(32, 137, 162), dp(1))
        setPadding(dp(12), dp(7), dp(12), dp(7))
        gravity = Gravity.CENTER
    }

    private fun sectionTitle(label: String) = text(label, 10f, Color.rgb(74, 199, 224), true).apply {
        letterSpacing = 0.14f
        setPadding(0, dp(16), 0, dp(7))
    }

    private fun actionButton(label: String, primary: Boolean, click: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = if (primary) {
                GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(Color.rgb(0, 155, 190), Color.rgb(0, 104, 157))).apply { cornerRadius = dp(16).toFloat() }
            } else rounded(Color.rgb(19, 35, 58), dp(15), Color.rgb(42, 91, 119), dp(1))
            setPadding(dp(8), dp(12), dp(8), dp(12))
            setOnClickListener { click() }
        }

    private fun rounded(fill: Int, radius: Int, stroke: Int, strokeWidth: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radius.toFloat()
            setStroke(strokeWidth, stroke)
        }

    private fun matchParams() = LinearLayout.LayoutParams(-1, dp(54))
    private fun marginParams(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top); bottomMargin = dp(bottom) }
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun requestPermissionsAndStart() {
        val missing = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), REQUEST_PERMISSIONS)
        else startJarvisService()
    }

    private fun startJarvisService() {
        if (!requirePremium()) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status.text = "Microphone permission नहीं मिली"
            return
        }
        try {
            val intent = Intent(this, JarvisService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
            status.text = "स्थिति: Voice Core शुरू हो रहा है…"
            detail.text = "Wake-word model और microphone तैयार हो रहे हैं।"
        } catch (e: Exception) {
            status.text = "स्थिति: JARVIS शुरू नहीं हुआ"
            detail.text = e.message ?: "Android ने microphone service शुरू नहीं की।"
        }
    }

    private fun testSpeaker() {
        detail.text = "Text-to-Speech engine जाँचा जा रहा है…"
        stopNotificationAudioPreview()
        testTts?.stop()
        testTts?.shutdown()
        testTts = TextToSpeech(this) { result ->
            runOnUiThread {
                val engine = testTts
                if (result != TextToSpeech.SUCCESS || engine == null) {
                    detail.text = "TTS INIT FAILED ($result). Settings में Text-to-speech engine enable करें।"
                    return@runOnUiThread
                }
                engine.setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                val hindi = engine.setLanguage(Locale("hi", "IN")) >= TextToSpeech.LANG_AVAILABLE
                if (!hindi && engine.setLanguage(Locale.US) < TextToSpeech.LANG_AVAILABLE) {
                    detail.text = "Hindi/English voice data उपलब्ध नहीं। TTS voice data install करें।"
                    return@runOnUiThread
                }
                val audio = getSystemService(AudioManager::class.java)
                val volume = audio?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: -1
                val max = audio?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: -1
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) { runOnUiThread { detail.text = "Speaker बोल रहा है • Media volume $volume/$max" } }
                    override fun onDone(id: String?) { runOnUiThread { detail.text = "Speaker test पूरा हुआ। आवाज़ सुनी?"; Toast.makeText(this@MainActivity, "JARVIS speaker test finished", Toast.LENGTH_SHORT).show() } }
                    override fun onError(id: String?) { runOnUiThread { detail.text = "TTS SPEAK ERROR. Voice data और output device जाँचें।" } }
                })
                val phrase = if (hindi) "नमस्ते, मैं जार्विस हूँ। मेरी आवाज़ काम कर रही है।" else "Hello. JARVIS speaker test is working."
                if (engine.speak(phrase, TextToSpeech.QUEUE_FLUSH, null, "jarvis-test") == TextToSpeech.ERROR) {
                    detail.text = "TTS speak() ने ERROR दिया।"
                }
            }
        }
    }

    private fun requestBackgroundAllowance() {
        val power = getSystemService(PowerManager::class.java)
        if (Build.VERSION.SDK_INT >= 23 && power != null && !power.isIgnoringBatteryOptimizations(packageName)) {
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).setData(Uri.parse("package:$packageName")))
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        } else {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    override fun onResume() {
        super.onResume()
        if (!JarvisAccountManager.isSignedIn(this)) {
            startActivity(Intent(this, JarvisGoogleLoginActivity::class.java)
                .putExtra(JarvisGoogleLoginActivity.EXTRA_FORCE_LOGIN, true))
            finish()
            return
        }
        val accountState = if (JarvisAccountManager.isSignedIn(this)) {
            JarvisAccountManager.userId(this) + "|" + JarvisAccountManager.email(this)
        } else ""
        if (lastKnownAccountState != null && lastKnownAccountState != accountState) {
            pageViews.remove(5)
            if (activePage == 5 && !subScreenOpen) showPage(5)
        }
        lastKnownAccountState = accountState
        refreshSubscriptionFromServer()
        JarvisAlarmScheduler.scheduleAll(this)
        refreshAlarmList()
        refreshNotificationAccessStatus()
        refreshPermissionCenterStatus()
        JarvisUpdateManager.checkForUpdates(this)
    }

    override fun onStart() {
        super.onStart()
        getSharedPreferences("jarvis_ui_state", MODE_PRIVATE).edit()
            .putBoolean("visible", true)
            .putInt("visible_pid", android.os.Process.myPid())
            .apply()
        val filter = IntentFilter(JarvisService.ACTION_STATUS).apply {
            addAction(JarvisService.ACTION_VISUAL)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(statusReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(statusReceiver, filter)
        }
        receiverRegistered = true
        val prefs = getSharedPreferences(JarvisService.PREFS, MODE_PRIVATE)
        status.text = prefs.getString(JarvisService.PREF_STATUS, "स्थिति: बंद") ?: "स्थिति: बंद"
        detail.text = prefs.getString(JarvisService.PREF_DETAIL, "Ready") ?: "Ready"
        val prefRunning = prefs.getBoolean(JarvisService.PREF_RUNNING, false)
        serviceActive = prefRunning && isServiceRunning()
        if (prefRunning && !serviceActive) {
            // Android killed the service without onDestroy(); do not keep showing "LISTENING".
            prefs.edit().putBoolean(JarvisService.PREF_RUNNING, false).apply()
            status.text = "स्थिति: JARVIS बंद है"
            detail.text = "Android ने JARVIS को रोक दिया था। दोबारा सुनवाने के लिए START VOICE CORE दबाएँ।"
        }
        orb.setVisualState(inferOrbModeFromStatus(status.text?.toString().orEmpty()), 0f)
        micButton.text = if (serviceActive) "STOP VOICE CORE" else "START VOICE CORE"
    }

    @Suppress("DEPRECATION")
    private fun isServiceRunning(): Boolean {
        return try {
            val manager = getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            manager.getRunningServices(Int.MAX_VALUE).any { it.service.className == JarvisService::class.java.name }
        } catch (e: Exception) {
            true // cannot tell; trust the saved state
        }
    }

    override fun onStop() {
        getSharedPreferences("jarvis_ui_state", MODE_PRIVATE).edit().putBoolean("visible", false).apply()
        if (receiverRegistered) {
            unregisterReceiver(statusReceiver)
            receiverRegistered = false
        }
        super.onStop()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_PERMISSIONS) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                val pending = pendingQuickCommand
                pendingQuickCommand = null
                if (pending != null) runQuickCommand(pending) else startJarvisService()
            } else {
                pendingQuickCommand = null
                status.text = "स्थिति: Microphone permission अस्वीकार"
                detail.text = "Android Settings में JARVIS के लिए Microphone permission Allow करें।"
            }
        } else if (requestCode == REQUEST_SETUP_PERMISSIONS) {
            refreshPermissionCenterStatus()
            val granted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            Toast.makeText(this, if (granted) "Core permissions अपडेट हो गईं। अब Notification Access और Background permissions भी सेट करें।" else "Microphone अनुमति के बिना Voice Core नहीं चलेगा।", Toast.LENGTH_LONG).show()
        } else if (requestCode == REQUEST_PHONE_PERMISSIONS) {
            val allowed = checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED &&
                checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
            getSharedPreferences(JarvisService.PROFILE_PREFS, MODE_PRIVATE).edit()
                .putBoolean(JarvisService.PREF_DIRECT_CALLS_ENABLED, allowed).apply()
            Toast.makeText(this, if (allowed) "Hands-free calling चालू हो गया।" else "Hands-free calling के लिए दोनों permissions Allow करें।", Toast.LENGTH_LONG).show()
            pageViews.remove(activePage)
            showPage(activePage)
        } else if (requestCode == REQUEST_INCOMING_CALL_PERMISSION) {
            refreshPermissionCenterStatus()
            val granted = checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED
            Toast.makeText(this, if (granted) "अब JARVIS voice command से incoming call उठा सकता है।" else "Android में Incoming Call Answer permission Allow करें।", Toast.LENGTH_LONG).show()
            pageViews.remove(activePage)
            showPage(activePage)
        }
    }

    override fun onBackPressed() {
        if (subScreenOpen) {
            showPage(activePage)
            return
        }
        super.onBackPressed()
    }

    override fun onDestroy() {
        runCatching { welcomePlayer?.release() }; welcomePlayer = null
        runCatching { lockedPromptPlayer?.release() }; lockedPromptPlayer = null
        stopNotificationAudioPreview()
        testTts?.stop()
        testTts?.shutdown()
        testTts = null
        voiceSettingsTts?.stop()
        voiceSettingsTts?.shutdown()
        voiceSettingsTts = null
        super.onDestroy()
    }

    private inner class VoiceOrbView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var mode = "IDLE"
        private var audioLevel = 0f
        private val cyan = Color.rgb(79, 229, 255)
        private val blue = Color.rgb(50, 145, 255)
        private val violet = Color.rgb(133, 112, 255)

        fun setListening(active: Boolean) {
            setVisualState(if (active) "LISTENING" else "IDLE", 0f)
        }

        fun setVisualState(nextMode: String, level: Float) {
            mode = nextMode.uppercase(Locale.ROOT).let {
                if (it in setOf("LISTENING", "SPEAKING", "THINKING", "IDLE")) it else "IDLE"
            }
            audioLevel = level.coerceIn(0f, 1f)
            invalidate()
        }

        private fun glow(canvas: Canvas, x: Float, y: Float, radius: Float, colors: IntArray) {
            paint.style = Paint.Style.FILL
            paint.shader = RadialGradient(
                x, y, radius, colors,
                floatArrayOf(0f, 0.42f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawCircle(x, y, radius, paint)
            paint.shader = null
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (width <= 0 || height <= 0) return
            val cx = width / 2f
            val cy = height * 0.43f
            val density = resources.displayMetrics.density
            val base = minOf(width * 0.45f, height * 0.40f)
            val active = mode == "LISTENING" || mode == "SPEAKING"
            val response = when {
                active -> audioLevel.coerceAtLeast(0.10f)
                mode == "THINKING" -> 0.32f
                else -> 0.06f
            }
            val pulse = 1f + response * 0.035f

            // A cool blue-violet neural halo replaces the old gold reactor.
            glow(
                canvas, cx, cy, base * 1.9f,
                intArrayOf(Color.argb((66 + response * 62).toInt(), 38, 183, 255),
                    Color.argb(34, 91, 91, 255), Color.TRANSPARENT)
            )
            glow(
                canvas, cx, cy, base * 1.18f,
                intArrayOf(Color.argb(64, 52, 205, 255),
                    Color.argb(34, 96, 93, 255), Color.TRANSPARENT)
            )

            // Fine frequency ticks around the outside.
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            for (i in 0 until 96) {
                val angle = Math.toRadians(i * 3.75).toFloat()
                val major = i % 8 == 0
                val inner = base * if (major) 1.02f else 1.075f
                val outer = base * (if (major) 1.18f else 1.115f) + response * base * 0.06f
                paint.strokeWidth = density * if (major) 1.8f else 0.75f
                val color = if (i % 3 == 0) cyan else violet
                paint.color = Color.argb(
                    (if (major) 185 else 84 + response * 65).toInt().coerceIn(45, 220),
                    Color.red(color), Color.green(color), Color.blue(color)
                )
                canvas.drawLine(
                    cx + kotlin.math.cos(angle) * inner,
                    cy + kotlin.math.sin(angle) * inner * 0.84f,
                    cx + kotlin.math.cos(angle) * outer,
                    cy + kotlin.math.sin(angle) * outer * 0.84f,
                    paint
                )
            }

            // Layered elliptical orbits create a dimensional glass-like frame.
            val orbitAngles = floatArrayOf(-32f, 24f, 78f, 132f, 184f)
            orbitAngles.forEachIndexed { index, angle ->
                canvas.save()
                canvas.rotate(angle, cx, cy)
                val oval = RectF(
                    cx - base * 0.92f,
                    cy - base * (0.34f + (index % 2) * 0.12f),
                    cx + base * 0.92f,
                    cy + base * (0.34f + (index % 2) * 0.12f)
                )
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = density * if (index == 0) 1.7f else 0.8f
                paint.shader = LinearGradient(
                    oval.left, oval.top, oval.right, oval.bottom,
                    if (index % 2 == 0) cyan else violet,
                    if (index % 2 == 0) violet else blue,
                    Shader.TileMode.CLAMP
                )
                paint.alpha = if (index == 0) 170 else 88
                canvas.drawOval(oval, paint)
                paint.shader = null
                paint.alpha = 255
                canvas.restore()
            }

            // Segmented activity ring. Segments brighten with the microphone level.
            val ring = RectF(cx - base * 0.82f, cy - base * 0.82f, cx + base * 0.82f, cy + base * 0.82f)
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeWidth = density * 3.2f
            for (i in 0 until 48) {
                val startAngle = i * 7.5f - 90f
                val tint = if (i % 2 == 0) cyan else violet
                val alpha = (78 + response * 150).toInt().coerceIn(78, 230)
                paint.color = Color.argb(alpha, Color.red(tint), Color.green(tint), Color.blue(tint))
                canvas.drawArc(ring, startAngle, 4.1f, false, paint)
            }

            // A dark, original AI helmet sits inside the cyan circular HUD.
            val helmet = android.graphics.Path().apply {
                moveTo(cx - base * 0.39f, cy - base * 0.72f)
                lineTo(cx - base * 0.24f, cy - base * 0.87f)
                lineTo(cx + base * 0.24f, cy - base * 0.87f)
                lineTo(cx + base * 0.39f, cy - base * 0.72f)
                lineTo(cx + base * 0.48f, cy - base * 0.18f)
                lineTo(cx + base * 0.43f, cy + base * 0.31f)
                lineTo(cx + base * 0.28f, cy + base * 0.76f)
                lineTo(cx + base * 0.17f, cy + base * 0.85f)
                lineTo(cx - base * 0.17f, cy + base * 0.85f)
                lineTo(cx - base * 0.28f, cy + base * 0.76f)
                lineTo(cx - base * 0.43f, cy + base * 0.31f)
                lineTo(cx - base * 0.48f, cy - base * 0.18f)
                close()
            }
            glow(canvas, cx, cy + base * 0.10f, base * 0.92f,
                intArrayOf(Color.argb(82, 0, 190, 255), Color.argb(25, 25, 90, 180), Color.TRANSPARENT))
            paint.style = Paint.Style.FILL
            paint.shader = LinearGradient(cx - base * 0.4f, cy - base * 0.75f,
                cx + base * 0.4f, cy + base * 0.8f,
                intArrayOf(Color.rgb(13, 39, 59), Color.rgb(1, 8, 20), Color.rgb(5, 24, 41)),
                null, Shader.TileMode.CLAMP)
            canvas.drawPath(helmet, paint)
            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = density * 2.2f
            paint.color = Color.argb((190 + response * 60).toInt().coerceIn(190, 250), 69, 210, 255)
            canvas.drawPath(helmet, paint)

            // Forehead plate and the two luminous eye slits.
            val forehead = android.graphics.Path().apply {
                moveTo(cx - base * 0.28f, cy - base * 0.62f)
                lineTo(cx + base * 0.28f, cy - base * 0.62f)
                lineTo(cx + base * 0.24f, cy - base * 0.10f)
                quadTo(cx, cy + base * 0.04f, cx - base * 0.24f, cy - base * 0.10f)
                close()
            }
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = density * 1.1f
            paint.color = Color.argb(125, 104, 215, 255)
            canvas.drawPath(forehead, paint)

            val leftEye = android.graphics.Path().apply {
                moveTo(cx - base * 0.40f, cy - base * 0.12f)
                lineTo(cx - base * 0.09f, cy - base * 0.02f)
                lineTo(cx - base * 0.18f, cy + base * 0.16f)
                lineTo(cx - base * 0.35f, cy + base * 0.10f)
                close()
            }
            val rightEye = android.graphics.Path().apply {
                moveTo(cx + base * 0.40f, cy - base * 0.12f)
                lineTo(cx + base * 0.09f, cy - base * 0.02f)
                lineTo(cx + base * 0.18f, cy + base * 0.16f)
                lineTo(cx + base * 0.35f, cy + base * 0.10f)
                close()
            }
            val eyeTint = (190 + response * 65).toInt().coerceIn(190, 255)
            glow(canvas, cx - base * 0.25f, cy + base * 0.02f, base * 0.28f,
                intArrayOf(Color.argb(eyeTint, 0, 214, 255), Color.argb(30, 0, 130, 255), Color.TRANSPARENT))
            glow(canvas, cx + base * 0.25f, cy + base * 0.02f, base * 0.28f,
                intArrayOf(Color.argb(eyeTint, 0, 214, 255), Color.argb(30, 0, 130, 255), Color.TRANSPARENT))
            paint.style = Paint.Style.FILL
            paint.shader = LinearGradient(cx, cy - base * 0.08f, cx, cy + base * 0.18f,
                intArrayOf(Color.WHITE, Color.rgb(0, 219, 255), Color.rgb(0, 95, 200)),
                null, Shader.TileMode.CLAMP)
            canvas.drawPath(leftEye, paint)
            canvas.drawPath(rightEye, paint)
            paint.shader = null

            // Cheek plates, nose bridge and lower jaw seams.
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = density * 1.5f
            paint.strokeCap = Paint.Cap.ROUND
            paint.color = Color.argb(178, 77, 198, 242)
            canvas.drawLine(cx - base * 0.31f, cy + base * 0.20f, cx - base * 0.22f, cy + base * 0.60f, paint)
            canvas.drawLine(cx + base * 0.31f, cy + base * 0.20f, cx + base * 0.22f, cy + base * 0.60f, paint)
            canvas.drawLine(cx, cy + base * 0.12f, cx - base * 0.08f, cy + base * 0.58f, paint)
            canvas.drawLine(cx - base * 0.22f, cy + base * 0.64f, cx + base * 0.22f, cy + base * 0.64f, paint)
            paint.color = Color.argb(105, 119, 222, 255)
            canvas.drawArc(RectF(cx - base * 0.18f, cy + base * 0.62f,
                cx + base * 0.18f, cy + base * 0.78f), 8f, 164f, false, paint)

        }
    }

    private inner class JarvisLogoView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val side = minOf(width, height).toFloat()
            if (side <= 0f) return
            val cx = width / 2f
            val cy = height / 2f
            val r = side * 0.39f
            val path = android.graphics.Path().apply {
                moveTo(cx, cy - r)
                lineTo(cx + r * 0.82f, cy - r * 0.5f)
                lineTo(cx + r * 0.82f, cy + r * 0.5f)
                lineTo(cx, cy + r)
                lineTo(cx - r * 0.82f, cy + r * 0.5f)
                lineTo(cx - r * 0.82f, cy - r * 0.5f)
                close()
            }
            paint.style = Paint.Style.FILL
            paint.color = Color.rgb(9, 35, 62)
            canvas.drawPath(path, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = side * 0.055f
            paint.color = Color.rgb(79, 229, 255)
            canvas.drawPath(path, paint)
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            paint.strokeWidth = side * 0.09f
            val j = android.graphics.Path().apply {
                moveTo(cx - r * 0.35f, cy - r * 0.30f)
                lineTo(cx + r * 0.35f, cy - r * 0.30f)
                lineTo(cx + r * 0.35f, cy + r * 0.17f)
                cubicTo(cx + r * 0.35f, cy + r * 0.58f, cx - r * 0.38f, cy + r * 0.57f, cx - r * 0.39f, cy + r * 0.18f)
            }
            paint.color = Color.WHITE
            canvas.drawPath(j, paint)
            paint.style = Paint.Style.FILL
            paint.color = Color.rgb(133, 112, 255)
            canvas.drawCircle(cx + r * 0.44f, cy - r * 0.43f, side * 0.035f, paint)
        }
    }

    companion object {
        const val EXTRA_AUTO_START_VOICE_FROM_ALARM = "start_voice_core_from_alarm"
        private const val REQUEST_PERMISSIONS = 44
        private const val REQUEST_PHONE_PERMISSIONS = 45
        private const val REQUEST_SETUP_PERMISSIONS = 46
        private const val REQUEST_NOTIFICATION_AUDIO = 47
        private const val REQUEST_INCOMING_CALL_PERMISSION = 48
    }
}
