package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.domain.ConnectionPhase
import com.example.domain.E2eeSessionStatus
import com.example.security.QrCodeUtils
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun StatusPill(
    label: String,
    color: Color,
    containerColor: Color,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier
) {
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(50),
        modifier = modifier.border(1.dp, color.copy(alpha = 0.3f), RoundedCornerShape(50))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = color,
                    modifier = Modifier.size(14.dp)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(color)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = color,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun ConnectionPhaseBadge(phase: ConnectionPhase, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val (color, bg, icon) = when (phase) {
        ConnectionPhase.P2P_CONNECTED -> Triple(cs.primary, cs.primaryContainer, Icons.Rounded.CheckCircle)
        ConnectionPhase.CONNECTING,
        ConnectionPhase.RECONNECTING,
        ConnectionPhase.SERVER_SLEEPING,
        ConnectionPhase.WAITING_FOR_SIGNALING -> Triple(cs.secondary, cs.secondaryContainer, Icons.Rounded.Sync)
        ConnectionPhase.PROTOCOL_NOT_CONFIGURED -> Triple(cs.tertiary, cs.tertiaryContainer, Icons.Rounded.Warning)
        ConnectionPhase.DIRECT_CONNECTION_FAILED -> Triple(cs.error, cs.errorContainer, Icons.Rounded.Warning)
        ConnectionPhase.PEER_OFFLINE,
        ConnectionPhase.OFFLINE -> Triple(cs.onSurfaceVariant, cs.surfaceVariant, Icons.Rounded.CloudOff)
    }
    StatusPill(label = phase.label, color = color, containerColor = bg, icon = icon, modifier = modifier)
}

@Composable
fun E2eeStatusBadge(status: E2eeSessionStatus, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val (color, bg, icon) = when (status) {
        E2eeSessionStatus.VERIFIED -> Triple(cs.primary, cs.primaryContainer, Icons.Rounded.Security)
        E2eeSessionStatus.ESTABLISHED_UNVERIFIED -> Triple(cs.tertiary, cs.tertiaryContainer, Icons.Rounded.Lock)
        E2eeSessionStatus.KEY_CHANGED_WARNING,
        E2eeSessionStatus.FAILED -> Triple(cs.error, cs.errorContainer, Icons.Rounded.Warning)
        E2eeSessionStatus.ESTABLISHING -> Triple(cs.secondary, cs.secondaryContainer, Icons.Rounded.Sync)
        E2eeSessionStatus.NOT_ESTABLISHED -> Triple(cs.onSurfaceVariant, cs.surfaceVariant, Icons.Rounded.Lock)
    }
    StatusPill(label = status.label, color = color, containerColor = bg, icon = icon, modifier = modifier)
}

@Composable
fun HonestInfoBanner(
    title: String,
    body: String,
    accentColor: Color = MaterialTheme.colorScheme.tertiary,
    containerColor: Color = MaterialTheme.colorScheme.tertiaryContainer,
    icon: ImageVector = Icons.Outlined.Info,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        shape = MaterialTheme.shapes.medium
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = accentColor,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f)
            )
            if (action != null) {
                Spacer(modifier = Modifier.height(10.dp))
                action()
            }
        }
    }
}

@Composable
fun QrCodeImage(
    content: String,
    size: Dp = 216.dp,
    contentDescription: String = "QR Code",
    modifier: Modifier = Modifier
) {
    val bitmap: Bitmap? = remember(content) {
        QrCodeUtils.generateQrBitmap(content, sizePx = 512)
    }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = Color.White,
        tonalElevation = 2.dp,
        modifier = modifier
            .size(size)
            .border(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), MaterialTheme.shapes.medium)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(12.dp)) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = contentDescription,
                    modifier = Modifier.size(size - 24.dp)
                )
            } else {
                Text("QR unavailable", color = Color.Black, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
fun MonoContactIdText(
    contactId: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary
) {
    Text(
        text = contactId,
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.SemiBold,
        style = MaterialTheme.typography.headlineMedium,
        color = color,
        maxLines = 1,
        modifier = modifier
    )
}

@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier) {
    Text(
        text = title.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier.padding(horizontal = 4.dp, vertical = 6.dp)
    )
}

@Composable
fun ContactAvatar(
    displayName: String,
    contactId: String,
    size: Dp = 48.dp,
    online: Boolean = false,
    p2pConnected: Boolean = false
) {
    val initial = displayName.firstOrNull()?.uppercaseChar()?.toString() ?: contactId.take(1)
    Box(modifier = Modifier.size(size)) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .border(
                    width = 1.5.dp,
                    color = when {
                        p2pConnected -> MaterialTheme.colorScheme.primary
                        online -> MaterialTheme.colorScheme.secondary
                        else -> MaterialTheme.colorScheme.outline
                    },
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = initial,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold
            )
        }
        if (p2pConnected || online) {
            Box(
                modifier = Modifier
                    .size(13.dp)
                    .align(Alignment.BottomEnd)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.background)
                    .padding(2.dp)
                    .clip(CircleShape)
                    .background(
                        if (p2pConnected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.secondary
                    )
            )
        }
    }
}
