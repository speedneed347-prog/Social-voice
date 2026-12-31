package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderShared
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Troubleshoot
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.local.ConnectionStateEntity
import com.example.data.local.ContactEntity
import com.example.data.local.UserIdentityEntity
import com.example.domain.ConnectionPhase
import com.example.domain.DiagnosticsSnapshot
import com.example.security.ContactIdGenerator
import com.example.security.QrCodeUtils
import com.example.ui.components.ConnectionPhaseBadge
import com.example.ui.components.ContactAvatar
import com.example.ui.components.HonestInfoBanner
import com.example.ui.components.MonoContactIdText
import com.example.ui.components.QrCodeImage
import com.example.ui.components.SectionHeader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeChatListScreen(
    contacts: List<ContactEntity>,
    connectionStates: List<ConnectionStateEntity>,
    diagnostics: DiagnosticsSnapshot,
    incomingRequestCount: Int,
    onOpenChat: (String) -> Unit,
    onAddContact: () -> Unit,
    onOpenRequests: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenMyId: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    val stateMap = remember(connectionStates) { connectionStates.associateBy { it.contactId } }
    val filtered = remember(contacts, searchQuery) {
        if (searchQuery.isBlank()) contacts
        else contacts.filter {
            it.displayName.contains(searchQuery, ignoreCase = true) ||
                it.contactId.contains(searchQuery)
        }
    }

    val previewPainter = if (LocalInspectionMode.current) {
        painterResource(R.drawable.img_empty_chats_1798740883426)
    } else null

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = {
                    Column {
                        Text("PrivateLink", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            text = "Direct P2P · No Relay",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = onOpenRequests,
                        modifier = Modifier.testTag("open_requests_button")
                    ) {
                        Box {
                            Icon(Icons.Rounded.PersonAdd, contentDescription = "Incoming requests")
                            if (incomingRequestCount > 0) {
                                Badge(modifier = Modifier.align(Alignment.TopEnd)) {
                                    Text(incomingRequestCount.toString())
                                }
                            }
                        }
                    }
                    IconButton(
                        onClick = onOpenMyId,
                        modifier = Modifier.testTag("open_my_id_button")
                    ) {
                        Icon(Icons.Rounded.QrCode2, contentDescription = "My Contact ID")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onAddContact,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("fab_add_contact")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Add Contact")
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ConnectionPhaseBadge(phase = diagnostics.p2pPhase)
                    Surface(
                        onClick = onOpenDiagnostics,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = CircleShape,
                        modifier = Modifier.testTag("diagnostics_chip_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Troubleshoot,
                                contentDescription = "Diagnostics",
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                "Diagnostics",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            if (!diagnostics.isProtocolConfigured) {
                item {
                    HonestInfoBanner(
                        title = "Signaling Server Protocol Needed",
                        body = "PrivateLink never invents server endpoints. Enter your Render server's exact WSS & HTTP routes in Connection Diagnostics to connect peers.",
                        action = {
                            OutlinedButton(
                                onClick = onOpenDiagnostics,
                                modifier = Modifier.testTag("banner_configure_server_button")
                            ) {
                                Text("Configure Server Protocol")
                            }
                        }
                    )
                }
            }

            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search approved contacts or 10-digit ID") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("home_search_input")
                )
            }

            if (filtered.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            AsyncImage(
                                model = R.drawable.img_empty_chats_1798740883426,
                                contentDescription = "No approved chats yet",
                                placeholder = previewPainter,
                                error = previewPainter,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth(0.75f)
                                    .aspectRatio(4f / 3f)
                                    .clip(MaterialTheme.shapes.medium)
                            )
                            Text(
                                text = "No approved contacts yet",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "Add a peer using their 10-digit Contact ID or QR code, then tap REQUEST TO CHAT.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = onAddContact,
                                modifier = Modifier.testTag("empty_add_contact_button")
                            ) {
                                Icon(Icons.Rounded.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Add Contact")
                            }
                        }
                    }
                }
            } else {
                item { SectionHeader("Approved Contacts (${filtered.size})") }
                items(filtered, key = { it.contactId }) { contact ->
                    val conn = stateMap[contact.contactId]
                    val phase = ConnectionPhase.entries.firstOrNull { it.name == conn?.phase }
                        ?: ConnectionPhase.OFFLINE
                    ContactChatRow(
                        contact = contact,
                        phase = phase,
                        onClick = { onOpenChat(contact.contactId) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ContactChatRow(
    contact: ContactEntity,
    phase: ConnectionPhase,
    onClick: () -> Unit
) {
    val timeLabel = remember(contact.lastMessageAt) {
        if (contact.lastMessageAt > 0L) {
            SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(contact.lastMessageAt))
        } else ""
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("contact_row_${contact.contactId}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ContactAvatar(
                displayName = contact.displayName,
                contactId = contact.contactId,
                online = contact.isOnlinePresence,
                p2pConnected = phase == ConnectionPhase.P2P_CONNECTED
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = contact.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (timeLabel.isNotBlank()) {
                        Text(
                            text = timeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Text(
                    text = contact.lastMessagePreview.ifBlank { ContactIdGenerator.formatGrouped(contact.contactId) },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ConnectionPhaseBadge(phase = phase)
                    if (contact.unreadCount > 0) {
                        Badge { Text(contact.unreadCount.toString()) }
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
    var draftName by remember(identity?.displayName) { mutableStateOf(identity?.displayName ?: "") }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = { Text("My Profile", style = MaterialTheme.typography.headlineSmall) }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (identity != null) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ContactAvatar(
                                displayName = identity.displayName,
                                contactId = identity.contactId,
                                size = 56.dp
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(identity.displayName, style = MaterialTheme.typography.titleLarge)
                                Text(
                                    text = ContactIdGenerator.formatGrouped(identity.contactId),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            IconButton(
                                onClick = { editing = !editing },
                                modifier = Modifier.testTag("edit_profile_name_button")
                            ) {
                                Icon(Icons.Rounded.Edit, contentDescription = "Edit display name")
                            }
                        }

                        if (editing) {
                            OutlinedTextField(
                                value = draftName,
                                onValueChange = { draftName = it.take(40) },
                                label = { Text("Display Name") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                onClick = {
                                    onUpdateDisplayName(draftName)
                                    editing = false
                                },
                                modifier = Modifier.align(Alignment.End)
                            ) {
                                Text("Save")
                            }
                        }

                        Text(
                            text = "Key Fingerprint: ${identity.keyFingerprintHex.chunked(4).joinToString(" ")}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            SectionHeader("Identity & Security")
            ProfileMenuRow(Icons.Rounded.Badge, "My Contact ID & QR Code", "Share your 10-digit ID securely", onOpenMyId, "menu_my_id")
            ProfileMenuRow(Icons.Rounded.Block, "Blocked Contacts", "Manage blocked peer IDs", onOpenBlocked, "menu_blocked")
            ProfileMenuRow(Icons.Rounded.FolderShared, "File Transfers", "Active, paused, and verified P2P files", onOpenTransfers, "menu_transfers")
            ProfileMenuRow(Icons.Rounded.Troubleshoot, "Connection Diagnostics", "Render server health, ICE & protocol config", onOpenDiagnostics, "menu_diagnostics")
            ProfileMenuRow(Icons.Rounded.Settings, "Privacy & Security Settings", "Themes, Always Connected mode, backup, keys", onOpenSettings, "menu_settings")
        }
    }
}

@Composable
private fun ProfileMenuRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    testTag: String
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MyContactIdScreen(
    identity: UserIdentityEntity?,
    onBack: () -> Unit,
    onCopied: (String) -> Unit
) {
    val context = LocalContext.current
    val qrPayload = remember(identity) {
        identity?.let {
            QrCodeUtils.encodeContactPayload(it.contactId, it.displayName, it.keyFingerprintHex)
        } ?: ""
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = { Text("My Contact ID") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            if (identity != null) {
                QrCodeImage(
                    content = qrPayload,
                    size = 240.dp,
                    contentDescription = "QR code for Contact ID ${identity.contactId}"
                )
                MonoContactIdText(contactId = identity.contactId)
                Text(
                    text = "Formatted: ${ContactIdGenerator.formatGrouped(identity.contactId)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = {
                            val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cb.setPrimaryClip(ClipData.newPlainText("PrivateLink Contact ID", identity.contactId))
                            onCopied("Contact ID copied")
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("copy_contact_id_button")
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Copy ID")
                    }
                    OutlinedButton(
                        onClick = {
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(
                                    Intent.EXTRA_TEXT,
                                    "Connect with me on PrivateLink.\nContact ID: ${identity.contactId}\nKey Fingerprint: ${identity.keyFingerprintHex.take(16)}"
                                )
                            }
                            context.startActivity(Intent.createChooser(share, "Share Contact ID"))
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("share_contact_id_button")
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Share")
                    }
                }

                HonestInfoBanner(
                    title = "Not Proof of Identity",
                    body = "Your 10-digit ID is a random identifier, not a phone number. Only your public identity key is registered on the signaling directory — private keys never leave this device.",
                    icon = Icons.Rounded.Lock,
                    accentColor = MaterialTheme.colorScheme.primary,
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                )
            }
        }
    }
}
