package com.jarvis.nativeassistant

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal object JarvisAccountManager {
    private const val PREFS = "jarvis_google_account"
    private const val SESSION = "encrypted_session"
    private const val USER_ID = "user_id"
    private const val EMAIL = "email"
    private const val NAME = "display_name"
    private const val PICTURE = "picture_url"
    private const val EXPIRES = "expires_at"
    private const val KEY_ALIAS = "jarvis.google.session.v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    fun sessionToken(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getLong(EXPIRES, 0L) <= System.currentTimeMillis()) return ""
        val encrypted = prefs.getString(SESSION, "").orEmpty()
        if (encrypted.isBlank()) return ""
        return runCatching { decrypt(encrypted) }.getOrDefault("")
    }

    fun isSignedIn(context: Context): Boolean = sessionToken(context).isNotBlank()
    fun userId(context: Context): String = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(USER_ID, "").orEmpty()
    fun email(context: Context): String = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(EMAIL, "").orEmpty()
    fun name(context: Context): String = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(NAME, "").orEmpty()
    fun pictureUrl(context: Context): String = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(PICTURE, "").orEmpty()

    fun saveSession(context: Context, response: JSONObject): Boolean {
        val token = response.optString("sessionToken")
        val expires = response.optLong("expiresAtEpochMs", 0L)
        val user = response.optJSONObject("user") ?: JSONObject()
        val id = user.optString("id")
        val email = user.optString("email")
        if (token.isBlank() || expires <= System.currentTimeMillis() || id.isBlank() ||
            !email.lowercase().endsWith("@gmail.com")) return false
        val encrypted = runCatching { encrypt(token) }.getOrNull() ?: return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val previousId = prefs.getString(USER_ID, "").orEmpty()
        if (previousId.isNotBlank() && previousId != id) JarvisSubscriptionManager.clear(context)
        return prefs.edit()
            .putString(SESSION, encrypted)
            .putString(USER_ID, id)
            .putString(EMAIL, email)
            .putString(NAME, user.optString("name"))
            .putString(PICTURE, user.optString("picture"))
            .putLong(EXPIRES, expires)
            .commit()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        JarvisSubscriptionManager.clear(context)
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build())
        return generator.generateKey()
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        return Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        require(bytes.size > 12) { "Saved Gmail session is incomplete." }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        return String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
    }
}
