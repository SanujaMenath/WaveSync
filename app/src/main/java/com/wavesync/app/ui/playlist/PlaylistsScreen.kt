package com.wavesync.app.ui.playlist

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wavesync.app.data.playlist.PlaylistRepository
import com.wavesync.app.data.playlist.PlaylistSummary
import com.wavesync.app.data.playlist.PlaylistTrackEntity
import com.wavesync.app.ui.components.ConsoleIconButton
import com.wavesync.app.ui.components.WaveIcons
import com.wavesync.app.ui.components.formatTime
import com.wavesync.app.ui.theme.WaveSyncColors
import com.wavesync.app.ui.theme.tabularDigits
import kotlinx.coroutines.launch

@Composable
fun PlaylistsScreen(
    repository: PlaylistRepository,
    playlists: List<PlaylistSummary>,
    onLoadToDeckA: (Uri, String, Long, String) -> Unit,
    onLoadToDeckB: (Uri, String, Long, String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var selectedPlaylistId by remember { mutableStateOf<Long?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<PlaylistSummary?>(null) }
    var dialogName by remember { mutableStateOf("") }

    val selectedPlaylist = playlists.find { it.id == selectedPlaylistId }

    BackHandler(enabled = selectedPlaylistId != null) {
        selectedPlaylistId = null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(WaveSyncColors.Background)
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = 1000.dp)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (selectedPlaylist == null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${playlists.size} PLAYLISTS",
                        style = MaterialTheme.typography.labelSmall,
                        color = WaveSyncColors.TextSecondary
                    )
                    Button(
                        onClick = {
                            dialogName = ""
                            showCreateDialog = true
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = WaveSyncColors.PrimaryText,
                            contentColor = WaveSyncColors.Background
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.height(48.dp)
                    ) {
                        Text("+ New Playlist", style = MaterialTheme.typography.labelLarge)
                    }
                }

                if (playlists.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = WaveIcons.Playlist,
                                contentDescription = null,
                                tint = WaveSyncColors.TextSecondary,
                                modifier = Modifier.size(30.dp)
                            )
                            Text(
                                text = "No playlists yet",
                                style = MaterialTheme.typography.titleMedium,
                                color = WaveSyncColors.TextPrimary
                            )
                            Text(
                                text = "Tap New Playlist to create one.",
                                style = MaterialTheme.typography.bodySmall,
                                color = WaveSyncColors.TextSecondary
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        contentPadding = PaddingValues(bottom = 8.dp)
                    ) {
                        itemsIndexed(playlists, key = { _, p -> p.id }) { _, playlist ->
                            val cardShape = RoundedCornerShape(10.dp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(cardShape)
                                    .background(WaveSyncColors.Surface)
                                    .border(1.dp, WaveSyncColors.Border, cardShape)
                                    .clickable(
                                        role = Role.Button,
                                        onClickLabel = "Open playlist",
                                        onClick = { selectedPlaylistId = playlist.id }
                                    )
                                    .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = playlist.name,
                                        color = WaveSyncColors.TextPrimary,
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${playlist.trackCount} tracks · " +
                                            formatTime(playlist.totalDurationMs),
                                        color = WaveSyncColors.TextSecondary,
                                        style = MaterialTheme.typography.bodySmall.tabularDigits,
                                        maxLines = 1
                                    )
                                }
                                TextButton(
                                    onClick = {
                                        dialogName = playlist.name
                                        renameTarget = playlist
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text(
                                        text = "Rename",
                                        color = WaveSyncColors.PrimaryText,
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                                TextButton(
                                    onClick = {
                                        scope.launch { repository.deletePlaylist(playlist.id) }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text(
                                        text = "Delete",
                                        color = WaveSyncColors.MutedText,
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                val tracks by repository.observeTracks(selectedPlaylist.id)
                    .collectAsState(initial = emptyList())

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ConsoleIconButton(
                        icon = WaveIcons.ArrowBack,
                        contentDescription = "Back to playlists",
                        onClick = { selectedPlaylistId = null },
                        containerColor = WaveSyncColors.Elevated,
                        borderColor = WaveSyncColors.Border
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = selectedPlaylist.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = WaveSyncColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${selectedPlaylist.trackCount} tracks · " +
                                formatTime(selectedPlaylist.totalDurationMs),
                            color = WaveSyncColors.TextSecondary,
                            style = MaterialTheme.typography.bodySmall.tabularDigits,
                            maxLines = 1
                        )
                    }
                }

                if (tracks.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No tracks yet. Add tracks from the Library.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = WaveSyncColors.TextSecondary
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        contentPadding = PaddingValues(bottom = 8.dp)
                    ) {
                        itemsIndexed(tracks, key = { _, t -> t.id }) { index, track ->
                            PlaylistTrackRow(
                                track = track,
                                canMoveUp = index > 0,
                                canMoveDown = index < tracks.lastIndex,
                                onMoveUp = {
                                    scope.launch {
                                        repository.moveTrack(
                                            selectedPlaylist.id,
                                            index,
                                            index - 1
                                        )
                                    }
                                },
                                onMoveDown = {
                                    scope.launch {
                                        repository.moveTrack(
                                            selectedPlaylist.id,
                                            index,
                                            index + 1
                                        )
                                    }
                                },
                                onRemove = {
                                    scope.launch { repository.removeTrack(track.id) }
                                },
                                onLoadA = {
                                    onLoadToDeckA(
                                        Uri.parse(track.trackUri),
                                        track.title,
                                        track.durationMs,
                                        track.artist
                                    )
                                },
                                onLoadB = {
                                    onLoadToDeckB(
                                        Uri.parse(track.trackUri),
                                        track.title,
                                        track.durationMs,
                                        track.artist
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        PlaylistNameDialog(
            title = "Create Playlist",
            initialName = dialogName,
            confirmLabel = "Create",
            onNameChange = { dialogName = it },
            onDismiss = { showCreateDialog = false },
            onConfirm = {
                val name = dialogName
                showCreateDialog = false
                scope.launch { repository.createPlaylist(name) }
            }
        )
    }

    renameTarget?.let { target ->
        PlaylistNameDialog(
            title = "Rename Playlist",
            initialName = dialogName,
            confirmLabel = "Save",
            onNameChange = { dialogName = it },
            onDismiss = { renameTarget = null },
            onConfirm = {
                val name = dialogName
                renameTarget = null
                scope.launch { repository.renamePlaylist(target.id, name) }
            }
        )
    }
}

@Composable
private fun PlaylistNameDialog(
    title: String,
    initialName: String,
    confirmLabel: String,
    onNameChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = WaveSyncColors.Surface,
        shape = RoundedCornerShape(14.dp),
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = WaveSyncColors.TextPrimary
            )
        },
        text = {
            OutlinedTextField(
                value = initialName,
                onValueChange = onNameChange,
                placeholder = {
                    Text("Playlist name", color = WaveSyncColors.TextSecondary)
                },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = WaveSyncColors.PrimaryText,
                    unfocusedTextColor = WaveSyncColors.PrimaryText,
                    focusedBorderColor = WaveSyncColors.PrimaryText,
                    unfocusedBorderColor = WaveSyncColors.Border,
                    cursorColor = WaveSyncColors.PrimaryText,
                    focusedContainerColor = WaveSyncColors.Panel,
                    unfocusedContainerColor = WaveSyncColors.Panel
                )
            )
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(confirmLabel, color = WaveSyncColors.PrimaryText)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Cancel", color = WaveSyncColors.MutedText)
            }
        }
    )
}

@Composable
private fun PlaylistTrackRow(
    track: PlaylistTrackEntity,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit,
    onLoadA: () -> Unit,
    onLoadB: () -> Unit
) {
    val cardShape = RoundedCornerShape(10.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(WaveSyncColors.Surface)
            .border(1.dp, WaveSyncColors.Border, cardShape)
            .padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    color = WaveSyncColors.TextPrimary,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.Medium
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${track.artist} · ${formatTime(track.durationMs)}",
                    color = WaveSyncColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall.tabularDigits,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DeckLoadButton(
                    label = "A",
                    description = "Load ${track.title} to Deck A",
                    accentColor = WaveSyncColors.DeckA,
                    onClick = onLoadA
                )
                DeckLoadButton(
                    label = "B",
                    description = "Load ${track.title} to Deck B",
                    accentColor = WaveSyncColors.DeckB,
                    onClick = onLoadB
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                enabled = canMoveUp,
                onClick = onMoveUp,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(
                    text = "Up",
                    color = if (canMoveUp) WaveSyncColors.PrimaryText else WaveSyncColors.Disabled,
                    style = MaterialTheme.typography.labelMedium
                )
            }
            TextButton(
                enabled = canMoveDown,
                onClick = onMoveDown,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(
                    text = "Down",
                    color = if (canMoveDown) WaveSyncColors.PrimaryText else WaveSyncColors.Disabled,
                    style = MaterialTheme.typography.labelMedium
                )
            }
            TextButton(
                onClick = onRemove,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(
                    text = "Remove",
                    color = WaveSyncColors.MutedText,
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    }
}

@Composable
private fun DeckLoadButton(
    label: String,
    description: String,
    accentColor: Color,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(9.dp)
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(shape)
            .background(accentColor.copy(alpha = 0.14f))
            .border(1.dp, accentColor.copy(alpha = 0.65f), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            color = accentColor,
            modifier = Modifier.clearAndSetSemantics { }
        )
    }
}
