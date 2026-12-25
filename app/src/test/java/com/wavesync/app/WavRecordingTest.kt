package com.wavesync.app

import com.wavesync.app.audio.MixCaptureSource
import com.wavesync.app.audio.MixRecordingCore
import com.wavesync.app.audio.Pcm16Converter
import com.wavesync.app.audio.WavHeader
import com.wavesync.app.audio.WavSink
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

class WavRecordingTest {

    private class FakeSource : MixCaptureSource {
        val pending = ArrayDeque<Float>()
        var enabled = false
        var clearCount = 0
        var dropped = 0L

        fun enqueueFrames(vararg frames: Pair<Float, Float>) {
            for (frame in frames) {
                pending.addLast(frame.first)
                pending.addLast(frame.second)
            }
        }

        override fun setCaptureEnabled(enabled: Boolean) {
            this.enabled = enabled
            if (enabled) {
                dropped = 0
            }
        }

        override fun clearCaptureBuffer() {
            clearCount++
            pending.clear()
            dropped = 0
        }

        override fun readCapturedSamples(dest: FloatArray, maxSamples: Int): Int {
            val availableFrames = pending.size / 2
            val maxFrames = min(maxSamples, dest.size) / 2
            val frames = min(availableFrames, maxFrames)
            val samples = frames * 2
            for (i in 0 until samples) {
                dest[i] = pending.removeFirst()
            }
            return samples
        }

        override fun droppedFrames(): Long = dropped
    }

    private class FakeSink : WavSink {
        private val raw = ByteArrayOutputStream()
        var beginCount = 0
        var finalizeCount = 0
        var abortCount = 0
        var lastDataBytes = -1L
        var finalContent: ByteArray? = null
        var failOnBegin = false
        var failOnWrite = false

        override fun begin() {
            beginCount++
            if (failOnBegin) throw IOException("simulated MediaStore failure")
            raw.reset()
            raw.write(ByteArray(WavHeader.HEADER_SIZE))
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            if (failOnWrite) throw IOException("simulated write failure")
            raw.write(bytes, offset, length)
        }

        override fun finalizeRecording(dataBytes: Long) {
            finalizeCount++
            lastDataBytes = dataBytes
            val bytes = raw.toByteArray()
            val header = WavHeader.build(dataBytes)
            System.arraycopy(header, 0, bytes, 0, WavHeader.HEADER_SIZE)
            finalContent = bytes
        }

        override fun abort() {
            abortCount++
        }
    }

    @Test
    fun wavHeaderContainsCanonicalStereoPcmFields() {
        val dataBytes = 44100L * 4L
        val header = WavHeader.build(dataBytes)
        assertEquals(44, header.size)

        val buffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(header, 0, 4, Charsets.US_ASCII))
        assertEquals((36L + dataBytes).toInt(), buffer.getInt(4))
        assertEquals("WAVE", String(header, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(header, 12, 4, Charsets.US_ASCII))
        assertEquals(16, buffer.getInt(16))
        assertEquals(1.toShort(), buffer.getShort(20)) // PCM
        assertEquals(2.toShort(), buffer.getShort(22)) // stereo
        assertEquals(44100, buffer.getInt(24))
        assertEquals(44100 * 4, buffer.getInt(28)) // byte rate
        assertEquals(4.toShort(), buffer.getShort(32)) // block align
        assertEquals(16.toShort(), buffer.getShort(34)) // bits per sample
        assertEquals("data", String(header, 36, 4, Charsets.US_ASCII))
        assertEquals(dataBytes.toInt(), buffer.getInt(40))
        assertEquals(1000L, WavHeader.durationMs(dataBytes))
    }

    @Test
    fun wavHeaderRejectsInvalidSizes() {
        try {
            WavHeader.build(-1L)
            fail("negative data size must be rejected")
        } catch (_: IllegalArgumentException) {
        }

        try {
            WavHeader.build(0x1_0000_0000L)
            fail("oversized data must be rejected")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun pcm16ConversionIsLittleEndianAndClamps() {
        val input = floatArrayOf(0f, 1f, -1f, 2f, -2f, Float.NaN, 0.25f)
        val out = ByteArray(input.size * 2)
        val written = Pcm16Converter.floatSamplesToPcm16(input, input.size, out)
        assertEquals(input.size * 2, written)

        val shorts = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
            .asShortBuffer()
        val expected = shortArrayOf(0, 32767, -32767, 32767, -32767, 0, 8192)
        for (i in expected.indices) {
            assertEquals(expected[i].toInt(), shorts.get(i).toInt())
        }
        // Little-endian check for +32767 (0x7FFF).
        assertEquals(0xFF.toByte(), out[2])
        assertEquals(0x7F.toByte(), out[3])
    }

    @Test
    fun recordingPreservesStereoInterleavingAndPatchesHeaderOnStop() {
        val source = FakeSource()
        val sink = FakeSink()
        val core = MixRecordingCore(source, sink, chunkSamples = 8)

        core.begin()
        assertTrue(source.enabled)
        assertTrue(sink.beginCount == 1)

        source.enqueueFrames(
            0.5f to -0.5f,
            0.25f to -0.25f
        )
        assertEquals(8, core.pump()) // 2 frames * 2 samples * 2 bytes

        core.finish()
        assertFalse(source.enabled)
        assertEquals(1, sink.finalizeCount)
        assertEquals(8L, sink.lastDataBytes)
        assertEquals(2L, core.framesWritten)
        assertEquals(0L, core.durationMs)
    }

    @Test
    fun recordedFramesDurationAndStereoBytesAreConsistent() {
        val source = FakeSource()
        val sink = FakeSink()
        val core = MixRecordingCore(source, sink, chunkSamples = 16)

        core.begin()
        val frameCount = 44100
        val frames = Array(frameCount) { index ->
            val v = if (index % 2 == 0) 0.25f else -0.25f
            v to -v
        }
        source.enqueueFrames(*frames)
        var written: Int
        do {
            written = core.pump()
        } while (written > 0)

        core.finish()

        assertEquals(frameCount.toLong(), core.framesWritten)
        assertEquals(1000L, core.durationMs)
        assertEquals(frameCount * 4L, sink.lastDataBytes)

        val pcm = sink.finalContent!!
        assertEquals(WavHeader.HEADER_SIZE + frameCount * 4, pcm.size)
        val firstFrameLeft = ByteBuffer.wrap(pcm, WavHeader.HEADER_SIZE, 2)
            .order(ByteOrder.LITTLE_ENDIAN).short
        val firstFrameRight = ByteBuffer.wrap(pcm, WavHeader.HEADER_SIZE + 2, 2)
            .order(ByteOrder.LITTLE_ENDIAN).short
        assertTrue(firstFrameLeft > 0)
        assertTrue(firstFrameRight < 0)
        assertEquals(0x2000.toShort(), firstFrameLeft)
        assertEquals((-0x2000).toShort(), firstFrameRight)
    }

    @Test
    fun stopFlushesAllBufferedFramesWithoutWaitingForPump() {
        val source = FakeSource()
        val sink = FakeSink()
        val core = MixRecordingCore(source, sink, chunkSamples = 4)

        core.begin()
        source.enqueueFrames(
            0.1f to 0.1f,
            -0.1f to -0.1f,
            0.2f to 0.2f,
            0.3f to 0.3f,
            -0.4f to -0.4f
        )

        core.finish()

        assertEquals(5L, core.framesWritten)
        assertEquals(20L, sink.lastDataBytes)
        assertEquals(WavHeader.HEADER_SIZE + 20, sink.finalContent!!.size)
        assertTrue(source.pending.isEmpty())
    }

    @Test
    fun pauseAndResumeDoNotLoseBufferedAudioOrCumulativeDrops() {
        val source = FakeSource()
        val sink = FakeSink()
        val core = MixRecordingCore(source, sink, chunkSamples = 8)

        core.begin()
        source.enqueueFrames(0.2f to 0.2f, 0.3f to 0.3f)
        source.dropped = 7L
        core.pause()

        assertTrue(core.isPaused)
        assertFalse(source.enabled)
        assertEquals(2L, core.framesWritten)
        assertEquals(7L, core.totalDroppedFrames())
        assertEquals(0, core.pump()) // paused pump is a no-op

        core.resume()
        assertFalse(core.isPaused)
        assertTrue(source.enabled)
        source.enqueueFrames(0.4f to 0.4f, 0.5f to -0.5f)

        do {
            // pump until empty
        } while (core.pump() > 0)

        source.dropped = 3L
        core.finish()

        assertEquals(4L, core.framesWritten) // 2 before pause + 2 after resume
        assertEquals(16L, sink.lastDataBytes)
        assertEquals(10L, core.totalDroppedFrames()) // 7 base + 3 new
        assertTrue(source.pending.isEmpty())
    }

    @Test
    fun overflowDiagnosticsAreReportedWhileWrittenAudioStaysConsistent() {
        val source = FakeSource()
        val sink = FakeSink()
        val core = MixRecordingCore(source, sink, chunkSamples = 16)

        core.begin()
        source.enqueueFrames(
            0.1f to 0.1f,
            0.2f to 0.2f,
            0.3f to 0.3f
        )
        core.pump()
        source.dropped = 128L // frames dropped due to a full capture ring
        core.finish()

        assertEquals(3L, core.framesWritten)
        assertEquals(12L, sink.lastDataBytes)
        assertEquals(128L, core.totalDroppedFrames())
    }

    @Test
    fun destinationOpenFailureLeavesCaptureDisabledAndCanBeAborted() {
        val source = FakeSource()
        val sink = FakeSink().apply { failOnBegin = true }
        val core = MixRecordingCore(source, sink)

        try {
            core.begin()
            fail("expected sink failure")
        } catch (_: IOException) {
        }

        assertFalse(source.enabled)
        assertEquals(0, core.pump())
        core.abort()
        assertEquals(1, sink.abortCount)
        assertFalse(source.enabled)
    }

    @Test
    fun writeFailurePropagatesAndAbortDisablesCapture() {
        val source = FakeSource()
        val sink = FakeSink()
        val core = MixRecordingCore(source, sink, chunkSamples = 8)

        core.begin()
        source.enqueueFrames(0.25f to -0.25f)
        sink.failOnWrite = true

        try {
            core.pump()
            fail("expected write failure")
        } catch (_: IOException) {
        }

        core.abort()
        assertEquals(1, sink.abortCount)
        assertFalse(source.enabled)
    }

    @Test
    fun sinkReceivesPlaceholderHeaderBeforeFirstAudioWrite() {
        val source = FakeSource()
        val sink = FakeSink()
        val core = MixRecordingCore(source, sink, chunkSamples = 4)

        core.begin()
        assertTrue(sink.beginCount == 1)
        assertEquals(0L, core.dataBytes)
        source.enqueueFrames(0.1f to 0.1f)
        core.pump()
        core.finish()
        assertArrayEquals(
            WavHeader.build(4L),
            sink.finalContent!!.copyOfRange(0, WavHeader.HEADER_SIZE)
        )
    }
}
