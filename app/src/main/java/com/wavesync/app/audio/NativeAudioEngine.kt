package com.wavesync.app.audio

/**
 * Safe JNI wrapper for an independent native DeckAudioEngine handle.
 * Guards against use-after-free and double destruction.
 */
class NativeAudioEngine(deckIndex: Int) {

    @Volatile
    private var handle: Long = createDeckEngine(deckIndex)

    private external fun createDeckEngine(deckIndex: Int): Long
    private external fun destroyDeckEngine(handle: Long)
    private external fun startDeck(handle: Long): Boolean
    private external fun pauseDeck(handle: Long)
    private external fun resumeDeck(handle: Long)
    private external fun stopDeck(handle: Long)
    private external fun isDeckPlaying(handle: Long): Boolean
    private external fun isDeckPaused(handle: Long): Boolean
    private external fun setDeckVolume(handle: Long, volume: Float)
    private external fun setDeckRate(handle: Long, rate: Float)
    private external fun getDeckRate(handle: Long): Float
    private external fun setDeckEq(
        handle: Long,
        lowDb: Float,
        lowMidDb: Float,
        midDb: Float,
        highMidDb: Float,
        highDb: Float
    )
    private external fun sendDeckAudioData(handle: Long, samples: FloatArray, offset: Int, length: Int): Int
    private external fun clearDeckBuffer(handle: Long)
    private external fun setDeckEndOfStream(handle: Long, eos: Boolean)
    private external fun isDeckCompleted(handle: Long): Boolean
    private external fun getDeckPositionMs(handle: Long): Long
    private external fun setDeckBasePositionMs(handle: Long, positionMs: Long)
    private external fun resetDeckPosition(handle: Long)
    private external fun consumeDeckLimiterReductionDb(handle: Long): Float

    // Shared mixer/master controls
    external fun setCrossfader(position: Float)
    external fun setMasterVolume(volume: Float)
    external fun getMasterPeakLevel(): Float
    external fun isMasterLimiterActive(): Boolean
    external fun recoverMixerStream(): Boolean

    // Final post-limiter stereo mix tap for the output spectrum analyzer.
    external fun readMasterSpectrumSamples(dest: FloatArray, maxSamples: Int): Int

    // Per-deck real-time DJ effects
    private external fun setDeckFilter(handle: Long, enabled: Boolean, mode: Int, cutoffNorm: Float)
    private external fun setDeckEcho(handle: Long, enabled: Boolean, delayMs: Float, feedback: Float, mix: Float)
    private external fun setDeckReverb(handle: Long, enabled: Boolean, roomSize: Float, decay: Float, mix: Float)
    private external fun setDeckFlanger(handle: Long, enabled: Boolean, rateHz: Float, depth: Float, mix: Float)
    private external fun resetDeckEffects(handle: Long)

    // Master mix recording capture
    external fun setRecordingCaptureEnabled(enabled: Boolean)
    external fun clearRecordingBuffer()
    external fun readRecordedSamples(dest: FloatArray, maxSamples: Int): Int
    external fun getDroppedRecordedFrames(): Long

    fun start(): Boolean {
        val h = handle
        return if (h != 0L) startDeck(h) else false
    }

    fun pause() {
        val h = handle
        if (h != 0L) pauseDeck(h)
    }

    fun resume() {
        val h = handle
        if (h != 0L) resumeDeck(h)
    }

    fun stop() {
        val h = handle
        if (h != 0L) stopDeck(h)
    }

    fun isPlaying(): Boolean {
        val h = handle
        return h != 0L && isDeckPlaying(h)
    }

    fun isPaused(): Boolean {
        val h = handle
        return h != 0L && isDeckPaused(h)
    }

    fun setVolume(volume: Float) {
        val h = handle
        if (h != 0L) setDeckVolume(h, volume.coerceIn(0f, 1f))
    }

    fun setRate(rate: Float) {
        val h = handle
        if (h != 0L) {
            val safe = if (rate.isFinite()) {
                rate.coerceIn(TempoMath.MIN_RATE, TempoMath.MAX_RATE)
            } else {
                1.0f
            }
            setDeckRate(h, safe)
        }
    }

    fun getRate(): Float {
        val h = handle
        return if (h != 0L) getDeckRate(h).coerceIn(TempoMath.MIN_RATE, TempoMath.MAX_RATE) else 1.0f
    }

    fun setEq(
        lowDb: Float,
        lowMidDb: Float,
        midDb: Float,
        highMidDb: Float,
        highDb: Float
    ) {
        val h = handle
        if (h != 0L) {
            setDeckEq(
                h,
                sanitizeEqGain(lowDb),
                sanitizeEqGain(lowMidDb),
                sanitizeEqGain(midDb),
                sanitizeEqGain(highMidDb),
                sanitizeEqGain(highDb)
            )
        }
    }

    private fun sanitizeEqGain(gainDb: Float): Float =
        if (gainDb.isFinite()) gainDb.coerceIn(-12f, 12f) else 0f

    fun sendAudioData(samples: FloatArray, offset: Int, length: Int): Int {
        val h = handle
        return if (h != 0L) sendDeckAudioData(h, samples, offset, length) else 0
    }

    fun clearBuffer() {
        val h = handle
        if (h != 0L) clearDeckBuffer(h)
    }

    fun setEndOfStream(eos: Boolean) {
        val h = handle
        if (h != 0L) setDeckEndOfStream(h, eos)
    }

    fun isCompleted(): Boolean {
        val h = handle
        return h != 0L && isDeckCompleted(h)
    }

    fun getPositionMs(): Long {
        val h = handle
        return if (h != 0L) getDeckPositionMs(h) else 0L
    }

    fun setBasePositionMs(positionMs: Long) {
        val h = handle
        if (h != 0L) setDeckBasePositionMs(h, positionMs)
    }

    fun resetPosition() {
        val h = handle
        if (h != 0L) resetDeckPosition(h)
    }

    /** Consumes the maximum per-deck safety limiter gain reduction in dB. */
    fun consumeDeckLimiterReductionDb(): Float {
        val h = handle
        return if (h != 0L) consumeDeckLimiterReductionDb(h).coerceAtLeast(0f) else 0f
    }

    fun setFilter(enabled: Boolean, mode: Int, cutoffNorm: Float) {
        val h = handle
        if (h != 0L) setDeckFilter(h, enabled, mode, cutoffNorm.coerceIn(0f, 1f))
    }

    fun setEcho(enabled: Boolean, delayMs: Float, feedback: Float, mix: Float) {
        val h = handle
        if (h != 0L) {
            setDeckEcho(
                h,
                enabled,
                delayMs.coerceIn(50f, 900f),
                feedback.coerceIn(0f, 0.85f),
                mix.coerceIn(0f, 1f)
            )
        }
    }

    fun setReverb(enabled: Boolean, roomSize: Float, decay: Float, mix: Float) {
        val h = handle
        if (h != 0L) {
            setDeckReverb(
                h,
                enabled,
                roomSize.coerceIn(0.1f, 1f),
                decay.coerceIn(0f, 0.85f),
                mix.coerceIn(0f, 1f)
            )
        }
    }

    fun setFlanger(enabled: Boolean, rateHz: Float, depth: Float, mix: Float) {
        val h = handle
        if (h != 0L) {
            setDeckFlanger(
                h,
                enabled,
                rateHz.coerceIn(0.1f, 5f),
                depth.coerceIn(0f, 1f),
                mix.coerceIn(0f, 1f)
            )
        }
    }

    fun resetEffects() {
        val h = handle
        if (h != 0L) resetDeckEffects(h)
    }

    fun release() {
        val h = handle
        if (h != 0L) {
            handle = 0L
            destroyDeckEngine(h)
        }
    }
}
