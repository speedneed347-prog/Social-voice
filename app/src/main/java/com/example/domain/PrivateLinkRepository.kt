package com.example.domain

import android.content.Context
import android.net.Uri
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
import com.example.p2p.LanPeerManager
import com.example.security.ContactIdGenerator
import com.example.security.E2eeCryptoCore
import com.example.security.E2eeCryptoManager
import com.example.security.KeystoreVault
import com.example.service.NetworkMonitor
import com.example.transfer.FileTransferEngine
import com.example.webrtc.WebRtcPeerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Single source of truth for 100% serverless peer-to-peer PrivateLink.
 *
 * Dual direct transports (ZERO servers, ZERO relay, ZERO TURN):
 * 1. Automatic Wi-Fi / Hotspot / LAN via NsdManager (_privatelink._tcp.) + Direct TCP sockets
 * 2. Direct Internet P2P via WebRTC DataChannel (STUN-only compressed Offer/Answer invite codes)
 *
 * Sensitive fields in Room are encrypted at rest via Android Keystore AES-256-GCM.
 */
class PrivateLinkRepository(
    private val context: Context,
    private val dao: PrivateLinkDao,
    private val keystoreVault: KeystoreVault,
    private val e2eeManager: E2eeCryptoManager,
    private val preferences: PreferencesRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val networkMonitor = NetworkMonitor(context) { netType ->
        if (netType != "Offline") {
            lanManager.refreshNetworkState()
        }
    }

    private val _diagnostics = MutableStateFlow(DiagnosticsSnapshot())
    val diagnostics: StateFlow<DiagnosticsSnapshot> = _diagnostics.asStateFlow()

    private val _typingPeers = MutableStateFlow<Set<String>>(emptySet())
    val typingPeers: StateFlow<Set<String>> = _typingPeers.asStateFlow()
    private val typingClearJobs = ConcurrentHashMap<String, Job>()

    private val _activeChatPeerId = MutableStateFlow<String?>(null)

    val lanManager: LanPeerManager = LanPeerManager(
        context = context,
        onSocketConnected = { peerKey, host, port, _ ->
            sendHandshakeOverLan(peerKey, host, port)
        },
        onSocketDisconnected = { _, boundContactId ->
            if (boundContactId != null) {
                updatePeerOfflineIfUnconnected(boundContactId)
            }
            refreshDiagnostics()
        }
    )

    val webRtcManager: WebRtcPeerManager = WebRtcPeerManager(
        context = context,
        onPeerStateChanged = { contactId, snapshot ->
            scope.launch {
                val transport = when {
                    lanManager.isConnected(contactId) -> P2pTransport.LAN
                    snapshot.phase.isConnected -> P2pTransport.WEBRTC
                    else -> P2pTransport.NONE
                }
                val existing = dao.getVerification(contactId)
                val e2eeState = when {
                    existing?.keyChangedWarning == true -> E2eeSessionStatus.KEY_CHANGED_WARNING
                    existing?.isVerified == true -> E2eeSessionStatus.VERIFIED
                    e2eeManager.hasSession(contactId) -> E2eeSessionStatus.ESTABLISHED_UNVERIFIED
                    else -> E2eeSessionStatus.NOT_ESTABLISHED
                }
                val phase = if (transport == P2pTransport.LAN) ConnectionPhase.LAN_CONNECTED else snapshot.phase
                dao.upsertConnectionState(
                    ConnectionStateEntity(
                        contactId = contactId,
                        phase = phase.name,
                        transport = transport.name,
                        iceGatheringState = snapshot.iceGatheringState,
                        iceConnectionState = snapshot.iceConnectionState,
                        dataChannelState = snapshot.dataChannelState,
                        e2eeState = e2eeState.name,
                        lastError = snapshot.lastError,
                        lastConnectedAt = snapshot.lastConnectedAt,
                        updatedAt = System.currentTimeMillis()
                    )
                )
                if (snapshot.phase == ConnectionPhase.WEBRTC_CONNECTED) {
                    sendHandshakeOverWebRtc(contactId)
                }
                refreshDiagnostics()
            }
        }
    )

    val fileTransferEngine: FileTransferEngine = FileTransferEngine(
        context = context,
        dao = dao,
        keystoreVault = keystoreVault,
        isPeerConnected = { cid -> isPeerConnected(cid) && runBlockingHasSessionFallback(cid) },
        sendSignalEncryptedMeta = { cid, meta -> sendEncryptedFileMeta(cid, meta) },
        sendRawEnvelope = { cid, envJson -> sendRawFrame(cid, envJson) },
        localUserIdProvider = { cachedLocalContactId }
    )

    @Volatile
    private var cachedLocalContactId: String? = null
    private val readySessionPeers = ConcurrentHashMap.newKeySet<String>()

    // --- Public Flows (automatically decrypt sensitive Room text columns) ---
    val userIdentity: Flow<UserIdentityEntity?> = dao.observeUserIdentity()
    val approvedContacts: Flow<List<ContactEntity>> = dao.observeApprovedContacts().map { list ->
        list.map { it.copy(lastMessagePreview = keystoreVault.decryptText(it.lastMessagePreview)) }
    }
    val allContacts: Flow<List<ContactEntity>> = dao.observeAllContacts().map { list ->
        list.map { it.copy(lastMessagePreview = keystoreVault.decryptText(it.lastMessagePreview)) }
    }
    val allRelationships: Flow<List<ContactRelationshipEntity>> = dao.observeAllRelationships()
    val incomingRequests: Flow<List<ContactRelationshipEntity>> = dao.observeIncomingRequests()
    val outgoingRequests: Flow<List<ContactRelationshipEntity>> = dao.observeOutgoingRequests()
    val blockedContacts: Flow<List<BlockedContactEntity>> = dao.observeBlockedContacts()
    val allTransfers: Flow<List<FileTransferEntity>> = dao.observeAllTransfers()
    val connectionStates: Flow<List<ConnectionStateEntity>> = dao.observeConnectionStates()
    val discoveredLanPeers: Flow<List<LanPeerManager.DiscoveredLanPeer>> = lanManager.discoveredPeers
    val themeMode: Flow<ThemeMode> = preferences.themeMode
    val backgroundMode: Flow<BackgroundMode> = preferences.backgroundMode
    val warnOnKeyChange: Flow<Boolean> = preferences.warnOnKeyChange

    init {
        _diagnostics.value = _diagnostics.value.copy(stunServers = webRtcManager.stunServers)
        networkMonitor.start()

        scope.launch {
            dao.observeUserIdentity().collect { identity ->
                cachedLocalContactId = identity?.contactId
                if (identity != null) {
                    lanManager.start(identity.contactId, identity.displayName, identity.keyFingerprintHex)
                }
            }
        }
        scope.launch {
            lanManager.incomingFrames.collect { frame ->
                handleIncomingEnvelope(
                    rawJson = frame.json,
                    lanPeerKey = frame.peerKey,
                    lanHost = frame.host,
                    fromWebRtcContactId = null
                )
            }
        }
        scope.launch {
            webRtcManager.incomingMessages.collect { msg ->
                val raw = String(msg.bytes, Charsets.UTF_8)
                handleIncomingEnvelope(
                    rawJson = raw,
                    lanPeerKey = null,
                    lanHost = null,
                    fromWebRtcContactId = msg.contactId
                )
            }
        }
        scope.launch {
            lanManager.discoveredPeers.collect { refreshDiagnostics() }
        }
        scope.launch {
            lanManager.connectedContactIds.collect { refreshDiagnostics() }
        }
        scope.launch {
            lanManager.nsdStatus.collect { refreshDiagnostics() }
        }
        scope.launch {
            lanManager.listenPort.collect { refreshDiagnostics() }
        }
        scope.launch {
            dao.observePendingMessageCount().collect { count ->
                _diagnostics.value = _diagnostics.value.copy(pendingMessageCount = count)
            }
        }
        scope.launch {
            dao.observePendingTransferCount().collect { count ->
                _diagnostics.value = _diagnostics.value.copy(pendingTransferCount = count)
            }
        }
        scope.launch {
            networkMonitor.networkType.collect { net ->
                _diagnostics.value = _diagnostics.value.copy(networkType = net)
                if (net != "Offline") {
                    lanManager.refreshNetworkState()
                }
            }
        }
    }

    fun observeContact(contactId: String): Flow<ContactEntity?> = dao.observeContact(contactId).map {
        it?.copy(lastMessagePreview = keystoreVault.decryptText(it.lastMessagePreview))
    }

    fun observeRelationship(contactId: String): Flow<ContactRelationshipEntity?> =
        dao.observeRelationship(contactId)

    fun observeVerification(contactId: String): Flow<VerificationRecordEntity?> =
        dao.observeVerification(contactId)

    fun observeConnectionState(contactId: String): Flow<ConnectionStateEntity?> =
        dao.observeConnectionState(contactId)

    fun observeMessages(contactId: String): Flow<List<ChatMessageEntity>> =
        dao.observeMessages(contactId).map { list ->
            list.map { msg ->
                msg.copy(
                    body = keystoreVault.decryptText(msg.body),
                    replyToPreview = msg.replyToPreview?.let { keystoreVault.decryptText(it) }
                )
            }
        }

    fun observeTransfersForContact(contactId: String): Flow<List<FileTransferEntity>> =
        dao.observeTransfersForContact(contactId)

    fun setActiveChatPeer(contactId: String?) {
        _activeChatPeerId.value = contactId
        if (contactId != null) {
            scope.launch {
                dao.clearUnread(contactId)
            }
        }
    }

    fun startLanService() {
        scope.launch {
            val identity = dao.getUserIdentity() ?: return@launch
            lanManager.start(identity.contactId, identity.displayName, identity.keyFingerprintHex)
            refreshDiagnostics()
        }
    }

    fun restartLanDiscovery() {
        lanManager.restartDiscovery()
        refreshDiagnostics()
    }

    suspend fun refreshDiscoveryAndRetry() {
        lanManager.refreshNetworkState()
        val connected = lanManager.connectedContactIds.value +
            webRtcManager.peerSnapshots.value.filterValues { it.phase.isConnected }.keys
        connected.forEach { cid ->
            flushPendingMessages(cid)
            fileTransferEngine.resumePendingTransfersForPeer(cid)
        }
    }

    // --- Identity ---
    suspend fun createIdentity(displayName: String): Result<E2eeCryptoManager.LocalIdentity> = runCatching {
        val identity = e2eeManager.getOrCreateLocalIdentity(displayName)
        cachedLocalContactId = identity.contactId
        lanManager.start(identity.contactId, identity.displayName, identity.fingerprintHex)
        identity
    }

    suspend fun updateDisplayName(newName: String) {
        e2eeManager.updateDisplayName(newName)
    }

    suspend fun rotateIdentityKey(): Result<E2eeCryptoManager.LocalIdentity> {
        readySessionPeers.clear()
        return e2eeManager.rotateIdentityKey()
    }

    // --- Direct LAN Connection ---
    suspend fun connectToLanPeer(
        peer: LanPeerManager.DiscoveredLanPeer,
        autoApprove: Boolean = true
    ): Result<Unit> = runCatching {
        val existing = dao.getContact(peer.contactId)
        val now = System.currentTimeMillis()
        dao.upsertContact(
            (existing ?: ContactEntity(
                contactId = peer.contactId,
                displayName = peer.displayName,
                addedAt = now
            )).copy(
                displayName = peer.displayName.ifBlank { existing?.displayName ?: peer.contactId },
                peerHost = peer.host,
                peerPort = peer.port,
                lastSeenAt = now
            )
        )
        if (autoApprove) {
            dao.approveContactAtomic(peer.contactId, now)
        }
        lanManager.connectToPeer(peer.host, peer.port).getOrThrow()
    }

    suspend fun connectByHostPort(host: String, port: Int): Result<Unit> = runCatching {
        lanManager.connectToPeer(host.trim(), port).getOrThrow()
    }

    // --- Serverless Internet WebRTC Invite/Answer ---
    suspend fun createInternetInviteCode(): Result<String> {
        val identity = dao.getUserIdentity() ?: return Result.failure(IllegalStateException("Create identity first"))
        return webRtcManager.createServerlessOfferInvite(
            localContactId = identity.contactId,
            localDisplayName = identity.displayName,
            localPublicKeyB64 = identity.publicIdentityKeyB64
        )
    }

    suspend fun acceptInternetInviteCode(offerCode: String): Result<Pair<String, String>> {
        val identity = dao.getUserIdentity() ?: return Result.failure(IllegalStateException("Create identity first"))
        return webRtcManager.acceptServerlessOfferAndCreateAnswer(
            offerCode = offerCode,
            localContactId = identity.contactId,
            localDisplayName = identity.displayName,
            localPublicKeyB64 = identity.publicIdentityKeyB64
        ).map { (remoteInvite, answerCode) ->
            upsertContactFromInvite(remoteInvite.contactId, remoteInvite.displayName, remoteInvite.publicKeyB64)
            remoteInvite.contactId to answerCode
        }
    }

    suspend fun applyInternetAnswerCode(answerCode: String): Result<String> {
        return webRtcManager.completeServerlessAnswer(answerCode).map { remoteInvite ->
            upsertContactFromInvite(remoteInvite.contactId, remoteInvite.displayName, remoteInvite.publicKeyB64)
            remoteInvite.contactId
        }
    }

    private suspend fun upsertContactFromInvite(contactId: String, displayName: String, publicKeyB64: String) {
        val now = System.currentTimeMillis()
        val existing = dao.getContact(contactId)
        val fpHex = runCatching { E2eeCryptoCore.computeFingerprintHex(publicKeyB64) }.getOrNull()
        dao.upsertContact(
            (existing ?: ContactEntity(
                contactId = contactId,
                displayName = displayName.ifBlank { "Contact $contactId" },
                addedAt = now
            )).copy(
                displayName = displayName.ifBlank { existing?.displayName ?: "Contact $contactId" },
                publicIdentityKeyB64 = publicKeyB64,
                keyFingerprintHex = fpHex,
                lastSeenAt = now
            )
        )
        dao.approveContactAtomic(contactId, now)
    }

    // --- Contacts & Relationships ---
    suspend fun addContactById(
        targetContactId: String,
        displayNameHint: String? = null,
        note: String = ""
    ): Result<String> {
        val normalized = ContactIdGenerator.normalize(targetContactId)
        if (!ContactIdGenerator.isValid(normalized)) {
            return Result.failure(IllegalArgumentException("Enter a valid 10-digit Contact ID."))
        }
        val local = dao.getUserIdentity()
            ?: return Result.failure(IllegalStateException("Local identity not initialized."))
        if (normalized == local.contactId) {
            return Result.failure(IllegalArgumentException("You cannot add your own Contact ID."))
        }
        if (dao.isBlocked(normalized)) {
            return Result.failure(IllegalStateException("This contact is blocked."))
        }

        val now = System.currentTimeMillis()
        val existing = dao.getContact(normalized)
        val name = displayNameHint?.takeIf { it.isNotBlank() } ?: existing?.displayName ?: "Peer ${normalized.takeLast(4)}"
        dao.upsertContact(
            (existing ?: ContactEntity(contactId = normalized, displayName = name, addedAt = now)).copy(
                displayName = name
            )
        )
        dao.approveContactAtomic(normalized, now)

        // If discovered on the same Wi-Fi right now, connect automatically!
        val lanPeer = lanManager.discoveredPeers.value.firstOrNull { it.contactId == normalized }
        if (lanPeer != null) {
            connectToLanPeer(lanPeer, autoApprove = true)
            return Result.success("Connected directly to $name on local Wi-Fi!")
        }
        val host = existing?.peerHost
        val port = existing?.peerPort
        if (!host.isNullOrBlank() && port != null) {
            connectByHostPort(host, port)
        }
        return Result.success("Added $name. Connect on the same Wi-Fi or exchange an Internet P2P Invite code.")
    }

    suspend fun approveIncomingRequest(contactId: String) {
        val now = System.currentTimeMillis()
        dao.approveContactAtomic(contactId, now)
        val localId = cachedLocalContactId ?: return
        val response = P2pWireEnvelope(
            messageId = UUID.randomUUID().toString(),
            type = "CHAT_RESPONSE",
            senderId = localId,
            timestamp = now,
            approved = true
        )
        sendRawFrame(contactId, json.encodeToString(response))
    }

    suspend fun declineIncomingRequest(contactId: String) {
        val now = System.currentTimeMillis()
        val existing = dao.getRelationship(contactId)
        dao.upsertRelationship(
            ContactRelationshipEntity(
                contactId = contactId,
                status = RelationshipStatus.DECLINED.name,
                requestedAt = existing?.requestedAt ?: now,
                updatedAt = now
            )
        )
        val localId = cachedLocalContactId ?: return
        val response = P2pWireEnvelope(
            messageId = UUID.randomUUID().toString(),
            type = "CHAT_RESPONSE",
            senderId = localId,
            timestamp = now,
            approved = false
        )
        sendRawFrame(contactId, json.encodeToString(response))
    }

    suspend fun blockContact(contactId: String, reason: String = "") {
        val contact = dao.getContact(contactId)
        dao.blockContactAtomic(contactId, contact?.displayName ?: contactId, reason, System.currentTimeMillis())
        lanManager.disconnectContact(contactId)
        webRtcManager.closePeer(contactId)
        readySessionPeers.remove(contactId)
    }

    suspend fun unblockContact(contactId: String) {
        dao.removeBlockedContact(contactId)
        dao.approveContactAtomic(contactId, System.currentTimeMillis())
    }

    // --- Messaging (E2EE + Typing + Read Receipts + Offline Queue) ---
    suspend fun sendTextMessage(
        contactId: String,
        body: String,
        replyToMessageId: String? = null,
        replyToPreview: String? = null
    ): Result<MessageStatus> {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("Message is empty"))
        if (dao.isBlocked(contactId)) return Result.failure(IllegalStateException("Contact is blocked"))
        val local = dao.getUserIdentity() ?: return Result.failure(IllegalStateException("No local identity"))

        val now = System.currentTimeMillis()
        val messageId = UUID.randomUUID().toString()
        val isVerified = dao.getVerification(contactId)?.isVerified == true

        val entity = ChatMessageEntity(
            messageId = messageId,
            contactId = contactId,
            isOutgoing = true,
            body = keystoreVault.encryptText(trimmed),
            messageType = "TEXT",
            replyToMessageId = replyToMessageId,
            replyToPreview = replyToPreview?.let { keystoreVault.encryptText(it.take(80)) },
            status = MessageStatus.PENDING.name,
            timestamp = now,
            e2eeVerified = isVerified
        )
        dao.insertMessageIfAbsent(entity)
        dao.updateLastMessage(contactId, keystoreVault.encryptText(trimmed.take(80)), now)

        val payloadJson = json.encodeToString(
            DecryptedChatPayload(
                messageId = messageId,
                body = trimmed,
                timestamp = now,
                replyToMessageId = replyToMessageId,
                replyToPreview = replyToPreview?.take(80)
            )
        )

        if (isPeerConnected(contactId) && e2eeManager.hasSession(contactId)) {
            val sent = encryptAndSendPayload(contactId, messageId, "CHAT", payloadJson, now)
            if (sent) {
                dao.updateMessageStatus(messageId, MessageStatus.SENT.name)
                return Result.success(MessageStatus.SENT)
            }
        }

        // Queue encrypted at rest in local Room DB until peer reconnects directly
        dao.upsertPendingMessage(
            PendingMessageEntity(
                messageId = messageId,
                contactId = contactId,
                payloadJson = keystoreVault.encryptText(payloadJson),
                queuedAt = now
            )
        )
        // Best-effort LAN reconnect if peer address is known
        val peer = dao.getContact(contactId)
        val lanDiscovered = lanManager.discoveredPeers.value.firstOrNull { it.contactId == contactId }
        if (lanDiscovered != null) {
            scope.launch { connectToLanPeer(lanDiscovered, autoApprove = true) }
        } else if (!peer?.peerHost.isNullOrBlank() && peer.peerPort != null) {
            scope.launch { connectByHostPort(peer.peerHost, peer.peerPort) }
        }
        return Result.success(MessageStatus.PENDING)
    }

    fun sendTypingIndicator(contactId: String, isTyping: Boolean) {
        val localId = cachedLocalContactId ?: return
        if (!isPeerConnected(contactId)) return
        val envelope = P2pWireEnvelope(
            messageId = UUID.randomUUID().toString(),
            type = "TYPING",
            senderId = localId,
            timestamp = System.currentTimeMillis(),
            isTyping = isTyping
        )
        sendRawFrame(contactId, json.encodeToString(envelope))
    }

    suspend fun deleteMessage(messageId: String) {
        dao.removePendingMessage(messageId)
        dao.deleteMessage(messageId)
    }

    suspend fun queueFileTransfer(contactId: String, uri: Uri): Result<FileTransferEntity> {
        val result = fileTransferEngine.queueOutgoingFile(contactId, uri)
        result.onSuccess { transfer ->
            val now = System.currentTimeMillis()
            val preview = "File: ${transfer.fileName}"
            dao.insertMessageIfAbsent(
                ChatMessageEntity(
                    messageId = "file_${transfer.transferId}",
                    contactId = contactId,
                    isOutgoing = true,
                    body = keystoreVault.encryptText(preview),
                    messageType = "FILE_META",
                    fileTransferId = transfer.transferId,
                    status = if (isPeerConnected(contactId)) MessageStatus.SENT.name else MessageStatus.PENDING.name,
                    timestamp = now,
                    e2eeVerified = dao.getVerification(contactId)?.isVerified == true
                )
            )
            dao.updateLastMessage(contactId, keystoreVault.encryptText(preview), now)
        }
        return result
    }

    fun pauseTransfer(transferId: String) = fileTransferEngine.pauseTransfer(transferId)
    fun resumeTransfer(transferId: String) = fileTransferEngine.startOrResumeOutgoing(transferId)

    suspend fun markContactVerified(contactId: String) {
        val contact = dao.getContact(contactId) ?: return
        val pubKey = contact.publicIdentityKeyB64 ?: return
        e2eeManager.markContactVerified(contactId, pubKey)
        refreshDiagnostics()
    }

    suspend fun markMessagesAsRead(contactId: String) {
        dao.clearUnread(contactId)
    }

    suspend fun setThemeMode(mode: ThemeMode) = preferences.setThemeMode(mode)
    suspend fun setBackgroundMode(mode: BackgroundMode) = preferences.setBackgroundMode(mode)
    suspend fun setWarnOnKeyChange(enabled: Boolean) = preferences.setWarnOnKeyChange(enabled)

    suspend fun deleteAllLocalData() {
        lanManager.stop()
        webRtcManager.shutdownAll()
        readySessionPeers.clear()
        keystoreVault.clearAll()
        preferences.clearAll()
        PrivateLinkDatabase.closeAndDelete(context)
    }

    fun isPeerConnected(contactId: String): Boolean =
        lanManager.isConnected(contactId) || webRtcManager.isDataChannelOpen(contactId)

    private fun runBlockingHasSessionFallback(contactId: String): Boolean =
        readySessionPeers.contains(contactId)

    private fun sendRawFrame(contactId: String, envelopeJson: String): Boolean {
        if (lanManager.isConnected(contactId) && lanManager.sendFrame(contactId, envelopeJson)) {
            return true
        }
        return webRtcManager.sendText(contactId, envelopeJson)
    }

    private suspend fun sendHandshakeOverLan(peerKey: String, host: String, port: Int) {
        val material = runCatching { e2eeManager.prepareHandshake(peerKey) }.getOrNull() ?: return
        val env = P2pWireEnvelope(
            messageId = UUID.randomUUID().toString(),
            type = "HANDSHAKE",
            senderId = material.contactId,
            timestamp = material.timestamp,
            displayName = material.displayName,
            publicIdentityKeyB64 = material.publicIdentityKeyB64,
            ephemeralPublicKeyB64 = material.ephemeralPublicKeyB64,
            signatureB64 = material.signatureB64,
            listenPort = lanManager.listenPort.value
        )
        lanManager.sendFrameToPeerKey(peerKey, json.encodeToString(env))
    }

    private suspend fun sendHandshakeOverWebRtc(contactId: String) {
        val peerKey = "webrtc:$contactId"
        val material = runCatching { e2eeManager.prepareHandshake(peerKey) }.getOrNull() ?: return
        val env = P2pWireEnvelope(
            messageId = UUID.randomUUID().toString(),
            type = "HANDSHAKE",
            senderId = material.contactId,
            timestamp = material.timestamp,
            displayName = material.displayName,
            publicIdentityKeyB64 = material.publicIdentityKeyB64,
            ephemeralPublicKeyB64 = material.ephemeralPublicKeyB64,
            signatureB64 = material.signatureB64
        )
        webRtcManager.sendText(contactId, json.encodeToString(env))
    }

    private suspend fun encryptAndSendPayload(
        contactId: String,
        messageId: String,
        type: String,
        payloadJson: String,
        timestamp: Long
    ): Boolean {
        val encrypted = e2eeManager.encryptForPeer(contactId, messageId, payloadJson).getOrNull()
            ?: return false
        val localId = cachedLocalContactId ?: return false
        val env = P2pWireEnvelope(
            messageId = messageId,
            type = type,
            senderId = localId,
            timestamp = timestamp,
            ratchetIndex = encrypted.ratchetIndex,
            ivB64 = encrypted.ivB64,
            ciphertextB64 = encrypted.ciphertextB64
        )
        return sendRawFrame(contactId, json.encodeToString(env))
    }

    private suspend fun sendEncryptedFileMeta(
        contactId: String,
        meta: DecryptedFileMetaPayload
    ): Boolean {
        return encryptAndSendPayload(
            contactId = contactId,
            messageId = "fmeta_${meta.transferId}",
            type = "FILE_META",
            payloadJson = json.encodeToString(meta),
            timestamp = System.currentTimeMillis()
        )
    }

    private suspend fun handleIncomingEnvelope(
        rawJson: String,
        lanPeerKey: String?,
        lanHost: String?,
        fromWebRtcContactId: String?
    ) {
        val env = runCatching { json.decodeFromString<P2pWireEnvelope>(rawJson) }.getOrNull() ?: return
        val senderId = env.senderId
        if (!ContactIdGenerator.isValid(senderId)) return
        if (dao.isBlocked(senderId)) return

        when (env.type) {
            "HANDSHAKE" -> {
                val pubKey = env.publicIdentityKeyB64 ?: return
                val ephKey = env.ephemeralPublicKeyB64 ?: return
                val sig = env.signatureB64 ?: return
                val peerKey = lanPeerKey ?: "webrtc:${fromWebRtcContactId ?: senderId}"

                if (lanPeerKey != null) {
                    lanManager.bindPeerContactId(lanPeerKey, senderId)
                }

                val now = System.currentTimeMillis()
                val existing = dao.getContact(senderId)
                val fpHex = runCatching { E2eeCryptoCore.computeFingerprintHex(pubKey) }.getOrNull()
                dao.upsertContact(
                    (existing ?: ContactEntity(
                        contactId = senderId,
                        displayName = env.displayName?.ifBlank { "Peer ${senderId.takeLast(4)}" } ?: "Peer ${senderId.takeLast(4)}",
                        addedAt = now
                    )).copy(
                        displayName = env.displayName?.ifBlank { existing?.displayName ?: senderId } ?: existing?.displayName ?: senderId,
                        publicIdentityKeyB64 = pubKey,
                        keyFingerprintHex = fpHex,
                        peerHost = lanHost ?: existing?.peerHost,
                        peerPort = env.listenPort?.takeIf { it in 1..65535 } ?: existing?.peerPort,
                        isOnlinePresence = true,
                        lastSeenAt = now
                    )
                )
                if (dao.getRelationship(senderId) == null) {
                    dao.approveContactAtomic(senderId, now)
                }

                val hsResult = e2eeManager.completeHandshake(
                    peerKey = peerKey,
                    peerContactId = senderId,
                    peerPublicIdentityKeyB64 = pubKey,
                    peerEphemeralPubB64 = ephKey,
                    handshakeTimestamp = env.timestamp,
                    signatureB64 = sig
                )
                if (hsResult.isSuccess) {
                    readySessionPeers.add(senderId)
                    val (_, keyChanged) = hsResult.getOrThrow()
                    val transport = if (lanPeerKey != null) P2pTransport.LAN else P2pTransport.WEBRTC
                    val phase = if (transport == P2pTransport.LAN) ConnectionPhase.LAN_CONNECTED else ConnectionPhase.WEBRTC_CONNECTED
                    val verification = dao.getVerification(senderId)
                    val e2eeState = when {
                        keyChanged -> E2eeSessionStatus.KEY_CHANGED_WARNING
                        verification?.isVerified == true -> E2eeSessionStatus.VERIFIED
                        else -> E2eeSessionStatus.ESTABLISHED_UNVERIFIED
                    }
                    dao.upsertConnectionState(
                        ConnectionStateEntity(
                            contactId = senderId,
                            phase = phase.name,
                            transport = transport.name,
                            iceGatheringState = "COMPLETE",
                            iceConnectionState = "CONNECTED",
                            dataChannelState = "OPEN",
                            e2eeState = e2eeState.name,
                            lastConnectedAt = now,
                            updatedAt = now
                        )
                    )
                    flushPendingMessages(senderId)
                    fileTransferEngine.resumePendingTransfersForPeer(senderId)
                    refreshDiagnostics()
                }
            }

            "TYPING" -> {
                val isTyping = env.isTyping ?: false
                typingClearJobs.remove(senderId)?.cancel()
                if (isTyping) {
                    _typingPeers.value = _typingPeers.value + senderId
                    typingClearJobs[senderId] = scope.launch {
                        delay(4_000)
                        _typingPeers.value = _typingPeers.value - senderId
                    }
                } else {
                    _typingPeers.value = _typingPeers.value - senderId
                }
            }

            "CHAT" -> {
                val plaintext = e2eeManager.decryptFromPeer(
                    peerContactId = senderId,
                    messageId = env.messageId,
                    ciphertextB64 = env.ciphertextB64,
                    ivB64 = env.ivB64,
                    ratchetIndex = env.ratchetIndex
                ).getOrNull() ?: return

                val payload = runCatching {
                    json.decodeFromString<DecryptedChatPayload>(plaintext)
                }.getOrNull() ?: return

                val inserted = dao.insertMessageIfAbsent(
                    ChatMessageEntity(
                        messageId = payload.messageId,
                        contactId = senderId,
                        isOutgoing = false,
                        body = keystoreVault.encryptText(payload.body),
                        messageType = "TEXT",
                        replyToMessageId = payload.replyToMessageId,
                        replyToPreview = payload.replyToPreview?.let { keystoreVault.encryptText(it) },
                        status = MessageStatus.DELIVERED.name,
                        timestamp = payload.timestamp,
                        deliveredAt = System.currentTimeMillis(),
                        e2eeVerified = dao.getVerification(senderId)?.isVerified == true
                    )
                )
                if (inserted != -1L) {
                    dao.updateLastMessage(senderId, keystoreVault.encryptText(payload.body.take(80)), payload.timestamp)
                    if (_activeChatPeerId.value != senderId) {
                        dao.incrementUnread(senderId)
                    }
                }
                _typingPeers.value = _typingPeers.value - senderId

                val ackType = if (_activeChatPeerId.value == senderId) "ACK_READ" else "ACK_DELIVERED"
                cachedLocalContactId?.let { localId ->
                    val ack = P2pWireEnvelope(
                        messageId = UUID.randomUUID().toString(),
                        type = ackType,
                        senderId = localId,
                        timestamp = System.currentTimeMillis(),
                        referenceMessageId = payload.messageId
                    )
                    sendRawFrame(senderId, json.encodeToString(ack))
                }
            }

            "ACK_DELIVERED" -> {
                val refId = env.referenceMessageId ?: return
                dao.markMessageDelivered(refId, env.timestamp)
            }

            "ACK_READ" -> {
                val refId = env.referenceMessageId ?: return
                dao.markMessageRead(refId, env.timestamp)
            }

            "FILE_META" -> {
                val plaintext = e2eeManager.decryptFromPeer(
                    peerContactId = senderId,
                    messageId = env.messageId,
                    ciphertextB64 = env.ciphertextB64,
                    ivB64 = env.ivB64,
                    ratchetIndex = env.ratchetIndex
                ).getOrNull() ?: return
                val meta = runCatching {
                    json.decodeFromString<DecryptedFileMetaPayload>(plaintext)
                }.getOrNull() ?: return
                fileTransferEngine.handleIncomingFileMeta(senderId, meta)
                val preview = "File: ${meta.fileName}"
                dao.insertMessageIfAbsent(
                    ChatMessageEntity(
                        messageId = "file_${meta.transferId}",
                        contactId = senderId,
                        isOutgoing = false,
                        body = keystoreVault.encryptText(preview),
                        messageType = "FILE_META",
                        fileTransferId = meta.transferId,
                        status = MessageStatus.DELIVERED.name,
                        timestamp = env.timestamp,
                        e2eeVerified = dao.getVerification(senderId)?.isVerified == true
                    )
                )
                dao.updateLastMessage(senderId, keystoreVault.encryptText(preview), env.timestamp)
                if (_activeChatPeerId.value != senderId) {
                    dao.incrementUnread(senderId)
                }
            }

            "FILE_CHUNK" -> {
                fileTransferEngine.handleIncomingFileChunk(env)
            }

            "CHAT_RESPONSE" -> {
                val approved = env.approved ?: return
                val now = System.currentTimeMillis()
                if (approved) {
                    dao.approveContactAtomic(senderId, now)
                } else {
                    dao.upsertRelationship(
                        ContactRelationshipEntity(
                            contactId = senderId,
                            status = RelationshipStatus.DECLINED.name,
                            requestedAt = now,
                            updatedAt = now
                        )
                    )
                }
            }
        }
    }

    private suspend fun flushPendingMessages(contactId: String) {
        if (!isPeerConnected(contactId) || !e2eeManager.hasSession(contactId)) return
        val pendingList = dao.getPendingMessagesForContact(contactId)
        for (pending in pendingList) {
            val plaintextPayload = keystoreVault.decryptText(pending.payloadJson)
            val sent = encryptAndSendPayload(
                contactId = contactId,
                messageId = pending.messageId,
                type = "CHAT",
                payloadJson = plaintextPayload,
                timestamp = System.currentTimeMillis()
            )
            if (sent) {
                dao.removePendingMessage(pending.messageId)
                dao.updateMessageStatus(pending.messageId, MessageStatus.SENT.name)
            } else {
                dao.recordPendingAttempt(pending.messageId, System.currentTimeMillis(), "Channel busy or closed")
                break
            }
        }
    }

    private suspend fun updatePeerOfflineIfUnconnected(contactId: String) {
        if (isPeerConnected(contactId)) return
        readySessionPeers.remove(contactId)
        val now = System.currentTimeMillis()
        dao.updatePresence(contactId, false, now)
        dao.upsertConnectionState(
            ConnectionStateEntity(
                contactId = contactId,
                phase = ConnectionPhase.PEER_OFFLINE.name,
                transport = P2pTransport.NONE.name,
                iceGatheringState = "CLOSED",
                iceConnectionState = "CLOSED",
                dataChannelState = "CLOSED",
                e2eeState = if (e2eeManager.hasSession(contactId)) {
                    E2eeSessionStatus.ESTABLISHED_UNVERIFIED.name
                } else {
                    E2eeSessionStatus.NOT_ESTABLISHED.name
                },
                updatedAt = now
            )
        )
    }

    private fun refreshDiagnostics() {
        val lanCount = lanManager.connectedContactIds.value.size
        val webRtcCount = webRtcManager.peerSnapshots.value.values.count { it.phase.isConnected }
        val phase = when {
            lanCount > 0 -> ConnectionPhase.LAN_CONNECTED
            webRtcCount > 0 -> ConnectionPhase.WEBRTC_CONNECTED
            lanManager.listenPort.value > 0 -> ConnectionPhase.DISCOVERING
            else -> ConnectionPhase.OFFLINE
        }
        _diagnostics.value = _diagnostics.value.copy(
            nsdStatus = lanManager.nsdStatus.value,
            localIpAddress = lanManager.localIp.value,
            localListenPort = lanManager.listenPort.value,
            discoveredLanCount = lanManager.discoveredPeers.value.size,
            connectedLanCount = lanCount,
            connectedWebRtcCount = webRtcCount,
            p2pPhase = phase,
            discoveredPeers = lanManager.discoveredPeers.value
        )
    }
}
