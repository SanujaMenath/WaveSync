package com.wavesync.app.audio

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Background BPM analysis and cache.
 *
 * Detection runs off the main/audio threads using [AudioDecoder] to resample
 * and downmix the first 60 seconds of a track to mono 11,025 Hz, then feeds
 * [BpmDetector]. Results (including tap-tempo overrides) are cached in memory
 * and in a separate versioned SharedPreferences file so the Room playlist
 * database (wavesync.db) is never touched.
 */
object BpmRepository {
    const val MIN_SYNC_CONFIDENCE = 0.45f
    private const val PREFS_NAME = "wavesync_bpm_cache"
    private const val PREFS_VERSION = "v1"
    private const val ANALYSIS_SAMPLE_RATE = 11025
    private const val DECIMATION = 4 // decoder output is normalised to 44,100 Hz
    private const val MAX_ANALYSIS_SECONDS = 60

    private val memoryCache = ConcurrentHashMap<String, BpmEstimate>()

    fun getCached(context: Context, uri: Uri): BpmEstimate? {
        val key = uri.toString()
        memoryCache[key]?.let { return it }

        val prefs = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(key, null) ?: return null
        val decoded = decode(raw)
        if (decoded != null) {
            memoryCache[key] = decoded
        } else {
            // Corrupt entry: remove and fall back to re-analysis.
            prefs.edit().remove(key).apply()
        }
        return decoded
    }

    fun save(context: Context, uri: Uri, estimate: BpmEstimate, isTapOverride: Boolean = false) {
        val key = uri.toString()
        memoryCache[key] = estimate
        val encoded = encode(estimate, isTapOverride)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(key, encoded)
            .apply()
    }

    fun saveTapOverride(context: Context, uri: Uri, bpm: Float, anchorMs: Float) {
        if (!bpm.isFinite() || bpm < BpmDetector.MIN_BPM || bpm > BpmDetector.MAX_BPM) return
        val estimate = BpmEstimate(
            bpm = bpm,
            confidence = 1f,
            beatAnchorMs = anchorMs.coerceAtLeast(0f),
            analyzedDurationMs = getCached(context, uri)?.analyzedDurationMs ?: 0L
        )
        save(context, uri, estimate, isTapOverride = true)
    }

    fun clearMemoryCache() {
        memoryCache.clear()
    }

    suspend fun analyze(
        context: Context,
        uri: Uri,
        knownDurationMs: Long = 0L
    ): BpmEstimate? = withContext(Dispatchers.Default) {
        getCached(context, uri)?.let { return@withContext it }

        val appContext = context.applicationContext
        val decoder = AudioDecoder()
        try {
            if (!decoder.prepare(appContext, uri)) return@withContext null

            val maxFrames = ANALYSIS_SAMPLE_RATE * MAX_ANALYSIS_SECONDS
            val mono = FloatArray(maxFrames)
            var written = 0
            var poolSum = 0f
            var poolCount = 0
            var reachedEnd = false

            while (!reachedEnd && written < maxFrames) {
                if (!isActive) return@withContext null
                val chunk = decoder.decodeNextChunk() ?: break
                val frames = chunk.size / 2
                var i = 0
                while (i < frames) {
                    val monoValue = (chunk[i * 2] + chunk[i * 2 + 1]) * 0.5f
                    poolSum += monoValue
                    poolCount += 1
                    if (poolCount == DECIMATION) {
                        if (written < maxFrames) {
                            mono[written++] = poolSum / DECIMATION
                        }
                        poolSum = 0f
                        poolCount = 0
                        if (written >= maxFrames) {
                            reachedEnd = true
                            break
                        }
                    }
                    i += 1
                }
            }

            if (written < ANALYSIS_SAMPLE_RATE) return@withContext null
            val estimate = BpmDetector.detect(mono.copyOf(written), ANALYSIS_SAMPLE_RATE)
                ?: return@withContext null

            // Cache even lower-confidence estimates so repeated track loads
            // do not re-run heavy analysis; sync gating still checks confidence.
            save(appContext, uri, estimate, isTapOverride = false)
            estimate
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } finally {
            decoder.release()
        }
    }

    fun encode(estimate: BpmEstimate, isTapOverride: Boolean): String {
        return "$PREFS_VERSION|${estimate.bpm}|${estimate.confidence}|" +
            "${estimate.beatAnchorMs}|${estimate.analyzedDurationMs}|${if (isTapOverride) 1 else 0}"
    }

    fun decode(raw: String): BpmEstimate? {
        val parts = raw.split('|')
        if (parts.size < 5 || parts[0] != PREFS_VERSION) return null
        return try {
            val bpm = parts[1].toFloat()
            val confidence = parts[2].toFloat()
            val anchor = parts[3].toFloat()
            val duration = parts[4].toLong()
            if (!bpm.isFinite() || bpm <= 0f || !confidence.isFinite() ||
                !anchor.isFinite() || duration < 0L
            ) {
                null
            } else {
                BpmEstimate(
                    bpm = bpm,
                    confidence = confidence.coerceIn(0f, 1f),
                    beatAnchorMs = anchor.coerceAtLeast(0f),
                    analyzedDurationMs = duration
                )
            }
        } catch (_: Exception) {
            null
        }
    }
}
