package com.example.webrtc

import android.content.Context
import com.example.BuildConfig
import com.example.domain.ConnectionPhase
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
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
 * Genuine native WebRTC peer-to-peer manager (STUN only, zero TURN, zero relay fallback).
 *
 * Non-negotiable rules enforced here:
 * 1. ONLY STUN servers are configured (no TURN credentials, no relay URLs).
 * 2. DataChannel is reliable & ordered ("privatelink-e2ee").
 * 3. ConnectionPhase.P2P_CONNECTED is emitted ONLY when DataChannel.state() == DataChannel.State.OPEN.
 * 4. Duplicate peer connections for the same contact ID are prevented.
 */
class WebRtcPeerManager(
    private val context: Context,
    private val onLocalOffer: (contactId: String, sdp: String) -> Unit,
    private val onLocalAnswer: (contactId: String, sdp: String) -> Unit,
    private val onLocalIceCandidate: (contactId: String, sdpMid: String?, sdpMLineIndex: Int, candidate: String) -> Unit,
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
        .filter { it.startsWith("stun:") } // Strictly enforce STUN-only, strip any accidental turn: entries

    private val _incomingMessages = MutableSharedFlow<IncomingDataMessage>(extraBufferCapacity = 256)
    val incomingMessages: SharedFlow<IncomingDataMessage> = _incomingMessages.asSharedFlow()

    private val _peerSnapshots = MutableStateFlow<Map<String, PeerConnectionSnapshot>>(emptyMap())
    val peerSnapshots: StateFlow<Map<String, PeerConnectionSnapshot>> = _peerSnapshots.asStateFlow()

    private val peerConnections = ConcurrentHashMap<String, PeerConnection>()
    private val dataChannels = ConcurrentHashMap<String, DataChannel>()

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
     * Initiates a direct P2P WebRTC connection by creating an ordered DataChannel and SDP offer.
     * Prevents duplicate connections if already connecting or connected.
     */
    @Synchronized
    fun createOffer(contactId: String, iceRestart: Boolean = false): Result<Unit> = runCatching {
        val existingDc = dataChannels[contactId]
        if (!iceRestart && existingDc != null && existingDc.state() == DataChannel.State.OPEN) {
            return@runCatching
        }

        val pc = if (iceRestart && peerConnections.containsKey(contactId)) {
            peerConnections.getValue(contactId)
        } else {
            closePeer(contactId)
            createPeerConnection(contactId).also { created ->
                val dcInit = DataChannel.Init().apply {
                    ordered = true
                    maxRetransmits = -1
                    negotiated = false
                }
                val channel = created.createDataChannel(DATA_CHANNEL_LABEL, dcInit)
                channel?.let { attachDataChannelObserver(contactId, it) }
            }
        }

        updateSnapshot(
            contactId,
            phase = if (iceRestart) ConnectionPhase.RECONNECTING else ConnectionPhase.CONNECTING
        )

        val constraints = MediaConstraints().apply {
            if (iceRestart) {
                mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
            }
        }

        pc.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(description: SessionDescription) {
                pc.setLocalDescription(object : SimpleSdpObserver() {
                    override fun onSetSuccess() {
                        onLocalOffer(contactId, description.description)
                    }

                    override fun onSetFailure(error: String?) {
                        updateSnapshot(
                            contactId,
                            phase = ConnectionPhase.DIRECT_CONNECTION_FAILED,
                            lastError = "Failed to set local SDP offer: ${error ?: "unknown"}"
                        )
                    }
                }, description)
            }

            override fun onCreateFailure(error: String?) {
                updateSnapshot(
                    contactId,
                    phase = ConnectionPhase.DIRECT_CONNECTION_FAILED,
                    lastError = "Failed to create SDP offer: ${error ?: "unknown"}"
                )
            }
        }, constraints)
    }

    @Synchronized
    fun handleRemoteOffer(contactId: String, remoteSdp: String): Result<Unit> = runCatching {
        val pc = peerConnections[contactId] ?: createPeerConnection(contactId)
        val offer = SessionDescription(SessionDescription.Type.OFFER, remoteSdp)
        updateSnapshot(contactId, phase = ConnectionPhase.CONNECTING)

        pc.setRemoteDescription(object : SimpleSdpObserver() {
            override fun onSetSuccess() {
                pc.createAnswer(object : SimpleSdpObserver() {
                    override fun onCreateSuccess(answer: SessionDescription) {
                        pc.setLocalDescription(object : SimpleSdpObserver() {
                            override fun onSetSuccess() {
                                onLocalAnswer(contactId, answer.description)
                            }

                            override fun onSetFailure(error: String?) {
                                updateSnapshot(
                                    contactId,
                                    phase = ConnectionPhase.DIRECT_CONNECTION_FAILED,
                                    lastError = "Failed to set local SDP answer: ${error ?: "unknown"}"
                                )
                            }
                        }, answer)
                    }

                    override fun onCreateFailure(error: String?) {
                        updateSnapshot(
                            contactId,
                            phase = ConnectionPhase.DIRECT_CONNECTION_FAILED,
                            lastError = "Failed to create SDP answer: ${error ?: "unknown"}"
                        )
                    }
                }, MediaConstraints())
            }

            override fun onSetFailure(error: String?) {
                updateSnapshot(
                    contactId,
                    phase = ConnectionPhase.DIRECT_CONNECTION_FAILED,
                    lastError = "Failed to set remote SDP offer: ${error ?: "unknown"}"
                )
            }
        }, offer)
    }

    fun handleRemoteAnswer(contactId: String, remoteSdp: String): Result<Unit> = runCatching {
        val pc = peerConnections[contactId]
            ?: error("No active PeerConnection for $contactId")
        val answer = SessionDescription(SessionDescription.Type.ANSWER, remoteSdp)
        pc.setRemoteDescription(object : SimpleSdpObserver() {
            override fun onSetFailure(error: String?) {
                updateSnapshot(
                    contactId,
                    phase = ConnectionPhase.DIRECT_CONNECTION_FAILED,
                    lastError = "Failed to apply remote SDP answer: ${error ?: "unknown"}"
                )
            }
        }, answer)
    }

    fun addRemoteIceCandidate(
        contactId: String,
        sdpMid: String?,
        sdpMLineIndex: Int,
        candidate: String
    ) {
        val pc = peerConnections[contactId] ?: return
        pc.addIceCandidate(IceCandidate(sdpMid, sdpMLineIndex, candidate))
    }

    fun sendText(contactId: String, json: String): Boolean {
        val channel = dataChannels[contactId] ?: return false
        if (channel.state() != DataChannel.State.OPEN) return false
        val buffer = ByteBuffer.wrap(json.toByteArray(Charsets.UTF_8))
        return channel.send(DataChannel.Buffer(buffer, false))
    }

    fun sendBinary(contactId: String, bytes: ByteArray): Boolean {
        val channel = dataChannels[contactId] ?: return false
        if (channel.state() != DataChannel.State.OPEN) return false
        val buffer = ByteBuffer.wrap(bytes)
        return channel.send(DataChannel.Buffer(buffer, true))
    }

    fun isDataChannelOpen(contactId: String): Boolean =
        dataChannels[contactId]?.state() == DataChannel.State.OPEN

    fun restartIceForAllActivePeers() {
        peerConnections.keys.toList().forEach { contactId ->
            if (!isDataChannelOpen(contactId)) {
                createOffer(contactId, iceRestart = true)
            }
        }
    }

    @Synchronized
    fun closePeer(contactId: String) {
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
            // Allow host/srflx direct P2P candidates ONLY (no TURN servers exist)
            iceTransportsType = PeerConnection.IceTransportsType.ALL
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }

        val pc = checkNotNull(
            ensureFactory().createPeerConnection(rtcConfig, object : PeerConnection.Observer {
                override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit

                override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                    val stateName = state?.name ?: "UNKNOWN"
                    val phase = when (state) {
                        PeerConnection.IceConnectionState.CONNECTED,
                        PeerConnection.IceConnectionState.COMPLETED ->
                            if (isDataChannelOpen(contactId)) ConnectionPhase.P2P_CONNECTED
                            else ConnectionPhase.CONNECTING
                        PeerConnection.IceConnectionState.DISCONNECTED -> ConnectionPhase.RECONNECTING
                        PeerConnection.IceConnectionState.FAILED -> ConnectionPhase.DIRECT_CONNECTION_FAILED
                        PeerConnection.IceConnectionState.CLOSED -> ConnectionPhase.OFFLINE
                        PeerConnection.IceConnectionState.CHECKING -> ConnectionPhase.CONNECTING
                        else -> ConnectionPhase.OFFLINE
                    }
                    val error = if (state == PeerConnection.IceConnectionState.FAILED) {
                        "Direct P2P ICE negotiation failed (symmetric NAT / firewall). TURN relay is disabled by policy."
                    } else null
                    updateSnapshot(
                        contactId,
                        phase = phase,
                        iceConnectionState = stateName,
                        lastError = error
                    )
                }

                override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit

                override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {
                    updateSnapshot(contactId, iceGatheringState = state?.name ?: "UNKNOWN")
                }

                override fun onIceCandidate(candidate: IceCandidate?) {
                    candidate ?: return
                    onLocalIceCandidate(contactId, candidate.sdpMid, candidate.sdpMLineIndex, candidate.sdp)
                }

                override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit

                override fun onAddStream(stream: org.webrtc.MediaStream?) = Unit
                override fun onRemoveStream(stream: org.webrtc.MediaStream?) = Unit

                override fun onDataChannel(dataChannel: DataChannel?) {
                    dataChannel?.let { attachDataChannelObserver(contactId, it) }
                }

                override fun onRenegotiationNeeded() = Unit
                override fun onAddTrack(receiver: org.webrtc.RtpReceiver?, mediaStreams: Array<out org.webrtc.MediaStream>?) = Unit
                override fun onTrack(transceiver: RtpTransceiver?) = Unit
            })
        ) { "Unable to initialize WebRTC PeerConnection" }

        peerConnections[contactId] = pc
        return pc
    }

    private fun attachDataChannelObserver(contactId: String, channel: DataChannel) {
        dataChannels[contactId] = channel
        channel.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) = Unit

            override fun onStateChange() {
                val dcState = channel.state()
                val isOpen = dcState == DataChannel.State.OPEN
                val phase = when (dcState) {
                    DataChannel.State.OPEN -> ConnectionPhase.P2P_CONNECTED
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
        val prev = _peerSnapshots.value[contactId] ?: PeerConnectionSnapshot(contactId = contactId)
        val updated = prev.copy(
            phase = phase ?: prev.phase,
            iceGatheringState = iceGatheringState ?: prev.iceGatheringState,
            iceConnectionState = iceConnectionState ?: prev.iceConnectionState,
            dataChannelState = dataChannelState ?: prev.dataChannelState,
            lastError = lastError ?: if (phase == ConnectionPhase.P2P_CONNECTED) null else prev.lastError,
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
    }
}
