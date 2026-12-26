package com.wavesync.app.ui.console

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wavesync.app.audio.DeckController
import com.wavesync.app.audio.EffectParams
import com.wavesync.app.ui.components.ConsoleChip
import com.wavesync.app.ui.components.ConsoleIconButton
import com.wavesync.app.ui.components.VerticalEqFader
import com.wavesync.app.ui.components.WaveIcons
import com.wavesync.app.ui.components.WaveSlider
import com.wavesync.app.ui.theme.WaveSyncColors
import com.wavesync.app.ui.theme.tabularDigits
import java.util.Locale

/**
 * EQ & effects panel for one deck. Rendered as an in-tree overlay above the
 * console on the opaque [WaveSyncColors.Panel] surface with
 * [WaveSyncColors.Border] borders, so no console content or transparency
 * bleeds through. Values live on each deck's controller, so settings persist
 * across open/close and Decks A/B stay independent.
 */
@Composable
fun DeckEffectsOverlay(
    deck: DeckController,
    accentColor: Color,
    isDeckA: Boolean,
    onDismiss: () -> Unit
) {
    val panelShape = RoundedCornerShape(16.dp)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(WaveSyncColors.Scrim)
            .pointerInput(Unit) {
                detectTapGestures { onDismiss() }
            }
            .padding(6.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(panelShape)
                .background(WaveSyncColors.Surface)
                .border(1.dp, WaveSyncColors.Border, panelShape)
                .pointerInput(Unit) {
                    // Consume taps inside the opaque panel.
                    detectTapGestures { }
                }
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                EffectsPanelHeader(
                    isDeckA = isDeckA,
                    accentColor = accentColor,
                    onResetEq = { deck.resetEq() },
                    onResetFx = { deck.resetEffects() },
                    onDismiss = onDismiss
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(WaveSyncColors.Border)
                )

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    val fiveColumns = maxWidth >= 720.dp
                    val fourColumns = maxWidth >= 540.dp
                    val twoColumns = maxWidth >= 400.dp

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 8.dp, vertical = 8.dp)
                    ) {
                        when {
                            fiveColumns -> Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    EqSection(deck, accentColor)
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    FilterSection(deck, accentColor)
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    EchoSection(deck, accentColor)
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    ReverbSection(deck, accentColor)
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    FlangerSection(deck, accentColor)
                                }
                            }

                            fourColumns -> Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    EqSection(deck, accentColor)
                                    FilterSection(deck, accentColor)
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    EchoSection(deck, accentColor)
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    ReverbSection(deck, accentColor)
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    FlangerSection(deck, accentColor)
                                }
                            }

                            twoColumns -> Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    EqSection(deck, accentColor)
                                    FilterSection(deck, accentColor)
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    EchoSection(deck, accentColor)
                                    ReverbSection(deck, accentColor)
                                    FlangerSection(deck, accentColor)
                                }
                            }

                            else -> Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                EqSection(deck, accentColor)
                                FilterSection(deck, accentColor)
                                EchoSection(deck, accentColor)
                                ReverbSection(deck, accentColor)
                                FlangerSection(deck, accentColor)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EffectsPanelHeader(
    isDeckA: Boolean,
    accentColor: Color,
    onResetEq: () -> Unit,
    onResetFx: () -> Unit,
    onDismiss: () -> Unit
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 8.dp, top = 4.dp, bottom = 4.dp)
    ) {
        val narrow = maxWidth < 440.dp
        if (narrow) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DeckBadge(isDeckA, accentColor)
                    PanelTitle(isDeckA, accentColor, Modifier.weight(1f))
                    CloseButton(onDismiss)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End
                ) {
                    PanelTextButton("RESET EQ", accentColor, onResetEq)
                    Spacer(modifier = Modifier.width(6.dp))
                    PanelTextButton("RESET EFFECTS", accentColor, onResetFx)
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DeckBadge(isDeckA, accentColor)
                PanelTitle(isDeckA, accentColor, Modifier.weight(1f))
                PanelTextButton("RESET EQ", accentColor, onResetEq)
                PanelTextButton("RESET EFFECTS", accentColor, onResetFx)
                CloseButton(onDismiss)
            }
        }
    }
}

@Composable
private fun DeckBadge(isDeckA: Boolean, accentColor: Color) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(shape)
            .background(accentColor.copy(alpha = 0.16f))
            .border(1.dp, accentColor.copy(alpha = 0.45f), shape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = if (isDeckA) "A" else "B",
            style = MaterialTheme.typography.titleSmall,
            color = accentColor
        )
    }
}

@Composable
private fun PanelTitle(
    isDeckA: Boolean,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        Text(
            text = if (isDeckA) "DECK A" else "DECK B",
            style = MaterialTheme.typography.labelSmall,
            color = accentColor,
            maxLines = 1
        )
        Text(
            text = "EQ & Effects",
            style = MaterialTheme.typography.titleMedium,
            color = WaveSyncColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun CloseButton(onDismiss: () -> Unit) {
    ConsoleIconButton(
        icon = WaveIcons.Close,
        contentDescription = "Close EQ and effects panel",
        onClick = onDismiss,
        containerColor = WaveSyncColors.Elevated,
        borderColor = WaveSyncColors.Border,
        iconTint = WaveSyncColors.PrimaryText,
        buttonSize = 48.dp,
        iconSize = 20.dp
    )
}

@Composable
private fun PanelTextButton(
    label: String,
    accentColor: Color,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .height(48.dp)
            .clip(shape)
            .background(WaveSyncColors.Elevated)
            .border(1.dp, WaveSyncColors.Border, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = accentColor,
            maxLines = 1
        )
    }
}

@Composable
private fun SectionCard(
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(WaveSyncColors.Elevated)
            .border(1.dp, WaveSyncColors.Border, shape)
            .padding(7.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
        content = content
    )
}

@Composable
private fun EqSection(
    deck: DeckController,
    accentColor: Color
) {
    SectionCard {
        SectionTitle(
            title = "3-BAND EQ",
            subtitle = "±12 dB",
            accentColor = accentColor
        )
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val faderWidth = ((maxWidth - 6.dp) / 3f).coerceIn(48.dp, 56.dp)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.Top
            ) {
                VerticalEqFader(
                    label = "LOW",
                    valueDb = deck.eqLowDb,
                    onValueChange = { deck.updateEq(lowDb = it) },
                    accentColor = accentColor,
                    faderWidth = faderWidth,
                    faderHeight = 96.dp
                )
                VerticalEqFader(
                    label = "MID",
                    valueDb = deck.eqMidDb,
                    onValueChange = { deck.updateEq(midDb = it) },
                    accentColor = accentColor,
                    faderWidth = faderWidth,
                    faderHeight = 96.dp
                )
                VerticalEqFader(
                    label = "HIGH",
                    valueDb = deck.eqHighDb,
                    onValueChange = { deck.updateEq(highDb = it) },
                    accentColor = accentColor,
                    faderWidth = faderWidth,
                    faderHeight = 96.dp
                )
            }
        }
    }
}

@Composable
private fun FilterSection(
    deck: DeckController,
    accentColor: Color
) {
    SectionCard {
        EffectToggleHeader(
            title = "FILTER",
            subtitle = if (deck.filterMode == 0) "LOW-PASS" else "HIGH-PASS",
            enabled = deck.filterEnabled,
            accentColor = accentColor,
            onToggle = { deck.updateFilter(enabled = it) }
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ConsoleChip(
                label = "LP",
                selected = deck.filterMode == 0,
                onClick = { deck.updateFilter(mode = 0) },
                accentColor = accentColor
            )
            ConsoleChip(
                label = "HP",
                selected = deck.filterMode == 1,
                onClick = { deck.updateFilter(mode = 1) },
                accentColor = accentColor
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "CUTOFF",
                style = MaterialTheme.typography.labelSmall,
                color = WaveSyncColors.TextSecondary,
                maxLines = 1
            )
        }
        FxSliderRow(
            label = "Cutoff",
            valueText = "${(deck.filterCutoff * 100).toInt()}%",
            value = deck.filterCutoff,
            range = EffectParams.MIN_FILTER_CUTOFF..EffectParams.MAX_FILTER_CUTOFF,
            accentColor = accentColor,
            onValueChange = { deck.updateFilter(cutoff = it) }
        )
    }
}

@Composable
private fun EchoSection(
    deck: DeckController,
    accentColor: Color
) {
    SectionCard {
        EffectToggleHeader(
            title = "ECHO",
            subtitle = "DELAY · FEEDBACK · MIX",
            enabled = deck.echoEnabled,
            accentColor = accentColor,
            onToggle = { deck.updateEcho(enabled = it) }
        )
        FxSliderRow(
            label = "Delay",
            valueText = "${deck.echoDelayMs.toInt()} ms",
            value = deck.echoDelayMs,
            range = EffectParams.MIN_ECHO_DELAY_MS..EffectParams.MAX_ECHO_DELAY_MS,
            accentColor = accentColor,
            onValueChange = { deck.updateEcho(delayMs = it) }
        )
        FxSliderRow(
            label = "Feedback",
            valueText = String.format(Locale.US, "%.2f", deck.echoFeedback),
            value = deck.echoFeedback,
            range = EffectParams.MIN_ECHO_FEEDBACK..EffectParams.MAX_ECHO_FEEDBACK,
            accentColor = accentColor,
            onValueChange = { deck.updateEcho(feedback = it) }
        )
        FxSliderRow(
            label = "Mix",
            valueText = "${(deck.echoMix * 100).toInt()}%",
            value = deck.echoMix,
            range = EffectParams.MIN_MIX..EffectParams.MAX_MIX,
            accentColor = accentColor,
            onValueChange = { deck.updateEcho(mix = it) }
        )
    }
}

@Composable
private fun ReverbSection(
    deck: DeckController,
    accentColor: Color
) {
    SectionCard {
        EffectToggleHeader(
            title = "REVERB",
            subtitle = "ROOM · DECAY · MIX",
            enabled = deck.reverbEnabled,
            accentColor = accentColor,
            onToggle = { deck.updateReverb(enabled = it) }
        )
        FxSliderRow(
            label = "Room",
            valueText = String.format(Locale.US, "%.2f", deck.reverbRoomSize),
            value = deck.reverbRoomSize,
            range = EffectParams.MIN_REVERB_ROOM..EffectParams.MAX_REVERB_ROOM,
            accentColor = accentColor,
            onValueChange = { deck.updateReverb(roomSize = it) }
        )
        FxSliderRow(
            label = "Decay",
            valueText = String.format(Locale.US, "%.2f", deck.reverbDecay),
            value = deck.reverbDecay,
            range = EffectParams.MIN_REVERB_DECAY..EffectParams.MAX_REVERB_DECAY,
            accentColor = accentColor,
            onValueChange = { deck.updateReverb(decay = it) }
        )
        FxSliderRow(
            label = "Mix",
            valueText = "${(deck.reverbMix * 100).toInt()}%",
            value = deck.reverbMix,
            range = EffectParams.MIN_MIX..EffectParams.MAX_MIX,
            accentColor = accentColor,
            onValueChange = { deck.updateReverb(mix = it) }
        )
    }
}

@Composable
private fun FlangerSection(
    deck: DeckController,
    accentColor: Color
) {
    SectionCard {
        EffectToggleHeader(
            title = "FLANGER",
            subtitle = "RATE · DEPTH · MIX",
            enabled = deck.flangerEnabled,
            accentColor = accentColor,
            onToggle = { deck.updateFlanger(enabled = it) }
        )
        FxSliderRow(
            label = "Rate",
            valueText = String.format(Locale.US, "%.2f Hz", deck.flangerRateHz),
            value = deck.flangerRateHz,
            range = EffectParams.MIN_FLANGER_RATE_HZ..EffectParams.MAX_FLANGER_RATE_HZ,
            accentColor = accentColor,
            onValueChange = { deck.updateFlanger(rateHz = it) }
        )
        FxSliderRow(
            label = "Depth",
            valueText = "${(deck.flangerDepth * 100).toInt()}%",
            value = deck.flangerDepth,
            range = EffectParams.MIN_FLANGER_DEPTH..EffectParams.MAX_FLANGER_DEPTH,
            accentColor = accentColor,
            onValueChange = { deck.updateFlanger(depth = it) }
        )
        FxSliderRow(
            label = "Mix",
            valueText = "${(deck.flangerMix * 100).toInt()}%",
            value = deck.flangerMix,
            range = EffectParams.MIN_MIX..EffectParams.MAX_MIX,
            accentColor = accentColor,
            onValueChange = { deck.updateFlanger(mix = it) }
        )
    }
}

@Composable
private fun SectionTitle(
    title: String,
    subtitle: String,
    accentColor: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(accentColor)
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = WaveSyncColors.TextPrimary,
            maxLines = 1
        )
        Spacer(modifier = Modifier.weight(1f))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = WaveSyncColors.TextSecondary,
            maxLines = 1
        )
    }
}

@Composable
private fun EffectToggleHeader(
    title: String,
    subtitle: String,
    enabled: Boolean,
    accentColor: Color,
    onToggle: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (enabled) accentColor else WaveSyncColors.Border)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = if (enabled) accentColor else WaveSyncColors.TextPrimary,
                maxLines = 1
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = WaveSyncColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Switch(
            checked = enabled,
            onCheckedChange = onToggle,
            modifier = Modifier.semantics {
                contentDescription = "${if (enabled) "Disable" else "Enable"} $title"
            },
            colors = SwitchDefaults.colors(
                checkedThumbColor = WaveSyncColors.Background,
                checkedTrackColor = accentColor,
                checkedBorderColor = accentColor,
                uncheckedThumbColor = WaveSyncColors.TextSecondary,
                uncheckedTrackColor = WaveSyncColors.Surface,
                uncheckedBorderColor = WaveSyncColors.Border
            )
        )
    }
}

@Composable
private fun FxSliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    accentColor: Color,
    onValueChange: (Float) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = WaveSyncColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelSmall.tabularDigits.copy(
                    fontFamily = FontFamily.Monospace
                ),
                color = accentColor,
                maxLines = 1
            )
        }
        WaveSlider(
            value = value,
            onValueChange = onValueChange,
            range = range,
            accentColor = accentColor,
            accessibilityLabel = label,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
