package com.wavesync.app

import com.wavesync.app.audio.DeckEffectSettings
import com.wavesync.app.audio.EffectParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Test

class EffectsParamsTest {

    @Test
    fun defaultsMatchNativeDeckEffectsDefaults() {
        val d = EffectParams.defaults()
        assertFalse(d.filterEnabled)
        assertEquals(0, d.filterMode)
        assertEquals(1.0f, d.filterCutoff, 0.0001f)

        assertFalse(d.echoEnabled)
        assertEquals(300f, d.echoDelayMs, 0.0001f)
        assertEquals(0.35f, d.echoFeedback, 0.0001f)
        assertEquals(0.3f, d.echoMix, 0.0001f)

        assertFalse(d.reverbEnabled)
        assertEquals(0.5f, d.reverbRoomSize, 0.0001f)
        assertEquals(0.5f, d.reverbDecay, 0.0001f)
        assertEquals(0.25f, d.reverbMix, 0.0001f)

        assertFalse(d.flangerEnabled)
        assertEquals(0.5f, d.flangerRateHz, 0.0001f)
        assertEquals(0.5f, d.flangerDepth, 0.0001f)
        assertEquals(0.3f, d.flangerMix, 0.0001f)
    }

    @Test
    fun parameterClampsMatchNativeRanges() {
        assertEquals(0, EffectParams.clampFilterMode(-1))
        assertEquals(0, EffectParams.clampFilterMode(0))
        assertEquals(1, EffectParams.clampFilterMode(1))
        assertEquals(0, EffectParams.clampFilterMode(2))

        assertEquals(0f, EffectParams.clampCutoff(-0.5f), 0.0001f)
        assertEquals(1f, EffectParams.clampCutoff(3f), 0.0001f)

        assertEquals(50f, EffectParams.clampEchoDelay(0f), 0.0001f)
        assertEquals(900f, EffectParams.clampEchoDelay(5000f), 0.0001f)
        assertEquals(0f, EffectParams.clampEchoFeedback(-0.2f), 0.0001f)
        assertEquals(0.85f, EffectParams.clampEchoFeedback(2f), 0.0001f)

        assertEquals(0.1f, EffectParams.clampReverbRoom(0f), 0.0001f)
        assertEquals(1f, EffectParams.clampReverbRoom(2f), 0.0001f)
        assertEquals(0f, EffectParams.clampReverbDecay(-1f), 0.0001f)
        assertEquals(0.85f, EffectParams.clampReverbDecay(3f), 0.0001f)

        assertEquals(0.1f, EffectParams.clampFlangerRate(0f), 0.0001f)
        assertEquals(5f, EffectParams.clampFlangerRate(20f), 0.0001f)
        assertEquals(0f, EffectParams.clampFlangerDepth(-1f), 0.0001f)
        assertEquals(1f, EffectParams.clampFlangerDepth(2f), 0.0001f)

        assertEquals(0f, EffectParams.clampMix(-4f), 0.0001f)
        assertEquals(1f, EffectParams.clampMix(4f), 0.0001f)
    }

    @Test
    fun clampsCompleteSettingsSnapshot() {
        val wild = DeckEffectSettings(
            filterMode = 7,
            filterCutoff = 9f,
            echoDelayMs = 10f,
            echoFeedback = 5f,
            echoMix = -1f,
            reverbRoomSize = 0f,
            reverbDecay = 9f,
            reverbMix = 5f,
            flangerRateHz = 99f,
            flangerDepth = -2f,
            flangerMix = 2f
        )
        val clamped = EffectParams.clamp(wild)
        assertEquals(0, clamped.filterMode)
        assertEquals(1f, clamped.filterCutoff, 0.0001f)
        assertEquals(50f, clamped.echoDelayMs, 0.0001f)
        assertEquals(0.85f, clamped.echoFeedback, 0.0001f)
        assertEquals(0f, clamped.echoMix, 0.0001f)
        assertEquals(0.1f, clamped.reverbRoomSize, 0.0001f)
        assertEquals(0.85f, clamped.reverbDecay, 0.0001f)
        assertEquals(1f, clamped.reverbMix, 0.0001f)
        assertEquals(5f, clamped.flangerRateHz, 0.0001f)
        assertEquals(0f, clamped.flangerDepth, 0.0001f)
        assertEquals(1f, clamped.flangerMix, 0.0001f)
    }

    @Test
    fun resetProducesFreshIndependentDefaults() {
        val first = EffectParams.defaults()
        val second = EffectParams.defaults()
        assertNotSame(first, second)
        assertEquals(first, second)

        // Mutating one deck's copied snapshot must not affect another deck or
        // the shared defaults.
        val deckA = first.copy(
            filterEnabled = true,
            filterCutoff = 0.25f,
            echoEnabled = true,
            echoDelayMs = 500f,
            reverbEnabled = true,
            flangerEnabled = true
        )
        val deckB = second

        assertEquals(true, deckA.filterEnabled)
        assertEquals(0.25f, deckA.filterCutoff, 0.0001f)
        assertEquals(false, deckB.filterEnabled)
        assertEquals(1.0f, deckB.filterCutoff, 0.0001f)
        assertEquals(300f, deckB.echoDelayMs, 0.0001f)
        assertEquals(false, deckB.reverbEnabled)
        assertEquals(false, deckB.flangerEnabled)
    }
}
