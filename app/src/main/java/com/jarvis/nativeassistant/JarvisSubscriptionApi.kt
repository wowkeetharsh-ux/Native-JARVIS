package com.jarvis.nativeassistant

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

internal object JarvisSubscriptionApi {
    fun createOrder(endpoint: String, token: String, plan: String, deviceId: String): JSONObject =
        request(endpoint, token, "/api/subscription/create-order", "POST",
            JSONObject().put("plan", plan).put("deviceId", deviceId))

    fun verifyPayment(endpoint: String, token: String, orderId: String, paymentId: String, deviceId: String): JSONObject =
        request(endpoint, token, "/api/subscription/verify", "POST",
            JSONObject().put("orderId", orderId).put("paymentId", paymentId).put("deviceId", deviceId))

    fun status(endpoint: String, token: String, deviceId: String): JSONObject {
        val id = URLEncoder.encode(deviceId, "UTF-8")
        return request(endpoint, token, "/api/subscription/status?deviceId=$id", "GET", null)
    }

    private fun request(endpoint: String, token: String, path: String, method: String, payload: JSONObject?): JSONObject {
        val base = endpoint.trim().trimEnd('/')
        require(base.startsWith("https://", ignoreCase = true)) {
            "Settings → AI Connection में Render का HTTPS Backend URL दर्ज करें।"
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
                throw IllegalStateException(json.optString("error").ifBlank { "Subscription server HTTP $code" })
            }
            return json
        } finally {
            connection.disconnect()
        }
    }
}
