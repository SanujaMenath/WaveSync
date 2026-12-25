package com.wavesync.app.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Immutable-ish snapshot of the output spectrum. A fresh instance is published
 * for every analyzer update; arrays are never mutated after publication.
 */
data class SpectrumFrame(
    val bands: FloatArray,
    val peaks: FloatArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SpectrumFrame) return false
        return bands.contentEquals(other.bands) && peaks.contentEquals(other.peaks)
    }

    override fun hashCode(): Int {
        var result = bands.contentHashCode()
        result = 31 * result + peaks.contentHashCode()
        return result
    }

    companion object {
        fun silence(bandCount: Int = SpectrumAnalyzer.BAND_COUNT): SpectrumFrame =
            SpectrumFrame(FloatArray(bandCount), FloatArray(bandCount))
    }
}

/**
 * Pure-Kotlin real-FFT spectrum analyzer for the final mixed output.
 *
 * The audio callback only copies finished stereo frames into a lock-free
 * ring buffer. This class runs on a background thread with preallocated
 * buffers and a precomputed Hann window/twiddle table, produces 28 log-spaced
 * bands from 40 Hz to 16 kHz, and applies attack/release smoothing plus peak
 * hold suited to ~30 UI updates per second.
 */
class SpectrumAnalyzer(
    private val sampleRate: Int = STREAM_SAMPLE_RATE,
    val bandCount: Int = BAND_COUNT,
    private val fftSize: Int = FFT_SIZE,
    private val minFrequency: Float = MIN_FREQUENCY_HZ,
    private val maxFrequency: Float = MAX_FREQUENCY_HZ
) {
    init {
        require(fftSize >= 64 && (fftSize and (fftSize - 1)) == 0) {
            "fftSize must be a power of two >= 64"
        }
        require(bandCount > 0)
        require(minFrequency > 0f && maxFrequency > minFrequency)
        require(maxFrequency <= sampleRate / 2f)
    }

    private val mask = fftSize - 1
    private val halfSize = fftSize / 2

    private val history = FloatArray(fftSize)
    private var historyWrite = 0

    private val window = FloatArray(fftSize) { i ->
        val phase = 2.0 * PI * i / (fftSize - 1)
        (0.5 - 0.5 * cos(phase)).toFloat()
    }

    private val cosTable = FloatArray(halfSize) { k ->
        cos(2.0 * PI * k / fftSize).toFloat()
    }

    private val sinTable = FloatArray(halfSize) { k ->
        sin(2.0 * PI * k / fftSize).toFloat()
    }

    private val bitReversed = IntArray(fftSize).also { table ->
        val bits = Integer.numberOfTrailingZeros(fftSize)
        for (i in 0 until fftSize) {
            var x = i
            var reversed = 0
            for (b in 0 until bits) {
                reversed = (reversed shl 1) or (x and 1)
                x = x shr 1
            }
            table[i] = reversed
        }
    }

    private val fftReal = FloatArray(fftSize)
    private val fftImag = FloatArray(fftSize)

    private val bandStart = IntArray(bandCount)
    private val bandEnd = IntArray(bandCount)

    private val targetBands = FloatArray(bandCount)
    private val smoothedBands = FloatArray(bandCount)
    private val peakBands = FloatArray(bandCount)
    private val peakHoldFrames = IntArray(bandCount)

    init {
        val ratio = maxFrequency.toDouble() / minFrequency
        val half = fftSize / 2
        var previousEnd = 1
        for (band in 0 until bandCount) {
            val lowFreq = minFrequency * ratio.pow(band.toDouble() / bandCount)
            val highFreq = minFrequency * ratio.pow((band + 1).toDouble() / bandCount)
            val rawStart = (lowFreq * fftSize / sampleRate).roundToInt()
                .coerceIn(1, half - 1)
            val rawEnd = (highFreq * fftSize / sampleRate).roundToInt()
                .coerceIn(1, half)
            val start = max(previousEnd, rawStart).coerceAtMost(half - 1)
            val end = max(rawEnd, start + 1).coerceAtMost(half)
            bandStart[band] = start
            bandEnd[band] = end
            previousEnd = end
        }
    }

    /**
     * Feeds interleaved stereo samples from the native master-output tap and
     * returns a smoothed band/peak snapshot. Only the newest FFT window is used.
     */
    fun processStereoInterleaved(samples: FloatArray, sampleCount: Int): SpectrumFrame {
        val safeCount = sampleCount.coerceIn(0, samples.size)
        val frames = safeCount / 2
        if (frames <= 0) return processSilence()

        val firstFrame = max(0, frames - fftSize)
        var frame = firstFrame
        while (frame < frames) {
            val index = frame * 2
            val mono = (samples[index] + samples[index + 1]) * 0.5f
            history[historyWrite] = mono
            historyWrite = (historyWrite + 1) and mask
            frame++
        }

        computeSpectrum()
        return snapshot()
    }

    /**
     * Advances smoothing/peak-hold toward silence when no output exists.
     */
    fun processSilence(): SpectrumFrame {
        java.util.Arrays.fill(targetBands, 0f)
        applySmoothing()
        return snapshot()
    }

    fun reset() {
        history.fill(0f)
        historyWrite = 0
        targetBands.fill(0f)
        smoothedBands.fill(0f)
        peakBands.fill(0f)
        peakHoldFrames.fill(0)
    }

    private fun computeSpectrum() {
        var i = 0
        while (i < fftSize) {
            val sampleIndex = (historyWrite + i) and mask
            fftReal[i] = history[sampleIndex] * window[i]
            fftImag[i] = 0f
            i++
        }

        fft()

        // A full-scale sine produces a Hann-windowed FFT magnitude of N / 4.
        val magnitudeScale = 4f / fftSize
        for (band in 0 until bandCount) {
            var peakMagnitude = 0f
            var bin = bandStart[band]
            val end = bandEnd[band]
            while (bin < end) {
                val re = fftReal[bin]
                val im = fftImag[bin]
                val magnitude = sqrt(re * re + im * im)
                if (magnitude > peakMagnitude) peakMagnitude = magnitude
                bin++
            }

            val normalized = peakMagnitude * magnitudeScale
            val db = 20f * log10(max(normalized, 1e-6f))
            val linear = ((db - MIN_DB) / (MAX_DB - MIN_DB)).coerceIn(0f, 1f)
            targetBands[band] = linear.pow(1.1f)
        }

        applySmoothing()
    }

    private fun applySmoothing() {
        for (i in 0 until bandCount) {
            val target = targetBands[i]
            val current = smoothedBands[i]
            val next = if (target > current) {
                current + (target - current) * ATTACK_COEFFICIENT
            } else {
                current + (target - current) * RELEASE_COEFFICIENT
            }
            smoothedBands[i] = next

            val peak = peakBands[i]
            if (next >= peak) {
                peakBands[i] = next
                peakHoldFrames[i] = PEAK_HOLD_FRAMES
            } else if (peakHoldFrames[i] > 0) {
                peakHoldFrames[i]--
            } else {
                peakBands[i] = (peak - PEAK_DECAY_PER_FRAME).coerceAtLeast(next)
            }
        }
    }

    private fun snapshot(): SpectrumFrame =
        SpectrumFrame(smoothedBands.copyOf(), peakBands.copyOf())

    private fun fft() {
        var i = 0
        while (i < fftSize) {
            val j = bitReversed[i]
            if (i < j) {
                val tr = fftReal[i]
                fftReal[i] = fftReal[j]
                fftReal[j] = tr
                val ti = fftImag[i]
                fftImag[i] = fftImag[j]
                fftImag[j] = ti
            }
            i++
        }

        var length = 2
        while (length <= fftSize) {
            val half = length / 2
            val twiddleStep = fftSize / length
            var start = 0
            while (start < fftSize) {
                var k = 0
                while (k < half) {
                    val twiddle = k * twiddleStep
                    val wr = cosTable[twiddle]
                    val wi = -sinTable[twiddle]
                    val a = start + k
                    val b = a + half
                    val tr = fftReal[b] * wr - fftImag[b] * wi
                    val ti = fftReal[b] * wi + fftImag[b] * wr
                    fftReal[b] = fftReal[a] - tr
                    fftImag[b] = fftImag[a] - ti
                    fftReal[a] += tr
                    fftImag[a] += ti
                    k++
                }
                start += length
            }
            length = length shl 1
        }
    }

    companion object {
        const val BAND_COUNT = 28
        const val FFT_SIZE = 2048
        const val STREAM_SAMPLE_RATE = 44100
        const val MIN_FREQUENCY_HZ = 40f
        const val MAX_FREQUENCY_HZ = 16000f

        private const val MIN_DB = -65f
        private const val MAX_DB = 0f
        private const val ATTACK_COEFFICIENT = 0.65f
        private const val RELEASE_COEFFICIENT = 0.16f
        private const val PEAK_HOLD_FRAMES = 12
        private const val PEAK_DECAY_PER_FRAME = 0.012f
    }
}
