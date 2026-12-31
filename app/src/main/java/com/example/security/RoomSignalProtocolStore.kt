package com.example.security

import com.example.data.local.CryptographicSessionEntity
import com.example.data.local.PrivateLinkDao
import com.example.data.local.SignalIdentityKeyEntity
import com.example.data.local.SignalKyberPreKeyEntity
import com.example.data.local.SignalPreKeyEntity
import com.example.data.local.SignalSenderKeyEntity
import com.example.data.local.SignalSignedPreKeyEntity
import kotlinx.coroutines.runBlocking
import org.signal.libsignal.protocol.IdentityKey
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.InvalidKeyIdException
import org.signal.libsignal.protocol.NoSessionException
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.groups.state.SenderKeyRecord
import org.signal.libsignal.protocol.state.IdentityKeyStore
import org.signal.libsignal.protocol.state.KyberPreKeyRecord
import org.signal.libsignal.protocol.state.PreKeyRecord
import org.signal.libsignal.protocol.state.SessionRecord
import org.signal.libsignal.protocol.state.SignalProtocolStore
import org.signal.libsignal.protocol.state.SignedPreKeyRecord
import java.util.UUID

/**
 * Persistent SignalProtocolStore backed by PrivateLink's SQLCipher-encrypted Room database.
 * Private keys never leave the device. Uses TOFU (Trust On First Use) with key-change tracking.
 */
class RoomSignalProtocolStore(
    private val dao: PrivateLinkDao,
    private val identityKeyPairProvider: () -> IdentityKeyPair,
    private val registrationIdProvider: () -> Int,
    private val onIdentityKeyChanged: (contactId: String, oldKey: ByteArray, newKey: ByteArray) -> Unit = { _, _, _ -> }
) : SignalProtocolStore {

    private fun addressKey(address: SignalProtocolAddress): String = "${address.name}:${address.deviceId}"

    override fun getIdentityKeyPair(): IdentityKeyPair = identityKeyPairProvider()

    override fun getLocalRegistrationId(): Int = registrationIdProvider()

    override fun saveIdentity(
        address: SignalProtocolAddress,
        identityKey: IdentityKey
    ): IdentityKeyStore.IdentityChange = runBlocking {
        val key = addressKey(address)
        val existing = dao.getSignalIdentityKey(key)
        val newBytes = identityKey.serialize()
        if (existing == null) {
            dao.upsertSignalIdentityKey(
                SignalIdentityKeyEntity(
                    addressKey = key,
                    publicKeyBytes = newBytes,
                    trustedAt = System.currentTimeMillis()
                )
            )
            IdentityKeyStore.IdentityChange.NEW_OR_UNCHANGED
        } else if (existing.publicKeyBytes.contentEquals(newBytes)) {
            IdentityKeyStore.IdentityChange.NEW_OR_UNCHANGED
        } else {
            dao.upsertSignalIdentityKey(
                SignalIdentityKeyEntity(
                    addressKey = key,
                    publicKeyBytes = newBytes,
                    trustedAt = System.currentTimeMillis()
                )
            )
            onIdentityKeyChanged(address.name, existing.publicKeyBytes, newBytes)
            IdentityKeyStore.IdentityChange.REPLACED_EXISTING
        }
    }

    override fun isTrustedIdentity(
        address: SignalProtocolAddress,
        identityKey: IdentityKey,
        direction: IdentityKeyStore.Direction
    ): Boolean = runBlocking {
        val existing = dao.getSignalIdentityKey(addressKey(address)) ?: return@runBlocking true
        existing.publicKeyBytes.contentEquals(identityKey.serialize())
    }

    override fun getIdentity(address: SignalProtocolAddress): IdentityKey? = runBlocking {
        val entity = dao.getSignalIdentityKey(addressKey(address)) ?: return@runBlocking null
        runCatching { IdentityKey(entity.publicKeyBytes) }.getOrNull()
    }

    override fun loadPreKey(preKeyId: Int): PreKeyRecord = runBlocking {
        val entity = dao.getPreKey(preKeyId)
            ?: throw InvalidKeyIdException("No PreKey found for id=$preKeyId")
        PreKeyRecord(entity.serializedRecord)
    }

    override fun storePreKey(preKeyId: Int, record: PreKeyRecord) = runBlocking {
        dao.upsertPreKey(
            SignalPreKeyEntity(
                preKeyId = preKeyId,
                serializedRecord = record.serialize(),
                uploadedToServer = false
            )
        )
    }

    override fun containsPreKey(preKeyId: Int): Boolean = runBlocking {
        dao.getPreKey(preKeyId) != null
    }

    override fun removePreKey(preKeyId: Int) = runBlocking {
        dao.deletePreKey(preKeyId)
    }

    override fun loadSession(address: SignalProtocolAddress): SessionRecord = runBlocking {
        val entity = dao.getSession(address.name, address.deviceId)
        if (entity != null) {
            SessionRecord(entity.serializedRecord)
        } else {
            SessionRecord()
        }
    }

    override fun loadExistingSessions(addresses: MutableList<SignalProtocolAddress>): MutableList<SessionRecord> =
        runBlocking {
            addresses.map { address ->
                val entity = dao.getSession(address.name, address.deviceId)
                    ?: throw NoSessionException("No session for ${address.name}")
                SessionRecord(entity.serializedRecord)
            }.toMutableList()
        }

    override fun getSubDeviceSessions(name: String): MutableList<Int> = runBlocking {
        dao.getSessionsForName(name)
            .map { it.deviceId }
            .filter { it != 1 }
            .toMutableList()
    }

    override fun storeSession(address: SignalProtocolAddress, record: SessionRecord) = runBlocking {
        dao.upsertSession(
            CryptographicSessionEntity(
                addressName = address.name,
                deviceId = address.deviceId,
                serializedRecord = record.serialize(),
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    override fun containsSession(address: SignalProtocolAddress): Boolean = runBlocking {
        dao.getSession(address.name, address.deviceId) != null
    }

    override fun deleteSession(address: SignalProtocolAddress) = runBlocking {
        dao.deleteSession(address.name, address.deviceId)
    }

    override fun deleteAllSessions(name: String) = runBlocking {
        dao.deleteAllSessionsForName(name)
    }

    override fun loadSignedPreKey(signedPreKeyId: Int): SignedPreKeyRecord = runBlocking {
        val entity = dao.getSignedPreKey(signedPreKeyId)
            ?: throw InvalidKeyIdException("No SignedPreKey found for id=$signedPreKeyId")
        SignedPreKeyRecord(entity.serializedRecord)
    }

    override fun loadSignedPreKeys(): MutableList<SignedPreKeyRecord> = runBlocking {
        dao.getAllSignedPreKeys().map { SignedPreKeyRecord(it.serializedRecord) }.toMutableList()
    }

    override fun storeSignedPreKey(signedPreKeyId: Int, record: SignedPreKeyRecord) = runBlocking {
        dao.upsertSignedPreKey(
            SignalSignedPreKeyEntity(
                signedPreKeyId = signedPreKeyId,
                serializedRecord = record.serialize(),
                createdAt = System.currentTimeMillis()
            )
        )
    }

    override fun containsSignedPreKey(signedPreKeyId: Int): Boolean = runBlocking {
        dao.getSignedPreKey(signedPreKeyId) != null
    }

    override fun removeSignedPreKey(signedPreKeyId: Int) = runBlocking {
        dao.deleteSignedPreKey(signedPreKeyId)
    }

    override fun loadKyberPreKey(kyberPreKeyId: Int): KyberPreKeyRecord = runBlocking {
        val entity = dao.getKyberPreKey(kyberPreKeyId)
            ?: throw InvalidKeyIdException("No KyberPreKey found for id=$kyberPreKeyId")
        KyberPreKeyRecord(entity.serializedRecord)
    }

    override fun loadKyberPreKeys(): MutableList<KyberPreKeyRecord> = runBlocking {
        dao.getAllKyberPreKeys().map { KyberPreKeyRecord(it.serializedRecord) }.toMutableList()
    }

    override fun storeKyberPreKey(kyberPreKeyId: Int, record: KyberPreKeyRecord) = runBlocking {
        dao.upsertKyberPreKey(
            SignalKyberPreKeyEntity(
                kyberPreKeyId = kyberPreKeyId,
                serializedRecord = record.serialize(),
                createdAt = System.currentTimeMillis()
            )
        )
    }

    override fun containsKyberPreKey(kyberPreKeyId: Int): Boolean = runBlocking {
        dao.getKyberPreKey(kyberPreKeyId) != null
    }

    override fun markKyberPreKeyUsed(
        kyberPreKeyId: Int,
        signedPreKeyId: Int,
        baseKey: org.signal.libsignal.protocol.ecc.ECPublicKey
    ) = runBlocking {
        dao.markKyberPreKeyUsed(kyberPreKeyId)
    }

    override fun storeSenderKey(
        sender: SignalProtocolAddress,
        distributionId: UUID,
        record: SenderKeyRecord
    ) = runBlocking {
        dao.upsertSenderKey(
            SignalSenderKeyEntity(
                keyName = "${addressKey(sender)}:$distributionId",
                serializedRecord = record.serialize(),
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    override fun loadSenderKey(
        sender: SignalProtocolAddress,
        distributionId: UUID
    ): SenderKeyRecord? = runBlocking {
        val entity = dao.getSenderKey("${addressKey(sender)}:$distributionId") ?: return@runBlocking null
        SenderKeyRecord(entity.serializedRecord)
    }
}
