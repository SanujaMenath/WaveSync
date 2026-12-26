package com.wavesync.app

import com.wavesync.app.audio.CueStateMachine
import com.wavesync.app.audio.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CueStateMachineTest {

    @Test
    fun pausedPressSetsAndMovesCuePointWhenAway() {
        val machine = CueStateMachine()
        val set = machine.onCueDown(1_000L, PlaybackState.PAUSED)
        assertEquals(CueStateMachine.Action.CUE_SET, set.action)
        assertEquals(1_000L, set.pointMs)
        assertEquals(1_000L, machine.cuePointMs)
        assertFalse(machine.previewing)

        val moved = machine.onCueDown(2_000L, PlaybackState.PAUSED)
        assertEquals(CueStateMachine.Action.CUE_SET, moved.action)
        assertEquals(2_000L, moved.pointMs)
        assertEquals(2_000L, machine.cuePointMs)
        assertFalse(machine.previewing)
    }

    @Test
    fun pausedPressAtCueWithinToleranceStartsPreviewAndReleaseReturns() {
        val machine = CueStateMachine()
        machine.onCueDown(2_000L, PlaybackState.PAUSED)

        val within = machine.onCueDown(2_005L, PlaybackState.PAUSED)
        assertEquals(CueStateMachine.Action.START_PREVIEW, within.action)
        assertEquals(2_000L, within.pointMs)
        assertTrue(machine.previewing)

        // Repeated press while previewing is ignored.
        val repeat = machine.onCueDown(2_001L, PlaybackState.PLAYING)
        assertEquals(CueStateMachine.Action.NONE, repeat.action)
        assertTrue(machine.previewing)

        val release = machine.onCueUp()
        assertEquals(CueStateMachine.Action.STOP_PREVIEW_AND_RETURN, release.action)
        assertEquals(2_000L, release.pointMs)
        assertFalse(machine.previewing)
    }

    @Test
    fun pausedPressOutsideToleranceMovesCueRatherThanPreviewing() {
        val machine = CueStateMachine()
        machine.onCueDown(2_000L, PlaybackState.PAUSED)

        val outside = machine.onCueDown(2_006L, PlaybackState.PAUSED)
        assertEquals(CueStateMachine.Action.CUE_SET, outside.action)
        assertEquals(2_006L, outside.pointMs)
        assertEquals(2_006L, machine.cuePointMs)
        assertFalse(machine.previewing)
    }

    @Test
    fun playingPressSeeksToExistingCueOrCapturesCurrentPosition() {
        val machine = CueStateMachine()
        val first = machine.onCueDown(1_500L, PlaybackState.PLAYING)
        assertEquals(CueStateMachine.Action.SEEK_TO_CUE_AND_PAUSE, first.action)
        assertEquals(1_500L, first.pointMs)
        assertEquals(1_500L, machine.cuePointMs)

        val later = machine.onCueDown(4_000L, PlaybackState.PLAYING)
        assertEquals(CueStateMachine.Action.SEEK_TO_CUE_AND_PAUSE, later.action)
        assertEquals(1_500L, later.pointMs)
        assertEquals(1_500L, machine.cuePointMs)
    }

    @Test
    fun stoppedAndIdlePressSetCueAndPersistAcrossStop() {
        val machine = CueStateMachine()
        val stopped = machine.onCueDown(700L, PlaybackState.STOPPED)
        assertEquals(CueStateMachine.Action.CUE_SET, stopped.action)
        assertEquals(700L, machine.cuePointMs)

        machine.onStop()
        assertEquals(700L, machine.cuePointMs)

        val paused = machine.onCueDown(700L, PlaybackState.PAUSED)
        assertEquals(CueStateMachine.Action.START_PREVIEW, paused.action)
        machine.onStop()
        assertFalse(machine.previewing)
        assertEquals(700L, machine.cuePointMs)
    }

    @Test
    fun seekAndCancelPreviewKeepCuePointForCurrentTrack() {
        val machine = CueStateMachine()
        machine.onCueDown(1_000L, PlaybackState.PAUSED)
        machine.onCueDown(1_000L, PlaybackState.PAUSED)
        assertTrue(machine.previewing)

        machine.onSeekRequested()
        assertFalse(machine.previewing)
        assertEquals(1_000L, machine.cuePointMs)

        machine.onCueDown(1_000L, PlaybackState.PAUSED)
        assertTrue(machine.cancelPreview())
        assertFalse(machine.previewing)
        assertFalse(machine.cancelPreview())
        assertEquals(1_000L, machine.cuePointMs)
    }

    @Test
    fun trackChangeClearsCueAndPreview() {
        val machine = CueStateMachine()
        machine.onCueDown(3_000L, PlaybackState.PAUSED)
        machine.onCueDown(3_000L, PlaybackState.PAUSED)
        assertTrue(machine.previewing)

        machine.onTrackChanged()
        assertNull(machine.cuePointMs)
        assertFalse(machine.previewing)

        val release = machine.onCueUp()
        assertEquals(CueStateMachine.Action.NONE, release.action)
        assertNull(release.pointMs)
    }
}
