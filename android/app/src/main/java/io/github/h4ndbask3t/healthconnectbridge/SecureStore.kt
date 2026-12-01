package io.github.h4ndbask3t.healthconnectbridge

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
 * Small secret store (Dropbox refresh token, web-URL bearer token). Values are encrypted with an
 * AES-256-GCM key that lives in the Android Keystore (non-exportable, hardware-backed where available)
 * and only the ciphertext is kept in a private SharedPreferences file. Excluded from backups
 * (see res/xml/backup_rules.xml): a restored ciphertext would be useless without the key anyway.
 * Secrets are never logged and never shown in the UI.
 */
object SecureStore {
    private const val KEY_ALIAS = "hcbridge-secrets-v1"
    private const val FILE = "hcbridge_secure"

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    fun put(c: Context, name: String, value: String?) {
        if (value.isNullOrEmpty()) { prefs(c).edit().remove(name).apply(); return }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val ct = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val packed = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)
        prefs(c).edit().putString(name, packed).apply()
    }

    /** null if missing or undecryptable (e.g. key wiped after a device reset). */
    fun get(c: Context, name: String): String? {
        val packed = prefs(c).getString(name, null) ?: return null
        return runCatching {
            val (iv, ct) = packed.split(':', limit = 2).map { Base64.decode(it, Base64.NO_WRAP) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)) }
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrNull()
    }

    fun has(c: Context, name: String): Boolean = prefs(c).contains(name)
    fun remove(c: Context, name: String) = prefs(c).edit().remove(name).apply()
}
