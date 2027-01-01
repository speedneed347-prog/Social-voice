package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Local Room database for PrivateLink.
 * Sensitive columns (private keys, ratchet chains, message bodies, previews, pending payloads,
 * file keys) are encrypted at rest using hardware-backed Android Keystore AES-256-GCM before
 * insertion — eliminating the 8 MB SQLCipher native dependency while keeping data protected.
 */
@Database(
    entities = [
        UserIdentityEntity::class,
        ContactEntity::class,
        ContactRelationshipEntity::class,
        BlockedContactEntity::class,
        VerificationRecordEntity::class,
        E2eeSessionEntity::class,
        ChatMessageEntity::class,
        PendingMessageEntity::class,
        FileTransferEntity::class,
        TransferChunkEntity::class,
        ConnectionStateEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class PrivateLinkDatabase : RoomDatabase() {

    abstract fun dao(): PrivateLinkDao

    companion object {
        private const val DB_NAME = "privatelink_vault_v2.db"

        @Volatile
        private var instance: PrivateLinkDatabase? = null

        fun getInstance(context: Context): PrivateLinkDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    PrivateLinkDatabase::class.java,
                    DB_NAME
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { instance = it }
            }
        }

        fun closeAndDelete(context: Context) {
            synchronized(this) {
                instance?.close()
                instance = null
                context.deleteDatabase(DB_NAME)
            }
        }
    }
}
