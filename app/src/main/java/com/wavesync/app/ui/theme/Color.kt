package com.wavesync.app.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Centralized WaveSync DJ-console palette. All UI colors must come from here
 * (or from the derived MaterialTheme color scheme in Theme.kt).
 *
 * Token rules:
 *  - Cyan (#22D3EE) and orange (#FB923C) are the WaveSync brand/deck identity
 *    colors (wordmark, Deck A/B accents and deck-specific controls).
 *  - The spectrum uses its own frequency gradient: cyan lows, blue-to-magenta
 *    mids, neon red highs.
 *  - Recording red is reserved for recording state and recording controls.
 */
object WaveSyncColors {
    // Approved design tokens.
    val Background = Color(0xFF0D0E12)
    val Panel = Color(0xFF161920)
    val Border = Color(0xFF2A2F3A)
    val PrimaryText = Color(0xFFF4F5F7)
    val MutedText = Color(0xFF6B7280)

    val DeckA = Color(0xFF22D3EE)
    val DeckB = Color(0xFFFB923C)
    val Recording = Color(0xFFF43F5E)

    // Brand tokens used by the top-left WaveSync wordmark.
    val BrandPrimary = DeckA
    val BrandAccent = DeckB

    val SafeLevel = Color(0xFF34D399)
    val WarmLevel = Color(0xFFFACC15)
    val ClipLevel = Color(0xFFEF4444)
    // Descriptive aliases for signal-level components.
    val SignalSafe = SafeLevel
    val SignalWarm = WarmLevel
    val SignalClip = ClipLevel

    // Derived neutral tokens kept for component readability. These are not
    // deck-identity or signal-level colors.
    val Surface = Panel
    val Elevated = Color(0xFF1C212B)
    val Scrim = Color(0xB3000000)

    val TextPrimary = PrimaryText
    val TextSecondary = MutedText
    val Record = Recording

    val WaveformUnplayed = MutedText.copy(alpha = 0.55f)
    val Disabled = MutedText.copy(alpha = 0.45f)
    val MeterTrack = Border.copy(alpha = 0.7f)

    // Frequency-based output spectrum gradient:
    // cyan lows -> electric blue -> magenta mids -> neon red highs.
    val SpectrumLow = Color(0xFF22D3EE)
    val SpectrumMidBlue = Color(0xFF3B82F6)
    val SpectrumMidMagenta = Color(0xFFE040FB)
    val SpectrumHigh = Color(0xFFFF1744)
    val SpectrumGrid = Border.copy(alpha = 0.5f)

    /**
     * Maps a normalized frequency position (0 = low/bass, 1 = high/treble)
     * onto the spectrum gradient. Peak indicators use the same mapping.
     */
    fun spectrumColorFor(fraction: Float): Color {
        val t = fraction.coerceIn(0f, 1f)
        return when {
            t <= 0.32f -> blend(SpectrumLow, SpectrumMidBlue, t / 0.32f)
            t <= 0.68f -> blend(
                SpectrumMidBlue,
                SpectrumMidMagenta,
                (t - 0.32f) / 0.36f
            )
            else -> blend(
                SpectrumMidMagenta,
                SpectrumHigh,
                (t - 0.68f) / 0.32f
            )
        }
    }

    private fun blend(a: Color, b: Color, t: Float): Color = Color(
        red = a.red * (1f - t) + b.red * t,
        green = a.green * (1f - t) + b.green * t,
        blue = a.blue * (1f - t) + b.blue * t,
        alpha = a.alpha * (1f - t) + b.alpha * t
    )
}
