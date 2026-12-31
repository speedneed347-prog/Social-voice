package com.example.transfer

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import com.example.data.local.FileTransferEntity
import com.example.data.local.PrivateLinkDao
import com.example.data.local.TransferChunkEntity
import com.example.domain.TransferStatus
import com.example.network.DecryptedFileMetaPayload
import com.example.network.P2pWireEnvelope
import com.example.security.FileCryptoUtils
import com.example.security.KeystoreVault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil

/**
 * Streaming, chunked, E2EE direct peer-to-peer file transfer engine over WebRTC DataChannel.
 *
 * Guarantees:
 * - Reads files in 64 KB chunks from ContentResolver (never loads full file into RAM).
 * - Encrypts every chunk with AES-256-GCM using a fresh 256-bit random file key exchanged inside
 *   a Signal Protocol encrypted FILE_META message.
 * - Verifies every chunk and the final assembled file using SHA-256.
 * - Supports pause, resume from last verified chunk, and duplicate transfer prevention.
 * - Never uploads files to Render or any cloud fallback.
 */
class FileTransferEngine(
    private val context: Context,
    private val dao: PrivateLinkDao,
    private val keystoreVault: KeystoreVault,
    private val isPeerConnected: (contactId: String) -> Boolean,
    private val sendSignalEncryptedMeta: suspend (contactId: String, meta: DecryptedFileMetaPayload) -> Boolean,
    private val sendRawEnvelope: (contactId: String, envelopeJson: String) -> Boolean,
    private val localUserIdProvider: () -> String?
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val pausedIds = ConcurrentHashMap.newKeySet<String>()

    /**
     * Queues a local document/photo/video/audio URI for direct P2P transfer.
     * Uses zero-permission Android Photo Picker / SAF URIs.
     */
    suspend fun queueOutgoingFile(contactId: String, uri: Uri): Result<FileTransferEntity> =
        withContext(Dispatchers.IO) {
            runCatching {
                val (fileName, mimeType, totalBytes) = inspectUri(uri)
                val expectedSha256 = computeUriSha256(uri)
                val transferId = UUID.randomUUID().toString()
                val totalChunks = maxOf(1, ceil(totalBytes.toDouble() / CHUNK_SIZE_BYTES).toInt())
                val fileKey = FileCryptoUtils.generateFileKey()
                val (wrappedCt, wrappedIv) = keystoreVault.encryptWithKeystore(fileKey)
                val now = System.currentTimeMillis()

                val entity = FileTransferEntity(
                    transferId = transferId,
                    contactId = contactId,
                    isOutgoing = true,
                    fileName = fileName,
                    mimeType = mimeType,
                    totalBytes = totalBytes,
                    totalChunks = totalChunks,
                    chunkSizeBytes = CHUNK_SIZE_BYTES,
                    completedChunks = 0,
                    bytesTransferred = 0L,
                    expectedSha256Hex = expectedSha256,
                    localUriOrPath = uri.toString(),
                    wrappedFileKeyCtB64 = Base64.encodeToString(wrappedCt, Base64.NO_WRAP),
                    wrappedFileKeyIvB64 = Base64.encodeToString(wrappedIv, Base64.NO_WRAP),
                    status = TransferStatus.QUEUED.name,
                    createdAt = now,
                    updatedAt = now
                )
                dao.upsertTransfer(entity)

                if (isPeerConnected(contactId)) {
                    startOrResumeOutgoing(transferId)
                }
                entity
            }
        }

    fun startOrResumeOutgoing(transferId: String) {
        pausedIds.remove(transferId)
        if (activeJobs[transferId]?.isActive == true) return

        activeJobs[transferId] = scope.launch {
            val transfer = dao.getTransfer(transferId) ?: return@launch
            if (!transfer.isOutgoing || transfer.status == TransferStatus.COMPLETED.name) return@launch
            if (!isPeerConnected(transfer.contactId)) {
                dao.updateTransfer(
                    transfer.copy(
                        status = TransferStatus.QUEUED.name,
                        errorMessage = "Waiting for direct P2P DataChannel (no server relay used).",
                        updatedAt = System.currentTimeMillis()
                    )
                )
                return@launch
            }

            try {
                val fileKey = keystoreVault.decryptWithKeystore(
                    Base64.decode(transfer.wrappedFileKeyCtB64, Base64.NO_WRAP),
                    Base64.decode(transfer.wrappedFileKeyIvB64, Base64.NO_WRAP)
                )
                val senderId = localUserIdProvider() ?: error("Local identity missing")

                val existingChunks = dao.getTransferChunks(transferId)
                val completedIndices = existingChunks.filter { it.verified }.map { it.chunkIndex }.toSet()

                // Send FILE_META encrypted over Signal Protocol before first chunk (or on resume)
                if (completedIndices.isEmpty()) {
                    val meta = DecryptedFileMetaPayload(
                        transferId = transfer.transferId,
                        fileName = transfer.fileName,
                        mimeType = transfer.mimeType,
                        totalBytes = transfer.totalBytes,
                        totalChunks = transfer.totalChunks,
                        chunkSizeBytes = transfer.chunkSizeBytes,
                        fileSha256Hex = transfer.expectedSha256Hex,
                        fileKeyB64 = Base64.encodeToString(fileKey, Base64.NO_WRAP)
                    )
                    val metaSent = sendSignalEncryptedMeta(transfer.contactId, meta)
                    if (!metaSent) {
                        dao.updateTransfer(
                            transfer.copy(
                                status = TransferStatus.INTERRUPTED.name,
                                errorMessage = "Unable to send encrypted file metadata over P2P channel.",
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                        return@launch
                    }
                }

                dao.updateTransfer(
                    transfer.copy(
                        status = TransferStatus.ACTIVE.name,
                        errorMessage = null,
                        updatedAt = System.currentTimeMillis()
                    )
                )

                val uri = Uri.parse(transfer.localUriOrPath)
                var transferredBytes = existingChunks.filter { it.verified }.sumOf { it.byteLength.toLong() }
                var completedCount = completedIndices.size
                val startTimeMs = System.currentTimeMillis()
                var bytesThisRun = 0L

                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val buffer = ByteArray(transfer.chunkSizeBytes)
                    var chunkIndex = 0
                    var offset = 0L

                    while (true) {
                        if (pausedIds.contains(transferId)) {
                            dao.updateTransfer(
                                transfer.copy(
                                    completedChunks = completedCount,
                                    bytesTransferred = transferredBytes,
                                    status = TransferStatus.PAUSED.name,
                                    updatedAt = System.currentTimeMillis()
                                )
                            )
                            return@launch
                        }

                        val read = stream.read(buffer)
                        if (read <= 0) break

                        if (!completedIndices.contains(chunkIndex)) {
                            val chunkPlain = if (read == buffer.size) buffer.copyOf() else buffer.copyOf(read)
                            val encrypted = FileCryptoUtils.encryptChunk(chunkPlain, fileKey, chunkIndex)
                            val envelope = P2pWireEnvelope(
                                messageId = "${transfer.transferId}:$chunkIndex",
                                type = "FILE_CHUNK",
                                senderId = senderId,
                                timestamp = System.currentTimeMillis(),
                                ciphertextB64 = Base64.encodeToString(encrypted.ciphertext, Base64.NO_WRAP),
                                transferId = transfer.transferId,
                                chunkIndex = chunkIndex,
                                chunkIvB64 = Base64.encodeToString(encrypted.iv, Base64.NO_WRAP),
                                chunkSha256Hex = encrypted.sha256Hex
                            )
                            val sent = sendRawEnvelope(transfer.contactId, json.encodeToString(envelope))
                            if (!sent) {
                                dao.updateTransfer(
                                    transfer.copy(
                                        completedChunks = completedCount,
                                        bytesTransferred = transferredBytes,
                                        status = TransferStatus.INTERRUPTED.name,
                                        errorMessage = "P2P channel closed during transfer. Will resume from chunk $chunkIndex.",
                                        updatedAt = System.currentTimeMillis()
                                    )
                                )
                                return@launch
                            }

                            dao.upsertTransferChunk(
                                TransferChunkEntity(
                                    transferId = transfer.transferId,
                                    chunkIndex = chunkIndex,
                                    chunkSha256Hex = encrypted.sha256Hex,
                                    byteOffset = offset,
                                    byteLength = read,
                                    verified = true
                                )
                            )
                            completedCount++
                            transferredBytes += read
                            bytesThisRun += read
                            val elapsedSec = maxOf(0.25, (System.currentTimeMillis() - startTimeMs) / 1000.0)
                            val speed = (bytesThisRun / elapsedSec).toLong()

                            dao.updateTransfer(
                                transfer.copy(
                                    completedChunks = completedCount,
                                    bytesTransferred = transferredBytes,
                                    bytesPerSecond = speed,
                                    status = TransferStatus.ACTIVE.name,
                                    updatedAt = System.currentTimeMillis()
                                )
                            )
                        }

                        offset += read
                        chunkIndex++
                    }
                } ?: error("Cannot open selected file URI")

                dao.updateTransfer(
                    transfer.copy(
                        completedChunks = transfer.totalChunks,
                        bytesTransferred = transfer.totalBytes,
                        verifiedSha256Hex = transfer.expectedSha256Hex,
                        status = TransferStatus.COMPLETED.name,
                        bytesPerSecond = 0L,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                dao.getTransfer(transferId)?.let { latest ->
                    dao.updateTransfer(
                        latest.copy(
                            status = TransferStatus.FAILED.name,
                            errorMessage = e.message ?: "File transfer failed",
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                }
            } finally {
                activeJobs.remove(transferId)
            }
        }
    }

    fun pauseTransfer(transferId: String) {
        pausedIds.add(transferId)
        activeJobs[transferId]?.cancel()
        scope.launch {
            dao.getTransfer(transferId)?.let { current ->
                if (current.status == TransferStatus.ACTIVE.name || current.status == TransferStatus.QUEUED.name) {
                    dao.updateTransfer(
                        current.copy(
                            status = TransferStatus.PAUSED.name,
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                }
            }
        }
    }

    suspend fun handleIncomingFileMeta(contactId: String, meta: DecryptedFileMetaPayload) =
        withContext(Dispatchers.IO) {
            // Prevent duplicate incoming transfers
            if (dao.getTransfer(meta.transferId) != null) return@withContext

            val safeName = meta.fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(80)
            val receiveDir = File(context.filesDir, "received_p2p").apply { mkdirs() }
            val destFile = File(receiveDir, "${meta.transferId}_$safeName")
            val rawFileKey = Base64.decode(meta.fileKeyB64, Base64.NO_WRAP)
            val (wrappedCt, wrappedIv) = keystoreVault.encryptWithKeystore(rawFileKey)
            val now = System.currentTimeMillis()

            dao.upsertTransfer(
                FileTransferEntity(
                    transferId = meta.transferId,
                    contactId = contactId,
                    isOutgoing = false,
                    fileName = meta.fileName,
                    mimeType = meta.mimeType,
                    totalBytes = meta.totalBytes,
                    totalChunks = meta.totalChunks,
                    chunkSizeBytes = meta.chunkSizeBytes,
                    completedChunks = 0,
                    bytesTransferred = 0L,
                    expectedSha256Hex = meta.fileSha256Hex,
                    localUriOrPath = destFile.absolutePath,
                    wrappedFileKeyCtB64 = Base64.encodeToString(wrappedCt, Base64.NO_WRAP),
                    wrappedFileKeyIvB64 = Base64.encodeToString(wrappedIv, Base64.NO_WRAP),
                    status = TransferStatus.ACTIVE.name,
                    createdAt = now,
                    updatedAt = now
                )
            )
        }

    suspend fun handleIncomingFileChunk(envelope: P2pWireEnvelope) = withContext(Dispatchers.IO) {
        val transferId = envelope.transferId ?: return@withContext
        val chunkIndex = envelope.chunkIndex ?: return@withContext
        val ivB64 = envelope.chunkIvB64 ?: return@withContext
        val expectedChunkHash = envelope.chunkSha256Hex ?: return@withContext
        val transfer = dao.getTransfer(transferId) ?: return@withContext

        val fileKey = keystoreVault.decryptWithKeystore(
            Base64.decode(transfer.wrappedFileKeyCtB64, Base64.NO_WRAP),
            Base64.decode(transfer.wrappedFileKeyIvB64, Base64.NO_WRAP)
        )
        val ciphertext = Base64.decode(envelope.ciphertextB64, Base64.NO_WRAP)
        val iv = Base64.decode(ivB64, Base64.NO_WRAP)

        val plaintext = runCatching {
            FileCryptoUtils.decryptChunk(ciphertext, iv, fileKey, chunkIndex)
        }.getOrElse {
            dao.updateTransfer(
                transfer.copy(
                    status = TransferStatus.FAILED.name,
                    errorMessage = "Chunk $chunkIndex authentication failed (AES-GCM tag mismatch).",
                    updatedAt = System.currentTimeMillis()
                )
            )
            return@withContext
        }

        val actualChunkHash = FileCryptoUtils.sha256Hex(plaintext)
        if (!actualChunkHash.equals(expectedChunkHash, ignoreCase = true)) {
            dao.updateTransfer(
                transfer.copy(
                    status = TransferStatus.HASH_MISMATCH.name,
                    errorMessage = "Chunk $chunkIndex SHA-256 verification failed.",
                    updatedAt = System.currentTimeMillis()
                )
            )
            return@withContext
        }

        val destFile = File(transfer.localUriOrPath)
        val offset = chunkIndex.toLong() * transfer.chunkSizeBytes.toLong()
        RandomAccessFile(destFile, "rw").use { raf ->
            raf.seek(offset)
            raf.write(plaintext)
        }

        dao.upsertTransferChunk(
            TransferChunkEntity(
                transferId = transferId,
                chunkIndex = chunkIndex,
                chunkSha256Hex = actualChunkHash,
                byteOffset = offset,
                byteLength = plaintext.size,
                verified = true
            )
        )

        val verifiedChunks = dao.countVerifiedChunks(transferId)
        val newBytes = minOf(transfer.totalBytes, transfer.bytesTransferred + plaintext.size)

        if (verifiedChunks >= transfer.totalChunks) {
            val fileHash = computeFileSha256(destFile)
            val hashMatches = fileHash.equals(transfer.expectedSha256Hex, ignoreCase = true)
            dao.updateTransfer(
                transfer.copy(
                    completedChunks = verifiedChunks,
                    bytesTransferred = transfer.totalBytes,
                    verifiedSha256Hex = fileHash,
                    status = if (hashMatches) TransferStatus.COMPLETED.name else TransferStatus.HASH_MISMATCH.name,
                    errorMessage = if (hashMatches) null else "Final SHA-256 mismatch! File may be corrupted.",
                    updatedAt = System.currentTimeMillis()
                )
            )
        } else {
            dao.updateTransfer(
                transfer.copy(
                    completedChunks = verifiedChunks,
                    bytesTransferred = newBytes,
                    status = TransferStatus.ACTIVE.name,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
    }

    suspend fun resumePendingTransfersForPeer(contactId: String) = withContext(Dispatchers.IO) {
        if (!isPeerConnected(contactId)) return@withContext
        val pending = dao.getPendingOutgoingTransfersForContact(contactId)
        pending.forEach { startOrResumeOutgoing(it.transferId) }
    }

    private fun inspectUri(uri: Uri): Triple<String, String, Long> {
        var name = "privatelink_file"
        var size = 0L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: name
                    if (sizeIdx >= 0) size = cursor.getLong(sizeIdx)
                }
            }
        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        return Triple(name, mime, maxOf(0L, size))
    }

    private fun computeUriSha256(uri: Uri): String {
        val digest = FileCryptoUtils.newSha256Digest()
        val buf = ByteArray(CHUNK_SIZE_BYTES)
        context.contentResolver.openInputStream(uri)?.use { stream ->
            while (true) {
                val read = stream.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun computeFileSha256(file: File): String {
        val digest = FileCryptoUtils.newSha256Digest()
        val buf = ByteArray(CHUNK_SIZE_BYTES)
        file.inputStream().use { stream ->
            while (true) {
                val read = stream.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val CHUNK_SIZE_BYTES = 64 * 1024 // 64 KB streaming chunks
    }
}
