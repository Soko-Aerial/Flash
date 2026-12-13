package com.transfer.flash.ui.chat

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import com.transfer.flash.ui.theme.FlashPopupMenuTokens
import kotlin.math.min

/**
 * Allocation-free pure geometry, placement, and stagger-motion math for [FlashPopupMenu]
 * (`UI-079` / `M1`, ADR-389).
 */
public object FlashPopupMenuMath {
    private const val OPEN_ALPHA_RAMP: Float = 4f
    private const val DISABLED_ITEM_ALPHA: Float = 0.45f
    private const val MIN_SWITCH_PROGRESS: Float = 0.001f

    /** Resolved popup anchor coordinates and viewport cap computed once per layout pass. */
    @Immutable
    public data class Placement(
        val x: Int,
        val y: Int,
        val shownAbove: Boolean,
        val maxHeightPx: Int,
    )

    /**
     * Pre-allocated per-menu animation output holder updated in place during draw/graphics phases.
     */
    public class ContainerState(
        public var clipFraction: Float = 0f,
        public var alpha: Float = 0f,
        public var translationYPx: Float = 0f,
    )

    /**
     * Pre-allocated per-row animation output holder updated in place inside row graphics layers.
     */
    public class ItemState(
        public var alpha: Float = 0f,
        public var translationYPx: Float = 0f,
    )

    /**
     * Computes open duration in milliseconds (`min(360, 150 + 16 * itemCount)`).
     */
    public fun openDurationMs(itemCount: Int): Int {
        if (itemCount <= 0) return FlashPopupMenuTokens.openBaseDurationMs
        return (FlashPopupMenuTokens.openBaseDurationMs + FlashPopupMenuTokens.openPerItemDurationMs * itemCount)
            .coerceAtMost(FlashPopupMenuTokens.openMaxDurationMs)
    }

    /**
     * Quadratic decelerate curve (`1 - (1 - t)^2`) clamped cleanly to `[0, 1]`.
     */
    public fun decelerate(t: Float): Float {
        val clamped = t.coerceIn(0f, 1f)
        val inv = 1f - clamped
        return 1f - inv * inv
    }

    /**
     * Resolves popup scale/reveal origin anchored to the trigger edge in [layoutDirection] and
     * flipped to bottom when [shownAbove] is true.
     */
    public fun transformOrigin(
        layoutDirection: LayoutDirection,
        shownAbove: Boolean,
    ): TransformOrigin {
        val pivotX = if (layoutDirection == LayoutDirection.Rtl) 0f else 1f
        val pivotY = if (shownAbove) 1f else 0f
        return TransformOrigin(pivotX, pivotY)
    }

    /**
     * Computes popup container width in pixels bounded by `[minWidthPx, min(maxWidthPx, windowWidthPx - horizontalMarginTotalPx)]`.
     */
    public fun widthPx(
        desiredContentWidthPx: Int,
        windowWidthPx: Int,
        minWidthPx: Int,
        maxWidthPx: Int,
        horizontalMarginTotalPx: Int,
    ): Int {
        val windowCap = (windowWidthPx - horizontalMarginTotalPx).coerceAtLeast(1)
        val effectiveMax = min(maxWidthPx.coerceAtLeast(1), windowCap).coerceAtLeast(1)
        val effectiveMin = min(minWidthPx.coerceAtLeast(1), effectiveMax)
        return desiredContentWidthPx.coerceIn(effectiveMin, effectiveMax)
    }

    /**
     * Places a measured [popupSize] relative to [anchorBounds] within [windowSize], flipping above
     * the anchor when space below is insufficient and clamping within safe [edgeMarginPx].
     * A [rowStartInsetPx] anchors a context menu at the row start with no button gap.
     */
    public fun place(
        anchorBounds: IntRect,
        popupSize: IntSize,
        windowSize: IntSize,
        edgeMarginPx: Int,
        anchorGapPx: Int,
        layoutDirection: LayoutDirection,
        rowStartInsetPx: Int? = null,
    ): Placement {
        val safeWindowW = windowSize.width.coerceAtLeast(1)
        val safeWindowH = windowSize.height.coerceAtLeast(1)
        val safeMargin = edgeMarginPx.coerceAtLeast(0)
        val safeGap = if (rowStartInsetPx == null) anchorGapPx.coerceAtLeast(0) else 0
        val rtl = layoutDirection == LayoutDirection.Rtl
        val desiredX = when {
            rowStartInsetPx == null -> if (rtl) anchorBounds.left else anchorBounds.right - popupSize.width
            rtl -> anchorBounds.right - rowStartInsetPx - popupSize.width
            else -> anchorBounds.left + rowStartInsetPx
        }
        val maxX = safeWindowW - safeMargin - popupSize.width
        val clampedX = if (maxX >= safeMargin) {
            desiredX.coerceIn(safeMargin, maxX)
        } else {
            ((safeWindowW - popupSize.width) / 2).coerceIn(0, (safeWindowW - popupSize.width).coerceAtLeast(0))
        }

        val maxHeightPx = (safeWindowH - safeMargin * 2).coerceAtLeast(1)
        val clampedHeight = popupSize.height.coerceIn(0, maxHeightPx)

        val belowY = anchorBounds.bottom + safeGap
        val spaceBelow = (safeWindowH - safeMargin - belowY).coerceAtLeast(0)
        val aboveBottom = anchorBounds.top - safeGap
        val spaceAbove = (aboveBottom - safeMargin).coerceAtLeast(0)

        val shownAbove = when {
            clampedHeight <= spaceBelow -> false
            clampedHeight <= spaceAbove -> true
            else -> spaceAbove > spaceBelow
        }

        val maxY = (safeWindowH - safeMargin - clampedHeight).coerceAtLeast(safeMargin)
        val rawY = if (!shownAbove) belowY else aboveBottom - clampedHeight
        val clampedY = rawY.coerceIn(safeMargin, maxY)

        return Placement(
            x = clampedX,
            y = clampedY,
            shownAbove = shownAbove,
            maxHeightPx = maxHeightPx,
        )
    }

    /**
     * Populates [out] with continuous container clip fraction, alpha, and exit translation without
     * allocating objects per frame. Supports smooth mid-flight reversal (`<= 2%` step).
     */
    public fun fillContainer(
        progress: Float,
        opening: Boolean,
        shownAbove: Boolean,
        reduceMotion: Boolean,
        exitOffsetYPx: Float,
        out: ContainerState,
        closeStartProgress: Float = 1f,
        closeStartClipFraction: Float = 1f,
        reopenFromAlpha: Float? = null,
        reopenStartProgress: Float = 0f,
    ) {
        val p = progress.coerceIn(0f, 1f)
        if (reduceMotion) {
            out.clipFraction = 1f
            out.alpha = p
            out.translationYPx = 0f
            return
        }

        val signedExitOffset = if (shownAbove) -exitOffsetYPx else exitOffsetYPx
        if (opening) {
            if (reopenFromAlpha != null && reopenStartProgress in MIN_SWITCH_PROGRESS..0.999f) {
                val t = ((p - reopenStartProgress) / (1f - reopenStartProgress)).coerceIn(0f, 1f)
                val remainingAtSwitch = (reopenStartProgress / closeStartProgress.coerceAtLeast(MIN_SWITCH_PROGRESS))
                    .coerceIn(0f, 1f)
                val startY = (1f - remainingAtSwitch) * signedExitOffset
                out.clipFraction = lerp(closeStartClipFraction.coerceIn(0f, 1f), 1f, t)
                out.alpha = lerp(reopenFromAlpha.coerceIn(0f, 1f), 1f, t)
                out.translationYPx = lerp(startY, 0f, t)
            } else {
                out.clipFraction = p
                out.alpha = (p * OPEN_ALPHA_RAMP).coerceIn(0f, 1f)
                out.translationYPx = 0f
            }
        } else {
            val startP = closeStartProgress.coerceIn(MIN_SWITCH_PROGRESS, 1f)
            val remaining = (p / startP).coerceIn(0f, 1f)
            val startAlpha = (startP * OPEN_ALPHA_RAMP).coerceIn(0f, 1f)
            out.clipFraction = closeStartClipFraction.coerceIn(0f, 1f)
            out.alpha = remaining * startAlpha
            out.translationYPx = (1f - remaining) * signedExitOffset
        }
    }

    /**
     * Populates [out] with per-item staggered alpha and enter Y offset without allocating per frame.
     */
    public fun fillItem(
        progress: Float,
        index: Int,
        itemCount: Int,
        shownAbove: Boolean,
        reduceMotion: Boolean,
        enterOffsetYPx: Float,
        enabled: Boolean,
        out: ItemState,
        waveLength: Float = FlashPopupMenuTokens.itemStaggerWaveLength,
    ) {
        val p = progress.coerceIn(0f, 1f)
        val baseAlpha = if (enabled) 1f else DISABLED_ITEM_ALPHA
        if (reduceMotion) {
            out.alpha = p * baseAlpha
            out.translationYPx = 0f
            return
        }

        val safeCount = itemCount.coerceAtLeast(1)
        val clampedIndex = index.coerceIn(0, safeCount - 1)
        val effectiveIndex = if (shownAbove) (safeCount - 1 - clampedIndex) else clampedIndex
        val safeWave = waveLength.coerceAtLeast(0.01f)
        val itemProgress = ((p * (safeCount + safeWave) - effectiveIndex) / safeWave).coerceIn(0f, 1f)
        val signedOffset = if (shownAbove) -enterOffsetYPx else enterOffsetYPx

        out.alpha = itemProgress * baseAlpha
        // The label crosses its resting position once, then settles. Keep opacity and clipping
        // monotonic and reuse the cascade clock so interruption simply retraces the same curve.
        val squared = itemProgress * itemProgress
        val rebound = 1f - FlashPopupMenuTokens.itemReboundStrength * squared * squared
        out.translationYPx = (1f - itemProgress) * signedOffset * rebound
    }

    private fun lerp(start: Float, stop: Float, fraction: Float): Float =
        start + (stop - start) * fraction
}
