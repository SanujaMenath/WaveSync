package com.wavesync.app.ui.library

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wavesync.app.data.library.ArtworkLoader
import com.wavesync.app.data.library.AudioTrack
import com.wavesync.app.data.library.MusicLibraryRepository
import com.wavesync.app.data.library.SortOrder
import com.wavesync.app.data.playlist.PlaylistSummary
import java.util.Locale

@Composable
fun LibraryScreen(
    hasAudioPermission: Boolean,
    onRequestPermission: () -> Unit,
    playlists: List<PlaylistSummary>,
    onLoadToDeckA: (AudioTrack) -> Unit,
    onLoadToDeckB: (AudioTrack) -> Unit,
    onAddToPlaylist: (Long, AudioTrack) -> Unit
) {
    val context = LocalContext.current
    val repository = remember(context) { MusicLibraryRepository(context) }

    var allTracks by remember { mutableStateOf<List<AudioTrack>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var sortOrder by remember { mutableStateOf(SortOrder.TITLE) }
    var trackForPlaylist by remember { mutableStateOf<AudioTrack?>(null) }

    LaunchedEffect(hasAudioPermission) {
        if (hasAudioPermission) {
            isLoading = true
            allTracks = repository.loadAudioTracks()
            isLoading = false
        }
    }

    val displayedTracks = remember(allTracks, searchQuery, sortOrder) {
        repository.filterAndSort(allTracks, searchQuery, sortOrder)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "Music Library",
            style = MaterialTheme.typography.titleLarge,
            color = Color.White
        )

        if (!hasAudioPermission) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E1E))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Audio permission required to scan tracks on this device.",
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Button(onClick = onRequestPermission) {
                        Text("Grant Audio Permission")
                    }
                }
            }
            return
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Search title, artist, or album") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
                focusedBorderColor = Color(0xFF29B6F6),
                unfocusedBorderColor = Color(0xFF444444)
            )
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SortOrder.entries.forEach { order ->
                FilterChip(
                    selected = sortOrder == order,
                    onClick = { sortOrder = order },
                    label = { Text(order.label) }
                )
            }
        }

        if (isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = Color(0xFF29B6F6))
            }
        } else if (displayedTracks.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (allTracks.isEmpty()) "No audio files found on device" else "No matching tracks",
                    color = Color(0xFFAAAAAA)
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(displayedTracks, key = { it.id }) { track ->
                    LibraryTrackRow(
                        track = track,
                        onLoadA = { onLoadToDeckA(track) },
                        onLoadB = { onLoadToDeckB(track) },
                        onAddPlaylist = { trackForPlaylist = track }
                    )
                }
            }
        }
    }

    trackForPlaylist?.let { track ->
        AlertDialog(
            onDismissRequest = { trackForPlaylist = null },
            containerColor = Color(0xFF1E1E1E),
            title = { Text("Add to Playlist", color = Color.White) },
            text = {
                if (playlists.isEmpty()) {
                    Text(
                        "No playlists yet. Create one in the Playlists tab.",
                        color = Color(0xFFCCCCCC)
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        playlists.forEach { playlist ->
                            TextButton(
                                onClick = {
                                    onAddToPlaylist(playlist.id, track)
                                    trackForPlaylist = null
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "${playlist.name} (${playlist.trackCount})",
                                    color = Color(0xFF29B6F6)
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { trackForPlaylist = null }) {
                    Text("Close", color = Color.White)
                }
            }
        )
    }
}

@Composable
private fun LibraryTrackRow(
    track: AudioTrack,
    onLoadA: () -> Unit,
    onLoadB: () -> Unit,
    onAddPlaylist: () -> Unit
) {
    val context = LocalContext.current
    var artwork by remember(track.albumId, track.uri) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(track.albumId, track.uri) {
        artwork = ArtworkLoader.loadAlbumArt(context, track.albumId, track.uri)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E1E))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xFF2C2C2C)),
                contentAlignment = Alignment.Center
            ) {
                val bmp = artwork
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = track.album,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text("♪", color = Color(0xFF888888), style = MaterialTheme.typography.titleMedium)
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${track.artist} • ${track.album}",
                    color = Color(0xFFAAAAAA),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = formatDuration(track.durationMs),
                    color = Color(0xFF888888),
                    style = MaterialTheme.typography.labelSmall
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                FilledTonalButton(
                    onClick = onLoadA,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = Color(0xFF1A3A4A),
                        contentColor = Color(0xFF29B6F6)
                    )
                ) {
                    Text("A")
                }
                FilledTonalButton(
                    onClick = onLoadB,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = Color(0xFF4A1F1F),
                        contentColor = Color(0xFFEF5350)
                    )
                ) {
                    Text("B")
                }
                OutlinedButton(
                    onClick = onAddPlaylist,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text("+")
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
