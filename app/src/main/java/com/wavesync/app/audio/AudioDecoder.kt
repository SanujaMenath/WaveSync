
package com.wavesync.app.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder

class AudioDecoder {

    private var extractor: MediaExtractor? = null
    private var decoder: MediaCodec? = null
    private var inputEosQueued: Boolean = false

    var sampleRate: Int = 44100
        private set

    var channelCount: Int = 2
        private set

    var durationMs: Long = 0L
        private set

    fun prepare(context: Context, uri: Uri): Boolean {
        release()

        sampleRate = 44100
        channelCount = 2
        durationMs = 0L
        inputEosQueued = false

        return try {
            val newExtractor = MediaExtractor()

            newExtractor.setDataSource(context, uri, null)
            extractor = newExtractor

            for (i in 0 until newExtractor.trackCount) {
                val format = newExtractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue

                if (mime.startsWith("audio/")) {

                    sampleRate = format.getInteger(
                        MediaFormat.KEY_SAMPLE_RATE
                    )

                    channelCount = format.getInteger(
                        MediaFormat.KEY_CHANNEL_COUNT
                    )

                    durationMs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                        format.getLong(MediaFormat.KEY_DURATION) / 1000L
                    } else {
                        0L
                    }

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
        val mediaExtractor = extractor ?: return null
        val mediaDecoder = decoder ?: return null

        val bufferInfo = MediaCodec.BufferInfo()

        while (true) {
            val inputIndex = mediaDecoder.dequeueInputBuffer(10_000)

            if (inputIndex >= 0) {
                val inputBuffer = mediaDecoder.getInputBuffer(inputIndex)
                    ?: return null

                inputBuffer.clear()

                val sampleSize = mediaExtractor.readSampleData(inputBuffer, 0)

                if (sampleSize < 0) {
                    if (!inputEosQueued) {
                        mediaDecoder.queueInputBuffer(
                            inputIndex,
                            0,
                            0,
                            0,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM
                        )
                        inputEosQueued = true
                    } else {
                        mediaDecoder.queueInputBuffer(
                            inputIndex,
                            0,
                            0,
                            0,
                            0
                        )
                    }
                } else {
                    mediaDecoder.queueInputBuffer(
                        inputIndex,
                        0,
                        sampleSize,
                        mediaExtractor.sampleTime,
                        0
                    )

                    mediaExtractor.advance()
                }
            }

            val outputIndex = mediaDecoder.dequeueOutputBuffer(
                bufferInfo,
                10_000
            )

            if (outputIndex >= 0) {
                val outputBuffer = mediaDecoder.getOutputBuffer(outputIndex)

                if (outputBuffer != null && bufferInfo.size > 0) {
                    val outputFormat = mediaDecoder.outputFormat

                    if (outputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        sampleRate = outputFormat.getInteger(
                            MediaFormat.KEY_SAMPLE_RATE
                        )
                    }

                    if (outputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        channelCount = outputFormat.getInteger(
                            MediaFormat.KEY_CHANNEL_COUNT
                        )
                    }

                    outputBuffer.position(bufferInfo.offset)
                    outputBuffer.limit(bufferInfo.offset + bufferInfo.size)

                    val pcmBuffer = outputBuffer.slice()
                        .order(ByteOrder.LITTLE_ENDIAN)

                    val sampleCount = bufferInfo.size / 2
                    val rawSamples = FloatArray(sampleCount)

                    for (i in 0 until sampleCount) {
                        rawSamples[i] = pcmBuffer.getShort() / 32768.0f
                    }

                    mediaDecoder.releaseOutputBuffer(outputIndex, false)

                    // Normalize decoded PCM to interleaved stereo so the
                    // downstream engine always maintains L/R frame alignment.
                    return normalizeToStereo(rawSamples, channelCount)
                }

                mediaDecoder.releaseOutputBuffer(outputIndex, false)

                if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                    return null
                }

            } else if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val outputFormat = mediaDecoder.outputFormat

                if (outputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    sampleRate = outputFormat.getInteger(
                        MediaFormat.KEY_SAMPLE_RATE
                    )
                }

                if (outputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    channelCount = outputFormat.getInteger(
                        MediaFormat.KEY_CHANNEL_COUNT
                    )
                }
            }
        }
    }

    private fun normalizeToStereo(
        samples: FloatArray,
        sourceChannels: Int
    ): FloatArray {
        return when {
            sourceChannels == 1 -> {
                val out = FloatArray(samples.size * 2)
                for (i in samples.indices) {
                    val value = samples[i]
                    out[i * 2] = value
                    out[i * 2 + 1] = value
                }
                out
            }
            sourceChannels <= 2 -> samples
            else -> {
                val frames = samples.size / sourceChannels
                val out = FloatArray(frames * 2)
                for (frame in 0 until frames) {
                    val base = frame * sourceChannels
                    out[frame * 2] = samples[base]
                    out[frame * 2 + 1] = samples[base + 1]
                }
                out
            }
        }
    }

    fun seekTo(positionMs: Long): Long {
        val mediaExtractor = extractor ?: return 0L
        val mediaDecoder = decoder ?: return 0L

        val clampedMs = positionMs.coerceIn(0L, if (durationMs > 0L) durationMs else Long.MAX_VALUE)
        val targetUs = clampedMs * 1000L

        mediaExtractor.seekTo(targetUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
        inputEosQueued = false
        try {
            mediaDecoder.flush()
        } catch (_: IllegalStateException) {
            // Codec may need to be ignored if already released/stopped.
        }

        val actualUs = mediaExtractor.sampleTime
        return if (actualUs >= 0L) actualUs / 1000L else clampedMs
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
    }
}
