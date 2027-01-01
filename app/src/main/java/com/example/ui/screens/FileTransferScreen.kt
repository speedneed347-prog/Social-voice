package com.example.ui.screens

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.FileTransferEntity
import com.example.domain.TransferStatus
import com.example.ui.components.AppIcons
import com.example.ui.components.HonestInfoBanner
import com.example.ui.components.StatusPill
import com.example.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileTransferScreen(
    transfers: List<FileTransferEntity>,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Direct File Transfers", fontWeight = FontWeight.Bold) })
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
                    title = "64 KB Chunked · AES-256-GCM · SHA-256",
                    body = "Files stream directly phone-to-phone over Wi-Fi or WebRTC DataChannel with zero cloud upload."
                )
            }

            if (transfers.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                AppIcons.Folder,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(48.dp)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text("No file transfers yet", fontWeight = FontWeight.SemiBold)
                            Text(
                                "Attach photos, videos, or documents inside any chat.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(transfers, key = { it.transferId }) { transfer ->
                    TransferCard(transfer, onPause, onResume)
                }
            }
            item { Spacer(modifier = Modifier.height(20.dp)) }
        }
    }
}

@Composable
private fun TransferCard(
    t: FileTransferEntity,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit
) {
    val progress = if (t.totalBytes > 0) (t.bytesTransferred.toFloat() / t.totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
    val statusColor = when (TransferStatus.from(t.status)) {
        TransferStatus.COMPLETED -> MaterialTheme.colorScheme.primary
        TransferStatus.FAILED, TransferStatus.HASH_MISMATCH -> MaterialTheme.colorScheme.error
        TransferStatus.ACTIVE -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.tertiary
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(AppIcons.Folder, contentDescription = null, tint = statusColor, modifier = Modifier.size(22.dp))
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(t.fileName, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        text = "${if (t.isOutgoing) "Sending" else "Receiving"} · ${formatBytes(t.bytesTransferred)} / ${formatBytes(t.totalBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (t.isOutgoing && (t.status == TransferStatus.ACTIVE.name || t.status == TransferStatus.QUEUED.name)) {
                    IconButton(
                        onClick = { onPause(t.transferId) },
                        modifier = Modifier.testTag("pause_transfer_${t.transferId}")
                    ) {
                        Icon(AppIcons.Pause, contentDescription = "Pause transfer")
                    }
                } else if (t.isOutgoing && (t.status == TransferStatus.PAUSED.name || t.status == TransferStatus.INTERRUPTED.name)) {
                    IconButton(
                        onClick = { onResume(t.transferId) },
                        modifier = Modifier.testTag("resume_transfer_${t.transferId}")
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = "Resume transfer")
                    }
                }
            }
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth(),
                color = statusColor
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusPill(
                    label = t.status,
                    color = statusColor,
                    containerColor = statusColor.copy(alpha = 0.14f)
                )
                Text(
                    text = "SHA-256: ${t.expectedSha256Hex.take(10)}...",
                    fontFamily = JetBrainsMonoFontFamily,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            t.errorMessage?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    return when {
        bytes >= 1_048_576L -> "%.1f MB".format(bytes / 1_048_576.0)
        bytes >= 1024L -> "%.1f KB".format(bytes / 1024.0)
        else -> "$bytes B"
    }
}
