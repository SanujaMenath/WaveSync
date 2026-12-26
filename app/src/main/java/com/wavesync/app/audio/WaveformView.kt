package com.wavesync.app.audio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import com.wavesync.app.ui.theme.WaveSyncColors

/**
 * Compose Canvas waveform with played/unplayed coloring, a clear playhead,
 * and tap/drag seeking. Position is driven by the deck's playback position.
 *
 * Generation, caching and seek logic live outside this composable; this view
 * only renders provided peaks and emits seek requests.
 */
@Composable
fun WaveformView(
    peaks: FloatArray?,
    positionMs: Long,
    durationMs: Long,
    accentColor: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    onSeek: (Long) -> Unit = {}
) {
    var dragFraction by remember { mutableStateOf<Float?>(null) }

    val positionFraction = WaveformMath.progressFraction(positionMs, durationMs)
    val displayFraction = dragFraction ?: positionFraction
    val interactive = enabled && durationMs > 0L
    val shape = RoundedCornerShape(6.dp)
    val visualHeight = 40.dp

    // Reset transient drag preview when the track or duration changes.
    LaunchedEffect(peaks, durationMs) {
        dragFraction = null
    }

    // The outer box is the full-width, at-least-48dp touch/seek target; the
    // waveform itself renders as a ~40dp visual band centered inside it.
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .semantics {
                contentDescription = "Waveform seek"
                if (durationMs > 0L) {
                    progressBarRangeInfo = ProgressBarRangeInfo(positionFraction, 0f..1f)
                    if (enabled) {
                        setProgress { target ->
                            onSeek(
                                WaveformMath.positionMsForFraction(
                                    target.coerceIn(0f, 1f),
                                    durationMs
                                )
                            )
                            true
                        }
                    }
                }
            }
            .pointerInput(interactive, durationMs) {
                if (!interactive) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val widthPx = size.width.toFloat().coerceAtLeast(1f)

                    var currentFraction = 0f
                    try {
                        currentFraction = WaveformMath.fractionForX(
                            down.position.x,
                            widthPx
                        )
                        dragFraction = currentFraction
                        down.consume()

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: event.changes.firstOrNull()
                            if (change == null) break

                            currentFraction = WaveformMath.fractionForX(
                                change.position.x,
                                widthPx
                            )
                            dragFraction = currentFraction

                            val stillPressed = change.pressed
                            change.consume()
                            if (!stillPressed) break
                        }

                        val targetMs = WaveformMath.positionMsForFraction(
                            currentFraction,
                            durationMs
                        )
                        onSeek(targetMs)
                    } finally {
                        // Also clears preview if the gesture is cancelled mid-drag.
                        dragFraction = null
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(visualHeight)
                .clip(shape)
                .background(WaveSyncColors.Background)
                .border(1.dp, WaveSyncColors.Border, shape),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val width = size.width
                val height = size.height
                val centerY = height / 2f

                val bars = peaks
                if (bars != null && bars.isNotEmpty()) {
                    val barCount = bars.size
                    val slotWidth = width / barCount
                    val maxBarWidth = 6.dp.toPx()
                    val barWidth = (slotWidth * 0.56f).coerceIn(1f, maxBarWidth)
                    val maxHalfHeight = height * 0.40f
                    val playedColor = accentColor
                    val unplayedColor = WaveSyncColors.WaveformUnplayed

                    for (i in 0 until barCount) {
                        val x = (i + 0.5f) * slotWidth
                        val amplitude = bars[i].coerceIn(0f, 1f)
                        val halfHeight = (amplitude * maxHalfHeight)
                            .coerceAtLeast(1.5f)
                        val played = (x / width.coerceAtLeast(1f)) <= displayFraction

                        drawLine(
                            color = if (played) playedColor else unplayedColor,
                            start = Offset(x, centerY - halfHeight),
                            end = Offset(x, centerY + halfHeight),
                            strokeWidth = barWidth,
                            cap = StrokeCap.Round
                        )
                    }
                } else {
                    drawLine(
                        color = WaveSyncColors.WaveformUnplayed.copy(alpha = 0.45f),
                        start = Offset(0f, centerY),
                        end = Offset(width, centerY),
                        strokeWidth = 2f
                    )
                }

                if (durationMs > 0L) {
                    val lineX = width * displayFraction
                    drawLine(
                        color = WaveSyncColors.TextPrimary,
                        start = Offset(lineX, 0f),
                        end = Offset(lineX, height),
                        strokeWidth = 2.dp.toPx()
                    )
                }
            }

            if (loading) {
                Text(
                    text = "Loading waveform…",
                    style = MaterialTheme.typography.labelSmall,
                    color = WaveSyncColors.TextSecondary
                )
            }
        }
    }
}
