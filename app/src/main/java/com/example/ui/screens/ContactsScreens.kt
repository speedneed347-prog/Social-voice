package com.example.ui.screens

import android.graphics.ImageDecoder
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ImageSearch
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.material3.TopAppBarDefaults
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
import com.example.security.ContactIdGenerator
import com.example.security.QrCodeUtils
import com.example.ui.components.ContactAvatar
import com.example.ui.components.HonestInfoBanner
import com.example.ui.components.QrCodeImage
import com.example.ui.components.SectionHeader
import com.example.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddContactScreen(
    isBusy: Boolean,
    onAddAndOpenChat: (id: String, name: String?, fingerprint: String?) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var rawId by remember { mutableStateOf("") }
    var nickname by remember { mutableStateOf("") }
    var scannedFingerprint by remember { mutableStateOf<String?>(null) }
    var localError by remember { mutableStateOf<String?>(null) }

    // Zero-permission Android Photo Picker to decode a saved QR image
    val qrPhotoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            val bitmap = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val src = ImageDecoder.createSource(context.contentResolver, uri)
                    ImageDecoder.decodeBitmap(src) { decoder, _, _ ->
                        decoder.isMutableRequired = true
                    }
                } else {
                    @Suppress("DEPRECATION")
                    MediaStore.Images.Media.getBitmap(context.contentResolver, uri)
                }
            }.getOrNull()
            val decoded = bitmap?.let { QrCodeUtils.decodeQrFromBitmap(it) }
            val parsed = decoded?.let { QrCodeUtils.parseContactPayload(it) }
            if (parsed != null) {
                rawId = parsed.contactId
                if (!parsed.displayName.isNullOrBlank()) nickname = parsed.displayName
                scannedFingerprint = parsed.fingerprint
                localError = null
            } else {
                localError = "No valid PrivateLink QR code found in that image."
            }
        }
    }

    val isValid = ContactIdGenerator.isValid(rawId)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = { Text("Add Contact") },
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
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Enter a peer's 10-digit Contact ID or import their QR code image to open a conversation and send a chat request.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedTextField(
                value = rawId,
                onValueChange = { input ->
                    rawId = ContactIdGenerator.normalize(input)
                    localError = null
                },
                label = { Text("10-Digit Contact ID") },
                placeholder = { Text("5839201746") },
                singleLine = true,
                isError = localError != null || (rawId.isNotEmpty() && !isValid),
                supportingText = {
                    Text(
                        localError ?: if (rawId.isNotEmpty() && !isValid) {
                            "${rawId.length}/10 digits entered"
                        } else {
                            "Exact 10 digits required"
                        }
                    )
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                textStyle = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("add_contact_id_input")
            )

            OutlinedTextField(
                value = nickname,
                onValueChange = { nickname = it.take(40) },
                label = { Text("Local Nickname (Optional)") },
                placeholder = { Text("Only stored on your device") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("add_contact_name_input")
            )

            OutlinedButton(
                onClick = {
                    qrPhotoPicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("import_qr_image_button")
            ) {
                Icon(Icons.Rounded.ImageSearch, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Scan QR from Photo")
            }

            if (scannedFingerprint != null) {
                HonestInfoBanner(
                    title = "QR Fingerprint Captured",
                    body = "Fingerprint: ${scannedFingerprint!!.take(24)}... Verify after session handshake.",
                    accentColor = MaterialTheme.colorScheme.primary,
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    icon = Icons.Rounded.QrCodeScanner
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Button(
                onClick = {
                    if (!isValid) {
                        localError = "Enter exactly 10 digits."
                    } else {
                        onAddAndOpenChat(rawId, nickname.ifBlank { null }, scannedFingerprint)
                    }
                },
                enabled = isValid && !isBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("find_contact_button")
            ) {
                Icon(Icons.Rounded.PersonAdd, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Find & Open Conversation")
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
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = { Text("Contact Requests") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { SectionHeader("Incoming Requests (${incoming.size})") }
            if (incoming.isEmpty()) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                        Text(
                            text = "No pending incoming chat requests.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(18.dp)
                        )
                    }
                }
            } else {
                items(incoming, key = { it.contactId }) { req ->
                    val name = contactMap[req.contactId]?.displayName ?: "Contact ${req.contactId.takeLast(4)}"
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                ContactAvatar(name, req.contactId)
                                Column {
                                    Text(name, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        ContactIdGenerator.formatGrouped(req.contactId),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { onAccept(req.contactId) },
                                    modifier = Modifier.weight(1f).testTag("accept_req_${req.contactId}")
                                ) {
                                    Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Accept")
                                }
                                OutlinedButton(
                                    onClick = { onDecline(req.contactId) },
                                    modifier = Modifier.weight(1f).testTag("decline_req_${req.contactId}")
                                ) {
                                    Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Decline")
                                }
                                IconButton(
                                    onClick = { onBlock(req.contactId) },
                                    modifier = Modifier.testTag("block_req_${req.contactId}")
                                ) {
                                    Icon(Icons.Rounded.Block, contentDescription = "Block", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }

            item {
                Spacer(modifier = Modifier.height(6.dp))
                SectionHeader("Sent Requests (${outgoing.size})")
            }
            if (outgoing.isEmpty()) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                        Text(
                            text = "No outgoing requests pending.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(18.dp)
                        )
                    }
                }
            } else {
                items(outgoing, key = { it.contactId }) { req ->
                    val name = contactMap[req.contactId]?.displayName ?: "Contact ${req.contactId.takeLast(4)}"
                    Card(
                        onClick = { onOpenChat(req.contactId) },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = if (req.syncedWithServer) "Pending recipient approval"
                                    else "Saved locally · Awaiting server protocol",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (req.syncedWithServer) MaterialTheme.colorScheme.secondary
                                    else MaterialTheme.colorScheme.tertiary
                                )
                            }
                            Text(
                                req.contactId.takeLast(4),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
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
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = { Text("Blocked Contacts") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (blocked.isEmpty()) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                        Text(
                            text = "No blocked contacts.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(18.dp)
                        )
                    }
                }
            } else {
                items(blocked, key = { it.contactId }) { item ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.displayName, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    ContactIdGenerator.formatGrouped(item.contactId),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                            OutlinedButton(
                                onClick = { onUnblock(item.contactId) },
                                modifier = Modifier.testTag("unblock_${item.contactId}")
                            ) {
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
    formattedSafetyNumber: String,
    onSetVerified: (Boolean) -> Unit,
    onBack: () -> Unit
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = { Text("Contact Verification") },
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
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (verification?.keyChangedWarning == true) {
                HonestInfoBanner(
                    title = "Identity Key Changed!",
                    body = "This contact's cryptographic identity key changed. This may indicate a reinstall or a potential man-in-the-middle attack. Compare Safety Numbers out-of-band before trusting.",
                    accentColor = MaterialTheme.colorScheme.error,
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    icon = Icons.Rounded.Warning
                )
            }

            Text(
                text = contact?.displayName ?: "Contact",
                style = MaterialTheme.typography.headlineSmall
            )
            Text(
                text = contact?.contactId?.let { ContactIdGenerator.formatGrouped(it) } ?: "",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (verification != null && verification.safetyNumber.isNotBlank()) {
                QrCodeImage(
                    content = "privatelink-verify:${verification.contactId}:${verification.safetyNumber}",
                    size = 210.dp,
                    contentDescription = "Safety number verification QR code"
                )
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "60-DIGIT SAFETY NUMBER",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = formattedSafetyNumber,
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.titleMedium,
                            textAlign = TextAlign.Center,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                if (verification.isVerified) {
                    HonestInfoBanner(
                        title = "Identity Verified",
                        body = "You verified this peer's cryptographic key. You will be alerted immediately if their key changes.",
                        accentColor = MaterialTheme.colorScheme.primary,
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        icon = Icons.Rounded.VerifiedUser
                    )
                    OutlinedButton(
                        onClick = { onSetVerified(false) },
                        modifier = Modifier.fillMaxWidth().height(50.dp)
                    ) {
                        Text("Reset Verification")
                    }
                } else {
                    Button(
                        onClick = { onSetVerified(true) },
                        modifier = Modifier.fillMaxWidth().height(52.dp).testTag("mark_verified_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                    ) {
                        Icon(Icons.Rounded.VerifiedUser, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Mark Identity as Verified")
                    }
                }
            } else {
                HonestInfoBanner(
                    title = "No Cryptographic Session Yet",
                    body = "Once you exchange public pre-key bundles and establish a Signal Protocol session with this contact, their 60-digit Safety Number and QR code will appear here.",
                    icon = Icons.Rounded.Security,
                    accentColor = MaterialTheme.colorScheme.secondary,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer
                )
            }
        }
    }
}
