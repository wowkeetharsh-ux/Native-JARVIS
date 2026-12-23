package com.jarvis.nativeassistant

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

internal object JarvisAccountApi {
    fun googleWebClientId(endpoint: String, backendToken: String): String {
        val response = request(endpoint, backendToken, "/api/auth/config", "GET", null)
        return response.optString("googleWebClientId").also {
            require(it.endsWith(".apps.googleusercontent.com")) {
                "Render में सही GOOGLE_WEB_CLIENT_ID configure करें।"
            }
        }
    }

    fun signIn(
        endpoint: String,
        backendToken: String,
        idToken: String,
        nonce: String,
        legacyDeviceId: String
    ): JSONObject = request(
        endpoint, backendToken, "/api/auth/google", "POST",
        JSONObject()
            .put("idToken", idToken)
            .put("nonce", nonce)
            .put("legacyDeviceId", legacyDeviceId)
    )

    private fun request(
        endpoint: String,
        token: String,
        path: String,
        method: String,
        payload: JSONObject?
    ): JSONObject {
        val base = endpoint.trim().trimEnd('/')
        require(base.startsWith("https://", ignoreCase = true)) {
            "Settings → AI Connection में Render का HTTPS Backend URL दर्ज करें।"
        }
        require(token.isNotBlank()) {
            "Settings → AI Connection में JARVIS backend access token save करें।"
        }
        val connection = (URL(base + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 12000
            readTimeout = 25000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Authorization", "Bearer $token")
            if (payload != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (payload != null) connection.outputStream.use {
                it.write(payload.toString().toByteArray(Charsets.UTF_8))
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(body) }.getOrElse { JSONObject() }
            if (code !in 200..299) {
                throw IllegalStateException(json.optString("error").ifBlank { "Login server HTTP $code" })
            }
            return json
        } finally {
            connection.disconnect()
        }
    }
}
