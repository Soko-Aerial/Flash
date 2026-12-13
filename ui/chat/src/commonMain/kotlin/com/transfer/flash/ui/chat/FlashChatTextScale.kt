package com.transfer.flash.ui.chat

import androidx.compose.ui.text.style.TextDirection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle

/** Local message-size steps. The percentage string is shared by both settings stores. */
enum class FlashChatTextScale(val percent: Int) {
    Small(85), Normal(100), Large(115), Larger(130), Largest(150);

    /** Stable chat_text_scale value, without a percent sign. */
    val token = percent.toString()

    /** Compose already applies OS font scaling to sp. Limit the extra multiplier only. */
    internal fun multiplier(osScale: Float): Float =
        minOf(percent / 100f, 2.5f / osScale)

    internal fun scale(style: TextStyle, osScale: Float): TextStyle {
        val factor = multiplier(osScale)
        if (factor == 1f) return style
        return style.copy(fontSize = style.fontSize * factor, lineHeight = style.lineHeight * factor)
    }

    companion object {
        /** Missing, malformed and unsupported percentages preserve normal text size. */
        fun fromToken(token: String?): FlashChatTextScale = entries.firstOrNull { it.token == token } ?: Normal
    }
}

internal val LocalFlashChatTextScale = compositionLocalOf { FlashChatTextScale.Normal }

/** Only the body (including captions and links), quote and standalone emoji opt in. */
@Composable
internal fun TextStyle.chatContentStyle(): TextStyle {
    val scale = LocalFlashChatTextScale.current
    val osScale = LocalDensity.current.fontScale
    return remember(this, scale, osScale) {
        // Paragraph direction belongs to the message. Otherwise a Latin question in an RTL
        // window puts the question mark at the start of the last line, including in quotes.
        scale.scale(this, osScale).copy(textDirection = TextDirection.Content)
    }
}
