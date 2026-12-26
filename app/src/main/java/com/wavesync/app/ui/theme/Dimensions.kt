package com.wavesync.app.ui.theme

import androidx.compose.ui.unit.dp

/**
 * Named layout constants shared by Compose UI and pure JVM layout math.
 * Keeping raw dp values alongside Dp values lets unit tests verify the
 * 800x360 dp responsive decisions without an Android runtime.
 */
object WaveSyncDimens {
    const val MinTouchTargetDp = 48f
    const val TopBarHeightDp = 48f
    const val DeckHeaderHeightDp = 48f
    const val WaveformHeightDp = 48f
    const val TransportHeightDp = 48f

    const val JogExpandedDp = 130f
    const val JogCompactDp = 112f

    val MinTouchTarget = MinTouchTargetDp.dp
    val TopBarHeight = TopBarHeightDp.dp
    val DeckHeaderHeight = DeckHeaderHeightDp.dp
    val WaveformHeight = WaveformHeightDp.dp
    val TransportHeight = TransportHeightDp.dp

    val JogExpanded = JogExpandedDp.dp
    val JogCompact = JogCompactDp.dp
}
