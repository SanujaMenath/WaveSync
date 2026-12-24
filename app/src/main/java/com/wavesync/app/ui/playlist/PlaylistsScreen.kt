package com.wavesync.app.ui.playlist

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wavesync.app.data.playlist.PlaylistRepository
import com.wavesync.app.data.playlist.PlaylistSummary
import com.wavesync.app.data.playlist.PlaylistTrackEntity
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun PlaylistsScreen(
    repository: PlaylistRepository,
    playlists: List<PlaylistSummary>,
    onLoadToDeckA: (Uri, String, Long) -> Unit,
    onLoadToDeckB: (Uri, String, Long) -> Unit
) {
    val scope = rememberCoroutineScope()
    var selectedPlaylistId by remember { mutableStateOf<Long?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<PlaylistSummary?>(null) }
    var dialogName by remember { mutableStateOf("") }

    val selectedPlaylist = playlists.find { it.id == selectedPlaylistId }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (selectedPlaylist == null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Playlists",
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White
                )
                Button(onClick = {
                    dialogName = ""
                    showCreateDialog = true
                }) {
                    Text("+ New")
                }
            }

            if (playlists.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No playlists yet. Tap + New to create one.",
                        color = Color(0xFFAAAAAA)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(playlists, key = { _, p -> p.id }) { _, playlist ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedPlaylistId = playlist.id },
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E1E))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = playlist.name,
                                        color = Color.White,
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Text(
                                        text = "${playlist.trackCount} tracks • ${formatDuration(playlist.totalDurationMs)}",
                                        color = Color(0xFFAAAAAA),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                TextButton(onClick = {
                                    dialogName = playlist.name
                                    renameTarget = playlist
                                }) {
                                    Text("Rename", color = Color(0xFF29B6F6))
                                }
                                TextButton(onClick = {
                                    scope.launch { repository.deletePlaylist(playlist.id) }
                                }) {
                                    Text("Delete", color = Color(0xFFEF5350))
                                }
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
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = selectedPlaylist.name,
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White
                    )
                    Text(
                        text = "${selectedPlaylist.trackCount} tracks • ${formatDuration(selectedPlaylist.totalDurationMs)}",
                        color = Color(0xFFAAAAAA),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                OutlinedButton(onClick = { selectedPlaylistId = null }) {
                    Text("Back")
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
                        text = "No tracks yet. Add tracks from the Library tab.",
                        color = Color(0xFFAAAAAA)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(tracks, key = { _, t -> t.id }) { index, track ->
                        PlaylistTrackRow(
                            track = track,
                            canMoveUp = index > 0,
                            canMoveDown = index < tracks.lastIndex,
                            onMoveUp = {
                                scope.launch {
                                    repository.moveTrack(selectedPlaylist.id, index, index - 1)
                                }
                            },
                            onMoveDown = {
                                scope.launch {
                                    repository.moveTrack(selectedPlaylist.id, index, index + 1)
                                }
                            },
                            onRemove = {
                                scope.launch { repository.removeTrack(track.id) }
                            },
                            onLoadA = {
                                onLoadToDeckA(Uri.parse(track.trackUri), track.title, track.durationMs)
                            },
                            onLoadB = {
                                onLoadToDeckB(Uri.parse(track.trackUri), track.title, track.durationMs)
                            }
                        )
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            containerColor = Color(0xFF1E1E1E),
            title = { Text("Create Playlist", color = Color.White) },
            text = {
                OutlinedTextField(
                    value = dialogName,
                    onValueChange = { dialogName = it },
                    placeholder = { Text("Playlist name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = dialogName
                    showCreateDialog = false
                    scope.launch { repository.createPlaylist(name) }
                }) {
                    Text("Create", color = Color(0xFF29B6F6))
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) {
                    Text("Cancel", color = Color.White)
                }
            }
        )
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = Color(0xFF1E1E1E),
            title = { Text("Rename Playlist", color = Color.White) },
            text = {
                OutlinedTextField(
                    value = dialogName,
                    onValueChange = { dialogName = it },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = dialogName
                    renameTarget = null
                    scope.launch { repository.renamePlaylist(target.id, name) }
                }) {
                    Text("Save", color = Color(0xFF29B6F6))
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text("Cancel", color = Color.White)
                }
            }
        )
    }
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
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E1E))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${track.artist} • ${formatDuration(track.durationMs)}",
                        color = Color(0xFFAAAAAA),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilledTonalButton(
                        onClick = onLoadA,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = Color(0xFF1A3A4A),
                            contentColor = Color(0xFF29B6F6)
                        )
                    ) { Text("A") }
                    FilledTonalButton(
                        onClick = onLoadB,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = Color(0xFF4A1F1F),
                            contentColor = Color(0xFFEF5350)
                        )
                    ) { Text("B") }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(enabled = canMoveUp, onClick = onMoveUp) { Text("Up") }
                TextButton(enabled = canMoveDown, onClick = onMoveDown) { Text("Down") }
                TextButton(onClick = onRemove) {
                    Text("Remove", color = Color(0xFFEF5350))
                }
            }
        }
    }
}

private fun formatDuration(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.US, "%02d:%02d", minutes, seconds)
}
