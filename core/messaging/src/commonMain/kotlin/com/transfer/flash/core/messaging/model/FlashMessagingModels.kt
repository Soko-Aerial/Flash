package com.transfer.flash.core.messaging.model

import com.transfer.flash.core.common.model.FlashDeviceId
import com.transfer.flash.core.common.model.FlashPeerPresence
import com.transfer.flash.core.messaging.group.GroupLocalPreferences
import com.transfer.flash.core.messaging.protocol.GroupSettings

@JvmInline
public value class FlashMessageId(public val value: String)

@JvmInline
public value class FlashConversationId(public val value: String)

public enum class FlashMessageStatus {
    Pending,
    Sent,
    Delivered,
    Read,
    Failed,
}

public enum class FlashMessageGroupPosition {
    SINGLE,
    TOP,
    MIDDLE,
    BOTTOM,
}

public enum class FlashListPreviewDelivery {
    Sending,
    Sent,
    Delivered,
    Read,
    Failed,
}

public enum class FlashNetworkTransport {
    Lan,
    WifiDirect,
    Relay,

    /**
     * A hardware radio link (ADR-228): the peer is reachable only through this device's KISS TNC gateway,
     * so text can go out but nothing else can. The header badge reads "Radio" instead of "No link".
     */
    Radio,
    Unknown,
}

/**
 * Stability and immutability marker for Compose and UI layer virtualization.
 * Marks that a class produces immutable instances and property access is deterministic.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.BINARY)
public annotation class Immutable

public enum class FlashFileTransferStatus {
    NotDownloaded,
    AwaitingAcceptance,
    Transferring,
    Paused,
    Downloaded,
    Failed,

    /** The user (or the peer) stopped the transfer on purpose. Not a fault, and never retried by a tap. */
    Cancelled,
}

@Immutable
public data class FlashAttachment(
    val id: String,
    val name: String,
    val size: Long,
    val mimeType: String,
    val uri: String? = null,
)

@Immutable
public data class FlashMessage(
    val id: FlashMessageId,
    val conversationId: FlashConversationId,
    val senderId: FlashDeviceId,
    val senderName: String,
    val text: String,
    val timestamp: Long,
    val isMine: Boolean,
    val status: FlashMessageStatus = FlashMessageStatus.Sent,
    val attachments: List<FlashAttachment> = emptyList(),
)

/**
 * Aggregated reaction on a message (UI-009).
 *
 * One entry per unique emoji. [isSelfReacted] indicates whether the local
 * user contributed to this reaction.
 */
@Immutable
public data class FlashReaction(
    val emoji: String,
    val count: Int,
    val isSelfReacted: Boolean = false,
    val reactorIds: List<String> = emptyList(),
)

/**
 * In-bubble reference to a previous quoted message (UI-010).
 */
@Immutable
public data class FlashQuotedReplyUi(
    val messageId: String,
    val senderName: String,
    val textSnippet: String,
    val isMine: Boolean = false,
)

/**
 * Live transfer progress for a chat attachment, keyed by transferId, injected from the transfer
 * layer so a chat bubble can render inline send/receive progress alongside the Transfers tab (B4).
 * Pure data (no Android types) → the join between chat rows and live transfers stays testable.
 */
@Immutable
public data class FlashAttachmentProgress(
    /** 0f..1f fraction of bytes moved. */
    val progress: Float,
    val status: FlashFileTransferStatus,
    /** Openable local file: source URI while sending, received path once inbound completes. */
    val localPath: String? = null,
    val speedMbps: Float = 0f,
    val etaSeconds: Int = 0,
    val waitReason: String? = null,
    val canGoOffline: Boolean = false,
    val holdersOnline: Int = 0,
    val errorMessage: String? = null,
    val bytesDone: Long = 0L,
    val bytesTotal: Long = 0L,
    /** Real swarm piece map (0 missing, 1 on peers, 2 in flight, 3 verified); empty when this is not a swarm transfer. */
    val pieceBlocks: List<Int> = emptyList(),
    /** Sender of a group swarm file: each member's progress, by device id; empty for everything else. */
    val recipients: List<FlashRecipientProgress> = emptyList(),
    /** The file goes through the organisation hub (ADR-216): the bubble words its line for the hub, not for Wi-Fi. */
    val viaHub: Boolean = false,
)

/** One member's progress on a file this device is sending to a group (by device id; the repository adds the name). */
@Immutable
public data class FlashRecipientProgress(
    val peerId: String,
    /** 0f..1f share of the file this member holds. */
    val progress: Float,
    val hasAll: Boolean,
    val online: Boolean,
    val bytesPerSec: Long = 0L,
)

/** One row of the sender's "who has the file" list in a bubble. */
@Immutable
public data class FlashFileRecipientUi(
    val id: String,
    val name: String,
    val progress: Float,
    val hasAll: Boolean,
    val online: Boolean,
    val speedMbps: Float = 0f,
)

/**
 * File attachment representation for conversation UI (UI-016).
 */
@Immutable
public data class FlashFileAttachmentUi(
    val id: String,
    val name: String,
    val sizeBytes: Long,
    val mimeType: String = "application/octet-stream",
    val transferStatus: FlashFileTransferStatus = FlashFileTransferStatus.Downloaded,
    val transferProgress: Float = 1.0f,
    val transferSpeedMbps: Float = 0f,
    val etaSeconds: Int = 0,
    val localUri: String? = null,
    val waitReason: String? = null,
    val canGoOffline: Boolean = false,
    val holdersOnline: Int = 0,
    val detailLine: String? = null,
    /** Real swarm piece map; empty for a 1:1 transfer, in which case no map is drawn. */
    val pieceBlocks: List<Int> = emptyList(),
    /** Sender only: who already has the file and how fast the others are getting it; empty when not a group send. */
    val recipients: List<FlashFileRecipientUi> = emptyList(),
    /** How many members the sender is waiting on in total (>= recipients seen); 0 when unknown. */
    val recipientsTotal: Int = 0,
)

/**
 * Image attachment representation for conversation photo messages and grids (UI-017).
 */
@Immutable
public data class FlashImageAttachmentUi(
    val id: String,
    val uri: String? = null,
    val thumbUri: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val mimeType: String = "image/jpeg",
    val caption: String? = null,
    val seedColor: Long = 0xFF2A2D36,
    /** Video attachments reuse the image tile for a thumbnail but overlay a play button (B4). */
    val isVideo: Boolean = false,
)

/**
 * Voice message attachment representation for conversation UI (UI-019).
 *
 * [amplitudes] are pre-computed normalized loudness samples (0..100) captured at
 * record/send time; playback cards resample them into waveform bars.
 */
@Immutable
public data class FlashVoiceAttachmentUi(
    val id: String,
    val uri: String? = null,
    val durationMs: Long = 0L,
    val amplitudes: List<Int> = emptyList(),
    val mimeType: String = "audio/aac",
    val transferStatus: FlashFileTransferStatus = FlashFileTransferStatus.Downloaded,
)

/**
 * What a finished call looks like in a chat thread (UI-050).
 *
 * The four cases are the ones worth distinguishing visually; the wire protocol has no call-log
 * frame, so each device derives its own row from state it already held when the call ended.
 */
public enum class FlashCallEventKind {
    /** This device placed the call and media flowed. */
    Outgoing,

    /** The peer called and media flowed. */
    Incoming,

    /** The peer called and media never flowed — declined here, or the caller gave up. */
    Missed,

    /** This device called and the peer never answered or declined. */
    Unanswered,
}

/**
 * A call row in a conversation (UI-050) — the chat-side record of a voice or video call.
 *
 * Attached to a [FlashMessageUi] rather than being a message type of its own so a call row
 * inherits bubble selection, long-press and timestamps for free.
 */
@Immutable
public data class FlashCallEventUi(
    val kind: FlashCallEventKind,
    val video: Boolean,
    /** How long media actually flowed, ms. Zero when the call never connected. */
    val durationMs: Long = 0L,
) {
    /** True for the one case that deserves a different colour: an incoming call with no media. */
    public val missed: Boolean
        get() = kind == FlashCallEventKind.Missed

    /** `"7:04"` / `"1:02:11"`, or null when the call never connected. */
    public val durationLabel: String?
        get() {
            if (durationMs <= 0L) return null
            val totalSeconds = durationMs / 1000L
            val seconds = totalSeconds % 60L
            val minutes = (totalSeconds / 60L) % 60L
            val hours = totalSeconds / 3600L
            return if (hours > 0L) {
                "%d:%02d:%02d".format(hours, minutes, seconds)
            } else {
                "%d:%02d".format(minutes, seconds)
            }
        }
}

@Immutable
public data class FlashMessageUi(
    val id: String,
    val senderName: String,
    val senderInitials: String,
    val timeLabel: String,
    val text: String,
    val isMine: Boolean,
    val images: List<FlashImageAttachmentUi> = emptyList(),
    val fileAttachments: List<FlashFileAttachmentUi> = emptyList(),
    val voiceAttachments: List<FlashVoiceAttachmentUi> = emptyList(),
    val reactions: List<FlashReaction> = emptyList(),
    val replyTo: FlashQuotedReplyUi? = null,
    val deliveryStatus: FlashMessageStatus? = null,
    /** Delivered recipients for an outbound group message; null when no group-delivery rows exist. */
    val deliveredTo: Int? = null,
    /** Total recipient rows for an outbound group message; null outside that aggregate. */
    val deliveredTotal: Int? = null,
    val groupPosition: FlashMessageGroupPosition = FlashMessageGroupPosition.SINGLE,
    val showSenderHeader: Boolean = true,
    /** Label rendered before this message when it starts a new local calendar day. */
    val daySeparator: String? = null,
    /** Non-null when this row is a call log entry instead of a text/attachment message. */
    val callEvent: FlashCallEventUi? = null,
    /**
     * ADR-227: how this outgoing message stands on the hardware radio (transmitted, waiting for the acknowledgement,
     * delivered, or the refusal sentence). Null for every message that did not go by radio.
     */
    val radioNote: com.transfer.flash.core.messaging.radio.RadioDeliveryNote? = null,
    /**
     * Task 7d (part two): the message's send time in epoch milliseconds, so the chat list can fold
     * consecutive same-sender photos into one album bubble (see `FlashAlbumMath`). `0L` means
     * "unknown" — any producer that does not set it — and such a row is never album-eligible, so a
     * caller that fills only the display fields keeps today's one-row-per-message rendering.
     *
     * Additive and local: it is projected from `MessageEntity.sentAt` and is not part of the wire
     * protocol or a Room column of its own.
     */
    val sentAtMs: Long = 0L,
    /**
     * Task 7d (part two, F7): the sender's device id, when known. `""` means "unknown" (a producer
     * that only fills the display fields). Album folding compares it when both sides are non-blank,
     * so two people who happen to share a display name never merge into one mosaic.
     *
     * Additive and local: projected from `MessageEntity.senderId`; not on the wire.
     */
    val senderId: String = "",
)

@Immutable
public data class FlashChatListItemUi(
    val id: String,
    val title: String,
    val avatarInitials: String,
    val avatarSeed: String = title,
    val previewText: String,
    val timestamp: String,
    val unreadCount: Int = 0,
    val isPinned: Boolean = false,
    val isMuted: Boolean = false,
    val isTyping: Boolean = false,
    val presence: FlashPeerPresence = FlashPeerPresence.Offline,
    val isGroup: Boolean = false,
    /** Group Phase C: how many members are online right now (0 for direct chats). */
    val groupOnlineCount: Int = 0,
    val previewIsMedia: Boolean = false,
    /** Prepared outside composition, with group sender when available. */
    val comfortablePreview: String = previewText,
    val previewDelivery: FlashListPreviewDelivery? = null,
    val sortOrder: Long = 0L,
    val isArchived: Boolean = false,
    /** Plan B Phase B3: whether this peer is a verified organisation colleague. */
    val isColleague: Boolean = false,
    val orgName: String? = null,
)

/**
 * One message-body hit of a global (cross-conversation) search (UI-024 upgrade).
 *
 * The old search path collapsed every matching row into a `Set<String>` of conversation ids,
 * which is why a chat could appear as a result with no way to see *what* matched. This carries the
 * fields the result row renders — a snippet around the first match, who said it and when — plus the
 * message id the host deep-links to.
 */
@Immutable
public data class FlashMessageSearchHitUi(
    val messageId: String,
    val conversationId: String,
    val conversationTitle: String,
    val senderName: String,
    /** Query-centred extract of the message body, with leading/trailing ellipses when trimmed. */
    val snippet: String,
    val timestampMs: Long,
    /** Pre-formatted relative/absolute label ("Now", "3h", "Oct 8") built against the device clock. */
    val timeLabel: String,
    val isMine: Boolean = false,
) {
    /** True when the matching message also carries a link, so the Links scope can show it. */
    public val containsLink: Boolean
        get() = FlashSearchText.firstUrl(snippet) != null
}

/**
 * One attachment-name hit of a global search (UI-024 upgrade, SEARCH-01).
 *
 * Attachments used to be invisible to search: only `messages.text` was queried. A file hit is a
 * first-class result (name, size, type, chat, date) and carries the owning message id so tapping it
 * opens the conversation at that file.
 */
@Immutable
public data class FlashFileSearchHitUi(
    val messageId: String,
    val conversationId: String,
    val conversationTitle: String,
    val senderName: String,
    val fileName: String,
    val fileSizeBytes: Long,
    val mimeType: String,
    val timestampMs: Long,
    val timeLabel: String,
    val isMine: Boolean = false,
) {
    /** Images and videos: the Media scope, and the file card's own tile grammar. */
    public val isMedia: Boolean
        get() = FlashSearchText.isMediaMime(mimeType)
}

/**
 * Structured global-search result (UI-024 upgrade): the chats/rows split the UI renders as
 * sections instead of a flat, context-free conversation list.
 *
 * [conversationIds] is derived, not stored, so the chat-list filter keeps its old contract without
 * a second field drifting out of sync.
 */
@Immutable
public data class FlashChatSearchResultsUi(
    val messageHits: List<FlashMessageSearchHitUi> = emptyList(),
    val fileHits: List<FlashFileSearchHitUi> = emptyList(),
) {
    public val conversationIds: Set<String>
        get() = buildSet {
            messageHits.forEach { add(it.conversationId) }
            fileHits.forEach { add(it.conversationId) }
        }

    public val isEmpty: Boolean
        get() = messageHits.isEmpty() && fileHits.isEmpty()

    public companion object {
        public val Empty: FlashChatSearchResultsUi = FlashChatSearchResultsUi()
    }
}

@Immutable
public data class FlashChatListUiState(
    val items: List<FlashChatListItemUi> = emptyList(),
    val archivedItems: List<FlashChatListItemUi> = emptyList(),
    val selectionMode: Boolean = false,
    val selectedIds: Set<String> = emptySet(),
    /**
     * True once the backing store has produced its first list — even if that list is empty
     * (ERROR-034).
     *
     * Without this an empty [items] is ambiguous: it means both "this device has no conversations"
     * and "the query has not answered yet". The shell resolved the ambiguity with the engine's
     * `ready` flag, but `ready` flips when the transport stack finishes booting, which is strictly
     * earlier than the first Room emission — so a device with conversations rendered the
     * first-run "No conversations yet" panel and then crossfaded to real rows. Screens must treat
     * `!hasLoaded` as loading, not as empty.
     */
    val hasLoaded: Boolean = false,
)

@Immutable
public data class FlashChatHeaderUiState(
    val title: String,
    val avatarInitials: String,
    val avatarSeed: String = title,
    val presence: FlashPeerPresence = FlashPeerPresence.Offline,
    val transport: FlashNetworkTransport = FlashNetworkTransport.Unknown,
    val isEncrypted: Boolean = false,
    val isGroup: Boolean = false,
    val memberSummary: String? = null,
    val showCallActions: Boolean = true,
    /** UI-028 group header: member initials for the collage avatar (up to 4 rendered). */
    val memberInitials: List<String> = emptyList(),
    /** UI-028 group header: total member count (subtitle computed when memberSummary is null). */
    val memberCount: Int = 0,
    /** UI-028 group header: currently reachable members on the local network. */
    val onlineCount: Int = 0,
    /** UI-028 group header: names of members currently typing (drives the named typing subtitle). */
    val typingMemberNames: List<String> = emptyList(),
    /** Plan B Phase B3: whether this peer is a verified organisation colleague. */
    val isColleague: Boolean = false,
    val orgName: String? = null,
)

/** Role of a member inside a group conversation (UI-029). */
public enum class FlashMemberRole { Owner, Admin, Member }

/** One member row of a group conversation (UI-029). */
@Immutable
public data class FlashGroupMemberUi(
    val id: String,
    val name: String,
    val initials: String,
    val isOnline: Boolean = false,
    val role: FlashMemberRole = FlashMemberRole.Member,
    val transport: FlashNetworkTransport = FlashNetworkTransport.Unknown,
    /**
     * ADR-044 V2: the display name of the group owner who introduced this member when this device never paired with
     * them (their key is trusted in this group on the owner's word, until the user verifies them). Null for yourself,
     * for the owner, and for every paired member; legacy groups never set it.
     */
    val introducedBy: String? = null,
)

/** Where one recipient stands for a message the user sent (Message Info, UI-051). */
public enum class FlashRecipientState { Read, Delivered, Waiting }

/** Why a [FlashRecipientState.Waiting] recipient has not got the message yet. */
public enum class FlashWaitingReason {
    /** Still a member; the device has not been reachable since the message was sent. */
    DeviceNotReached,

    /** No longer in the group (left or removed) without having received the message. */
    LeftGroup,
}

/** One recipient of a message in the Message Info sheet. */
@Immutable
public data class FlashMessageRecipientUi(
    val id: String,
    val name: String,
    val initials: String,
    val state: FlashRecipientState,
    /**
     * Local time the delivery was confirmed, for a [FlashRecipientState.Delivered] recipient. Null for everyone else:
     * a read recipient carries no time because Flash stores a read cursor, not when it moved.
     */
    val deliveredAtLabel: String? = null,
    val waitingReason: FlashWaitingReason? = null,
)

/**
 * The Message Info sheet's content (UI-051): one message the user sent and who has read it, received it, or not yet.
 * [recipients] is already ordered: read, then delivered (earliest first), then waiting.
 */
@Immutable
public data class FlashMessageInfoUi(
    val messageId: String,
    val preview: String,
    val sentLabel: String,
    val recipients: List<FlashMessageRecipientUi>,
) {
    val readBy: List<FlashMessageRecipientUi> get() = recipients.filter { it.state == FlashRecipientState.Read }
    val deliveredTo: List<FlashMessageRecipientUi> get() = recipients.filter { it.state == FlashRecipientState.Delivered }
    val waiting: List<FlashMessageRecipientUi> get() = recipients.filter { it.state == FlashRecipientState.Waiting }
}

@Immutable
public data class FlashActiveGroupCallBarUi(
    val callId: String,
    val callerName: String,
    val video: Boolean,
    val participantCount: Int = 1,
)

/**
 * Whether this device is still a member of the group it is looking at (ADR-044 V2, removal ripple). A device that left,
 * or that the owner removed, keeps the conversation and everything it already received, but can neither send nor place
 * calls: [Left] and [Removed] tell the screen which sentence to show. Direct chats are always [Active].
 */
public enum class FlashSelfMembership { Active, Left, Removed }

@Immutable
public data class FlashConversationUiState(
    val header: FlashChatHeaderUiState,
    val messages: List<FlashMessageUi>,
    /** Device-local outbound radio choice for this direct conversation. */
    val radioPolicy: com.transfer.flash.core.common.model.FlashRadioPolicy = com.transfer.flash.core.common.model.FlashRadioPolicy.AUTO,
    /** True only when an attachment has no LAN or sealed hub-file route and radio is the remaining route. */
    val radioOnlyForAttachments: Boolean = false,
    /** Persisted unsent composer text for this conversation (#9), restored when the screen opens. */
    val draftText: String = "",
    /** Message ids pinned on this device in this conversation, newest pin first (device-local, never sent to a peer). */
    val pinnedMessageIds: List<String> = emptyList(),
    /**
     * Group Phase B: the real member roster for a group conversation (names, per-member online
     * flags, roles). Empty for direct chats and for group states produced before Phase B's
     * repository wiring — consumers fall back to header-derived rows when empty.
     */
    val members: List<FlashGroupMemberUi> = emptyList(),
    /** Active ongoing group call announced by peers, if any. */
    val ongoingCall: FlashActiveGroupCallBarUi? = null,
    /**
     * ADR-044 V2 (E5): true only when this device owns this v2 group, i.e. it may remove members. False for direct
     * chats, legacy groups (no signed roster to remove from) and groups someone else owns.
     */
    val canRemoveMembers: Boolean = false,
    /** Whether this device can add members to the group (owner in v2 groups, active member in legacy groups). */
    val canAddMembers: Boolean = false,
    /** True if this device is the owner of the group. */
    val isGroupOwner: Boolean = false,
    /** ADR-063: true if this device is an active admin of the group. */
    val isGroupAdmin: Boolean = false,
    /** ADR-063: true if this device can promote/demote admins in this group (owner only). */
    val canPromoteAdmin: Boolean = false,
    /** Option D: whether active members can continue/fork this group into a new group (e.g. if the creator left or is gone). */
    val canContinueInNewGroup: Boolean = false,
    /** Removal ripple: false once this device left the group or the owner removed it; the composer gives way to a notice. */
    val selfMembership: FlashSelfMembership = FlashSelfMembership.Active,
    /** UI-052: non-null while earlier group messages are arriving through catch-up; drives the "catching up" banner. */
    val groupSync: FlashGroupSyncUi? = null,
    /** GM-9 / GM-10: whether this device can share an invite link for this group. */
    val canShareInvite: Boolean = false,
    /** GM-10: whether this group is a v2 signed group. */
    val isGroupV2: Boolean = false,
    /** GM-10: pending join requests awaiting admin decision (empty for non-admins). */
    val pendingJoinRequests: List<FlashGroupJoinRequestUi> = emptyList(),
    /** GM-10: signed settings for this group, if v2. */
    val groupSettings: GroupSettings? = null,
    /** GM-10: local preferences for this device in this group. */
    val groupLocalPreferences: GroupLocalPreferences? = null,
    /** ADR-100 / UI-057: non-null while the join card ("How much history?") is up for this member. */
    val groupHistory: FlashGroupHistoryUi? = null,
    /** ADR-100: whether this device may change the group's history limit (the admin seam says so). */
    val canChangeHistoryCeiling: Boolean = false,
    /** ADR-126: a calm notice about how this chat travels through the organisation hub (key changed, waiting for an update, group note). */
    val hubNotice: FlashHubNoticeUi? = null,
    /** Monotonic state version for O(1) StateFlow equality checks (OPT-O14-05). */
    val stateVersion: Long = 0L,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FlashConversationUiState) return false
        if (stateVersion != 0L && other.stateVersion != 0L) {
            return stateVersion == other.stateVersion
        }
        return header == other.header &&
            messages == other.messages &&
            radioPolicy == other.radioPolicy &&
            radioOnlyForAttachments == other.radioOnlyForAttachments &&
            draftText == other.draftText &&
            pinnedMessageIds == other.pinnedMessageIds &&
            members == other.members &&
            ongoingCall == other.ongoingCall &&
            canRemoveMembers == other.canRemoveMembers &&
            canAddMembers == other.canAddMembers &&
            isGroupOwner == other.isGroupOwner &&
            isGroupAdmin == other.isGroupAdmin &&
            canPromoteAdmin == other.canPromoteAdmin &&
            canContinueInNewGroup == other.canContinueInNewGroup &&
            selfMembership == other.selfMembership &&
            groupSync == other.groupSync &&
            canShareInvite == other.canShareInvite &&
            isGroupV2 == other.isGroupV2 &&
            pendingJoinRequests == other.pendingJoinRequests &&
            groupSettings == other.groupSettings &&
            groupLocalPreferences == other.groupLocalPreferences &&
            groupHistory == other.groupHistory &&
            canChangeHistoryCeiling == other.canChangeHistoryCeiling &&
            hubNotice == other.hubNotice
    }

    /**
     * Constant on purpose. [equals] trusts [stateVersion] only when both sides carry one and
     * falls back to structural comparison otherwise, so a versioned state and an unversioned
     * (`0`) one can be equal while their structures differ — no single cheap field is a correct
     * hash for both cases. These states are compared by `StateFlow`/`distinctUntilChanged`, never
     * used as map keys, so a constant is the contract-safe choice.
     */
    override fun hashCode(): Int = 0
}

/** What the hub notice of a conversation is about (ADR-126). */
public enum class FlashHubNoticeKind {
    /** The colleague's sealing key changed; hub messages to them wait for "Continue". */
    KEY_CHANGED,

    /** The colleague's app has not published a sealing key and readable content through the hub is off. */
    PEER_NEEDS_UPDATE,

    /** Readable content through the hub is off and this device cannot seal either. */
    HUB_SWITCHED_OFF,

    /** A hub-linked group protected with E2EE epoch keys (HR10). */
    GROUP_ENCRYPTED,

    /** A hub-linked group whose Hub relay is paused fail-closed until all members have verified E2EE keys (HR10). */
    GROUP_E2EE_BLOCKED,

    /** A hub-linked group in legacy unencrypted mode, and readable group messages through the hub are switched on. */
    GROUP_READABLE,

    /** A hub-linked group in legacy unencrypted mode, and readable group messages through the hub are switched off. */
    GROUP_HUB_OFF,

    /** The hub's directory contradicts the key saved when this device paired with the colleague directly (ADR-164b). */
    IDENTITY_MISMATCH,

    /** The colleague is not visible in the organisation directory (e.g. hidden or closed department, D6/D7). */
    PEER_NOT_VISIBLE,

    /** Some members of a hub-linked group cannot be reached through the Hub while others still receive (ERROR-1096). */
    GROUP_PARTIAL_NOT_VISIBLE,
}

/**
 * One inline notice about the hub path of a conversation (ADR-126). [newCode] / [oldCode] are the short, speakable
 * codes of the colleague's new and previous sealing key (only for [FlashHubNoticeKind.KEY_CHANGED]).
 */
@Immutable
public data class FlashHubNoticeUi(
    val kind: FlashHubNoticeKind,
    val peerId: String,
    val peerName: String,
    val newCode: String? = null,
    val oldCode: String? = null,
    /** Full fingerprint of the key displayed as [newCode], for exact confirmation. */
    val pendingFingerprint: String? = null,
    /** Number of group members that cannot be reached through the Hub (only for [FlashHubNoticeKind.GROUP_PARTIAL_NOT_VISIBLE]). */
    val notVisibleCount: Int = 0,
)

/**
 * A pending join request for this group (GM-10).
 */
@Immutable
public data class FlashGroupJoinRequestUi(
    val subjectId: String,
    val subjectKey: String,
    val label: String,
    val requestedAtMs: Long,
    val isPreviouslyRemoved: Boolean = false,
    /**
     * True when the approving device is paired with the requester. An unpaired requester chose its own [label]
     * (anyone can call itself "Mom"), so the sheet marks it; a paired one is shown under the name this device knows.
     */
    val isKnownDevice: Boolean = false,
)

/**
 * Earlier messages of this group are arriving (catch-up, UI-052). [receivedCount] is how many new ones have landed since
 * the banner appeared. There is deliberately no total: the requester cannot know how many holders will push.
 */
@Immutable
public data class FlashGroupSyncUi(val receivedCount: Int, val expectedCount: Int? = null)

/**
 * ADR-100 / UI-057: this member has not yet chosen how much earlier history to load, so the screen shows the join card.
 * [ceiling] is the group's signed limit; every choice the card offers is inside it.
 */
@Immutable
public data class FlashGroupHistoryUi(val ceiling: com.transfer.flash.core.messaging.protocol.GroupHistoryCeiling)

@Immutable
public data class FlashConversation(
    val id: FlashConversationId,
    val title: String,
    val lastMessage: FlashMessage? = null,
    val unreadCount: Int = 0,
    val isPinned: Boolean = false,
    val isMuted: Boolean = false,
    val isGroup: Boolean = false,
    val presence: FlashPeerPresence = FlashPeerPresence.Offline,
)

@Immutable
public data class FlashConversationDetail(
    val conversation: FlashConversation,
    val messages: List<FlashMessage> = emptyList(),
)
