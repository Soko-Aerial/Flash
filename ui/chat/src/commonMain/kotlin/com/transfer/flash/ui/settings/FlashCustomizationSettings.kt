package com.transfer.flash.ui.settings

import com.transfer.flash.core.common.perf.FlashPerformanceMode

/**
 * C2 (docs/plans/CHAT-CUSTOMIZATION-PORT.md): Settings → Appearance → "Animations".
 *
 * The [token] is the value stored under `reduce_motion_override` on **both** hosts. The strings are
 * Android's existing `FlashSettingsDataStore.MOTION_OVERRIDE_*` vocabulary ("on" means "always
 * reduce"); they must never change, because a renamed token would silently reset every user.
 */
enum class FlashMotionPreference(val token: String) {
    /** Follow the operating system's reduce-motion setting. */
    System("system"),

    /** Always reduce motion in Flash. */
    Reduced("on"),

    /**
     * Allow motion even when the OS asks for less (owner Q2, 2026-12-01: the explicit in-app choice
     * wins). LOW and ULTRA_LOW still reduce: the tier is a floor (`FlashMotionPolicy`).
     */
    Full("off"),
    ;

    /** The tri-state `FlashMotionPolicy.resolveReduceMotion` takes: null follows the platform. */
    val forcesReduce: Boolean?
        get() = when (this) {
            System -> null
            Reduced -> true
            Full -> false
        }

    companion object {
        /** Unknown, empty or corrupt values fall back to [System] (plan D2: forgiving codecs). */
        fun fromToken(token: String?): FlashMotionPreference =
            entries.firstOrNull { it.token == token } ?: System
    }
}

/**
 * C1 (docs/plans/CHAT-CUSTOMIZATION-PORT.md): the desktop "Interface size" steps.
 *
 * The stored `ui_scale` is a density multiplier clamped to 0.75..1.5 (AD-1). The row offers fixed
 * steps; a stored value between steps (written before this row existed) is shown on its nearest step
 * and kept until the user picks another.
 */
object FlashInterfaceScale {
    const val DEFAULT: Float = 1.0f
    const val MIN: Float = 0.75f
    const val MAX: Float = 1.5f

    /** The six steps of the plan's contract (section 2, C1). */
    val STEPS: List<Float> = listOf(0.75f, 0.85f, 1.0f, 1.15f, 1.25f, 1.5f)

    /** A finite value clamped to [MIN]..[MAX]; NaN, infinities and null become [DEFAULT]. */
    fun sanitize(value: Float?): Float =
        if (value == null || value.isNaN() || value.isInfinite()) DEFAULT else value.coerceIn(MIN, MAX)

    /** The step closest to [value] (ties go to the smaller step). */
    fun nearestStep(value: Float): Float {
        val clean = sanitize(value)
        var best = STEPS.first()
        for (step in STEPS) {
            if (kotlin.math.abs(step - clean) < kotlin.math.abs(best - clean) - 1e-4f) best = step
        }
        return best
    }

    /** The next larger step, or [MAX] at the top (Ctrl+Plus). */
    fun larger(value: Float): Float {
        val clean = sanitize(value)
        return STEPS.firstOrNull { it > clean + 1e-4f } ?: MAX
    }

    /** The next smaller step, or [MIN] at the bottom (Ctrl+Minus). */
    fun smaller(value: Float): Float {
        val clean = sanitize(value)
        return STEPS.lastOrNull { it < clean - 1e-4f } ?: MIN
    }

    /** "75 %", "100 %", "115 %". */
    fun label(value: Float): String = "${kotlin.math.round(sanitize(value) * 100f).toInt()} %"

    /**
     * The desktop window's minimum size in AWT units for [baseMinDp] at this [scale], never larger
     * than [maxUnits] (the screen's usable size; 0 = unknown), so a large interface on a small screen
     * can still be resized to fit (plan C1 edge case: 150 % on 1366 x 768).
     *
     * AWT window sizes are in the OS's scaled units, which Compose Desktop treats as 1 dp
     * (`WindowState.size` is a `DpSize` applied unchanged), so the OS display scale must **not**
     * be multiplied in. Before 2026-12-05 it was, and a 150 % display got a 960 x 720 minimum.
     */
    fun minimumWindowUnits(baseMinDp: Int, scale: Float, maxUnits: Int): Int {
        val wanted = kotlin.math.ceil(baseMinDp * sanitize(scale)).toInt()
        return if (maxUnits > 0) wanted.coerceAtMost(maxUnits) else wanted
    }
}

/** Plain-language wording for the C1 and C2 rows, kept pure so the tests can pin every sentence. */
object FlashCustomizationCopy {
    const val INTERFACE_SIZE_TITLE: String = "Interface size"
    const val INTERFACE_SIZE_SUBTITLE: String =
        "Makes everything in this window larger or smaller. Ctrl+Plus, Ctrl+Minus and Ctrl+0 work too."
    const val INTERFACE_SIZE_RESET: String = "Reset to 100 %"

    const val ANIMATIONS_TITLE: String = "Animations"
    const val ANIMATIONS_TIER_LOCKED: String = "Reduced by Performance mode"
    const val ANIMATIONS_OVERRIDING_SYSTEM: String =
        "Your system asks for less motion; Flash is following your choice here."

    fun motionLabel(preference: FlashMotionPreference): String = when (preference) {
        FlashMotionPreference.System -> "System"
        FlashMotionPreference.Reduced -> "Reduced"
        FlashMotionPreference.Full -> "Full"
    }

    /** True when the device tier forces reduced motion, so the row is shown disabled. */
    fun motionLockedByTier(tier: FlashPerformanceMode): Boolean = tier.reduceMotion

    fun motionSubtitle(
        preference: FlashMotionPreference,
        tier: FlashPerformanceMode,
        systemReduceMotion: Boolean,
    ): String = when {
        motionLockedByTier(tier) -> ANIMATIONS_TIER_LOCKED
        preference == FlashMotionPreference.Full && systemReduceMotion -> ANIMATIONS_OVERRIDING_SYSTEM
        preference == FlashMotionPreference.System && systemReduceMotion ->
            "Following your system, which asks for less motion"
        preference == FlashMotionPreference.System -> "Following your system setting"
        preference == FlashMotionPreference.Reduced -> "Fewer animations everywhere in Flash"
        else -> "All animations, even when your system asks for less"
    }

    /** The Translucent chat bars subtitle when the OS switch, not Flash, keeps the bars solid. */
    const val CHROME_GLASS_SYSTEM_TRANSPARENCY_OFF: String =
        "Solid while Windows transparency effects are off"

    /** The bars blur the messages behind them (ADR-403). */
    const val CHROME_GLASS_BLURRED: String = "Blurred behind the chat header and composer"

    /** This device cannot blur cheaply, so the bars are a soft tint instead. */
    const val CHROME_GLASS_TINTED: String = "Tinted on this device"
}

/** Stable send_by_enter values for both hosts. */
enum class FlashEnterMode(val token: String, val label: String) {
    Platform("platform", "Platform default"),
    Enter("enter", "Enter sends"),
    CtrlEnter("ctrl_enter", "Enter adds a line");

    companion object {
        /** Older installations and unknown tokens retain platform shortcuts. */
        fun fromToken(token: String?): FlashEnterMode = entries.firstOrNull { it.token == token } ?: Platform
    }
}
