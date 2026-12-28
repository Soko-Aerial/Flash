@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.messaging

import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.common.model.FlashRadioPolicy
import com.transfer.flash.core.messaging.group.GroupLocalPreferences
import com.transfer.flash.core.messaging.model.FlashChatListUiState
import com.transfer.flash.core.messaging.model.FlashChatSearchResultsUi
import com.transfer.flash.core.messaging.model.FlashConversationUiState
import com.transfer.flash.core.messaging.model.FlashGroupJoinRequestUi
import com.transfer.flash.core.messaging.model.FlashGroupMemberUi
import com.transfer.flash.core.messaging.model.FlashMessageInfoUi
import com.transfer.flash.core.messaging.model.HubAnnouncementDraft
import com.transfer.flash.core.messaging.model.HubAnnouncementUi
import com.transfer.flash.core.messaging.model.HubPostingRights
import com.transfer.flash.core.messaging.protocol.GroupSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf

/**
 * High-level messaging repository contract for conversation management and message exchange.
 */
public interface FlashChatRepository {
    public val chatListState: StateFlow<FlashChatListUiState>
    public val conversationState: StateFlow<FlashConversationUiState>
    public fun openConversation(conversationId: String)

    /**
     * Opens [conversationId] targeting [targetMessageId] for deep-link navigation (ADR-232, OPT-O04-01).
     * The history pager ensures the target message is loaded into [conversationState].
     */
    public fun openConversation(conversationId: String, targetMessageId: String?) {
        openConversation(conversationId)
    }

    /**
     * Loads the next page of older messages into the open [conversationId] (OPT-O04-01).
     */
    public fun loadMoreHistory(conversationId: String, count: Int = 50) {}
    public fun closeConversation()
    public fun sendText(text: String)

    /** Whether a known direct peer negotiated look suggestions and still passes the trust gate. */
    public fun canSuggestLook(peer: String): Boolean = false

    /** Recheck trust at acceptance, even if the row has been open for a while. */
    public fun mayAcceptLook(peer: String): Boolean = false

    /** Queue a local suggestion for the named direct conversation. RGB values omit the #. */
    public fun suggestLook(peer: String, preset: String, custom: String?, accent: String?) {}


    /**
     * Sends [text] into [conversationId] without opening it, so a forward to several chats reaches
     * each one (the open conversation is not touched). Default no-op for lightweight implementations.
     */
    public fun sendTextTo(conversationId: String, text: String) {}

    /**
     * Queues text in an existing conversation and waits for the message and outbox to commit.
     * Returns `false` when the repository cannot queue it. Delivery runs separately.
     */
    public suspend fun sendTextToPersisted(conversationId: String, text: String): Boolean = false

    /**
     * Idempotent form of [sendTextToPersisted] for callers that may repeat the same send (a notification reply
     * retried after a timeout). [clientMessageId] becomes the message's local id; a second call with an id that
     * is already stored as this device's message in [conversationId] commits nothing and returns `true`.
     * The default ignores the id, which is only correct for implementations without durable storage.
     */
    public suspend fun sendTextToPersisted(conversationId: String, text: String, clientMessageId: String): Boolean =
        sendTextToPersisted(conversationId, text)

    /**
     * Advances [conversationId]'s read cursor to its newest message and tells the author(s), exactly as opening
     * the chat would (a `ReadReceipt`, or a group `Read` frame per active member). Used after a reply typed in a
     * notification: answering a message means it was read. Default no-op.
     */
    public fun markConversationReadFromNotification(conversationId: String) {}

    /**
     * Retry sending a previously failed message (#21, ERROR-089).
     * Re-inserts the message into the outbox with attempts reset and now as createdAt.
     */
    public fun retryMessage(localId: String) {}

    /** Stops an unacknowledged radio retry for this message. A later ACK for an already-sent frame still wins. */
    public fun stopRadioRetry(localId: String) {}

    /**
     * ADR-351 negative ack: [peerDeviceId] says it no longer trusts this device. Fail and remove
     * every queued outgoing message to it so the outbox stops retrying; the bubbles stay Failed.
     */
    public fun failPendingToPeer(peerDeviceId: String, reason: String) {}

    /**
     * Starts or returns an existing 1:1 conversation with a company colleague [deviceId] (Plan B, ADR-134).
     *
     * Validates that:
     * - [deviceId] is not our own device id ("That is you.").
     * - An organisation directory snapshot has been synced ("Connect to the company network once to load your colleagues.").
     * - The local organisation lease is currently valid ("Reconnect to your company network to start a chat with this colleague.").
     * - [deviceId] is present and active in the synced directory ("This person is not in your company directory." or "This person is no longer part of your organisation.").
     *
     * Returns the conversation id on success.
     */
    public suspend fun startColleagueConversation(deviceId: String): FlashResult<String> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Colleague conversation unavailable"))

    /**
     * One-tap pairing from the company directory (Plan B follow-up, ADR-164). Marks [deviceId] as paired on THIS device
     * (the same local trust a code pairing records) when, and only when, it is an organisation colleague whose key is verified
     * against its hub-signed statement on the live session. No code is shown because the statement already authenticates the key.
     * It grants no encryption key, so frames stay plain inside TLS until a code pairing is done. Returns success when already paired.
     */
    public suspend fun pairColleagueFromDirectory(deviceId: String): FlashResult<Unit> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Pairing unavailable"))

    /** Creates an ad-hoc trusted group. Phase 1 allows at most six members including this device. */
    public suspend fun createGroup(name: String, memberIds: Set<String>): FlashResult<String> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Groups unavailable"))

    /** Creates an organization/department group on the Hub (`POST /api/v1/groups`) for ORG_ADMIN / DEPT_ADMIN users. */
    public suspend fun createHubGroup(
        name: String,
        memberIds: Set<String> = emptySet(),
        departmentId: String = "",
    ): FlashResult<String> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Hub group creation unavailable"))

    /** Creates a group with a stable, caller-owned request id for retries of the same draft. */
    public suspend fun createHubGroupForRequest(
        name: String,
        memberIds: Set<String>,
        requestId: String,
        departmentId: String = "",
    ): FlashResult<String> = createHubGroup(name, memberIds, departmentId)

    /** Returns true when this device's directory role allows creating Hub groups (ORG_ADMIN or DEPT_ADMIN). */
    public suspend fun canCreateHubGroup(): Boolean = false

    /** Returns true when [groupId] is a Hub-managed directory group. */
    public fun isHubGroup(groupId: String): Boolean = false

    /** Creates a v2 group with only the creator to be shared via invite link (GM-4). */
    public suspend fun createGroupForInvite(name: String): FlashResult<String> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Groups unavailable"))

    /** Generates an invite link for [groupId] using the current secret and address hints (GM-4). */
    public suspend fun inviteFor(groupId: String): FlashResult<String> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Groups unavailable"))

    /** Accepts an invite link, stores the secret, vouches the inviter, and initiates join (GM-4). */
    public suspend fun acceptInvite(inviteUri: String): FlashResult<String> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Groups unavailable"))

    /**
     * Asks the organization hub to let this device join a directory group (CLI-04). JOINED creates the local
     * conversation and links it to the hub; PENDING records a "waiting for approval" row ([pendingEnterpriseJoins]);
     * REJECTED changes nothing. A hub or network failure is a [FlashResult.Failure] with a sentence for people.
     */
    public suspend fun joinEnterpriseGroup(groupId: String, groupName: String): FlashResult<com.transfer.flash.core.enterprise.EnterpriseJoinResult> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Enterprise directory unavailable"))

    /** Groups this device asked to join that no admin has decided yet: group id to name. Empty without a hub. */
    public val pendingEnterpriseJoins: StateFlow<Map<String, String>>
        get() = EMPTY_PENDING_JOINS

    /** Asks the hub again about every pending join; returns the ones that were decided (JOINED or REJECTED). */
    public suspend fun refreshPendingEnterpriseJoins(): List<com.transfer.flash.core.enterprise.EnterpriseJoinResult> = emptyList()

    /** Join requests waiting for this device's decision as a group admin (optionally for one group). */
    public suspend fun fetchEnterpriseJoinRequests(groupId: String? = null): FlashResult<List<com.transfer.flash.core.enterprise.EnterpriseJoinRequest>> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Enterprise directory unavailable"))

    /** Approves or declines a join request as a group admin. */
    public suspend fun decideEnterpriseJoinRequest(requestId: String, approve: Boolean, reason: String? = null): FlashResult<com.transfer.flash.core.enterprise.EnterpriseJoinResult> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Enterprise directory unavailable"))

    /** What the organization hub said about messages this device sent through it, by message id (bubble notes). */
    public val hubDeliveryNotes: StateFlow<Map<String, com.transfer.flash.core.messaging.hub.HubDeliveryNote>>
        get() = EMPTY_HUB_NOTES

    /** What the radio gateway reported about messages sent over radio, by message id (bubble notes). */
    public val radioDeliveryNotes: StateFlow<Map<String, com.transfer.flash.core.messaging.radio.RadioDeliveryNote>>
        get() = EMPTY_RADIO_NOTES

    /** Hub messages dropped instead of stored (did not verify, or readable content switched off), for the connection details (ADR-126). */
    public val hubDropped: StateFlow<com.transfer.flash.core.messaging.hub.HubDropCounts>
        get() = EMPTY_HUB_DROPPED

    /**
     * The user chose to continue sending to [peerDeviceId] through the hub after their sealing key changed (ADR-126).
     * Returns false when nothing was waiting. Messages held back for that colleague are sent right away.
     */
    public suspend fun confirmHubKeyChange(peerDeviceId: String, expectedFingerprint: String): Boolean = false

    /** Approves a pending join request for [groupId] and issues a certificate (GM-4). Admin-only. */
    public suspend fun approveJoinRequest(groupId: String, subjectId: String): FlashResult<Unit> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Groups unavailable"))

    /** Refuses a pending join request for [groupId] (GM-4). Admin-only. */
    public suspend fun refuseJoinRequest(
        groupId: String,
        subjectId: String,
        reason: String = "declined",
    ): FlashResult<Unit> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Groups unavailable"))

    /**
     * Returns the user-facing status sentence for an accepted invite to [groupId] (Table 8.3, M-03, M-07, M-08).
     * Returns null if no invite exists for [groupId].
     */
    public suspend fun inviteStatusSentence(groupId: String): String? = null

    /** The name this device knows [deviceId] by (paired or discovered), or null: the invite dialog's "Invited by". */
    public fun inviterDisplayName(deviceId: String): String? = null

    /**
     * Retries dialing address hints for all pending invites (e.g. after a network change).
     */
    public suspend fun retryPendingInviteHints(): Unit = Unit

    /**
     * Returns pending join requests for [groupId] awaiting admin decision (GM-10).
     */
    public suspend fun getPendingJoinRequests(groupId: String): List<FlashGroupJoinRequestUi> = emptyList()

    /**
     * Cancels / abandons a pending invite for [groupId] (GM-10).
     */
    public suspend fun cancelPendingInvite(groupId: String): FlashResult<Unit> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Groups unavailable"))

    /** Adds trusted peers to an existing group. */
    public suspend fun addGroupMembers(groupId: String, memberIds: Set<String>): FlashResult<Unit> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Groups unavailable"))

    /**
     * A sentence to show after a successful [addGroupMembers], or null when there is nothing to add. Only a device that
     * is not the owner of a signed group has one: whether a newcomer can accept the group depends on its pairing with
     * the owner, which the adding device cannot see (M-24).
     */
    public suspend fun addGroupMembersAdvice(groupId: String, memberIds: Set<String>): String? = null

    /** Leaves a group and persists a tombstone so stale add frames cannot silently rejoin it. */
    public suspend fun leaveGroup(groupId: String): FlashResult<Unit> = leaveGroup(groupId, null)

    /**
     * ADR-063: Leaves a group, optionally promoting [successorId] to admin before leaving if the owner.
     */
    public suspend fun leaveGroup(groupId: String, successorId: String? = null): FlashResult<Unit> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Groups unavailable"))

    /**
     * ADR-063: Promotes an active member to admin in a v2 group. Owner-only.
     */
    public suspend fun promoteAdmin(groupId: String, deviceId: String): FlashResult<Unit> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Groups unavailable"))

    /**
     * ADR-063: Demotes an active admin to regular member in a v2 group. Owner-only.
     */
    public suspend fun demoteAdmin(groupId: String, deviceId: String): FlashResult<Unit> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Groups unavailable"))

    /**
     * ADR-044 V2 / ADR-063: the owner or admin of a v2 group removes [deviceId]. Fails for unauthorized callers;
     * lightweight implementations decline.
     */
    public suspend fun removeGroupMember(groupId: String, deviceId: String): FlashResult<Unit> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Groups unavailable"))

    /**
     * GM-6: Rotates the group secret ("Change group code"), invalidating prior invites while keeping
     * existing members unaffected. Owner or admin action.
     */
    public suspend fun changeGroupCode(groupId: String): FlashResult<Unit> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Groups unavailable"))

    /**
     * GM-9: Gets the current signed group settings for [groupId].
     */
    public suspend fun getGroupSettings(groupId: String): GroupSettings =
        GroupSettings.defaults(groupId)

    /**
     * GM-9: Updates group settings for [groupId] and distributes the updated bundle to active members.
     * Owner or admin action.
     */
    public suspend fun updateGroupSettings(
        groupId: String,
        joinPolicy: String? = null,
        inviteSharers: String? = null,
        maxMembers: Int? = null,
        swarmServing: Boolean? = null,
        membersMayAdd: Boolean? = null,
        /** ADR-100: a [com.transfer.flash.core.messaging.protocol.GroupHistoryCeiling] name (NONE, H24, D7, D30, ALL). */
        historyCeiling: String? = null,
    ): FlashResult<Unit> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Groups unavailable"))

    /**
     * ADR-100: the join card's answer. Loads up to [windowMs] of earlier messages (and, when [includeFiles], the file
     * offers of the last 7 days), both cut down to the group's ceiling.
     */
    public suspend fun chooseGroupHistory(groupId: String, windowMs: Long, includeFiles: Boolean): FlashResult<Unit> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Groups unavailable"))

    /** ADR-100: "no earlier history" from the join card; later messages still arrive. */
    public suspend fun skipGroupHistory(groupId: String): FlashResult<Unit> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Groups unavailable"))

    /** ADR-100: "Load older messages", up to [windowMs] back and inside the group's ceiling. */
    public suspend fun loadOlderGroupHistory(groupId: String, windowMs: Long): FlashResult<Unit> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Groups unavailable"))

    /**
     * GM-9: Gets device-local preferences for [groupId].
     */
    public suspend fun getGroupLocalPreferences(groupId: String): GroupLocalPreferences =
        GroupLocalPreferences.defaults(groupId)

    /**
     * GM-9: Updates device-local preferences for [groupId].
     */
    public suspend fun updateGroupLocalPreferences(
        groupId: String,
        serveToGroup: Boolean? = null,
        serveWifiOnly: Boolean? = null,
        batteryThresholdPercent: Int? = null,
        keepAvailableDays: Int? = null,
        autoAcceptSizeBytes: Long? = null,
    ): FlashResult<Unit> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Groups unavailable"))

    /** Real roster for the currently requested group; lightweight implementations remain empty. */
    public suspend fun groupMembers(groupId: String): List<FlashGroupMemberUi> = emptyList()

    /**
     * Option D (GO-23): creates a new group owned by this device containing all active, paired members
     * of [groupId] (excluding the previous owner or departed members). The old group remains intact as
     * historical record. Returns the new group ID on success.
     */
    public suspend fun continueInNewGroup(groupId: String): FlashResult<String> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Groups unavailable"))

    /**
     * Message Info (UI-051): who has read, received or not yet received one group message this device sent, observed
     * live while the sheet is open. Null when the message is not one of this device's own group messages (a direct
     * message's info is built by the screen from its bubble status) or does not exist. The default declines.
     */
    public fun observeMessageInfo(messageId: String): Flow<FlashMessageInfoUi?> = flowOf(null)

    /**
     * Legacy group-media hook retained for source compatibility. It cannot provide the complete
     * identity tuple, so the safe default declines the announcement.
     */
    public suspend fun beginGroupAttachment(
        groupId: String,
        recipientDeviceId: String,
        fileName: String,
        mimeType: String,
        sizeBytes: Long,
        wireFileId: String,
    ): Pair<String, String>? = null

    /**
     * Announces one recipient-specific group media transfer. The host owns every identity so the
     * intro and transfer FILE_START cannot diverge. Returns false when the recipient is ineligible
     * or the intro could not be sent. The default keeps lightweight implementations inert.
     */
    public suspend fun beginGroupAttachment(
        groupId: String,
        recipientDeviceId: String,
        messageId: String,
        transferId: String,
        wireFileId: String,
        fileName: String,
        mimeType: String,
        sizeBytes: Long,
    ): Boolean = false

    /**
     * Announces one recipient-specific group media transfer with optional swarm fields (SW-8).
     */
    public suspend fun beginGroupAttachment(
        groupId: String,
        recipientDeviceId: String,
        messageId: String,
        transferId: String,
        wireFileId: String,
        fileName: String,
        mimeType: String,
        sizeBytes: Long,
        root: String?,
        pieceSize: Int?,
        swarm: Int?,
        rootSig: String?,
    ): Boolean = beginGroupAttachment(
        groupId = groupId,
        recipientDeviceId = recipientDeviceId,
        messageId = messageId,
        transferId = transferId,
        wireFileId = wireFileId,
        fileName = fileName,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
    )

    /** Optional listener invoked when a verified group media swarm announcement arrives (SW-8). */
    public var swarmAnnouncementListener: GroupSwarmAnnouncementListener?
        get() = null
        set(_) {}

    /** Optional hook invoked when a group message is deleted for everyone by origin (SW-9). */
    public var onGroupMessageDeletedForEveryone: ((groupId: String, messageId: String) -> Unit)?
        get() = null
        set(_) {}

    /** Returns true if [groupId] is a v2 signed group. */
    public fun isV2Group(groupId: String): Boolean =
        com.transfer.flash.core.messaging.protocol.GroupPolicy.isV2GroupId(groupId)

    /**
     * Checks if [peerId] has proved knowledge of the group secret in this live session (GM-3).
     * Used only for join requests and roster preview (GINV-2). Grants NO chat, call, or file traffic.
     */
    public fun hasProvedGroup(peerId: String, groupId: String): Boolean = false

    /**
     * Initiates mutual proof of group secret knowledge with [peerId] for [groupId] at [epoch] (GM-3).
     */
    public suspend fun initiateGroupProof(
        peerId: String,
        groupId: String,
        epoch: Long,
    ): com.transfer.flash.core.messaging.group.GroupProofResult =
        com.transfer.flash.core.messaging.group.GroupProofResult.UNSUPPORTED

    /**
     * Full-history global search (#12): conversation ids that have at least one non-tombstoned
     * message whose body contains [query] (case-insensitive). Empty for a blank query. Lets the
     * chat list surface a thread even when the match is buried deep in history — not just when it
     * appears in the title or the latest-message preview. Default returns nothing for
     * lightweight/sample implementations; the Room-backed repository overrides it.
     */
    public suspend fun searchMessageBodies(query: String): Set<String> = emptySet()

    /**
     * Plan B Phase B3: Searches matching colleague device IDs in the organization directory snapshot
     * (matching name, department, or role). Returns empty set when unenrolled, expired, or for a blank query.
     */
    public suspend fun searchColleagues(query: String, limit: Int = 20): Set<String> = emptySet()

    /**
     * In-conversation content search: case-insensitive substring match over message
     * bodies within [conversationId]. Returns matching message IDs.
     */
    public suspend fun searchConversationMessages(
        conversationId: String,
        query: String,
        limit: Int = 100,
    ): List<String> = emptyList()

    /**
     * Structured global search (UI-024 upgrade): message-body hits **and attachment-name hits**
     * across every conversation, newest first, each carrying the chat title, sender, snippet and
     * timestamp so the UI can render result rows and deep-link to the matched message.
     *
     * Lightweight/sample implementations return nothing; the Room-backed repository overrides it.
     * [searchMessageBodies] remains as the conversation-id-only view of the same data.
     */
    public suspend fun searchChats(
        query: String,
        limit: Int = 300,
    ): FlashChatSearchResultsUi = FlashChatSearchResultsUi.Empty

    /**
     * Persisted recent searches, newest first (Room `recent_searches`, which already existed but was
     * never read). Chips shown while the global search box is empty.
     */
    public fun observeRecentSearches(limit: Int = 8): Flow<List<String>> = flowOf(emptyList())

    /** Records a completed search. Blank queries are ignored; repeats move the entry to the top. */
    public suspend fun recordRecentSearch(query: String) {}

    /** Clears the whole recent-search history (the chips header's "Clear" action). */
    public suspend fun clearRecentSearches() {}

    /**
     * Send a reply/quote (#8). [replyToId] is the quoted message's local id and [replyToPreview] a
     * short snapshot of its text, both carried on the wire so the peer renders the quote. Default
     * no-op keeps lightweight/sample implementations compiling; the Room-backed repo overrides it.
     */
    public fun sendReply(text: String, replyToId: String, replyToPreview: String) {}

    /**
     * Persist the current unsent composer text for the active conversation (#9), so it survives
     * navigation and process death and is restored via [FlashConversationUiState.draftText]. A blank
     * text clears the draft. Default no-op for lightweight/sample implementations.
     */
    public fun saveDraft(text: String) {}

    /**
     * Persist the unsent composer text of a NAMED conversation. A screen that is leaving cannot rely on the "active"
     * conversation: Back closes it before the screen's dispose runs, and in two-pane a chat switch has already opened the
     * next one, so the active id would be missing or someone else's. Default delegates to [saveDraft] only for
     * implementations that have no per-conversation store.
     */
    public fun saveDraft(conversationId: String, text: String) { saveDraft(text) }

    /**
     * Pin or unpin a message of the active conversation, on this device only: nothing is sent to the peer or the
     * group. Pins survive leaving the chat and a restart and are exposed through
     * [FlashConversationUiState.pinnedMessageIds]. Default no-op for lightweight/sample implementations.
     */
    public fun setMessagePinned(messageId: String, pinned: Boolean) {}

    /**
     * Toggle the local user's [emoji] reaction on a message (#7). Persists the aggregated reaction
     * and broadcasts the delta to the peer. Default no-op for lightweight/sample implementations.
     */
    public fun toggleReaction(messageId: String, emoji: String) {}

    /**
     * Broadcast the local user's typing state for the active conversation (#11). Ephemeral — never
     * persisted. Default no-op for lightweight/sample implementations.
     */
    public fun setTyping(isTyping: Boolean) {}

    public fun openAttachmentPicker()

    /**
     * Write a local chat message row for an outbound attachment so it appears inline in the
     * conversation (image thumbnail / video play button / file card) with live progress joined
     * from the transfer layer via [transferId] (B4). Default no-op keeps lightweight/sample
     * implementations compiling; the Room-backed repository overrides it.
     */
    public fun sendAttachment(
        conversationId: String,
        transferId: String,
        fileName: String,
        mimeType: String,
        sizeBytes: Long,
        localPath: String?,
        /** B9: voice-note duration; 0 for non-audio attachments. */
        voiceDurationMs: Long = 0L,
        /** B9: captured waveform (0..100 samples) rendered by the playback card. */
        voiceAmplitudes: List<Int> = emptyList(),
    ) {}
    /**
     * Writes the sender's single group attachment row under the shared [messageId]. The transfer
     * identity remains separate because each recipient receives its own binary session.
     */
    public fun sendGroupAttachment(
        conversationId: String,
        messageId: String,
        transferId: String,
        fileName: String,
        mimeType: String,
        sizeBytes: Long,
        localPath: String?,
        voiceDurationMs: Long = 0L,
        voiceAmplitudes: List<Int> = emptyList(),
    ) {
        sendAttachment(
            conversationId, transferId, fileName, mimeType, sizeBytes, localPath,
            voiceDurationMs, voiceAmplitudes,
        )
    }

    /**
     * The swarm offer of a group file this device is the origin of ([root], [pieceSize], the origin's signature
     * [rootSig]), recorded on the sender's row before [sendGroupAttachment] even when no member was offered the file
     * as a swarm (none connected yet, or none advertises "sw1"). A member that connects later is then given the offer
     * by catch-up and can pull the file from the swarm (ERROR-117). Default no-op for lightweight/sample implementations.
     */
    public fun recordSwarmOffer(messageId: String, root: String, pieceSize: Int, rootSig: String) {}

    /** Returns active recipient transfer IDs associated with an outbound group message id. */
    public fun getRecipientTransferIds(messageId: String): Set<String> = emptySet()

    public fun enterListSelectionMode(conversationId: String)
    public fun toggleListSelection(conversationId: String)
    public fun clearListSelection()
    public fun archiveConversation(conversationId: String)

    /** Tombstone a single message so it disappears from the conversation. Default no-op keeps
     *  lightweight/sample implementations compiling; the Room-backed repository overrides it. */
    public fun deleteMessage(localId: String) {}

    /** Tombstone several messages locally (conversation multi-select delete). */
    public fun deleteMessages(localIds: Set<String>) {
        localIds.forEach { deleteMessage(it) }
    }

    /**
     * Tombstone one locally authored message and ask every eligible recipient to tombstone it too.
     * Kept separate from [deleteMessage] so UI can explicitly choose local versus shared deletion.
     */
    public fun deleteMessageForEveryone(localId: String) {}

    // Chat-list selection-mode bulk actions (UI-013). Default no-ops keep lightweight/sample
    // implementations compiling; the Room-backed repository overrides them.
    /** Hard-delete the selected conversations and their messages. */
    public fun deleteConversations(ids: Set<String>) {}

    /** Pin or unpin the selected conversations. */
    public fun setConversationsPinned(ids: Set<String>, pinned: Boolean) {}

    /** Mute or unmute the selected conversations. */
    public fun setConversationsMuted(ids: Set<String>, muted: Boolean) {}

    /**
     * True when the incoming transfer [transferId] from [peerDeviceId] belongs to a muted chat, so a host shows it without
     * alerting. A transfer with no message yet counts as part of the direct chat with that peer.
     */
    public suspend fun isTransferInMutedChat(transferId: String, peerDeviceId: String?): Boolean = false

    /** Persist this direct chat's outbound radio-fallback choice. */
    public fun setRadioPolicy(conversationId: String, policy: FlashRadioPolicy) {}

    /** Mark one conversation unread by clearing its read cursor. */
    public fun markConversationUnread(conversationId: String) {}

    /** Mark the selected conversations read (clears their unread badge). */
    public fun markConversationsRead(ids: Set<String>) {}

    /** Archive the selected conversations. Defaults to archiving each individually. */
    public fun archiveConversations(ids: Set<String>) {
        ids.forEach { archiveConversation(it) }
    }

    /** Unarchive a single conversation. */
    public fun unarchiveConversation(conversationId: String) {}

    /** Unarchive the selected conversations. Defaults to unarchiving each individually. */
    public fun unarchiveConversations(ids: Set<String>) {
        ids.forEach { unarchiveConversation(it) }
    }

    /** Updates the local display name used for outbound chat messages and signed groups. */
    public suspend fun updateLocalDisplayName(newName: String) {}

    /**
     * Links an existing or new group to the enterprise relay hub (E2c).
     * Strictly adheres to the Zero Cloud Dump Invariant: past messages stored locally are NEVER uploaded.
     */
    public suspend fun linkGroupToHub(groupId: String, hubUrl: String? = null): FlashResult<Unit> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Enterprise hub linking unavailable"))

    /**
     * Returns true if [groupId] is currently linked to an enterprise relay hub.
     */
    public fun isGroupLinkedToHub(groupId: String): Boolean = false

    /**
     * Unlinks [groupId] from the enterprise relay hub.
     */
    public suspend fun unlinkGroupFromHub(groupId: String): FlashResult<Unit> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Enterprise hub unlinking unavailable"))

    /**
     * Queries enrolled organization members from the enterprise directory (E2c).
     */
    public suspend fun fetchEnterpriseDirectoryMembers(departmentId: String? = null): FlashResult<List<com.transfer.flash.core.enterprise.EnterpriseDirectoryMember>> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Enterprise directory unavailable"))

    /**
     * Queries visible organization groups from the enterprise directory (E2c).
     */
    public suspend fun fetchEnterpriseDirectoryGroups(department: String? = null): FlashResult<List<com.transfer.flash.core.enterprise.EnterpriseDirectoryGroup>> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Enterprise directory unavailable"))

    /** Reactive stream of active announcements visible to the current employee (Plan A3 §4.3). */
    public val hubAnnouncements: Flow<List<HubAnnouncementUi>>
        get() = emptyFlow()

    /** Dynamic count of unread announcements matching the current visibility (Plan A3 §4.3). */
    public val hubUnreadAnnouncementCount: Flow<Int>
        get() = emptyFlow()

    /** Single-flight pull of the changes feed since the last known sequence number (Plan A3 §4.3). */
    public suspend fun refreshHubAnnouncements(): FlashResult<Unit> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Announcements unavailable"))

    /** Full-text search with transparent fallback to local substring match (Plan A3 §4.3). */
    public suspend fun searchHubAnnouncements(
        query: String,
        online: Boolean = true,
    ): FlashResult<List<HubAnnouncementUi>> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Announcements unavailable"))

    /** Acknowledges receipt of an announcement (local state, not synced to hub) (Plan A3 §4.3). */
    public suspend fun markHubAnnouncementRead(id: String) {}

    /** Authoring: posts a new announcement if the local cert allows it (Plan A3 §4.3). */
    public suspend fun postHubAnnouncement(
        draft: HubAnnouncementDraft,
    ): FlashResult<HubAnnouncementUi> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Announcements unavailable"))

    /** Authoring: edits an existing announcement under optimistic concurrency (Plan A3 §4.3). */
    public suspend fun editHubAnnouncement(
        id: String,
        draft: HubAnnouncementDraft,
        expectedSeq: Long,
    ): FlashResult<HubAnnouncementUi> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Announcements unavailable"))

    /** Authoring: removes an announcement (broadcasts tombstone) (Plan A3 §4.3). */
    public suspend fun deleteHubAnnouncement(id: String): FlashResult<Unit> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Announcements unavailable"))

    /** Authoring: toggles pinned status (enforces max-3 limit) (Plan A3 §4.3). */
    public suspend fun setHubAnnouncementPinned(id: String, pinned: Boolean): FlashResult<Unit> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown("Announcements unavailable"))

    /** Reactive capability descriptor for the compose FAB (Plan A3 §4.3). */
    public val canPostHubAnnouncement: Flow<HubPostingRights>
        get() = flowOf(HubPostingRights.None)

    // --- Hub tab read model (UI-058, Plan A4 H6). Defaults are inert so previews and tests need no hub. ---

    /** State of the Hub tab: enrolment, organisation, trust lease, last sync. Emits once the first directory read finished. */
    public val hubState: Flow<com.transfer.flash.core.messaging.model.HubUiState>
        get() = flowOf(com.transfer.flash.core.messaging.model.HubUiState(loaded = true))

    /** Every colleague the caller may see, sorted by name. Sorting and filtering happen here, never in composition. */
    public val hubPeople: Flow<List<com.transfer.flash.core.messaging.model.HubPersonUi>>
        get() = flowOf(emptyList())

    /** [hubPeople] narrowed by [query] (word-prefix, case and accent blind) and optionally one department. */
    public fun searchHubPeople(
        query: String,
        departmentId: String? = null,
    ): Flow<List<com.transfer.flash.core.messaging.model.HubPersonUi>> = flowOf(emptyList())

    /** One colleague by device id (deep link), or null when not visible. */
    public fun hubPerson(deviceId: String): Flow<com.transfer.flash.core.messaging.model.HubPersonUi?> = flowOf(null)

    /** Departments the caller may see (hidden ones only to their members and administrators). */
    public val hubDepartments: Flow<List<com.transfer.flash.core.messaging.model.HubDepartmentUi>>
        get() = flowOf(emptyList())

    /** Organisation groups with the caller's join state. */
    public val hubGroups: Flow<List<com.transfer.flash.core.messaging.model.HubGroupUi>>
        get() = flowOf(emptyList())

    /**
     * Refreshes directory, groups and announcements. Single-flight, at most one real attempt per 15 s; the failure text is a sentence
     * for people. [userInitiated] (pull-to-refresh) bypasses the coordinator's own minimum interval.
     */
    public suspend fun refreshHub(userInitiated: Boolean = false): FlashResult<Unit> =
        FlashResult.Failure(com.transfer.flash.core.common.result.FlashError.Unknown(com.transfer.flash.core.messaging.hub.HubRefreshText.NOT_ENROLLED))
}

private val EMPTY_PENDING_JOINS: StateFlow<Map<String, String>> = MutableStateFlow(emptyMap())
private val EMPTY_HUB_DROPPED: StateFlow<com.transfer.flash.core.messaging.hub.HubDropCounts> =
    MutableStateFlow(com.transfer.flash.core.messaging.hub.HubDropCounts())
private val EMPTY_HUB_NOTES: StateFlow<Map<String, com.transfer.flash.core.messaging.hub.HubDeliveryNote>> = MutableStateFlow(emptyMap())
private val EMPTY_RADIO_NOTES: StateFlow<Map<String, com.transfer.flash.core.messaging.radio.RadioDeliveryNote>> = MutableStateFlow(emptyMap())
