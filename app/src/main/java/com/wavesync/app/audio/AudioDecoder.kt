
package com.wavesync.app.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToLong

/**
 * MediaExtractor/MediaCodec decoder that normalises any audio track to
 * interleaved stereo float at 44,100 Hz before it enters the native deck ring.
 *
 * - Handles 8/16/24/32-bit PCM and float codec output.
 * - Handles mono, stereo and multichannel source layouts (first two channels
 *   are kept for >2 channel files).
 * - Resamples arbitrary source rates (44.1/48/96 kHz etc.) with stateful
 *   cubic interpolation in [StereoResampler], including EOS tail flush.
 * - Seeks by extractor sync point + exact decode-and-discard to the requested
 *   source frame, returning the exact millisecond position actually reached.
 */
class AudioDecoder {

    private var extractor: MediaExtractor? = null
    private var decoder: MediaCodec? = null
    private var inputEosQueued: Boolean = false
    private var finished: Boolean = false
    private var pcmEncoding: Int = AudioFormat.ENCODING_PCM_16BIT

    private val resampler = StereoResampler(ResamplerMath.ENGINE_SAMPLE_RATE)
    private val pendingOutput = ArrayDeque<FloatArray>()

    var sampleRate: Int = ResamplerMath.ENGINE_SAMPLE_RATE
        private set

    var channelCount: Int = 2
        private set

    var durationMs: Long = 0L
        private set

    private data class RawPcm(
        val stereo: FloatArray,
        val frameCount: Int,
        val ptsUs: Long,
        val eos: Boolean
    )

    fun prepare(context: Context, uri: Uri): Boolean {
        release()

        sampleRate = ResamplerMath.ENGINE_SAMPLE_RATE
        channelCount = 2
        durationMs = 0L
        inputEosQueued = false
        finished = false
        pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
        pendingOutput.clear()
        resampler.reset(sampleRate)

        return try {
            val newExtractor = MediaExtractor()
            newExtractor.setDataSource(context, uri, null)
            extractor = newExtractor

            for (i in 0 until newExtractor.trackCount) {
                val format = newExtractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue

                if (mime.startsWith("audio/")) {
                    sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        .takeIf { it > 0 } ?: ResamplerMath.ENGINE_SAMPLE_RATE
                    channelCount = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        .takeIf { it > 0 } ?: 2
                    durationMs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                        format.getLong(MediaFormat.KEY_DURATION) / 1000L
                    } else {
                        0L
                    }
                    if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                        pcmEncoding = format.getInteger(MediaFormat.KEY_PCM_ENCODING)
                    }
                    resampler.reset(sampleRate)

                    newExtractor.selectTrack(i)

                    decoder = MediaCodec.createDecoderByType(mime).apply {
                        configure(format, null, null, 0)
                        start()
                    }
                    return true
                }
            }

            release()
            false
        } catch (e: Exception) {
            e.printStackTrace()
            release()
            false
        }
    }

    fun decodeNextChunk(): FloatArray? {
        if (pendingOutput.isNotEmpty()) return pendingOutput.removeFirst()
        if (finished) return null
        if (extractor == null || decoder == null) return null

        while (true) {
            val raw = decodeRawBuffer() ?: return null
            if (raw.frameCount > 0) {
                ensureResamplerSourceRate()
                val resampled = resampler.process(raw.stereo, raw.frameCount)
                if (raw.eos) {
                    val tail = resampler.flush()
                    finished = true
                    return concatenate(resampled, tail)
                }
                if (resampled.isNotEmpty()) return resampled
            } else if (raw.eos) {
                val tail = resampler.flush()
                finished = true
                return if (tail.isNotEmpty()) tail else null
            }
        }
    }

    /**
     * Exact seek: extractor jumps to the closest sync point, the codec is
     * flushed, and decoded source frames are discarded until [positionMs].
     * Remaining frames of the straddling codec buffer are resampled and kept
     * as the first output of the next decodeNextChunk() call.
     */
    fun seekTo(positionMs: Long): Long {
        val mediaExtractor = extractor ?: return 0L
        val mediaDecoder = decoder ?: return 0L

        val clampedMs = positionMs.coerceIn(
            0L,
            if (durationMs > 0L) durationMs else Long.MAX_VALUE
        )
        val targetUs = clampedMs * 1000L

        pendingOutput.clear()
        finished = false
        inputEosQueued = false

        mediaExtractor.seekTo(targetUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
        try {
            mediaDecoder.flush()
        } catch (_: IllegalStateException) {
            // Codec may already be in an error/released state.
        }
        resampler.reset(sampleRate)

        if (clampedMs <= 0L) return 0L

        val seekSyncUs = mediaExtractor.sampleTime
        var raw: RawPcm = decodeRawBuffer() ?: return clampedMs

        // The first output buffer may report an updated output format.
        ensureResamplerSourceRate()
        val targetFrame = ResamplerMath.sourceFrameAtMs(clampedMs, sampleRate)

        var fallbackCursor = if (seekSyncUs >= 0L) {
            (seekSyncUs.toDouble() * sampleRate / 1_000_000.0)
                .roundToLong().coerceAtLeast(0L)
        } else {
            0L
        }

        while (true) {
            val frameCount = raw.frameCount
            val startFrame = if (raw.ptsUs >= 0L) {
                (raw.ptsUs.toDouble() * sampleRate / 1_000_000.0)
                    .roundToLong().coerceAtLeast(0L)
            } else {
                fallbackCursor
            }
            val endFrame = startFrame + frameCount

            if (frameCount > 0) {
                if (targetFrame < startFrame) {
                    // Nearest sync was after the requested time: start here.
                    feedRawIntoPending(raw.stereo, frameCount)
                    if (raw.eos) finishAfterEosInSeek()
                    return ResamplerMath.msAtSourceFrame(startFrame, sampleRate)
                }
                fallbackCursor = endFrame
                if (targetFrame < endFrame) {
                    val skip = (targetFrame - startFrame).toInt().coerceIn(0, frameCount)
                    val remaining = frameCount - skip
                    if (remaining > 0) {
                        val sliced = raw.stereo.copyOfRange(skip * 2, frameCount * 2)
                        feedRawIntoPending(sliced, remaining)
                    }
                    if (raw.eos) finishAfterEosInSeek()
                    return ResamplerMath.msAtSourceFrame(targetFrame, sampleRate)
                }
                // Entire buffer is before the target: discard.
            }

            if (raw.eos) {
                val reachedMs = ResamplerMath.msAtSourceFrame(
                    fallbackCursor,
                    sampleRate
                )
                return reachedMs.coerceAtMost(clampedMs)
            }

            raw = decodeRawBuffer() ?: return ResamplerMath.msAtSourceFrame(
                fallbackCursor,
                sampleRate
            )
            ensureResamplerSourceRate()
        }
    }

    fun getAudioInfo(): String {
        val mediaExtractor = extractor
            ?: return "No audio information available"

        for (i in 0 until mediaExtractor.trackCount) {
            val format = mediaExtractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME)

            if (mime?.startsWith("audio/") == true) {
                return "Format: $mime\nSample Rate: $sampleRate Hz\nChannels: $channelCount"
            }
        }

        return "No audio track found"
    }

    fun release() {
        try {
            decoder?.stop()
        } catch (_: Exception) {
        }

        try {
            decoder?.release()
        } catch (_: Exception) {
        }

        decoder = null

        try {
            extractor?.release()
        } catch (_: Exception) {
        }

        extractor = null
        inputEosQueued = false
        finished = false
        pendingOutput.clear()
    }

    private fun ensureResamplerSourceRate() {
        val rate = sampleRate.takeIf { it > 0 } ?: ResamplerMath.ENGINE_SAMPLE_RATE
        if (resampler.currentSourceSampleRate() != rate) {
            resampler.reset(rate)
        }
    }

    private fun feedRawIntoPending(stereo: FloatArray, frameCount: Int) {
        val resampled = resampler.process(stereo, frameCount)
        if (resampled.isNotEmpty()) pendingOutput.addLast(resampled)
    }

    private fun finishAfterEosInSeek() {
        val tail = resampler.flush()
        if (tail.isNotEmpty()) pendingOutput.addLast(tail)
        finished = true
    }

    private fun decodeRawBuffer(): RawPcm? {
        val mediaExtractor = extractor ?: return null
        val mediaDecoder = decoder ?: return null
        val bufferInfo = MediaCodec.BufferInfo()

        while (true) {
            if (!inputEosQueued) {
                val inputIndex = mediaDecoder.dequeueInputBuffer(10_000)
                if (inputIndex >= 0) {
                    val inputBuffer = mediaDecoder.getInputBuffer(inputIndex)
                        ?: return null
                    inputBuffer.clear()
                    val sampleSize = mediaExtractor.readSampleData(inputBuffer, 0)
                    if (sampleSize < 0) {
                        mediaDecoder.queueInputBuffer(
                            inputIndex,
                            0,
                            0,
                            0,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM
                        )
                        inputEosQueued = true
                    } else {
                        val sampleTime = mediaExtractor.sampleTime
                        mediaDecoder.queueInputBuffer(
                            inputIndex,
                            0,
                            sampleSize,
                            sampleTime,
                            0
                        )
                        mediaExtractor.advance()
                    }
                }
            }

            val outputIndex = mediaDecoder.dequeueOutputBuffer(bufferInfo, 10_000)
            if (outputIndex >= 0) {
                val eos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                if (bufferInfo.size > 0) {
                    val outputBuffer = mediaDecoder.getOutputBuffer(outputIndex)
                    if (outputBuffer != null) {
                        updateOutputFormat(mediaDecoder.outputFormat)
                        outputBuffer.position(bufferInfo.offset)
                        outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                        val pcm = outputBuffer.slice().order(ByteOrder.LITTLE_ENDIAN)
                        val stereo = convertToStereo(pcm, bufferInfo.size)
                        val frames = stereo.size / 2
                        mediaDecoder.releaseOutputBuffer(outputIndex, false)
                        return RawPcm(stereo, frames, bufferInfo.presentationTimeUs, eos)
                    }
                }
                mediaDecoder.releaseOutputBuffer(outputIndex, false)
                if (eos) {
                    return RawPcm(FloatArray(0), 0, bufferInfo.presentationTimeUs, true)
                }
            } else if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                updateOutputFormat(mediaDecoder.outputFormat)
            }
        }
    }

    private fun updateOutputFormat(format: MediaFormat) {
        if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
            val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            if (rate > 0) sampleRate = rate
        }
        if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
            val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            if (channels > 0) channelCount = channels
        }
        if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
            pcmEncoding = format.getInteger(MediaFormat.KEY_PCM_ENCODING)
        }
    }

    private fun convertToStereo(source: ByteBuffer, byteCount: Int): FloatArray {
        val channels = channelCount.coerceAtLeast(1)
        val encoding = pcmEncoding
        val bytesPerSample = when (encoding) {
            AudioFormat.ENCODING_PCM_8BIT -> 1
            AudioFormat.ENCODING_PCM_16BIT -> 2
            ENCODING_PCM_24BIT_PACKED -> 3
            ENCODING_PCM_32BIT -> 4
            AudioFormat.ENCODING_PCM_FLOAT -> 4
            else -> 2
        }
        val totalSamples = byteCount / bytesPerSample
        val frames = totalSamples / channels
        if (frames <= 0) return FloatArray(0)

        val out = FloatArray(frames * 2)
        val sourceOrder = source.order()
        val littleEndian = ByteOrder.LITTLE_ENDIAN
        val useLittle = sourceOrder == littleEndian

        // Re-slice with explicit little-endian reads where the codec produced
        // native-order buffers (MediaCodec PCM is little-endian).
        val pcm = if (useLittle) source else source.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        for (frame in 0 until frames) {
            var left = 0f
            var right = 0f
            for (ch in 0 until channels) {
                val value = readSample(pcm, encoding)
                if (ch == 0) left = value
                if (ch == 1) right = value
            }
            if (channels == 1) right = left
            out[frame * 2] = left
            out[frame * 2 + 1] = right
        }
        return out
    }

    private fun readSample(buffer: ByteBuffer, encoding: Int): Float {
        return when (encoding) {
            AudioFormat.ENCODING_PCM_8BIT -> {
                val b = buffer.get().toInt() and 0xFF
                (b - 128) / 128.0f
            }

            AudioFormat.ENCODING_PCM_FLOAT -> {
                val v = buffer.float
                if (v.isFinite()) v.coerceIn(-1f, 1f) else 0f
            }

            ENCODING_PCM_24BIT_PACKED -> {
                val b0 = buffer.get().toInt() and 0xFF
                val b1 = buffer.get().toInt() and 0xFF
                val b2 = buffer.get().toInt() and 0xFF
                var value = b0 or (b1 shl 8) or (b2 shl 16)
                if ((value and 0x800000) != 0) value = value or 0xFF000000.toInt()
                value / 8388608.0f
            }

            ENCODING_PCM_32BIT -> {
                (buffer.int.toFloat()) / 2147483648.0f
            }

            else -> {
                // 16-bit PCM (default Android decoder output).
                val v = buffer.short
                v / 32768.0f
            }
        }
    }

    private fun concatenate(first: FloatArray, second: FloatArray): FloatArray? {
        return when {
            first.isEmpty() && second.isEmpty() -> null
            first.isEmpty() -> second
            second.isEmpty() -> first
            else -> {
                val out = FloatArray(first.size + second.size)
                System.arraycopy(first, 0, out, 0, first.size)
                System.arraycopy(second, 0, out, first.size, second.size)
                out
            }
        }
    }

    companion object {
        // MediaFormat PCM encodings introduced in API 31; numeric values are
        // stable and inlined so minSdk 26 builds do not require API guards.
        private const val ENCODING_PCM_24BIT_PACKED = 21
        private const val ENCODING_PCM_32BIT = 22
    }
}
