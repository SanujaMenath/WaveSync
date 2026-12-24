package com.wavesync.app.audio

import kotlin.math.roundToLong

/**
 * Pure coordinate/seek math shared by the waveform view and deck controller.
 */
object WaveformMath {
    fun progressFraction(positionMs: Long, durationMs: Long): Float {
        if (durationMs <= 0L || positionMs <= 0L) return 0f
        if (positionMs >= durationMs) return 1f
        return (positionMs.toDouble() / durationMs.toDouble())
            .coerceIn(0.0, 1.0)
            .toFloat()
    }

    fun fractionForX(x: Float, width: Float): Float {
        if (!x.isFinite() || !width.isFinite() || width <= 0f) return 0f
        return (x / width).coerceIn(0f, 1f)
    }

    fun positionMsForFraction(fraction: Float, durationMs: Long): Long {
        if (durationMs <= 0L) return 0L
        if (!fraction.isFinite()) return 0L
        val clamped = fraction.coerceIn(0f, 1f).toDouble()
        return (clamped * durationMs.toDouble())
            .roundToLong()
            .coerceIn(0L, durationMs)
    }

    fun clampSeek(targetMs: Long, durationMs: Long): Long {
        return if (durationMs > 0L) {
            targetMs.coerceIn(0L, durationMs)
        } else {
            targetMs.coerceAtLeast(0L)
        }
    }
}
