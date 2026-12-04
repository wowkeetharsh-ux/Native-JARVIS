package com.jarvis.nativeassistant

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.io.File
import java.io.FileOutputStream

/**
 * Calls a user-configured JARVIS backend. Provider credentials must remain on the server.
 */
internal object AssistantBackendClient {
    fun ask(
        endpoint: String,
        clientToken: String,
        text: String,
        history: JSONArray
    ): JSONObject {
        val base = endpoint.trim().trimEnd('/')
        require(base.startsWith("https://")) { "AI backend URL must use HTTPS." }
        val url = if (base.endsWith("/api/assistant")) base else "$base/api/assistant"
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 6000
            readTimeout = 25000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            if (clientToken.isNotBlank()) setRequestProperty("Authorization", "Bearer $clientToken")
        }
        try {
            val payload = JSONObject()
                .put("text", text)
                .put("history", history)
                .put("platform", "android")
                .put("language", "hi-IN,en-IN")
            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val detail = runCatching { JSONObject(body).optString("error") }.getOrDefault("")
                throw IllegalStateException("HTTP $status: " + detail.ifBlank { "AI backend request failed." })
            }
            return JSONObject(body)
        } finally {
            connection.disconnect()
        }
    }

    data class CloudVoice(
        val voiceId: String,
        val name: String,
        val gender: String,
        val accent: String,
        val age: String,
        val description: String,
        val previewUrl: String,
        val languages: List<String>
    )

    fun getElevenLabsVoices(endpoint: String, clientToken: String, gender: String): List<CloudVoice> {
        val base = endpoint.trim().trimEnd('/')
        require(base.startsWith("https://")) { "Voice backend URL must use HTTPS." }
        val safeGender = gender.lowercase().takeIf { it in setOf("male", "female", "all") } ?: "all"
        val url = "$base/api/voices?gender=$safeGender"
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 20000
            setRequestProperty("Accept", "application/json")
            if (clientToken.isNotBlank()) setRequestProperty("Authorization", "Bearer $clientToken")
        }
        try {
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val detail = runCatching { JSONObject(body).optString("error") }.getOrDefault("")
                throw IllegalStateException("HTTP $status: " + detail.ifBlank { "Voice list request failed." })
            }
            val voices = JSONObject(body).optJSONArray("voices") ?: JSONArray()
            return (0 until voices.length()).mapNotNull { index ->
                val item = voices.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optString("voiceId").trim()
                if (id.isBlank()) return@mapNotNull null
                CloudVoice(
                    voiceId = id,
                    name = item.optString("name", "Voice"),
                    gender = item.optString("gender", "unknown"),
                    accent = item.optString("accent", ""),
                    age = item.optString("age", ""),
                    description = item.optString("description", ""),
                    previewUrl = item.optString("previewUrl", ""),
                    languages = item.optJSONArray("languages")?.let { array ->
                        (0 until array.length()).mapNotNull { i ->
                            array.optJSONObject(i)?.optString("language")?.takeIf { it.isNotBlank() }
                        }
                    }.orEmpty()
                )
            }
        } finally {
            connection.disconnect()
        }
    }

    fun synthesizeElevenLabs(
        endpoint: String,
        clientToken: String,
        text: String,
        voiceId: String,
        destination: File
    ): File {
        val base = endpoint.trim().trimEnd('/')
        require(base.startsWith("https://")) { "Voice backend URL must use HTTPS." }
        val connection = (URL("$base/api/voice/synthesize").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10000
            readTimeout = 50000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "audio/mpeg, application/json")
            if (clientToken.isNotBlank()) setRequestProperty("Authorization", "Bearer $clientToken")
        }
        try {
            val payload = JSONObject().put("text", text.take(3000)).put("voiceId", voiceId)
            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            if (status !in 200..299) {
                val stream = connection.errorStream
                val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                val detail = runCatching { JSONObject(body).optString("error") }.getOrDefault("")
                throw IllegalStateException("HTTP $status: " + detail.ifBlank { "ElevenLabs speech request failed." })
            }
            var total = 0L
            connection.inputStream.use { input ->
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > 20L * 1024L * 1024L) throw IllegalStateException("Generated voice audio is too large.")
                        output.write(buffer, 0, count)
                    }
                }
            }
            if (total < 100L) throw IllegalStateException("ElevenLabs returned empty audio.")
            return destination
        } catch (e: Exception) {
            destination.delete()
            throw e
        } finally {
            connection.disconnect()
        }
    }

}
