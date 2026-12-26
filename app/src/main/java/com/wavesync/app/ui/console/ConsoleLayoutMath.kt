package com.wavesync.app.ui.console

import com.wavesync.app.ui.theme.WaveSyncDimens
import kotlin.math.min

/**
 * Pure layout decisions for the landscape console so the 800x360 dp
 * responsive thresholds can be unit-tested without an Android runtime.
 * All values are dp measured as Floats.
 */
object ConsoleLayoutMath {
    const val DECK_WEIGHT = 0.37f
    const val MIXER_WEIGHT = 0.26f
    const val DECK_B_WEIGHT = 0.37f

    const val OUTER_PADDING_DP = 4f
    const val TOP_BAR_DIVIDER_DP = 1f
    const val EXPANDED_COLUMN_GAP_DP = 6f
    const val COMPACT_COLUMN_GAP_DP = 4f
    const val EXPANDED_COLUMN_GAP_HEIGHT_THRESHOLD_DP = 300f

    const val EXPANDED_DECK_V_PADDING_DP = 6f
    const val COMPACT_DECK_V_PADDING_DP = 4f
    const val EXPANDED_CONTENT_GAP_DP = 4f
    const val COMPACT_CONTENT_GAP_DP = 2f

    const val COMPACT_CARD_HEIGHT_THRESHOLD_DP = 298f
    const val TRANSPORT_BUTTON_COUNT = 5
    const val MAX_TRANSPORT_GAP_DP = 8f

    const val DECK_HEADER_GAP_DP = 3f
    const val DECK_HEADER_CONTROL_WIDTH_DP = 48f
    const val DECK_HEADER_CONTROL_COUNT = 2 // BPM/Sync, FX
    const val DECK_HEADER_BADGE_VISUAL_DP = 24f
    const val DECK_HEADER_BADGE_GAP_DP = 4f
    const val DECK_HEADER_TRACK_START_INSET_DP =
        DECK_HEADER_BADGE_VISUAL_DP + DECK_HEADER_BADGE_GAP_DP
    const val DECK_HEADER_MIN_TRACK_WIDTH_DP = 118f

    private const val CONTENT_ROW_COUNT = 4 // header, waveform, control band, transport

    /**
     * Card height in the console: viewport minus safe top inset, top bar and
     * divider, then minus the console's outer vertical padding.
     */
    fun cardHeightDp(viewportHeightDp: Float, topInsetDp: Float): Float {
        val consoleHeight = viewportHeightDp - topInsetDp -
            (WaveSyncDimens.TopBarHeightDp + TOP_BAR_DIVIDER_DP)
        return consoleHeight - OUTER_PADDING_DP * 2f
    }

    fun consoleHeightDp(viewportHeightDp: Float, topInsetDp: Float): Float =
        viewportHeightDp - topInsetDp - (WaveSyncDimens.TopBarHeightDp + TOP_BAR_DIVIDER_DP)

    fun columnGapDp(consoleHeightDp: Float): Float =
        if (consoleHeightDp < EXPANDED_COLUMN_GAP_HEIGHT_THRESHOLD_DP) {
            COMPACT_COLUMN_GAP_DP
        } else {
            EXPANDED_COLUMN_GAP_DP
        }

    fun rowContentWidthDp(safeWidthDp: Float, columnGapDp: Float): Float =
        (safeWidthDp - OUTER_PADDING_DP * 2f - columnGapDp * 2f).coerceAtLeast(0f)

    fun deckWidthDp(safeWidthDp: Float, columnGapDp: Float): Float =
        rowContentWidthDp(safeWidthDp, columnGapDp) * DECK_WEIGHT

    fun mixerWidthDp(safeWidthDp: Float, columnGapDp: Float): Float =
        rowContentWidthDp(safeWidthDp, columnGapDp) * MIXER_WEIGHT

    fun isCompactDeck(cardHeightDp: Float): Boolean =
        cardHeightDp < COMPACT_CARD_HEIGHT_THRESHOLD_DP

    fun jogDiameterDp(cardHeightDp: Float): Float =
        if (isCompactDeck(cardHeightDp)) {
            WaveSyncDimens.JogCompactDp
        } else {
            WaveSyncDimens.JogExpandedDp
        }

    fun deckVerticalPaddingDp(cardHeightDp: Float): Float =
        if (isCompactDeck(cardHeightDp)) {
            COMPACT_DECK_V_PADDING_DP
        } else {
            EXPANDED_DECK_V_PADDING_DP
        }

    fun contentGapDp(cardHeightDp: Float): Float =
        if (isCompactDeck(cardHeightDp)) {
            COMPACT_CONTENT_GAP_DP
        } else {
            EXPANDED_CONTENT_GAP_DP
        }

    fun deckContentHeightDp(cardHeightDp: Float): Float =
        cardHeightDp - deckVerticalPaddingDp(cardHeightDp) * 2f

    fun requiredContentHeightDp(cardHeightDp: Float): Float {
        val jog = jogDiameterDp(cardHeightDp)
        val fixedRows = WaveSyncDimens.DeckHeaderHeightDp +
            WaveSyncDimens.WaveformHeightDp +
            jog +
            WaveSyncDimens.TransportHeightDp
        return fixedRows + contentGapDp(cardHeightDp) * (CONTENT_ROW_COUNT - 1)
    }

    fun deckFitsVertically(cardHeightDp: Float): Boolean =
        deckContentHeightDp(cardHeightDp) + 0.001f >= requiredContentHeightDp(cardHeightDp)

    fun deckHorizontalPaddingDp(cardWidthDp: Float): Float = when {
        cardWidthDp >= 280f -> 8f
        cardWidthDp >= 262f -> 5f
        else -> 2f
    }

    fun deckInnerWidthDp(cardWidthDp: Float): Float =
        (cardWidthDp - deckHorizontalPaddingDp(cardWidthDp) * 2f).coerceAtLeast(0f)

    fun transportFits(
        cardWidthDp: Float,
        buttonDp: Float = WaveSyncDimens.MinTouchTargetDp,
        count: Int = TRANSPORT_BUTTON_COUNT
    ): Boolean = deckInnerWidthDp(cardWidthDp) + 0.001f >= buttonDp * count

    fun transportGapDp(
        cardWidthDp: Float,
        buttonDp: Float = WaveSyncDimens.MinTouchTargetDp,
        count: Int = TRANSPORT_BUTTON_COUNT
    ): Float {
        if (count <= 1) return 0f
        val remaining = deckInnerWidthDp(cardWidthDp) - buttonDp * count
        if (remaining <= 0f) return 0f
        return min(remaining / (count - 1), MAX_TRANSPORT_GAP_DP)
    }

    /**
     * Width available to the track title/status/time block after the two
     * 48dp trailing header controls (BPM/Sync, FX) and their gaps. The A/B
     * badge now lives inside this block as an overlaid 48dp touch target, so
     * only its compact visual width plus gap is reserved.
     */
    fun deckHeaderTrackInfoWidthDp(cardWidthDp: Float): Float =
        (deckInnerWidthDp(cardWidthDp) -
            DECK_HEADER_CONTROL_WIDTH_DP * DECK_HEADER_CONTROL_COUNT -
            DECK_HEADER_GAP_DP * DECK_HEADER_CONTROL_COUNT -
            DECK_HEADER_TRACK_START_INSET_DP).coerceAtLeast(0f)

    fun deckHeaderFits(cardWidthDp: Float): Boolean =
        deckHeaderTrackInfoWidthDp(cardWidthDp) + 0.001f >= DECK_HEADER_MIN_TRACK_WIDTH_DP
}
