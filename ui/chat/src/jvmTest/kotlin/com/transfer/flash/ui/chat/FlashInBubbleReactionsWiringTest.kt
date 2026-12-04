package com.transfer.flash.ui.chat

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

class FlashInBubbleReactionsWiringTest {

    private fun source(relativePath: String): String {
        val candidates = listOf(
            File(relativePath),
            File("..", relativePath),
            File("../..", relativePath),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate $relativePath from ${File(".").absolutePath}")
        return stripComments(file.readText())
    }

    private fun stripComments(text: String): String = buildString(text.length) {
        var i = 0
        var inString = false
        var escape = false
        var inLineComment = false
        var blockCommentDepth = 0
        while (i < text.length) {
            val c = text[i]
            val next = text.getOrNull(i + 1)
            when {
                inLineComment -> {
                    if (c == '\n') {
                        inLineComment = false
                        append(c)
                    }
                    i++
                }
                blockCommentDepth > 0 -> {
                    if (c == '/' && next == '*') {
                        blockCommentDepth++
                        i += 2
                    } else if (c == '*' && next == '/') {
                        blockCommentDepth--
                        i += 2
                    } else {
                        i++
                    }
                }
                inString -> {
                    append(c)
                    if (escape) {
                        escape = false
                    } else if (c == '\\') {
                        escape = true
                    } else if (c == '"') {
                        inString = false
                    }
                    i++
                }
                c == '"' -> {
                    inString = true
                    append(c)
                    i++
                }
                c == '/' && next == '/' -> {
                    inLineComment = true
                    i += 2
                }
                c == '/' && next == '*' -> {
                    blockCommentDepth = 1
                    i += 2
                }
                else -> {
                    append(c)
                    i++
                }
            }
        }
    }

    @Test
    fun `bubble ensures mutual exclusion between in-bubble chips and external reactions dock`() {
        val bubble = source("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashMessageBubble.kt")
        val chip = source("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashReactionChip.kt")

        assertTrue(bubble.contains("val reactionsInBubble = FlashInlineMetaMath.isInBubbleReactionsEligible("))
        assertTrue(bubble.contains("if (message.reactions.isNotEmpty() && !reactionsInBubble)"))
        assertTrue(bubble.contains("reactions = if (reactionsInBubble) message.reactions else emptyList()"))
        assertTrue(bubble.contains("inBubble = true,"))
        assertTrue(bubble.contains("FlashInlineMetaMath.placeWithReactions("))
        assertTrue(chip.contains("FlashReactionChipColorsMath.resolve("))
    }
}
