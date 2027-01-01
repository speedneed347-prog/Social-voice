package com.example.domain

import com.example.p2p.LanPeerManager

enum class RelationshipStatus {
    NONE,
    PENDING_OUTGOING,
    PENDING_INCOMING,
    APPROVED,
    DECLINED,
    BLOCKED;

    companion object {
        fun from(raw: String?): RelationshipStatus =
            entries.firstOrNull { it.name == raw } ?: NONE
    }
}

enum class MessageStatus {
    PENDING,
    SENT,
    DELIVERED,
    READ,
    FAILED;

    companion object {
        fun from(raw: String?): MessageStatus =
            entries.firstOrNull { it.name == raw } ?: PENDING
    }
}

enum class TransferStatus {
    QUEUED,
    ACTIVE,
    PAUSED,
    INTERRUPTED,
    COMPLETED,
    FAILED,
    HASH_MISMATCH;

    companion object {
        fun from(raw: String?): TransferStatus =
            entries.firstOrNull { it.name == raw } ?: QUEUED
    }
}

enum class P2pTransport {
    NONE,
    LAN,
    WEBRTC
}

/**
 * Honest serverless connection states.
 */
enum class ConnectionPhase(val label: String) {
    OFFLINE("Offline"),
    DISCOVERING("Scanning Nearby Wi-Fi..."),
    CONNECTING("Connecting P2P..."),
    RECONNECTING("Reconnecting..."),
    LAN_CONNECTED("Direct LAN P2P"),
    WEBRTC_CONNECTED("Direct Internet P2P"),
    DIRECT_CONNECTION_FAILED("Direct P2P Failed"),
    PEER_OFFLINE("Peer Offline");

    val isConnected: Boolean
        get() = this == LAN_CONNECTED || this == WEBRTC_CONNECTED
}

enum class E2eeSessionStatus(val label: String) {
    NOT_ESTABLISHED("Handshake Pending"),
    ESTABLISHING("Negotiating E2EE..."),
    ESTABLISHED_UNVERIFIED("Encrypted · Unverified"),
    VERIFIED("Encryption Verified"),
    KEY_CHANGED_WARNING("Identity Key Changed!"),
    FAILED("Handshake Failed")
}

data class DiagnosticsSnapshot(
    val isServerless: Boolean = true,
    val nsdStatus: String = "Idle",
    val localIpAddress: String? = null,
    val localListenPort: Int = 0,
    val discoveredLanCount: Int = 0,
    val connectedLanCount: Int = 0,
    val connectedWebRtcCount: Int = 0,
    val stunStatus: String = "STUN Only · Zero TURN · Zero Server",
    val stunServers: List<String> = emptyList(),
    val turnEnabled: Boolean = false,
    val relayEnabled: Boolean = false,
    val iceGatheringState: String = "NEW",
    val iceConnectionState: String = "NEW",
    val dataChannelState: String = "CLOSED",
    val p2pPhase: ConnectionPhase = ConnectionPhase.DISCOVERING,
    val e2eeStatus: E2eeSessionStatus = E2eeSessionStatus.NOT_ESTABLISHED,
    val pendingMessageCount: Int = 0,
    val pendingTransferCount: Int = 0,
    val networkType: String = "Unknown",
    val lastError: String? = null,
    val discoveredPeers: List<LanPeerManager.DiscoveredLanPeer> = emptyList()
)

sealed interface AppUiState<out T> {
    data object Loading : AppUiState<Nothing>
    data class Success<T>(val data: T) : AppUiState<T>
    data class Error(val message: String) : AppUiState<Nothing>
}
