package com.wavesync.app

import com.wavesync.app.audio.DeckShutdownCoordinator
import com.wavesync.app.audio.PreparedDeckShutdown
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeckShutdownCoordinatorTest {

    @Test
    fun stopEngineRunsOnlyAfterDecoderThreadFinishes() {
        val coordinator = DeckShutdownCoordinator()
        val decoderFinished = AtomicBoolean(false)
        val decoderStarted = CountDownLatch(1)
        val decoder = Thread {
            decoderStarted.countDown()
            try {
                while (!Thread.currentThread().isInterrupted) {
                    Thread.sleep(5)
                }
            } catch (_: InterruptedException) {
                // Simulate cooperative decoder exit on stop interrupt.
            } finally {
                decoderFinished.set(true)
            }
        }
        decoder.start()
        assertTrue(decoderStarted.await(2, TimeUnit.SECONDS))

        var producedResult = 0L
        var engineStopSawDecoderFinished = false

        val result = coordinator.runSerialized(
            prepare = {
                PreparedDeckShutdown(
                    result = 7L,
                    decoderThread = decoder
                )
            },
            stopEngine = {
                engineStopSawDecoderFinished = decoderFinished.get() && !decoder.isAlive
            }
        )

        producedResult = result ?: -1L
        assertEquals(7L, producedResult)
        assertTrue(engineStopSawDecoderFinished)
    }

    @Test
    fun concurrentStopsAreSerializedUntilFirstDecoderJoinCompletes() {
        val coordinator = DeckShutdownCoordinator()
        val releaseDecoder = CountDownLatch(1)
        val decoderInterruptObserved = CountDownLatch(1)
        val decoderFinished = AtomicBoolean(false)
        val decoder = Thread {
            // Simulate a decoder stuck in a non-interruptible native call
            // until the test releases it.
            while (true) {
                try {
                    releaseDecoder.await()
                    break
                } catch (_: InterruptedException) {
                    decoderInterruptObserved.countDown()
                }
            }
            decoderFinished.set(true)
        }
        decoder.start()

        val firstPrepared = CountDownLatch(1)
        val secondStarted = CountDownLatch(1)
        val secondStopCalled = CountDownLatch(1)
        val overlap = AtomicBoolean(false)
        val stopInProgress = AtomicBoolean(false)
        val stops = AtomicInteger(0)

        val stopEngine = {
            if (!stopInProgress.compareAndSet(false, true)) {
                overlap.set(true)
            }
            val count = stops.incrementAndGet()
            if (count == 1) {
                assertTrue(decoderFinished.get())
            } else {
                secondStopCalled.countDown()
            }
            stopInProgress.set(false)
        }

        val first = Thread {
            coordinator.runSerialized(
                prepare = {
                    firstPrepared.countDown()
                    PreparedDeckShutdown(1L, decoder)
                },
                stopEngine = stopEngine
            )
        }
        first.start()
        assertTrue(firstPrepared.await(2, TimeUnit.SECONDS))
        assertTrue(decoderInterruptObserved.await(2, TimeUnit.SECONDS))

        val secondResult = AtomicReference<Long?>()
        val second = Thread {
            secondStarted.countDown()
            secondResult.set(
                coordinator.runSerialized(
                    prepare = { PreparedDeckShutdown(2L, null) },
                    stopEngine = stopEngine
                )
            )
        }
        second.start()
        assertTrue(secondStarted.await(2, TimeUnit.SECONDS))

        // First stop is still joining the decoder, so the second stop must
        // not reach the engine and must remain blocked on the lifecycle lock.
        assertFalse(secondStopCalled.await(150, TimeUnit.MILLISECONDS))
        assertEquals(0, stops.get())

        releaseDecoder.countDown()
        first.join(2000)
        second.join(2000)

        assertFalse(first.isAlive)
        assertFalse(second.isAlive)
        assertFalse(overlap.get())
        assertEquals(2, stops.get())
        assertEquals(2L, secondResult.get())
        assertTrue(secondStopCalled.await(1, TimeUnit.SECONDS))
    }

    @Test
    fun stalePreparationDoesNotCallEngineStop() {
        val coordinator = DeckShutdownCoordinator()
        val stopCalls = AtomicInteger(0)

        val result: Long? = coordinator.runSerialized<Long>(
            prepare = { null },
            stopEngine = { stopCalls.incrementAndGet() }
        )

        assertNull(result)
        assertEquals(0, stopCalls.get())
    }

    @Test
    fun joinContinuesWhenCallerIsInterruptedAndRestoresInterruptFlag() {
        val coordinator = DeckShutdownCoordinator()
        val releaseDecoder = CountDownLatch(1)
        val decoderFinished = AtomicBoolean(false)
        val decoder = Thread {
            while (true) {
                try {
                    releaseDecoder.await()
                    break
                } catch (_: InterruptedException) {
                    // Keep waiting to mimic non-interruptible native decoding.
                }
            }
            decoderFinished.set(true)
        }
        decoder.start()

        val callerEntered = CountDownLatch(1)
        val stopEngineRan = AtomicBoolean(false)
        val interruptFlagRestored = AtomicBoolean(false)
        val resultRef = AtomicReference<Long?>()

        val caller = Thread {
            callerEntered.countDown()
            resultRef.set(
                coordinator.runSerialized(
                    prepare = { PreparedDeckShutdown(42L, decoder) },
                    stopEngine = {
                        stopEngineRan.set(true)
                        assertTrue(decoderFinished.get())
                        interruptFlagRestored.set(Thread.currentThread().isInterrupted)
                    }
                )
            )
        }
        caller.start()
        assertTrue(callerEntered.await(2, TimeUnit.SECONDS))
        assertTrue(waitUntil(2000) { decoder.isAlive && caller.isAlive })

        // Interrupt while the caller is blocked joining the decoder.
        Thread.sleep(50)
        caller.interrupt()
        assertTrue(waitUntil(1500) { caller.isAlive })

        releaseDecoder.countDown()
        caller.join(2000)

        assertFalse(caller.isAlive)
        assertEquals(42L, resultRef.get())
        assertTrue(stopEngineRan.get())
        assertTrue(interruptFlagRestored.get())
    }

    private fun waitUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (System.nanoTime() < deadline) {
            if (condition()) return true
            Thread.sleep(5)
        }
        return condition()
    }
}
