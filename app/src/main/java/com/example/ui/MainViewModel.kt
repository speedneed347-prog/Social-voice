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
import com.example.network.ServerProtocolConfig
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

    val allRelationships: StateFlow<List<ContactRelationshipEntity>> = repository.allRelationships
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val incomingRequests: StateFlow<List<ContactRelationshipEntity>> = repository.incomingRequests
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val outgoingRequests: StateFlow<List<ContactRelationshipEntity>> = repository.outgoingRequests
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val blockedContacts: StateFlow<List<BlockedContactEntity>> = repository.blockedContacts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val fileTransfers: StateFlow<List<FileTransferEntity>> = repository.fileTransfers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val connectionStates: StateFlow<List<ConnectionStateEntity>> = repository.connectionStates
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val diagnostics: StateFlow<DiagnosticsSnapshot> = repository.diagnostics

    val protocolConfig: StateFlow<ServerProtocolConfig> = repository.protocolConfig

    val themeMode: StateFlow<ThemeMode> = repository.preferences.themeMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ThemeMode.DARK)

    val backgroundMode: StateFlow<BackgroundMode> = repository.preferences.backgroundMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), BackgroundMode.NORMAL)

    val warnOnKeyChange: StateFlow<Boolean> = repository.preferences.warnOnKeyChange
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _exportedBackupJson = MutableStateFlow<String?>(null)
    val exportedBackupJson: StateFlow<String?> = _exportedBackupJson.asStateFlow()

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun showMessage(message: String) {
        _statusMessage.value = message
    }

    fun clearExportedBackup() {
        _exportedBackupJson.value = null
    }

    fun createIdentity(displayName: String, onDone: () -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.createLocalIdentity(displayName)
            _isBusy.value = false
            result.onSuccess { onDone() }
                .onFailure { _statusMessage.value = it.message ?: "Failed to create identity" }
        }
    }

    fun updateDisplayName(name: String) {
        viewModelScope.launch {
            repository.updateDisplayName(name)
            _statusMessage.value = "Display name updated locally"
        }
    }

    fun addContact(
        rawId: String,
        optionalName: String? = null,
        optionalFingerprint: String? = null,
        onFound: (String) -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.addOrLookupContact(rawId, optionalName, optionalFingerprint)
            _isBusy.value = false
            result.onSuccess { contact -> onFound(contact.contactId) }
                .onFailure { _statusMessage.value = it.message ?: "Invalid Contact ID" }
        }
    }

    fun sendChatRequest(contactId: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.sendChatRequest(contactId)
            _isBusy.value = false
            _statusMessage.value = result.getOrElse { it.message ?: "Request failed" }
        }
    }

    fun respondToRequest(contactId: String, accept: Boolean) {
        viewModelScope.launch {
            repository.respondToIncomingRequest(contactId, accept)
            _statusMessage.value = if (accept) {
                "Contact approved. Establishing secure P2P session when signaling is ready."
            } else {
                "Chat request declined."
            }
        }
    }

    fun blockContact(contactId: String, reason: String = "Blocked by user") {
        viewModelScope.launch {
            repository.blockContact(contactId, reason)
            _statusMessage.value = "Contact blocked and P2P channel closed."
        }
    }

    fun unblockContact(contactId: String) {
        viewModelScope.launch {
            repository.unblockContact(contactId)
            _statusMessage.value = "Contact unblocked."
        }
    }

    fun setContactVerified(contactId: String, verified: Boolean) {
        viewModelScope.launch {
            repository.setContactVerified(contactId, verified)
            _statusMessage.value = if (verified) "Identity marked as Verified." else "Verification reset."
        }
    }

    fun sendMessage(
        contactId: String,
        body: String,
        replyToId: String? = null,
        replyToPreview: String? = null
    ) {
        viewModelScope.launch {
            val result = repository.sendMessage(contactId, body, replyToId, replyToPreview)
            result.onFailure { _statusMessage.value = it.message ?: "Failed to queue message" }
        }
    }

    fun retryMessage(messageId: String) {
        viewModelScope.launch { repository.retryPendingMessage(messageId) }
    }

    fun deleteMessage(messageId: String) {
        viewModelScope.launch { repository.deleteLocalMessage(messageId) }
    }

    fun queueFileTransfer(contactId: String, uri: Uri) {
        viewModelScope.launch {
            val result = repository.queueFileTransfer(contactId, uri)
            result.onSuccess {
                _statusMessage.value = "Queued ${it.fileName} for direct P2P encrypted transfer."
            }.onFailure {
                _statusMessage.value = it.message ?: "Failed to prepare file transfer"
            }
        }
    }

    fun pauseTransfer(transferId: String) {
        repository.fileTransferEngine.pauseTransfer(transferId)
    }

    fun resumeTransfer(transferId: String) {
        repository.fileTransferEngine.startOrResumeOutgoing(transferId)
    }

    fun initiateP2p(contactId: String) {
        viewModelScope.launch {
            val result = repository.initiateP2pConnection(contactId)
            result.onFailure { _statusMessage.value = it.message ?: "Unable to start P2P connection" }
        }
    }

    fun checkServerHealth() {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.checkSignalingHealth(maxAttempts = 4)
            _isBusy.value = false
            _statusMessage.value = res.detail
        }
    }

    fun reconnectSignaling() {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.reconnectSignaling()
            _isBusy.value = false
            _statusMessage.value = result.fold(
                onSuccess = { "Connected to signaling WebSocket." },
                onFailure = { it.message ?: "Signaling connection failed" }
            )
        }
    }

    fun saveProtocolConfig(config: ServerProtocolConfig) {
        viewModelScope.launch {
            repository.saveServerProtocolConfig(config)
            _statusMessage.value = "Server protocol contract saved."
        }
    }

    fun rotatePreKeys() {
        viewModelScope.launch {
            val result = repository.rotatePreKeys()
            _statusMessage.value = result.fold(
                onSuccess = { "Rotated signed & one-time pre-keys (ID #$it)." },
                onFailure = { it.message ?: "Key rotation failed" }
            )
        }
    }

    fun exportBackup(passphrase: String) {
        viewModelScope.launch {
            if (passphrase.length < 8) {
                _statusMessage.value = "Use at least 8 characters for backup encryption."
                return@launch
            }
            val chars = passphrase.toCharArray()
            val result = repository.exportEncryptedBackup(chars)
            chars.fill('\u0000')
            result.onSuccess { _exportedBackupJson.value = it }
                .onFailure { _statusMessage.value = it.message ?: "Backup export failed" }
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { repository.setThemeMode(mode) }
    }

    fun setBackgroundMode(mode: BackgroundMode) {
        viewModelScope.launch { repository.setBackgroundMode(mode) }
    }

    fun setWarnOnKeyChange(enabled: Boolean) {
        viewModelScope.launch { repository.preferences.setWarnOnKeyChange(enabled) }
    }

    fun wipeAllData(onDone: () -> Unit) {
        viewModelScope.launch {
            repository.wipeAllLocalData()
            onDone()
        }
    }

    fun observeContact(id: String): Flow<ContactEntity?> = repository.observeContact(id)
    fun observeRelationship(id: String): Flow<ContactRelationshipEntity?> = repository.observeRelationship(id)
    fun observeConnectionState(id: String): Flow<ConnectionStateEntity?> = repository.observeConnectionState(id)
    fun observeVerification(id: String): Flow<VerificationRecordEntity?> = repository.observeVerification(id)
    fun observeMessages(id: String): Flow<List<ChatMessageEntity>> = repository.observeMessages(id)
    fun searchMessages(id: String, query: String): Flow<List<ChatMessageEntity>> =
        repository.searchMessages(id, query)

    fun setActiveChatContact(id: String?) = repository.setActiveChatContact(id)
    fun formatSafetyNumber(raw: String): String = repository.formatSafetyNumber(raw)

    class Factory(private val repository: PrivateLinkRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainViewModel(repository) as T
        }
    }
}
