package com.example.domain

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

/**
 * Honest connection lifecycle states. P2P_CONNECTED is ONLY emitted when a real
 * WebRTC DataChannel reaches State.OPEN.
 */
enum class ConnectionPhase(val label: String) {
    OFFLINE("Offline"),
    WAITING_FOR_SIGNALING("Waiting for Signaling Server"),
    PROTOCOL_NOT_CONFIGURED("Server Protocol Not Configured"),
    SERVER_SLEEPING("Waking Render Server"),
    CONNECTING("Connecting"),
    RECONNECTING("Reconnecting"),
    P2P_CONNECTED("P2P Connected"),
    DIRECT_CONNECTION_FAILED("Direct Connection Failed"),
    PEER_OFFLINE("Peer Offline")
}

enum class ServerHealthStatus(val label: String) {
    UNKNOWN("Not Checked"),
    CHECKING("Checking Server..."),
    WAKING_UP("Waking Up (Exponential Backoff)"),
    REACHABLE("HTTPS Reachable"),
    UNREACHABLE("Unreachable"),
    ERROR("HTTP Error")
}

enum class WebSocketStatus(val label: String) {
    NOT_CONFIGURED("Not Configured"),
    DISCONNECTED("Disconnected"),
    CONNECTING("Connecting WSS..."),
    CONNECTED("WSS Connected"),
    AUTHENTICATED("Authenticated"),
    ERROR("Connection Error")
}

enum class E2eeSessionStatus(val label: String) {
    NOT_ESTABLISHED("Not Established"),
    ESTABLISHING("Establishing X3DH/PQXDH..."),
    ESTABLISHED_UNVERIFIED("Identity Verification Required"),
    VERIFIED("Encryption Verified"),
    KEY_CHANGED_WARNING("Identity Key Changed!"),
    FAILED("Encryption Verification Failed")
}

data class DiagnosticsSnapshot(
    val serverBaseUrl: String,
    val isProtocolConfigured: Boolean,
    val serverHealthStatus: ServerHealthStatus = ServerHealthStatus.UNKNOWN,
    val serverHttpCode: Int? = null,
    val serverLatencyMs: Long? = null,
    val lastHealthCheckAt: Long? = null,
    val wakeAttempts: Int = 0,
    val webSocketStatus: WebSocketStatus = WebSocketStatus.NOT_CONFIGURED,
    val lastSignalingConnectedAt: Long? = null,
    val stunStatus: String = "Configured (STUN Only · No TURN)",
    val stunServers: List<String> = emptyList(),
    val turnEnabled: Boolean = false,
    val relayEnabled: Boolean = false,
    val iceGatheringState: String = "NEW",
    val iceConnectionState: String = "NEW",
    val dataChannelState: String = "CLOSED",
    val p2pPhase: ConnectionPhase = ConnectionPhase.OFFLINE,
    val e2eeStatus: E2eeSessionStatus = E2eeSessionStatus.NOT_ESTABLISHED,
    val pendingMessageCount: Int = 0,
    val pendingTransferCount: Int = 0,
    val lastReconnectAttemptAt: Long? = null,
    val networkType: String = "Unknown",
    val lastError: String? = null,
    val missingProtocolFields: List<String> = emptyList()
)

sealed interface AppUiState<out T> {
    data object Loading : AppUiState<Nothing>
    data class Success<T>(val data: T) : AppUiState<T>
    data class Error(val message: String) : AppUiState<Nothing>
}
