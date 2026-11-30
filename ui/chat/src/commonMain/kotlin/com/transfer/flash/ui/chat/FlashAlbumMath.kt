package com.transfer.flash.ui.chat

import androidx.compose.runtime.Immutable
import com.transfer.flash.core.messaging.model.FlashImageAttachmentUi
import com.transfer.flash.core.messaging.model.FlashMessageGroupPosition
import com.transfer.flash.core.messaging.model.FlashMessageStatus
import com.transfer.flash.core.messaging.model.FlashMessageUi

/** Task 7d (part two): how many separate photo messages one album bubble may fold together. */
public const val FLASH_ALBUM_MAX_MESSAGES: Int = 4

/**
 * Task 7d (part two): the largest gap between two consecutive photos that still reads as one send.
 *
 * A real album arrives as one burst; a photo sent a minute after the last one is a new thought and
 * keeps its own bubble. One minute matches what the messaging apps this UI is measured against do.
 */
public const val FLASH_ALBUM_WINDOW_MS: Long = 60_000L

/**
 * Task 7d (part two): one row of the conversation list.
 *
 * A row is either a single message (the historical one-message-per-row rendering, unchanged) or an
 * album: consecutive photos from the same sender inside [FLASH_ALBUM_WINDOW_MS], rendered as one
 * mosaic bubble with one timestamp and one reaction dock.
 *
 * [messages] are chronological (oldest first), exactly like the list input, so
 * [representative] — the newest member — is the row's attribution target for a timestamp, a
 * reaction, a selection tap, and message actions.
 *
 * [key] is the **first** member's id, which keeps it equal to a message id: the scroll-anchor capture
 * in `FlashMessageList` stores lazy-item keys and gives them back later, so a row key that was not a
 * message id would make every anchor inside an album miss.
 */
@Immutable
public data class FlashMessageRow(
    public val key: String,
    public val messages: List<FlashMessageUi>,
    public val daySeparator: String?,
) {
    /** True only for a folded row; a single message keeps the ordinary bubble path. */
    public val isAlbum: Boolean = messages.size > 1

    /**
     * The newest member: the row's timestamp, sender header, reactions and action target.
     *
     * [messages] is non-empty by construction ([FlashAlbumMath.buildRows] never emits an empty row),
     * which is also why this is resolved once instead of being a getter: the album surface reads it
     * on every recomposition and must not rebuild a lookup each time.
     */
    public val representative: FlashMessageUi = messages.last()

    /** Every tile in the row, in send order. A folded row contributes one each; a single message all of its own. */
    public val images: List<FlashImageAttachmentUi> = messages.flatMap { it.images }

    public val isMine: Boolean = representative.isMine

    /** Spacing follows the newest member, which is the bubble the reader's eye lands on. */
    public val groupPosition: FlashMessageGroupPosition = representative.groupPosition

    /**
     * Whether the run starts a new sender block. It must come from the FIRST member: the
     * representative is the newest, and the projector never marks a mid-run message as a header.
     */
    public val showsSenderHeader: Boolean = messages.first().showSenderHeader
}

/**
 * Task 7d (part two): folds consecutive same-sender photos into album rows.
 *
 * Pure data, so the folding rules are unit-testable without a device — the same reason
 * `FlashChatScrollMath` exists. Nothing here touches `FlashMessageUi`'s identity: the row *holds*
 * the messages, and every callback the album surface receives still names a real message id.
 */
public object FlashAlbumMath {

    /**
     * True when [message] may be folded with its neighbours.
     *
     * Deliberately strict. A message keeps its own bubble when it carries any of today's attachments
     * or chrome (a file, a voice note, a call event, a radio note, a quoted reply), or a caption —
     * a caption belongs to *that* photo and must not end up under a mosaic of four. A message with no
     * known send time cannot be placed inside the window, so it is never album-eligible.
     *
     * A day separator does **not** disqualify the first photo of a day: [buildRows] carries it onto
     * the row (`FlashMessageRow.daySeparator`), which is what makes the day label render above an
     * album. [canJoin] still refuses a *later* member that starts a new day.
     */
    public fun isAlbumEligible(message: FlashMessageUi): Boolean {
        if (message.sentAtMs <= 0L) return false
        if (message.images.size != 1) return false
        if (message.images.first().uri.isNullOrBlank()) return false
        // A failed or still-queued outgoing photo carries its only retry action in the single-message
        // bubble ("Failed to send. Tap to retry."); folding it into a mosaic would hide that action.
        if (message.deliveryStatus == FlashMessageStatus.Failed ||
            message.deliveryStatus == FlashMessageStatus.Pending
        ) {
            return false
        }
        if (message.fileAttachments.isNotEmpty()) return false
        if (message.voiceAttachments.isNotEmpty()) return false
        if (message.callEvent != null) return false
        if (message.radioNote != null) return false
        if (message.replyTo != null) return false
        if (message.text.isNotBlank()) return false
        return true
    }

    /**
     * Whether [next] continues the album [previous] belongs to, given that the album currently holds
     * [runLength] messages.
     *
     * Same side, same non-blank sender name (a blank name could fold two different people), the same
     * non-blank sender id when both carry one, both eligible, both with a known send time,
     * non-decreasing time inside [FLASH_ALBUM_WINDOW_MS], the later message not starting a new day,
     * and room left under [FLASH_ALBUM_MAX_MESSAGES].
     */
    public fun canJoin(previous: FlashMessageUi, next: FlashMessageUi, runLength: Int): Boolean {
        if (runLength <= 0) return false
        if (runLength >= FLASH_ALBUM_MAX_MESSAGES) return false
        if (previous.isMine != next.isMine) return false
        if (previous.senderName.isBlank() || next.senderName.isBlank()) return false
        if (previous.senderName != next.senderName) return false
        // Two people can share a display name; the id disambiguates when both sides know it.
        if (previous.senderId.isNotBlank() && next.senderId.isNotBlank() &&
            previous.senderId != next.senderId
        ) {
            return false
        }
        if (!isAlbumEligible(previous) || !isAlbumEligible(next)) return false
        if (previous.sentAtMs <= 0L || next.sentAtMs <= 0L) return false
        if (next.sentAtMs < previous.sentAtMs) return false
        if (next.sentAtMs - previous.sentAtMs > FLASH_ALBUM_WINDOW_MS) return false
        if (next.daySeparator != null) return false
        return true
    }

    /**
     * Builds the row list for one conversation page.
     *
     * [messages] must be chronological (oldest first), as `FlashMessageList` receives them. A message
     * with `sentAtMs == 0` always starts its own single row even when it looks album-shaped.
     */
    public fun buildRows(messages: List<FlashMessageUi>): List<FlashMessageRow> {
        if (messages.isEmpty()) return emptyList()

        val rows = ArrayList<FlashMessageRow>(messages.size)
        var members = ArrayList<FlashMessageUi>(FLASH_ALBUM_MAX_MESSAGES)
        var rowKey = messages.first().id
        var separator: String? = messages.first().daySeparator

        fun flush() {
            if (members.isNotEmpty()) {
                rows.add(
                    FlashMessageRow(
                        key = rowKey,
                        messages = members,
                        daySeparator = separator,
                    ),
                )
            }
        }

        for (message in messages) {
            val previous = members.lastOrNull()
            if (previous != null && canJoin(previous = previous, next = message, runLength = members.size)) {
                members.add(message)
            } else {
                flush()
                members = ArrayList(FLASH_ALBUM_MAX_MESSAGES)
                rowKey = message.id
                separator = message.daySeparator
                members.add(message)
            }
        }
        flush()
        return rows
    }

    /** Index of the row containing [messageId], or -1 when no loaded row holds it. */
    public fun rowIndexForMessage(rows: List<FlashMessageRow>, messageId: String): Int =
        rows.indexOfFirst { row -> row.messages.any { it.id == messageId } }

    /**
     * Index of the first row containing any of [messageIds], tried in order.
     *
     * This is how a saved scroll anchor (`primary id + fallbacks`) is resolved once rows can hold more
     * than one message: the anchor's primary id is a row key today, but a deleted head photo re-forms
     * the album, so a surviving fallback must still find the right row.
     */
    public fun rowIndexForAnyMessage(rows: List<FlashMessageRow>, messageIds: List<String>): Int {
        for (messageId in messageIds) {
            val index = rowIndexForMessage(rows, messageId)
            if (index >= 0) return index
        }
        return -1
    }
}
