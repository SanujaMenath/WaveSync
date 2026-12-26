package com.wavesync.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wavesync.app.ui.theme.WaveSyncColors
import com.wavesync.app.ui.theme.tabularDigits
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Functional 3D rotary volume control drawn with Compose Canvas.
 *
 * - Dark graphite body with radial highlight, rim, inner cap and shadows.
 * - Visible rotary indicator and accent progress arc over a 270° sweep.
 * - Touch/drag angularly around the knob; tapping on the arc jumps to that
 *   value and dragging then rotates smoothly.
 * - Exposes slider semantics (progress range + setProgress) and a numeric
 *   percentage readout.
 */
@Composable
fun VolumeKnob(
    value: Float,
    onValueChange: (Float) -> Unit,
    accentColor: Color,
    contentDescription: String,
    modifier: Modifier = Modifier,
    knobSize: Dp = 72.dp,
    enabled: Boolean = true,
    showValue: Boolean = true
) {
    val latestOnValueChange = rememberUpdatedState(onValueChange)
    val latestValue = rememberUpdatedState(value)
    val fraction = value.coerceIn(0f, 1f)
    val percent = (fraction * 100f).roundToInt()
    // Never let a caller shrink the rotary knob below the 48dp touch target.
    val effectiveKnobSize = knobSize.coerceAtLeast(48.dp)

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(effectiveKnobSize)
                .semantics {
                    this.contentDescription = contentDescription
                    stateDescription = "$percent percent"
                    progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                    if (enabled) {
                        setProgress { target ->
                            latestOnValueChange.value(target.coerceIn(0f, 1f))
                            true
                        }
                    }
                }
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val centerX = size.width / 2f
                        val centerY = size.height / 2f
                        val minAbsoluteRadius = size.width * 0.10f

                        fun angleFor(position: Offset): Float = atan2(
                            position.x - centerX,
                            -(position.y - centerY)
                        )

                        var lastAngle = angleFor(down.position)
                        val downRadius = hypot(
                            down.position.x - centerX,
                            down.position.y - centerY
                        )
                        var current = if (downRadius >= minAbsoluteRadius) {
                            ((lastAngle + HALF_SWEEP_RADIANS) / FULL_SWEEP_RADIANS)
                                .coerceIn(0f, 1f)
                                .also { latestOnValueChange.value(it) }
                        } else {
                            latestValue.value.coerceIn(0f, 1f)
                        }

                        down.consume()
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            val angle = angleFor(change.position)
                            var delta = angle - lastAngle
                            if (delta > PI_FLOAT) delta -= TWO_PI_FLOAT
                            if (delta < -PI_FLOAT) delta += TWO_PI_FLOAT
                            lastAngle = angle

                            current = (current + delta / FULL_SWEEP_RADIANS)
                                .coerceIn(0f, 1f)
                            latestOnValueChange.value(current)

                            val pressed = change.pressed
                            change.consume()
                            if (!pressed) break
                        }
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val centerX = size.width / 2f
                val centerY = size.height / 2f
                val minDimension = size.minDimension
                val arcStroke = (minDimension * 0.085f)
                    .coerceIn(3.dp.toPx(), 5.dp.toPx())
                val outerRadius = minDimension / 2f - 1.dp.toPx()
                val arcRadius = (outerRadius - arcStroke / 2f).coerceAtLeast(1f)
                val bodyRadius = (arcRadius - arcStroke * 0.9f).coerceAtLeast(1f)
                val capRadius = bodyRadius * 0.44f
                val activeFraction = fraction.coerceIn(0f, 1f)

                // Outer progress arc track + accent arc.
                drawArc(
                    color = WaveSyncColors.Border.copy(alpha = 0.65f),
                    startAngle = START_ANGLE_DEGREES,
                    sweepAngle = SWEEP_DEGREES,
                    useCenter = false,
                    topLeft = Offset(centerX - arcRadius, centerY - arcRadius),
                    size = Size(arcRadius * 2f, arcRadius * 2f),
                    style = Stroke(width = arcStroke, cap = StrokeCap.Round)
                )
                if (activeFraction > 0f) {
                    drawArc(
                        color = if (enabled) accentColor else WaveSyncColors.Disabled,
                        startAngle = START_ANGLE_DEGREES,
                        sweepAngle = SWEEP_DEGREES * activeFraction,
                        useCenter = false,
                        topLeft = Offset(centerX - arcRadius, centerY - arcRadius),
                        size = Size(arcRadius * 2f, arcRadius * 2f),
                        style = Stroke(width = arcStroke, cap = StrokeCap.Round)
                    )
                }

                // Subtle drop shadow under the knob body.
                drawCircle(
                    color = WaveSyncColors.Background,
                    radius = bodyRadius,
                    center = Offset(centerX, centerY + 1.4.dp.toPx())
                )

                // Metallic/graphite body with radial highlight and darker edges.
                val highlight = lerp(
                    WaveSyncColors.Elevated,
                    WaveSyncColors.TextPrimary,
                    0.30f
                )
                val bodyBrush = Brush.radialGradient(
                    colors = listOf(
                        highlight,
                        WaveSyncColors.Elevated,
                        WaveSyncColors.Surface,
                        WaveSyncColors.Background
                    ),
                    center = Offset(
                        centerX - bodyRadius * 0.38f,
                        centerY - bodyRadius * 0.42f
                    ),
                    radius = bodyRadius * 1.55f
                )
                drawCircle(
                    brush = bodyBrush,
                    radius = bodyRadius,
                    center = Offset(centerX, centerY)
                )
                drawCircle(
                    color = WaveSyncColors.Border,
                    radius = bodyRadius,
                    center = Offset(centerX, centerY),
                    style = Stroke(width = 1.2.dp.toPx())
                )

                // Inner highlight (top-left) and inner shadow (bottom-right).
                val rimRadius = (bodyRadius - 1.6.dp.toPx()).coerceAtLeast(1f)
                drawArc(
                    color = highlight.copy(alpha = 0.55f),
                    startAngle = 200f,
                    sweepAngle = 70f,
                    useCenter = false,
                    topLeft = Offset(centerX - rimRadius, centerY - rimRadius),
                    size = Size(rimRadius * 2f, rimRadius * 2f),
                    style = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round)
                )
                val innerShadowRadius = (bodyRadius - 2.6.dp.toPx()).coerceAtLeast(1f)
                drawArc(
                    color = WaveSyncColors.Background.copy(alpha = 0.8f),
                    startAngle = 20f,
                    sweepAngle = 70f,
                    useCenter = false,
                    topLeft = Offset(
                        centerX - innerShadowRadius,
                        centerY - innerShadowRadius
                    ),
                    size = Size(innerShadowRadius * 2f, innerShadowRadius * 2f),
                    style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
                )

                // Recessed inner cap.
                val capBrush = Brush.radialGradient(
                    colors = listOf(WaveSyncColors.Surface, WaveSyncColors.Background),
                    center = Offset(
                        centerX + capRadius * 0.30f,
                        centerY + capRadius * 0.35f
                    ),
                    radius = capRadius * 1.55f
                )
                drawCircle(
                    brush = capBrush,
                    radius = capRadius,
                    center = Offset(centerX, centerY)
                )
                drawCircle(
                    color = WaveSyncColors.Border,
                    radius = capRadius,
                    center = Offset(centerX, centerY),
                    style = Stroke(width = 1.dp.toPx())
                )

                // Rotary indicator: -135° (left/bottom) to +135° (right/bottom).
                val indicatorAngle = Math.toRadians(
                    (-135.0 + activeFraction * 270.0)
                )
                val sinAngle = sin(indicatorAngle).toFloat()
                val cosAngle = cos(indicatorAngle).toFloat()
                val innerPoint = Offset(
                    centerX + sinAngle * capRadius * 0.55f,
                    centerY - cosAngle * capRadius * 0.55f
                )
                val outerPoint = Offset(
                    centerX + sinAngle * bodyRadius * 0.88f,
                    centerY - cosAngle * bodyRadius * 0.88f
                )
                drawLine(
                    color = WaveSyncColors.Background,
                    start = innerPoint,
                    end = outerPoint,
                    strokeWidth = 4.dp.toPx(),
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = if (enabled) WaveSyncColors.TextPrimary else WaveSyncColors.Disabled,
                    start = innerPoint,
                    end = outerPoint,
                    strokeWidth = 2.2.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
        }

        if (showValue) {
            Text(
                text = String.format(Locale.US, "%d%%", percent),
                style = MaterialTheme.typography.labelMedium.tabularDigits,
                color = if (enabled) accentColor else WaveSyncColors.Disabled,
                maxLines = 1,
                modifier = Modifier.padding(top = 1.dp)
            )
        }
    }
}

private const val START_ANGLE_DEGREES = 135f
private const val SWEEP_DEGREES = 270f
private const val PI_FLOAT = 3.1415927f
private const val TWO_PI_FLOAT = 6.2831855f
private const val HALF_SWEEP_RADIANS = 2.3561945f
private const val FULL_SWEEP_RADIANS = 4.712389f
