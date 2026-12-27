package com.wavesync.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.click
import androidx.compose.ui.test.down
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.moveBy
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.up
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wavesync.app.audio.DeckController
import com.wavesync.app.audio.EqPresets
import com.wavesync.app.audio.EqSettings
import com.wavesync.app.ui.components.Crossfader
import com.wavesync.app.ui.console.DeckCard
import com.wavesync.app.ui.console.DeckEqPanel
import com.wavesync.app.ui.theme.WaveSyncColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for the Phase 3 crossfader UX, five-band EQ panel,
 * custom preset CRUD, and per-deck limiter gain-reduction telemetry badge.
 */
@RunWith(AndroidJUnit4::class)
class Phase3UiInstrumentedTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun crossfaderTouchDoesNotJumpAndDragIsRelative() {
        var value by mutableStateOf(0.5f)
        composeRule.setContent {
            Crossfader(
                value = value,
                onValueChange = { value = it }
            )
        }

        val fader = composeRule.onNodeWithContentDescription("Crossfader")
        fun assertBalance(aPercent: Int, bPercent: Int) {
            fader.assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    "Deck A $aPercent percent, Deck B $bPercent percent"
                )
            )
        }
        assertBalance(50, 50)

        // An incidental tap on the far right must not hard-pan to Deck B.
        fader.performTouchInput {
            click(Offset(width * 0.95f, height * 0.5f))
        }
        composeRule.waitForIdle()
        assertEquals(0.5f, value, 0.0001f)
        assertBalance(50, 50)

        // Dragging right moves relative to the 50% starting position.
        fader.performTouchInput {
            down(center)
            moveBy(Offset(width * 0.2f, 0f))
            up()
        }
        composeRule.waitForIdle()
        assertTrue("Expected relative drag > 0.65, got $value", value > 0.65f)
        assertTrue("Expected relative drag < 0.85, got $value", value < 0.85f)
    }

    @Test
    fun fiveBandEqPanelPresetsStepsDoubleTapAndCustomCrud() {
        System.loadLibrary("wavesync")
        lateinit var deck: DeckController
        composeRule.runOnUiThread {
            deck = DeckController("Deck A", 0)
        }
        composeRule.setContent {
            DeckEqPanel(deck = deck, accentColor = WaveSyncColors.DeckA)
        }

        listOf("LOW EQ", "LOW MID EQ", "MID EQ", "HIGH MID EQ", "HIGH EQ")
            .forEach { composeRule.onNodeWithContentDescription(it).assertExists() }
        composeRule.onNodeWithContentDescription(
            "Combined five-band EQ frequency response curve"
        ).assertExists()

        composeRule.onNodeWithText("Bass Boost").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(6f, 3f, 0f, 0f, 0f), deck.eqGainsDb)
        composeRule.onNodeWithText("+6.0").assertExists()
        composeRule.onNodeWithText("+3.0").assertExists()

        composeRule.onNodeWithContentDescription("Increase MID EQ by 0.1 dB")
            .performClick()
        composeRule.waitForIdle()
        assertEquals(0.1f, deck.eqMidDb, 0.001f)
        assertEquals(EqSettings.CUSTOM_PRESET_ID, deck.eqActivePresetId)

        // Double-tap the MID band to reset only that band to 0 dB.
        composeRule.onNodeWithContentDescription("MID EQ").performTouchInput {
            click(center)
            click(center)
        }
        composeRule.waitForIdle()
        assertEquals(0f, deck.eqMidDb, 0.001f)
        assertEquals(6.0f, deck.eqLowDb, 0.001f)

        // Save a custom preset from the current gains.
        composeRule.onNodeWithText("SAVE").performClick()
        composeRule.waitForIdle()
        composeRule.onNode(hasSetTextAction()).performTextInput("UI Test Preset")
        composeRule.onAllNodesWithText("SAVE")[1].performClick()
        composeRule.waitForIdle()
        val saved = deck.eqCustomPresets.singleOrNull { it.name == "UI Test Preset" }
        assertEquals("UI Test Preset", saved?.name)
        assertEquals(saved?.id, deck.eqActivePresetId)

        // Rename from the Manage dialog.
        composeRule.onNodeWithText("MANAGE").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("RENAME").performClick()
        composeRule.waitForIdle()
        composeRule.onNode(hasSetTextAction()).performTextClearance()
        composeRule.onNode(hasSetTextAction()).performTextInput("Renamed")
        composeRule.onNodeWithText("RENAME").performClick()
        composeRule.waitForIdle()
        assertEquals("Renamed", deck.eqCustomPresets.singleOrNull()?.name)

        // Deleting the selected custom preset returns to Flat.
        composeRule.onNodeWithText("MANAGE").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("DELETE").performClick()
        composeRule.waitForIdle()
        assertTrue(deck.eqCustomPresets.isEmpty())
        assertEquals(EqPresets.FLAT_ID, deck.eqActivePresetId)
        assertEquals(listOf(0f, 0f, 0f, 0f, 0f), deck.eqGainsDb)
    }

    @Test
    fun deckCardDisplaysPerDeckLimiterGainReduction() {
        System.loadLibrary("wavesync")
        lateinit var deck: DeckController
        composeRule.runOnUiThread {
            deck = DeckController("Deck A", 0)
        }
        composeRule.setContent {
            DeckCard(
                deck = deck,
                isDeckA = true,
                accentColor = WaveSyncColors.DeckA,
                onPickTrack = {},
                onPlay = {},
                onPause = {},
                onResume = {},
                onStop = {},
                onOpenEffects = {},
                onTempoChange = {},
                onTempoReset = {},
                onToggleSync = {},
                limiterGainReductionDb = 3.2f
            )
        }

        composeRule.onNodeWithContentDescription(
            "Deck A limiter gain reduction 3.2 decibels"
        ).assertExists()
        composeRule.onNodeWithText("−3.2 dB GR").assertExists()
    }
}
