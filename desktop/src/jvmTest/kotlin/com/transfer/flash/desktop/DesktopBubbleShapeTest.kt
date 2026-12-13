package com.transfer.flash.desktop

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.text.style.TextDirection
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashSpacing
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.transfer.flash.core.messaging.model.FlashMessageGroupPosition
import com.transfer.flash.core.messaging.model.FlashMessageUi
import com.transfer.flash.ui.chat.FlashBubbleCorners
import com.transfer.flash.ui.chat.FlashMessageBubble
import com.transfer.flash.ui.theme.FlashBubbleShape
import com.transfer.flash.ui.theme.FlashShapes
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.ui.theme.rememberFlashMotion
import javax.swing.SwingUtilities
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

    private fun measureBubbleHeight(
        message: FlashMessageUi,
        ultraLowUi: Boolean = false,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        searchQuery: String? = null,
        paneWidth: Int = 340,
        bodyOnly: Boolean = false,
    ): Int {
        var measuredHeight = -1
        lateinit var scene: ImageComposeScene
        SwingUtilities.invokeAndWait {
            scene = ImageComposeScene(width = 360, height = 240, density = Density(1f)) {
                CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                    FlashTheme(
                        ultraLowUi = ultraLowUi,
                        motion = rememberFlashMotion(reduceMotion = true),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(paneWidth.dp)
                                .onGloballyPositioned { measuredHeight = it.size.height },
                        ) {
                            if (bodyOnly) {
                                // Compare with the same script and font. Arabic fallback glyphs can
                                // have a taller line box even when no clock is present.
                                FlashText(
                                    text = message.text,
                                    style = FlashTheme.typography.bodyDefault.copy(textDirection = TextDirection.Content),
                                    modifier = Modifier.padding(top = FlashSpacing.space8, bottom = FlashSpacing.space4),
                                )
                            } else FlashMessageBubble(
                                message = message,
                                onOpenActions = {},
                                searchQuery = searchQuery,
                                suppressSenderHeader = true,
                            )
                        }
                    }
                }
            }
        }
        try {
            SwingUtilities.invokeAndWait {
                scene.render(0L)?.close()
            }
        } finally {
            SwingUtilities.invokeAndWait { scene.close() }
        }
        return measuredHeight
    }

    @Test
    fun `inline time makes short bubble shorter than ultraLowUi and trailing newline`() {
        val shortMsg = FlashMessageUi(
            id = "m-short",
            senderName = "Alex",
            senderInitials = "AL",
            timeLabel = "10:30",
            text = "ok",
            isMine = false,
        )
        val trailingNewlineMsg = shortMsg.copy(id = "m-nl", text = "ok\n")
        val rtlMsg = shortMsg.copy(id = "m-rtl", text = "نعم")

        val inlineHeight = measureBubbleHeight(shortMsg, ultraLowUi = false)
        val ultraLowHeight = measureBubbleHeight(shortMsg, ultraLowUi = true)
        val newlineHeight = measureBubbleHeight(trailingNewlineMsg, ultraLowUi = false)
        val searchHeight = measureBubbleHeight(shortMsg, ultraLowUi = false, searchQuery = "ok")
        val rtlInlineHeight = measureBubbleHeight(rtlMsg, ultraLowUi = false, layoutDirection = LayoutDirection.Rtl)

        assertTrue(inlineHeight > 0 && ultraLowHeight > 0)
        assertTrue(inlineHeight < ultraLowHeight, "inlineHeight=$inlineHeight should be < ultraLowHeight=$ultraLowHeight")
        assertTrue(inlineHeight < newlineHeight, "inlineHeight=$inlineHeight should be < newlineHeight=$newlineHeight")
        assertEquals(inlineHeight, searchHeight, "search highlight must keep inline height")
        assertTrue(rtlInlineHeight in 1 until ultraLowHeight, "rtlInlineHeight=$rtlInlineHeight should be < ultraLowHeight=$ultraLowHeight")
    }

    @Test
    fun `jumbo emoji message renders taller without bubble fill while ultraLowUi keeps standard bubble`() {
        val emojiMsg = FlashMessageUi(
            id = "m-emoji",
            senderName = "Alex",
            senderInitials = "AL",
            timeLabel = "10:30",
            text = "😀",
            isMine = true,
        )
        val fourEmojiMsg = emojiMsg.copy(id = "m-emoji-4", text = "😀😀😀😀")
        val jumboHeight = measureBubbleHeight(emojiMsg, ultraLowUi = false)
        val fourEmojiHeight = measureBubbleHeight(fourEmojiMsg, ultraLowUi = false)
        val ultraLowHeight = measureBubbleHeight(emojiMsg, ultraLowUi = true)

        assertTrue(jumboHeight > fourEmojiHeight, "jumbo 1-emoji ($jumboHeight) should be taller than 4-emoji inline ($fourEmojiHeight)")
        assertTrue(jumboHeight > ultraLowHeight, "jumbo 1-emoji ($jumboHeight) should be taller than ultraLow ($ultraLowHeight)")
    }

    @Test
    fun `linkified bubble with search highlight renders cleanly inline on desktop`() {
        val linkMsg = FlashMessageUi(
            id = "m-link",
            senderName = "Alex",
            senderInitials = "AL",
            timeLabel = "10:30",
            text = "See https://example.com/docs",
            isMine = false,
        )
        val plainLinkHeight = measureBubbleHeight(linkMsg, ultraLowUi = false, searchQuery = null)
        val highlightedLinkHeight = measureBubbleHeight(linkMsg, ultraLowUi = false, searchQuery = "docs")

        assertTrue(plainLinkHeight > 0)
        assertEquals(plainLinkHeight, highlightedLinkHeight)

        val shortLinkMsg = linkMsg.copy(id = "m-link-short", text = "go.dev")
        val shortInlineHeight = measureBubbleHeight(shortLinkMsg, ultraLowUi = false, searchQuery = null)
        val shortUltraLowHeight = measureBubbleHeight(shortLinkMsg, ultraLowUi = true, searchQuery = "dev")
        assertTrue(
            shortInlineHeight < shortUltraLowHeight,
            "Short link should place time inline ($shortInlineHeight < $shortUltraLowHeight)",
        )
    }

    @Test
    fun `in-bubble reaction fits inline on short bubble while 4 reactions dock outside making bubble taller`() {
        val base = FlashMessageUi(
            id = "m-react",
            senderName = "Alex",
            senderInitials = "AL",
            timeLabel = "10:30",
            text = "ok",
            isMine = true,
            reactions = listOf(com.transfer.flash.core.messaging.model.FlashReaction("👍", 1, isSelfReacted = true)),
        )
        val fourReactions = base.copy(
            id = "m-react-4",
            reactions = listOf(
                com.transfer.flash.core.messaging.model.FlashReaction("👍", 1, isSelfReacted = true),
                com.transfer.flash.core.messaging.model.FlashReaction("❤️", 2, isSelfReacted = false),
                com.transfer.flash.core.messaging.model.FlashReaction("🔥", 1, isSelfReacted = false),
                com.transfer.flash.core.messaging.model.FlashReaction("😂", 1, isSelfReacted = false),
            ),
        )
        val inBubbleHeight = measureBubbleHeight(base, ultraLowUi = false)
        val dockedFourHeight = measureBubbleHeight(fourReactions, ultraLowUi = false)
        val ultraLowHeight = measureBubbleHeight(base, ultraLowUi = true)

        assertTrue(inBubbleHeight in 1 until dockedFourHeight, "1 in-bubble reaction ($inBubbleHeight) should be shorter than docked 4-reaction ($dockedFourHeight)")
        assertTrue(inBubbleHeight < ultraLowHeight, "1 inline reaction ($inBubbleHeight) should be shorter than ultraLow docked ($ultraLowHeight)")
    }

    @Test
    fun narrowTextAndItsTimeUseOneLineEvenInAMirroredWindow() {
        val message = FlashMessageUi("m", "Ama", "A", "10:25", "ok", isMine = true)
        for (direction in LayoutDirection.entries) {
            fun height(text: String) = measureBubbleHeight(
                message.copy(text = text), layoutDirection = direction, paneWidth = 248,
            )
            val single = height("ok")
            assertEquals(single, height("See you at noon."), "extra timestamp row in $direction")
            val arabicLine = measureBubbleHeight(
                message.copy(text = "مرحبا"), layoutDirection = direction, paneWidth = 248, bodyOnly = true,
            )
            assertEquals(arabicLine, height("مرحبا"), "extra timestamp row for Arabic in $direction")
            assertTrue(height("See you at noon.\n") > single)
        }
    }
}
