package com.transfer.flash.desktop

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.transfer.flash.core.messaging.model.FlashMessageGroupPosition
import com.transfer.flash.ui.chat.FlashBubbleCorners
import com.transfer.flash.ui.theme.FlashBubbleShape
import com.transfer.flash.ui.theme.FlashShapes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopBubbleShapeTest {

    @Test
    fun `tailed shapes build valid outlines in LTR and RTL including tiny sizes`() {
        val density = Density(2f)
        for (size in listOf(Size(300f, 100f), Size(20f, 16f), Size(0f, 0f))) {
            for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                for (shape in listOf(
                    FlashShapes.bubbleIncomingTail,
                    FlashShapes.bubbleOutgoingTail,
                    FlashShapes.bubbleIncomingBottomTail,
                    FlashShapes.bubbleOutgoingBottomTail,
                )) {
                    val outline = shape.createOutline(size, dir, density)
                    assertTrue(outline is Outline.Generic)
                    val bounds = outline.path.getBounds()
                    assertFalse(bounds.left.isNaN() || bounds.top.isNaN() || bounds.right.isNaN() || bounds.bottom.isNaN())
                }
            }
        }
    }

    @Test
    fun `non-tailed shapes produce Outline Rounded matching LTR and RTL corner table`() {
        val density = Density(2f)
        for (minimalChrome in listOf(false, true)) {
            for (ultraLowUi in listOf(false, true)) {
                for (position in FlashMessageGroupPosition.entries) {
                    for (outgoing in listOf(false, true)) {
                        val shape = FlashBubbleCorners.shapeFor(position, outgoing, minimalChrome, ultraLowUi)
                        val expectsTail = !ultraLowUi && !minimalChrome &&
                            (position == FlashMessageGroupPosition.SINGLE || position == FlashMessageGroupPosition.BOTTOM)
                        if (expectsTail) {
                            assertTrue(shape is FlashBubbleShape)
                            continue
                        }
                        assertTrue(shape is RoundedCornerShape)
                        for ((dir, rtl) in listOf(LayoutDirection.Ltr to false, LayoutDirection.Rtl to true)) {
                            val outline = shape.createOutline(Size(300f, 120f), dir, density)
                            assertTrue(outline is Outline.Rounded, "Expected Outline.Rounded for $position/$outgoing/$dir")
                            val corners = FlashBubbleCorners.radii(position, outgoing, rtl, minimalChrome, ultraLowUi)
                            val rr = outline.roundRect
                            with(density) {
                                assertEquals(corners.topLeft.toPx(), rr.topLeftCornerRadius.x, 0.01f)
                                assertEquals(corners.topRight.toPx(), rr.topRightCornerRadius.x, 0.01f)
                                assertEquals(corners.bottomRight.toPx(), rr.bottomRightCornerRadius.x, 0.01f)
                                assertEquals(corners.bottomLeft.toPx(), rr.bottomLeftCornerRadius.x, 0.01f)
                            }
                        }
                    }
                }
            }
        }
    }
}
