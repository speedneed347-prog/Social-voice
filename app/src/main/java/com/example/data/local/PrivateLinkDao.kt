package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface PrivateLinkDao {

    // --- User Identity ---
    @Query("SELECT * FROM user_identity LIMIT 1")
    fun observeUserIdentity(): Flow<UserIdentityEntity?>

    @Query("SELECT * FROM user_identity LIMIT 1")
    suspend fun getUserIdentity(): UserIdentityEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertUserIdentity(identity: UserIdentityEntity)

    @Query("UPDATE user_identity SET displayName = :displayName WHERE contactId = :contactId")
    suspend fun updateDisplayName(contactId: String, displayName: String)

    // --- Contacts & Relationships ---
    @Query(
        """
        SELECT c.* FROM contacts c
        INNER JOIN contact_relationships r ON c.contactId = r.contactId
        WHERE r.status = 'APPROVED'
        ORDER BY c.lastMessageAt DESC, c.addedAt DESC
        """
    )
    fun observeApprovedContacts(): Flow<List<ContactEntity>>

    @Query("SELECT * FROM contacts ORDER BY addedAt DESC")
    fun observeAllContacts(): Flow<List<ContactEntity>>

    @Query("SELECT * FROM contacts WHERE contactId = :contactId LIMIT 1")
    fun observeContact(contactId: String): Flow<ContactEntity?>

    @Query("SELECT * FROM contacts WHERE contactId = :contactId LIMIT 1")
    suspend fun getContact(contactId: String): ContactEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertContact(contact: ContactEntity)

    @Query("UPDATE contacts SET lastMessagePreview = :preview, lastMessageAt = :timestamp WHERE contactId = :contactId")
    suspend fun updateLastMessage(contactId: String, preview: String, timestamp: Long)

    @Query("UPDATE contacts SET isOnlinePresence = :online, lastSeenAt = :seenAt WHERE contactId = :contactId")
    suspend fun updatePresence(contactId: String, online: Boolean, seenAt: Long)

    @Query("UPDATE contacts SET peerHost = :host, peerPort = :port, lastSeenAt = :seenAt WHERE contactId = :contactId")
    suspend fun updatePeerAddress(contactId: String, host: String, port: Int, seenAt: Long)

    @Query("UPDATE contacts SET unreadCount = 0 WHERE contactId = :contactId")
    suspend fun clearUnread(contactId: String)

    @Query("UPDATE contacts SET unreadCount = unreadCount + 1 WHERE contactId = :contactId")
    suspend fun incrementUnread(contactId: String)

    @Query("SELECT * FROM contact_relationships")
    fun observeAllRelationships(): Flow<List<ContactRelationshipEntity>>

    @Query("SELECT * FROM contact_relationships WHERE status = 'PENDING_INCOMING' ORDER BY requestedAt DESC")
    fun observeIncomingRequests(): Flow<List<ContactRelationshipEntity>>

    @Query("SELECT * FROM contact_relationships WHERE status = 'PENDING_OUTGOING' ORDER BY requestedAt DESC")
    fun observeOutgoingRequests(): Flow<List<ContactRelationshipEntity>>

    @Query("SELECT * FROM contact_relationships WHERE contactId = :contactId LIMIT 1")
    fun observeRelationship(contactId: String): Flow<ContactRelationshipEntity?>

    @Query("SELECT * FROM contact_relationships WHERE contactId = :contactId LIMIT 1")
    suspend fun getRelationship(contactId: String): ContactRelationshipEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRelationship(relationship: ContactRelationshipEntity)

    // --- Blocked Contacts ---
    @Query("SELECT * FROM blocked_contacts ORDER BY blockedAt DESC")
    fun observeBlockedContacts(): Flow<List<BlockedContactEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBlockedContact(blocked: BlockedContactEntity)

    @Query("DELETE FROM blocked_contacts WHERE contactId = :contactId")
    suspend fun removeBlockedContact(contactId: String)

    @Query("SELECT EXISTS(SELECT 1 FROM blocked_contacts WHERE contactId = :contactId)")
    suspend fun isBlocked(contactId: String): Boolean

    // --- Verification Records ---
    @Query("SELECT * FROM verification_records WHERE contactId = :contactId LIMIT 1")
    fun observeVerification(contactId: String): Flow<VerificationRecordEntity?>

    @Query("SELECT * FROM verification_records WHERE contactId = :contactId LIMIT 1")
    suspend fun getVerification(contactId: String): VerificationRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertVerification(record: VerificationRecordEntity)

    // --- E2EE Ratchet Sessions ---
    @Query("SELECT * FROM e2ee_sessions WHERE contactId = :contactId LIMIT 1")
    suspend fun getE2eeSession(contactId: String): E2eeSessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertE2eeSession(session: E2eeSessionEntity)

    @Query("DELETE FROM e2ee_sessions WHERE contactId = :contactId")
    suspend fun deleteE2eeSession(contactId: String)

    // --- Chat Messages ---
    @Query("SELECT * FROM chat_messages WHERE contactId = :contactId ORDER BY timestamp ASC")
    fun observeMessages(contactId: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE messageId = :messageId LIMIT 1")
    suspend fun getMessage(messageId: String): ChatMessageEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessageIfAbsent(message: ChatMessageEntity): Long

    @Query("UPDATE chat_messages SET status = :status WHERE messageId = :messageId")
    suspend fun updateMessageStatus(messageId: String, status: String)

    @Query("UPDATE chat_messages SET status = 'DELIVERED', deliveredAt = :deliveredAt WHERE messageId = :messageId AND status != 'READ'")
    suspend fun markMessageDelivered(messageId: String, deliveredAt: Long)

    @Query("UPDATE chat_messages SET status = 'READ', readAt = :readAt WHERE messageId = :messageId")
    suspend fun markMessageRead(messageId: String, readAt: Long)

    @Query("DELETE FROM chat_messages WHERE messageId = :messageId")
    suspend fun deleteMessage(messageId: String)

    // --- Pending Offline Queue ---
    @Query("SELECT * FROM pending_messages ORDER BY queuedAt ASC")
    fun observePendingMessages(): Flow<List<PendingMessageEntity>>

    @Query("SELECT * FROM pending_messages WHERE contactId = :contactId ORDER BY queuedAt ASC")
    suspend fun getPendingMessagesForContact(contactId: String): List<PendingMessageEntity>

    @Query("SELECT COUNT(*) FROM pending_messages")
    fun observePendingMessageCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPendingMessage(pending: PendingMessageEntity)

    @Query("UPDATE pending_messages SET attemptCount = attemptCount + 1, lastAttemptAt = :at, lastError = :error WHERE messageId = :messageId")
    suspend fun recordPendingAttempt(messageId: String, at: Long, error: String?)

    @Query("DELETE FROM pending_messages WHERE messageId = :messageId")
    suspend fun removePendingMessage(messageId: String)

    // --- File Transfers & Chunks ---
    @Query("SELECT * FROM file_transfers ORDER BY updatedAt DESC")
    fun observeAllTransfers(): Flow<List<FileTransferEntity>>

    @Query("SELECT * FROM file_transfers WHERE contactId = :contactId ORDER BY updatedAt DESC")
    fun observeTransfersForContact(contactId: String): Flow<List<FileTransferEntity>>

    @Query("SELECT * FROM file_transfers WHERE contactId = :contactId AND isOutgoing = 1 AND status IN ('QUEUED', 'INTERRUPTED')")
    suspend fun getPendingOutgoingTransfersForContact(contactId: String): List<FileTransferEntity>

    @Query("SELECT * FROM file_transfers WHERE transferId = :transferId LIMIT 1")
    suspend fun getTransfer(transferId: String): FileTransferEntity?

    @Query("SELECT COUNT(*) FROM file_transfers WHERE status IN ('QUEUED', 'ACTIVE', 'PAUSED', 'INTERRUPTED')")
    fun observePendingTransferCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTransfer(transfer: FileTransferEntity)

    @Update
    suspend fun updateTransfer(transfer: FileTransferEntity)

    @Query("SELECT * FROM transfer_chunks WHERE transferId = :transferId ORDER BY chunkIndex ASC")
    suspend fun getTransferChunks(transferId: String): List<TransferChunkEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTransferChunk(chunk: TransferChunkEntity)

    @Query("SELECT COUNT(*) FROM transfer_chunks WHERE transferId = :transferId AND verified = 1")
    suspend fun countVerifiedChunks(transferId: String): Int

    // --- Connection States ---
    @Query("SELECT * FROM connection_states")
    fun observeConnectionStates(): Flow<List<ConnectionStateEntity>>

    @Query("SELECT * FROM connection_states WHERE contactId = :contactId LIMIT 1")
    fun observeConnectionState(contactId: String): Flow<ConnectionStateEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConnectionState(state: ConnectionStateEntity)

    @Transaction
    suspend fun approveContactAtomic(contactId: String, now: Long) {
        removeBlockedContact(contactId)
        val existing = getRelationship(contactId)
        upsertRelationship(
            ContactRelationshipEntity(
                contactId = contactId,
                status = "APPROVED",
                requestedAt = existing?.requestedAt ?: now,
                updatedAt = now
            )
        )
    }

    @Transaction
    suspend fun blockContactAtomic(contactId: String, displayName: String, reason: String, now: Long) {
        insertBlockedContact(
            BlockedContactEntity(
                contactId = contactId,
                displayName = displayName,
                reason = reason,
                blockedAt = now
            )
        )
        upsertRelationship(
            ContactRelationshipEntity(
                contactId = contactId,
                status = "BLOCKED",
                requestedAt = now,
                updatedAt = now
            )
        )
    }
}
