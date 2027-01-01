package com.example.security

import android.util.Base64
import com.example.data.local.E2eeSessionEntity
import com.example.data.local.PrivateLinkDao
import com.example.data.local.UserIdentityEntity
import com.example.data.local.VerificationRecordEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.KeyPair
import java.security.PrivateKey
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages the device's EC P-256 identity key, ephemeral handshake keys, persisted symmetric
 * hash-ratchet sessions (wrapped by Android Keystore AES-256-GCM), and TOFU Safety Numbers.
 */
class E2eeCryptoManager(
    private val dao: PrivateLinkDao,
    private val keystoreVault: KeystoreVault
) {
    private val secureRandom = SecureRandom()
    private val ephemeralKeys = ConcurrentHashMap<String, KeyPair>()
    private val skippedMessageKeys = ConcurrentHashMap<String, ByteArray>()

    data class LocalIdentity(
        val contactId: String,
        val displayName: String,
        val publicIdentityKeyB64: String,
        val fingerprintHex: String
    )

    data class HandshakeMaterial(
        val contactId: String,
        val displayName: String,
        val publicIdentityKeyB64: String,
        val ephemeralPublicKeyB64: String,
        val timestamp: Long,
        val signatureB64: String
    )

    data class EncryptedPayload(
        val ciphertextB64: String,
        val ivB64: String,
        val ratchetIndex: Int
    )

    suspend fun getOrCreateLocalIdentity(displayName: String = "PrivateLink User"): LocalIdentity =
        withContext(Dispatchers.IO) {
            val existing = dao.getUserIdentity()
            if (existing != null) {
                return@withContext LocalIdentity(
                    contactId = existing.contactId,
                    displayName = existing.displayName,
                    publicIdentityKeyB64 = existing.publicIdentityKeyB64,
                    fingerprintHex = existing.keyFingerprintHex
                )
            }
            val contactId = ContactIdGenerator.generate()
            val regId = secureRandom.nextInt(16380) + 1
            val keyPair = E2eeCryptoCore.generateEcKeyPair()
            val pubB64 = E2eeCryptoCore.encodeB64(keyPair.public.encoded)
            val privBytes = keyPair.private.encoded
            val (wrappedCt, wrappedIv) = keystoreVault.encryptWithKeystore(privBytes)
            val fpHex = E2eeCryptoCore.computeFingerprintHex(pubB64)
            val now = System.currentTimeMillis()
            privBytes.fill(0)

            dao.upsertUserIdentity(
                UserIdentityEntity(
                    contactId = contactId,
                    displayName = displayName.trim().ifBlank { "PrivateLink User" },
                    registrationId = regId,
                    publicIdentityKeyB64 = pubB64,
                    wrappedIdentityKeyPairCtB64 = Base64.encodeToString(wrappedCt, Base64.NO_WRAP),
                    wrappedIdentityKeyPairIvB64 = Base64.encodeToString(wrappedIv, Base64.NO_WRAP),
                    keyFingerprintHex = fpHex,
                    createdAt = now,
                    lastKeyRotationAt = now
                )
            )
            LocalIdentity(contactId, displayName.trim().ifBlank { "PrivateLink User" }, pubB64, fpHex)
        }

    suspend fun updateDisplayName(newName: String) = withContext(Dispatchers.IO) {
        val current = dao.getUserIdentity() ?: return@withContext
        dao.updateDisplayName(current.contactId, newName.trim().ifBlank { "PrivateLink User" })
    }

    suspend fun rotateIdentityKey(): Result<LocalIdentity> = withContext(Dispatchers.IO) {
        runCatching {
            val current = dao.getUserIdentity() ?: error("No local identity")
            val keyPair = E2eeCryptoCore.generateEcKeyPair()
            val pubB64 = E2eeCryptoCore.encodeB64(keyPair.public.encoded)
            val privBytes = keyPair.private.encoded
            val (wrappedCt, wrappedIv) = keystoreVault.encryptWithKeystore(privBytes)
            val fpHex = E2eeCryptoCore.computeFingerprintHex(pubB64)
            privBytes.fill(0)
            dao.upsertUserIdentity(
                current.copy(
                    publicIdentityKeyB64 = pubB64,
                    wrappedIdentityKeyPairCtB64 = Base64.encodeToString(wrappedCt, Base64.NO_WRAP),
                    wrappedIdentityKeyPairIvB64 = Base64.encodeToString(wrappedIv, Base64.NO_WRAP),
                    keyFingerprintHex = fpHex,
                    lastKeyRotationAt = System.currentTimeMillis()
                )
            )
            ephemeralKeys.clear()
            LocalIdentity(current.contactId, current.displayName, pubB64, fpHex)
        }
    }

    /**
     * Prepares a signed ephemeral handshake frame for a specific peer.
     */
    suspend fun prepareHandshake(peerKey: String): HandshakeMaterial = withContext(Dispatchers.IO) {
        val identity = dao.getUserIdentity() ?: error("Local identity missing")
        val privKey = unwrapPrivateKey(identity)
        val ephKeyPair = ephemeralKeys.getOrPut(peerKey) { E2eeCryptoCore.generateEcKeyPair() }
        val ephPubB64 = E2eeCryptoCore.encodeB64(ephKeyPair.public.encoded)
        val now = System.currentTimeMillis()
        val sig = E2eeCryptoCore.signHandshake(privKey, identity.contactId, ephPubB64, now)
        HandshakeMaterial(
            contactId = identity.contactId,
            displayName = identity.displayName,
            publicIdentityKeyB64 = identity.publicIdentityKeyB64,
            ephemeralPublicKeyB64 = ephPubB64,
            timestamp = now,
            signatureB64 = sig
        )
    }

    /**
     * Completes an authenticated static+ephemeral ECDH session with a peer and stores the
     * directional send/receive ratchet keys wrapped by Android Keystore.
     * Returns (safetyNumber, keyChangedWarning).
     */
    suspend fun completeHandshake(
        peerKey: String,
        peerContactId: String,
        peerPublicIdentityKeyB64: String,
        peerEphemeralPubB64: String,
        handshakeTimestamp: Long,
        signatureB64: String
    ): Result<Pair<String, Boolean>> = withContext(Dispatchers.IO) {
        runCatching {
            val verified = E2eeCryptoCore.verifyHandshake(
                publicIdentityKeyB64 = peerPublicIdentityKeyB64,
                contactId = peerContactId,
                ephemeralPubB64 = peerEphemeralPubB64,
                timestamp = handshakeTimestamp,
                signatureB64 = signatureB64
            )
            require(verified) { "Invalid peer handshake signature (MITM protection triggered)" }

            val local = dao.getUserIdentity() ?: error("Local identity missing")
            val localPriv = unwrapPrivateKey(local)
            val localEph = ephemeralKeys.getOrPut(peerKey) { E2eeCryptoCore.generateEcKeyPair() }

            val derived = E2eeCryptoCore.deriveSessionChains(
                localContactId = local.contactId,
                localStaticPriv = localPriv,
                localEphemeralPriv = localEph.private,
                peerContactId = peerContactId,
                peerStaticPubB64 = peerPublicIdentityKeyB64,
                peerEphemeralPubB64 = peerEphemeralPubB64
            )

            val (sendCt, sendIv) = keystoreVault.encryptWithKeystore(derived.sendChainKey)
            val (recvCt, recvIv) = keystoreVault.encryptWithKeystore(derived.recvChainKey)
            derived.sendChainKey.fill(0)
            derived.recvChainKey.fill(0)

            dao.upsertE2eeSession(
                E2eeSessionEntity(
                    contactId = peerContactId,
                    sessionId = derived.sessionId,
                    peerPublicKeyB64 = peerPublicIdentityKeyB64,
                    wrappedSendChainCtB64 = Base64.encodeToString(sendCt, Base64.NO_WRAP),
                    wrappedSendChainIvB64 = Base64.encodeToString(sendIv, Base64.NO_WRAP),
                    wrappedRecvChainCtB64 = Base64.encodeToString(recvCt, Base64.NO_WRAP),
                    wrappedRecvChainIvB64 = Base64.encodeToString(recvIv, Base64.NO_WRAP),
                    sendCounter = 0,
                    recvCounter = 0,
                    updatedAt = System.currentTimeMillis()
                )
            )

            val safetyNumber = E2eeCryptoCore.computeSafetyNumber(
                local.contactId,
                local.publicIdentityKeyB64,
                peerContactId,
                peerPublicIdentityKeyB64
            )
            val prevVerification = dao.getVerification(peerContactId)
            val keyChanged = prevVerification != null &&
                prevVerification.remoteIdentityKeyB64 != peerPublicIdentityKeyB64

            dao.upsertVerification(
                VerificationRecordEntity(
                    contactId = peerContactId,
                    safetyNumber = safetyNumber,
                    remoteIdentityKeyB64 = peerPublicIdentityKeyB64,
                    isVerified = if (keyChanged) false else (prevVerification?.isVerified ?: false),
                    verifiedAt = if (keyChanged) null else prevVerification?.verifiedAt,
                    keyChangedWarning = keyChanged,
                    previousIdentityKeyB64 = if (keyChanged) prevVerification?.remoteIdentityKeyB64 else prevVerification?.previousIdentityKeyB64
                )
            )

            safetyNumber to keyChanged
        }
    }

    suspend fun hasSession(contactId: String): Boolean = withContext(Dispatchers.IO) {
        dao.getE2eeSession(contactId) != null
    }

    suspend fun encryptForPeer(
        peerContactId: String,
        messageId: String,
        plaintext: String
    ): Result<EncryptedPayload> = withContext(Dispatchers.IO) {
        runCatching {
            val local = dao.getUserIdentity() ?: error("Local identity missing")
            val session = dao.getE2eeSession(peerContactId)
                ?: error("No active E2EE session with $peerContactId")
            val sendChain = keystoreVault.decryptWithKeystore(
                Base64.decode(session.wrappedSendChainCtB64, Base64.NO_WRAP),
                Base64.decode(session.wrappedSendChainIvB64, Base64.NO_WRAP)
            )
            val index = session.sendCounter
            val (msgKey, nextChain) = E2eeCryptoCore.ratchetStep(sendChain, index)
            val frame = E2eeCryptoCore.encryptMessage(
                plaintext = plaintext.toByteArray(Charsets.UTF_8),
                messageKey = msgKey,
                senderId = local.contactId,
                receiverId = peerContactId,
                messageId = messageId,
                ratchetIndex = index
            )
            msgKey.fill(0)
            sendChain.fill(0)

            val (nextCt, nextIv) = keystoreVault.encryptWithKeystore(nextChain)
            nextChain.fill(0)
            dao.upsertE2eeSession(
                session.copy(
                    wrappedSendChainCtB64 = Base64.encodeToString(nextCt, Base64.NO_WRAP),
                    wrappedSendChainIvB64 = Base64.encodeToString(nextIv, Base64.NO_WRAP),
                    sendCounter = index + 1,
                    updatedAt = System.currentTimeMillis()
                )
            )
            EncryptedPayload(frame.ciphertextB64, frame.ivB64, frame.ratchetIndex)
        }
    }

    suspend fun decryptFromPeer(
        peerContactId: String,
        messageId: String,
        ciphertextB64: String,
        ivB64: String,
        ratchetIndex: Int
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val local = dao.getUserIdentity() ?: error("Local identity missing")
            val session = dao.getE2eeSession(peerContactId)
                ?: error("No active E2EE session with $peerContactId")

            val skippedKeyId = "${session.sessionId}:$peerContactId:$ratchetIndex"
            val cachedKey = skippedMessageKeys.remove(skippedKeyId)
            val msgKey: ByteArray

            if (cachedKey != null) {
                msgKey = cachedKey
            } else {
                require(ratchetIndex >= session.recvCounter) {
                    "Replay or stale ratchet index ($ratchetIndex < ${session.recvCounter})"
                }
                require(ratchetIndex - session.recvCounter <= E2eeCryptoCore.MAX_SKIP_MESSAGES) {
                    "Ratchet jump exceeded safe window"
                }
                var chain = keystoreVault.decryptWithKeystore(
                    Base64.decode(session.wrappedRecvChainCtB64, Base64.NO_WRAP),
                    Base64.decode(session.wrappedRecvChainIvB64, Base64.NO_WRAP)
                )
                var cursor = session.recvCounter
                while (cursor < ratchetIndex) {
                    val (skipKey, nextChain) = E2eeCryptoCore.ratchetStep(chain, cursor)
                    skippedMessageKeys["${session.sessionId}:$peerContactId:$cursor"] = skipKey
                    chain.fill(0)
                    chain = nextChain
                    cursor++
                }
                val (targetKey, nextChain) = E2eeCryptoCore.ratchetStep(chain, ratchetIndex)
                msgKey = targetKey
                chain.fill(0)

                val (nextCt, nextIv) = keystoreVault.encryptWithKeystore(nextChain)
                nextChain.fill(0)
                dao.upsertE2eeSession(
                    session.copy(
                        wrappedRecvChainCtB64 = Base64.encodeToString(nextCt, Base64.NO_WRAP),
                        wrappedRecvChainIvB64 = Base64.encodeToString(nextIv, Base64.NO_WRAP),
                        recvCounter = ratchetIndex + 1,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }

            val plaintext = E2eeCryptoCore.decryptMessage(
                ciphertextB64 = ciphertextB64,
                ivB64 = ivB64,
                messageKey = msgKey,
                senderId = peerContactId,
                receiverId = local.contactId,
                messageId = messageId,
                ratchetIndex = ratchetIndex
            )
            msgKey.fill(0)
            String(plaintext, Charsets.UTF_8)
        }
    }

    suspend fun computeSafetyNumber(peerContactId: String, peerPubB64: String): String =
        withContext(Dispatchers.IO) {
            val local = dao.getUserIdentity() ?: error("Local identity missing")
            E2eeCryptoCore.computeSafetyNumber(
                local.contactId,
                local.publicIdentityKeyB64,
                peerContactId,
                peerPubB64
            )
        }

    suspend fun markContactVerified(peerContactId: String, peerPubB64: String) =
        withContext(Dispatchers.IO) {
            val safetyNumber = computeSafetyNumber(peerContactId, peerPubB64)
            dao.upsertVerification(
                VerificationRecordEntity(
                    contactId = peerContactId,
                    safetyNumber = safetyNumber,
                    remoteIdentityKeyB64 = peerPubB64,
                    isVerified = true,
                    verifiedAt = System.currentTimeMillis(),
                    keyChangedWarning = false
                )
            )
        }

    suspend fun clearEphemeralFor(peerKey: String) {
        ephemeralKeys.remove(peerKey)
    }

    private fun unwrapPrivateKey(identity: UserIdentityEntity): PrivateKey {
        val raw = keystoreVault.decryptWithKeystore(
            Base64.decode(identity.wrappedIdentityKeyPairCtB64, Base64.NO_WRAP),
            Base64.decode(identity.wrappedIdentityKeyPairIvB64, Base64.NO_WRAP)
        )
        return try {
            E2eeCryptoCore.decodePrivateKey(raw)
        } finally {
            raw.fill(0)
        }
    }
}
