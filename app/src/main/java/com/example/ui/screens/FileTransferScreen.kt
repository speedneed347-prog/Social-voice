package com.example.ui.screens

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FolderShared
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Warning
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
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.FileTransferEntity
import com.example.domain.TransferStatus
import com.example.ui.components.HonestInfoBanner
import com.example.ui.components.StatusPill
import kotlin.math.max

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileTransferScreen(
    transfers: List<FileTransferEntity>,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = { Text("File Transfers", style = MaterialTheme.typography.headlineSmall) }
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
            item {
                HonestInfoBanner(
                    title = "Direct Device-to-Device Transfers",
                    body = "Files are chunked (64 KB), encrypted per-chunk with AES-256-GCM, and verified with SHA-256 directly over WebRTC DataChannel. Nothing is ever uploaded to Render or cloud storage.",
                    accentColor = MaterialTheme.colorScheme.secondary,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    icon = Icons.Rounded.FolderShared
                )
            }

            if (transfers.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Rounded.FolderShared,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(40.dp)
                            )
                            Text("No file transfers yet", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Open a chat and tap the paperclip icon to send an image, video, audio file, or document directly peer-to-peer.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(transfers, key = { it.transferId }) { transfer ->
                    TransferItemCard(transfer, onPause, onResume)
                }
            }
        }
    }
}

@Composable
private fun TransferItemCard(
    transfer: FileTransferEntity,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit
) {
    val status = TransferStatus.from(transfer.status)
    val progress = if (transfer.totalBytes > 0L) {
        (transfer.bytesTransferred.toFloat() / transfer.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val pct = (progress * 100).toInt()
    val speedKb = transfer.bytesPerSecond / 1024L
    val remainingBytes = max(0L, transfer.totalBytes - transfer.bytesTransferred)
    val etaSeconds = if (transfer.bytesPerSecond > 0L) remainingBytes / transfer.bytesPerSecond else null

    val (pillColor, pillBg, icon) = when (status) {
        TransferStatus.COMPLETED -> Triple(
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.primaryContainer,
            Icons.Rounded.CheckCircle
        )
        TransferStatus.FAILED, TransferStatus.HASH_MISMATCH -> Triple(
            MaterialTheme.colorScheme.error,
            MaterialTheme.colorScheme.errorContainer,
            Icons.Rounded.Warning
        )
        else -> Triple(
            MaterialTheme.colorScheme.secondary,
            MaterialTheme.colorScheme.secondaryContainer,
            null
        )
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = transfer.fileName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${if (transfer.isOutgoing) "Sending to" else "Receiving from"} ${transfer.contactId.takeLast(4)} · ${formatBytes(transfer.bytesTransferred)} / ${formatBytes(transfer.totalBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (transfer.isOutgoing && status == TransferStatus.ACTIVE) {
                    IconButton(
                        onClick = { onPause(transfer.transferId) },
                        modifier = Modifier.testTag("pause_transfer_${transfer.transferId}")
                    ) {
                        Icon(Icons.Rounded.Pause, contentDescription = "Pause transfer")
                    }
                } else if (transfer.isOutgoing && status in listOf(TransferStatus.PAUSED, TransferStatus.INTERRUPTED, TransferStatus.QUEUED)) {
                    IconButton(
                        onClick = { onResume(transfer.transferId) },
                        modifier = Modifier.testTag("resume_transfer_${transfer.transferId}")
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Resume transfer")
                    }
                }
            }

            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().height(6.dp),
                color = pillColor,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusPill(label = "${status.name} · $pct%", color = pillColor, containerColor = pillBg, icon = icon)
                Text(
                    text = buildString {
                        append("Chunk ${transfer.completedChunks}/${transfer.totalChunks}")
                        if (speedKb > 0L) append(" · ${speedKb} KB/s")
                        if (etaSeconds != null && status == TransferStatus.ACTIVE) append(" · ETA ${etaSeconds}s")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Text(
                text = "SHA-256: ${transfer.expectedSha256Hex.take(16)}… ${if (transfer.verifiedSha256Hex != null && transfer.verifiedSha256Hex == transfer.expectedSha256Hex) "(Verified)" else ""}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (!transfer.errorMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.width(2.dp))
                Text(
                    text = transfer.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_048_576 -> "%.1f MB".format(bytes / 1_048_576.0)
    bytes >= 1_024 -> "%.1f KB".format(bytes / 1_024.0)
    else -> "$bytes B"
}
