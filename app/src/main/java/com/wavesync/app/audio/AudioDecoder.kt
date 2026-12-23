
package com.wavesync.app.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AudioDecoder {

    private var extractor: MediaExtractor? = null
    private var decoder: MediaCodec? = null

    fun prepare(context: Context, uri: Uri): Boolean {
        release()

        return try {
            val newExtractor = MediaExtractor()

            newExtractor.setDataSource(
                context,
                uri,
                null
            )

            extractor = newExtractor

            for (i in 0 until newExtractor.trackCount) {
                val format = newExtractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue

                if (mime.startsWith("audio/")) {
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
                    mediaDecoder.queueInputBuffer(
                        inputIndex,
                        0,
                        0,
                        0,
                        MediaCodec.BUFFER_FLAG_END_OF_STREAM
                    )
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
                    outputBuffer.position(bufferInfo.offset)
                    outputBuffer.limit(bufferInfo.offset + bufferInfo.size)

                    val pcmBuffer = outputBuffer.slice()
                        .order(ByteOrder.LITTLE_ENDIAN)

                    val sampleCount = bufferInfo.size / 2
                    val samples = FloatArray(sampleCount)

                    for (i in 0 until sampleCount) {
                        val pcmSample = pcmBuffer.getShort()
                        samples[i] = pcmSample / 32768.0f
                    }

                    mediaDecoder.releaseOutputBuffer(outputIndex, false)

                    return samples
                }

                mediaDecoder.releaseOutputBuffer(outputIndex, false)

                if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                    return null
                }
            } else if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                continue
            }
        }
    }

    fun getAudioInfo(): String {
        val mediaExtractor = extractor
            ?: return "No audio information available"

        for (i in 0 until mediaExtractor.trackCount) {
            val format = mediaExtractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME)

            if (mime?.startsWith("audio/") == true) {
                val sampleRate = format.getInteger(
                    MediaFormat.KEY_SAMPLE_RATE
                )

                val channels = format.getInteger(
                    MediaFormat.KEY_CHANNEL_COUNT
                )

                return "Format: $mime\nSample Rate: $sampleRate Hz\nChannels: $channels"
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
    }
}
