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
 * Stores only the optional JARVIS backend access token with Android Keystore encryption.
 * The provider API key is never stored in the app; it belongs only on the backend server.
 */
internal object JarvisAiSettings {
    private const val PREFS = "jarvis_ai_settings"
    private const val ENDPOINT_KEY = "endpoint"
    private const val TOKEN_KEY = "encrypted_token"
    private const val KEY_ALIAS = "jarvis.ai.backend.token.v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    fun endpoint(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stored = prefs.getString(ENDPOINT_KEY, "").orEmpty().trim().trimEnd('/')
        // Migrate the previously deployed Singapore URL to the Oregon endpoint.
        val resolved = when {
            stored.isBlank() -> BuildConfig.JARVIS_BACKEND_URL
            stored == "https://jarvis-ai-backend-cowa.onrender.com" ->
                BuildConfig.JARVIS_BACKEND_URL
            else -> stored
        }
        if (stored != resolved) prefs.edit().putString(ENDPOINT_KEY, resolved).apply()
        return resolved
    }

    fun token(context: Context): String {
        val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(TOKEN_KEY, "").orEmpty()
        if (encoded.isBlank()) return BuildConfig.JARVIS_BACKEND_TOKEN.trim()
        // Never silently substitute a blank build-time token when a saved encrypted
        // token cannot be opened. The UI can then ask the user to enter it again.
        return runCatching { decrypt(encoded).trim() }.getOrDefault("")
    }

    fun hasToken(context: Context): Boolean = token(context).isNotBlank()

    fun hasUnreadableSavedToken(context: Context): Boolean {
        val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(TOKEN_KEY, "").orEmpty()
        return encoded.isNotBlank() && runCatching { decrypt(encoded) }.isFailure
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
            val encrypted = runCatching { encrypt(token.trim()) }.getOrNull() ?: return false
            editor.putString(TOKEN_KEY, encrypted)
        }
        editor.apply()
        return true
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        require(bytes.size > 12) { "Encrypted token is incomplete." }
        val iv = bytes.copyOfRange(0, 12)
        val ciphertext = bytes.copyOfRange(12, bytes.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }
}
