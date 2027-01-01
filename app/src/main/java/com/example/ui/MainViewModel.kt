package com.example.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.BackgroundMode
import com.example.data.local.BlockedContactEntity
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ConnectionStateEntity
import com.example.data.local.ContactEntity
import com.example.data.local.ContactRelationshipEntity
import com.example.data.local.FileTransferEntity
import com.example.data.local.ThemeMode
import com.example.data.local.UserIdentityEntity
import com.example.data.local.VerificationRecordEntity
import com.example.domain.DiagnosticsSnapshot
import com.example.domain.PrivateLinkRepository
import com.example.p2p.LanPeerManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainViewModel(val repository: PrivateLinkRepository) : ViewModel() {

    val userIdentity: StateFlow<UserIdentityEntity?> = repository.userIdentity
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val identityLoaded: StateFlow<Boolean> = MutableStateFlow(false).also { flag ->
        viewModelScope.launch {
            repository.userIdentity.collect {
                flag.value = true
            }
        }
    }

    val approvedContacts: StateFlow<List<ContactEntity>> = repository.approvedContacts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allContacts: StateFlow<List<ContactEntity>> = repository.allContacts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val incomingRequests: StateFlow<List<ContactRelationshipEntity>> = repository.incomingRequests
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val outgoingRequests: StateFlow<List<ContactRelationshipEntity>> = repository.outgoingRequests
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val blockedContacts: StateFlow<List<BlockedContactEntity>> = repository.blockedContacts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val fileTransfers: StateFlow<List<FileTransferEntity>> = repository.allTransfers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val connectionStates: StateFlow<List<ConnectionStateEntity>> = repository.connectionStates
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val discoveredLanPeers: StateFlow<List<LanPeerManager.DiscoveredLanPeer>> = repository.discoveredLanPeers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val typingPeers: StateFlow<Set<String>> = repository.typingPeers
    val diagnostics: StateFlow<DiagnosticsSnapshot> = repository.diagnostics

    val themeMode: StateFlow<ThemeMode> = repository.themeMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ThemeMode.DARK)

    val backgroundMode: StateFlow<BackgroundMode> = repository.backgroundMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), BackgroundMode.NORMAL)

    val warnOnKeyChange: StateFlow<Boolean> = repository.warnOnKeyChange
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _generatedOfferCode = MutableStateFlow<String?>(null)
    val generatedOfferCode: StateFlow<String?> = _generatedOfferCode.asStateFlow()

    private val _generatedAnswerCode = MutableStateFlow<String?>(null)
    val generatedAnswerCode: StateFlow<String?> = _generatedAnswerCode.asStateFlow()

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun showMessage(msg: String) {
        _statusMessage.value = msg
    }

    fun clearInviteCodes() {
        _generatedOfferCode.value = null
        _generatedAnswerCode.value = null
    }

    fun createIdentity(displayName: String, onDone: () -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.createIdentity(displayName)
            _isBusy.value = false
            result.onSuccess { onDone() }
                .onFailure { _statusMessage.value = it.message ?: "Failed to create identity" }
        }
    }

    fun updateDisplayName(name: String) {
        viewModelScope.launch {
            repository.updateDisplayName(name)
            _statusMessage.value = "Display name updated"
        }
    }

    fun rotateIdentityKey() {
        viewModelScope.launch {
            val result = repository.rotateIdentityKey()
            _statusMessage.value = result.fold(
                onSuccess = { "Identity key rotated (${it.fingerprintHex.take(8)}...)" },
                onFailure = { it.message ?: "Key rotation failed" }
            )
        }
    }

    fun restartLanScan() {
        repository.restartLanDiscovery()
        _statusMessage.value = "Scanning nearby Wi-Fi devices..."
    }

    fun connectToLanPeer(peer: LanPeerManager.DiscoveredLanPeer, onConnected: (String) -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.connectToLanPeer(peer, autoApprove = true)
            _isBusy.value = false
            res.onSuccess {
                _statusMessage.value = "Connected directly to ${peer.displayName} over Wi-Fi!"
                onConnected(peer.contactId)
            }.onFailure {
                _statusMessage.value = it.message ?: "Direct Wi-Fi connection failed"
            }
        }
    }

    fun connectManualHostPort(host: String, portStr: String) {
        val port = portStr.trim().toIntOrNull()
        if (host.isBlank() || port == null || port !in 1..65535) {
            _statusMessage.value = "Enter a valid IP address and port (1–65535)."
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.connectByHostPort(host, port)
            _isBusy.value = false
            res.onSuccess { _statusMessage.value = "Connected directly to $host:$port!" }
                .onFailure { _statusMessage.value = it.message ?: "Unable to connect to $host:$port" }
        }
    }

    fun generateInternetOfferInvite() {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.createInternetInviteCode()
            _isBusy.value = false
            res.onSuccess {
                _generatedOfferCode.value = it
                _statusMessage.value = "Invite code ready! Share it with your friend."
            }.onFailure {
                _statusMessage.value = it.message ?: "Could not generate WebRTC invite"
            }
        }
    }

    fun acceptInternetOffer(offerCode: String, onPeerReady: (String) -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.acceptInternetInviteCode(offerCode)
            _isBusy.value = false
            res.onSuccess { (contactId, answerCode) ->
                _generatedAnswerCode.value = answerCode
                _statusMessage.value = "Answer code ready! Send it back to finish connecting."
                onPeerReady(contactId)
            }.onFailure {
                _statusMessage.value = it.message ?: "Invalid invite code"
            }
        }
    }

    fun applyInternetAnswer(answerCode: String, onPeerReady: (String) -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.applyInternetAnswerCode(answerCode)
            _isBusy.value = false
            res.onSuccess { contactId ->
                _generatedOfferCode.value = null
                _statusMessage.value = "Direct Internet P2P channel opening!"
                onPeerReady(contactId)
            }.onFailure {
                _statusMessage.value = it.message ?: "Invalid answer code"
            }
        }
    }

    fun addContact(rawId: String, nameHint: String? = null, onAdded: (String) -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.addContactById(rawId, nameHint)
            _isBusy.value = false
            res.onSuccess { msg ->
                _statusMessage.value = msg
                onAdded(rawId.filter { it.isDigit() })
            }.onFailure {
                _statusMessage.value = it.message ?: "Invalid Contact ID"
            }
        }
    }

    fun approveRequest(contactId: String) {
        viewModelScope.launch { repository.approveIncomingRequest(contactId) }
    }

    fun declineRequest(contactId: String) {
        viewModelScope.launch { repository.declineIncomingRequest(contactId) }
    }

    fun blockContact(contactId: String) {
        viewModelScope.launch {
            repository.blockContact(contactId)
            _statusMessage.value = "Contact blocked."
        }
    }

    fun unblockContact(contactId: String) {
        viewModelScope.launch {
            repository.unblockContact(contactId)
            _statusMessage.value = "Contact unblocked."
        }
    }

    fun markVerified(contactId: String) {
        viewModelScope.launch {
            repository.markContactVerified(contactId)
            _statusMessage.value = "Safety number verified!"
        }
    }

    fun sendMessage(
        contactId: String,
        body: String,
        replyToId: String? = null,
        replyToPreview: String? = null
    ) {
        viewModelScope.launch {
            repository.sendTextMessage(contactId, body, replyToId, replyToPreview)
                .onFailure { _statusMessage.value = it.message ?: "Message failed" }
        }
    }

    fun sendTyping(contactId: String, isTyping: Boolean) {
        repository.sendTypingIndicator(contactId, isTyping)
    }

    fun deleteMessage(messageId: String) {
        viewModelScope.launch { repository.deleteMessage(messageId) }
    }

    fun queueFileTransfer(contactId: String, uri: Uri) {
        viewModelScope.launch {
            repository.queueFileTransfer(contactId, uri)
                .onSuccess { _statusMessage.value = "Sending ${it.fileName} directly (E2EE)..." }
                .onFailure { _statusMessage.value = it.message ?: "File transfer failed" }
        }
    }

    fun pauseTransfer(id: String) = repository.pauseTransfer(id)
    fun resumeTransfer(id: String) = repository.resumeTransfer(id)

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { repository.setThemeMode(mode) }
    }

    fun setBackgroundMode(mode: BackgroundMode) {
        viewModelScope.launch { repository.setBackgroundMode(mode) }
    }

    fun setWarnOnKeyChange(enabled: Boolean) {
        viewModelScope.launch { repository.setWarnOnKeyChange(enabled) }
    }

    fun deleteAllData(onDone: () -> Unit) {
        viewModelScope.launch {
            repository.deleteAllLocalData()
            onDone()
        }
    }

    fun setActiveChatPeer(contactId: String?) = repository.setActiveChatPeer(contactId)
    fun observeContact(id: String): Flow<ContactEntity?> = repository.observeContact(id)
    fun observeConnectionState(id: String): Flow<ConnectionStateEntity?> = repository.observeConnectionState(id)
    fun observeVerification(id: String): Flow<VerificationRecordEntity?> = repository.observeVerification(id)
    fun observeMessages(id: String): Flow<List<ChatMessageEntity>> = repository.observeMessages(id)

    class Factory(private val repository: PrivateLinkRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainViewModel(repository) as T
        }
    }
}
