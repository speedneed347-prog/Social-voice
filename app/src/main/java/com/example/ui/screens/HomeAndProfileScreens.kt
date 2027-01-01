package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.ConnectionStateEntity
import com.example.data.local.ContactEntity
import com.example.data.local.UserIdentityEntity
import com.example.domain.ConnectionPhase
import com.example.domain.DiagnosticsSnapshot
import com.example.security.QrCodeUtils
import com.example.ui.components.AppIcons
import com.example.ui.components.ConnectionPhaseBadge
import com.example.ui.components.ContactAvatar
import com.example.ui.components.MonoContactIdText
import com.example.ui.components.QrCodeImage
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeChatListScreen(
    contacts: List<ContactEntity>,
    connectionStates: List<ConnectionStateEntity>,
    typingPeers: Set<String>,
    diagnostics: DiagnosticsSnapshot,
    incomingRequestCount: Int,
    onOpenChat: (String) -> Unit,
    onOpenDiscover: () -> Unit,
    onAddContact: () -> Unit,
    onOpenRequests: () -> Unit,
    onOpenMyId: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var searchVisible by remember { mutableStateOf(false) }
    val connMap = remember(connectionStates) { connectionStates.associateBy { it.contactId } }
    val filtered = remember(contacts, searchQuery) {
        if (searchQuery.isBlank()) contacts
        else contacts.filter {
            it.displayName.contains(searchQuery, ignoreCase = true) ||
                it.contactId.contains(searchQuery)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("PrivateLink", fontWeight = FontWeight.Bold)
                        Text(
                            text = when {
                                diagnostics.connectedLanCount + diagnostics.connectedWebRtcCount > 0 ->
                                    "${diagnostics.connectedLanCount + diagnostics.connectedWebRtcCount} connected directly · Zero server"
                                diagnostics.discoveredLanCount > 0 ->
                                    "${diagnostics.discoveredLanCount} nearby on Wi-Fi"
                                else -> "Serverless P2P · E2EE"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { searchVisible = !searchVisible },
                        modifier = Modifier.testTag("toggle_search_button")
                    ) {
                        Icon(Icons.Filled.Search, contentDescription = "Search chats")
                    }
                    IconButton(
                        onClick = onOpenMyId,
                        modifier = Modifier.testTag("open_my_qr_button")
                    ) {
                        Icon(AppIcons.QrCode, contentDescription = "My Contact ID QR")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onAddContact,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("fab_new_chat")
            ) {
                Icon(Icons.Filled.Add, contentDescription = "New Chat")
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (searchVisible) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search name or 10-digit ID") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .testTag("chat_list_search_input")
                )
            }

            // Compact live P2P status bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenDiscover)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                ConnectionPhaseBadge(diagnostics.p2pPhase)
                if (incomingRequestCount > 0) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.clickable(onClick = onOpenRequests)
                    ) {
                        Text(
                            text = "$incomingRequestCount Request${if (incomingRequestCount > 1) "s" else ""}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                } else {
                    Text(
                        text = if (diagnostics.discoveredLanCount > 0) "Tap to connect" else "Discover →",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Image(
                            painter = painterResource(id = R.drawable.img_empty_chats_1798740883426),
                            contentDescription = "No direct chats yet",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(160.dp)
                                .clip(RoundedCornerShape(24.dp))
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            "No serverless chats yet",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "Open Discover to auto-connect on the same Wi-Fi, or exchange a serverless P2P Invite code over the internet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(
                            onClick = onOpenDiscover,
                            modifier = Modifier.testTag("empty_discover_button")
                        ) {
                            Icon(AppIcons.WifiRadar, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Discover Nearby Peers")
                        }
                    }
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(filtered, key = { it.contactId }) { contact ->
                        val conn = connMap[contact.contactId]
                        val phase = ConnectionPhase.entries.firstOrNull { it.name == conn?.phase }
                            ?: ConnectionPhase.OFFLINE
                        val isConnected = phase.isConnected
                        val isTyping = typingPeers.contains(contact.contactId)
                        WhatsAppChatRow(
                            contact = contact,
                            isConnected = isConnected,
                            transportLabel = conn?.transport ?: "NONE",
                            isTyping = isTyping,
                            onClick = { onOpenChat(contact.contactId) }
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 76.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WhatsAppChatRow(
    contact: ContactEntity,
    isConnected: Boolean,
    transportLabel: String,
    isTyping: Boolean,
    onClick: () -> Unit
) {
    val timeText = remember(contact.lastMessageAt) {
        if (contact.lastMessageAt > 0L) {
            SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(contact.lastMessageAt))
        } else ""
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("chat_row_${contact.contactId}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ContactAvatar(
            displayName = contact.displayName,
            contactId = contact.contactId,
            size = 50.dp,
            online = contact.isOnlinePresence,
            p2pConnected = isConnected
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = contact.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (timeText.isNotEmpty()) {
                    Text(
                        text = timeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (contact.unreadCount > 0) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.height(3.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when {
                        isTyping -> "typing..."
                        contact.lastMessagePreview.isNotBlank() -> contact.lastMessagePreview
                        isConnected -> "Connected via $transportLabel · Encrypted"
                        else -> "ID ${contact.contactId} · Tap to chat"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    fontStyle = if (isTyping) FontStyle.Italic else FontStyle.Normal,
                    color = if (isTyping) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (contact.unreadCount > 0) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (contact.unreadCount > 99) "99+" else contact.unreadCount.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    identity: UserIdentityEntity?,
    onUpdateDisplayName: (String) -> Unit,
    onOpenMyId: () -> Unit,
    onOpenBlocked: () -> Unit,
    onOpenTransfers: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenSettings: () -> Unit
) {
    var editing by remember { mutableStateOf(false) }
    var nameDraft by remember(identity?.displayName) { mutableStateOf(identity?.displayName ?: "") }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Profile", fontWeight = FontWeight.Bold) })
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ContactAvatar(
                                displayName = identity?.displayName ?: "P",
                                contactId = identity?.contactId ?: "0000000000",
                                size = 58.dp,
                                p2pConnected = true
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                if (editing) {
                                    OutlinedTextField(
                                        value = nameDraft,
                                        onValueChange = { if (it.length <= 32) nameDraft = it },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                } else {
                                    Text(
                                        text = identity?.displayName ?: "PrivateLink User",
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "ID: ${identity?.contactId ?: "----------"}",
                                        fontFamily = JetBrainsMonoFontFamily,
                                        color = MaterialTheme.colorScheme.primary,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    if (editing) {
                                        onUpdateDisplayName(nameDraft)
                                        editing = false
                                    } else {
                                        editing = true
                                    }
                                },
                                modifier = Modifier.testTag("edit_name_button")
                            ) {
                                Icon(Icons.Filled.Edit, contentDescription = "Edit display name")
                            }
                        }
                    }
                }
            }

            item { ProfileMenuRow(AppIcons.QrCode, "My Contact ID & QR", "Share your ID or direct IP", onOpenMyId) }
            item { ProfileMenuRow(AppIcons.WifiRadar, "P2P Network Diagnostics", "LAN mDNS, local port & STUN status", onOpenDiagnostics) }
            item { ProfileMenuRow(AppIcons.Folder, "File Transfers", "View encrypted direct P2P files", onOpenTransfers) }
            item { ProfileMenuRow(AppIcons.Block, "Blocked Contacts", "Manage blocked peer IDs", onOpenBlocked) }
            item { ProfileMenuRow(Icons.Filled.Settings, "Privacy & Security", "Keys, theme, background mode & wipe", onOpenSettings) }
        }
    }
}

@Composable
private fun ProfileMenuRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyLarge)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MyContactIdScreen(
    identity: UserIdentityEntity?,
    diagnostics: DiagnosticsSnapshot,
    onBack: () -> Unit,
    onCopied: (String) -> Unit
) {
    val context = LocalContext.current
    val qrPayload = remember(identity) {
        if (identity == null) ""
        else QrCodeUtils.encodeContactPayload(identity.contactId, identity.displayName, identity.keyFingerprintHex)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("My Contact ID & QR") },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("my_id_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (identity != null) {
                QrCodeImage(content = qrPayload, size = 230.dp, contentDescription = "My PrivateLink QR")
                MonoContactIdText(identity.contactId)
                Text(
                    text = "Key FP: ${identity.keyFingerprintHex}",
                    fontFamily = JetBrainsMonoFontFamily,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (diagnostics.localIpAddress != null && diagnostics.localListenPort > 0) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = "Direct Wi-Fi Address: ${diagnostics.localIpAddress}:${diagnostics.localListenPort}",
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("PrivateLink ID", identity.contactId))
                            onCopied("Contact ID copied!")
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(AppIcons.Copy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Copy ID")
                    }
                    Button(
                        onClick = {
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(
                                    Intent.EXTRA_TEXT,
                                    "Add me on serverless PrivateLink!\nID: ${identity.contactId}\nDirect IP: ${diagnostics.localIpAddress ?: "n/a"}:${diagnostics.localListenPort}"
                                )
                            }
                            context.startActivity(Intent.createChooser(intent, "Share PrivateLink ID"))
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Share")
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        "Private keys never leave this device.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
