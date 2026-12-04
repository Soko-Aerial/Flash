package com.transfer.flash.ui.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FlashInlineMetaMathTest {

    @Test
    fun `short single line fits inline and widens bubble to text plus gap plus meta`() {
        val result = FlashInlineMetaMath.place(
            lastLineRight = 40f,
            lastLineWidthLimit = 600,
            metaWidth = 140,
            gap = 16,
            rtl = false,
            textWidth = 40,
            textHeight = 44,
            metaHeight = 32,
            lastLineTop = 0,
            lastLineBottom = 44,
            newLineGap = 4,
        )
        assertEquals(FlashInlineMetaMath.Mode.INLINE, result.mode)
        assertEquals(196, result.bubbleContentWidthPx)
        assertEquals(44, result.totalHeightPx)
        assertEquals(56, result.metaX)
        assertEquals(6, result.metaY)
    }

    @Test
    fun `exact fit with 0 px to spare stays inline`() {
        val result = FlashInlineMetaMath.place(
            lastLineRight = 100f,
            lastLineWidthLimit = 200,
            metaWidth = 84,
            gap = 16,
            rtl = false,
            textWidth = 100,
            textHeight = 44,
            metaHeight = 32,
        )
        assertEquals(FlashInlineMetaMath.Mode.INLINE, result.mode)
        assertEquals(200, result.bubbleContentWidthPx)
        assertEquals(116, result.metaX)
    }

    @Test
    fun `one px short falls back to newline`() {
        val result = FlashInlineMetaMath.place(
            lastLineRight = 101f,
            lastLineWidthLimit = 200,
            metaWidth = 84,
            gap = 16,
            rtl = false,
            textWidth = 101,
            textHeight = 44,
            metaHeight = 32,
            newLineGap = 4,
        )
        assertEquals(FlashInlineMetaMath.Mode.NEW_LINE, result.mode)
        assertEquals(101, result.bubbleContentWidthPx)
        assertEquals(80, result.totalHeightPx)
        assertEquals(17, result.metaX)
        assertEquals(48, result.metaY)
    }

    @Test
    fun `multiline message with short last line fits inline without growing bubble width`() {
        val result = FlashInlineMetaMath.place(
            lastLineRight = 35f,
            lastLineWidthLimit = 600,
            metaWidth = 140,
            gap = 16,
            rtl = false,
            textWidth = 560,
            textHeight = 132,
            metaHeight = 32,
            lastLineTop = 88,
            lastLineBottom = 132,
            newLineGap = 4,
        )
        assertEquals(FlashInlineMetaMath.Mode.INLINE, result.mode)
        assertEquals(560, result.bubbleContentWidthPx)
        assertEquals(132, result.totalHeightPx)
        assertEquals(420, result.metaX)
        assertEquals(94, result.metaY)
    }

    @Test
    fun `rtl places meta at physical zero for both inline and newline`() {
        val inlineRtl = FlashInlineMetaMath.place(
            lastLineRight = 60f,
            lastLineWidthLimit = 400,
            metaWidth = 120,
            gap = 16,
            rtl = true,
            textWidth = 60,
            textHeight = 44,
            metaHeight = 32,
        )
        assertEquals(FlashInlineMetaMath.Mode.INLINE, inlineRtl.mode)
        assertEquals(196, inlineRtl.bubbleContentWidthPx)
        assertEquals(0, inlineRtl.metaX)

        val wrappedRtl = FlashInlineMetaMath.place(
            lastLineRight = 310f,
            lastLineWidthLimit = 400,
            metaWidth = 120,
            gap = 16,
            rtl = true,
            textWidth = 310,
            textHeight = 44,
            metaHeight = 32,
            newLineGap = 4,
        )
        assertEquals(FlashInlineMetaMath.Mode.NEW_LINE, wrappedRtl.mode)
        assertEquals(0, wrappedRtl.metaX)
        assertEquals(48, wrappedRtl.metaY)
    }

    @Test
    fun `trailing newline and stretched sibling card behave cleanly`() {
        val trailingNewline = FlashInlineMetaMath.place(
            lastLineRight = 0f,
            lastLineWidthLimit = 500,
            metaWidth = 120,
            gap = 16,
            rtl = false,
            textWidth = 80,
            textHeight = 88,
            metaHeight = 32,
            forceNewLine = true,
            newLineGap = 4,
        )
        assertEquals(FlashInlineMetaMath.Mode.NEW_LINE, trailingNewline.mode)
        assertEquals(92, trailingNewline.metaY)

        val withWideReplyAbove = FlashInlineMetaMath.place(
            lastLineRight = 30f,
            lastLineWidthLimit = 500,
            metaWidth = 120,
            gap = 16,
            rtl = false,
            textWidth = 30,
            textHeight = 44,
            metaHeight = 32,
            stretchToLimit = true,
        )
        assertEquals(FlashInlineMetaMath.Mode.INLINE, withWideReplyAbove.mode)
        assertEquals(500, withWideReplyAbove.bubbleContentWidthPx)
        assertEquals(380, withWideReplyAbove.metaX)
    }

    @Test
    fun `200 percent font scale tall meta expands totalHeight cleanly without negative coords`() {
        val tallMeta = FlashInlineMetaMath.place(
            lastLineRight = 50f,
            lastLineWidthLimit = 400,
            metaWidth = 160,
            gap = 16,
            rtl = false,
            textWidth = 50,
            textHeight = 40,
            metaHeight = 56,
            lastLineTop = 0,
            lastLineBottom = 40,
        )
        assertEquals(FlashInlineMetaMath.Mode.INLINE, tallMeta.mode)
        assertEquals(0, tallMeta.metaY)
        assertTrue(tallMeta.totalHeightPx >= 56)
    }
}
