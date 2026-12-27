package com.wavesync.app

import com.wavesync.app.audio.WaveformCache
import com.wavesync.app.audio.WaveformData
import com.wavesync.app.audio.WaveformMath
import com.wavesync.app.audio.WaveformPeakAccumulator
import com.wavesync.app.audio.WaveformRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class WaveformTest {

    private fun data(vararg peaks: Float): WaveformData {
        return WaveformData(peaks.copyOf(), 60_000L, 44100)
    }

    @Test
    fun shortTrackProducesTrailingPartialBlockPeak() {
        val acc = WaveformPeakAccumulator(blockFrames = 2, targetBuckets = 8)
        acc.addFrame(0.2f, -0.5f)
        acc.addFrame(0.1f, 0.1f)
        acc.addFrame(0.9f, 0.3f) // trailing partial block

        val peaks = acc.finish()
        assertArrayEquals(floatArrayOf(0.5f, 0.9f), peaks, 0.0001f)
    }

    @Test
    fun invalidSamplesAreSanitizedAndClamped() {
        val acc = WaveformPeakAccumulator(blockFrames = 1, targetBuckets = 8)
        acc.addFrame(Float.NaN, Float.POSITIVE_INFINITY)
        acc.addFrame(Float.NEGATIVE_INFINITY, Float.NaN)
        acc.addFrame(-0.25f, 0.75f)
        acc.addBlockPeak(5f)
        acc.addBlockPeak(-5f)

        val peaks = acc.finish()
        assertArrayEquals(floatArrayOf(1f, 1f, 0.75f, 1f, 1f), peaks, 0.0001f)
    }

    @Test
    fun emptyOrInvalidInputProducesEmptyPeaks() {
        val acc = WaveformPeakAccumulator()
        assertTrue(acc.finish().isEmpty())
    }

    @Test
    fun longTrackIsDownsampledToBoundedBucketsWithPeakPreserved() {
        val acc = WaveformPeakAccumulator(
            blockFrames = 64,
            targetBuckets = 128
        )

        // Stream 200,000 frames without retaining raw PCM.
        var injectedPeak = 0f
        for (i in 0 until 200_000) {
            val left = if (i == 123_456) 0.77f else 0.1f
            val right = -left
            if (i == 123_456) injectedPeak = 0.77f
            acc.addFrame(left, right)
        }

        val peaks = acc.finish()
        assertTrue(peaks.isNotEmpty())
        assertTrue(peaks.size <= 128)
        var maxPeak = 0f
        for (p in peaks) {
            assertTrue(p in 0f..1f)
            if (p > maxPeak) maxPeak = p
        }
        assertEquals(injectedPeak, maxPeak, 0.0001f)
        assertEquals(0.77f, maxPeak, 0.0001f)
    }

    @Test
    fun downsampleUsesMaxPoolingPerBucket() {
        val acc = WaveformPeakAccumulator(blockFrames = 1, targetBuckets = 2)
        acc.addBlockPeak(0.1f)
        acc.addBlockPeak(0.9f)
        acc.addBlockPeak(0.2f)
        acc.addBlockPeak(0.8f)

        val peaks = acc.finish()
        assertArrayEquals(floatArrayOf(0.9f, 0.8f), peaks, 0.0001f)
    }

    @Test
    fun repositoryReusesCachedWaveformWithoutReloading() = runBlocking {
        val calls = AtomicInteger(0)
        val expected = data(0.1f, 0.5f, 0.9f)
        val repo = WaveformRepository(maxEntries = 4) { _, _, _ ->
            calls.incrementAndGet()
            expected
        }

        val first = repo.getOrGenerate("content://audio/track-a") {
            calls.incrementAndGet()
            expected
        }
        val second = repo.getOrGenerate("content://audio/track-a") {
            calls.incrementAndGet()
            data(0.0f)
        }

        assertEquals(1, calls.get())
        assertNotNull(first)
        assertArrayEquals(expected.peaks, first!!.peaks, 0.0001f)
        assertArrayEquals(expected.peaks, second!!.peaks, 0.0001f)
    }

    @Test
    fun repositoryKeepsTrackKeysIndependentAndSupportsReplacementInvalidation() =
        runBlocking {
            val calls = AtomicInteger(0)
            val repo = WaveformRepository(maxEntries = 8)

            val a = repo.getOrGenerate("content://audio/a") {
                calls.incrementAndGet()
                data(0.2f)
            }
            val b = repo.getOrGenerate("content://audio/b") {
                calls.incrementAndGet()
                data(0.8f)
            }
            assertEquals(2, calls.get())
            assertArrayEquals(floatArrayOf(0.2f), a!!.peaks, 0.0001f)
            assertArrayEquals(floatArrayOf(0.8f), b!!.peaks, 0.0001f)

            // Simulate replacing a track under the same URI: invalidation forces
            // regeneration of only that key.
            repo.invalidateKey("content://audio/a")
            val replacedA = repo.getOrGenerate("content://audio/a") {
                calls.incrementAndGet()
                data(0.6f)
            }
            val stillB = repo.getOrGenerate("content://audio/b") {
                calls.incrementAndGet()
                data(0.0f)
            }

            assertEquals(3, calls.get())
            assertArrayEquals(floatArrayOf(0.6f), replacedA!!.peaks, 0.0001f)
            assertArrayEquals(floatArrayOf(0.8f), stillB!!.peaks, 0.0001f)
        }

    @Test
    fun repositoryDoesNotCacheFailuresOrInvalidTracks() = runBlocking {
        val calls = AtomicInteger(0)
        val repo = WaveformRepository(maxEntries = 4)

        val invalid = repo.getOrGenerate("content://audio/broken") {
            calls.incrementAndGet()
            null
        }
        assertNull(invalid)

        val throwing = repo.getOrGenerate("content://audio/broken") {
            calls.incrementAndGet()
            throw IllegalStateException("decoder failure")
        }
        assertNull(throwing)

        val recovered = repo.getOrGenerate("content://audio/broken") {
            calls.incrementAndGet()
            data(0.4f)
        }
        assertNotNull(recovered)
        assertArrayEquals(floatArrayOf(0.4f), recovered!!.peaks, 0.0001f)
        assertEquals(3, calls.get())
    }

    @Test
    fun concurrentRequestsForSameTrackAreDeduplicated() = runBlocking {
        val calls = AtomicInteger(0)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val repo = WaveformRepository(maxEntries = 4)
        val expected = data(0.3f, 0.7f)

        val jobs = (1..8).map {
            async(Dispatchers.Default) {
                repo.getOrGenerate("content://audio/shared") {
                    calls.incrementAndGet()
                    started.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    expected
                }
            }
        }

        // Let the first generation start before opening the gate.
        withContext(Dispatchers.IO) {
            started.await(5, TimeUnit.SECONDS)
        }
        delay(25)
        release.countDown()

        val results = jobs.awaitAll()
        assertEquals(1, calls.get())
        for (result in results) {
            assertNotNull(result)
            assertArrayEquals(expected.peaks, result!!.peaks, 0.0001f)
        }
    }

    @Test
    fun cacheIsBoundedAndSafeUnderConcurrentAccess() {
        val cache = WaveformCache(maxEntries = 8)
        val pool = Executors.newFixedThreadPool(4)
        val errors = AtomicInteger(0)
        try {
            val tasks = (0 until 64).map { i ->
                Runnable {
                    try {
                        val key = "track-${i % 16}"
                        cache.put(key, data((i % 10) / 10f))
                        cache.get(key)
                        cache.contains(key)
                    } catch (_: Throwable) {
                        errors.incrementAndGet()
                    }
                }
            }
            val latch = CountDownLatch(tasks.size)
            for (task in tasks) {
                pool.execute {
                    try {
                        task.run()
                    } finally {
                        latch.countDown()
                    }
                }
            }
            assertTrue(latch.await(5, TimeUnit.SECONDS))
        } finally {
            pool.shutdownNow()
        }
        assertEquals(0, errors.get())
        assertTrue(cache.size <= 8)
    }

    @Test
    fun seekMathClampsFractionAndMilliseconds() {
        assertEquals(0f, WaveformMath.progressFraction(0L, 1000L), 0.0001f)
        assertEquals(0.5f, WaveformMath.progressFraction(500L, 1000L), 0.0001f)
        assertEquals(1f, WaveformMath.progressFraction(5000L, 1000L), 0.0001f)
        assertEquals(0f, WaveformMath.progressFraction(-10L, 1000L), 0.0001f)
        assertEquals(0f, WaveformMath.progressFraction(500L, 0L), 0.0001f)

        assertEquals(0f, WaveformMath.fractionForX(-10f, 100f), 0.0001f)
        assertEquals(0.25f, WaveformMath.fractionForX(25f, 100f), 0.0001f)
        assertEquals(1f, WaveformMath.fractionForX(300f, 100f), 0.0001f)
        assertEquals(0f, WaveformMath.fractionForX(25f, 0f), 0.0001f)
        assertEquals(0f, WaveformMath.fractionForX(Float.NaN, 100f), 0.0001f)

        assertEquals(0L, WaveformMath.positionMsForFraction(0f, 60_000L))
        assertEquals(30_000L, WaveformMath.positionMsForFraction(0.5f, 60_000L))
        assertEquals(60_000L, WaveformMath.positionMsForFraction(3f, 60_000L))
        assertEquals(0L, WaveformMath.positionMsForFraction(-1f, 60_000L))
        assertEquals(0L, WaveformMath.positionMsForFraction(Float.NaN, 60_000L))
        assertEquals(0L, WaveformMath.positionMsForFraction(0.5f, 0L))

        assertEquals(0L, WaveformMath.clampSeek(-500L, 60_000L))
        assertEquals(60_000L, WaveformMath.clampSeek(90_000L, 60_000L))
        assertEquals(12_345L, WaveformMath.clampSeek(12_345L, 60_000L))
        assertEquals(0L, WaveformMath.clampSeek(-5L, 0L))
        assertEquals(50L, WaveformMath.clampSeek(50L, 0L))
    }

    @Test
    fun crossfaderDragStartsFromCurrentPosition() {
        // Touch-down with no movement must leave the current balance intact.
        assertEquals(0.5f, WaveformMath.draggedFraction(0.5f, 0f, 400f), 0.0001f)
        assertEquals(0f, WaveformMath.draggedFraction(0f, 0f, 400f), 0.0001f)
        assertEquals(1f, WaveformMath.draggedFraction(1f, 0f, 400f), 0.0001f)

        // Drag delta is relative to the value at gesture start.
        assertEquals(0.625f, WaveformMath.draggedFraction(0.5f, 50f, 400f), 0.0001f)
        assertEquals(0.375f, WaveformMath.draggedFraction(0.5f, -50f, 400f), 0.0001f)
        assertEquals(0.5f, WaveformMath.draggedFraction(0.25f, 100f, 400f), 0.0001f)

        // Endpoints and invalid inputs are clamped safely.
        assertEquals(1f, WaveformMath.draggedFraction(0.8f, 200f, 400f), 0.0001f)
        assertEquals(0f, WaveformMath.draggedFraction(0.2f, -200f, 400f), 0.0001f)
        assertEquals(0.25f, WaveformMath.draggedFraction(0.25f, 50f, 0f), 0.0001f)
        assertEquals(0.25f, WaveformMath.draggedFraction(0.25f, Float.NaN, 400f), 0.0001f)
        assertEquals(0.25f, WaveformMath.draggedFraction(0.25f, 50f, Float.NaN), 0.0001f)
        assertEquals(0f, WaveformMath.draggedFraction(Float.NaN, 50f, 400f), 0.0001f)
    }
}
