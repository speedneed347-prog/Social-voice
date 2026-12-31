package com.example.security

import android.util.Base64
import com.example.data.local.PrivateLinkDao
import com.example.data.local.SignalPreKeyEntity
import com.example.data.local.UserIdentityEntity
import com.example.data.local.VerificationRecordEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.signal.libsignal.protocol.IdentityKey
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.SessionBuilder
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.ecc.ECKeyPair
import org.signal.libsignal.protocol.ecc.ECPublicKey
import org.signal.libsignal.protocol.fingerprint.NumericFingerprintGenerator
import org.signal.libsignal.protocol.kem.KEMKeyPair
import org.signal.libsignal.protocol.kem.KEMKeyType
import org.signal.libsignal.protocol.message.CiphertextMessage
import org.signal.libsignal.protocol.message.PreKeySignalMessage
import org.signal.libsignal.protocol.message.SignalMessage
import org.signal.libsignal.protocol.state.KyberPreKeyRecord
import org.signal.libsignal.protocol.state.PreKeyBundle
import org.signal.libsignal.protocol.state.PreKeyRecord
import org.signal.libsignal.protocol.state.SignedPreKeyRecord
import org.signal.libsignal.protocol.util.KeyHelper
import java.security.SecureRandom

/**
 * Genuine Signal Protocol engine using org.signal:libsignal-android (X3DH / PQXDH + Double Ratchet).
 * All private key material stays on-device inside SQLCipher + Android Keystore protection.
 */
class SignalProtocolManager(
    private val dao: PrivateLinkDao,
    private val keystoreVault: KeystoreVault
) {
    private val secureRandom = SecureRandom()
    @Volatile
    private var cachedIdentityPair: IdentityKeyPair? = null
    @Volatile
    private var cachedRegistrationId: Int = 0
    @Volatile
    private var cachedContactId: String? = null

    private val store: RoomSignalProtocolStore by lazy {
        RoomSignalProtocolStore(
            dao = dao,
            identityKeyPairProvider = {
                checkNotNull(cachedIdentityPair) { "Identity not initialized" }
            },
            registrationIdProvider = { cachedRegistrationId },
            onIdentityKeyChanged = { contactId, oldKey, newKey ->
                // Triggered synchronously inside libsignal saveIdentity; persist alert flag
                kotlinx.coroutines.runBlocking {
                    val existing = dao.getVerification(contactId)
                    val newB64 = Base64.encodeToString(newKey, Base64.NO_WRAP)
                    val oldB64 = Base64.encodeToString(oldKey, Base64.NO_WRAP)
                    dao.upsertVerification(
                        VerificationRecordEntity(
                            contactId = contactId,
                            safetyNumber = existing?.safetyNumber ?: "",
                            remoteIdentityKeyB64 = newB64,
                            isVerified = false,
                            verifiedAt = null,
                            keyChangedWarning = true,
                            previousIdentityKeyB64 = oldB64
                        )
                    )
                }
            }
        )
    }

    /**
     * Generates a brand-new 10-digit Contact ID, IdentityKeyPair, Registration ID,
     * Signed Pre-Key, 100 One-Time Pre-Keys, and Kyber Last-Resort Pre-Key.
     */
    suspend fun createNewIdentity(displayName: String): UserIdentityEntity =
        withContext(Dispatchers.IO) {
            val contactId = ContactIdGenerator.generate(secureRandom)
            val identityKeyPair = IdentityKeyPair.generate()
            val registrationId = KeyHelper.generateRegistrationId(false)

            val (wrappedCt, wrappedIv) = keystoreVault.encryptWithKeystore(identityKeyPair.serialize())
            val publicKeyBytes = identityKeyPair.publicKey.serialize()
            val fingerprintHex = FileCryptoUtils.sha256Hex(publicKeyBytes).take(32).uppercase()
            val now = System.currentTimeMillis()

            val identityEntity = UserIdentityEntity(
                contactId = contactId,
                displayName = displayName.trim().ifBlank { "PrivateLink User" }.take(40),
                registrationId = registrationId,
                publicIdentityKeyB64 = Base64.encodeToString(publicKeyBytes, Base64.NO_WRAP),
                wrappedIdentityKeyPairCtB64 = Base64.encodeToString(wrappedCt, Base64.NO_WRAP),
                wrappedIdentityKeyPairIvB64 = Base64.encodeToString(wrappedIv, Base64.NO_WRAP),
                keyFingerprintHex = fingerprintHex,
                createdAt = now,
                lastKeyRotationAt = now,
                isRegisteredOnServer = false
            )

            dao.upsertUserIdentity(identityEntity)
            cachedIdentityPair = identityKeyPair
            cachedRegistrationId = registrationId
            cachedContactId = contactId

            generateInitialPreKeys(identityKeyPair, now)
            identityEntity
        }

    suspend fun ensureLoaded(): UserIdentityEntity? = withContext(Dispatchers.IO) {
        val entity = dao.getUserIdentity() ?: return@withContext null
        if (cachedIdentityPair == null || cachedContactId != entity.contactId) {
            val rawPair = keystoreVault.decryptWithKeystore(
                Base64.decode(entity.wrappedIdentityKeyPairCtB64, Base64.NO_WRAP),
                Base64.decode(entity.wrappedIdentityKeyPairIvB64, Base64.NO_WRAP)
            )
            cachedIdentityPair = IdentityKeyPair(rawPair)
            cachedRegistrationId = entity.registrationId
            cachedContactId = entity.contactId
        }
        entity
    }

    suspend fun rotateSignedAndOneTimePreKeys(): Int = withContext(Dispatchers.IO) {
        ensureLoaded() ?: error("Identity not initialized")
        val identityPair = checkNotNull(cachedIdentityPair)
        val now = System.currentTimeMillis()
        val signedPreKeyId = (secureRandom.nextInt(16_000) + 1)
        val signedKeyPair = ECKeyPair.generate()
        val signedSig = identityPair.privateKey.calculateSignature(
            signedKeyPair.publicKey.serialize()
        )
        val signedRecord = SignedPreKeyRecord(signedPreKeyId, now, signedKeyPair, signedSig)
        store.storeSignedPreKey(signedPreKeyId, signedRecord)

        val currentCount = dao.countPreKeys()
        if (currentCount < 40) {
            val startId = secureRandom.nextInt(1_000_000) + 10_000
            val newKeys = (0 until 50).map { offset ->
                val id = startId + offset
                val record = PreKeyRecord(id, ECKeyPair.generate())
                SignalPreKeyEntity(
                    preKeyId = id,
                    serializedRecord = record.serialize(),
                    uploadedToServer = false
                )
            }
            dao.insertPreKeys(newKeys)
        }
        signedPreKeyId
    }

    private suspend fun generateInitialPreKeys(identityPair: IdentityKeyPair, now: Long) {
        val signedPreKeyId = secureRandom.nextInt(16_000) + 1
        val signedKeyPair = ECKeyPair.generate()
        val signedSig = identityPair.privateKey.calculateSignature(
            signedKeyPair.publicKey.serialize()
        )
        store.storeSignedPreKey(
            signedPreKeyId,
            SignedPreKeyRecord(signedPreKeyId, now, signedKeyPair, signedSig)
        )

        val startId = 1
        val batch = (0 until 100).map { offset ->
            val id = startId + offset
            val record = PreKeyRecord(id, ECKeyPair.generate())
            SignalPreKeyEntity(
                preKeyId = id,
                serializedRecord = record.serialize(),
                uploadedToServer = false
            )
        }
        dao.insertPreKeys(batch)

        // Post-quantum Kyber-1024 last-resort pre-key for PQXDH sessions
        val kyberId = 1
        val kyberPair = KEMKeyPair.generate(KEMKeyType.KYBER_1024)
        val kyberSig = identityPair.privateKey.calculateSignature(
            kyberPair.publicKey.serialize()
        )
        store.storeKyberPreKey(
            kyberId,
            KyberPreKeyRecord(kyberId, now, kyberPair, kyberSig)
        )
    }

    /**
     * Exports ONLY public identity & pre-key metadata safe to register on the signaling directory.
     * Private keys are strictly never included.
     */
    suspend fun buildPublicPreKeyBundlePayload(): PublicKeyBundleDto = withContext(Dispatchers.IO) {
        val entity = ensureLoaded() ?: error("Identity not initialized")
        val signedPreKey = dao.getAllSignedPreKeys().firstOrNull()
            ?.let { SignedPreKeyRecord(it.serializedRecord) }
            ?: error("Missing signed pre-key")
        val kyberPreKey = dao.getAllKyberPreKeys().firstOrNull()
            ?.let { KyberPreKeyRecord(it.serializedRecord) }
            ?: error("Missing Kyber pre-key")

        PublicKeyBundleDto(
            contactId = entity.contactId,
            registrationId = entity.registrationId,
            deviceId = DEFAULT_DEVICE_ID,
            identityKeyB64 = entity.publicIdentityKeyB64,
            signedPreKeyId = signedPreKey.id,
            signedPreKeyPublicB64 = Base64.encodeToString(
                signedPreKey.keyPair.publicKey.serialize(),
                Base64.NO_WRAP
            ),
            signedPreKeySignatureB64 = Base64.encodeToString(
                signedPreKey.signature,
                Base64.NO_WRAP
            ),
            kyberPreKeyId = kyberPreKey.id,
            kyberPreKeyPublicB64 = Base64.encodeToString(
                kyberPreKey.keyPair.publicKey.serialize(),
                Base64.NO_WRAP
            ),
            kyberPreKeySignatureB64 = Base64.encodeToString(
                kyberPreKey.signature,
                Base64.NO_WRAP
            ),
            oneTimePreKeyId = null,
            oneTimePreKeyPublicB64 = null
        )
    }

    suspend fun establishSession(remoteBundle: PublicKeyBundleDto): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                ensureLoaded() ?: error("Identity not initialized")
                val address = SignalProtocolAddress(remoteBundle.contactId, remoteBundle.deviceId)
                val identityKey = IdentityKey(Base64.decode(remoteBundle.identityKeyB64, Base64.NO_WRAP))
                val signedPublic = ECPublicKey(
                    Base64.decode(remoteBundle.signedPreKeyPublicB64, Base64.NO_WRAP)
                )
                val signedSig = Base64.decode(remoteBundle.signedPreKeySignatureB64, Base64.NO_WRAP)
                val oneTimePublic = remoteBundle.oneTimePreKeyPublicB64?.let {
                    ECPublicKey(Base64.decode(it, Base64.NO_WRAP))
                }
                val kyberPublic = org.signal.libsignal.protocol.kem.KEMPublicKey(
                    Base64.decode(remoteBundle.kyberPreKeyPublicB64, Base64.NO_WRAP)
                )
                val kyberSig = Base64.decode(remoteBundle.kyberPreKeySignatureB64, Base64.NO_WRAP)

                val bundle = PreKeyBundle(
                    remoteBundle.registrationId,
                    remoteBundle.deviceId,
                    remoteBundle.oneTimePreKeyId ?: -1,
                    oneTimePublic,
                    remoteBundle.signedPreKeyId,
                    signedPublic,
                    signedSig,
                    identityKey,
                    remoteBundle.kyberPreKeyId,
                    kyberPublic,
                    kyberSig
                )

                val builder = SessionBuilder(store, address)
                builder.process(bundle)
                computeAndSaveSafetyNumber(remoteBundle.contactId, identityKey)
            }
        }

    suspend fun hasSession(contactId: String): Boolean = withContext(Dispatchers.IO) {
        ensureLoaded() ?: return@withContext false
        store.containsSession(SignalProtocolAddress(contactId, DEFAULT_DEVICE_ID))
    }

    suspend fun encrypt(contactId: String, plaintext: ByteArray): EncryptedEnvelope =
        withContext(Dispatchers.IO) {
            ensureLoaded() ?: error("Identity not initialized")
            val cipher = SessionCipher(store, SignalProtocolAddress(contactId, DEFAULT_DEVICE_ID))
            val msg: CiphertextMessage = cipher.encrypt(plaintext)
            EncryptedEnvelope(
                type = msg.type,
                ciphertextB64 = Base64.encodeToString(msg.serialize(), Base64.NO_WRAP)
            )
        }

    suspend fun decrypt(contactId: String, envelope: EncryptedEnvelope): ByteArray =
        withContext(Dispatchers.IO) {
            ensureLoaded() ?: error("Identity not initialized")
            val cipher = SessionCipher(store, SignalProtocolAddress(contactId, DEFAULT_DEVICE_ID))
            val raw = Base64.decode(envelope.ciphertextB64, Base64.NO_WRAP)
            when (envelope.type) {
                CiphertextMessage.PREKEY_TYPE -> cipher.decrypt(PreKeySignalMessage(raw))
                CiphertextMessage.WHISPER_TYPE -> cipher.decrypt(SignalMessage(raw))
                else -> error("Unsupported Signal ciphertext type: ${envelope.type}")
            }
        }

    /**
     * Generates a 60-digit Safety Number matching Signal's numeric fingerprint specification.
     */
    suspend fun computeAndSaveSafetyNumber(
        remoteContactId: String,
        remoteIdentityKey: IdentityKey
    ): String = withContext(Dispatchers.IO) {
        val local = ensureLoaded() ?: error("Identity not initialized")
        val localIdentityKey = checkNotNull(cachedIdentityPair).publicKey
        val generator = NumericFingerprintGenerator(5200)
        val fingerprint = generator.createFor(
            2,
            local.contactId.toByteArray(Charsets.UTF_8),
            localIdentityKey,
            remoteContactId.toByteArray(Charsets.UTF_8),
            remoteIdentityKey
        )
        val displayNumber = fingerprint.displayableFingerprint.displayText
        val existing = dao.getVerification(remoteContactId)
        val remoteB64 = Base64.encodeToString(remoteIdentityKey.serialize(), Base64.NO_WRAP)
        val keyChanged = existing != null && existing.remoteIdentityKeyB64 != remoteB64
        dao.upsertVerification(
            VerificationRecordEntity(
                contactId = remoteContactId,
                safetyNumber = displayNumber,
                remoteIdentityKeyB64 = remoteB64,
                isVerified = if (keyChanged) false else (existing?.isVerified ?: false),
                verifiedAt = if (keyChanged) null else existing?.verifiedAt,
                keyChangedWarning = keyChanged || (existing?.keyChangedWarning ?: false),
                previousIdentityKeyB64 = if (keyChanged) existing?.remoteIdentityKeyB64 else existing?.previousIdentityKeyB64
            )
        )
        displayNumber
    }

    fun formatSafetyNumberGroups(raw60Digits: String): String {
        val digits = raw60Digits.filter { it.isDigit() }
        return digits.chunked(5).chunked(3).joinToString("\n") { row -> row.joinToString("  ") }
    }

    fun clearInMemoryKeys() {
        cachedIdentityPair = null
        cachedRegistrationId = 0
        cachedContactId = null
    }

    data class PublicKeyBundleDto(
        val contactId: String,
        val registrationId: Int,
        val deviceId: Int,
        val identityKeyB64: String,
        val signedPreKeyId: Int,
        val signedPreKeyPublicB64: String,
        val signedPreKeySignatureB64: String,
        val kyberPreKeyId: Int,
        val kyberPreKeyPublicB64: String,
        val kyberPreKeySignatureB64: String,
        val oneTimePreKeyId: Int?,
        val oneTimePreKeyPublicB64: String?
    )

    data class EncryptedEnvelope(
        val type: Int,
        val ciphertextB64: String
    )

    companion object {
        const val DEFAULT_DEVICE_ID = 1
    }
}
