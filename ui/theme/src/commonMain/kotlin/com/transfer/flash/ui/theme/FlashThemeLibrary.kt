package com.transfer.flash.ui.theme

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * The user's theme library (2026-12-01, ADR-374 amendment 2): the built-in presets plus up to
 * [MAX_IMPORTED] imported `.flashtheme` documents, and every host-independent decision about them.
 *
 * Both hosts used to repeat this logic inline (chip names, selection lookup, import validation,
 * the clamp notice) next to a single imported slot. It now lives here so it is unit-tested once and
 * the two hosts only persist strings.
 *
 * Storage: the existing `theme_preset_imported` slot. A new value is a JSON array of `.flashtheme`
 * documents; an older value holding ONE document (an object) still reads as a one-item library, so
 * upgrading loses nothing. [decodeImported] is total: garbage, a reserved name, a duplicate name or
 * an entry past the cap is dropped, never thrown.
 */
public object FlashThemeLibrary {

    /** Imported themes kept at once. Small on purpose: these are chips, not a gallery. */
    public const val MAX_IMPORTED: Int = 8

    /** Upper bound of the stored array: every document at its own cap, plus separators. */
    public const val MAX_STORED_CHARS: Int = FlashThemePresetCodec.MAX_BYTES * MAX_IMPORTED + 64

    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = false }

    /** The chips Settings shows, in order: built-ins, then imported themes oldest first. */
    public fun catalog(imported: List<FlashThemePreset>): List<FlashThemePreset> =
        FlashThemePresetMath.builtInPresets + imported

    /** Reads the stored imported slot (legacy single document or array). Never throws. */
    public fun decodeImported(raw: String): List<FlashThemePreset> {
        val text = raw.trim().removePrefix("﻿")
        if (text.isEmpty() || text.length > MAX_STORED_CHARS) return emptyList()
        val root = runCatching { json.parseToJsonElement(text) }.getOrNull() ?: return emptyList()
        val candidates: List<FlashThemePreset> = when (root) {
            is JsonObject -> listOfNotNull(FlashThemePresetCodec.decode(text))
            is JsonArray -> root.mapNotNull { element ->
                (element as? JsonObject)?.let { FlashThemePresetCodec.decode(it.toString()) }
            }
            else -> emptyList()
        }
        val result = ArrayList<FlashThemePreset>(minOf(candidates.size, MAX_IMPORTED))
        for (preset in candidates) {
            if (result.size >= MAX_IMPORTED) break
            if (FlashThemePresetNames.isReserved(preset.name)) continue
            if (result.any { it.name.equals(preset.name, ignoreCase = true) }) continue
            result += preset
        }
        return result
    }

    /** Writes the imported slot as a JSON array ("" when empty). */
    public fun encodeImported(themes: List<FlashThemePreset>): String {
        if (themes.isEmpty()) return ""
        val elements: List<JsonElement> = themes.take(MAX_IMPORTED).map { preset ->
            json.parseToJsonElement(FlashThemePresetCodec.encode(preset))
        }
        return JsonArray(elements).toString()
    }

    /** The preset a chip name selects: a built-in first, then an imported theme; null = Default. */
    public fun resolve(name: String?, imported: List<FlashThemePreset>): FlashThemePreset? {
        if (name == null) return null
        return FlashThemePresetMath.builtInPresets.firstOrNull { it.name == name }
            ?: imported.firstOrNull { it.name == name }
    }

    /** True when [name] is one of the user's imported themes (it can be deleted). */
    public fun isImported(name: String?, imported: List<FlashThemePreset>): Boolean =
        name != null && imported.any { it.name == name }

    /** What importing a document did. Every outcome has a sentence the host can show. */
    public sealed interface ImportResult {
        /** Not a Flash theme (bad JSON, wrong format/version, bad colour or name). */
        public data object Invalid : ImportResult

        /** An exact copy of a built-in (e.g. an exported "Teal"): just select it. */
        public data class SelectBuiltIn(val preset: FlashThemePreset) : ImportResult

        /** A reserved name with different colours. */
        public data class NameTaken(val name: String) : ImportResult

        /** The library is full and the document does not replace an existing theme. */
        public data object Full : ImportResult

        /** Stored and selected. [replaced] is true when a theme with the same name was updated. */
        public data class Saved(
            val imported: List<FlashThemePreset>,
            val preset: FlashThemePreset,
            val replaced: Boolean,
        ) : ImportResult
    }

    /** Validates [text] (a leading UTF-8 BOM is accepted) and decides what to store. */
    public fun import(text: String, imported: List<FlashThemePreset>): ImportResult {
        val preset = FlashThemePresetCodec.decode(text) ?: return ImportResult.Invalid
        if (FlashThemePresetNames.isReserved(preset.name)) {
            val builtIn = FlashThemePresetMath.builtInPresets
                .firstOrNull { it.name.equals(preset.name, ignoreCase = true) }
            return if (builtIn != null && sameAccents(builtIn, preset)) {
                ImportResult.SelectBuiltIn(builtIn)
            } else {
                ImportResult.NameTaken(preset.name)
            }
        }
        val existing = imported.indexOfFirst { it.name.equals(preset.name, ignoreCase = true) }
        if (existing >= 0) {
            val updated = imported.toMutableList().also { it[existing] = preset }
            return ImportResult.Saved(updated, preset, replaced = true)
        }
        if (imported.size >= MAX_IMPORTED) return ImportResult.Full
        return ImportResult.Saved(imported + preset, preset, replaced = false)
    }

    /** The user-facing sentence for an import outcome, or null when nothing needs saying. */
    public fun importMessage(result: ImportResult): String? = when (result) {
        ImportResult.Invalid -> "That file is not a Flash theme"
        is ImportResult.SelectBuiltIn -> "${result.preset.name} is a built-in theme, so it was selected"
        is ImportResult.NameTaken -> "A theme called ${result.name} already exists. Rename the file and try again."
        ImportResult.Full -> "You can keep $MAX_IMPORTED imported themes. Delete one first."
        is ImportResult.Saved -> if (result.replaced) "Updated ${result.preset.name}" else null
    }

    /** The library without [name]. Built-ins cannot be deleted; an unknown name changes nothing. */
    public fun delete(name: String, imported: List<FlashThemePreset>): List<FlashThemePreset> =
        imported.filterNot { it.name == name }

    /**
     * "Accent adjusted for contrast" when [selected] is an imported theme whose accent the clamp
     * moved; null for Default and for built-ins (telling the user the shipped palette was
     * "adjusted" reads like a defect).
     */
    public fun clampNotice(selected: FlashThemePreset?, dark: Boolean): String? {
        val preset = selected ?: return null
        if (FlashThemePresetMath.builtInPresets.any { it.name == preset.name }) return null
        return if (FlashThemePresetMath.clampReport(preset, dark).clamped) "Accent adjusted for contrast" else null
    }

    private fun sameAccents(a: FlashThemePreset, b: FlashThemePreset): Boolean =
        hex(a.light.accent) == hex(b.light.accent) &&
            hex(a.light.accentSecondary) == hex(b.light.accentSecondary) &&
            hex(a.dark.accent) == hex(b.dark.accent) &&
            hex(a.dark.accentSecondary) == hex(b.dark.accentSecondary)

    private fun hex(colour: androidx.compose.ui.graphics.Color): String = FlashThemePresetMath.colourToHex(colour)
}
