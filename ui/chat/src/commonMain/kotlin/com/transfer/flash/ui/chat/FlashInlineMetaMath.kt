package com.transfer.flash.ui.chat

import com.transfer.flash.ui.theme.FlashDimensions
import kotlin.math.ceil

/**
 * Pure layout math deciding whether a message bubble's timestamp/status metadata row sits inline
 * on the last line of text or wraps to a trailing new line below it (B2, D3, ADR-388).
 */
object FlashInlineMetaMath {

    // Leave a visible gutter on the opposite side even in narrow panes.
    private const val WITH_TIME_FRACTION = 0.92f

    /** Additional width is for the clock, never a reason to expand an already short line. */
    internal fun withTimeLimit(parent: Int, reserve: Int, absoluteCap: Int): Int {
        val body = (parent * FlashDimensions.bubbleMaxWidthFraction).toInt().coerceAtMost(absoluteCap)
        // Near the desktop cap share the remaining space equally. Otherwise the body
        // would jump by the entire reserve when a resize first hits the cap.
        val extra = minOf(reserve, (absoluteCap - body) / 2)
        return minOf((parent * WITH_TIME_FRACTION).toInt(), body + extra)
    }

    /** Invert the gutter, fixed reserve and half-remaining-space limits to within one pixel. */
    internal fun readingLimit(limit: Int, reserve: Int, absoluteCap: Int): Int = maxOf(
        (limit * FlashDimensions.bubbleMaxWidthFraction / WITH_TIME_FRACTION).toInt(),
        limit - reserve,
        limit - (absoluteCap - limit),
    )

    enum class Mode {
        INLINE,
        NEW_LINE,
        INLINE_WITH_REACTIONS,
        REACTIONS_ROW,
        DOCKED,
    }

    const val MAX_IN_BUBBLE_REACTION_CHIPS: Int = 3

    /**
     * Placement result including an optional in-bubble reaction row (`B7`, `D8`):
     * - [reactionsY] is `-1` when no reactions are placed inside the bubble (`INLINE`/`NEW_LINE`/`DOCKED`).
     */
    data class ReactionPlacement(
        val mode: Mode,
        val bubbleContentWidthPx: Int,
        val totalHeightPx: Int,
        val reactionsX: Int,
        val reactionsY: Int,
        val metaX: Int,
        val metaY: Int,
    )

    /**
     * Pure gate deciding when reactions should render inside the bubble instead of the external dock.
     */
    fun isInBubbleReactionsEligible(
        reactionCount: Int,
        hasText: Boolean,
        hasMedia: Boolean,
        hasFiles: Boolean,
        hasVoice: Boolean,
        hasCall: Boolean,
        hasInvite: Boolean,
        isEmojiOnly: Boolean,
        minimalChrome: Boolean,
        ultraLowUi: Boolean,
        fontScale: Float = 1f,
    ): Boolean {
        if (reactionCount <= 0 || !hasText) return false
        if (minimalChrome || ultraLowUi || isEmojiOnly) return false
        if (hasMedia || hasFiles || hasVoice || hasCall || hasInvite) return false
        val maxChips = if (fontScale >= 1.5f) 2 else MAX_IN_BUBBLE_REACTION_CHIPS
        return reactionCount <= maxChips
    }

    /**
     * Placement result in layout pixel coordinates:
     * - [bubbleContentWidthPx] is the resolved content width inside bubble padding.
     * - [totalHeightPx] is the combined height of text and meta.
     * - [metaX] is the resolved physical left coordinate of the meta row (0 in RTL, flush end in LTR).
     * - [metaY] is the vertical coordinate of the meta row.
     */
    data class Placement(
        val mode: Mode,
        val bubbleContentWidthPx: Int,
        val totalHeightPx: Int,
        val metaX: Int,
        val metaY: Int,
    )

    /**
     * Computes whether [metaWidth] + [gap] fits after [lastLineRight] within [lastLineWidthLimit].
     *
     * For RTL layouts, [lastLineRight] is measured from the visual start (right) edge inward.
     */
    fun place(
        lastLineRight: Float,
        lastLineWidthLimit: Int,
        metaWidth: Int,
        gap: Int,
        rtl: Boolean,
        textWidth: Int = ceil(lastLineRight.coerceAtLeast(0f)).toInt(),
        textHeight: Int = 0,
        metaHeight: Int = 0,
        lastLineTop: Int = 0,
        lastLineBottom: Int = textHeight,
        newLineGap: Int = 0,
        forceNewLine: Boolean = false,
        stretchToLimit: Boolean = false,
    ): Placement {
        val safeLimit = lastLineWidthLimit.coerceAtLeast(0)
        val safeMetaW = metaWidth.coerceAtLeast(0)
        val safeMetaH = metaHeight.coerceAtLeast(0)
        val safeGap = gap.coerceAtLeast(0)
        val safeNewLineGap = newLineGap.coerceAtLeast(0)
        val safeTextH = textHeight.coerceAtLeast(0)
        val safeTextW = textWidth.coerceAtLeast(0).coerceAtMost(if (safeLimit > 0) safeLimit else Int.MAX_VALUE)
        val occupiedFromStart = ceil(lastLineRight.coerceAtLeast(0f)).toInt()
        val inlineRequiredWidth = occupiedFromStart + safeGap + safeMetaW

        val inlineFits = !forceNewLine &&
            safeLimit > 0 &&
            inlineRequiredWidth <= safeLimit

        return if (inlineFits) {
            val contentWidth = if (stretchToLimit) {
                maxOf(safeLimit, safeTextW, inlineRequiredWidth)
            } else {
                maxOf(safeTextW, inlineRequiredWidth)
            }
            val lineSpan = lastLineBottom - lastLineTop
            val centeredY = if (lineSpan > 0) {
                lastLineTop + (lineSpan - safeMetaH) / 2
            } else {
                safeTextH - safeMetaH
            }
            val metaY = centeredY.coerceAtLeast(0)
            val totalHeight = maxOf(safeTextH, metaY + safeMetaH)
            val metaX = if (rtl) 0 else (contentWidth - safeMetaW).coerceAtLeast(0)
            Placement(
                mode = Mode.INLINE,
                bubbleContentWidthPx = contentWidth,
                totalHeightPx = totalHeight,
                metaX = metaX,
                metaY = metaY,
            )
        } else {
            val contentWidth = if (stretchToLimit && safeLimit > 0) {
                maxOf(safeLimit, safeTextW, safeMetaW)
            } else {
                maxOf(safeTextW, safeMetaW)
            }
            val metaY = safeTextH + safeNewLineGap
            val totalHeight = metaY + safeMetaH
            val metaX = if (rtl) 0 else (contentWidth - safeMetaW).coerceAtLeast(0)
            Placement(
                mode = Mode.NEW_LINE,
                bubbleContentWidthPx = contentWidth,
                totalHeightPx = totalHeight,
                metaX = metaX,
                metaY = metaY,
            )
        }
    }

    /**
     * Computes combined placement for body text, optional compact in-bubble reaction chips, and the
     * timestamp/status metadata row (`B7`, `D8`):
     * 1. No reactions -> delegates to [place] (`INLINE` / `NEW_LINE`).
     * 2. Ineligible or overflowing a single bubble row -> returns `DOCKED`.
     * 3. Fits after last text line alongside meta -> `INLINE_WITH_REACTIONS`.
     * 4. Fits as a dedicated bottom row inside the bubble -> `REACTIONS_ROW` (with meta inline on
     *    that row if space permits, or trailing directly beneath it).
     */
    fun placeWithReactions(
        lastLineRight: Float,
        lastLineWidthLimit: Int,
        metaWidth: Int,
        gap: Int,
        rtl: Boolean,
        reactionsWidth: Int = 0,
        reactionsHeight: Int = 0,
        hasReactions: Boolean = false,
        inBubbleEligible: Boolean = true,
        textWidth: Int = ceil(lastLineRight.coerceAtLeast(0f)).toInt(),
        textHeight: Int = 0,
        metaHeight: Int = 0,
        lastLineTop: Int = 0,
        lastLineBottom: Int = textHeight,
        newLineGap: Int = 0,
        reactionsGap: Int = newLineGap,
        forceNewLine: Boolean = false,
        stretchToLimit: Boolean = false,
    ): ReactionPlacement {
        if (!hasReactions || reactionsWidth <= 0) {
            val base = place(
                lastLineRight = lastLineRight,
                lastLineWidthLimit = lastLineWidthLimit,
                metaWidth = metaWidth,
                gap = gap,
                rtl = rtl,
                textWidth = textWidth,
                textHeight = textHeight,
                metaHeight = metaHeight,
                lastLineTop = lastLineTop,
                lastLineBottom = lastLineBottom,
                newLineGap = newLineGap,
                forceNewLine = forceNewLine,
                stretchToLimit = stretchToLimit,
            )
            return ReactionPlacement(
                mode = base.mode,
                bubbleContentWidthPx = base.bubbleContentWidthPx,
                totalHeightPx = base.totalHeightPx,
                reactionsX = 0,
                reactionsY = -1,
                metaX = base.metaX,
                metaY = base.metaY,
            )
        }

        val safeLimit = lastLineWidthLimit.coerceAtLeast(0)
        val safeMetaW = metaWidth.coerceAtLeast(0)
        val safeMetaH = metaHeight.coerceAtLeast(0)
        val safeReactW = reactionsWidth.coerceAtLeast(0)
        val safeReactH = reactionsHeight.coerceAtLeast(0)
        val safeGap = gap.coerceAtLeast(0)
        val safeNewLineGap = newLineGap.coerceAtLeast(0)
        val safeReactionsGap = reactionsGap.coerceAtLeast(0)
        val safeTextH = textHeight.coerceAtLeast(0)
        val safeTextW = textWidth.coerceAtLeast(0).coerceAtMost(if (safeLimit > 0) safeLimit else Int.MAX_VALUE)

        if (!inBubbleEligible || (safeLimit > 0 && safeReactW > safeLimit)) {
            val base = place(
                lastLineRight = lastLineRight,
                lastLineWidthLimit = safeLimit,
                metaWidth = safeMetaW,
                gap = safeGap,
                rtl = rtl,
                textWidth = safeTextW,
                textHeight = safeTextH,
                metaHeight = safeMetaH,
                lastLineTop = lastLineTop,
                lastLineBottom = lastLineBottom,
                newLineGap = safeNewLineGap,
                forceNewLine = forceNewLine,
                stretchToLimit = stretchToLimit,
            )
            return ReactionPlacement(
                mode = Mode.DOCKED,
                bubbleContentWidthPx = base.bubbleContentWidthPx,
                totalHeightPx = base.totalHeightPx,
                reactionsX = 0,
                reactionsY = -1,
                metaX = base.metaX,
                metaY = base.metaY,
            )
        }

        val occupiedFromStart = ceil(lastLineRight.coerceAtLeast(0f)).toInt()
        val inlineRequired = occupiedFromStart + safeGap + safeReactW + safeGap + safeMetaW
        val inlineFits = !forceNewLine && safeLimit > 0 && inlineRequired <= safeLimit

        if (inlineFits) {
            val contentWidth = if (stretchToLimit) {
                maxOf(safeLimit, safeTextW, inlineRequired)
            } else {
                maxOf(safeTextW, inlineRequired)
            }
            val lineSpan = lastLineBottom - lastLineTop
            val centeredMetaY = if (lineSpan > 0) lastLineTop + (lineSpan - safeMetaH) / 2 else safeTextH - safeMetaH
            val centeredReactY = if (lineSpan > 0) lastLineTop + (lineSpan - safeReactH) / 2 else safeTextH - safeReactH
            val metaY = centeredMetaY.coerceAtLeast(0)
            val reactionsY = centeredReactY.coerceAtLeast(0)
            val metaX = if (rtl) 0 else (contentWidth - safeMetaW).coerceAtLeast(0)
            val reactionsX = if (rtl) {
                safeMetaW + safeGap
            } else {
                (metaX - safeGap - safeReactW).coerceAtLeast(occupiedFromStart + safeGap)
            }
            val totalHeight = maxOf(safeTextH, metaY + safeMetaH, reactionsY + safeReactH)
            return ReactionPlacement(
                mode = Mode.INLINE_WITH_REACTIONS,
                bubbleContentWidthPx = contentWidth,
                totalHeightPx = totalHeight,
                reactionsX = reactionsX,
                reactionsY = reactionsY,
                metaX = metaX,
                metaY = metaY,
            )
        }

        val combinedRowWidth = safeReactW + safeGap + safeMetaW
        val rowFitsWithMeta = safeLimit == 0 || combinedRowWidth <= safeLimit
        val rowTop = safeTextH + safeReactionsGap
        return if (rowFitsWithMeta) {
            val contentWidth = if (stretchToLimit && safeLimit > 0) {
                maxOf(safeLimit, safeTextW, combinedRowWidth)
            } else {
                maxOf(safeTextW, combinedRowWidth)
            }
            val rowH = maxOf(safeReactH, safeMetaH)
            val reactionsY = rowTop + ((rowH - safeReactH) / 2).coerceAtLeast(0)
            val metaY = rowTop + ((rowH - safeMetaH) / 2).coerceAtLeast(0)
            val reactionsX = if (rtl) (contentWidth - safeReactW).coerceAtLeast(0) else 0
            val metaX = if (rtl) 0 else (contentWidth - safeMetaW).coerceAtLeast(0)
            ReactionPlacement(
                mode = Mode.REACTIONS_ROW,
                bubbleContentWidthPx = contentWidth,
                totalHeightPx = rowTop + rowH,
                reactionsX = reactionsX,
                reactionsY = reactionsY,
                metaX = metaX,
                metaY = metaY,
            )
        } else {
            val contentWidth = if (stretchToLimit && safeLimit > 0) {
                maxOf(safeLimit, safeTextW, safeReactW, safeMetaW)
            } else {
                maxOf(safeTextW, safeReactW, safeMetaW)
            }
            val reactionsY = rowTop
            val metaY = reactionsY + safeReactH + safeNewLineGap
            val reactionsX = if (rtl) (contentWidth - safeReactW).coerceAtLeast(0) else 0
            val metaX = if (rtl) 0 else (contentWidth - safeMetaW).coerceAtLeast(0)
            ReactionPlacement(
                mode = Mode.REACTIONS_ROW,
                bubbleContentWidthPx = contentWidth,
                totalHeightPx = metaY + safeMetaH,
                reactionsX = reactionsX,
                reactionsY = reactionsY,
                metaX = metaX,
                metaY = metaY,
            )
        }
    }
}
