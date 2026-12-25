package com.wavesync.app.audio

/**
 * Immutable snapshot of one deck's real-time effect parameters. Used as the
 * single source of truth for defaults and range validation shared between the
 * UI controller and unit tests.
 */
data class DeckEffectSettings(
    val filterEnabled: Boolean = false,
    val filterMode: Int = 0,
    val filterCutoff: Float = 1.0f,
    val echoEnabled: Boolean = false,
    val echoDelayMs: Float = 300f,
    val echoFeedback: Float = 0.35f,
    val echoMix: Float = 0.3f,
    val reverbEnabled: Boolean = false,
    val reverbRoomSize: Float = 0.5f,
    val reverbDecay: Float = 0.5f,
    val reverbMix: Float = 0.25f,
    val flangerEnabled: Boolean = false,
    val flangerRateHz: Float = 0.5f,
    val flangerDepth: Float = 0.5f,
    val flangerMix: Float = 0.3f
)

/**
 * Pure parameter ranges/clamping for the per-deck effects. Mirrors the clamps
 * enforced by the native DeckEffects class and NativeAudioEngine wrapper.
 */
object EffectParams {
    const val MIN_FILTER_CUTOFF = 0f
    const val MAX_FILTER_CUTOFF = 1f

    const val MIN_ECHO_DELAY_MS = 50f
    const val MAX_ECHO_DELAY_MS = 900f
    const val MIN_ECHO_FEEDBACK = 0f
    const val MAX_ECHO_FEEDBACK = 0.85f

    const val MIN_REVERB_ROOM = 0.1f
    const val MAX_REVERB_ROOM = 1f
    const val MIN_REVERB_DECAY = 0f
    const val MAX_REVERB_DECAY = 0.85f

    const val MIN_FLANGER_RATE_HZ = 0.1f
    const val MAX_FLANGER_RATE_HZ = 5f
    const val MIN_FLANGER_DEPTH = 0f
    const val MAX_FLANGER_DEPTH = 1f

    const val MIN_MIX = 0f
    const val MAX_MIX = 1f

    fun defaults(): DeckEffectSettings = DeckEffectSettings()

    fun clampFilterMode(mode: Int): Int = if (mode == 1) 1 else 0

    fun clampCutoff(value: Float): Float =
        value.coerceIn(MIN_FILTER_CUTOFF, MAX_FILTER_CUTOFF)

    fun clampEchoDelay(value: Float): Float =
        value.coerceIn(MIN_ECHO_DELAY_MS, MAX_ECHO_DELAY_MS)

    fun clampEchoFeedback(value: Float): Float =
        value.coerceIn(MIN_ECHO_FEEDBACK, MAX_ECHO_FEEDBACK)

    fun clampReverbRoom(value: Float): Float =
        value.coerceIn(MIN_REVERB_ROOM, MAX_REVERB_ROOM)

    fun clampReverbDecay(value: Float): Float =
        value.coerceIn(MIN_REVERB_DECAY, MAX_REVERB_DECAY)

    fun clampFlangerRate(value: Float): Float =
        value.coerceIn(MIN_FLANGER_RATE_HZ, MAX_FLANGER_RATE_HZ)

    fun clampFlangerDepth(value: Float): Float =
        value.coerceIn(MIN_FLANGER_DEPTH, MAX_FLANGER_DEPTH)

    fun clampMix(value: Float): Float =
        value.coerceIn(MIN_MIX, MAX_MIX)

    fun clamp(settings: DeckEffectSettings): DeckEffectSettings = settings.copy(
        filterMode = clampFilterMode(settings.filterMode),
        filterCutoff = clampCutoff(settings.filterCutoff),
        echoDelayMs = clampEchoDelay(settings.echoDelayMs),
        echoFeedback = clampEchoFeedback(settings.echoFeedback),
        echoMix = clampMix(settings.echoMix),
        reverbRoomSize = clampReverbRoom(settings.reverbRoomSize),
        reverbDecay = clampReverbDecay(settings.reverbDecay),
        reverbMix = clampMix(settings.reverbMix),
        flangerRateHz = clampFlangerRate(settings.flangerRateHz),
        flangerDepth = clampFlangerDepth(settings.flangerDepth),
        flangerMix = clampMix(settings.flangerMix)
    )
}
