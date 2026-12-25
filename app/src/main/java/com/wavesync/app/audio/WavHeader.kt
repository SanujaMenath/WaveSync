package com.wavesync.app.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure builder for canonical stereo 16-bit PCM WAV headers.
 */
object WavHeader {
    const val HEADER_SIZE = 44
    const val DEFAULT_SAMPLE_RATE = 44100
    const val DEFAULT_CHANNELS = 2
    const val DEFAULT_BITS_PER_SAMPLE = 16

    private const val MAX_RIFF_DATA_BYTES = 0xFFFFFFFFL - 36L

    fun build(
        dataBytes: Long,
        sampleRate: Int = DEFAULT_SAMPLE_RATE,
        channels: Int = DEFAULT_CHANNELS,
        bitsPerSample: Int = DEFAULT_BITS_PER_SAMPLE
    ): ByteArray {
        require(sampleRate > 0) { "sampleRate must be positive" }
        require(channels > 0) { "channels must be positive" }
        require(bitsPerSample > 0 && bitsPerSample % 8 == 0) {
            "bitsPerSample must be a positive multiple of 8"
        }
        require(dataBytes >= 0L) { "dataBytes must not be negative" }
        require(dataBytes <= MAX_RIFF_DATA_BYTES) {
            "WAV data exceeds 4 GiB RIFF limit"
        }

        val blockAlign = channels * (bitsPerSample / 8)
        val byteRate = sampleRate.toLong() * blockAlign.toLong()

        val buffer = ByteBuffer.allocate(HEADER_SIZE)
            .order(ByteOrder.LITTLE_ENDIAN)

        buffer.put("RIFF".toByteArray(Charsets.US_ASCII))
        buffer.putInt((36L + dataBytes).toInt())
        buffer.put("WAVE".toByteArray(Charsets.US_ASCII))

        buffer.put("fmt ".toByteArray(Charsets.US_ASCII))
        buffer.putInt(16) // PCM fmt chunk size
        buffer.putShort(1) // PCM audio format
        buffer.putShort(channels.toShort())
        buffer.putInt(sampleRate)
        buffer.putInt(byteRate.toInt())
        buffer.putShort(blockAlign.toShort())
        buffer.putShort(bitsPerSample.toShort())

        buffer.put("data".toByteArray(Charsets.US_ASCII))
        buffer.putInt(dataBytes.toInt())

        return buffer.array()
    }

    fun durationMs(
        dataBytes: Long,
        sampleRate: Int = DEFAULT_SAMPLE_RATE,
        channels: Int = DEFAULT_CHANNELS,
        bitsPerSample: Int = DEFAULT_BITS_PER_SAMPLE
    ): Long {
        val blockAlign = channels * (bitsPerSample / 8)
        val bytesPerSecond = sampleRate.toLong() * blockAlign.toLong()
        if (bytesPerSecond <= 0L || dataBytes <= 0L) return 0L
        return (dataBytes * 1000L) / bytesPerSecond
    }
}

/**
 * Converts non-interleaved normalized float samples to interleaved little-endian
 * signed 16-bit PCM bytes. Pure and allocation-free when buffers are reused.
 */
object Pcm16Converter {
    fun floatSamplesToPcm16(
        samples: FloatArray,
        sampleCount: Int,
        out: ByteArray,
        outOffset: Int = 0
    ): Int {
        require(sampleCount >= 0) { "sampleCount must not be negative" }
        require(outOffset >= 0) { "outOffset must not be negative" }
        require(out.size - outOffset >= sampleCount * 2) {
            "Output buffer too small for PCM conversion"
        }

        var index = outOffset
        for (i in 0 until sampleCount) {
            val raw = samples[i]
            val value = when {
                raw.isNaN() -> 0f
                raw > 1f -> 1f
                raw < -1f -> -1f
                else -> raw
            }
            val pcm = Math.round(value * 32767f)
                .coerceIn(-32768, 32767)
            out[index++] = (pcm and 0xFF).toByte()
            out[index++] = ((pcm shr 8) and 0xFF).toByte()
        }
        return sampleCount * 2
    }
}
