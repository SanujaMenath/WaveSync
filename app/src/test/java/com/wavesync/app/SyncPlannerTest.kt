package com.wavesync.app

import com.wavesync.app.audio.SyncPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncPlannerTest {

    private fun input(
        leaderBpm: Float? = 120f,
        leaderConfidence: Float = 0.9f,
        leaderAnchorMs: Float = 0f,
        leaderPositionMs: Long = 0L,
        leaderEffectiveRate: Float = 1f,
        leaderPlaying: Boolean = false,
        followerBpm: Float? = 120f,
        followerConfidence: Float = 0.9f,
        followerAnchorMs: Float = 0f,
        followerPositionMs: Long = 0L,
        followerPlaying: Boolean = false
    ) = SyncPlanner.Input(
        leaderBpm = leaderBpm,
        leaderConfidence = leaderConfidence,
        leaderAnchorMs = leaderAnchorMs,
        leaderPositionMs = leaderPositionMs,
        leaderEffectiveRate = leaderEffectiveRate,
        leaderPlaying = leaderPlaying,
        followerBpm = followerBpm,
        followerConfidence = followerConfidence,
        followerAnchorMs = followerAnchorMs,
        followerPositionMs = followerPositionMs,
        followerPlaying = followerPlaying
    )

    @Test
    fun matchingBpmsPlanZeroTempoAndNoTrim() {
        val plan = SyncPlanner.plan(input())
        assertTrue(plan.enabled)
        assertEquals(0f, plan.tempoPercent, 0.0001f)
        assertEquals(0f, plan.syncTrim, 0.0001f)
        assertFalse(plan.warning)
        assertNull(plan.statusMessage)
    }

    @Test
    fun requiredTempoRatioWithinRangeIsSnappedToTenths() {
        val plan = SyncPlanner.plan(
            input(leaderBpm = 125f, followerBpm = 125f)
        )
        assertTrue(plan.enabled)
        assertEquals(0f, plan.tempoPercent, 0.0001f)

        val under = SyncPlanner.plan(
            input(leaderBpm = 120f, followerBpm = 125f)
        )
        assertTrue(under.enabled)
        assertEquals(-4.0f, under.tempoPercent, 0.0001f)
        assertEquals(0f, under.syncTrim, 0.0001f)

        val over = SyncPlanner.plan(
            input(leaderBpm = 130f, followerBpm = 125f)
        )
        assertTrue(over.enabled)
        assertEquals(4.0f, over.tempoPercent, 0.0001f)
    }

    @Test
    fun leaderEffectiveRateChangesRequiredFollowerTempo() {
        val plan = SyncPlanner.plan(
            input(
                leaderBpm = 124f,
                leaderEffectiveRate = 1.02f,
                followerBpm = 120f
            )
        )
        assertTrue(plan.enabled)
        assertEquals(5.4f, plan.tempoPercent, 0.0001f)
        // 120 * 1.054 == 124 * 1.02
        assertEquals(
            124f * 1.02f,
            120f * (1f + plan.tempoPercent / 100f + plan.syncTrim),
            0.01f
        )
    }

    @Test
    fun outOfRangeTempoDisablesSyncWithWarning() {
        val tooFast = SyncPlanner.plan(
            input(leaderBpm = 140f, followerBpm = 120f)
        )
        assertFalse(tooFast.enabled)
        assertEquals(0f, tooFast.tempoPercent, 0.0001f)
        assertEquals(0f, tooFast.syncTrim, 0.0001f)
        assertTrue(tooFast.warning)
        assertTrue(tooFast.statusMessage!!.contains("exceeds"))
        assertTrue(tooFast.statusMessage!!.contains("+"))

        val tooSlow = SyncPlanner.plan(
            input(leaderBpm = 100f, followerBpm = 120f)
        )
        assertFalse(tooSlow.enabled)
        assertTrue(tooSlow.warning)
        assertTrue(tooSlow.statusMessage!!.contains("exceeds"))
    }

    @Test
    fun unavailableOrLowConfidenceBpmDisablesWithoutRangeWarning() {
        val unknown = SyncPlanner.plan(input(leaderBpm = null))
        assertFalse(unknown.enabled)
        assertFalse(unknown.warning)
        assertEquals("BPM unavailable", unknown.statusMessage)

        val lowConfidence = SyncPlanner.plan(
            input(followerBpm = 120f, followerConfidence = 0.44f)
        )
        assertFalse(lowConfidence.enabled)
        assertFalse(lowConfidence.warning)
        assertEquals("BPM unavailable", lowConfidence.statusMessage)
    }

    @Test
    fun confidenceGateIsInclusiveAtMinimum() {
        val plan = SyncPlanner.plan(
            input(
                leaderConfidence = 0.45f,
                followerConfidence = 0.45f
            )
        )
        assertTrue(plan.enabled)
    }

    @Test
    fun phaseCorrectionIsAppliedOnlyWhileBothDecksArePlayingAndIsBounded() {
        // 120 BPM -> 500 ms beat. Leader 200 ms = 0.4 beat ahead of follower 0.
        val playingPlan = SyncPlanner.plan(
            input(
                leaderPositionMs = 200L,
                followerPositionMs = 0L,
                leaderPlaying = true,
                followerPlaying = true
            )
        )
        assertTrue(playingPlan.enabled)
        assertEquals(SyncPlanner.MAX_PHASE_TRIM, playingPlan.syncTrim, 0.0001f)

        // Same phase error with follower paused: no phase trim applied.
        val pausedPlan = SyncPlanner.plan(
            input(
                leaderPositionMs = 200L,
                followerPositionMs = 0L,
                leaderPlaying = true,
                followerPlaying = false
            )
        )
        assertTrue(pausedPlan.enabled)
        assertEquals(0f, pausedPlan.syncTrim, 0.0001f)
    }

    @Test
    fun phaseCorrectionSlowsFollowerWhenAheadAndSpeedsWhenBehind() {
        // Leader at 0, follower 200 ms ahead (phase 0.4) -> error -0.4 -> -trim.
        val followerAhead = SyncPlanner.plan(
            input(
                leaderPositionMs = 0L,
                followerPositionMs = 200L,
                leaderPlaying = true,
                followerPlaying = true
            )
        )
        assertTrue(followerAhead.syncTrim < -0.005f)
        assertTrue(kotlin.math.abs(followerAhead.syncTrim) <= 0.01501f)

        // Leader ahead -> positive trim speeds follower.
        val leaderAhead = SyncPlanner.plan(
            input(
                leaderPositionMs = 200L,
                followerPositionMs = 0L,
                leaderPlaying = true,
                followerPlaying = true
            )
        )
        assertTrue(leaderAhead.syncTrim > 0.005f)
        assertTrue(kotlin.math.abs(leaderAhead.syncTrim) <= 0.01501f)
    }
}
