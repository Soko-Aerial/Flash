package com.transfer.flash.ui.chat

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import com.transfer.flash.core.messaging.model.FlashMessageGroupPosition
import com.transfer.flash.ui.theme.FlashShapes

/**
 * Pure corner-radius and tail resolution for grouped message bubbles (B1, ADR-388).
 *
 * Non-tailed positions (`TOP`, `MIDDLE`, and all positions under `minimalChrome` or `ultraLowUi`)
 * resolve to cached [RoundedCornerShape] instances so Compose takes its fast `Outline.Rounded`
 * clip/border path instead of per-bubble path clipping. Tailed `SINGLE` and `BOTTOM` bubbles reuse
 * cached [com.transfer.flash.ui.theme.FlashBubbleShape] instances from [FlashShapes].
 */
object FlashBubbleCorners {

    /** Physical corner radii (in dp for resolved left/right sides) and tail flag. */
    data class Corners(
        val topLeft: Dp,
        val topRight: Dp,
        val bottomRight: Dp,
        val bottomLeft: Dp,
        val hasTail: Boolean,
    )

    private val topOutgoingShape = RoundedCornerShape(
        topStart = FlashShapes.radius20,
        topEnd = FlashShapes.radius20,
        bottomEnd = FlashShapes.bubbleInnerRadius,
        bottomStart = FlashShapes.radius20,
    )
    private val topIncomingShape = RoundedCornerShape(
        topStart = FlashShapes.radius20,
        topEnd = FlashShapes.radius20,
        bottomEnd = FlashShapes.radius20,
        bottomStart = FlashShapes.bubbleInnerRadius,
    )
    private val middleOutgoingShape = RoundedCornerShape(
        topStart = FlashShapes.radius20,
        topEnd = FlashShapes.bubbleInnerRadius,
        bottomEnd = FlashShapes.bubbleInnerRadius,
        bottomStart = FlashShapes.radius20,
    )
    private val middleIncomingShape = RoundedCornerShape(
        topStart = FlashShapes.bubbleInnerRadius,
        topEnd = FlashShapes.radius20,
        bottomEnd = FlashShapes.radius20,
        bottomStart = FlashShapes.bubbleInnerRadius,
    )
    private val bottomMinimalOutgoingShape = RoundedCornerShape(
        topStart = FlashShapes.radius20,
        topEnd = FlashShapes.bubbleInnerRadius,
        bottomEnd = FlashShapes.radius20,
        bottomStart = FlashShapes.radius20,
    )
    private val bottomMinimalIncomingShape = RoundedCornerShape(
        topStart = FlashShapes.bubbleInnerRadius,
        topEnd = FlashShapes.radius20,
        bottomEnd = FlashShapes.radius20,
        bottomStart = FlashShapes.radius20,
    )

    /**
     * Resolves the physical left/right corner radii and tail visibility for a bubble at
     * [position] given sender direction [outgoing], resolved layout direction [rtl], and the
     * active chrome/tier gates ([minimalChrome], [ultraLowUi]).
     */
    fun radii(
        position: FlashMessageGroupPosition,
        outgoing: Boolean,
        rtl: Boolean,
        minimalChrome: Boolean,
        ultraLowUi: Boolean,
    ): Corners {
        if (ultraLowUi) {
            return Corners(
                topLeft = FlashShapes.radius12,
                topRight = FlashShapes.radius12,
                bottomRight = FlashShapes.radius12,
                bottomLeft = FlashShapes.radius12,
                hasTail = false,
            )
        }
        val outer = FlashShapes.radius20
        val inner = FlashShapes.bubbleInnerRadius
        val senderTop = if (position == FlashMessageGroupPosition.MIDDLE || position == FlashMessageGroupPosition.BOTTOM) {
            inner
        } else {
            outer
        }
        val senderBottom = if (position == FlashMessageGroupPosition.TOP || position == FlashMessageGroupPosition.MIDDLE) {
            inner
        } else {
            outer
        }
        val hasTail = !minimalChrome &&
            (position == FlashMessageGroupPosition.SINGLE || position == FlashMessageGroupPosition.BOTTOM)

        val senderOnRight = if (rtl) !outgoing else outgoing
        return if (senderOnRight) {
            Corners(
                topLeft = outer,
                topRight = senderTop,
                bottomRight = senderBottom,
                bottomLeft = outer,
                hasTail = hasTail,
            )
        } else {
            Corners(
                topLeft = senderTop,
                topRight = outer,
                bottomRight = outer,
                bottomLeft = senderBottom,
                hasTail = hasTail,
            )
        }
    }

    /**
     * Returns the pre-allocated [Shape] matching [position], [outgoing], [minimalChrome], and
     * [ultraLowUi]. RTL mirroring is handled natively by Compose `LayoutDirection` inside both
     * [RoundedCornerShape] and [com.transfer.flash.ui.theme.FlashBubbleShape].
     */
    fun shapeFor(
        position: FlashMessageGroupPosition,
        outgoing: Boolean,
        minimalChrome: Boolean,
        ultraLowUi: Boolean = false,
    ): Shape {
        if (ultraLowUi) return FlashShapes.attachment
        if (minimalChrome) {
            return when (position) {
                FlashMessageGroupPosition.SINGLE -> FlashShapes.bubbleGrouped
                FlashMessageGroupPosition.TOP -> if (outgoing) topOutgoingShape else topIncomingShape
                FlashMessageGroupPosition.MIDDLE -> if (outgoing) middleOutgoingShape else middleIncomingShape
                FlashMessageGroupPosition.BOTTOM -> if (outgoing) bottomMinimalOutgoingShape else bottomMinimalIncomingShape
            }
        }
        return when (position) {
            FlashMessageGroupPosition.SINGLE -> if (outgoing) FlashShapes.bubbleOutgoingTail else FlashShapes.bubbleIncomingTail
            FlashMessageGroupPosition.TOP -> if (outgoing) topOutgoingShape else topIncomingShape
            FlashMessageGroupPosition.MIDDLE -> if (outgoing) middleOutgoingShape else middleIncomingShape
            FlashMessageGroupPosition.BOTTOM -> if (outgoing) FlashShapes.bubbleOutgoingBottomTail else FlashShapes.bubbleIncomingBottomTail
        }
    }
}
