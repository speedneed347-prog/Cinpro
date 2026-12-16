package com.example.security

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
 * Hardware-backed Android Keystore AES-256-GCM manager for sensitive credentials
 * (RTMP stream keys, remote pairing shared secrets, optional cloud access tokens).
 */
class KeystoreSecretManager(context: Context) {

    private val prefs = context.getSharedPreferences("cinepro_keystore_vault", Context.MODE_PRIVATE)

    fun putSecret(key: String, plainText: String) {
        if (plainText.isEmpty()) {
            removeSecret(key)
            return
        }
        val secretKey = getOrCreateAesKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val encoded = "${Base64.encodeToString(iv, Base64.NO_WRAP)}:${Base64.encodeToString(encrypted, Base64.NO_WRAP)}"
        prefs.edit().putString(key, encoded).apply()
    }

    fun saveSecret(key: String, plainText: String) = putSecret(key, plainText)

    fun readSecret(key: String): String? = getSecret(key)

    fun getSecret(key: String): String? {
        val raw = prefs.getString(key, null) ?: return null
        val parts = raw.split(':', limit = 2)
        if (parts.size != 2) return null
        return try {
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val cipherText = Base64.decode(parts[1], Base64.NO_WRAP)
            val secretKey = getOrCreateAesKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
            String(cipher.doFinal(cipherText), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    fun hasSecret(key: String): Boolean = prefs.contains(key)

    fun removeSecret(key: String) {
        prefs.edit().remove(key).apply()
    }

    private fun getOrCreateAesKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "cinepro_master_aes_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"

        const val KEY_RTMP_STREAM_KEY = "rtmp_stream_key"
        const val KEY_REMOTE_PAIR_TOKEN = "remote_pair_token"
        const val KEY_CLOUD_API_TOKEN = "cloud_api_token"

        /** Pure-Kotlin helper used for unit testing secret redaction formatting. */
        fun maskSecretForDisplay(secret: String?): String {
            if (secret.isNullOrBlank()) return "Not configured"
            if (secret.length <= 4) return "••••"
            return "${"•".repeat((secret.length - 4).coerceAtMost(12))}${secret.takeLast(4)}"
        }
    }
}
