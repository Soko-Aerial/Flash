package com.transfer.flash.ui.chat

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import com.transfer.flash.ui.theme.FlashEmojiTokens
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class FlashChatTextScaleTest {
    @Test
    fun tokensAreExactAndInvalidValuesFallBackToNormal() {
        assertEquals(listOf("85", "100", "115", "130", "150"), FlashChatTextScale.entries.map { it.token })
        for (step in FlashChatTextScale.entries) assertEquals(step, FlashChatTextScale.fromToken(step.token))
        for (bad in listOf(null, "", "1.5", "115%", " 130", "1500", "85.0")) {
            assertEquals(FlashChatTextScale.Normal, FlashChatTextScale.fromToken(bad))
        }
    }

    @Test
    fun combinedNominalScaleClampsAtTwoAndAHalf() {
        val body = TextStyle(fontSize = 16.sp, lineHeight = 22.sp)
        assertSame(body, FlashChatTextScale.Normal.scale(body, 2f))
        for (os in listOf(0.85f, 1f, 1.3f, 2f, 3f)) {
            for (step in FlashChatTextScale.entries) {
                val effective = minOf(2.5f, os * step.percent / 100f)
                for (base in listOf(body, FlashEmojiTokens.size1, FlashEmojiTokens.size2, FlashEmojiTokens.size3)) {
                    val actual = step.scale(base, os)
                    assertEquals(base.fontSize.value * effective, actual.fontSize.value * os, 0.001f)
                    assertEquals(base.lineHeight.value * effective, actual.lineHeight.value * os, 0.001f)
                }
            }
        }
        assertEquals(20.sp, FlashChatTextScale.Largest.scale(body, 2f).fontSize)
    }

    @Test
    fun scaledLastLineMovesMetadataWithoutChangingTheMetaWidth() {
        for (rtl in listOf(false, true)) {
            fun place(step: FlashChatTextScale) = FlashInlineMetaMath.place(
                lastLineRight = 140f * step.multiplier(1f),
                lastLineWidthLimit = 220, metaWidth = 50, gap = 6, rtl = rtl,
                textHeight = 34, metaHeight = 16,
            )
            assertEquals(FlashInlineMetaMath.Mode.INLINE, place(FlashChatTextScale.Small).mode)
            assertEquals(FlashInlineMetaMath.Mode.NEW_LINE, place(FlashChatTextScale.Largest).mode)
        }
    }
}
