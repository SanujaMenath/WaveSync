package com.wavesync.app

import com.wavesync.app.audio.BeatMath
import com.wavesync.app.audio.BpmDetector
import com.wavesync.app.audio.BpmEstimate
import com.wavesync.app.audio.BpmRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class BpmDetectorTest {

    private fun syntheticTrack(
        bpm: Double,
        seconds: Double,
        sampleRate: Int = 11025,
        firstBeatSec: Double = 0.1,
        noiseAmplitude: Float = 0f,
        seed: Int = 7
    ): FloatArray {
        val total = (seconds * sampleRate).toInt()
        val out = FloatArray(total)
        val random = Random(seed)
        if (noiseAmplitude > 0f) {
            for (i in 0 until total) {
                out[i] = (random.nextFloat() * 2f - 1f) * noiseAmplitude
            }
        }
        val period = 60.0 / bpm
        var beat = firstBeatSec
        while (beat < seconds - 0.05) {
            val start = (beat * sampleRate).toInt()
            val burst = (sampleRate * 0.015).toInt().coerceAtLeast(8)
            for (k in 0 until burst) {
                val idx = start + k
                if (idx >= total) break
                val envelope = exp(-k / (burst * 0.25))
                val tone = sin(2.0 * PI * 1000.0 * k / sampleRate)
                out[idx] += (envelope * tone * 0.9).toFloat()
            }
            beat += period
        }
        return out
    }

    @Test
    fun detectsStandardClickTemposWithConfidence() {
        val cases = listOf(
            90.0 to 0.1,
            120.0 to 0.25,
            128.0 to 0.05,
            174.0 to 0.15
        )
        for ((bpm, offset) in cases) {
            val samples = syntheticTrack(bpm, 10.0, firstBeatSec = offset)
            val estimate = BpmDetector.detect(samples, 11025)
            assertNotNull("no estimate for $bpm", estimate)
            assertEquals("bpm $bpm", bpm.toFloat(), estimate!!.bpm, 0.75f)
            assertTrue(
                "confidence $bpm = ${estimate.confidence}",
                estimate.confidence >= BpmRepository.MIN_SYNC_CONFIDENCE
            )
            assertTrue(estimate.confidence <= 1f)
            assertTrue(estimate.beatAnchorMs >= 0f)
            val periodMs = BeatMath.beatDurationMs(estimate.bpm)
            assertTrue("anchor $bpm", estimate.beatAnchorMs < periodMs)
        }
    }

    @Test
    fun reportsBeatPhaseAnchorNearFirstBeat() {
        val bpm = 120.0
        val offsetSec = 0.25
        val samples = syntheticTrack(bpm, 12.0, firstBeatSec = offsetSec)
        val estimate = BpmDetector.detect(samples, 11025)
        assertNotNull(estimate)
        assertEquals(bpm.toFloat(), estimate!!.bpm, 0.5f)
        val periodMs = BeatMath.beatDurationMs(estimate.bpm)
        val expectedPhase = ((offsetSec * 1000.0) % periodMs) / periodMs
        val actualPhase = estimate.beatAnchorMs / periodMs
        var diff = abs(actualPhase - expectedPhase)
        if (diff > 0.5f) diff = 1f - diff
        // 32 phase bins = 15.6 ms per bin at 120 BPM; allow bin width + hop jitter.
        val diffMs = diff * periodMs
        assertTrue(
            "anchor=${estimate.beatAnchorMs}ms expectedPhase=$expectedPhase actual=$actualPhase diff=${diffMs}ms",
            diffMs < 30f
        )
    }

    @Test
    fun octaveAmbiguityPrefersTrueBeatPeriod() {
        // 100 BPM should not be reported as its half (50 is out of range) or double (200).
        val samples = syntheticTrack(100.0, 10.0)
        val estimate = BpmDetector.detect(samples, 11025)
        assertNotNull(estimate)
        assertEquals(100f, estimate!!.bpm, 1.0f)
        assertFalse(abs(estimate.bpm - 200f) < 1f)
    }

    @Test
    fun lowConfidenceNoiseIsRejectedOrBelowSyncGate() {
        val random = Random(1234)
        val samples = FloatArray(11025 * 8) {
            (random.nextFloat() * 2f - 1f) * 0.25f
        }
        val estimate = BpmDetector.detect(samples, 11025)
        if (estimate != null) {
            assertTrue(
                "noise confidence ${estimate.confidence} bpm=${estimate.bpm}",
                estimate.confidence < BpmRepository.MIN_SYNC_CONFIDENCE
            )
        }
    }

    @Test
    fun silentOrTooShortInputReturnsNull() {
        assertNull(BpmDetector.detect(FloatArray(0), 11025))
        assertNull(BpmDetector.detect(FloatArray(100), 11025))
        assertNull(BpmDetector.detect(FloatArray(11025 * 3), 11025))
        assertNull(BpmDetector.detect(FloatArray(11025 * 3) { 1f }, 0))
    }

    @Test
    fun cachedBpmEncodingRoundTripsAndRejectsCorruption() {
        val estimate = BpmEstimate(
            bpm = 128.5f,
            confidence = 0.87f,
            beatAnchorMs = 123.4f,
            analyzedDurationMs = 60_000L
        )
        val encoded = BpmRepository.encode(estimate, isTapOverride = true)
        assertTrue(encoded.startsWith("v1|"))
        val decoded = BpmRepository.decode(encoded)
        assertNotNull(decoded)
        assertEquals(estimate.bpm, decoded!!.bpm, 0.001f)
        assertEquals(estimate.confidence, decoded.confidence, 0.001f)
        assertEquals(estimate.beatAnchorMs, decoded.beatAnchorMs, 0.001f)
        assertEquals(estimate.analyzedDurationMs, decoded.analyzedDurationMs)
        assertTrue(encoded.endsWith("|1"))

        assertNull(BpmRepository.decode(""))
        assertNull(BpmRepository.decode("v0|128|0.8|100|60000|0"))
        assertNull(BpmRepository.decode("v1|not-a-float|0.8|100|60000|0"))
        assertNull(BpmRepository.decode("v1|-10|0.8|100|60000|0"))
        assertNull(BpmRepository.decode("v1|128|0.8|NaN|60000|0"))
        assertNull(BpmRepository.decode("v1|128|0.8|100|-1|0"))

        val clamped = BpmRepository.decode("v1|128|1.7|-4|60000|0")
        assertNotNull(clamped)
        assertEquals(1f, clamped!!.confidence, 0.0001f)
        assertEquals(0f, clamped.beatAnchorMs, 0.0001f)
    }

    @Test
    fun tapTempoOverrideRoundsTappedBpmAndAnchor() {
        // Mirrors DeckController.registerTapTempo math without Android timing.
        val intervalsNanos = listOf(500_000_000L, 500_000_000L, 500_000_000L)
        val averageNs = intervalsNanos.average()
        val bpm = (60_000_000_000.0 / averageNs).toFloat()
        assertEquals(120f, bpm, 0.001f)
        val beatMs = BeatMath.beatDurationMs(bpm)
        val positionMs = 1_250L
        val anchor = (positionMs.toDouble() % beatMs.toDouble()).toFloat()
        assertEquals(250f, anchor, 0.001f)
        val estimate = BpmEstimate(bpm, 1f, anchor, 0L)
        assertEquals(
            anchor,
            BpmRepository.decode(BpmRepository.encode(estimate, true))!!.beatAnchorMs,
            0.001f
        )
    }
}
