package com.wavesync.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

/**
 * Neutral Material scheme. Deck accents are passed explicitly at deck
 * boundaries so cyan/orange can never leak into non-deck Material controls.
 */
private val WaveSyncColorScheme = darkColorScheme(
    primary = WaveSyncColors.PrimaryText,
    onPrimary = WaveSyncColors.Background,
    primaryContainer = WaveSyncColors.Elevated,
    onPrimaryContainer = WaveSyncColors.PrimaryText,
    secondary = WaveSyncColors.PrimaryText,
    onSecondary = WaveSyncColors.Background,
    secondaryContainer = WaveSyncColors.Elevated,
    onSecondaryContainer = WaveSyncColors.PrimaryText,
    tertiary = WaveSyncColors.PrimaryText,
    onTertiary = WaveSyncColors.Background,
    background = WaveSyncColors.Background,
    onBackground = WaveSyncColors.PrimaryText,
    surface = WaveSyncColors.Panel,
    onSurface = WaveSyncColors.PrimaryText,
    surfaceVariant = WaveSyncColors.Elevated,
    onSurfaceVariant = WaveSyncColors.MutedText,
    surfaceContainer = WaveSyncColors.Panel,
    surfaceContainerHigh = WaveSyncColors.Elevated,
    outline = WaveSyncColors.Border,
    outlineVariant = WaveSyncColors.Border,
    error = WaveSyncColors.Recording,
    onError = WaveSyncColors.PrimaryText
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
