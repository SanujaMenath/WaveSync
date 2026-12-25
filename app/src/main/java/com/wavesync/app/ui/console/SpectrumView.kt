package com.wavesync.app.ui.console

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.wavesync.app.audio.MasterSpectrumState
import com.wavesync.app.ui.theme.WaveSyncColors

/**
 * Live mixed-output frequency spectrum. The 28 log-spaced bars and peak
 * indicators read the latest [MasterSpectrumState.frame] inside the Canvas
 * draw phase, so 30 Hz analyzer updates only invalidate drawing.
 */
@Composable
fun SpectrumView(
    state: MasterSpectrumState,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        val shape = RoundedCornerShape(6.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(shape)
                .background(WaveSyncColors.Background)
                .border(1.dp, WaveSyncColors.Border, shape)
                .semantics {
                    contentDescription = "Live output frequency spectrum"
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val frame = state.frame
                val bands = frame.bands
                val peaks = frame.peaks
                val count = bands.size.coerceAtLeast(1)

                val padHorizontal = 3.dp.toPx()
                val padTop = 4.dp.toPx()
                val padBottom = 2.dp.toPx()
                val plotWidth = (size.width - padHorizontal * 2f).coerceAtLeast(1f)
                val plotHeight = (size.height - padTop - padBottom).coerceAtLeast(1f)

                // Subtle horizontal level guides.
                for (step in 1..3) {
                    val y = padTop + plotHeight * (step / 4f)
                    drawLine(
                        color = WaveSyncColors.SpectrumGrid,
                        start = Offset(padHorizontal, y),
                        end = Offset(padHorizontal + plotWidth, y),
                        strokeWidth = 1f
                    )
                }

                // Bass / mid / treble region separators.
                val dividerColor = WaveSyncColors.SpectrumGrid.copy(alpha = 0.4f)
                for (region in 1..2) {
                    val x = padHorizontal + plotWidth * (region / 3f)
                    drawLine(
                        color = dividerColor,
                        start = Offset(x, padTop),
                        end = Offset(x, padTop + plotHeight),
                        strokeWidth = 1f
                    )
                }

                val slot = plotWidth / count
                val barWidth = (slot * 0.62f)
                    .coerceAtLeast(1.dp.toPx())
                    .coerceAtMost(slot)
                val barRadius = CornerRadius(
                    minOf(barWidth / 2f, 1.5.dp.toPx())
                )
                val minBarHeight = 1.dp.toPx()
                val capHeight = 1.5.dp.toPx()
                val hotThreshold = 0.82f

                for (i in 0 until count) {
                    val value = bands.getOrElse(i) { 0f }.coerceIn(0f, 1f)
                    val peak = peaks.getOrElse(i) { 0f }.coerceIn(0f, 1f)
                    val region = i * 3 / count
                    val isTreble = region == 2
                    val isHot = value >= hotThreshold || peak >= 0.86f

                    val barColor = when {
                        isHot && isTreble -> WaveSyncColors.SpectrumWarm
                        region == 0 -> WaveSyncColors.SpectrumBass
                        region == 1 -> WaveSyncColors.SpectrumMid
                        else -> WaveSyncColors.SpectrumBass
                    }
                    val left = padHorizontal + i * slot + (slot - barWidth) / 2f

                    val rawHeight = plotHeight * value
                    if (rawHeight > 0.01f) {
                        val barHeight = rawHeight.coerceAtLeast(minBarHeight)
                        drawRoundRect(
                            color = barColor,
                            topLeft = Offset(left, padTop + plotHeight - barHeight),
                            size = Size(barWidth, barHeight),
                            cornerRadius = barRadius
                        )
                    }

                    if (peak > 0.015f) {
                        val capTop = (
                            padTop + plotHeight - peak * plotHeight - capHeight / 2f
                            ).coerceIn(padTop, padTop + plotHeight - capHeight)
                        drawRoundRect(
                            color = if (peak >= hotThreshold) {
                                WaveSyncColors.SpectrumWarm
                            } else {
                                WaveSyncColors.SpectrumPeak
                            },
                            topLeft = Offset(left, capTop),
                            size = Size(barWidth, capHeight),
                            cornerRadius = CornerRadius(capHeight / 2f)
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "BASS",
                style = MaterialTheme.typography.labelSmall,
                color = WaveSyncColors.SpectrumBass,
                maxLines = 1
            )
            Text(
                text = "MID",
                style = MaterialTheme.typography.labelSmall,
                color = WaveSyncColors.SpectrumMid,
                maxLines = 1
            )
            Text(
                text = "TREBLE",
                style = MaterialTheme.typography.labelSmall,
                color = WaveSyncColors.SpectrumWarm,
                maxLines = 1
            )
        }
    }
}
