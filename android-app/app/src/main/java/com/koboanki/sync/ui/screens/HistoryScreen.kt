package com.koboanki.sync.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.koboanki.sync.anki.SyncProgress
import com.koboanki.sync.data.ReceptionRecord
import com.koboanki.sync.data.SyncStatus
import com.koboanki.sync.ui.theme.CardBorder
import com.koboanki.sync.ui.theme.CardSurface
import com.koboanki.sync.ui.theme.InkDark
import com.koboanki.sync.ui.theme.InkMuted
import com.koboanki.sync.ui.theme.InkPrimary
import com.koboanki.sync.ui.theme.SyncedGreen
import com.koboanki.sync.ui.theme.UnsyncedRed
import java.text.DateFormat
import java.util.Date

@Composable
fun HistoryScreen(
    records: List<ReceptionRecord>,
    activeSyncs: Map<String, SyncProgress>,
    onRetryRecord: (String) -> Unit,
    onRetryAllUnsynced: () -> Unit,
    onDeleteRecord: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val unsyncedCount = records.count { it.status == SyncStatus.UNSYNCED }
    val isAnySyncRunning = activeSyncs.isNotEmpty()
    var recordPendingDelete by remember { mutableStateOf<ReceptionRecord?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "History of reception",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = InkDark,
            )

            if (unsyncedCount > 0) {
                FilledTonalButton(
                    onClick = onRetryAllUnsynced,
                    enabled = !isAnySyncRunning,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    if (isAnySyncRunning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Syncing...")
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Sync ($unsyncedCount)")
                    }
                }
            }
        }

        if (records.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "No highlights received yet",
                        style = MaterialTheme.typography.titleMedium,
                        color = InkDark,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Tap Receive and sync from your Kobo, or send a mock batch from Anki Setup.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = InkMuted,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                items(records, key = { it.id }) { record ->
                    ReceptionCard(
                        record = record,
                        syncProgress = activeSyncs[record.id],
                        onRetry = { onRetryRecord(record.id) },
                        onDelete = { recordPendingDelete = record },
                    )
                }
            }
        }
    }

    recordPendingDelete?.let { pending ->
        DeleteReceptionDialog(
            record = pending,
            onDismiss = { recordPendingDelete = null },
            onConfirm = {
                recordPendingDelete = null
                onDeleteRecord(pending.id)
            },
        )
    }
}

@Composable
private fun DeleteReceptionDialog(
    record: ReceptionRecord,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val titles = record.bookTitles.joinToString(", ").ifBlank { "Kobo Sync" }
    val count = record.highlights.size
    val plural = if (count == 1) "" else "s"
    val body = buildString {
        append("Remove \"$titles\" ($count highlight$plural) from reception history?")
        if (record.status == SyncStatus.UNSYNCED) {
            append("\n\nWarning: this batch has not been synced to AnkiDroid yet.")
        } else {
            append("\n\nCards already added to AnkiDroid will not be affected.")
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete from history?") },
        text = { Text(body) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = UnsyncedRed),
            ) {
                Text("Delete")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun ReceptionCard(
    record: ReceptionRecord,
    syncProgress: SyncProgress?,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
) {
    var expanded by remember(record.id) { mutableStateOf(false) }
    val formattedDate = remember(record.receivedAtMillis) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
            .format(Date(record.receivedAtMillis))
    }

    val isSyncing = syncProgress != null
    val isSynced = record.status == SyncStatus.SYNCED
    val statusColor = when {
        isSyncing -> InkPrimary
        isSynced -> SyncedGreen
        else -> UnsyncedRed
    }
    val titleSummary = record.bookTitles.joinToString(", ").ifBlank { "Kobo Sync" }
    val previewWords = record.highlights.take(3).joinToString(" • ") { it.text }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable { expanded = !expanded },
        shape = RoundedCornerShape(16.dp),
        color = CardSurface,
        border = BorderStroke(1.dp, CardBorder),
        shadowElevation = 1.dp,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = titleSummary,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = previewWords.ifBlank { "(empty batch)" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = InkDark.copy(alpha = 0.85f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Footer row: timestamp + count on left, circular ✓ / ✗ badge on bottom-right (matches mockup)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${record.highlights.size} highlight${if (record.highlights.size == 1) "" else "s"}  •  $formattedDate",
                        style = MaterialTheme.typography.labelMedium,
                        color = InkMuted,
                    )
                    Text(
                        text = syncProgress?.stage ?: record.statusMessage,
                        style = MaterialTheme.typography.labelSmall,
                        color = when {
                            isSyncing -> InkPrimary
                            isSynced -> InkMuted
                            else -> UnsyncedRed
                        },
                        maxLines = if (expanded) 4 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                // Circular status badge matching hand-drawn ✓ (Synced) and ✗ (Unsynced),
                // or live spinner while actively syncing.
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(statusColor.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSyncing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = InkPrimary,
                        )
                    } else {
                        Icon(
                            imageVector = if (isSynced) Icons.Rounded.Check else Icons.Rounded.Close,
                            contentDescription = if (isSynced) "Synced" else "Unsynced",
                            tint = statusColor,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            if (syncProgress != null) {
                Spacer(modifier = Modifier.height(10.dp))
                val fraction = syncProgress.fraction
                if (fraction != null) {
                    LinearProgressIndicator(
                        progress = { fraction.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp)),
                        color = InkPrimary,
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp)),
                        color = InkPrimary,
                    )
                }
            }

            // Expandable detail drawer with full highlight list + retry button
            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.padding(top = 12.dp)) {
                    HorizontalDivider(color = CardBorder)
                    Spacer(modifier = Modifier.height(10.dp))

                    record.highlights.forEach { item ->
                        Column(modifier = Modifier.padding(vertical = 4.dp)) {
                            Text(
                                text = "• ${item.text}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            if (item.context.isNotBlank()) {
                                Text(
                                    text = "  \"${item.context}\"",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = InkDark.copy(alpha = 0.72f),
                                )
                            }
                            if (item.annotation.isNotBlank()) {
                                Text(
                                    text = "  Note: ${item.annotation}",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontStyle = FontStyle.Italic,
                                    color = InkMuted,
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!isSynced) {
                            FilledTonalButton(
                                onClick = onRetry,
                                enabled = !isSyncing,
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = InkPrimary.copy(alpha = 0.12f),
                                    contentColor = InkPrimary,
                                ),
                            ) {
                                if (isSyncing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp,
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Syncing...")
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Sync to Anki")
                                }
                            }
                        } else {
                            TextButton(onClick = onRetry, enabled = !isSyncing) {
                                Text(if (isSyncing) "Syncing..." else "Re-check Anki")
                            }
                        }

                        IconButton(onClick = onDelete, enabled = !isSyncing) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "Delete from history",
                                tint = InkMuted,
                            )
                        }
                    }
                }
            }
        }
    }
}
