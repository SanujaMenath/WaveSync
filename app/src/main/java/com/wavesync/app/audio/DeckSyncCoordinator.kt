package com.wavesync.app.audio

import java.util.Locale
import kotlin.math.abs

/**
 * Pure sync planning math: computes the follower tempo and bounded trim needed
 * to match the leader BPM and beat phase, gating at +/-8% tempo.
 */
object SyncPlanner {
    const val PHASE_TRIM_GAIN = 0.04f
    const val MAX_PHASE_TRIM = 0.015f

    data class Input(
        val leaderBpm: Float?,
        val leaderConfidence: Float,
        val leaderAnchorMs: Float,
        val leaderPositionMs: Long,
        val leaderEffectiveRate: Float,
        val leaderPlaying: Boolean,
        val followerBpm: Float?,
        val followerConfidence: Float,
        val followerAnchorMs: Float,
        val followerPositionMs: Long,
        val followerPlaying: Boolean
    )

    data class Plan(
        val enabled: Boolean,
        val tempoPercent: Float,
        val syncTrim: Float,
        val warning: Boolean,
        val statusMessage: String?
    )

    fun isBpmReady(bpm: Float?, confidence: Float): Boolean {
        return bpm != null && bpm.isFinite() && bpm > 0f &&
            confidence.isFinite() && confidence >= BpmRepository.MIN_SYNC_CONFIDENCE
    }

    fun plan(input: Input): Plan {
        if (!isBpmReady(input.leaderBpm, input.leaderConfidence) ||
            !isBpmReady(input.followerBpm, input.followerConfidence)
        ) {
            return Plan(
                enabled = false,
                tempoPercent = 0f,
                syncTrim = 0f,
                warning = false,
                statusMessage = "BPM unavailable"
            )
        }

        val leaderBpm = input.leaderBpm!!
        val followerBpm = input.followerBpm!!
        val required = TempoMath.requiredTempoPercent(
            leaderBpm,
            input.leaderEffectiveRate,
            followerBpm
        ) ?: return Plan(false, 0f, 0f, false, "BPM unavailable")

        if (!TempoMath.isTempoWithinRange(required)) {
            val direction = if (required > 0f) "+" else ""
            val formatted = String.format(Locale.US, "%.1f", required)
            return Plan(
                enabled = false,
                tempoPercent = 0f,
                syncTrim = 0f,
                warning = true,
                statusMessage = "Tempo required $direction$formatted% exceeds ±8%"
            )
        }

        val snappedTempo = TempoMath.snapTempoPercent(required)
        val targetRate = TempoMath.clampRate(1.0f + required / 100.0f)
        val snappedBaseRate = TempoMath.clampRate(1.0f + snappedTempo / 100.0f)

        var trim = targetRate - snappedBaseRate
        if (input.leaderPlaying && input.followerPlaying) {
            val leaderPhase = BeatMath.beatPhase(
                input.leaderPositionMs,
                leaderBpm,
                input.leaderAnchorMs
            )
            val followerPhase = BeatMath.beatPhase(
                input.followerPositionMs,
                followerBpm,
                input.followerAnchorMs
            )
            val errorBeats = BeatMath.phaseError(leaderPhase, followerPhase)
            val correction = (errorBeats * PHASE_TRIM_GAIN)
                .coerceIn(-MAX_PHASE_TRIM, MAX_PHASE_TRIM)
            trim += correction
        }

        trim = if (trim.isFinite()) {
            trim.coerceIn(-TempoMath.MAX_SYNC_TRIM, TempoMath.MAX_SYNC_TRIM)
        } else {
            0f
        }

        return Plan(
            enabled = true,
            tempoPercent = snappedTempo,
            syncTrim = trim,
            warning = false,
            statusMessage = null
        )
    }
}

/**
 * Coordinates the two decks' sync state. At most one deck is the follower of
 * the other at a time. The coordinator remembers the requested follower while
 * BPM is unavailable or the required tempo is out of range, so a later BPM,
 * track, seek or leader-tempo change re-evaluates sync automatically. It is
 * ticked on the main thread; all heavy audio work stays in the native engine.
 */
class DeckSyncCoordinator(
    private val deckA: DeckController,
    private val deckB: DeckController
) {
    private var requestedFollower: DeckController? = null

    fun isSyncRequested(deck: DeckController): Boolean = requestedFollower === deck

    fun toggleSync(deck: DeckController) {
        if (requestedFollower === deck) {
            requestedFollower = null
            disableSync(deck, clearWarning = true)
            return
        }

        // Only one follower at a time: enabling this deck clears the other.
        val previous = requestedFollower
        if (previous != null && previous !== deck) {
            disableSync(previous, clearWarning = true)
        }
        requestedFollower = deck
        apply(deck, leaderOf(deck))
    }

    fun onUserTempoChanged(deck: DeckController) {
        // Manually moving the synced deck's tempo opts out of sync.
        if (requestedFollower === deck) {
            requestedFollower = null
            disableSync(deck, clearWarning = true)
        }
    }

    fun update() {
        val follower = requestedFollower ?: return
        apply(follower, leaderOf(follower))
    }

    fun clearAll() {
        requestedFollower = null
        disableSync(deckA, clearWarning = true)
        disableSync(deckB, clearWarning = true)
    }

    private fun apply(follower: DeckController, leader: DeckController) {
        val plan = planFor(follower, leader)
        if (!plan.enabled) {
            // Low confidence / unknown BPM or >8% gating: keep the request
            // armed for re-evaluation but stop applying sync trim/automation.
            follower.setSyncTrim(0f)
            follower.setSyncState(
                enabled = false,
                warning = plan.warning,
                statusMessage = plan.statusMessage
            )
            return
        }
        if (abs(follower.tempoPercent - plan.tempoPercent) >= 0.05f) {
            follower.changeTempo(plan.tempoPercent)
        }
        follower.setSyncTrim(plan.syncTrim)
        follower.setSyncState(
            enabled = true,
            warning = false,
            statusMessage = null
        )
    }

    private fun disableSync(deck: DeckController, clearWarning: Boolean) {
        deck.setSyncTrim(0f)
        deck.setSyncState(
            enabled = false,
            warning = false,
            statusMessage = if (clearWarning) null else deck.syncStatusMessage
        )
    }

    private fun leaderOf(deck: DeckController): DeckController =
        if (deck === deckA) deckB else deckA

    private fun planFor(follower: DeckController, leader: DeckController): SyncPlanner.Plan {
        val input = SyncPlanner.Input(
            leaderBpm = leader.bpm,
            leaderConfidence = leader.bpmConfidence,
            leaderAnchorMs = leader.beatAnchorMs,
            leaderPositionMs = leader.positionMs,
            leaderEffectiveRate = leader.effectiveRate,
            leaderPlaying = leader.playbackState == PlaybackState.PLAYING,
            followerBpm = follower.bpm,
            followerConfidence = follower.bpmConfidence,
            followerAnchorMs = follower.beatAnchorMs,
            followerPositionMs = follower.positionMs,
            followerPlaying = follower.playbackState == PlaybackState.PLAYING
        )
        return SyncPlanner.plan(input)
    }
}
