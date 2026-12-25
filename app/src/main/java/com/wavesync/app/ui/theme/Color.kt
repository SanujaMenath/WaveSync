package com.wavesync.app.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Centralized WaveSync DJ-console palette. All UI colors must come from here
 * (or from the derived MaterialTheme color scheme in Theme.kt).
 */
object WaveSyncColors {
    val Background = Color(0xFF0B0D10)
    val Surface = Color(0xFF14181F)
    val Elevated = Color(0xFF1E242E)
    val Border = Color(0xFF2A313D)

    val DeckA = Color(0xFF22D3EE)
    val DeckB = Color(0xFFFB923C)
    val Record = Color(0xFFF43F5E)

    val TextPrimary = Color(0xFFF3F4F6)
    val TextSecondary = Color(0xFF6B7280)

    // Derived tokens (kept here so no color literals leak into UI).
    val Scrim = Color(0xB3000000)
    val WaveformUnplayed = TextSecondary.copy(alpha = 0.55f)
    val Disabled = TextSecondary.copy(alpha = 0.4f)
    val MeterTrack = Border.copy(alpha = 0.7f)

    // Output spectrum colors derive strictly from the WaveSync palette:
    // cyan bass, lighter blue-cyan mids, warm orange accents on hot bars/peaks.
    val SpectrumBass = DeckA
    val SpectrumMid = blend(DeckA, TextPrimary, 0.28f)
    val SpectrumWarm = DeckB
    val SpectrumPeak = TextPrimary.copy(alpha = 0.72f)
    val SpectrumGrid = Border.copy(alpha = 0.5f)

    private fun blend(a: Color, b: Color, t: Float): Color = Color(
        red = a.red * (1f - t) + b.red * t,
        green = a.green * (1f - t) + b.green * t,
        blue = a.blue * (1f - t) + b.blue * t,
        alpha = a.alpha * (1f - t) + b.alpha * t
    )
}
