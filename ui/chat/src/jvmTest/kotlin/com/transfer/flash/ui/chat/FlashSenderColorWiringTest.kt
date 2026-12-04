package com.transfer.flash.ui.chat

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

class FlashSenderColorWiringTest {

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

    private fun stripComments(text: String): String = text
        .replace(Regex("/\\*[\\s\\S]*?\\*/"), "")
        .lines()
        .joinToString("\n") { line -> line.replace(Regex("//.*"), "") }

    @Test
    fun `group sender header shares senderId seed across avatar and name while honoring chat accent`() {
        val bubble = source("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashMessageBubble.kt")
        val list = source("ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashMessageList.kt")
        val themeAvatar = source("ui/theme/src/commonMain/kotlin/com/transfer/flash/ui/avatar/FlashAvatar.kt")
        val themeColors = source("ui/theme/src/commonMain/kotlin/com/transfer/flash/ui/theme/FlashColors.kt")

        assertTrue(themeAvatar.contains("fun flashAvatarPaletteIndex("))
        assertTrue(themeColors.contains("flashAvatarPaletteIndex("))
        assertTrue(bubble.contains("val senderSeed = message.senderId.ifBlank { message.senderName }"))
        assertTrue(bubble.contains("seed = senderSeed"))
        assertTrue(bubble.contains("colors.senderColor(seed = senderSeed, isDark = isDark)"))
        assertTrue(bubble.contains("val nameColor = accent ?: if (ultraLow)"))
        assertTrue(bubble.contains("colors.chatTextUsername"))

        assertTrue(bubble.contains("val perSenderReply = !suppressSenderHeader && !ultraLow && !message.isMine"))
        assertTrue(bubble.contains("val effectiveQuoteBarAccent = quoteBarAccent ?: if (perSenderReply && replySeed != null)"))
        assertTrue(bubble.contains("val effectiveQuoteSenderAccent = quoteSenderAccent ?: if (perSenderReply && replySeed != null)"))
        assertTrue(list.contains("replySenderSeedsByMessageId"))
        assertTrue(list.contains("quoteSenderSeed = message.replyTo?.messageId?.let { replySenderSeedsByMessageId[it] }"))
    }
}
