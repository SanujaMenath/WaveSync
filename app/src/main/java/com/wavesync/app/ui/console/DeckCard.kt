package com.wavesync.app.ui.console

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wavesync.app.audio.DeckController
import com.wavesync.app.audio.JogMath
import com.wavesync.app.audio.PlaybackState
import com.wavesync.app.audio.WaveformMath
import com.wavesync.app.audio.WaveformView
import com.wavesync.app.ui.components.ConsoleIconButton
import com.wavesync.app.ui.components.JogWheel
import com.wavesync.app.ui.components.VerticalTempoSlider
import com.wavesync.app.ui.components.VerticalVolumeFader
import com.wavesync.app.ui.components.WaveIcons
import com.wavesync.app.ui.components.formatTime
import com.wavesync.app.ui.theme.WaveSyncColors
import com.wavesync.app.ui.theme.WaveSyncDimens
import com.wavesync.app.ui.theme.tabularDigits
import kotlinx.coroutines.isActive
import java.util.Locale

/**
 * Phase 2 landscape deck card:
 *
 *  shaded header/track row  ->  waveform (tap/drag seek)  ->  control band
 *  (vertical tempo fader | circular jog | vertical volume fader)
 *  ->  5-button transport row.
 *
 * The card switches between the full 130dp jog and a 112dp compact jog using
 * [ConsoleLayoutMath]. Playback, seeking, volume, tempo, jog bend/scrub, cue,
 * tap-tempo/BPM, sync and EQ/FX access are wired to the real controller.
 */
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
    onTempoChange: (Float) -> Unit,
    onTempoReset: () -> Unit,
    onToggleSync: () -> Unit,
    limiterGainReductionDb: Float,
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

    // Kick off background BPM/beat-phase analysis when a track is loaded.
    LaunchedEffect(deck.selectedSong) {
        deck.requestBpmAnalysis(context)
    }

    // Frame-driven playhead/jog extrapolation between native source-position
    // polls. withFrameNanos pauses naturally when Compose is not rendering.
    LaunchedEffect(playing, deck) {
        if (playing) {
            while (isActive) {
                withFrameNanos { deck.tickPosition() }
            }
        }
    }

    val activeFx = buildList {
        if (deck.filterEnabled) {
            add(if (deck.filterMode == 0) "FILTER LP" else "FILTER HP")
        }
        if (deck.echoEnabled) add("ECHO")
        if (deck.reverbEnabled) add("REVERB")
        if (deck.flangerEnabled) add("FLANGER")
        if (deck.eqLowDb != 0f || deck.eqLowMidDb != 0f || deck.eqMidDb != 0f ||
            deck.eqHighMidDb != 0f || deck.eqHighDb != 0f
        ) add("EQ")
    }
    val hasProcessing = activeFx.isNotEmpty()

    val stateColor: Color = when (state) {
        PlaybackState.PLAYING -> accentColor
        PlaybackState.PAUSED -> WaveSyncColors.PrimaryText
        else -> WaveSyncColors.MutedText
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
    val cardShape = RoundedCornerShape(12.dp)
    val deckInitial = if (isDeckA) "A" else "B"

    BoxWithConstraints(
        modifier = modifier
            .clip(cardShape)
            .background(WaveSyncColors.Panel)
            .border(
                1.dp,
                if (playing) accentColor.copy(alpha = 0.6f) else WaveSyncColors.Border,
                cardShape
            )
    ) {
        val hPad = ConsoleLayoutMath.deckHorizontalPaddingDp(maxWidth.value).dp
        val vPad = ConsoleLayoutMath.deckVerticalPaddingDp(maxHeight.value).dp
        val contentGap = ConsoleLayoutMath.contentGapDp(maxHeight.value).dp
        val jogSize = ConsoleLayoutMath.jogDiameterDp(maxHeight.value).dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = hPad, vertical = vPad),
            verticalArrangement = Arrangement.spacedBy(contentGap)
        ) {
            // 1. Deck header: tappable A/B badge (opens the file picker),
            // track title/status/time block, BPM/Sync tile and FX trigger.
            // The badge's 48dp touch target overlays the leading edge of the
            // track block, so the removed separate OPEN button's width is
            // reclaimed for the track text.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(WaveSyncDimens.DeckHeaderHeight),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(
                    ConsoleLayoutMath.DECK_HEADER_GAP_DP.dp
                )
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(
                                role = Role.Button,
                                onClickLabel = "Choose track",
                                onClick = onPickTrack
                            )
                            .padding(
                                start = ConsoleLayoutMath.DECK_HEADER_TRACK_START_INSET_DP.dp
                            ),
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = if (hasTrack) deck.trackName else "No track loaded",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = if (hasTrack) {
                                WaveSyncColors.PrimaryText
                            } else {
                                WaveSyncColors.MutedText
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(stateColor)
                            )
                            Text(
                                text = when {
                                    !hasTrack -> "Tap to choose a track"
                                    deck.trackArtist.isNotBlank() -> deck.trackArtist
                                    else -> "Local file"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = WaveSyncColors.MutedText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = formatTime(displayPosMs),
                                style = MaterialTheme.typography.labelSmall.tabularDigits,
                                color = WaveSyncColors.PrimaryText,
                                maxLines = 1
                            )
                            Text(
                                text = formatTime(durationMs),
                                style = MaterialTheme.typography.labelSmall.tabularDigits,
                                color = WaveSyncColors.MutedText,
                                maxLines = 1
                            )
                        }
                    }

                    DeckBadgeButton(
                        initial = deckInitial,
                        deckLabel = deck.label,
                        accentColor = accentColor,
                        onClick = onPickTrack,
                        modifier = Modifier.align(Alignment.CenterStart)
                    )
                }

                BpmSyncControl(
                    deck = deck,
                    accentColor = accentColor,
                    onTapTempo = { deck.registerTapTempo(context) },
                    onLongPressSync = onToggleSync
                )

                ConsoleIconButton(
                    icon = WaveIcons.Sliders,
                    contentDescription = if (hasProcessing) {
                        "Open EQ and effects for ${deck.label}, processing active"
                    } else {
                        "Open EQ and effects for ${deck.label}"
                    },
                    onClick = onOpenEffects,
                    iconTint = if (hasProcessing) {
                        accentColor
                    } else {
                        WaveSyncColors.MutedText
                    },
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
                    buttonSize = WaveSyncDimens.MinTouchTarget,
                    iconSize = 20.dp
                )
            }

            // 2. Waveform with playhead and tap/drag seek. The flexible
            // container is at least 48dp tall (the touch target) while the
            // waveform visual itself stays a ~40dp band inside it.
            // A per-deck safety limiter GR badge overlays the corner when
            // active without changing the measured layout.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                WaveformView(
                    peaks = deck.waveformData?.peaks,
                    positionMs = displayPosMs,
                    durationMs = durationMs,
                    accentColor = accentColor,
                    enabled = hasTrack && durationMs > 0L,
                    loading = deck.isWaveformLoading,
                    onSeek = { targetMs -> deck.seekTo(targetMs) },
                    modifier = Modifier.fillMaxSize()
                )
                if (limiterGainReductionDb >= 0.05f) {
                    val badgeShape = RoundedCornerShape(6.dp)
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(end = 6.dp, top = 4.dp)
                            .clip(badgeShape)
                            .background(WaveSyncColors.Surface.copy(alpha = 0.9f))
                            .border(
                                1.dp,
                                accentColor.copy(alpha = 0.6f),
                                badgeShape
                            )
                            .semantics {
                                contentDescription =
                                    "${deck.label} limiter gain reduction " +
                                    String.format(
                                        Locale.US,
                                        "%.1f decibels",
                                        limiterGainReductionDb
                                    )
                            }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = String.format(
                                Locale.US,
                                "−%.1f dB GR",
                                limiterGainReductionDb
                            ),
                            style = MaterialTheme.typography.labelSmall.tabularDigits,
                            color = accentColor,
                            maxLines = 1
                        )
                    }
                }
            }

            // 3. Control band: tempo fader, circular jog, volume fader.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(jogSize),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                VerticalTempoSlider(
                    valuePercent = deck.tempoPercent,
                    onValueChange = onTempoChange,
                    accentColor = accentColor,
                    contentDescription = "${deck.label} tempo",
                    enabled = hasTrack,
                    onReset = onTempoReset,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )

                JogWheel(
                    accentColor = accentColor,
                    deckInitial = deckInitial,
                    progress = WaveformMath.progressFraction(displayPosMs, durationMs),
                    rotationDegrees = JogMath.rotationDegrees(displayPosMs),
                    available = hasTrack,
                    interactive = hasTrack && (playing || paused),
                    playing = playing,
                    contentDescription = "${deck.label} jog wheel",
                    onScrubStart = { deck.beginJogScrub() },
                    onScrubDelta = { deltaAngle -> deck.updateJogScrub(deltaAngle) },
                    onScrubEnd = { deck.endJogScrub() },
                    onBendChange = { bend -> deck.setJogBend(bend) },
                    onBendEnd = { deck.clearJogBend() },
                    modifier = Modifier.size(jogSize)
                )

                VerticalVolumeFader(
                    value = deck.volume,
                    onValueChange = { deck.updateVolume(it) },
                    accentColor = accentColor,
                    contentDescription = "${deck.label} volume",
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
            }

            // 4. Transport: Cue, Prev, Play/Pause, Next, Stop.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(WaveSyncDimens.TransportHeight),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                CueButton(
                    deck = deck,
                    accentColor = accentColor,
                    enabled = hasTrack && state != PlaybackState.IDLE
                )

                ConsoleIconButton(
                    icon = WaveIcons.SkipBack,
                    contentDescription = "Skip back 10 seconds on ${deck.label}",
                    onClick = {
                        deck.seekTo((displayPosMs - 10_000L).coerceAtLeast(0L))
                    },
                    enabled = canSkip,
                    containerColor = WaveSyncColors.Elevated,
                    borderColor = WaveSyncColors.Border,
                    iconTint = WaveSyncColors.PrimaryText,
                    shape = CircleShape,
                    buttonSize = WaveSyncDimens.MinTouchTarget,
                    iconSize = 18.dp
                )

                val playShape = CircleShape
                Box(
                    modifier = Modifier
                        .size(WaveSyncDimens.MinTouchTarget)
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
                        modifier = Modifier.size(22.dp)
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
                    iconTint = WaveSyncColors.PrimaryText,
                    shape = CircleShape,
                    buttonSize = WaveSyncDimens.MinTouchTarget,
                    iconSize = 18.dp
                )

                ConsoleIconButton(
                    icon = WaveIcons.Stop,
                    contentDescription = "Stop ${deck.label}",
                    onClick = onStop,
                    enabled = canStop,
                    containerColor = WaveSyncColors.Elevated,
                    borderColor = WaveSyncColors.Border,
                    iconTint = WaveSyncColors.PrimaryText,
                    shape = CircleShape,
                    buttonSize = WaveSyncDimens.MinTouchTarget,
                    iconSize = 16.dp
                )
            }
        }
    }
}

/**
 * Compact square deck badge (A/B) with an expanded 48dp touch target.
 * Tapping it opens the existing Android file picker for this deck. Accent
 * border/background highlight and ripple indicate the pressed state.
 */
@Composable
private fun DeckBadgeButton(
    initial: String,
    deckLabel: String,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val badgeShape = RoundedCornerShape(6.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val indication = LocalIndication.current

    Box(
        modifier = modifier
            .size(WaveSyncDimens.MinTouchTarget)
            .clip(RoundedCornerShape(10.dp))
            .semantics { contentDescription = "Open track for $deckLabel" }
            .clickable(
                interactionSource = interactionSource,
                indication = indication,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .size(ConsoleLayoutMath.DECK_HEADER_BADGE_VISUAL_DP.dp)
                .clip(badgeShape)
                .background(
                    accentColor.copy(alpha = if (pressed) 0.34f else 0.16f)
                )
                .border(
                    width = 1.dp,
                    color = accentColor.copy(alpha = if (pressed) 1f else 0.65f),
                    shape = badgeShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = initial,
                style = MaterialTheme.typography.titleSmall,
                color = accentColor
            )
        }
    }
}

/**
 * BPM / tap-tempo / Sync tile. Tap sets a tap-tempo override; long press
 * toggles sync for this deck (making it follow the opposite deck). Shows the
 * detected BPM or "--", the sync state (SYNC / ±8% warning), and keeps a
 * 48dp touch target. Analysis runs in the background; the tile never blocks
 * the audio path.
 */
@Composable
private fun BpmSyncControl(
    deck: DeckController,
    accentColor: Color,
    onTapTempo: () -> Unit,
    onLongPressSync: () -> Unit
) {
    val shape = RoundedCornerShape(8.dp)
    val bpmText = deck.bpm?.let { bpm ->
        String.format(Locale.US, "%.1f", bpm)
    } ?: "--"
    val syncActive = deck.syncEnabled
    val warning = deck.syncWarning
    val statusMessage = deck.syncStatusMessage
    val syncUnavailable = !syncActive && !warning && statusMessage != null
    val hasTrack = deck.selectedSong != null
    val borderColor = when {
        syncActive -> accentColor
        warning -> WaveSyncColors.WarmLevel
        else -> WaveSyncColors.Border
    }
    val bgColor = when {
        syncActive -> accentColor.copy(alpha = 0.16f)
        warning -> WaveSyncColors.WarmLevel.copy(alpha = 0.12f)
        else -> WaveSyncColors.Elevated
    }
    val secondLine = when {
        syncActive -> "SYNC"
        warning -> "8%!"
        syncUnavailable -> "NO BPM"
        else -> "TAP"
    }
    val syncDescription = buildString {
        append("BPM ")
        append(bpmText)
        append(", ")
        append(
            when {
                syncActive -> "sync on"
                warning -> statusMessage ?: "sync tempo out of range"
                syncUnavailable -> "sync unavailable: $statusMessage"
                else -> "sync off"
            }
        )
        append(". Tap for tap-tempo, long press to toggle sync")
    }

    Box(
        modifier = Modifier
            .size(WaveSyncDimens.MinTouchTarget)
            .clip(shape)
            .background(bgColor)
            .border(if (syncActive || warning) 1.dp else 1.dp, borderColor, shape)
            .pointerInput(deck, hasTrack) {
                detectTapGestures(
                    onTap = { if (hasTrack) onTapTempo() },
                    onLongPress = { if (hasTrack) onLongPressSync() }
                )
            }
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = syncDescription
                stateDescription = when {
                    !hasTrack -> "No track loaded"
                    syncActive -> "Sync on at $bpmText BPM"
                    warning -> "Sync warned: ${statusMessage ?: "tempo out of range"}"
                    syncUnavailable -> "Sync unavailable: ${statusMessage ?: "BPM unavailable"}"
                    else -> "Sync off at $bpmText BPM"
                }
                onClick {
                    if (hasTrack) onTapTempo()
                    hasTrack
                }
                onLongClick {
                    if (hasTrack) onLongPressSync()
                    hasTrack
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = bpmText,
                style = MaterialTheme.typography.labelSmall.tabularDigits,
                color = when {
                    syncActive -> accentColor
                    warning -> WaveSyncColors.PrimaryText
                    deck.bpm != null -> WaveSyncColors.PrimaryText
                    else -> WaveSyncColors.MutedText
                },
                maxLines = 1
            )
            Text(
                text = secondLine,
                style = MaterialTheme.typography.labelSmall,
                color = when {
                    syncActive -> accentColor
                    warning -> WaveSyncColors.WarmLevel
                    else -> WaveSyncColors.MutedText
                },
                maxLines = 1
            )
        }
    }
}

/**
 * Cue transport control:
 *  - press at a paused/stopped position sets/updates the cue point;
 *  - pressing while playing jumps to the cue point and pauses;
 *  - pressing and holding while paused at the cue previews from it, release
 *    pauses and returns exactly to the cue point.
 * The cue point persists across seek/pause/Stop for the loaded track.
 */
@Composable
private fun CueButton(
    deck: DeckController,
    accentColor: Color,
    enabled: Boolean
) {
    val shape = CircleShape
    val hasCue = deck.cuePointMs != null
    val previewing = deck.isCuePreviewing
    val active = enabled && (hasCue || previewing)

    Box(
        modifier = Modifier
            .size(WaveSyncDimens.MinTouchTarget)
            .clip(shape)
            .background(
                if (previewing) accentColor.copy(alpha = 0.30f)
                else if (active) accentColor.copy(alpha = 0.12f)
                else WaveSyncColors.Elevated
            )
            .border(
                1.dp,
                when {
                    previewing -> accentColor
                    active -> accentColor.copy(alpha = 0.65f)
                    else -> WaveSyncColors.Border
                },
                shape
            )
            .pointerInput(enabled, deck) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = {
                        deck.cueDown()
                        try {
                            tryAwaitRelease()
                        } finally {
                            deck.cueUp()
                        }
                    }
                )
            }
            .semantics {
                role = Role.Button
                contentDescription = "Cue ${deck.label}"
                stateDescription = when {
                    !enabled -> "Unavailable"
                    previewing -> "Previewing cue point"
                    deck.cuePointMs != null ->
                        "Cue set at ${formatTime(deck.cuePointMs ?: 0L)}"
                    else -> "No cue point"
                }
                onClick {
                    if (enabled) {
                        deck.cueDown()
                        deck.cueUp()
                    }
                    enabled
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "CUE",
            style = MaterialTheme.typography.labelSmall.tabularDigits,
            color = when {
                previewing -> accentColor
                active -> WaveSyncColors.PrimaryText
                else -> WaveSyncColors.Disabled
            },
            maxLines = 1
        )
    }
}
