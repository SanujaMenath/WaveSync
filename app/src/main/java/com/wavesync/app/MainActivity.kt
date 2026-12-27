package com.wavesync.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.wavesync.app.audio.AudioFilePicker
import com.wavesync.app.audio.PlaybackState
import com.wavesync.app.data.playlist.PlaylistRepository
import com.wavesync.app.service.WaveSyncDeckManager
import com.wavesync.app.service.WaveSyncPlaybackService
import com.wavesync.app.ui.WaveSyncApp
import com.wavesync.app.ui.theme.WaveSyncTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    external fun stringFromJNI(): String

    override fun onCreate(savedInstanceState: Bundle?) {
        // The console always uses a dark palette, so force light system-bar icons
        // over the edge-to-edge dark background on every Android version.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)

        WaveSyncDeckManager.ensureInitialized(applicationContext)
        val deckA = WaveSyncDeckManager.deckA
        val deckB = WaveSyncDeckManager.deckB
        val recorder = WaveSyncDeckManager.mixRecorder
        val playlistRepository = PlaylistRepository(applicationContext)

        setContent {
            WaveSyncTheme {
                var limiterActive by remember { mutableStateOf(false) }
                var limiterGainReductionA by remember { mutableFloatStateOf(0f) }
                var limiterGainReductionB by remember { mutableFloatStateOf(0f) }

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

                // Keep deck position/state polling off the UI thread's blocking paths.
                LaunchedEffect(deckA.playbackState) {
                    while (deckA.playbackState == PlaybackState.PLAYING) {
                        deckA.pollPlaybackState()
                        WaveSyncDeckManager.updateSync()
                        delay(100)
                    }
                    WaveSyncDeckManager.updateSync()
                    WaveSyncPlaybackService.notifyStateChanged(this@MainActivity)
                }

                LaunchedEffect(deckB.playbackState) {
                    while (deckB.playbackState == PlaybackState.PLAYING) {
                        deckB.pollPlaybackState()
                        WaveSyncDeckManager.updateSync()
                        delay(100)
                    }
                    WaveSyncDeckManager.updateSync()
                    WaveSyncPlaybackService.notifyStateChanged(this@MainActivity)
                }

                // Drain the native mixed-output tap and run the FFT/band
                // analysis on a background dispatcher at ~30 Hz. Only the
                // resulting small frame is published to Compose state.
                LaunchedEffect(Unit) {
                    val spectrumState = WaveSyncDeckManager.masterSpectrumState
                    while (isActive) {
                        val active = deckA.playbackState == PlaybackState.PLAYING ||
                            deckB.playbackState == PlaybackState.PLAYING
                        val (frame, limiter, reductions) = withContext(Dispatchers.Default) {
                            val spectrum = WaveSyncDeckManager.sampleMasterSpectrum(active)
                            val limited = deckA.isMasterLimiterActive()
                            val reductionA = deckA.consumeLimiterGainReductionDb()
                            val reductionB = deckB.consumeLimiterGainReductionDb()
                            Triple(spectrum, limited, reductionA to reductionB)
                        }
                        spectrumState.update(frame)
                        limiterActive = limiter
                        val (reductionA, reductionB) = reductions
                        limiterGainReductionA = reductionA
                        limiterGainReductionB = reductionB
                        delay(33L)
                    }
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
                        deckA.requestBpmAnalysis(this@MainActivity)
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
                        deckB.requestBpmAnalysis(this@MainActivity)
                        WaveSyncPlaybackService.notifyStateChanged(this@MainActivity)
                    }
                }

                WaveSyncApp(
                    deckA = deckA,
                    deckB = deckB,
                    recorder = recorder,
                    playlistRepository = playlistRepository,
                    playlists = playlists,
                    hasAudioPermission = hasAudioPermission,
                    onRequestAudioPermission = {
                        val perms = buildList {
                            add(audioPermission)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                add(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }.toTypedArray()
                        permissionLauncher.launch(perms)
                    },
                    onPickTrackA = { pickerA.launch(Unit) },
                    onPickTrackB = { pickerB.launch(Unit) },
                    onStartRecording = startRecording,
                    onPauseRecording = { WaveSyncDeckManager.pauseRecording() },
                    onResumeRecording = { WaveSyncDeckManager.resumeRecording() },
                    onStopRecording = { WaveSyncDeckManager.stopRecording() },
                    spectrumState = WaveSyncDeckManager.masterSpectrumState,
                    limiterActive = limiterActive,
                    limiterGainReductionA = limiterGainReductionA,
                    limiterGainReductionB = limiterGainReductionB
                )
            }
        }
    }
}
