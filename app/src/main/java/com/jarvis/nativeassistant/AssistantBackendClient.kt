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
        alarmContext: String = "",
        personalityStyle: String = ""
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
                .put("personalityStyle", personalityStyle.take(500))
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

    fun sendEmergencyWhatsApp(
        endpoint: String,
        clientToken: String,
        recipients: List<String>,
        commandLabel: String,
        locationUrl: String
    ): JSONObject {
        require(recipients.isNotEmpty() && recipients.size <= 5) { "1–5 WhatsApp contacts चुनें।" }
        val numbers = JSONArray()
        recipients.forEach { numbers.put(it.removePrefix("+")) }
        return requestJson(
            endpoint,
            clientToken,
            "/api/emergency/whatsapp",
            "POST",
            JSONObject()
                .put("recipients", numbers)
                .put("commandLabel", commandLabel.take(50))
                .put("locationUrl", locationUrl.take(500))
        )
    }

    fun extractPdfText(endpoint: String, clientToken: String, bytes: ByteArray): String {
        require(bytes.isNotEmpty() && bytes.size <= 7_000_000) { "PDF file 7 MB से छोटा होना चाहिए।" }
        return postMedia(endpoint, clientToken, "/api/document/extract", "application/pdf", bytes, "text")
    }

    fun analyzeScreen(endpoint: String, clientToken: String, jpeg: ByteArray): String {
        require(jpeg.isNotEmpty() && jpeg.size <= 3_500_000) { "Screen image बहुत बड़ी है।" }
        return postMedia(endpoint, clientToken, "/api/screen/understand", "image/jpeg", jpeg, "description")
    }

    private fun postMedia(endpoint: String, clientToken: String, path: String, mime: String, bytes: ByteArray, resultKey: String): String {
        val base = endpoint.trim().trimEnd('/')
        require(base.startsWith("https://")) { "AI backend URL must use HTTPS." }
        val url = URL(base + path)
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; connectTimeout = 10000; readTimeout = 60000; doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            if (clientToken.isNotBlank()) setRequestProperty("Authorization", "Bearer $clientToken")
        }
        try {
            val payload = JSONObject().put("mimeType", mime)
                .put("data", android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP))
            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val detail = runCatching { JSONObject(body).optString("error") }.getOrDefault("")
                throw IllegalStateException("HTTP $status: " + detail.ifBlank { "Media analysis failed." })
            }
            return JSONObject(body).optString(resultKey).trim().ifBlank { throw IllegalStateException("Backend returned empty media text.") }
        } finally {
            connection.disconnect()
        }
    }

    fun startOAuth(endpoint: String, clientToken: String, provider: String): String {
        val response = requestJson(endpoint, clientToken, "/api/oauth/start", "POST",
            JSONObject().put("provider", provider))
        return response.optString("authorizationUrl").takeIf { it.startsWith("https://") }
            ?: throw IllegalStateException("OAuth authorization URL नहीं मिला।")
    }

    fun getSyncSnapshot(endpoint: String, clientToken: String): JSONObject =
        requestJson(endpoint, clientToken, "/api/sync", "GET", null)

    fun putSyncSnapshot(endpoint: String, clientToken: String, payload: JSONObject, updatedAt: Long): JSONObject =
        requestJson(endpoint, clientToken, "/api/sync", "PUT",
            JSONObject().put("payload", payload).put("updatedAt", java.time.Instant.ofEpochMilli(updatedAt).toString()))

    fun pluginGet(endpoint: String, clientToken: String, path: String): JSONObject {
        require(path.startsWith("/api/plugins/"))
        return requestJson(endpoint, clientToken, path, "GET", null)
    }

    fun pluginPost(endpoint: String, clientToken: String, path: String, payload: JSONObject): JSONObject {
        require(path.startsWith("/api/plugins/"))
        return requestJson(endpoint, clientToken, path, "POST", payload)
    }

    private fun requestJson(endpoint: String, clientToken: String, path: String, method: String, payload: JSONObject?): JSONObject {
        val base = endpoint.trim().trimEnd('/')
        require(base.startsWith("https://")) { "AI backend URL must use HTTPS." }
        val connection = (URL(base + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method; connectTimeout = 10000; readTimeout = 30000
            setRequestProperty("Accept", "application/json")
            if (clientToken.isNotBlank()) setRequestProperty("Authorization", "Bearer $clientToken")
            if (payload != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (payload != null) connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val detail = runCatching { JSONObject(body).optString("error") }.getOrDefault("")
                throw IllegalStateException("HTTP $status: " + detail.ifBlank { "JARVIS backend request failed." })
            }
            return JSONObject(body)
        } finally {
            connection.disconnect()
        }
    }

}
