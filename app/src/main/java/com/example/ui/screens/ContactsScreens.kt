package com.example.ui.screens

import android.graphics.ImageDecoder
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.data.local.BlockedContactEntity
import com.example.data.local.ContactEntity
import com.example.data.local.ContactRelationshipEntity
import com.example.data.local.VerificationRecordEntity
import com.example.security.QrCodeUtils
import com.example.ui.components.AppIcons
import com.example.ui.components.ContactAvatar
import com.example.ui.components.HonestInfoBanner
import com.example.ui.components.SectionHeader
import com.example.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddContactScreen(
    isBusy: Boolean,
    onAddContact: (String, String?) -> Unit,
    onOpenDiscover: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var contactIdInput by remember { mutableStateOf("") }
    var nameInput by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val qrPhotoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching {
            val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri))
                    .copy(android.graphics.Bitmap.Config.ARGB_8888, false)
            } else {
                @Suppress("DEPRECATION")
                MediaStore.Images.Media.getBitmap(context.contentResolver, uri)
            }
            val raw = QrCodeUtils.decodeQrFromBitmap(bitmap)
            val parsed = raw?.let { QrCodeUtils.parseContactPayload(it) }
            if (parsed != null) {
                contactIdInput = parsed.contactId
                parsed.displayName?.let { nameInput = it }
                errorMsg = null
            } else {
                errorMsg = "No valid PrivateLink QR found in selected image."
            }
        }.onFailure {
            errorMsg = "Could not read selected QR image."
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Add Contact") },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("add_contact_back_button")) {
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
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            HonestInfoBanner(
                title = "Zero-Server Contact Pairing",
                body = "Add a friend's 10-digit ID here, or tap Discover to auto-connect on the same Wi-Fi or exchange an Internet P2P Invite code."
            )
            OutlinedTextField(
                value = contactIdInput,
                onValueChange = { input ->
                    contactIdInput = input.filter { it.isDigit() }.take(10)
                    errorMsg = null
                },
                label = { Text("10-digit Contact ID") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                isError = errorMsg != null,
                supportingText = errorMsg?.let { { Text(it) } },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("contact_id_input")
            )
            OutlinedTextField(
                value = nameInput,
                onValueChange = { if (it.length <= 32) nameInput = it },
                label = { Text("Nickname (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedButton(
                onClick = {
                    qrPhotoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("import_qr_photo_button")
            ) {
                Icon(AppIcons.QrCode, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Import Contact QR Photo")
            }
            Button(
                onClick = {
                    if (contactIdInput.length != 10) {
                        errorMsg = "Enter exactly 10 digits."
                    } else {
                        onAddContact(contactIdInput, nameInput.takeIf { it.isNotBlank() })
                    }
                },
                enabled = !isBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("add_contact_submit_button")
            ) {
                Text("Add & Open Chat")
            }
            OutlinedButton(
                onClick = onOpenDiscover,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(AppIcons.WifiRadar, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Open Wi-Fi / Internet P2P Discover")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IncomingRequestsScreen(
    incoming: List<ContactRelationshipEntity>,
    outgoing: List<ContactRelationshipEntity>,
    allContacts: List<ContactEntity>,
    onAccept: (String) -> Unit,
    onDecline: (String) -> Unit,
    onBlock: (String) -> Unit,
    onOpenChat: (String) -> Unit,
    onBack: () -> Unit
) {
    val contactMap = remember(allContacts) { allContacts.associateBy { it.contactId } }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Chat Requests") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item { SectionHeader("Incoming (${incoming.size})") }
            if (incoming.isEmpty()) {
                item {
                    Text(
                        "No pending incoming requests.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                items(incoming, key = { it.contactId }) { req ->
                    val name = contactMap[req.contactId]?.displayName ?: req.contactId
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ContactAvatar(name, req.contactId, size = 42.dp)
                                Spacer(modifier = Modifier.width(12.dp))
                                Column {
                                    Text(name, fontWeight = FontWeight.SemiBold)
                                    Text(req.contactId, fontFamily = JetBrainsMonoFontFamily, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { onAccept(req.contactId); onOpenChat(req.contactId) }, modifier = Modifier.weight(1f)) {
                                    Text("Accept")
                                }
                                OutlinedButton(onClick = { onDecline(req.contactId) }, modifier = Modifier.weight(1f)) {
                                    Text("Decline")
                                }
                                OutlinedButton(onClick = { onBlock(req.contactId) }) {
                                    Icon(AppIcons.Block, contentDescription = "Block", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }
            item { SectionHeader("Outgoing (${outgoing.size})") }
            items(outgoing, key = { "out_${it.contactId}" }) { req ->
                val name = contactMap[req.contactId]?.displayName ?: req.contactId
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)
                ) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        ContactAvatar(name, req.contactId, size = 40.dp)
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(name, fontWeight = FontWeight.SemiBold)
                            Text("Waiting for peer approval", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlockedContactsScreen(
    blocked: List<BlockedContactEntity>,
    onUnblock: (String) -> Unit,
    onBack: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Blocked Contacts") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (blocked.isEmpty()) {
                item {
                    Text(
                        "No blocked contacts.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                items(blocked, key = { it.contactId }) { item ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ContactAvatar(item.displayName, item.contactId, size = 42.dp)
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.displayName, fontWeight = FontWeight.SemiBold)
                                Text(item.contactId, fontFamily = JetBrainsMonoFontFamily, style = MaterialTheme.typography.bodySmall)
                            }
                            OutlinedButton(onClick = { onUnblock(item.contactId) }) {
                                Text("Unblock")
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactVerificationScreen(
    contact: ContactEntity?,
    verification: VerificationRecordEntity?,
    onVerify: () -> Unit,
    onBack: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Verify Security Number") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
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
            Icon(
                imageVector = if (verification?.keyChangedWarning == true) Icons.Filled.Warning
                else if (verification?.isVerified == true) Icons.Filled.CheckCircle
                else AppIcons.ShieldCheck,
                contentDescription = null,
                tint = if (verification?.keyChangedWarning == true) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(56.dp)
            )
            Text(
                text = contact?.displayName ?: "Peer",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            if (verification?.keyChangedWarning == true) {
                HonestInfoBanner(
                    title = "Identity Key Changed!",
                    body = "This contact's EC P-256 identity key changed since last verification. Confirm the 60-digit number in person before trusting.",
                    accentColor = MaterialTheme.colorScheme.error,
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    icon = Icons.Filled.Warning
                )
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Text(
                    text = verification?.safetyNumber ?: "Connect directly once to complete the EC P-256 handshake and generate the 60-digit Safety Number.",
                    fontFamily = if (verification != null) JetBrainsMonoFontFamily else null,
                    style = if (verification != null) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp)
                )
            }
            Button(
                onClick = onVerify,
                enabled = verification != null && !verification.isVerified,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("mark_verified_button")
            ) {
                Text(if (verification?.isVerified == true) "Verified ✓" else "Mark Safety Number Verified")
            }
        }
    }
}
