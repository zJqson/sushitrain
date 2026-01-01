package com.metrolist.shared.ytsite

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Subtitle style picker sheet: 18 offline fonts, 11 effects, Flip ms, Glow, Plate, Size, Engine, Reset. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun YtStyleSheet(
    colour: YtColour,
    onDismiss: () -> Unit,
) {
    val style = colour.style
    val fontStore = colour.fontStore
    val scope = rememberCoroutineScope()
    var presets by remember { mutableStateOf(YtColourStyle.loadPresets()) }
    var saveDialogOpen by remember { mutableStateOf(false) }
    var presetNameInput by remember { mutableStateOf("") }
    var presetError by remember { mutableStateOf("") }
    val activePresetName = YtColourStyle.matchingPresetName(style, presets)

    LaunchedEffect(Unit) {
        fontStore.ensureSynced(force = false)
    }

    YtSheet(onDismiss) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 540.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Subtitle style", color = YtWhite, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { colour.updateStyle(YtColourStyle.DEFAULT) }) {
                    Text("Reset", color = YtBlue)
                }
            }
            Text(
                style.summary(),
                color = YtGrey,
                fontSize = 12.sp,
                modifier = Modifier.padding(bottom = 10.dp),
            )

            // Named style presets (built-in Classic + Neon Flip + user saved)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                SectionTitle("Presets")
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = {
                        presetNameInput = ""
                        presetError = ""
                        saveDialogOpen = true
                    },
                ) {
                    Text("Save preset as...", color = YtBlue, fontSize = 12.sp)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (preset in presets) {
                    val selected = activePresetName == preset.name
                    if (preset.builtin) {
                        StyleChip(preset.name, selected = selected) {
                            colour.updateStyle(preset.style)
                        }
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier =
                                Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) YtWhite else YtChip)
                                    .padding(start = 12.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                        ) {
                            Text(
                                preset.name,
                                color = if (selected) YtBlack else YtWhite,
                                fontSize = 13.sp,
                                maxLines = 1,
                                modifier = Modifier.clickable { colour.updateStyle(preset.style) },
                            )
                            Text(
                                " x",
                                color = if (selected) Color(0xFF444444) else YtGrey,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier =
                                    Modifier
                                        .clickable { presets = YtColourStyle.deletePreset(preset.name) }
                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))

            // Engine
            SectionTitle("Engine")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                YtColourStyle.ENGINES.forEachIndexed { idx, eng ->
                    StyleChip(YtColourStyle.ENGINE_LABELS[idx], selected = style.engine == eng) {
                        colour.updateStyle(style.copy(engine = eng))
                    }
                }
            }

            // 12 Effects
            Spacer(Modifier.height(14.dp))
            SectionTitle("Effect (12)")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                YtColourStyle.EFFECTS.forEachIndexed { idx, fx ->
                    StyleChip(YtColourStyle.EFFECT_LABELS[idx], selected = style.effect == fx) {
                        colour.updateStyle(style.copy(effect = fx))
                    }
                }
            }

            // Flip speed slider
            if (style.effect in setOf("flip", "flip_out", "flip_spin", "flipx")) {
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle("Flip speed")
                    Spacer(Modifier.weight(1f))
                    Text("${style.flipMs} ms", color = YtWhite, fontSize = 13.sp)
                }
                Slider(
                    value = style.flipMs.toFloat(),
                    onValueChange = { colour.updateStyle(style.copy(flipMs = it.roundToInt())) },
                    valueRange = YtColourStyle.MIN_FLIP_MS.toFloat()..YtColourStyle.MAX_FLIP_MS.toFloat(),
                )
            }

            // Glow switch
            Spacer(Modifier.height(12.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable { colour.updateStyle(style.copy(glow = !style.glow)) }.padding(vertical = 4.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Neon glow", color = YtWhite, fontSize = 15.sp)
                    Text("Soft coloured halo around each word", color = YtGrey, fontSize = 12.sp)
                }
                Switch(checked = style.glow, onCheckedChange = { colour.updateStyle(style.copy(glow = it)) })
            }

            // Plate picker
            Spacer(Modifier.height(12.dp))
            SectionTitle("Background box")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                YtColourStyle.PLATES.forEachIndexed { idx, pl ->
                    StyleChip(YtColourStyle.PLATE_LABELS[idx], selected = style.plate == pl) {
                        colour.updateStyle(style.copy(plate = pl))
                    }
                }
            }

            // Size slider
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("Text size")
                Spacer(Modifier.weight(1f))
                Text("${(style.fontScale * 100).roundToInt()}%", color = YtWhite, fontSize = 13.sp)
            }
            Slider(
                value = style.fontScale.toFloat(),
                onValueChange = { colour.updateStyle(style.copy(fontScale = it.toDouble())) },
                valueRange = YtColourStyle.MIN_SCALE.toFloat()..YtColourStyle.MAX_SCALE.toFloat(),
            )

            // Font picker (18 offline fonts)
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                SectionTitle("Font")
                Spacer(Modifier.weight(1f))
                if (colour.source != null) {
                    TextButton(
                        enabled = !fontStore.syncing,
                        onClick = { scope.launch { fontStore.ensureSynced(force = true) } },
                    ) {
                        Text(if (fontStore.syncing) fontStore.syncProgress else "Sync offline fonts", color = YtBlue, fontSize = 12.sp)
                    }
                }
            }
            if (fontStore.syncProgress.isNotEmpty() && !fontStore.syncing) {
                Text(fontStore.syncProgress, color = YtGrey, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StyleChip("Default", selected = style.font == "default") {
                    colour.updateStyle(style.copy(font = "default"))
                }
                for (entry in fontStore.manifest) {
                    val cached = fontStore.isFamilyCached(entry.family)
                    val label = if (cached) entry.family else "${entry.family} (PC)"
                    StyleChip(label, selected = style.font.equals(entry.family, ignoreCase = true)) {
                        colour.updateStyle(style.copy(font = entry.family))
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = YtBlack),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Done")
            }
            Spacer(Modifier.height(8.dp))
        }
    }
    if (saveDialogOpen) {
        AlertDialog(
            onDismissRequest = { saveDialogOpen = false },
            containerColor = Color(0xFF212121),
            title = { Text("Save preset as...", color = YtWhite, fontSize = 18.sp) },
            text = {
                Column {
                    OutlinedTextField(
                        value = presetNameInput,
                        onValueChange = {
                            presetNameInput = it
                            presetError = ""
                        },
                        singleLine = true,
                        label = { Text("Preset name") },
                        placeholder = { Text("e.g. Night Lyrics") },
                    )
                    if (presetError.isNotEmpty()) {
                        Text(presetError, color = YtRed, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val cleaned = YtColourStyle.sanitizePresetName(presetNameInput)
                        when {
                            cleaned.isEmpty() -> presetError = "Enter a preset name"
                            YtColourStyle.isBuiltinPresetName(cleaned) -> presetError = "Choose a name other than Classic, Neon Flip, or Neon Flip Out"
                            else -> {
                                presets = YtColourStyle.savePreset(cleaned, style)
                                saveDialogOpen = false
                            }
                        }
                    },
                ) { Text("Save", color = YtBlue) }
            },
            dismissButton = {
                TextButton(onClick = { saveDialogOpen = false }) { Text("Cancel", color = YtBlue) }
            },
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = YtWhite, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(bottom = 6.dp))
}

@Composable
private fun StyleChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(if (selected) YtWhite else YtChip)
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(label, color = if (selected) YtBlack else YtWhite, fontSize = 13.sp, maxLines = 1)
    }
}
