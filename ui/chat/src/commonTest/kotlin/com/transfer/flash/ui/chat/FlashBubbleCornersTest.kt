package com.transfer.flash.ui.chat

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import com.transfer.flash.core.messaging.model.FlashMessageGroupPosition
import com.transfer.flash.ui.theme.FlashBubbleShape
import com.transfer.flash.ui.theme.FlashShapes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FlashBubbleCornersTest {

    private enum class BubbleMode(val minimalChrome: Boolean, val ultraLowUi: Boolean) {
        NORMAL(minimalChrome = false, ultraLowUi = false),
        MINIMAL_CHROME(minimalChrome = true, ultraLowUi = false),
        ULTRA_LOW(minimalChrome = false, ultraLowUi = true),
    }

    @Test
    fun `full 4x2x2x3 table resolves expected outer inner corners and tails`() {
        val outer = FlashShapes.radius20
        val inner = FlashShapes.bubbleInnerRadius
        val ultra = FlashShapes.radius12

        for (mode in BubbleMode.entries) {
            for (position in FlashMessageGroupPosition.entries) {
                for (outgoing in listOf(false, true)) {
                    for (rtl in listOf(false, true)) {
                        val actual = FlashBubbleCorners.radii(
                            position = position,
                            outgoing = outgoing,
                            rtl = rtl,
                            minimalChrome = mode.minimalChrome,
                            ultraLowUi = mode.ultraLowUi,
                        )
                        val label = "pos=$position out=$outgoing rtl=$rtl mode=$mode"
                        if (mode == BubbleMode.ULTRA_LOW) {
                            assertEquals(
                                FlashBubbleCorners.Corners(ultra, ultra, ultra, ultra, hasTail = false),
                                actual,
                                label,
                            )
                        } else {
                            val senderTop = when (position) {
                                FlashMessageGroupPosition.SINGLE, FlashMessageGroupPosition.TOP -> outer
                                FlashMessageGroupPosition.MIDDLE, FlashMessageGroupPosition.BOTTOM -> inner
                            }
                            val senderBottom = when (position) {
                                FlashMessageGroupPosition.SINGLE, FlashMessageGroupPosition.BOTTOM -> outer
                                FlashMessageGroupPosition.TOP, FlashMessageGroupPosition.MIDDLE -> inner
                            }
                            val expectedTail = !mode.minimalChrome &&
                                (position == FlashMessageGroupPosition.SINGLE || position == FlashMessageGroupPosition.BOTTOM)
                            val senderOnRight = if (rtl) !outgoing else outgoing
                            val expected = if (senderOnRight) {
                                FlashBubbleCorners.Corners(
                                    topLeft = outer,
                                    topRight = senderTop,
                                    bottomRight = senderBottom,
                                    bottomLeft = outer,
                                    hasTail = expectedTail,
                                )
                            } else {
                                FlashBubbleCorners.Corners(
                                    topLeft = senderTop,
                                    topRight = outer,
                                    bottomRight = outer,
                                    bottomLeft = senderBottom,
                                    hasTail = expectedTail,
                                )
                            }
                            assertEquals(expected, actual, label)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `only non-minimal SINGLE and BOTTOM bubbles use FlashBubbleShape while rest use fast RoundedCornerShape`() {
        for (mode in BubbleMode.entries) {
            for (position in FlashMessageGroupPosition.entries) {
                for (outgoing in listOf(false, true)) {
                    val shape = FlashBubbleCorners.shapeFor(
                        position = position,
                        outgoing = outgoing,
                        minimalChrome = mode.minimalChrome,
                        ultraLowUi = mode.ultraLowUi,
                    )
                    val expectsTail = !mode.ultraLowUi && !mode.minimalChrome &&
                        (position == FlashMessageGroupPosition.SINGLE || position == FlashMessageGroupPosition.BOTTOM)
                    val density = Density(2f)
                    val shapeSize = Size(300f, 120f)
                    if (expectsTail) {
                        assertTrue(shape is FlashBubbleShape, "Expected FlashBubbleShape for $mode/$position/$outgoing")
                        val expectedTailShape = when (position) {
                            FlashMessageGroupPosition.SINGLE ->
                                if (outgoing) FlashShapes.bubbleOutgoingTail else FlashShapes.bubbleIncomingTail
                            FlashMessageGroupPosition.BOTTOM ->
                                if (outgoing) FlashShapes.bubbleOutgoingBottomTail else FlashShapes.bubbleIncomingBottomTail
                            else -> error("Unexpected tailed position $position")
                        }
                        assertSame(expectedTailShape, shape)
                    } else {
                        assertTrue(shape is RoundedCornerShape, "Expected RoundedCornerShape for $mode/$position/$outgoing")
                        val expectedLtr = FlashBubbleCorners.radii(
                            position = position,
                            outgoing = outgoing,
                            rtl = false,
                            minimalChrome = mode.minimalChrome,
                            ultraLowUi = mode.ultraLowUi,
                        )
                        with(density) {
                            assertEquals(expectedLtr.topLeft.toPx(), shape.topStart.toPx(shapeSize, density), 0.01f, "$mode/$position/$outgoing topStart")
                            assertEquals(expectedLtr.topRight.toPx(), shape.topEnd.toPx(shapeSize, density), 0.01f, "$mode/$position/$outgoing topEnd")
                            assertEquals(expectedLtr.bottomRight.toPx(), shape.bottomEnd.toPx(shapeSize, density), 0.01f, "$mode/$position/$outgoing bottomEnd")
                            assertEquals(expectedLtr.bottomLeft.toPx(), shape.bottomStart.toPx(shapeSize, density), 0.01f, "$mode/$position/$outgoing bottomStart")
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `shape instances are cached and bounded to at most 16`() {
        val seen = LinkedHashSet<Shape>()
        for (mode in BubbleMode.entries) {
            for (position in FlashMessageGroupPosition.entries) {
                for (outgoing in listOf(false, true)) {
                    val first = FlashBubbleCorners.shapeFor(position, outgoing, mode.minimalChrome, mode.ultraLowUi)
                    val second = FlashBubbleCorners.shapeFor(position, outgoing, mode.minimalChrome, mode.ultraLowUi)
                    assertSame(first, second, "Shape must be cached without per-call allocation")
                    seen.add(first)
                }
            }
        }
        assertTrue(seen.size <= 16, "Expected <= 16 cached shapes, got ${seen.size}")
        assertSame(
            FlashShapes.attachment,
            FlashBubbleCorners.shapeFor(FlashMessageGroupPosition.TOP, outgoing = true, minimalChrome = true, ultraLowUi = true),
        )
    }

    @Test
    fun `BOTTOM tailed shape uses inner radius and compares equal by parameters`() {
        assertNotEquals(FlashShapes.bubbleOutgoingTail, FlashShapes.bubbleOutgoingBottomTail)
        assertNotEquals(FlashShapes.bubbleIncomingTail, FlashShapes.bubbleIncomingBottomTail)
        assertEquals(
            FlashShapes.bubbleOutgoingBottomTail,
            FlashBubbleShape(outgoing = true, topInnerCornerRadius = FlashShapes.bubbleInnerRadius),
        )
        assertEquals(
            FlashShapes.bubbleIncomingBottomTail,
            FlashBubbleShape(outgoing = false, topInnerCornerRadius = FlashShapes.bubbleInnerRadius),
        )
    }
}
