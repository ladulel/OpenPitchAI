package com.openpitchai.app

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
 * API keys, one per provider, encrypted with an AES-256-GCM key that never leaves the Android Keystore.
 * Stored in their own prefs file, excluded from backups and device transfer (res/xml rules). Keys are never
 * logged, never put in exports or .openpitchai files, and only decrypted at the moment a request is built.
 */
class KeyVault(context: Context, file: String = FILE) {
    private val sp = context.applicationContext.getSharedPreferences(file, Context.MODE_PRIVATE)

    fun has(provider: AgentProvider): Boolean = sp.contains(provider.name)

    fun put(provider: AgentProvider, apiKey: String) {
        val clean = apiKey.trim()
        if (clean.isEmpty()) { remove(provider); return }
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, secret())
        val ct = cipher.doFinal(clean.toByteArray(Charsets.UTF_8))
        sp.edit().putString(provider.name, b64(cipher.iv) + ":" + b64(ct)).apply()
    }

    /** The key, or null when none is saved or it can no longer be decrypted (e.g. the Keystore key was reset). */
    fun get(provider: AgentProvider): String? {
        val stored = sp.getString(provider.name, null) ?: return null
        return try {
            val (iv, ct) = stored.split(":").let { Base64.decode(it[0], Base64.NO_WRAP) to Base64.decode(it[1], Base64.NO_WRAP) }
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        } catch (_: Exception) {
            remove(provider)
            null
        }
    }

    fun remove(provider: AgentProvider) { sp.edit().remove(provider.name).apply() }

    /** Last four characters, for "Key saved ••••ab12" (never the key itself). */
    fun hint(provider: AgentProvider): String? = get(provider)?.takeLast(4)

    private fun secret(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun b64(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)

    companion object {
        const val FILE = "openpitchai_vault"
        private const val ALIAS = "openpitchai_agent_keys"
        private const val TRANSFORM = "AES/GCM/NoPadding"
    }
}
