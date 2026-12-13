package com.transfer.flash.ui.theme

import androidx.compose.animation.core.Easing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Overflow popup menu geometry & motion tokens (`UI-079` / `M1`, ADR-389).
 *
 * Parity: source-derived in EXP-145 (`docs/ui/parity/overflow-menu/geometry.md`) from
 * `Telegram-Android@21f7d10` and `tdesktop@c2d0ad9`; physical 240 fps Android + Desktop 60 Hz
 * captures remain pending (`PARITY-OVF-01..06`, `PARITY-OVF-DESK`, `PARITY-OVF-SIGNOFF`).
 */
@Immutable
public object FlashPopupMenuTokens {
    /**
     * Minimum container width.
     *
     * Parity: source-derived in EXP-145 (`docs/ui/parity/overflow-menu/geometry.md`); physical capture pending (PARITY-OVF-01..05).
     */
    public val minWidth: Dp = 196.dp

    /**
     * Maximum container width before viewport clamping.
     *
     * Parity: source-derived in EXP-145 (`docs/ui/parity/overflow-menu/geometry.md`); physical capture pending (PARITY-OVF-01..05).
     */
    public val maxWidth: Dp = 300.dp

    /**
     * Total horizontal viewport margin subtracted when computing the maximum popup width.
     *
     * Parity: source-derived in EXP-145 (`docs/ui/parity/overflow-menu/geometry.md`); physical capture pending (PARITY-OVF-01..05).
     */
    public val windowHorizontalMarginTotal: Dp = 40.dp

    /**
     * Minimum clearance kept between popup bounds and any window edge.
     *
     * Parity: source-derived in EXP-145 (`docs/ui/parity/overflow-menu/geometry.md`); physical capture pending (PARITY-OVF-01..05).
     */
    public val windowEdgeMargin: Dp = 8.dp

    /**
     * Vertical gap between the trigger anchor bounds and the popup container.
     *
     * Parity: source-derived in EXP-145 (`docs/ui/parity/overflow-menu/geometry.md`); physical capture pending (PARITY-OVF-01..05).
     */
    public val anchorOffsetY: Dp = 4.dp

    /**
     * Container corner radius.
     *
     * Parity: source-derived in EXP-145 (`docs/ui/parity/overflow-menu/geometry.md`); physical capture pending (PARITY-OVF-01..05).
     */
    public val cornerRadius: Dp = 12.dp

    /**
     * Top and bottom internal padding of the popup container.
     *
     * Parity: source-derived in EXP-145 (`docs/ui/parity/overflow-menu/geometry.md`); physical capture pending (PARITY-OVF-01..05).
     */
    public val verticalPadding: Dp = 8.dp

    /**
     * Standard single-line menu row height (`>= 48.dp` touch target).
     *
     * Parity: source-derived in EXP-145 (`docs/ui/parity/overflow-menu/geometry.md`); physical capture pending (PARITY-OVF-01..05).
     */
    public val itemHeight: Dp = 48.dp

    /**
     * Extra vertical allowance when item text wraps onto multiple lines.
     *
     * Parity: source-derived in EXP-145 (`docs/ui/parity/overflow-menu/geometry.md`); physical capture pending (PARITY-OVF-01..05).
     */
    public val itemMultilineExtraHeight: Dp = 8.dp

    /**
     * Horizontal padding inside each menu item row.
     *
     * Parity: source-derived in EXP-145 (`docs/ui/parity/overflow-menu/geometry.md`); physical capture pending (PARITY-OVF-01..05).
     */
    public val itemHorizontalPadding: Dp = 18.dp

    /**
     * Leading icon size inside each menu item row.
     *
     * Parity: source-derived in EXP-145 (`docs/ui/parity/overflow-menu/geometry.md`); physical capture pending (PARITY-OVF-01..05).
     */
    public val iconSize: Dp = 24.dp

    /**
     * Horizontal gap between the leading icon and item label.
     *
     * Parity: source-derived in EXP-145 (`docs/ui/parity/overflow-menu/geometry.md`); physical capture pending (PARITY-OVF-01..05).
     */
    public val iconTextGap: Dp = 19.dp

    /**
     * Corner radius of item hover/press/focus selection highlight.
     *
     * Parity: source-derived in EXP-145 (`docs/ui/parity/overflow-menu/geometry.md`); physical capture pending (PARITY-OVF-01..05).
     */
    public val itemSelectorCornerRadius: Dp = 12.dp

    /**
     * Vertical slot height of the group separator between normal and destructive actions.
     *
     * Parity: source-derived in EXP-145 (`docs/ui/parity/overflow-menu/geometry.md`); physical capture pending (PARITY-OVF-01..05).
     */
    public val separatorHeight: Dp = 6.dp

    /**
     * Elevated surface shadow elevation.
     *
     * Parity: source-derived in EXP-145 (`docs/ui/parity/overflow-menu/geometry.md`); physical capture pending (PARITY-OVF-01..05).
     */
    public val shadowElevation: Dp = 8.dp

    /**
     * Base duration for popup open animation (`150 + 16 * count`).
     *
     * Parity: source-derived in EXP-145 (`docs/ui/parity/overflow-menu/geometry.md`); physical capture pending (PARITY-OVF-01..05).
     */
    public const val openBaseDurationMs: Int = 150

    /**
     * Per-item open duration increment (`16 * count`).
     *
     * Parity: source-derived in EXP-145 (`docs/ui/parity/overflow-menu/geometry.md`); physical capture pending (PARITY-OVF-01..05).
     */
    public const val openPerItemDurationMs: Int = 16

    /**
     * Maximum duration cap for popup open animation.
     *
     * Parity: source-derived in EXP-145 (`docs/ui/parity/overflow-menu/geometry.md`); physical capture pending (PARITY-OVF-01..05).
     */
    public const val openMaxDurationMs: Int = 360

    /**
     * Popup dismiss animation duration.
     *
     * Parity: source-derived in EXP-145 (`docs/ui/parity/overflow-menu/geometry.md`); physical capture pending (PARITY-OVF-01..05).
     */
    public const val closeDurationMs: Int = 150

    /**
     * Stagger wave width for per-item cascade reveal (`AndroidUtilities.cascade(..., 4f)`).
     *
     * Parity: source-derived in EXP-145 (`docs/ui/parity/overflow-menu/geometry.md`); physical capture pending (PARITY-OVF-01..05).
     */
    public const val itemStaggerWaveLength: Float = 4f

    /**
     * Per-item initial vertical settle offset when opening below anchor (flipped when above).
     *
     * Parity: source-derived in EXP-145 (`docs/ui/parity/overflow-menu/geometry.md`); physical capture pending (PARITY-OVF-01..05).
     */
    public val itemEnterOffsetY: Dp = (-6).dp

    /**
     * Strength of the final item rebound, applied to the fourth power of its local progress.
     * Parity: intentional Flash deviation requested by the owner on 2026-12-13 (UI-079).
     */
    public const val itemReboundStrength: Float = 5f

    /**
     * Container vertical exit drift when closing below anchor (flipped when above).
     *
     * Parity: source-derived in EXP-145 (`docs/ui/parity/overflow-menu/geometry.md`); physical capture pending (PARITY-OVF-01..05).
     */
    public val closeExitOffsetY: Dp = (-5).dp

    /**
     * Immediate touch-down press scale on menu items.
     *
     * Parity: source-derived in EXP-145 (`docs/ui/parity/overflow-menu/geometry.md`); physical capture pending (PARITY-OVF-01..05).
     */
    public const val itemPressedScale: Float = 0.97f

    /**
     * Quadratic decelerate easing matching `DecelerateInterpolator` (`1 - (1 - t)^2`).
     *
     * Parity: source-derived in EXP-145 (`docs/ui/parity/overflow-menu/geometry.md`); physical capture pending (PARITY-OVF-01..05).
     */
    public val decelerateEasing: Easing = Easing { fraction ->
        val clamped = fraction.coerceIn(0f, 1f)
        val inv = 1f - clamped
        1f - inv * inv
    }

    /** Pre-allocated popup container shape (12.dp). */
    public val containerShape: RoundedCornerShape = RoundedCornerShape(cornerRadius)

    /** Pre-allocated item selector highlight shape (12.dp). */
    public val itemSelectorShape: RoundedCornerShape = RoundedCornerShape(itemSelectorCornerRadius)
}
