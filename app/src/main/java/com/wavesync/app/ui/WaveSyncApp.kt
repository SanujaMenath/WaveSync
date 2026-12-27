package com.wavesync.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.wavesync.app.audio.DeckController
import com.wavesync.app.audio.MixRecorder
import com.wavesync.app.data.library.AudioTrack
import com.wavesync.app.data.playlist.PlaylistRepository
import com.wavesync.app.data.playlist.PlaylistSummary
import com.wavesync.app.service.WaveSyncPlaybackService
import com.wavesync.app.audio.MasterSpectrumState
import com.wavesync.app.ui.components.ConsoleIconButton
import com.wavesync.app.ui.components.WaveIcons
import com.wavesync.app.ui.components.rememberAudioOutputLabel
import com.wavesync.app.ui.console.ConsoleScreen
import com.wavesync.app.ui.library.LibraryScreen
import com.wavesync.app.ui.playlist.PlaylistsScreen
import com.wavesync.app.ui.theme.WaveSyncColors
import kotlinx.coroutines.launch

private enum class AppScreen {
    CONSOLE,
    LIBRARY,
    PLAYLISTS
}

@Composable
fun WaveSyncApp(
    deckA: DeckController,
    deckB: DeckController,
    recorder: MixRecorder,
    playlistRepository: PlaylistRepository,
    playlists: List<PlaylistSummary>,
    hasAudioPermission: Boolean,
    onRequestAudioPermission: () -> Unit,
    onPickTrackA: () -> Unit,
    onPickTrackB: () -> Unit,
    onStartRecording: () -> Unit,
    onPauseRecording: () -> Unit,
    onResumeRecording: () -> Unit,
    onStopRecording: () -> Unit,
    spectrumState: MasterSpectrumState,
    limiterActive: Boolean,
    limiterGainReductionA: Float,
    limiterGainReductionB: Float
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var screen by rememberSaveable { mutableStateOf(AppScreen.CONSOLE) }

    BackHandler(enabled = screen != AppScreen.CONSOLE) {
        screen = AppScreen.CONSOLE
    }

    val notifyService = {
        WaveSyncPlaybackService.notifyStateChanged(context)
    }

    val loadToDeckA: (AudioTrack) -> Unit = { track ->
        deckA.selectTrack(track.uri, track.title, track.durationMs, track.artist)
        deckA.requestBpmAnalysis(context)
        notifyService()
        screen = AppScreen.CONSOLE
    }
    val loadToDeckB: (AudioTrack) -> Unit = { track ->
        deckB.selectTrack(track.uri, track.title, track.durationMs, track.artist)
        deckB.requestBpmAnalysis(context)
        notifyService()
        screen = AppScreen.CONSOLE
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(WaveSyncColors.Background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        AppTopBar(
            screen = screen,
            onBack = { screen = AppScreen.CONSOLE },
            onOpenLibrary = { screen = AppScreen.LIBRARY },
            onOpenPlaylists = { screen = AppScreen.PLAYLISTS },
            onPickTrackA = {
                screen = AppScreen.CONSOLE
                onPickTrackA()
            },
            onPickTrackB = {
                screen = AppScreen.CONSOLE
                onPickTrackB()
            }
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            when (screen) {
                AppScreen.CONSOLE -> ConsoleScreen(
                    deckA = deckA,
                    deckB = deckB,
                    recorder = recorder,
                    spectrumState = spectrumState,
                    limiterActive = limiterActive,
                    limiterGainReductionA = limiterGainReductionA,
                    limiterGainReductionB = limiterGainReductionB,
                    onPickTrackA = onPickTrackA,
                    onPickTrackB = onPickTrackB,
                    onStartRecording = onStartRecording,
                    onPauseRecording = onPauseRecording,
                    onResumeRecording = onResumeRecording,
                    onStopRecording = onStopRecording
                )

                AppScreen.LIBRARY -> LibraryScreen(
                    hasAudioPermission = hasAudioPermission,
                    onRequestPermission = onRequestAudioPermission,
                    playlists = playlists,
                    onLoadToDeckA = loadToDeckA,
                    onLoadToDeckB = loadToDeckB,
                    onAddToPlaylist = { playlistId, track ->
                        scope.launch {
                            playlistRepository.addTrack(playlistId, track)
                        }
                    }
                )

                AppScreen.PLAYLISTS -> PlaylistsScreen(
                    repository = playlistRepository,
                    playlists = playlists,
                    onLoadToDeckA = { uri, title, dur, artist ->
                        deckA.selectTrack(uri, title, dur, artist)
                        deckA.requestBpmAnalysis(context)
                        notifyService()
                        screen = AppScreen.CONSOLE
                    },
                    onLoadToDeckB = { uri, title, dur, artist ->
                        deckB.selectTrack(uri, title, dur, artist)
                        deckB.requestBpmAnalysis(context)
                        notifyService()
                        screen = AppScreen.CONSOLE
                    }
                )
            }
        }
    }
}

@Composable
private fun AppTopBar(
    screen: AppScreen,
    onBack: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onPickTrackA: () -> Unit,
    onPickTrackB: () -> Unit
) {
    val routeLabel = rememberAudioOutputLabel()
    var menuExpanded by remember { mutableStateOf(false) }
    val density = LocalDensity.current

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (screen == AppScreen.CONSOLE) {
                WaveSyncWordmark()
            } else {
                ConsoleIconButton(
                    icon = WaveIcons.ArrowBack,
                    contentDescription = "Back to console",
                    onClick = onBack,
                    containerColor = WaveSyncColors.Elevated,
                    borderColor = WaveSyncColors.Border,
                    buttonSize = 48.dp,
                    iconSize = 20.dp
                )
                Text(
                    text = if (screen == AppScreen.LIBRARY) "Music Library" else "Playlists",
                    style = MaterialTheme.typography.titleMedium,
                    color = WaveSyncColors.TextPrimary
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            // Audio output route indicator.
            val routeShape = RoundedCornerShape(6.dp)
            Row(
                modifier = Modifier
                    .clip(routeShape)
                    .background(WaveSyncColors.Surface)
                    .border(1.dp, WaveSyncColors.Border, routeShape)
                    .padding(horizontal = 8.dp, vertical = 5.dp)
                    .semantics { contentDescription = "Audio output: $routeLabel" },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(WaveSyncColors.MutedText)
                )
                Text(
                    text = routeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = WaveSyncColors.TextPrimary,
                    maxLines = 1
                )
            }

            if (screen != AppScreen.LIBRARY) {
                ConsoleIconButton(
                    icon = WaveIcons.Library,
                    contentDescription = "Open music library",
                    onClick = onOpenLibrary,
                    containerColor = WaveSyncColors.Elevated,
                    borderColor = WaveSyncColors.Border,
                    iconTint = WaveSyncColors.PrimaryText,
                    buttonSize = 48.dp,
                    iconSize = 20.dp
                )
            }

            Box {
                ConsoleIconButton(
                    icon = WaveIcons.More,
                    contentDescription = "More options",
                    onClick = { menuExpanded = true },
                    containerColor = WaveSyncColors.Elevated,
                    borderColor = WaveSyncColors.Border,
                    iconTint = WaveSyncColors.PrimaryText,
                    buttonSize = 48.dp,
                    iconSize = 20.dp
                )

                if (menuExpanded) {
                    val yOffset = with(density) { 48.dp.roundToPx() }
                    Popup(
                        alignment = Alignment.TopEnd,
                        offset = IntOffset(0, yOffset),
                        onDismissRequest = { menuExpanded = false },
                        properties = PopupProperties(focusable = true)
                    ) {
                        val menuShape = RoundedCornerShape(14.dp)
                        Box(
                            modifier = Modifier
                                .width(236.dp)
                                .clip(menuShape)
                                .background(WaveSyncColors.Surface)
                                .border(1.dp, WaveSyncColors.Border, menuShape)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(WaveSyncColors.Surface)
                                    .padding(6.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                TopBarMenuItem(
                                    icon = WaveIcons.Library,
                                    label = "Music Library",
                                    onClick = {
                                        menuExpanded = false
                                        onOpenLibrary()
                                    }
                                )
                                TopBarMenuItem(
                                    icon = WaveIcons.Playlist,
                                    label = "Playlists",
                                    onClick = {
                                        menuExpanded = false
                                        onOpenPlaylists()
                                    }
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(1.dp)
                                        .background(WaveSyncColors.Border)
                                )
                                TopBarMenuItem(
                                    icon = WaveIcons.MusicNote,
                                    label = "Open file for Deck A",
                                    onClick = {
                                        menuExpanded = false
                                        onPickTrackA()
                                    }
                                )
                                TopBarMenuItem(
                                    icon = WaveIcons.MusicNote,
                                    label = "Open file for Deck B",
                                    onClick = {
                                        menuExpanded = false
                                        onPickTrackB()
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(WaveSyncColors.Border)
        )
    }
}

@Composable
private fun WaveSyncWordmark() {
    Row(
        modifier = Modifier.semantics(mergeDescendants = true) {
            contentDescription = "WaveSync"
        },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(width = 3.dp, height = 9.dp)
                    .clip(RoundedCornerShape(1.5.dp))
                    .background(WaveSyncColors.BrandPrimary)
            )
            Box(
                modifier = Modifier
                    .size(width = 3.dp, height = 17.dp)
                    .clip(RoundedCornerShape(1.5.dp))
                    .background(WaveSyncColors.BrandPrimary)
            )
            Box(
                modifier = Modifier
                    .size(width = 3.dp, height = 12.dp)
                    .clip(RoundedCornerShape(1.5.dp))
                    .background(WaveSyncColors.BrandPrimary)
            )
        }
        Text(
            text = "Wave",
            style = MaterialTheme.typography.titleMedium,
            color = WaveSyncColors.BrandPrimary
        )
        Text(
            text = "Sync",
            style = MaterialTheme.typography.titleMedium,
            color = WaveSyncColors.BrandAccent
        )
    }
}

@Composable
private fun TopBarMenuItem(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = WaveSyncColors.TextSecondary,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = WaveSyncColors.TextPrimary
        )
    }
}
