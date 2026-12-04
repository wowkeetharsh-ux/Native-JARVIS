package com.jarvis.nativeassistant

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Calls a user-configured JARVIS backend. Provider credentials must remain on the server.
 */
internal object AssistantBackendClient {
    fun ask(
        endpoint: String,
        clientToken: String,
        text: String,
        history: JSONArray,
        memory: String = "",
        alarmContext: String = ""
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
                .put("memory", memory.take(4000))
                .put("alarmContext", alarmContext.take(1200))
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

}
