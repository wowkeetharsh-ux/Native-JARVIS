package com.jarvis.nativeassistant

import android.content.Context
import org.json.JSONObject
import java.util.UUID

internal object PendingActionStore {
    private const val PREFS = "jarvis_pending_actions_v2"
    private const val KEY = "pending_action"
    const val TTL_MS = 15_000L

    data class PendingAction(val id: String, val action: String, val payload: String, val createdAt: Long, val expiresAt: Long)
    enum class ResultKind { CONFIRMED, CANCELLED, EXPIRED }
    data class Resolution(val kind: ResultKind, val action: PendingAction)

    fun save(context: Context, action: String, payload: String, now: Long = System.currentTimeMillis()): PendingAction {
        require(action.isNotBlank())
        val pending = PendingAction(UUID.randomUUID().toString(), action, payload, now, now + TTL_MS)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, JSONObject()
                .put("id", pending.id)
                .put("action", pending.action)
                .put("payload", pending.payload)
                .put("createdAt", pending.createdAt)
                .put("expiresAt", pending.expiresAt)
                .toString()).apply()
        return pending
    }

    fun peek(context: Context, now: Long = System.currentTimeMillis()): PendingAction? {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return null
        val pending = decode(raw)
        if (pending == null || now >= pending.expiresAt) {
            clear(context)
            return null
        }
        return pending
    }

    fun resolve(context: Context, spoken: String, now: Long = System.currentTimeMillis()): Resolution? {
        val positive = isAffirmative(spoken)
        val negative = isNegative(spoken)
        if (!positive && !negative) return null
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return null
        val pending = decode(raw)
        clear(context)
        if (pending == null) return null
        return Resolution(
            when {
                now >= pending.expiresAt -> ResultKind.EXPIRED
                positive -> ResultKind.CONFIRMED
                else -> ResultKind.CANCELLED
            }, pending
        )
    }

    private fun decode(raw: String): PendingAction? = runCatching {
        val json = JSONObject(raw)
        PendingAction(json.optString("id"), json.optString("action"), json.optString("payload"),
            json.optLong("createdAt"), json.optLong("expiresAt"))
            .takeIf { it.id.isNotBlank() && it.action.isNotBlank() }
    }.getOrNull()

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }

    fun isAffirmative(spoken: String): Boolean =
        normalizeConfirmation(spoken) in setOf("yes", "haan", "han", "ha", "हाँ", "हां", "जी", "जी हाँ")

    fun isNegative(spoken: String): Boolean =
        normalizeConfirmation(spoken) in setOf("no", "nahi", "nahin", "नहीं", "ना", "cancel", "रद्द")

    private fun normalizeConfirmation(value: String): String =
        value.trim().lowercase().replace(Regex("[.!?।,]+$"), "").replace(Regex("\\s+"), " ").trim()

    fun clearLegacy(context: Context) {
        context.getSharedPreferences("jarvis_pending_actions", Context.MODE_PRIVATE).edit()
            .remove("sensitive_memory").remove("confirm_delete_memory").remove("screen_click_confirm").apply()
    }
}
