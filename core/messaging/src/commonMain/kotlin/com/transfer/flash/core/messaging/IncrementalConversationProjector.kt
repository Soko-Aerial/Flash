package com.transfer.flash.core.messaging

import com.transfer.flash.core.messaging.model.FlashAttachmentProgress
import com.transfer.flash.core.messaging.model.FlashFileTransferStatus
import com.transfer.flash.core.messaging.model.FlashMessageGroupPosition
import com.transfer.flash.core.messaging.model.FlashMessageUi
import com.transfer.flash.core.messaging.model.FlashQuotedReplyUi
import com.transfer.flash.core.messaging.model.FlashReaction
import com.transfer.flash.core.messaging.radio.RadioDeliveryNote
import com.transfer.flash.core.messaging.util.FlashDayLabelCalendar
import com.transfer.flash.core.messaging.util.dayLabelFor
import com.transfer.flash.core.messaging.util.platformDayLabelCalendar
import com.transfer.flash.core.persistence.db.dao.GroupDeliveryCount
import com.transfer.flash.core.persistence.db.entity.MessageEntity
import com.transfer.flash.core.persistence.db.entity.ReactionEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Local-only sender id used for quiet non-blocking Hub system lines (D3 key rotation). */
internal const val HUB_SYSTEM_SENDER_ID: String = "system"

/**
 * Lock-free per-open-conversation paging window state (OP-01, CH-09).
 *
 * Separates [requestedLimit] from [observedLimit]/[observedCount] so rapid `loadMoreHistory` calls
 * deduplicate while a page query is in flight, and stop cleanly once the database returns fewer
 * rows than requested (local history exhausted).
 */
internal data class PageWindowState(
    val requestedLimit: Int,
    val observedLimit: Int = 0,
    val observedCount: Int = 0,
    val hasObserved: Boolean = false,
)

internal class OpenConversationPagingState(
    val conversationId: String,
    initialLimit: Int,
) {
    val state = MutableStateFlow(PageWindowState(requestedLimit = initialLimit))

    fun onPageObserved(limit: Int, count: Int) {
        state.update { current ->
            current.copy(
                observedLimit = limit,
                observedCount = count,
                hasObserved = true,
            )
        }
    }

    /**
     * Advances [PageWindowState.requestedLimit] by [count] when an initial page has been observed,
     * no expansion is currently in flight, and the last query did not exhaust local history.
     *
     * @return `true` when [requestedLimit] actually increased.
     */
    fun tryRequestMore(count: Int): Boolean {
        if (count <= 0) return false
        var accepted = false
        state.update { current ->
            if (!current.hasObserved ||
                current.observedLimit < current.requestedLimit ||
                current.observedCount < current.observedLimit
            ) {
                accepted = false
                current
            } else {
                accepted = true
                current.copy(requestedLimit = current.requestedLimit + count)
            }
        }
        return accepted
    }
}

/**
 * Incremental two-stage conversation row projector (CH-05..CH-08).
 *
 * Stage 1 ([projectBase]) runs only when the Room `messages` window changes: it computes
 * day separators, group positions, initials, timestamps, and quoted-reply previews while reusing
 * prior base [FlashMessageUi] instances for unchanged rows.
 *
 * Stage 2 ([applyOverlays]) runs when either the base snapshot or fast-moving inputs
 * (attachment transfer progress, reactions, group delivery counts, radio notes) emit, preserving
 * exact [FlashMessageUi] object identity (`===`) for every unaffected message row.
 * Persisted drafts and pins are joined outside this projector so draft/pin edits never re-map rows.
 */
internal class IncrementalConversationProjector(
    private val localDeviceId: String,
    private val computeInitials: (String) -> String,
    private val formatTime: (Long) -> String,
    private val mapStatus: (String) -> com.transfer.flash.core.messaging.model.FlashMessageStatus,
    private val applyCallEvent: (FlashMessageUi, MessageEntity) -> FlashMessageUi,
    private val resolveAttachmentProgress: (MessageEntity, Map<String, FlashAttachmentProgress>) -> FlashAttachmentProgress?,
    private val applyAttachmentWithLive: (FlashMessageUi, MessageEntity, FlashAttachmentProgress?) -> FlashMessageUi,
    private val decodeReactions: (List<ReactionEntity>) -> List<FlashReaction>,
    private val memberNameOf: (String) -> String?,
    private val calendar: FlashDayLabelCalendar = platformDayLabelCalendar(),
) {
    internal data class BaseSnapshot(
        val entitiesChronological: List<MessageEntity>,
        val baseMessages: List<FlashMessageUi>,
        val newestMessageId: String?,
        val newestInboundId: String?,
    )

    internal data class ProjectedSnapshot(
        val messages: List<FlashMessageUi>,
        val newestMessageId: String?,
        val newestInboundId: String?,
    )

    private class BaseRowEntry(
        val entity: MessageEntity,
        val baseUi: FlashMessageUi,
    )

    private class ProjectedRowEntry(
        val baseUi: FlashMessageUi,
        val reactionRows: List<ReactionEntity>,
        val decodedReactions: List<FlashReaction>,
        val deliveryCount: GroupDeliveryCount?,
        val radioNote: RadioDeliveryNote?,
        val attachmentProgress: FlashAttachmentProgress?,
        val recipientNamesSnapshot: Map<String, String>,
        val finalUi: FlashMessageUi,
    )

    private var prevBaseById: Map<String, BaseRowEntry> = emptyMap()
    private var prevProjectedById: Map<String, ProjectedRowEntry> = emptyMap()
    private var prevProjectedList: List<FlashMessageUi> = emptyList()

    fun projectBase(entitiesNewestFirst: List<MessageEntity>, nowMs: Long): BaseSnapshot {
        val newestMessageId = entitiesNewestFirst.firstOrNull()?.localId
        val newestInboundId = entitiesNewestFirst.firstOrNull {
            it.senderId != localDeviceId && it.senderId != HUB_SYSTEM_SENDER_ID
        }?.localId
        if (entitiesNewestFirst.isEmpty()) {
            prevBaseById = emptyMap()
            return BaseSnapshot(
                entitiesChronological = emptyList(),
                baseMessages = emptyList(),
                newestMessageId = null,
                newestInboundId = null,
            )
        }

        val byLocalId = HashMap<String, MessageEntity>(entitiesNewestFirst.size * 2)
        for (entity in entitiesNewestFirst) {
            byLocalId[entity.localId] = entity
        }

        val chronological = entitiesNewestFirst.asReversed()
        val count = chronological.size
        val senderNames = Array(count) { i ->
            val e = chronological[i]
            e.senderName ?: if (e.senderId == localDeviceId) "You" else "Peer"
        }
        val isMineFlags = BooleanArray(count) { i -> chronological[i].senderId == localDeviceId }
        val daySeparators = arrayOfNulls<String>(count)
        var previousDay: Long? = null
        for (i in 0 until count) {
            val sentAt = chronological[i].sentAt
            val day = calendar.localDate(sentAt).epochDay
            if (day != previousDay) {
                daySeparators[i] = dayLabelFor(sentAtMs = sentAt, nowMs = nowMs, calendar = calendar)
                previousDay = day
            }
        }

        val nextBaseById = HashMap<String, BaseRowEntry>(count * 2)
        val baseMessages = ArrayList<FlashMessageUi>(count)

        for (i in 0 until count) {
            val entity = chronological[i]
            val senderName = senderNames[i]
            val isMine = isMineFlags[i]
            val daySeparator = daySeparators[i]

            val sameSenderAsPrevious = i > 0 &&
                senderNames[i - 1] == senderName &&
                isMineFlags[i - 1] == isMine &&
                daySeparator == null
            val sameSenderAsNext = i + 1 < count &&
                senderNames[i + 1] == senderName &&
                isMineFlags[i + 1] == isMine &&
                daySeparators[i + 1] == null

            val groupPosition = when {
                !sameSenderAsPrevious && !sameSenderAsNext -> FlashMessageGroupPosition.SINGLE
                !sameSenderAsPrevious && sameSenderAsNext -> FlashMessageGroupPosition.TOP
                sameSenderAsPrevious && sameSenderAsNext -> FlashMessageGroupPosition.MIDDLE
                else -> FlashMessageGroupPosition.BOTTOM
            }
            val showSenderHeader = !isMine && !sameSenderAsPrevious

            val quotedId = entity.replyToId
            val quoted = if (quotedId != null) byLocalId[quotedId] else null
            val quotedSenderName = if (quotedId != null) {
                quoted?.senderName
                    ?: quoted?.senderId?.let { if (it == localDeviceId) "You" else it }
                    ?: ""
            } else null
            val quotedTextSnippet = if (quotedId != null) {
                entity.replyToPreview ?: quoted?.text ?: ""
            } else null
            val quotedIsMine = if (quotedId != null) quoted?.senderId == localDeviceId else false

            val prev = prevBaseById[entity.localId]
            val prevReply = prev?.baseUi?.replyTo
            val replyUnchanged = if (quotedId == null) {
                prevReply == null
            } else {
                prevReply != null &&
                    prevReply.messageId == quotedId &&
                    prevReply.senderName == quotedSenderName &&
                    prevReply.textSnippet == quotedTextSnippet &&
                    prevReply.isMine == quotedIsMine
            }

            val baseUi = if (
                prev != null &&
                prev.entity == entity &&
                prev.baseUi.daySeparator == daySeparator &&
                prev.baseUi.groupPosition == groupPosition &&
                prev.baseUi.showSenderHeader == showSenderHeader &&
                replyUnchanged
            ) {
                prev.baseUi
            } else {
                val replyTo = if (quotedId != null) {
                    FlashQuotedReplyUi(
                        messageId = quotedId,
                        senderName = quotedSenderName!!,
                        textSnippet = quotedTextSnippet!!,
                        isMine = quotedIsMine,
                    )
                } else null
                val rawBase = FlashMessageUi(
                    id = entity.localId,
                    senderName = senderName,
                    senderInitials = computeInitials(entity.senderName ?: entity.senderId),
                    timeLabel = formatTime(entity.sentAt),
                    text = entity.text,
                    isMine = isMine,
                    deliveryStatus = mapStatus(entity.status),
                    replyTo = replyTo,
                    groupPosition = groupPosition,
                    showSenderHeader = showSenderHeader,
                    daySeparator = daySeparator,
                    // Task 7d (part two): the album window is decided from real send times, not the
                    // formatted label. `entity` equality above already covers a changed `sentAt`.
                    sentAtMs = entity.sentAt,
                    // F7: the device id disambiguates two senders who share a display name.
                    senderId = entity.senderId,
                )
                applyCallEvent(rawBase, entity)
            }

            nextBaseById[entity.localId] = BaseRowEntry(entity = entity, baseUi = baseUi)
            baseMessages.add(baseUi)
        }

        prevBaseById = nextBaseById
        return BaseSnapshot(
            entitiesChronological = chronological,
            baseMessages = baseMessages,
            newestMessageId = newestMessageId,
            newestInboundId = newestInboundId,
        )
    }

    fun applyOverlays(
        base: BaseSnapshot,
        progressByTransfer: Map<String, FlashAttachmentProgress>,
        reactionRows: List<ReactionEntity>,
        deliveryCounts: List<GroupDeliveryCount>,
        radioNotes: Map<String, RadioDeliveryNote>,
    ): ProjectedSnapshot {
        val chronological = base.entitiesChronological
        if (chronological.isEmpty()) {
            prevProjectedById = emptyMap()
            prevProjectedList = emptyList()
            return ProjectedSnapshot(
                messages = emptyList(),
                newestMessageId = base.newestMessageId,
                newestInboundId = base.newestInboundId,
            )
        }

        val reactionsByMessage = if (reactionRows.isEmpty()) {
            emptyMap()
        } else {
            reactionRows.groupBy { it.messageId }
        }
        val deliveryByMessage = if (deliveryCounts.isEmpty()) {
            emptyMap()
        } else {
            deliveryCounts.associateBy { it.messageId }
        }

        val count = chronological.size
        val nextProjectedById = HashMap<String, ProjectedRowEntry>(count * 2)
        val result = ArrayList<FlashMessageUi>(count)
        var allIdenticalToPreviousList = count == prevProjectedList.size

        for (i in 0 until count) {
            val entity = chronological[i]
            val baseUi = base.baseMessages[i]
            val id = entity.localId
            val prev = prevProjectedById[id]

            val currReactionRows = reactionsByMessage[id].orEmpty()
            val currDelivery = deliveryByMessage[id]?.takeIf { entity.senderId == localDeviceId }
            val currRadioNote = radioNotes[id]
            val currProgress = if (entity.attachmentTransferId != null) {
                resolveAttachmentProgress(entity, progressByTransfer)
            } else {
                null
            }

            val baseSame = prev != null && prev.baseUi === baseUi
            val reactionsSame = prev != null && prev.reactionRows == currReactionRows
            val deliverySame = prev != null && prev.deliveryCount == currDelivery
            val radioSame = prev != null && prev.radioNote == currRadioNote

            val needsRecipientNames = baseUi.isMine &&
                currProgress != null &&
                currProgress.recipients.isNotEmpty() &&
                currProgress.status != FlashFileTransferStatus.Downloaded
            val currRecipientNames: Map<String, String> = if (needsRecipientNames) {
                currProgress!!.recipients.associate { recipient ->
                    recipient.peerId to (memberNameOf(recipient.peerId) ?: "")
                }
            } else {
                emptyMap()
            }
            val progressSame = if (entity.attachmentTransferId == null) {
                true
            } else {
                prev != null &&
                    prev.attachmentProgress == currProgress &&
                    prev.recipientNamesSnapshot == currRecipientNames
            }

            val finalUi: FlashMessageUi
            val decodedReactions: List<FlashReaction>
            if (baseSame && reactionsSame && deliverySame && radioSame && progressSame) {
                finalUi = prev!!.finalUi
                decodedReactions = prev.decodedReactions
            } else if (baseSame && progressSame && deliverySame) {
                decodedReactions = if (reactionsSame) prev!!.decodedReactions else decodeReactions(currReactionRows)
                finalUi = prev!!.finalUi.copy(
                    reactions = decodedReactions,
                    radioNote = currRadioNote,
                )
            } else {
                decodedReactions = if (reactionsSame && prev != null) {
                    prev.decodedReactions
                } else {
                    decodeReactions(currReactionRows)
                }
                val deliveredTo = currDelivery?.deliveredTo
                val deliveredTotal = currDelivery?.deliveredTotal
                val withMeta = if (
                    baseUi.deliveredTo == deliveredTo &&
                    baseUi.deliveredTotal == deliveredTotal &&
                    baseUi.reactions == decodedReactions &&
                    baseUi.radioNote == currRadioNote
                ) {
                    baseUi
                } else {
                    baseUi.copy(
                        deliveredTo = deliveredTo,
                        deliveredTotal = deliveredTotal,
                        reactions = decodedReactions,
                        radioNote = currRadioNote,
                    )
                }
                finalUi = if (entity.attachmentTransferId != null) {
                    applyAttachmentWithLive(withMeta, entity, currProgress)
                } else {
                    withMeta
                }
            }

            if (allIdenticalToPreviousList && finalUi !== prevProjectedList[i]) {
                allIdenticalToPreviousList = false
            }

            nextProjectedById[id] = ProjectedRowEntry(
                baseUi = baseUi,
                reactionRows = currReactionRows,
                decodedReactions = decodedReactions,
                deliveryCount = currDelivery,
                radioNote = currRadioNote,
                attachmentProgress = currProgress,
                recipientNamesSnapshot = currRecipientNames,
                finalUi = finalUi,
            )
            result.add(finalUi)
        }

        val stableList = if (allIdenticalToPreviousList) prevProjectedList else result
        prevProjectedById = nextProjectedById
        prevProjectedList = stableList
        return ProjectedSnapshot(
            messages = stableList,
            newestMessageId = base.newestMessageId,
            newestInboundId = base.newestInboundId,
        )
    }
}
