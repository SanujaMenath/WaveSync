package com.wavesync.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.wavesync.app.audio.AudioFilePicker
import com.wavesync.app.audio.DeckController
import com.wavesync.app.audio.MixRecorder
import com.wavesync.app.audio.PlaybackState
import com.wavesync.app.audio.RecordingState
import com.wavesync.app.audio.WaveformView
import com.wavesync.app.data.playlist.PlaylistRepository
import com.wavesync.app.service.WaveSyncDeckManager
import com.wavesync.app.service.WaveSyncPlaybackService
import com.wavesync.app.ui.library.LibraryScreen
import com.wavesync.app.ui.playlist.PlaylistsScreen
import com.wavesync.app.ui.theme.WaveSyncTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

private enum class WaveSyncTab(val label: String) {
    CONSOLE("Console"),
    LIBRARY("Library"),
    PLAYLISTS("Playlists")
}

class MainActivity : ComponentActivity() {

    external fun stringFromJNI(): String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        WaveSyncDeckManager.ensureInitialized()
        val deckA = WaveSyncDeckManager.deckA
        val deckB = WaveSyncDeckManager.deckB
        val recorder = WaveSyncDeckManager.mixRecorder
        val playlistRepository = PlaylistRepository(applicationContext)

        setContent {
            WaveSyncTheme {
                val scope = rememberCoroutineScope()
                var activeTab by remember { mutableStateOf(WaveSyncTab.CONSOLE) }
                var peakLevel by remember { mutableFloatStateOf(0f) }
                var limiterActive by remember { mutableStateOf(false) }

                val audioPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    Manifest.permission.READ_MEDIA_AUDIO
                } else {
                    Manifest.permission.READ_EXTERNAL_STORAGE
                }

                var hasAudioPermission by remember {
                    mutableStateOf(
                        ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            audioPermission
                        ) == PackageManager.PERMISSION_GRANTED
                    )
                }

                val permissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions()
                ) { results ->
                    hasAudioPermission = results[audioPermission] == true ||
                        ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            audioPermission
                        ) == PackageManager.PERMISSION_GRANTED
                }

                var hasLegacyWritePermission by remember {
                    mutableStateOf(
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
                            ContextCompat.checkSelfPermission(
                                this@MainActivity,
                                Manifest.permission.WRITE_EXTERNAL_STORAGE
                            ) == PackageManager.PERMISSION_GRANTED
                    )
                }

                val writePermissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { granted ->
                    hasLegacyWritePermission = granted
                    if (granted) {
                        WaveSyncDeckManager.startRecording(this@MainActivity)
                    }
                }

                val startRecording: () -> Unit = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
                        hasLegacyWritePermission
                    ) {
                        WaveSyncDeckManager.startRecording(this@MainActivity)
                    } else {
                        writePermissionLauncher.launch(
                            Manifest.permission.WRITE_EXTERNAL_STORAGE
                        )
                    }
                }

                val playlists by playlistRepository.observePlaylists()
                    .collectAsState(initial = emptyList())

                LaunchedEffect(deckA.playbackState) {
                    while (deckA.playbackState == PlaybackState.PLAYING) {
                        deckA.pollPlaybackState()
                        delay(100)
                    }
                    WaveSyncPlaybackService.notifyStateChanged(this@MainActivity)
                }

                LaunchedEffect(deckB.playbackState) {
                    while (deckB.playbackState == PlaybackState.PLAYING) {
                        deckB.pollPlaybackState()
                        delay(100)
                    }
                    WaveSyncPlaybackService.notifyStateChanged(this@MainActivity)
                }

                // Poll master output meter efficiently while either deck is playing.
                LaunchedEffect(deckA.playbackState, deckB.playbackState) {
                    val anyPlaying = deckA.playbackState == PlaybackState.PLAYING ||
                        deckB.playbackState == PlaybackState.PLAYING
                    while (anyPlaying &&
                        (deckA.playbackState == PlaybackState.PLAYING ||
                            deckB.playbackState == PlaybackState.PLAYING)
                    ) {
                        val rawPeak = deckA.getMasterPeakLevel()
                        peakLevel = (peakLevel * 0.7f).coerceAtLeast(rawPeak)
                        limiterActive = deckA.isMasterLimiterActive()
                        delay(60)
                    }
                    peakLevel = 0f
                    limiterActive = false
                }

                val pickerA = rememberLauncherForActivityResult(AudioFilePicker()) { uri ->
                    if (uri != null) {
                        try {
                            contentResolver.takePersistableUriPermission(
                                uri,
                                Intent.FLAG_GRANT_READ_URI_PERMISSION
                            )
                        } catch (_: SecurityException) {
                        }
                        deckA.selectTrack(this@MainActivity, uri)
                        WaveSyncPlaybackService.notifyStateChanged(this@MainActivity)
                    }
                }

                val pickerB = rememberLauncherForActivityResult(AudioFilePicker()) { uri ->
                    if (uri != null) {
                        try {
                            contentResolver.takePersistableUriPermission(
                                uri,
                                Intent.FLAG_GRANT_READ_URI_PERMISSION
                            )
                        } catch (_: SecurityException) {
                        }
                        deckB.selectTrack(this@MainActivity, uri)
                        WaveSyncPlaybackService.notifyStateChanged(this@MainActivity)
                    }
                }

                Scaffold(
                    containerColor = Color(0xFF121212),
                    bottomBar = {
                        NavigationBar(containerColor = Color(0xFF1A1A1A)) {
                            WaveSyncTab.entries.forEach { tab ->
                                NavigationBarItem(
                                    selected = activeTab == tab,
                                    onClick = { activeTab = tab },
                                    icon = {},
                                    label = { Text(tab.label) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedTextColor = Color(0xFF29B6F6),
                                        unselectedTextColor = Color(0xFFAAAAAA),
                                        indicatorColor = Color(0xFF252525)
                                    )
                                )
                            }
                        }
                    }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        when (activeTab) {
                            WaveSyncTab.CONSOLE -> {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = stringFromJNI(),
                                        style = MaterialTheme.typography.titleLarge,
                                        color = Color.White
                                    )

                                    DeckPanel(
                                        deck = deckA,
                                        accentColor = Color(0xFF29B6F6),
                                        onSelectTrack = { pickerA.launch(Unit) },
                                        onPlay = {
                                            deckA.play(this@MainActivity)
                                            WaveSyncPlaybackService.notifyStateChanged(this@MainActivity)
                                        },
                                        onPause = {
                                            deckA.pause()
                                            WaveSyncPlaybackService.notifyStateChanged(this@MainActivity)
                                        },
                                        onResume = {
                                            deckA.resume()
                                            WaveSyncPlaybackService.notifyStateChanged(this@MainActivity)
                                        },
                                        onStop = {
                                            deckA.stop()
                                            WaveSyncPlaybackService.notifyStateChanged(this@MainActivity)
                                        }
                                    )

                                    MixerPanel(
                                        crossfader = WaveSyncDeckManager.crossfader,
                                        onCrossfaderChange = { WaveSyncDeckManager.updateCrossfader(it) },
                                        masterVolume = WaveSyncDeckManager.masterVolume,
                                        onMasterVolumeChange = { WaveSyncDeckManager.updateMasterVolume(it) },
                                        peakLevel = peakLevel,
                                        limiterActive = limiterActive,
                                        recorder = recorder,
                                        onStartRecording = startRecording,
                                        onPauseRecording = { WaveSyncDeckManager.pauseRecording() },
                                        onResumeRecording = { WaveSyncDeckManager.resumeRecording() },
                                        onStopRecording = { WaveSyncDeckManager.stopRecording() }
                                    )

                                    DeckPanel(
                                        deck = deckB,
                                        accentColor = Color(0xFFEF5350),
                                        onSelectTrack = { pickerB.launch(Unit) },
                                        onPlay = {
                                            deckB.play(this@MainActivity)
                                            WaveSyncPlaybackService.notifyStateChanged(this@MainActivity)
                                        },
                                        onPause = {
                                            deckB.pause()
                                            WaveSyncPlaybackService.notifyStateChanged(this@MainActivity)
                                        },
                                        onResume = {
                                            deckB.resume()
                                            WaveSyncPlaybackService.notifyStateChanged(this@MainActivity)
                                        },
                                        onStop = {
                                            deckB.stop()
                                            WaveSyncPlaybackService.notifyStateChanged(this@MainActivity)
                                        }
                                    )
                                }
                            }

                            WaveSyncTab.LIBRARY -> {
                                LibraryScreen(
                                    hasAudioPermission = hasAudioPermission,
                                    onRequestPermission = {
                                        val perms = buildList {
                                            add(audioPermission)
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                                add(Manifest.permission.POST_NOTIFICATIONS)
                                            }
                                        }.toTypedArray()
                                        permissionLauncher.launch(perms)
                                    },
                                    playlists = playlists,
                                    onLoadToDeckA = { track ->
                                        deckA.selectTrack(track.uri, track.title, track.durationMs)
                                        WaveSyncPlaybackService.notifyStateChanged(this@MainActivity)
                                        activeTab = WaveSyncTab.CONSOLE
                                    },
                                    onLoadToDeckB = { track ->
                                        deckB.selectTrack(track.uri, track.title, track.durationMs)
                                        WaveSyncPlaybackService.notifyStateChanged(this@MainActivity)
                                        activeTab = WaveSyncTab.CONSOLE
                                    },
                                    onAddToPlaylist = { playlistId, track ->
                                        scope.launch {
                                            playlistRepository.addTrack(playlistId, track)
                                        }
                                    }
                                )
                            }

                            WaveSyncTab.PLAYLISTS -> {
                                PlaylistsScreen(
                                    repository = playlistRepository,
                                    playlists = playlists,
                                    onLoadToDeckA = { uri, title, dur ->
                                        deckA.selectTrack(uri, title, dur)
                                        WaveSyncPlaybackService.notifyStateChanged(this@MainActivity)
                                        activeTab = WaveSyncTab.CONSOLE
                                    },
                                    onLoadToDeckB = { uri, title, dur ->
                                        deckB.selectTrack(uri, title, dur)
                                        WaveSyncPlaybackService.notifyStateChanged(this@MainActivity)
                                        activeTab = WaveSyncTab.CONSOLE
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DeckPanel(
    deck: DeckController,
    accentColor: Color,
    onSelectTrack: () -> Unit,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit
) {
    val state = deck.playbackState
    val durationMs = deck.durationMs
    val displayPosMs = if (deck.isDraggingSlider) deck.dragPositionMs else deck.positionMs
    val context = LocalContext.current
    var effectsExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(deck.selectedSong, deck.waveformSelectionVersion) {
        deck.requestWaveform(context)
    }

    val sliderEnabled = durationMs > 0L &&
        (state == PlaybackState.PLAYING ||
            state == PlaybackState.PAUSED ||
            state == PlaybackState.STOPPED ||
            state == PlaybackState.COMPLETED)

    val canPlay = deck.selectedSong != null &&
        (state == PlaybackState.IDLE ||
            state == PlaybackState.STOPPED ||
            state == PlaybackState.COMPLETED ||
            state == PlaybackState.ERROR)

    val canPause = state == PlaybackState.PLAYING
    val canResume = state == PlaybackState.PAUSED
    val canStop = state == PlaybackState.PLAYING || state == PlaybackState.PAUSED

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E1E)),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = deck.label,
                    style = MaterialTheme.typography.titleMedium,
                    color = accentColor
                )
                Text(
                    text = state.name,
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFFBBBBBB)
                )
            }

            Text(
                text = deck.trackName,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White,
                maxLines = 1
            )

            WaveformView(
                peaks = deck.waveformData?.peaks,
                positionMs = displayPosMs,
                durationMs = durationMs,
                accentColor = accentColor,
                enabled = deck.selectedSong != null && durationMs > 0L,
                loading = deck.isWaveformLoading,
                onSeek = { targetMs -> deck.seekTo(targetMs) }
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = formatTime(displayPosMs),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFCCCCCC)
                )

                Slider(
                    value = if (durationMs > 0L) {
                        displayPosMs.toFloat().coerceIn(0f, durationMs.toFloat())
                    } else {
                        0f
                    },
                    onValueChange = { deck.onSliderDrag(it.toLong()) },
                    onValueChangeFinished = { deck.onSliderDragFinished() },
                    valueRange = 0f..(if (durationMs > 0L) durationMs.toFloat() else 1f),
                    enabled = sliderEnabled,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp)
                )

                Text(
                    text = formatTime(durationMs),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFCCCCCC)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Button(onClick = onSelectTrack, modifier = Modifier.weight(1f)) {
                    Text("Track")
                }
                Button(enabled = canPlay, onClick = onPlay, modifier = Modifier.weight(1f)) {
                    Text("Play")
                }
                Button(enabled = canPause, onClick = onPause, modifier = Modifier.weight(1f)) {
                    Text("Pause")
                }
                Button(enabled = canResume, onClick = onResume, modifier = Modifier.weight(1f)) {
                    Text("Res.")
                }
                OutlinedButton(enabled = canStop, onClick = onStop, modifier = Modifier.weight(1f)) {
                    Text("Stop")
                }
            }

            // Deck Volume
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "VOL ${(deck.volume * 100).toInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = accentColor,
                    modifier = Modifier.width(68.dp)
                )
                Slider(
                    value = deck.volume,
                    onValueChange = { deck.updateVolume(it) },
                    valueRange = 0f..1f,
                    modifier = Modifier.weight(1f)
                )
            }

            // 3-Band EQ
            EqSliderRow("LOW", deck.eqLowDb, accentColor) {
                deck.updateEq(lowDb = it)
            }
            EqSliderRow("MID", deck.eqMidDb, accentColor) {
                deck.updateEq(midDb = it)
            }
            EqSliderRow("HIGH", deck.eqHighDb, accentColor) {
                deck.updateEq(highDb = it)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { effectsExpanded = !effectsExpanded }) {
                    Text(
                        text = if (effectsExpanded) "FX Controls ▴" else "FX Controls ▾",
                        color = accentColor
                    )
                }
                TextButton(onClick = { deck.resetEq() }) {
                    Text("Reset EQ", color = accentColor)
                }
            }

            if (effectsExpanded) {
                EffectsSection(deck = deck, accentColor = accentColor)
            }
        }
    }
}

@Composable
private fun EffectsSection(
    deck: DeckController,
    accentColor: Color
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // Filter (LP / HP)
        EffectHeaderRow(
            title = "FILTER",
            enabled = deck.filterEnabled,
            accentColor = accentColor,
            onToggle = { deck.updateFilter(enabled = it) }
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = {
                    deck.updateFilter(mode = if (deck.filterMode == 0) 1 else 0)
                }
            ) {
                Text(
                    text = if (deck.filterMode == 0) "LP" else "HP",
                    color = accentColor
                )
            }
            Slider(
                value = deck.filterCutoff,
                onValueChange = { deck.updateFilter(cutoff = it) },
                valueRange = 0f..1f,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp)
            )
            Text(
                text = "${(deck.filterCutoff * 100).toInt()}%",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFCCCCCC),
                modifier = Modifier.width(44.dp)
            )
        }

        // Echo
        EffectHeaderRow(
            title = "ECHO",
            enabled = deck.echoEnabled,
            accentColor = accentColor,
            onToggle = { deck.updateEcho(enabled = it) }
        )
        FxSliderRow(
            label = "Delay",
            valueText = "${deck.echoDelayMs.toInt()} ms",
            value = deck.echoDelayMs,
            range = 50f..900f,
            accentColor = accentColor
        ) { deck.updateEcho(delayMs = it) }
        FxSliderRow(
            label = "Feedback",
            valueText = String.format(Locale.US, "%.2f", deck.echoFeedback),
            value = deck.echoFeedback,
            range = 0f..0.85f,
            accentColor = accentColor
        ) { deck.updateEcho(feedback = it) }
        FxSliderRow(
            label = "Mix",
            valueText = "${(deck.echoMix * 100).toInt()}%",
            value = deck.echoMix,
            range = 0f..1f,
            accentColor = accentColor
        ) { deck.updateEcho(mix = it) }

        // Reverb
        EffectHeaderRow(
            title = "REVERB",
            enabled = deck.reverbEnabled,
            accentColor = accentColor,
            onToggle = { deck.updateReverb(enabled = it) }
        )
        FxSliderRow(
            label = "Room",
            valueText = String.format(Locale.US, "%.2f", deck.reverbRoomSize),
            value = deck.reverbRoomSize,
            range = 0.1f..1f,
            accentColor = accentColor
        ) { deck.updateReverb(roomSize = it) }
        FxSliderRow(
            label = "Decay",
            valueText = String.format(Locale.US, "%.2f", deck.reverbDecay),
            value = deck.reverbDecay,
            range = 0f..0.85f,
            accentColor = accentColor
        ) { deck.updateReverb(decay = it) }
        FxSliderRow(
            label = "Mix",
            valueText = "${(deck.reverbMix * 100).toInt()}%",
            value = deck.reverbMix,
            range = 0f..1f,
            accentColor = accentColor
        ) { deck.updateReverb(mix = it) }

        // Flanger
        EffectHeaderRow(
            title = "FLANGER",
            enabled = deck.flangerEnabled,
            accentColor = accentColor,
            onToggle = { deck.updateFlanger(enabled = it) }
        )
        FxSliderRow(
            label = "Rate",
            valueText = String.format(Locale.US, "%.2f Hz", deck.flangerRateHz),
            value = deck.flangerRateHz,
            range = 0.1f..5f,
            accentColor = accentColor
        ) { deck.updateFlanger(rateHz = it) }
        FxSliderRow(
            label = "Depth",
            valueText = "${(deck.flangerDepth * 100).toInt()}%",
            value = deck.flangerDepth,
            range = 0f..1f,
            accentColor = accentColor
        ) { deck.updateFlanger(depth = it) }
        FxSliderRow(
            label = "Mix",
            valueText = "${(deck.flangerMix * 100).toInt()}%",
            value = deck.flangerMix,
            range = 0f..1f,
            accentColor = accentColor
        ) { deck.updateFlanger(mix = it) }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(onClick = { deck.resetEffects() }) {
                Text("Reset FX", color = accentColor)
            }
        }
    }
}

@Composable
private fun EffectHeaderRow(
    title: String,
    enabled: Boolean,
    accentColor: Color,
    onToggle: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = if (enabled) accentColor else Color(0xFFAAAAAA)
        )
        Switch(checked = enabled, onCheckedChange = onToggle)
    }
}

@Composable
private fun FxSliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    accentColor: Color,
    onValueChange: (Float) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFFBBBBBB),
            modifier = Modifier.width(56.dp)
        )
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = valueText,
            style = MaterialTheme.typography.labelSmall,
            color = accentColor,
            modifier = Modifier.width(60.dp)
        )
    }
}

@Composable
private fun EqSliderRow(
    label: String,
    valueDb: Float,
    accentColor: Color,
    onValueChange: (Float) -> Unit
) {
    val dbText = String.format(Locale.US, "%+.1f dB", valueDb)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFFCCCCCC),
            modifier = Modifier.width(42.dp)
        )
        Slider(
            value = valueDb,
            onValueChange = onValueChange,
            valueRange = -12f..12f,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = dbText,
            style = MaterialTheme.typography.labelSmall,
            color = accentColor,
            modifier = Modifier.width(56.dp)
        )
    }
}

@Composable
private fun MixerPanel(
    crossfader: Float,
    onCrossfaderChange: (Float) -> Unit,
    masterVolume: Float,
    onMasterVolumeChange: (Float) -> Unit,
    peakLevel: Float,
    limiterActive: Boolean,
    recorder: MixRecorder,
    onStartRecording: () -> Unit,
    onPauseRecording: () -> Unit,
    onResumeRecording: () -> Unit,
    onStopRecording: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF252525)),
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "MIXER",
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White
                )
                Text(
                    text = if (limiterActive) "LIMITER ACTIVE" else "HEADROOM OK",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (limiterActive) Color(0xFFFFB300) else Color(0xFF66BB6A)
                )
            }

            // Crossfader
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("A", color = Color(0xFF29B6F6), style = MaterialTheme.typography.labelMedium)
                Text(
                    text = String.format(Locale.US, "XF %.2f", crossfader),
                    color = Color(0xFFCCCCCC),
                    style = MaterialTheme.typography.labelSmall
                )
                Text("B", color = Color(0xFFEF5350), style = MaterialTheme.typography.labelMedium)
            }
            Slider(
                value = crossfader,
                onValueChange = onCrossfaderChange,
                valueRange = 0f..1f,
                modifier = Modifier.fillMaxWidth()
            )

            // Master Volume
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "MASTER ${(masterVolume * 100).toInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier.width(88.dp)
                )
                Slider(
                    value = masterVolume,
                    onValueChange = onMasterVolumeChange,
                    valueRange = 0f..1f,
                    modifier = Modifier.weight(1f)
                )
            }

            // Output Level Meter
            val meterFraction = peakLevel.coerceIn(0f, 1f)
            val meterColor = when {
                limiterActive || meterFraction > 0.92f -> Color(0xFFEF5350)
                meterFraction > 0.70f -> Color(0xFFFFB300)
                else -> Color(0xFF66BB6A)
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xFF3A3A3A))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(meterFraction)
                        .fillMaxHeight()
                        .background(meterColor)
                )
            }

            // Mix recording controls
            val recState = recorder.state
            val recColor = when (recState) {
                RecordingState.RECORDING -> Color(0xFFEF5350)
                RecordingState.PAUSED -> Color(0xFFFFB300)
                RecordingState.ERROR -> Color(0xFFEF5350)
                RecordingState.PREPARING,
                RecordingState.FINALIZING -> Color(0xFF29B6F6)
                RecordingState.IDLE -> Color(0xFFAAAAAA)
            }
            val recLabel = when (recState) {
                RecordingState.RECORDING -> "● REC"
                RecordingState.PAUSED -> "PAUSED"
                RecordingState.PREPARING -> "PREPARING..."
                RecordingState.FINALIZING -> "SAVING..."
                RecordingState.ERROR -> "ERROR"
                RecordingState.IDLE -> "IDLE"
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "MIX RECORDING",
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White
                )
                Text(
                    text = recLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = recColor
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Duration ${formatTime(recorder.durationMs)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFCCCCCC)
                )
                if (recorder.droppedFrames > 0L) {
                    Text(
                        text = "Dropped ${recorder.droppedFrames} frames",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFFFB300)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Button(
                    enabled = recState == RecordingState.IDLE ||
                        recState == RecordingState.ERROR,
                    onClick = onStartRecording,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Record")
                }
                Button(
                    enabled = recState == RecordingState.RECORDING,
                    onClick = onPauseRecording,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Pause")
                }
                Button(
                    enabled = recState == RecordingState.PAUSED,
                    onClick = onResumeRecording,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Resume")
                }
                OutlinedButton(
                    enabled = recState == RecordingState.RECORDING ||
                        recState == RecordingState.PAUSED ||
                        recState == RecordingState.PREPARING,
                    onClick = onStopRecording,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Stop")
                }
            }

            recorder.errorMessage?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFEF5350)
                )
            }
        }
    }
}

private fun formatTime(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.US, "%02d:%02d", minutes, seconds)
}
