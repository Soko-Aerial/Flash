package com.transfer.flash.ui.chat

import androidx.compose.ui.graphics.Color
import com.transfer.flash.ui.theme.FlashColors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Task 7b: the per-conversation accent's presentation maths.
 *
 * The point of [FlashConversationAccentMath] is that `:ui:chat` does no contrast arithmetic of its
 * own — it feeds the seed through `FlashColors.withAccent` and trusts the one clamp. These cases
 * hold that contract where it actually matters: the sender name a group bubble paints, on the
 * incoming bubble fill, in light AND dark.
 */
class FlashConversationAccentMathTest {

    @Test
    fun `no accent leaves the theme colours untouched`() {
        assertNull(FlashConversationAccentMath.tokens(null, FlashColors.light()))
        assertNull(FlashConversationAccentMath.tokens(null, FlashColors.dark()))
    }

    @Test
    fun `tokens derive the sender name and the bar from the clamped accent`() {
        for (colors in listOf(FlashColors.light(), FlashColors.dark())) {
            val seed = Color(0xFF553BD8)
            val tokens = FlashConversationAccentMath.tokens(seed, colors)
            assertNotNull(tokens)
            val adapted = colors.withAccent(seed)
            assertEquals(adapted.textLink, tokens.senderName)
            assertEquals(adapted.accentFill, tokens.bar)
            // The picker shows the seed the user chose, not the theme-adapted variant.
            assertEquals(seed.copy(alpha = 1f), tokens.swatch)
        }
    }

    @Test
    fun `every picker colour keeps the sender name at AA on the incoming bubble`() {
        for (colors in listOf(FlashColors.light(), FlashColors.dark())) {
            for (seed in FlashConversationAccentMath.pickerColours) {
                val tokens = FlashConversationAccentMath.tokens(seed, colors)
                assertNotNull(tokens)
                val ratio = contrastRatio(tokens.senderName, colors.chatBgIncoming)
                assertTrue(
                    ratio >= 4.5f,
                    "Sender name $seed on ${colors.chatBgIncoming} was $ratio:1, below AA 4.5:1",
                )
            }
        }
    }

    @Test
    fun `a translucent seed still yields an opaque swatch`() {
        val tokens = FlashConversationAccentMath.tokens(Color(0x800D9488), FlashColors.dark())
        assertNotNull(tokens)
        assertEquals(1f, tokens.swatch.alpha)
    }

    @Test
    fun `tokens are stable for the same seed and theme`() {
        val light = FlashColors.light()
        val seed = FlashConversationAccentMath.pickerColours.first()
        assertEquals(
            FlashConversationAccentMath.tokens(seed, light),
            FlashConversationAccentMath.tokens(seed, light),
        )
    }

    // Same local helpers FlashReplyLogicTest uses: the test owns its own contrast maths, so it
    // measures the shipped clamp rather than reusing it.
    private fun contrastRatio(a: Color, b: Color): Float {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        return (max(la, lb) + 0.05f) / (min(la, lb) + 0.05f)
    }

    private fun relativeLuminance(color: Color): Float =
        0.2126f * linearize(color.red) +
            0.7152f * linearize(color.green) +
            0.0722f * linearize(color.blue)

    private fun linearize(channel: Float): Float =
        if (channel <= 0.03928f) channel / 12.92f else ((channel + 0.055f) / 1.055f).pow(2.4f)

    @Test
    fun suggestedBlackAndWhiteAccentsMeetContrastOnBothThemes() {
        for (colors in listOf(FlashColors.light(), FlashColors.dark())) {
            for (hex in listOf("000000", "FFFFFF")) {
                val offer = com.transfer.flash.core.messaging.protocol.MessageWireFrame.Look(
                    "lk1-" + "0".repeat(48), "aurora", null, hex,
                )
                val raw = FlashLookInbox.receive("", "peer", offer)
                val result = FlashLookInbox.answer(raw, "", "", "peer", offer.id, true)
                val tokens = assertNotNull(FlashConversationAccentMath.tokens(FlashChatAccentCodec.get(result.third, "peer"), colors))
                assertTrue(contrastRatio(tokens.senderName, colors.chatBgIncoming) >= 4.5f)
            }
        }
    }
}
