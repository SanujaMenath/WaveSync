package com.wavesync.app.audio

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Compose-observable holder for the latest master-output spectrum frame.
 * Updated from the main thread after analysis completes on a background
 * dispatcher; the spectrum Canvas reads [frame] inside its draw phase.
 */
@Stable
class MasterSpectrumState {
    var frame by mutableStateOf(SpectrumFrame.silence())
        private set

    fun update(newFrame: SpectrumFrame) {
        if (frame != newFrame) {
            frame = newFrame
        }
    }

    fun reset() {
        frame = SpectrumFrame.silence()
    }
}

/**
 * Drains the native final-mix SPSC ring into the preallocated analyzer.
 * [sample] is synchronized so only one consumer can ever touch the native
 * ring, even if an Activity is recreated while a previous sample is finishing.
 */
class MasterSpectrumSampler(
    private val reader: (FloatArray, Int) -> Int,
    sampleRate: Int = SpectrumAnalyzer.STREAM_SAMPLE_RATE
) {
    private val readBuffer = FloatArray(READ_BUFFER_SAMPLES)
    private val analyzer = SpectrumAnalyzer(sampleRate = sampleRate)

    @Synchronized
    fun sample(active: Boolean): SpectrumFrame {
        // Always drain so stale frames never accumulate while nothing plays.
        val readCount = reader(readBuffer, readBuffer.size)
        return if (active && readCount >= 2) {
            analyzer.processStereoInterleaved(readBuffer, readCount)
        } else {
            analyzer.processSilence()
        }
    }

    companion object {
        // Matches AudioMixerEngine::SPECTRUM_BUFFER_CAPACITY (in floats), so a
        // single poll can drain a full ring.
        private const val READ_BUFFER_SAMPLES = 16384
    }
}
