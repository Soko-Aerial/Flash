package com.transfer.flash.ui.chat

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * B2 wiring guard (A2.2, A2.4): proves [FlashMessageBubble] measures text once via [FlashText]
 * `onTextLayout`, places metadata via [FlashInlineMetaMath.place] inside a single custom `Layout`
 * (without `SubcomposeLayout`), keeps invite cards on a separate row, and keeps
 * [FlashMessageBubbleUltraLow] on its separate timestamp footer.
 */
class FlashInlineMetaWiringTest {

    private fun source(relativePath: String): String {
        var dir: File? = File(".").absoluteFile
        while (dir != null) {
            val candidate = File(dir, relativePath)
            if (candidate.isFile) return candidate.readText()
            if (File(dir, "settings.gradle.kts").isFile) break
            dir = dir.parentFile
        }
        error("Could not locate $relativePath")
    }

    private fun stripComments(text: String): String = text
        .replace(Regex("(?m)^\\s*/\\*[\\s\\S]*?\\*/"), "")
        .lineSequence()
        .map { line -> line.replace(Regex("//.*$"), "") }
        .joinToString("\n")

    @Test
    fun `bubble wires FlashInlineTextAndMeta to FlashInlineMetaMath without SubcomposeLayout`() {
        val bubble = stripComments(source("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashMessageBubble.kt"))
        val flashText = stripComments(source("ui/theme/src/commonMain/kotlin/com/transfer/flash/ui/theme/FlashText.kt"))

        assertTrue(flashText.contains("onTextLayout: ((TextLayoutResult) -> Unit)? = null"))
        assertTrue(bubble.contains("FlashInlineTextAndMeta("))
        assertTrue(
            bubble.contains("FlashInlineMetaMath.place(") ||
                bubble.contains("FlashInlineMetaMath.placeWithReactions("),
        )
        assertTrue(bubble.contains("FlashMessageTimestampRowUltraLow("))
        assertTrue(bubble.contains("FlashInlineInviteCard("))
        assertFalse(bubble.contains("SubcomposeLayout"))
    }

    @Test
    fun clockOpensActionsAndDirectionComesFromTheLastParagraph() {
        val bubble = stripComments(source("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashMessageBubble.kt"))
        assertTrue(bubble.contains("textLayout.getParagraphDirection(start)"))
        assertTrue(bubble.contains("textLayout.getLineStart(textLayout.lineCount - 1)"))
        assertTrue(bubble.contains("val clock = if (compact && onOpenActions != null)"))
        assertTrue(bubble.contains("modifier = clock,"))
        assertTrue(bubble.contains("if (!compact && onOpenActions != null)"))
        assertTrue(bubble.contains("onClickLabel = FlashMessageInfoMath.BADGE_ACTION_LABEL"))
    }
}
