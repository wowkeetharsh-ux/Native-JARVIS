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

/** Encrypts provider tokens at rest with a key held in Android Keystore. */
internal class JarvisPluginVault(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("jarvis_plugin_vault", Context.MODE_PRIVATE)
    private val alias = "JARVIS_PLUGIN_TOKEN_KEY"

    fun save(provider: String, token: String) {
        require(provider in PROVIDERS && token.isNotBlank())
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val packed = cipher.iv + encrypted
        prefs.edit().putString(provider, Base64.encodeToString(packed, Base64.NO_WRAP)).apply()
    }

    fun read(provider: String): String? {
        require(provider in PROVIDERS)
        val packed = prefs.getString(provider, null)?.let { Base64.decode(it, Base64.NO_WRAP) } ?: return null
        if (packed.size <= 12) return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, packed.copyOfRange(0, 12)))
        return cipher.doFinal(packed.copyOfRange(12, packed.size)).toString(Charsets.UTF_8)
    }

    fun remove(provider: String) {
        require(provider in PROVIDERS)
        prefs.edit().remove(provider).apply()
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(
            alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }

    companion object {
        private val PROVIDERS = setOf("spotify", "google_drive", "notion", "sync")
    }
}
