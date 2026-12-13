package com.transfer.flash.ui.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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

    @Test
    fun `inBubbleReactionsEligible gates count media emojiOnly minimalChrome ultraLow and fontScale`() {
        assertTrue(
            FlashInlineMetaMath.isInBubbleReactionsEligible(
                reactionCount = 3,
                hasText = true,
                hasMedia = false,
                hasFiles = false,
                hasVoice = false,
                hasCall = false,
                hasInvite = false,
                isEmojiOnly = false,
                minimalChrome = false,
                ultraLowUi = false,
                fontScale = 1f,
            ),
        )
        assertFalse(
            FlashInlineMetaMath.isInBubbleReactionsEligible(
                reactionCount = 4,
                hasText = true,
                hasMedia = false,
                hasFiles = false,
                hasVoice = false,
                hasCall = false,
                hasInvite = false,
                isEmojiOnly = false,
                minimalChrome = false,
                ultraLowUi = false,
                fontScale = 1f,
            ),
        )
        // At 150%+ font scale, cap tightens to 2 chips.
        assertFalse(
            FlashInlineMetaMath.isInBubbleReactionsEligible(
                reactionCount = 3,
                hasText = true,
                hasMedia = false,
                hasFiles = false,
                hasVoice = false,
                hasCall = false,
                hasInvite = false,
                isEmojiOnly = false,
                minimalChrome = false,
                ultraLowUi = false,
                fontScale = 1.6f,
            ),
        )
        for (flagCase in listOf(
            listOf(false, false, false, false, false, false, false, true, false), // minimalChrome
            listOf(false, false, false, false, false, false, false, false, true), // ultraLowUi
            listOf(true, false, false, false, false, false, false, false, false), // hasMedia
            listOf(false, true, false, false, false, false, false, false, false), // hasFiles
            listOf(false, false, true, false, false, false, false, false, false), // hasVoice
            listOf(false, false, false, true, false, false, false, false, false), // hasCall
            listOf(false, false, false, false, true, false, false, false, false), // hasInvite
            listOf(false, false, false, false, false, true, false, false, false), // emojiOnly
        )) {
            assertFalse(
                FlashInlineMetaMath.isInBubbleReactionsEligible(
                    reactionCount = 1,
                    hasText = !flagCase[6],
                    hasMedia = flagCase[0],
                    hasFiles = flagCase[1],
                    hasVoice = flagCase[2],
                    hasCall = flagCase[3],
                    hasInvite = flagCase[4],
                    isEmojiOnly = flagCase[5],
                    minimalChrome = flagCase[7],
                    ultraLowUi = flagCase[8],
                ),
            )
        }
    }

    @Test
    fun `placeWithReactions handles INLINE_WITH_REACTIONS REACTIONS_ROW overflow RTL and DOCKED`() {
        // 1. Short text + compact reaction + meta fits on same last line (LTR)
        val inlineLtr = FlashInlineMetaMath.placeWithReactions(
            lastLineRight = 40f,
            lastLineWidthLimit = 280,
            metaWidth = 40,
            gap = 8,
            rtl = false,
            reactionsWidth = 56,
            reactionsHeight = 24,
            hasReactions = true,
            inBubbleEligible = true,
            textWidth = 40,
            textHeight = 24,
            metaHeight = 16,
        )
        assertEquals(FlashInlineMetaMath.Mode.INLINE_WITH_REACTIONS, inlineLtr.mode)
        assertTrue(inlineLtr.reactionsX >= 48)
        assertTrue(inlineLtr.metaX >= inlineLtr.reactionsX + 56 + 8)
        assertEquals(24, inlineLtr.totalHeightPx)

        // 2. RTL mirrors reactions and meta on same line
        val inlineRtl = FlashInlineMetaMath.placeWithReactions(
            lastLineRight = 40f,
            lastLineWidthLimit = 280,
            metaWidth = 40,
            gap = 8,
            rtl = true,
            reactionsWidth = 56,
            reactionsHeight = 24,
            hasReactions = true,
            inBubbleEligible = true,
            textWidth = 40,
            textHeight = 24,
            metaHeight = 16,
        )
        assertEquals(FlashInlineMetaMath.Mode.INLINE_WITH_REACTIONS, inlineRtl.mode)
        assertEquals(0, inlineRtl.metaX)
        assertEquals(48, inlineRtl.reactionsX)

        // 3. Long last line pushes reactions + meta onto shared REACTIONS_ROW inside bubble
        val rowSameLine = FlashInlineMetaMath.placeWithReactions(
            lastLineRight = 210f,
            lastLineWidthLimit = 280,
            metaWidth = 40,
            gap = 8,
            rtl = false,
            reactionsWidth = 110,
            reactionsHeight = 24,
            hasReactions = true,
            inBubbleEligible = true,
            textWidth = 210,
            textHeight = 40,
            metaHeight = 16,
            reactionsGap = 6,
        )
        assertEquals(FlashInlineMetaMath.Mode.REACTIONS_ROW, rowSameLine.mode)
        assertEquals(0, rowSameLine.reactionsX)
        assertEquals(46, rowSameLine.reactionsY)
        assertEquals(70, rowSameLine.totalHeightPx)

        // 4. Reactions row too wide to share line with meta -> meta trails on row below inside bubble
        val rowStackedMeta = FlashInlineMetaMath.placeWithReactions(
            lastLineRight = 250f,
            lastLineWidthLimit = 280,
            metaWidth = 60,
            gap = 8,
            rtl = false,
            reactionsWidth = 240,
            reactionsHeight = 24,
            hasReactions = true,
            inBubbleEligible = true,
            textWidth = 250,
            textHeight = 40,
            metaHeight = 16,
            newLineGap = 4,
            reactionsGap = 6,
        )
        assertEquals(FlashInlineMetaMath.Mode.REACTIONS_ROW, rowStackedMeta.mode)
        assertEquals(46, rowStackedMeta.reactionsY)
        assertEquals(74, rowStackedMeta.metaY)
        assertEquals(90, rowStackedMeta.totalHeightPx)

        // 5. Reaction strip wider than limit OR ineligible -> DOCKED
        val docked = FlashInlineMetaMath.placeWithReactions(
            lastLineRight = 100f,
            lastLineWidthLimit = 180,
            metaWidth = 40,
            gap = 8,
            rtl = false,
            reactionsWidth = 200,
            reactionsHeight = 24,
            hasReactions = true,
            inBubbleEligible = true,
            textWidth = 100,
            textHeight = 24,
            metaHeight = 16,
        )
        assertEquals(FlashInlineMetaMath.Mode.DOCKED, docked.mode)
        assertEquals(-1, docked.reactionsY)
    }

    @Test
    fun timeBorrowsOnlyTheGutterAndPreservesTheBodyMeasure() {
        // Include every pixel across the transition to the 580 dp desktop cap.
        for (width in 160..960) {
            val max = FlashInlineMetaMath.withTimeLimit(width, 32, 580)
            val body = FlashInlineMetaMath.readingLimit(max, 32, 580)
            val original = (width * 0.78f).toInt().coerceAtMost(580)
            assertTrue(max <= 580 && max <= width * 0.92f)
            assertTrue(max in original..(original + 32))
            assertTrue(body in (original - 1)..(original + 1), "width=$width body=$body original=$original")
        }
        val limit = FlashInlineMetaMath.withTimeLimit(248, 32, 580) - 24
        for (rtl in listOf(false, true)) {
            val result = FlashInlineMetaMath.place(
                lastLineRight = 128f, lastLineWidthLimit = limit, metaWidth = 50, gap = 4,
                rtl = rtl, textHeight = 22, metaHeight = 14,
            )
            assertEquals(FlashInlineMetaMath.Mode.INLINE, result.mode)
            assertEquals(22, result.totalHeightPx)
        }
    }
}
