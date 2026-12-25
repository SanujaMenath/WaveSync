package com.wavesync.app.ui.console

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.wavesync.app.audio.DeckController
import com.wavesync.app.audio.MasterSpectrumState
import com.wavesync.app.audio.MixRecorder
import com.wavesync.app.service.WaveSyncDeckManager
import com.wavesync.app.service.WaveSyncPlaybackService
import com.wavesync.app.ui.theme.WaveSyncColors

/**
 * V2 landscape DJ console:
 *
 *   Deck A (38%)  |  Central Mixer (24%)  |  Deck B (38%)
 *
 * The Activity is locked to landscape in AndroidManifest.xml; there is no
 * portrait stacked fallback. Both decks and the mixer stay visible at once and
 * scale their internal spacing to the available landscape height.
 */
@Composable
fun ConsoleScreen(
    deckA: DeckController,
    deckB: DeckController,
    recorder: MixRecorder,
    spectrumState: MasterSpectrumState,
    limiterActive: Boolean,
    onPickTrackA: () -> Unit,
    onPickTrackB: () -> Unit,
    onStartRecording: () -> Unit,
    onPauseRecording: () -> Unit,
    onResumeRecording: () -> Unit,
    onStopRecording: () -> Unit
) {
    val context = LocalContext.current
    var effectsDeckIndex by rememberSaveable { mutableStateOf<Int?>(null) }

    val notifyService = {
        WaveSyncPlaybackService.notifyStateChanged(context)
    }

    BackHandler(enabled = effectsDeckIndex != null) {
        effectsDeckIndex = null
    }

    Box(modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp)
        ) {
            val gap = if (maxHeight < 300.dp) 4.dp else 6.dp

            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(gap)
            ) {
                DeckCard(
                    deck = deckA,
                    isDeckA = true,
                    accentColor = WaveSyncColors.DeckA,
                    onPickTrack = onPickTrackA,
                    onPlay = {
                        deckA.play(context)
                        notifyService()
                    },
                    onPause = {
                        deckA.pause()
                        notifyService()
                    },
                    onResume = {
                        deckA.resume()
                        notifyService()
                    },
                    onStop = {
                        deckA.stop()
                        notifyService()
                    },
                    onOpenEffects = { effectsDeckIndex = 0 },
                    modifier = Modifier
                        .weight(0.38f)
                        .fillMaxHeight()
                )

                CentralMixer(
                    crossfader = WaveSyncDeckManager.crossfader,
                    onCrossfaderChange = { WaveSyncDeckManager.updateCrossfader(it) },
                    masterVolume = WaveSyncDeckManager.masterVolume,
                    onMasterVolumeChange = { WaveSyncDeckManager.updateMasterVolume(it) },
                    spectrumState = spectrumState,
                    limiterActive = limiterActive,
                    recorder = recorder,
                    onStartRecording = onStartRecording,
                    onPauseRecording = onPauseRecording,
                    onResumeRecording = onResumeRecording,
                    onStopRecording = onStopRecording,
                    modifier = Modifier
                        .weight(0.24f)
                        .fillMaxHeight()
                )

                DeckCard(
                    deck = deckB,
                    isDeckA = false,
                    accentColor = WaveSyncColors.DeckB,
                    onPickTrack = onPickTrackB,
                    onPlay = {
                        deckB.play(context)
                        notifyService()
                    },
                    onPause = {
                        deckB.pause()
                        notifyService()
                    },
                    onResume = {
                        deckB.resume()
                        notifyService()
                    },
                    onStop = {
                        deckB.stop()
                        notifyService()
                    },
                    onOpenEffects = { effectsDeckIndex = 1 },
                    modifier = Modifier
                        .weight(0.38f)
                        .fillMaxHeight()
                )
            }
        }

        effectsDeckIndex?.let { index ->
            val isDeckA = index == 0
            val deck = if (isDeckA) deckA else deckB
            val accent = if (isDeckA) WaveSyncColors.DeckA else WaveSyncColors.DeckB
            DeckEffectsOverlay(
                deck = deck,
                accentColor = accent,
                isDeckA = isDeckA,
                onDismiss = { effectsDeckIndex = null }
            )
        }
    }
}
