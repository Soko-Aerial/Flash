package com.transfer.flash.ui.theme

import androidx.compose.ui.graphics.Color
import kotlin.math.roundToInt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * One accent pair inside a shareable `.flashtheme` preset.
 *
 * [accentSecondary] defaults to [accent] so single-colour presets keep working, matching
 * [FlashColors.withAccent]'s behaviour.
 */
public data class FlashThemeAccent(
    val accent: Color,
    val accentSecondary: Color = accent,
)

/**
 * A shareable, user-visible theme preset: a name plus one accent pair per theme.
 *
 * A preset only chooses accents. Surfaces, bubbles, borders and text remain Flash-owned per
 * ADR-005, so importing a preset cannot make the app unreadable. Every preset is still passed
 * through [FlashColors.withAccent] when applied, which recomputes button-fill and link contrast
 * rather than trusting whatever the file claims.
 *
 * [FlashThemePresetCodec] is the on-disk format; [FlashThemePresetMath] is the application and
 * contrast-report logic.
 */
public data class FlashThemePreset(
    val name: String,
    val light: FlashThemeAccent,
    val dark: FlashThemeAccent,
)

/**
 * What [FlashThemePresetMath.apply] did to one accent pair.
 *
 * [requestedFill] and [requestedLink] are the preset's requested accent (the fill and link are
 * derived from the same accent); [appliedFill] and [appliedLink] are the values the theme will
 * actually render. [fillRatio] and [linkRatio] are WCAG contrast ratios against the theme surface:
 * `backgroundSurface` in light, `backgroundSurfaceStrong` in dark.
 *
 * [requestedAccent]/[appliedAccent] and their secondary pair describe the raw accent tokens, which
 * are clamped to the 3:1 non-text minimum so an imported `#FFFFFF` or `#000000` cannot disappear on
 * the surfaces they are drawn over.
 */
public data class FlashThemeClampReport(
    val requestedFill: Color,
    val appliedFill: Color,
    val fillRatio: Float,
    val requestedLink: Color,
    val appliedLink: Color,
    val linkRatio: Float,
    val requestedAccent: Color = requestedFill,
    val appliedAccent: Color = appliedFill,
    val accentRatio: Float = fillRatio,
    val requestedSecondary: Color = requestedAccent,
    val appliedSecondary: Color = appliedAccent,
    val secondaryRatio: Float = accentRatio,
) {
    /** True when [FlashColors.withAccent] had to change a rendered colour to stay readable. */
    public val clamped: Boolean
        get() = requestedFill != appliedFill || requestedLink != appliedLink ||
            requestedAccent != appliedAccent || requestedSecondary != appliedSecondary
}

/**
 * The `.flashtheme` JSON format.
 *
 * Deliberately dependency-light: no `@Serializable` and no serialization compiler plugin. The
 * document is built and read as [JsonElement] by hand so the format can reject unknown input
 * without ever throwing at a caller.
 *
 * Shape (pretty or compact are both accepted on decode):
 * ```json
 * {"format":"flashtheme","version":1,"name":"Sunset",
 *  "light":{"accent":"#E8950A","accentSecondary":"#0D9488"},
 *  "dark":{"accent":"#FFB84D","accentSecondary":"#4ECCBE"}}
 * ```
 *
 * Decode rules: at most [MAX_BYTES] UTF-8 bytes, `format` must equal [FORMAT], `version` must be
 * exactly [VERSION] (an unknown version is refused, never half-read), `name` must be 1..
 * [MAX_NAME_CHARS] characters with no ISO control characters, both `light` and `dark` are
 * required, `accent` is required and `accentSecondary` is optional (defaulting to `accent`).
 * Colours are `#RRGGBB` only — alpha, 3-digit and named colours are refused. Unknown keys are
 * ignored so a newer writer can add fields an older reader does not understand.
 */
public object FlashThemePresetCodec {

    public const val FORMAT: String = "flashtheme"
    public const val VERSION: Int = 1
    public const val MAX_BYTES: Int = 4096
    public const val MAX_NAME_CHARS: Int = 40

    private val json: Json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        isLenient = false
        allowSpecialFloatingPointValues = false
    }

    /** Serialises [preset] as `.flashtheme` JSON. */
    public fun encode(preset: FlashThemePreset): String {
        val document = buildJsonObject {
            put("format", FORMAT)
            put("version", VERSION)
            put("name", preset.name)
            putAccent("light", preset.light)
            putAccent("dark", preset.dark)
        }
        return json.encodeToString(JsonElement.serializer(), document)
    }

    /** Decodes `.flashtheme` JSON, or returns null for anything invalid. Never throws. */
    public fun decode(text: String): FlashThemePreset? {
        // UTF-8 size is >= char count, so the cheap bound is checked first and the exact one only
        // when it could matter (same pattern as RelayFrameCodec).
        if (text.length > MAX_BYTES || text.encodeToByteArray().size > MAX_BYTES) return null
        val root = runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return null

        if (root.stringField("format") != FORMAT) return null
        val versionElement = root["version"] as? JsonPrimitive ?: return null
        if (versionElement.isString) return null
        if (versionElement.content.toIntOrNull() != VERSION) return null

        val name = root.stringField("name") ?: return null
        if (!isValidName(name)) return null

        val light = root.accentField("light") ?: return null
        val dark = root.accentField("dark") ?: return null
        return FlashThemePreset(name = name, light = light, dark = dark)
    }

    /**
     * The value the host persists for the Settings selection: "" means the default palette.
     * Deliberately distinct from [encode] so an empty selection is never mistaken for JSON.
     */
    public fun encodeSelection(preset: FlashThemePreset?): String = preset?.let { encode(it) }.orEmpty()

    /** Reads a persisted [encodeSelection] value. Blank means the default palette. */
    public fun decodeSelection(text: String): FlashThemePreset? =
        if (text.isBlank()) null else decode(text)

    private fun isValidName(name: String): Boolean =
        name.isNotBlank() && name == name.trim() && name.length in 1..MAX_NAME_CHARS &&
            name.none { c ->
                val code = c.code
                // C0/C1 controls, the bidi overrides/isolates and zero-width characters that can
                // reorder or hide what a chip label appears to say, plus the separators that would
                // split a name across lines in a chip or a file name.
                code < 0x20 || code in 0x7F..0x9F ||
                    c.category == CharCategory.FORMAT ||
                    c.category == CharCategory.LINE_SEPARATOR ||
                    c.category == CharCategory.PARAGRAPH_SEPARATOR ||
                    code in 0x200B..0x200F || code in 0x202A..0x202E ||
                    code in 0x2060..0x2064 || code in 0x2066..0x2069 || code == 0xFEFF
            }

    private fun JsonObject.stringField(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.accentField(key: String): FlashThemeAccent? {
        val variant = this[key] as? JsonObject ?: return null
        val accentText = variant.stringField("accent") ?: return null
        val accent = FlashThemePresetMath.parseHex(accentText) ?: return null

        val secondaryElement = variant["accentSecondary"]
        val secondary = if (secondaryElement == null) {
            accent
        } else {
            val secondaryText = (secondaryElement as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: return null
            FlashThemePresetMath.parseHex(secondaryText) ?: return null
        }
        return FlashThemeAccent(accent = accent, accentSecondary = secondary)
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putAccent(
        key: String,
        accent: FlashThemeAccent,
    ) {
        putJsonObject(key) {
            put("accent", FlashThemePresetMath.colourToHex(accent.accent))
            put("accentSecondary", FlashThemePresetMath.colourToHex(accent.accentSecondary))
        }
    }
}

/**
 * Applies presets and reports what the existing WCAG clamp did.
 *
 * The trust boundary is intentional: a `.flashtheme` file is arbitrary user input, so
 * [apply] only feeds its accent pair into [FlashColors.withAccent]. Surfaces, bubbles, borders and
 * text stay Flash-owned (ADR-005), and button-fill / link contrast is recomputed from the
 * resulting palette instead of being believed from the file.
 */
public object FlashThemePresetMath {

    /** Applies [preset]'s light or dark accent pair to the matching base palette. */
    public fun apply(preset: FlashThemePreset, dark: Boolean): FlashColors {
        val base = if (dark) FlashColors.dark() else FlashColors.light()
        val accent = if (dark) preset.dark else preset.light
        return base.withAccent(accent = accent.accent, secondary = accent.accentSecondary)
    }

    /**
     * Describes the clamp [apply] performed. The ratios are measured against the surface accent
     * fills and links actually sit on: `backgroundSurface` in light, `backgroundSurfaceStrong`
     * in dark.
     */
    public fun clampReport(preset: FlashThemePreset, dark: Boolean): FlashThemeClampReport {
        val applied = apply(preset, dark)
        val accent = if (dark) preset.dark else preset.light
        val requested = accent.accent.copy(alpha = 1f)
        val requestedSecondary = accent.accentSecondary.copy(alpha = 1f)
        val surface = if (dark) applied.backgroundSurfaceStrong else applied.backgroundSurface
        return FlashThemeClampReport(
            requestedFill = requested,
            appliedFill = applied.accentFill,
            fillRatio = flashContrastRatio(applied.accentFill, surface),
            requestedLink = requested,
            appliedLink = applied.textLink,
            linkRatio = flashContrastRatio(applied.textLink, surface),
            requestedAccent = requested,
            appliedAccent = applied.accentPrimary,
            accentRatio = flashContrastRatio(applied.accentPrimary, surface),
            requestedSecondary = requestedSecondary,
            appliedSecondary = applied.accentSecondary,
            secondaryRatio = flashContrastRatio(applied.accentSecondary, surface),
        )
    }

    /** `#RRGGBB`, uppercase, dropping alpha because the format does not carry one. */
    public fun colourToHex(color: Color): String =
        "#" + hexByte(color.red) + hexByte(color.green) + hexByte(color.blue)

    /** Parses `#RRGGBB` exactly. Alpha, 3-digit and named colours return null. */
    public fun parseHex(raw: String): Color? {
        if (raw.length != 7 || raw[0] != '#') return null
        for (index in 1..6) {
            if (raw[index].digitToIntOrNull(radix = 16) == null) return null
        }
        val rgb = raw.substring(1).toIntOrNull(radix = 16) ?: return null
        return Color(0xFF000000.toInt() or rgb)
    }

    /**
     * Builds a preset that captures the supplied palette's accent pair. Both variants carry the
     * same accent so exporting the current selection and applying it back reproduces the same
     * clamped fill and link.
     */
    public fun presetFromCurrent(name: String, colors: FlashColors): FlashThemePreset {
        val accent = FlashThemeAccent(accent = colors.accentPrimary, accentSecondary = colors.accentSecondary)
        return FlashThemePreset(name = name, light = accent, dark = accent)
    }

    /**
     * The presets Settings offers out of the box. Each is derived from [FlashColors.light] /
     * [FlashColors.dark] seeds rather than duplicated hex values, so it cannot drift away from the
     * authored palette.
     */
    public val builtInPresets: List<FlashThemePreset> = run {
        val light = FlashColors.light()
        val dark = FlashColors.dark()
        listOf(
            FlashThemePreset(
                name = "Pulse",
                light = FlashThemeAccent(light.accentPrimary, light.accentSecondary),
                dark = FlashThemeAccent(dark.accentPrimary, dark.accentSecondary),
            ),
            FlashThemePreset(
                name = "Amber",
                light = FlashThemeAccent(light.accentSecondary, light.accentPrimary),
                dark = FlashThemeAccent(dark.accentSecondary, dark.accentPrimary),
            ),
            FlashThemePreset(
                name = "Teal",
                light = FlashThemeAccent(light.accentPrimary, light.accentPrimary),
                dark = FlashThemeAccent(dark.accentPrimary, dark.accentPrimary),
            ),
        )
    }

    private fun hexByte(channel: Float): String =
        (channel * 255f).roundToInt().coerceIn(0, 255).toString(16).uppercase().padStart(2, '0')
}

/**
 * Names a `.flashtheme` file may not take: the implicit default palette and every built-in preset
 * Settings offers.
 *
 * Shared by both hosts so an imported "teal" cannot shadow the built-in "Teal" chip (or "default"
 * the Default entry) and leave the user unable to tell which one is selected.
 */
public object FlashThemePresetNames {

    public const val DEFAULT: String = "Default"

    /** "Default" plus every [FlashThemePresetMath.builtInPresets] name, in display order. */
    public fun reserved(): List<String> =
        listOf(DEFAULT) + FlashThemePresetMath.builtInPresets.map { it.name }

    /** Case-insensitive, trim-tolerant match against [reserved]. */
    public fun isReserved(name: String): Boolean {
        val candidate = name.trim()
        return candidate.isNotEmpty() && reserved().any { it.equals(candidate, ignoreCase = true) }
    }
}
