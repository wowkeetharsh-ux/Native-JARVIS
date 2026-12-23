package com.jarvis.nativeassistant

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Device-local credentials protected by non-exportable Android Keystore AES-GCM keys.
 * Gemini API keys never enter source code, BuildConfig, logs, URLs, or backups.
 */
internal object JarvisAiSettings {
    private const val PREFS = "jarvis_ai_settings"
    private const val ENDPOINT_KEY = "endpoint"
    private const val TOKEN_KEY = "encrypted_token"
    private const val GEMINI_KEY = "encrypted_gemini_api_key"
    private const val GEMINI_MODEL = "gemini_model"
    private const val BACKEND_KEY_ALIAS = "jarvis.ai.backend.token.v1"
    private const val GEMINI_KEY_ALIAS = "jarvis.gemini.api.key.v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val DEFAULT_ENDPOINT = "https://jarvis-ai-backend-us.onrender.com"

    /** Fresh installs use the documented JARVIS backend; a saved endpoint can override it. */
    fun endpoint(context: Context): String = context
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getString(ENDPOINT_KEY, "").orEmpty().trim().trimEnd('/')
        .ifBlank { DEFAULT_ENDPOINT }

    fun token(context: Context): String {
        val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(TOKEN_KEY, "").orEmpty()
        if (encoded.isBlank()) return BuildConfig.JARVIS_BACKEND_TOKEN.trim()
        return runCatching { decrypt(encoded, BACKEND_KEY_ALIAS).trim() }.getOrDefault("")
    }

    fun hasToken(context: Context): Boolean = token(context).isNotBlank()

    fun hasUnreadableSavedToken(context: Context): Boolean {
        val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(TOKEN_KEY, "").orEmpty()
        return encoded.isNotBlank() && runCatching { decrypt(encoded, BACKEND_KEY_ALIAS) }.isFailure
    }

    fun clearToken(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(TOKEN_KEY).apply()
    }

    fun save(context: Context, endpoint: String, token: String): Boolean {
        val cleanEndpoint = endpoint.trim().trimEnd('/')
        if (cleanEndpoint.isNotBlank() && !cleanEndpoint.startsWith("https://", ignoreCase = true)) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val editor = prefs.edit().putString(ENDPOINT_KEY, cleanEndpoint)
        if (token.isNotBlank()) {
            val encrypted = runCatching { encrypt(token.trim(), BACKEND_KEY_ALIAS) }.getOrNull() ?: return false
            editor.putString(TOKEN_KEY, encrypted)
        }
        return editor.commit()
    }

    /** Gemini key exists only as AES-GCM ciphertext in private app preferences. */
    fun geminiApiKey(context: Context): String {
        val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(GEMINI_KEY, "").orEmpty()
        if (encoded.isBlank()) return ""
        return runCatching { decrypt(encoded, GEMINI_KEY_ALIAS).trim() }.getOrDefault("")
    }

    fun hasGeminiApiKey(context: Context): Boolean = geminiApiKey(context).isNotBlank()

    fun hasUnreadableGeminiApiKey(context: Context): Boolean {
        val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(GEMINI_KEY, "").orEmpty()
        return encoded.isNotBlank() && runCatching { decrypt(encoded, GEMINI_KEY_ALIAS) }.isFailure
    }

    fun geminiModel(context: Context): String = context
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getString(GEMINI_MODEL, "").orEmpty()
        .ifBlank { "gemini-2.5-flash" }

    fun saveGeminiApiKey(context: Context, apiKey: String, model: String): Boolean {
        val clean = apiKey.trim()
        val selectedModel = model.trim().removePrefix("models/")
        if (clean.length < 20 || clean.any { it.isWhitespace() } ||
            selectedModel.isBlank() || selectedModel.contains('/') || selectedModel.contains("..")
        ) return false
        val encrypted = runCatching { encrypt(clean, GEMINI_KEY_ALIAS) }.getOrNull() ?: return false
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(GEMINI_KEY, encrypted)
            .putString(GEMINI_MODEL, selectedModel)
            .commit()
    }

    fun clearGeminiApiKey(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(GEMINI_KEY)
            .remove(GEMINI_MODEL)
            .commit()
        runCatching {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(GEMINI_KEY_ALIAS)
        }
    }

    private fun key(alias: String): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encrypt(value: String, alias: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key(alias))
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    private fun decrypt(value: String, alias: String): String {
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        require(bytes.size > 12) { "Encrypted credential is incomplete." }
        val iv = bytes.copyOfRange(0, 12)
        val ciphertext = bytes.copyOfRange(12, bytes.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(alias), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }
}
