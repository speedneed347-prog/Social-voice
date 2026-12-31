package com.example.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.data.local.BackgroundMode
import com.example.data.local.ThemeMode
import com.example.domain.DiagnosticsSnapshot
import com.example.network.ServerProtocolConfig
import com.example.ui.components.ConnectionPhaseBadge
import com.example.ui.components.E2eeStatusBadge
import com.example.ui.components.HonestInfoBanner
import com.example.ui.components.SectionHeader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectionDiagnosticsScreen(
    diagnostics: DiagnosticsSnapshot,
    protocolConfig: ServerProtocolConfig,
    isBusy: Boolean,
    onCheckHealth: () -> Unit,
    onReconnect: () -> Unit,
    onSaveProtocolConfig: (ServerProtocolConfig) -> Unit,
    onBack: () -> Unit
) {
    var showEditor by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = { Text("Connection Diagnostics") },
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
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ConnectionPhaseBadge(diagnostics.p2pPhase)
                E2eeStatusBadge(diagnostics.e2eeStatus)
            }

            if (!diagnostics.isProtocolConfigured) {
                HonestInfoBanner(
                    title = "Missing Server Protocol Contract",
                    body = "PrivateLink will NOT invent /ws, /socket, /signal, or fake payloads for ${diagnostics.serverBaseUrl}. Missing fields:\n• " +
                        diagnostics.missingProtocolFields.joinToString("\n• "),
                    icon = Icons.Rounded.Warning
                )
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader("Signaling Server (Render)")
                    DiagRow("Server URL", diagnostics.serverBaseUrl)
                    DiagRow("Health Status", diagnostics.serverHealthStatus.label)
                    DiagRow("HTTP Status", diagnostics.serverHttpCode?.toString() ?: "—")
                    DiagRow("Latency", diagnostics.serverLatencyMs?.let { "${it}ms" } ?: "—")
                    DiagRow("Wake Attempts", diagnostics.wakeAttempts.toString())
                    DiagRow("WebSocket", diagnostics.webSocketStatus.label)
                    DiagRow("Last WS Connected", formatTimestamp(diagnostics.lastSignalingConnectedAt))

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onCheckHealth,
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f).testTag("ping_server_button")
                        ) {
                            Icon(Icons.Rounded.NetworkCheck, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Ping Server")
                        }
                        OutlinedButton(
                            onClick = onReconnect,
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f).testTag("reconnect_signaling_button")
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Reconnect")
                        }
                    }
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader("WebRTC Direct P2P (No TURN)")
                    DiagRow("Network Interface", diagnostics.networkType)
                    DiagRow("TURN / Relay", "Disabled (Strict Policy)")
                    DiagRow("STUN Servers", diagnostics.stunServers.joinToString("\n"))
                    DiagRow("ICE Gathering", diagnostics.iceGatheringState)
                    DiagRow("ICE Connection", diagnostics.iceConnectionState)
                    DiagRow("DataChannel", diagnostics.dataChannelState)
                    DiagRow("Encryption Session", diagnostics.e2eeStatus.label)
                    DiagRow("Pending Messages", diagnostics.pendingMessageCount.toString())
                    DiagRow("Pending Transfers", diagnostics.pendingTransferCount.toString())
                    DiagRow("Last Reconnect", formatTimestamp(diagnostics.lastReconnectAttemptAt))
                }
            }

            if (!diagnostics.lastError.isNullOrBlank()) {
                HonestInfoBanner(
                    title = "Last Observed Error",
                    body = diagnostics.lastError,
                    accentColor = MaterialTheme.colorScheme.error,
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    icon = Icons.Rounded.Warning
                )
            }

            OutlinedButton(
                onClick = { showEditor = !showEditor },
                modifier = Modifier.fillMaxWidth().height(50.dp).testTag("toggle_protocol_editor_button")
            ) {
                Text(if (showEditor) "Hide Server Protocol Editor" else "Configure Verified Server Protocol")
            }

            if (showEditor) {
                ProtocolConfigEditorCard(
                    initial = protocolConfig,
                    onSave = {
                        onSaveProtocolConfig(it)
                        showEditor = false
                    }
                )
            }
        }
    }
}

@Composable
private fun ProtocolConfigEditorCard(
    initial: ServerProtocolConfig,
    onSave: (ServerProtocolConfig) -> Unit
) {
    var baseUrl by remember(initial) { mutableStateOf(initial.baseUrl) }
    var healthPath by remember(initial) { mutableStateOf(initial.healthPath) }
    var wsPath by remember(initial) { mutableStateOf(initial.webSocketPath) }
    var registerPath by remember(initial) { mutableStateOf(initial.registerPath) }
    var lookupPath by remember(initial) { mutableStateOf(initial.lookupPath) }
    var preKeyPath by remember(initial) { mutableStateOf(initial.preKeyBundlePath) }
    var reqPath by remember(initial) { mutableStateOf(initial.chatRequestPath) }
    var respPath by remember(initial) { mutableStateOf(initial.respondRequestPath) }
    var blockPath by remember(initial) { mutableStateOf(initial.blockPath) }
    var authHeader by remember(initial) { mutableStateOf(initial.authHeaderName) }
    var offerEvent by remember(initial) { mutableStateOf(initial.offerEventName) }
    var answerEvent by remember(initial) { mutableStateOf(initial.answerEventName) }
    var iceEvent by remember(initial) { mutableStateOf(initial.iceEventName) }
    var reqEvent by remember(initial) { mutableStateOf(initial.chatRequestEventName) }
    var presenceEvent by remember(initial) { mutableStateOf(initial.presenceEventName) }

    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Verified Render Protocol Adapter", style = MaterialTheme.typography.titleMedium)
            Text(
                "Enter only the exact HTTPS/WSS paths and JSON event names implemented by your Render server.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(baseUrl, { baseUrl = it }, label = { Text("Base HTTPS URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(healthPath, { healthPath = it }, label = { Text("Health Check Path") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(wsPath, { wsPath = it }, label = { Text("WebSocket Path (WSS)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(registerPath, { registerPath = it }, label = { Text("Register Identity Path") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(lookupPath, { lookupPath = it }, label = { Text("Lookup Contact Path ({contactId})") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(preKeyPath, { preKeyPath = it }, label = { Text("Pre-Key Bundle Path ({contactId})") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(reqPath, { reqPath = it }, label = { Text("Chat Request Path") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(respPath, { respPath = it }, label = { Text("Respond Request Path") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(blockPath, { blockPath = it }, label = { Text("Block Contact Path") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(authHeader, { authHeader = it }, label = { Text("Auth Header Name (e.g. Authorization)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(offerEvent, { offerEvent = it }, label = { Text("SDP Offer Event Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(answerEvent, { answerEvent = it }, label = { Text("SDP Answer Event Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(iceEvent, { iceEvent = it }, label = { Text("ICE Candidate Event Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(reqEvent, { reqEvent = it }, label = { Text("Incoming Request Event Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(presenceEvent, { presenceEvent = it }, label = { Text("Presence Event Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())

            Button(
                onClick = {
                    val configured = wsPath.isNotBlank() && offerEvent.isNotBlank() &&
                        answerEvent.isNotBlank() && iceEvent.isNotBlank()
                    onSave(
                        ServerProtocolConfig(
                            baseUrl = baseUrl.trim(),
                            isProtocolConfigured = configured,
                            healthPath = healthPath.trim(),
                            webSocketPath = wsPath.trim(),
                            registerPath = registerPath.trim(),
                            lookupPath = lookupPath.trim(),
                            preKeyBundlePath = preKeyPath.trim(),
                            chatRequestPath = reqPath.trim(),
                            respondRequestPath = respPath.trim(),
                            blockPath = blockPath.trim(),
                            authHeaderName = authHeader.trim(),
                            offerEventName = offerEvent.trim(),
                            answerEventName = answerEvent.trim(),
                            iceEventName = iceEvent.trim(),
                            chatRequestEventName = reqEvent.trim(),
                            presenceEventName = presenceEvent.trim()
                        )
                    )
                },
                modifier = Modifier.fillMaxWidth().height(50.dp).testTag("save_protocol_config_button")
            ) {
                Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Save Protocol Contract")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivacySettingsScreen(
    themeMode: ThemeMode,
    backgroundMode: BackgroundMode,
    warnOnKeyChange: Boolean,
    exportedBackupJson: String?,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetBackgroundMode: (BackgroundMode) -> Unit,
    onSetWarnOnKeyChange: (Boolean) -> Unit,
    onRotatePreKeys: () -> Unit,
    onExportBackup: (String) -> Unit,
    onClearBackupPreview: () -> Unit,
    onWipeLocalData: () -> Unit,
    onBack: () -> Unit,
    onToast: (String) -> Unit
) {
    val context = LocalContext.current
    var showBackupDialog by remember { mutableStateOf(false) }
    var showWipeDialog by remember { mutableStateOf(false) }
    var backupPassphrase by remember { mutableStateOf("") }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onSetBackgroundMode(BackgroundMode.ALWAYS_CONNECTED)
        } else {
            onToast("Notification permission is required for Always Connected mode.")
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = { Text("Privacy & Security") },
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
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            SectionHeader("Appearance")
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                val options = listOf(ThemeMode.DARK to "Dark", ThemeMode.LIGHT to "Light", ThemeMode.SYSTEM to "System")
                options.forEachIndexed { index, (mode, label) ->
                    SegmentedButton(
                        selected = themeMode == mode,
                        onClick = { onSetThemeMode(mode) },
                        shape = SegmentedButtonDefaults.itemShape(index, options.size),
                        modifier = Modifier.testTag("theme_${mode.name.lowercase()}")
                    ) {
                        Text(label)
                    }
                }
            }

            SectionHeader("Background Connectivity")
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Always Connected Mode", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Runs a remoteMessaging foreground service with a persistent notification.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = backgroundMode == BackgroundMode.ALWAYS_CONNECTED,
                            onCheckedChange = { enable ->
                                if (enable) {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                    ) {
                                        notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    } else {
                                        onSetBackgroundMode(BackgroundMode.ALWAYS_CONNECTED)
                                    }
                                } else {
                                    onSetBackgroundMode(BackgroundMode.NORMAL)
                                }
                            },
                            modifier = Modifier.testTag("always_connected_switch")
                        )
                    }
                    Text(
                        text = "Honest limitation: Android Doze mode, battery savers, and OEM task killers may still suspend background sockets. Normal Mode uses WorkManager and reconnects when you open the app.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }
            }

            SectionHeader("Cryptography & Keys")
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Warn on Identity Key Change", style = MaterialTheme.typography.titleSmall)
                            Text("Alert immediately if a contact's public key changes.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = warnOnKeyChange, onCheckedChange = onSetWarnOnKeyChange)
                    }
                    OutlinedButton(
                        onClick = onRotatePreKeys,
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("rotate_keys_button")
                    ) {
                        Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Rotate Signed & One-Time Pre-Keys")
                    }
                    OutlinedButton(
                        onClick = { showBackupDialog = true },
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("export_backup_button")
                    ) {
                        Icon(Icons.Rounded.Shield, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Export Encrypted Identity Metadata")
                    }
                }
            }

            HonestInfoBanner(
                title = "Local Data & Pending Queue Notice",
                body = "PrivateLink disables Android Auto Backup and cloud sync. Chat history, pending unsent messages, and private keys stay strictly on this device. Uninstalling the app deletes them permanently."
            )

            Button(
                onClick = { showWipeDialog = true },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.fillMaxWidth().height(50.dp).testTag("wipe_data_button")
            ) {
                Icon(Icons.Rounded.DeleteForever, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Wipe All Local Data & Keys")
            }
        }
    }

    if (showBackupDialog) {
        AlertDialog(
            onDismissRequest = { showBackupDialog = false; backupPassphrase = "" },
            title = { Text("Encrypt Identity Backup") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Encrypted using PBKDF2WithHmacSHA256 (120,000 iterations) + AES-256-GCM. Private keys are excluded from metadata backups.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = backupPassphrase,
                        onValueChange = { backupPassphrase = it },
                        label = { Text("Backup Passphrase (8+ chars)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    onExportBackup(backupPassphrase)
                    backupPassphrase = ""
                    showBackupDialog = false
                }) { Text("Encrypt") }
            },
            dismissButton = {
                TextButton(onClick = { showBackupDialog = false; backupPassphrase = "" }) { Text("Cancel") }
            }
        )
    }

    if (exportedBackupJson != null) {
        AlertDialog(
            onDismissRequest = onClearBackupPreview,
            title = { Text("Encrypted Backup Ready") },
            text = {
                Text(
                    exportedBackupJson.take(450) + if (exportedBackupJson.length > 450) "\n…" else "",
                    style = MaterialTheme.typography.labelSmall
                )
            },
            confirmButton = {
                Button(onClick = {
                    val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cb.setPrimaryClip(ClipData.newPlainText("PrivateLink Backup", exportedBackupJson))
                    onToast("Encrypted backup copied to clipboard")
                    onClearBackupPreview()
                }) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Copy JSON")
                }
            },
            dismissButton = {
                TextButton(onClick = onClearBackupPreview) { Text("Close") }
            }
        )
    }

    if (showWipeDialog) {
        AlertDialog(
            onDismissRequest = { showWipeDialog = false },
            title = { Text("Wipe Local Data?") },
            text = { Text("This permanently deletes your encrypted database, local chats, pending messages, and Android Keystore master key. This cannot be undone.") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        showWipeDialog = false
                        onWipeLocalData()
                    }
                ) { Text("Wipe Everything") }
            },
            dismissButton = {
                TextButton(onClick = { showWipeDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun DiagRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.45f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(0.55f)
        )
    }
}

private fun formatTimestamp(ms: Long?): String {
    if (ms == null || ms <= 0L) return "Never"
    return SimpleDateFormat("MMM d, HH:mm:ss", Locale.getDefault()).format(Date(ms))
}
