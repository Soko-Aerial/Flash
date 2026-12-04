package com.transfer.flash.ui.chat

import kotlin.math.ceil

/**
 * Pure layout math deciding whether a message bubble's timestamp/status metadata row sits inline
 * on the last line of text or wraps to a trailing new line below it (B2, D3, ADR-388).
 */
object FlashInlineMetaMath {

    enum class Mode {
        INLINE,
        NEW_LINE,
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
}
