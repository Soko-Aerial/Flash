package com.transfer.flash.core.swarm.engine

import com.transfer.flash.core.swarm.model.SwarmTombstone

/**
 * What a cancel is stored under: the announcement it names and the member who wrote it (INV-5, INV-6). With the writer in
 * the key, a member who did not share a file can neither cancel it nor take the place of its owner's cancel.
 */
internal data class TombstoneKey(val groupId: String, val messageId: String, val originId: String)

internal fun SwarmTombstone.key(): TombstoneKey = TombstoneKey(groupId, messageId, originId)

/** The only key whose cancel counts for this content: its own announcement, written by its own origin. */
internal fun ContentState.tombstoneKey(): TombstoneKey = TombstoneKey(groupId, messageId, originId)

/** Now that the owner of [content] is known, forgets cancels of it by anybody else, so they are not repeated in summaries. */
internal fun MutableMap<TombstoneKey, SwarmTombstone>.dropWrittenByOthers(content: ContentState) {
    keys.removeAll { it.groupId == content.groupId && it.messageId == content.messageId && it.originId != content.originId }
}

/** What applying a cancel with a valid signature did. */
internal enum class TombstoneOutcome { NEW, ALREADY_KNOWN, NOT_THE_OWNER }
