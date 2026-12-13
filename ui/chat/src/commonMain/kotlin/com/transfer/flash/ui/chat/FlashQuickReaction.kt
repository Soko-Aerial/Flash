package com.transfer.flash.ui.chat

import com.transfer.flash.core.messaging.model.FlashMessageStatus

/**
 * Pure policy and constants for double-tap quick reactions on message bubbles (`B5`, `D6`, Q1).
 *
 * Owner-locked emoji is `👍`. Kept dependency-free so unit tests can exhaustively verify every
 * selection, group membership, and delivery status gate without Compose.
 */
object FlashQuickReaction {

    /** Owner-locked default quick reaction emoji (`👍`, U+1F44D). */
    const val EMOJI: String = "\uD83D\uDC4D"

    /** TalkBack / desktop accessibility action label exposed on quick-reactable bubbles. */
    const val SEMANTICS_LABEL: String = "React with $EMOJI"

    /**
     * Returns true iff a bubble should arm `combinedClickable(onDoubleClick = ...)`.
     *
     * Returning false disables double-tap handling completely (passing `onDoubleClick = null`)
     * so single taps in selection mode execute with zero double-tap timeout delay, and
     * pending/failed/disallowed messages produce neither a reaction nor haptic feedback.
     */
    fun canQuickReact(
        inSelectionMode: Boolean,
        reactionsAllowed: Boolean,
        deliveryStatus: FlashMessageStatus?,
        doubleTapEnabled: Boolean = true,
    ): Boolean {
        if (!doubleTapEnabled || inSelectionMode || !reactionsAllowed) return false
        return deliveryStatus != FlashMessageStatus.Pending &&
            deliveryStatus != FlashMessageStatus.Failed
    }
}
