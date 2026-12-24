package com.wavesync.app.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

data class WaveformData(
    val peaks: FloatArray,
    val durationMs: Long,
    val sampleRate: Int
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WaveformData) return false
        return durationMs == other.durationMs &&
            sampleRate == other.sampleRate &&
            peaks.contentEquals(other.peaks)
    }

    override fun hashCode(): Int {
        var result = peaks.contentHashCode()
        result = 31 * result + durationMs.hashCode()
        result = 31 * result + sampleRate
        return result
    }
}

/**
 * Streaming downsampler that turns interleaved stereo sample frames into a
 * bounded set of peak amplitudes. Memory usage is independent of track length:
 * one peak is kept per fixed-size time block, then blocks are reduced to at most
 * [targetBuckets] buckets with max-pooling.
 */
class WaveformPeakAccumulator(
    private val blockFrames: Int = 1024,
    private val targetBuckets: Int = 512
) {
    init {
        require(blockFrames > 0) { "blockFrames must be positive" }
        require(targetBuckets > 0) { "targetBuckets must be positive" }
    }

    private var blockPeaks = FloatArray(1024)
    private var blockCount = 0
    private var currentBlockPeak = 0f
    private var currentBlockFrames = 0

    fun addFrame(left: Float, right: Float) {
        val absLeft = sanitizeAmplitude(left)
        val absRight = sanitizeAmplitude(right)
        val peak = maxOf(absLeft, absRight)
        if (peak > currentBlockPeak) {
            currentBlockPeak = peak
        }

        currentBlockFrames += 1
        if (currentBlockFrames >= blockFrames) {
            appendBlock(currentBlockPeak)
            currentBlockPeak = 0f
            currentBlockFrames = 0
        }
    }

    fun addMono(sample: Float) {
        addFrame(sample, sample)
    }

    /**
     * Adds a pre-computed peak covering one block. Exposed for streaming tests
     * and decoders that already aggregate blocks.
     */
    fun addBlockPeak(peak: Float) {
        appendBlock(sanitizeAmplitude(peak))
    }

    /**
     * Flushes the trailing partial block and returns downsampled peaks
     * (0..1). Result length is <= targetBuckets.
     */
    fun finish(): FloatArray {
        if (currentBlockFrames > 0) {
            appendBlock(currentBlockPeak)
            currentBlockPeak = 0f
            currentBlockFrames = 0
        }

        if (blockCount == 0) {
            return FloatArray(0)
        }

        if (blockCount <= targetBuckets) {
            return blockPeaks.copyOf(blockCount)
        }

        val out = FloatArray(targetBuckets)
        val total = blockCount
        for (bucket in 0 until targetBuckets) {
            val start = ((bucket.toLong() * total) / targetBuckets).toInt()
            val rawEnd = (((bucket + 1).toLong() * total) / targetBuckets).toInt()
            val end = rawEnd.coerceAtLeast(start + 1).coerceAtMost(total)

            var maxPeak = 0f
            for (i in start until end) {
                val value = blockPeaks[i]
                if (value > maxPeak) maxPeak = value
            }
            out[bucket] = maxPeak
        }
        return out
    }

    private fun appendBlock(peak: Float) {
        if (blockCount >= blockPeaks.size) {
            val newSize = (blockPeaks.size * 2)
                .coerceAtLeast(blockCount + 1)
            blockPeaks = blockPeaks.copyOf(newSize)
        }
        blockPeaks[blockCount++] = peak.coerceIn(0f, 1f)
    }

    private fun sanitizeAmplitude(value: Float): Float {
        if (value.isNaN()) return 0f
        val abs = kotlin.math.abs(value)
        return if (abs.isFinite()) abs.coerceAtMost(1f) else 1f
    }
}

/**
 * Streaming waveform decoder using MediaExtractor + MediaCodec. Decodes one
 * codec output buffer at a time and only retains downsampled peaks.
 */
object WaveformGenerator {
    const val DEFAULT_BLOCK_FRAMES = 1024
    const val DEFAULT_TARGET_BUCKETS = 512

    suspend fun generate(
        context: Context,
        uri: Uri,
        blockFrames: Int = DEFAULT_BLOCK_FRAMES,
        targetBuckets: Int = DEFAULT_TARGET_BUCKETS
    ): WaveformData? {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null

        try {
            extractor.setDataSource(context, uri, null)

            var trackIndex = -1
            var trackFormat: MediaFormat? = null
            var mime: String? = null

            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val candidateMime = format.getString(MediaFormat.KEY_MIME)
                if (candidateMime?.startsWith("audio/") == true) {
                    trackIndex = i
                    trackFormat = format
                    mime = candidateMime
                    break
                }
            }

            if (trackIndex < 0 || trackFormat == null || mime == null) {
                return null
            }

            var durationMs = if (trackFormat.containsKey(MediaFormat.KEY_DURATION)) {
                (trackFormat.getLong(MediaFormat.KEY_DURATION) / 1000L)
                    .coerceAtLeast(0L)
            } else {
                0L
            }

            var sampleRate = if (trackFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                trackFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    .coerceAtLeast(1)
            } else {
                WavHeader.DEFAULT_SAMPLE_RATE
            }

            var channelCount = if (trackFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                trackFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    .coerceAtLeast(1)
            } else {
                2
            }

            extractor.selectTrack(trackIndex)

            val codec = MediaCodec.createDecoderByType(mime)
            decoder = codec
            codec.configure(trackFormat, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            val accumulator = WaveformPeakAccumulator(
                blockFrames = blockFrames,
                targetBuckets = targetBuckets
            )

            var inputEosQueued = false
            var outputEosReceived = false
            var totalFramesDecoded = 0L
            var noProgressLoops = 0

            while (!outputEosReceived) {
                coroutineContext.ensureActive()

                if (!inputEosQueued) {
                    val inputIndex = codec.dequeueInputBuffer(10_000L)
                    if (inputIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputIndex)
                        if (inputBuffer != null) {
                            inputBuffer.clear()
                            val sampleSize = extractor.readSampleData(inputBuffer, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(
                                    inputIndex,
                                    0,
                                    0,
                                    0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputEosQueued = true
                            } else {
                                codec.queueInputBuffer(
                                    inputIndex,
                                    0,
                                    sampleSize,
                                    extractor.sampleTime,
                                    0
                                )
                                extractor.advance()
                            }
                        }
                    }
                }

                val outputIndex = codec.dequeueOutputBuffer(bufferInfo, 10_000L)

                if (outputIndex >= 0) {
                    noProgressLoops = 0
                    val outputBuffer = codec.getOutputBuffer(outputIndex)

                    if (outputBuffer != null && bufferInfo.size > 0) {
                        outputBuffer.position(bufferInfo.offset)
                        outputBuffer.limit(bufferInfo.offset + bufferInfo.size)

                        val pcm = outputBuffer.slice()
                            .order(ByteOrder.LITTLE_ENDIAN)

                        val totalSamples = bufferInfo.size / 2
                        val safeChannels = channelCount.coerceAtLeast(1)
                        val completeFrames = totalSamples / safeChannels

                        if (safeChannels == 1) {
                            for (i in 0 until completeFrames) {
                                val sample = pcm.short / 32768.0f
                                accumulator.addMono(sample)
                            }
                        } else {
                            for (frame in 0 until completeFrames) {
                                val left = pcm.short / 32768.0f
                                val right = pcm.short / 32768.0f
                                if (safeChannels > 2) {
                                    for (c in 2 until safeChannels) {
                                        pcm.short
                                    }
                                }
                                accumulator.addFrame(left, right)
                            }
                        }

                        totalFramesDecoded += completeFrames.toLong()
                    }

                    val isEos = (bufferInfo.flags and
                        MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    codec.releaseOutputBuffer(outputIndex, false)
                    if (isEos) {
                        outputEosReceived = true
                    }
                } else if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    noProgressLoops = 0
                    val outputFormat = codec.outputFormat
                    if (outputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        sampleRate = outputFormat
                            .getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            .coerceAtLeast(1)
                    }
                    if (outputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        channelCount = outputFormat
                            .getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            .coerceAtLeast(1)
                    }
                    if (durationMs <= 0L &&
                        outputFormat.containsKey(MediaFormat.KEY_DURATION)
                    ) {
                        durationMs = (
                            outputFormat.getLong(MediaFormat.KEY_DURATION) / 1000L
                        ).coerceAtLeast(0L)
                    }
                } else {
                    // INFO_TRY_AGAIN_LATER / unknown: bound stalls so a broken
                    // or unsupported stream can never hang the worker forever.
                    noProgressLoops += 1
                    if (noProgressLoops > MAX_NO_PROGRESS_LOOPS) {
                        break
                    }
                }
            }

            val peaks = accumulator.finish()
            if (peaks.isEmpty()) {
                return null
            }

            if (durationMs <= 0L && sampleRate > 0 && totalFramesDecoded > 0L) {
                durationMs = (totalFramesDecoded * 1000L) / sampleRate.toLong()
            }

            return WaveformData(
                peaks = peaks,
                durationMs = durationMs,
                sampleRate = sampleRate
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            return null
        } finally {
            try {
                decoder?.stop()
            } catch (_: Exception) {
            }
            try {
                decoder?.release()
            } catch (_: Exception) {
            }
            try {
                extractor.release()
            } catch (_: Exception) {
            }
        }
    }

    private const val MAX_NO_PROGRESS_LOOPS = 500
}

/**
 * Small bounded LRU cache keyed by track URI string.
 */
class WaveformCache(private val maxEntries: Int = 32) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
    }

    private val map = object : LinkedHashMap<String, WaveformData>(
        16,
        0.75f,
        true
    ) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, WaveformData>?
        ): Boolean {
            return size > maxEntries
        }
    }

    @Synchronized
    fun get(key: String): WaveformData? = map[key]

    @Synchronized
    fun put(key: String, data: WaveformData) {
        map[key] = data
    }

    @Synchronized
    fun remove(key: String): WaveformData? = map.remove(key)

    @Synchronized
    fun clear() {
        map.clear()
    }

    @Synchronized
    fun contains(key: String): Boolean = map.containsKey(key)

    @get:Synchronized
    val size: Int
        get() = map.size
}

/**
 * Coroutine-friendly repository that caches waveform data by URI key and
 * deduplicates concurrent generation requests for the same track.
 */
class WaveformRepository(
    maxEntries: Int = 32,
    private val loader: (suspend (Context, Uri, Long) -> WaveformData?)? = null
) {
    private val cache = WaveformCache(maxEntries)
    private val inFlight = ConcurrentHashMap<String, Deferred<WaveformData?>>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun getCached(uri: Uri): WaveformData? = cache.get(uri.toString())

    fun getCachedByKey(key: String): WaveformData? = cache.get(key)

    fun invalidate(uri: Uri) {
        cache.remove(uri.toString())
    }

    fun invalidateKey(key: String) {
        cache.remove(key)
    }

    suspend fun load(
        context: Context,
        uri: Uri,
        durationHintMs: Long = 0L
    ): WaveformData? {
        val key = uri.toString()
        return getOrGenerate(key) {
            if (loader != null) {
                loader.invoke(context, uri, durationHintMs)
            } else {
                WaveformGenerator.generate(context, uri)
            }
        }
    }

    /**
     * Cache-aware generation primitive. Exposed for testing and reuse.
     */
    suspend fun getOrGenerate(
        key: String,
        generator: suspend () -> WaveformData?
    ): WaveformData? {
        cache.get(key)?.let { return it }

        inFlight[key]?.let { existing ->
            return awaitAndCache(key, existing)
        }

        val newJob = scope.async(start = CoroutineStart.LAZY) {
            val result = try {
                generator()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
            // Cache inside the shared job so a cancelled caller does not lose
            // a completed waveform for the next request.
            if (result != null) {
                cache.put(key, result)
            }
            result
        }

        val existing = inFlight.putIfAbsent(key, newJob)
        if (existing != null) {
            newJob.cancel()
            return awaitAndCache(key, existing)
        }

        newJob.invokeOnCompletion { inFlight.remove(key, newJob) }
        newJob.start()

        return awaitAndCache(key, newJob)
    }

    private suspend fun awaitAndCache(
        key: String,
        deferred: Deferred<WaveformData?>
    ): WaveformData? {
        return try {
            val data = deferred.await()
            if (data != null) {
                cache.put(key, data)
            }
            data
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
    }
}

object Waveforms {
    val repository: WaveformRepository by lazy { WaveformRepository() }
}
