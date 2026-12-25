package com.wavesync.app.service

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import com.wavesync.app.audio.DeckController
import com.wavesync.app.audio.DeckControllerCaptureSource
import com.wavesync.app.audio.MasterSpectrumSampler
import com.wavesync.app.audio.MasterSpectrumState
import com.wavesync.app.audio.MixRecorder
import com.wavesync.app.audio.PlaybackState
import com.wavesync.app.audio.SpectrumFrame

/**
 * Process-scoped holder for both independent DJ decks and shared mixer state.
 * Prevents decks from being destroyed when MainActivity is recreated or moved to background.
 */
object WaveSyncDeckManager {
    init {
        System.loadLibrary("wavesync")
    }

    @Volatile
    private var initialized = false

    lateinit var deckA: DeckController
        private set

    lateinit var deckB: DeckController
        private set

    lateinit var mixRecorder: MixRecorder
        private set

    private lateinit var spectrumSampler: MasterSpectrumSampler

    val masterSpectrumState = MasterSpectrumState()

    var crossfader by mutableFloatStateOf(0.5f)
        private set

    var masterVolume by mutableFloatStateOf(0.8f)
        private set

    @Synchronized
    fun ensureInitialized() {
        if (initialized) return
        deckA = DeckController(label = "Deck A", deckIndex = 0)
        deckB = DeckController(label = "Deck B", deckIndex = 1)
        deckA.setCrossfader(crossfader)
        deckA.setMasterVolume(masterVolume)
        mixRecorder = MixRecorder(DeckControllerCaptureSource(deckA))
        spectrumSampler = MasterSpectrumSampler(
            reader = { buffer, maxSamples ->
                deckA.readMasterSpectrumSamples(buffer, maxSamples)
            }
        )
        initialized = true
    }

    @Synchronized
    fun sampleMasterSpectrum(active: Boolean): SpectrumFrame {
        ensureInitialized()
        return spectrumSampler.sample(active)
    }

    fun startRecording(context: Context) {
        ensureInitialized()
        mixRecorder.start(context)
    }

    fun pauseRecording() {
        if (initialized) mixRecorder.pause()
    }

    fun resumeRecording() {
        if (initialized) mixRecorder.resume()
    }

    fun stopRecording() {
        if (initialized) mixRecorder.stop()
    }

    fun updateCrossfader(value: Float) {
        ensureInitialized()
        val clamped = value.coerceIn(0f, 1f)
        crossfader = clamped
        deckA.setCrossfader(clamped)
    }

    fun updateMasterVolume(value: Float) {
        ensureInitialized()
        val clamped = value.coerceIn(0f, 1f)
        masterVolume = clamped
        deckA.setMasterVolume(clamped)
    }

    fun isAnyDeckPlaying(): Boolean {
        if (!initialized) return false
        return deckA.playbackState == PlaybackState.PLAYING ||
            deckB.playbackState == PlaybackState.PLAYING
    }

    fun isAnyDeckPaused(): Boolean {
        if (!initialized) return false
        return deckA.playbackState == PlaybackState.PAUSED ||
            deckB.playbackState == PlaybackState.PAUSED
    }

    fun recoverOutputStream(): Boolean {
        if (!initialized) return false
        return deckA.recoverMixerStream()
    }

    fun buildSessionTitle(): String {
        if (!initialized) return "WaveSync"
        val aPlaying = deckA.playbackState == PlaybackState.PLAYING
        val bPlaying = deckB.playbackState == PlaybackState.PLAYING
        return when {
            aPlaying && bPlaying -> "Deck A + Deck B"
            aPlaying -> deckA.trackName
            bPlaying -> deckB.trackName
            deckA.playbackState == PlaybackState.PAUSED -> deckA.trackName
            deckB.playbackState == PlaybackState.PAUSED -> deckB.trackName
            else -> "WaveSync Mixer"
        }
    }

    fun buildSessionSubtitle(): String {
        if (!initialized) return "Ready"
        val aPlaying = deckA.playbackState == PlaybackState.PLAYING
        val bPlaying = deckB.playbackState == PlaybackState.PLAYING
        return when {
            aPlaying && bPlaying -> "A: ${deckA.trackName} | B: ${deckB.trackName}"
            aPlaying -> "Deck A • Playing"
            bPlaying -> "Deck B • Playing"
            deckA.playbackState == PlaybackState.PAUSED || deckB.playbackState == PlaybackState.PAUSED -> "Paused"
            else -> "Idle"
        }
    }
}
