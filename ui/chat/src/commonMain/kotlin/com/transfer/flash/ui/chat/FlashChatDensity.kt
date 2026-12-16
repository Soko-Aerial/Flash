package com.transfer.flash.ui.chat

import com.transfer.flash.core.messaging.model.FlashChatListItemUi
import com.transfer.flash.ui.adaptive.FlashAdaptiveMath
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashSpacing

/** C7. Row geometry is constant for the list, including the swipe background. */
enum class FlashChatDensity(val token: String, val lines: Int) {
    Compact("compact", 1),
    Comfortable("comfortable", 2);

    /** Minimum only, so font scaling can expand either row. */
    val rowHeight = FlashDimensions.chatListRowHeight + FlashSpacing.space16 * (lines - 1)

    /** The repository prepares both labels. Never concatenate during scrolling. */
    fun preview(item: FlashChatListItemUi): String = when {
        item.isTyping -> "typing…"
        this == Comfortable -> item.comfortablePreview
        else -> item.previewText
    }

    companion object {
        /** Null preserves the adaptive default across window resizes and tier changes. */
        fun stored(raw: String?): FlashChatDensity? = entries.firstOrNull { it.token == raw }

        /** Q4. An explicit selection wins even on ULTRA_LOW. */
        fun resolve(raw: String?, desktop: Boolean, widthDp: Float, ultraLow: Boolean): FlashChatDensity =
            stored(raw) ?: if (!ultraLow && (desktop || widthDp >= FlashAdaptiveMath.MediumMinWidthDp)) Comfortable else Compact
    }
}
