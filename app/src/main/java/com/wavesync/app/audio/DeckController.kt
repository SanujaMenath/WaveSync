package com.wavesync.app.audio

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.abs
import kotlin.math.roundToInt

enum class PlaybackState {
    IDLE,
    PLAYING,
    PAUSED,
    STOPPED,
    COMPLETED,
    ERROR
}

/**
 * Fully independent controller for a single DJ deck (Deck A or Deck B).
 * Owns its own NativeAudioEngine handle, AudioDecoder, decoder thread, and UI state.
 */
class DeckController(
    val label: String,
    deckIndex: Int
) {
    private val engine = NativeAudioEngine(deckIndex)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val controlLock = ReentrantLock()
    private val stateCondition = controlLock.newCondition()
    private val shutdownCoordinator = DeckShutdownCoordinator()

    @Volatile
    private var isStreaming = false

    @Volatile
    private var isPaused = false

    @Volatile
    private var pendingSeekMs: Long? = null

    // True from an asynchronous play-start/seek request until the decoder
    // thread has positioned the native engine and (when appropriate) resumed
    // it. Polls must not read the engine's previous position during this
    // window or the UI would briefly jump back to a stale source frame.
    @Volatile
    private var positionSyncInFlight = false

    @Volatile
    private var streamGeneration: Long = 0L

    private var streamThread: Thread? = null

    private val waveformScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var waveformLoadJob: Job? = null
    private var waveformTrackKey: String? = null
    private var bpmAnalysisJob: Job? = null
    private var bpmTrackKey: String? = null
    private val cueMachine = CueStateMachine()
    private val positionClock = PositionClock()
    private val tapIntervalsNanos = ArrayDeque<Long>()
    private var lastTapNanos: Long = 0L

    @Volatile
    private var jogBend: Float = 0f

    @Volatile
    private var syncTrim: Float = 0f

    private var jogScrubActive = false
    private var jogScrubStartMs = 0L
    private var jogScrubTargetMs = 0L

    /** Invoked on the main thread when sync needs re-evaluation. */
    var onSyncInvalidated: (() -> Unit)? = null

    var selectedSong by mutableStateOf<Uri?>(null)
        private set

    var waveformData by mutableStateOf<WaveformData?>(null)
        private set

    var isWaveformLoading by mutableStateOf(false)
        private set

    var waveformSelectionVersion by mutableLongStateOf(0L)
        private set

    var trackName by mutableStateOf("No song selected")
        private set

    var trackArtist by mutableStateOf("")
        private set

    var playbackState by mutableStateOf(PlaybackState.IDLE)
        private set

    var statusMessage by mutableStateOf("Select a track")
        private set

    var durationMs by mutableLongStateOf(0L)
        private set

    var positionMs by mutableLongStateOf(0L)
        private set

    var isDraggingSlider by mutableStateOf(false)
        private set

    var dragPositionMs by mutableLongStateOf(0L)
        private set

    var volume by mutableFloatStateOf(1.0f)
        private set

    private var eqState = DeckEqState()
    private var eqSettingsContext: Context? = null
    private val eqSettingsKey = DeckSettingsStore.keyForDeck(deckIndex)

    var eqLowDb by mutableFloatStateOf(0.0f)
        private set

    var eqLowMidDb by mutableFloatStateOf(0.0f)
        private set

    var eqMidDb by mutableFloatStateOf(0.0f)
        private set

    var eqHighMidDb by mutableFloatStateOf(0.0f)
        private set

    var eqHighDb by mutableFloatStateOf(0.0f)
        private set

    var eqActivePresetId by mutableStateOf(EqPresets.FLAT_ID)
        private set

    var eqCustomPresets by mutableStateOf<List<EqPreset>>(emptyList())
        private set

    val eqAvailablePresets: List<EqPreset>
        get() = EqPresets.BUILT_IN_PRESETS + eqCustomPresets

    val eqActivePresetName: String
        get() {
            val activeId = eqActivePresetId
            if (activeId == EqSettings.CUSTOM_PRESET_ID) return EqSettings.CUSTOM_PRESET_NAME
            EqPresets.builtIn(activeId)?.let { return it.name }
            return eqCustomPresets.firstOrNull { it.id == activeId }?.name
                ?: EqPresets.FLAT_NAME
        }

    // Real-time DJ Effects state
    var filterEnabled by mutableStateOf(false)
        private set
    var filterMode by mutableStateOf(0) // 0 = LP, 1 = HP
        private set
    var filterCutoff by mutableFloatStateOf(1.0f)
        private set

    var echoEnabled by mutableStateOf(false)
        private set
    var echoDelayMs by mutableFloatStateOf(300f)
        private set
    var echoFeedback by mutableFloatStateOf(0.35f)
        private set
    var echoMix by mutableFloatStateOf(0.3f)
        private set

    var reverbEnabled by mutableStateOf(false)
        private set
    var reverbRoomSize by mutableFloatStateOf(0.5f)
        private set
    var reverbDecay by mutableFloatStateOf(0.5f)
        private set
    var reverbMix by mutableFloatStateOf(0.25f)
        private set

    var flangerEnabled by mutableStateOf(false)
        private set
    var flangerRateHz by mutableFloatStateOf(0.5f)
        private set
    var flangerDepth by mutableFloatStateOf(0.5f)
        private set
    var flangerMix by mutableFloatStateOf(0.3f)
        private set

    // Phase 2: rate, cue, BPM and sync state
    var tempoPercent by mutableFloatStateOf(0f)
        private set

    var effectiveRate by mutableFloatStateOf(1f)
        private set

    var cuePointMs by mutableStateOf<Long?>(null)
        private set

    var isCuePreviewing by mutableStateOf(false)
        private set

    var bpm by mutableStateOf<Float?>(null)
        private set

    var bpmConfidence by mutableFloatStateOf(0f)
        private set

    var beatAnchorMs by mutableFloatStateOf(0f)
        private set

    var isTapTempoOverride by mutableStateOf(false)
        private set

    var syncEnabled by mutableStateOf(false)
        private set

    var syncWarning by mutableStateOf(false)
        private set

    var syncStatusMessage by mutableStateOf<String?>(null)
        private set

    var isJogBendActive by mutableStateOf(false)
        private set

    fun updateFilter(enabled: Boolean = filterEnabled, mode: Int = filterMode, cutoff: Float = filterCutoff) {
        filterEnabled = enabled
        filterMode = EffectParams.clampFilterMode(mode)
        filterCutoff = EffectParams.clampCutoff(cutoff)
        engine.setFilter(filterEnabled, filterMode, filterCutoff)
    }

    fun updateEcho(
        enabled: Boolean = echoEnabled,
        delayMs: Float = echoDelayMs,
        feedback: Float = echoFeedback,
        mix: Float = echoMix
    ) {
        echoEnabled = enabled
        echoDelayMs = EffectParams.clampEchoDelay(delayMs)
        echoFeedback = EffectParams.clampEchoFeedback(feedback)
        echoMix = EffectParams.clampMix(mix)
        engine.setEcho(echoEnabled, echoDelayMs, echoFeedback, echoMix)
    }

    fun updateReverb(
        enabled: Boolean = reverbEnabled,
        roomSize: Float = reverbRoomSize,
        decay: Float = reverbDecay,
        mix: Float = reverbMix
    ) {
        reverbEnabled = enabled
        reverbRoomSize = EffectParams.clampReverbRoom(roomSize)
        reverbDecay = EffectParams.clampReverbDecay(decay)
        reverbMix = EffectParams.clampMix(mix)
        engine.setReverb(reverbEnabled, reverbRoomSize, reverbDecay, reverbMix)
    }

    fun updateFlanger(
        enabled: Boolean = flangerEnabled,
        rateHz: Float = flangerRateHz,
        depth: Float = flangerDepth,
        mix: Float = flangerMix
    ) {
        flangerEnabled = enabled
        flangerRateHz = EffectParams.clampFlangerRate(rateHz)
        flangerDepth = EffectParams.clampFlangerDepth(depth)
        flangerMix = EffectParams.clampMix(mix)
        engine.setFlanger(flangerEnabled, flangerRateHz, flangerDepth, flangerMix)
    }

    fun resetEffects() {
        val defaults = EffectParams.defaults()
        filterEnabled = defaults.filterEnabled
        filterMode = defaults.filterMode
        filterCutoff = defaults.filterCutoff
        echoEnabled = defaults.echoEnabled
        echoDelayMs = defaults.echoDelayMs
        echoFeedback = defaults.echoFeedback
        echoMix = defaults.echoMix
        reverbEnabled = defaults.reverbEnabled
        reverbRoomSize = defaults.reverbRoomSize
        reverbDecay = defaults.reverbDecay
        reverbMix = defaults.reverbMix
        flangerEnabled = defaults.flangerEnabled
        flangerRateHz = defaults.flangerRateHz
        flangerDepth = defaults.flangerDepth
        flangerMix = defaults.flangerMix
        engine.resetEffects()
    }

    fun setRecordingCaptureEnabled(enabled: Boolean) = engine.setRecordingCaptureEnabled(enabled)
    fun clearRecordingBuffer() = engine.clearRecordingBuffer()
    fun readRecordedSamples(dest: FloatArray, maxSamples: Int): Int = engine.readRecordedSamples(dest, maxSamples)
    fun getDroppedRecordedFrames(): Long = engine.getDroppedRecordedFrames()

    fun updateVolume(newVolume: Float) {
        val clamped = newVolume.coerceIn(0f, 1f)
        volume = clamped
        engine.setVolume(clamped)
    }

    // ---- Phase 3: five-band EQ presets, custom presets, persistence ----

    fun restoreEqSettings(context: Context) {
        val appContext = context.applicationContext
        eqSettingsContext = appContext
        val restored = DeckSettingsStore.loadEqState(appContext, eqSettingsKey)
        applyEqState(restored, persist = false)
    }

    fun selectEqPreset(presetId: String): EqPresetResult {
        val result = eqState.selectPreset(presetId)
        if (result is EqPresetResult.Success && result.state != eqState) {
            applyEqState(result.state, persist = true)
        }
        return result
    }

    fun updateEqBand(index: Int, gainDb: Float) {
        val next = eqState.adjustBand(index, gainDb)
        if (next != eqState) applyEqState(next, persist = true)
    }

    fun resetEqBand(index: Int) {
        val next = eqState.resetBand(index)
        if (next != eqState) applyEqState(next, persist = true)
    }

    fun saveEqCustomPreset(name: String): EqPresetResult {
        val result = eqState.saveCustomPreset(name)
        if (result is EqPresetResult.Success) applyEqState(result.state, persist = true)
        return result
    }

    fun renameEqCustomPreset(presetId: String, newName: String): EqPresetResult {
        val result = eqState.renameCustomPreset(presetId, newName)
        if (result is EqPresetResult.Success && result.state != eqState) {
            applyEqState(result.state, persist = true)
        }
        return result
    }

    fun deleteEqCustomPreset(presetId: String): EqPresetResult {
        val result = eqState.deleteCustomPreset(presetId)
        if (result is EqPresetResult.Success) applyEqState(result.state, persist = true)
        return result
    }

    // Compatibility bridge used by the existing 3-control EQ overlay until
    // Stage 3.4 replaces it with the full five-band panel.
    fun updateEq(lowDb: Float = eqLowDb, midDb: Float = eqMidDb, highDb: Float = eqHighDb) {
        updateEqBands(
            lowDb = lowDb,
            lowMidDb = eqLowMidDb,
            midDb = midDb,
            highMidDb = eqHighMidDb,
            highDb = highDb
        )
    }

    fun updateEqBands(
        lowDb: Float = eqLowDb,
        lowMidDb: Float = eqLowMidDb,
        midDb: Float = eqMidDb,
        highMidDb: Float = eqHighMidDb,
        highDb: Float = eqHighDb
    ) {
        val next = eqState.withManualGains(
            listOf(lowDb, lowMidDb, midDb, highMidDb, highDb)
        )
        if (next != eqState) applyEqState(next, persist = true)
    }

    // RESET EQ always returns to Flat (0 dB on all bands), regardless of the
    // previously selected preset.
    fun resetEq() {
        val next = eqState.resetToFlat()
        if (next != eqState) applyEqState(next, persist = true)
    }

    private fun applyEqState(state: DeckEqState, persist: Boolean) {
        eqState = state
        eqLowDb = state.gainsDb[0]
        eqLowMidDb = state.gainsDb[1]
        eqMidDb = state.gainsDb[2]
        eqHighMidDb = state.gainsDb[3]
        eqHighDb = state.gainsDb[4]
        eqActivePresetId = state.activePresetId
        eqCustomPresets = state.customPresets
        engine.setEq(eqLowDb, eqLowMidDb, eqMidDb, eqHighMidDb, eqHighDb)
        if (persist) {
            eqSettingsContext?.let { context ->
                DeckSettingsStore.saveEqState(context, eqSettingsKey, state)
            }
        }
    }

    // ---- Phase 2: tempo / rate / jog ----

    fun changeTempo(percent: Float) {
        val snapped = TempoMath.snapTempoPercent(percent)
        tempoPercent = snapped
        recomputeRate()
    }

    fun resetTempo() {
        changeTempo(0f)
    }

    fun setJogBend(bend: Float) {
        val safe = if (bend.isFinite()) {
            bend.coerceIn(-TempoMath.MAX_JOG_BEND, TempoMath.MAX_JOG_BEND)
        } else {
            0f
        }
        if (safe == jogBend) return
        jogBend = safe
        isJogBendActive = abs(safe) > 0.0001f
        recomputeRate()
    }

    fun clearJogBend() {
        if (jogBend == 0f && !isJogBendActive) return
        jogBend = 0f
        isJogBendActive = false
        recomputeRate()
    }

    fun setSyncTrim(trim: Float) {
        val safe = if (trim.isFinite()) {
            trim.coerceIn(-TempoMath.MAX_SYNC_TRIM, TempoMath.MAX_SYNC_TRIM)
        } else {
            0f
        }
        if (safe == syncTrim) return
        syncTrim = safe
        recomputeRate()
    }

    fun setSyncState(enabled: Boolean, warning: Boolean, statusMessage: String?) {
        syncEnabled = enabled
        syncWarning = warning
        syncStatusMessage = statusMessage
    }

    private fun recomputeRate() {
        val newRate = TempoMath.effectiveRate(tempoPercent, jogBend, syncTrim)
        effectiveRate = newRate
        engine.setRate(newRate)
        val now = System.nanoTime()
        if (playbackState == PlaybackState.PLAYING) {
            val predicted = clampToDuration(positionClock.positionAt(now))
            positionClock.sync(predicted, now, newRate, playing = true)
        } else {
            positionClock.updateRate(newRate)
        }
    }

    fun beginJogScrub() {
        if (playbackState != PlaybackState.PAUSED || cueMachine.previewing) return
        jogScrubActive = true
        jogScrubStartMs = positionMs
        jogScrubTargetMs = positionMs
    }

    fun updateJogScrub(totalAngleDeltaDegrees: Float) {
        if (!jogScrubActive) return
        val target = WaveformMath.clampSeek(
            JogMath.linearScrubPositionMs(jogScrubStartMs, totalAngleDeltaDegrees),
            durationMs
        )
        jogScrubTargetMs = target
        positionMs = target
        positionClock.sync(target, System.nanoTime(), effectiveRate, playing = false)
        if (isStreaming) requestSeek(target)
    }

    fun endJogScrub() {
        if (!jogScrubActive) return
        jogScrubActive = false
        val target = WaveformMath.clampSeek(jogScrubTargetMs, durationMs)
        seekTo(target)
    }

    // ---- Phase 2: cue state machine ----

    fun cueDown() {
        if (selectedSong == null) return
        val pos = currentSourcePositionMs()
        val decision = cueMachine.onCueDown(pos, playbackState)
        syncCueState()
        when (decision.action) {
            CueStateMachine.Action.CUE_SET -> {
                statusMessage = "Cue set"
            }

            CueStateMachine.Action.SEEK_TO_CUE_AND_PAUSE -> {
                val point = decision.pointMs ?: return
                if (playbackState == PlaybackState.PLAYING) {
                    pause()
                }
                seekTo(point)
                statusMessage = "Cue point"
            }

            CueStateMachine.Action.START_PREVIEW -> {
                val point = decision.pointMs ?: return
                positionMs = WaveformMath.clampSeek(point, durationMs)
                if (playbackState == PlaybackState.PAUSED) {
                    // Preview only starts when already parked at the cue, so
                    // the primed ring is already aligned with the cue point.
                    resume()
                    statusMessage = "Cue preview"
                }
            }

            CueStateMachine.Action.STOP_PREVIEW_AND_RETURN,
            CueStateMachine.Action.NONE -> Unit
        }
    }

    fun cueUp() {
        val decision = cueMachine.onCueUp()
        syncCueState()
        if (decision.action == CueStateMachine.Action.STOP_PREVIEW_AND_RETURN) {
            val point = decision.pointMs ?: return
            if (playbackState == PlaybackState.PLAYING) {
                pause()
            }
            seekTo(point)
            statusMessage = "Cue point"
        }
    }

    private fun syncCueState() {
        cuePointMs = cueMachine.cuePointMs
        isCuePreviewing = cueMachine.previewing
    }

    // ---- Phase 2: BPM / tap tempo ----

    fun requestBpmAnalysis(context: Context) {
        val uri = selectedSong
        if (uri == null) {
            bpmAnalysisJob?.cancel()
            bpmAnalysisJob = null
            bpmTrackKey = null
            return
        }

        val key = uri.toString()
        if (bpmTrackKey == key) return

        bpmAnalysisJob?.cancel()
        bpmTrackKey = key

        val cached = BpmRepository.getCached(context, uri)
        if (cached != null) {
            applyBpmEstimate(cached, isOverride = false)
            return
        }

        val appContext = context.applicationContext
        bpmAnalysisJob = waveformScope.launch {
            val estimate = BpmRepository.analyze(appContext, uri, durationMs)
            if (bpmTrackKey == key && selectedSong == uri && estimate != null) {
                applyBpmEstimate(estimate, isOverride = false)
            }
        }
    }

    fun applyBpmEstimate(estimate: BpmEstimate, isOverride: Boolean) {
        if (!isOverride && isTapTempoOverride) return
        bpm = estimate.bpm
        bpmConfidence = estimate.confidence.coerceIn(0f, 1f)
        beatAnchorMs = estimate.beatAnchorMs
        isTapTempoOverride = isOverride
        onSyncInvalidated?.invoke()
    }

    fun registerTapTempo(context: Context) {
        val uri = selectedSong ?: return
        val now = System.nanoTime()
        if (lastTapNanos == 0L || now - lastTapNanos > 2_000_000_000L) {
            tapIntervalsNanos.clear()
            lastTapNanos = now
            return
        }
        tapIntervalsNanos.addLast(now - lastTapNanos)
        lastTapNanos = now
        while (tapIntervalsNanos.size > 16) {
            tapIntervalsNanos.removeFirst()
        }
        if (tapIntervalsNanos.isEmpty()) return

        var sum = 0.0
        for (interval in tapIntervalsNanos) sum += interval.toDouble()
        val averageNs = (sum / tapIntervalsNanos.size).coerceAtLeast(1.0)
        val rawBpm = 60_000_000_000.0 / averageNs
        val clampedBpm = rawBpm.coerceIn(
            BpmDetector.MIN_BPM.toDouble(),
            BpmDetector.MAX_BPM.toDouble()
        ).toFloat()

        val beatMs = BeatMath.beatDurationMs(clampedBpm)
        val posMs = currentSourcePositionMs()
        val anchor = if (beatMs > 0f) {
            (posMs.toDouble() % beatMs.toDouble()).toFloat()
        } else {
            0f
        }
        bpm = clampedBpm
        bpmConfidence = 1f
        beatAnchorMs = anchor
        isTapTempoOverride = true
        BpmRepository.saveTapOverride(context.applicationContext, uri, clampedBpm, anchor)
        onSyncInvalidated?.invoke()
    }

    /**
     * Frame-driven smooth position update between native polls. Called from
     * the UI frame loop while playing; bounded and pure extrapolation.
     */
    fun tickPosition() {
        if (playbackState != PlaybackState.PLAYING || isDraggingSlider) return
        val predicted = positionClock.positionAt(System.nanoTime())
        val clamped = clampToDuration(predicted)
        if (clamped != positionMs) {
            positionMs = clamped
        }
    }

    private fun isPositionSyncPending(): Boolean =
        positionSyncInFlight || pendingSeekMs != null

    private fun currentSourcePositionMs(): Long {
        val raw = if (playbackState == PlaybackState.PLAYING &&
            !isPositionSyncPending()
        ) {
            engine.getPositionMs()
        } else {
            positionMs
        }
        return clampToDuration(raw)
    }

    private fun clampToDuration(position: Long): Long {
        return if (durationMs > 0L) {
            position.coerceIn(0L, durationMs)
        } else {
            position.coerceAtLeast(0L)
        }
    }

    fun setCrossfader(position: Float) {
        engine.setCrossfader(position.coerceIn(0f, 1f))
    }

    fun setMasterVolume(masterVolume: Float) {
        engine.setMasterVolume(masterVolume.coerceIn(0f, 1f))
    }

    fun getMasterPeakLevel(): Float = engine.getMasterPeakLevel()

    fun isMasterLimiterActive(): Boolean = engine.isMasterLimiterActive()

    fun readMasterSpectrumSamples(dest: FloatArray, maxSamples: Int): Int =
        engine.readMasterSpectrumSamples(dest, maxSamples)

    fun recoverMixerStream(): Boolean = engine.recoverMixerStream()

    fun selectTrack(context: Context, uri: Uri) {
        selectTrack(
            uri = uri,
            displayName = getFileName(context, uri),
            knownDurationMs = 0L,
            artistName = ""
        )
    }

    fun selectTrack(
        uri: Uri,
        displayName: String,
        knownDurationMs: Long = 0L,
        artistName: String = ""
    ) {
        val wasActive = playbackState == PlaybackState.PLAYING ||
            playbackState == PlaybackState.PAUSED
        if (wasActive) {
            stop()
        }

        selectedSong = uri
        trackName = displayName
        trackArtist = artistName.trim()
        positionMs = 0L
        durationMs = knownDurationMs.coerceAtLeast(0L)
        isDraggingSlider = false
        pendingSeekMs = null
        positionSyncInFlight = false
        playbackState = PlaybackState.STOPPED
        statusMessage = "Ready to play"

        // Phase 2 track-change reset: cue point, tempo/jog/sync trim, BPM and
        // any preview/scrub state belong to the previously loaded track.
        cueMachine.onTrackChanged()
        cuePointMs = null
        isCuePreviewing = false
        jogScrubActive = false
        isJogBendActive = false
        jogBend = 0f
        syncTrim = 0f
        tempoPercent = 0f
        effectiveRate = 1f
        engine.setRate(1f)
        positionClock.updateRate(1f)
        positionClock.reset(0L, System.nanoTime())
        syncEnabled = false
        syncWarning = false
        syncStatusMessage = null
        clearBpmTrackState()
        onSyncInvalidated?.invoke()

        // Cancel any waveform generation for the previous track so stale
        // results can never be applied to the newly selected track.
        waveformLoadJob?.cancel()
        waveformLoadJob = null
        waveformTrackKey = null
        waveformData = null
        isWaveformLoading = false
        waveformSelectionVersion += 1L
    }

    private fun clearBpmTrackState() {
        bpmAnalysisJob?.cancel()
        bpmAnalysisJob = null
        bpmTrackKey = null
        bpm = null
        bpmConfidence = 0f
        beatAnchorMs = 0f
        isTapTempoOverride = false
        tapIntervalsNanos.clear()
        lastTapNanos = 0L
    }

    /**
     * Requests waveform generation for the currently selected track. Results
     * are cached by URI, so revisiting a track reuses its waveform without
     * decoding again. Safe to call repeatedly from Compose effects.
     */
    fun requestWaveform(context: Context) {
        val uri = selectedSong
        if (uri == null) {
            waveformLoadJob?.cancel()
            waveformLoadJob = null
            waveformTrackKey = null
            waveformData = null
            isWaveformLoading = false
            return
        }

        val key = uri.toString()
        if (waveformTrackKey == key) return

        waveformLoadJob?.cancel()
        waveformTrackKey = key
        waveformData = null

        val cached = Waveforms.repository.getCached(uri)
        if (cached != null) {
            waveformData = cached
            isWaveformLoading = false
            if (cached.durationMs > 0L) updateDurationIfUnknown(cached.durationMs)
            return
        }

        isWaveformLoading = true
        val appContext = context.applicationContext
        waveformLoadJob = waveformScope.launch {
            val result = Waveforms.repository.load(appContext, uri, durationMs)
            if (waveformTrackKey == key && selectedSong == uri) {
                waveformData = result
                isWaveformLoading = false
                if (result != null && result.durationMs > 0L) {
                    updateDurationIfUnknown(result.durationMs)
                }
            }
        }
    }

    fun onSliderDrag(newPositionMs: Long) {
        isDraggingSlider = true
        dragPositionMs = newPositionMs
    }

    fun onSliderDragFinished() {
        val targetMs = WaveformMath.clampSeek(dragPositionMs, durationMs)
        isDraggingSlider = false
        seekTo(targetMs)
    }

    /**
     * Seeks to an absolute position. Safe to call while stopped, playing or
     * paused. While playing/paused the decoder thread performs the seek; while
     * stopped the position is used by the next play() call.
     */
    fun seekTo(targetMs: Long) {
        val clamped = WaveformMath.clampSeek(targetMs, durationMs)

        val wasPreviewing = cueMachine.cancelPreview()
        if (wasPreviewing) {
            syncCueState()
            if (playbackState == PlaybackState.PLAYING) {
                pause()
            }
        }
        cueMachine.onSeekRequested()
        syncCueState()

        // A completed deck seeks into a stopped state so the next play starts
        // from the requested source position instead of resetting to zero.
        if (playbackState == PlaybackState.COMPLETED) {
            playbackState = PlaybackState.STOPPED
            statusMessage = "Ready to play"
        }

        positionMs = clamped
        isDraggingSlider = false
        val seekWhilePlaying = playbackState == PlaybackState.PLAYING
        positionClock.sync(
            clamped,
            System.nanoTime(),
            effectiveRate,
            playing = seekWhilePlaying
        )

        if (playbackState == PlaybackState.PLAYING ||
            playbackState == PlaybackState.PAUSED
        ) {
            requestSeek(clamped)
        }
        onSyncInvalidated?.invoke()
    }

    fun updateDurationIfUnknown(knownDurationMs: Long) {
        if (durationMs <= 0L && knownDurationMs > 0L) {
            durationMs = knownDurationMs
        }
    }

    fun pollPlaybackState() {
        if (playbackState != PlaybackState.PLAYING) return
        // While a play-start or seek is still being applied by the decoder
        // thread the native engine reports the pre-seek position/completion;
        // skip polling so the UI position never jumps backwards.
        if (isPositionSyncPending()) return

        // Capture the generation observed before reading completion so a
        // delayed poll can never stop a newer playback generation.
        val observedGeneration = streamGeneration

        if (engine.isCompleted()) {
            val stoppedGeneration =
                stopStreamingAndEngineForGeneration(observedGeneration)
            if (stoppedGeneration != null && streamGeneration == stoppedGeneration) {
                cueMachine.cancelPreview()
                syncCueState()
                positionMs = durationMs
                positionClock.sync(durationMs, System.nanoTime(), effectiveRate, false)
                playbackState = PlaybackState.COMPLETED
                statusMessage = "Playback completed"
                onSyncInvalidated?.invoke()
            }
            return
        }

        if (!isDraggingSlider) {
            val current = engine.getPositionMs()
            positionMs = clampToDuration(current)
            positionClock.sync(
                positionMs,
                System.nanoTime(),
                effectiveRate,
                playing = true
            )
        }
    }

    fun play(context: Context) {
        val uri = selectedSong ?: return
        val startPos = if (playbackState == PlaybackState.COMPLETED) 0L else positionMs

        cueMachine.cancelPreview()
        syncCueState()
        stopStreamingAndEngine()
        jogScrubActive = false

        val generation: Long

        controlLock.withLock {
            streamGeneration += 1L
            generation = streamGeneration
            isStreaming = true
            isPaused = false
            pendingSeekMs = null
            positionSyncInFlight = true
        }

        positionMs = startPos
        positionClock.sync(startPos, System.nanoTime(), effectiveRate, playing = true)
        playbackState = PlaybackState.PLAYING
        statusMessage = "Starting..."
        onSyncInvalidated?.invoke()

        val appContext = context.applicationContext

        val thread = Thread {
            val decoder = AudioDecoder()
            try {
                if (!decoder.prepare(appContext, uri)) {
                    postState(generation, PlaybackState.ERROR, "Failed to prepare decoder")
                    return@Thread
                }

                if (!isCurrentGeneration(generation)) {
                    return@Thread
                }

                val dur = decoder.durationMs
                mainHandler.post {
                    if (isCurrentGeneration(generation)) {
                        durationMs = dur
                    }
                }

                engine.setRate(effectiveRate)
                engine.clearBuffer()
                engine.setEndOfStream(false)
                engine.resetPosition()

                if (startPos > 0L) {
                    val actualMs = decoder.seekTo(startPos)
                    engine.setBasePositionMs(actualMs)
                }

                if (!isCurrentGeneration(generation)) {
                    return@Thread
                }

                if (!engine.start()) {
                    postState(generation, PlaybackState.ERROR, "Audio engine failed to start")
                    return@Thread
                }

                controlLock.withLock {
                    if (streamGeneration == generation && pendingSeekMs == null) {
                        positionSyncInFlight = false
                    }
                }

                postState(generation, PlaybackState.PLAYING, "Playing")

                var reachedEof = false

                while (isStreaming && isCurrentGeneration(generation)) {
                    if (handlePendingSeekIfNeeded(decoder)) {
                        reachedEof = false
                        continue
                    }

                    waitWhilePausedOrIdleAfterEof(reachedEof)
                    if (!isStreaming || !isCurrentGeneration(generation)) break

                    if (handlePendingSeekIfNeeded(decoder)) {
                        reachedEof = false
                        continue
                    }

                    if (reachedEof) {
                        continue
                    }

                    val chunk = decoder.decodeNextChunk()
                    if (chunk == null) {
                        engine.setEndOfStream(true)
                        reachedEof = true
                        continue
                    }

                    if (!isStreaming || !isCurrentGeneration(generation)) break

                    var offset = 0
                    while (offset < chunk.size &&
                        isStreaming &&
                        isCurrentGeneration(generation)
                    ) {
                        if (pendingSeekMs != null) break

                        waitWhilePausedOrIdleAfterEof(false)
                        if (!isStreaming ||
                            !isCurrentGeneration(generation) ||
                            pendingSeekMs != null
                        ) {
                            break
                        }

                        val remaining = chunk.size - offset
                        val written = engine.sendAudioData(chunk, offset, remaining)

                        if (written > 0) {
                            offset += written
                        } else {
                            controlLock.withLock {
                                if (isStreaming &&
                                    isCurrentGeneration(generation) &&
                                    !isPaused &&
                                    pendingSeekMs == null
                                ) {
                                    try {
                                        stateCondition.await(5, TimeUnit.MILLISECONDS)
                                    } catch (_: InterruptedException) {
                                        break
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                if (isCurrentGeneration(generation)) {
                    postState(generation, PlaybackState.ERROR, "Error: ${e.message}")
                }
            } finally {
                decoder.release()
                controlLock.withLock {
                    if (streamGeneration == generation) {
                        isStreaming = false
                        isPaused = false
                        pendingSeekMs = null
                        positionSyncInFlight = false
                        stateCondition.signalAll()
                    }
                }
            }
        }

        thread.name = "WaveSync-Decoder-$label"

        var started = false
        controlLock.withLock {
            if (isStreaming && streamGeneration == generation) {
                streamThread = thread
                started = true
                thread.start()
            }
        }

        if (!started) {
            return
        }
    }

    fun pause() {
        val cancelPreview = cueMachine.cancelPreview()
        if (cancelPreview) syncCueState()

        var positionSyncPending = false
        controlLock.withLock {
            if (!isStreaming || isPaused) return
            isPaused = true
            engine.pause()
            positionSyncPending = isPositionSyncPending()
            stateCondition.signalAll()
        }
        // During an in-flight seek the engine still reports the old frame;
        // keep the controller's target position instead of reading it back.
        if (!positionSyncPending) {
            positionMs = clampToDuration(engine.getPositionMs())
        }
        positionClock.sync(positionMs, System.nanoTime(), effectiveRate, playing = false)
        playbackState = PlaybackState.PAUSED
        statusMessage = "Paused"
        onSyncInvalidated?.invoke()
    }

    fun resume() {
        var resumed = false
        controlLock.withLock {
            if (!isStreaming || !isPaused) return
            isPaused = false
            // If a seek/start sync is still pending, the decoder thread
            // resumes the engine after applying the exact source position.
            if (!isPositionSyncPending()) {
                engine.resume()
            }
            stateCondition.signalAll()
            resumed = true
        }
        if (!resumed) return
        positionClock.sync(positionMs, System.nanoTime(), effectiveRate, playing = true)
        playbackState = PlaybackState.PLAYING
        statusMessage = "Playing"
        onSyncInvalidated?.invoke()
    }

    fun stop() {
        cueMachine.onStop()
        syncCueState()
        stopStreamingAndEngine()
        positionMs = 0L
        isDraggingSlider = false
        jogScrubActive = false
        positionClock.sync(0L, System.nanoTime(), effectiveRate, playing = false)
        playbackState = PlaybackState.STOPPED
        statusMessage = "Stopped"
        onSyncInvalidated?.invoke()
    }

    fun release() {
        waveformLoadJob?.cancel()
        waveformLoadJob = null
        bpmAnalysisJob?.cancel()
        bpmAnalysisJob = null
        waveformScope.cancel()
        shutdownCoordinator.runExclusive {
            stopStreamingAndEngineInternal(null)
            engine.release()
        }
    }

    private fun requestSeek(targetMs: Long) {
        controlLock.withLock {
            if (!isStreaming) return
            pendingSeekMs = targetMs
            positionSyncInFlight = true
            stateCondition.signalAll()
        }
    }

    private fun isCurrentGeneration(generation: Long): Boolean {
        return streamGeneration == generation
    }

    private fun handlePendingSeekIfNeeded(decoder: AudioDecoder): Boolean {
        val targetMs: Long

        controlLock.withLock {
            targetMs = pendingSeekMs ?: return false
            pendingSeekMs = null
        }

        engine.pause()
        val actualMs = decoder.seekTo(targetMs)
        engine.clearBuffer()
        engine.setBasePositionMs(actualMs)
        engine.setEndOfStream(false)

        controlLock.withLock {
            val stillPending = pendingSeekMs != null
            if (!stillPending) {
                positionSyncInFlight = false
            }
            // Re-check under the lock so a concurrent pause() always wins
            // over the post-seek resume. If a newer coalesced seek arrived,
            // stay paused until the decoder loop applies that target.
            if (!stillPending && isStreaming && !isPaused) {
                engine.resume()
            }
        }
        return true
    }

    private fun waitWhilePausedOrIdleAfterEof(reachedEof: Boolean) {
        controlLock.withLock {
            while (isStreaming && pendingSeekMs == null && (isPaused || reachedEof)) {
                try {
                    stateCondition.await()
                } catch (_: InterruptedException) {
                    return
                }
            }
        }
    }

    private fun stopStreamingAndEngine(): Long {
        return stopStreamingAndEngineInternal(null) ?: streamGeneration
    }

    private fun stopStreamingAndEngineForGeneration(expectedGeneration: Long): Long? {
        return stopStreamingAndEngineInternal(expectedGeneration)
    }

    private fun stopStreamingAndEngineInternal(expectedGeneration: Long?): Long? {
        return shutdownCoordinator.runSerialized(
            prepare = {
                controlLock.withLock {
                    if (expectedGeneration != null &&
                        streamGeneration != expectedGeneration
                    ) {
                        null
                    } else {
                        isStreaming = false
                        isPaused = false
                        pendingSeekMs = null
                        positionSyncInFlight = false
                        streamGeneration += 1L
                        stateCondition.signalAll()
                        val threadToJoin = streamThread
                        streamThread = null
                        PreparedDeckShutdown(streamGeneration, threadToJoin)
                    }
                }
            },
            stopEngine = { engine.stop() }
        )
    }

    private fun postState(generation: Long, state: PlaybackState, message: String) {
        mainHandler.post {
            if (isCurrentGeneration(generation)) {
                playbackState = state
                statusMessage = message
            }
        }
    }

    private fun getFileName(context: Context, uri: Uri): String {
        var name = "Unknown file"
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) {
                    name = cursor.getString(index)
                }
            }
        }
        return name
    }
}
