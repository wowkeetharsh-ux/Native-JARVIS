package com.jarvis.nativeassistant

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

/** Private, on-device storage for long-term memories, expenses, documents and focus rules. */
internal class JarvisFeatureStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "jarvis_features.db", null, 2) {
    private val appContext = context.applicationContext
    private fun touch() { appContext.getSharedPreferences("jarvis_sync_state", Context.MODE_PRIVATE).edit().putLong("local_modified_at", System.currentTimeMillis()).apply() }
    fun lastModified(): Long = appContext.getSharedPreferences("jarvis_sync_state", Context.MODE_PRIVATE).getLong("local_modified_at", 0L)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE memories (id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT NOT NULL, sensitive INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL, reminder_at INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE expenses (id INTEGER PRIMARY KEY AUTOINCREMENT, amount_paise INTEGER NOT NULL, category TEXT NOT NULL, note TEXT NOT NULL, created_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE documents (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, source_uri TEXT NOT NULL, content TEXT NOT NULL, indexed_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE focus_rules (id INTEGER PRIMARY KEY AUTOINCREMENT, package_name TEXT NOT NULL UNIQUE, daily_limit_minutes INTEGER NOT NULL, enabled INTEGER NOT NULL DEFAULT 1)")
        db.execSQL("CREATE TABLE reminders (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, trigger_at INTEGER NOT NULL, created_at INTEGER NOT NULL, completed INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE watch_later (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, url TEXT NOT NULL, created_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE budgets (category TEXT PRIMARY KEY, amount_paise INTEGER NOT NULL, updated_at INTEGER NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.rawQuery("SELECT id, text FROM memories", null).use { cursor ->
                val updates = mutableListOf<Pair<Long, String>>()
                while (cursor.moveToNext()) {
                    val value = cursor.getString(1).orEmpty()
                    if (!JarvisDataCipher.isEncrypted(value)) {
                        updates += cursor.getLong(0) to JarvisDataCipher.encrypt(appContext, value)
                    }
                }
                updates.forEach { (id, value) ->
                    db.update("memories", ContentValues().apply { put("text", value) }, "id=?", arrayOf(id.toString()))
                }
            }
            db.rawQuery("SELECT id, content FROM documents", null).use { cursor ->
                val updates = mutableListOf<Pair<Long, String>>()
                while (cursor.moveToNext()) {
                    val value = cursor.getString(1).orEmpty()
                    if (!JarvisDataCipher.isEncrypted(value)) {
                        updates += cursor.getLong(0) to JarvisDataCipher.encrypt(appContext, value)
                    }
                }
                updates.forEach { (id, value) ->
                    db.update("documents", ContentValues().apply { put("content", value) }, "id=?", arrayOf(id.toString()))
                }
            }
        }
    }

    data class Memory(val id: Long, val text: String, val sensitive: Boolean, val createdAt: Long, val reminderAt: Long)
    data class Expense(val id: Long, val amountPaise: Long, val category: String, val note: String, val createdAt: Long)
    data class Document(val id: Long, val title: String, val sourceUri: String, val content: String, val indexedAt: Long)
    data class FocusRule(val id: Long, val packageName: String, val dailyLimitMinutes: Int, val enabled: Boolean)

    fun addMemory(text: String, sensitive: Boolean = false, reminderAt: Long = 0L): Long {
        val clean = text.trim().take(4000)
        require(clean.isNotBlank())
        val id = writableDatabase.insertOrThrow("memories", null, ContentValues().apply {
            put("text", JarvisDataCipher.encrypt(appContext, clean)); put("sensitive", if (sensitive) 1 else 0)
            put("created_at", System.currentTimeMillis()); put("reminder_at", reminderAt)
        })
        touch(); return id
    }

    fun memories(includeSensitive: Boolean = false): List<Memory> {
        val result = mutableListOf<Memory>()
        val where = if (includeSensitive) null else "sensitive=0"
        readableDatabase.query("memories", null, where, null, null, null, "created_at DESC").use { c ->
            while (c.moveToNext()) result += Memory(c.getLong(0), JarvisDataCipher.decrypt(appContext, c.getString(1)), c.getInt(2) != 0, c.getLong(3), c.getLong(4))
        }
        return result
    }

    fun editMemory(id: Long, text: String): Boolean {
        val clean = text.trim().take(4000)
        require(clean.isNotBlank())
        val changed = writableDatabase.update("memories", ContentValues().apply { put("text", JarvisDataCipher.encrypt(appContext, clean)) }, "id=?", arrayOf(id.toString())) > 0
        if (changed) touch(); return changed
    }

    fun deleteMemory(id: Long): Boolean {
        val changed = writableDatabase.delete("memories", "id=?", arrayOf(id.toString())) > 0
        if (changed) touch(); return changed
    }

    fun memoryContext(query: String, maxItems: Int = 8): String {
        val words = JarvisTextTokenizer.tokens(query).filter { it.length > 2 }.toSet()
        return memories(false).map { memory ->
            val body = JarvisTextTokenizer.normalize(memory.text)
            val score = if (words.isEmpty()) 0 else words.count { body.contains(it) }
            memory to score
        }.filter { it.second > 0 || words.isEmpty() }
            .sortedByDescending { it.second }.take(maxItems)
            .joinToString("\n") { it.first.text }
    }


    fun setBudget(category: String, amountPaise: Long) {
        require(category.isNotBlank() && amountPaise > 0L)
        writableDatabase.insertWithOnConflict("budgets", null, ContentValues().apply {
            put("category", category.trim().take(60)); put("amount_paise", amountPaise); put("updated_at", System.currentTimeMillis())
        }, SQLiteDatabase.CONFLICT_REPLACE)
        touch()
    }

    fun budget(category: String): Long {
        readableDatabase.query("budgets", arrayOf("amount_paise"), "category=?", arrayOf(category), null, null, null).use { c ->
            return if (c.moveToFirst()) c.getLong(0) else 0L
        }
    }

    fun expenseTotalForCategory(category: String, since: Long = 0L): Long {
        readableDatabase.rawQuery("SELECT COALESCE(SUM(amount_paise),0) FROM expenses WHERE category=? AND created_at>=?", arrayOf(category, since.toString())).use { c ->
            return if (c.moveToFirst()) c.getLong(0) else 0L
        }
    }

    fun addExpense(amountPaise: Long, category: String, note: String): Long {
        require(amountPaise > 0L)
        val id = writableDatabase.insertOrThrow("expenses", null, ContentValues().apply {
            put("amount_paise", amountPaise); put("category", category.take(60))
            put("note", note.take(240)); put("created_at", System.currentTimeMillis())
        })
        touch(); return id
    }

    fun expenses(since: Long = 0L, limit: Int = 100): List<Expense> {
        val result = mutableListOf<Expense>()
        readableDatabase.query("expenses", null, "created_at>=?", arrayOf(since.toString()), null, null, "created_at DESC", limit.coerceIn(1, 1000).toString()).use { c ->
            while (c.moveToNext()) result += Expense(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getLong(4))
        }
        return result
    }

    fun deleteExpense(id: Long): Boolean {
        val changed = writableDatabase.delete("expenses", "id=?", arrayOf(id.toString())) > 0
        if (changed) touch(); return changed
    }

    fun expenseTotal(since: Long = 0L): Long {
        readableDatabase.rawQuery("SELECT COALESCE(SUM(amount_paise),0) FROM expenses WHERE created_at>=?", arrayOf(since.toString())).use { c ->
            return if (c.moveToFirst()) c.getLong(0) else 0L
        }
    }

    fun saveDocument(title: String, sourceUri: String, content: String): Long {
        val clean = content.trim().take(500_000)
        require(clean.isNotBlank())
        val existing = readableDatabase.query("documents", arrayOf("id"), "source_uri=?", arrayOf(sourceUri), null, null, null).use { c ->
            if (c.moveToFirst()) c.getLong(0) else -1L
        }
        val values = ContentValues().apply {
            put("title", title.take(180)); put("source_uri", sourceUri)
            put("content", JarvisDataCipher.encrypt(appContext, clean)); put("indexed_at", System.currentTimeMillis())
        }
        return if (existing > 0) {
            writableDatabase.update("documents", values, "id=?", arrayOf(existing.toString()))
            touch(); existing
        } else writableDatabase.insertOrThrow("documents", null, values).also { touch() }
    }

    fun documents(): List<Document> {
        val result = mutableListOf<Document>()
        readableDatabase.query("documents", null, null, null, null, null, "indexed_at DESC").use { c ->
            while (c.moveToNext()) result += Document(c.getLong(0), c.getString(1), c.getString(2), JarvisDataCipher.decrypt(appContext, c.getString(3)), c.getLong(4))
        }
        return result
    }

    fun deleteDocument(id: Long): Boolean {
        val changed = writableDatabase.delete("documents", "id=?", arrayOf(id.toString())) > 0
        if (changed) touch(); return changed
    }

    fun searchDocuments(question: String, maxChunks: Int = 5): List<Pair<Document, String>> {
        val words = JarvisTextTokenizer.tokens(question).filter { it.length > 2 }.toSet()
        if (words.isEmpty()) return emptyList()
        return documents().flatMap { document ->
            document.content.split(Regex("(?<=[.!?।])\\s+|\\n+"))
                .filter { it.isNotBlank() }
                .map { sentence ->
                    val score = words.count { sentence.lowercase().contains(it) }
                    Triple(document, sentence, score)
                }
        }.filter { it.third > 0 }.sortedByDescending { it.third }.take(maxChunks)
            .map { it.first to it.second }
    }




    fun exportSnapshot(): JSONObject {
        val payload = JSONObject()
        payload.put("memories", JSONArray().apply {
            memories(false).forEach { put(JSONObject().put("text", it.text).put("createdAt", it.createdAt)) }
        })
        payload.put("expenses", JSONArray().apply {
            expenses(limit = 1000).forEach { put(JSONObject().put("amountPaise", it.amountPaise).put("category", it.category).put("note", it.note).put("createdAt", it.createdAt)) }
        })
        payload.put("documents", JSONArray().apply {
            documents().forEach { put(JSONObject().put("title", it.title).put("sourceUri", it.sourceUri).put("content", it.content).put("indexedAt", it.indexedAt)) }
        })
        payload.put("watchLater", JSONArray().apply {
            watchLater().forEach { put(JSONObject().put("title", it.title).put("url", it.url).put("createdAt", it.createdAt)) }
        })
        payload.put("focusRules", JSONArray().apply {
            focusRules().forEach { put(JSONObject().put("packageName", it.packageName).put("dailyLimitMinutes", it.dailyLimitMinutes).put("enabled", it.enabled)) }
        })
        payload.put("budgets", JSONArray().apply {
            listOf("Food", "Fuel", "Travel", "Bills", "Other").forEach { category ->
                val amount = budget(category)
                if (amount > 0) put(JSONObject().put("category", category).put("amountPaise", amount))
            }
        })
        return payload
    }

    /** Merges a sync snapshot without deleting local records or local-only sensitive memories. */
    fun importSnapshot(payload: JSONObject) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val memories = payload.optJSONArray("memories") ?: JSONArray()
            for (i in 0 until memories.length()) memories.optJSONObject(i)?.let { item ->
                val text = item.optString("text").trim().take(4000)
                val createdAt = item.optLong("createdAt", System.currentTimeMillis())
                if (text.isNotBlank()) {
                    val exists = db.query("memories", arrayOf("id"), "text=? AND created_at=?",
                        arrayOf(JarvisDataCipher.encrypt(appContext, text), createdAt.toString()), null, null, null).use { it.moveToFirst() }
                    if (!exists) db.insert("memories", null, ContentValues().apply {
                        put("text", JarvisDataCipher.encrypt(appContext, text)); put("sensitive", 0)
                        put("created_at", createdAt); put("reminder_at", 0)
                    })
                }
            }

            val expenses = payload.optJSONArray("expenses") ?: JSONArray()
            for (i in 0 until expenses.length()) expenses.optJSONObject(i)?.let { item ->
                val amount = item.optLong("amountPaise")
                val category = item.optString("category")
                val note = item.optString("note")
                val createdAt = item.optLong("createdAt", System.currentTimeMillis())
                if (amount > 0 && category.isNotBlank()) {
                    val exists = db.query("expenses", arrayOf("id"),
                        "amount_paise=? AND category=? AND note=? AND created_at=?",
                        arrayOf(amount.toString(), category, note, createdAt.toString()), null, null, null).use { it.moveToFirst() }
                    if (!exists) db.insert("expenses", null, ContentValues().apply {
                        put("amount_paise", amount); put("category", category.take(60))
                        put("note", note.take(240)); put("created_at", createdAt)
                    })
                }
            }

            val documents = payload.optJSONArray("documents") ?: JSONArray()
            for (i in 0 until documents.length()) documents.optJSONObject(i)?.let { item ->
                val originalUri = item.optString("sourceUri")
                val sourceUri = "sync:" + originalUri
                val title = item.optString("title").take(180)
                val content = item.optString("content")
                val exists = db.query("documents", arrayOf("id"), "source_uri=?", arrayOf(sourceUri), null, null, null).use { it.moveToFirst() }
                if (!exists && content.isNotBlank()) db.insert("documents", null, ContentValues().apply {
                    put("title", title); put("source_uri", sourceUri)
                    put("content", JarvisDataCipher.encrypt(appContext, content)); put("indexed_at", item.optLong("indexedAt", System.currentTimeMillis()))
                })
            }

            val watch = payload.optJSONArray("watchLater") ?: JSONArray()
            for (i in 0 until watch.length()) watch.optJSONObject(i)?.let { item ->
                val url = item.optString("url")
                val title = item.optString("title")
                val createdAt = item.optLong("createdAt", System.currentTimeMillis())
                val exists = db.query("watch_later", arrayOf("id"), "url=? AND created_at=?",
                    arrayOf(url, createdAt.toString()), null, null, null).use { it.moveToFirst() }
                if (!exists && url.startsWith("https://")) db.insert("watch_later", null, ContentValues().apply {
                    put("title", title.take(180)); put("url", url.take(2048)); put("created_at", createdAt)
                })
            }

            val rules = payload.optJSONArray("focusRules") ?: JSONArray()
            for (i in 0 until rules.length()) rules.optJSONObject(i)?.let { item ->
                db.insertWithOnConflict("focus_rules", null, ContentValues().apply {
                    put("package_name", item.optString("packageName"))
                    put("daily_limit_minutes", item.optInt("dailyLimitMinutes", 60))
                    put("enabled", if (item.optBoolean("enabled", true)) 1 else 0)
                }, SQLiteDatabase.CONFLICT_IGNORE)
            }

            val budgets = payload.optJSONArray("budgets") ?: JSONArray()
            for (i in 0 until budgets.length()) budgets.optJSONObject(i)?.let { item ->
                db.insertWithOnConflict("budgets", null, ContentValues().apply {
                    put("category", item.optString("category")); put("amount_paise", item.optLong("amountPaise"))
                    put("updated_at", System.currentTimeMillis())
                }, SQLiteDatabase.CONFLICT_IGNORE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
            touch()
        }
    }

    data class WatchLater(val id: Long, val title: String, val url: String, val createdAt: Long)

    fun addWatchLater(title: String, url: String): Long {
        require(title.isNotBlank() && url.startsWith("https://"))
        val id = writableDatabase.insertOrThrow("watch_later", null, ContentValues().apply {
            put("title", title.take(180)); put("url", url.take(2048)); put("created_at", System.currentTimeMillis())
        })
        touch(); return id
    }

    fun watchLater(): List<WatchLater> {
        val result = mutableListOf<WatchLater>()
        readableDatabase.query("watch_later", null, null, null, null, null, "created_at DESC").use { c ->
            while (c.moveToNext()) result += WatchLater(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3))
        }
        return result
    }

    fun deleteWatchLater(id: Long): Boolean {
        val changed = writableDatabase.delete("watch_later", "id=?", arrayOf(id.toString())) > 0
        if (changed) touch(); return changed
    }

    fun addReminder(title: String, triggerAt: Long): Long {
        require(title.isNotBlank() && triggerAt > System.currentTimeMillis())
        val id = writableDatabase.insertOrThrow("reminders", null, ContentValues().apply {
            put("title", title.trim().take(240)); put("trigger_at", triggerAt); put("created_at", System.currentTimeMillis())
        })
        touch(); return id
    }

    fun pendingReminders(): List<Pair<Long, Pair<String, Long>>> {
        val result = mutableListOf<Pair<Long, Pair<String, Long>>>()
        readableDatabase.query("reminders", null, "completed=0", null, null, null, "trigger_at ASC").use { c ->
            while (c.moveToNext()) result += c.getLong(0) to (c.getString(1) to c.getLong(2))
        }
        return result
    }

    fun completeReminder(id: Long) {
        writableDatabase.update("reminders", ContentValues().apply { put("completed", 1) }, "id=?", arrayOf(id.toString())); touch()
    }

    fun upsertFocusRule(packageName: String, minutes: Int, enabled: Boolean = true) {
        require(packageName.isNotBlank() && minutes in 1..1440)
        writableDatabase.insertWithOnConflict("focus_rules", null, ContentValues().apply {
            put("package_name", packageName); put("daily_limit_minutes", minutes)
            put("enabled", if (enabled) 1 else 0)
        }, SQLiteDatabase.CONFLICT_REPLACE)
        touch()
    }

    fun focusRules(): List<FocusRule> {
        val result = mutableListOf<FocusRule>()
        readableDatabase.query("focus_rules", null, null, null, null, null, "package_name ASC").use { c ->
            while (c.moveToNext()) result += FocusRule(c.getLong(0), c.getString(1), c.getInt(2), c.getInt(3) != 0)
        }
        return result
    }
}
