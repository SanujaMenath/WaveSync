package com.wavesync.app.ui.console

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wavesync.app.audio.DeckController
import com.wavesync.app.audio.EqBandSpec
import com.wavesync.app.audio.EqBands
import com.wavesync.app.audio.EqPreset
import com.wavesync.app.audio.EqPresetError
import com.wavesync.app.audio.EqPresetResult
import com.wavesync.app.audio.EqPresets
import com.wavesync.app.audio.EqResponseCurve
import com.wavesync.app.audio.EqSettings
import com.wavesync.app.ui.components.ConsoleChip
import com.wavesync.app.ui.components.VerticalEqFader
import com.wavesync.app.ui.theme.WaveSyncColors
import com.wavesync.app.ui.theme.WaveSyncDimens
import com.wavesync.app.ui.theme.tabularDigits
import kotlin.math.log10

/**
 * Five-band parametric EQ UI for one deck. All state and custom preset
 * persistence live on [DeckController] / DeckEqState, so Deck A and Deck B
 * stay independent and never duplicate storage logic.
 */
@Composable
fun DeckEqPanel(
    deck: DeckController,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    var saveDialogOpen by remember { mutableStateOf(false) }
    var manageDialogOpen by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<EqPreset?>(null) }
    var nameInput by remember { mutableStateOf("") }
    var nameError by remember { mutableStateOf<EqPresetError?>(null) }
    var manageError by remember { mutableStateOf<EqPresetError?>(null) }

    val onSave = {
        nameInput = ""
        nameError = null
        saveDialogOpen = true
    }
    val onManage = {
        manageError = null
        manageDialogOpen = true
    }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val panelWidth = maxWidth
        if (panelWidth >= 720.dp) {
            // Wide landscape: curve + presets on the left, five full-size
            // faders on the right so all controls fit without scrolling.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    EqPanelHeader(deck.eqActivePresetName, accentColor)
                    EqResponseCanvas(
                        gainsDb = deck.eqGainsDb,
                        accentColor = accentColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    )
                    EqPresetControls(deck, accentColor, onSave, onManage)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    EqBands.SPECS.forEach { spec ->
                        EqBandColumn(deck, spec, accentColor)
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                EqPanelHeader(deck.eqActivePresetName, accentColor)
                EqResponseCanvas(
                    gainsDb = deck.eqGainsDb,
                    accentColor = accentColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                )
                EqFaderRow(deck, accentColor, fitWidth = panelWidth >= 510.dp)
                EqPresetControls(deck, accentColor, onSave, onManage)
            }
        }
    }

    if (saveDialogOpen) {
        EqPresetNameDialog(
            title = "Save Custom Preset",
            confirmLabel = "SAVE",
            input = nameInput,
            error = nameError,
            onInputChange = {
                nameInput = it
                nameError = null
            },
            onConfirm = {
                when (val result = deck.saveEqCustomPreset(nameInput)) {
                    is EqPresetResult.Success -> {
                        saveDialogOpen = false
                        nameInput = ""
                        nameError = null
                    }
                    is EqPresetResult.Error -> nameError = result.reason
                }
            },
            onDismiss = { saveDialogOpen = false }
        )
    }

    val renaming = renameTarget
    if (renaming != null) {
        EqPresetNameDialog(
            title = "Rename Preset",
            confirmLabel = "RENAME",
            input = nameInput,
            error = nameError,
            onInputChange = {
                nameInput = it
                nameError = null
            },
            onConfirm = {
                when (val result = deck.renameEqCustomPreset(renaming.id, nameInput)) {
                    is EqPresetResult.Success -> {
                        renameTarget = null
                        nameInput = ""
                        nameError = null
                    }
                    is EqPresetResult.Error -> nameError = result.reason
                }
            },
            onDismiss = { renameTarget = null }
        )
    }

    if (manageDialogOpen) {
        EqCustomPresetsDialog(
            deck = deck,
            accentColor = accentColor,
            error = manageError,
            onRename = { preset ->
                renameTarget = preset
                nameInput = preset.name
                nameError = null
                manageDialogOpen = false
            },
            onDelete = { preset ->
                val result = deck.deleteEqCustomPreset(preset.id)
                manageError = when (result) {
                    is EqPresetResult.Success -> null
                    is EqPresetResult.Error -> result.reason
                }
            },
            onDismiss = { manageDialogOpen = false }
        )
    }
}

@Composable
private fun EqPanelHeader(
    activePresetName: String,
    accentColor: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(accentColor)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = "5-BAND EQ",
            style = MaterialTheme.typography.titleSmall,
            color = WaveSyncColors.TextPrimary,
            maxLines = 1
        )
        Spacer(modifier = Modifier.weight(1f))
        Text(
            text = activePresetName,
            style = MaterialTheme.typography.labelSmall.tabularDigits,
            color = accentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = "±12 dB",
            style = MaterialTheme.typography.labelSmall,
            color = WaveSyncColors.TextSecondary,
            maxLines = 1
        )
    }
}

@Composable
private fun EqResponseCanvas(
    gainsDb: List<Float>,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val response = remember(gainsDb) { EqResponseCurve.combinedResponseDb(gainsDb) }
    val shape = RoundedCornerShape(8.dp)
    val minLogFreq = log10(EqResponseCurve.MIN_FREQ_HZ)
    val logFreqSpan = log10(EqResponseCurve.MAX_FREQ_HZ) - minLogFreq

    Box(
        modifier = modifier
            .clip(shape)
            .background(WaveSyncColors.Elevated)
            .border(1.dp, WaveSyncColors.Border, shape)
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .semantics {
                    contentDescription = "Combined five-band EQ frequency response curve"
                }
        ) {
            val width = size.width
            val height = size.height

            fun xForFrequency(freqHz: Float): Float {
                val t = (log10(freqHz.toDouble().coerceAtLeast(1.0)) - minLogFreq) / logFreqSpan
                return (t.coerceIn(0.0, 1.0) * width).toFloat()
            }

            fun yForDb(db: Float): Float {
                return height * (0.5f - db.coerceIn(-12f, 12f) / 24f)
            }

            val zeroY = yForDb(0f)
            for (db in listOf(12f, 6f, 0f, -6f, -12f)) {
                val y = yForDb(db)
                drawLine(
                    color = if (db == 0f) {
                        WaveSyncColors.Border.copy(alpha = 0.95f)
                    } else {
                        WaveSyncColors.Border.copy(alpha = 0.45f)
                    },
                    start = Offset(0f, y),
                    end = Offset(width, y),
                    strokeWidth = if (db == 0f) 1.2.dp.toPx() else 1.dp.toPx()
                )
            }
            for (spec in EqBands.SPECS) {
                val x = xForFrequency(spec.frequencyHz)
                drawLine(
                    color = WaveSyncColors.Border.copy(alpha = 0.35f),
                    start = Offset(x, 0f),
                    end = Offset(x, height),
                    strokeWidth = 1.dp.toPx()
                )
            }

            val frequencies = EqResponseCurve.FREQUENCIES_HZ
            val curvePath = Path()
            response.forEachIndexed { index, db ->
                val x = xForFrequency(frequencies[index])
                val y = yForDb(db)
                if (index == 0) curvePath.moveTo(x, y) else curvePath.lineTo(x, y)
            }
            val fillPath = Path().apply {
                addPath(curvePath)
                lineTo(width, zeroY)
                lineTo(0f, zeroY)
                close()
            }
            drawPath(fillPath, accentColor.copy(alpha = 0.18f))
            drawPath(
                curvePath,
                accentColor,
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
            )
            for (spec in EqBands.SPECS) {
                val db = EqResponseCurve.combinedMagnitudeDb(
                    gainsDb,
                    spec.frequencyHz.toDouble()
                )
                drawCircle(
                    color = accentColor,
                    radius = 2.5.dp.toPx(),
                    center = Offset(xForFrequency(spec.frequencyHz), yForDb(db))
                )
            }
        }
    }
}

@Composable
private fun EqFaderRow(
    deck: DeckController,
    accentColor: Color,
    fitWidth: Boolean
) {
    val rowModifier = if (fitWidth) {
        Modifier.fillMaxWidth()
    } else {
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
    }
    Row(
        modifier = rowModifier,
        horizontalArrangement = if (fitWidth) {
            Arrangement.SpaceEvenly
        } else {
            Arrangement.spacedBy(4.dp)
        },
        verticalAlignment = Alignment.Top
    ) {
        EqBands.SPECS.forEach { spec ->
            EqBandColumn(deck, spec, accentColor)
        }
    }
}

@Composable
private fun EqBandColumn(
    deck: DeckController,
    spec: EqBandSpec,
    accentColor: Color
) {
    val gainDb = deck.eqGainsDb[spec.index]
    Column(
        modifier = Modifier.width(98.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        VerticalEqFader(
            label = spec.label,
            frequencyLabel = spec.frequencyLabel,
            valueDb = gainDb,
            onValueChange = { deck.updateEqBand(spec.index, it) },
            onDoubleTap = { deck.resetEqBand(spec.index) },
            accentColor = accentColor,
            faderWidth = WaveSyncDimens.MinTouchTarget,
            faderHeight = 72.dp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            EqStepButton(
                label = "−",
                description = "Decrease ${spec.label} EQ by 0.1 dB",
                enabled = gainDb > EqSettings.MIN_GAIN_DB,
                accentColor = accentColor,
                onClick = { deck.updateEqBand(spec.index, gainDb - EqSettings.GAIN_SNAP_DB) }
            )
            EqStepButton(
                label = "+",
                description = "Increase ${spec.label} EQ by 0.1 dB",
                enabled = gainDb < EqSettings.MAX_GAIN_DB,
                accentColor = accentColor,
                onClick = { deck.updateEqBand(spec.index, gainDb + EqSettings.GAIN_SNAP_DB) }
            )
        }
    }
}

@Composable
private fun EqStepButton(
    label: String,
    description: String,
    enabled: Boolean,
    accentColor: Color,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .size(WaveSyncDimens.MinTouchTarget)
            .clip(shape)
            .background(WaveSyncColors.Elevated)
            .border(1.dp, WaveSyncColors.Border, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            color = if (enabled) accentColor else WaveSyncColors.Disabled,
            maxLines = 1
        )
    }
}

@Composable
private fun EqPresetControls(
    deck: DeckController,
    accentColor: Color,
    onSave: () -> Unit,
    onManage: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "PRESETS",
            style = MaterialTheme.typography.labelSmall,
            color = WaveSyncColors.TextSecondary,
            maxLines = 1
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            for (preset in EqPresets.BUILT_IN_PRESETS) {
                ConsoleChip(
                    label = preset.name,
                    selected = deck.eqActivePresetId == preset.id,
                    onClick = { deck.selectEqPreset(preset.id) },
                    accentColor = accentColor
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ConsoleChip(
                label = "SAVE",
                selected = false,
                onClick = onSave,
                accentColor = accentColor
            )
            ConsoleChip(
                label = "MANAGE",
                selected = false,
                onClick = onManage,
                accentColor = accentColor
            )
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                for (preset in deck.eqCustomPresets) {
                    ConsoleChip(
                        label = preset.name,
                        selected = deck.eqActivePresetId == preset.id,
                        onClick = { deck.selectEqPreset(preset.id) },
                        accentColor = accentColor
                    )
                }
            }
        }
    }
}

@Composable
private fun EqPresetNameDialog(
    title: String,
    confirmLabel: String,
    input: String,
    error: EqPresetError?,
    onInputChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = onInputChange,
                    singleLine = true,
                    label = { Text(text = "Preset name") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth()
                )
                if (error != null) {
                    Text(
                        text = error.message(),
                        style = MaterialTheme.typography.labelSmall,
                        color = WaveSyncColors.Recording
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.heightIn(min = WaveSyncDimens.MinTouchTarget)
            ) {
                Text(text = confirmLabel)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = WaveSyncDimens.MinTouchTarget)
            ) {
                Text(text = "CANCEL")
            }
        }
    )
}

@Composable
private fun EqCustomPresetsDialog(
    deck: DeckController,
    accentColor: Color,
    error: EqPresetError?,
    onRename: (EqPreset) -> Unit,
    onDelete: (EqPreset) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = "Custom Presets") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (deck.eqCustomPresets.isEmpty()) {
                    Text(
                        text = "No custom presets saved for this deck.",
                        style = MaterialTheme.typography.bodySmall,
                        color = WaveSyncColors.TextSecondary
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        for (preset in deck.eqCustomPresets) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = preset.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (deck.eqActivePresetId == preset.id) {
                                        accentColor
                                    } else {
                                        WaveSyncColors.TextPrimary
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = { onRename(preset) },
                                    modifier = Modifier.heightIn(min = WaveSyncDimens.MinTouchTarget)
                                ) {
                                    Text(text = "RENAME")
                                }
                                TextButton(
                                    onClick = { onDelete(preset) },
                                    modifier = Modifier.heightIn(min = WaveSyncDimens.MinTouchTarget)
                                ) {
                                    Text(
                                        text = "DELETE",
                                        color = WaveSyncColors.Recording
                                    )
                                }
                            }
                        }
                    }
                }
                if (error != null) {
                    Text(
                        text = error.message(),
                        style = MaterialTheme.typography.labelSmall,
                        color = WaveSyncColors.Recording
                    )
                }
                Text(
                    text = "Built-in presets cannot be renamed or deleted.",
                    style = MaterialTheme.typography.labelSmall,
                    color = WaveSyncColors.TextSecondary
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = WaveSyncDimens.MinTouchTarget)
            ) {
                Text(text = "DONE")
            }
        }
    )
}

private fun EqPresetError.message(): String = when (this) {
    EqPresetError.INVALID_NAME -> "Use 1–32 characters without control characters"
    EqPresetError.DUPLICATE_NAME -> "A preset with that name already exists"
    EqPresetError.NOT_FOUND -> "Preset not found"
    EqPresetError.BUILT_IN_PROTECTED -> "Built-in presets cannot be changed"
    EqPresetError.LIMIT_REACHED ->
        "Maximum ${EqSettings.MAX_CUSTOM_PRESETS} custom presets per deck"
}
