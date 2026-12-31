package com.padkeyext.data.sync

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Minimal cipher abstraction for encrypting local sync secrets at rest.
 * Android runtime uses [AndroidKeyStoreSecretCipher]; JVM unit tests can plug in any cipher.
 */
interface SecretCipher {
    fun encrypt(plaintext: String): String
    fun decrypt(ciphertext: String): String
}

/**
 * Native AndroidKeyStore AES-256-GCM cipher (API 26+, zero deprecated security-crypto dependencies).
 * Format: `v1:<base64(12B IV + AES-GCM ciphertext + 16B tag)>`.
 */
class AndroidKeyStoreSecretCipher(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) : SecretCipher {

    override fun encrypt(plaintext: String): String {
        val plainBytes = plaintext.toByteArray(Charsets.UTF_8)
        return try {
            encryptWithKey(getOrCreateSecretKey(), plainBytes)
        } catch (_: KeyPermanentlyInvalidatedException) {
            deleteKeySilently()
            encryptWithKey(getOrCreateSecretKey(), plainBytes)
        }
    }

    override fun decrypt(ciphertext: String): String {
        if (!ciphertext.startsWith(PREFIX_V1)) {
            throw GeneralSecurityException("Unsupported secret ciphertext format")
        }
        val payload = try {
            Base64.getDecoder().decode(ciphertext.removePrefix(PREFIX_V1))
        } catch (e: IllegalArgumentException) {
            throw GeneralSecurityException("Malformed base64 secret payload", e)
        }
        if (payload.size < IV_BYTES + GCM_TAG_BYTES) {
            throw GeneralSecurityException("Truncated secret payload")
        }
        val iv = payload.copyOfRange(0, IV_BYTES)
        val encrypted = payload.copyOfRange(IV_BYTES, payload.size)
        val key = getExistingSecretKey()
            ?: throw GeneralSecurityException("AndroidKeyStore key '$keyAlias' does not exist")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val decrypted = cipher.doFinal(encrypted)
        return decrypted.toString(Charsets.UTF_8)
    }

    private fun encryptWithKey(key: SecretKey, plainBytes: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        if (iv == null || iv.size != IV_BYTES) {
            throw GeneralSecurityException("Unexpected AES-GCM IV length: ${iv?.size}")
        }
        val encrypted = cipher.doFinal(plainBytes)
        val combined = ByteArray(iv.size + encrypted.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(encrypted, 0, combined, iv.size, encrypted.size)
        return PREFIX_V1 + Base64.getEncoder().encodeToString(combined)
    }

    private fun getExistingSecretKey(): SecretKey? {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val entry = ks.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry
        return entry?.secretKey
    }

    private fun getOrCreateSecretKey(): SecretKey {
        getExistingSecretKey()?.let { return it }
        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_BITS)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }

    private fun deleteKeySilently() {
        runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (ks.containsAlias(keyAlias)) {
                ks.deleteEntry(keyAlias)
            }
        }
    }

    companion object {
        const val DEFAULT_KEY_ALIAS = "chisakey_sync_credentials_v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PREFIX_V1 = "v1:"
        private const val KEY_BITS = 256
        private const val IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
        private const val GCM_TAG_BYTES = GCM_TAG_BITS / 8
    }
}

/**
 * Isolated encrypted credential store backed by its own private SharedPreferences file
 * (`chisakey_sync_secrets`).
 *
 * Strictly segregated from `AppPrefs`, `ChisaBackupManager`, and `CrashGuard`:
 * - Secrets stored here are never exported to JSON backups or logged in crash reports.
 * - On corrupted ciphertext or invalidated keystore key, gracefully clears the broken entry
 *   and returns `""` without throwing.
 */
class SyncCredentialStore(
    private val prefs: SharedPreferences,
    private val cipher: SecretCipher
) {

    fun getWebDavPassword(): String = readSecret(KEY_WEBDAV_PASSWORD)

    fun setWebDavPassword(password: String) = writeSecret(KEY_WEBDAV_PASSWORD, password)

    fun hasWebDavPassword(): Boolean = getWebDavPassword().isNotEmpty()

    fun getSyncPassphrase(): String = readSecret(KEY_SYNC_PASSPHRASE)

    fun setSyncPassphrase(passphrase: String) = writeSecret(KEY_SYNC_PASSPHRASE, passphrase)

    fun hasSyncPassphrase(): Boolean = getSyncPassphrase().isNotEmpty()

    fun clearAll() {
        prefs.edit()
            .remove(KEY_WEBDAV_PASSWORD)
            .remove(KEY_SYNC_PASSPHRASE)
            .apply()
    }

    private fun readSecret(key: String): String {
        val stored = prefs.getString(key, null)
        if (stored.isNullOrEmpty()) return ""
        return try {
            cipher.decrypt(stored)
        } catch (_: Exception) {
            // Gracefully degrade on key invalidation or corrupted ciphertext: wipe stale blob and return empty.
            prefs.edit().remove(key).apply()
            ""
        }
    }

    private fun writeSecret(key: String, plaintext: String) {
        if (plaintext.isEmpty()) {
            prefs.edit().remove(key).apply()
            return
        }
        try {
            val encrypted = cipher.encrypt(plaintext)
            prefs.edit().putString(key, encrypted).apply()
        } catch (_: Exception) {
            // Never persist plaintext fallback if hardware keystore fails; clear stale entry instead.
            prefs.edit().remove(key).apply()
        }
    }

    companion object {
        const val PREFS_NAME = "chisakey_sync_secrets"
        internal const val KEY_WEBDAV_PASSWORD = "enc_webdav_password"
        internal const val KEY_SYNC_PASSPHRASE = "enc_sync_passphrase"

        fun create(context: Context): SyncCredentialStore {
            val appCtx = context.applicationContext
            val sp = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return SyncCredentialStore(sp, AndroidKeyStoreSecretCipher())
        }
    }
}
