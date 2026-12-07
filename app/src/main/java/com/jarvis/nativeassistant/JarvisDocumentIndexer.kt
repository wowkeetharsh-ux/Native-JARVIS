package com.jarvis.nativeassistant

import android.content.Context
import android.net.Uri
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.math.ln
import kotlin.math.sqrt

/** Local chunk index with sparse TF-IDF vectors and source/page citations. */
internal class JarvisDocumentIndexer(private val context: Context, private val store: JarvisFeatureStore) {
    data class AnswerContext(val text: String, val citations: List<String>)
    private data class Chunk(val doc: JarvisFeatureStore.Document, val source: String, val text: String, val terms: Map<String, Int>)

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
        val queryTerms = tokenize(question).groupingBy { it }.eachCount()
        if (queryTerms.isEmpty()) return AnswerContext("", emptyList())
        val chunks = store.documents().flatMap { doc -> chunksFor(doc) }
        if (chunks.isEmpty()) return AnswerContext("", emptyList())

        val documentFrequency = mutableMapOf<String, Int>()
        chunks.forEach { chunk -> chunk.terms.keys.forEach { term ->
            documentFrequency[term] = (documentFrequency[term] ?: 0) + 1
        } }
        val count = chunks.size.toDouble()
        val scored = chunks.map { chunk ->
            var dot = 0.0
            var chunkNorm = 0.0
            chunk.terms.forEach { (term, frequency) ->
                val idf = ln((count + 1.0) / ((documentFrequency[term] ?: 0) + 1.0)) + 1.0
                val weight = (1.0 + ln(frequency.toDouble())) * idf
                chunkNorm += weight * weight
                val queryFrequency = queryTerms[term] ?: 0
                if (queryFrequency > 0) dot += weight * (1.0 + ln(queryFrequency.toDouble())) * idf
            }
            val queryNorm = queryTerms.entries.sumOf { (term, frequency) ->
                val idf = ln((count + 1.0) / ((documentFrequency[term] ?: 0) + 1.0)) + 1.0
                val weight = (1.0 + ln(frequency.toDouble())) * idf
                weight * weight
            }
            val score = if (chunkNorm == 0.0 || queryNorm == 0.0) 0.0 else dot / (sqrt(chunkNorm) * sqrt(queryNorm))
            chunk to score
        }.filter { it.second > 0.0 }.sortedByDescending { it.second }.take(8)

        if (scored.isEmpty()) return AnswerContext("", emptyList())
        val contextText = scored.mapIndexed { index, pair ->
            val chunk = pair.first
            "[Source ${index + 1}: ${chunk.doc.title} • ${chunk.source}] ${chunk.text}"
        }.joinToString("\n").take(7000)
        val citations = scored.map { "${it.first.doc.title} • ${it.first.source}" }.distinct()
        return AnswerContext(contextText, citations)
    }

    private fun chunksFor(doc: JarvisFeatureStore.Document): List<Chunk> {
        val content = doc.content
        val pageMarker = Regex("(?im)(?:^|\\n)\\s*(?:page|पृष्ठ)\\s*[:#-]?\\s*(\\d+)\\s*(?:\\n|$)")
        val markers = pageMarker.findAll(content).toList()
        val sections = mutableListOf<Pair<String, String>>()
        if (markers.isNotEmpty()) {
            markers.forEachIndexed { index, marker ->
                val start = marker.range.last + 1
                val end = markers.getOrNull(index + 1)?.range?.first ?: content.length
                val pageText = content.substring(start, end).trim()
                if (pageText.isNotBlank()) sections += "Page ${marker.groupValues[1]}" to pageText
            }
        } else {
            val heading = Regex("(?m)^\\s*([A-Z][A-Z0-9 /&-]{3,80}|.{2,80}:)\\s*$")
            val matches = heading.findAll(content).toList()
            if (matches.isEmpty()) sections += "Document text" to content
            else {
                matches.forEachIndexed { index, match ->
                    val start = match.range.last + 1
                    val end = matches.getOrNull(index + 1)?.range?.first ?: content.length
                    val body = content.substring(start, end).trim()
                    if (body.isNotBlank()) sections += match.groupValues[1].trim() to body
                }
            }
        }
        return sections.flatMap { (source, sectionText) ->
            val sentences = sectionText.split(Regex("(?<=[.!?।])\\s+|\\n+")).filter { it.isNotBlank() }
            val grouped = mutableListOf<String>()
            var buffer = StringBuilder()
            sentences.forEach { sentence ->
                if (buffer.isNotEmpty() && buffer.length + sentence.length > 850) {
                    grouped += buffer.toString().trim(); buffer = StringBuilder()
                }
                if (buffer.isNotEmpty()) buffer.append(' ')
                buffer.append(sentence)
            }
            if (buffer.isNotEmpty()) grouped += buffer.toString().trim()
            grouped.mapNotNull { text ->
                val terms = tokenize(text).groupingBy { it }.eachCount()
                if (terms.isEmpty()) null else Chunk(doc, source, text, terms)
            }
        }
    }

    private fun tokenize(text: String): List<String> =
        text.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length > 2 && it !in STOP_WORDS }

    companion object {
        private val STOP_WORDS = setOf(
            "the", "and", "for", "with", "that", "this", "from", "are", "was", "were", "you", "your",
            "hai", "hain", "aur", "ka", "ki", "ke", "ko", "se", "mein", "kya", "एक", "और", "यह", "वह", "है", "का", "की", "के"
        )
    }
}
