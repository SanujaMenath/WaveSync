package com.wavesync.app.ui.console

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wavesync.app.audio.MasterSpectrumState
import com.wavesync.app.audio.MixRecorder
import com.wavesync.app.audio.RecordingState
import com.wavesync.app.ui.components.ConsoleIconButton
import com.wavesync.app.ui.components.Crossfader
import com.wavesync.app.ui.components.VolumeKnob
import com.wavesync.app.ui.components.WaveIcons
import com.wavesync.app.ui.components.formatTime
import com.wavesync.app.ui.theme.WaveSyncColors
import com.wavesync.app.ui.theme.tabularDigits

@Composable
fun CentralMixer(
    crossfader: Float,
    onCrossfaderChange: (Float) -> Unit,
    masterVolume: Float,
    onMasterVolumeChange: (Float) -> Unit,
    spectrumState: MasterSpectrumState,
    limiterActive: Boolean,
    recorder: MixRecorder,
    onStartRecording: () -> Unit,
    onPauseRecording: () -> Unit,
    onResumeRecording: () -> Unit,
    onStopRecording: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val shape = RoundedCornerShape(14.dp)
    BoxWithConstraints(
        modifier = modifier
            .clip(shape)
            .background(WaveSyncColors.Surface)
            .border(1.dp, WaveSyncColors.Border, shape)
    ) {
        val dense = compact || maxHeight < 320.dp || maxWidth < 170.dp
        val hPad = if (dense) 6.dp else 10.dp
        val vPad = if (dense) 6.dp else 8.dp
        val gap = if (dense) 4.dp else 6.dp
        val knobSize = if (dense) 48.dp else 58.dp
        // Recording transport always keeps the 48dp minimum touch target.
        val recordButtonSize = 48.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = hPad, vertical = vPad),
            verticalArrangement = Arrangement.spacedBy(gap)
        ) {
            // Header + limiter status.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "MIXER",
                    style = MaterialTheme.typography.titleSmall,
                    color = WaveSyncColors.TextPrimary
                )
                LimiterIndicator(limiterActive)
            }

            // Master rotary knob + live output spectrum share the flexible
            // middle row so the full console fits short landscape screens.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (dense) 4.dp else 8.dp)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "MASTER",
                        style = MaterialTheme.typography.labelSmall,
                        color = WaveSyncColors.TextSecondary,
                        maxLines = 1
                    )
                    VolumeKnob(
                        value = masterVolume,
                        onValueChange = onMasterVolumeChange,
                        accentColor = WaveSyncColors.TextPrimary,
                        contentDescription = "Master volume",
                        knobSize = knobSize
                    )
                }

                SpectrumView(
                    state = spectrumState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
            }

            // Prominent draggable crossfader with A/B labels.
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "A",
                        style = MaterialTheme.typography.labelMedium,
                        color = WaveSyncColors.DeckA
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = "CROSSFADER",
                        style = MaterialTheme.typography.labelSmall,
                        color = WaveSyncColors.TextSecondary,
                        maxLines = 1
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = "B",
                        style = MaterialTheme.typography.labelMedium,
                        color = WaveSyncColors.DeckB
                    )
                }
                Crossfader(
                    value = crossfader,
                    onValueChange = onCrossfaderChange,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            RecordingSection(
                recorder = recorder,
                onStart = onStartRecording,
                onPause = onPauseRecording,
                onResume = onResumeRecording,
                onStop = onStopRecording,
                compact = dense,
                buttonSize = recordButtonSize
            )
        }
    }
}

@Composable
private fun LimiterIndicator(active: Boolean) {
    val shape = RoundedCornerShape(6.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(WaveSyncColors.Elevated)
            .border(
                1.dp,
                if (active) {
                    WaveSyncColors.WarmLevel.copy(alpha = 0.7f)
                } else {
                    WaveSyncColors.Border
                },
                shape
            )
            .semantics {
                contentDescription = "Limiter"
                stateDescription = if (active) "Active" else "Idle"
            }
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(5.dp)
                .clip(CircleShape)
                .background(if (active) WaveSyncColors.WarmLevel else WaveSyncColors.MutedText)
        )
        Text(
            text = "LIMITER",
            style = MaterialTheme.typography.labelSmall.tabularDigits,
            color = if (active) WaveSyncColors.WarmLevel else WaveSyncColors.MutedText,
            maxLines = 1
        )
    }
}

@Composable
private fun RecordingSection(
    recorder: MixRecorder,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    compact: Boolean,
    buttonSize: Dp
) {
    val recState = recorder.state
    val statusColor: Color
    val statusLabel: String
    when (recState) {
        RecordingState.RECORDING -> {
            statusColor = WaveSyncColors.Recording
            statusLabel = "REC"
        }
        RecordingState.PAUSED -> {
            statusColor = WaveSyncColors.MutedText
            statusLabel = "PAUSED"
        }
        RecordingState.PREPARING -> {
            statusColor = WaveSyncColors.MutedText
            statusLabel = "PREPARING"
        }
        RecordingState.FINALIZING -> {
            statusColor = WaveSyncColors.MutedText
            statusLabel = "SAVING"
        }
        RecordingState.ERROR -> {
            statusColor = WaveSyncColors.Recording
            statusLabel = "ERROR"
        }
        RecordingState.IDLE -> {
            statusColor = WaveSyncColors.MutedText
            statusLabel = "READY"
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 4.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(WaveSyncColors.Border)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(statusColor)
            )
            Text(
                text = statusLabel,
                style = MaterialTheme.typography.labelSmall,
                color = statusColor,
                maxLines = 1
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = formatTime(recorder.durationMs),
                style = MaterialTheme.typography.labelMedium.tabularDigits,
                color = if (recState == RecordingState.IDLE) {
                    WaveSyncColors.MutedText
                } else {
                    WaveSyncColors.PrimaryText
                },
                maxLines = 1
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val iconSize = 20.dp
            val canRecord = recState == RecordingState.IDLE ||
                recState == RecordingState.ERROR
            ConsoleIconButton(
                icon = WaveIcons.Record,
                contentDescription = "Start recording",
                onClick = onStart,
                enabled = canRecord,
                iconTint = WaveSyncColors.Recording,
                containerColor = if (canRecord) {
                    WaveSyncColors.Recording.copy(alpha = 0.14f)
                } else {
                    WaveSyncColors.Elevated
                },
                borderColor = if (canRecord) {
                    WaveSyncColors.Recording.copy(alpha = 0.65f)
                } else {
                    WaveSyncColors.Border
                },
                buttonSize = buttonSize,
                iconSize = iconSize
            )

            val isPaused = recState == RecordingState.PAUSED
            val canPauseOrResume = recState == RecordingState.RECORDING || isPaused
            ConsoleIconButton(
                icon = if (isPaused) WaveIcons.Play else WaveIcons.Pause,
                contentDescription = if (isPaused) "Resume recording" else "Pause recording",
                onClick = if (isPaused) onResume else onPause,
                enabled = canPauseOrResume,
                iconTint = WaveSyncColors.PrimaryText,
                containerColor = if (canPauseOrResume) {
                    WaveSyncColors.Elevated
                } else {
                    WaveSyncColors.Surface
                },
                borderColor = WaveSyncColors.Border,
                buttonSize = buttonSize,
                iconSize = iconSize
            )

            val canStop = recState == RecordingState.RECORDING ||
                recState == RecordingState.PAUSED ||
                recState == RecordingState.PREPARING
            ConsoleIconButton(
                icon = WaveIcons.Stop,
                contentDescription = "Stop recording",
                onClick = onStop,
                enabled = canStop,
                iconTint = WaveSyncColors.Recording,
                containerColor = WaveSyncColors.Elevated,
                borderColor = if (canStop) {
                    WaveSyncColors.Recording.copy(alpha = 0.5f)
                } else {
                    WaveSyncColors.Border
                },
                buttonSize = buttonSize,
                iconSize = 18.dp
            )
        }

        val message = recorder.errorMessage ?: if (recorder.droppedFrames > 0L) {
            "Dropped ${recorder.droppedFrames} frames"
        } else {
            null
        }
        if (message != null) {
            Text(
                text = message,
                style = MaterialTheme.typography.labelSmall,
                color = if (recorder.errorMessage != null) {
                    WaveSyncColors.Recording
                } else {
                    WaveSyncColors.MutedText
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
