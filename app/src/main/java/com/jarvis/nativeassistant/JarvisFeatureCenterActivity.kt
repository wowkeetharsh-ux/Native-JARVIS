package com.jarvis.nativeassistant

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.*
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Dedicated UI for optional local JARVIS modules. */
class JarvisFeatureCenterActivity : Activity() {
    private lateinit var store: JarvisFeatureStore
    private lateinit var root: LinearLayout
    private lateinit var memoryInput: EditText
    private lateinit var expenseInput: EditText
    private lateinit var expenseSummary: TextView
    private lateinit var documentQuestion: EditText
    private lateinit var documentOutput: TextView
    private lateinit var focusPackage: EditText
    private lateinit var focusMinutes: EditText
    private lateinit var pluginProvider: Spinner
    private lateinit var pluginToken: EditText
    private val prefs by lazy { getSharedPreferences("jarvis_feature_flags", MODE_PRIVATE) }
    private val requestDocument = 7101
    private val requestCsv = 7102
    private var pendingCsv = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!JarvisSubscriptionManager.isPremium(this)) {
            startActivity(Intent(this, JarvisSubscriptionActivity::class.java))
            finish()
            return
        }
        store = JarvisFeatureStore(this)
        val scroll = ScrollView(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 18, 18, 28)
            setBackgroundColor(0xff07101f.toInt())
        }
        scroll.addView(root)
        setContentView(scroll)
        val requestedSection = intent.getStringExtra("feature_section").orEmpty()
        val screenTitle = when (requestedSection) {
            "memory" -> "MEMORY"
            "personality" -> "VOICE PERSONALITY"
            "expenses" -> "EXPENSES"
            "documents" -> "DOCUMENTS"
            "screen" -> "SCREEN UNDERSTANDING"
            "focus" -> "FOCUS MODE"
            "plugins" -> "PLUGINS & ACCOUNTS"
            else -> "FEATURE CENTER"
        }
        root.addView(label("J.A.R.V.I.S • $screenTitle", 22f, 0xffe8f3ff.toInt(), true))
        root.addView(label("हर module अलग है। जिस feature की जरूरत हो, उसे ON रखें।", 13f, 0xff91a9c4.toInt()))
        button("← BACK") { finish() }
        when (requestedSection) {
            "memory" -> memorySection()
            "personality" -> personalitySection()
            "expenses" -> expenseSection()
            "documents" -> documentSection()
            "screen" -> screenSection()
            "focus" -> focusSection()
            "plugins" -> pluginSection()
            else -> {
                memorySection()
                personalitySection()
                expenseSection()
                documentSection()
                screenSection()
                focusSection()
                pluginSection()
            }
        }
        JarvisUi.styleTree(root)
    }

    private fun section(title: String, description: String, build: (LinearLayout) -> Unit) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14, 14, 14, 14)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xff101e34.toInt()); cornerRadius = 18f
                setStroke(1, 0xff244866.toInt())
            }
        }
        card.addView(label(title, 15f, 0xff63d7ee.toInt(), true))
        card.addView(label(description, 12f, 0xffb0c2d8.toInt()))
        build(card)
        root.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 14 })
    }

    private fun toggle(card: LinearLayout, key: String, title: String, default: Boolean = true) {
        val check = CheckBox(this).apply {
            text = title; textSize = 13f; setTextColor(0xfff1f5fb.toInt())
            isChecked = prefs.getBoolean(key, default)
            setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean(key, checked).apply() }
        }
        card.addView(check)
    }

    private fun memorySection() = section(
        "1 • LONG-TERM MEMORY",
        "Local private memory. Sensitive notes are stored only after confirmation."
    ) { card ->
        toggle(card, "memory_enabled", "Memory ON", true)
        memoryInput = edit("क्या याद रखना है? जैसे: मेरा लक्ष्य रोज़ सुबह पढ़ाई करना है।")
        card.addView(memoryInput)
        val sensitive = CheckBox(this).apply {
            text = "इसमें sensitive जानकारी है"; setTextColor(0xffffd18a.toInt()); textSize = 12f
        }
        card.addView(sensitive)
        button("SAVE MEMORY", card) {
            val value = memoryInput.text.toString().trim()
            if (value.isBlank()) return@button
            val save = {
                runCatching { store.addMemory(value, sensitive.isChecked) }
                    .onSuccess { memoryInput.setText(""); refreshMemories(card) }
                    .onFailure { toast(it.message ?: "Memory save failed") }
            }
            if (sensitive.isChecked) AlertDialog.Builder(this).setTitle("Sensitive memory")
                .setMessage("क्या आप इस sensitive जानकारी को इस device पर locally save करना चाहते हैं?")
                .setNegativeButton("CANCEL", null).setPositiveButton("CONFIRM SAVE") { _, _ -> save() }.show()
            else save()
        }
        refreshMemories(card)
    }

    private fun refreshMemories(card: LinearLayout) {
        val old = card.findViewWithTag<View>("memory_list")
        if (old != null) card.removeView(old)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; tag = "memory_list" }
        store.memories(includeSensitive = true).forEach { memory ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(8, 8, 8, 8) }
            row.addView(label((if (memory.sensitive) "🔒 " else "") + memory.text, 12f, 0xffe5edf8.toInt()))
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            button("EDIT", actions) {
                val input = edit("Edit memory").apply { setText(memory.text) }
                AlertDialog.Builder(this).setTitle("Edit memory").setView(input)
                    .setNegativeButton("CANCEL", null).setPositiveButton("SAVE") { _, _ ->
                        runCatching { store.editMemory(memory.id, input.text.toString()) }
                        refreshMemories(card)
                    }.show()
            }
            button("DELETE", actions) {
                AlertDialog.Builder(this).setMessage("इस memory को delete करें?")
                    .setNegativeButton("CANCEL", null).setPositiveButton("DELETE") { _, _ ->
                        store.deleteMemory(memory.id); refreshMemories(card)
                    }.show()
            }
            row.addView(actions); list.addView(row)
        }
        card.addView(list)
    }

    private fun personalitySection() = section(
        "2 • PERSONALITY & VOICE",
        "Choose how JARVIS speaks. Sensitive or serious topics always use a respectful, serious tone."
    ) { card ->
        toggle(card, "personality_enabled", "Personality profiles ON", true)
        val spinner = Spinner(this)
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            listOf("Default", "Formal", "Funny", "Sarcastic"))
        val modes = listOf(JarvisPersonalityManager.DEFAULT, JarvisPersonalityManager.FORMAL,
            JarvisPersonalityManager.FUNNY, JarvisPersonalityManager.SARCASTIC)
        spinner.setSelection(modes.indexOf(JarvisPersonalityManager.mode(this)).coerceAtLeast(0))
        spinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                JarvisPersonalityManager.setMode(this@JarvisFeatureCenterActivity, modes[position])
            }
        }
        card.addView(spinner)
        card.addView(label("Voice switching is available separately in Voice Studio; selected system voice is retained.", 11f, 0xff91a9c4.toInt()))
    }

    private fun expenseSection() = section(
        "3 • EXPENSE TRACKER",
        "Examples: “200 rupaye chai pe”, “₹85 petrol”. Entries stay in local SQLite."
    ) { card ->
        toggle(card, "expenses_enabled", "Expense tracker ON", true)
        expenseInput = edit("200 rupaye chai pe")
        card.addView(expenseInput)
        val budgetInput = edit("Monthly budget ₹ (optional)")
        budgetInput.inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
        card.addView(budgetInput)
        val categorySpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@JarvisFeatureCenterActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Food", "Fuel", "Travel", "Bills", "Other"))
        }
        card.addView(categorySpinner)
        button("SAVE MONTHLY CATEGORY BUDGET", card) {
            val rupees = budgetInput.text.toString().toDoubleOrNull()
            if (rupees == null || rupees <= 0) toast("Valid monthly budget डालें।")
            else store.setBudget(categorySpinner.selectedItem.toString(), (rupees * 100).toLong())
            refreshExpenses()
        }
        expenseSummary = label("", 14f, 0xffd6e7fa.toInt(), true)
        card.addView(expenseSummary)
        button("ADD EXPENSE", card) {
            val parsed = JarvisExpenseParser.parse(expenseInput.text.toString())
            if (parsed == null) toast("Amount समझ नहीं आया। उदाहरण: 200 rupaye chai pe")
            else {
                store.addExpense(parsed.amountPaise, parsed.category, parsed.note)
                expenseInput.setText(""); refreshExpenses()
            }
        }
        button("UNDO LAST EXPENSE", card) {
            store.expenses(limit = 1).firstOrNull()?.let { store.deleteExpense(it.id); refreshExpenses() }
                ?: toast("Undo करने के लिए expense नहीं है।")
        }
        button("EXPORT CSV", card) {
            pendingCsv = buildExpenseCsv()
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "text/csv"
                putExtra(Intent.EXTRA_TITLE, "JARVIS-expenses.csv")
            }, requestCsv)
        }
        refreshExpenses()
    }

    private fun refreshExpenses() {
        val rows = store.expenses(limit = 30)
        val monthStart = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.DAY_OF_MONTH, 1); set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        val monthly = store.expenseTotal(monthStart) / 100.0
        val allTime = store.expenseTotal() / 100.0
        val budgetLines = listOf("Food", "Fuel", "Travel", "Bills", "Other").mapNotNull { category ->
            val budget = store.budget(category)
            if (budget <= 0L) null else {
                val spent = store.expenseTotalForCategory(category, monthStart)
                "$category budget: ₹${"%.2f".format(Locale.US, spent / 100.0)} / ₹${"%.2f".format(Locale.US, budget / 100.0)}"
            }
        }
        expenseSummary.text = "This month: ₹${"%.2f".format(Locale.US, monthly)} • All time: ₹${"%.2f".format(Locale.US, allTime)}\n" +
            budgetLines.joinToString("\n") + "\n" +
            rows.take(8).joinToString("\n") { "₹${"%.2f".format(Locale.US, it.amountPaise / 100.0)} • ${it.category} • ${it.note}" }
    }

    private fun buildExpenseCsv(): String {
        val rows = store.expenses(limit = 1000).reversed()
        return buildString {
            append("date,amount_inr,category,note\n")
            rows.forEach { row ->
                val date = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(row.createdAt))
                append("\"$date\",\"${row.amountPaise / 100.0}\",\"${row.category.replace("\"", "\"\"")}\",\"${row.note.replace("\"", "\"\"")}\"\n")
            }
        }
    }

    private fun documentSection() = section(
        "5 • DOCUMENT Q&A",
        "Import TXT or PDF, keep a local text index, ask questions and see source document names."
    ) { card ->
        toggle(card, "documents_enabled", "Document library ON", true)
        button("IMPORT TXT / PDF", card) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("text/plain", "application/pdf"))
            }, requestDocument)
        }
        val note = edit("Add a note to the document library")
        card.addView(note)
        button("SAVE NOTE", card) {
            if (note.text.isNotBlank()) {
                store.saveDocument("JARVIS Note", "note:${System.currentTimeMillis()}", note.text.toString())
                note.setText(""); refreshDocuments(card)
            }
        }
        documentQuestion = edit("Ask a question about your documents")
        card.addView(documentQuestion)
        documentOutput = label("", 12f, 0xffe4edf9.toInt())
        card.addView(documentOutput)
        button("ASK JARVIS ABOUT DOCUMENTS", card) {
            val question = documentQuestion.text.toString().trim()
            val result = JarvisDocumentIndexer(this, store).retrieve(question)
            if (result.text.isBlank()) {
                documentOutput.text = "कोई matching document passage नहीं मिला।"
            } else {
                documentOutput.text = "Relevant passages मिल गए। JARVIS answer बना रहा है…"
                Thread {
                    try {
                        val answer = AssistantBackendClient.ask(
                            JarvisAiSettings.endpoint(this),
                            JarvisAiSettings.token(this),
                            JarvisAccountManager.sessionToken(this),
                            question + "\n\nAnswer only from these local document passages. Cite their page/section labels and source document names. If the answer is not present, say so clearly.\n" + result.text,
                            org.json.JSONArray()
                        ).optString("reply", result.text)
                        runOnUiThread {
                            documentOutput.text = answer + "\n\nSources:\n" + result.citations.joinToString("\n")
                        }
                    } catch (error: Exception) {
                        runOnUiThread { documentOutput.text = "AI answer नहीं बन सका: ${error.message}\n\n" + result.text }
                    }
                }.start()
            }
        }
        refreshDocuments(card)
    }

    private fun refreshDocuments(card: LinearLayout) {
        val old = card.findViewWithTag<View>("document_list")
        if (old != null) card.removeView(old)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; tag = "document_list" }
        store.documents().forEach { doc ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(label(doc.title, 12f, 0xffe4edf9.toInt()), LinearLayout.LayoutParams(0, -2, 1f))
            button("DELETE", row) { store.deleteDocument(doc.id); refreshDocuments(card) }
            list.addView(row)
        }
        card.addView(list)
    }

    private fun screenSection() = section(
        "4 • SCREEN UNDERSTANDING",
        "Capture only after you explicitly tap and approve Android's screen-capture consent. No default screenshot saving."
    ) { card ->
        toggle(card, "screen_enabled", "Screen understanding ON", true)
        button("UNDERSTAND CURRENT SCREEN", card) {
            startActivity(Intent(this, JarvisScreenUnderstandingActivity::class.java))
        }
    }

    private fun focusSection() = section(
        "7 • FOCUS MODE",
        "Uses Android Usage Access to measure app time. App blocking and reminders need user-approved Android controls."
    ) { card ->
        toggle(card, "focus_enabled", "Focus mode ON", false)
        focusPackage = edit("Package name, e.g. com.instagram.android")
        focusMinutes = edit("Daily limit in minutes").apply { inputType = android.text.InputType.TYPE_CLASS_NUMBER }
        card.addView(focusPackage); card.addView(focusMinutes)
        button("SAVE APP LIMIT", card) {
            val minutes = focusMinutes.text.toString().toIntOrNull()
            if (minutes == null || minutes !in 1..1440 || focusPackage.text.isBlank()) {
                toast("Valid package name और 1–1440 minutes डालें।")
            } else {
                store.upsertFocusRule(focusPackage.text.toString().trim(), minutes)
                toast("Focus rule सेव हो गया।")
            }
        }
        button("GRANT USAGE ACCESS", card) {
            JarvisFocusController(this, store).openUsageAccessSettings()
        }
        val maxNudges = edit("Maximum nudges per hour (0–12)").apply {
            setText(getSharedPreferences("jarvis_focus_policy", MODE_PRIVATE).getInt("max_nudges_per_hour", 2).toString())
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        card.addView(maxNudges)
        button("SAVE HOURLY NUDGE LIMIT", card) {
            val value = maxNudges.text.toString().toIntOrNull()
            if (value == null || value !in 0..12) toast("0 से 12 के बीच number डालें।")
            else {
                getSharedPreferences("jarvis_focus_policy", MODE_PRIVATE).edit().putInt("max_nudges_per_hour", value).apply()
                toast("Hourly nudge limit सेव हो गई।")
            }
        }
        button("SNOOZE FOCUS NUDGES • 30 MIN", card) {
            JarvisFocusController(this, store).snooze(30)
            toast("Focus nudges 30 मिनट के लिए snooze हैं।")
        }
        button("CHECK USAGE LIMITS", card) {
            val controller = JarvisFocusController(this, store)
            val report = store.focusRules().joinToString("\n") { rule ->
                val mins = controller.usageToday(rule.packageName) / 60000
                "${rule.packageName}: ${mins} / ${rule.dailyLimitMinutes} min" +
                    if (controller.exceeded(rule.packageName)) " • LIMIT REACHED" else ""
            }
            AlertDialog.Builder(this).setTitle("Today's app usage")
                .setMessage(if (controller.hasUsageAccess()) report.ifBlank { "No app limits configured." }
                    else "Android Settings में Usage Access allow करें।")
                .setPositiveButton("OK", null).show()
        }
    }

    private fun pluginSection() = section(
        "6 • PLUGINS & DEVICE SYNC",
        "Provider tokens are encrypted in Android Keystore. OAuth and cloud sync need your own registered provider credentials and durable sync storage."
    ) { card ->
        toggle(card, "plugins_enabled", "Plugins ON", false)
        toggle(card, "plugin_youtube_enabled", "YouTube plugin ON", prefs.getBoolean("plugins_enabled", false))
        toggle(card, "plugin_spotify_enabled", "Spotify plugin ON", prefs.getBoolean("plugins_enabled", false))
        toggle(card, "screen_automation_enabled", "Live Screen Control ON", false)
        card.addView(label(
            "YouTube plugin: search/open और active media session के play/pause/next/previous controls. " +
                "Spotify plugin: connected Spotify account से track search/play और active media session controls.",
            11f, 0xffb0c2d8.toInt()
        ))
        button("ENABLE SCREEN CONTROL ACCESSIBILITY", card) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        button("CHECK SCREEN CONTROL STATUS", card) {
            val status = if (JarvisScreenAutomationService.isAccessibilityEnabled(this)) {
                "JARVIS Screen Control Android Accessibility settings में ON है."
            } else {
                "JARVIS Screen Control अभी OFF है. Android Accessibility settings में इसे ON करें."
            }
            AlertDialog.Builder(this).setTitle("Screen Control").setMessage(status)
                .setPositiveButton("OK", null).show()
        }
        card.addView(label(
            "Screen Control: “click Login”, “scroll down”, “type hello” और “read buttons” जैसे आदेश. " +
                "Live screen controls के लिए ऊपर वाला toggle ON करें और Android Accessibility settings में JARVIS Screen Control भी ON करें. " +
                "Payment, send, delete और account-sensitive clicks पर confirmation माँगी जाएगी.",
            11f, 0xffffd18a.toInt()
        ))
        pluginProvider = Spinner(this)
        pluginProvider.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            listOf("Spotify", "Google Drive", "Notion", "JARVIS Sync"))
        card.addView(pluginProvider)
        val spotifyQuery = edit("Spotify song / artist")
        card.addView(spotifyQuery)
        button("PLAY SEARCH RESULT ON SPOTIFY", card) {
            val query = spotifyQuery.text.toString().trim()
            if (query.isBlank()) toast("Song या artist का नाम डालें।")
            else Thread {
                try {
                    val result = AssistantBackendClient.pluginPost(
                        JarvisAiSettings.endpoint(this), JarvisAiSettings.token(this),
                        "/api/plugins/spotify/play", org.json.JSONObject().put("query", query)
                    )
                    runOnUiThread { toast("Spotify: " + result.optString("name") + " • " + result.optString("artist")) }
                } catch (error: Exception) {
                    runOnUiThread { toast("Spotify playback: " + error.message) }
                }
            }.start()
        }
        button("PAUSE SPOTIFY", card) {
            Thread {
                try {
                    AssistantBackendClient.pluginPost(
                        JarvisAiSettings.endpoint(this), JarvisAiSettings.token(this),
                        "/api/plugins/spotify/pause", org.json.JSONObject()
                    )
                    runOnUiThread { toast("Spotify playback paused.") }
                } catch (error: Exception) {
                    runOnUiThread { toast("Spotify: " + error.message) }
                }
            }.start()
        }
        button("CONNECT SELECTED ACCOUNT", card) {
            if (pluginProvider.selectedItemPosition == 3) {
                toast("JARVIS Sync के लिए नीचे SYNC THIS DEVICE ↔ CLOUD दबाएँ।")
                return@button
            }
            val provider = listOf("spotify", "google_drive", "notion")[pluginProvider.selectedItemPosition]
            Thread {
                try {
                    val url = AssistantBackendClient.startOAuth(JarvisAiSettings.endpoint(this), JarvisAiSettings.token(this), provider)
                    runOnUiThread { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                } catch (error: Exception) {
                    runOnUiThread { toast("OAuth setup: " + error.message) }
                }
            }.start()
        }
        button("TEST SELECTED PROVIDER", card) {
            val providerPath = when (pluginProvider.selectedItemPosition) {
                0 -> "/api/plugins/spotify/devices"
                1 -> "/api/plugins/google_drive/files"
                2 -> "/api/plugins/notion/search?q="
                else -> "/api/plugins/google_drive/files"
            }
            Thread {
                try {
                    val result = AssistantBackendClient.pluginGet(
                        JarvisAiSettings.endpoint(this), JarvisAiSettings.token(this), providerPath
                    )
                    runOnUiThread {
                        AlertDialog.Builder(this).setTitle("Provider API response")
                            .setMessage(result.toString(2).take(3500)).setPositiveButton("OK", null).show()
                    }
                } catch (error: Exception) {
                    runOnUiThread { toast("Provider API: " + error.message) }
                }
            }.start()
        }
        button("SYNC THIS DEVICE ↔ CLOUD", card) {
            Thread {
                try {
                    val endpoint = JarvisAiSettings.endpoint(this)
                    val token = JarvisAiSettings.token(this)
                    val remote = AssistantBackendClient.getSyncSnapshot(endpoint, token)
                    val remoteAt = runCatching { java.time.Instant.parse(remote.optString("updated_at")).toEpochMilli() }.getOrDefault(0L)
                    val localAt = store.lastModified()
                    val remotePayload = remote.optJSONObject("payload")
                    if (remotePayload != null && remoteAt > localAt) {
                        store.importSnapshot(remotePayload)
                        runOnUiThread { toast("Cloud का newer snapshot इस device पर sync हो गया।") }
                    } else {
                        val stamp = if (localAt > 0L) localAt else System.currentTimeMillis()
                        val pushed = AssistantBackendClient.putSyncSnapshot(endpoint, token, store.exportSnapshot(), stamp)
                        runOnUiThread { toast("Sync complete • " + pushed.optString("updated_at", "saved")) }
                    }
                } catch (error: Exception) {
                    runOnUiThread { toast("Cloud sync failed: " + error.message) }
                }
            }.start()
        }
        pluginToken = edit("Paste access token only after connecting the provider")
        card.addView(pluginToken)
        button("SAVE ENCRYPTED TOKEN", card) {
            val key = when (pluginProvider.selectedItemPosition) {
                0 -> "spotify"; 1 -> "google_drive"; 2 -> "notion"; else -> "sync"
            }
            runCatching { JarvisPluginVault(this).save(key, pluginToken.text.toString()) }
                .onSuccess { pluginToken.setText(""); toast("Token Android Keystore encryption के साथ सेव हुआ।") }
                .onFailure { toast(it.message ?: "Token save failed") }
        }
        button("REMOVE TOKEN", card) {
            val key = listOf("spotify", "google_drive", "notion", "sync")[pluginProvider.selectedItemPosition]
            JarvisPluginVault(this).remove(key); toast("Saved token हटाया गया।")
        }
        val watchTitle = edit("Watch later title")
        val watchUrl = edit("https://...")
        card.addView(watchTitle); card.addView(watchUrl)
        button("SAVE WATCH LATER", card) {
            runCatching { store.addWatchLater(watchTitle.text.toString(), watchUrl.text.toString().trim()) }
                .onSuccess { watchTitle.setText(""); watchUrl.setText(""); refreshWatchLater(card) }
                .onFailure { toast("Valid title और HTTPS link डालें।") }
        }
        refreshWatchLater(card)
        card.addView(label("OAuth sign-in and provider API calls use server-side credentials. Configure the listed Render environment variables and run backend/SUPABASE_SCHEMA.sql in Supabase before connecting. Cloud sync uses last-write-wins timestamps; sensitive memories are excluded from sync.", 11f, 0xffffd18a.toInt()))
    }

    private fun refreshWatchLater(card: LinearLayout) {
        val old = card.findViewWithTag<View>("watch_later_list")
        if (old != null) card.removeView(old)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; tag = "watch_later_list" }
        store.watchLater().forEach { item ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
            row.addView(label(item.title + "\n" + item.url, 11f, 0xffe4edf9.toInt()), LinearLayout.LayoutParams(0, -2, 1f))
            button("DELETE", row) { store.deleteWatchLater(item.id); refreshWatchLater(card) }
            list.addView(row)
        }
        card.addView(list)
    }

    private fun edit(hintText: String): EditText = EditText(this).apply {
        hint = hintText; textSize = 13f; setTextColor(0xfff0f5fc.toInt())
        setHintTextColor(0xff8da3bf.toInt())
        setPadding(12, 10, 12, 10)
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(0xff071321.toInt()); cornerRadius = 12f; setStroke(1, 0xff294a68.toInt())
        }
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value; textSize = size; setTextColor(color)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(2, 7, 2, 7)
    }

    private fun button(text: String, parent: LinearLayout = root, action: () -> Unit) {
        parent.addView(Button(this).apply {
            this.text = text; isAllCaps = false; setOnClickListener { action() }
        })
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data?.data == null) return
        val uri = data.data!!
        when (requestCode) {
            requestDocument -> importDocument(uri)
            requestCsv -> contentResolver.openOutputStream(uri)?.use { it.write(pendingCsv.toByteArray(Charsets.UTF_8)) }
        }
    }

    private fun importDocument(uri: Uri) {
        val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else "Imported document"
        } ?: "Imported document"
        Thread {
            try {
                val mime = contentResolver.getType(uri).orEmpty()
                val content = if (mime == "application/pdf" || name.endsWith(".pdf", true)) {
                    val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("PDF नहीं पढ़ सकी।")
                    AssistantBackendClient.extractPdfText(JarvisAiSettings.endpoint(this), JarvisAiSettings.token(this), bytes)
                } else {
                    contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
                }
                store.saveDocument(name, uri.toString(), content)
                runOnUiThread { toast("$name import और index हो गया।"); recreate() }
            } catch (error: Exception) {
                runOnUiThread { toast("Document import failed: ${error.message}") }
            }
        }.start()
    }
}
