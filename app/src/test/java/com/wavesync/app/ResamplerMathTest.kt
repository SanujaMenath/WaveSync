package com.wavesync.app

import com.wavesync.app.audio.ResamplerMath
import com.wavesync.app.audio.StereoResampler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sin

class ResamplerMathTest {

    @Test
    fun sourceRateConversionsComputeExpectedFrameCounts() {
        assertEquals(1.0, ResamplerMath.sourceFramesPerOutput(44100, 44100), 1e-12)
        assertEquals(48000.0 / 44100.0, ResamplerMath.sourceFramesPerOutput(48000), 1e-12)
        assertEquals(96000.0 / 44100.0, ResamplerMath.sourceFramesPerOutput(96000), 1e-12)
        assertEquals(1.0, ResamplerMath.sourceFramesPerOutput(0, 44100), 1e-12)

        assertEquals(44100L, ResamplerMath.expectedOutputFrames(44100L, 44100))
        assertEquals(44100L, ResamplerMath.expectedOutputFrames(48000L, 48000))
        assertEquals(44100L, ResamplerMath.expectedOutputFrames(96000L, 96000))
        assertEquals(0L, ResamplerMath.expectedOutputFrames(0L, 48000))
        assertEquals(0L, ResamplerMath.expectedOutputFrames(100L, 0))

        assertEquals(48000L, ResamplerMath.sourceFrameAtMs(1_000L, 48000))
        assertEquals(1_000L, ResamplerMath.msAtSourceFrame(48000L, 48000))
        assertEquals(0L, ResamplerMath.sourceFrameAtMs(-5L, 48000))
        assertEquals(0L, ResamplerMath.msAtSourceFrame(-1L, 48000))
    }

    @Test
    fun sameRateStereoPassesThroughBitExactWithFlush() {
        val frames = 100
        val input = FloatArray(frames * 2)
        for (i in 0 until frames) {
            input[i * 2] = sin(i * 0.1f).toFloat()
            input[i * 2 + 1] = (i / 100f) - 0.5f
        }

        val resampler = StereoResampler(44100)
        resampler.reset(44100)
        val first = resampler.process(input, frames)
        val tail = resampler.flush()
        val all = first + tail

        assertEquals(frames * 2, all.size)
        for (i in input.indices) {
            assertEquals("sample $i", input[i], all[i], 0.00001f)
        }
        assertTrue(resampler.process(input, frames).isEmpty())
        assertTrue(resampler.flush().isEmpty())
    }

    @Test
    fun chunkedProcessingMatchesSingleChunkFor48kSource() {
        val frames = 24000 // 0.5 s at 48 kHz
        val input = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val t = i / 48000.0
            val sample = sin(2.0 * PI * 1000.0 * t).toFloat()
            input[i * 2] = sample
            input[i * 2 + 1] = sample * 0.5f
        }

        val oneShot = StereoResampler(44100).apply { reset(48000) }
        val oneShotOut = oneShot.process(input, frames) + oneShot.flush()

        val chunked = StereoResampler(44100).apply { reset(48000) }
        val outputParts = ArrayList<Float>()
        var offsetFrames = 0
        val chunkFrames = 997
        while (offsetFrames < frames) {
            val take = minOf(chunkFrames, frames - offsetFrames)
            val chunk = input.copyOfRange(
                offsetFrames * 2,
                (offsetFrames + take) * 2
            )
            outputParts += chunked.process(chunk, take).toList()
            offsetFrames += take
        }
        outputParts += chunked.flush().toList()

        val expectedFrames = ceil(frames * 44100.0 / 48000.0).toInt()
        assertEquals(expectedFrames * 2, oneShotOut.size)
        assertEquals(expectedFrames * 2, outputParts.size)
        for (i in oneShotOut.indices) {
            assertEquals("sample $i", oneShotOut[i], outputParts[i], 0.00001f)
        }
    }

    @Test
    fun resampling48kSineProduces44100HzCorrectFrequencyAndChannels() {
        val frames = 48000 // 1.0 s at 48 kHz -> 1.0 s at 44.1 kHz
        val input = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val t = i / 48000.0
            val left = sin(2.0 * PI * 1000.0 * t).toFloat()
            input[i * 2] = left
            input[i * 2 + 1] = left * 0.5f
        }

        val resampler = StereoResampler(44100).apply { reset(48000) }
        var output = FloatArray(0)
        var offsetFrames = 0
        while (offsetFrames < frames) {
            val take = minOf(4096, frames - offsetFrames)
            val chunk = input.copyOfRange(
                offsetFrames * 2,
                (offsetFrames + take) * 2
            )
            output += resampler.process(chunk, take)
            offsetFrames += take
        }
        output += resampler.flush()

        val outFrames = output.size / 2
        assertEquals(44100, outFrames)
        var maxError = 0f
        var maxErrorRight = 0f
        for (i in 10 until outFrames - 10) {
            val expected = sin(2.0 * PI * 1000.0 * i / 44100.0).toFloat()
            maxError = maxOf(maxError, abs(output[i * 2] - expected))
            maxErrorRight = maxOf(maxErrorRight, abs(output[i * 2 + 1] - expected * 0.5f))
        }
        assertTrue("left max error $maxError", maxError < 0.01f)
        assertTrue("right max error $maxErrorRight", maxErrorRight < 0.01f)
    }

    @Test
    fun resampling96kImpulseLandsAtExpectedOutputPosition() {
        val frames = 9600
        val input = FloatArray(frames * 2)
        val impulseFrame = 4800 // 50 ms at 96 kHz
        input[impulseFrame * 2] = 1f
        input[impulseFrame * 2 + 1] = -1f

        val resampler = StereoResampler(44100).apply { reset(96000) }
        val first = resampler.process(input, frames)
        val tail = resampler.flush()
        val all = first + tail

        val expectedFrames = ceil(frames * 44100.0 / 96000.0).toInt()
        assertEquals(4410, expectedFrames)
        assertEquals(expectedFrames * 2, all.size)

        // 4800 / (96000/44100) = 2205 output frames.
        var bestIndex = -1
        var bestValue = 0f
        for (i in 0 until all.size / 2) {
            if (abs(all[i * 2]) > bestValue) {
                bestValue = abs(all[i * 2])
                bestIndex = i
            }
        }
        assertEquals(2205, bestIndex)
        assertEquals(1f, all[bestIndex * 2], 0.001f)
        assertEquals(-1f, all[bestIndex * 2 + 1], 0.001f)
    }

    @Test
    fun emptyInputAndFlushReturnEmpty() {
        val resampler = StereoResampler(44100)
        resampler.reset(48000)
        assertTrue(resampler.process(FloatArray(0), 0).isEmpty())
        assertTrue(resampler.flush().isEmpty())
        val tiny = floatArrayOf(0.1f, 0.2f, 0.3f, 0.4f)
        assertTrue(resampler.process(tiny, 2).isEmpty())
        assertTrue(resampler.process(tiny, 2).isEmpty())

        // A two-frame input without enough look-ahead yields only the tail
        // during flush; once flushed no further output is produced.
        val tinyFlush = StereoResampler(44100).apply { reset(44100) }
        assertTrue(tinyFlush.process(tiny, 2).isEmpty())
        val tail = tinyFlush.flush()
        assertTrue(tail.isNotEmpty())
        assertTrue(tinyFlush.process(tiny, 2).isEmpty())
        assertTrue(tinyFlush.flush().isEmpty())
    }
}
