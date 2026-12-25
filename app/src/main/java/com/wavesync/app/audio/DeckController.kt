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
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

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

    @Volatile
    private var streamGeneration: Long = 0L

    private var streamThread: Thread? = null

    private val waveformScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var waveformLoadJob: Job? = null
    private var waveformTrackKey: String? = null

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

    var eqLowDb by mutableFloatStateOf(0.0f)
        private set

    var eqMidDb by mutableFloatStateOf(0.0f)
        private set

    var eqHighDb by mutableFloatStateOf(0.0f)
        private set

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

    fun updateEq(lowDb: Float = eqLowDb, midDb: Float = eqMidDb, highDb: Float = eqHighDb) {
        eqLowDb = lowDb.coerceIn(-12f, 12f)
        eqMidDb = midDb.coerceIn(-12f, 12f)
        eqHighDb = highDb.coerceIn(-12f, 12f)
        engine.setEq(eqLowDb, eqMidDb, eqHighDb)
    }

    fun resetEq() {
        updateEq(0f, 0f, 0f)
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
        playbackState = PlaybackState.STOPPED
        statusMessage = "Ready to play"

        // Cancel any waveform generation for the previous track so stale
        // results can never be applied to the newly selected track.
        waveformLoadJob?.cancel()
        waveformLoadJob = null
        waveformTrackKey = null
        waveformData = null
        isWaveformLoading = false
        waveformSelectionVersion += 1L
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

        positionMs = clamped
        isDraggingSlider = false

        if (playbackState == PlaybackState.PLAYING ||
            playbackState == PlaybackState.PAUSED
        ) {
            requestSeek(clamped)
        }
    }

    fun updateDurationIfUnknown(knownDurationMs: Long) {
        if (durationMs <= 0L && knownDurationMs > 0L) {
            durationMs = knownDurationMs
        }
    }

    fun pollPlaybackState() {
        if (playbackState != PlaybackState.PLAYING) return

        // Capture the generation observed before reading completion so a
        // delayed poll can never stop a newer playback generation.
        val observedGeneration = streamGeneration

        if (engine.isCompleted()) {
            val stoppedGeneration =
                stopStreamingAndEngineForGeneration(observedGeneration)
            if (stoppedGeneration != null && streamGeneration == stoppedGeneration) {
                positionMs = durationMs
                playbackState = PlaybackState.COMPLETED
                statusMessage = "Playback completed"
            }
            return
        }

        if (!isDraggingSlider) {
            val current = engine.getPositionMs()
            positionMs = if (durationMs > 0L) {
                current.coerceIn(0L, durationMs)
            } else {
                current.coerceAtLeast(0L)
            }
        }
    }

    fun play(context: Context) {
        val uri = selectedSong ?: return
        val startPos = if (playbackState == PlaybackState.COMPLETED) 0L else positionMs

        stopStreamingAndEngine()

        val generation: Long

        controlLock.withLock {
            streamGeneration += 1L
            generation = streamGeneration
            isStreaming = true
            isPaused = false
            pendingSeekMs = null
        }

        playbackState = PlaybackState.PLAYING
        statusMessage = "Starting..."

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
        controlLock.withLock {
            if (!isStreaming || isPaused) return
            isPaused = true
            engine.pause()
            stateCondition.signalAll()
        }
        playbackState = PlaybackState.PAUSED
        statusMessage = "Paused"
    }

    fun resume() {
        controlLock.withLock {
            if (!isStreaming || !isPaused) return
            isPaused = false
            engine.resume()
            stateCondition.signalAll()
        }
        playbackState = PlaybackState.PLAYING
        statusMessage = "Playing"
    }

    fun stop() {
        stopStreamingAndEngine()
        positionMs = 0L
        isDraggingSlider = false
        playbackState = PlaybackState.STOPPED
        statusMessage = "Stopped"
    }

    fun release() {
        waveformLoadJob?.cancel()
        waveformLoadJob = null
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
            stateCondition.signalAll()
        }
    }

    private fun isCurrentGeneration(generation: Long): Boolean {
        return streamGeneration == generation
    }

    private fun handlePendingSeekIfNeeded(decoder: AudioDecoder): Boolean {
        val targetMs: Long
        val shouldResume: Boolean

        controlLock.withLock {
            targetMs = pendingSeekMs ?: return false
            shouldResume = !isPaused
            pendingSeekMs = null
        }

        engine.pause()
        val actualMs = decoder.seekTo(targetMs)
        engine.clearBuffer()
        engine.setBasePositionMs(actualMs)
        engine.setEndOfStream(false)

        if (shouldResume && isStreaming) {
            engine.resume()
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
