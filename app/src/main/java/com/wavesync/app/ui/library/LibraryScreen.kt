package com.wavesync.app.ui.library

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wavesync.app.data.library.ArtworkLoader
import com.wavesync.app.data.library.AudioTrack
import com.wavesync.app.data.library.MusicLibraryRepository
import com.wavesync.app.data.library.SortOrder
import com.wavesync.app.data.playlist.PlaylistSummary
import com.wavesync.app.ui.components.ConsoleChip
import com.wavesync.app.ui.components.ConsoleIconButton
import com.wavesync.app.ui.components.WaveIcons
import com.wavesync.app.ui.components.formatTime
import com.wavesync.app.ui.theme.WaveSyncColors
import com.wavesync.app.ui.theme.tabularDigits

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
            if (!hasAudioPermission) {
                val cardShape = RoundedCornerShape(12.dp)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(cardShape)
                        .background(WaveSyncColors.Surface)
                        .border(1.dp, WaveSyncColors.Border, cardShape)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Audio permission required",
                        style = MaterialTheme.typography.titleMedium,
                        color = WaveSyncColors.TextPrimary
                    )
                    Text(
                        text = "Allow access to scan and load audio tracks stored on this device.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = WaveSyncColors.TextSecondary
                    )
                    Button(
                        onClick = onRequestPermission,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = WaveSyncColors.PrimaryText,
                            contentColor = WaveSyncColors.Background
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        modifier = Modifier.height(48.dp)
                    ) {
                        Text(
                            text = "Grant Audio Permission",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
                return@Column
            }

            // Search field
            val fieldShape = RoundedCornerShape(10.dp)
            BasicTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                singleLine = true,
                textStyle = TextStyle(
                    color = WaveSyncColors.TextPrimary,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Default
                ),
                cursorBrush = SolidColor(WaveSyncColors.PrimaryText),
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { innerTextField ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .clip(fieldShape)
                            .background(WaveSyncColors.Panel)
                            .border(1.dp, WaveSyncColors.Border, fieldShape)
                            .padding(start = 10.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = WaveIcons.Search,
                            contentDescription = null,
                            tint = WaveSyncColors.TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = "Search title, artist, or album",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = WaveSyncColors.TextSecondary,
                                    maxLines = 1
                                )
                            }
                            innerTextField()
                        }
                        if (searchQuery.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button) { searchQuery = "" },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = WaveIcons.Close,
                                    contentDescription = "Clear search",
                                    tint = WaveSyncColors.TextSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            )

            // Sort row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "${displayedTracks.size} TRACKS",
                    style = MaterialTheme.typography.labelSmall,
                    color = WaveSyncColors.TextSecondary
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "SORT",
                        style = MaterialTheme.typography.labelSmall,
                        color = WaveSyncColors.TextSecondary
                    )
                    SortOrder.entries.forEach { order ->
                        ConsoleChip(
                            label = order.label,
                            selected = sortOrder == order,
                            onClick = { sortOrder = order }
                        )
                    }
                }
            }

            when {
                isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = WaveSyncColors.PrimaryText,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                displayedTracks.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (allTracks.isEmpty()) {
                                "No audio files found on device"
                            } else {
                                "No matching tracks"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = WaveSyncColors.TextSecondary
                        )
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        contentPadding = PaddingValues(bottom = 8.dp)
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
        }
    }

    trackForPlaylist?.let { track ->
        AlertDialog(
            onDismissRequest = { trackForPlaylist = null },
            containerColor = WaveSyncColors.Surface,
            shape = RoundedCornerShape(14.dp),
            title = {
                Text(
                    text = "Add to Playlist",
                    style = MaterialTheme.typography.titleMedium,
                    color = WaveSyncColors.TextPrimary
                )
            },
            text = {
                if (playlists.isEmpty()) {
                    Text(
                        text = "No playlists yet. Create one from the Playlists screen.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = WaveSyncColors.TextSecondary
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .heightIn(max = 280.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        playlists.forEach { playlist ->
                            TextButton(
                                onClick = {
                                    onAddToPlaylist(playlist.id, track)
                                    trackForPlaylist = null
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                            ) {
                                Text(
                                    text = "${playlist.name} (${playlist.trackCount})",
                                    color = WaveSyncColors.PrimaryText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { trackForPlaylist = null },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Close", color = WaveSyncColors.PrimaryText)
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

    val cardShape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(WaveSyncColors.Surface)
            .border(1.dp, WaveSyncColors.Border, cardShape)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(WaveSyncColors.Elevated)
                .border(1.dp, WaveSyncColors.Border, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center
        ) {
            val bmp = artwork
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Album artwork for ${track.album}",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = WaveIcons.MusicNote,
                    contentDescription = null,
                    tint = WaveSyncColors.TextSecondary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                color = WaveSyncColors.TextPrimary,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${track.artist} · ${track.album}",
                color = WaveSyncColors.TextSecondary,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = formatTime(track.durationMs),
                color = WaveSyncColors.TextSecondary,
                style = MaterialTheme.typography.labelSmall.tabularDigits,
                fontFamily = FontFamily.Monospace
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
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
            ConsoleIconButton(
                icon = WaveIcons.Playlist,
                contentDescription = "Add ${track.title} to playlist",
                onClick = onAddPlaylist,
                iconTint = WaveSyncColors.PrimaryText,
                containerColor = WaveSyncColors.Elevated,
                borderColor = WaveSyncColors.Border,
                buttonSize = 48.dp,
                iconSize = 20.dp
            )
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
