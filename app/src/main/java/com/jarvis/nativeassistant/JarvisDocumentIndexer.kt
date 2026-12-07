package com.jarvis.nativeassistant

import android.content.Context
import android.net.Uri
import java.io.BufferedReader
import java.io.InputStreamReader

/** Local document text index and citation-aware retrieval. */
internal class JarvisDocumentIndexer(private val context: Context, private val store: JarvisFeatureStore) {
    data class AnswerContext(val text: String, val citations: List<String>)

    fun importPlainText(uri: Uri, title: String): Long {
        val content = context.contentResolver.openInputStream(uri)?.use { stream ->
            BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).readText()
        }.orEmpty()
        require(content.isNotBlank()) { "इस document में readable text नहीं मिला।" }
        return store.saveDocument(title, uri.toString(), content)
    }

    fun importTextNote(title: String, content: String): Long =
        store.saveDocument(title, "note:${title.trim().lowercase()}", content)

    fun retrieve(question: String): AnswerContext {
        val matches = store.searchDocuments(question, 8)
        if (matches.isEmpty()) return AnswerContext("", emptyList())
        val grouped = matches.groupBy { it.first.id }
        val context = matches.mapIndexed { index, item ->
            "[Source ${index + 1}: ${item.first.title}] ${item.second}"
        }.joinToString("\n")
        val citations = grouped.values.map { rows ->
            val doc = rows.first().first
            "${doc.title} • local text index"
        }
        return AnswerContext(context.take(6000), citations)
    }
}
