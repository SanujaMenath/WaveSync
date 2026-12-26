package com.wavesync.app.audio

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/**
 * Pure-Kotlin source-rate conversion to interleaved stereo 44.1 kHz float.
 *
 * MediaCodec decodes arbitrary files at their native rate/channel layout. The
 * native deck ring is fixed at 44,100 Hz stereo, so decoded PCM must be
 * normalised and resampled off the audio thread before being written to the
 * ring. This stream resampler keeps phase/history across calls and uses
 * 4-point Catmull-Rom (cubic Hermite) interpolation. Pitch/speed relationships
 * are preserved (one output frame represents 1/44100 s of source track time).
 */
object ResamplerMath {
    const val ENGINE_SAMPLE_RATE = 44100

    fun sourceFramesPerOutput(
        sourceSampleRate: Int,
        targetSampleRate: Int = ENGINE_SAMPLE_RATE
    ): Double {
        if (sourceSampleRate <= 0 || targetSampleRate <= 0) return 1.0
        return sourceSampleRate.toDouble() / targetSampleRate.toDouble()
    }

    fun expectedOutputFrames(
        sourceFrames: Long,
        sourceSampleRate: Int,
        targetSampleRate: Int = ENGINE_SAMPLE_RATE
    ): Long {
        if (sourceFrames <= 0L || sourceSampleRate <= 0 || targetSampleRate <= 0) return 0L
        return ceil(sourceFrames.toDouble() * targetSampleRate / sourceSampleRate).toLong()
    }

    fun sourceFrameAtMs(positionMs: Long, sourceSampleRate: Int): Long {
        if (positionMs <= 0L || sourceSampleRate <= 0) return 0L
        return Math.round(positionMs.toDouble() * sourceSampleRate / 1000.0)
    }

    fun msAtSourceFrame(frame: Long, sourceSampleRate: Int): Long {
        if (frame <= 0L || sourceSampleRate <= 0) return 0L
        return Math.round(frame.toDouble() * 1000.0 / sourceSampleRate)
    }
}

class StereoResampler(
    private val targetSampleRate: Int = ResamplerMath.ENGINE_SAMPLE_RATE
) {
    private var sourceSampleRate: Int = targetSampleRate
    private var buffer = FloatArray(8192)
    private var bufferStartFrame: Long = 0L
    private var bufferFrames: Int = 0
    private var totalInputFrames: Long = 0L
    private var sourceRatio: Double = 1.0
    private var nextOutputFrame: Long = 0L
    private var flushed: Boolean = false

    fun reset(newSourceSampleRate: Int) {
        sourceSampleRate = if (newSourceSampleRate > 0) newSourceSampleRate else targetSampleRate
        sourceRatio = ResamplerMath.sourceFramesPerOutput(sourceSampleRate, targetSampleRate)
        bufferStartFrame = 0L
        bufferFrames = 0
        totalInputFrames = 0L
        nextOutputFrame = 0L
        flushed = false
    }

    private fun nextPositionFrames(): Double =
        nextOutputFrame.toDouble() * sourceRatio

    fun currentSourceSampleRate(): Int = sourceSampleRate

    /**
     * Appends interleaved stereo source frames and returns all resampled
     * output frames that can be produced with the available data. The last
     * two source frames stay buffered for the interpolation look-ahead.
     */
    fun process(
        interleavedStereo: FloatArray,
        frameCount: Int = interleavedStereo.size / 2
    ): FloatArray {
        if (frameCount <= 0 || flushed) return EMPTY
        val framesToAppend = minOf(frameCount, interleavedStereo.size / 2)
        if (framesToAppend <= 0) return EMPTY

        ensureCapacity(bufferFrames + framesToAppend)
        System.arraycopy(
            interleavedStereo,
            0,
            buffer,
            bufferFrames * 2,
            framesToAppend * 2
        )
        bufferFrames += framesToAppend
        totalInputFrames += framesToAppend.toLong()

        val estimateFrames = ceil(framesToAppend / sourceRatio).toInt() + 8
        var out = FloatArray(max(16, estimateFrames) * 2)
        var outFrames = 0

        while (true) {
            val positionFrames = nextPositionFrames()
            val idx = floor(positionFrames).toLong()
            if (idx < bufferStartFrame || idx + 2L >= totalInputFrames) break
            val rel = (idx - bufferStartFrame).toInt()
            val relPrev = (rel - 1).coerceAtLeast(0)
            val frac = (positionFrames - idx).toFloat()

            val y0L = buffer[relPrev * 2]
            val y1L = buffer[rel * 2]
            val y2L = buffer[(rel + 1) * 2]
            val y3L = buffer[(rel + 2) * 2]
            val y0R = buffer[relPrev * 2 + 1]
            val y1R = buffer[rel * 2 + 1]
            val y2R = buffer[(rel + 1) * 2 + 1]
            val y3R = buffer[(rel + 2) * 2 + 1]

            if ((outFrames + 1) * 2 > out.size) {
                out = out.copyOf(out.size * 2)
            }
            out[outFrames * 2] = cubicHermite(y0L, y1L, y2L, y3L, frac)
            out[outFrames * 2 + 1] = cubicHermite(y0R, y1R, y2R, y3R, frac)
            outFrames += 1
            nextOutputFrame += 1L
        }

        compactHistory()
        return if (outFrames == 0) EMPTY else out.copyOf(outFrames * 2)
    }

    /**
     * Emits the remaining tail after end-of-stream, clamping interpolation
     * taps past the final frame to the last available frame.
     */
    fun flush(): FloatArray {
        if (flushed) return EMPTY
        flushed = true
        if (bufferFrames <= 0 || totalInputFrames <= 0L) return EMPTY
        var out = FloatArray(64)
        var outFrames = 0

        val endPosition = totalInputFrames.toDouble() - 1e-9
        while (nextPositionFrames() < endPosition) {
            val positionFrames = nextPositionFrames()
            val idxDouble = floor(positionFrames)
            val idx = idxDouble.toLong().coerceAtLeast(0L)
            val frac = (positionFrames - idxDouble).toFloat()
            val rel = (idx - bufferStartFrame).toInt().coerceIn(0, bufferFrames - 1)
            val relPrev = (rel - 1).coerceAtLeast(0)
            val relNext = (rel + 1).coerceAtMost(bufferFrames - 1)
            val relNext2 = (rel + 2).coerceAtMost(bufferFrames - 1)

            if ((outFrames + 1) * 2 > out.size) {
                out = out.copyOf(out.size * 2)
            }
            val left = cubicHermite(
                buffer[relPrev * 2],
                buffer[rel * 2],
                buffer[relNext * 2],
                buffer[relNext2 * 2],
                frac
            )
            val right = cubicHermite(
                buffer[relPrev * 2 + 1],
                buffer[rel * 2 + 1],
                buffer[relNext * 2 + 1],
                buffer[relNext2 * 2 + 1],
                frac
            )
            out[outFrames * 2] = left
            out[outFrames * 2 + 1] = right
            outFrames += 1
            nextOutputFrame += 1L
        }

        return if (outFrames == 0) EMPTY else out.copyOf(outFrames * 2)
    }

    private fun compactHistory() {
        if (bufferFrames <= 0) return
        val neededStart = floor(nextPositionFrames()).toLong().minus(1L).coerceAtLeast(0L)
        val drop = (neededStart - bufferStartFrame).toInt()
        if (drop <= 0) return
        val safeDrop = drop.coerceAtMost(bufferFrames)
        val remaining = bufferFrames - safeDrop
        if (remaining > 0) {
            System.arraycopy(buffer, safeDrop * 2, buffer, 0, remaining * 2)
        }
        bufferFrames = remaining
        bufferStartFrame += safeDrop.toLong()
    }

    private fun ensureCapacity(requiredFrames: Int) {
        val requiredFloats = requiredFrames * 2
        if (buffer.size >= requiredFloats) return
        var newSize = max(buffer.size * 2, requiredFloats)
        if (newSize % 2 != 0) newSize += 1
        buffer = buffer.copyOf(newSize)
    }

    private fun cubicHermite(
        y0: Float,
        y1: Float,
        y2: Float,
        y3: Float,
        t: Float
    ): Float {
        val t2 = t * t
        val t3 = t2 * t
        val value = 0.5f * (
            (2.0f * y1) +
                (-y0 + y2) * t +
                (2.0f * y0 - 5.0f * y1 + 4.0f * y2 - y3) * t2 +
                (-y0 + 3.0f * y1 - 3.0f * y2 + y3) * t3
            )
        if (!value.isFinite()) return 0f
        if (abs(value) > 1.5f) return value.coerceIn(-1.5f, 1.5f)
        return value.coerceIn(-1.0f, 1.0f)
    }

    companion object {
        private val EMPTY = FloatArray(0)
    }
}
