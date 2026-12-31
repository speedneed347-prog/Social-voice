package com.example.security

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Cryptographic utilities for direct P2P chunked file transfer.
 * Uses a fresh 256-bit random file key (exchanged inside the Signal Protocol encrypted FILE_META message)
 * and AES-256-GCM authenticated encryption with unique 12-byte nonces per chunk.
 */
object FileCryptoUtils {

    private val secureRandom = SecureRandom()
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val TAG_BITS = 128
    private const val NONCE_BYTES = 12

    fun generateFileKey(): ByteArray = ByteArray(32).also { secureRandom.nextBytes(it) }

    fun encryptChunk(
        plaintext: ByteArray,
        fileKey: ByteArray,
        chunkIndex: Int
    ): EncryptedChunkPayload {
        val key: SecretKey = SecretKeySpec(fileKey, "AES")
        val iv = ByteArray(NONCE_BYTES).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        // Bind chunk index as AAD to prevent reordering or splicing attacks
        val aad = "privatelink-chunk:$chunkIndex".toByteArray(Charsets.UTF_8)
        cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintext)
        return EncryptedChunkPayload(iv = iv, ciphertext = ciphertext, sha256Hex = sha256Hex(plaintext))
    }

    fun decryptChunk(
        ciphertext: ByteArray,
        iv: ByteArray,
        fileKey: ByteArray,
        chunkIndex: Int
    ): ByteArray {
        val key: SecretKey = SecretKeySpec(fileKey, "AES")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val aad = "privatelink-chunk:$chunkIndex".toByteArray(Charsets.UTF_8)
        cipher.updateAAD(aad)
        return cipher.doFinal(ciphertext)
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.toHexString()
    }

    fun newSha256Digest(): MessageDigest = MessageDigest.getInstance("SHA-256")

    fun ByteArray.toHexString(): String = joinToString("") { "%02x".format(it) }

    data class EncryptedChunkPayload(
        val iv: ByteArray,
        val ciphertext: ByteArray,
        val sha256Hex: String
    )
}
