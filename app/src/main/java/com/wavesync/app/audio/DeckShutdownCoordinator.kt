package com.wavesync.app.audio

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Result of atomically detaching a deck's playback generation and decoder
 * thread. Produced while holding the controller's state lock.
 */
internal class PreparedDeckShutdown<T>(
    val result: T,
    val decoderThread: Thread?
)

/**
 * Serializes deck shutdown and release sequences.
 *
 * All callers that stop a deck share one lifecycle lock so a second stop
 * cannot call into the native engine while the first is still joining the
 * decoder producer. The decoder join intentionally happens outside the
 * controller's state lock to avoid deadlocking the decoder's own state
 * updates, but inside this lifecycle lock.
 */
internal class DeckShutdownCoordinator {
    private val lifecycleLock = ReentrantLock()

    /**
     * Atomically prepares a shutdown, fully joins its decoder thread, and
     * only then invokes [stopEngine]. Returns null when [prepare] declines
     * the operation (for example, when the observed generation is stale).
     */
    fun <T> runSerialized(
        prepare: () -> PreparedDeckShutdown<T>?,
        stopEngine: () -> Unit
    ): T? = lifecycleLock.withLock {
        val prepared = prepare() ?: return@withLock null
        prepared.decoderThread?.let { joinFully(it) }
        stopEngine()
        prepared.result
    }

    /** Runs a compound lifecycle operation (such as stop + release) exclusively. */
    fun <T> runExclusive(block: () -> T): T = lifecycleLock.withLock(block)

    private fun joinFully(thread: Thread) {
        thread.interrupt()
        var callerInterrupted = false
        while (thread.isAlive) {
            try {
                thread.join()
            } catch (_: InterruptedException) {
                // Never abandon the join: the decoder producer must be dead
                // before the native engine quiesces the ring consumer.
                callerInterrupted = true
            }
        }
        if (callerInterrupted) {
            Thread.currentThread().interrupt()
        }
    }
}
