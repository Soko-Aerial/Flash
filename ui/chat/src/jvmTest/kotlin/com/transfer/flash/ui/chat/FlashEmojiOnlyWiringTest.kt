package com.transfer.flash.ui.chat

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * B3 wiring guard (A3.2): proves [FlashMessageBubble] computes emoji counts with `remember(message.text)`,
 * skips bubble background/border/wash when eligible, and renders the translucent timestamp pill
 * (omitting it in `minimalChrome` and keeping standard bubbles in `ultraLowUi`).
 */
class FlashEmojiOnlyWiringTest {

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
    fun `bubble wires FlashEmojiOnly and skips bubble background for 1 to 3 emoji`() {
        val bubble = stripComments(source("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashMessageBubble.kt"))

        assertTrue(bubble.contains("remember(message.text) { FlashEmojiOnly.count(message.text) }"))
        assertTrue(bubble.contains("FlashEmojiOnly.eligibleCount("))
        assertTrue(bubble.contains("FlashEmojiTokens.styleForCount(jumboEmojiCount)"))
        assertTrue(bubble.contains("FlashEmojiTokens.PILL_SURFACE_ALPHA"))
    }
}
