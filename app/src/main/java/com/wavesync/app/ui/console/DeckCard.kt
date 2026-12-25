package com.wavesync.app.ui.console

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wavesync.app.audio.DeckController
import com.wavesync.app.audio.PlaybackState
import com.wavesync.app.audio.WaveformView
import com.wavesync.app.ui.components.ConsoleIconButton
import com.wavesync.app.ui.components.VolumeKnob
import com.wavesync.app.ui.components.WaveIcons
import com.wavesync.app.ui.components.formatTime
import com.wavesync.app.ui.theme.WaveSyncColors

@Composable
fun DeckCard(
    deck: DeckController,
    isDeckA: Boolean,
    accentColor: Color,
    onPickTrack: () -> Unit,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onOpenEffects: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val state = deck.playbackState
    val durationMs = deck.durationMs
    val hasTrack = deck.selectedSong != null
    val displayPosMs = if (deck.isDraggingSlider) deck.dragPositionMs else deck.positionMs
    val playing = state == PlaybackState.PLAYING
    val paused = state == PlaybackState.PAUSED

    // Keep waveform generation/caching bound to the deck's selected track.
    LaunchedEffect(deck.selectedSong, deck.waveformSelectionVersion) {
        deck.requestWaveform(context)
    }

    val activeFx = buildList {
        if (deck.filterEnabled) {
            add(if (deck.filterMode == 0) "FILTER LP" else "FILTER HP")
        }
        if (deck.echoEnabled) add("ECHO")
        if (deck.reverbEnabled) add("REVERB")
        if (deck.flangerEnabled) add("FLANGER")
        if (deck.eqLowDb != 0f || deck.eqMidDb != 0f || deck.eqHighDb != 0f) add("EQ")
    }
    val hasProcessing = activeFx.isNotEmpty()

    val stateColor: Color = when (state) {
        PlaybackState.PLAYING -> accentColor
        PlaybackState.PAUSED -> WaveSyncColors.TextPrimary
        PlaybackState.ERROR -> WaveSyncColors.Record
        else -> WaveSyncColors.TextSecondary
    }
    val stateLabel = when (state) {
        PlaybackState.IDLE -> "IDLE"
        PlaybackState.PLAYING -> "PLAYING"
        PlaybackState.PAUSED -> "PAUSED"
        PlaybackState.STOPPED -> "STOPPED"
        PlaybackState.COMPLETED -> "COMPLETED"
        PlaybackState.ERROR -> "ERROR"
    }

    val canPlayPause = hasTrack && state != PlaybackState.IDLE
    val canStop = state == PlaybackState.PLAYING || state == PlaybackState.PAUSED
    val canSkip = hasTrack && (
        state == PlaybackState.PLAYING ||
            state == PlaybackState.PAUSED ||
            state == PlaybackState.STOPPED
        )
    val playPauseDescription = when {
        playing -> "Pause ${deck.label}"
        paused -> "Resume ${deck.label}"
        else -> "Play ${deck.label}"
    }
    val cardShape = RoundedCornerShape(14.dp)

    BoxWithConstraints(
        modifier = modifier
            .clip(cardShape)
            .background(WaveSyncColors.Surface)
            .border(
                1.dp,
                if (playing) accentColor.copy(alpha = 0.6f) else WaveSyncColors.Border,
                cardShape
            )
    ) {
        // Landscape-only layout: tighten vertical spacing on shorter screens so
        // header, track info, knob, waveform and transport all stay visible.
        val dense = maxHeight < 285.dp || maxWidth < 250.dp
        val hPad = if (dense) 8.dp else 10.dp
        val vPad = if (dense) 5.dp else 8.dp
        val gap = if (dense) 3.dp else 5.dp
        val knobSize = if (dense) 52.dp else 64.dp
        val playSize = if (dense) 44.dp else 48.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = hPad, vertical = vPad),
            verticalArrangement = Arrangement.spacedBy(gap)
        ) {
            // Header: deck identity, state, EQ/FX panel trigger.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 28.dp, height = 26.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(accentColor.copy(alpha = 0.16f))
                        .border(
                            1.dp,
                            accentColor.copy(alpha = 0.35f),
                            RoundedCornerShape(7.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (isDeckA) "A" else "B",
                        style = MaterialTheme.typography.titleSmall,
                        color = accentColor
                    )
                }
                Text(
                    text = deck.label.uppercase(),
                    style = MaterialTheme.typography.titleSmall,
                    color = WaveSyncColors.TextPrimary,
                    maxLines = 1
                )
                Spacer(modifier = Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(stateColor)
                )
                Text(
                    text = stateLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = stateColor,
                    maxLines = 1
                )
                ConsoleIconButton(
                    icon = WaveIcons.Sliders,
                    contentDescription = "Open EQ and effects for ${deck.label}",
                    onClick = onOpenEffects,
                    iconTint = if (hasProcessing) accentColor else WaveSyncColors.TextSecondary,
                    containerColor = if (hasProcessing) {
                        accentColor.copy(alpha = 0.14f)
                    } else {
                        WaveSyncColors.Elevated
                    },
                    borderColor = if (hasProcessing) {
                        accentColor.copy(alpha = 0.6f)
                    } else {
                        WaveSyncColors.Border
                    },
                    buttonSize = 44.dp,
                    iconSize = 20.dp
                )
            }

            // Track identity + time on the left, 3D rotary volume knob on the right.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (dense) 6.dp else 8.dp)
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(
                                role = Role.Button,
                                onClickLabel = "Choose track",
                                onClick = onPickTrack
                            )
                            .padding(vertical = 1.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                text = if (hasTrack) deck.trackName else "No track loaded",
                                style = MaterialTheme.typography.titleMedium,
                                color = if (hasTrack) {
                                    WaveSyncColors.TextPrimary
                                } else {
                                    WaveSyncColors.TextSecondary
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Icon(
                                imageVector = WaveIcons.MusicNote,
                                contentDescription = null,
                                tint = WaveSyncColors.TextSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        Text(
                            text = when {
                                !hasTrack -> "Tap to choose a track"
                                deck.trackArtist.isNotBlank() -> deck.trackArtist
                                else -> "Local file"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = WaveSyncColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = formatTime(displayPosMs),
                            style = MaterialTheme.typography.labelMedium,
                            color = WaveSyncColors.TextPrimary,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1
                        )
                        Text(
                            text = "/",
                            style = MaterialTheme.typography.labelSmall,
                            color = WaveSyncColors.TextSecondary
                        )
                        Text(
                            text = formatTime(durationMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = WaveSyncColors.TextSecondary,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1
                        )
                    }

                    // Active effect indicators.
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(17.dp)
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (activeFx.isEmpty()) {
                            Text(
                                text = "NO FX",
                                style = MaterialTheme.typography.labelSmall,
                                color = WaveSyncColors.TextSecondary.copy(alpha = 0.7f),
                                maxLines = 1
                            )
                        } else {
                            activeFx.forEach { label ->
                                val chipShape = RoundedCornerShape(4.dp)
                                Box(
                                    modifier = Modifier
                                        .clip(chipShape)
                                        .background(accentColor.copy(alpha = 0.14f))
                                        .border(1.dp, accentColor.copy(alpha = 0.45f), chipShape)
                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = accentColor,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                VolumeKnob(
                    value = deck.volume,
                    onValueChange = { deck.updateVolume(it) },
                    accentColor = accentColor,
                    contentDescription = "${deck.label} volume",
                    knobSize = knobSize
                )
            }

            // Waveform + tap/drag seek, taking the remaining vertical space.
            WaveformView(
                peaks = deck.waveformData?.peaks,
                positionMs = displayPosMs,
                durationMs = durationMs,
                accentColor = accentColor,
                enabled = hasTrack && durationMs > 0L,
                loading = deck.isWaveformLoading,
                onSeek = { targetMs -> deck.seekTo(targetMs) },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )

            // Transport controls.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                ConsoleIconButton(
                    icon = WaveIcons.SkipBack,
                    contentDescription = "Skip back 10 seconds on ${deck.label}",
                    onClick = {
                        deck.seekTo((displayPosMs - 10_000L).coerceAtLeast(0L))
                    },
                    enabled = canSkip,
                    containerColor = WaveSyncColors.Elevated,
                    borderColor = WaveSyncColors.Border,
                    iconTint = WaveSyncColors.TextPrimary,
                    shape = CircleShape,
                    buttonSize = 44.dp,
                    iconSize = 18.dp
                )

                val playShape = CircleShape
                Box(
                    modifier = Modifier
                        .size(playSize)
                        .clip(playShape)
                        .background(
                            if (canPlayPause) accentColor else WaveSyncColors.Elevated
                        )
                        .border(
                            1.dp,
                            if (canPlayPause) accentColor else WaveSyncColors.Border,
                            playShape
                        )
                        .clickable(
                            enabled = canPlayPause,
                            role = Role.Button,
                            onClick = {
                                when {
                                    playing -> onPause()
                                    paused -> onResume()
                                    else -> onPlay()
                                }
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (playing) WaveIcons.Pause else WaveIcons.Play,
                        contentDescription = playPauseDescription,
                        tint = if (canPlayPause) {
                            WaveSyncColors.Background
                        } else {
                            WaveSyncColors.Disabled
                        },
                        modifier = Modifier.size(if (dense) 22.dp else 24.dp)
                    )
                }

                ConsoleIconButton(
                    icon = WaveIcons.SkipForward,
                    contentDescription = "Skip forward 30 seconds on ${deck.label}",
                    onClick = {
                        val target = displayPosMs + 30_000L
                        deck.seekTo(
                            if (durationMs > 0L) target.coerceAtMost(durationMs) else target
                        )
                    },
                    enabled = canSkip,
                    containerColor = WaveSyncColors.Elevated,
                    borderColor = WaveSyncColors.Border,
                    iconTint = WaveSyncColors.TextPrimary,
                    shape = CircleShape,
                    buttonSize = 44.dp,
                    iconSize = 18.dp
                )

                ConsoleIconButton(
                    icon = WaveIcons.Stop,
                    contentDescription = "Stop ${deck.label}",
                    onClick = onStop,
                    enabled = canStop,
                    containerColor = WaveSyncColors.Elevated,
                    borderColor = WaveSyncColors.Border,
                    iconTint = WaveSyncColors.TextPrimary,
                    shape = CircleShape,
                    buttonSize = 44.dp,
                    iconSize = 16.dp
                )
            }
        }
    }
}
