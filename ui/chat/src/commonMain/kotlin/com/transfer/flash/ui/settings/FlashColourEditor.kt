package com.transfer.flash.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import com.transfer.flash.ui.theme.*

/** Edits a local draft. Save hands a normal v1 document to the same path as file import. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FlashColourEditor(catalog: List<FlashThemePreset>, onSave: (String) -> Unit) {
    val colors = FlashTheme.colors
    val type = FlashTheme.typography
    var editing by rememberSaveable { mutableStateOf(false) }
    if (!editing) {
        FlashSettingsTextButton("New theme from a colour", colors.textLink, { editing = true })
        return
    }
    val imported = remember(catalog) { catalog.filterNot { FlashThemePresetNames.isReserved(it.name) } }
    var name by rememberSaveable { mutableStateOf("") }
    var hex by rememberSaveable { mutableStateOf(FlashThemePresetMath.colourToHex(colors.accentPrimary)) }
    var hue by rememberSaveable { mutableStateOf(FlashColourTheme.hue(colors.accentPrimary)) }
    fun setHex(value: String) {
        hex = value
        FlashThemePresetMath.parseHex(value)?.let { hue = FlashColourTheme.hue(it) }
    }
    val preview = remember(hex) { FlashColourTheme.create("Preview", hex) }
    val problem = remember(name, hex, imported) { FlashColourTheme.problem(name, hex, imported) }
    Column(verticalArrangement = Arrangement.spacedBy(FlashSpacing.space8)) {
        FlashText("New theme from a colour", style = type.bodyEmphasis, color = colors.textPrimary)
        OutlinedTextField(
            value = name, onValueChange = { name = it.take(FlashThemePresetCodec.MAX_NAME_CHARS + 1) },
            label = { FlashText("Theme name") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        FlowRow {
            FlashThemePresetMath.builtInPresets.forEach { preset ->
                val swatch = preset.light.accent
                val code = FlashThemePresetMath.colourToHex(swatch)
                val selected = hex.equals(code, ignoreCase = true)
                Box(
                    Modifier.size(FlashDimensions.minTouchTarget)
                        .selectable(selected, role = Role.RadioButton) { setHex(code) }
                        .semantics { contentDescription = "${preset.name} $code" }
                        .padding(FlashSpacing.space4)
                        .border(FlashSpacing.space2, if (selected) colors.accentPrimary else colors.borderSubtle, CircleShape)
                        .padding(FlashSpacing.space4)
                        .background(swatch, CircleShape),
                )
            }
        }
        FlashText("Hue · ${hue.toInt()}°", style = type.metadataEmphasis, color = colors.textSecondary)
        Slider(
            value = hue, valueRange = 0f..360f,
            onValueChange = { hue = it; hex = FlashColourTheme.fromHue(it) },
            colors = SliderDefaults.colors(thumbColor = colors.accentPrimary, activeTrackColor = colors.accentFill),
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = "Hue"
                stateDescription = "${hue.toInt()} degrees"
            },
        )
        OutlinedTextField(
            value = hex, onValueChange = { setHex(it.take(8)) }, isError = preview == null,
            label = { FlashText("Hex colour") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        if (preview != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space12)) {
                for (dark in listOf(false, true)) {
                    val palette = remember(preview, dark) { FlashThemePresetMath.apply(preview, dark) }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space4)) {
                        ThemePresetMiniChat(palette)
                        FlashText(if (dark) "Dark" else "Light", style = type.metadataDefault, color = colors.textPrimary)
                    }
                }
            }
            if (remember(preview) { FlashThemePresetMath.clampReport(preview, true).clamped ||
                    FlashThemePresetMath.clampReport(preview, false).clamped }) {
                FlashText("Accent adjusted for contrast", style = type.metadataDefault, color = colors.textSecondary)
            }
        }
        if (problem != null && (name.isNotEmpty() || preview == null || imported.size >= FlashThemeLibrary.MAX_IMPORTED)) {
            FlashText(problem, style = type.metadataDefault, color = colors.textSecondary)
        }
        FlowRow {
            FlashSettingsTextButton("Cancel", colors.textSecondary, { editing = false })
            FlashSettingsTextButton("Save", colors.textLink, {
                FlashColourTheme.create(name, hex)?.let { preset ->
                    onSave(FlashThemePresetCodec.encode(preset))
                    editing = false
                }
            }, enabled = problem == null)
        }
    }
}
