package com.wavesync.app

import com.wavesync.app.audio.BeatMath
import com.wavesync.app.audio.JogMath
import com.wavesync.app.audio.PositionClock
import com.wavesync.app.audio.TempoMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackMathTest {

    @Test
    fun tempoMathClampsAndSnapsToTenthsOfAPercent() {
        assertEquals(0f, TempoMath.snapTempoPercent(0.04f), 0.0001f)
        assertEquals(0.1f, TempoMath.snapTempoPercent(0.06f), 0.0001f)
        assertEquals(0.2f, TempoMath.snapTempoPercent(0.16f), 0.0001f)
        assertEquals(-1.4f, TempoMath.snapTempoPercent(-1.44f), 0.0001f)
        assertEquals(8.0f, TempoMath.snapTempoPercent(8.04f), 0.0001f)
        assertEquals(-8.0f, TempoMath.snapTempoPercent(-8.04f), 0.0001f)
        assertEquals(8.0f, TempoMath.snapTempoPercent(999f), 0.0001f)
        assertEquals(-8.0f, TempoMath.snapTempoPercent(-999f), 0.0001f)
        assertEquals(0f, TempoMath.snapTempoPercent(Float.NaN), 0.0001f)
        assertEquals(0f, TempoMath.snapTempoPercent(Float.POSITIVE_INFINITY), 0.0001f)
    }

    @Test
    fun effectiveRateCombinesTempoJogAndSyncTrimWithHardClamp() {
        assertEquals(1.08f, TempoMath.effectiveRate(8f), 0.0001f)
        assertEquals(0.92f, TempoMath.effectiveRate(-8f), 0.0001f)
        assertEquals(
            1.03f,
            TempoMath.effectiveRate(2f, jogBend = 0.01f, syncTrim = 0f),
            0.0001f
        )
        assertEquals(
            1.5f,
            TempoMath.effectiveRate(8f, jogBend = 0.5f, syncTrim = 0.03f),
            0.0001f
        )
        assertEquals(
            0.5f,
            TempoMath.effectiveRate(-8f, jogBend = -0.5f, syncTrim = -0.03f),
            0.0001f
        )
        assertEquals(
            1.5f,
            TempoMath.effectiveRate(0f, jogBend = 0.9f, syncTrim = 0f),
            0.0001f
        )
        assertEquals(1f, TempoMath.effectiveRate(0f, Float.NaN, Float.NaN), 0.0001f)
    }

    @Test
    fun requiredTempoMatchesLeaderAndFollowerEffectiveBpm() {
        val required = TempoMath.requiredTempoPercent(
            leaderBpm = 120f,
            leaderRate = 1.0f,
            followerBpm = 128f
        )
        assertNotNull(required)
        assertEquals(-6.25f, required!!, 0.0001f)
        val followerRate = TempoMath.clampRate(1f + required / 100f)
        assertEquals(120f * 1.0f, 128f * followerRate, 0.01f)

        val withLeaderRate = TempoMath.requiredTempoPercent(
            leaderBpm = 124f,
            leaderRate = 1.02f,
            followerBpm = 120f
        )
        assertNotNull(withLeaderRate)
        assertEquals(5.4f, withLeaderRate!!, 0.001f)

        assertNull(TempoMath.requiredTempoPercent(0f, 1f, 120f))
        assertNull(TempoMath.requiredTempoPercent(120f, 1f, -1f))
        assertNull(TempoMath.requiredTempoPercent(Float.NaN, 1f, 120f))
    }

    @Test
    fun tempoRangeGateUsesInclusivePlusMinusEightPercent() {
        assertTrue(TempoMath.isTempoWithinRange(-8f))
        assertTrue(TempoMath.isTempoWithinRange(8f))
        assertFalse(TempoMath.isTempoWithinRange(8.01f))
        assertFalse(TempoMath.isTempoWithinRange(-8.01f))
        assertFalse(TempoMath.isTempoWithinRange(Float.NaN))
    }

    @Test
    fun positionClockExtrapolatesUsingEffectiveRateAndStopsWhenPaused() {
        val clock = PositionClock()
        val start = 1_000_000_000L
        clock.sync(1_000L, start, rate = 1.1f, playing = true)
        assertEquals(2_100L, clock.positionAt(start + 1_000_000_000L))
        assertEquals(3_200L, clock.positionAt(start + 2_000_000_000L))
        assertTrue(clock.isPlaying())

        clock.sync(2_000L, start + 3_000_000_000L, rate = 0.98f, playing = false)
        assertEquals(2_000L, clock.positionAt(start + 10_000_000_000L))

        clock.updateRate(1.5f)
        clock.sync(500L, start, rate = 1.5f, playing = true)
        assertEquals(800L, clock.positionAt(start + 200_000_000L))
    }

    @Test
    fun positionClockDoesNotGoBackwardOnNegativeTimeDeltaAndResetKeepsPlayFlag() {
        val clock = PositionClock()
        clock.sync(250L, 10_000L, rate = 1.0f, playing = true)
        assertEquals(250L, clock.positionAt(9_000L))
        clock.reset(0L, 20_000_000L)
        assertEquals(5L, clock.positionAt(25_000_000L))
    }

    @Test
    fun beatMathComputesPhaseAnchorsAndWrappedErrors() {
        assertEquals(500f, BeatMath.beatDurationMs(120f), 0.001f)
        assertEquals(0f, BeatMath.beatDurationMs(0f), 0.001f)
        assertEquals(0.5f, BeatMath.beatPhase(250L, 120f, 0f), 0.0001f)
        assertEquals(0.5f, BeatMath.beatPhase(350L, 120f, 100f), 0.0001f)
        assertEquals(0.0f, BeatMath.beatPhase(1000L, 120f, 0f), 0.0001f)

        assertEquals(-0.25f, BeatMath.wrapBeatError(0.75f), 0.0001f)
        assertEquals(0.25f, BeatMath.wrapBeatError(-0.75f), 0.0001f)
        assertEquals(0f, BeatMath.wrapBeatError(Float.NaN), 0.0001f)
        assertEquals(-0.2f, BeatMath.phaseError(0.9f, 0.1f), 0.0001f)
        assertEquals(-100f, BeatMath.beatErrorMs(-0.2f, 120f), 0.001f)
    }

    @Test
    fun jogMathMatches33AndOneThirdRpmAndScalesWithRate() {
        assertEquals(1_800.0, JogMath.MS_PER_REVOLUTION, 0.0001)
        assertEquals(5.0, JogMath.MS_PER_DEGREE, 0.0001)
        assertEquals(200.0, JogMath.BASE_DEGREES_PER_SECOND, 0.0001)

        assertEquals(0f, JogMath.rotationDegrees(0L), 0.001f)
        assertEquals(90f, JogMath.rotationDegrees(450L), 0.001f)
        assertEquals(180f, JogMath.rotationDegrees(900L), 0.001f)
        assertEquals(0f, JogMath.rotationDegrees(1_800L), 0.001f)
        assertEquals(180f, JogMath.rotationDegrees(2_700L), 0.001f)

        assertEquals(450f, JogMath.seekDeltaMs(90f), 0.001f)
        assertEquals(10_450L, JogMath.linearScrubPositionMs(10_000L, 90f))
        assertEquals(0L, JogMath.linearScrubPositionMs(100L, -90f))
        assertEquals(0f, JogMath.seekDeltaMs(Float.NaN), 0.001f)
    }

    @Test
    fun jogBendIsBoundedAroundBaseAngularVelocity() {
        assertEquals(0f, JogMath.bendForAngularVelocity(200f), 0.0001f)
        assertEquals(-0.5f, JogMath.bendForAngularVelocity(100f), 0.0001f)
        assertEquals(0.5f, JogMath.bendForAngularVelocity(400f), 0.0001f)
        assertEquals(-0.5f, JogMath.bendForAngularVelocity(0f), 0.0001f)
        assertEquals(0.5f, JogMath.bendForAngularVelocity(1_000f), 0.0001f)
        assertEquals(0f, JogMath.bendForAngularVelocity(Float.NaN), 0.0001f)
    }
}
