package com.wavesync.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wavesync.app.audio.DeckController
import com.wavesync.app.ui.console.DeckEffectsOverlay
import com.wavesync.app.ui.theme.WaveSyncColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Phase 4 EQ/FX panel redesign: tabs, context-aware reset, full labels,
 * 2x2 / pager effects layout, and editable disabled effect controls.
 */
@RunWith(AndroidJUnit4::class)
class Phase4PanelInstrumentedTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun tabsSwitchAndResetIsContextAware() {
        System.loadLibrary("wavesync")
        lateinit var deck: DeckController
        composeRule.runOnUiThread { deck = DeckController("Deck A", 0) }

        composeRule.setContent {
            DeckEffectsOverlay(
                deck = deck,
                accentColor = WaveSyncColors.DeckA,
                isDeckA = true,
                onDismiss = {}
            )
        }

        // EQ tab is active by default; full five-band panel is visible.
        composeRule.onNodeWithContentDescription("Combined five-band EQ frequency response curve")
            .assertExists()
        composeRule.onNodeWithContentDescription("Reset EQ for Deck A").assertExists()
        composeRule.onNodeWithText("Bass Boost").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(6f, 3f, 0f, 0f, 0f), deck.eqGainsDb)

        // Switch to Effects tab (compact root uses the two-page pager).
        composeRule.onNodeWithContentDescription("Show effects tab").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Reset effects for Deck A").assertExists()
        composeRule.onNodeWithText("FILTER").assertExists()
        composeRule.onNodeWithText("ECHO").assertExists()
        composeRule.onNodeWithText("DELAY · FEEDBACK · MIX").assertExists()

        composeRule.onNodeWithContentDescription("Next effects page").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("REVERB").assertExists()
        composeRule.onNodeWithText("FLANGER").assertExists()
        composeRule.onNodeWithText("ROOM · DECAY · MIX").assertExists()
        composeRule.onNodeWithText("RATE · DEPTH · MIX").assertExists()
        composeRule.onNodeWithContentDescription("Previous effects page").performClick()
        composeRule.waitForIdle()

        // Disabled effect controls remain editable.
        assertFalse(deck.echoEnabled)
        val delayBefore = deck.echoDelayMs
        composeRule.onNodeWithContentDescription("Delay").performTouchInput {
            click(Offset(width * 0.8f, height * 0.5f))
        }
        composeRule.waitForIdle()
        assertTrue("Disabled Echo Delay should still be editable", deck.echoDelayMs != delayBefore)

        composeRule.onNodeWithContentDescription("Enable ECHO").performClick()
        composeRule.waitForIdle()
        assertTrue(deck.echoEnabled)
        composeRule.onNodeWithContentDescription("Reset effects for Deck A").performClick()
        composeRule.waitForIdle()
        assertFalse(deck.echoEnabled)

        // EQ state is preserved across tab switches; context reset clears it.
        composeRule.onNodeWithContentDescription("Show eq tab").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(6f, 3f, 0f, 0f, 0f), deck.eqGainsDb)
        composeRule.onNodeWithContentDescription("Reset EQ for Deck A").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(0f, 0f, 0f, 0f, 0f), deck.eqGainsDb)
    }

    @Test
    fun narrowEffectsPanelUsesTwoPagePager() {
        System.loadLibrary("wavesync")
        lateinit var deck: DeckController
        composeRule.runOnUiThread { deck = DeckController("Deck B", 1) }

        composeRule.setContent {
            DeckEffectsOverlay(
                deck = deck,
                accentColor = WaveSyncColors.DeckB,
                isDeckA = false,
                onDismiss = {}
            )
        }

        composeRule.onNodeWithContentDescription("Show effects tab").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("1/2 · FILTER · ECHO").assertExists()
        composeRule.onNodeWithText("DELAY · FEEDBACK · MIX").assertExists()

        composeRule.onNodeWithContentDescription("Next effects page").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("2/2 · REVERB · FLANGER").assertExists()
        composeRule.onNodeWithText("ROOM · DECAY · MIX").assertExists()

        composeRule.onNodeWithContentDescription("Previous effects page").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("1/2 · FILTER · ECHO").assertExists()
    }
}
