package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ConnectionStateEntity
import com.example.data.local.ContactEntity
import com.example.data.local.ContactRelationshipEntity
import com.example.data.local.VerificationRecordEntity
import com.example.domain.ConnectionPhase
import com.example.domain.MessageStatus
import com.example.domain.RelationshipStatus
import com.example.security.ContactIdGenerator
import com.example.ui.components.ConnectionPhaseBadge
import com.example.ui.components.HonestInfoBanner
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    contact: ContactEntity?,
    contactId: String,
    relationship: ContactRelationshipEntity?,
    connectionState: ConnectionStateEntity?,
    verification: VerificationRecordEntity?,
    messages: List<ChatMessageEntity>,
    onBack: () -> Unit,
    onSendRequestToChat: () -> Unit,
    onAcceptRequest: () -> Unit,
    onDeclineRequest: () -> Unit,
    onBlockContact: () -> Unit,
    onOpenVerification: () -> Unit,
    onRetryP2p: () -> Unit,
    onSendMessage: (body: String, replyToId: String?, replyToPreview: String?) -> Unit,
    onRetryMessage: (String) -> Unit,
    onDeleteMessage: (String) -> Unit,
    onAttachFile: (Uri) -> Unit,
    onToast: (String) -> Unit
) {
    val context = LocalContext.current
    var draft by remember { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var replyTarget by remember { mutableStateOf<ChatMessageEntity?>(null) }
    var attachMenuOpen by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val mediaPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> uri?.let(onAttachFile) }

    val documentPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(onAttachFile) }

    val relStatus = RelationshipStatus.from(relationship?.status)
    val connPhase = ConnectionPhase.entries.firstOrNull { it.name == connectionState?.phase }
        ?: ConnectionPhase.OFFLINE

    val displayedMessages = remember(messages, searchQuery) {
        if (searchQuery.isBlank()) messages
        else messages.filter { it.body.contains(searchQuery, ignoreCase = true) }
    }

    LaunchedEffect(displayedMessages.size) {
        if (displayedMessages.isNotEmpty() && searchQuery.isBlank()) {
            listState.animateScrollToItem(displayedMessages.lastIndex)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                title = {
                    Column {
                        Text(
                            text = contact?.displayName ?: "Contact ${contactId.takeLast(4)}",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = ContactIdGenerator.formatGrouped(contactId),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { searchOpen = !searchOpen }) {
                        Icon(Icons.Rounded.Search, contentDescription = "Search chat")
                    }
                    IconButton(
                        onClick = onOpenVerification,
                        modifier = Modifier.testTag("open_verification_button")
                    ) {
                        Icon(
                            imageVector = if (verification?.keyChangedWarning == true) Icons.Rounded.Warning
                            else Icons.Rounded.Security,
                            contentDescription = "Verify contact identity",
                            tint = when {
                                verification?.keyChangedWarning == true -> MaterialTheme.colorScheme.error
                                verification?.isVerified == true -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
        ) {
            // Honest live P2P status strip
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ConnectionPhaseBadge(phase = connPhase)
                    if (relStatus == RelationshipStatus.APPROVED && connPhase != ConnectionPhase.P2P_CONNECTED) {
                        OutlinedButton(
                            onClick = onRetryP2p,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(36.dp).testTag("retry_p2p_button")
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Retry P2P", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            if (verification?.keyChangedWarning == true) {
                Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                    HonestInfoBanner(
                        title = "Identity Key Changed",
                        body = "This peer's identity key changed. Tap the shield icon to verify Safety Numbers before continuing.",
                        accentColor = MaterialTheme.colorScheme.error,
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        icon = Icons.Rounded.Warning
                    )
                }
            }

            AnimatedVisibility(visible = searchOpen) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search local encrypted history...") },
                    trailingIcon = {
                        IconButton(onClick = { searchQuery = ""; searchOpen = false }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close search")
                        }
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }

            // Relationship gating banner (Request to Chat / Pending / Incoming / Blocked)
            if (relStatus != RelationshipStatus.APPROVED) {
                Box(modifier = Modifier.padding(16.dp)) {
                    when (relStatus) {
                        RelationshipStatus.NONE, RelationshipStatus.DECLINED -> {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                shape = MaterialTheme.shapes.large,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Text(
                                        text = "Start a Private Conversation",
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Text(
                                        text = "Send a chat request through the signaling server. Once accepted, the relationship stays permanently approved on your device.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Button(
                                        onClick = onSendRequestToChat,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(52.dp)
                                            .testTag("request_to_chat_button")
                                    ) {
                                        Text("REQUEST TO CHAT", fontWeight = FontWeight.Bold)
                                    }
                                    OutlinedButton(
                                        onClick = onBlockContact,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Icon(Icons.Rounded.Block, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Block Contact")
                                    }
                                }
                            }
                        }

                        RelationshipStatus.PENDING_OUTGOING -> {
                            HonestInfoBanner(
                                title = "Chat Request Pending",
                                body = if (relationship?.syncedWithServer == true) {
                                    "Waiting for this peer to Accept, Decline, or Block your request."
                                } else {
                                    "Saved locally as pending. Configure your Render server protocol in Connection Diagnostics to deliver this request."
                                }
                            )
                        }

                        RelationshipStatus.PENDING_INCOMING -> {
                            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text("Incoming Chat Request", style = MaterialTheme.typography.titleMedium)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(onClick = onAcceptRequest, modifier = Modifier.weight(1f)) {
                                            Text("Accept")
                                        }
                                        OutlinedButton(onClick = onDeclineRequest, modifier = Modifier.weight(1f)) {
                                            Text("Decline")
                                        }
                                        OutlinedButton(onClick = onBlockContact) {
                                            Text("Block")
                                        }
                                    }
                                }
                            }
                        }

                        RelationshipStatus.BLOCKED -> {
                            HonestInfoBanner(
                                title = "Contact Blocked",
                                body = "Messages and P2P negotiation with this Contact ID are blocked.",
                                accentColor = MaterialTheme.colorScheme.error,
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                icon = Icons.Rounded.Block
                            )
                        }

                        RelationshipStatus.APPROVED -> Unit
                    }
                }
            }

            // Messages List
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (displayedMessages.isEmpty() && relStatus == RelationshipStatus.APPROVED) {
                    item {
                        HonestInfoBanner(
                            title = "Encrypted Local History",
                            body = "Messages are stored in SQLCipher on your device and delivered only over a direct WebRTC DataChannel (no server relay). Pending messages wait safely on your phone until the peer connects.",
                            accentColor = MaterialTheme.colorScheme.primary,
                            containerColor = MaterialTheme.colorScheme.primaryContainer
                        )
                    }
                }
                items(displayedMessages, key = { it.messageId }) { msg ->
                    ChatMessageBubble(
                        message = msg,
                        onReply = { replyTarget = msg },
                        onCopy = {
                            val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cb.setPrimaryClip(ClipData.newPlainText("Message", msg.body))
                            onToast("Message copied")
                        },
                        onRetry = { onRetryMessage(msg.messageId) },
                        onDelete = { onDeleteMessage(msg.messageId) }
                    )
                }
            }

            // Reply preview strip
            AnimatedVisibility(visible = replyTarget != null) {
                replyTarget?.let { target ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.Reply,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = target.body,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = { replyTarget = null }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Cancel reply")
                            }
                        }
                    }
                }
            }

            // Composer (enabled once relationship is APPROVED — queues locally if P2P offline!)
            if (relStatus == RelationshipStatus.APPROVED) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box {
                            IconButton(
                                onClick = { attachMenuOpen = true },
                                modifier = Modifier.testTag("attach_file_button")
                            ) {
                                Icon(Icons.Rounded.AttachFile, contentDescription = "Attach file or media")
                            }
                            DropdownMenu(
                                expanded = attachMenuOpen,
                                onDismissRequest = { attachMenuOpen = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Image or Video") },
                                    leadingIcon = { Icon(Icons.Rounded.Image, contentDescription = null) },
                                    onClick = {
                                        attachMenuOpen = false
                                        mediaPicker.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                                        )
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Audio, PDF, or File") },
                                    leadingIcon = { Icon(Icons.Rounded.AttachFile, contentDescription = null) },
                                    onClick = {
                                        attachMenuOpen = false
                                        documentPicker.launch(arrayOf("*/*"))
                                    }
                                )
                            }
                        }

                        OutlinedTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            placeholder = {
                                Text(
                                    if (connPhase == ConnectionPhase.P2P_CONNECTED) "Direct encrypted message..."
                                    else "Queue locally for P2P delivery..."
                                )
                            },
                            maxLines = 4,
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("chat_message_input")
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        IconButton(
                            onClick = {
                                if (draft.isNotBlank()) {
                                    onSendMessage(
                                        draft,
                                        replyTarget?.messageId,
                                        replyTarget?.body?.take(60)
                                    )
                                    draft = ""
                                    replyTarget = null
                                }
                            },
                            modifier = Modifier.testTag("send_message_button")
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.Send,
                                contentDescription = "Send message",
                                tint = if (draft.isNotBlank()) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatMessageBubble(
    message: ChatMessageEntity,
    onReply: () -> Unit,
    onCopy: () -> Unit,
    onRetry: () -> Unit,
    onDelete: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    val status = MessageStatus.from(message.status)
    val timeText = remember(message.timestamp) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(message.timestamp))
    }

    val bubbleColor = if (message.isOutgoing) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val align = if (message.isOutgoing) Alignment.End else Alignment.Start

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = align
    ) {
        Box {
            Surface(
                color = bubbleColor,
                shape = RoundedCornerShape(
                    topStart = 16.dp,
                    topEnd = 16.dp,
                    bottomStart = if (message.isOutgoing) 16.dp else 4.dp,
                    bottomEnd = if (message.isOutgoing) 4.dp else 16.dp
                ),
                modifier = Modifier
                    .widthIn(max = 300.dp)
                    .combinedClickable(
                        onClick = {
                            if (status == MessageStatus.PENDING || status == MessageStatus.FAILED) {
                                menuOpen = true
                            }
                        },
                        onLongClick = { menuOpen = true }
                    )
                    .testTag("message_bubble_${message.messageId}")
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    if (!message.replyToPreview.isNullOrBlank()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.5f),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
                        ) {
                            Text(
                                text = message.replyToPreview,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(6.dp)
                            )
                        }
                    }
                    Text(
                        text = message.body,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = timeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (message.isOutgoing) {
                            val (icon, tint, label) = when (status) {
                                MessageStatus.PENDING -> Triple(Icons.Rounded.Schedule, MaterialTheme.colorScheme.tertiary, "Queued locally")
                                MessageStatus.SENT -> Triple(Icons.Rounded.Check, MaterialTheme.colorScheme.onSurfaceVariant, "Sent")
                                MessageStatus.DELIVERED -> Triple(Icons.Rounded.DoneAll, MaterialTheme.colorScheme.onSurfaceVariant, "Delivered")
                                MessageStatus.READ -> Triple(Icons.Rounded.DoneAll, MaterialTheme.colorScheme.primary, "Read")
                                MessageStatus.FAILED -> Triple(Icons.Rounded.Warning, MaterialTheme.colorScheme.error, "Failed")
                            }
                            Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(14.dp))
                            if (status == MessageStatus.PENDING) {
                                Text(
                                    text = "Pending",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.tertiary
                                )
                            }
                        }
                    }
                }
            }

            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("Reply") },
                    leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Reply, contentDescription = null) },
                    onClick = { menuOpen = false; onReply() }
                )
                DropdownMenuItem(
                    text = { Text("Copy") },
                    leadingIcon = { Icon(Icons.Rounded.ContentCopy, contentDescription = null) },
                    onClick = { menuOpen = false; onCopy() }
                )
                if (message.isOutgoing && (status == MessageStatus.PENDING || status == MessageStatus.FAILED)) {
                    DropdownMenuItem(
                        text = { Text("Retry P2P Send") },
                        leadingIcon = { Icon(Icons.Rounded.Refresh, contentDescription = null) },
                        onClick = { menuOpen = false; onRetry() }
                    )
                }
                DropdownMenuItem(
                    text = { Text("Delete Locally") },
                    leadingIcon = { Icon(Icons.Rounded.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                    onClick = { menuOpen = false; onDelete() }
                )
            }
        }
    }
}
