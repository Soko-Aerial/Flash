package com.transfer.flash.ui.theme

import androidx.compose.ui.graphics.Color

/** C8. Authored colours remain RGB seeds so both previews and exports use the importer's clamps. */
public object FlashColourTheme {
    /** A saturated starting colour, still editable to any RGB value. */
    public fun fromHue(degrees: Float): String =
        FlashThemePresetMath.colourToHex(Color.hsv(degrees.coerceIn(0f, 360f), 0.78f, 0.9f))

    /** Hue for the slider after a swatch or manual edit. Greys have no hue. */
    public fun hue(color: Color): Float {
        val (r, g, b) = color
        val high = maxOf(r, g, b)
        val range = high - minOf(r, g, b)
        if (range == 0f) return 0f
        val sector = when (high) {
            r -> (g - b) / range
            g -> (b - r) / range + 2f
            else -> (r - g) / range + 4f
        }
        return (sector * 60f + 360f) % 360f
    }

    /** Use the same strict name and document validation as file import. */
    public fun create(name: String, hex: String): FlashThemePreset? {
        val seed = FlashThemeAccent(FlashThemePresetMath.parseHex(hex) ?: return null)
        val preset = FlashThemePreset(name.trim(), light = seed, dark = seed)
        return FlashThemePresetCodec.decode(FlashThemePresetCodec.encode(preset))
    }

    /** Creation is insert-only. An explicit file re-import retains its existing replace semantics. */
    public fun problem(name: String, hex: String, imported: List<FlashThemePreset>): String? {
        if (imported.size >= FlashThemeLibrary.MAX_IMPORTED) {
            return FlashThemeLibrary.importMessage(FlashThemeLibrary.ImportResult.Full)
        }
        if (FlashThemePresetMath.parseHex(hex) == null) return "Enter a colour as #RRGGBB."
        val preset = create(name, hex) ?: return "Enter a theme name of 1 to 40 characters."
        if (FlashThemePresetNames.isReserved(preset.name) ||
            imported.any { it.name.equals(preset.name, ignoreCase = true) }
        ) return "That name is already in use. Choose another name."
        return null
    }

    /** Recheck uniqueness against the library at commit time, even after a stale editor preview. */
    public fun insert(text: String, imported: List<FlashThemePreset>): FlashThemeLibrary.ImportResult {
        val outcome = FlashThemeLibrary.import(text, imported)
        return when {
            outcome is FlashThemeLibrary.ImportResult.Saved && outcome.replaced ->
                FlashThemeLibrary.ImportResult.NameTaken(outcome.preset.name)
            outcome is FlashThemeLibrary.ImportResult.SelectBuiltIn ->
                FlashThemeLibrary.ImportResult.NameTaken(outcome.preset.name)
            else -> outcome
        }
    }
}
