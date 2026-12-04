package com.transfer.flash.ui.chat

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FlashLinkWiringTest {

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
    fun `links wire confirmation dialog context menu Copy link and leave quoted replies inert`() {
        val bubble = source("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashMessageBubble.kt")
        val reply = source("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashQuotedReplyCard.kt")
        val menu = source("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashMessageContextMenu.kt")
        val screen = source("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashConversationScreen.kt")

        assertTrue(bubble.contains("val effectiveLinkClick = if (inSelectionMode) null else onLinkClick"))
        assertTrue(bubble.contains("FlashLinkConfirmMath.resolveLinkColor("))
        assertTrue(bubble.contains("buildBubbleBodyAnnotatedText("))

        assertFalse(reply.contains("FlashLinkify"))
        assertFalse(reply.contains("buildBubbleBodyAnnotatedText"))

        assertTrue(menu.contains("label = \"Copy link\""))
        assertEquals(
            listOf("Reply", "Copy Text", "Copy link", "Forward", "Select Multiple", "Delete"),
            messageActionLabels(isMine = false, hasText = true, hasLink = true),
        )
        assertEquals(
            listOf("Reply", "Copy Text", "Forward", "Select Multiple", "Delete"),
            messageActionLabels(isMine = false, hasText = true, hasLink = false),
        )

        assertTrue(screen.contains("text = \"Open this link?\""))
        assertTrue(screen.contains("FlashLinkConfirmMath.build(span)"))
        assertTrue(screen.contains("confirm.isPunycodeDifferent"))
        assertTrue(screen.contains("uriHandler.openUri(target.normalizedUri)"))
    }
}
