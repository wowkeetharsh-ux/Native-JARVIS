package com.jarvis.nativeassistant

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Private, on-device storage for long-term memories, expenses, documents and focus rules. */
internal class JarvisFeatureStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "jarvis_features.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE memories (id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT NOT NULL, sensitive INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL, reminder_at INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE expenses (id INTEGER PRIMARY KEY AUTOINCREMENT, amount_paise INTEGER NOT NULL, category TEXT NOT NULL, note TEXT NOT NULL, created_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE documents (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, source_uri TEXT NOT NULL, content TEXT NOT NULL, indexed_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE focus_rules (id INTEGER PRIMARY KEY AUTOINCREMENT, package_name TEXT NOT NULL UNIQUE, daily_limit_minutes INTEGER NOT NULL, enabled INTEGER NOT NULL DEFAULT 1)")
        db.execSQL("CREATE TABLE reminders (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, trigger_at INTEGER NOT NULL, created_at INTEGER NOT NULL, completed INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE watch_later (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, url TEXT NOT NULL, created_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE budgets (category TEXT PRIMARY KEY, amount_paise INTEGER NOT NULL, updated_at INTEGER NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    data class Memory(val id: Long, val text: String, val sensitive: Boolean, val createdAt: Long, val reminderAt: Long)
    data class Expense(val id: Long, val amountPaise: Long, val category: String, val note: String, val createdAt: Long)
    data class Document(val id: Long, val title: String, val sourceUri: String, val content: String, val indexedAt: Long)
    data class FocusRule(val id: Long, val packageName: String, val dailyLimitMinutes: Int, val enabled: Boolean)

    fun addMemory(text: String, sensitive: Boolean = false, reminderAt: Long = 0L): Long {
        val clean = text.trim().take(4000)
        require(clean.isNotBlank())
        return writableDatabase.insertOrThrow("memories", null, ContentValues().apply {
            put("text", clean); put("sensitive", if (sensitive) 1 else 0)
            put("created_at", System.currentTimeMillis()); put("reminder_at", reminderAt)
        })
    }

    fun memories(includeSensitive: Boolean = false): List<Memory> {
        val result = mutableListOf<Memory>()
        val where = if (includeSensitive) null else "sensitive=0"
        readableDatabase.query("memories", null, where, null, null, null, "created_at DESC").use { c ->
            while (c.moveToNext()) result += Memory(c.getLong(0), c.getString(1), c.getInt(2) != 0, c.getLong(3), c.getLong(4))
        }
        return result
    }

    fun editMemory(id: Long, text: String): Boolean {
        val clean = text.trim().take(4000)
        require(clean.isNotBlank())
        return writableDatabase.update("memories", ContentValues().apply { put("text", clean) }, "id=?", arrayOf(id.toString())) > 0
    }

    fun deleteMemory(id: Long): Boolean =
        writableDatabase.delete("memories", "id=?", arrayOf(id.toString())) > 0

    fun memoryContext(query: String, maxItems: Int = 8): String {
        val words = query.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 }.toSet()
        return memories(false).map { memory ->
            val body = memory.text.lowercase()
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
        return writableDatabase.insertOrThrow("expenses", null, ContentValues().apply {
            put("amount_paise", amountPaise); put("category", category.take(60))
            put("note", note.take(240)); put("created_at", System.currentTimeMillis())
        })
    }

    fun expenses(since: Long = 0L, limit: Int = 100): List<Expense> {
        val result = mutableListOf<Expense>()
        readableDatabase.query("expenses", null, "created_at>=?", arrayOf(since.toString()), null, null, "created_at DESC", limit.coerceIn(1, 1000).toString()).use { c ->
            while (c.moveToNext()) result += Expense(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getLong(4))
        }
        return result
    }

    fun deleteExpense(id: Long): Boolean =
        writableDatabase.delete("expenses", "id=?", arrayOf(id.toString())) > 0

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
            put("content", clean); put("indexed_at", System.currentTimeMillis())
        }
        return if (existing > 0) {
            writableDatabase.update("documents", values, "id=?", arrayOf(existing.toString()))
            existing
        } else writableDatabase.insertOrThrow("documents", null, values)
    }

    fun documents(): List<Document> {
        val result = mutableListOf<Document>()
        readableDatabase.query("documents", null, null, null, null, null, "indexed_at DESC").use { c ->
            while (c.moveToNext()) result += Document(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4))
        }
        return result
    }

    fun deleteDocument(id: Long): Boolean =
        writableDatabase.delete("documents", "id=?", arrayOf(id.toString())) > 0

    fun searchDocuments(question: String, maxChunks: Int = 5): List<Pair<Document, String>> {
        val words = question.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 }.toSet()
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



    data class WatchLater(val id: Long, val title: String, val url: String, val createdAt: Long)

    fun addWatchLater(title: String, url: String): Long {
        require(title.isNotBlank() && url.startsWith("https://"))
        return writableDatabase.insertOrThrow("watch_later", null, ContentValues().apply {
            put("title", title.take(180)); put("url", url.take(2048)); put("created_at", System.currentTimeMillis())
        })
    }

    fun watchLater(): List<WatchLater> {
        val result = mutableListOf<WatchLater>()
        readableDatabase.query("watch_later", null, null, null, null, null, "created_at DESC").use { c ->
            while (c.moveToNext()) result += WatchLater(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3))
        }
        return result
    }

    fun deleteWatchLater(id: Long): Boolean =
        writableDatabase.delete("watch_later", "id=?", arrayOf(id.toString())) > 0

    fun addReminder(title: String, triggerAt: Long): Long {
        require(title.isNotBlank() && triggerAt > System.currentTimeMillis())
        return writableDatabase.insertOrThrow("reminders", null, ContentValues().apply {
            put("title", title.trim().take(240)); put("trigger_at", triggerAt); put("created_at", System.currentTimeMillis())
        })
    }

    fun pendingReminders(): List<Pair<Long, Pair<String, Long>>> {
        val result = mutableListOf<Pair<Long, Pair<String, Long>>>()
        readableDatabase.query("reminders", null, "completed=0", null, null, null, "trigger_at ASC").use { c ->
            while (c.moveToNext()) result += c.getLong(0) to (c.getString(1) to c.getLong(2))
        }
        return result
    }

    fun completeReminder(id: Long) {
        writableDatabase.update("reminders", ContentValues().apply { put("completed", 1) }, "id=?", arrayOf(id.toString()))
    }

    fun upsertFocusRule(packageName: String, minutes: Int, enabled: Boolean = true) {
        require(packageName.isNotBlank() && minutes in 1..1440)
        writableDatabase.insertWithOnConflict("focus_rules", null, ContentValues().apply {
            put("package_name", packageName); put("daily_limit_minutes", minutes)
            put("enabled", if (enabled) 1 else 0)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun focusRules(): List<FocusRule> {
        val result = mutableListOf<FocusRule>()
        readableDatabase.query("focus_rules", null, null, null, null, null, "package_name ASC").use { c ->
            while (c.moveToNext()) result += FocusRule(c.getLong(0), c.getString(1), c.getInt(2), c.getInt(3) != 0)
        }
        return result
    }
}
