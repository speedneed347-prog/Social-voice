package com.example.network

import com.example.BuildConfig
import com.example.domain.ServerHealthStatus
import com.example.domain.WebSocketStatus
import com.example.security.SignalProtocolManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Isolated adapter contract for PrivateLink's existing Render signaling server
 * (https://private-server-bh2t.onrender.com).
 *
 * IMPORTANT: Because the server source code / API docs were not supplied in this workspace,
 * PrivateLink NEVER invents endpoints (/ws, /socket, /signal, /health, etc.) or event names.
 * All protocol paths and event names default to EMPTY until supplied by the user in
 * Connection Diagnostics -> Server Protocol Config, or compiled in via BuildConfig/source.
 *
 * The server is strictly limited to metadata & WebRTC signaling ONLY.
 * It must NEVER receive plaintext messages, encrypted messages, files, media, or private keys.
 */
data class ServerProtocolConfig(
    val baseUrl: String = BuildConfig.SIGNALING_SERVER_URL,
    val isProtocolConfigured: Boolean = false,
    val healthPath: String = "",
    val webSocketPath: String = "",
    val registerPath: String = "",
    val lookupPath: String = "",
    val preKeyBundlePath: String = "",
    val chatRequestPath: String = "",
    val respondRequestPath: String = "",
    val blockPath: String = "",
    val authHeaderName: String = "",
    val offerEventName: String = "",
    val answerEventName: String = "",
    val iceEventName: String = "",
    val chatRequestEventName: String = "",
    val presenceEventName: String = ""
) {
    /**
     * Exact list of missing protocol fields required from the existing Render server repository.
     */
    fun missingFields(): List<String> = buildList {
        if (healthPath.isBlank()) add("HTTP Health Check Path (e.g., exact route returning 200 OK)")
        if (webSocketPath.isBlank()) add("WebSocket Endpoint Path (e.g., exact WSS route)")
        if (registerPath.isBlank()) add("Contact ID Registration Endpoint & Payload Schema")
        if (lookupPath.isBlank()) add("Contact ID Lookup Endpoint")
        if (preKeyBundlePath.isBlank()) add("Public Identity Key & Pre-Key Bundle Endpoint")
        if (chatRequestPath.isBlank()) add("Chat Request Endpoint / Event")
        if (respondRequestPath.isBlank()) add("Accept / Decline Metadata Endpoint / Event")
        if (offerEventName.isBlank()) add("WebRTC SDP Offer Event Name")
        if (answerEventName.isBlank()) add("WebRTC SDP Answer Event Name")
        if (iceEventName.isBlank()) add("WebRTC ICE Candidate Event Name")
    }

    fun hasMinimumSignalingContract(): Boolean =
        isProtocolConfigured &&
            webSocketPath.isNotBlank() &&
            offerEventName.isNotBlank() &&
            answerEventName.isNotBlank() &&
            iceEventName.isNotBlank()

    fun buildWssUrl(): String? {
        if (webSocketPath.isBlank()) return null
        val normalizedBase = baseUrl.trim().trimEnd('/')
        val wssBase = when {
            normalizedBase.startsWith("https://") -> "wss://" + normalizedBase.removePrefix("https://")
            normalizedBase.startsWith("wss://") -> normalizedBase
            else -> return null // Disallow insecure ws:// or http://
        }
        val path = if (webSocketPath.startsWith("/")) webSocketPath else "/$webSocketPath"
        return "$wssBase$path"
    }

    fun buildHttpsUrl(path: String): String? {
        val normalizedBase = baseUrl.trim().trimEnd('/')
        if (!normalizedBase.startsWith("https://")) return null
        if (path.isBlank()) return normalizedBase
        val normalizedPath = if (path.startsWith("/")) path else "/$path"
        return "$normalizedBase$normalizedPath"
    }
}

data class HealthCheckResult(
    val status: ServerHealthStatus,
    val httpCode: Int?,
    val latencyMs: Long?,
    val attempts: Int,
    val detail: String,
    val checkedAt: Long = System.currentTimeMillis()
)

data class ContactLookupResult(
    val contactId: String,
    val exists: Boolean,
    val isOnline: Boolean = false,
    val displayName: String? = null,
    val publicKeyBundle: SignalProtocolManager.PublicKeyBundleDto? = null
)

sealed interface SignalingEvent {
    data class ChatRequestReceived(
        val fromContactId: String,
        val displayName: String?,
        val publicKeyBundle: SignalProtocolManager.PublicKeyBundleDto?,
        val timestamp: Long
    ) : SignalingEvent

    data class ChatRequestResponded(
        val fromContactId: String,
        val accepted: Boolean,
        val timestamp: Long
    ) : SignalingEvent

    data class SdpOfferReceived(
        val fromContactId: String,
        val sdp: String
    ) : SignalingEvent

    data class SdpAnswerReceived(
        val fromContactId: String,
        val sdp: String
    ) : SignalingEvent

    data class IceCandidateReceived(
        val fromContactId: String,
        val sdpMid: String?,
        val sdpMLineIndex: Int,
        val candidate: String
    ) : SignalingEvent

    data class PresenceChanged(
        val contactId: String,
        val online: Boolean,
        val timestamp: Long
    ) : SignalingEvent

    data class ProtocolError(
        val message: String,
        val code: Int? = null
    ) : SignalingEvent
}

interface ServerProtocolAdapter {
    val config: StateFlow<ServerProtocolConfig>
    val healthResult: StateFlow<HealthCheckResult?>
    val webSocketStatus: StateFlow<WebSocketStatus>
    val lastConnectedAt: StateFlow<Long?>
    val lastError: StateFlow<String?>
    val events: Flow<SignalingEvent>

    fun updateConfig(newConfig: ServerProtocolConfig)

    /**
     * Checks server reachability and performs Render wake-up retry with exponential backoff.
     * When healthPath is blank, ONLY queries the exact configured root HTTPS URL (no invented paths).
     */
    suspend fun checkHealthWithWakeup(maxAttempts: Int = 4): HealthCheckResult

    suspend fun connectWebSocket(contactId: String, authToken: String? = null): Result<Unit>
    fun disconnectWebSocket()

    suspend fun registerIdentity(
        publicBundle: SignalProtocolManager.PublicKeyBundleDto,
        displayName: String
    ): Result<String?>

    suspend fun lookupContact(contactId: String): Result<ContactLookupResult>
    suspend fun fetchPreKeyBundle(contactId: String): Result<SignalProtocolManager.PublicKeyBundleDto>
    suspend fun sendChatRequest(fromId: String, toId: String, publicKeyB64: String): Result<Unit>
    suspend fun respondToChatRequest(fromId: String, toId: String, accepted: Boolean): Result<Unit>
    suspend fun blockContact(fromId: String, blockedId: String): Result<Unit>

    suspend fun sendSdpOffer(fromId: String, toId: String, sdp: String): Result<Unit>
    suspend fun sendSdpAnswer(fromId: String, toId: String, sdp: String): Result<Unit>
    suspend fun sendIceCandidate(
        fromId: String,
        toId: String,
        sdpMid: String?,
        sdpMLineIndex: Int,
        candidate: String
    ): Result<Unit>
}
