package com.example.security

import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure Android/JVM JCA end-to-end encryption primitives (0 KB APK overhead).
 *
 * Implements:
 * - EC P-256 (secp256r1) Identity + Ephemeral key pairs
 * - ECDSA (SHA256withECDSA) handshake authentication
 * - Authenticated Static+Ephemeral ECDH key agreement + HKDF-SHA256 session derivation
 * - Per-message symmetric HKDF/HMAC-SHA256 ratchet (forward secrecy + replay protection)
 * - AES-256-GCM authenticated message encryption with AAD bound to sender, receiver, messageId, index
 * - Canonical 60-digit Safety Number fingerprint (identical on both devices)
 */
object E2eeCryptoCore {

    private const val EC_CURVE = "secp256r1"
    private const val SIGN_ALGO = "SHA256withECDSA"
    private const val HMAC_ALGO = "HmacSHA256"
    private const val AES_GCM = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val NONCE_BYTES = 12
    const val MAX_SKIP_MESSAGES = 64

    private val secureRandom = SecureRandom()
    private val b64Enc = Base64.getEncoder().withoutPadding()
    private val b64Dec = Base64.getDecoder()

    fun encodeB64(bytes: ByteArray): String = b64Enc.encodeToString(bytes)
    fun decodeB64(value: String): ByteArray = b64Dec.decode(value)

    fun generateEcKeyPair(): KeyPair {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec(EC_CURVE), secureRandom)
        return kpg.generateKeyPair()
    }

    fun decodePublicKey(b64: String): PublicKey {
        val bytes = decodeB64(b64)
        return KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(bytes))
    }

    fun decodePrivateKey(bytes: ByteArray): PrivateKey {
        return KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(bytes))
    }

    fun signHandshake(
        privateKey: PrivateKey,
        contactId: String,
        ephemeralPubB64: String,
        timestamp: Long
    ): String {
        val transcript = "PL-HS-V2|$contactId|$ephemeralPubB64|$timestamp".toByteArray(Charsets.UTF_8)
        val signer = Signature.getInstance(SIGN_ALGO)
        signer.initSign(privateKey, secureRandom)
        signer.update(transcript)
        return encodeB64(signer.sign())
    }

    fun verifyHandshake(
        publicIdentityKeyB64: String,
        contactId: String,
        ephemeralPubB64: String,
        timestamp: Long,
        signatureB64: String
    ): Boolean = runCatching {
        val pubKey = decodePublicKey(publicIdentityKeyB64)
        val transcript = "PL-HS-V2|$contactId|$ephemeralPubB64|$timestamp".toByteArray(Charsets.UTF_8)
        val verifier = Signature.getInstance(SIGN_ALGO)
        verifier.initVerify(pubKey)
        verifier.update(transcript)
        verifier.verify(decodeB64(signatureB64))
    }.getOrDefault(false)

    /**
     * Derives directional send/receive chain keys from static + ephemeral ECDH secrets.
     * Both sides compute identical chain keys swapped according to contact ID ordering.
     */
    fun deriveSessionChains(
        localContactId: String,
        localStaticPriv: PrivateKey,
        localEphemeralPriv: PrivateKey,
        peerContactId: String,
        peerStaticPubB64: String,
        peerEphemeralPubB64: String
    ): DerivedSession {
        val peerStaticPub = decodePublicKey(peerStaticPubB64)
        val peerEphPub = decodePublicKey(peerEphemeralPubB64)

        val dhStatic = computeEcdh(localStaticPriv, peerStaticPub)
        val dhEphemeral = computeEcdh(localEphemeralPriv, peerEphPub)

        val ikm = ByteArray(dhStatic.size + dhEphemeral.size)
        System.arraycopy(dhStatic, 0, ikm, 0, dhStatic.size)
        System.arraycopy(dhEphemeral, 0, ikm, dhStatic.size, dhEphemeral.size)

        val (firstId, secondId) = if (localContactId <= peerContactId) {
            localContactId to peerContactId
        } else {
            peerContactId to localContactId
        }
        val salt = sha256("PL-SALT-V2:$firstId:$secondId".toByteArray(Charsets.UTF_8))
        val prk = hkdfExtract(salt, ikm)

        val sendChain = hkdfExpand(prk, "chain:$localContactId->$peerContactId".toByteArray(Charsets.UTF_8), 32)
        val recvChain = hkdfExpand(prk, "chain:$peerContactId->$localContactId".toByteArray(Charsets.UTF_8), 32)
        val sessionId = encodeB64(hkdfExpand(prk, "sid:$firstId:$secondId".toByteArray(Charsets.UTF_8), 12))

        // Zero temporary key material
        dhStatic.fill(0)
        dhEphemeral.fill(0)
        ikm.fill(0)
        prk.fill(0)

        return DerivedSession(
            sessionId = sessionId,
            sendChainKey = sendChain,
            recvChainKey = recvChain
        )
    }

    /**
     * Advances a symmetric chain key once, returning (messageKey, nextChainKey).
     */
    fun ratchetStep(chainKey: ByteArray, index: Int): Pair<ByteArray, ByteArray> {
        val indexBytes = ByteBuffer.allocate(4).putInt(index).array()
        val msgKey = hmacSha256(chainKey, "msg".toByteArray(Charsets.UTF_8) + indexBytes)
        val nextChain = hmacSha256(chainKey, "next".toByteArray(Charsets.UTF_8) + indexBytes)
        return msgKey to nextChain
    }

    fun encryptMessage(
        plaintext: ByteArray,
        messageKey: ByteArray,
        senderId: String,
        receiverId: String,
        messageId: String,
        ratchetIndex: Int
    ): EncryptedFrame {
        val iv = ByteArray(NONCE_BYTES).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(messageKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(buildAad(senderId, receiverId, messageId, ratchetIndex))
        val ct = cipher.doFinal(plaintext)
        return EncryptedFrame(
            ivB64 = encodeB64(iv),
            ciphertextB64 = encodeB64(ct),
            ratchetIndex = ratchetIndex
        )
    }

    fun decryptMessage(
        ciphertextB64: String,
        ivB64: String,
        messageKey: ByteArray,
        senderId: String,
        receiverId: String,
        messageId: String,
        ratchetIndex: Int
    ): ByteArray {
        val iv = decodeB64(ivB64)
        val ct = decodeB64(ciphertextB64)
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(messageKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(buildAad(senderId, receiverId, messageId, ratchetIndex))
        return cipher.doFinal(ct)
    }

    /**
     * Generates a short uppercase hex fingerprint for a public key (used in QR / discovery badges).
     */
    fun computeFingerprintHex(publicKeyB64: String): String {
        val digest = sha256(decodeB64(publicKeyB64))
        return digest.take(16).joinToString("") { "%02X".format(it) }
    }

    /**
     * Canonical 60-digit Safety Number identical on both devices regardless of direction.
     */
    fun computeSafetyNumber(
        localId: String,
        localPubB64: String,
        peerId: String,
        peerPubB64: String
    ): String {
        val entries = listOf(localId to localPubB64, peerId to peerPubB64).sortedBy { it.first }
        var hash = "${entries[0].first}|${entries[0].second}|${entries[1].first}|${entries[1].second}"
            .toByteArray(Charsets.UTF_8)
        repeat(64) {
            hash = sha256(hash)
        }
        val digits = StringBuilder(60)
        for (i in 0 until 12) {
            val offset = (i * 2) % (hash.size - 4)
            val num = (
                ((hash[offset].toInt() and 0xFF) shl 24) or
                    ((hash[offset + 1].toInt() and 0xFF) shl 16) or
                    ((hash[offset + 2].toInt() and 0xFF) shl 8) or
                    (hash[offset + 3].toInt() and 0xFF)
                ).toLong() and 0xFFFFFFFFL
            digits.append("%05d".format(num % 100_000L))
        }
        return digits.toString().chunked(5).joinToString(" ")
    }

    private fun buildAad(
        senderId: String,
        receiverId: String,
        messageId: String,
        ratchetIndex: Int
    ): ByteArray = "PL-MSG-V2|$senderId|$receiverId|$messageId|$ratchetIndex".toByteArray(Charsets.UTF_8)

    private fun computeEcdh(privateKey: PrivateKey, publicKey: PublicKey): ByteArray {
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(privateKey)
        agreement.doPhase(publicKey, true)
        return agreement.generateSecret()
    }

    private fun hkdfExtract(salt: ByteArray, ikm: ByteArray): ByteArray = hmacSha256(salt, ikm)

    private fun hkdfExpand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
        val macLen = 32
        val blocks = (length + macLen - 1) / macLen
        val out = ByteArray(blocks * macLen)
        var t = ByteArray(0)
        for (i in 1..blocks) {
            t = hmacSha256(prk, t + info + byteArrayOf(i.toByte()))
            System.arraycopy(t, 0, out, (i - 1) * macLen, macLen)
        }
        return out.copyOf(length)
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance(HMAC_ALGO)
        mac.init(SecretKeySpec(key, HMAC_ALGO))
        return mac.doFinal(data)
    }

    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    data class DerivedSession(
        val sessionId: String,
        val sendChainKey: ByteArray,
        val recvChainKey: ByteArray
    )

    data class EncryptedFrame(
        val ivB64: String,
        val ciphertextB64: String,
        val ratchetIndex: Int
    )
}
