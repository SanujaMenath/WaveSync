package com.wavesync.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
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
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.wavesync.app.audio.TempoMath
import com.wavesync.app.audio.WaveformMath
import com.wavesync.app.ui.theme.WaveSyncColors
import com.wavesync.app.ui.theme.tabularDigits
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Vertical deck tempo fader for the -8.0%..+8.0% range in 0.1% steps.
 * Tap/drag sets a quantised tempo; double-tap resets to 0.0% when
 * [onReset] is supplied. Values are clamped and snapped in both the pointer
 * path and accessibility setProgress path before reaching [onValueChange].
 */
@Composable
fun VerticalTempoSlider(
    valuePercent: Float,
    onValueChange: (Float) -> Unit,
    accentColor: Color,
    contentDescription: String,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Float> = -8f..8f,
    enabled: Boolean = true,
    onReset: (() -> Unit)? = null
) {
    val latestOnValueChange = rememberUpdatedState(onValueChange)
    val latestOnReset = rememberUpdatedState(onReset)
    val span = (range.endInclusive - range.start).coerceAtLeast(0.0001f)
    val fraction = ((valuePercent - range.start) / span).coerceIn(0f, 1f)
    val valueText = if (abs(valuePercent) < 0.05f) {
        "0.0%"
    } else {
        String.format(Locale.US, "%+.1f%%", valuePercent)
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        Text(
            text = "TEMPO",
            style = MaterialTheme.typography.labelSmall,
            color = WaveSyncColors.MutedText,
            maxLines = 1
        )
        Text(
            text = valueText,
            style = MaterialTheme.typography.labelSmall.tabularDigits,
            color = if (enabled) WaveSyncColors.PrimaryText else WaveSyncColors.MutedText,
            maxLines = 1
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .semantics {
                    this.contentDescription = contentDescription
                    stateDescription = if (enabled) {
                        valueText
                    } else {
                        "Unavailable until a track is loaded"
                    }
                    progressBarRangeInfo = ProgressBarRangeInfo(valuePercent, range)
                    if (enabled) {
                        setProgress { target ->
                            latestOnValueChange.value(
                                TempoMath.snapTempoPercent(
                                    target.coerceIn(range.start, range.endInclusive)
                                )
                            )
                            true
                        }
                    }
                }
                .pointerInput(enabled, range) {
                    if (!enabled) return@pointerInput
                    var lastTapUpMs = 0L
                    var lastTapY = 0f
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val downTime = down.uptimeMillis
                        val doubleTapSlop = 24.dp.toPx()
                        if (lastTapUpMs > 0L &&
                            downTime - lastTapUpMs in 0L..320L &&
                            abs(down.position.y - lastTapY) <= doubleTapSlop
                        ) {
                            lastTapUpMs = 0L
                            latestOnReset.value?.invoke()
                            down.consume()
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id }
                                    ?: break
                                change.consume()
                                if (!change.pressed) break
                            }
                            return@awaitEachGesture
                        }
                        fun emit(y: Float) {
                            val inset = 10.dp.toPx()
                            val usable = (size.height - inset * 2f).coerceAtLeast(1f)
                            val f = 1f - WaveformMath.fractionForX(y - inset, usable)
                            latestOnValueChange.value(
                                TempoMath.snapTempoPercent(
                                    (range.start + f * span).coerceIn(
                                        range.start,
                                        range.endInclusive
                                    )
                                )
                            )
                        }
                        emit(down.position.y)
                        down.consume()
                        var maxMove = 0f
                        var lastTime = downTime
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: event.changes.firstOrNull()
                            if (change == null) break
                            val movedY = abs(change.position.y - down.position.y)
                            if (movedY > maxMove) maxMove = movedY
                            lastTime = change.uptimeMillis
                            emit(change.position.y)
                            val pressed = change.pressed
                            change.consume()
                            if (!pressed) break
                        }
                        if (maxMove <= 14.dp.toPx() && lastTime - downTime <= 280L) {
                            lastTapUpMs = lastTime
                            lastTapY = down.position.y
                        } else {
                            lastTapUpMs = 0L
                        }
                    }
                }
        ) {
            VerticalFaderCanvas(
                fraction = fraction,
                accentColor = accentColor,
                enabled = enabled,
                showCenterMark = true
            )
        }
    }
}

/**
 * Vertical deck volume fader, 0%..100%. Wired directly to the existing deck
 * volume control; drag/tap updates the audio engine exactly as before.
 */
@Composable
fun VerticalVolumeFader(
    value: Float,
    onValueChange: (Float) -> Unit,
    accentColor: Color,
    contentDescription: String,
    modifier: Modifier = Modifier
) {
    val latestOnValueChange = rememberUpdatedState(onValueChange)
    val fraction = value.coerceIn(0f, 1f)
    val percent = (fraction * 100f).roundToInt()

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        Text(
            text = "VOLUME",
            style = MaterialTheme.typography.labelMedium,
            color = WaveSyncColors.MutedText,
            maxLines = 1
        )
        Text(
            text = "$percent%",
            style = MaterialTheme.typography.labelSmall.tabularDigits,
            color = WaveSyncColors.PrimaryText,
            maxLines = 1
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .semantics {
                    this.contentDescription = contentDescription
                    stateDescription = "$percent percent"
                    progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                    setProgress { target ->
                        latestOnValueChange.value(target.coerceIn(0f, 1f))
                        true
                    }
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        fun emit(y: Float) {
                            val inset = 10.dp.toPx()
                            val usable = (size.height - inset * 2f).coerceAtLeast(1f)
                            latestOnValueChange.value(
                                (1f - WaveformMath.fractionForX(y - inset, usable))
                                    .coerceIn(0f, 1f)
                            )
                        }
                        emit(down.position.y)
                        down.consume()
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: event.changes.firstOrNull()
                            if (change == null) break
                            emit(change.position.y)
                            val pressed = change.pressed
                            change.consume()
                            if (!pressed) break
                        }
                    }
                }
        ) {
            VerticalFaderCanvas(
                fraction = fraction,
                accentColor = accentColor,
                enabled = true,
                showCenterMark = false
            )
        }
    }
}

@Composable
private fun VerticalFaderCanvas(
    fraction: Float,
    accentColor: Color,
    enabled: Boolean,
    showCenterMark: Boolean
) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val cx = size.width / 2f
        val inset = 10.dp.toPx()
        val usableHeight = (size.height - inset * 2f).coerceAtLeast(1f)
        val grooveWidth = 8.dp.toPx()
        val grooveLeft = cx - grooveWidth / 2f
        val grooveRadius = CornerRadius(grooveWidth / 2f, grooveWidth / 2f)

        // Recessed track with a subtle rim.
        drawRoundRect(
            color = WaveSyncColors.Border.copy(alpha = 0.55f),
            topLeft = Offset(grooveLeft - 1.dp.toPx(), inset - 1.dp.toPx()),
            size = Size(grooveWidth + 2.dp.toPx(), usableHeight + 2.dp.toPx()),
            cornerRadius = CornerRadius(grooveWidth / 2f + 1.dp.toPx())
        )
        drawRoundRect(
            color = WaveSyncColors.Background,
            topLeft = Offset(grooveLeft, inset),
            size = Size(grooveWidth, usableHeight),
            cornerRadius = grooveRadius
        )

        // Active portion rises from the bottom of the travel.
        val thumbY = inset + (1f - fraction) * usableHeight
        val activeHeight = (inset + usableHeight - thumbY).coerceAtLeast(0f)
        if (enabled && activeHeight > 0f) {
            drawRoundRect(
                color = accentColor.copy(alpha = 0.85f),
                topLeft = Offset(grooveLeft, thumbY),
                size = Size(grooveWidth, activeHeight),
                cornerRadius = grooveRadius
            )
        }

        if (showCenterMark) {
            val centerY = inset + usableHeight / 2f
            drawLine(
                color = WaveSyncColors.Border,
                start = Offset(cx - 9.dp.toPx(), centerY),
                end = Offset(cx + 9.dp.toPx(), centerY),
                strokeWidth = 1.dp.toPx(),
                cap = StrokeCap.Round
            )
        }

        // Thumb.
        val thumbWidth = minOf(34.dp.toPx(), (size.width - 6.dp.toPx()).coerceAtLeast(24.dp.toPx()))
        val thumbHeight = 12.dp.toPx()
        val thumbLeft = cx - thumbWidth / 2f
        val thumbTop = (thumbY - thumbHeight / 2f)
            .coerceIn(0f, (size.height - thumbHeight).coerceAtLeast(0f))
        drawRoundRect(
            color = WaveSyncColors.Border,
            topLeft = Offset(thumbLeft, thumbTop),
            size = Size(thumbWidth, thumbHeight),
            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
        )
        val insetPx = 1.dp.toPx()
        drawRoundRect(
            color = if (enabled) WaveSyncColors.PrimaryText else WaveSyncColors.MutedText,
            topLeft = Offset(thumbLeft + insetPx, thumbTop + insetPx),
            size = Size(thumbWidth - insetPx * 2f, thumbHeight - insetPx * 2f),
            cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
        )
        drawLine(
            color = if (enabled) accentColor else WaveSyncColors.Border,
            start = Offset(cx - 6.dp.toPx(), thumbTop + thumbHeight / 2f),
            end = Offset(cx + 6.dp.toPx(), thumbTop + thumbHeight / 2f),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
}
