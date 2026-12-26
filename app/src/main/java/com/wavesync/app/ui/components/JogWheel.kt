package com.wavesync.app.ui.components

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.wavesync.app.audio.JogMath
import com.wavesync.app.ui.theme.WaveSyncColors
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Circular deck jog-wheel visual with rate-aware rotation and multi-touch
 * gesture handling.
 *
 * At 33 1/3 RPM one physical turn is 1.8 s of source audio. While playing,
 * dragging nudges the deck's temporary playback rate based on angular
 * velocity (release returns to the normal tempo). While paused, dragging
 * scrubs/seeks by 5 ms per degree with coalesced exact seeks. Each instance
 * owns its own pointer gesture state so Deck A and Deck B can be manipulated
 * simultaneously with independent fingers.
 */
@Composable
fun JogWheel(
    accentColor: Color,
    deckInitial: String,
    progress: Float,
    modifier: Modifier = Modifier,
    rotationDegrees: Float = 0f,
    available: Boolean = false,
    contentDescription: String = "Jog wheel",
    interactive: Boolean = false,
    playing: Boolean = false,
    onScrubStart: () -> Unit = {},
    onScrubDelta: (Float) -> Unit = {},
    onScrubEnd: () -> Unit = {},
    onBendChange: (Float) -> Unit = {},
    onBendEnd: () -> Unit = {}
) {
    val clampedProgress = progress.coerceIn(0f, 1f)
    val currentOnScrubStart = rememberUpdatedState(onScrubStart)
    val currentOnScrubDelta = rememberUpdatedState(onScrubDelta)
    val currentOnScrubEnd = rememberUpdatedState(onScrubEnd)
    val currentOnBendChange = rememberUpdatedState(onBendChange)
    val currentOnBendEnd = rememberUpdatedState(onBendEnd)

    Box(
        modifier = modifier
            .clip(CircleShape)
            .semantics {
                this.contentDescription = contentDescription
                stateDescription = when {
                    !available -> "No track loaded"
                    interactive && playing -> "Playing, drag to nudge playback speed"
                    interactive -> "Paused, drag to scrub"
                    else -> "Ready"
                }
            }
            .pointerInput(interactive, playing) {
                if (!interactive) return@pointerInput
                var lastMoveUptime = 0L
                var bendActive = false

                coroutineScope {
                    val bendReleaseWatcher = launch {
                        while (isActive) {
                            delay(40L)
                            if (bendActive &&
                                SystemClock.uptimeMillis() - lastMoveUptime > 80L
                            ) {
                                bendActive = false
                                currentOnBendChange.value(0f)
                            }
                        }
                    }

                    try {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val pointerId = down.id
                            val cx = size.width / 2f
                            val cy = size.height / 2f
                            fun angleOf(x: Float, y: Float): Float {
                                return Math.toDegrees(
                                    atan2((y - cy).toDouble(), (x - cx).toDouble())
                                ).toFloat()
                            }

                            var lastAngle = angleOf(down.position.x, down.position.y)
                            var lastTime = down.uptimeMillis
                            var totalAngleDelta = 0f
                            var scrubStarted = false

                            if (!playing) {
                                scrubStarted = true
                                currentOnScrubStart.value()
                            }
                            down.consume()

                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull {
                                        it.id == pointerId
                                    } ?: break
                                    val newAngle = angleOf(
                                        change.position.x,
                                        change.position.y
                                    )
                                    var delta = newAngle - lastAngle
                                    while (delta > 180f) delta -= 360f
                                    while (delta < -180f) delta += 360f
                                    lastAngle = newAngle

                                    val now = change.uptimeMillis
                                    val dtMs = (now - lastTime).coerceAtLeast(1L)
                                    lastTime = now

                                    if (playing) {
                                        if (abs(delta) >= 0.02f) {
                                            val degPerSec = delta * 1000f / dtMs
                                            lastMoveUptime = SystemClock.uptimeMillis()
                                            bendActive = true
                                            currentOnBendChange.value(
                                                JogMath.bendForAngularVelocity(degPerSec)
                                            )
                                        }
                                    } else {
                                        totalAngleDelta += delta
                                        currentOnScrubDelta.value(totalAngleDelta)
                                    }

                                    val pressed = change.pressed
                                    change.consume()
                                    if (!pressed) break
                                }
                            } finally {
                                if (playing) {
                                    if (bendActive) {
                                        bendActive = false
                                        currentOnBendChange.value(0f)
                                    }
                                    currentOnBendEnd.value()
                                } else if (scrubStarted) {
                                    currentOnScrubEnd.value()
                                }
                            }
                        }
                    } finally {
                        bendReleaseWatcher.cancel()
                        if (bendActive) {
                            bendActive = false
                            currentOnBendChange.value(0f)
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val outerRadius = (size.minDimension / 2f - 1.dp.toPx()).coerceAtLeast(1f)
            val rimStroke = 1.5.dp.toPx()
            val arcStroke = 2.5.dp.toPx()
            val arcRadius = (outerRadius - arcStroke / 2f).coerceAtLeast(1f)

            // Recessed background disc.
            drawCircle(
                color = WaveSyncColors.Background,
                radius = outerRadius,
                center = center
            )

            // Platter dish with a restrained neutral radial falloff.
            val platterRadius = outerRadius * 0.80f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        WaveSyncColors.Elevated,
                        WaveSyncColors.Panel,
                        WaveSyncColors.Background
                    ),
                    center = Offset(center.x - outerRadius * 0.18f, center.y - outerRadius * 0.22f),
                    radius = platterRadius * 1.35f
                ),
                radius = platterRadius,
                center = center
            )
            drawCircle(
                color = WaveSyncColors.Border,
                radius = outerRadius,
                center = center,
                style = Stroke(width = rimStroke)
            )
            drawCircle(
                color = WaveSyncColors.Border.copy(alpha = 0.85f),
                radius = platterRadius,
                center = center,
                style = Stroke(width = 1.dp.toPx())
            )

            // Track progress around the deck-colored bezel.
            if (clampedProgress > 0f) {
                drawArc(
                    color = accentColor.copy(alpha = if (available) 1f else 0.85f),
                    startAngle = -90f,
                    sweepAngle = 360f * clampedProgress,
                    useCenter = false,
                    topLeft = Offset(center.x - arcRadius, center.y - arcRadius),
                    size = Size(arcRadius * 2f, arcRadius * 2f),
                    style = Stroke(width = arcStroke, cap = StrokeCap.Round)
                )
            }

            // Platter grooves.
            val grooveRadii = listOf(0.70f, 0.58f, 0.46f)
            for (scale in grooveRadii) {
                drawCircle(
                    color = WaveSyncColors.Border.copy(alpha = 0.55f),
                    radius = platterRadius * scale,
                    center = center,
                    style = Stroke(width = 1.dp.toPx())
                )
            }

            // Fine ticks just inside the outer bezel.
            val tickOuter = outerRadius * 0.94f
            val tickInner = outerRadius * 0.88f
            val tickCount = 24
            for (index in 0 until tickCount) {
                val radians = Math.toRadians((index * 360.0 / tickCount))
                val dx = sin(radians).toFloat()
                val dy = -cos(radians).toFloat()
                drawLine(
                    color = WaveSyncColors.Border.copy(alpha = 0.8f),
                    start = Offset(center.x + dx * tickInner, center.y + dy * tickInner),
                    end = Offset(center.x + dx * tickOuter, center.y + dy * tickOuter),
                    strokeWidth = 1.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }

            // Marker at 12 o'clock, rotated by the supplied angle.
            val markerRadians = Math.toRadians(rotationDegrees.toDouble())
            val markerDx = sin(markerRadians).toFloat()
            val markerDy = -cos(markerRadians).toFloat()
            val markerInner = outerRadius * 0.34f
            val markerOuter = outerRadius * 0.62f
            drawLine(
                color = accentColor,
                start = Offset(center.x + markerDx * markerInner, center.y + markerDy * markerInner),
                end = Offset(center.x + markerDx * markerOuter, center.y + markerDy * markerOuter),
                strokeWidth = 2.5.dp.toPx(),
                cap = StrokeCap.Round
            )
            drawCircle(
                color = accentColor,
                radius = 2.6.dp.toPx(),
                center = Offset(
                    center.x + markerDx * (markerOuter + 2.dp.toPx()),
                    center.y + markerDy * (markerOuter + 2.dp.toPx())
                )
            )

            // Center cap.
            drawCircle(
                color = WaveSyncColors.Panel,
                radius = outerRadius * 0.27f,
                center = center
            )
            drawCircle(
                color = WaveSyncColors.Border,
                radius = outerRadius * 0.27f,
                center = center,
                style = Stroke(width = 1.dp.toPx())
            )
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = deckInitial,
                style = MaterialTheme.typography.titleMedium,
                color = accentColor
            )
            Text(
                text = "JOG",
                style = MaterialTheme.typography.labelSmall,
                color = WaveSyncColors.MutedText
            )
        }
    }
}
