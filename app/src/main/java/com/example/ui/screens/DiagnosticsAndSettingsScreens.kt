package com.example.ui.screens

import android.Manifest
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import com.example.data.local.BackgroundMode
import com.example.data.local.ThemeMode
import com.example.domain.DiagnosticsSnapshot
import com.example.service.PendingRetryWorker
import com.example.service.PrivateLinkForegroundService
import com.example.ui.components.ConnectionPhaseBadge
import com.example.ui.components.HonestInfoBanner
import com.example.ui.components.SectionHeader
import com.example.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectionDiagnosticsScreen(
    diagnostics: DiagnosticsSnapshot,
    onRestartScan: () -> Unit,
    onBack: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("P2P Network Diagnostics") },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("diag_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = onRestartScan) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Restart LAN discovery")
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                HonestInfoBanner(
                    title = "100% Serverless Architecture",
                    body = "No Render server, no Firebase, no TURN relay. Nearby devices connect automatically over Wi-Fi/Hotspot (NSD mDNS + direct TCP). Remote internet peers use compressed WebRTC Offer/Answer invite codes (STUN only)."
                )
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ConnectionPhaseBadge(diagnostics.p2pPhase)
                        DiagRow("Mode", "100% Serverless (Zero Relay)")
                        DiagRow("Network Type", diagnostics.networkType)
                        DiagRow("NSD mDNS Status", diagnostics.nsdStatus)
                        DiagRow(
                            "Local TCP Endpoint",
                            if (diagnostics.localIpAddress != null && diagnostics.localListenPort > 0)
                                "${diagnostics.localIpAddress}:${diagnostics.localListenPort}"
                            else "Unavailable"
                        )
                        DiagRow("Discovered Nearby", diagnostics.discoveredLanCount.toString())
                        DiagRow("Connected LAN Peers", diagnostics.connectedLanCount.toString())
                        DiagRow("Connected WebRTC Peers", diagnostics.connectedWebRtcCount.toString())
                        DiagRow("Queued Offline Messages", diagnostics.pendingMessageCount.toString())
                        DiagRow("Pending Transfers", diagnostics.pendingTransferCount.toString())
                        DiagRow("TURN / Relay", if (diagnostics.turnEnabled) "Enabled" else "Disabled (Enforced)")
                        DiagRow("STUN Servers", diagnostics.stunServers.joinToString("\n").ifBlank { "None" })
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.Medium
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivacySettingsScreen(
    themeMode: ThemeMode,
    backgroundMode: BackgroundMode,
    warnOnKeyChange: Boolean,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetBackgroundMode: (BackgroundMode) -> Unit,
    onSetWarnOnKeyChange: (Boolean) -> Unit,
    onRotateIdentityKey: () -> Unit,
    onDeleteAllData: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var showWipeDialog by remember { mutableStateOf(false) }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onSetBackgroundMode(BackgroundMode.ALWAYS_CONNECTED)
            PrivateLinkForegroundService.start(context)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Privacy & Security") },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("settings_back_button")) {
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
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item { SectionHeader("Appearance") }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = themeMode == mode,
                            onClick = { onSetThemeMode(mode) },
                            label = { Text(mode.name.lowercase().replaceFirstChar { it.uppercase() }) }
                        )
                    }
                }
            }

            item { SectionHeader("Background Connectivity") }
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Always Connected Mode", fontWeight = FontWeight.SemiBold)
                            Text(
                                "Runs a foreground listener for incoming Wi-Fi P2P messages (Android may still throttle in Doze).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = backgroundMode == BackgroundMode.ALWAYS_CONNECTED,
                            onCheckedChange = { enabled ->
                                if (enabled) {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    } else {
                                        onSetBackgroundMode(BackgroundMode.ALWAYS_CONNECTED)
                                        PrivateLinkForegroundService.start(context)
                                    }
                                } else {
                                    onSetBackgroundMode(BackgroundMode.NORMAL)
                                    PrivateLinkForegroundService.stop(context)
                                    PendingRetryWorker.schedule(context)
                                }
                            },
                            modifier = Modifier.testTag("always_connected_switch")
                        )
                    }
                }
            }

            item { SectionHeader("Cryptography & Keys") }
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Warn on Identity Key Change", fontWeight = FontWeight.SemiBold)
                                Text(
                                    "Alerts if a peer connects with a different EC P-256 key.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(checked = warnOnKeyChange, onCheckedChange = onSetWarnOnKeyChange)
                        }
                        OutlinedButton(
                            onClick = onRotateIdentityKey,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Rotate EC P-256 Identity Key")
                        }
                    }
                }
            }

            item { SectionHeader("Danger Zone") }
            item {
                Button(
                    onClick = { showWipeDialog = true },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("wipe_data_button")
                ) {
                    Text("Delete All Local Keys & Chats")
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    if (showWipeDialog) {
        AlertDialog(
            onDismissRequest = { showWipeDialog = false },
            title = { Text("Delete all local data?") },
            text = { Text("Because PrivateLink is 100% serverless, deleting your local keys and chats cannot be undone.") },
            confirmButton = {
                TextButton(onClick = { showWipeDialog = false; onDeleteAllData() }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showWipeDialog = false }) { Text("Cancel") }
            }
        )
    }
}
