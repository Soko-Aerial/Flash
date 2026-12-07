package com.transfer.flash.ui.chat

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FlashQuickReactionWiringTest {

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
    fun `both standard and ultraLow bubble surfaces wire onDoubleClick and custom accessibility action gated cleanly`() {
        val bubble = source("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashMessageBubble.kt")
        val list = source("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashMessageList.kt")
        val screen = source("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashConversationScreen.kt")

        assertTrue(bubble.contains("FlashQuickReaction.canQuickReact("))
        assertEquals(
            2,
            Regex("""onDoubleClick\s*=\s*onQuickReact\?\.let""").findAll(bubble).count(),
            "Expected both FlashMessageBubbleUltraLow and FlashBubbleSurface to wire gated onDoubleClick",
        )
        assertEquals(
            2,
            Regex("""haptics\(FlashHaptic\.Tick\)""").findAll(bubble).count(),
            "Expected both surfaces to trigger Tick haptic only when double-click fires",
        )
        assertEquals(
            2,
            Regex("""CustomAccessibilityAction\(FlashQuickReaction\.SEMANTICS_LABEL\)""").findAll(bubble).count(),
            "Expected both surfaces to expose TalkBack/accessibility custom action",
        )

        assertTrue(list.contains("FlashQuickReaction.EMOJI"))
        assertTrue(list.contains("onQuickReact = onQuickReactLambda"))
        assertTrue(list.contains("reactionsAllowed = reactionsAllowed"))
        assertTrue(screen.contains("reactionsAllowed = state.selfMembership == FlashSelfMembership.Active"))
    }
}
