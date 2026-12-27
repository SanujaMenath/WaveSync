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
 * Landscape DJ console:
 *
 *   Deck A (37%)  |  Central Mixer (26%)  |  Deck B (37%)
 *
 * The Activity is locked to landscape in AndroidManifest.xml; there is no
 * portrait stacked fallback. Both decks and the mixer stay visible at once.
 * Deck cards choose between the 130dp and 112dp jog from their measured card
 * height (see [ConsoleLayoutMath]) so 800x360 dp layouts stay unclipped with
 * 48dp touch targets.
 */
@Composable
fun ConsoleScreen(
    deckA: DeckController,
    deckB: DeckController,
    recorder: MixRecorder,
    spectrumState: MasterSpectrumState,
    limiterActive: Boolean,
    limiterGainReductionA: Float,
    limiterGainReductionB: Float,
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
            // BoxWithConstraints reports the card area after the outer 4dp
            // console padding; the layout helper expects the unpadded console
            // height, so add that padding back before choosing the gap.
            val gap = ConsoleLayoutMath.columnGapDp(
                maxHeight.value + ConsoleLayoutMath.OUTER_PADDING_DP * 2f
            ).dp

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
                    onTempoChange = { percent ->
                        WaveSyncDeckManager.onTempoChangedByUser(deckA)
                        deckA.changeTempo(percent)
                        WaveSyncDeckManager.updateSync()
                    },
                    onTempoReset = {
                        WaveSyncDeckManager.onTempoChangedByUser(deckA)
                        deckA.resetTempo()
                        WaveSyncDeckManager.updateSync()
                    },
                    onToggleSync = { WaveSyncDeckManager.toggleSync(deckA) },
                    limiterGainReductionDb = limiterGainReductionA,
                    modifier = Modifier
                        .weight(ConsoleLayoutMath.DECK_WEIGHT)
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
                        .weight(ConsoleLayoutMath.MIXER_WEIGHT)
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
                    onTempoChange = { percent ->
                        WaveSyncDeckManager.onTempoChangedByUser(deckB)
                        deckB.changeTempo(percent)
                        WaveSyncDeckManager.updateSync()
                    },
                    onTempoReset = {
                        WaveSyncDeckManager.onTempoChangedByUser(deckB)
                        deckB.resetTempo()
                        WaveSyncDeckManager.updateSync()
                    },
                    onToggleSync = { WaveSyncDeckManager.toggleSync(deckB) },
                    limiterGainReductionDb = limiterGainReductionB,
                    modifier = Modifier
                        .weight(ConsoleLayoutMath.DECK_B_WEIGHT)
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
