package com.wavesync.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val WaveSyncColorScheme = darkColorScheme(
    primary = WaveSyncColors.DeckA,
    onPrimary = WaveSyncColors.Background,
    primaryContainer = WaveSyncColors.Elevated,
    onPrimaryContainer = WaveSyncColors.DeckA,
    secondary = WaveSyncColors.DeckB,
    onSecondary = WaveSyncColors.Background,
    secondaryContainer = WaveSyncColors.Elevated,
    onSecondaryContainer = WaveSyncColors.DeckB,
    tertiary = WaveSyncColors.DeckB,
    onTertiary = WaveSyncColors.Background,
    background = WaveSyncColors.Background,
    onBackground = WaveSyncColors.TextPrimary,
    surface = WaveSyncColors.Surface,
    onSurface = WaveSyncColors.TextPrimary,
    surfaceVariant = WaveSyncColors.Elevated,
    onSurfaceVariant = WaveSyncColors.TextSecondary,
    surfaceContainer = WaveSyncColors.Surface,
    surfaceContainerHigh = WaveSyncColors.Elevated,
    outline = WaveSyncColors.Border,
    outlineVariant = WaveSyncColors.Border,
    error = WaveSyncColors.Record,
    onError = WaveSyncColors.TextPrimary
)

/**
 * WaveSync always uses its fixed dark, professional console palette. Dynamic
 * Material You colors are intentionally disabled so Deck A/B accents and
 * contrast remain consistent across devices.
 */
@Composable
fun WaveSyncTheme(
    darkTheme: Boolean = true,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = WaveSyncColorScheme,
        typography = WaveSyncTypography,
        content = content
    )
}
