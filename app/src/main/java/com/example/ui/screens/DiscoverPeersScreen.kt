package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.unit.dp
import com.example.domain.DiagnosticsSnapshot
import com.example.p2p.LanPeerManager
import com.example.ui.components.AppIcons
import com.example.ui.components.ContactAvatar
import com.example.ui.components.HonestInfoBanner
import com.example.ui.components.QrCodeImage
import com.example.ui.components.SectionHeader
import com.example.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoverPeersScreen(
    diagnostics: DiagnosticsSnapshot,
    discoveredPeers: List<LanPeerManager.DiscoveredLanPeer>,
    isBusy: Boolean,
    generatedOfferCode: String?,
    generatedAnswerCode: String?,
    onRestartScan: () -> Unit,
    onConnectLanPeer: (LanPeerManager.DiscoveredLanPeer) -> Unit,
    onConnectManual: (String, String) -> Unit,
    onGenerateOffer: () -> Unit,
    onAcceptOffer: (String) -> Unit,
    onApplyAnswer: (String) -> Unit,
    onToast: (String) -> Unit
) {
    val context = LocalContext.current
    var manualHost by remember { mutableStateOf("") }
    var manualPort by remember { mutableStateOf("") }
    var pastedCode by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Discover Peers", fontWeight = FontWeight.Bold)
                        Text(
                            text = "${diagnostics.nsdStatus}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = onRestartScan,
                        modifier = Modifier.testTag("rescan_lan_button")
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Rescan nearby Wi-Fi devices")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                HonestInfoBanner(
                    title = "100% Serverless Peer-to-Peer",
                    body = "Phones on the same Wi-Fi or mobile hotspot appear automatically below. " +
                        "Across different internet networks, use the WebRTC Invite/Answer exchange below (STUN-only, zero server)."
                )
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.WifiRadar,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Your Direct LAN Address", style = MaterialTheme.typography.labelMedium)
                            Text(
                                text = if (diagnostics.localIpAddress != null && diagnostics.localListenPort > 0) {
                                    "${diagnostics.localIpAddress}:${diagnostics.localListenPort}"
                                } else {
                                    "Connect to Wi-Fi or hotspot"
                                },
                                fontFamily = JetBrainsMonoFontFamily,
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.titleSmall
                            )
                        }
                    }
                }
            }

            item { SectionHeader("Nearby on Same Wi-Fi / Hotspot (${discoveredPeers.size})") }

            if (discoveredPeers.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                AppIcons.WifiRadar,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(32.dp)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                "Scanning for PrivateLink devices...",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                "Open PrivateLink on another phone connected to the same Wi-Fi or hotspot.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(discoveredPeers, key = { it.contactId }) { peer ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ContactAvatar(
                                displayName = peer.displayName,
                                contactId = peer.contactId,
                                online = true
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(peer.displayName, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "ID ${peer.contactId} · ${peer.host}:${peer.port}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontFamily = JetBrainsMonoFontFamily
                                )
                            }
                            Button(
                                onClick = { onConnectLanPeer(peer) },
                                modifier = Modifier.testTag("connect_lan_peer_${peer.contactId}")
                            ) {
                                Text("Chat")
                            }
                        }
                    }
                }
            }

            item { SectionHeader("Manual Direct IP:Port Connect") }
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = manualHost,
                                onValueChange = { manualHost = it },
                                label = { Text("Peer IP") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1.7f)
                                    .testTag("manual_ip_input")
                            )
                            OutlinedTextField(
                                value = manualPort,
                                onValueChange = { manualPort = it.filter { c -> c.isDigit() } },
                                label = { Text("Port") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("manual_port_input")
                            )
                        }
                        OutlinedButton(
                            onClick = { onConnectManual(manualHost, manualPort) },
                            enabled = !isBusy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("manual_connect_button")
                        ) {
                            Text("Connect Directly")
                        }
                    }
                }
            }

            item { SectionHeader("Internet P2P (Serverless WebRTC Invite / Answer)") }
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            "Connect over different Wi-Fi / 4G / 5G networks without any server. Step 1: Host generates an Invite Code. Step 2: Friend pastes it and sends back the Answer Code.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Button(
                            onClick = onGenerateOffer,
                            enabled = !isBusy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("generate_offer_invite_button")
                        ) {
                            if (isBusy) {
                                CircularProgressIndicator(
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp)
                                )
                            } else {
                                Text("1. Generate Internet P2P Invite Code")
                            }
                        }

                        generatedOfferCode?.let { code ->
                            InviteCodeCard(
                                title = "Send this Offer Invite to your friend",
                                code = code,
                                onCopy = {
                                    copyToClipboard(context, "PrivateLink Offer", code)
                                    onToast("Offer Invite copied!")
                                },
                                onShare = { shareText(context, code, "PrivateLink P2P Offer") }
                            )
                        }

                        OutlinedTextField(
                            value = pastedCode,
                            onValueChange = { pastedCode = it },
                            label = { Text("Paste PL-OFFER1: or PL-ANSWER1: code") },
                            minLines = 2,
                            maxLines = 4,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("paste_invite_code_input")
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    onAcceptOffer(pastedCode)
                                    pastedCode = ""
                                },
                                enabled = !isBusy && pastedCode.trim().startsWith("PL-OFFER1:"),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("accept_offer_button")
                            ) {
                                Text("Accept Offer")
                            }
                            Button(
                                onClick = {
                                    onApplyAnswer(pastedCode)
                                    pastedCode = ""
                                },
                                enabled = !isBusy && pastedCode.trim().startsWith("PL-ANSWER1:"),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("apply_answer_button")
                            ) {
                                Text("Apply Answer")
                            }
                        }

                        generatedAnswerCode?.let { code ->
                            InviteCodeCard(
                                title = "Send this Answer Code back to finish connecting",
                                code = code,
                                onCopy = {
                                    copyToClipboard(context, "PrivateLink Answer", code)
                                    onToast("Answer Code copied!")
                                },
                                onShare = { shareText(context, code, "PrivateLink P2P Answer") }
                            )
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun InviteCodeCard(
    title: String,
    code: String,
    onCopy: () -> Unit,
    onShare: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        if (code.length <= 2200) {
            QrCodeImage(content = code, size = 180.dp, contentDescription = title)
        }
        Text(
            text = "${code.take(48)}... (${code.length} chars)",
            fontFamily = JetBrainsMonoFontFamily,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onCopy, modifier = Modifier.weight(1f)) {
                Icon(AppIcons.Copy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Copy Code")
            }
            Button(onClick = onShare, modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Share")
            }
        }
    }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun shareText(context: Context, text: String, subject: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(intent, subject))
}
