package com.example.domain

import android.content.Context
import android.net.Uri
import android.util.Base64
import com.example.data.local.BackgroundMode
import com.example.data.local.BlockedContactEntity
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ConnectionStateEntity
import com.example.data.local.ContactEntity
import com.example.data.local.ContactRelationshipEntity
import com.example.data.local.FileTransferEntity
import com.example.data.local.PendingMessageEntity
import com.example.data.local.PreferencesRepository
import com.example.data.local.PrivateLinkDao
import com.example.data.local.PrivateLinkDatabase
import com.example.data.local.ThemeMode
import com.example.data.local.UserIdentityEntity
import com.example.data.local.VerificationRecordEntity
import com.example.network.DecryptedChatPayload
import com.example.network.DecryptedFileMetaPayload
import com.example.network.P2pWireEnvelope
import com.example.network.ServerProtocolAdapter
import com.example.network.ServerProtocolConfig
import com.example.network.SignalingEvent
import com.example.security.ContactIdGenerator
import com.example.security.KeystoreVault
import com.example.security.SignalProtocolManager
import com.example.service.NetworkMonitor
import com.example.service.PendingRetryWorker
import com.example.service.PrivateLinkForegroundService
import com.example.transfer.FileTransferEngine
import com.example.webrtc.WebRtcPeerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONObject
import java.util.UUID

/**
 * Single source of truth coordinating:
 * - Encrypted Room DB (SQLCipher + Android Keystore)
 * - Signal Protocol E2EE (X3DH/PQXDH + Double Ratchet)
 * - Render Signaling Server Adapter (strictly metadata & SDP/ICE)
 * - Native WebRTC P2P DataChannel (STUN only, zero TURN/relay)
 * - Streaming Chunked E2EE File Transfer Engine
 */
class PrivateLinkRepository(
    private val context: Context,
    private val dao: PrivateLinkDao,
    private val keystoreVault: KeystoreVault,
    private val signalManager: SignalProtocolManager,
    private val serverAdapter: ServerProtocolAdapter,
    val preferences: PreferencesRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }

    private val _lastReconnectAttemptAt = MutableStateFlow<Long?>(null)
    private val _activeContactId = MutableStateFlow<String?>(null)

    val userIdentity: Flow<UserIdentityEntity?> = dao.observeUserIdentity()
    val approvedContacts: Flow<List<ContactEntity>> = dao.observeApprovedContacts()
    val allContacts: Flow<List<ContactEntity>> = dao.observeAllContacts()
    val allRelationships: Flow<List<ContactRelationshipEntity>> = dao.observeAllRelationships()
    val incomingRequests: Flow<List<ContactRelationshipEntity>> = dao.observeIncomingRequests()
    val outgoingRequests: Flow<List<ContactRelationshipEntity>> = dao.observeOutgoingRequests()
    val blockedContacts: Flow<List<BlockedContactEntity>> = dao.observeBlockedContacts()
    val fileTransfers: Flow<List<FileTransferEntity>> = dao.observeAllTransfers()
    val connectionStates: Flow<List<ConnectionStateEntity>> = dao.observeConnectionStates()
    val pendingMessageCount: Flow<Int> = dao.observePendingMessageCount()
    val pendingTransferCount: Flow<Int> = dao.observePendingTransferCount()
    val protocolConfig: StateFlow<ServerProtocolConfig> = serverAdapter.config

    val networkMonitor = NetworkMonitor(context) { newType ->
        scope.launch {
            _lastReconnectAttemptAt.value = System.currentTimeMillis()
            webRtcManager.restartIceForAllActivePeers()
            if (serverAdapter.config.value.hasMinimumSignalingContract()) {
                reconnectSignaling()
            }
        }
    }

    val webRtcManager: WebRtcPeerManager = WebRtcPeerManager(
        context = context,
        onLocalOffer = { contactId, sdp ->
            scope.launch {
                val me = signalManager.ensureLoaded()?.contactId ?: return@launch
                serverAdapter.sendSdpOffer(me, contactId, sdp)
            }
        },
        onLocalAnswer = { contactId, sdp ->
            scope.launch {
                val me = signalManager.ensureLoaded()?.contactId ?: return@launch
                serverAdapter.sendSdpAnswer(me, contactId, sdp)
            }
        },
        onLocalIceCandidate = { contactId, sdpMid, sdpMLineIndex, candidate ->
            scope.launch {
                val me = signalManager.ensureLoaded()?.contactId ?: return@launch
                serverAdapter.sendIceCandidate(me, contactId, sdpMid, sdpMLineIndex, candidate)
            }
        },
        onPeerStateChanged = { contactId, snap ->
            scope.launch {
                val e2eeState = computeE2eeStatus(contactId)
                dao.upsertConnectionState(
                    ConnectionStateEntity(
                        contactId = contactId,
                        phase = snap.phase.name,
                        iceGatheringState = snap.iceGatheringState,
                        iceConnectionState = snap.iceConnectionState,
                        dataChannelState = snap.dataChannelState,
                        e2eeState = e2eeState.name,
                        lastError = snap.lastError,
                        lastConnectedAt = snap.lastConnectedAt,
                        updatedAt = System.currentTimeMillis()
                    )
                )
                if (snap.phase == ConnectionPhase.P2P_CONNECTED) {
                    flushPendingMessages(contactId)
                    fileTransferEngine.resumePendingTransfersForPeer(contactId)
                }
            }
        }
    )

    val fileTransferEngine: FileTransferEngine = FileTransferEngine(
        context = context,
        dao = dao,
        keystoreVault = keystoreVault,
        isPeerConnected = { contactId -> webRtcManager.isDataChannelOpen(contactId) },
        sendSignalEncryptedMeta = { contactId, meta ->
            sendEncryptedFileMeta(contactId, meta)
        },
        sendRawEnvelope = { contactId, envelopeJson ->
            webRtcManager.sendText(contactId, envelopeJson)
        },
        localUserIdProvider = {
            kotlinx.coroutines.runBlocking { signalManager.ensureLoaded()?.contactId }
        }
    )

    val diagnostics: StateFlow<DiagnosticsSnapshot> = combine(
        serverAdapter.config,
        serverAdapter.healthResult,
        serverAdapter.webSocketStatus,
        serverAdapter.lastConnectedAt,
        combine(
            serverAdapter.lastError,
            webRtcManager.peerSnapshots,
            pendingMessageCount,
            pendingTransferCount,
            combine(
                _lastReconnectAttemptAt,
                networkMonitor.networkType,
                _activeContactId
            ) { recon, net, activeId -> Triple(recon, net, activeId) }
        ) { err, peers, pendMsg, pendFile, triple ->
            DiagnosticsExtra(err, peers, pendMsg, pendFile, triple.first, triple.second, triple.third)
        }
    ) { cfg, health, ws, lastWsAt, extra ->
        val peerSnap = extra.activeContactId?.let { extra.peers[it] }
            ?: extra.peers.values.firstOrNull { it.phase == ConnectionPhase.P2P_CONNECTED }
            ?: extra.peers.values.firstOrNull()

        val p2pPhase = when {
            peerSnap != null -> peerSnap.phase
            !cfg.hasMinimumSignalingContract() -> ConnectionPhase.PROTOCOL_NOT_CONFIGURED
            health?.status == ServerHealthStatus.WAKING_UP -> ConnectionPhase.SERVER_SLEEPING
            ws == WebSocketStatus.CONNECTING -> ConnectionPhase.WAITING_FOR_SIGNALING
            else -> ConnectionPhase.OFFLINE
        }

        val e2eeState = extra.activeContactId?.let {
            kotlinx.coroutines.runBlocking { computeE2eeStatus(it) }
        } ?: E2eeSessionStatus.NOT_ESTABLISHED

        DiagnosticsSnapshot(
            serverBaseUrl = cfg.baseUrl,
            isProtocolConfigured = cfg.hasMinimumSignalingContract(),
            serverHealthStatus = health?.status ?: ServerHealthStatus.UNKNOWN,
            serverHttpCode = health?.httpCode,
            serverLatencyMs = health?.latencyMs,
            lastHealthCheckAt = health?.checkedAt,
            wakeAttempts = health?.attempts ?: 0,
            webSocketStatus = ws,
            lastSignalingConnectedAt = lastWsAt,
            stunStatus = "STUN Configured (${webRtcManager.stunServers.size} servers · TURN Disabled)",
            stunServers = webRtcManager.stunServers,
            turnEnabled = false,
            relayEnabled = false,
            iceGatheringState = peerSnap?.iceGatheringState ?: "NEW",
            iceConnectionState = peerSnap?.iceConnectionState ?: "NEW",
            dataChannelState = peerSnap?.dataChannelState ?: "CLOSED",
            p2pPhase = p2pPhase,
            e2eeStatus = e2eeState,
            pendingMessageCount = extra.pendingMessages,
            pendingTransferCount = extra.pendingTransfers,
            lastReconnectAttemptAt = extra.lastReconnectAt,
            networkType = extra.networkType,
            lastError = peerSnap?.lastError ?: extra.serverError,
            missingProtocolFields = cfg.missingFields()
        )
    }.stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = DiagnosticsSnapshot(
            serverBaseUrl = serverAdapter.config.value.baseUrl,
            isProtocolConfigured = serverAdapter.config.value.hasMinimumSignalingContract(),
            stunServers = webRtcManager.stunServers,
            missingProtocolFields = serverAdapter.config.value.missingFields()
        )
    )

    private data class DiagnosticsExtra(
        val serverError: String?,
        val peers: Map<String, WebRtcPeerManager.PeerConnectionSnapshot>,
        val pendingMessages: Int,
        val pendingTransfers: Int,
        val lastReconnectAt: Long?,
        val networkType: String,
        val activeContactId: String?
    )

    init {
        networkMonitor.start()
        scope.launch {
            preferences.protocolConfig.collect { savedCfg ->
                serverAdapter.updateConfig(savedCfg)
            }
        }
        scope.launch {
            serverAdapter.events.collect { event ->
                handleSignalingEvent(event)
            }
        }
        scope.launch {
            webRtcManager.incomingMessages.collect { incoming ->
                handleIncomingP2pData(incoming)
            }
        }
    }

    // --- Identity Lifecycle ---
    suspend fun createLocalIdentity(displayName: String): Result<UserIdentityEntity> =
        runCatching {
            val identity = signalManager.createNewIdentity(displayName)
            // Attempt server directory registration ONLY if protocol is configured
            if (serverAdapter.config.value.isProtocolConfigured &&
                serverAdapter.config.value.registerPath.isNotBlank()
            ) {
                val bundle = signalManager.buildPublicPreKeyBundlePayload()
                val tokenResult = serverAdapter.registerIdentity(bundle, identity.displayName)
                tokenResult.getOrNull()?.let { token ->
                    keystoreVault.saveEncryptedValue(KEY_SERVER_AUTH_TOKEN, token)
                    dao.upsertUserIdentity(identity.copy(isRegisteredOnServer = true))
                }
            }
            identity
        }

    suspend fun updateDisplayName(name: String) {
        val current = dao.getUserIdentity() ?: return
        dao.updateDisplayName(current.contactId, name.trim().ifBlank { current.displayName }.take(40))
    }

    suspend fun rotatePreKeys(): Result<Int> = runCatching {
        val newSignedId = signalManager.rotateSignedAndOneTimePreKeys()
        dao.getUserIdentity()?.let {
            dao.upsertUserIdentity(it.copy(lastKeyRotationAt = System.currentTimeMillis()))
        }
        newSignedId
    }

    suspend fun exportEncryptedBackup(passphrase: CharArray): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val identity = dao.getUserIdentity() ?: error("No local identity exists")
                val contacts = dao.observeAllContacts().first()
                val relationships = dao.observeAllRelationships().first()
                val payload = JSONObject().apply {
                    put("app", "PrivateLink")
                    put("version", 1)
                    put("contactId", identity.contactId)
                    put("displayName", identity.displayName)
                    put("registrationId", identity.registrationId)
                    put("publicIdentityKeyB64", identity.publicIdentityKeyB64)
                    put("keyFingerprintHex", identity.keyFingerprintHex)
                    put("exportedAt", System.currentTimeMillis())
                    put("contactCount", contacts.size)
                    put("approvedCount", relationships.count { it.status == "APPROVED" })
                }.toString()
                val encrypted = keystoreVault.encryptBackupPayload(payload, passphrase)
                JSONObject().apply {
                    put("version", encrypted.version)
                    put("iterations", encrypted.iterations)
                    put("salt", encrypted.saltB64)
                    put("iv", encrypted.ivB64)
                    put("ciphertext", encrypted.ciphertextB64)
                }.toString(2)
            }
        }

    // --- Signaling Server & Diagnostics ---
    suspend fun checkSignalingHealth(maxAttempts: Int = 3) =
        serverAdapter.checkHealthWithWakeup(maxAttempts)

    suspend fun saveServerProtocolConfig(config: ServerProtocolConfig) {
        preferences.saveProtocolConfig(config)
        serverAdapter.updateConfig(config)
        if (config.hasMinimumSignalingContract()) {
            reconnectSignaling()
        }
    }

    suspend fun reconnectSignaling(): Result<Unit> {
        _lastReconnectAttemptAt.value = System.currentTimeMillis()
        val health = serverAdapter.checkHealthWithWakeup(maxAttempts = 3)
        if (health.status != ServerHealthStatus.REACHABLE) {
            return Result.failure(IllegalStateException(health.detail))
        }
        val me = signalManager.ensureLoaded()
            ?: return Result.failure(IllegalStateException("Create your Contact ID first."))
        val token = keystoreVault.getEncryptedValue(KEY_SERVER_AUTH_TOKEN)
        return serverAdapter.connectWebSocket(me.contactId, token)
    }

    // --- Contacts & Chat Requests ---
    suspend fun addOrLookupContact(rawId: String, optionalName: String? = null, optionalFingerprint: String? = null): Result<ContactEntity> =
        withContext(Dispatchers.IO) {
            runCatching {
                val id = ContactIdGenerator.normalize(rawId)
                require(ContactIdGenerator.isValid(id)) { "Contact ID must be exactly 10 digits." }
                val me = dao.getUserIdentity()
                require(me?.contactId != id) { "You cannot add your own Contact ID." }

                val existing = dao.getContact(id)
                val lookup = serverAdapter.lookupContact(id).getOrNull()
                val name = lookup?.displayName
                    ?: optionalName?.takeIf { it.isNotBlank() }
                    ?: existing?.displayName
                    ?: "Contact ${id.takeLast(4)}"

                val contact = ContactEntity(
                    contactId = id,
                    displayName = name,
                    publicIdentityKeyB64 = lookup?.publicKeyBundle?.identityKeyB64 ?: existing?.publicIdentityKeyB64,
                    keyFingerprintHex = optionalFingerprint ?: existing?.keyFingerprintHex,
                    addedAt = existing?.addedAt ?: System.currentTimeMillis(),
                    isOnlinePresence = lookup?.isOnline ?: false,
                    lastSeenAt = if (lookup?.isOnline == true) System.currentTimeMillis() else existing?.lastSeenAt,
                    lastMessagePreview = existing?.lastMessagePreview ?: "",
                    lastMessageAt = existing?.lastMessageAt ?: 0L,
                    unreadCount = existing?.unreadCount ?: 0
                )
                dao.upsertContact(contact)

                // If server returned a public pre-key bundle, establish Signal session immediately
                lookup?.publicKeyBundle?.let { bundle ->
                    signalManager.establishSession(bundle)
                }

                contact
            }
        }

    suspend fun sendChatRequest(contactId: String): Result<String> = withContext(Dispatchers.IO) {
        val me = signalManager.ensureLoaded()
            ?: return@withContext Result.failure(IllegalStateException("Local identity missing"))
        if (dao.isBlocked(contactId)) {
            return@withContext Result.failure(IllegalStateException("Unblock this contact before requesting to chat."))
        }
        val now = System.currentTimeMillis()
        // Save local pending outgoing relationship metadata immediately
        dao.upsertRelationship(
            ContactRelationshipEntity(
                contactId = contactId,
                status = RelationshipStatus.PENDING_OUTGOING.name,
                requestedAt = now,
                updatedAt = now,
                syncedWithServer = false
            )
        )
        val result = serverAdapter.sendChatRequest(me.contactId, contactId, me.publicIdentityKeyB64)
        if (result.isSuccess) {
            dao.upsertRelationship(
                ContactRelationshipEntity(
                    contactId = contactId,
                    status = RelationshipStatus.PENDING_OUTGOING.name,
                    requestedAt = now,
                    updatedAt = now,
                    syncedWithServer = true
                )
            )
            Result.success("Chat request sent via signaling server.")
        } else {
            val reason = result.exceptionOrNull()?.message
                ?: "Signaling server protocol not configured."
            Result.failure(IllegalStateException("Saved locally as pending. Server delivery failed: $reason"))
        }
    }

    suspend fun respondToIncomingRequest(contactId: String, accept: Boolean) =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val me = signalManager.ensureLoaded()
            if (accept) {
                dao.approveContactAtomic(contactId, now)
                if (me != null) {
                    val serverOk = serverAdapter.respondToChatRequest(me.contactId, contactId, true).isSuccess
                    if (serverOk) {
                        dao.upsertRelationship(
                            ContactRelationshipEntity(
                                contactId = contactId,
                                status = RelationshipStatus.APPROVED.name,
                                requestedAt = now,
                                updatedAt = now,
                                syncedWithServer = true
                            )
                        )
                    }
                    // Attempt real pre-key fetch + P2P negotiation
                    serverAdapter.fetchPreKeyBundle(contactId).getOrNull()?.let { bundle ->
                        signalManager.establishSession(bundle)
                    }
                    if (serverAdapter.config.value.hasMinimumSignalingContract()) {
                        webRtcManager.createOffer(contactId)
                    }
                }
            } else {
                dao.upsertRelationship(
                    ContactRelationshipEntity(
                        contactId = contactId,
                        status = RelationshipStatus.DECLINED.name,
                        requestedAt = now,
                        updatedAt = now,
                        syncedWithServer = false
                    )
                )
                if (me != null) {
                    serverAdapter.respondToChatRequest(me.contactId, contactId, false)
                }
            }
        }

    suspend fun blockContact(contactId: String, reason: String = "Blocked by user") =
        withContext(Dispatchers.IO) {
            val contact = dao.getContact(contactId)
            val displayName = contact?.displayName ?: "Contact ${contactId.takeLast(4)}"
            webRtcManager.closePeer(contactId)
            dao.blockContactAtomic(contactId, displayName, reason, System.currentTimeMillis())
            signalManager.ensureLoaded()?.let { me ->
                serverAdapter.blockContact(me.contactId, contactId)
            }
        }

    suspend fun unblockContact(contactId: String) = withContext(Dispatchers.IO) {
        dao.removeBlockedContact(contactId)
        val existing = dao.getRelationship(contactId)
        if (existing?.status == RelationshipStatus.BLOCKED.name) {
            dao.upsertRelationship(
                existing.copy(
                    status = RelationshipStatus.NONE.name,
                    updatedAt = System.currentTimeMillis(),
                    syncedWithServer = false
                )
            )
        }
    }

    // --- Contact Verification ---
    fun observeVerification(contactId: String): Flow<VerificationRecordEntity?> =
        dao.observeVerification(contactId)

    suspend fun setContactVerified(contactId: String, verified: Boolean) =
        withContext(Dispatchers.IO) {
            val existing = dao.getVerification(contactId) ?: return@withContext
            dao.upsertVerification(
                existing.copy(
                    isVerified = verified,
                    verifiedAt = if (verified) System.currentTimeMillis() else null,
                    keyChangedWarning = false
                )
            )
        }

    // --- Direct P2P Connection ---
    fun setActiveChatContact(contactId: String?) {
        _activeContactId.value = contactId
        if (contactId != null) {
            scope.launch { dao.clearUnread(contactId) }
        }
    }

    fun observeContact(contactId: String): Flow<ContactEntity?> = dao.observeContact(contactId)
    fun observeRelationship(contactId: String): Flow<ContactRelationshipEntity?> = dao.observeRelationship(contactId)
    fun observeConnectionState(contactId: String): Flow<ConnectionStateEntity?> = dao.observeConnectionState(contactId)
    fun observeMessages(contactId: String): Flow<List<ChatMessageEntity>> = dao.observeMessages(contactId)
    fun searchMessages(contactId: String, query: String): Flow<List<ChatMessageEntity>> =
        dao.searchMessages(contactId, query)

    suspend fun initiateP2pConnection(contactId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val rel = dao.getRelationship(contactId)
        if (rel?.status != RelationshipStatus.APPROVED.name) {
            return@withContext Result.failure(
                IllegalStateException("Contact must accept your chat request before establishing P2P.")
            )
        }
        if (!serverAdapter.config.value.hasMinimumSignalingContract()) {
            return@withContext Result.failure(
                IllegalStateException("Signaling server protocol contract is not configured yet.")
            )
        }
        _lastReconnectAttemptAt.value = System.currentTimeMillis()
        if (!signalManager.hasSession(contactId)) {
            serverAdapter.fetchPreKeyBundle(contactId).getOrNull()?.let { bundle ->
                signalManager.establishSession(bundle)
            }
        }
        webRtcManager.createOffer(contactId, iceRestart = false)
    }

    // --- Messaging & Offline Queue ---
    suspend fun sendMessage(
        contactId: String,
        body: String,
        replyToId: String? = null,
        replyToPreview: String? = null
    ): Result<ChatMessageEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanBody = body.trim()
            require(cleanBody.isNotEmpty()) { "Message cannot be empty" }
            val me = signalManager.ensureLoaded() ?: error("Create your Contact ID first")
            val messageId = UUID.randomUUID().toString()
            val now = System.currentTimeMillis()

            val message = ChatMessageEntity(
                messageId = messageId,
                contactId = contactId,
                isOutgoing = true,
                body = cleanBody,
                messageType = "TEXT",
                replyToMessageId = replyToId,
                replyToPreview = replyToPreview,
                status = MessageStatus.PENDING.name,
                timestamp = now,
                e2eeVerified = dao.getVerification(contactId)?.isVerified ?: false
            )
            dao.insertMessageIfAbsent(message)
            dao.updateLastMessage(contactId, cleanBody.take(80), now)

            val payload = DecryptedChatPayload(
                messageId = messageId,
                body = cleanBody,
                timestamp = now,
                replyToMessageId = replyToId,
                replyToPreview = replyToPreview
            )
            val payloadJson = json.encodeToString(payload)

            val sentNow = trySendEncryptedChat(me.contactId, contactId, messageId, payloadJson)
            if (sentNow) {
                dao.updateMessageStatus(messageId, MessageStatus.SENT.name)
                message.copy(status = MessageStatus.SENT.name)
            } else {
                // Hold locally in sender's encrypted queue — NEVER route through Render server!
                dao.upsertPendingMessage(
                    PendingMessageEntity(
                        messageId = messageId,
                        contactId = contactId,
                        payloadJson = payloadJson,
                        attemptCount = 1,
                        lastAttemptAt = now,
                        lastError = if (!webRtcManager.isDataChannelOpen(contactId)) {
                            "Direct P2P DataChannel offline; queued locally."
                        } else {
                            "Signal E2EE session not established yet; queued locally."
                        },
                        queuedAt = now
                    )
                )
                message
            }
        }
    }

    suspend fun retryPendingMessage(messageId: String) = withContext(Dispatchers.IO) {
        val msg = dao.getMessage(messageId) ?: return@withContext
        flushPendingMessages(msg.contactId)
    }

    suspend fun deleteLocalMessage(messageId: String) = withContext(Dispatchers.IO) {
        dao.deleteMessage(messageId)
        dao.removePendingMessage(messageId)
    }

    suspend fun queueFileTransfer(contactId: String, uri: Uri): Result<FileTransferEntity> {
        val result = fileTransferEngine.queueOutgoingFile(contactId, uri)
        result.getOrNull()?.let { transfer ->
            val now = System.currentTimeMillis()
            dao.insertMessageIfAbsent(
                ChatMessageEntity(
                    messageId = UUID.randomUUID().toString(),
                    contactId = contactId,
                    isOutgoing = true,
                    body = "File: ${transfer.fileName}",
                    messageType = "FILE_META",
                    fileTransferId = transfer.transferId,
                    status = MessageStatus.PENDING.name,
                    timestamp = now
                )
            )
            dao.updateLastMessage(contactId, "📎 ${transfer.fileName}", now)
        }
        return result
    }

    private suspend fun trySendEncryptedChat(
        localId: String,
        contactId: String,
        messageId: String,
        payloadJson: String
    ): Boolean {
        if (!webRtcManager.isDataChannelOpen(contactId)) return false
        if (!signalManager.hasSession(contactId)) return false
        return runCatching {
            val encrypted = signalManager.encrypt(contactId, payloadJson.toByteArray(Charsets.UTF_8))
            val envelope = P2pWireEnvelope(
                messageId = messageId,
                type = "CHAT",
                senderId = localId,
                timestamp = System.currentTimeMillis(),
                signalType = encrypted.type,
                ciphertextB64 = encrypted.ciphertextB64
            )
            webRtcManager.sendText(contactId, json.encodeToString(envelope))
        }.getOrDefault(false)
    }

    private suspend fun sendEncryptedFileMeta(
        contactId: String,
        meta: DecryptedFileMetaPayload
    ): Boolean {
        if (!webRtcManager.isDataChannelOpen(contactId)) return false
        val me = signalManager.ensureLoaded() ?: return false
        if (!signalManager.hasSession(contactId)) return false
        return runCatching {
            val metaBytes = json.encodeToString(meta).toByteArray(Charsets.UTF_8)
            val encrypted = signalManager.encrypt(contactId, metaBytes)
            val envelope = P2pWireEnvelope(
                messageId = "meta:${meta.transferId}",
                type = "FILE_META",
                senderId = me.contactId,
                timestamp = System.currentTimeMillis(),
                signalType = encrypted.type,
                ciphertextB64 = encrypted.ciphertextB64,
                transferId = meta.transferId
            )
            webRtcManager.sendText(contactId, json.encodeToString(envelope))
        }.getOrDefault(false)
    }

    private suspend fun flushPendingMessages(contactId: String) {
        if (!webRtcManager.isDataChannelOpen(contactId)) return
        val me = signalManager.ensureLoaded() ?: return
        val pendingList = dao.getPendingMessagesForContact(contactId)
        for (item in pendingList) {
            val ok = trySendEncryptedChat(me.contactId, contactId, item.messageId, item.payloadJson)
            if (ok) {
                dao.updateMessageStatus(item.messageId, MessageStatus.SENT.name)
                dao.removePendingMessage(item.messageId)
            } else {
                dao.recordPendingAttempt(
                    item.messageId,
                    System.currentTimeMillis(),
                    "Waiting for Signal E2EE session or open DataChannel"
                )
            }
        }
    }

    private suspend fun handleIncomingP2pData(incoming: WebRtcPeerManager.IncomingDataMessage) {
        if (incoming.isBinary) return
        val envelope = runCatching {
            json.decodeFromString<P2pWireEnvelope>(String(incoming.bytes, Charsets.UTF_8))
        }.getOrNull() ?: return

        if (dao.isBlocked(envelope.senderId)) return
        val me = signalManager.ensureLoaded() ?: return

        when (envelope.type) {
            "CHAT" -> {
                val decryptedBytes = runCatching {
                    signalManager.decrypt(
                        envelope.senderId,
                        SignalProtocolManager.EncryptedEnvelope(
                            type = envelope.signalType,
                            ciphertextB64 = envelope.ciphertextB64
                        )
                    )
                }.getOrNull() ?: return
                val payload = runCatching {
                    json.decodeFromString<DecryptedChatPayload>(String(decryptedBytes, Charsets.UTF_8))
                }.getOrNull() ?: return

                // Prevent duplicate delivery using unique messageId
                val inserted = dao.insertMessageIfAbsent(
                    ChatMessageEntity(
                        messageId = payload.messageId,
                        contactId = envelope.senderId,
                        isOutgoing = false,
                        body = payload.body,
                        messageType = "TEXT",
                        replyToMessageId = payload.replyToMessageId,
                        replyToPreview = payload.replyToPreview,
                        status = MessageStatus.DELIVERED.name,
                        timestamp = payload.timestamp,
                        e2eeVerified = dao.getVerification(envelope.senderId)?.isVerified ?: false
                    )
                )
                if (inserted != -1L) {
                    dao.updateLastMessage(envelope.senderId, payload.body.take(80), payload.timestamp)
                    if (_activeContactId.value != envelope.senderId) {
                        dao.incrementUnread(envelope.senderId)
                    }
                }
                // Always send delivery acknowledgement back directly over DataChannel
                val ack = P2pWireEnvelope(
                    messageId = UUID.randomUUID().toString(),
                    type = "ACK_DELIVERED",
                    senderId = me.contactId,
                    timestamp = System.currentTimeMillis(),
                    referenceMessageId = payload.messageId
                )
                webRtcManager.sendText(envelope.senderId, json.encodeToString(ack))
            }

            "ACK_DELIVERED" -> {
                val refId = envelope.referenceMessageId ?: return
                dao.markMessageDelivered(refId, System.currentTimeMillis())
                dao.removePendingMessage(refId)
            }

            "ACK_READ" -> {
                val refId = envelope.referenceMessageId ?: return
                dao.markMessageRead(refId, System.currentTimeMillis())
            }

            "FILE_META" -> {
                val decryptedBytes = runCatching {
                    signalManager.decrypt(
                        envelope.senderId,
                        SignalProtocolManager.EncryptedEnvelope(
                            type = envelope.signalType,
                            ciphertextB64 = envelope.ciphertextB64
                        )
                    )
                }.getOrNull() ?: return
                val meta = runCatching {
                    json.decodeFromString<DecryptedFileMetaPayload>(String(decryptedBytes, Charsets.UTF_8))
                }.getOrNull() ?: return
                fileTransferEngine.handleIncomingFileMeta(envelope.senderId, meta)
            }

            "FILE_CHUNK" -> {
                fileTransferEngine.handleIncomingFileChunk(envelope)
            }
        }
    }

    private suspend fun handleSignalingEvent(event: SignalingEvent) {
        when (event) {
            is SignalingEvent.ChatRequestReceived -> {
                if (dao.isBlocked(event.fromContactId)) return
                val now = System.currentTimeMillis()
                val existing = dao.getContact(event.fromContactId)
                dao.upsertContact(
                    ContactEntity(
                        contactId = event.fromContactId,
                        displayName = event.displayName ?: existing?.displayName ?: "Contact ${event.fromContactId.takeLast(4)}",
                        publicIdentityKeyB64 = event.publicKeyBundle?.identityKeyB64 ?: existing?.publicIdentityKeyB64,
                        addedAt = existing?.addedAt ?: now
                    )
                )
                dao.upsertRelationship(
                    ContactRelationshipEntity(
                        contactId = event.fromContactId,
                        status = RelationshipStatus.PENDING_INCOMING.name,
                        requestedAt = event.timestamp,
                        updatedAt = now,
                        syncedWithServer = true
                    )
                )
            }

            is SignalingEvent.ChatRequestResponded -> {
                val now = System.currentTimeMillis()
                if (event.accepted) {
                    dao.approveContactAtomic(event.fromContactId, now)
                    initiateP2pConnection(event.fromContactId)
                } else {
                    dao.upsertRelationship(
                        ContactRelationshipEntity(
                            contactId = event.fromContactId,
                            status = RelationshipStatus.DECLINED.name,
                            requestedAt = now,
                            updatedAt = now,
                            syncedWithServer = true
                        )
                    )
                }
            }

            is SignalingEvent.SdpOfferReceived -> {
                if (!dao.isBlocked(event.fromContactId)) {
                    webRtcManager.handleRemoteOffer(event.fromContactId, event.sdp)
                }
            }

            is SignalingEvent.SdpAnswerReceived -> {
                webRtcManager.handleRemoteAnswer(event.fromContactId, event.sdp)
            }

            is SignalingEvent.IceCandidateReceived -> {
                webRtcManager.addRemoteIceCandidate(
                    event.fromContactId,
                    event.sdpMid,
                    event.sdpMLineIndex,
                    event.candidate
                )
            }

            is SignalingEvent.PresenceChanged -> {
                dao.updatePresence(event.contactId, event.online, event.timestamp)
            }

            is SignalingEvent.ProtocolError -> Unit
        }
    }

    private suspend fun computeE2eeStatus(contactId: String): E2eeSessionStatus {
        val verification = dao.getVerification(contactId)
        if (verification?.keyChangedWarning == true) return E2eeSessionStatus.KEY_CHANGED_WARNING
        if (verification?.isVerified == true) return E2eeSessionStatus.VERIFIED
        return if (signalManager.hasSession(contactId)) {
            E2eeSessionStatus.ESTABLISHED_UNVERIFIED
        } else {
            E2eeSessionStatus.NOT_ESTABLISHED
        }
    }

    // --- Settings Actions ---
    suspend fun setBackgroundMode(mode: BackgroundMode) {
        preferences.setBackgroundMode(mode)
        when (mode) {
            BackgroundMode.NORMAL -> {
                PrivateLinkForegroundService.stop(context)
                PendingRetryWorker.schedule(context)
            }
            BackgroundMode.ALWAYS_CONNECTED -> {
                PendingRetryWorker.schedule(context)
                PrivateLinkForegroundService.start(context)
            }
        }
    }

    suspend fun setThemeMode(mode: ThemeMode) = preferences.setThemeMode(mode)

    suspend fun wipeAllLocalData() = withContext(Dispatchers.IO) {
        webRtcManager.shutdownAll()
        serverAdapter.disconnectWebSocket()
        PrivateLinkForegroundService.stop(context)
        PendingRetryWorker.cancel(context)
        signalManager.clearInMemoryKeys()
        preferences.clearAll()
        PrivateLinkDatabase.closeAndDelete(context)
        keystoreVault.clearAll()
    }

    fun formatSafetyNumber(raw: String): String = signalManager.formatSafetyNumberGroups(raw)

    fun onAppForeground() {
        scope.launch {
            if (dao.getUserIdentity() != null) {
                serverAdapter.checkHealthWithWakeup(maxAttempts = 2)
                if (serverAdapter.config.value.hasMinimumSignalingContract()) {
                    reconnectSignaling()
                }
            }
        }
    }

    companion object {
        private const val KEY_SERVER_AUTH_TOKEN = "render_server_auth_token"
    }
}
