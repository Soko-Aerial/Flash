package com.transfer.flash.ui.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FlashQuickReactionsCodecTest {
    private val codec = FlashQuickReactionsCodec
    private val defaults = listOf("❤️", "👍", "🔥", "😂", "😮", "🙏")
    private val custom = listOf("👩‍💻", "👍🏾", "🔥", "😂", "😮", "🙏")

    @Test
    fun singleClustersRoundTripAndEveryPickerChoiceIsUsable() {
        assertEquals(defaults, codec.defaults)
        assertEquals(custom, codec.decode(codec.encode(custom)))
        for (emoji in FlashReactionPickerMath.EXTENDED_REACTIONS) {
            val chosen = codec.choose(defaults, 1, emoji)
            assertEquals(emoji, chosen[1])
            assertEquals(chosen, codec.decode(codec.encode(chosen)))
        }
    }

    @Test
    fun corruptOversizeAndPartialBarsFallBackOnReadAndWrite() {
        assertEquals(defaults, codec.decode(null))
        assertEquals(defaults, codec.decode(""))
        assertEquals(defaults, codec.decode("|".repeat(10000)))
        val bad = listOf("", "a", "🫶 🫶", "👍 ", "🔥", "👩‍", "👍‍".repeat(30) + "👍")
        for (items in bad.map { listOf(it) + custom.drop(1) } + listOf(custom.drop(1), custom + "👌")) {
            assertEquals(defaults, codec.decode(items.joinToString("|")), items.toString())
            assertEquals(defaults.joinToString("|"), codec.encode(items))
        }
    }

    @Test
    fun choosingAnExistingEmojiSwapsAndMovingPreservesOtherPositions() {
        val swapped = codec.choose(custom, 0, custom.last())
        assertEquals(custom.last(), swapped.first())
        assertEquals(custom.first(), swapped.last())
        assertEquals(custom, codec.move(codec.move(custom, 0, 5), 5, 0))
        assertEquals(custom.drop(1) + custom.first(), codec.move(custom, 0, 5))
        assertEquals(custom, codec.move(custom, 0, -1))
        assertTrue(codec.valid(swapped))
    }
}
