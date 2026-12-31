package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.security.KeystoreVault
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        UserIdentityEntity::class,
        ContactEntity::class,
        ContactRelationshipEntity::class,
        BlockedContactEntity::class,
        VerificationRecordEntity::class,
        CryptographicSessionEntity::class,
        SignalIdentityKeyEntity::class,
        SignalPreKeyEntity::class,
        SignalSignedPreKeyEntity::class,
        SignalKyberPreKeyEntity::class,
        SignalSenderKeyEntity::class,
        ChatMessageEntity::class,
        PendingMessageEntity::class,
        FileTransferEntity::class,
        TransferChunkEntity::class,
        ConnectionStateEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class PrivateLinkDatabase : RoomDatabase() {

    abstract fun dao(): PrivateLinkDao

    companion object {
        private const val DB_NAME = "privatelink_encrypted.db"

        @Volatile
        private var instance: PrivateLinkDatabase? = null

        /**
         * Opens the encrypted local Room database backed by SQLCipher.
         * The 256-bit passphrase is generated with SecureRandom and wrapped by Android Keystore AES-GCM.
         */
        fun getInstance(context: Context, keystoreVault: KeystoreVault): PrivateLinkDatabase {
            return instance ?: synchronized(this) {
                instance ?: buildEncrypted(context.applicationContext, keystoreVault).also {
                    instance = it
                }
            }
        }

        private fun buildEncrypted(context: Context, keystoreVault: KeystoreVault): PrivateLinkDatabase {
            System.loadLibrary("sqlcipher")
            val passphrase = keystoreVault.getOrCreateDatabasePassphrase()
            val factory = SupportOpenHelperFactory(passphrase)
            return Room.databaseBuilder(context, PrivateLinkDatabase::class.java, DB_NAME)
                .openHelperFactory(factory)
                .build()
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
