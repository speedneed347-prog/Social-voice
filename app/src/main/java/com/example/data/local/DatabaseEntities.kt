package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "user_identity")
data class UserIdentityEntity(
    @PrimaryKey val contactId: String,
    val displayName: String,
    val registrationId: Int,
    /** EC P-256 X.509 public identity key (Base64). Safe to share over QR/handshake. */
    val publicIdentityKeyB64: String,
    /** PKCS#8 private identity key wrapped by Android Keystore AES-256-GCM. */
    val wrappedIdentityKeyPairCtB64: String,
    val wrappedIdentityKeyPairIvB64: String,
    val keyFingerprintHex: String,
    val createdAt: Long,
    val lastKeyRotationAt: Long
)

@Entity(
    tableName = "contacts",
    indices = [Index(value = ["contactId"], unique = true)]
)
data class ContactEntity(
    @PrimaryKey val contactId: String,
    val displayName: String,
    val publicIdentityKeyB64: String? = null,
    val keyFingerprintHex: String? = null,
    val peerHost: String? = null,
    val peerPort: Int? = null,
    val addedAt: Long,
    val lastSeenAt: Long? = null,
    val isOnlinePresence: Boolean = false,
    val lastMessagePreview: String = "",
    val lastMessageAt: Long = 0L,
    val unreadCount: Int = 0
)

@Entity(
    tableName = "contact_relationships",
    foreignKeys = [
        ForeignKey(
            entity = ContactEntity::class,
            parentColumns = ["contactId"],
            childColumns = ["contactId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("contactId"), Index("status")]
)
data class ContactRelationshipEntity(
    @PrimaryKey val contactId: String,
    /** PENDING_OUTGOING, PENDING_INCOMING, APPROVED, DECLINED, BLOCKED */
    val status: String,
    val requestedAt: Long,
    val updatedAt: Long,
    val note: String = ""
)

@Entity(
    tableName = "blocked_contacts",
    indices = [Index(value = ["contactId"], unique = true)]
)
data class BlockedContactEntity(
    @PrimaryKey val contactId: String,
    val displayName: String,
    val reason: String = "",
    val blockedAt: Long
)

@Entity(
    tableName = "verification_records",
    indices = [Index(value = ["contactId"], unique = true)]
)
data class VerificationRecordEntity(
    @PrimaryKey val contactId: String,
    val safetyNumber: String,
    val remoteIdentityKeyB64: String,
    val isVerified: Boolean,
    val verifiedAt: Long? = null,
    val keyChangedWarning: Boolean = false,
    val previousIdentityKeyB64: String? = null
)

@Entity(tableName = "e2ee_sessions")
data class E2eeSessionEntity(
    @PrimaryKey val contactId: String,
    val sessionId: String,
    val peerPublicKeyB64: String,
    /** Send chain key wrapped with Android Keystore AES-256-GCM */
    val wrappedSendChainCtB64: String,
    val wrappedSendChainIvB64: String,
    /** Receive chain key wrapped with Android Keystore AES-256-GCM */
    val wrappedRecvChainCtB64: String,
    val wrappedRecvChainIvB64: String,
    val sendCounter: Int,
    val recvCounter: Int,
    val updatedAt: Long
)

@Entity(
    tableName = "chat_messages",
    foreignKeys = [
        ForeignKey(
            entity = ContactEntity::class,
            parentColumns = ["contactId"],
            childColumns = ["contactId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("contactId"), Index("timestamp"), Index(value = ["messageId"], unique = true)]
)
data class ChatMessageEntity(
    @PrimaryKey val messageId: String,
    val contactId: String,
    val isOutgoing: Boolean,
    /** Encrypted at rest via KeystoreVault ("enc1:...") */
    val body: String,
    /** TEXT, FILE_META */
    val messageType: String = "TEXT",
    val fileTransferId: String? = null,
    val replyToMessageId: String? = null,
    /** Encrypted at rest via KeystoreVault ("enc1:...") */
    val replyToPreview: String? = null,
    /** PENDING, SENT, DELIVERED, READ, FAILED */
    val status: String,
    val timestamp: Long,
    val deliveredAt: Long? = null,
    val readAt: Long? = null,
    val e2eeVerified: Boolean = false
)

@Entity(
    tableName = "pending_messages",
    foreignKeys = [
        ForeignKey(
            entity = ChatMessageEntity::class,
            parentColumns = ["messageId"],
            childColumns = ["messageId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("contactId"), Index("messageId", unique = true)]
)
data class PendingMessageEntity(
    @PrimaryKey val messageId: String,
    val contactId: String,
    /** Encrypted at rest via KeystoreVault ("enc1:...") */
    val payloadJson: String,
    val attemptCount: Int = 0,
    val lastAttemptAt: Long = 0L,
    val lastError: String? = null,
    val queuedAt: Long
)

@Entity(
    tableName = "file_transfers",
    indices = [Index("contactId"), Index("status")]
)
data class FileTransferEntity(
    @PrimaryKey val transferId: String,
    val contactId: String,
    val isOutgoing: Boolean,
    val fileName: String,
    val mimeType: String,
    val totalBytes: Long,
    val totalChunks: Int,
    val chunkSizeBytes: Int,
    val completedChunks: Int,
    val bytesTransferred: Long,
    val expectedSha256Hex: String,
    val verifiedSha256Hex: String? = null,
    val localUriOrPath: String,
    val wrappedFileKeyCtB64: String,
    val wrappedFileKeyIvB64: String,
    /** QUEUED, ACTIVE, PAUSED, INTERRUPTED, COMPLETED, FAILED, HASH_MISMATCH */
    val status: String,
    val bytesPerSecond: Long = 0L,
    val createdAt: Long,
    val updatedAt: Long,
    val errorMessage: String? = null
)

@Entity(
    tableName = "transfer_chunks",
    primaryKeys = ["transferId", "chunkIndex"],
    foreignKeys = [
        ForeignKey(
            entity = FileTransferEntity::class,
            parentColumns = ["transferId"],
            childColumns = ["transferId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("transferId")]
)
data class TransferChunkEntity(
    val transferId: String,
    val chunkIndex: Int,
    val chunkSha256Hex: String,
    val byteOffset: Long,
    val byteLength: Int,
    val verified: Boolean
)

@Entity(tableName = "connection_states")
data class ConnectionStateEntity(
    @PrimaryKey val contactId: String,
    val phase: String,
    val transport: String, // NONE, LAN, WEBRTC
    val iceGatheringState: String,
    val iceConnectionState: String,
    val dataChannelState: String,
    val e2eeState: String,
    val lastError: String? = null,
    val lastConnectedAt: Long? = null,
    val updatedAt: Long
)
