package com.example.network

import kotlinx.serialization.Serializable

/**
 * Outer wire envelope transmitted EXCLUSIVELY over a direct peer-to-peer WebRTC DataChannel.
 * Never transmitted through the Render signaling server.
 * All sensitive content inside [ciphertextB64] is encrypted with Signal Protocol Double Ratchet
 * (or per-file AES-256-GCM key exchanged inside a Signal-encrypted FILE_META frame).
 */
@Serializable
data class P2pWireEnvelope(
    val messageId: String,
    val type: String, // CHAT, ACK_DELIVERED, ACK_READ, FILE_META, FILE_CHUNK, FILE_ACK, FILE_RESUME_REQ
    val senderId: String,
    val timestamp: Long,
    val signalType: Int = 0,
    val ciphertextB64: String = "",
    val transferId: String? = null,
    val chunkIndex: Int? = null,
    val chunkIvB64: String? = null,
    val chunkSha256Hex: String? = null,
    val referenceMessageId: String? = null
)

@Serializable
data class DecryptedChatPayload(
    val messageId: String,
    val body: String,
    val timestamp: Long,
    val replyToMessageId: String? = null,
    val replyToPreview: String? = null
)

@Serializable
data class DecryptedFileMetaPayload(
    val transferId: String,
    val fileName: String,
    val mimeType: String,
    val totalBytes: Long,
    val totalChunks: Int,
    val chunkSizeBytes: Int,
    val fileSha256Hex: String,
    val fileKeyB64: String
)
