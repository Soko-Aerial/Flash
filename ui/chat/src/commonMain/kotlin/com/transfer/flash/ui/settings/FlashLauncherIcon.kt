package com.transfer.flash.ui.settings

/**
 * Presentation model for a selectable launcher icon preset shown in Settings (Android-only).
 *
 * Kept platform-free in `:ui:chat` so Desktop (`:desktop`) and common tests compile cleanly without
 * Android imports and never render an Android-only picker row. Color channels use packed ARGB
 * `Long` values (e.g. `0xFF1F2430`) so presets can be inspected in pure JVM tests.
 */
data class FlashLauncherIconOption(
    val id: String,
    val label: String,
    val backgroundStartArgb: Long,
    val backgroundEndArgb: Long,
    val boltStartArgb: Long,
    val boltEndArgb: Long,
)

/**
 * The five built-in Flash adaptive launcher icon presets matching the `<activity-alias>` entries
 * declared in `app/src/main/AndroidManifest.xml`.
 */
object FlashLauncherIconPresets {
    const val DEFAULT_ID: String = "default"
    const val MIDNIGHT_ID: String = "midnight"
    const val SIGNAL_ID: String = "signal"
    const val AMBER_ID: String = "amber"
    const val MONO_ID: String = "mono"

    val Default = FlashLauncherIconOption(
        id = DEFAULT_ID,
        label = "Default",
        backgroundStartArgb = 0xFF1F2430,
        backgroundEndArgb = 0xFF171A22,
        boltStartArgb = 0xFF4FD1C2,
        boltEndArgb = 0xFFE8950A,
    )

    val Midnight = FlashLauncherIconOption(
        id = MIDNIGHT_ID,
        label = "Midnight",
        backgroundStartArgb = 0xFF0F172A,
        backgroundEndArgb = 0xFF090D18,
        boltStartArgb = 0xFF67E8F9,
        boltEndArgb = 0xFF2563EB,
    )

    val Signal = FlashLauncherIconOption(
        id = SIGNAL_ID,
        label = "Signal",
        backgroundStartArgb = 0xFF0B3D2E,
        backgroundEndArgb = 0xFF06231B,
        boltStartArgb = 0xFFF0FDFA,
        boltEndArgb = 0xFF10B981,
    )

    val Amber = FlashLauncherIconOption(
        id = AMBER_ID,
        label = "Amber",
        backgroundStartArgb = 0xFF2B1E12,
        backgroundEndArgb = 0xFF17100A,
        boltStartArgb = 0xFFFEF08A,
        boltEndArgb = 0xFFF59E0B,
    )

    val Mono = FlashLauncherIconOption(
        id = MONO_ID,
        label = "Mono",
        backgroundStartArgb = 0xFF18181B,
        backgroundEndArgb = 0xFF09090B,
        boltStartArgb = 0xFFFFFFFF,
        boltEndArgb = 0xFFA1A1AA,
    )

    val all: List<FlashLauncherIconOption> = listOf(Default, Midnight, Signal, Amber, Mono)
}
