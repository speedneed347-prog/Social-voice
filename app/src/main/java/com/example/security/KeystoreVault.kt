package com.example.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Protects local secrets at rest using the hardware-backed Android Keystore (AES-256-GCM).
 * Private identity keys and the SQLCipher database passphrase never leave the device in plaintext.
 */
class KeystoreVault(private val context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val secureRandom = SecureRandom()

    /**
     * Retrieves or generates a random 256-bit SQLCipher database passphrase wrapped by the
     * Android Keystore AES-256-GCM master key. Never hardcodes any static passphrase.
     */
    @Synchronized
    fun getOrCreateDatabasePassphrase(): ByteArray {
        val existingCiphertext = prefs.getString(KEY_WRAPPED_DB_SECRET, null)
        val existingIv = prefs.getString(KEY_WRAPPED_DB_IV, null)
        if (existingCiphertext != null && existingIv != null) {
            return decryptWithKeystore(
                Base64.decode(existingCiphertext, Base64.NO_WRAP),
                Base64.decode(existingIv, Base64.NO_WRAP)
            )
        }
        val rawPassphrase = ByteArray(32).also { secureRandom.nextBytes(it) }
        val (ciphertext, iv) = encryptWithKeystore(rawPassphrase)
        prefs.edit {
            putString(KEY_WRAPPED_DB_SECRET, Base64.encodeToString(ciphertext, Base64.NO_WRAP))
            putString(KEY_WRAPPED_DB_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
        }
        return rawPassphrase
    }

    /**
     * Encrypts arbitrary sensitive bytes (e.g., Signal private identity key material before storage
     * or user-chosen passphrase backup) using the Android Keystore master key.
     */
    fun encryptWithKeystore(plaintext: ByteArray): Pair<ByteArray, ByteArray> {
        val masterKey = getOrCreateMasterKey()
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, masterKey)
        return cipher.doFinal(plaintext) to cipher.iv
    }

    fun decryptWithKeystore(ciphertext: ByteArray, iv: ByteArray): ByteArray {
        val masterKey = getOrCreateMasterKey()
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, masterKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    /**
     * Stores an optional encrypted signaling auth token inside Keystore-wrapped preferences.
     */
    fun saveEncryptedValue(key: String, value: String) {
        val (cipherBytes, iv) = encryptWithKeystore(value.toByteArray(Charsets.UTF_8))
        prefs.edit {
            putString("${key}_ct", Base64.encodeToString(cipherBytes, Base64.NO_WRAP))
            putString("${key}_iv", Base64.encodeToString(iv, Base64.NO_WRAP))
        }
    }

    fun getEncryptedValue(key: String): String? {
        val ct = prefs.getString("${key}_ct", null) ?: return null
        val iv = prefs.getString("${key}_iv", null) ?: return null
        return runCatching {
            String(
                decryptWithKeystore(
                    Base64.decode(ct, Base64.NO_WRAP),
                    Base64.decode(iv, Base64.NO_WRAP)
                ),
                Charsets.UTF_8
            )
        }.getOrNull()
    }

    fun clearAll() {
        prefs.edit { clear() }
        runCatching {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (keyStore.containsAlias(MASTER_KEY_ALIAS)) {
                keyStore.deleteEntry(MASTER_KEY_ALIAS)
            }
        }
    }

    /**
     * Encrypts an identity recovery backup using PBKDF2WithHmacSHA256 + AES-256-GCM.
     * Passphrase never leaves memory and is never persisted.
     */
    fun encryptBackupPayload(payloadJson: String, passphrase: CharArray): EncryptedBackup {
        val salt = ByteArray(16).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(12).also { secureRandom.nextBytes(it) }
        val derivedKey = deriveBackupKey(passphrase, salt, BACKUP_PBKDF2_ITERATIONS)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, derivedKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertext = cipher.doFinal(payloadJson.toByteArray(Charsets.UTF_8))
        return EncryptedBackup(
            version = 1,
            iterations = BACKUP_PBKDF2_ITERATIONS,
            saltB64 = Base64.encodeToString(salt, Base64.NO_WRAP),
            ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP),
            ciphertextB64 = Base64.encodeToString(ciphertext, Base64.NO_WRAP)
        )
    }

    fun decryptBackupPayload(backup: EncryptedBackup, passphrase: CharArray): String {
        val salt = Base64.decode(backup.saltB64, Base64.NO_WRAP)
        val iv = Base64.decode(backup.ivB64, Base64.NO_WRAP)
        val ciphertext = Base64.decode(backup.ciphertextB64, Base64.NO_WRAP)
        val derivedKey = deriveBackupKey(passphrase, salt, backup.iterations)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, derivedKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }

    private fun deriveBackupKey(passphrase: CharArray, salt: ByteArray, iterations: Int): SecretKey {
        val spec = PBEKeySpec(passphrase, salt, iterations, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val bytes = factory.generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(bytes, "AES")
    }

    private fun getOrCreateMasterKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(MASTER_KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val spec = KeyGenParameterSpec.Builder(
            MASTER_KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()

        val keyGenerator = javax.crypto.KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE
        )
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    data class EncryptedBackup(
        val version: Int,
        val iterations: Int,
        val saltB64: String,
        val ivB64: String,
        val ciphertextB64: String
    )

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val MASTER_KEY_ALIAS = "privatelink_master_aes256_gcm_v1"
        private const val PREFS_NAME = "privatelink_keystore_vault"
        private const val KEY_WRAPPED_DB_SECRET = "wrapped_db_secret"
        private const val KEY_WRAPPED_DB_IV = "wrapped_db_iv"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val BACKUP_PBKDF2_ITERATIONS = 120_000
    }
}
