package com.jarvis.nativeassistant

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

internal class SubscriptionAlreadyActiveException(
    val subscription: JSONObject
) : IllegalStateException("J.A.R.V.I.S PRO पहले से active है। दोबारा payment की जरूरत नहीं है।")

internal object JarvisSubscriptionApi {
    fun createOrder(endpoint: String, sessionToken: String, plan: String): JSONObject =
        request(endpoint, sessionToken, "/api/subscription/create-order", "POST",
            JSONObject().put("plan", plan))

    fun verifyPayment(endpoint: String, sessionToken: String, orderId: String, paymentId: String, signature: String): JSONObject =
        request(endpoint, sessionToken, "/api/subscription/verify", "POST",
            JSONObject().put("orderId", orderId).put("paymentId", paymentId).put("signature", signature))

    fun status(endpoint: String, sessionToken: String): JSONObject =
        request(endpoint, sessionToken, "/api/subscription/status", "GET", null)

    private fun request(endpoint: String, token: String, path: String, method: String, payload: JSONObject?): JSONObject {
        val base = endpoint.trim().trimEnd('/')
        require(base.startsWith("https://", ignoreCase = true)) {
            "Settings → AI Connection में Render का HTTPS Backend URL दर्ज करें।"
        }
        require(token.isNotBlank()) { "पहले Gmail से JARVIS में login करें।" }
        val connection = (URL(base + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 8000
            readTimeout = 15000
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
            if (code == HttpURLConnection.HTTP_CONFLICT && path == "/api/subscription/create-order") {
                val subscription = json.optJSONObject("subscription")
                if (subscription?.optBoolean("active", false) == true) {
                    throw SubscriptionAlreadyActiveException(subscription)
                }
            }
            if (code !in 200..299) {
                throw IllegalStateException(json.optString("error").ifBlank { "Subscription server HTTP $code" })
            }
            return json
        } finally {
            connection.disconnect()
        }
    }
}
