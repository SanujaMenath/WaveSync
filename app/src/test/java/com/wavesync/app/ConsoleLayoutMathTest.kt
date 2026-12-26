package com.wavesync.app

import com.wavesync.app.ui.console.ConsoleLayoutMath
import com.wavesync.app.ui.theme.WaveSyncDimens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConsoleLayoutMathTest {

    @Test
    fun columnWeightsMatchApproved37_26_37Split() {
        assertEquals(0.37f, ConsoleLayoutMath.DECK_WEIGHT, 0.0001f)
        assertEquals(0.26f, ConsoleLayoutMath.MIXER_WEIGHT, 0.0001f)
        assertEquals(0.37f, ConsoleLayoutMath.DECK_B_WEIGHT, 0.0001f)
        assertEquals(
            1f,
            ConsoleLayoutMath.DECK_WEIGHT +
                ConsoleLayoutMath.MIXER_WEIGHT +
                ConsoleLayoutMath.DECK_B_WEIGHT,
            0.0001f
        )
    }

    @Test
    fun jogUses130NormallyAnd112WhenHeightConstrained() {
        assertEquals(130f, ConsoleLayoutMath.jogDiameterDp(303f), 0.001f)
        assertEquals(130f, ConsoleLayoutMath.jogDiameterDp(298f), 0.001f)
        assertEquals(112f, ConsoleLayoutMath.jogDiameterDp(297.9f), 0.001f)
        assertEquals(112f, ConsoleLayoutMath.jogDiameterDp(279f), 0.001f)
    }

    @Test
    fun viewport800x360WithoutInsetsUsesExpanded130JogAndFits() {
        val cardHeight = ConsoleLayoutMath.cardHeightDp(360f, 0f)
        assertEquals(303f, cardHeight, 0.001f)
        assertFalse(ConsoleLayoutMath.isCompactDeck(cardHeight))
        assertEquals(130f, ConsoleLayoutMath.jogDiameterDp(cardHeight), 0.001f)
        assertEquals(291f, ConsoleLayoutMath.deckContentHeightDp(cardHeight), 0.001f)
        assertEquals(286f, ConsoleLayoutMath.requiredContentHeightDp(cardHeight), 0.001f)
        assertTrue(ConsoleLayoutMath.deckFitsVertically(cardHeight))
    }

    @Test
    fun viewport800x360WithStatusInsetUsesCompact112JogAndFits() {
        for (topInset in listOf(24f, 32f)) {
            val cardHeight = ConsoleLayoutMath.cardHeightDp(360f, topInset)
            assertTrue("inset $topInset", ConsoleLayoutMath.isCompactDeck(cardHeight))
            assertEquals(112f, ConsoleLayoutMath.jogDiameterDp(cardHeight), 0.001f)
            assertEquals(262f, ConsoleLayoutMath.requiredContentHeightDp(cardHeight), 0.001f)
            assertTrue(
                "inset $topInset: content=${ConsoleLayoutMath.deckContentHeightDp(cardHeight)}",
                ConsoleLayoutMath.deckFitsVertically(cardHeight)
            )
        }
    }

    @Test
    fun viewport800x360TransportKeepsFive48dpTargetsWithLandscapeSideInsets() {
        val consoleHeight = ConsoleLayoutMath.consoleHeightDp(360f, 24f)
        val gap = ConsoleLayoutMath.columnGapDp(consoleHeight)
        assertEquals(4f, gap, 0.001f)

        // No side inset, one 48dp navigation side inset, and both sides inset.
        for (safeWidth in listOf(800f, 752f, 704f)) {
            val deckWidth = ConsoleLayoutMath.deckWidthDp(safeWidth, gap)
            val innerWidth = ConsoleLayoutMath.deckInnerWidthDp(deckWidth)
            assertTrue(
                "safeWidth=$safeWidth deck=$deckWidth inner=$innerWidth",
                innerWidth >= 240f
            )
            assertTrue(
                "safeWidth=$safeWidth",
                ConsoleLayoutMath.transportFits(deckWidth)
            )
            assertTrue(
                "safeWidth=$safeWidth gap must stay non-negative",
                ConsoleLayoutMath.transportGapDp(deckWidth) >= 0f
            )
        }
    }

    @Test
    fun viewport800x360WithBothSideInsetsStillFitsVerticalContent() {
        val cardHeight = ConsoleLayoutMath.cardHeightDp(360f, 24f)
        assertTrue(ConsoleLayoutMath.deckFitsVertically(cardHeight))
        val deckWidth = ConsoleLayoutMath.deckWidthDp(704f, 4f)
        assertTrue(deckWidth > 250f)
        assertEquals(2f, ConsoleLayoutMath.deckHorizontalPaddingDp(deckWidth), 0.001f)
    }

    @Test
    fun viewport800x360WithTop32AndDualSideInsetsStillFits() {
        // Worst common landscape cutout/navigation combination: 32dp top
        // inset and 48dp safe insets on both sides.
        val cardHeight = ConsoleLayoutMath.cardHeightDp(360f, 32f)
        assertTrue(ConsoleLayoutMath.isCompactDeck(cardHeight))
        assertEquals(112f, ConsoleLayoutMath.jogDiameterDp(cardHeight), 0.001f)
        assertTrue(
            "content=${ConsoleLayoutMath.deckContentHeightDp(cardHeight)} required=${ConsoleLayoutMath.requiredContentHeightDp(cardHeight)}",
            ConsoleLayoutMath.deckFitsVertically(cardHeight)
        )
        val gap = ConsoleLayoutMath.columnGapDp(ConsoleLayoutMath.consoleHeightDp(360f, 32f))
        val deckWidth = ConsoleLayoutMath.deckWidthDp(704f, gap)
        assertTrue(ConsoleLayoutMath.transportFits(deckWidth))
        val mixerWidth = ConsoleLayoutMath.mixerWidthDp(704f, gap)
        // Mixer inner width after dense 6dp side padding must fit 3 x 48dp
        // recording buttons + knob column + spectrum.
        assertTrue("mixerWidth=$mixerWidth", mixerWidth - 12f >= 144f)
    }

    @Test
    fun tallerLandscapeViewportsKeepExpandedJog() {
        for ((w, h) in listOf(800f to 480f, 1280f to 720f, 960f to 540f)) {
            val consoleHeight = ConsoleLayoutMath.consoleHeightDp(h, 24f)
            val gap = ConsoleLayoutMath.columnGapDp(consoleHeight)
            val cardHeight = ConsoleLayoutMath.cardHeightDp(h, 24f)
            val deckWidth = ConsoleLayoutMath.deckWidthDp(w, gap)
            assertFalse("${w}x$h", ConsoleLayoutMath.isCompactDeck(cardHeight))
            assertEquals(130f, ConsoleLayoutMath.jogDiameterDp(cardHeight), 0.001f)
            assertTrue("${w}x$h", ConsoleLayoutMath.deckFitsVertically(cardHeight))
            assertTrue("${w}x$h", ConsoleLayoutMath.transportFits(deckWidth))
        }
    }

    @Test
    fun tappableDeckBadgeReclaimsOpenFileSpaceInHeader() {
        // 800x360, 32dp top inset and 48dp side insets: smallest supported
        // deck both vertically and horizontally.
        val gap = ConsoleLayoutMath.columnGapDp(ConsoleLayoutMath.consoleHeightDp(360f, 32f))
        val deckWidth = ConsoleLayoutMath.deckWidthDp(704f, gap)
        val innerWidth = ConsoleLayoutMath.deckInnerWidthDp(deckWidth)
        assertEquals(
            WaveSyncDimens.MinTouchTargetDp,
            ConsoleLayoutMath.DECK_HEADER_CONTROL_WIDTH_DP,
            0.001f
        )
        // Only BPM/Sync and FX remain as separate trailing controls; the OPEN
        // button is gone and the A/B badge is overlaid inside the track block.
        assertEquals(2, ConsoleLayoutMath.DECK_HEADER_CONTROL_COUNT)
        assertEquals(
            WaveSyncDimens.MinTouchTargetDp,
            WaveSyncDimens.DeckHeaderHeightDp,
            0.001f
        )
        assertEquals(24f, ConsoleLayoutMath.DECK_HEADER_BADGE_VISUAL_DP, 0.001f)
        assertEquals(4f, ConsoleLayoutMath.DECK_HEADER_BADGE_GAP_DP, 0.001f)
        assertEquals(28f, ConsoleLayoutMath.DECK_HEADER_TRACK_START_INSET_DP, 0.001f)

        val trackWidth = ConsoleLayoutMath.deckHeaderTrackInfoWidthDp(deckWidth)
        assertTrue("trackWidth=$trackWidth", trackWidth >= 120f)
        assertTrue("trackWidth=$trackWidth", ConsoleLayoutMath.deckHeaderFits(deckWidth))
        assertTrue("trackWidth=$trackWidth inner=$innerWidth", trackWidth < innerWidth)
        // Prior three-control header left inner - 3*48 - 3*3 dp for track
        // info; removing OPEN and overlaying the badge frees 23dp more.
        val previousTrackWidth = innerWidth - 3f * 48f - 3f * 3f
        assertEquals(23f, trackWidth - previousTrackWidth, 0.001f)
    }

    @Test
    fun touchTargetAndTypographyTokensMeetApprovedMinimums() {
        assertEquals(48f, WaveSyncDimens.MinTouchTargetDp, 0.001f)
        assertEquals(48f, WaveSyncDimens.TopBarHeightDp, 0.001f)
        assertEquals(48f, WaveSyncDimens.DeckHeaderHeightDp, 0.001f)
        assertEquals(48f, WaveSyncDimens.WaveformHeightDp, 0.001f)
        assertEquals(48f, WaveSyncDimens.TransportHeightDp, 0.001f)
        assertEquals(130f, WaveSyncDimens.JogExpandedDp, 0.001f)
        assertEquals(112f, WaveSyncDimens.JogCompactDp, 0.001f)
    }
}
