package com.example.network

import kotlinx.serialization.Serializable

/**
 * Outer wire envelope transmitted EXCLUSIVELY directly peer-to-peer
 * over either:
 *  - Local Wi-Fi / Hotspot TCP socket discovered via NSD mDNS (_privatelink._tcp.)
 *  - WebRTC DataChannel established via serverless Offer/Answer invite codes (STUN-only)
 *
 * ZERO servers ever receive any of these frames.
 */
@Serializable
data class P2pWireEnvelope(
    val messageId: String,
    val type: String, // HANDSHAKE, CHAT_REQUEST, CHAT_RESPONSE, TYPING, CHAT, ACK_DELIVERED, ACK_READ, FILE_META, FILE_CHUNK
    val senderId: String,
    val timestamp: Long,
    val ratchetIndex: Int = 0,
    val ivB64: String = "",
    val ciphertextB64: String = "",
    // Handshake fields (signed with sender's ECDSA identity key)
    val displayName: String? = null,
    val publicIdentityKeyB64: String? = null,
    val ephemeralPublicKeyB64: String? = null,
    val signatureB64: String? = null,
    val listenPort: Int? = null,
    // Control / Ack fields
    val approved: Boolean? = null,
    val isTyping: Boolean? = null,
    val referenceMessageId: String? = null,
    // File chunk fields
    val transferId: String? = null,
    val chunkIndex: Int? = null,
    val chunkIvB64: String? = null,
    val chunkSha256Hex: String? = null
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
