package com.metrolist.shared.ytsite

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.mutableIntStateOf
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

/**
 * Subtitle style picker sheet (541 + 541d + 541e + 553):
 * - 5 built-in presets (Classic, Neon Flip, Neon Flip Out, Neon Hearts, Neon Dust) + custom Save/Delete
 * - 14 effects, particles (none/hearts/dust), flip speed, neon glow, outer plate, text size
 * - Separate sentence controls (sent_font, sent_effect, sent_scale)
 * - Separate Lyrics box & Sentence box controls (ON/OFF, 4 swatches, custom hex, Auto reset, 0-100% opacity)
 * - 18 offline fonts + Sync offline fonts + Reset
 */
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
                    .heightIn(max = 580.dp)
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

            // Named style presets (5 built-ins + custom saved)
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

            // 15 Effects
            Spacer(Modifier.height(14.dp))
            SectionTitle("Effect (15)")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                YtColourStyle.EFFECTS.forEachIndexed { idx, fx ->
                    StyleChip(YtColourStyle.EFFECT_LABELS[idx], selected = style.effect == fx) {
                        colour.updateStyle(style.copy(effect = fx))
                    }
                }
            }

            // Particles (none | hearts | dust)
            Spacer(Modifier.height(14.dp))
            SectionTitle("Particles")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                YtColourStyle.PARTICLES.forEachIndexed { idx, pt ->
                    StyleChip(YtColourStyle.PARTICLE_LABELS[idx], selected = style.particles == pt) {
                        colour.updateStyle(style.copy(particles = pt))
                    }
                }
            }

            // Flip speed slider
            if (style.effect in YtColourStyle.FLIP_FAMILY) {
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

            // Outer plate picker (used when separate boxes are Auto)
            Spacer(Modifier.height(12.dp))
            SectionTitle("Background box (outer plate)")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                YtColourStyle.PLATES.forEachIndexed { idx, pl ->
                    StyleChip(YtColourStyle.PLATE_LABELS[idx], selected = style.plate == pl) {
                        colour.updateStyle(style.copy(plate = pl))
                    }
                }
            }

            // Separate Lyrics box & Sentence box controls (TodoBoard 553)
            Spacer(Modifier.height(14.dp))
            SeparateBoxEditor(
                title = "Lyrics box",
                colorHex = style.lyricBoxColor,
                alphaPct = style.lyricBoxAlpha,
                defaultOnAlpha = 75,
                onChange = { hex, alpha -> colour.updateStyle(style.copy(lyricBoxColor = hex, lyricBoxAlpha = alpha)) },
            )
            Spacer(Modifier.height(12.dp))
            SeparateBoxEditor(
                title = "Sentence box",
                colorHex = style.sentBoxColor,
                alphaPct = style.sentBoxAlpha,
                defaultOnAlpha = 85,
                onChange = { hex, alpha -> colour.updateStyle(style.copy(sentBoxColor = hex, sentBoxAlpha = alpha)) },
            )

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

            // Sentence line controls (sent_effect, sent_scale, sent_font)
            Spacer(Modifier.height(14.dp))
            SectionTitle("Sentence line effect")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                YtColourStyle.SENT_EFFECTS.forEachIndexed { idx, sfx ->
                    StyleChip(YtColourStyle.SENT_EFFECT_LABELS[idx], selected = style.sentEffect == sfx) {
                        colour.updateStyle(style.copy(sentEffect = sfx))
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("Sentence size")
                Spacer(Modifier.weight(1f))
                Text("${(style.sentScale * 100).roundToInt()}%", color = YtWhite, fontSize = 13.sp)
            }
            Slider(
                value = style.sentScale.toFloat(),
                onValueChange = { colour.updateStyle(style.copy(sentScale = it.toDouble())) },
                valueRange = YtColourStyle.MIN_SENT_SCALE.toFloat()..YtColourStyle.MAX_SENT_SCALE.toFloat(),
            )
            Spacer(Modifier.height(10.dp))
            SectionTitle("Sentence font")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StyleChip("Same as lyrics", selected = style.sentFont == "same") {
                    colour.updateStyle(style.copy(sentFont = "same"))
                }
                StyleChip("Default", selected = style.sentFont == "default") {
                    colour.updateStyle(style.copy(sentFont = "default"))
                }
                for (entry in fontStore.manifest) {
                    val cached = fontStore.isFamilyCached(entry.family)
                    val label = if (cached) entry.family else "${entry.family} (PC)"
                    StyleChip(label, selected = style.sentFont.equals(entry.family, ignoreCase = true)) {
                        colour.updateStyle(style.copy(sentFont = entry.family))
                    }
                }
            }

            // Font picker (18 offline fonts)
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                SectionTitle("Lyrics font")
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
                            YtColourStyle.isBuiltinPresetName(cleaned) ->
                                presetError = "Choose a name other than Classic, Neon Flip, Neon Flip Out, Neon Hearts, Neon Dust, or Neon Dust (No Spin)"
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SeparateBoxEditor(
    title: String,
    colorHex: String,
    alphaPct: Int,
    defaultOnAlpha: Int,
    onChange: (hex: String, alpha: Int) -> Unit,
) {
    var lastNonZero by remember { mutableIntStateOf(if (alphaPct > 0) alphaPct else defaultOnAlpha) }
    var hexInput by remember(colorHex) { mutableStateOf(colorHex) }
    if (alphaPct > 0 && lastNonZero != alphaPct) lastNonZero = alphaPct
    val isOn = alphaPct > 0
    val isAuto = alphaPct < 0 && colorHex.isEmpty()
    val shownAlpha = if (alphaPct >= 0) alphaPct else defaultOnAlpha

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF1A1A1A))
                .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(title, color = YtWhite, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text(
                    when {
                        isAuto -> "Auto (follows outer plate)"
                        alphaPct == 0 -> "Off (0%)"
                        else -> "${colorHex.ifEmpty { "#000000" }} · $shownAlpha%"
                    },
                    color = YtGrey,
                    fontSize = 12.sp,
                )
            }
            TextButton(onClick = { onChange("", -1) }) {
                Text("Auto", color = if (isAuto) YtWhite else YtBlue, fontSize = 12.sp)
            }
            Switch(
                checked = isOn,
                onCheckedChange = { wantOn ->
                    if (wantOn) {
                        val c = colorHex.ifEmpty { "#000000" }
                        onChange(c, lastNonZero.coerceIn(1, 100))
                    } else {
                        onChange(colorHex, 0)
                    }
                },
            )
        }
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((hex, label) in YtColourStyle.BOX_SWATCHES) {
                val activeHex = colorHex.ifEmpty { if (alphaPct >= 0) "#000000" else "" }
                val selected = activeHex.equals(hex, ignoreCase = true) && alphaPct >= 0
                val swatchColor = Color(0xFF000000L or YtColourStyle.parseHexRgb(hex))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) YtWhite else YtChip)
                            .clickable {
                                val nextAlpha = if (alphaPct > 0) alphaPct else lastNonZero.coerceIn(1, 100)
                                onChange(hex, nextAlpha)
                            }.padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Box(
                        Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(swatchColor)
                            .border(1.dp, if (selected) Color(0xFF444444) else Color(0x88FFFFFF), CircleShape),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(label, color = if (selected) YtBlack else YtWhite, fontSize = 12.sp, maxLines = 1)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = hexInput,
                onValueChange = { raw ->
                    val trimmed = raw.trim().take(7)
                    hexInput = trimmed
                    if (trimmed.isEmpty()) {
                        onChange("", alphaPct)
                    } else if (YtColourStyle.isValidHexColor(trimmed)) {
                        val nextAlpha = if (alphaPct > 0) alphaPct else lastNonZero.coerceIn(1, 100)
                        onChange(trimmed.lowercase(), nextAlpha)
                    }
                },
                singleLine = true,
                label = { Text("Hex (#rrggbb)", fontSize = 11.sp) },
                placeholder = { Text("#142850") },
                isError = hexInput.isNotEmpty() && !YtColourStyle.isValidHexColor(hexInput),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            Text("${if (alphaPct >= 0) alphaPct else 0}%", color = YtWhite, fontSize = 12.sp)
        }
        Slider(
            value = (if (alphaPct >= 0) alphaPct else 0).toFloat(),
            onValueChange = { valPct ->
                val n = valPct.roundToInt().coerceIn(0, 100)
                if (n > 0) lastNonZero = n
                onChange(colorHex.ifEmpty { "#000000" }, n)
            },
            valueRange = 0f..100f,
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
