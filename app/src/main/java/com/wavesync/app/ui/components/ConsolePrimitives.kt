package com.wavesync.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wavesync.app.audio.WaveformMath
import com.wavesync.app.ui.theme.WaveSyncColors
import com.wavesync.app.ui.theme.tabularDigits
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

fun formatTime(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

/**
 * Square icon-only console button with a 48dp minimum touch target and a
 * built-in content description on the icon.
 */
@Composable
fun ConsoleIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    iconTint: Color = WaveSyncColors.PrimaryText,
    containerColor: Color = WaveSyncColors.Elevated,
    borderColor: Color = WaveSyncColors.Border,
    shape: Shape = RoundedCornerShape(10.dp),
    buttonSize: Dp = 48.dp,
    iconSize: Dp = 22.dp
) {
    val tint = if (enabled) iconTint else WaveSyncColors.Disabled
    Box(
        modifier = modifier
            .size(buttonSize)
            .clip(shape)
            .background(containerColor)
            .border(
                1.dp,
                if (enabled) borderColor else WaveSyncColors.Border.copy(alpha = 0.55f),
                shape
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(iconSize)
        )
    }
}

/**
 * Slim, clean custom horizontal slider with a 48dp touch height, direct
 * tap/drag interaction, and accessibility progress semantics.
 */
@Composable
fun WaveSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
    accentColor: Color = WaveSyncColors.PrimaryText,
    enabled: Boolean = true,
    accessibilityLabel: String? = null
) {
    val latestOnValueChange = rememberUpdatedState(onValueChange)
    val span = (range.endInclusive - range.start)
    val fraction = if (span > 0f) {
        ((value - range.start) / span).coerceIn(0f, 1f)
    } else {
        0f
    }

    Box(
        modifier = modifier
            .height(48.dp)
            .semantics {
                if (accessibilityLabel != null) {
                    contentDescription = accessibilityLabel
                }
                progressBarRangeInfo = ProgressBarRangeInfo(value, range)
                if (enabled) {
                    setProgress { target ->
                        latestOnValueChange.value(target.coerceIn(range.start, range.endInclusive))
                        true
                    }
                }
            }
            .pointerInput(enabled, range) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val startX = down.position.x
                    val startY = down.position.y
                    val pad = 8.dp.toPx()
                    val usable = (size.width - pad * 2f).coerceAtLeast(1f)
                    val touchSlop = 6.dp.toPx()
                    fun emit(x: Float) {
                        val f = WaveformMath.fractionForX(x - pad, usable)
                        latestOnValueChange.value(range.start + f * span)
                    }

                    var horizontalDrag = false
                    var yieldedToScroll = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id }
                            ?: event.changes.firstOrNull()
                        if (change == null) break
                        val dx = abs(change.position.x - startX)
                        val dy = abs(change.position.y - startY)
                        if (!horizontalDrag && dy > dx && dy > touchSlop) {
                            // Vertical gesture belongs to the enclosing
                            // verticalScroll; leave it unconsumed.
                            yieldedToScroll = true
                            break
                        }
                        if (!horizontalDrag && dx > touchSlop) {
                            horizontalDrag = true
                        }
                        if (horizontalDrag) {
                            emit(change.position.x)
                            change.consume()
                        }
                        if (!change.pressed) {
                            if (!horizontalDrag && !yieldedToScroll) {
                                emit(down.position.x)
                            }
                            if (!yieldedToScroll) change.consume()
                            break
                        }
                    }
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val pad = 8.dp.toPx()
            val cy = size.height / 2f
            val usable = (size.width - pad * 2f).coerceAtLeast(1f)
            val trackHeight = 4.dp.toPx()
            val trackRadius = CornerRadius(trackHeight / 2f, trackHeight / 2f)

            drawRoundRect(
                color = WaveSyncColors.Border,
                topLeft = Offset(pad, cy - trackHeight / 2f),
                size = Size(usable, trackHeight),
                cornerRadius = trackRadius
            )

            val activeWidth = usable * fraction
            if (activeWidth > 0f) {
                drawRoundRect(
                    color = if (enabled) accentColor else WaveSyncColors.Disabled,
                    topLeft = Offset(pad, cy - trackHeight / 2f),
                    size = Size(activeWidth, trackHeight),
                    cornerRadius = trackRadius
                )
            }

            val thumbX = pad + usable * fraction
            val thumbRadius = 7.dp.toPx()
            drawCircle(
                color = if (enabled) WaveSyncColors.TextPrimary else WaveSyncColors.Disabled,
                radius = thumbRadius,
                center = Offset(thumbX, cy)
            )
            drawCircle(
                color = if (enabled) accentColor else WaveSyncColors.Border,
                radius = 2.2.dp.toPx(),
                center = Offset(thumbX, cy)
            )
        }
    }
}

/**
 * Prominent recessed-groove crossfader with a 50% center detent and A/B
 * balance readout. 0 = Deck A only, 1 = Deck B only.
 *
 * Touch-down never jumps the value: dragging moves relative to the value at
 * the start of the gesture so an incidental touch cannot hard-pan the mix.
 */
@Composable
fun Crossfader(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val latestOnValueChange = rememberUpdatedState(onValueChange)
    val fraction = value.coerceIn(0f, 1f)
    val latestFraction = rememberUpdatedState(fraction)
    val bPercent = (fraction * 100f).roundToInt().coerceIn(0, 100)
    val aPercent = 100 - bPercent

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .semantics {
                    contentDescription = "Crossfader"
                    stateDescription = "Deck A $aPercent percent, " +
                        "Deck B $bPercent percent"
                    progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                    setProgress { target ->
                        latestOnValueChange.value(target.coerceIn(0f, 1f))
                        true
                    }
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val startFraction = latestFraction.value
                        val downX = down.position.x
                        val thumbWidth = 30.dp.toPx()
                        val usable = (size.width - thumbWidth).coerceAtLeast(1f)
                        down.consume()
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: event.changes.firstOrNull()
                            if (change == null) break
                            val target = WaveformMath.draggedFraction(
                                startFraction = startFraction,
                                deltaX = change.position.x - downX,
                                usableWidth = usable
                            )
                            latestOnValueChange.value(target)
                            val pressed = change.pressed
                            change.consume()
                            if (!pressed) break
                        }
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val centerY = size.height / 2f
                val thumbWidth = 30.dp.toPx()
                val thumbHeight = 38.dp.toPx()
                val travel = (size.width - thumbWidth).coerceAtLeast(0f)
                val thumbLeft = travel * fraction
                val thumbTop = centerY - thumbHeight / 2f

                val grooveHeight = 12.dp.toPx()
                val grooveTop = centerY - grooveHeight / 2f
                val rimInset = 1.dp.toPx()
                val grooveRadius = CornerRadius(grooveHeight / 2f, grooveHeight / 2f)

                // Subtle rim around the recessed dark groove.
                drawRoundRect(
                    color = WaveSyncColors.Border.copy(alpha = 0.55f),
                    topLeft = Offset(0f, grooveTop - rimInset),
                    size = Size(size.width, grooveHeight + rimInset * 2f),
                    cornerRadius = CornerRadius(grooveHeight / 2f + rimInset)
                )
                drawRoundRect(
                    color = WaveSyncColors.Background,
                    topLeft = Offset(0f, grooveTop),
                    size = Size(size.width, grooveHeight),
                    cornerRadius = grooveRadius
                )
                // Inner top shadow line reinforces the recessed look.
                drawLine(
                    color = WaveSyncColors.Border.copy(alpha = 0.75f),
                    start = Offset(5.dp.toPx(), grooveTop + 2.dp.toPx()),
                    end = Offset(size.width - 5.dp.toPx(), grooveTop + 2.dp.toPx()),
                    strokeWidth = 1.dp.toPx()
                )
                // Visible center detent at the balanced 50% position. The
                // short outer notches remain visible even when the thumb
                // covers the groove at center.
                val detentX = size.width * 0.5f
                val detentColor = WaveSyncColors.TextSecondary.copy(alpha = 0.9f)
                drawLine(
                    color = detentColor,
                    start = Offset(detentX, centerY - 9.dp.toPx()),
                    end = Offset(detentX, centerY + 9.dp.toPx()),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = detentColor.copy(alpha = 0.65f),
                    start = Offset(detentX, 1.dp.toPx()),
                    end = Offset(detentX, 4.dp.toPx()),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = detentColor.copy(alpha = 0.65f),
                    start = Offset(detentX, size.height - 4.dp.toPx()),
                    end = Offset(detentX, size.height - 1.dp.toPx()),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round
                )

                // Visible thumb.
                val thumbRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                drawRoundRect(
                    color = WaveSyncColors.Border,
                    topLeft = Offset(thumbLeft, thumbTop),
                    size = Size(thumbWidth, thumbHeight),
                    cornerRadius = thumbRadius
                )
                val inset = 1.dp.toPx()
                drawRoundRect(
                    color = WaveSyncColors.TextPrimary,
                    topLeft = Offset(thumbLeft + inset, thumbTop + inset),
                    size = Size(thumbWidth - inset * 2f, thumbHeight - inset * 2f),
                    cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx())
                )
                val accent = if (fraction < 0.5f) WaveSyncColors.DeckA else WaveSyncColors.DeckB
                val gripX = thumbLeft + thumbWidth / 2f
                drawLine(
                    color = accent,
                    start = Offset(gripX, centerY - 8.dp.toPx()),
                    end = Offset(gripX, centerY + 8.dp.toPx()),
                    strokeWidth = 2.5.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
        }

        // Compact A/B balance readout; the crossfader semantics already
        // announce these percentages to accessibility services.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clearAndSetSemantics { },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(WaveSyncColors.DeckA)
                )
                Text(
                    text = "A $aPercent%",
                    style = MaterialTheme.typography.labelSmall.tabularDigits,
                    color = WaveSyncColors.DeckA,
                    maxLines = 1
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "$bPercent% B",
                    style = MaterialTheme.typography.labelSmall.tabularDigits,
                    color = WaveSyncColors.DeckB,
                    maxLines = 1
                )
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(WaveSyncColors.DeckB)
                )
            }
        }
    }
}

/**
 * Vertical EQ fader with a recessed groove, live dB readout and optional
 * double-tap band reset. Used inside the five-band EQ and effects panel.
 */
@Composable
fun VerticalEqFader(
    label: String,
    valueDb: Float,
    onValueChange: (Float) -> Unit,
    accentColor: Color,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Float> = -12f..12f,
    faderWidth: Dp = 56.dp,
    faderHeight: Dp = 104.dp,
    frequencyLabel: String? = null,
    onDoubleTap: (() -> Unit)? = null
) {
    val latestOnValueChange = rememberUpdatedState(onValueChange)
    val latestOnDoubleTap = rememberUpdatedState(onDoubleTap)
    val span = range.endInclusive - range.start
    val fraction = if (span > 0f) {
        ((valueDb - range.start) / span).coerceIn(0f, 1f)
    } else {
        0f
    }
    val dbText = String.format(Locale.US, "%+.1f", valueDb)

    Column(
        modifier = modifier.width(faderWidth),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(width = faderWidth, height = faderHeight)
                .semantics {
                    contentDescription = "$label EQ"
                    stateDescription = if (latestOnDoubleTap.value != null) {
                        "$dbText decibels, double tap to reset band"
                    } else {
                        "$dbText decibels"
                    }
                    progressBarRangeInfo = ProgressBarRangeInfo(valueDb, range)
                    setProgress { target ->
                        latestOnValueChange.value(target.coerceIn(range.start, range.endInclusive))
                        true
                    }
                }
                .pointerInput(range) {
                    var lastTapTimeNanos = 0L
                    var lastTapY = 0f
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val downY = down.position.y
                        val topInset = 10.dp.toPx()
                        val usable = (size.height - topInset * 2f).coerceAtLeast(1f)
                        val touchSlop = 4.dp.toPx()
                        val doubleTapWindowNanos = 300L * 1_000_000L
                        val doubleTapSlop = 24.dp.toPx()

                        fun emit(y: Float) {
                            val f = 1f - WaveformMath.fractionForX(y - topInset, usable)
                            latestOnValueChange.value(range.start + f * span)
                        }

                        var moved = false
                        down.consume()
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: event.changes.firstOrNull()
                            if (change == null) break
                            if (abs(change.position.y - downY) > touchSlop) moved = true
                            if (moved) emit(change.position.y)
                            val pressed = change.pressed
                            change.consume()
                            if (!pressed) break
                        }

                        if (!moved) {
                            val now = System.nanoTime()
                            val isDoubleTap = latestOnDoubleTap.value != null &&
                                now - lastTapTimeNanos <= doubleTapWindowNanos &&
                                abs(downY - lastTapY) <= doubleTapSlop
                            if (isDoubleTap) {
                                latestOnDoubleTap.value?.invoke()
                                lastTapTimeNanos = 0L
                            } else {
                                emit(downY)
                                lastTapTimeNanos = now
                                lastTapY = downY
                            }
                        } else {
                            lastTapTimeNanos = 0L
                        }
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cx = size.width / 2f
                val grooveWidth = 10.dp.toPx()
                val grooveTop = 6.dp.toPx()
                val grooveHeight = size.height - 12.dp.toPx()
                val grooveLeft = cx - grooveWidth / 2f
                val grooveRadius = CornerRadius(grooveWidth / 2f, grooveWidth / 2f)

                drawRoundRect(
                    color = WaveSyncColors.Border.copy(alpha = 0.55f),
                    topLeft = Offset(grooveLeft - 1.dp.toPx(), grooveTop - 1.dp.toPx()),
                    size = Size(grooveWidth + 2.dp.toPx(), grooveHeight + 2.dp.toPx()),
                    cornerRadius = CornerRadius(grooveWidth / 2f + 1.dp.toPx())
                )
                drawRoundRect(
                    color = WaveSyncColors.Background,
                    topLeft = Offset(grooveLeft, grooveTop),
                    size = Size(grooveWidth, grooveHeight),
                    cornerRadius = grooveRadius
                )

                // 0 dB center marker.
                val midY = grooveTop + grooveHeight / 2f
                drawLine(
                    color = WaveSyncColors.Border,
                    start = Offset(cx - 7.dp.toPx(), midY),
                    end = Offset(cx + 7.dp.toPx(), midY),
                    strokeWidth = 1.dp.toPx(),
                    cap = StrokeCap.Round
                )

                // Thumb.
                val inset = 10.dp.toPx()
                val usable = (size.height - inset * 2f).coerceAtLeast(1f)
                val thumbY = inset + (1f - fraction) * usable
                val thumbWidth = 32.dp.toPx()
                val thumbHeight = 14.dp.toPx()
                val thumbLeft = cx - thumbWidth / 2f
                val thumbTop = thumbY - thumbHeight / 2f
                drawRoundRect(
                    color = WaveSyncColors.Border,
                    topLeft = Offset(thumbLeft, thumbTop),
                    size = Size(thumbWidth, thumbHeight),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                )
                val borderInset = 1.dp.toPx()
                drawRoundRect(
                    color = WaveSyncColors.TextPrimary,
                    topLeft = Offset(thumbLeft + borderInset, thumbTop + borderInset),
                    size = Size(thumbWidth - borderInset * 2f, thumbHeight - borderInset * 2f),
                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                )
                drawLine(
                    color = accentColor,
                    start = Offset(cx - 6.dp.toPx(), thumbY),
                    end = Offset(cx + 6.dp.toPx(), thumbY),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
        }

        Text(
            text = dbText,
            style = MaterialTheme.typography.labelSmall,
            color = accentColor,
            maxLines = 1
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = WaveSyncColors.TextSecondary,
            maxLines = 1
        )
        if (frequencyLabel != null) {
            Text(
                text = frequencyLabel,
                style = MaterialTheme.typography.labelSmall,
                color = WaveSyncColors.MutedText,
                maxLines = 1
            )
        }
    }
}

/**
 * Small tappable chip used for sort filters and status badges.
 */
@Composable
fun ConsoleChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = WaveSyncColors.PrimaryText,
    enabled: Boolean = true
) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = modifier
            .height(48.dp)
            .clip(shape)
            .background(if (selected) accentColor.copy(alpha = 0.14f) else WaveSyncColors.Elevated)
            .border(1.dp, if (selected) accentColor else WaveSyncColors.Border, shape)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
            .semantics { this.selected = selected },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = when {
                !enabled -> WaveSyncColors.Disabled
                selected -> accentColor
                else -> WaveSyncColors.TextSecondary
            },
            modifier = Modifier.padding(horizontal = 10.dp)
        )
    }
}
