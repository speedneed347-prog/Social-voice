package com.example.webrtc

import android.content.Context
import com.example.BuildConfig
import com.example.domain.ConnectionPhase
import com.example.p2p.ServerlessInviteCodec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap

/**
 * 100% Serverless WebRTC DataChannel manager (STUN-only, ZERO signaling server, ZERO TURN/relay).
 *
 * Gathers all ICE candidates into a single compressed Invite/Answer code that users share
 * directly (SMS/Copy/QR) to connect across different internet networks without any server.
 */
class WebRtcPeerManager(
    private val context: Context,
    private val onPeerStateChanged: (contactId: String, snapshot: PeerConnectionSnapshot) -> Unit
) {

    data class PeerConnectionSnapshot(
        val contactId: String,
        val phase: ConnectionPhase = ConnectionPhase.OFFLINE,
        val iceGatheringState: String = "NEW",
        val iceConnectionState: String = "NEW",
        val dataChannelState: String = "CLOSED",
        val lastError: String? = null,
        val lastConnectedAt: Long? = null
    )

    data class IncomingDataMessage(
        val contactId: String,
        val bytes: ByteArray,
        val isBinary: Boolean
    )

    val stunServers: List<String> = BuildConfig.DEFAULT_STUN_SERVERS
        .split(",")
        .map { it.trim() }
        .filter { it.startsWith("stun:") }

    private val _incomingMessages = MutableSharedFlow<IncomingDataMessage>(extraBufferCapacity = 256)
    val incomingMessages: SharedFlow<IncomingDataMessage> = _incomingMessages.asSharedFlow()

    private val _peerSnapshots = MutableStateFlow<Map<String, PeerConnectionSnapshot>>(emptyMap())
    val peerSnapshots: StateFlow<Map<String, PeerConnectionSnapshot>> = _peerSnapshots.asStateFlow()

    private val peerConnections = ConcurrentHashMap<String, PeerConnection>()
    private val dataChannels = ConcurrentHashMap<String, DataChannel>()
    private val gatheringDeferreds = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val keyAliasMap = ConcurrentHashMap<String, String>()

    @Volatile
    private var factory: PeerConnectionFactory? = null

    @Synchronized
    private fun ensureFactory(): PeerConnectionFactory {
        factory?.let { return it }
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                .setEnableInternalTracer(false)
                .createInitializationOptions()
        )
        return PeerConnectionFactory.builder().createPeerConnectionFactory().also {
            factory = it
        }
    }

    /**
     * Generates a complete serverless WebRTC Offer Invite code (with gathered STUN candidates).
     */
    suspend fun createServerlessOfferInvite(
        localContactId: String,
        localDisplayName: String,
        localPublicKeyB64: String,
        pendingKey: String = PENDING_OFFER_KEY
    ): Result<String> = runCatching {
        closePeer(pendingKey)
        val pc = createPeerConnection(pendingKey)
        val gatherDone = CompletableDeferred<Unit>()
        gatheringDeferreds[pendingKey] = gatherDone

        val dcInit = DataChannel.Init().apply {
            ordered = true
            maxRetransmits = -1
            negotiated = false
        }
        val channel = pc.createDataChannel(DATA_CHANNEL_LABEL, dcInit)
        channel?.let { attachDataChannelObserver(pendingKey, it) }

        val offerCreated = CompletableDeferred<Result<SessionDescription>>()
        pc.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(description: SessionDescription) {
                offerCreated.complete(Result.success(description))
            }

            override fun onCreateFailure(error: String?) {
                offerCreated.complete(Result.failure(IllegalStateException(error ?: "Offer failed")))
            }
        }, MediaConstraints())

        val offer = offerCreated.await().getOrThrow()
        val setLocal = CompletableDeferred<Result<Unit>>()
        pc.setLocalDescription(object : SimpleSdpObserver() {
            override fun onSetSuccess() { setLocal.complete(Result.success(Unit)) }
            override fun onSetFailure(error: String?) {
                setLocal.complete(Result.failure(IllegalStateException(error ?: "setLocal failed")))
            }
        }, offer)
        setLocal.await().getOrThrow()

        // Wait up to 6s for STUN candidate gathering to complete (non-trickle serverless invite)
        withTimeoutOrNull(ICE_GATHER_TIMEOUT_MS) { gatherDone.await() }
        val completeSdp = pc.localDescription?.description ?: offer.description
        gatheringDeferreds.remove(pendingKey)

        ServerlessInviteCodec.encodeOffer(
            ServerlessInviteCodec.ServerlessInvite(
                type = "offer",
                contactId = localContactId,
                displayName = localDisplayName,
                publicKeyB64 = localPublicKeyB64,
                sdp = completeSdp
            )
        )
    }

    /**
     * Accepts a peer's Offer Invite code and produces a complete serverless Answer code.
     */
    suspend fun acceptServerlessOfferAndCreateAnswer(
        offerCode: String,
        localContactId: String,
        localDisplayName: String,
        localPublicKeyB64: String
    ): Result<Pair<ServerlessInviteCodec.ServerlessInvite, String>> = runCatching {
        val remoteInvite = ServerlessInviteCodec.decode(offerCode).getOrThrow()
        require(remoteInvite.type == "offer") { "Paste an Offer invite code (PL-OFFER1:)" }
        val peerId = remoteInvite.contactId

        closePeer(peerId)
        val pc = createPeerConnection(peerId)
        val gatherDone = CompletableDeferred<Unit>()
        gatheringDeferreds[peerId] = gatherDone
        updateSnapshot(peerId, phase = ConnectionPhase.CONNECTING)

        val setRemote = CompletableDeferred<Result<Unit>>()
        pc.setRemoteDescription(
            object : SimpleSdpObserver() {
                override fun onSetSuccess() { setRemote.complete(Result.success(Unit)) }
                override fun onSetFailure(error: String?) {
                    setRemote.complete(Result.failure(IllegalStateException(error ?: "setRemote failed")))
                }
            },
            SessionDescription(SessionDescription.Type.OFFER, remoteInvite.sdp)
        )
        setRemote.await().getOrThrow()

        val answerCreated = CompletableDeferred<Result<SessionDescription>>()
        pc.createAnswer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(description: SessionDescription) {
                answerCreated.complete(Result.success(description))
            }

            override fun onCreateFailure(error: String?) {
                answerCreated.complete(Result.failure(IllegalStateException(error ?: "Answer failed")))
            }
        }, MediaConstraints())

        val answer = answerCreated.await().getOrThrow()
        val setLocal = CompletableDeferred<Result<Unit>>()
        pc.setLocalDescription(object : SimpleSdpObserver() {
            override fun onSetSuccess() { setLocal.complete(Result.success(Unit)) }
            override fun onSetFailure(error: String?) {
                setLocal.complete(Result.failure(IllegalStateException(error ?: "setLocal failed")))
            }
        }, answer)
        setLocal.await().getOrThrow()

        withTimeoutOrNull(ICE_GATHER_TIMEOUT_MS) { gatherDone.await() }
        val completeSdp = pc.localDescription?.description ?: answer.description
        gatheringDeferreds.remove(peerId)

        val answerCode = ServerlessInviteCodec.encodeAnswer(
            ServerlessInviteCodec.ServerlessInvite(
                type = "answer",
                contactId = localContactId,
                displayName = localDisplayName,
                publicKeyB64 = localPublicKeyB64,
                sdp = completeSdp
            )
        )
        remoteInvite to answerCode
    }

    /**
     * Completes the offerer's side by applying the peer's Answer code and re-keying the
     * PeerConnection/DataChannel from PENDING_OFFER_KEY to the peer's real 10-digit Contact ID.
     */
    suspend fun completeServerlessAnswer(
        answerCode: String,
        pendingKey: String = PENDING_OFFER_KEY
    ): Result<ServerlessInviteCodec.ServerlessInvite> = runCatching {
        val remoteInvite = ServerlessInviteCodec.decode(answerCode).getOrThrow()
        require(remoteInvite.type == "answer") { "Paste an Answer code (PL-ANSWER1:)" }
        val peerId = remoteInvite.contactId

        val pc = peerConnections.remove(pendingKey)
            ?: error("Generate an Offer Invite first before pasting an Answer code")
        val dc = dataChannels.remove(pendingKey)
        keyAliasMap[pendingKey] = peerId
        peerConnections[peerId] = pc
        if (dc != null) {
            dataChannels[peerId] = dc
            dc.unregisterObserver()
            attachDataChannelObserver(peerId, dc)
        }
        updateSnapshot(peerId, phase = ConnectionPhase.CONNECTING)

        val setRemote = CompletableDeferred<Result<Unit>>()
        pc.setRemoteDescription(
            object : SimpleSdpObserver() {
                override fun onSetSuccess() { setRemote.complete(Result.success(Unit)) }
                override fun onSetFailure(error: String?) {
                    setRemote.complete(Result.failure(IllegalStateException(error ?: "setRemote Answer failed")))
                }
            },
            SessionDescription(SessionDescription.Type.ANSWER, remoteInvite.sdp)
        )
        setRemote.await().getOrThrow()
        remoteInvite
    }

    fun sendText(contactId: String, json: String): Boolean {
        val channel = dataChannels[contactId] ?: return false
        if (channel.state() != DataChannel.State.OPEN) return false
        val buffer = ByteBuffer.wrap(json.toByteArray(Charsets.UTF_8))
        return channel.send(DataChannel.Buffer(buffer, false))
    }

    fun isDataChannelOpen(contactId: String): Boolean =
        dataChannels[contactId]?.state() == DataChannel.State.OPEN

    @Synchronized
    fun closePeer(contactId: String) {
        gatheringDeferreds.remove(contactId)?.cancel()
        dataChannels.remove(contactId)?.close()
        peerConnections.remove(contactId)?.dispose()
        updateSnapshot(
            contactId,
            phase = ConnectionPhase.OFFLINE,
            iceConnectionState = "CLOSED",
            dataChannelState = "CLOSED"
        )
    }

    @Synchronized
    fun shutdownAll() {
        peerConnections.keys.toList().forEach { closePeer(it) }
        factory?.dispose()
        factory = null
    }

    private fun createPeerConnection(contactId: String): PeerConnection {
        val iceServers = stunServers.map { url ->
            PeerConnection.IceServer.builder(url).createIceServer()
        }
        val rtcConfig = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            iceTransportsType = PeerConnection.IceTransportsType.ALL
        }

        val pc = checkNotNull(
            ensureFactory().createPeerConnection(rtcConfig, object : PeerConnection.Observer {
                override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit

                override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                    val stateName = state?.name ?: "UNKNOWN"
                    val resolvedId = resolveContactId(contactId)
                    val phase = when (state) {
                        PeerConnection.IceConnectionState.CONNECTED,
                        PeerConnection.IceConnectionState.COMPLETED ->
                            if (isDataChannelOpen(resolvedId)) ConnectionPhase.WEBRTC_CONNECTED
                            else ConnectionPhase.CONNECTING
                        PeerConnection.IceConnectionState.DISCONNECTED -> ConnectionPhase.RECONNECTING
                        PeerConnection.IceConnectionState.FAILED -> ConnectionPhase.DIRECT_CONNECTION_FAILED
                        PeerConnection.IceConnectionState.CLOSED -> ConnectionPhase.OFFLINE
                        PeerConnection.IceConnectionState.CHECKING -> ConnectionPhase.CONNECTING
                        else -> ConnectionPhase.OFFLINE
                    }
                    val error = if (state == PeerConnection.IceConnectionState.FAILED) {
                        "Direct P2P failed (symmetric NAT / firewall). No relay server is used."
                    } else null
                    updateSnapshot(resolvedId, phase = phase, iceConnectionState = stateName, lastError = error)
                }

                override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit

                override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {
                    val resolvedId = resolveContactId(contactId)
                    updateSnapshot(resolvedId, iceGatheringState = state?.name ?: "UNKNOWN")
                    if (state == PeerConnection.IceGatheringState.COMPLETE) {
                        gatheringDeferreds[contactId]?.complete(Unit)
                        gatheringDeferreds[resolvedId]?.complete(Unit)
                    }
                }

                override fun onIceCandidate(candidate: IceCandidate?) = Unit
                override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit
                override fun onAddStream(stream: org.webrtc.MediaStream?) = Unit
                override fun onRemoveStream(stream: org.webrtc.MediaStream?) = Unit

                override fun onDataChannel(dataChannel: DataChannel?) {
                    dataChannel?.let { attachDataChannelObserver(resolveContactId(contactId), it) }
                }

                override fun onRenegotiationNeeded() = Unit
                override fun onAddTrack(receiver: org.webrtc.RtpReceiver?, mediaStreams: Array<out org.webrtc.MediaStream>?) = Unit
                override fun onTrack(transceiver: RtpTransceiver?) = Unit
            })
        ) { "Unable to initialize WebRTC PeerConnection" }

        peerConnections[contactId] = pc
        return pc
    }

    private fun resolveContactId(initialKey: String): String {
        return keyAliasMap[initialKey] ?: initialKey
    }

    private fun attachDataChannelObserver(contactId: String, channel: DataChannel) {
        dataChannels[contactId] = channel
        channel.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) = Unit

            override fun onStateChange() {
                val dcState = channel.state()
                val isOpen = dcState == DataChannel.State.OPEN
                val phase = when (dcState) {
                    DataChannel.State.OPEN -> ConnectionPhase.WEBRTC_CONNECTED
                    DataChannel.State.CONNECTING -> ConnectionPhase.CONNECTING
                    DataChannel.State.CLOSING -> ConnectionPhase.RECONNECTING
                    DataChannel.State.CLOSED -> ConnectionPhase.OFFLINE
                    else -> ConnectionPhase.OFFLINE
                }
                updateSnapshot(
                    contactId,
                    phase = phase,
                    dataChannelState = dcState.name,
                    lastConnectedAt = if (isOpen) System.currentTimeMillis() else null
                )
            }

            override fun onMessage(buffer: DataChannel.Buffer) {
                val data = buffer.data
                val bytes = ByteArray(data.remaining())
                data.get(bytes)
                _incomingMessages.tryEmit(IncomingDataMessage(contactId, bytes, buffer.binary))
            }
        })
    }

    private fun updateSnapshot(
        contactId: String,
        phase: ConnectionPhase? = null,
        iceGatheringState: String? = null,
        iceConnectionState: String? = null,
        dataChannelState: String? = null,
        lastError: String? = null,
        lastConnectedAt: Long? = null
    ) {
        if (contactId == PENDING_OFFER_KEY) return
        val prev = _peerSnapshots.value[contactId] ?: PeerConnectionSnapshot(contactId = contactId)
        val updated = prev.copy(
            phase = phase ?: prev.phase,
            iceGatheringState = iceGatheringState ?: prev.iceGatheringState,
            iceConnectionState = iceConnectionState ?: prev.iceConnectionState,
            dataChannelState = dataChannelState ?: prev.dataChannelState,
            lastError = lastError ?: if (phase == ConnectionPhase.WEBRTC_CONNECTED) null else prev.lastError,
            lastConnectedAt = lastConnectedAt ?: prev.lastConnectedAt
        )
        _peerSnapshots.value = _peerSnapshots.value + (contactId to updated)
        onPeerStateChanged(contactId, updated)
    }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(description: SessionDescription) = Unit
        override fun onSetSuccess() = Unit
        override fun onCreateFailure(error: String?) = Unit
        override fun onSetFailure(error: String?) = Unit
    }

    companion object {
        const val DATA_CHANNEL_LABEL = "privatelink-e2ee"
        const val PENDING_OFFER_KEY = "__pending_offer__"
        private const val ICE_GATHER_TIMEOUT_MS = 6_000L
    }
}
