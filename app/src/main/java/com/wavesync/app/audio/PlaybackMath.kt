package com.wavesync.app.audio

import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.math.roundToInt

/**
 * Pure tempo/rate math shared by the controller, native bridge and tests.
 *
 * Tempo is expressed as a percentage offset from the source track's recorded
 * speed. A base tempo fader range of +/-8.0% in 0.1% steps is combined with a
 * temporary jog bend and a bounded sync trim, then clamped to the safe engine
 * range [0.5, 1.5]. Pitch follows playback rate (turntable style).
 */
object TempoMath {
    const val MIN_TEMPO_PERCENT = -8.0f
    const val MAX_TEMPO_PERCENT = 8.0f
    const val TEMPO_STEP_PERCENT = 0.1f

    const val MIN_RATE = 0.5f
    const val MAX_RATE = 1.5f
    const val MAX_JOG_BEND = 0.5f
    const val MAX_SYNC_TRIM = 0.03f

    fun clampTempoPercent(percent: Float): Float {
        if (!percent.isFinite()) return 0f
        return percent.coerceIn(MIN_TEMPO_PERCENT, MAX_TEMPO_PERCENT)
    }

    fun snapTempoPercent(percent: Float): Float {
        if (!percent.isFinite()) return 0f
        val clamped = clampTempoPercent(percent)
        val steps = (clamped / TEMPO_STEP_PERCENT).roundToInt()
        return (steps * TEMPO_STEP_PERCENT)
            .coerceIn(MIN_TEMPO_PERCENT, MAX_TEMPO_PERCENT)
    }

    fun clampRate(rate: Float): Float {
        if (!rate.isFinite()) return 1.0f
        return rate.coerceIn(MIN_RATE, MAX_RATE)
    }

    fun baseRate(tempoPercent: Float): Float =
        1.0f + clampTempoPercent(tempoPercent) / 100.0f

    fun effectiveRate(
        tempoPercent: Float,
        jogBend: Float = 0f,
        syncTrim: Float = 0f
    ): Float {
        val safeJog = if (jogBend.isFinite()) {
            jogBend.coerceIn(-MAX_JOG_BEND, MAX_JOG_BEND)
        } else {
            0f
        }
        val safeTrim = if (syncTrim.isFinite()) {
            syncTrim.coerceIn(-MAX_SYNC_TRIM, MAX_SYNC_TRIM)
        } else {
            0f
        }
        return clampRate(baseRate(tempoPercent) + safeJog + safeTrim)
    }

    /**
     * Tempo percent required on the follower so its effective BPM matches the
     * leader. Returns null for invalid BPM values.
     */
    fun requiredTempoPercent(
        leaderBpm: Float,
        leaderRate: Float,
        followerBpm: Float
    ): Float? {
        if (!leaderBpm.isFinite() || !followerBpm.isFinite()) return null
        if (leaderBpm <= 0f || followerBpm <= 0f) return null
        val targetRate = leaderBpm * clampRate(leaderRate) / followerBpm
        return (targetRate - 1.0f) * 100.0f
    }

    fun isTempoWithinRange(percent: Float): Boolean =
        percent.isFinite() && percent >= MIN_TEMPO_PERCENT && percent <= MAX_TEMPO_PERCENT
}

/**
 * Small source-position extrapolator: native/source position is sampled
 * periodically from the audio engine and the UI can interpolate smoothly
 * between native samples using frame time. Rate is source-time seconds per
 * real-time second.
 */
class PositionClock {
    private var anchorPositionMs: Long = 0L
    private var anchorNanos: Long = 0L
    private var rate: Float = 1.0f
    private var playing: Boolean = false
    private var initialized: Boolean = false

    fun sync(
        positionMs: Long,
        nowNanos: Long,
        rate: Float = this.rate,
        playing: Boolean = this.playing
    ) {
        anchorPositionMs = positionMs.coerceAtLeast(0L)
        anchorNanos = nowNanos
        this.rate = TempoMath.clampRate(rate)
        this.playing = playing
        initialized = true
    }

    fun updateRate(rate: Float) {
        this.rate = TempoMath.clampRate(rate)
    }

    fun setPlaying(playing: Boolean, nowNanos: Long) {
        anchorNanos = nowNanos
        this.playing = playing
    }

    fun reset(positionMs: Long, nowNanos: Long) {
        anchorPositionMs = positionMs.coerceAtLeast(0L)
        anchorNanos = nowNanos
    }

    fun positionAt(nowNanos: Long): Long {
        if (!initialized) return anchorPositionMs
        if (!playing) return anchorPositionMs
        val elapsed = (nowNanos - anchorNanos).coerceAtLeast(0L)
        val deltaMs = (elapsed / 1_000_000.0) * rate
        return anchorPositionMs + deltaMs.roundToLong()
    }

    fun currentAnchorPositionMs(): Long = anchorPositionMs
    fun isPlaying(): Boolean = playing
}

/**
 * Beat phase helpers. Phases are normalised to [0, 1), where 0 is the anchor
 * beat. Error is wrapped to [-0.5, 0.5) in beats.
 */
object BeatMath {
    fun beatDurationMs(bpm: Float): Float {
        if (!bpm.isFinite() || bpm <= 0f) return 0f
        return 60_000f / bpm
    }

    fun beatPhase(positionMs: Long, bpm: Float, anchorMs: Float = 0f): Float {
        val period = beatDurationMs(bpm)
        if (period <= 0f) return 0f
        val offset = ((positionMs.toDouble() - anchorMs.toDouble()) % period + period) % period
        return (offset / period).toFloat().coerceIn(0f, 0.999999f)
    }

    fun wrapBeatError(beats: Float): Float {
        if (!beats.isFinite()) return 0f
        var wrapped = ((beats + 0.5f) % 1.0f + 1.0f) % 1.0f - 0.5f
        if (wrapped >= 0.5f) wrapped -= 1.0f
        return wrapped
    }

    fun phaseError(leaderPhase: Float, followerPhase: Float): Float =
        wrapBeatError(leaderPhase - followerPhase)

    /** Converts a beat-phase error to milliseconds at the given BPM. */
    fun beatErrorMs(errorBeats: Float, bpm: Float): Float =
        errorBeats * beatDurationMs(bpm)
}

/**
 * Jog wheel geometry shared by the Canvas gesture handler and tests.
 * At 33 1/3 RPM one full revolution represents 1.8 s of source audio, i.e.
 * 5 ms per degree. Visual rotation is derived from source position so the
 * marker speeds up/slows down with effective rate without free-running drift.
 */
object JogMath {
    const val MS_PER_REVOLUTION = 1_800.0
    const val DEGREES_PER_REVOLUTION = 360.0
    const val MS_PER_DEGREE = MS_PER_REVOLUTION / DEGREES_PER_REVOLUTION // 5 ms/deg
    const val BASE_DEGREES_PER_SECOND =
        DEGREES_PER_REVOLUTION / (MS_PER_REVOLUTION / 1000.0) // 200 deg/s

    fun rotationDegrees(positionMs: Long): Float {
        val turns = (positionMs.coerceAtLeast(0L) % 1_800L) / MS_PER_REVOLUTION
        return (turns * DEGREES_PER_REVOLUTION).toFloat().coerceIn(0f, 360f)
    }

    fun seekDeltaMs(angleDeltaDegrees: Float): Float {
        if (!angleDeltaDegrees.isFinite()) return 0f
        return (angleDeltaDegrees * MS_PER_DEGREE).toFloat()
    }

    fun bendForAngularVelocity(degreesPerSecond: Float): Float {
        if (!degreesPerSecond.isFinite()) return 0f
        val ratio = degreesPerSecond / BASE_DEGREES_PER_SECOND.toFloat()
        return (ratio - 1.0f).coerceIn(-TempoMath.MAX_JOG_BEND, TempoMath.MAX_JOG_BEND)
    }

    fun linearScrubPositionMs(
        startPositionMs: Long,
        totalAngleDeltaDegrees: Float
    ): Long {
        val delta = seekDeltaMs(totalAngleDeltaDegrees)
        return (startPositionMs + delta).toLong().coerceAtLeast(0L)
    }
}
