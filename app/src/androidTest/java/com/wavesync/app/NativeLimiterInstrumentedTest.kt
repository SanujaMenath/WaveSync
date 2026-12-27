package com.wavesync.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wavesync.app.audio.NativeAudioEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.sin

/**
 * Exercises the real native EQ + per-deck safety limiter through JNI and the
 * shared Oboe mixer callback on a physical device.
 */
@RunWith(AndroidJUnit4::class)
class NativeLimiterInstrumentedTest {

    private fun stereoChunk(amplitude: Float, phaseOffset: Int): FloatArray {
        val frames = 512
        return FloatArray(frames * 2) { index ->
            val frame = index / 2
            val angle = 2.0 * Math.PI * 440.0 * (frame + phaseOffset) / 44100.0
            (amplitude * sin(angle)).toFloat()
        }
    }

    @Test
    fun perDeckLimiterEngagesAndTelemetryReportsReduction() {
        System.loadLibrary("wavesync")
        val engine = NativeAudioEngine(0)
        try {
            engine.setEq(12f, 12f, 12f, 12f, 12f)
            assertTrue("Native stream should start", engine.start())

            var maxReductionDb = 0f
            var phase = 0
            repeat(40) {
                engine.sendAudioData(stereoChunk(0.95f, phase), 0, 1024)
                phase += 512
                maxReductionDb = maxOf(
                    maxReductionDb,
                    engine.consumeDeckLimiterReductionDb()
                )
                Thread.sleep(12L)
            }

            assertTrue(
                "Expected per-deck gain reduction > 0.5 dB, got $maxReductionDb",
                maxReductionDb > 0.5f
            )

            engine.pause()
            Thread.sleep(180L)
            assertEquals(
                0f,
                engine.consumeDeckLimiterReductionDb(),
                0.001f
            )
        } finally {
            engine.release()
        }
    }

    @Test
    fun deckLimiterTelemetryIsIndependentPerDeck() {
        System.loadLibrary("wavesync")
        val deckA = NativeAudioEngine(0)
        val deckB = NativeAudioEngine(1)
        try {
            deckA.setEq(12f, 12f, 12f, 12f, 12f)
            deckB.setEq(-12f, -12f, -12f, -12f, -12f)
            assertTrue(deckA.start())
            assertTrue(deckB.start())

            var reductionA = 0f
            var reductionB = 0f
            var phase = 0
            repeat(36) {
                deckA.sendAudioData(stereoChunk(0.95f, phase), 0, 1024)
                deckB.sendAudioData(stereoChunk(0.2f, phase), 0, 1024)
                phase += 512
                reductionA = maxOf(reductionA, deckA.consumeDeckLimiterReductionDb())
                reductionB = maxOf(reductionB, deckB.consumeDeckLimiterReductionDb())
                Thread.sleep(12L)
            }

            assertTrue("Deck A should be limited, got $reductionA", reductionA > 0.5f)
            assertEquals("Deck B should stay below the knee", 0f, reductionB, 0.01f)
        } finally {
            deckA.release()
            deckB.release()
        }
    }

    @Test
    fun releasedEngineReturnsZeroTelemetry() {
        System.loadLibrary("wavesync")
        val engine = NativeAudioEngine(0)
        engine.release()
        assertEquals(0f, engine.consumeDeckLimiterReductionDb(), 0.0001f)
    }
}
