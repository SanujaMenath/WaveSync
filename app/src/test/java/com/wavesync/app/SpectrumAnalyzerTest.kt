package com.wavesync.app

import com.wavesync.app.audio.SpectrumAnalyzer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class SpectrumAnalyzerTest {

    private fun stereoFrameForSine(
        frequencyHz: Double,
        amplitude: Float = 0.8f,
        frames: Int = SpectrumAnalyzer.FFT_SIZE,
        sampleRate: Int = SpectrumAnalyzer.STREAM_SAMPLE_RATE
    ): FloatArray {
        val samples = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val value = (amplitude * sin(2.0 * PI * frequencyHz * i / sampleRate)).toFloat()
            samples[i * 2] = value
            samples[i * 2 + 1] = value
        }
        return samples
    }

    private fun argMax(values: FloatArray): Int {
        var bestIndex = 0
        var bestValue = Float.NEGATIVE_INFINITY
        for (i in values.indices) {
            if (values[i] > bestValue) {
                bestValue = values[i]
                bestIndex = i
            }
        }
        return bestIndex
    }

    @Test
    fun silenceProducesZeroBandsAndPeaks() {
        val analyzer = SpectrumAnalyzer()
        repeat(5) {
            val frame = analyzer.processSilence()
            assertEquals(SpectrumAnalyzer.BAND_COUNT, frame.bands.size)
            assertEquals(SpectrumAnalyzer.BAND_COUNT, frame.peaks.size)
            assertTrue(frame.bands.all { it == 0f })
            assertTrue(frame.peaks.all { it == 0f })
        }
    }

    @Test
    fun oneKilohertzSineDominatesExpectedMidBand() {
        val analyzer = SpectrumAnalyzer()
        val samples = stereoFrameForSine(1000.0)
        val frame = analyzer.processStereoInterleaved(samples, samples.size)

        val dominantBand = argMax(frame.bands)
        assertTrue("Expected 1 kHz near band 15 but got $dominantBand", dominantBand in 14..16)
        assertTrue("Expected strong 1 kHz band", frame.bands[dominantBand] > 0.5f)
        assertTrue(frame.peaks[dominantBand] >= frame.bands[dominantBand])
        assertTrue(
            "Bass should be lower than the 1 kHz tone",
            frame.bands[0] < frame.bands[dominantBand]
        )
    }

    @Test
    fun lowAndHighTonesMapToBassAndTrebleRegions() {
        val lowAnalyzer = SpectrumAnalyzer()
        val lowSamples = stereoFrameForSine(80.0)
        val lowFrame = lowAnalyzer.processStereoInterleaved(lowSamples, lowSamples.size)
        val lowBand = argMax(lowFrame.bands)
        assertTrue("Expected 80 Hz in bass region, got band $lowBand", lowBand in 0..5)

        val highAnalyzer = SpectrumAnalyzer()
        val highSamples = stereoFrameForSine(8000.0)
        val highFrame = highAnalyzer.processStereoInterleaved(highSamples, highSamples.size)
        val highBand = argMax(highFrame.bands)
        assertTrue("Expected 8 kHz in treble region, got band $highBand", highBand in 21..27)
    }

    @Test
    fun repeatedSilenceLetsBarsAndPeaksDecayToZero() {
        val analyzer = SpectrumAnalyzer()
        val samples = stereoFrameForSine(440.0)
        val first = analyzer.processStereoInterleaved(samples, samples.size)
        assertTrue(first.bands.any { it > 0.2f })

        var last = first
        repeat(80) {
            last = analyzer.processSilence()
        }
        assertTrue(last.bands.all { it < 0.01f })
        assertTrue(last.peaks.all { it < 0.02f })
    }

    @Test
    fun attackSmoothingRisesOverConsecutiveFrames() {
        val analyzer = SpectrumAnalyzer()
        val samples = stereoFrameForSine(440.0)
        val first = analyzer.processStereoInterleaved(samples, samples.size)
        val second = analyzer.processStereoInterleaved(samples, samples.size)
        val band = argMax(second.bands)
        assertTrue(second.bands[band] > first.bands[band])
    }
}
