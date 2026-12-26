package com.wavesync.app.audio

import kotlin.math.abs

/**
 * Pure cue-point state machine (no Android/native dependencies).
 *
 * Semantics implemented:
 *  - No cue / paused away / stopped: pressing Cue captures the current source
 *    position as the cue point (moving an existing cue when paused away).
 *  - Playing: pressing Cue seeks to the cue point (creating it at the current
 *    position if missing) and pauses there.
 *  - Paused at the cue point: press-and-hold starts a preview from the cue;
 *    release pauses and returns exactly to the cue point.
 *  - The cue point persists across seek, pause and Stop for the same loaded
 *    track, and is cleared only when the track changes.
 *  - Preview is cancelled safely by seek, Stop, transport pause/play and
 *    track changes.
 */
class CueStateMachine {
    enum class Action {
        NONE,
        CUE_SET,
        SEEK_TO_CUE_AND_PAUSE,
        START_PREVIEW,
        STOP_PREVIEW_AND_RETURN
    }

    data class Decision(val action: Action, val pointMs: Long?)

    var cuePointMs: Long? = null
        private set

    var previewing: Boolean = false
        private set

    fun onTrackChanged() {
        cuePointMs = null
        previewing = false
    }

    fun onSeekRequested() {
        previewing = false
    }

    fun onStop() {
        previewing = false
    }

    fun cancelPreview(): Boolean {
        val wasPreviewing = previewing
        previewing = false
        return wasPreviewing
    }

    fun onCueDown(positionMs: Long, state: PlaybackState): Decision {
        val position = positionMs.coerceAtLeast(0L)
        if (previewing) return Decision(Action.NONE, cuePointMs)

        return when (state) {
            PlaybackState.PLAYING -> {
                val point = cuePointMs ?: position.also { cuePointMs = it }
                Decision(Action.SEEK_TO_CUE_AND_PAUSE, point)
            }

            PlaybackState.PAUSED -> {
                val point = cuePointMs
                when {
                    point == null -> {
                        cuePointMs = position
                        Decision(Action.CUE_SET, position)
                    }

                    abs(position - point) <= AT_CUE_TOLERANCE_MS -> {
                        previewing = true
                        Decision(Action.START_PREVIEW, point)
                    }

                    else -> {
                        cuePointMs = position
                        Decision(Action.CUE_SET, position)
                    }
                }
            }

            else -> {
                cuePointMs = position
                Decision(Action.CUE_SET, position)
            }
        }
    }

    fun onCueUp(): Decision {
        if (!previewing) return Decision(Action.NONE, cuePointMs)
        previewing = false
        return Decision(Action.STOP_PREVIEW_AND_RETURN, cuePointMs)
    }

    companion object {
        const val AT_CUE_TOLERANCE_MS = 5L
    }
}
