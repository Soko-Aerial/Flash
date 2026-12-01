package com.transfer.flash.ui.chat

import androidx.compose.runtime.Immutable
import com.transfer.flash.core.messaging.model.FlashImageAttachmentUi
import com.transfer.flash.core.messaging.model.FlashMessageGroupPosition
import com.transfer.flash.core.messaging.model.FlashMessageStatus
import com.transfer.flash.core.messaging.model.FlashMessageUi
import com.transfer.flash.core.messaging.model.FlashReaction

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
 * [key] is a message id that belongs (or belonged) to the row: [FlashAlbumMath.buildRows] uses the
 * **first** member's id, and [FlashAlbumRowKeyer] keeps the previous key when the head is deleted or
 * an older page prepends a photo onto the album (TGFIX-CHAT-06, ERROR-1091), so the lazy item, its
 * remembered state and its scroll anchor survive. The scroll-anchor capture in `FlashMessageList`
 * stores lazy-item keys and gives them back later; [FlashAlbumMath.rowIndexForMessage] therefore
 * matches the key as well as the members.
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
        // A failed outgoing photo carries its only retry action in the single-message bubble
        // ("Failed to send. Tap to retry."); folding it into a mosaic would hide that action.
        // TGFIX-CHAT-07: a still-pending photo has no such action, so photos of one send batch fold
        // into their album as soon as each one renders, instead of each jumping into the mosaic only
        // once its delivery is confirmed. The album shows the least-advanced member's status
        // ([albumDeliveryStatus]), so a pending member is never reported as sent.
        if (message.deliveryStatus == FlashMessageStatus.Failed) {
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

    /**
     * Index of the row containing [messageId] - as a member or as its (possibly retained) key - or -1
     * when no loaded row holds it.
     */
    public fun rowIndexForMessage(rows: List<FlashMessageRow>, messageId: String): Int =
        rows.indexOfFirst { row -> row.key == messageId || row.messages.any { it.id == messageId } }

    /**
     * TGFIX-CHAT-07: the status an album's single delivery icon shows - the least-advanced member's,
     * so one still-pending photo keeps the clock on the whole mosaic. Null when no member has one.
     */
    public fun albumDeliveryStatus(row: FlashMessageRow): FlashMessageStatus? {
        var least: FlashMessageStatus? = null
        for (member in row.messages) {
            val status = member.deliveryStatus ?: continue
            val current = least
            least = if (current == null || deliveryRank(status) < deliveryRank(current)) status else current
        }
        return least
    }

    private fun deliveryRank(status: FlashMessageStatus): Int = when (status) {
        FlashMessageStatus.Failed -> 0
        FlashMessageStatus.Pending -> 1
        FlashMessageStatus.Sent -> 2
        FlashMessageStatus.Delivered -> 3
        FlashMessageStatus.Read -> 4
    }

    /**
     * TGFIX-CHAT-06: whether [row] is a genuine new arrival and may play the entrance. A row is new
     * only when neither its key nor any member was on screen before; a photo folding into an album
     * that is already visible, a head deletion that re-forms the album, or an older page prepending
     * onto it never replays the entrance.
     */
    public fun isNewArrival(row: FlashMessageRow, knownIds: Set<String>): Boolean {
        if (row.key in knownIds) return false
        for (member in row.messages) {
            if (member.id in knownIds) return false
        }
        return true
    }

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

/**
 * TGFIX-CHAT-06 (ERROR-1091): keeps album row keys stable across rebuilds of one conversation.
 *
 * [FlashAlbumMath.buildRows] keys a row by its first member, so deleting the head photo, or an older
 * page prepending a photo that joins the album, changed the key: the lazy list then saw one row leave
 * and another arrive, dropped the row's remembered state, played the entrance again and lost a scroll
 * anchor pointing at it. This remembers which key each message's row had and reuses it.
 *
 * Rules, per row, first match wins:
 * 1. a key this row's members had last time that is still free and is either one of this row's own
 *    members or no longer a loaded message (a deleted head);
 * 2. the row's first member id (the [FlashAlbumMath.buildRows] default).
 *
 * Keys stay unique: a live message id can only be claimed by the row that holds it, and a deleted id
 * by the first row that asks for it (an album split by a deletion gives the newer half its own key).
 * Memory is bounded by the loaded messages: the map is rebuilt from the current rows every time.
 * One instance per conversation (`remember(conversationKey)`); not thread-safe, call from composition.
 */
public class FlashAlbumRowKeyer {
    private var keyByMember: HashMap<String, String> = HashMap()

    public fun assign(rows: List<FlashMessageRow>): List<FlashMessageRow> {
        if (rows.isEmpty()) {
            keyByMember = HashMap()
            return rows
        }
        val previous = keyByMember
        val next = HashMap<String, String>(previous.size.coerceAtLeast(16))
        if (previous.isEmpty()) {
            for (row in rows) for (member in row.messages) next[member.id] = row.key
            keyByMember = next
            return rows
        }
        val liveIds = HashSet<String>(rows.size * 2)
        for (row in rows) for (member in row.messages) liveIds.add(member.id)
        val claimed = HashSet<String>(rows.size * 2)
        var changed = false
        val out = ArrayList<FlashMessageRow>(rows.size)
        for (row in rows) {
            var chosen: String? = null
            for (member in row.messages) {
                val candidate = previous[member.id] ?: continue
                if (candidate in claimed) continue
                val ownMember = row.messages.any { it.id == candidate }
                if (ownMember || candidate !in liveIds) {
                    chosen = candidate
                    break
                }
            }
            val key = chosen ?: row.key
            claimed.add(key)
            for (member in row.messages) next[member.id] = key
            if (key != row.key) {
                changed = true
                out.add(row.copy(key = key))
            } else {
                out.add(row)
            }
        }
        keyByMember = next
        return if (changed) out else rows
    }
}

/**
 * TGFIX-CHAT-02 (ERROR-1089): an album's one reaction dock, merged across its members, and which
 * members a tap on a merged chip edits.
 *
 * The old merge summed counts but unioned reactor ids, so the same person reacting with one emoji to
 * two photos showed "2" over one reactor, and a tap edited only the first member carrying the emoji:
 * tapping your own reaction to remove it could leave it on another photo while the chip still showed
 * it as yours.
 */
public object FlashAlbumReactionMath {

    /** One chip per emoji, in first-seen order. */
    public fun merge(members: List<FlashMessageUi>): List<FlashReaction> {
        val order = LinkedHashMap<String, MutableList<FlashReaction>>()
        for (member in members) {
            for (reaction in member.reactions) {
                order.getOrPut(reaction.emoji) { ArrayList(2) }.add(reaction)
            }
        }
        val merged = ArrayList<FlashReaction>(order.size)
        for ((emoji, parts) in order) {
            if (parts.size == 1) {
                merged.add(parts[0])
                continue
            }
            val reactors = LinkedHashSet<String>()
            var sum = 0
            var selfMembers = 0
            var idsComplete = true
            for (part in parts) {
                reactors.addAll(part.reactorIds)
                sum += part.count
                if (part.isSelfReacted) selfMembers++
                if (part.reactorIds.size != part.count) idsComplete = false
            }
            // People, not reactions: with every reactor known, the union is exact. Without ids the
            // only overlap we can prove is our own reaction repeated on several photos.
            val count = if (idsComplete) reactors.size else sum - (selfMembers - 1).coerceAtLeast(0)
            merged.add(
                FlashReaction(
                    emoji = emoji,
                    count = count.coerceAtLeast(1),
                    isSelfReacted = selfMembers > 0,
                    reactorIds = reactors.toList(),
                ),
            )
        }
        return merged
    }

    /**
     * The message ids a tap on [emoji] must toggle so the merged chip ends in the state it shows:
     * every member carrying your reaction (removing it everywhere), otherwise only the
     * representative, the newest member (adding it once).
     */
    public fun toggleTargets(members: List<FlashMessageUi>, emoji: String): List<String> {
        val mine = members.filter { member ->
            member.reactions.any { it.emoji == emoji && it.isSelfReacted }
        }
        if (mine.isNotEmpty()) return mine.map { it.id }
        return listOfNotNull(members.lastOrNull()?.id)
    }

    /** The member a details sheet for [emoji] opens on: the one with the most reactors for it. */
    public fun detailsOwner(members: List<FlashMessageUi>, emoji: String?): FlashMessageUi? {
        if (emoji == null) return members.lastOrNull()
        var best: FlashMessageUi? = null
        var bestCount = -1
        for (member in members) {
            val count = member.reactions.firstOrNull { it.emoji == emoji }?.count ?: continue
            if (count > bestCount) {
                best = member
                bestCount = count
            }
        }
        return best ?: members.lastOrNull()
    }
}
