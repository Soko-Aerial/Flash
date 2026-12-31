@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.messaging

import com.transfer.flash.core.common.id.UuidIdGenerator
import com.transfer.flash.core.common.protocol.InviteAppLink
import com.transfer.flash.core.enterprise.HubUrlPolicy
import com.transfer.flash.core.enterprise.files.HubFileText
import com.transfer.flash.core.common.logging.FlashLog
import com.transfer.flash.core.common.logging.FlashProbe
import com.transfer.flash.core.common.model.FlashPeerPresence
import com.transfer.flash.core.common.model.FlashRadioPolicy
import com.transfer.flash.core.common.result.FlashError
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.common.result.runSuspendCatching
import com.transfer.flash.core.common.perf.FlashPerformanceMode
import com.transfer.flash.core.common.protocol.FlashEnvelope
import com.transfer.flash.core.common.time.FlashTimeSource
import com.transfer.flash.core.common.time.SystemTimeSource
import com.transfer.flash.core.messaging.hub.GroupE2eeCompatStatus
import com.transfer.flash.core.messaging.hub.GroupE2eeGroupState
import com.transfer.flash.core.messaging.hub.HubAckEvent
import com.transfer.flash.core.messaging.hub.HubChatBridge
import com.transfer.flash.core.messaging.hub.HubDeliveryNote
import com.transfer.flash.core.messaging.hub.HubDropCounts
import com.transfer.flash.core.messaging.hub.HubGroupE2eeCoordinator
import com.transfer.flash.core.messaging.hub.HubNoticeMath
import com.transfer.flash.core.messaging.hub.HubWaitReason
import com.transfer.flash.core.messaging.hub.HubFileMessages
import com.transfer.flash.core.messaging.hub.HubFileRoute
import com.transfer.flash.core.messaging.hub.HubInbound
import com.transfer.flash.core.messaging.hub.HubInboundOutcome
import com.transfer.flash.core.messaging.hub.HubInboundSink
import com.transfer.flash.core.messaging.protocol.HubFileFrame
import com.transfer.flash.core.messaging.hub.HubRelayPort
import com.transfer.flash.core.messaging.hub.HubKeyRotationEvent
import com.transfer.flash.core.messaging.hub.HubSealingPort
import com.transfer.flash.core.enterprise.EnterpriseJoinResult
import com.transfer.flash.core.enterprise.EnterpriseJoinRequest
import com.transfer.flash.core.enterprise.EnterpriseJoinStatus
import com.transfer.flash.core.enterprise.HubDirectoryApi
import com.transfer.flash.core.enterprise.HubGroupRoster
import com.transfer.flash.core.enterprise.HubGroupRosterView
import com.transfer.flash.core.enterprise.HubRosterOfferPayload
import com.transfer.flash.core.enterprise.RosterAdoption
import com.transfer.flash.core.enterprise.HubPeerDirectory
import com.transfer.flash.core.enterprise.HubPeerStanding
import com.transfer.flash.core.enterprise.EnterpriseDirectoryGroup
import com.transfer.flash.core.enterprise.EnterpriseDirectoryMember
import com.transfer.flash.core.security.enterprise.EnterpriseTrustStore
import kotlin.math.abs
import com.transfer.flash.core.messaging.model.FlashAttachmentProgress
import com.transfer.flash.core.messaging.model.FlashCallEventKind
import com.transfer.flash.core.messaging.model.FlashCallEventUi
import com.transfer.flash.core.messaging.model.FlashChatHeaderUiState
import com.transfer.flash.core.messaging.model.FlashChatListItemUi
import com.transfer.flash.core.messaging.model.FlashChatListUiState
import com.transfer.flash.core.messaging.model.FlashChatSearchResultsUi
import com.transfer.flash.core.messaging.model.FlashConversationUiState
import com.transfer.flash.core.messaging.model.FlashHubNoticeUi
import com.transfer.flash.core.security.enterprise.HubSealingPin
import com.transfer.flash.core.messaging.model.FlashFileAttachmentUi
import com.transfer.flash.core.messaging.model.FlashFileSearchHitUi
import com.transfer.flash.core.messaging.model.FlashFileTransferStatus
import com.transfer.flash.core.messaging.model.FlashGroupJoinRequestUi
import com.transfer.flash.core.messaging.model.FlashGroupMemberUi
import com.transfer.flash.core.messaging.model.FlashGroupHistoryUi
import com.transfer.flash.core.messaging.model.FlashGroupSyncUi
import com.transfer.flash.core.messaging.model.FlashImageAttachmentUi
import com.transfer.flash.core.messaging.model.FlashMemberRole
import com.transfer.flash.core.messaging.model.FlashMessageInfoUi
import com.transfer.flash.core.messaging.model.FlashMessageSearchHitUi
import com.transfer.flash.core.messaging.model.FlashMessageStatus
import com.transfer.flash.core.messaging.model.FlashMessageUi
import com.transfer.flash.core.messaging.model.FlashNetworkTransport
import com.transfer.flash.core.messaging.model.FlashQuotedReplyUi
import com.transfer.flash.core.messaging.model.FlashSearchText
import com.transfer.flash.core.messaging.model.FlashSelfMembership
import com.transfer.flash.core.messaging.model.FlashReaction
import com.transfer.flash.core.messaging.model.FlashVoiceAttachmentUi
import com.transfer.flash.core.messaging.group.GroupProofResult
import com.transfer.flash.core.messaging.group.GroupProofSessions
import com.transfer.flash.core.messaging.group.GroupSecretStore
import com.transfer.flash.core.messaging.group.GroupTraffic
import com.transfer.flash.core.messaging.protocol.CatchUpLane
import com.transfer.flash.core.messaging.protocol.ChatWireFrame
import com.transfer.flash.core.messaging.protocol.GroupAdminPolicy
import com.transfer.flash.core.messaging.protocol.GroupCrypto
import com.transfer.flash.core.messaging.protocol.GroupHistoryCeiling
import com.transfer.flash.core.messaging.protocol.GroupHistoryChoice
import com.transfer.flash.core.messaging.protocol.GroupHistoryPolicy
import com.transfer.flash.core.messaging.protocol.GroupHistoryWindows
import com.transfer.flash.core.messaging.protocol.GroupMembershipVersion
import com.transfer.flash.core.messaging.protocol.GroupPolicy
import com.transfer.flash.core.messaging.protocol.GroupRotation
import com.transfer.flash.core.messaging.protocol.toRotation
import com.transfer.flash.core.messaging.protocol.GroupSyncCursor
import com.transfer.flash.core.messaging.protocol.GroupSyncPolicy
import com.transfer.flash.core.messaging.protocol.GroupSyncRoundState
import com.transfer.flash.core.messaging.protocol.GroupSyncTier
import com.transfer.flash.core.messaging.protocol.GroupVouching
import com.transfer.flash.core.messaging.protocol.GroupFrameCodec
import com.transfer.flash.core.messaging.protocol.GroupWireFrame
import com.transfer.flash.core.messaging.protocol.MessageWireFrame
import com.transfer.flash.core.messaging.protocol.FlashLookCodec
import com.transfer.flash.core.messaging.protocol.LookOrder
import com.transfer.flash.core.messaging.protocol.OutgoingSyncRequest
import com.transfer.flash.core.messaging.protocol.VerifyBudget
import com.transfer.flash.core.messaging.protocol.membershipUpdateWins
import com.transfer.flash.core.transfer.TransferFailureText
import com.transfer.flash.core.messaging.util.FlashMimeTypes
import com.transfer.flash.core.messaging.util.platformFormatMonthDay
import com.transfer.flash.core.messaging.util.platformFormatTimeOfDay
import com.transfer.flash.core.common.concurrent.SyncMap
import com.transfer.flash.core.common.concurrent.SyncSet
import com.transfer.flash.core.messaging.util.sortedChatListItems
import com.transfer.flash.core.messaging.util.throttleLatest
import com.transfer.flash.core.enterprise.OrgPeerResolver
import com.transfer.flash.core.enterprise.OrgLease
import com.transfer.flash.core.persistence.db.dao.ConversationDao
import com.transfer.flash.core.persistence.db.dao.DraftDao
import com.transfer.flash.core.persistence.db.dao.GroupDeliveryDao
import com.transfer.flash.core.persistence.db.dao.GroupHistoryDao
import com.transfer.flash.core.persistence.db.dao.GroupInviteDao
import com.transfer.flash.core.persistence.db.dao.GroupJoinRequestDao
import com.transfer.flash.core.persistence.db.dao.GroupMemberDao
import com.transfer.flash.core.persistence.db.dao.GroupPreferencesDao
import com.transfer.flash.core.persistence.db.dao.GroupRotationDao
import com.transfer.flash.core.persistence.db.dao.GroupSettingsDao
import com.transfer.flash.core.persistence.db.dao.MessageDao
import com.transfer.flash.core.persistence.db.dao.MessagePinDao
import com.transfer.flash.core.persistence.db.MessageTextMarkers
import com.transfer.flash.core.persistence.db.dao.HubAnnouncementDao
import com.transfer.flash.core.persistence.db.dao.HubFileDao
import com.transfer.flash.core.persistence.db.entity.HubFileEntity
import com.transfer.flash.core.persistence.db.entity.HubFileStates
import com.transfer.flash.core.persistence.db.entity.HubAnnouncementStateEntity
import com.transfer.flash.core.enterprise.announcements.HubAnnouncementsApi
import com.transfer.flash.core.enterprise.announcements.HubAnnouncementError
import com.transfer.flash.core.hubprotocol.HubNames
import com.transfer.flash.core.hubprotocol.rest.PostAnnouncementRequestDto
import com.transfer.flash.core.hubprotocol.rest.UpdateAnnouncementRequestDto
import com.transfer.flash.core.hubprotocol.relay.RelayFrame
import com.transfer.flash.core.messaging.model.HubAnnouncementUi
import com.transfer.flash.core.messaging.model.HubAnnouncementDraft
import com.transfer.flash.core.messaging.model.HubPostingRights
import com.transfer.flash.core.messaging.model.toUi
import com.transfer.flash.core.messaging.model.toEntity
import com.transfer.flash.core.common.text.foldForSearch
import com.transfer.flash.core.security.enterprise.EnrollmentCredentials
import com.transfer.flash.core.messaging.group.GroupLocalPreferences
import com.transfer.flash.core.messaging.group.toEntity
import com.transfer.flash.core.messaging.group.toPreferences
import com.transfer.flash.core.messaging.group.toSettings
import com.transfer.flash.core.messaging.protocol.GroupSettings
import com.transfer.flash.core.persistence.db.entity.GroupHistoryStateEntity
import com.transfer.flash.core.persistence.db.entity.GroupInviteEntity
import com.transfer.flash.core.persistence.db.entity.GroupSyncWatermarkEntity
import com.transfer.flash.core.persistence.db.entity.GroupJoinRequestEntity
import com.transfer.flash.core.security.group.AddressHint
import com.transfer.flash.core.security.group.GroupInvite
import com.transfer.flash.core.security.group.GroupInviteCodec
import com.transfer.flash.core.security.group.GroupSecret
import com.transfer.flash.core.security.group.GroupSecretCommit
import com.transfer.flash.core.messaging.group.GroupMembershipStatusText
import com.transfer.flash.core.messaging.group.GroupSecretSource
import com.transfer.flash.core.messaging.group.StoredGroupSecret
import com.transfer.flash.core.messaging.protocol.GroupCanonical
import com.transfer.flash.core.messaging.protocol.GroupCharter
import com.transfer.flash.core.messaging.protocol.MemberCert
import com.transfer.flash.core.persistence.db.dao.OutboxDao
import com.transfer.flash.core.persistence.db.dao.ReadCursorDao
import com.transfer.flash.core.persistence.db.dao.ReactionDao
import com.transfer.flash.core.persistence.db.dao.ReceiptDao
import com.transfer.flash.core.persistence.db.dao.RecentSearchDao
import com.transfer.flash.core.persistence.db.entity.ConversationEntity
import com.transfer.flash.core.persistence.db.entity.DraftEntity
import com.transfer.flash.core.persistence.db.entity.MessagePinEntity
import com.transfer.flash.core.persistence.db.entity.GroupDeliveryEntity
import com.transfer.flash.core.persistence.db.entity.GroupMemberEntity
import com.transfer.flash.core.persistence.db.entity.MessageEntity
import com.transfer.flash.core.persistence.db.entity.OutboxEntity
import com.transfer.flash.core.persistence.db.entity.ReactionEntity
import com.transfer.flash.core.persistence.db.entity.ReceiptEntity
import com.transfer.flash.core.persistence.db.entity.RecentSearchEntity
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeSource.Monotonic

/**
 * Functional wire transport provider for sending frames to a target conversation / peer.
 */
public fun interface MessageTransportSink {
    public suspend fun send(targetDeviceId: String, frame: MessageWireFrame): Boolean
}

/** Dedicated group transport seam; direct-message ABI and byte routing stay unchanged. */
public fun interface GroupTransportSink {
    public suspend fun send(targetDeviceId: String, frame: GroupWireFrame): Boolean
}

/**
 * Production Room-backed implementation of [FlashChatRepository] (C6.0 - C6.13).
 *
 * Key guarantees:
 * - **Durable Outbox (C6.1):** Outgoing messages are written directly to Room `messages` + `outbox`
 *   and instantly emitted to the UI before network dispatch. Process death does not lose un-sent messages.
 * - **Idempotent Ingestion (C6.2):** Message insertions use `OnConflictStrategy.IGNORE` on client-generated UUIDs.
 * - **Delivery & Read Receipts (C6.3):** Emits and absorbs delivery receipts to update status flags.
 * - **Ephemeral Typing & Presence (C6.6):** Memory-only TTL state for live typing indicators.
 */
/** Shown when a direct peer has no known name; a raw device id is never used as a chat title (ADR-353). */
private const val UNKNOWN_DEVICE_TITLE = "Unknown device"

public class RealFlashChatRepository(
    private val localDeviceId: String,
    localDisplayName: String,
    private val messageDao: MessageDao,
    private val conversationDao: ConversationDao,
    private val outboxDao: OutboxDao,
    private val receiptDao: ReceiptDao,
    private val draftDao: DraftDao,
    private val recentSearchDao: RecentSearchDao,
    private val reactionDao: ReactionDao,
    private val groupMemberDao: GroupMemberDao? = null,
    private val groupDeliveryDao: GroupDeliveryDao? = null,
    /** Device-local pinned messages. Null (tests, previews) means pins are not stored and the state carries none. */
    private val messagePinDao: MessagePinDao? = null,
    /** Only already-paired peers can create, join, or send group traffic. */
    private val isTrustedPeer: (String) -> Boolean = { false },
    /** Checks whether E2E encryption is established with [conversationId]. */
    private val isChannelEncrypted: (String) -> Boolean = { false },
    groupTransportSink: GroupTransportSink? = null,
    transportSink: MessageTransportSink? = null,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    /**
     * Live set of peer device ids that currently have an active session (from the network layer).
     * Drives the per-conversation presence indicator, via the graced [displayedPresence].
     * Defaults to a never-online flow for tests.
     */
    private val onlinePeerIds: Flow<Set<String>> = MutableStateFlow(emptySet()),
    /**
     * PC3: peer device ids discovery sees right now (hosts pass `discoveredEndpoints`). A peer in
     * this set without a live session is shown as [FlashPeerPresence.Reachable] ("Online", ring
     * dot). Presentation only, like [onlinePeerIds]'s grace: sends still gate on a real session.
     */
    private val reachablePeerIds: Flow<Set<String>> = MutableStateFlow(emptySet()),
    /**
     * Peer ids the organisation hub reports as online (hosts pass `EnterpriseHub.hubOnlinePeerIds`).
     * A colleague reached only over the hub has no LAN session and is not necessarily seen by
     * discovery, so without this the header said Offline while the hub was relaying its messages.
     * Presentation only, exactly like [onlinePeerIds] and [reachablePeerIds]; delivery still goes
     * through [hubBridge] only when the hub really carries it.
     */
    private val hubOnlinePeerIds: Flow<Set<String>> = MutableStateFlow(emptySet()),
    /**
     * ADR-228: peer ids this device could reach over the radio right now (a radio pairing key exists
     * here and the gateway is connected). Hosts pass
     * `radioPort.radioPeerIds`; a peer in this set with no session, no hub session and no discovery
     * sighting is shown as [FlashPeerPresence.RadioOnly] ("Radio only"), so the header stops claiming
     * Offline while a text can still go out. Presentation only, exactly like the two sets above.
     */
    private val radioOnlyPeerIds: Flow<Set<String>> = MutableStateFlow(emptySet()),
    /**
     * Resolves a peer device id to its friendly name (prod: the trust store). A conversationId is a
     * peer device id, so this turns the raw UUID we key threads by into the human name to display.
     * Returns null when unknown; callers fall back to any stored title, then the id itself.
     */
    private val peerNameResolver: (String) -> String? = { null },
    /**
     * Live per-transfer progress keyed by transferId, published by the transfer layer. The
     * conversation mapper joins it onto attachment rows so a bubble shows the same progress as the
     * Transfers tab (B4). Defaults to an empty flow for tests / lightweight wiring.
     */
    private val attachmentProgress: Flow<Map<String, FlashAttachmentProgress>> =
        MutableStateFlow(emptyMap()),
    /**
     * Host callback fired when a brand-new inbound TEXT message row lands in Room (Room did
     * NOT dedupe it — the insert result was a real row id, not -1). Lets the app post a
     * system notification without the messaging library ever depending on Android UI.
     * Not called for a chat the person muted, and neither are the three callbacks below.
     * Default no-op keeps every existing constructor site (tests, shared engine) compiling
     * unchanged. [conversationId] is the peer's device id (the local thread id),
     * [senderName] the wire-carried author name (nullable), [text] the message body.
     */
    private val onInboundTextMessage: (conversationId: String, senderName: String?, text: String) -> Unit =
        { _, _, _ -> },
    /**
     * Group-aware host seam. Kept separate and defaulted through the legacy callback so existing
     * internal hosts remain source-compatible while Android can name group notifications.
     */
    private val onInboundTextMessageWithGroupTitle: (
        conversationId: String,
        senderName: String?,
        text: String,
        groupTitle: String?,
    ) -> Unit = { conversationId, senderName, text, _ ->
        onInboundTextMessage(conversationId, senderName, text)
    },
    /**
     * Host callback fired when an inbound attachment row is newly inserted (accepted or
     * auto-accepted offers only — a pending offer mints no row, so it fires nothing).
     * Default no-op; see [onInboundTextMessage].
     */
    private val onInboundAttachment: (conversationId: String, senderName: String?, fileName: String, mimeType: String) -> Unit =
        { _, _, _, _ -> },
    /** Group-aware counterpart to [onInboundAttachment], with the same compatibility bridge. */
    private val onInboundAttachmentWithGroupTitle: (
        conversationId: String,
        senderName: String?,
        fileName: String,
        mimeType: String,
        groupTitle: String?,
    ) -> Unit = { conversationId, senderName, fileName, mimeType, _ ->
        onInboundAttachment(conversationId, senderName, fileName, mimeType)
    },
    /**
     * Wall clock. Defaulted to [SystemTimeSource] so every existing call site (production
     * wiring, all tests) compiles unchanged; tests that need determinism pass a fake.
     * A seam rather than a direct call because common code cannot reach
     * `System.currentTimeMillis()`.
     */
    private val timeSource: FlashTimeSource = SystemTimeSource,
    /**
     * Runs [block] as one database write transaction, so an outgoing message row and its outbox
     * row commit together or not at all. Production passes `FlashDatabase::runInWriteTransaction`;
     * the inline default suits the fake-DAO tests, which have no database to roll back.
     */
    private val runInTransaction: suspend (block: suspend () -> Unit) -> Unit = { it() },
    /**
     * ADR-044 V1: this device's signing identity. Null keeps every group legacy and makes the device
     * ignore v2 frames, which is what tests and hosts without a crypto identity get.
     */
    private val groupCrypto: GroupCrypto? = null,
    /** The trust store's pinned fingerprint (hex) for a device, or null when nothing is pinned. */
    private val pinnedFingerprint: (String) -> String? = { null },
    /** The group protocol level a peer advertised on its live session; 1 when unknown or offline. */
    private val peerGroupProtocol: (String) -> Int = { 1 },
    /** A peer's identity key (SPKI) from its live TLS session, or null; checked against the pin before use. */
    private val peerIdentityKey: (String) -> ByteArray? = { null },
    /**
     * ADR-044 V2: the trust store's vouched pins. Null keeps V1 behaviour, where every member of a v2 group
     * must be paired with this device.
     */
    private val groupVouching: GroupVouching? = null,
    /**
     * Per-member read cursors. Group "Read" ticks need them: a group message is READ only once every active remote
     * member has read past it, which no single `ReadReceipt` can say. Null keeps a group's sent bubbles at Delivered
     * (what a host without the cursor table gets), and leaves 1:1 read receipts untouched.
     */
    private val readCursorDao: ReadCursorDao? = null,
    /** How long the catch-up banner outlives the last arrival; a parameter so a test need not wait [GroupPolicy.SYNC_QUIET_MS]. */
    private val groupSyncQuietMs: Long = GroupPolicy.SYNC_QUIET_MS,
    /** GM-2 / GM-3: Secret-based group membership store. */
    private val groupSecretStore: GroupSecretStore? = null,
    /** GM-3: Advertised peer features on live session (e.g. "gs1"). */
    private val peerFeatures: (String) -> Set<String> = { emptySet() },
    /** Commit the incoming offer before its delivery receipt. Absent outside supporting hosts. */
    private val receiveLook: (suspend (String, MessageWireFrame.Look) -> Unit)? = null,
    private val forgetLooks: (suspend (Set<String>) -> Unit)? = null,
    /** GM-4: Group invite storage DAO. */
    private val groupInviteDao: GroupInviteDao? = null,
    /** GM-4: Group join request storage DAO. */
    private val groupJoinRequestDao: GroupJoinRequestDao? = null,
    /** GM-4: Address hints for invite creation (up to 3 addresses). */
    private val localAddressHints: () -> List<String> = { emptyList() },
    /** GM-4: Host hook to dial peer address hints upon accepting an invite. */
    private val onConnectPeerWithHints: (suspend (peerId: String, hints: List<String>) -> Unit)? = null,
    /** GM-8: Host hook to dial an individual address hint for [peerId]. Returns true if connected. */
    private val onConnectPeerHint: (suspend (peerId: String, hint: String) -> Boolean)? = null,
    /** GM-4: Group join policy lookup ("approve" or "open"). */
    private val groupJoinPolicy: (groupId: String) -> String = { "approve" },
    /** GM-6: Group rotation notice storage DAO. */
    private val groupRotationDao: GroupRotationDao? = null,
    /** GM-9: Group settings storage DAO. */
    private val groupSettingsDao: GroupSettingsDao? = null,
    /** GM-9: Group local preferences storage DAO. */
    private val groupPreferencesDao: GroupPreferencesDao? = null,
    /**
     * ADR-100: device-local group history state and catch-up watermarks. Null (tests, previews) keeps the pre-ADR-100
     * behaviour exactly: no join card, no deferral, and catch-up requests carry no window.
     */
    private val groupHistoryDao: GroupHistoryDao? = null,
    /**
     * Optional performance mode getter. Allows tuning progress throttle intervals
     * and delta suppression according to the active hardware capability tier.
     */
    private val performanceMode: () -> FlashPerformanceMode = { FlashPerformanceMode.HIGH },
    private val enterpriseTrustStore: EnterpriseTrustStore? = null,
    /** The organisation hub's relay as the chat sees it (ADR-122). Null when the host has no hub. */
    hubRelay: HubRelayPort? = null,
    private val enterpriseDirectoryClient: HubDirectoryApi? = null,
    /** The hub directory's view of a device, for hub senders that are not paired (CLI-14). */
    private val hubPeers: HubPeerDirectory? = null,
    /** The user's opt-in to let the hub carry READABLE chat content. Default OFF (ADR-121). */
    private val hubContentViaHub: () -> Boolean = { false },
    /** End-to-end sealing of hub content (ADR-121, ADR-126). Null when the host has no sealing key store. */
    private val hubSealing: HubSealingPort? = null,
    /** Epoch-based E2EE for Hub-relayed groups (HR10). Null keeps legacy group relay behaviour. */
    private val hubGroupE2ee: HubGroupE2eeCoordinator? = null,
    /** After a LAN send succeeds, how long to wait for a delivery receipt before also sending through the hub. */
    private val hubFallbackGraceMs: Long = HUB_FALLBACK_GRACE_MS,
    /** B2: Capability resolver for colleagues in the organisation directory (Plan B, ADR-134). */
    private val isOrgPeer: (String) -> Boolean = { false },
    /** B2: Full organisation peer resolver providing lease and metadata queries (Plan B, ADR-134). */
    private val orgPeerResolver: OrgPeerResolver? = null,
    /** B4: the hub-signed roster statements of hub groups, for the LAN gate and the roster rows (Plan B section 10). */
    private val hubGroupRosters: HubGroupRosterView? = null,
    /** Records local trust (paired + verified, no session key) for a directory-verified colleague: (deviceId, name) -> saved. Null = not offered. */
    private val pairVerifiedColleague: ((String, String) -> Boolean)? = null,
    /** Plan A3: Organization announcements local Room persistence. */
    hubAnnouncementDao: HubAnnouncementDao? = null,
    /** Plan A3: Organization announcements REST API client. */
    hubAnnouncementsApi: HubAnnouncementsApi? = null,
    /** Plan A3: Real-time announcement hint push flow. */
    hubAnnouncementEvents: Flow<RelayFrame.AnnouncementEvent>? = null,
    /** Plan A4 H6: what the Hub tab read model needs from the host (directory DAO, sync request). Null = no Hub tab data. */
    hubTabSources: com.transfer.flash.core.messaging.hub.HubTabSources? = null,
    /** Plan R §7 / Phase R3: Radio outbox port connecting chat to hardware radio transport. */
    radioPort: com.transfer.flash.core.messaging.radio.RadioOutboxPort? = null,
    /** Plan R §7 / Phase R3: Optional pre-configured radio bridge (tests/custom). */
    radioBridge: com.transfer.flash.core.messaging.radio.RadioChatBridge? = null,
    /** ADR-216: files sent and received through the hub. Null (or no [hubRelay]) means this device takes no hub files. */
    hubFileDao: HubFileDao? = null,
    /** Plan A3 §4.4 / HR7: host callback fired when a new eligible announcement is stored: (announcementId, title, departmentName). */
    private val onNewAnnouncementNotification: (
        announcementId: String,
        title: String,
        departmentName: String?,
    ) -> Unit = { _, _, _ -> },
    /** HR9: whether off-LAN Hub-relayed calling (ICE config + connected relay) is supported right now. */
    private val offLanCallSupported: () -> Boolean = { true },
    /**
     * The user's relay-only switch with no TURN server configured: every call path is forbidden,
     * LAN included, because `resolveCallIce` refuses rather than revealing this device's address.
     * Separate from [offLanCallSupported], which is about the *hub route* and must not hide a LAN
     * call when the hub is simply unavailable.
     */
    private val callsForbiddenByRelayOnly: () -> Boolean = { false },
    /**
     * ADR-381: emits whenever an input of [offLanCallSupported] / [callsForbiddenByRelayOnly] changes
     * (the relay-only setting, the hub's ICE config, the relay link). Those two are plain reads, so
     * without this an open chat kept the call buttons of the moment it was opened: toggling Settings
     * did not show or hide them until something else re-ran the header. The value is ignored.
     */
    private val callRouteInputs: Flow<Any?> = flowOf(Unit),
    /** Hub policy: whether personal/local groups may be linked to the Hub. Default true. */
    private val allowPersonalHubLink: () -> Boolean = { true },
    /** Hub policy: "E2EE_REQUIRED" (default, fail-closed) or "HUB_INSPECTABLE". */
    private val groupE2eeMode: () -> String = { HubChatBridge.GROUP_E2EE_MODE_REQUIRED },
    /** Optional host callback to trigger an immediate org directory sync. */
    private val onRequestOrgSync: (suspend (reason: String, force: Boolean) -> Unit)? = null,
) : FlashChatRepository, AutoCloseable {

    public var onNewAnnouncementNotificationHook: ((String, String, String?) -> Unit)? = null
    private val notifiedAnnouncementLock = Any()
    private val notifiedAnnouncementOrder: ArrayDeque<String> = ArrayDeque()
    private val notifiedAnnouncementIds: MutableSet<String> = mutableSetOf()

    private fun markAnnouncementNotified(id: String): Boolean = synchronized(notifiedAnnouncementLock) {
        if (!notifiedAnnouncementIds.add(id)) return@synchronized false
        notifiedAnnouncementOrder.addLast(id)
        while (notifiedAnnouncementOrder.size > MAX_NOTIFIED_ANNOUNCEMENT_IDS) {
            val evicted = notifiedAnnouncementOrder.removeFirst()
            notifiedAnnouncementIds.remove(evicted)
        }
        true
    }

    private val hubAnnouncementDao: HubAnnouncementDao? = hubAnnouncementDao
    private val hubAnnouncementsApi: HubAnnouncementsApi? = hubAnnouncementsApi
    private val effectiveAnnouncementEvents: Flow<RelayFrame.AnnouncementEvent>? =
        hubAnnouncementEvents ?: hubRelay?.announcementEvents
    private val refreshAnnouncementsMutex: Mutex = Mutex()

    private val hubTabSourcesRef: com.transfer.flash.core.messaging.hub.HubTabSources? = hubTabSources

    /** Plan A4 H6: the Hub tab read model (see [com.transfer.flash.core.messaging.hub.HubFacade]). */
    private val hubFacade: com.transfer.flash.core.messaging.hub.HubFacade? = hubTabSources?.let { src ->
        com.transfer.flash.core.messaging.hub.HubFacade(
            sources = src, credentials = enterpriseTrustStore?.credentials ?: flowOf(null), resolver = orgPeerResolver,
            localDeviceId = localDeviceId, isPaired = isTrustedPeer, liveIds = onlinePeerIds, reachableIds = reachablePeerIds,
            linkedGroupIds = enterpriseTrustStore?.linkedHubGroups ?: flowOf(emptySet()),
            pendingJoins = enterpriseTrustStore?.pendingJoins ?: flowOf(emptyMap()),
            refreshAnnouncements = ::refreshHubAnnouncements, timeSource = timeSource, scope = scope, ioDispatcher = ioDispatcher,
        )
    }
    override val hubState: Flow<com.transfer.flash.core.messaging.model.HubUiState> get() = hubFacade?.state ?: super.hubState
    override val hubPeople: Flow<List<com.transfer.flash.core.messaging.model.HubPersonUi>> get() = hubFacade?.people ?: super.hubPeople
    override fun searchHubPeople(query: String, departmentId: String?): Flow<List<com.transfer.flash.core.messaging.model.HubPersonUi>> = hubFacade?.search(query, departmentId) ?: super.searchHubPeople(query, departmentId)
    override fun hubPerson(deviceId: String): Flow<com.transfer.flash.core.messaging.model.HubPersonUi?> = hubFacade?.person(deviceId) ?: super.hubPerson(deviceId)
    override val hubDepartments: Flow<List<com.transfer.flash.core.messaging.model.HubDepartmentUi>> get() = hubFacade?.departments ?: super.hubDepartments
    override val hubGroups: Flow<List<com.transfer.flash.core.messaging.model.HubGroupUi>> get() = hubFacade?.groups ?: super.hubGroups
    override suspend fun refreshHub(userInitiated: Boolean): FlashResult<Unit> = hubFacade?.refresh(userInitiated) ?: super.refreshHub(userInitiated)

    /** Reactive stream of active announcements visible to the current employee (Plan A3 §4.3). */
    override val hubAnnouncements: Flow<List<HubAnnouncementUi>> =
        hubAnnouncementDao?.observeAll()?.map { list ->
            val now = timeSource.nowMs()
            list.filter {
                val exp = it.expiresAtMs
                exp == null || exp > now
            }.map { it.toUi() }
        } ?: flowOf(emptyList())

    /** Dynamic count of unread announcements matching the current visibility (Plan A3 §4.3). */
    override val hubUnreadAnnouncementCount: Flow<Int> =
        hubAnnouncementDao?.observeAll()?.map { list ->
            val now = timeSource.nowMs()
            list.count {
                val exp = it.expiresAtMs
                it.readAtMs == null && (exp == null || exp > now)
            }
        } ?: flowOf(0)

    /** Reactive capability descriptor for the compose FAB (Plan A3 §4.3). */
    /**
     * E2/J-03: the hub's own record of this device (`/directory/me`). The hub authorises from its registry, not from the
     * certificate, so after a department move or a promotion this is the truth until the certificate is renewed.
     */
    private val hubSelf = MutableStateFlow<com.transfer.flash.core.hubprotocol.rest.MeDto?>(null)

    override val canPostHubAnnouncement: Flow<HubPostingRights> =
        enterpriseTrustStore?.credentials?.let { credentials ->
            combine(credentials, hubSelf) { creds, me -> derivePostingRights(creds, me) }
                .onStart { refreshHubSelf() }
                .distinctUntilChanged()
        } ?: flowOf(HubPostingRights.None)

    /**
     * Re-reads this device's record from the hub (E2/J-03). Hosts call it when the hub bumps the directory (DIR_SYNC),
     * which it does on a move, a promotion or a rename. Returns the record, or null when it could not be read (the
     * last known record is kept).
     */
    public suspend fun refreshHubSelf(): com.transfer.flash.core.hubprotocol.rest.MeDto? {
        val client = enterpriseDirectoryClient ?: return null
        val credentials = enterpriseTrustStore?.getCredentials() ?: run {
            hubSelf.value = null
            return null
        }
        val me = runSuspendCatching { client.fetchMe(credentials.hubUrl) }.getOrNull()
            ?.let { (it as? FlashResult.Success)?.value }
            ?.takeIf { it.deviceId == credentials.deviceId }
            ?: return null
        hubSelf.value = me
        return me
    }

    /** Records a `/directory/me` another component already read (the hub's name sync), saving a request. */
    public fun onHubSelf(me: com.transfer.flash.core.hubprotocol.rest.MeDto?) {
        val credentials = enterpriseTrustStore?.credentials?.value ?: return
        if (me != null && me.deviceId == credentials.deviceId) hubSelf.value = me
    }

    /** "My department": the hub's live record first, the certificate as the fallback (J-03). */
    private fun myDepartment(credentials: EnrollmentCredentials): String? =
        hubSelf.value?.takeIf { it.deviceId == credentials.deviceId }?.departmentId?.takeIf { it.isNotBlank() }
            ?: credentials.department?.takeIf { it.isNotBlank() }

    private fun derivePostingRights(
        creds: EnrollmentCredentials?,
        me: com.transfer.flash.core.hubprotocol.rest.MeDto? = null,
    ): HubPostingRights {
        if (creds == null || creds.isExpiredAt(timeSource.nowMs())) {
            return HubPostingRights.None
        }
        if (me != null && me.deviceId == creds.deviceId) {
            return when (me.role.uppercase()) {
                com.transfer.flash.core.hubprotocol.rest.HubDirectoryValues.ROLE_ORG_ADMIN, "ADMIN" ->
                    HubPostingRights.OrgWide(allDepartments = emptyList())
                com.transfer.flash.core.hubprotocol.rest.HubDirectoryValues.ROLE_DEPT_ADMIN -> {
                    val departments = me.adminOfDepartments.filter { it.isNotBlank() }
                        .ifEmpty { listOfNotNull(me.departmentId.takeIf { it.isNotBlank() }) }
                    if (departments.isEmpty()) HubPostingRights.None else HubPostingRights.Department(departments)
                }
                else -> HubPostingRights.None
            }
        }
        return when (creds.role) {
            "org_admin", "admin" -> HubPostingRights.OrgWide(allDepartments = emptyList())
            "dept_admin" -> {
                val dept = creds.department
                if (dept.isNullOrBlank()) HubPostingRights.None else HubPostingRights.Department(listOf(dept))
            }
            else -> HubPostingRights.None
        }
    }

    /** Derives whether [deviceId] is an active organisation colleague via resolver or capability lambda. */
    private fun effectiveIsOrgPeer(deviceId: String): Boolean =
        orgPeerResolver?.isOrgPeer(deviceId) ?: isOrgPeer(deviceId)

    override suspend fun pairColleagueFromDirectory(deviceId: String): FlashResult<Unit> = withContext(ioDispatcher) {
        if (deviceId.isBlank() || deviceId == localDeviceId) {
            return@withContext FlashResult.Failure(FlashError.Unknown("That is you."))
        }
        if (isTrustedPeer(deviceId)) return@withContext FlashResult.Success(Unit)
        val pair = pairVerifiedColleague
            ?: return@withContext FlashResult.Failure(FlashError.Unknown("Pairing is not available here."))
        // The live TLS key must match the hub-signed statement (resolver.isOrgPeer = lease valid AND key binding ok).
        if (!effectiveIsOrgPeer(deviceId)) {
            FlashProbe.emit("org.pair.refused", "peer" to FlashProbe.short(deviceId), "reason" to "not_verified_now")
            return@withContext FlashResult.Failure(
                FlashError.Unknown("Flash can pair with a colleague only while you are connected to them. Try again when they are nearby."),
            )
        }
        val name = orgPeerResolver?.displayName(deviceId)?.ifBlank { null } ?: deviceId.take(8)
        if (!pair(deviceId, name)) {
            return@withContext FlashResult.Failure(FlashError.Unknown("Pairing could not be saved. Try again."))
        }
        FlashProbe.emit("org.pair.directory", "peer" to FlashProbe.short(deviceId))
        hubFacade?.invalidate()
        FlashResult.Success(Unit)
    }

    private val autoPairLock = kotlinx.coroutines.sync.Mutex()
    private val reactionToggleLock = Mutex()
    private val autoPairLastAttemptMs = HashMap<String, Long>()

    /**
     * ADR-174 (owner, 2026-10-16): a colleague you chat with becomes a paired contact without a code. Nobody has to press Pair:
     * once a 1:1 conversation with a verified organisation colleague has messages BOTH ways (you started it, they answered, or the
     * other way round) both devices pair, so the chat keeps working with the hub off. Only a colleague whose live key matches the
     * hub-signed statement qualifies ([pairColleagueFromDirectory] re-checks that), groups never do, and a failed attempt (the
     * colleague is only reachable through the hub right now) is retried after [AUTO_PAIR_RETRY_MS], never in a loop.
     */
    private fun maybeAutoPairColleague(peerId: String) {
        if (pairVerifiedColleague == null || peerId.isBlank() || peerId == localDeviceId) return
        scope.launch(ioDispatcher) {
            runCatching {
                if (isTrustedPeer(peerId) || !effectiveIsOrgPeer(peerId)) return@runCatching
                if (conversationDao.get(peerId)?.isGroup == true) return@runCatching
                val page = messageDao.historyBefore(peerId, Long.MAX_VALUE, "\uFFFF", AUTO_PAIR_SCAN)
                val sentByMe = page.any { it.senderId == localDeviceId }
                val sentByThem = page.any { it.senderId == peerId }
                if (!sentByMe || !sentByThem) return@runCatching
                val now = timeSource.nowMs()
                val mayTry = autoPairLock.withLock {
                    val last = autoPairLastAttemptMs[peerId]
                    if (last != null && now - last in 0 until AUTO_PAIR_RETRY_MS) {
                        false
                    } else {
                        autoPairLastAttemptMs[peerId] = now
                        true
                    }
                }
                if (!mayTry) return@runCatching
                when (pairColleagueFromDirectory(peerId)) {
                    is FlashResult.Success -> FlashProbe.emit("org.pair.auto", "peer" to FlashProbe.short(peerId))
                    is FlashResult.Failure -> FlashProbe.emit("org.pair.auto.skipped", "peer" to FlashProbe.short(peerId), "reason" to "not_possible_now")
                }
            }
        }
    }

    /** The raw LAN sinks. The outbox uses these directly; everything else goes through the hub-aware wrappers below. */
    private val lanTransportSink: MessageTransportSink? = transportSink
    private val lanGroupTransportSink: GroupTransportSink? = groupTransportSink?.let { sink ->
        GroupTransportSink { target, frame ->
            !isRevokedForHubGroup(frame.groupId, target) && sink.send(target, frame)
        }
    }

    /** The chat's whole relationship with the hub (null without a hub). */
    private val hubBridge: HubChatBridge? = hubRelay?.let { relay ->
        HubChatBridge(
            localDeviceId = localDeviceId,
            port = relay,
            timeSource = timeSource,
            contentViaHub = hubContentViaHub,
            sealing = hubSealing,
            standing = { id -> hubPeers?.standing(id) ?: HubPeerStanding.UNKNOWN },
            isPaired = { id ->
                val paired = isTrustedPeer(id)
                val org = effectiveIsOrgPeer(id)
                val allowed = PeerTrustPolicy.mayChat(isPaired = paired, isOrg = org)
                if (allowed) {
                    if (org && !paired) {
                        FlashProbe.emit("org.gate.allow", "peer" to FlashProbe.short(id), "policy" to "mayChat", "source" to "snapshot")
                    }
                } else {
                    FlashProbe.emit("org.gate.deny", "peer" to FlashProbe.short(id), "reason" to "unknown_member")
                }
                allowed
            },
            groupLinked = ::canRouteGroupViaHub,
            groupE2ee = hubGroupE2ee,
            groupMembershipProvider = { groupId ->
                val members = groupMemberDao?.activeMembers(groupId)?.mapTo(HashSet()) { it.deviceId }.orEmpty()
                if (members.isEmpty()) {
                    null
                } else {
                    val version = hubGroupRosters?.current(groupId, timeSource.nowMs())?.version
                        ?: groupMemberDao?.allMembers(groupId)?.maxOfOrNull { it.membershipVersion }
                        ?: 0L
                    members to version
                }
            },
            groupMemberAllowed = { groupId, deviceId ->
                if (deviceId == localDeviceId) {
                    val row = groupMemberDao?.member(groupId, localDeviceId)
                    (row == null || row.isActive) && hubGroupRosters?.revocationBlocks(groupId) != true
                } else {
                    val members = groupMemberDao
                    if (members == null) {
                        isGroupPeerTrusted(groupId, deviceId)
                    } else {
                        isActiveGroupMember(members, groupId, deviceId)
                    }
                }
            },
            groupE2eeMode = groupE2eeMode,
            refreshPeer = hubPeers?.let { peers -> { id -> peers.refresh(id) } },
        )
    }

    /** ADR-216: the ticket messages of files sent through the hub (null without a hub or without the table). */
    private val hubFiles: HubFileMessages? = if (hubBridge == null || hubFileDao == null) null else HubFileMessages(
        dao = hubFileDao,
        messageDao = messageDao,
        outboxDao = outboxDao,
        runInTransaction = runInTransaction,
        timeSource = timeSource,
        hubUrl = { enterpriseTrustStore?.credentials?.value?.hubUrl },
        upsertConversation = ::upsertDirectConversation,
        touchGroup = { id, at -> touchGroupConversationInTransaction(id, at) },
        groupDeliveredCount = { groupDeliveryDao?.deliveredCount(it) ?: 0 },
        peerName = peerNameResolver,
        wakeOutbox = ::notifyOutboxDrain,
    )

    /** Whether a file may go to [peerId] through the hub now (ADR-216). [HubFileRoute.UNAVAILABLE] without a hub. */
    public suspend fun hubFileRoute(peerId: String): HubFileRoute =
        if (hubFiles == null) HubFileRoute.UNAVAILABLE else hubBridge?.fileRoute(peerId) ?: HubFileRoute.UNAVAILABLE

    /** Whether a file of group [groupId] may go through the hub now (ADR-217). [HubFileRoute.UNAVAILABLE] without a hub. */
    public fun hubGroupFileRoute(groupId: String): HubFileRoute =
        if (hubFiles == null) HubFileRoute.UNAVAILABLE else hubBridge?.groupFileRoute(groupId) ?: HubFileRoute.UNAVAILABLE

    /**
     * The hub-file engine finished uploading [transferId]: queue its ticket message if the chat message already exists
     * (otherwise [sendAttachment] queues it once it does). True when this call queued it.
     */
    public suspend fun queueHubFile(transferId: String): Boolean = hubFiles?.queue(transferId) ?: false

    /** The hub-file engine cancelled or failed outgoing [transferId] for good: its message is Failed unless already received. */
    public suspend fun hubFileEnded(transferId: String) {
        hubFiles?.ended(transferId)
    }

    /** A Failed outgoing hub file was retried: its message waits for a ticket again (C-07). */
    public suspend fun hubFileRetried(transferId: String) {
        hubFiles?.retried(transferId)
    }

    /** What the hub said about each message this device sent through it (bubble notes). Empty without a hub. */
    override val hubDeliveryNotes: StateFlow<Map<String, HubDeliveryNote>> =
        hubBridge?.notes ?: MutableStateFlow(emptyMap())

    private val radioBridge: com.transfer.flash.core.messaging.radio.RadioChatBridge? = radioBridge ?: radioPort?.let { port ->
        com.transfer.flash.core.messaging.radio.RadioChatBridge(
            port = port,
            scope = scope,
            onInboundMessage = { senderId, callsign, messageId, text, sentAtMs ->
                // The radio link vets its own senders (RadioChatBridge), so no LAN trust check here.
                handleDirectFrame(
                    MessageWireFrame.TextMessage(
                        localId = messageId,
                        conversationId = senderId,
                        senderId = senderId,
                        senderName = callsign ?: peerNameResolver(senderId) ?: senderId,
                        text = text,
                        sentAt = sentAtMs,
                    ),
                    senderId,
                    vetSender = false,
                )
            },
            onDeliveryReceipt = { messageId, _, recipientDeviceId ->
                receiptDao.insert(
                    ReceiptEntity(
                        messageId = messageId,
                        // The peer that confirmed, as on the LAN path (frame.memberId), not this device.
                        memberId = recipientDeviceId,
                        state = "DELIVERED",
                    ),
                )
                // Same guard as the LAN/hub receipt (F34 of the 2026-10-22 review): a delayed radio ACK
                // must not walk an acknowledged row back to DELIVERED.
                messageDao.updateStatusIfUnacknowledged(messageId, "DELIVERED")
                outboxDao.delete(messageId)
            },
            onMessageFailed = { messageId ->
                messageDao.updateStatusIfUnacknowledged(messageId, "FAILED")
            },
        )
    }

    /** What the radio gateway reported about messages sent over radio, by message id (bubble notes). */
    override val radioDeliveryNotes: StateFlow<Map<String, com.transfer.flash.core.messaging.radio.RadioDeliveryNote>> =
        radioBridge?.notes ?: MutableStateFlow(emptyMap())

    /**
     * Message ids the radio transmitted recently and when (ERROR-869, 2026-10-28 two-radio run). The outbox's
     * retry ladder was tuned for a LAN socket (first step 1.4 s); a real radio ACK took 3.8-9.4 s, so the ladder
     * re-sent every message twice or three times before the ACK could arrive. The receiver named each
     * retransmission after its own counter, so one text became three bubbles on the other station.
     */
    private val radioSentAt = LinkedHashMap<String, Long>()
    private val radioSentMutex = Mutex()

    /** Hub messages dropped instead of stored, as counts for the connection details (ADR-126). */
    override val hubDropped: StateFlow<HubDropCounts> =
        if (hubBridge == null) MutableStateFlow(HubDropCounts())
        else combine(hubBridge.droppedUnverified, hubBridge.droppedPlain, hubBridge.droppedStale) { unverified, plain, stale ->
            HubDropCounts(unverified, plain, stale)
        }
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), HubDropCounts())

    /** What the hub path of a chat needs the user to know: why messages are held, changed keys, and group E2EE state. */
    private class HubNoticeInputs(
        val waiting: Map<String, HubWaitReason>,
        val changed: Map<String, HubSealingPin>,
        val groupE2ee: Map<String, GroupE2eeGroupState> = emptyMap(),
    )

    private val hubNoticeInputs: Flow<HubNoticeInputs> =
        if (hubBridge == null) flowOf(HubNoticeInputs(emptyMap(), emptyMap(), emptyMap()))
        else combine(
            hubBridge.waiting,
            hubSealing?.pendingKeyChanges ?: flowOf(emptyMap()),
            hubBridge.groupE2eeStates,
        ) { waiting, changed, groupStates -> HubNoticeInputs(waiting, changed, groupStates) }

    public suspend fun evaluateHubGroupE2ee(groupId: String): GroupE2eeGroupState? =
        hubBridge?.evaluateGroupE2ee(groupId)

    override suspend fun confirmHubKeyChange(peerDeviceId: String, expectedFingerprint: String): Boolean {
        val bridge = hubBridge ?: return false
        // A drain already sending a row must finish before we change its retry deadline.
        drainMutex.withLock {
            if (!bridge.confirmKeyChange(peerDeviceId, expectedFingerprint)) return false
            outboxDao.makePendingDueForPeer(peerDeviceId, localDeviceId, timeSource.nowMs())
        }
        notifyOutboxDrain()
        return true
    }

    /**
     * Records one quiet, non-blocking system line in the conversation when a colleague's sealing key
     * rotation is auto-accepted under D3. Uses a deterministic [MessageEntity.localId] so concurrent
     * callers or retries never duplicate the line.
     */
    private suspend fun recordHubSealingAutoRotated(event: HubKeyRotationEvent) {
        val peerId = event.deviceId
        if (peerId.isBlank()) return
        val now = timeSource.nowMs()
        val storedTitle = conversationDao.get(peerId)?.title?.trim()
            ?.takeIf { it.isNotEmpty() && it != peerId && it != UNKNOWN_DEVICE_TITLE }
        val resolvedName = peerNameResolver(peerId)?.trim()
            ?.takeIf { it.isNotEmpty() && it != peerId && it != UNKNOWN_DEVICE_TITLE }
            ?: directTitleCache[peerId]?.trim()?.takeIf { it.isNotEmpty() && it != peerId && it != UNKNOWN_DEVICE_TITLE }
            ?: storedTitle
            ?: event.peerName?.trim()?.takeIf { it.isNotEmpty() && it != peerId && it != UNKNOWN_DEVICE_TITLE }
            ?: "Your colleague"
        val line = "$resolvedName's security key was updated."
        val localId = "hub-key-rotated:$peerId:${event.oldFingerprint.take(16)}:${event.newFingerprint.take(16)}"
        runInTransaction {
            val existingConv = conversationDao.get(peerId)
            val prevNewest = if (existingConv != null) messageDao.newestLocalId(peerId) else null
            if (existingConv == null) {
                upsertDirectConversation(conversationId = peerId, title = resolvedName, sortOrder = now)
            }
            val hadNoUnread = existingConv == null ||
                existingConv.lastReadCursor == prevNewest ||
                (existingConv.lastReadCursor == null &&
                    messageDao.historyBefore(peerId, Long.MAX_VALUE, "\uFFFF", 50).none {
                        it.senderId != localDeviceId && it.senderId != HUB_SYSTEM_SENDER_ID
                    })
            val insertedRowId = messageDao.insert(
                MessageEntity(
                    localId = localId,
                    conversationId = peerId,
                    senderId = HUB_SYSTEM_SENDER_ID,
                    senderName = "System",
                    text = line,
                    sentAt = now,
                    status = "DELIVERED",
                ),
            )
            if (insertedRowId != -1L && hadNoUnread) {
                conversationDao.updateLastReadCursor(peerId, localId)
            }
        }
    }

    /**
     * Frames the outbox does not drive (receipts, reactions, deletes, reads) go LAN first and fall back to the hub when
     * there is no LAN session. The outbox itself uses [lanTransportSink] and decides per message (see [sendDirectViaPaths]).
     */
    private val transportSink: MessageTransportSink? = if (hubBridge == null) transportSink else MessageTransportSink { target, frame ->
        val lan = lanTransportSink?.send(target, frame) == true
        if (lan) return@MessageTransportSink true
        if (frame is MessageWireFrame.TypingFrame) {
            return@MessageTransportSink frame.isTyping && hubBridge.canSignal(target) &&
                hubBridge.sendTyping(frame.conversationId.ifBlank { localDeviceId }, target)
        }
        if (!hubBridge.canCarry(target)) return@MessageTransportSink false
        hubBridge.sendDirect(target, hubFrameId(frame), timeSource.nowMs(), frame)
    }

    private val groupTransportSink: GroupTransportSink? = if (hubBridge == null) lanGroupTransportSink else GroupTransportSink { target, frame ->
        if (isRevokedForHubGroup(frame.groupId, target)) return@GroupTransportSink false
        val lan = lanGroupTransportSink?.send(target, frame) == true
        if (lan) return@GroupTransportSink true
        val chatLevel = frame is GroupWireFrame.Message || frame is GroupWireFrame.Receipt ||
            frame is GroupWireFrame.Read || frame is GroupWireFrame.DeleteForEveryone
        if (!chatLevel || !canRouteGroupViaHub(frame.groupId) || !hubBridge.canCarry(target, group = true, groupId = frame.groupId)) {
            return@GroupTransportSink false
        }
        hubBridge.sendGroup(target, hubGroupFrameId(frame), timeSource.nowMs(), frame)
    }

    override fun close() {
        scope.cancel()
    }

    /**
     * The name this device stamps on what it sends. A var because the owner can rename the device while the
     * repository lives; see [updateLocalDisplayName].
     */
    @Volatile
    private var localDisplayName: String = localDisplayName

    private val _chatListState = MutableStateFlow(FlashChatListUiState())

    /**
     * Group Phase A: in-memory group titles, stamped the moment a group name is written
     * (local create, inbound create). Lets [openConversation] seed a correct group header
     * synchronously WITHOUT a Room read on the caller's thread — a blocking read there
     * starved the shared test executor, and on the UI thread it would block main. A group
     * opened cold from the chat list is corrected by the combine's first Room emission.
     */
    private val groupTitleCache = SyncMap<String, String>()

    /**
     * ERROR-1103: the roster name [projectHubRosters] last saw for each hub group in this process. A hub-side rename is
     * applied to the chat title only while the title still equals this previous name, so a title changed another way
     * (a LAN rename of a hub-linked group) is never reverted to the roster's.
     */
    private val lastProjectedRosterNames = SyncMap<String, String>()

    /**
     * Last known direct-chat title (ADR-353). After a revoke the name resolver has no entry, but the conversation's
     * stored title still does; the seed and the chat list use this cache so a raw device id never flashes or sticks.
     */
    private val directTitleCache = SyncMap<String, String>()

    /** GM-4: Active accepted invite group IDs providing charter trust roots. */
    private val acceptedInviteGroupIds = SyncSet<String>()

    /** GM-4: Per-group join policy overrides. */
    private val groupJoinPolicyOverrides = SyncMap<String, String>()

    /** GM-8: In-memory address hints for pending invites to retry on network changes. */
    private val pendingInviteHints = SyncMap<String, List<String>>()
    /** GM-8: Group name from invite for display while join is pending (M-03, M-07). */
    private val pendingInviteGroupNames = SyncMap<String, String>()
    /** GM-8: Groups whose hints have exhausted or timed out without establishing a session. */
    private val hintsExhausted = SyncSet<String>()
    /** GM-8: `(groupId, inviterId)` pairs with an active `dialHintsInOrder` attempt. */
    private val hintDialsInFlight = SyncSet<Pair<String, String>>()
    /** Verified charters received in GsRosterPreview or GsJoinDecision before joining (L-IF-28). */
    private val previewChartersByGroup = SyncMap<String, GroupCharter>()
    /** Signed join decisions relayed through a non-admin member waiting for subjectId to reconnect (L-IF-21/22). */
    private val pendingRelayedDecisions = SyncMap<Pair<String, String>, GroupWireFrame.GsJoinDecision>()
    /** Snapshot of raw LAN discovery sightings before withHubOnline subtracts hubOnline (H-IF-27). */
    private val lanReachableNow = MutableStateFlow<Set<String>>(emptySet())

    private fun rawLanReachableSnapshot(): Set<String> =
        @Suppress("UNCHECKED_CAST")
        (reachablePeerIds as? StateFlow<Set<String>>)?.value ?: lanReachableNow.value

    private fun encodeAddressHintsJson(hints: List<String>): String? {
        if (hints.isEmpty()) return null
        return hints.joinToString(prefix = "[", postfix = "]", separator = ",") { hint ->
            val escaped = hint.replace("\\", "\\\\").replace("\"", "\\\"")
            "\"$escaped\""
        }
    }

    private fun decodeAddressHintsJson(raw: String?): List<String> {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return emptyList()
        if (!text.startsWith("[") || !text.endsWith("]")) return emptyList()
        val body = text.substring(1, text.length - 1).trim()
        if (body.isEmpty()) return emptyList()
        val result = ArrayList<String>()
        var i = 0
        while (i < body.length) {
            while (i < body.length && (body[i] == ',' || body[i].isWhitespace())) i++
            if (i >= body.length) break
            if (body[i] != '"') return emptyList()
            i++
            val sb = StringBuilder()
            var closed = false
            while (i < body.length) {
                val ch = body[i++]
                if (ch == '\\' && i < body.length) {
                    sb.append(body[i++])
                } else if (ch == '"') {
                    closed = true
                    break
                } else {
                    sb.append(ch)
                }
            }
            if (!closed) return emptyList()
            val item = sb.toString().trim()
            if (item.isNotEmpty()) result.add(item)
        }
        return result
    }

    private fun extractAuthorityHost(url: String): String? {
        val trimmed = url.trim()
        val afterScheme = trimmed.substringAfter("://", "").takeIf { it.isNotEmpty() } ?: return null
        val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#').trim().lowercase()
        if (authority.isEmpty()) return null
        return if (trimmed.startsWith("https://", ignoreCase = true)) {
            authority.removeSuffix(":443")
        } else {
            authority
        }
    }

    private fun normalizeDefaultHttpsPort(hostPort: String): String =
        hostPort.trim().lowercase().removeSuffix(":443")

    private suspend fun verifyJoinDecisionSignature(
        peerDeviceId: String,
        frame: GroupWireFrame.GsJoinDecision,
        invite: GroupInviteEntity?,
    ): Boolean {
        val crypto = groupCrypto ?: return false
        val sigBytes = GroupCanonical.decode(frame.signature)?.takeIf { it.isNotEmpty() } ?: return false
        val decBytes = GroupCanonical.joinDecisionBytes(
            frame.groupId,
            frame.subjectId,
            frame.approved,
            frame.reason,
            frame.decidedBy,
            frame.decidedAtMs,
        ) ?: return false

        val storedCharter = signedGroups?.charterFor(frame.groupId)
        val cachedCharter = previewChartersByGroup[frame.groupId]
        val frameCharter = frame.charter?.takeIf { it.groupId == frame.groupId }
        val charter = when {
            storedCharter != null -> {
                if (frameCharter != null && frameCharter.ownerKey != storedCharter.ownerKey) {
                    FlashLog.w("CHAT", "SECURITY: GsJoinDecision rejected: charter mismatch from $peerDeviceId for ${frame.groupId}")
                    return false
                }
                storedCharter
            }
            cachedCharter != null -> {
                if (frameCharter != null && frameCharter.ownerKey != cachedCharter.ownerKey) {
                    FlashLog.w("CHAT", "SECURITY: GsJoinDecision rejected: preview charter mismatch from $peerDeviceId for ${frame.groupId}")
                    return false
                }
                cachedCharter
            }
            frameCharter != null -> {
                val err = signedGroups?.checkCharter(frameCharter)
                if (err != null) {
                    FlashLog.w("CHAT", "SECURITY: GsJoinDecision rejected: invalid charter ($err) from $peerDeviceId for ${frame.groupId}")
                    return false
                }
                previewChartersByGroup[frame.groupId] = frameCharter
                frameCharter
            }
            else -> null
        }

        val signerKey: ByteArray? = if (charter != null) {
            if (frame.decidedBy == charter.ownerId) {
                GroupCanonical.decode(charter.ownerKey)
            } else {
                val memberRow = groupMemberDao?.member(frame.groupId, frame.decidedBy)
                if (memberRow != null) {
                    if (memberRow.isActive && (memberRow.role == MemberCert.ROLE_OWNER || memberRow.role == MemberCert.ROLE_ADMIN)) {
                        memberRow.subjectKey?.let { GroupCanonical.decode(it) }
                    } else {
                        null
                    }
                } else {
                    val hasLocalRoster = groupMemberDao?.allMembers(frame.groupId)?.isNotEmpty() == true
                    if (hasLocalRoster) {
                        null
                    } else {
                        val cert = frame.adminCert
                        val certValid = cert != null &&
                            cert.groupId == frame.groupId &&
                            cert.active &&
                            cert.role == MemberCert.ROLE_ADMIN &&
                            cert.subjectId == frame.decidedBy &&
                            cert.issuerId == charter.ownerId &&
                            signedGroups?.checkMemberCert(charter, cert) == null
                        if (!certValid) null else GroupCanonical.decode(cert!!.subjectKey)
                    }
                }
            }
        } else if (frame.subjectId == localDeviceId && invite != null && frame.decidedBy == invite.inviterId) {
            val inviterKey = peerIdentityKey(frame.decidedBy)?.takeIf { it.isNotEmpty() }
            val expectedFp = invite.inviterFingerprint.replace(":", "").replace(" ", "").uppercase()
            if (inviterKey != null && GroupCanonical.fingerprintHex(crypto, inviterKey) == expectedFp) {
                inviterKey
            } else {
                null
            }
        } else {
            null
        }

        if (signerKey == null || signerKey.isEmpty()) {
            FlashLog.w("CHAT", "SECURITY: GsJoinDecision rejected: unauthorized decider=${frame.decidedBy} from=$peerDeviceId for ${frame.groupId}")
            return false
        }
        val valid = crypto.verify(sigBytes, decBytes, signerKey)
        if (!valid) {
            FlashLog.w("CHAT", "SECURITY: GsJoinDecision rejected: invalid signature decider=${frame.decidedBy} from=$peerDeviceId for ${frame.groupId}")
        }
        return valid
    }

    /** (peer, group) pairs whose invite proof is running now: a second trigger for the same pair is skipped. */
    private val inviteProofsInFlight = SyncSet<Pair<String, String>>()

    /** Failed invite proofs retried so far per (peer, group); cleared on success. */
    private val inviteProofRetries = SyncMap<Pair<String, String>, Int>()
    /** Connected peers currently active. */
    private val currentConnectedPeers = SyncSet<String>()
    private val lookPeers = SyncSet<String>()
    private val lookInboxMutex = Mutex()
    private val lookOrder = LookOrder()

    private fun isPeerOnline(peerId: String): Boolean = currentConnectedPeers.contains(peerId)

    /** GM-10: Triggered when an inbound join request arrives requiring admin approval. */
    public var onJoinRequestNotification: ((groupId: String, groupTitle: String, requesterName: String) -> Unit)? = null

    /**
     * A member added this device to a signed group that it cannot accept because it is not paired with the owner
     * (M-23). Called at most once per group per [OFFER_REFUSED_NOTICE_INTERVAL_MS]; [message] is ready to show.
     */
    public var onGroupOfferRefused: ((groupId: String, groupName: String, message: String) -> Unit)? = null
    private val offerRefusedNoticeAt = SyncMap<String, Long>()

    /** Lets a host remove notification and launcher state after local deletion or leaving a group. */
    @Volatile
    public var onConversationsRemoved: ((Set<String>) -> Unit)? = null

    /** GM-10: Refresh trigger for open conversation state (settings, join requests, etc.). */
    private val conversationRefreshTrigger = MutableStateFlow(0L)

    /** Sets group join policy ("open" or "approve") for [groupId] (GM-4). */
    public fun setGroupJoinPolicy(groupId: String, policy: String) {
        groupJoinPolicyOverrides[groupId] = policy
    }

    private suspend fun isGroupJoinOpen(groupId: String): Boolean =
        groupJoinPolicyOverrides[groupId]?.equals("open", ignoreCase = true) == true ||
            signedGroups?.currentSettings(groupId)?.joinPolicy.equals(GroupSettings.POLICY_OPEN, ignoreCase = true) ||
            groupJoinPolicy(groupId).equals("open", ignoreCase = true)

    /** The v2 group engine (ADR-044 V1); null when the host gave no crypto identity or group storage. */
    private val signedGroups: SignedGroups? =
        if (groupCrypto != null && groupMemberDao != null) {
            SignedGroups(
                localDeviceId = localDeviceId,
                localDisplayName = localDisplayName,
                crypto = groupCrypto,
                conversationDao = conversationDao,
                members = groupMemberDao,
                isPaired = isTrustedPeer,
                pinnedFingerprint = pinnedFingerprint,
                vouching = groupVouching,
                nowMs = { timeSource.nowMs() },
                newId = { UuidIdGenerator.newId() },
                hasInvite = { acceptedInviteGroupIds.contains(it) },
                groupRotationDao = groupRotationDao,
                groupSecretStore = groupSecretStore,
                groupSettingsDao = groupSettingsDao,
            )
        } else {
            null
        }

    /** GM-3: Group secret proof sessions. */
    public val groupProofSessions: GroupProofSessions? =
        if (groupSecretStore != null && groupCrypto != null) {
            GroupProofSessions(
                localDeviceId = localDeviceId,
                groupCrypto = groupCrypto,
                peerIdentityKey = peerIdentityKey,
                peerFeatures = peerFeatures,
                groupSecretStore = groupSecretStore,
                sendFrame = { peerId, frame ->
                    groupTransportSink?.send(peerId, frame) ?: false
                },
                timeSource = timeSource,
                onStaleProof = { peerDeviceId, groupId ->
                    val member = groupMemberDao?.member(groupId, peerDeviceId)
                    if (member?.isActive == true) {
                        val latestRot = groupRotationDao?.getLatestForGroup(groupId)?.toRotation()
                        if (latestRot != null) {
                            groupTransportSink?.send(
                                peerDeviceId,
                                GroupWireFrame.GsStale(
                                    groupId = groupId,
                                    from = localDeviceId,
                                    epoch = latestRot.newEpoch,
                                    rotation = latestRot,
                                ),
                            )
                        }
                    }
                },
            )
        } else {
            null
        }

    override fun hasProvedGroup(peerId: String, groupId: String): Boolean =
        groupProofSessions?.hasProved(peerId, groupId) ?: false

    override suspend fun initiateGroupProof(
        peerId: String,
        groupId: String,
        epoch: Long,
    ): GroupProofResult =
        groupProofSessions?.initiateProof(peerId, groupId, epoch) ?: GroupProofResult.FAILED

    internal suspend fun bundleForGroup(groupId: String): GroupWireFrame.Bundle? =
        signedGroups?.bundleFor(groupId)

    override var swarmAnnouncementListener: GroupSwarmAnnouncementListener? = null
    override var onGroupMessageDeletedForEveryone: ((groupId: String, messageId: String) -> Unit)? = null

    /**
     * Called with the transfer id of an outgoing hub file whose chat message the person deleted: for everyone (the hub then
     * forgets the file, so a recipient that has not fetched it yet sees "no longer on the hub"), or for themselves while the
     * upload is still running (nobody wants the rest of it). A finished upload is left alone by "delete for me": the
     * recipients still hold tickets for it. The host cancels the upload (`HubFileBinding.cancelOutgoing`).
     */
    public var onHubFileMessageDeleted: ((transferId: String) -> Unit)? = null

    public val groupGate: com.transfer.flash.core.messaging.group.GroupGate =
        com.transfer.flash.core.messaging.group.RosterGroupGate(
            localDeviceId = localDeviceId,
            members = { groupMemberDao },
            isTrustedPeer = { isTrustedPeer(it) },
            isVouchedMember = { gId, dId, sessionKey ->
                signedGroups?.isVouchedMember(gId, dId, sessionKey) == true
            },
            hasMemberKey = { gId, dId ->
                groupMemberDao?.member(gId, dId)?.subjectKey != null
            },
            peerIdentityKey = { peerIdentityKey(it) },
            swarmServingEnabled = { gId ->
                val settings = signedGroups?.currentSettings(gId) ?: GroupSettings.defaults(gId)
                val prefs = getGroupLocalPreferences(gId)
                settings.swarmServing && prefs.serveToGroup
            },
        )

    override fun isV2Group(groupId: String): Boolean =
        GroupPolicy.isV2GroupId(groupId)

    /**
     * F3: this device's performance tier as seen by the sync protocol — it paces pushes TO us
     * (LOW returners get 5 msg/s). Read per request so a tier change takes effect immediately.
     */
    private val syncTier: () -> GroupSyncTier = { GroupSyncTier.MEDIUM }
    override val chatListState: StateFlow<FlashChatListUiState> = _chatListState.asStateFlow()

    private val _conversationState = MutableStateFlow(EMPTY_CONVERSATION)
    override val conversationState: StateFlow<FlashConversationUiState> = _conversationState.asStateFlow()
    private var conversationStateVersion: Long = 0L

    private var activeConversationId: String? = null
    private var activeConversationJob: Job? = null
    @Volatile
    private var activePagingState: OpenConversationPagingState? = null

    /** ERROR-087: what the open chat has put on screen and already acknowledged; [endOpenConversation] finishes the difference. */
    private var activeReadState: OpenConversationReadState? = null

    // Bug 6 / crash at drainOutboxOnce: MUST be declared before the init block below.
    // Kotlin runs property initializers + init blocks in source order, and the init block
    // launches a coroutine that can reach drainOutboxOnce() on Dispatchers.IO before the
    // constructor finishes — if this val sits below the init block, the coroutine sees a
    // null drainMutex and the resulting NPE is an uncaught coroutine exception that kills
    // the whole process. Observed on device 2026-08-31 10:22 (AndroidRuntime FATAL).
    private val drainMutex = Mutex()

    /** Serialises [updateGroupLocalPreferences], which reads the stored row before replacing it. */
    private val groupPreferencesLock = Mutex()
    private val hubGroupCreateLock = Mutex()

    /**
     * Wake signal for [drainOutboxLoop], fed by the `outboxDao.observeCount()` collector launched
     * from the init block below. That is a Room `Flow`, so it fires on any write to the `outbox`
     * table — an enqueue from any send path, our own `rescheduleAttempt`, a delete on an inbound
     * `DeliveryReceipt`.
     *
     * [Channel.CONFLATED] is load-bearing twice over: a burst of writes collapses into a single
     * wake, and a wake that arrives *while* a drain pass is already running is retained rather than
     * dropped, so the pass that could not see that row runs again immediately instead of leaving it
     * to wait out a whole idle interval. Nothing here is a lost-wakeup risk.
     *
     * MUST be declared above the init block, for the reason recorded on [drainMutex].
     */
    private val drainWake = Channel<Unit>(Channel.CONFLATED)

    private fun notifyOutboxDrain() {
        drainWake.trySend(Unit)
    }

    /**
     * Earliest retry deadline [drainOutboxOnce] has scheduled, or null when nothing is known to be
     * pending. This is what [drainOutboxLoop] sleeps until; see [OutboxDrainSchedule].
     *
     * `@Volatile` because the writer is whichever thread happened to run the drain — a send path,
     * `notifyPeerSessionUp`, or the loop itself — while the reader is always the loop's own thread.
     * MUST be declared above the init block, for the reason recorded on [drainMutex].
     */
    @Volatile
    private var outboxNextDueAt: Long? = null

    /**
     * Every retry deadline a drain pass has scheduled and not yet seen pass; [outboxNextDueAt] is the smallest.
     *
     * A single stored "earliest" was not enough: a pass that resends a row (a session-up pass does, after
     * resetting its attempts) moves that row's deadline LATER than one already pending, the older deadline then
     * fires with nothing due and is dropped, and the later one was never kept, so the loop slept its idle net
     * while the row waited. Touched only inside [drainOutboxOnce], under [drainMutex].
     * MUST be declared above the init block, for the reason recorded on [drainMutex].
     */
    private val outboxDeadlines = mutableListOf<Long>()

    /** Catch-up arrivals per group (UI-052). [generation] lets the quiet timer tell whether a newer arrival superseded it. */
    private data class SyncActivity(val received: Int, val generation: Long, val expected: Int? = null)

    /** What the catch-up banner needs: arrivals so far, and the holder's estimate of the total while a page chain continues (ADR-100). */
    private data class SyncBanner(val received: Int, val expected: Int?)

    private class SyncAndHub(val sync: SyncBanner?, val hub: HubNoticeInputs)

    private fun hubNoticeFor(conversationId: String, isGroup: Boolean, peerOnline: Boolean, inputs: HubNoticeInputs): FlashHubNoticeUi? {
        if (hubBridge == null) return null
        return HubNoticeMath.notice(
            conversationId = conversationId,
            isGroup = isGroup,
            groupLinkedToHub = isGroup && enterpriseTrustStore?.isGroupLinkedToHub(conversationId) == true,
            contentViaHub = hubContentViaHub(),
            peerName = if (isGroup) {
                ""
            } else {
                peerNameResolver(conversationId)?.ifBlank { null }
                    ?: directTitleCache[conversationId]
                    ?: UNKNOWN_DEVICE_TITLE
            },
            peerOnline = peerOnline,
            waiting = inputs.waiting[conversationId],
            changedKey = inputs.changed[conversationId],
            groupE2eeEnabled = hubGroupE2ee != null,
            groupE2eeStatus = inputs.groupE2ee[conversationId]?.status,
            groupNotVisibleCount = inputs.groupE2ee[conversationId]?.notVisibleMembers?.size ?: 0,
        )
    }

    private val groupSyncActivity = MutableStateFlow<Map<String, SyncActivity>>(emptyMap())

    /**
     * A catch-up push stored a NEW message in [groupId] (a duplicate does not count, so a redundant second holder never
     * starts the banner). Counts it and restarts the quiet timer; [groupSyncQuietMs] after the last arrival the group's
     * entry is removed and the banner goes away.
     */
    private fun recordCatchUpArrival(groupId: String) {
        var generation = 0L
        groupSyncActivity.update { current ->
            val previous = current[groupId]
            generation = (previous?.generation ?: 0L) + 1L
            current + (groupId to SyncActivity((previous?.received ?: 0) + 1, generation, previous?.expected))
        }
        val armed = generation
        scope.launch {
            delay(groupSyncQuietMs)
            groupSyncActivity.update { current ->
                if (current[groupId]?.generation == armed) current - groupId else current
            }
        }
    }

    /**
     * ADR-100: a catch-up page ended. [remaining] is the holder's count of rows still to come (null when the chain is over).
     * Only a banner that is already up is touched (a page of duplicates must not start one), and the quiet timer restarts so
     * the banner stays up between pages.
     */
    private fun recordCatchUpPage(groupId: String, remaining: Int?) {
        var armed = -1L
        groupSyncActivity.update { current ->
            val previous = current[groupId] ?: return@update current
            armed = previous.generation + 1L
            current + (groupId to previous.copy(
                generation = armed,
                expected = remaining?.let { GroupHistoryPolicy.expectedTotal(previous.received, it) },
            ))
        }
        if (armed < 0L) return
        val mine = armed
        scope.launch {
            delay(groupSyncQuietMs)
            groupSyncActivity.update { current ->
                if (current[groupId]?.generation == mine) current - groupId else current
            }
        }
    }

    // Ephemeral in-memory typing state: conversationId -> (memberId -> memberName) currently typing.
    // Mirrored into [typingFlow] so the conversation UI can observe it (#11). Never persisted.
    private val typingStates = SyncMap<String, SyncMap<String, String>>()
    private val typingFlow = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    // Active typing expiry jobs per (conversationId|memberId). Ephemeral.
    private val typingExpiryJobs = SyncMap<String, Job>()

    private fun scheduleTypingExpiry(conversationId: String, memberId: String) {
        val key = "$conversationId|$memberId"
        typingExpiryJobs[key]?.cancel()
        typingExpiryJobs[key] = scope.launch(ioDispatcher) {
            delay(TYPING_EXPIRY_MS)
            val conv = typingStates[conversationId]
            if (conv != null && conv.remove(memberId) != null) {
                if (conv.valuesSnapshot().isEmpty()) {
                    typingStates.remove(conversationId)
                }
                publishTyping()
            }
            typingExpiryJobs.remove(key)
        }
    }

    private fun cancelTypingExpiry(conversationId: String, memberId: String) {
        val key = "$conversationId|$memberId"
        typingExpiryJobs.remove(key)?.cancel()
    }

    private fun publishTyping() {
        typingFlow.value = typingStates.toMap()
            .mapValues { (_, members) -> members.valuesSnapshot() }
            .filterValues { it.isNotEmpty() }
    }

    /**
     * ADR-229: [hubOnlinePeerIds] kept in a plain state, because path selection has to answer without suspending
     * in the middle of an outbox drain. A peer in this set holds a live relay session at the hub, so a hub send
     * now is a delivery; a peer that is merely an organisation member is a mailbox deposit and waits for its next
     * connect (see [sendDirectViaPaths]). Kept fresh by the collector in the init block below.
     */
    private val hubOnlineNow = MutableStateFlow<Set<String>>(emptySet())

    /**
     * Presence as the UI shows it: [onlinePeerIds] split into Online / Connecting by a per-departure
     * grace window (ERROR-026, ERROR-031). MUST be declared above the init block below, for the
     * reason recorded on [drainMutex].
     *
     * The raw flow is the live WebSocket session set, so a session that drops and is redialed a
     * second later would make the peer blink Offline → Online. Screen-off / Doze does exactly that,
     * and the blink reads as "the app lost the device" while recovery is already under way. So a
     * departing peer spends [OFFLINE_HOLD_MS] as *Connecting* first: a genuine departure is still
     * honest (it merely arrives that much late) and an in-window reconnect is invisible, but the UI
     * never claims a usable link it does not have. See [withReconnectGrace] for why the previous
     * `transformLatest` hold could latch the dot Online with an empty session set.
     *
     * Presentation only. Send gating stays on the raw session set inside [MessageTransportSink] and
     * call gating in the host's call coordinator, so a held-open dot can never make us route a frame
     * into a socket that no longer exists: the send simply fails and the message waits in the outbox.
     */
    private val displayedPresence: Flow<PresenceSnapshot> =
        onlinePeerIds.withReconnectGrace(OFFLINE_HOLD_MS)
            .withReachable(reachablePeerIds)
            .withHubOnline(hubOnlinePeerIds)
            .withRadioOnly(radioOnlyPeerIds)

    /**
     * [attachmentProgress] at a cadence a screen can use. MUST be declared above the init block
     * below, for the reason recorded on [drainMutex] — the stamping collector it feeds is launched
     * from there.
     *
     * The transfer layer's watcher publishes every 10 ms for the whole duration of a transfer, and
     * this flow is an input to the conversation `combine`. So each of those 100 emissions a second
     * used to re-derive the entire open thread: index rows by local id, group reaction rows, build a
     * fresh `FlashMessageUi` per message (with a timestamp format and an initials derivation each),
     * reverse the list, walk it again for group positions, rebuild the header, then deep-compare the
     * result against the previous state. With a fifty-message window open that is tens of thousands
     * of short-lived objects a second, and it is the *foreground* cost the user feels while a
     * transfer runs — on the low-end hardware this is aimed at, it competes with the transfer itself.
     *
     * Every field this actually moves is coarser than the tick that produced it:
     * - `progress` is driven by `bytesDone`, which only advances when an ACK_BATCH lands — one per
     *   32 chunks, i.e. one per 2 MB at the default chunk size. Between batches it does not change
     *   at all.
     * - `speedMbps` renders as `"%.1f MB/s"`, so anything finer than 0.1 MB/s is invisible.
     * - `etaSeconds` is whole seconds, and the file card does not render it at all today.
     *
     * So the 10 ms cadence carried no information the UI could show. The window is deliberately
     * tier-independent rather than gated on the performance mode: a text label that
     * changes 10 times a second is already faster than it can be read, and the progress bar is
     * animated by `animateFloatAsState` against Compose's frame clock — its smoothness comes from
     * the animation, not from how often a new target arrives. Nothing about the HIGH-tier look
     * changes here, so there is nothing to gate.
     */
    /** Device id -> display name for the members of the open group; read when a sent file's recipient list is drawn. */
    @Volatile
    private var openGroupMemberNames: Map<String, String> = emptyMap()

    private val pacedAttachmentProgress: Flow<Map<String, FlashAttachmentProgress>> = flow {
        var lastEmitted: Map<String, FlashAttachmentProgress>? = null
        attachmentProgress.collect { current ->
            val mode = performanceMode()
            val throttleMs = attachmentProgressThrottleMs(mode)

            if (mode == FlashPerformanceMode.ULTRA_LOW && lastEmitted != null) {
                val prev = lastEmitted!!
                val canSuppress = current.keys == prev.keys && current.all { (key, currProg) ->
                    val prevProg = prev[key]
                    if (prevProg == null) false
                    else {
                        val statusUnchanged = currProg.status == prevProg.status
                        val deltaSmall = abs(currProg.progress - prevProg.progress) < 0.05f
                        statusUnchanged && deltaSmall
                    }
                }
                if (canSuppress) {
                    return@collect
                }
            }

            emit(current)
            lastEmitted = current
            if (throttleMs > 0L) {
                delay(throttleMs)
            }
        }
    }

    // ERROR-1190: the init block below starts work on other threads. Whatever that work can reach is declared above it.
    /**
     * F4: group-media offers parked by inbound [GroupWireFrame.GroupMedia] frames, keyed by the
     * per-member transferId. Consulted (and consumed) when the receiver accepts the transfer,
     * so the attachment row threads into the GROUP conversation.
     */
    private val pendingGroupMedia = SyncMap<String, GroupWireFrame.GroupMedia>()

    /**
     * F7d: single-owner claim for a group-media bubble.
     *
     * Two paths can mint the bubble for one `GroupWireFrame.GroupMedia.transferId` - the GMEDIA
     * early-mint branch (so the offer appears immediately) and the accept path that consumes
     * [pendingGroupMedia]. Both are guarded by `existsAttachment`, which is advisory only: these
     * run on a thread pool, so both checks can pass before either inserts. Only one of them may
     * insert, fire the host callback and touch the conversation; this set decides that atomically
     * instead of letting `MessageDao.insert`'s IGNORE rule be the tiebreaker (which would still
     * leave the loser having run `touchConversation`).
     */
    private val claimedGroupMedia = SyncSet<String>()

    /** Maps an outbound group message id to all per-recipient transfer ids. */
    private val groupMessageTransfers = SyncMap<String, SyncSet<String>>()

    /** Maps a per-recipient transfer id back to its outbound group message id. */
    private val transferToGroupMessage = SyncMap<String, String>()

    /**
     * Stashes signature and timestamp when [beginGroupAttachment] is called before [sendGroupAttachment]
     * (the Android and Desktop UI caller sequence), so multiple recipient announcements share the
     * exact same timestamp and signature, and the subsequent [sendGroupAttachment] persists them identically.
     */
    private val pendingGroupAttachmentSignatures = SyncMap<String, Pair<Long, String?>>()

    /** messageId -> hub-file transfer id of a group file between [registerHubGroupFile] and its row (ADR-217). */
    private val pendingHubGroupFiles = SyncMap<String, String>()

    /** messageId -> (root, pieceSize, rootSig) of a swarm file between its first announcement and its row (ERROR-108). */
    private val pendingSwarmOffers = SyncMap<String, Triple<String, Int, String>>()

    /** Requests per (group|holder) that started at the window floor because no watermark existed (ADR-100); see [sendSyncRequestFor]. */
    private val syncFloorAttempts = SyncMap<String, Int>()

    /** (group|holder) pairs that have sent a page marker in this process, i.e. holders known to page. */
    private val syncPagedHolders = SyncSet<String>()

    /** ADR-106 (G3): who answers a group's catch-up; one lane per group, one holder in charge at a time. */
    private val catchUpLanes = SyncMap<String, CatchUpLane>()

    /** How long the holder in charge may stay silent before the next one is asked; a field so tests need not wait 45 s. */
    internal var catchUpStallMs: Long = GroupPolicy.CATCH_UP_STALL_MS

    /** G11: catch-up requests accepted per (group, requester) per window. */
    private val syncRequestBudget = VerifyBudget(GroupPolicy.SYNC_REQUESTS_PER_WINDOW, GroupPolicy.SYNC_REQUEST_RATE_WINDOW_MS)

    /** syncId → round. Bounded by [GroupPolicy.MAX_PENDING_SYNC_MESSAGES] semantics via ack/TTL. */
    private val syncRounds = SyncMap<String, SyncRound>()

    /** syncId → the device that requested the round (pushes and acks are unicast to it). */
    private val syncRequesters = SyncMap<String, String>()

    /** Catch-up requests this device sent, keyed by `syncId` (ADR-044 V1a, finding F-4). */
    private val outgoingSyncRequests = SyncMap<String, OutgoingSyncRequest>()
    private val hubRosterOfferSeenAt = SyncMap<String, Long>()

    /**
     * Policies chosen in this process, so a send that starts before the database write is dispatched still sees the
     * operator's choice. [setRadioPolicy] is a plain `fun` (UI thread) and the write is asynchronous; the outbox
     * reads the policy on its own thread, so without this a text could go out by radio just after "Never" was picked.
     */
    private val radioPolicyNow = MutableStateFlow<Map<String, FlashRadioPolicy>>(emptyMap())
    private val hubFallbackJobs = SyncMap<String, Job>()

    init {
        if (hubBridge != null && hubSealing != null) {
            hubSealing.setAutoRotationListener { event ->
                recordHubSealingAutoRotated(event)
            }
        }
        // ADR-229: keep the synchronous copy of the hub's online list fresh for path selection. Hosts pass a
        // StateFlow, which [hubOnlineSnapshot] reads directly, so the collector only exists for any other Flow.
        if (hubOnlinePeerIds !is StateFlow<*>) {
            scope.launch(ioDispatcher) {
                hubOnlinePeerIds.collect { hubOnlineNow.value = it }
            }
        }
        if (reachablePeerIds !is StateFlow<*>) {
            scope.launch(ioDispatcher) {
                reachablePeerIds.collect { lanReachableNow.value = it }
            }
        }

        // GM-4: Load accepted invite group IDs to restore charter trust roots and persisted hints/names (L-IF-35).
        scope.launch(ioDispatcher) {
            groupInviteDao?.getAll()?.forEach { entity ->
                if (entity.state != "REFUSED" && entity.state != "ABANDONED" && entity.state != "STALE") {
                    acceptedInviteGroupIds.add(entity.groupId)
                    entity.groupName?.takeIf { it.isNotBlank() }?.let {
                        pendingInviteGroupNames[entity.groupId] = it
                    }
                    val hints = decodeAddressHintsJson(entity.addressHintsJson)
                    if (hints.isNotEmpty()) {
                        pendingInviteHints[entity.groupId] = hints
                    }
                }
            }
        }

        // GM-6: Recover unrotated tombstones from crashes (GINV-4).
        scope.launch(ioDispatcher) {
            val recovered = signedGroups?.recoverUnrotatedTombstones().orEmpty()
            for (rot in recovered) {
                broadcastRotation(rot.groupId, rot)
            }
        }

        // GM-7: Upgrade existing v2 groups without secrets on startup (O-11).
        scope.launch(ioDispatcher) {
            val upgraded = signedGroups?.upgradeExistingV2Groups().orEmpty()
            for (rot in upgraded) {
                broadcastRotation(rot.groupId, rot)
            }
        }

        // Observe conversation list from Room, joined with live session presence + unread counts.
        scope.launch(ioDispatcher) {
            combine(
                conversationDao.observeAll(),
                displayedPresence,
                messageDao.observeUnreadCounts(localDeviceId).distinctUntilChanged().conflate(),
                messageDao.observeLatestPreviews().distinctUntilChanged().conflate(),
                combine(typingFlow, groupSyncActivity.map { it.keys }.distinctUntilChanged()) { typing, syncing ->
                    typing to syncing
                },
            ) { entities, peers, unreadRows, previewRows, activity ->
                val (typingByConversation, syncing) = activity
                val unreadByConversation = unreadRows.associate { it.conversationId to it.unread }
                val previewByConversation = previewRows.associateBy { it.conversationId }
                val activeMembersByGroup = if (entities.any { it.isGroup }) {
                    groupMemberDao?.allActiveMembers().orEmpty().groupBy { it.groupId }
                } else {
                    emptyMap()
                }
                suspend fun toUiItem(entity: ConversationEntity): FlashChatListItemUi {
                    val displayTitle = if (entity.isGroup) {
                        entity.title.ifBlank { entity.id }
                    } else {
                        directChatTitle(entity.id, entity.title, peerNameResolver(entity.id))
                            .also { directTitleCache[entity.id] = it }
                    }
                    val presence: FlashPeerPresence
                    val groupOnlineCount: Int
                    if (entity.isGroup) {
                        val onlineMembers = activeMembersByGroup[entity.id]
                            .orEmpty()
                            .count { it.deviceId in peers.online || it.deviceId in peers.hubOnline }
                        groupOnlineCount = onlineMembers
                        presence = if (onlineMembers > 0) FlashPeerPresence.Online else FlashPeerPresence.Offline
                    } else {
                        groupOnlineCount = 0
                        presence = when {
                            entity.id in peers.online -> FlashPeerPresence.Online
                            // Hub presence: no LAN session and no transport otherwise, but the hub is holding
                            // the peer's socket, so it is genuinely reachable and we know how.
                            entity.id in peers.hubOnline -> FlashPeerPresence.Online
                            entity.id in peers.connecting -> FlashPeerPresence.Connecting
                            entity.id in peers.reachable -> FlashPeerPresence.Reachable
                            // ADR-228: reachable by radio only. Presentation only; the row says "Radio only"
                            // instead of nothing, because a text to this peer can still go out.
                            entity.id in peers.radioOnly -> FlashPeerPresence.RadioOnly
                            else -> FlashPeerPresence.Offline
                        }
                    }
                    val isDirectOnline = entity.id in peers.online || entity.id in peers.hubOnline
                    val isTyping = if (entity.isGroup) {
                        groupOnlineCount > 0 && typingByConversation[entity.id].orEmpty().isNotEmpty()
                    } else {
                        isDirectOnline && typingByConversation[entity.id].orEmpty().isNotEmpty()
                    }
                    val isColleaguePeer = !entity.isGroup && !isTrustedPeer(entity.id) &&
                        (orgPeerResolver?.isKnownColleague(entity.id) == true || effectiveIsOrgPeer(entity.id))
                    val orgName = if (isColleaguePeer) enterpriseTrustStore?.getCredentials()?.hubName else null
                    val row = previewByConversation[entity.id]
                    val sender = if (entity.isGroup && row?.senderId != null) {
                        if (row.senderId == localDeviceId) "You"
                        else HubNames.clean(row.senderName.orEmpty()) ?: peerNameResolver(row.senderId.orEmpty()) ?: "Member"
                    } else null
                    val body = previewLabel(row?.previewText) ?: row?.attachmentName?.ifBlank { null }
                    val preview = if (entity.id in syncing) "Catching up…" else body ?: "Tap to view conversation"
                    return FlashChatListItemUi(
                        id = entity.id,
                        title = displayTitle,
                        avatarInitials = computeInitials(displayTitle),
                        previewText = preview,
                        comfortablePreview = if (sender != null && entity.id !in syncing && body != null) {
                            "$sender: $body"
                        } else preview,
                        previewIsMedia = row?.attachmentName != null && entity.id !in syncing,
                        timestamp = formatTimestamp(entity.sortOrder, timeSource.nowMs()),
                        unreadCount = unreadByConversation[entity.id] ?: 0,
                        presence = presence,
                        isGroup = entity.isGroup,
                        groupOnlineCount = groupOnlineCount,
                        isPinned = entity.pinned,
                        isMuted = entity.muted,
                        isTyping = isTyping,
                        sortOrder = entity.sortOrder,
                        isArchived = entity.archived,
                        isColleague = isColleaguePeer,
                        orgName = orgName,
                    )
                }
                val unarchived = entities.filter { !it.archived }.map { toUiItem(it) }
                val archived = entities.filter { it.archived }.map { toUiItem(it) }
                unarchived to archived
            }.combine(draftDao.observePreviews().distinctUntilChanged()) { lists, drafts ->
                if (drafts.isEmpty()) return@combine lists
                val labels = drafts.associate { it.conversationId to it.text.trim() }
                fun overlay(items: List<FlashChatListItemUi>) = items.map { item ->
                    val draft = labels[item.id]
                    if (draft.isNullOrEmpty()) item else {
                        val label = "Draft: $draft"
                        item.copy(previewText = label, comfortablePreview = label, previewIsMedia = false)
                    }
                }
                overlay(lists.first) to overlay(lists.second)
            }.collectLatest { (items, archivedItems) ->
                _chatListState.update { current ->
                    current.copy(
                        items = sortedChatListItems(items),
                        archivedItems = sortedChatListItems(archivedItems),
                        // ERROR-034: the first emission is what turns "we don't know yet" into
                        // "this is the list". Set unconditionally — an empty list from Room is a
                        // real answer (a genuinely fresh install) and must be allowed to show the
                        // first-run panel.
                        hasLoaded = true,
                    )
                }
            }
        }

        // Prune ephemeral typing indicators and clear proof sessions the instant a peer departs/disconnects.
        scope.launch(ioDispatcher) {
            var previousOnline = emptySet<String>()
            onlinePeerIds.collect { onlineSet ->
                val departed = previousOnline - onlineSet
                val arrived = onlineSet - previousOnline
                previousOnline = onlineSet
                currentConnectedPeers.clear()
                currentConnectedPeers.addAll(onlineSet)
                for (peerId in departed) {
                    groupProofSessions?.onSessionDown(peerId)
                }
                for (peerId in arrived) {
                    onPeerSessionUp(peerId)
                }
                var changed = false
                typingStates.toMap().forEach { (convId, members) ->
                    val isGroup = conversationDao.get(convId)?.isGroup == true
                    if (!isGroup) {
                        if (convId !in onlineSet) {
                            if (members.valuesSnapshot().isNotEmpty()) {
                                members.clear()
                                changed = true
                            }
                            typingStates.remove(convId)
                            cancelTypingExpiry(convId, convId)
                        }
                    } else {
                        members.toMap().keys.forEach { memberId ->
                            if (memberId !in onlineSet) {
                                members.remove(memberId)
                                cancelTypingExpiry(convId, memberId)
                                changed = true
                            }
                        }
                    }
                }
                if (changed) {
                    publishTyping()
                }
            }
        }

        // Background outbox drain worker. Event-driven, not polled: see [drainOutboxLoop].
        scope.launch(ioDispatcher) {
            drainOutboxLoop()
        }

        // The wake signal that replaces the old 1 Hz grid. Kept as a separate collector rather than
        // folded into the loop because the loop has to be free to be *asleep* while this stays
        // subscribed — a Room Flow only invalidates for as long as something is collecting it.
        scope.launch(ioDispatcher) {
            outboxDao.observeCount().collect { notifyOutboxDrain() }
        }

        // Hub inbound (ADR-122). Deliveries are taken from the raw stream (not the envelope view), de-duplicated by id,
        // checked for sender trust (CLI-14) and handed to the same handlers LAN frames use. The hub is told the
        // message is stored (FLASH_RECV_ACK) only AFTER the handler returned, so a crash in between means redelivery.
        if (hubBridge != null && hubRelay != null) {
            val hubSink = object : HubInboundSink {
                override suspend fun direct(frame: MessageWireFrame, from: String) = handleDirectFrame(frame, from, vetSender = false)
                override suspend fun group(frame: GroupWireFrame, from: String) {
                    requireHubGroupRevocations(frame.groupId)
                    onInboundGroupWireFrame(from, frame)
                }
                override suspend fun hubFile(frame: HubFileFrame, from: String): Boolean {
                    frame.groupId?.let(::requireHubGroupRevocations)
                    return onInboundHubFile(frame, from)
                }
            }
            scope.launch(ioDispatcher) {
                val incoming = hubRelay.deliveries.produceIn(this)
                val deferred = LinkedHashMap<Pair<String, String>, HubInbound>()
                val retryIntervalMs = 5_000L
                var lastRetry = Monotonic.markNow()
                while (true) {
                    if (deferred.isNotEmpty() && lastRetry.elapsedNow().inWholeMilliseconds >= retryIntervalMs) {
                        val retry = deferred.values.iterator()
                        while (retry.hasNext()) {
                            if (hubBridge.handleInbound(retry.next(), hubSink) != HubInboundOutcome.RETRY_LATER) {
                                retry.remove()
                            }
                        }
                        lastRetry = Monotonic.markNow()
                    }
                    val received = if (deferred.isEmpty()) {
                        incoming.receiveCatching().also { lastRetry = Monotonic.markNow() }
                    } else {
                        val waitMs = (retryIntervalMs - lastRetry.elapsedNow().inWholeMilliseconds).coerceAtLeast(1L)
                        withTimeoutOrNull(waitMs) { incoming.receiveCatching() } ?: continue
                    }
                    val item = received.getOrNull() ?: return@launch
                    val key = item.from to item.id
                    if (hubBridge.handleInbound(item, hubSink) == HubInboundOutcome.RETRY_LATER) {
                        deferred[key] = item
                        // Eviction leaves the delivery unacknowledged for replay from the Hub.
                        if (deferred.size > 128) deferred.remove(deferred.keys.first())
                    } else {
                        deferred.remove(key)
                    }
                }
            }
            scope.launch(ioDispatcher) {
                hubRelay.acks.collect { event -> runCatching { onHubAck(event) } }
            }
            scope.launch(ioDispatcher) {
                hubRelay.typing.collect { typing ->
                    runCatching {
                        if (!hubBridge.isSenderAllowed(typing.from)) return@runCatching
                        handleDirectFrame(
                            MessageWireFrame.TypingFrame(
                                conversationId = typing.conversationId.ifBlank { typing.from },
                                memberId = typing.from,
                                memberName = peerNameResolver(typing.from) ?: typing.from,
                                isTyping = true,
                                timestampMs = timeSource.nowMs(),
                            ),
                            typing.from,
                            vetSender = false,
                        )
                    }
                }
            }
        }
        // Join requests the hub has not decided yet: ask again now and then (a repeat of a pending request answers
        // PENDING until an admin decides, then JOINED or REJECTED).
        if (enterpriseDirectoryClient != null && enterpriseTrustStore != null) {
            scope.launch(ioDispatcher) {
                while (true) {
                    delay(PENDING_JOIN_POLL_MS)
                    if (enterpriseTrustStore.pendingJoins.value.isNotEmpty()) {
                        runCatching { refreshPendingEnterpriseJoins() }
                    }
                }
            }
        }

        // Stamp the on-disk path of every finished attachment onto its row. Live progress is
        // in-memory only, so without this a restart strips the received file off the row and every
        // photo, clip and voice note in history falls back to an undecodable placeholder — the
        // attachment is on disk, but nothing remembers where.
        scope.launch(ioDispatcher) {
            // Coroutine-confined, so no synchronisation: one entry per (transfer, path) actually
            // written. Progress emits many times a second and the DAO write is a no-op after the
            // first, but a suspending DB round-trip per tick is not.
            val stamped = HashSet<String>()
            pacedAttachmentProgress.collect { byTransfer ->
                byTransfer.forEach { (transferId, live) ->
                    if (live.status != FlashFileTransferStatus.Downloaded) return@forEach
                    val path = live.localPath?.ifBlank { null } ?: return@forEach
                    if ("$transferId|$path" in stamped) return@forEach
                    // A failed write leaves the row unstamped — the placeholder outcome it already
                    // had — and must not cancel the collector for every later transfer.
                    val written = runCatching {
                        val changed = messageDao.updateAttachmentPath(transferId, path)
                        val groupMsgId = transferToGroupMessage[transferId]
                        if (groupMsgId != null) {
                            messageDao.updateAttachmentPath(groupMsgId, path)
                        }
                        // 0 rows changed is ambiguous: the row may already hold this path, or may not
                        // exist yet (a completion that raced its own ingestion). Only the first is
                        // done, so only the first may be cached — otherwise that transfer would
                        // never be stamped at all.
                        changed > 0 || messageDao.existsAttachment(transferId) || (groupMsgId != null && messageDao.existsAttachment(groupMsgId))
                    }.getOrDefault(false)
                    if (written) stamped.add("$transferId|$path")
                }
            }
        }

        // Plan A3 §3.6: Announcement hints pushed over WebSocket
        effectiveAnnouncementEvents?.let { events ->
            scope.launch(ioDispatcher) {
                events.collect {
                    runCatching { refreshHubAnnouncements() }
                }
            }
        }

        // ERROR-411: a hint reaches only a live session, so every (re)connect fetches what was posted meanwhile.
        hubRelay?.connected?.let { connected ->
            scope.launch(ioDispatcher) {
                connected.distinctUntilChanged().collect { up ->
                    if (up) runCatching { refreshHubAnnouncements() }
                }
            }
        }

        // Plan A3 §6.11: Unenrol or credentials wiped clears stored announcements
        enterpriseTrustStore?.let { trust ->
            scope.launch(ioDispatcher) {
                trust.credentials.collect { creds ->
                    if (creds == null) {
                        hubAnnouncementDao?.clearAll()
                    }
                }
            }
        }
    }

    override fun openConversation(conversationId: String) {
        openConversation(conversationId, null)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override fun openConversation(conversationId: String, targetMessageId: String?) {
        // ERROR-087: leave the previous chat properly first, so what it displayed is acknowledged even when its
        // collector was cancelled before it got to write the cursor.
        endOpenConversation()
        activeConversationId = conversationId

        // ERROR-034: clear the previous thread *before* the new collector runs. The combine below
        // emits asynchronously (Room + IO dispatcher), so without this reset the outgoing thread's
        // header, messages and draft stay on screen under the incoming thread's route — open B
        // straight after A and you read A's name, avatar and messages for a frame or three.
        //
        // The header is pre-seeded with the same title derivation the combine performs, so what is
        // shown is correct from the first frame rather than blank-then-correct. Only the message
        // list starts empty, which is the one thing we genuinely do not know yet.
        //
        // Group Phase A: a group is NOT a peer id — `peerNameResolver(groupId)` is always null and
        // the raw UUID won. The seed cannot read Room synchronously (openConversation runs on the
        // main thread, and a runBlocking read also starved the shared test executor), so a group
        // name stamped in [groupTitleCache] seeds a correct group header instantly; anything else
        // seeds the neutral derivation and the combine stamps DB truth on its first emission.
        val cachedGroupTitle = groupTitleCache[conversationId]
        if (cachedGroupTitle != null) {
            _conversationState.value = FlashConversationUiState(
                header = FlashChatHeaderUiState(
                    title = cachedGroupTitle,
                    avatarInitials = computeInitials(cachedGroupTitle),
                    isGroup = true,
                    showCallActions = true,
                ),
                messages = emptyList(),
                stateVersion = ++conversationStateVersion,
            )
        } else {
            val seedTitle = directTitleCache[conversationId] ?: UNKNOWN_DEVICE_TITLE
            val isColleaguePeer = !isTrustedPeer(conversationId) &&
                (orgPeerResolver?.isKnownColleague(conversationId) == true || effectiveIsOrgPeer(conversationId))
            val orgName = if (isColleaguePeer) enterpriseTrustStore?.getCredentials()?.hubName else null
            _conversationState.value = FlashConversationUiState(
                header = FlashChatHeaderUiState(
                    title = seedTitle,
                    avatarInitials = computeInitials(seedTitle),
                    isEncrypted = isChannelEncrypted(conversationId),
                    isColleague = isColleaguePeer,
                    orgName = orgName,
                ),
                messages = emptyList(),
                stateVersion = ++conversationStateVersion,
            )
        }

        // Track the newest message id we've already marked read so an unchanged head does not
        // rewrite the cursor (and needlessly re-emit the chat list) on every recomposition, plus
        // the newest INBOUND id we've already acked so we don't re-send the same read receipt.
        // Both live in [readState] (not in locals of the collector) so closing the chat can finish
        // an acknowledgement the cancelled collector never reached (ERROR-087).
        val readState = OpenConversationReadState(conversationId)
        activeReadState = readState

        activeConversationJob = scope.launch(ioDispatcher) {
            if (isV2Group(conversationId)) {
                signedGroups?.upgradeGroupSecret(conversationId)?.let { rot ->
                    broadcastRotation(conversationId, rot)
                }
            }
            if (conversationDao.get(conversationId)?.isGroup != true && isKnownGroupId(conversationId)) {
                // ERROR-1103 (B): opened from the Hub tab after the chat was deleted (or damaged): rebuild it as a group
                // so the header, composer and sends treat it as one.
                val now = timeSource.nowMs()
                runInTransaction { groupConversationRowInTransaction(conversationId, now) }
            }
            val isGroupConversation = conversationDao.get(conversationId)?.isGroup == true
            readState.isGroup = isGroupConversation
            if (isGroupConversation) {
                // Names for the sender's "who has the file" list. A separate collector: the list is repainted every
                // second while a file moves, so a name that arrives a moment late shows up on the next repaint.
                launch {
                    groupMemberDao?.observeMembers(conversationId)?.collect { roster ->
                        openGroupMemberNames = roster.associate { it.deviceId to it.displayName }
                        if (isGroupLinkedToHub(conversationId)) {
                            evaluateHubGroupE2ee(conversationId)
                        }
                    }
                }
            }
            val deliveryCountsFlow = if (isGroupConversation) {
                (groupDeliveryDao?.observeDeliveryCounts(conversationId, localDeviceId) ?: flowOf(emptyList()))
                    .throttleLatest(100L)
            } else {
                flowOf(emptyList())
            }
            val initialLimit = if (targetMessageId != null) {
                val count = messageDao.countNewerThan(conversationId, targetMessageId)
                if (count > 0) maxOf(100, count + 20) else 100
            } else {
                100
            }
            val pagingState = OpenConversationPagingState(
                conversationId = conversationId,
                initialLimit = initialLimit,
            )
            activePagingState = pagingState

            val messagesFlow = pagingState.state
                .map { it.requestedLimit }
                .distinctUntilChanged()
                .flatMapLatest { limit ->
                    messageDao.observeConversationPaged(conversationId, limit)
                        .map { entities -> limit to entities }
                }
                .onEach { (observedLimit, entities) ->
                    pagingState.onPageObserved(limit = observedLimit, count = entities.size)
                }
                .map { (_, entities) -> entities }

            val projector = IncrementalConversationProjector(
                localDeviceId = localDeviceId,
                computeInitials = ::computeInitials,
                formatTime = ::formatTime,
                mapStatus = ::mapStatus,
                applyCallEvent = ::applyCallEvent,
                resolveAttachmentProgress = ::resolveAttachmentProgress,
                applyAttachmentWithLive = ::applyAttachmentWithLive,
                decodeReactions = { rows ->
                    rows.map { row ->
                        FlashReaction(
                            emoji = row.emoji,
                            count = row.count,
                            isSelfReacted = row.selfReacted,
                            reactorIds = decodeReactorIds(row.reactorIdsJson),
                        )
                    }
                },
                memberNameOf = { id -> openGroupMemberNames[id] ?: peerNameResolver(id) },
            )

            // Stage 1: structural base projection runs ONLY when the Room messages window changes.
            val baseMessagesFlow = messagesFlow.map { entities ->
                projector.projectBase(entitiesNewestFirst = entities, nowMs = timeSource.nowMs())
            }

            // ADR-227: the hardware-radio delivery note for a message in this chat. The engine publishes one per sent
            // message (transmitted, acknowledged, refused), and the bubble renders it as a second status line.
            val radioNotesFlow = radioBridge?.notes
                ?: flowOf(emptyMap<String, com.transfer.flash.core.messaging.radio.RadioDeliveryNote>())

            // Stage 2 (5 flows): fast-moving overlays (progress, reactions, delivery counts, radio notes)
            // update only affected message rows, preserving object identity (===) for unchanged rows.
            val projectedMessagesFlow = combine(
                baseMessagesFlow,
                pacedAttachmentProgress,
                reactionDao.observeForConversation(conversationId).throttleLatest(100L),
                deliveryCountsFlow,
                radioNotesFlow,
            ) { base, progressByTransfer, reactionRows, deliveryCounts, radioNotes ->
                projector.applyOverlays(
                    base = base,
                    progressByTransfer = progressByTransfer,
                    reactionRows = reactionRows,
                    deliveryCounts = if (isGroupConversation) deliveryCounts else emptyList(),
                    radioNotes = radioNotes,
                )
            }

            // Stage 3: join persisted draft and device-local pins outside row projection so draft/pin
            // emissions never re-map or allocate any message rows.
            val contentFlow = combine(
                projectedMessagesFlow,
                draftDao.observeDraft(conversationId),
                messagePinDao?.observePinnedIds(conversationId) ?: flowOf(emptyList()),
            ) { projected, draftEntity, pinnedIds ->
                ConversationContent(
                    messages = projected.messages,
                    draftText = draftEntity?.text.orEmpty(),
                    pinnedMessageIds = pinnedIds,
                    newestMessageId = projected.newestMessageId,
                    newestInboundId = projected.newestInboundId,
                )
            }

            // The roster is read inside the combine below, so a change to the member table (an owner removal, a leave, an
            // add from another device) has to re-run it, or an open members sheet keeps showing the old members.
            val rawRosterFlow = if (isGroupConversation) {
                groupMemberDao?.observeMembers(conversationId) ?: flowOf(emptyList())
            } else {
                flowOf(emptyList())
            }
            // The call-route inputs ride the roster slot too (the outer combine is at its typed limit): a relay-only
            // toggle or a new hub ICE config re-runs the header so its call buttons match what a tap would do.
            val rosterFlow = combine(rawRosterFlow, conversationRefreshTrigger, callRouteInputs) { roster, _, _ -> roster }
            // UI-052: how many catch-up messages have arrived, for the banner; nothing for a direct chat.
            val rawSyncFlow = if (isGroupConversation) {
                groupSyncActivity.map { all -> all[conversationId]?.let { SyncBanner(it.received, it.expected) } }.distinctUntilChanged()
            } else {
                flowOf(null)
            }
            // The catch-up banner and the hub notice share one slot of the outer combine (it is at its typed limit).
            val syncFlow = combine(rawSyncFlow, hubNoticeInputs) { sync, hub -> SyncAndHub(sync, hub) }
            // Outer combine (5 flows): join live presence, typing, roster and catch-up changes onto the header (#11).
            combine(
                contentFlow,
                displayedPresence,
                typingFlow,
                rosterFlow,
                syncFlow,
            ) { content, peers, typingByConversation, _, syncAndHub ->
                val syncBanner = syncAndHub.sync
                // Group Phase A: a group thread derives its header from the member roster, not
                // from a peer-name lookup (a groupId is not a device id — the UUID used to win).
                val conversationEntity = conversationDao.get(conversationId)
                if (conversationEntity?.isGroup == true) {
                    val members = groupMemberDao?.activeMembers(conversationId).orEmpty()
                    val selfMembership = selfMembershipOf(groupMemberDao?.member(conversationId, localDeviceId))
                    val memberIds = members.mapTo(HashSet()) { it.deviceId }
                    val otherMembers = members.filter { it.deviceId != localDeviceId }
                    val lanReachable = rawLanReachableSnapshot()
                    val onlineMembers = otherMembers.count { it.deviceId in peers.online || it.deviceId in peers.hubOnline }
                    val onlineMemberIds = otherMembers.filter { it.deviceId in peers.online || it.deviceId in peers.hubOnline }.mapTo(HashSet()) { it.deviceId }
                    val anyLanOnline = otherMembers.any { it.deviceId in peers.online }
                    val anyLanConnecting = otherMembers.any { it.deviceId in peers.connecting }
                    val anyLanReachable = otherMembers.any { it.deviceId in peers.reachable || it.deviceId in lanReachable }
                    val activeTypingMembers = typingStates[conversationId]?.toMap().orEmpty()
                    val activeTypingNames = if (onlineMembers > 0) {
                        activeTypingMembers.filter { (memberId, _) ->
                            memberId in onlineMemberIds
                        }.values.toList()
                    } else {
                        emptyList()
                    }
                    val title = conversationEntity.title.ifBlank { conversationId }
                    val ownerName = ownerDisplayName(conversationId, conversationEntity)
                    val selfMember = members.firstOrNull { it.deviceId == localDeviceId }
                    val isOwner = conversationEntity.groupCreatedBy == localDeviceId
                    val isMemberActive = selfMembership == FlashSelfMembership.Active
                    val isAdmin = isOwner || (isMemberActive && selfMember?.role == "admin")
                    val isV2 = conversationEntity.groupProto == GroupPolicy.V2_PROTOCOL
                    val currentSettings = if (isV2) signedGroups?.currentSettings(conversationId) ?: GroupSettings.defaults(conversationId) else null
                    val canShare = isMemberActive && if (isHubRosterGroup(conversationId)) {
                        isAdmin
                    } else {
                        isV2 && (isOwner || isAdmin || currentSettings?.inviteSharers == GroupSettings.SHARERS_ALL)
                    }
                    val canAdd = isMemberActive && !isHubRosterGroup(conversationId) && (!isV2 || isOwner || isAdmin || currentSettings?.membersMayAdd == true)
                    val pendingReqs = if (isV2 && (isOwner || isAdmin)) getPendingJoinRequests(conversationId) else emptyList()
                    val localPrefs = if (isV2) getGroupLocalPreferences(conversationId) else null
                    // ADR-100: the join card shows while this member has not chosen how much history to load.
                    val historyPending = isMemberActive && groupHistoryDao?.state(conversationId)?.cardState == HISTORY_PENDING
                    val historyCeiling = currentSettings?.historyCeiling ?: historyCeilingOf(conversationId)
                    val rosterForAdmin = (groupMemberDao?.allMembers(conversationId).orEmpty())
                        .map { GroupAdminPolicy.Member(it.deviceId, it.role, it.isActive) }
                    val canChangeCeiling = isV2 && isMemberActive &&
                        GroupAdminPolicy.canChangeHistoryCeiling(localDeviceId, conversationEntity.groupCreatedBy, rosterForAdmin)
                    FlashConversationUiState(
                        header = FlashChatHeaderUiState(
                            title = title,
                            avatarInitials = computeInitials(title),
                            presence = when {
                                anyLanOnline -> FlashPeerPresence.Online
                                anyLanConnecting -> FlashPeerPresence.Connecting
                                anyLanReachable -> FlashPeerPresence.Reachable
                                onlineMembers > 0 -> FlashPeerPresence.Online
                                else -> FlashPeerPresence.Offline
                            },
                            // Group members share our LAN/WS mesh when any of them is online.
                            // Avoid sticking on Relay while locally discovered/connecting on LAN (H-IF-27).
                            transport = when {
                                anyLanOnline -> FlashNetworkTransport.Lan
                                anyLanConnecting || anyLanReachable -> FlashNetworkTransport.Unknown
                                onlineMembers > 0 -> FlashNetworkTransport.Relay
                                else -> FlashNetworkTransport.Unknown
                            },
                            isGroup = true,
                            memberInitials = members.take(4).map { computeInitials(it.displayName) },
                            memberCount = members.size,
                            onlineCount = onlineMembers,
                            typingMemberNames = activeTypingNames,
                            // Group voice & video calls supported via multi-leg full-mesh CallCoordinator; a device that
                            // left or was removed is out of the calls too. The relay-only switch with no TURN
                            // server forbids every path, so the button would be a dead tap.
                            showCallActions = groupCallActionsVisible(
                                selfMembership = selfMembership,
                                forbiddenByRelayOnly = callsForbiddenByRelayOnly(),
                            ),
                        ),
                        messages = content.messages,
                        draftText = content.draftText,
                        pinnedMessageIds = content.pinnedMessageIds,
                        members = disambiguatedMemberNames(members).let { disambiguated ->
                            members.map { member ->
                                member.toMemberUi(
                                    isOnline = member.deviceId in peers.online || member.deviceId in peers.hubOnline,
                                    introducedBy = introducedByOf(member, ownerName),
                                    disambiguatedName = disambiguated[member.deviceId],
                                )
                            }
                        },
                        canRemoveMembers = isMemberActive && isV2 && (isOwner || isAdmin),
                        canAddMembers = canAdd,
                        isGroupOwner = isMemberActive && isOwner,
                        isGroupAdmin = isAdmin,
                        canPromoteAdmin = isMemberActive && isV2 && isOwner,
                        canContinueInNewGroup = isMemberActive && !isOwner,
                        selfMembership = selfMembership,
                        groupSync = syncBanner?.let { FlashGroupSyncUi(receivedCount = it.received, expectedCount = it.expected) },
                        groupHistory = if (historyPending) FlashGroupHistoryUi(ceiling = historyCeiling) else null,
                        canChangeHistoryCeiling = canChangeCeiling,
                        canShareInvite = canShare,
                        isGroupV2 = isV2,
                        pendingJoinRequests = pendingReqs,
                        groupSettings = currentSettings,
                        groupLocalPreferences = localPrefs,
                        hubNotice = hubNoticeFor(conversationId, true, false, syncAndHub.hub),
                    ) to Pair(content.newestMessageId, content.newestInboundId)
                } else {
                    directHeaderState(
                        content,
                        peers,
                        typingByConversation,
                        conversationId,
                        radioPolicyNow.value[conversationId]
                            ?: FlashRadioPolicy.fromStorage(conversationEntity?.radioPolicy),
                        conversationEntity?.title,
                    )
                        .copy(hubNotice = hubNoticeFor(conversationId, false, conversationId in peers.online, syncAndHub.hub))
                        .let { it to Pair(content.newestMessageId, content.newestInboundId) }
                }
            }.collectLatest { (state, cursors) ->
                val (newestMessageId, newestInboundId) = cursors
                _conversationState.value = state.copy(stateVersion = ++conversationStateVersion)
                // Record what is now on screen BEFORE the suspending writes: collectLatest or a close can cancel
                // this block between the render and the cursor write, and a message the user was shown must not
                // stay unread because of that (ERROR-087).
                readState.shownNewestMessageId = newestMessageId
                readState.shownNewestInboundId = newestInboundId
                acknowledgeShown(readState)
            }
        }
    }

    /**
     * Message Info (UI-051). Only a message this device wrote in a group has recipient rows; anything else is null.
     * The mapping lives in [buildGroupMessageInfo]; this only gathers its inputs and keeps them live, so a receipt or
     * a read cursor that arrives while the sheet is open moves the recipient to its new section.
     */
    override fun observeMessageInfo(messageId: String): Flow<FlashMessageInfoUi?> = flow {
        val message = messageDao.getByLocalId(messageId)
        val deliveries = groupDeliveryDao
        val members = groupMemberDao
        if (message == null || message.senderId != localDeviceId || message.deletedAt != null ||
            deliveries == null || members == null ||
            conversationDao.get(message.conversationId)?.isGroup != true
        ) {
            emit(null)
            return@flow
        }
        val preview = if (message.attachmentTransferId != null) message.attachmentLabel() else message.text
        emitAll(
            combine(
                deliveries.observeForMessage(messageId),
                members.observeMembers(message.conversationId),
                readCursorDao?.observeCursors(message.conversationId) ?: flowOf(emptyList()),
            ) { rows, roster, cursors ->
                buildGroupMessageInfo(
                    messageId = messageId,
                    preview = preview,
                    sentAt = message.sentAt,
                    deliveries = rows,
                    members = roster,
                    cursors = cursors,
                    formatTime = ::formatTime,
                    initialsOf = ::computeInitials,
                )
            },
        )
    }

    /**
     * This device was renamed: what it sends from now on is stamped with [newName], and so are the groups it
     * creates. Messages already sent keep the name they carried. The device's own row in every LEGACY group is
     * rewritten too; a v2 row is left alone (`updateMemberDisplayName` skips it) because its name is the
     * owner-signed label, which only the owner can re-issue.
     */
    public override suspend fun updateLocalDisplayName(newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty() || trimmed == localDisplayName) return
        localDisplayName = trimmed
        signedGroups?.updateLocalDisplayName(trimmed)
        groupMemberDao?.updateMemberDisplayName(localDeviceId, trimmed)
    }

    /**
     * Tells every other active member of [groupId] that this device has read up to [upToMessageId]. One frame per
     * member because the wire has no broadcast: each connection carries its own. Runs to completion even if the
     * state collector is cancelled by a newer emission (`collectLatest`); the caller has already recorded this id
     * as sent, so a cut-off fan-out would not be retried until the next inbound message or a re-open.
     * Nothing is sent once this device is no longer a member. Best effort and not durable, like the 1:1 receipt:
     * a member that is offline now hears it the next time this conversation is opened.
     */
    private suspend fun sendGroupRead(groupId: String, upToMessageId: String) {
        val members = groupMemberDao ?: return
        val sink = groupTransportSink ?: return
        if (isRemovedHere(members, groupId)) return
        withContext(NonCancellable) {
            val readAt = timeSource.nowMs()
            members.activeMembers(groupId).filter { it.deviceId != localDeviceId }.forEach { target ->
                sink.send(
                    target.deviceId,
                    GroupWireFrame.Read(groupId = groupId, from = localDeviceId, upToMessageId = upToMessageId, readAt = readAt),
                )
            }
        }
    }

    /**
     * Records that [reader] has read [groupId] up to [upToMessageId], then flips this device's own sent messages to
     * READ as far as EVERY active remote member has read. A cursor is stored per member, so the group tick can
     * only move when the slowest member catches up; a member that never sent a `Read` holds it back.
     *
     * The named message must be one this device holds for that group: its `sentAt` is what orders the cursor,
     * and a name this device cannot resolve (not synced here yet) moves nothing rather than guessing.
     */
    private suspend fun onGroupRead(members: GroupMemberDao, groupId: String, reader: String, upToMessageId: String) {
        val cursors = readCursorDao ?: return
        val target = messageDao.getByLocalId(upToMessageId)?.takeIf { it.conversationId == groupId } ?: return
        cursors.advanceFurthest(groupId, reader, upToMessageId, target.sentAt)
        val remote = members.activeMembers(groupId).filter { it.deviceId != localDeviceId }
        if (remote.isEmpty()) return
        // The slowest active member decides. Removed members are not in `remote`, so a stale cursor from one
        // cannot hold the tick back, and a missing cursor (never read) holds it at its current value.
        val slowest = remote.map { cursors.get(groupId, it.deviceId) ?: return }
            .minWithOrNull(compareBy({ it.upToSentAt }, { it.upToMessageId })) ?: return
        messageDao.markReadUpTo(groupId, localDeviceId, slowest.upToMessageId)
    }

    /**
     * ADR-353: the one place a direct chat's title is chosen. A resolver answer wins; otherwise the stored title (kept
     * across revoke/unpair); a raw device id is never shown, and a peer with no known name reads "Unknown device".
     */
    private fun directChatTitle(
        conversationId: String,
        storedTitle: String?,
        resolvedName: String?,
    ): String {
        val resolved = resolvedName?.let(HubNames::clean)?.takeIf { it != conversationId }
        if (resolved != null) return resolved
        val stored = storedTitle?.let(HubNames::clean)?.takeIf { it != conversationId }
        return stored ?: UNKNOWN_DEVICE_TITLE
    }

    /**
     * The direct-chat header derivation, byte-identical to the pre-group combine body (group
     * Phase A only branched it out). conversationId is the peer's device id; show the friendly
     * name, not the UUID.
     */
    private suspend fun directHeaderState(
        content: ConversationContent,
        peers: PresenceSnapshot,
        typingByConversation: Map<String, List<String>>,
        conversationId: String,
        radioPolicy: FlashRadioPolicy,
        storedTitle: String?,
    ): FlashConversationUiState {
        val title = directChatTitle(conversationId, storedTitle, peerNameResolver(conversationId))
        directTitleCache[conversationId] = title
        // A chat set to NEVER must not advertise a radio route it will refuse to use. This changes
        // presentation only; it does not affect the global radio pairing state or inbound frames.
        val effectivePeers = if (radioPolicy == FlashRadioPolicy.NEVER) {
            peers.copy(radioOnly = peers.radioOnly - conversationId)
        } else {
            peers
        }
        val link = directLinkUi(conversationId, effectivePeers, typingByConversation[conversationId].orEmpty())
        val isColleaguePeer = !isTrustedPeer(conversationId) &&
            (orgPeerResolver?.isKnownColleague(conversationId) == true || effectiveIsOrgPeer(conversationId))
        val orgName = if (isColleaguePeer) enterpriseTrustStore?.getCredentials()?.hubName else null
        // A live hub session is not needed for a hub file: a sealed ticket can wait in the
        // recipient's mailbox. Only call a conversation radio-only for attachments when that
        // dedicated file route is unavailable too.
        val radioOnlyForAttachments = link.presence == FlashPeerPresence.RadioOnly &&
            hubFileRoute(conversationId) != HubFileRoute.READY
        val canShowCallActions = directCallActionsVisible(
            transport = link.transport,
            isColleaguePeer = isColleaguePeer,
            offLanCallSupported = offLanCallSupported(),
            forbiddenByRelayOnly = callsForbiddenByRelayOnly(),
        )
        return FlashConversationUiState(
            header = FlashChatHeaderUiState(
                title = title,
                avatarInitials = computeInitials(title),
                presence = link.presence,
                transport = link.transport,
                typingMemberNames = link.typingNames,
                isEncrypted = isChannelEncrypted(conversationId),
                showCallActions = canShowCallActions,
                isColleague = isColleaguePeer,
                orgName = orgName,
            ),
            messages = content.messages,
            radioPolicy = radioPolicy,
            radioOnlyForAttachments = radioOnlyForAttachments,
            // Restore any unsent composer text (#9); blank when there is no saved draft.
            draftText = content.draftText,
            pinnedMessageIds = content.pinnedMessageIds,
        )
    }

    /** Intermediate holder for the content combine so the presence/typing combine stays ≤ 5 flows. */
    private data class ConversationContent(
        val messages: List<FlashMessageUi>,
        val draftText: String,
        val pinnedMessageIds: List<String>,
        val newestMessageId: String?,
        val newestInboundId: String?,
    )

    override fun closeConversation() {
        val closing = activeConversationJob
        endOpenConversation()
        activeConversationId = null
        activePagingState = null
        _conversationState.value = EMPTY_CONVERSATION
        // A cancelled collector can still deliver one last emission into the state it was writing;
        // without a second clear the whole (possibly huge) thread stays referenced (O02-02). Only
        // clear again when no new chat was opened meanwhile, so a fast reopen is not emptied.
        if (closing != null) {
            scope.launch(ioDispatcher) {
                closing.join()
                if (activeConversationId == null) _conversationState.value = EMPTY_CONVERSATION
            }
        }
    }

    override fun loadMoreHistory(conversationId: String, count: Int) {
        if (count <= 0) return
        if (activeConversationId == conversationId) {
            activePagingState?.takeIf { it.conversationId == conversationId }?.tryRequestMore(count)
        }
    }

    /**
     * ERROR-087: the read bookkeeping of ONE open chat. The collector in [openConversation] publishes a state to the
     * screen first and acknowledges it (read cursor, read receipt) second, and `collectLatest` or a close can cancel it
     * between the two. The newest ids the screen showed are therefore recorded before the writes, and
     * [endOpenConversation] writes whatever is still outstanding when the chat is left.
     */
    private class OpenConversationReadState(val conversationId: String) {
        @Volatile var isGroup: Boolean = false
        @Volatile var shownNewestMessageId: String? = null
        @Volatile var shownNewestInboundId: String? = null
        @Volatile var markedReadId: String? = null
        @Volatile var ackedInboundId: String? = null

        fun hasOutstandingAcknowledgement(): Boolean = shownNewestMessageId.let { it != null && it != markedReadId }
    }

    /**
     * Writes the read cursor up to the newest message the screen showed, then tells the author (a `Read` receipt, or
     * a `Read` frame per active member in a group). Idempotent: an unchanged head writes nothing, so it is safe to
     * call from every emission and again from the close flush.
     */
    private suspend fun acknowledgeShown(read: OpenConversationReadState) {
        val newestMessageId = read.shownNewestMessageId ?: return
        if (newestMessageId == read.markedReadId) return
        conversationDao.updateLastReadCursor(read.conversationId, newestMessageId)
        read.markedReadId = newestMessageId
        // Tell the peer we've read up to its newest message so its sent bubbles flip
        // Delivered → Read (C6.3). Only fires when the peer has actually sent us
        // something (never for our own outbound head) and never re-acks the same id.
        // Routed to the peer (conversationId is its device id); memberId is our id, which
        // the peer uses to locate its thread for us. Idempotent via `markReadUpTo`.
        val newestInboundId = read.shownNewestInboundId
        if (newestInboundId != null && newestInboundId != read.ackedInboundId) {
            read.ackedInboundId = newestInboundId
            if (read.isGroup) {
                // A group id is not a device, so the direct receipt below had no one to reach. Each
                // active member gets its own `Read` frame and keeps this device's cursor.
                sendGroupRead(read.conversationId, newestInboundId)
            } else {
                transportSink?.send(
                    read.conversationId,
                    MessageWireFrame.ReadReceipt(
                        conversationId = read.conversationId,
                        memberId = localDeviceId,
                        upToMessageId = newestInboundId,
                        readAt = timeSource.nowMs(),
                    ),
                )
            }
        }
    }

    /**
     * Stops the open chat's collector and, off the caller's thread, acknowledges anything it displayed but had not yet
     * marked read. Called by [closeConversation] and by [openConversation] (opening B straight after A leaves A).
     */
    private fun endOpenConversation() {
        activeConversationJob?.cancel()
        activeConversationJob = null
        activePagingState = null
        val read = activeReadState
        activeReadState = null
        if (read != null && read.hasOutstandingAcknowledgement()) {
            scope.launch(ioDispatcher) { acknowledgeShown(read) }
        }
    }

    override suspend fun createGroupForInvite(name: String): FlashResult<String> =
        withContext(ioDispatcher) {
            val signed = signedGroups
                ?: return@withContext FlashResult.Failure(FlashError.Unknown("Signed groups are unavailable on this device"))
            val secretStore = groupSecretStore
                ?: return@withContext FlashResult.Failure(FlashError.Unknown("Group secret store is unavailable"))
            val groupName = GroupPolicy.normalizedName(name)
                ?: return@withContext FlashResult.Failure(FlashError.Unknown("Group name must be 1-${GroupPolicy.MAX_GROUP_NAME_LENGTH} characters"))
            if (!GroupPolicy.validMemberIds(listOf(localDeviceId), localDeviceId, GroupPolicy.MAX_MEMBERS_V2, minMembers = 1)) {
                return@withContext FlashResult.Failure(FlashError.Unknown("Invalid group membership"))
            }
            val created = signed.create(groupName, emptyMap()) { localDisplayName }
            val rot = signed.upgradeGroupSecret(created.groupId)
            if (rot == null && secretStore.current(created.groupId) == null) {
                val now = timeSource.nowMs()
                val secret = GroupSecret.generate()
                secretStore.put(
                    StoredGroupSecret(
                        groupId = created.groupId,
                        epoch = 1L,
                        secret = secret,
                        source = GroupSecretSource.CREATED,
                        receivedAtMs = now,
                    ),
                )
            }
            groupTitleCache[created.groupId] = groupName
            FlashLog.i("CHAT", "Group v2 created for invite: group=${created.groupId}")
            FlashResult.Success(created.groupId)
        }

    override suspend fun inviteFor(groupId: String): FlashResult<String> =
        withContext(ioDispatcher) {
            if (isHubRosterGroup(groupId)) return@withContext createHubGroupInvite(groupId)
            if (!isV2Group(groupId)) {
                return@withContext FlashResult.Failure(
                    FlashError.Unknown("Only groups made with the latest Flash version support invite links"),
                )
            }
            val crypto = groupCrypto
                ?: return@withContext FlashResult.Failure(FlashError.Unknown("Crypto identity unavailable"))
            val secretStore = groupSecretStore
                ?: return@withContext FlashResult.Failure(FlashError.Unknown("Group secret store unavailable"))
            val members = groupMemberDao
                ?: return@withContext FlashResult.Failure(FlashError.Unknown("Group storage unavailable"))
            val self = members.member(groupId, localDeviceId)?.takeIf { it.isActive }
                ?: return@withContext FlashResult.Failure(FlashError.Unknown("You are not an active group member"))
            val conv = conversationDao.get(groupId)
                ?: return@withContext FlashResult.Failure(FlashError.Unknown("Group not found"))
            val isOwner = conv.groupCreatedBy == localDeviceId || self.role == "owner"
            val isAdmin = isOwner || self.role == "admin"
            val settings = signedGroups?.currentSettings(groupId) ?: GroupSettings.defaults(groupId)
            if (settings.inviteSharers == GroupSettings.SHARERS_ADMINS && !isAdmin) {
                return@withContext FlashResult.Failure(
                    FlashError.Unknown("Only an admin can share invites for this group"),
                )
            }
            val signed = signedGroups
            var currentSecret = secretStore.current(groupId)
            if (signed != null && (currentSecret == null || groupRotationDao?.getLatestForGroup(groupId) == null)) {
                val rot = signed.upgradeGroupSecret(groupId)
                if (rot != null) {
                    broadcastRotation(groupId, rot)
                }
                currentSecret = secretStore.current(groupId)
            }
            if (currentSecret == null && groupRotationDao == null) {
                val newSecret = GroupSecret.generate()
                val record = StoredGroupSecret(
                    groupId = groupId,
                    epoch = 1L,
                    secret = newSecret,
                    source = GroupSecretSource.CREATED,
                    receivedAtMs = timeSource.nowMs(),
                )
                secretStore.put(record)
                currentSecret = record
            }
            if (currentSecret == null) {
                return@withContext FlashResult.Failure(
                    FlashError.Unknown("An admin needs to open this group on the new version first"),
                )
            }
            val now = timeSource.nowMs()
            val fpBytes = crypto.sha256(crypto.publicKey)
            val hints = localAddressHints().take(3)
            val invite = GroupInvite(
                version = 1,
                groupId = groupId,
                epoch = currentSecret.epoch,
                secret = currentSecret.secret,
                groupName = conv.title,
                inviterDeviceId = localDeviceId,
                inviterKeyFingerprint = fpBytes,
                addressHints = hints,
                issuedAtMs = now,
            )
            val encoded = GroupInviteCodec.encode(invite)
            FlashResult.Success(encoded)
        }

    private suspend fun createHubGroupInvite(groupId: String): FlashResult<String> {
        val client = enterpriseDirectoryClient
            ?: return FlashResult.Failure(FlashError.Unknown("Hub group invitations are unavailable."))
        val enrolled = enterpriseTrustStore?.getCredentials()
            ?: return FlashResult.Failure(FlashError.Unknown("Enroll in the Hub to invite someone."))
        return when (val result = client.createGroupJoinLink(enrolled.hubUrl, groupId)) {
            is FlashResult.Failure -> result
            is FlashResult.Success -> {
                val invite = InviteAppLink.hubGroupInvite(result.value.token)
                    ?: return FlashResult.Failure(FlashError.Unknown("The Hub returned an invalid group invite."))
                // The HTTPS wrapper lives at the authority's root (`https://host[:port]/invite/group#…`), also for a hub
                // under a base path such as `/o/acme` (plan M2 §6.2): `wrap` takes `host[:port]` only, so pass the
                // authority, never the base URL with its path (which `wrap` refuses, leaving a bare `flash://g/2/` link).
                val origin = HubUrlPolicy.baseUrl(enrolled.hubUrl)
                val sharedLink = origin.takeIf { it.startsWith("https://") }
                    ?.let(::extractAuthorityHost)
                    ?.let { InviteAppLink.wrap(it, invite) }
                FlashResult.Success(sharedLink ?: invite)
            }
        }
    }

    private suspend fun acceptHubGroupInvite(token: String, originHost: String? = null): FlashResult<String> {
        val client = enterpriseDirectoryClient
            ?: return FlashResult.Failure(FlashError.Unknown("Hub group invitations are unavailable."))
        val enrolled = enterpriseTrustStore?.getCredentials()
            ?: return FlashResult.Failure(FlashError.Unknown("Enroll in the organization that issued this link first."))
        if (originHost != null) {
            val enrolledHost = extractAuthorityHost(enrolled.hubUrl)
            val linkHost = normalizeDefaultHttpsPort(originHost)
            if (enrolledHost != null && !enrolledHost.equals(linkHost, ignoreCase = true)) {
                return FlashResult.Failure(
                    FlashError.Unknown("This invite belongs to a different Hub ($originHost)."),
                )
            }
        }
        val target = when (val result = client.resolveGroupJoinLink(enrolled.hubUrl, token)) {
            is FlashResult.Failure -> return result
            is FlashResult.Success -> result.value
        }
        if (enterpriseTrustStore.getCredentials() != enrolled) {
            return FlashResult.Failure(FlashError.Unknown("Your Hub enrollment changed. Reopen the invite to join."))
        }
        return when (val joined = joinEnterpriseGroup(target.groupId, target.name)) {
            is FlashResult.Failure -> joined
            is FlashResult.Success -> when (joined.value.status) {
                EnterpriseJoinStatus.JOINED, EnterpriseJoinStatus.PENDING -> FlashResult.Success(target.groupId)
                EnterpriseJoinStatus.REJECTED -> FlashResult.Failure(
                    FlashError.Unknown(joined.value.reason ?: "The Hub declined this join request."),
                )
            }
        }
    }

    override suspend fun acceptInvite(inviteUri: String): FlashResult<String> =
        withContext(ioDispatcher) {
            val trimmedUri = inviteUri.trim()
            val unwrapped = InviteAppLink.unwrapWithOrigin(trimmedUri)
            val hubToken = InviteAppLink.hubGroupJoinToken(trimmedUri)
            if (hubToken != null) {
                return@withContext acceptHubGroupInvite(hubToken, originHost = unwrapped?.originHost)
            }
            val invite = GroupInviteCodec.decode(inviteUri)
                ?: return@withContext FlashResult.Failure(FlashError.Unknown(GroupMembershipStatusText.INVALID_INVITE))
            val members = groupMemberDao
                ?: return@withContext FlashResult.Failure(FlashError.Unknown("Group storage unavailable"))
            val current = members.member(invite.groupId, localDeviceId)
            if (current?.isActive == true) {
                return@withContext FlashResult.Success(invite.groupId)
            }
            val now = timeSource.nowMs()
            val existingInvite = groupInviteDao?.getByGroupId(invite.groupId)
            val preservedState = if (existingInvite?.state == "PENDING_APPROVAL" || existingInvite?.state == "APPROVED") {
                existingInvite.state
            } else {
                "PENDING_CONTACT"
            }
            val groupName = invite.groupName.takeIf { it.isNotBlank() } ?: existingInvite?.groupName
            val hintsJson = encodeAddressHintsJson(invite.addressHints) ?: existingInvite?.addressHintsJson
            val inviteEntity = GroupInviteEntity(
                groupId = invite.groupId,
                inviterId = invite.inviterDeviceId,
                inviterFingerprint = invite.inviterFingerprintHex.uppercase(),
                acceptedAtMs = if (preservedState == existingInvite?.state) existingInvite.acceptedAtMs else now,
                state = preservedState,
                groupName = groupName,
                addressHintsJson = hintsJson,
            )
            groupInviteDao?.upsert(inviteEntity)
            acceptedInviteGroupIds.add(invite.groupId)
            pendingInviteHints[invite.groupId] = invite.addressHints
            pendingInviteGroupNames[invite.groupId] = groupName ?: invite.groupName
            hintsExhausted.remove(invite.groupId)
            groupSecretStore?.put(
                StoredGroupSecret(
                    groupId = invite.groupId,
                    epoch = invite.epoch,
                    secret = invite.secret,
                    source = GroupSecretSource.INVITE,
                    receivedAtMs = now,
                ),
            )
            // Pre-install inviter's key as a scoped vouch
            // The verdict is not an error to the joiner: a refusal means the id is already pinned under another key
            // (paired, or vouched by another group), the dial is then checked against THAT pin, and an impostor at a
            // hinted address is turned away by the TLS layer either way.
            val vouchVerdict = groupVouching?.vouch(invite.inviterDeviceId, invite.inviterFingerprintHex.uppercase(), invite.groupId)
            FlashLog.i("GROUP", "Inviter vouch: group=${invite.groupId} inviter=${invite.inviterDeviceId} verdict=$vouchVerdict")
            // Dial address hints in order (GM-4 task 3, GM-8 task 1)
            scope.launch(ioDispatcher) {
                dialHintsInOrder(invite.groupId, invite.inviterDeviceId, invite.addressHints)
            }
            // Probe all currently connected gs1 peers so both the inviter and any already-connected group member
            // can verify the secret immediately (L-IF-19).
            @Suppress("UNCHECKED_CAST")
            val flowOnline = (onlinePeerIds as? StateFlow<Set<String>>)?.value.orEmpty()
            val connectedPeers = currentConnectedPeers.toSet() + flowOnline
            if (connectedPeers.isNotEmpty()) {
                scope.launch(ioDispatcher) {
                    for (peerId in connectedPeers) {
                        triggerProofForPendingInvites(peerId)
                    }
                }
            }
            FlashLog.i("GROUP", "Invite accepted: group=${invite.groupId} inviter=${invite.inviterDeviceId} hints=${invite.addressHints.size} inviterOnline=${isPeerOnline(invite.inviterDeviceId)} connectedPeers=${connectedPeers.size}")
            FlashResult.Success(invite.groupId)
        }

    private suspend fun dialHintsInOrder(groupId: String, inviterId: String, allHints: List<String>) {
        // SEC-D10-03: an invite is text from another person; only addresses a local network can produce are dialed.
        val hints = allHints.filter { AddressHint.isDialable(it) }
        if (hints.size != allHints.size) FlashLog.w("GROUP", "Skipping ${allHints.size - hints.size} address hint(s) of $groupId that are not local-network addresses")
        if (hints.isEmpty()) {
            FlashLog.i("GROUP", "No address hints in invite for $groupId; waiting for discovery (M-03)")
            hintsExhausted.add(groupId)
            return
        }
        val dialKey = groupId to inviterId
        if (!hintDialsInFlight.add(dialKey)) {
            FlashLog.i("GROUP", "Hint dial already in flight for group=$groupId inviter=$inviterId")
            return
        }
        try {
            val deadline = timeSource.nowMs() + HINT_DIAL_TIMEOUT_MS
            for (hint in hints) {
                if (timeSource.nowMs() >= deadline) {
                    FlashLog.i("GROUP", "Hint dial deadline reached (30s) for $groupId; waiting for discovery (M-03)")
                    break
                }
                if (isPeerOnline(inviterId)) {
                    FlashLog.i("GROUP", "Session already established to inviter $inviterId in group $groupId")
                    triggerProofForPendingInvites(inviterId)
                    return
                }
                FlashLog.i("GROUP", "Dialing address hint $hint for inviter $inviterId in group $groupId")
                val success = if (onConnectPeerHint != null) {
                    onConnectPeerHint.invoke(inviterId, hint)
                } else if (onConnectPeerWithHints != null) {
                    onConnectPeerWithHints.invoke(inviterId, listOf(hint))
                    // Async hint dialers update onlinePeerIds out-of-band; wait briefly rather than racing synchronously.
                    withTimeoutOrNull(HINT_ASYNC_SETTLE_MS) {
                        @Suppress("UNCHECKED_CAST")
                        val flow = onlinePeerIds as? StateFlow<Set<String>>
                        while (!isPeerOnline(inviterId) && !(flow?.value?.contains(inviterId) ?: false)) {
                            delay(25L)
                        }
                        true
                    } == true
                } else {
                    false
                }
                if (success || isPeerOnline(inviterId)) {
                    FlashLog.i("GROUP", "Address hint $hint succeeded for inviter $inviterId in group $groupId")
                    triggerProofForPendingInvites(inviterId)
                    return
                }
            }
            if (onConnectPeerHint != null || onConnectPeerWithHints == null || timeSource.nowMs() >= deadline) {
                FlashLog.i("GROUP", "Hints exhausted for group $groupId; waiting for discovery (M-03)")
                hintsExhausted.add(groupId)
            } else {
                FlashLog.i("GROUP", "Async hint dial dispatched for group $groupId; waiting up to deadline for session")
            }
        } finally {
            hintDialsInFlight.remove(dialKey)
        }
    }

    override fun inviterDisplayName(deviceId: String): String? =
        peerNameResolver(deviceId)?.ifBlank { null }

    override suspend fun inviteStatusSentence(groupId: String): String? = withContext(ioDispatcher) {
        enterpriseTrustStore?.pendingJoins?.value?.get(groupId)?.let { name ->
            return@withContext GroupMembershipStatusText.waitingForAdmin(name)
        }
        val members = groupMemberDao
        if (members?.member(groupId, localDeviceId)?.isActive == true) {
            return@withContext "Joined"
        }
        val invite = groupInviteDao?.getByGroupId(groupId) ?: return@withContext null
        val groupName = conversationDao.get(groupId)?.title
            ?.takeIf { it.isNotBlank() }
            ?: pendingInviteGroupNames[groupId]
            ?: "the group"
        val now = timeSource.nowMs()
        val elapsedMs = now - invite.acceptedAtMs
        when (invite.state) {
            "PENDING_CONTACT" -> {
                if (elapsedMs >= HINT_DIAL_TIMEOUT_MS || hintsExhausted.contains(groupId)) {
                    GroupMembershipStatusText.waitingForMember(groupName)
                } else {
                    "Connecting to inviter…"
                }
            }
            "PENDING_APPROVAL" -> GroupMembershipStatusText.waitingForAdmin(groupName)
            "REFUSED" -> GroupMembershipStatusText.requestDeclined(groupName)
            "JOINED" -> "Joined"
            "ABANDONED" -> "Cancelled"
            "STALE" -> GroupMembershipStatusText.INVITE_REPLACED
            "INVALID" -> GroupMembershipStatusText.INVITE_NO_LONGER_VALID
            else -> null
        }
    }

    override suspend fun retryPendingInviteHints(): Unit = withContext(ioDispatcher) {
        val pending = groupInviteDao?.getByState("PENDING_CONTACT") ?: emptyList()
        for (invite in pending) {
            val hints = pendingInviteHints[invite.groupId] ?: emptyList()
            if (hints.isNotEmpty() && !isPeerOnline(invite.inviterId)) {
                hintsExhausted.remove(invite.groupId)
                scope.launch(ioDispatcher) {
                    dialHintsInOrder(invite.groupId, invite.inviterId, hints)
                }
            }
        }
    }

    public fun onNetworkChanged() {
        scope.launch(ioDispatcher) {
            retryPendingInviteHints()
        }
    }

    override suspend fun approveJoinRequest(groupId: String, subjectId: String): FlashResult<Unit> =
        withContext(ioDispatcher) {
            val signed = signedGroups
                ?: return@withContext FlashResult.Failure(FlashError.Unknown("Signed groups unavailable"))
            val members = groupMemberDao
                ?: return@withContext FlashResult.Failure(FlashError.Unknown("Group storage unavailable"))
            val self = members.member(groupId, localDeviceId)?.takeIf { it.isActive }
            val isOwner = conversationDao.get(groupId)?.groupCreatedBy == localDeviceId
            val isAdmin = isOwner || self?.role == "admin"
            if (!isAdmin) {
                return@withContext FlashResult.Failure(FlashError.Unknown("Only an admin can approve join requests"))
            }
            val active = members.activeMembers(groupId)
            val maxMembers = signedGroups?.currentSettings(groupId)?.maxMembers ?: GroupPolicy.MAX_MEMBERS_V2
            if (active.size >= maxMembers) {
                return@withContext FlashResult.Failure(FlashError.Unknown("Group is full"))
            }
            val req = groupJoinRequestDao?.getAllForGroup(groupId)?.firstOrNull {
                it.subjectId == subjectId && it.state == "PENDING"
            } ?: return@withContext FlashResult.Failure(FlashError.Unknown("Join request not found"))
            val keyBytes = GroupCanonical.decode(req.subjectKey)
                ?: return@withContext FlashResult.Failure(FlashError.Unknown("Invalid subject key"))
            val added = signed.addMembers(groupId, mapOf(subjectId to keyBytes)) { req.label }
                ?: return@withContext FlashResult.Failure(FlashError.Unknown("Failed to certify member"))
            val now = timeSource.nowMs()
            groupJoinRequestDao?.updateDecision(groupId, subjectId, req.subjectKey, "APPROVED", localDeviceId, now)
            touchConversationRefresh()
            // Send full bundle to subject. If the link is down right now this is lost; the subject asks again when it
            // reconnects (its request is answered with the roster) and the roster reconcile on session-up covers it too.
            val bundleSent = groupTransportSink?.send(subjectId, added.full)
            FlashLog.i("GROUP", "Join approved: group=$groupId subject=$subjectId bundleDelivered=$bundleSent")
            // Broadcast changed bundle to existing members
            active.forEach { member ->
                if (member.deviceId != localDeviceId && member.deviceId != subjectId) {
                    groupTransportSink?.send(member.deviceId, added.changed)
                }
            }
            val charter = signed.charterFor(groupId)
            val adminCert = signed.activeAdminCert(groupId, localDeviceId)
            // Send decision to subject and, when forwarded via a non-admin member, to the forwarder so it can
            // update its pending row and relay both decision + bundle if the admin has no direct link (L-IF-21).
            val decBytes = GroupCanonical.joinDecisionBytes(groupId, subjectId, true, "approved", localDeviceId, now)
            val decSig = GroupCanonical.encode(groupCrypto?.sign(decBytes) ?: ByteArray(0))
            val decision = GroupWireFrame.GsJoinDecision(
                groupId = groupId,
                from = localDeviceId,
                subjectId = subjectId,
                approved = true,
                reason = "approved",
                decidedBy = localDeviceId,
                decidedAtMs = now,
                signature = decSig,
                charter = charter,
                adminCert = adminCert,
            )
            groupTransportSink?.send(subjectId, decision)
            val forwarderId = req.viaPeerId?.takeIf { it != localDeviceId && it != subjectId }
            if (forwarderId != null) {
                groupTransportSink?.send(forwarderId, decision)
            }
            FlashResult.Success(Unit)
        }

    override suspend fun refuseJoinRequest(
        groupId: String,
        subjectId: String,
        reason: String,
    ): FlashResult<Unit> = withContext(ioDispatcher) {
        val members = groupMemberDao
            ?: return@withContext FlashResult.Failure(FlashError.Unknown("Group storage unavailable"))
        val self = members.member(groupId, localDeviceId)?.takeIf { it.isActive }
        val isOwner = conversationDao.get(groupId)?.groupCreatedBy == localDeviceId
        val isAdmin = isOwner || self?.role == "admin"
        if (!isAdmin) {
            return@withContext FlashResult.Failure(FlashError.Unknown("Only an admin can refuse join requests"))
        }
        val req = groupJoinRequestDao?.getAllForGroup(groupId)?.firstOrNull {
            it.subjectId == subjectId && it.state == "PENDING"
        } ?: return@withContext FlashResult.Failure(FlashError.Unknown("Join request not found"))
        val now = timeSource.nowMs()
        groupJoinRequestDao?.updateDecision(groupId, subjectId, req.subjectKey, "REFUSED", localDeviceId, now)
        touchConversationRefresh()
        val decBytes = GroupCanonical.joinDecisionBytes(groupId, subjectId, false, reason, localDeviceId, now)
        val decSig = GroupCanonical.encode(groupCrypto?.sign(decBytes) ?: ByteArray(0))
        val charter = signedGroups?.charterFor(groupId)
        val adminCert = signedGroups?.activeAdminCert(groupId, localDeviceId)
        val decision = GroupWireFrame.GsJoinDecision(
            groupId = groupId,
            from = localDeviceId,
            subjectId = subjectId,
            approved = false,
            reason = reason,
            decidedBy = localDeviceId,
            decidedAtMs = now,
            signature = decSig,
            charter = charter,
            adminCert = adminCert,
        )
        groupTransportSink?.send(subjectId, decision)
        val forwarderId = req.viaPeerId?.takeIf { it != localDeviceId && it != subjectId }
        if (forwarderId != null) {
            groupTransportSink?.send(forwarderId, decision)
        }
        FlashResult.Success(Unit)
    }

    override suspend fun getPendingJoinRequests(groupId: String): List<FlashGroupJoinRequestUi> =
        withContext(ioDispatcher) {
            val requests = groupJoinRequestDao?.getAllForGroup(groupId)?.filter { it.state == "PENDING" } ?: emptyList()
            val members = groupMemberDao
            val rotations = groupRotationDao?.getAllForGroup(groupId).orEmpty()
            requests.map { req ->
                val isRemoved = members?.member(groupId, req.subjectId)?.let { !it.isActive } == true ||
                    rotations.any { req.subjectId in it.toRotation().removedIds }
                val known = isTrustedPeer(req.subjectId)
                FlashGroupJoinRequestUi(
                    subjectId = req.subjectId,
                    subjectKey = req.subjectKey,
                    // A paired device is shown under the name this device gave it, not the one it asked for.
                    label = if (known) peerNameResolver(req.subjectId)?.ifBlank { null } ?: req.label else req.label,
                    requestedAtMs = req.requestedAtMs,
                    isPreviouslyRemoved = isRemoved,
                    isKnownDevice = known,
                )
            }
        }

    override suspend fun cancelPendingInvite(groupId: String): FlashResult<Unit> =
        withContext(ioDispatcher) {
            val invite = groupInviteDao?.getByGroupId(groupId)
            val hasHubPendingJoin = enterpriseTrustStore?.pendingJoins?.value?.containsKey(groupId) == true
            if (invite == null && !hasHubPendingJoin) {
                return@withContext FlashResult.Failure(FlashError.Unknown("No invite found for group"))
            }
            if (hasHubPendingJoin) {
                enterpriseTrustStore?.setPendingJoin(groupId, null)
            }
            if (invite != null) {
                groupInviteDao?.updateState(groupId, "ABANDONED")
                acceptedInviteGroupIds.remove(groupId)
                pendingInviteHints.remove(groupId)
                pendingInviteGroupNames.remove(groupId)
                hintsExhausted.remove(groupId)
                val isActiveMember = groupMemberDao?.member(groupId, localDeviceId)?.isActive == true
                if (!isActiveMember) {
                    groupVouching?.revoke(invite.inviterId, groupId)
                    groupSecretStore?.forget(groupId)
                }
            }
            touchConversationRefresh()
            FlashResult.Success(Unit)
        }

    override suspend fun createGroup(name: String, memberIds: Set<String>): FlashResult<String> =
        // Group mutations do Room writes AND blocking socket writes (WsConnection.sendText), so
        // they must never run on the caller's dispatcher: the UI calls this from the main thread
        // and a blocking send there is a NetworkOnMainThreadException that also tears the
        // session down (observed on device 2026-09-08). Same rule as the drain loop's IO home.
        withContext(ioDispatcher) { createGroupLocked(name, memberIds) }

    private suspend fun createGroupLocked(
        name: String,
        memberIds: Set<String>,
    ): FlashResult<String> {
        val groupName = GroupPolicy.normalizedName(name)
            ?: return FlashResult.Failure(FlashError.Unknown("Group name must be 1-${GroupPolicy.MAX_GROUP_NAME_LENGTH} characters"))
        val allMembers = memberIds + localDeviceId
        if (!GroupPolicy.validMemberIds(allMembers, localDeviceId, GroupPolicy.MAX_MEMBERS_V2)) {
            return FlashResult.Failure(FlashError.Unknown("Groups support 2-${GroupPolicy.MAX_MEMBERS_V2} unique members"))
        }
        if (memberIds.any { !PeerTrustPolicy.mayCreateGroupWith(isPaired = isTrustedPeer(it), isOrg = effectiveIsOrgPeer(it)) }) {
            return FlashResult.Failure(FlashError.Unknown("Every group member must be trusted"))
        }
        val members = groupMemberDao
            ?: return FlashResult.Failure(FlashError.Unknown("Group storage unavailable"))
        // ADR-044 V1: a new group is v2 when this device can sign and every invitee advertised the
        // level on its live session; otherwise it is created exactly as before (legacy).
        val signed = signedGroups
        if (signed != null) {
            // ERROR-095: peerGroupProtocol answers 1 for a device with no live session, which means "not known",
            // not "an old build". Such a group used to be created as legacy without a word, and a legacy group
            // cannot call a member the caller is not paired with, for good. Only a device seen on a live session
            // that reports the old level is a reason to create a legacy group.
            val old = memberIds.filter { peerGroupProtocol(it) < GroupPolicy.V2_PROTOCOL }
            if (old.isEmpty()) return createV2GroupLocked(signed, groupName, memberIds)
            val unknown = old.filter { peerIdentityKey(it).let { key -> key == null || key.isEmpty() } }
            if (unknown.isNotEmpty()) {
                FlashLog.w("CHAT", "Group not created: no live session to $unknown to learn whether they support signed groups")
                return FlashResult.Failure(FlashError.Unknown(membersOfflineMessage(unknown)))
            }
            FlashLog.i("CHAT", "Group created as legacy: $old are on a build without signed groups")
        }
        // Legacy groups keep their old limit: every shipped codec rejects a longer legacy roster.
        if (!GroupPolicy.validMemberIds(allMembers, localDeviceId)) {
            return FlashResult.Failure(
                FlashError.Unknown(
                    "Groups of more than ${GroupPolicy.MAX_MEMBERS} need every member on the latest Flash version",
                ),
            )
        }
        val now = timeSource.nowMs()
        val groupId = UuidIdGenerator.newId()
        val operationId = UuidIdGenerator.newId()
        // Stamp before any suspend point that could race a fast openConversation().
        groupTitleCache[groupId] = groupName
        conversationDao.upsert(
            ConversationEntity(
                id = groupId,
                title = groupName,
                isGroup = true,
                sortOrder = now,
                groupCreatedBy = localDeviceId,
                groupCreatedAt = now,
            ),
        )
        allMembers.forEach { memberId ->
            members.upsert(
                GroupMemberEntity(
                    groupId = groupId,
                    deviceId = memberId,
                    displayName = if (memberId == localDeviceId) localDisplayName else peerNameResolver(memberId) ?: memberId,
                    role = if (memberId == localDeviceId) "owner" else "member",
                    joinedAt = now,
                    membershipVersion = now,
                    operationId = operationId,
                ),
            )
        }
        val frame = GroupWireFrame.Create(
            groupId = groupId,
            from = localDeviceId,
            operationId = operationId,
            membershipVersion = now,
            name = groupName,
            memberIds = allMembers.sorted(),
        )
        memberIds.forEach { groupTransportSink?.send(it, frame) }
        return FlashResult.Success(groupId)
    }

    override suspend fun addGroupMembers(groupId: String, memberIds: Set<String>): FlashResult<Unit> =
        withContext(ioDispatcher) { addGroupMembersLocked(groupId, memberIds) }

    override suspend fun addGroupMembersAdvice(groupId: String, memberIds: Set<String>): String? =
        withContext(ioDispatcher) {
            if (!isV2Group(groupId)) return@withContext null
            val conversation = conversationDao.get(groupId) ?: return@withContext null
            if (conversation.groupCreatedBy == localDeviceId) return@withContext null
            val newcomers = memberIds.filter { id -> groupMemberDao?.member(groupId, id)?.isActive != true }
            if (newcomers.isEmpty()) return@withContext null
            GroupMembershipStatusText.newcomersNeedOwnerPairing(
                newcomers.map { peerNameResolver(it)?.ifBlank { null } ?: it.take(8) },
                ownerDisplayName(groupId, conversation),
            )
        }

    /** M-23, at most once per group per interval: tells the person why a group they were added to never appears. */
    private fun noticeOfferRefused(groupId: String, groupName: String, fromPeerId: String) {
        val callback = onGroupOfferRefused ?: return
        val now = timeSource.nowMs()
        val last = offerRefusedNoticeAt[groupId]
        if (last != null && now - last < OFFER_REFUSED_NOTICE_INTERVAL_MS) return
        offerRefusedNoticeAt[groupId] = now
        val title = groupName.trim().ifEmpty { "a group" }
        callback(groupId, title, GroupMembershipStatusText.addedButOwnerNotPaired(peerNameResolver(fromPeerId), title))
    }

    private suspend fun addGroupMembersLocked(
        groupId: String,
        memberIds: Set<String>,
    ): FlashResult<Unit> {
        if (memberIds.isEmpty()) return FlashResult.Success(Unit)
        if (isHubRosterGroup(groupId)) {
            return FlashResult.Failure(FlashError.Unknown("Members of a company group are set by your administrator."))
        }
        if (memberIds.any { !PeerTrustPolicy.mayAddGroupMember(isPaired = isTrustedPeer(it), isOrg = effectiveIsOrgPeer(it)) }) {
            return FlashResult.Failure(FlashError.Unknown("Every group member must be trusted"))
        }
        val members = groupMemberDao
            ?: return FlashResult.Failure(FlashError.Unknown("Group storage unavailable"))
        if (isV2Group(groupId)) return addV2MembersLocked(members, groupId, memberIds)
        val existing = members.activeMembers(groupId)
        if (existing.none { it.deviceId == localDeviceId }) {
            return FlashResult.Failure(FlashError.Unknown("You are not an active group member"))
        }
        if ((existing.map { it.deviceId }.toSet() + memberIds).size > GroupPolicy.MAX_MEMBERS) {
            return FlashResult.Failure(FlashError.Unknown("Groups support at most ${GroupPolicy.MAX_MEMBERS} members"))
        }
        val now = timeSource.nowMs()
        val operationId = UuidIdGenerator.newId()
        memberIds.forEach { memberId ->
            val current = members.member(groupId, memberId)
            val candidate = GroupMembershipVersion(now, operationId)
            val existingVersion = current?.let { GroupMembershipVersion(it.membershipVersion, it.operationId) }
            if (membershipUpdateWins(candidate, existingVersion)) {
                members.upsert(
                    GroupMemberEntity(
                        groupId, memberId, peerNameResolver(memberId) ?: memberId, "member", now,
                        now, operationId, true,
                    ),
                )
            }
        }
        notifyGroupE2eeMembershipChanged(groupId, now)
        val frame = GroupWireFrame.Add(groupId, localDeviceId, operationId, now, memberIds.sorted())
        // F2: existing members learn the Add; the NEWCOMERS instead receive a full State
        // bootstrap — they have no local membership rows, so a bare Add would be dropped by
        // their member gate (the owner's "added device never got the group" report).
        val rosterAfter = members.activeMembers(groupId)
        val stateFrame = GroupWireFrame.State(
            groupId = groupId,
            from = localDeviceId,
            operationId = operationId,
            membershipVersion = now,
            name = conversationDao.get(groupId)?.title ?: groupId,
            creatorId = conversationDao.get(groupId)?.groupCreatedBy ?: localDeviceId,
            members = rosterAfter.map { member ->
                GroupWireFrame.RosterEntry(
                    deviceId = member.deviceId,
                    displayName = member.displayName,
                    role = member.role,
                    joinedAt = member.joinedAt,
                    membershipVersion = member.membershipVersion,
                    operationId = member.operationId,
                    isActive = member.isActive,
                )
            },
        )
        (rosterAfter.map { it.deviceId } - localDeviceId).forEach { target ->
            if (target in memberIds) {
                groupTransportSink?.send(target, stateFrame)
            } else {
                groupTransportSink?.send(target, frame)
            }
        }
        return FlashResult.Success(Unit)
    }

    override suspend fun leaveGroup(groupId: String): FlashResult<Unit> =
        leaveGroup(groupId, null)

    override suspend fun leaveGroup(groupId: String, successorId: String?): FlashResult<Unit> =
        withContext(ioDispatcher) {
            val result = leaveGroupLocked(groupId, successorId)
            if (result.isSuccess) notifyConversationsRemoved(setOf(groupId))
            result
        }

    /**
     * ADR-063: Promotes an active member to admin in a v2 group. Owner-only (or active admin if owner left).
     */
    override suspend fun promoteAdmin(groupId: String, deviceId: String): FlashResult<Unit> =
        withContext(ioDispatcher) { promoteAdminLocked(groupId, deviceId) }

    private suspend fun promoteAdminLocked(groupId: String, deviceId: String): FlashResult<Unit> {
        val members = groupMemberDao
            ?: return FlashResult.Failure(FlashError.Unknown("Group storage unavailable"))
        val signed = signedGroups
            ?: return FlashResult.Failure(FlashError.Unknown("Signed groups are unavailable on this device"))
        if (!isV2Group(groupId)) {
            return FlashResult.Failure(FlashError.Unknown("Only groups made with the latest Flash version support admins"))
        }
        val self = members.member(groupId, localDeviceId)?.takeIf { it.isActive }
        val isOwner = conversationDao.get(groupId)?.groupCreatedBy == localDeviceId
        val ownerActive = members.member(groupId, conversationDao.get(groupId)?.groupCreatedBy.orEmpty())?.isActive == true
        if (!isOwner && (ownerActive || self?.role != "admin")) {
            return FlashResult.Failure(FlashError.Unknown("Only the group owner can promote admins"))
        }
        val bundle = signed.promoteAdmin(groupId, deviceId)
            ?: return FlashResult.Failure(FlashError.Unknown("Could not promote this member to admin"))
        val targets = members.activeMembers(groupId).map { it.deviceId }.filter { it != localDeviceId }
        targets.distinct().forEach { groupTransportSink?.send(it, bundle) }
        FlashLog.i("CHAT", "Group v2 member promoted to admin: group=$groupId member=$deviceId")
        return FlashResult.Success(Unit)
    }

    /**
     * ADR-063: Demotes an active admin to regular member in a v2 group. Owner-only.
     */
    override suspend fun demoteAdmin(groupId: String, deviceId: String): FlashResult<Unit> =
        withContext(ioDispatcher) { demoteAdminLocked(groupId, deviceId) }

    private suspend fun demoteAdminLocked(groupId: String, deviceId: String): FlashResult<Unit> {
        val members = groupMemberDao
            ?: return FlashResult.Failure(FlashError.Unknown("Group storage unavailable"))
        val signed = signedGroups
            ?: return FlashResult.Failure(FlashError.Unknown("Signed groups are unavailable on this device"))
        if (!isV2Group(groupId)) {
            return FlashResult.Failure(FlashError.Unknown("Only groups made with the latest Flash version support admins"))
        }
        if (conversationDao.get(groupId)?.groupCreatedBy != localDeviceId) {
            return FlashResult.Failure(FlashError.Unknown("Only the group owner can demote admins"))
        }
        val bundle = signed.demoteAdmin(groupId, deviceId)
            ?: return FlashResult.Failure(FlashError.Unknown("Could not demote this admin"))
        val targets = members.activeMembers(groupId).map { it.deviceId }.filter { it != localDeviceId }
        targets.distinct().forEach { groupTransportSink?.send(it, bundle) }
        FlashLog.i("CHAT", "Group v2 admin demoted to member: group=$groupId member=$deviceId")
        return FlashResult.Success(Unit)
    }

    /**
     * ADR-044 V2 (E5) / ADR-063: the owner or admin of a v2 group removes [deviceId].
     */
    override suspend fun removeGroupMember(groupId: String, deviceId: String): FlashResult<Unit> =
        withContext(ioDispatcher) { removeGroupMemberLocked(groupId, deviceId) }

    private suspend fun removeGroupMemberLocked(groupId: String, deviceId: String): FlashResult<Unit> {
        val members = groupMemberDao
            ?: return FlashResult.Failure(FlashError.Unknown("Group storage unavailable"))
        val signed = signedGroups
        if (signed == null || !isV2Group(groupId)) {
            return FlashResult.Failure(FlashError.Unknown("Only groups made with the latest Flash version support removing members"))
        }
        val self = members.member(groupId, localDeviceId)?.takeIf { it.isActive }
        val isOwner = conversationDao.get(groupId)?.groupCreatedBy == localDeviceId
        val isAdmin = self?.role == "admin"
        if (!isOwner && !isAdmin) {
            return FlashResult.Failure(FlashError.Unknown("Only the group owner or an admin can remove members"))
        }
        val removed = signed.removeMember(groupId, deviceId)
            ?: return FlashResult.Failure(FlashError.Unknown("That device is not a removable member of this group"))
        notifyGroupE2eeMembershipChanged(groupId)
        val targets = members.activeMembers(groupId).map { it.deviceId }.filter { it != localDeviceId } + deviceId
        targets.distinct().forEach { groupTransportSink?.send(it, removed.bundle) }
        FlashLog.i("CHAT", "Group v2 member removed: group=$groupId member=$deviceId")
        return FlashResult.Success(Unit)
    }

    /**
     * GM-6: Rotates the group secret ("Change group code"), invalidating prior invites while keeping
     * existing members unaffected. Owner or admin action.
     */
    override suspend fun changeGroupCode(groupId: String): FlashResult<Unit> =
        withContext(ioDispatcher) { changeGroupCodeLocked(groupId) }

    private suspend fun changeGroupCodeLocked(groupId: String): FlashResult<Unit> {
        val signed = signedGroups
            ?: return FlashResult.Failure(FlashError.Unknown("Signed groups are unavailable on this device"))
        if (!isV2Group(groupId)) {
            return FlashResult.Failure(FlashError.Unknown("Only groups made with the latest Flash version support changing group code"))
        }
        val members = groupMemberDao
            ?: return FlashResult.Failure(FlashError.Unknown("Group storage unavailable"))
        val self = members.member(groupId, localDeviceId)?.takeIf { it.isActive }
        val isOwner = conversationDao.get(groupId)?.groupCreatedBy == localDeviceId
        val isAdmin = self?.role == "admin"
        if (!isOwner && !isAdmin) {
            return FlashResult.Failure(FlashError.Unknown("Only the group owner or an admin can change the group code"))
        }
        val rotation = signed.rotateGroupSecret(groupId, GroupRotation.REASON_MANUAL, emptyList())
            ?: return FlashResult.Failure(FlashError.Unknown("Failed to rotate group secret"))

        val targets = members.activeMembers(groupId).map { it.deviceId }.filter { it != localDeviceId }
        val bundle = signed.bundleFor(groupId)
        if (bundle != null) {
            targets.forEach { groupTransportSink?.send(it, bundle) }
        }
        FlashLog.i("CHAT", "Group secret rotated (change group code): group=$groupId newEpoch=${rotation.newEpoch}")
        touchConversationRefresh()
        return FlashResult.Success(Unit)
    }

    private suspend fun leaveGroupLocked(groupId: String, successorId: String? = null): FlashResult<Unit> {
        val members = groupMemberDao
            ?: return FlashResult.Failure(FlashError.Unknown("Group storage unavailable"))
        if (isV2Group(groupId)) {
            val signed = signedGroups
                ?: return FlashResult.Failure(FlashError.Unknown("Signed groups are unavailable on this device"))
            val bundle = signed.leave(groupId, successorId)
                ?: return FlashResult.Failure(FlashError.Unknown("Unknown group"))
            notifyGroupE2eeMembershipChanged(groupId)
            members.activeMembers(groupId).filter { it.deviceId != localDeviceId }.forEach { target ->
                groupTransportSink?.send(target.deviceId, bundle)
            }
            return FlashResult.Success(Unit)
        }
        val current = members.member(groupId, localDeviceId)
            ?: return FlashResult.Failure(FlashError.Unknown("Unknown group"))
        val now = timeSource.nowMs()
        val operationId = UuidIdGenerator.newId()
        members.upsert(current.copy(membershipVersion = now, operationId = operationId, isActive = false))
        notifyGroupE2eeMembershipChanged(groupId, now)
        val frame = GroupWireFrame.Leave(groupId, localDeviceId, operationId, now, localDeviceId)
        members.activeMembers(groupId).filter { it.deviceId != localDeviceId }.forEach { target ->
            groupTransportSink?.send(target.deviceId, frame)
        }
        return FlashResult.Success(Unit)
    }

    override suspend fun continueInNewGroup(groupId: String): FlashResult<String> =
        withContext(ioDispatcher) { continueInNewGroupLocked(groupId) }

    private suspend fun continueInNewGroupLocked(groupId: String): FlashResult<String> {
        val oldConv = conversationDao.get(groupId)
            ?: return FlashResult.Failure(FlashError.Unknown("Unknown group"))
        if (!oldConv.isGroup) {
            return FlashResult.Failure(FlashError.Unknown("Not a group conversation"))
        }
        val members = groupMemberDao
            ?: return FlashResult.Failure(FlashError.Unknown("Group storage unavailable"))
        val active = members.activeMembers(groupId)
        if (active.none { it.deviceId == localDeviceId }) {
            return FlashResult.Failure(FlashError.Unknown("You are not an active member of this group"))
        }
        val invitees = active
            .map { it.deviceId }
            .filter { it != localDeviceId && it != oldConv.groupCreatedBy }
            .toSet()
        if (invitees.isEmpty()) {
            return FlashResult.Failure(FlashError.Unknown("No other active members to continue the group with"))
        }
        return createGroupLocked(oldConv.title, invitees)
    }

    private suspend fun createV2GroupLocked(
        signed: SignedGroups,
        groupName: String,
        memberIds: Set<String>,
    ): FlashResult<String> {
        val keys = inviteeKeys(signed, memberIds)
            ?: return FlashResult.Failure(FlashError.Unknown(V2_KEY_UNAVAILABLE))
        val created = signed.create(groupName, keys) { peerNameResolver(it) ?: it }
        groupTitleCache[created.groupId] = groupName
        // Initialize epoch-1 secret & rotation notice immediately so permitted non-admin members can
        // share invite links right away without waiting for an admin to open or generate one first (L-IF-04).
        val rot = signed.upgradeGroupSecret(created.groupId)
        val initialBundle = if (rot != null) signed.bundleFor(created.groupId) ?: created.bundle else created.bundle
        FlashLog.i("CHAT", "Group v2 created: group=${created.groupId} members=${memberIds.size + 1} epoch=${rot?.newEpoch ?: 0}")
        memberIds.forEach { groupTransportSink?.send(it, initialBundle) }
        if (rot != null) {
            broadcastRotation(created.groupId, rot)
        }
        return FlashResult.Success(created.groupId)
    }

    /** Owner-only add for a v2 group: changed certs to existing members, the full set to newcomers. */
    private suspend fun addV2MembersLocked(
        members: GroupMemberDao,
        groupId: String,
        memberIds: Set<String>,
    ): FlashResult<Unit> {
        val signed = signedGroups
            ?: return FlashResult.Failure(FlashError.Unknown("Signed groups are unavailable on this device"))
        val self = members.member(groupId, localDeviceId)?.takeIf { it.isActive }
        val isOwner = conversationDao.get(groupId)?.groupCreatedBy == localDeviceId
        val isAdmin = self?.role == "admin"
        val settings = signed.currentSettings(groupId)
        if (!isOwner && !isAdmin && !settings.membersMayAdd) {
            return FlashResult.Failure(FlashError.Unknown("Only the group owner or an admin can add members"))
        }
        val existing = members.activeMembers(groupId)
        if (existing.none { it.deviceId == localDeviceId }) {
            return FlashResult.Failure(FlashError.Unknown("You are not an active group member"))
        }
        val newcomers = memberIds.filter { id -> existing.none { it.deviceId == id } }.toSet()
        if (newcomers.isEmpty()) return FlashResult.Success(Unit)
        if (existing.size + newcomers.size > settings.maxMembers) {
            return FlashResult.Failure(FlashError.Unknown("Groups support at most ${settings.maxMembers} members"))
        }
        if (newcomers.any { peerGroupProtocol(it) < GroupPolicy.V2_PROTOCOL }) {
            return FlashResult.Failure(FlashError.Unknown("Update Flash on that device before adding it to this group"))
        }
        val keys = inviteeKeys(signed, newcomers)
            ?: return FlashResult.Failure(FlashError.Unknown(V2_KEY_UNAVAILABLE))
        val added = signed.addMembers(groupId, keys) { peerNameResolver(it) ?: it }
            ?: return FlashResult.Success(Unit)
        (members.activeMembers(groupId).map { it.deviceId } - localDeviceId).forEach { target ->
            groupTransportSink?.send(target, if (target in newcomers) added.full else added.changed)
        }
        return FlashResult.Success(Unit)
    }

    /**
     * Each invitee's key from its live session, or null unless every one is present and is the key
     * the trust store pinned for that device. The owner signs a cert over the key, so it never
     * signs one it cannot tie to a pin.
     */
    private fun inviteeKeys(signed: SignedGroups, memberIds: Collection<String>): Map<String, ByteArray>? {
        val keys = HashMap<String, ByteArray>()
        for (id in memberIds) {
            val key = peerIdentityKey(id)?.takeIf { it.isNotEmpty() && signed.keyMatchesPin(id, it) }
            if (key == null) {
                FlashLog.w("CHAT", "Group v2: no verified key for $id (offline, unencrypted session, or the key does not match its pin)")
                return null
            }
            keys[id] = key
        }
        return keys
    }

    override suspend fun groupMembers(groupId: String): List<FlashGroupMemberUi> =
        withContext(ioDispatcher) {
            val ownerName = ownerDisplayName(groupId, conversationDao.get(groupId))
            val active = groupMemberDao?.activeMembers(groupId).orEmpty()
            val disambiguated = disambiguatedMemberNames(active)
            active.map {
                it.toMemberUi(
                    introducedBy = introducedByOf(it, ownerName),
                    disambiguatedName = disambiguated[it.deviceId],
                )
            }
        }

    override suspend fun getGroupSettings(groupId: String): GroupSettings =
        withContext(ioDispatcher) {
            signedGroups?.currentSettings(groupId)
                ?: groupSettingsDao?.getByGroupId(groupId)?.toSettings()
                ?: GroupSettings.defaults(groupId)
        }

    override suspend fun updateGroupSettings(
        groupId: String,
        joinPolicy: String?,
        inviteSharers: String?,
        maxMembers: Int?,
        swarmServing: Boolean?,
        membersMayAdd: Boolean?,
        historyCeiling: String?,
    ): FlashResult<Unit> =
        withContext(ioDispatcher) {
            val ceiling = if (historyCeiling == null) null else {
                GroupHistoryCeiling.fromName(historyCeiling)
                    ?: return@withContext FlashResult.Failure(FlashError.Unknown("Unknown history limit"))
            }
            val signed = signedGroups
                ?: return@withContext FlashResult.Failure(FlashError.Unknown("Signed groups are unavailable on this device"))
            val members = groupMemberDao
                ?: return@withContext FlashResult.Failure(FlashError.Unknown("Group storage unavailable"))
            val ownerId = conversationDao.get(groupId)?.groupCreatedBy
            // One seam decides who is an admin (ADR-100, O3): a later co-admin rule changes GroupAdminPolicy only.
            val roster = members.allMembers(groupId).map { GroupAdminPolicy.Member(it.deviceId, it.role, it.isActive) }
            val isAdmin = GroupAdminPolicy.canChangeHistoryCeiling(localDeviceId, ownerId, roster)
            if (!isAdmin) {
                return@withContext FlashResult.Failure(FlashError.Unknown("Only the group owner or an admin can update settings"))
            }
            val bundle = signed.updateSettings(
                groupId = groupId,
                joinPolicy = joinPolicy,
                inviteSharers = inviteSharers,
                maxMembers = maxMembers,
                swarmServing = swarmServing,
                membersMayAdd = membersMayAdd,
                historyCeiling = ceiling,
            ) ?: return@withContext FlashResult.Failure(FlashError.Unknown("Failed to sign or update group settings"))

            val activeOthers = members.activeMembers(groupId).map { it.deviceId } - localDeviceId
            activeOthers.forEach { target ->
                groupTransportSink?.send(target, bundle)
            }
            touchConversationRefresh()
            FlashResult.Success(Unit)
        }

    override suspend fun getGroupLocalPreferences(groupId: String): GroupLocalPreferences =
        withContext(ioDispatcher) {
            groupPreferencesDao?.getByGroupId(groupId)?.toPreferences()
                ?: GroupLocalPreferences.defaults(groupId)
        }

    override suspend fun updateGroupLocalPreferences(
        groupId: String,
        serveToGroup: Boolean?,
        serveWifiOnly: Boolean?,
        batteryThresholdPercent: Int?,
        keepAvailableDays: Int?,
        autoAcceptSizeBytes: Long?,
    ): FlashResult<Unit> =
        withContext(ioDispatcher) {
            // Read-modify-write of one row: without the lock two quick toggles of different fields both start from
            // the same stored row and the second upsert erases the first field's change.
            groupPreferencesLock.withLock {
                val current = getGroupLocalPreferences(groupId)
                val updated = current.copy(
                    serveToGroup = serveToGroup ?: current.serveToGroup,
                    serveWifiOnly = serveWifiOnly ?: current.serveWifiOnly,
                    batteryThresholdPercent = batteryThresholdPercent ?: current.batteryThresholdPercent,
                    keepAvailableDays = keepAvailableDays ?: current.keepAvailableDays,
                    autoAcceptSizeBytes = autoAcceptSizeBytes ?: current.autoAcceptSizeBytes,
                )
                groupPreferencesDao?.upsert(updated.toEntity())
            }
            touchConversationRefresh()
            FlashResult.Success(Unit)
        }

    /** The group owner's stored label, even after the owner left (their row stays as a tombstone). */
    private suspend fun ownerDisplayName(groupId: String, conversation: ConversationEntity?): String? =
        conversation?.groupCreatedBy
            ?.let { ownerId -> groupMemberDao?.member(groupId, ownerId)?.displayName }
            ?.takeIf { it.isNotBlank() }

    /**
     * ADR-044 V2: who introduced [member] to this device, or null when nobody had to. A member this device never
     * paired with is trusted in a v2 group only because the owner (whom it did pair with) certified their key.
     */
    private fun introducedByOf(member: GroupMemberEntity, ownerName: String?): String? =
        if (member.deviceId == localDeviceId || member.role == "owner" || isTrustedPeer(member.deviceId)) {
            null
        } else {
            ownerName ?: "the group owner"
        }

    /**
     * PC4 (ADR-046): the active member ids of every group this device is an active member of.
     * Presence sharing reads it to decide who counts as a fellow member.
     */
    public suspend fun activeGroupRosters(): List<Set<String>> =
        withContext(ioDispatcher) {
            val members = groupMemberDao ?: return@withContext emptyList()
            members.activeGroupIdsFor(localDeviceId).map { groupId ->
                members.activeMembers(groupId).mapTo(HashSet()) { it.deviceId }
            }
        }

    /** Phase B: one shared mapping so the sheet and the state carry identical rows. */
    private fun GroupMemberEntity.toMemberUi(
        isOnline: Boolean = false,
        introducedBy: String? = null,
        disambiguatedName: String? = null,
    ): FlashGroupMemberUi {
        val cleanBaseName = HubNames.clean(displayName) ?: displayName
        return FlashGroupMemberUi(
            id = deviceId,
            name = disambiguatedName ?: cleanBaseName,
            initials = computeInitials(cleanBaseName),
            isOnline = isOnline,
            role = when (role) {
                "owner" -> FlashMemberRole.Owner
                "admin" -> FlashMemberRole.Admin
                else -> FlashMemberRole.Member
            },
            // Online members share our LAN/WS mesh; offline ones have no known transport.
            transport = if (isOnline) FlashNetworkTransport.Lan else FlashNetworkTransport.Unknown,
            introducedBy = introducedBy,
        )
    }

    private fun disambiguatedMemberNames(members: List<GroupMemberEntity>): Map<String, String> =
        PeerNameDisambiguator.disambiguateMap(
            items = members,
            deviceIdOf = { it.deviceId },
            nameOf = { HubNames.clean(it.displayName) ?: it.displayName },
            fingerprintOf = { memberFingerprint(it) },
        )

    private fun memberFingerprint(member: GroupMemberEntity): String? {
        pinnedFingerprint(member.deviceId)?.takeIf { it.isNotBlank() }?.let { return it }
        orgPeerResolver?.resolve(member.deviceId)?.keyFingerprint?.takeIf { it.isNotBlank() }?.let { return it }
        val crypto = groupCrypto
        val rawKey = member.subjectKey
        if (crypto != null && !rawKey.isNullOrBlank()) {
            val decoded = GroupCanonical.decode(rawKey)
            if (decoded != null) {
                return GroupCanonical.fingerprintHex(crypto, decoded)
            }
        }
        return null
    }

    private fun cleanInboundSenderName(
        raw: String?,
        peerId: String,
        fallback: String? = null,
    ): String? =
        raw?.let(HubNames::clean)
            ?: fallback?.let(HubNames::clean)
            ?: peerNameResolver(peerId)?.let(HubNames::clean)

    private sealed interface QueuedText {
        data object Direct : QueuedText
        data class Group(val recipientCount: Int, val signed: Boolean) : QueuedText

        /** An idempotent send whose client id was already committed by an earlier attempt: nothing new was written. */
        data object AlreadyQueued : QueuedText
    }

    private suspend fun enqueueGroupTextInTransaction(
        conversation: ConversationEntity,
        text: String,
        now: Long,
        localId: String,
        replyToId: String?,
        replyToPreview: String?,
        presigned: String? = null,
    ): QueuedText.Group? {
        val members = groupMemberDao ?: return null
        val deliveries = groupDeliveryDao ?: return null
        if (isRemovedHere(members, conversation.id)) {
            // The composer is replaced by a notice, so this is only a stale draft or a race. Storing the row would leave
            // a PENDING message that every receiver drops and that this device would retry for good.
            FlashLog.w("CHAT", "Group message not sent: this device is no longer a member of ${conversation.id}")
            return null
        }
        val recipients = members.activeMembers(conversation.id)
            .filter { it.deviceId != localDeviceId }
        if (recipients.isEmpty()) {
            FlashProbe.emit("group.msg.not_sent", "group" to FlashProbe.short(conversation.id), "reason" to "no_other_active_member")
            return null
        }
        // v2: the signature is made once, here, and stored on the row, because the row is later
        // relayed by offline sync and the receiver has to be able to verify it.
        val signature = if (conversation.groupProto == GroupPolicy.V2_PROTOCOL) {
            val signed = signedGroups
            if (signed == null) {
                FlashLog.w("CHAT", "Group message not sent: ${conversation.id} is a signed group but this device cannot sign")
                return null
            }
            presigned ?: signed.signMessage(conversation.id, localId, now, replyToId, replyToPreview, text)
        } else {
            null
        }
        messageDao.insert(
            MessageEntity(
                localId = localId,
                conversationId = conversation.id,
                senderId = localDeviceId,
                senderName = localDisplayName,
                text = text,
                sentAt = now,
                status = "PENDING",
                replyToId = replyToId,
                replyToPreview = replyToPreview,
                groupSig = signature,
            ),
        )
        deliveries.insertAll(
            recipients.map { recipient ->
                GroupDeliveryEntity(
                    messageId = localId,
                    memberId = recipient.deviceId,
                    nextAttemptAt = now,
                )
            },
        )
        touchConversationInTransaction(conversation.id, now)
        draftDao.clear(conversation.id)
        outboxDao.enqueue(OutboxEntity(localId, nextAttemptAt = now, payloadJson = text, createdAt = now))
        return QueuedText.Group(recipients.size, signature != null)
    }

    private suspend fun enqueueText(
        conversationId: String,
        text: String,
        now: Long,
        localId: String,
        replyToId: String? = null,
        replyToPreview: String? = null,
        requireExistingConversation: Boolean = false,
        idempotent: Boolean = false,
    ): QueuedText? {
        var queued: QueuedText? = null
        // MSG-03 (review 2026-12-17): the v2 author signature needs only values known now, so it is made before the write
        // transaction instead of holding SQLite's one writer across an EC signature. The transaction still decides
        // whether the row is a v2 group and signs there only if this guess was wrong.
        val presigned = signedGroups?.let { signed ->
            conversationDao.get(conversationId)
                ?.takeIf { it.isGroup && it.groupProto == GroupPolicy.V2_PROTOCOL }
                ?.let { runCatching { signed.signMessage(conversationId, localId, now, replyToId, replyToPreview, text) }.getOrNull() }
        }
        runInTransaction {
            // A retried notification reply carries the id of its first attempt. Checked inside the
            // transaction so two racing attempts cannot both commit a row and an outbox entry.
            if (idempotent) {
                val existing = messageDao.getByLocalId(localId)
                if (existing != null) {
                    if (existing.conversationId == conversationId && existing.senderId == localDeviceId &&
                        existing.deletedAt == null
                    ) {
                        queued = QueuedText.AlreadyQueued
                    }
                    return@runInTransaction
                }
            }
            // A reply from an old notification must not recreate a conversation deleted before
            // this transaction. The same transaction commits the message and its delivery state.
            var conversation = conversationDao.get(conversationId)
            if (requireExistingConversation && conversation == null) return@runInTransaction
            if (conversation?.isGroup != true && isKnownGroupId(conversationId)) {
                // ERROR-1103 (B): a group whose row is missing (deleted locally) or was stored as a direct chat is
                // rebuilt as a group. If this device may not have it, the text is not sent at all: queuing it as a
                // direct message would address the outbox to a group id and create an "Unknown device" chat.
                conversation = groupConversationRowInTransaction(conversationId, now)
                if (conversation == null) {
                    FlashLog.w("CHAT", "Text to group ${FlashProbe.short(conversationId)} not queued: this device is not a member")
                    return@runInTransaction
                }
            }
            queued = if (conversation?.isGroup == true) {
                enqueueGroupTextInTransaction(conversation, text, now, localId, replyToId, replyToPreview, presigned)
            } else {
                enqueueDirectTextInTransaction(conversationId, text, now, localId, replyToId, replyToPreview)
                QueuedText.Direct
            }
        }
        val committed = queued ?: return null
        if (committed is QueuedText.Group) {
            FlashProbe.emit(
                "group.msg.out",
                "group" to FlashProbe.short(conversationId),
                "recipients" to committed.recipientCount,
                "signed" to committed.signed,
            )
        }
        notifyOutboxDrain()
        return committed
    }

    private suspend fun drainQueuedText(conversationId: String, queued: QueuedText) {
        drainOutboxOnce()
        if (queued == QueuedText.Direct) maybeAutoPairColleague(conversationId)
    }

    private fun boundedOutgoingText(text: String, operation: String): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.length <= GroupPolicy.MAX_MESSAGE_TEXT_LENGTH) return trimmed
        FlashLog.w("CHAT", "$operation truncated from ${trimmed.length} to ${GroupPolicy.MAX_MESSAGE_TEXT_LENGTH}")
        return trimmed.take(GroupPolicy.MAX_MESSAGE_TEXT_LENGTH)
    }

    override fun mayAcceptLook(peer: String): Boolean = peer != localDeviceId &&
        PeerTrustPolicy.maySuggestLook(isTrustedPeer(peer), effectiveIsOrgPeer(peer))

    private fun liveLookPeer(peer: String): Boolean =
        FlashLookCodec.FEATURE in peerFeatures(peer) && mayAcceptLook(peer)

    // ENG-03 (review 2026-12-17): receivers accept a look only from a sender that advertises lk1, which a host does only when
    // it handles looks itself ([receiveLook]). A host without it (the library engine) would send frames every receiver drops.
    override fun canSuggestLook(peer: String): Boolean = receiveLook != null && mayAcceptLook(peer) &&
        (FlashLookCodec.FEATURE in peerFeatures(peer) || (!isPeerOnline(peer) && peer in lookPeers))

    override fun suggestLook(peer: String, preset: String, custom: String?, accent: String?) {
        if (!canSuggestLook(peer)) return
        val now = timeSource.nowMs()
        val id = FlashLookCodec.ID_PREFIX + lookOrder.next(now) + UuidIdGenerator.newId().replace("-", "").lowercase()
        scope.launch(ioDispatcher) {
            val frame = MessageWireFrame.Look(id, preset, custom, accent)
            val encoded = FlashLookCodec.encode(frame) ?: return@launch
            runInTransaction {
                if (!canSuggestLook(peer) || conversationDao.get(peer)?.isGroup != false) return@runInTransaction
                // Keep the raw frame out of search, previews, quotes and notification text.
                messageDao.insert(MessageEntity(id, peer, localDeviceId, localDisplayName, "Suggested a chat look", now, "PENDING"))
                outboxDao.enqueue(OutboxEntity(id, nextAttemptAt = now, payloadJson = encoded, createdAt = now))
            }
            notifyOutboxDrain()
        }
    }

    override fun sendText(text: String) {
        val conversationId = activeConversationId ?: return
        sendTextTo(conversationId, text)
    }

    override fun sendTextTo(conversationId: String, text: String) {
        val capped = boundedOutgoingText(text, "sendText") ?: return
        val now = timeSource.nowMs()
        val localId = UuidIdGenerator.newId()

        scope.launch(ioDispatcher) {
            val queued = enqueueText(conversationId, capped, now, localId) ?: return@launch
            drainQueuedText(conversationId, queued)
        }
    }

    override suspend fun sendTextToPersisted(conversationId: String, text: String): Boolean {
        val capped = boundedOutgoingText(text, "sendText") ?: return false
        val now = timeSource.nowMs()
        val localId = UuidIdGenerator.newId()

        return withContext(ioDispatcher) {
            val queued = enqueueText(conversationId, capped, now, localId, requireExistingConversation = true)
                ?: return@withContext false
            scope.launch(ioDispatcher) { drainQueuedText(conversationId, queued) }
            true
        }
    }

    override suspend fun sendTextToPersisted(conversationId: String, text: String, clientMessageId: String): Boolean {
        if (clientMessageId.isBlank() || clientMessageId.length > MAX_CLIENT_MESSAGE_ID_LENGTH ||
            clientMessageId.startsWith(FlashLookCodec.ID_PREFIX)
        ) {
            return sendTextToPersisted(conversationId, text)
        }
        val capped = boundedOutgoingText(text, "sendText") ?: return false
        val now = timeSource.nowMs()
        return withContext(ioDispatcher) {
            val queued = enqueueText(
                conversationId, capped, now, clientMessageId,
                requireExistingConversation = true,
                idempotent = true,
            ) ?: return@withContext false
            if (queued != QueuedText.AlreadyQueued) {
                scope.launch(ioDispatcher) { drainQueuedText(conversationId, queued) }
            }
            true
        }
    }

    override fun markConversationReadFromNotification(conversationId: String) {
        scope.launch(ioDispatcher) {
            val conversation = conversationDao.get(conversationId) ?: return@launch
            val newest = messageDao.newestLocalId(conversationId) ?: return@launch
            val newestInbound = messageDao.historyBefore(
                conversationId = conversationId,
                cursorSentAt = Long.MAX_VALUE,
                cursorLocalId = "\uFFFF",
                limit = NOTIFICATION_READ_SCAN_LIMIT,
            ).firstOrNull { it.senderId != localDeviceId }?.localId
            val read = OpenConversationReadState(conversationId).apply {
                isGroup = conversation.isGroup
                shownNewestMessageId = newest
                shownNewestInboundId = newestInbound
            }
            acknowledgeShown(read)
        }
    }

    override fun sendReply(text: String, replyToId: String, replyToPreview: String) {
        val capped = boundedOutgoingText(text, "sendReply") ?: return
        val conversationId = activeConversationId ?: return
        val now = timeSource.nowMs()
        val localId = UuidIdGenerator.newId()

        scope.launch(ioDispatcher) {
            val queued = enqueueText(conversationId, capped, now, localId, replyToId, replyToPreview)
                ?: return@launch
            drainQueuedText(conversationId, queued)
        }
    }

    override fun retryMessage(localId: String) {
        // A retired look has no wire payload left. Never re-send its human label as chat text.
        if (localId.startsWith(FlashLookCodec.ID_PREFIX)) return
        scope.launch(ioDispatcher) {
            val message = messageDao.getByLocalId(localId) ?: return@launch
            if (message.senderId != localDeviceId || message.deletedAt != null) return@launch
            val now = timeSource.nowMs()
            messageDao.updateStatusIfUnacknowledged(localId, "PENDING")
            val isGroup = conversationDao.get(message.conversationId)?.isGroup == true
            if (isGroup) {
                val deliveries = groupDeliveryDao
                if (deliveries != null) {
                    val pending = deliveries.pendingForMessage(localId)
                    for (del in pending) {
                        deliveries.reschedule(localId, del.memberId, "PENDING", now)
                    }
                }
            }
            outboxDao.enqueue(
                OutboxEntity(
                    localId = localId,
                    attempts = 0,
                    createdAt = now,
                    nextAttemptAt = now,
                    payloadJson = message.text,
                ),
            )
            notifyOutboxDrain()
            drainOutboxOnce()
        }
    }

    override fun stopRadioRetry(localId: String) {
        scope.launch(ioDispatcher) {
            val message = messageDao.getByLocalId(localId) ?: return@launch
            if (message.senderId != localDeviceId || message.deletedAt != null) return@launch
            if (radioBridge?.stopRetry(localId) != true) return@launch
            // This cancels only future sends. It cannot withdraw a frame already transmitted, so an ACK that races
            // this action is still allowed to record the honest Delivered result through the normal receipt path.
            outboxDao.delete(localId)
            messageDao.updateStatusIfUnacknowledged(localId, "FAILED")
            FlashProbe.emit("radio.retry.stop", "message" to FlashProbe.short(localId))
        }
    }

    /**
     * Writes a direct (1:1) outgoing text: message row, conversation upsert, draft clear and outbox
     * row in one transaction, so a process kill can never leave a PENDING row the drain cannot see.
     * Reply columns are stamped when present so the drain-rebuilt frame carries the quote (#8).
     */
    private suspend fun enqueueDirectTextInTransaction(
        conversationId: String,
        text: String,
        now: Long,
        localId: String,
        replyToId: String?,
        replyToPreview: String?,
    ) {
        messageDao.insert(
            MessageEntity(
                localId = localId,
                conversationId = conversationId,
                senderId = localDeviceId,
                senderName = localDisplayName,
                text = text,
                sentAt = now,
                status = "PENDING",
                replyToId = replyToId,
                replyToPreview = replyToPreview,
            ),
        )
        // Title uses the friendly name when known — never the raw conversationId, which (via
        // @Upsert full-row replace) would otherwise clobber a good inbound-set title with the
        // peer's device UUID. The stored row's read cursor, pin and mute are kept (ERROR-087).
        upsertDirectConversation(
            conversationId = conversationId,
            title = peerNameResolver(conversationId)?.ifBlank { null },
            sortOrder = now,
        )
        draftDao.clear(conversationId)
        outboxDao.enqueue(
            OutboxEntity(
                localId = localId,
                attempts = 0,
                nextAttemptAt = now,
                payloadJson = text,
                createdAt = now,
            ),
        )
    }

    override fun setMessagePinned(messageId: String, pinned: Boolean) {
        val conversationId = activeConversationId ?: return
        val dao = messagePinDao ?: return
        scope.launch(ioDispatcher) {
            if (pinned) {
                dao.upsert(MessagePinEntity(conversationId, messageId, timeSource.nowMs()))
            } else {
                dao.unpin(conversationId, messageId)
            }
        }
    }

    override fun saveDraft(text: String) {
        saveDraft(activeConversationId ?: return, text)
    }

    override fun saveDraft(conversationId: String, text: String) {
        scope.launch(ioDispatcher) {
            // Blank text clears the draft; otherwise persist the raw (untrimmed) composer text so
            // the user's in-progress spacing survives navigation / process death (#9).
            if (text.isBlank()) {
                draftDao.clear(conversationId)
            } else {
                draftDao.upsert(
                    DraftEntity(
                        conversationId = conversationId,
                        text = text,
                        updatedAt = timeSource.nowMs(),
                    ),
                )
            }
        }
    }

    override fun sendAttachment(
        conversationId: String,
        transferId: String,
        fileName: String,
        mimeType: String,
        sizeBytes: Long,
        localPath: String?,
        voiceDurationMs: Long,
        voiceAmplitudes: List<Int>,
    ) {
        val now = timeSource.nowMs()
        val localId = UuidIdGenerator.newId()
        // Voice notes carry no body text; stash duration + waveform in the text column so the
        // playback card can render a real waveform without a schema change (B9). Parsed back out
        // in [applyAttachment]; see [encodeVoiceMeta]/[decodeVoiceMeta].
        val rowText = if (mimeType.startsWith("audio/")) {
            encodeVoiceMeta(voiceDurationMs, voiceAmplitudes)
        } else {
            ""
        }
        scope.launch(ioDispatcher) {
            // F1 interim gate (group Phase 1 plan): group attachments are unsupported until the
            // F4 media path lands. Rejected with a log — never silently threaded into a group
            // row, which used to clobber the conversation's identity (see [touchConversation]).
            val conversation = conversationDao.get(conversationId)
            if (conversation?.isGroup == true) {
                FlashLog.w("CHAT", "Group attachment rejected as unsupported (F4 pending): $fileName")
                return@launch
            }
            // A radio-only route has no attachment transport. This is a safety net for a route
            // that changes after the picker opened; the conversation UI blocks the picker earlier.
            // The row was just read for the group check, so its policy is used directly: a second
            // `conversationDao.get` here made a locked DB stall this guard (RADIO-PATH-01).
            val radio = radioBridge
            val radioAllowed = (radioPolicyNow.value[conversationId]
                ?: FlashRadioPolicy.fromStorage(conversation?.radioPolicy)) == FlashRadioPolicy.AUTO
            val hubCanCarryFile = hubFileRoute(conversationId) == HubFileRoute.READY
            if (radioAllowed && radio != null && !isPeerOnline(conversationId) && !hubCanCarryFile) {
                val refusal = radio.checkAttachmentRefusal(conversationId)
                if (refusal != null) {
                    FlashLog.w("CHAT", "Attachment rejected: $refusal")
                    messageDao.insert(
                        MessageEntity(
                            localId = localId,
                            conversationId = conversationId,
                            senderId = localDeviceId,
                            senderName = localDisplayName,
                            text = refusal,
                            sentAt = now,
                            status = "FAILED",
                            attachmentTransferId = transferId,
                            attachmentName = fileName,
                            attachmentMime = mimeType,
                            attachmentSize = sizeBytes,
                            attachmentPath = localPath,
                        ),
                    )
                    touchConversation(conversationId, now)
                    return@launch
                }
            }
            // Local chat row referencing the live transfer. The bytes travel over the transfer
            // pipeline (not the message outbox), so this row is informational — status SENT keeps it
            // out of the Pending spinner; live progress is joined in via [attachmentProgress].
            // A file going through the hub (ADR-216) is different: the recipient learns of it only from the ticket
            // message this row will carry, so it stays Pending until their receipt arrives.
            val hubStatus = hubFiles?.initialStatus(transferId)
            messageDao.insert(
                MessageEntity(
                    localId = localId,
                    conversationId = conversationId,
                    senderId = localDeviceId,
                    senderName = localDisplayName,
                    text = rowText,
                    sentAt = now,
                    status = hubStatus ?: "SENT",
                    attachmentTransferId = transferId,
                    attachmentName = fileName,
                    attachmentMime = mimeType,
                    attachmentSize = sizeBytes,
                    attachmentPath = localPath,
                ),
            )
            touchConversation(conversationId, now)
            if (hubStatus != null) hubFiles?.attachMessage(transferId, localId)
        }
    }

    override fun sendGroupAttachment(
        conversationId: String,
        messageId: String,
        transferId: String,
        fileName: String,
        mimeType: String,
        sizeBytes: Long,
        localPath: String?,
        voiceDurationMs: Long,
        voiceAmplitudes: List<Int>,
    ) {
        val now = timeSource.nowMs()
        val rowText = if (mimeType.startsWith("audio/")) {
            encodeVoiceMeta(voiceDurationMs, voiceAmplitudes)
        } else {
            ""
        }
        val members = groupMemberDao
        val deliveries = groupDeliveryDao
        scope.launch(ioDispatcher) {
            val conv = conversationDao.get(conversationId)
            if (conv?.isGroup != true) return@launch
            if (members != null && isRemovedHere(members, conversationId)) return@launch
            val cached = pendingGroupAttachmentSignatures.remove(messageId)
            val sentAt = cached?.first ?: now
            // The offer's signature must cover THIS row's sentAt (ERROR-108): a catch-up receiver checks it against the
            // row it is given. An announcement already signed it so; an offer recorded without one (ERROR-117) carries
            // the origin's own-clock signature, so it is signed again here.
            val swarmOffer = pendingSwarmOffers.remove(messageId)?.let { (root, pieceSize, sig) ->
                Triple(
                    root,
                    pieceSize,
                    signedGroups?.signSwarmAnnouncement(conversationId, messageId, root, sizeBytes, fileName, mimeType, sentAt) ?: sig,
                )
            }
            val hubTransferId = pendingHubGroupFiles.remove(messageId)
            val signature = cached?.second ?: if (conv.groupProto == GroupPolicy.V2_PROTOCOL) {
                val signed = signedGroups
                if (signed == null) {
                    FlashLog.w("CHAT", "Group attachment not sent: $conversationId is a signed group but this device cannot sign")
                    return@launch
                }
                signed.signMessage(conversationId, messageId, sentAt, null, null, "")
            } else {
                null
            }
            // ADR-044 V2 (E3): a file pushed whole is paired-only, so a vouched member is not a recipient of one and
            // cannot leave the message PENDING for a delivery that will never be attempted. A swarm offer is different
            // (ERROR-117): the swarm gate admits any active member, so a vouched member with a live, key-matching
            // session was announced to and will answer with a receipt; it is a recipient like a paired one.
            val recipients = members?.activeMembers(conversationId)
                ?.filter {
                    it.deviceId != localDeviceId &&
                        (PeerTrustPolicy.mayServeSwarm(isPaired = isTrustedPeer(it.deviceId), isOrg = effectiveIsOrgPeer(it.deviceId)) || (swarmOffer != null && isGroupPeerTrusted(conversationId, it.deviceId)))
                }
                .orEmpty()
            // ADR-217: the members the direct pipeline could not reach are sent a hub ticket and are recipients of their own.
            val hubMembers = hubTransferId?.let { hubFiles?.recipientsFor(it) }.orEmpty()
            val hubRecipients = members?.activeMembers(conversationId)
                ?.filter { it.deviceId != localDeviceId && it.deviceId in hubMembers }
                .orEmpty()
            val deliveryIds = (recipients + hubRecipients).map { it.deviceId }.distinct()
            val activeOthers = members?.activeMembers(conversationId).orEmpty().count { it.deviceId != localDeviceId }
            FlashProbe.emit(
                "group.media.out",
                "group" to FlashProbe.short(conversationId),
                "swarm" to (swarmOffer != null),
                "recipients" to deliveryIds.size,
                "hub" to hubRecipients.size,
                "activeMembers" to activeOthers,
                "notAnnounced" to (activeOthers - deliveryIds.size),
                "signed" to (signature != null),
            )
            messageDao.insert(
                MessageEntity(
                    localId = messageId,
                    conversationId = conversationId,
                    senderId = localDeviceId,
                    senderName = localDisplayName,
                    text = rowText,
                    sentAt = sentAt,
                    status = if (deliveryIds.isEmpty()) "SENT" else "PENDING",
                    attachmentTransferId = transferId,
                    attachmentName = fileName,
                    attachmentMime = mimeType,
                    attachmentSize = sizeBytes,
                    attachmentPath = localPath,
                    groupSig = signature,
                    swarmRoot = swarmOffer?.first,
                    swarmPieceSize = swarmOffer?.second,
                    swarmRootSig = swarmOffer?.third,
                ),
            )
            if (deliveryIds.isNotEmpty() && deliveries != null) {
                deliveries.insertAll(
                    deliveryIds.map { memberId ->
                        GroupDeliveryEntity(
                            messageId = messageId,
                            memberId = memberId,
                            nextAttemptAt = now,
                        )
                    },
                )
            }
            touchGroupConversation(conversationId, now)
            // The message and its delivery rows exist now, so the ticket can be queued as soon as the upload is done.
            if (hubTransferId != null) hubFiles?.attachMessage(hubTransferId, messageId)
        }
    }

    /**
     * Declares that group file [messageId] also goes through the hub (ADR-217): [hubTransferId] is the hub-file transfer the
     * engine started for the members the direct pipeline could not reach. Call it before [sendGroupAttachment], which
     * adds those members as recipients and links the message to the upload.
     */
    public fun registerHubGroupFile(messageId: String, hubTransferId: String) {
        pendingHubGroupFiles[messageId] = hubTransferId
    }

    /**
     * Records an inbound file transfer as a chat bubble (#1). Called by the transport the moment a
     * peer starts sending a file (`ReceiveEvent.SessionStarted`). The row references the live
     * transfer by [transferId]; [attachmentProgress] joins live progress and, on completion, the
     * received file's final path in via [applyAttachment] — so the bubble mirrors the Transfers tab
     * and becomes openable once downloaded. Idempotent per [transferId] so a replayed start (e.g.
     * reconnect) does not double-insert. Threaded under the sender's device id, like inbound text.
     */
    public fun onInboundAttachment(
        peerDeviceId: String,
        transferId: String,
        fileName: String,
        mimeType: String,
        sizeBytes: Long,
    ) {
        if (peerDeviceId.isBlank() || transferId.isBlank()) return
        scope.launch(ioDispatcher) {
            if (messageDao.existsAttachment(transferId)) return@launch
            val now = timeSource.nowMs()
            // F4: a parked GroupMedia intro promotes this transfer to a GROUP attachment —
            // threaded under the groupId with the sender's own messageId (re-pull dedup) and
            // the wire-carried sender name. Consumed once.
            val media = pendingGroupMedia.remove(transferId)
            if (media != null) {
                // F7d: this IS a group transfer either way - the parked intro is drained above, and
                // `return@launch` below keeps it out of the 1-to-1 fallback. The atomic claim only
                // decides who mints the bubble, so the loser must not re-insert (that is what the
                // DB's IGNORE rule used to paper over).
                if (claimedGroupMedia.add(transferId)) {
                    val insertedRowId = messageDao.insert(
                        MessageEntity(
                            localId = media.messageId,
                            conversationId = media.groupId,
                            senderId = media.from,
                            senderName = media.senderName,
                            text = "",
                            // R-10: the same bound as every other inbound group row (a far-future stamp used to pin the row).
                            sentAt = storedSentAt(media.sentAt.takeIf { it > 0 } ?: now, now, signed = media.signature != null),
                            status = "DELIVERED",
                            attachmentTransferId = transferId,
                            attachmentName = media.fileName.ifBlank { fileName },
                            attachmentMime = media.mimeType.ifBlank { mimeType },
                            attachmentSize = if (media.sizeBytes > 0) media.sizeBytes else sizeBytes,
                            attachmentPath = null,
                            groupSig = media.signature,
                        ),
                    )
                    touchGroupConversation(media.groupId, now)
                    if (insertedRowId != -1L) {
                        runCatching {
                            alertInboundAttachment(
                                media.groupId,
                                media.senderName,
                                media.fileName.ifBlank { fileName },
                                media.mimeType.ifBlank { mimeType },
                                conversationDao.get(media.groupId)?.title?.ifBlank { null },
                            )
                        }
                    }
                }
                return@launch
            }
            // The lookup above recognizes old rows that used random IDs. Concurrent callbacks
            // can both miss that lookup, so the primary key must arbitrate the insert. Scope it
            // to the authenticated sender so a second peer cannot claim the same message ID.
            val resolvedDirectSender = peerNameResolver(peerDeviceId)?.let(HubNames::clean)
            val insertedRowId = messageDao.insert(
                MessageEntity(
                    localId = "lan-attachment:${peerDeviceId.length}:$peerDeviceId:$transferId",
                    conversationId = peerDeviceId,
                    senderId = peerDeviceId,
                    senderName = resolvedDirectSender,
                    text = "",
                    sentAt = now,
                    status = "DELIVERED",
                    attachmentTransferId = transferId,
                    attachmentName = fileName,
                    attachmentMime = mimeType,
                    attachmentSize = sizeBytes,
                    attachmentPath = null,
                ),
            )
            if (insertedRowId != -1L) {
                touchConversation(peerDeviceId, now)
                runCatching {
                    alertInboundAttachment(
                        peerDeviceId,
                        resolvedDirectSender,
                        fileName,
                        mimeType,
                        null,
                    )
                }
            }
        }
    }

    /**
     * Records a finished voice/video call as a row in the peer's thread (UI-050). The host calls
     * this once per terminated call, from `CallCoordinator.onCallLog`.
     *
     * Arguments are primitives because `core:calling` owns no messaging types and this module knows
     * nothing about WebRTC (port/adapter inversion, ADR-024); the row's kind is derived here.
     *
     * [callId] doubles as the row's `localId`, and [MessageDao.insert] is IGNORE-on-conflict, so a
     * call whose end is observed twice still produces exactly one row.
     *
     * Threaded under [peerDeviceId] like every other row. An outgoing call is attributed to this
     * device so it renders on the right; an incoming one to the peer so it renders on the left, and
     * so a missed call raises the thread's unread badge exactly like an unread message.
     */
    public fun recordCallEvent(
        peerDeviceId: String,
        callId: String,
        peerName: String?,
        outgoing: Boolean,
        video: Boolean,
        durationMs: Long,
        endedAt: Long,
        /**
         * ADR-381: the group thread for a group call row (an incoming group invite this device had to
         * decline). Null keeps the 1:1 behaviour: the row goes into [peerDeviceId]'s thread. A group
         * row is written only into an existing group conversation, never into a new direct chat.
         */
        groupId: String? = null,
    ) {
        if (peerDeviceId.isBlank() || callId.isBlank()) return
        // durationMs is zero unless media actually flowed, which is what separates a real
        // conversation from a decline or an unanswered ring.
        val connected = durationMs > 0L
        val kind = when {
            outgoing && connected -> FlashCallEventKind.Outgoing
            outgoing -> FlashCallEventKind.Unanswered
            connected -> FlashCallEventKind.Incoming
            else -> FlashCallEventKind.Missed
        }
        val at = if (endedAt > 0L) endedAt else timeSource.nowMs()
        val resolvedPeerName = peerNameResolver(peerDeviceId)?.let(HubNames::clean)
            ?: peerName?.let(HubNames::clean)
        if (groupId != null) {
            scope.launch(ioDispatcher) {
                if (conversationDao.get(groupId)?.isGroup != true) return@launch
                messageDao.insert(
                    MessageEntity(
                        localId = callId,
                        conversationId = groupId,
                        senderId = if (outgoing) localDeviceId else peerDeviceId,
                        senderName = if (outgoing) localDisplayName else resolvedPeerName,
                        text = encodeCallMeta(kind, video, durationMs),
                        sentAt = at,
                        status = "DELIVERED",
                    ),
                )
                touchGroupConversation(groupId, at)
            }
            return
        }
        scope.launch(ioDispatcher) {
            messageDao.insert(
                MessageEntity(
                    localId = callId,
                    conversationId = peerDeviceId,
                    senderId = if (outgoing) localDeviceId else peerDeviceId,
                    senderName = if (outgoing) localDisplayName else resolvedPeerName,
                    text = encodeCallMeta(kind, video, durationMs),
                    sentAt = at,
                    status = "DELIVERED",
                ),
            )
            touchConversation(peerDeviceId, at, directFallbackTitle = resolvedPeerName ?: peerDeviceId)
        }
    }

    /**
     * Ingests a validated group frame. The host supplies the actual transport peer so a forged
     * `from` field cannot claim another trusted member's identity.
     */
    public suspend fun onInboundGroupWireFrame(peerDeviceId: String, frame: GroupWireFrame) {
        if (isRevokedForHubGroup(frame.groupId, peerDeviceId)) return
        if (frame is GroupWireFrame.GsHello ||
            frame is GroupWireFrame.GsChallenge ||
            frame is GroupWireFrame.GsProof ||
            frame is GroupWireFrame.GsResult
        ) {
            if (peerDeviceId != frame.from) return
            groupProofSessions?.let { sessions ->
                when (frame) {
                    is GroupWireFrame.GsHello -> sessions.onHello(peerDeviceId, frame)
                    is GroupWireFrame.GsChallenge -> sessions.onChallenge(peerDeviceId, frame)
                    is GroupWireFrame.GsProof -> sessions.onProof(peerDeviceId, frame)
                    is GroupWireFrame.GsResult -> sessions.onResult(peerDeviceId, frame)
                    else -> Unit
                }
            }
            return
        }

        if (frame is GroupWireFrame.HubRosterOffer) {
            handleInboundHubRosterOffer(peerDeviceId, frame)
            return
        }

        if (frame is GroupWireFrame.GsJoinRequest) {
            if (peerDeviceId != frame.from) return
            handleInboundJoinRequest(peerDeviceId, frame)
            return
        }

        if (frame is GroupWireFrame.GsJoinDecision) {
            if (peerDeviceId != frame.from) return
            handleInboundJoinDecision(peerDeviceId, frame)
            return
        }

        if (frame is GroupWireFrame.GsRosterPreview) {
            if (peerDeviceId != frame.from) return
            handleInboundRosterPreview(peerDeviceId, frame)
            return
        }

        val isTrusted = isGroupPeerTrusted(frame.groupId, peerDeviceId) ||
            (frame is GroupWireFrame.Bundle && acceptedInviteGroupIds.contains(frame.groupId))
        if (peerDeviceId != frame.from || !isTrusted) {
            if (frame is GroupWireFrame.Bundle) {
                FlashLog.w("CHAT", "Group bundle dropped at the gate: group=${frame.groupId} peer=$peerDeviceId from=${frame.from} trusted=$isTrusted")
            }
            return
        }
        val members = groupMemberDao ?: return
        if (frame is GroupWireFrame.Membership && GroupPolicy.isV2GroupId(frame.groupId)) {
            // ADR-044 V1 (D1): the `g2-` namespace belongs to signed groups. A legacy frame for it can
            // only be an attempt to pre-empt or overwrite one.
            FlashLog.w("CHAT", "SECURITY: legacy group membership frame dropped for v2 id ${frame.groupId} (from ${frame.from})")
            return
        }
        when (frame) {
            is GroupWireFrame.Create -> {
                // ADR-044 V1a (F-1): a group id is created once. A Create for an id this device
                // already knows would otherwise rename or re-own someone else's group.
                if (isKnownGroup(members, frame.groupId)) {
                    FlashLog.w("CHAT", "Group Create ignored: group ${frame.groupId} is already known (from ${frame.from})")
                    return
                }
                if (localDeviceId !in frame.memberIds ||
                    !GroupPolicy.validMemberIds(frame.memberIds, frame.from) ||
                    frame.memberIds.any { it != localDeviceId && !PeerTrustPolicy.mayCreateGroupWith(isPaired = isTrustedPeer(it), isOrg = effectiveIsOrgPeer(it)) }
                ) return
                val name = GroupPolicy.normalizedName(frame.name) ?: return
                groupTitleCache[frame.groupId] = name
                runInTransaction {
                    upsertLegacyGroupConversation(
                        groupId = frame.groupId,
                        title = name,
                        sortOrder = frame.membershipVersion,
                        createdBy = frame.from,
                        createdAt = frame.membershipVersion,
                    )
                }
                frame.memberIds.forEach { memberId ->
                    applyMembership(
                        members,
                        GroupMemberEntity(
                            frame.groupId, memberId,
                            if (memberId == localDeviceId) localDisplayName else peerNameResolver(memberId) ?: memberId,
                            if (memberId == frame.from) "owner" else "member",
                            frame.membershipVersion, frame.membershipVersion, frame.operationId, true,
                        ),
                    )
                }
            }
            is GroupWireFrame.Add -> {
                if (!isActiveTrustedMember(members, frame.groupId, frame.from) ||
                    frame.memberIds.any { !PeerTrustPolicy.mayAddGroupMember(isPaired = isTrustedPeer(it), isOrg = effectiveIsOrgPeer(it)) && it != localDeviceId }
                ) return
                if (members.activeCount(frame.groupId) + frame.memberIds.filter { members.member(frame.groupId, it)?.isActive != true }.size > GroupPolicy.MAX_MEMBERS) return
                frame.memberIds.forEach { memberId ->
                    applyMembership(
                        members,
                        GroupMemberEntity(
                            frame.groupId, memberId,
                            if (memberId == localDeviceId) localDisplayName else peerNameResolver(memberId) ?: memberId,
                            "member", frame.membershipVersion, frame.membershipVersion, frame.operationId, true,
                        ),
                    )
                }
            }
            is GroupWireFrame.Leave -> {
                if (frame.memberId != frame.from) return
                val current = members.member(frame.groupId, frame.memberId) ?: return
                applyMembership(
                    members,
                    current.copy(
                        membershipVersion = frame.membershipVersion,
                        operationId = frame.operationId,
                        isActive = false,
                    ),
                )
            }
            is GroupWireFrame.State -> {
                // F2 bootstrap: the joiner has no local record, so it cannot validate the
                // sender via membership — the contract is instead (a) the transport peer is
                // trusted (checked at the top), (b) the sender appears in the roster it
                // claims, and (c) THIS device is in the roster. Anything else is a fabricated
                // group and is dropped.
                // A roster carries this device as an ACTIVE member (a `State` may now also carry
                // leave tombstones for others) and names each device once. The old uniqueness
                // check compared the list's size with itself, so a repeated id was accepted and
                // the later entry applied.
                val roster = frame.members
                val rosterIds = roster.map { it.deviceId }
                if (roster.none { it.deviceId == localDeviceId && it.isActive } ||
                    roster.none { it.deviceId == frame.from && it.isActive } ||
                    rosterIds.toSet().size != rosterIds.size
                ) return
                if (roster.size > GroupPolicy.MAX_MEMBERS) return
                val name = GroupPolicy.normalizedName(frame.name) ?: return
                // F7: keep an existing row's provenance and list position. A `State` is no longer
                // a one-shot bootstrap - [reconcileGroupMembership] re-sends it on every
                // session-up - so re-stamping sortOrder/groupCreatedAt here would shuffle the chat
                // list and rewrite the group's creation time on every reconnect.
                val existingGroupConversation = conversationDao.get(frame.groupId)
                // G7: only a group this device had no record of is a join; a returning member with zero rows is not.
                val wasNewHere = existingGroupConversation == null && members.member(frame.groupId, localDeviceId) == null
                // ADR-044 V1a (F-2): once this device has a record of the group, only a member it
                // already knows as active may reconcile it. No record = the bootstrap above.
                // Accepted cost: a member this device has not yet learned about cannot teach it
                // the roster; the owner's next session-up `State` does, and V1 signatures remove
                // the limit.
                if ((existingGroupConversation != null || members.member(frame.groupId, localDeviceId) != null) &&
                    !isActiveTrustedMember(members, frame.groupId, frame.from)
                ) {
                    FlashLog.w("CHAT", "Group State ignored: ${frame.from} is not an active member of ${frame.groupId}")
                    return
                }
                // The owner is whoever this device recorded at creation; a later `State` cannot
                // re-own the group, and only the owner is "owner" (the wire carries a free-form role).
                val creatorId = existingGroupConversation?.groupCreatedBy ?: frame.creatorId
                groupTitleCache[frame.groupId] = name
                // ERROR-087: this frame is re-sent on every session-up; replacing the row reset its read cursor, pin,
                // mute and archive state each time.
                runInTransaction {
                    upsertLegacyGroupConversation(
                        groupId = frame.groupId,
                        title = name,
                        sortOrder = frame.membershipVersion,
                        createdBy = creatorId,
                        createdAt = frame.membershipVersion,
                    )
                }
                roster.forEach { entry ->
                    val existingName = members.member(frame.groupId, entry.deviceId)?.displayName
                    applyMembership(
                        members,
                        GroupMemberEntity(
                            groupId = frame.groupId,
                            deviceId = entry.deviceId,
                            displayName = if (entry.deviceId == localDeviceId) {
                                localDisplayName
                            } else {
                                cleanInboundSenderName(entry.displayName, entry.deviceId, existingName) ?: entry.deviceId
                            },
                            role = if (entry.deviceId == creatorId) "owner" else "member",
                            joinedAt = entry.joinedAt,
                            membershipVersion = entry.membershipVersion,
                            operationId = entry.operationId,
                            isActive = entry.isActive,
                        ),
                    )
                }
                // F7: the group is new to this device, so it holds no message rows at all and its
                // catch-up cursor is empty - ask the other members for the history now, because
                // nothing else will (F3 sync only ever fires on a session-up edge, and this device
                // is already connected to the peer that just bootstrapped it).
                requestGroupCatchUp(frame.groupId, newlyJoined = wasNewHere)
            }
            is GroupWireFrame.Message -> {
                if (!isActiveGroupMember(members, frame.groupId, frame.from)) {
                    probeGroupMessageDrop("group.msg.drop", frame.groupId, frame.from, "not_active_member", frame.sentAt)
                    return
                }
                if (frame.text.length > GroupPolicy.MAX_MESSAGE_TEXT_LENGTH) {
                    probeGroupMessageDrop("group.msg.drop", frame.groupId, frame.from, "too_long", frame.sentAt)
                    return
                }
                // v2: the author must sign the message, and the name shown is the roster's signed label.
                var senderName: String? = cleanInboundSenderName(
                    frame.senderName,
                    frame.from,
                    members.member(frame.groupId, frame.from)?.displayName,
                )
                var groupSig: String? = null
                if (isV2Group(frame.groupId)) {
                    val label = signedGroups?.verifiedAuthorLabel(
                        frame.groupId, frame.from, frame.messageId, frame.sentAt,
                        frame.replyToId, frame.replyToPreview, frame.text, frame.signature,
                    )
                    if (label == null) {
                        probeGroupMessageDrop("group.msg.drop", frame.groupId, frame.from, "bad_signature", frame.sentAt)
                        FlashLog.w("CHAT", "SECURITY: group message dropped, no valid signature (group=${frame.groupId} msg=${frame.messageId} from=${frame.from})")
                        return
                    }
                    senderName = HubNames.clean(label) ?: label
                    groupSig = frame.signature
                }
                val now = timeSource.nowMs()
                val boundedSentAt = storedSentAt(frame.sentAt, now, signed = groupSig != null)
                val inserted = messageDao.insert(
                    MessageEntity(
                        localId = frame.messageId,
                        conversationId = frame.groupId,
                        senderId = frame.from,
                        senderName = senderName,
                        text = frame.text,
                        sentAt = boundedSentAt,
                        status = "DELIVERED",
                        replyToId = frame.replyToId,
                        replyToPreview = frame.replyToPreview,
                        groupSig = groupSig,
                    ),
                )
                FlashProbe.emit(
                    "group.msg.in",
                    "group" to FlashProbe.short(frame.groupId),
                    "from" to FlashProbe.short(frame.from),
                    "signed" to (groupSig != null),
                    "skewMs" to (frame.sentAt - now),
                    "stored" to (inserted != -1L),
                )
                if (inserted != -1L) {
                    alertInboundText(
                        frame.groupId,
                        senderName,
                        frame.text,
                        conversationDao.get(frame.groupId)?.title?.ifBlank { null },
                    )
                }
                groupTransportSink?.send(
                    frame.from,
                    GroupWireFrame.Receipt(
                        groupId = frame.groupId,
                        messageId = frame.messageId,
                        from = localDeviceId,
                        deliveredAt = timeSource.nowMs(),
                    ),
                )
            }
            is GroupWireFrame.Receipt -> {
                if (!isActiveGroupMember(members, frame.groupId, frame.from)) return
                recordGroupDelivery(frame.messageId, frame.from, frame.deliveredAt)
            }
            is GroupWireFrame.Read -> {
                if (!isActiveGroupMember(members, frame.groupId, frame.from)) return
                onGroupRead(members, frame.groupId, frame.from, frame.upToMessageId)
            }
            is GroupWireFrame.DeleteForEveryone -> {
                if (!isActiveGroupMember(members, frame.groupId, frame.from)) return
                val now = timeSource.nowMs()
                val message = messageDao.getByLocalId(frame.messageId)
                if (message != null) {
                    if (message.conversationId != frame.groupId || message.senderId != frame.from) return
                    messageDao.markDeleted(frame.messageId, now)
                } else {
                    messageDao.insert(
                        MessageEntity(
                            localId = frame.messageId,
                            conversationId = frame.groupId,
                            senderId = frame.from,
                            senderName = null,
                            text = "",
                            sentAt = now,
                            status = "DELIVERED",
                            deletedAt = now,
                        ),
                    )
                }
                messageDao.clearReplyPreviews(frame.messageId)
                outboxDao.delete(frame.messageId)
            }
            is GroupWireFrame.Bundle -> {
                val signed = signedGroups
                if (signed == null) {
                    FlashLog.w("CHAT", "Group bundle ignored: signed groups are not enabled on this device (group ${frame.groupId})")
                    return
                }
                val outcome = signed.onBundle(peerDeviceId, frame)
                if (outcome is SignedGroups.BundleOutcome.Ignored && outcome.reason == "charter:owner-not-paired") {
                    noticeOfferRefused(frame.groupId, frame.charter.name, peerDeviceId)
                }
                if (outcome is SignedGroups.BundleOutcome.Applied) {
                    val selfActive = groupMemberDao?.member(frame.groupId, localDeviceId)?.isActive == true
                    if (outcome.joined || selfActive) {
                        FlashLog.i("CHAT", "Group v2 joined: group=${frame.groupId} owner=${frame.charter.ownerId} from=$peerDeviceId")
                        groupTitleCache[frame.groupId] = frame.charter.name
                        groupInviteDao?.updateState(frame.groupId, "JOINED")
                        pendingInviteHints.remove(frame.groupId)
                        hintsExhausted.remove(frame.groupId)
                        // The group is new here and holds no messages, and F3 sync only fires on a
                        // session-up edge: ask for history now, as a legacy bootstrap does.
                        requestGroupCatchUp(frame.groupId, newlyJoined = outcome.joined)
                    }
                    if (outcome.needsSecret && outcome.rotation != null) {
                        if (groupGate.allows(frame.groupId, peerDeviceId, GroupTraffic.CHAT)) {
                            groupTransportSink?.send(
                                peerDeviceId,
                                GroupWireFrame.GsSecretRequest(
                                    groupId = frame.groupId,
                                    from = localDeviceId,
                                    epoch = outcome.rotation.newEpoch,
                                ),
                            )
                        }
                    }
                    if (outcome.winningRotation != null) {
                        groupTransportSink?.send(
                            peerDeviceId,
                            GroupWireFrame.GsStale(
                                groupId = frame.groupId,
                                from = localDeviceId,
                                epoch = outcome.winningRotation.newEpoch,
                                rotation = outcome.winningRotation,
                            ),
                        )
                    }
                    if (outcome.reRotated != null) {
                        broadcastRotation(frame.groupId, outcome.reRotated)
                    }
                    // L-IF-21: If this device forwarded a join request and an admin's bundle now marks that
                    // subject active, mark the pending forwarded row approved and relay the full bundle if connected.
                    val pendingRows = groupJoinRequestDao?.getAllForGroup(frame.groupId)
                        ?.filter { it.state == "PENDING" }
                        .orEmpty()
                    if (pendingRows.isNotEmpty()) {
                        val now = timeSource.nowMs()
                        var relayedBundle: GroupWireFrame.Bundle? = null
                        for (req in pendingRows) {
                            val member = groupMemberDao?.member(frame.groupId, req.subjectId)
                            if (member?.isActive == true) {
                                groupJoinRequestDao?.updateDecision(
                                    frame.groupId,
                                    req.subjectId,
                                    req.subjectKey,
                                    "APPROVED",
                                    frame.from,
                                    now,
                                )
                                if (req.subjectId != localDeviceId && isPeerOnline(req.subjectId)) {
                                    val bundle = relayedBundle ?: signed.bundleFor(frame.groupId)?.also { relayedBundle = it }
                                    if (bundle != null) {
                                        groupTransportSink?.send(req.subjectId, bundle)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            is GroupWireFrame.Sync -> {
                if (!isActiveGroupMember(members, frame.groupId, frame.from)) return
                when (frame) {
                    is GroupWireFrame.SyncRequest -> handleSyncRequest(frame)
                    is GroupWireFrame.SyncClaim -> handleSyncClaim(frame)
                    is GroupWireFrame.SyncPush -> handleSyncPush(frame)
                    is GroupWireFrame.SyncAck -> handleSyncAck(frame)
                    // G4: the marker may wait up to SYNC_PAGE_WAIT_MS for its pushes; it must not hold this session's
                    // inbound pipeline (call signalling shares it) while it does.
                    is GroupWireFrame.SyncPage -> {
                        scope.launch(ioDispatcher) { handleSyncPage(frame) }
                    }
                }
            }
            is GroupWireFrame.GroupMedia -> {
                // ERROR-117: a swarm offer may come from a vouched member (the sender need not be paired with this
                // device: the swarm gate admits any active member). A whole-file push stays paired-only (ADR-044 E3).
                val senderAllowed = if (frame.swarm == 1) {
                    isActiveGroupMember(members, frame.groupId, frame.from)
                } else {
                    isActiveTrustedMember(members, frame.groupId, frame.from)
                }
                if (isRemovedHere(members, frame.groupId) || !senderAllowed) {
                    probeGroupMessageDrop(
                        "group.media.drop", frame.groupId, frame.from,
                        if (isRemovedHere(members, frame.groupId)) "removed_here" else "sender_not_allowed", frame.sentAt,
                        "swarm" to frame.swarm,
                    )
                    return
                }
                var senderName: String? = cleanInboundSenderName(
                    frame.senderName,
                    frame.from,
                    members.member(frame.groupId, frame.from)?.displayName,
                )
                var groupSig: String? = null
                if (isV2Group(frame.groupId)) {
                    val label = signedGroups?.verifiedAuthorLabel(
                        frame.groupId, frame.from, frame.messageId, frame.sentAt,
                        null, null, "", frame.signature,
                    )
                    if (label == null) {
                        probeGroupMessageDrop("group.media.drop", frame.groupId, frame.from, "bad_signature", frame.sentAt, "swarm" to frame.swarm)
                        FlashLog.w("CHAT", "SECURITY: group media dropped, no valid signature (group=${frame.groupId} msg=${frame.messageId} from=${frame.from})")
                        return
                    }
                    senderName = HubNames.clean(label) ?: label
                    groupSig = frame.signature
                }
                val isSwarmOffer = frame.swarm == 1 &&
                    frame.root != null &&
                    frame.pieceSize != null &&
                    frame.rootSig != null &&
                    swarmAnnouncementListener != null &&
                    (signedGroups == null || signedGroups.verifySwarmAnnouncement(
                        frame.groupId, frame.from, frame.messageId, frame.root,
                        frame.sizeBytes, frame.fileName, frame.mimeType, frame.sentAt, frame.rootSig
                    ))

                if (isSwarmOffer) {
                    val now = timeSource.nowMs()
                    FlashProbe.emit(
                        "swarm.offer.in",
                        "group" to FlashProbe.short(frame.groupId),
                        "from" to FlashProbe.short(frame.from),
                        "via" to "live",
                        "paired" to isTrustedPeer(frame.from),
                        "skewMs" to (frame.sentAt - now),
                    )
                    groupTransportSink?.send(
                        frame.from,
                        GroupWireFrame.Receipt(
                            groupId = frame.groupId,
                            messageId = frame.messageId,
                            from = localDeviceId,
                            deliveredAt = now,
                        ),
                    )
                    scope.launch(ioDispatcher) {
                        if (claimedGroupMedia.add(frame.transferId)) {
                            val insertedRowId = messageDao.insert(
                                MessageEntity(
                                    localId = frame.messageId,
                                    conversationId = frame.groupId,
                                    senderId = frame.from,
                                    senderName = senderName,
                                    text = "",
                                    sentAt = storedSentAt(frame.sentAt.takeIf { it > 0 } ?: now, now, signed = groupSig != null || frame.rootSig != null),
                                    status = "DELIVERED",
                                    // ERROR-108: the swarm's row id is the message id, not this recipient's transfer id.
                                    // A bubble keyed by the transfer id never found its row, so it showed no progress and
                                    // Accept / Pause / Cancel on it reached nothing.
                                    attachmentTransferId = frame.messageId,
                                    attachmentName = frame.fileName,
                                    attachmentMime = frame.mimeType,
                                    attachmentSize = frame.sizeBytes,
                                    attachmentPath = null,
                                    groupSig = groupSig,
                                    swarmRoot = frame.root,
                                    swarmPieceSize = frame.pieceSize,
                                    swarmRootSig = frame.rootSig,
                                ),
                            )
                            touchGroupConversation(frame.groupId, now)
                            if (insertedRowId != -1L) {
                                runCatching {
                                    alertInboundAttachment(
                                        frame.groupId,
                                        senderName,
                                        frame.fileName,
                                        frame.mimeType,
                                        conversationDao.get(frame.groupId)?.title?.ifBlank { null },
                                    )
                                }
                            }
                        }
                    }
                    swarmAnnouncementListener?.onSwarmAnnouncement(
                        groupId = frame.groupId,
                        messageId = frame.messageId,
                        // The swarm row's id is the message id (see the row insert above), so that is what the host gets.
                        transferId = frame.messageId,
                        from = frame.from,
                        root = frame.root!!,
                        pieceSize = frame.pieceSize!!,
                        totalSize = frame.sizeBytes,
                        fileName = frame.fileName,
                        mimeType = frame.mimeType,
                        sentAt = frame.sentAt,
                        rootSig = frame.rootSig!!,
                    )
                    return
                }
                if (!PeerTrustPolicy.mayServeSwarm(isPaired = isTrustedPeer(frame.from), isOrg = effectiveIsOrgPeer(frame.from))) {
                    // A vouched sender's swarm offer this device cannot use (swarm off, or the offer did not verify): no
                    // whole-file push will ever follow from a device it is not paired with, so park nothing.
                    FlashProbe.emit(
                        "swarm.offer.ignored",
                        "group" to FlashProbe.short(frame.groupId),
                        "from" to FlashProbe.short(frame.from),
                        "via" to "live",
                        "reason" to when {
                            frame.swarm != 1 -> "not_a_swarm_offer"
                            frame.root == null || frame.pieceSize == null || frame.rootSig == null -> "incomplete_offer"
                            swarmAnnouncementListener == null -> "swarm_off_here"
                            else -> "bad_announcement_signature"
                        },
                    )
                    FlashLog.w("CHAT", "Group media from unpaired ${frame.from} ignored: not a usable swarm offer (group=${frame.groupId} msg=${frame.messageId})")
                    return
                }
                pendingGroupMedia[frame.transferId] = frame.copy(senderName = senderName ?: frame.from)
                val now = timeSource.nowMs()
                FlashProbe.emit(
                    "group.media.in",
                    "group" to FlashProbe.short(frame.groupId),
                    "from" to FlashProbe.short(frame.from),
                    "kind" to (if (frame.swarm == 1) "swarm_offer_unusable_parked_as_file" else "whole_file"),
                    "skewMs" to (frame.sentAt - now),
                )
                groupTransportSink?.send(
                    frame.from,
                    GroupWireFrame.Receipt(
                        groupId = frame.groupId,
                        messageId = frame.messageId,
                        from = localDeviceId,
                        deliveredAt = now,
                    ),
                )
                scope.launch(ioDispatcher) {
                    if (messageDao.existsAttachment(frame.transferId)) {
                        // If FILE_START beat GroupMedia, the row was provisionally inserted under
                        // the peer's 1-to-1 conversation. Move it to the group conversation!
                        val moved = try {
                            messageDao.updateGroupContext(
                                transferId = frame.transferId,
                                groupId = frame.groupId,
                                messageId = frame.messageId,
                                senderId = frame.from,
                                senderName = senderName ?: frame.from,
                            )
                        } catch (ce: kotlinx.coroutines.CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            // R-08: a failing UPDATE must not take the receive coroutine down with it.
                            FlashLog.w("CHAT", "Group media re-attribution failed (group=${frame.groupId} msg=${frame.messageId}): ${e::class.simpleName}")
                            0
                        }
                        if (moved == 0) {
                            FlashLog.w("CHAT", "Group media for transfer ${frame.transferId} not re-attributed: the stored row is not ${frame.from}'s or the message id is taken (group=${frame.groupId})")
                        }
                        touchGroupConversation(frame.groupId, now)
                    } else if (claimedGroupMedia.add(frame.transferId)) {
                        // Mint the group attachment offer bubble now so it appears immediately!
                        // F7d: the atomic claim above makes this branch the single owner; a losing
                        // race leaves the mint to the accept path instead (see [claimedGroupMedia]).
                        val insertedRowId = messageDao.insert(
                            MessageEntity(
                                localId = frame.messageId,
                                conversationId = frame.groupId,
                                senderId = frame.from,
                                senderName = senderName,
                                text = "",
                                sentAt = storedSentAt(frame.sentAt.takeIf { it > 0 } ?: now, now, signed = groupSig != null),
                                status = "DELIVERED",
                                attachmentTransferId = frame.transferId,
                                attachmentName = frame.fileName,
                                attachmentMime = frame.mimeType,
                                attachmentSize = frame.sizeBytes,
                                attachmentPath = null,
                                groupSig = groupSig,
                            ),
                        )
                        touchGroupConversation(frame.groupId, now)
                        if (insertedRowId != -1L) {
                            runCatching {
                                alertInboundAttachment(
                                    frame.groupId,
                                    senderName,
                                    frame.fileName,
                                    frame.mimeType,
                                    conversationDao.get(frame.groupId)?.title?.ifBlank { null },
                                )
                            }
                        }
                    }
                }
            }
            is GroupWireFrame.GsHello,
            is GroupWireFrame.GsChallenge,
            is GroupWireFrame.GsProof,
            is GroupWireFrame.GsResult,
            is GroupWireFrame.GsJoinRequest,
            is GroupWireFrame.GsJoinDecision,
            is GroupWireFrame.GsRosterPreview,
            is GroupWireFrame.HubRosterOffer -> Unit
            is GroupWireFrame.GsStale -> handleInboundGsStale(peerDeviceId, frame)
            is GroupWireFrame.GsSecretRequest -> handleInboundGsSecretRequest(peerDeviceId, frame)
            is GroupWireFrame.GsSecret -> handleInboundGsSecret(peerDeviceId, frame)
        }
    }

    private suspend fun broadcastRotation(groupId: String, rotation: GroupRotation) {
        val members = groupMemberDao ?: return
        val active = members.activeMembers(groupId)
        for (m in active) {
            if (m.deviceId == localDeviceId) continue
            groupTransportSink?.send(
                m.deviceId,
                GroupWireFrame.GsStale(
                    groupId = groupId,
                    from = localDeviceId,
                    epoch = rotation.newEpoch,
                    rotation = rotation,
                ),
            )
        }
    }

    private suspend fun handleInboundGsStale(peerDeviceId: String, frame: GroupWireFrame.GsStale) {
        if (peerDeviceId != frame.from) return
        val signed = signedGroups ?: return
        val outcome = signed.handleIncomingRotation(frame.groupId, frame.rotation, peerDeviceId)
        when (outcome) {
            is SignedGroups.RotationOutcome.Applied -> {
                if (outcome.needsSecret) {
                    if (groupGate.allows(frame.groupId, peerDeviceId, GroupTraffic.CHAT)) {
                        groupTransportSink?.send(
                            peerDeviceId,
                            GroupWireFrame.GsSecretRequest(
                                groupId = frame.groupId,
                                from = localDeviceId,
                                epoch = outcome.rotation.newEpoch,
                            ),
                        )
                    }
                }
                if (outcome.reRotated != null) {
                    broadcastRotation(frame.groupId, outcome.reRotated)
                }
            }
            is SignedGroups.RotationOutcome.WonConcurrently -> {
                groupTransportSink?.send(
                    peerDeviceId,
                    GroupWireFrame.GsStale(
                        groupId = frame.groupId,
                        from = localDeviceId,
                        epoch = outcome.winningRotation.newEpoch,
                        rotation = outcome.winningRotation,
                    ),
                )
            }
            is SignedGroups.RotationOutcome.Ignored -> Unit
        }
    }

    private suspend fun handleInboundGsSecretRequest(peerDeviceId: String, frame: GroupWireFrame.GsSecretRequest) {
        if (peerDeviceId != frame.from) return
        // Check allows(CHAT) AT THAT MOMENT (task 3)
        if (!groupGate.allows(frame.groupId, peerDeviceId, GroupTraffic.CHAT)) {
            FlashLog.w("CHAT", "SECURITY: GsSecretRequest refused: not allowed CHAT at this moment (group=${frame.groupId} peer=$peerDeviceId)")
            return
        }

        // L-IF-42: Allow an active current member (including one re-admitted after an earlier removal) to receive
        // the current secret; refuse inactive peers and stale historical epochs from which they were excluded.
        val activeMember = groupMemberDao?.member(frame.groupId, peerDeviceId)?.takeIf { it.isActive }
        if (activeMember == null) {
            FlashLog.w("CHAT", "SECURITY: GsSecretRequest refused: peer $peerDeviceId is not an active member of ${frame.groupId}")
            return
        }
        val rotations = groupRotationDao?.getAllForGroup(frame.groupId).orEmpty()
        val latestEpoch = rotations.maxOfOrNull { it.newEpoch }
        val excludedFromStaleEpoch = latestEpoch != null && frame.epoch < latestEpoch && rotations.any { rot ->
            rot.newEpoch == frame.epoch && rot.removedIds.split(',').map { it.trim() }.contains(peerDeviceId)
        }
        if (excludedFromStaleEpoch) {
            FlashLog.w("CHAT", "SECURITY: GsSecretRequest refused: peer $peerDeviceId was excluded from stale epoch ${frame.epoch} of ${frame.groupId}")
            return
        }

        val secretStore = groupSecretStore ?: return
        val record = secretStore.get(frame.groupId, frame.epoch) ?: return
        val response = GroupWireFrame.GsSecret(
            groupId = frame.groupId,
            from = localDeviceId,
            epoch = frame.epoch,
            secret = record.secret.toByteArray(),
        )
        groupTransportSink?.send(peerDeviceId, response)
    }

    private suspend fun handleInboundGsSecret(peerDeviceId: String, frame: GroupWireFrame.GsSecret) {
        if (peerDeviceId != frame.from) return
        if (!groupGate.allows(frame.groupId, peerDeviceId, GroupTraffic.CHAT)) {
            FlashLog.w("CHAT", "SECURITY: GsSecret dropped: peer $peerDeviceId not allowed CHAT at this moment (group=${frame.groupId})")
            return
        }
        if (frame.secret.size != GroupSecret.SECRET_SIZE_BYTES) {
            FlashLog.w("CHAT", "GsSecret dropped: invalid secret size (${frame.secret.size})")
            return
        }

        val rotationDao = groupRotationDao ?: return
        val rotation = rotationDao.getByGroupAndEpoch(frame.groupId, frame.epoch) ?: run {
            FlashLog.w("CHAT", "GsSecret dropped: no rotation notice for group=${frame.groupId} epoch=${frame.epoch}")
            return
        }

        val candidateSecret = GroupSecret.fromBytes(frame.secret)
        val matches = GroupSecretCommit.matchesHex(
            commitHex = rotation.commit,
            groupId = frame.groupId,
            epoch = frame.epoch,
            secret = candidateSecret,
        )
        if (!matches) {
            FlashLog.w("CHAT", "SECURITY: GsSecret commit check failed for group=${frame.groupId} epoch=${frame.epoch} from=$peerDeviceId")
            return
        }

        val secretStore = groupSecretStore ?: return
        val now = timeSource.nowMs()
        val record = StoredGroupSecret(
            groupId = frame.groupId,
            epoch = frame.epoch,
            secret = candidateSecret,
            commit = rotation.commit,
            source = GroupSecretSource.HANDOVER,
            receivedAtMs = now,
        )
        secretStore.put(record)
        FlashLog.i("CHAT", "Stored handed-over group secret: group=${frame.groupId} epoch=${frame.epoch} from=$peerDeviceId")
    }

    private suspend fun handleInboundJoinRequest(peerDeviceId: String, frame: GroupWireFrame.GsJoinRequest) {
        val crypto = groupCrypto ?: return
        val members = groupMemberDao ?: return
        val isDirect = (peerDeviceId == frame.subjectId)

        if (isDirect) {
            // Direct request from joiner
            // 1. Session must have proved knowledge of group secret (GINV-2)
            if (groupProofSessions?.hasProved(peerDeviceId, frame.groupId) != true) {
                FlashLog.w("CHAT", "SECURITY: GsJoinRequest dropped: session $peerDeviceId has not proved group ${frame.groupId}")
                return
            }
            // 2. subjectKey must be the live session key
            val liveKey = peerIdentityKey(peerDeviceId)
            if (liveKey == null || liveKey.isEmpty()) {
                FlashLog.w("CHAT", "SECURITY: GsJoinRequest dropped: no live key for $peerDeviceId")
                return
            }
            val encodedLiveKey = GroupCanonical.encode(liveKey)
            if (frame.subjectKey != encodedLiveKey) {
                FlashLog.w("CHAT", "SECURITY: GsJoinRequest dropped: subjectKey does not match live key for $peerDeviceId")
                return
            }
        } else {
            // Forwarded request from another peer - forwarder must be an active group member
            val forwarder = members.member(frame.groupId, peerDeviceId)
            if (forwarder?.isActive != true) {
                FlashLog.w("CHAT", "SECURITY: GsJoinRequest dropped: forwarder $peerDeviceId is not active member of ${frame.groupId}")
                return
            }
        }

        // Verify cryptographic signature against subjectKey (joiner's key)
        val subjectKeyBytes = GroupCanonical.decode(frame.subjectKey) ?: return
        val sigBytes = GroupCanonical.decode(frame.signature) ?: return
        val reqBytes = GroupCanonical.joinRequestBytes(
            groupId = frame.groupId,
            epoch = frame.epoch,
            subjectId = frame.subjectId,
            subjectKeyBase64 = frame.subjectKey,
            label = frame.label,
            requestedAtMs = frame.requestedAtMs,
        ) ?: return
        if (!crypto.verify(sigBytes, reqBytes, subjectKeyBytes)) {
            FlashLog.w("CHAT", "SECURITY: GsJoinRequest dropped: invalid signature from ${frame.subjectId}")
            return
        }

        // A device that is already an active member asks again: its approval never reached it (it was offline or the
        // link dropped when the admin approved). Do not turn the row back into a pending request or notify again;
        // hand it the roster, which is what completes its join.
        val alreadyMember = members.member(frame.groupId, frame.subjectId)
        if (alreadyMember?.isActive == true && alreadyMember.subjectKey == frame.subjectKey) {
            FlashLog.i("GROUP", "Join request from ${frame.subjectId} for ${frame.groupId}: already a member, resending the roster")
            if (isDirect) {
                signedGroups?.bundleFor(frame.groupId)?.let { groupTransportSink?.send(peerDeviceId, it) }
            }
            return
        }
        val self = members.member(frame.groupId, localDeviceId)?.takeIf { it.isActive }
        val isOwner = conversationDao.get(frame.groupId)?.groupCreatedBy == localDeviceId
        val isAdmin = isOwner || self?.role == "admin"

        // Do not overwrite an already-decided identical join request back to PENDING on reconnect/re-forward (L-IF-22).
        val existingReq = groupJoinRequestDao?.get(frame.groupId, frame.subjectId, frame.subjectKey)
        if (existingReq != null && existingReq.requestedAtMs == frame.requestedAtMs) {
            if (existingReq.state == "REFUSED") {
                if (isAdmin) {
                    val decAt = existingReq.decidedAtMs ?: timeSource.nowMs()
                    val decBy = existingReq.decidedBy ?: localDeviceId
                    val decBytes = GroupCanonical.joinDecisionBytes(frame.groupId, frame.subjectId, false, "refused", decBy, decAt)
                    val decSig = if (decBy == localDeviceId && decBytes != null) {
                        GroupCanonical.encode(crypto.sign(decBytes))
                    } else {
                        ""
                    }
                    if (decSig.isNotEmpty()) {
                        val refusal = GroupWireFrame.GsJoinDecision(
                            groupId = frame.groupId,
                            from = localDeviceId,
                            subjectId = frame.subjectId,
                            approved = false,
                            reason = "refused",
                            decidedBy = decBy,
                            decidedAtMs = decAt,
                            signature = decSig,
                            charter = signedGroups?.charterFor(frame.groupId),
                            adminCert = signedGroups?.activeAdminCert(frame.groupId, localDeviceId),
                        )
                        groupTransportSink?.send(peerDeviceId, refusal)
                    }
                }
                return
            }
            if (existingReq.state == "APPROVED") {
                if (!isDirect && isAdmin) {
                    signedGroups?.bundleFor(frame.groupId)?.let { groupTransportSink?.send(peerDeviceId, it) }
                }
                return
            }
        }
        FlashLog.i("GROUP", "Join request accepted for review: group=${frame.groupId} subject=${frame.subjectId} direct=$isDirect via=$peerDeviceId")

        // 5. Reply GsRosterPreview to joiner if direct
        if (isDirect) {
            val conversation = conversationDao.get(frame.groupId)
            if (conversation != null && conversation.groupProto == GroupPolicy.V2_PROTOCOL) {
                val active = members.activeMembers(frame.groupId)
                val charter = GroupCharter(
                    groupId = frame.groupId,
                    name = conversation.title,
                    ownerId = conversation.groupCreatedBy ?: "",
                    ownerKey = conversation.groupOwnerKey ?: "",
                    createdAt = conversation.groupCreatedAt ?: 0L,
                    nonce = conversation.groupNonce ?: "",
                    proto = conversation.groupProto,
                    sig = conversation.groupCharterSig ?: "",
                )
                val preview = GroupWireFrame.GsRosterPreview(
                    groupId = frame.groupId,
                    from = localDeviceId,
                    charter = charter,
                    memberCount = active.size,
                    // Builds before ERROR-1185 cannot read a preview with more names; `memberCount` says how many there are.
                    memberNames = active.take(GroupPolicy.MAX_PREVIEW_NAMES).map { it.displayName },
                )
                groupTransportSink?.send(peerDeviceId, preview)
            }
        }

        // 6. Store request in group_join_request
        val entity = GroupJoinRequestEntity(
            groupId = frame.groupId,
            subjectId = frame.subjectId,
            subjectKey = frame.subjectKey,
            label = frame.label,
            requestSig = frame.signature,
            viaPeerId = peerDeviceId,
            requestedAtMs = frame.requestedAtMs,
            state = "PENDING",
            decidedBy = null,
            decidedAtMs = null,
        )
        groupJoinRequestDao?.upsert(entity)

        // 7. Check if this device is admin/owner
        if (isAdmin) {
            // Under policy "open", auto-approve UNLESS tombstoned (GINV-5) or group is full
            val isTombstoned = members.member(frame.groupId, frame.subjectId)?.let {
                !it.isActive && it.subjectKey == frame.subjectKey
            } == true
            val activeCount = members.activeMembers(frame.groupId).size
            val maxMembers = signedGroups?.currentSettings(frame.groupId)?.maxMembers ?: GroupPolicy.MAX_MEMBERS_V2
            if (activeCount >= maxMembers) {
                refuseJoinRequest(frame.groupId, frame.subjectId, reason = "full")
            } else if (!isTombstoned && isGroupJoinOpen(frame.groupId)) {
                approveJoinRequest(frame.groupId, frame.subjectId)
            } else {
                val groupTitle = conversationDao.get(frame.groupId)?.title ?: "Group"
                onJoinRequestNotification?.invoke(frame.groupId, groupTitle, frame.label)
                touchConversationRefresh()
            }
        } else {
            // Forward signed request to every admin this device has an active session with
            forwardJoinRequestToAdmins(frame)
        }
    }

    private suspend fun handleInboundJoinDecision(peerDeviceId: String, frame: GroupWireFrame.GsJoinDecision) {
        if (frame.subjectId == localDeviceId) {
            val invite = groupInviteDao?.getByGroupId(frame.groupId)
            if (invite == null) {
                FlashLog.w("CHAT", "Group join decision ignored: no invite stored for ${frame.groupId} (from $peerDeviceId)")
                return
            }
            if (!verifyJoinDecisionSignature(peerDeviceId, frame, invite)) {
                return
            }
            if (!frame.approved) {
                groupInviteDao.updateState(frame.groupId, "REFUSED")
                acceptedInviteGroupIds.remove(frame.groupId)
                groupVouching?.revoke(invite.inviterId, frame.groupId)
                groupSecretStore?.forget(frame.groupId)
                pendingInviteHints.remove(frame.groupId)
                hintsExhausted.remove(frame.groupId)
                FlashLog.i("CHAT", "Group join request refused: ${frame.reason} for ${frame.groupId}")
                touchConversationRefresh()
            } else {
                if (invite.state != "REFUSED" && invite.state != "ABANDONED") {
                    groupInviteDao.updateState(frame.groupId, "APPROVED")
                }
                FlashLog.i("CHAT", "Group join request approved for ${frame.groupId}")
            }
            return
        }

        // L-IF-21 / L-IF-22: Non-admin forwarding member relays authenticated admin decision to subjectId.
        val selfActive = groupMemberDao?.member(frame.groupId, localDeviceId)?.isActive == true
        if (!selfActive) return
        if (!verifyJoinDecisionSignature(peerDeviceId, frame, invite = null)) {
            return
        }
        val targetState = if (frame.approved) "APPROVED" else "REFUSED"
        val matchingRequests = groupJoinRequestDao?.getAllForGroup(frame.groupId)
            ?.filter { it.subjectId == frame.subjectId && it.state == "PENDING" }
            .orEmpty()
        for (req in matchingRequests) {
            groupJoinRequestDao?.updateDecision(
                frame.groupId,
                req.subjectId,
                req.subjectKey,
                targetState,
                frame.decidedBy,
                frame.decidedAtMs,
            )
        }
        val relayed = frame.copy(from = localDeviceId)
        val sentDecision = groupTransportSink?.send(frame.subjectId, relayed) == true
        if (frame.approved) {
            signedGroups?.bundleFor(frame.groupId)?.let { bundle ->
                groupTransportSink?.send(frame.subjectId, bundle)
            }
        }
        if (!sentDecision) {
            pendingRelayedDecisions[frame.subjectId to frame.groupId] = relayed
        } else {
            pendingRelayedDecisions.remove(frame.subjectId to frame.groupId)
        }
        FlashLog.i("GROUP", "Relayed GsJoinDecision for group=${frame.groupId} subject=${frame.subjectId} approved=${frame.approved} delivered=$sentDecision")
    }

    private suspend fun handleInboundRosterPreview(peerDeviceId: String, frame: GroupWireFrame.GsRosterPreview) {
        val invite = groupInviteDao?.getByGroupId(frame.groupId) ?: return
        if (invite.state == "REFUSED" || invite.state == "ABANDONED") return
        val signed = signedGroups ?: return
        val err = signed.checkCharter(frame.charter)
        if (err != null) {
            FlashLog.w("CHAT", "SECURITY: GsRosterPreview charter invalid: $err from $peerDeviceId")
            return
        }
        previewChartersByGroup[frame.groupId] = frame.charter
        FlashLog.i("CHAT", "Received GsRosterPreview for ${frame.groupId}: ${frame.memberCount} members")
    }

    private suspend fun onPeerSessionUp(peerId: String) {
        if (FlashLookCodec.FEATURE in peerFeatures(peerId)) lookPeers.add(peerId) else lookPeers.remove(peerId)
        offerHubRostersTo(peerId)
        triggerProofForPendingInvites(peerId)
        // Deliver any relayed join decisions queued for this subject while disconnected (L-IF-21/22).
        val queuedDecisionKeys = pendingRelayedDecisions.toMap().keys.filter { it.first == peerId }
        for (key in queuedDecisionKeys) {
            val decision = pendingRelayedDecisions[key] ?: continue
            if (decision.approved) {
                signedGroups?.bundleFor(decision.groupId)?.let { bundle ->
                    groupTransportSink?.send(peerId, bundle)
                }
            }
            if (groupTransportSink?.send(peerId, decision) == true) {
                pendingRelayedDecisions.remove(key)
            }
        }
        // Forward any pending join requests where peerId is an admin in that group
        val pendingRequests = groupJoinRequestDao?.getAll()?.filter { it.state == "PENDING" } ?: emptyList()
        val members = groupMemberDao ?: return
        for (req in pendingRequests) {
            val adminRow = members.member(req.groupId, peerId)
            val conversation = conversationDao.get(req.groupId)
            val isOwner = conversation?.groupCreatedBy == peerId
            val isAdmin = isOwner || (adminRow?.isActive == true && (adminRow.role == "owner" || adminRow.role == "admin"))
            if (isAdmin) {
                val frame = GroupWireFrame.GsJoinRequest(
                    groupId = req.groupId,
                    from = localDeviceId,
                    epoch = groupSecretStore?.current(req.groupId)?.epoch ?: 1L,
                    subjectId = req.subjectId,
                    subjectKey = req.subjectKey,
                    label = req.label,
                    requestedAtMs = req.requestedAtMs,
                    signature = req.requestSig,
                )
                groupTransportSink?.send(peerId, frame)
            }
        }
    }

    private suspend fun triggerProofForPendingInvites(peerId: String) {
        val pending = groupInviteDao?.getAll()?.filter {
            // INVALID is retried: the proof failed when last tried, which a reconnect may cure. STALE is not: the
            // secret in the link is older than the group's and only a new link helps.
            it.state == "PENDING_CONTACT" || it.state == "PENDING_APPROVAL" || it.state == "INVALID"
        } ?: emptyList()
        if (pending.isEmpty()) return
        if (!peerFeatures(peerId).contains("gs1")) {
            FlashLog.i("GROUP", "No invite proof with peer=$peerId: it does not advertise gs1 (${pending.size} invite(s) waiting)")
            return
        }
        for (invite in pending) {
            val key = peerId to invite.groupId
            // Joining triggers this from two places at once (the accept itself and the hint dialer that finds the
            // inviter already connected). One proof per pair is enough; the other trigger has nothing to add.
            if (!inviteProofsInFlight.add(key)) {
                FlashLog.i("GROUP", "Invite proof already running: group=${invite.groupId} peer=$peerId")
                continue
            }
            try {
                val secretRecord = groupSecretStore?.current(invite.groupId)
                if (secretRecord == null) {
                    FlashLog.w("GROUP", "No stored secret for pending invite group=${invite.groupId}; cannot prove to peer=$peerId")
                    continue
                }
                val result = groupProofSessions?.initiateProof(peerId, invite.groupId, secretRecord.epoch)
                FlashLog.i("GROUP", "Invite proof: group=${invite.groupId} peer=$peerId epoch=${secretRecord.epoch} result=$result")
                when (result) {
                    GroupProofResult.OK -> {
                        inviteProofRetries.remove(key)
                        sendJoinRequest(peerId, invite.groupId, secretRecord.epoch)
                    }
                    GroupProofResult.FAILED -> scheduleInviteProofRetry(peerId, invite.groupId, failed = true)
                    GroupProofResult.TIMEOUT -> scheduleInviteProofRetry(peerId, invite.groupId, failed = false)
                    GroupProofResult.STALE -> markInviteDead(invite.groupId, "STALE")
                    GroupProofResult.UNSUPPORTED, null -> Unit
                }
            } finally {
                inviteProofsInFlight.remove(key)
            }
        }
    }

    /**
     * A proof that failed or timed out while the inviter is still connected is tried again a few times: nothing else
     * would retry it until the next reconnect, and the joiner would sit on "waiting" with no request ever sent.
     */
    private fun scheduleInviteProofRetry(peerId: String, groupId: String, failed: Boolean) {
        val key = peerId to groupId
        val attempt = (inviteProofRetries[key] ?: 0) + 1
        if (attempt > INVITE_PROOF_MAX_RETRIES) {
            inviteProofRetries.remove(key)
            FlashLog.w("GROUP", "Invite proof gave up after ${attempt - 1} retries: group=$groupId peer=$peerId failed=$failed")
            // A proof the peer answered and rejected says the link no longer matches the group; a proof that only timed
            // out says nothing about the link, so the joiner keeps waiting.
            if (failed) scope.launch(ioDispatcher) { markInviteDead(groupId, "INVALID") }
            return
        }
        inviteProofRetries[key] = attempt
        scope.launch(ioDispatcher) {
            delay(INVITE_PROOF_RETRY_DELAY_MS * attempt)
            if (isPeerOnline(peerId)) {
                FlashLog.i("GROUP", "Retrying invite proof ($attempt/$INVITE_PROOF_MAX_RETRIES): group=$groupId peer=$peerId")
                triggerProofForPendingInvites(peerId)
            }
        }
    }

    /**
     * The invite can not complete as it is: [state] is `STALE` (the group's secret moved on since the link was made;
     * only a new link helps) or `INVALID` (the peer rejected the proof; retried when a peer reconnects). The joiner is
     * told in words instead of waiting for ever.
     */
    private suspend fun markInviteDead(groupId: String, state: String) {
        val invite = groupInviteDao?.getByGroupId(groupId) ?: return
        if (invite.state == "JOINED" || invite.state == "REFUSED" || invite.state == "ABANDONED") return
        groupInviteDao.updateState(groupId, state)
        pendingInviteHints.remove(groupId)
        hintsExhausted.remove(groupId)
        if (state == "STALE") {
            acceptedInviteGroupIds.remove(groupId)
            groupVouching?.revoke(invite.inviterId, groupId)
            groupSecretStore?.forget(groupId)
        }
        FlashLog.w("GROUP", "Invite can not complete: group=$groupId state=$state")
        touchConversationRefresh()
    }

    private suspend fun sendJoinRequest(peerId: String, groupId: String, epoch: Long) {
        val crypto = groupCrypto ?: return
        val now = timeSource.nowMs()
        val subjectKeyStr = GroupCanonical.encode(crypto.publicKey)
        val bytes = GroupCanonical.joinRequestBytes(
            groupId = groupId,
            epoch = epoch,
            subjectId = localDeviceId,
            subjectKeyBase64 = subjectKeyStr,
            label = localDisplayName,
            requestedAtMs = now,
        ) ?: return
        val sig = GroupCanonical.encode(crypto.sign(bytes))
        val req = GroupWireFrame.GsJoinRequest(
            groupId = groupId,
            from = localDeviceId,
            epoch = epoch,
            subjectId = localDeviceId,
            subjectKey = subjectKeyStr,
            label = localDisplayName,
            requestedAtMs = now,
            signature = sig,
        )
        val sent = groupTransportSink?.send(peerId, req)
        FlashLog.i("GROUP", "Join request sent: group=$groupId to=$peerId delivered=$sent")
        groupInviteDao?.updateState(groupId, "PENDING_APPROVAL")
    }

    private suspend fun forwardJoinRequestToAdmins(req: GroupWireFrame.GsJoinRequest) {
        val members = groupMemberDao ?: return
        val active = members.activeMembers(req.groupId)
        val adminIds = active.filter { it.role == "owner" || it.role == "admin" }.map { it.deviceId }
        val forwarded = req.copy(from = localDeviceId)
        for (adminId in adminIds) {
            if (adminId != localDeviceId) {
                groupTransportSink?.send(adminId, forwarded)
            }
        }
    }

    /** ERROR-117: keeps the origin's offer for [messageId] unless an announcement already stored one (that one is signed over the row's `sentAt`). */
    override fun recordSwarmOffer(messageId: String, root: String, pieceSize: Int, rootSig: String) {
        if (pendingSwarmOffers[messageId] == null) pendingSwarmOffers[messageId] = Triple(root, pieceSize, rootSig)
    }

    override fun getRecipientTransferIds(messageId: String): Set<String> =
        groupMessageTransfers[messageId]?.toSet().orEmpty()

    /**
     * F4 sender side: announces the host-supplied group media identity to one active recipient.
     * The host then passes the same transferId/wireFileId to the transfer repository, preserving
     * one shared group message id while keeping transfer ids recipient-specific.
     */
    override suspend fun beginGroupAttachment(
        groupId: String,
        recipientDeviceId: String,
        messageId: String,
        transferId: String,
        wireFileId: String,
        fileName: String,
        mimeType: String,
        sizeBytes: Long,
    ): Boolean = beginGroupAttachment(
        groupId = groupId,
        recipientDeviceId = recipientDeviceId,
        messageId = messageId,
        transferId = transferId,
        wireFileId = wireFileId,
        fileName = fileName,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        root = null,
        pieceSize = null,
        swarm = null,
        rootSig = null,
    )

    override suspend fun beginGroupAttachment(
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
    ): Boolean {
        if (messageId.isBlank() || transferId.isBlank() || wireFileId.isBlank()) return false
        val members = groupMemberDao ?: return false
        // ERROR-117: a swarm offer goes to any active member this device trusts in the group, paired or vouched (the
        // swarm gate admits both); a whole-file push stays paired-only (ADR-044 E3), because the transfer layer would
        // refuse an unpaired sender's bytes.
        val allowed = if (swarm == 1 && root != null && pieceSize != null) {
            isActiveGroupMember(members, groupId, recipientDeviceId)
        } else {
            isActiveTrustedMember(members, groupId, recipientDeviceId)
        }
        if (!allowed) return false
        groupMessageTransfers.getOrPut(messageId) { SyncSet() }.add(transferId)
        transferToGroupMessage[transferId] = messageId
        val existing = messageDao.getByLocalId(messageId)
        val (sentAt, signature) = if (existing != null) {
            existing.sentAt to existing.groupSig
        } else {
            val cached = pendingGroupAttachmentSignatures[messageId]
            if (cached != null) {
                cached
            } else {
                val now = timeSource.nowMs()
                val sig = if (isV2Group(groupId)) {
                    signedGroups?.signMessage(groupId, messageId, now, null, null, "")
                } else {
                    null
                }
                val pair = now to sig
                pendingGroupAttachmentSignatures[messageId] = pair
                pair
            }
        }
        // ERROR-108: the announcement signature must cover THIS message's sentAt, which only this layer knows. The one the
        // origin made when it registered the file used its own clock a moment earlier, so a receiver, which checks it
        // against the frame's sentAt, could not verify it and refused the offer. Sign here; fall back to the host's
        // signature only on a device that cannot sign (the receiver then has nothing to verify against either).
        val offerSig = if (swarm == 1 && root != null && pieceSize != null) {
            signedGroups?.signSwarmAnnouncement(groupId, messageId, root, sizeBytes, fileName, mimeType, sentAt) ?: rootSig
        } else {
            rootSig
        }
        if (swarm == 1 && root != null && pieceSize != null && offerSig != null) {
            pendingSwarmOffers[messageId] = Triple(root, pieceSize, offerSig)
        }
        return groupTransportSink?.send(
            recipientDeviceId,
            GroupWireFrame.GroupMedia(
                groupId = groupId,
                messageId = messageId,
                transferId = transferId,
                wireFileId = wireFileId,
                from = localDeviceId,
                senderName = localDisplayName,
                fileName = fileName,
                mimeType = mimeType,
                sizeBytes = sizeBytes,
                sentAt = sentAt,
                signature = signature,
                root = root,
                pieceSize = pieceSize,
                swarm = swarm,
                rootSig = offerSig,
            ),
        ) == true
    }

    // ------------------------------------------------------------------ F7: late-join heal

    /**
     * F7: ask every other active member of [groupId] to push the history this device lacks.
     *
     * Fires when this device has just learned it is a member of a group it did not know (the F2
     * `State` bootstrap). Its catch-up cursor is empty, so the request asks for the whole history;
     * each holder answers with the messages IT owns, which is why the request goes to every member
     * and not just to the peer that bootstrapped us.
     */
    internal fun requestGroupCatchUp(groupId: String, newlyJoined: Boolean = true) {
        scope.launch(ioDispatcher) {
            val members = groupMemberDao ?: return@launch
            // ADR-100: a member that has just joined and holds no message yet is asked first how much history it wants.
            if (!historyMayBeRequested(groupId, newlyJoined)) return@launch
            val others = members.activeMembers(groupId)
                .map { it.deviceId }
                .filter { it != localDeviceId }
            FlashProbe.emit("group.catchup.request", "group" to FlashProbe.short(groupId), "to" to others.size, "why" to "bootstrap")
            catchUpFrom(groupId, others)
        }
    }

    /**
     * F7: hand [peerDeviceId] a fresh `State` for every group we both belong to.
     *
     * Membership frames have no delivery table: `Add`/`State` are handed to the transport once and
     * dropped when the target has no live session, which leaves that target permanently unaware of
     * a member who joined while it was offline - and, because the inbound message gate requires
     * active membership, permanently unable to receive that member's messages either. Re-sending
     * the roster on every session-up edge makes the group converge without a durable queue.
     */
    public fun reconcileGroupMembership(peerDeviceId: String) {
        scope.launch(ioDispatcher) {
            val members = groupMemberDao ?: return@launch
            val groupIds = members.activeGroupIdsFor(localDeviceId)
            for (groupId in groupIds) {
                val peer = members.member(groupId, peerDeviceId) ?: continue
                if (!peer.isActive) {
                    // A device the owner removed while it was offline hears of it here: a member never sends a roster to
                    // an inactive peer, and that peer (still thinking it belongs) is ignored when it sends its own, so
                    // without this it would wait for the group forever. Only the owner's tombstone travels this way.
                    if (isV2Group(groupId)) {
                        signedGroups?.removalNoticeFor(groupId, peerDeviceId)?.let { groupTransportSink?.send(peerDeviceId, it) }
                    }
                    continue
                }
                if (isV2Group(groupId)) {
                    // A v2 group reconciles with its signed roster (charter + every cert, tombstones included).
                    signedGroups?.bundleFor(groupId)?.let { groupTransportSink?.send(peerDeviceId, it) }
                    val latestRot = groupRotationDao?.getLatestForGroup(groupId)
                    val currentSec = groupSecretStore?.current(groupId)
                    if (latestRot != null && (currentSec?.epoch ?: 0L) < latestRot.newEpoch) {
                        if (groupGate.allows(groupId, peerDeviceId, GroupTraffic.CHAT)) {
                            groupTransportSink?.send(
                                peerDeviceId,
                                GroupWireFrame.GsSecretRequest(groupId, localDeviceId, latestRot.newEpoch),
                            )
                        }
                    }
                    continue
                }
                val state = buildStateFrame(groupId) ?: continue
                groupTransportSink?.send(peerDeviceId, state)
            }
        }
    }

    /**
     * The F2 `State` frame for [groupId] as this device currently knows it. The frame's version and
     * creator are only a fallback: the receiver keeps its own conversation provenance.
     */
    private suspend fun buildStateFrame(groupId: String): GroupWireFrame.State? {
        val members = groupMemberDao ?: return null
        val conversation = conversationDao.get(groupId) ?: return null
        val rows = members.allMembers(groupId)
        val active = rows.filter { it.isActive }
        if (active.isEmpty()) return null
        // ADR-044 V1a (F-5): leave tombstones travel too, newest first, so a member that was
        // offline when someone left stops treating them as a member. The wire codec (and every
        // shipped client) rejects a roster above MAX_MEMBERS, so tombstones only fill what the
        // active members leave free; a full group carries none.
        val tombstones = rows.filter { !it.isActive }
            .sortedByDescending { it.membershipVersion }
            .take((GroupPolicy.MAX_MEMBERS - active.size).coerceAtLeast(0))
        val roster = active + tombstones
        return GroupWireFrame.State(
            groupId = groupId,
            from = localDeviceId,
            operationId = UuidIdGenerator.newId(),
            membershipVersion = timeSource.nowMs(),
            name = conversation.title.ifBlank { groupId },
            creatorId = conversation.groupCreatedBy ?: localDeviceId,
            members = roster.map { member ->
                GroupWireFrame.RosterEntry(
                    deviceId = member.deviceId,
                    displayName = member.displayName,
                    role = member.role,
                    joinedAt = member.joinedAt,
                    membershipVersion = member.membershipVersion,
                    operationId = member.operationId,
                    isActive = member.isActive,
                )
            },
        )
    }

    /**
     * One F3 catch-up request for a single (group, peer) pair - the existing wire shape. True when a request was handed to the
     * transport (a live session took it); false when none must be sent (the join card is still up, a window of nothing) or the
     * peer has no session, so the caller can move on to the next holder.
     */
    private suspend fun sendSyncRequestFor(peerDeviceId: String, groupId: String): Boolean {
        val historyDao = groupHistoryDao
        val newest = messageDao.historyBefore(groupId, Long.MAX_VALUE, "\uFFFF", limit = 1).firstOrNull()
        if (historyDao != null) {
            // ADR-100: a windowed request that continues from the contiguous watermark of the asked holder.
            val now = timeSource.nowMs()
            val state = historyDao.state(groupId)
            val watermarkRow = historyDao.watermark(groupId, peerDeviceId)
            // G1: "returning" is a fact about the ASKED holder (when it last served this device), not about the group:
            // one holder finishing used to shrink every other holder's window to the 7-day floor.
            val choice = GroupHistoryPolicy.requestFor(
                historyCeilingOf(groupId), state?.toRequestState(watermarkRow?.updatedAtMs ?: 0L), now,
            ) ?: return false
            val watermark = watermarkRow?.let { GroupSyncCursor(it.sentAt, it.messageId) }
            // Without a watermark the request asks from the window floor, so a gap below the newest local row (defect S1)
            // is asked for. A holder that has sent a page marker is known to page, so it always is. One that has not
            // (an older build, or a first page that died) gets at most [SYNC_FLOOR_ATTEMPTS] such requests per process,
            // then the newest local row is the cursor again, which is exactly the pre-ADR-100 traffic.
            val holderKey = "$groupId|$peerDeviceId"
            val attempts = (syncFloorAttempts[holderKey] ?: 0)
            val firstFromFloor = watermark == null && (syncPagedHolders.contains(holderKey) || attempts < SYNC_FLOOR_ATTEMPTS)
            val newestCursor = newest?.let { GroupSyncCursor(it.sentAt, it.localId) }
            val start = GroupHistoryPolicy.requestStart(watermark, if (firstFromFloor) null else newestCursor, now, choice.messageWindowMs)
            val sent = sendHistoryRequest(peerDeviceId, groupId, start, choice, continuation = false, pageNo = 0)
            // ERROR-1122: only handoffs accepted by a live session spend the safe window-floor budget.
            if (sent && watermark == null && !syncPagedHolders.contains(holderKey)) {
                syncFloorAttempts[holderKey] = attempts + 1
            }
            return sent
        }
        val tier = syncTier()
        val (maxPerSecond, maxTotal) = GroupPolicy.syncLimits(tier)
        val syncId = UuidIdGenerator.newId()
        // Recorded BEFORE the send so a fast answer cannot beat the ledger entry (F-4).
        recordOutgoingSync(syncId, groupId, peerDeviceId)
        return groupTransportSink?.send(
            peerDeviceId,
            GroupWireFrame.SyncRequest(
                groupId = groupId,
                syncId = syncId,
                from = localDeviceId,
                sinceSentAt = newest?.sentAt ?: 0L,
                sinceMessageId = newest?.localId ?: "",
                tier = tier,
                maxPerSecond = maxPerSecond,
                maxTotal = maxTotal,
            ),
        ) ?: false
    }

    /** One windowed catch-up request (ADR-100); the legacy request above is the same frame without the window keys. */
    private suspend fun sendHistoryRequest(
        peerDeviceId: String,
        groupId: String,
        start: GroupSyncCursor,
        choice: GroupHistoryChoice,
        continuation: Boolean,
        pageNo: Int,
    ): Boolean {
        val tier = syncTier()
        val (maxPerSecond, maxTotal) = GroupPolicy.syncLimits(tier)
        val syncId = UuidIdGenerator.newId()
        recordOutgoingSync(syncId, groupId, peerDeviceId, choice.messageWindowMs, choice.includeFiles, pageNo)
        FlashProbe.emit(
            "group.catchup.request",
            "group" to FlashProbe.short(groupId),
            "to" to FlashProbe.short(peerDeviceId),
            "why" to if (continuation) "page" else "session",
            "windowMs" to choice.messageWindowMs,
            "files" to choice.includeFiles,
            "page" to pageNo,
        )
        return groupTransportSink?.send(
            peerDeviceId,
            GroupWireFrame.SyncRequest(
                groupId = groupId,
                syncId = syncId,
                from = localDeviceId,
                sinceSentAt = start.sentAt,
                sinceMessageId = start.messageId,
                tier = tier,
                maxPerSecond = maxPerSecond,
                maxTotal = maxTotal,
                windowMs = choice.messageWindowMs,
                includeFiles = choice.includeFiles,
                continuation = continuation,
            ),
        ) ?: false
    }

    /**
     * G1: [holderContactAtMs] is when the ASKED holder last served this device (its watermark's `updatedAtMs`, 0 when it never
     * has). The row's own group-wide `lastContactAtMs` is still written but no longer decides a window.
     */
    private fun GroupHistoryStateEntity.toRequestState(holderContactAtMs: Long) = GroupHistoryPolicy.RequestState(
        pending = cardState == HISTORY_PENDING,
        chosenWindowMs = windowMs,
        includeFiles = includeFiles,
        decidedAtMs = decidedAtMs,
        lastContactAtMs = holderContactAtMs,
        joinBoundaryAtMs = if (createdAtMs > 0L) createdAtMs else decidedAtMs,
    )

    /**
     * Asks [holders] for the history this device lacks, ONE at a time (ADR-106, review G3). Holders that wait behind the one in
     * charge are asked only if it fails, goes quiet or delivers nothing; once one delivered a complete chain the others are
     * left alone for [GroupPolicy.CATCH_UP_EPISODE_MS]. Without the history store the old one-request-per-holder shape stays.
     */
    private suspend fun catchUpFrom(groupId: String, holders: List<String>) {
        val historyDao = groupHistoryDao
        if (historyDao == null) {
            holders.forEach { sendSyncRequestFor(it, groupId) }
            return
        }
        if (holders.isEmpty()) return
        val lane = catchUpLanes.getOrPut(groupId) { CatchUpLane(catchUpStallMs) }
        // The holder served longest ago leads (never-served first): the lead rotates from episode to episode, and a row one
        // holder missed can arrive from another later. Ties are broken per requester so a crowd of new members does not all
        // ask the same device.
        val served = historyDao.watermarks(groupId).associate { it.holderId to it.updatedAtMs }
        val ordered = holders.sortedWith(compareBy<String>({ served[it] ?: 0L }, { "$localDeviceId|$it".hashCode() }))
        runLane(groupId, lane, lane.offer(ordered, timeSource.nowMs()))
    }

    /** Starts [first]; while a holder cannot be asked at all the lane moves to the next one. */
    private suspend fun runLane(groupId: String, lane: CatchUpLane, first: String?) {
        var next = first
        while (next != null) {
            if (sendSyncRequestFor(next, groupId)) {
                watchLane(groupId, lane, next)
                return
            }
            next = lane.finish(next, complete = false, nowMs = timeSource.nowMs())
        }
    }

    /** The holder in charge stopped answering (no push, no marker) for [catchUpStallMs]: the next one is asked. */
    private fun watchLane(groupId: String, lane: CatchUpLane, holder: String) {
        val holderKey = "$groupId|$holder"
        scope.launch(ioDispatcher) {
            while (true) {
                delay((catchUpStallMs / 2).coerceAtLeast(20L))
                val step = lane.checkStall(
                    holder = holder,
                    nowMs = timeSource.nowMs(),
                    expectPageMarker = syncPagedHolders.contains(holderKey),
                )
                if (!step.stillLeads) {
                    if (step.next != null) runLane(groupId, lane, step.next)
                    return@launch
                }
            }
        }
    }

    private suspend fun finishLane(groupId: String, holder: String, complete: Boolean) {
        val lane = catchUpLanes[groupId] ?: return
        runLane(groupId, lane, lane.finish(holder, complete, timeSource.nowMs()))
    }

    /** Strictly increasing, so two refreshes in the same millisecond still reach a collector (G13). */
    internal fun touchConversationRefresh() {
        val now = timeSource.nowMs()
        conversationRefreshTrigger.update { maxOf(now, it + 1L) }
    }

    /** Test view of the refresh trigger (G13). */
    internal fun conversationRefreshValue(): Long = conversationRefreshTrigger.value

    /** The signed history ceiling of [groupId]; a legacy group, or one nobody changed, has the default. */
    private suspend fun historyCeilingOf(groupId: String): GroupHistoryCeiling =
        (signedGroups?.currentSettings(groupId) ?: groupSettingsDao?.getByGroupId(groupId)?.toSettings())
            ?.historyCeiling ?: GroupHistoryCeiling.DEFAULT

    /**
     * ADR-100: false while the member has to choose how much history to load. A device that just joined a group and holds
     * no message of it gets a `PENDING` row (the join card); one that already has rows, or only re-applied a roster, is
     * a returning member and is never asked. Always true without the history store.
     */
    private suspend fun historyMayBeRequested(groupId: String, newlyJoined: Boolean): Boolean {
        val dao = groupHistoryDao ?: return true
        val existing = dao.state(groupId)
        if (existing != null) return existing.cardState != HISTORY_PENDING
        if (!newlyJoined) return true
        val hasRows = messageDao.historyBefore(groupId, Long.MAX_VALUE, "\uFFFF", limit = 1).isNotEmpty()
        if (hasRows) return true
        val now = timeSource.nowMs()
        dao.upsertState(
            GroupHistoryStateEntity(
                groupId = groupId, cardState = HISTORY_PENDING, windowMs = 0L, includeFiles = false,
                decidedAtMs = 0L, lastContactAtMs = 0L, createdAtMs = now,
            ),
        )
        FlashProbe.emit("group.history.card", "group" to FlashProbe.short(groupId), "state" to HISTORY_PENDING)
        touchConversationRefresh()
        return false
    }

    override suspend fun chooseGroupHistory(groupId: String, windowMs: Long, includeFiles: Boolean): FlashResult<Unit> =
        withContext(ioDispatcher) { storeHistoryChoice(groupId, windowMs, includeFiles, resetWatermarks = false) }

    override suspend fun skipGroupHistory(groupId: String): FlashResult<Unit> =
        withContext(ioDispatcher) { storeHistoryChoice(groupId, 0L, false, resetWatermarks = false) }

    override suspend fun loadOlderGroupHistory(groupId: String, windowMs: Long): FlashResult<Unit> =
        // Older rows lie BELOW every watermark, so they are reset and the next request starts at the new window's floor.
        withContext(ioDispatcher) { storeHistoryChoice(groupId, windowMs, true, resetWatermarks = true) }

    private suspend fun storeHistoryChoice(
        groupId: String,
        windowMs: Long,
        includeFiles: Boolean,
        resetWatermarks: Boolean,
    ): FlashResult<Unit> {
        val dao = groupHistoryDao ?: return FlashResult.Failure(FlashError.Unknown("Group history is unavailable on this device"))
        val members = groupMemberDao ?: return FlashResult.Failure(FlashError.Unknown("Group storage unavailable"))
        if (members.member(groupId, localDeviceId)?.isActive != true) {
            return FlashResult.Failure(FlashError.Unknown("You are not a member of this group"))
        }
        val now = timeSource.nowMs()
        val ceiling = historyCeilingOf(groupId)
        val previous = dao.state(groupId)
        // G8: "Load older" only widens; asking for 7 days after choosing 30 must not lower the stored window.
        val wanted = if (resetWatermarks) maxOf(windowMs, previous?.windowMs ?: 0L) else windowMs
        val choice = GroupHistoryPolicy.clamp(GroupHistoryChoice(wanted.coerceAtLeast(0L), includeFiles), ceiling)
        dao.upsertState(
            GroupHistoryStateEntity(
                groupId = groupId,
                cardState = if (choice.messageWindowMs == 0L && !choice.includeFiles) HISTORY_SKIPPED else HISTORY_DECIDED,
                windowMs = choice.messageWindowMs,
                includeFiles = choice.includeFiles,
                decidedAtMs = now,
                lastContactAtMs = 0L,
                createdAtMs = previous?.createdAtMs ?: now,
            ),
        )
        if (resetWatermarks) dao.deleteWatermarks(groupId)
        FlashProbe.emit(
            "group.history.choice", "group" to FlashProbe.short(groupId),
            "windowMs" to choice.messageWindowMs, "files" to choice.includeFiles, "ceiling" to ceiling.name,
        )
        touchConversationRefresh()
        // A new choice is a new episode, whatever the lane was doing.
        catchUpLanes[groupId]?.reset()
        scope.launch(ioDispatcher) {
            catchUpFrom(groupId, members.activeMembers(groupId).map { it.deviceId }.filter { it != localDeviceId })
        }
        return FlashResult.Success(Unit)
    }

    // ------------------------------------------------------------------ F3: FLASH_GSYNC

    /** One outstanding catch-up round this device participates in (as holder or requester). */
    private class SyncRound(
        val requestedAtMs: Long,
        val requesterIsLow: Boolean,
        val requesterMaxPerSecond: Int,
        val messageIds: SyncSet<String>,
        val acknowledgedMessageIds: SyncSet<String>,
        val claimants: SyncMap<String, GroupSyncTier>,
    ) {
        /** ADR-100: set for a windowed request; the marker the holder sends after the pushes of this page. */
        @Volatile
        var page: SyncPageInfo? = null
    }

    /** What the holder tells the requester about one page: how many rows were pushed and how many remain behind them. */
    private class SyncPageInfo(val count: Int, val remaining: Int, val more: Boolean, val end: GroupSyncCursor?)

    /** Test-observable protocol state without exposing the mutable round itself. */
    internal fun pendingSyncMessageIds(syncId: String): Set<String> =
        syncRounds[syncId]?.let { it.messageIds.toSet() - it.acknowledgedMessageIds.toSet() }.orEmpty()

    /**
     * Requests catch-up for every group this device is an active member of. Called by the host
     * on a session-up edge (and available for a manual re-sync): each known-but-offline member
     * may hold messages this device missed while it was away.
     *
     * The request is unicast to the freshly connected peer — it is one holder among several,
     * and the claim/elect protocol below fans the push out deterministically.
     */
    public fun sendGroupSyncRequests(peerDeviceId: String) {
        scope.launch(ioDispatcher) {
            val members = groupMemberDao ?: return@launch
            val groupIds = members.activeGroupIdsFor(localDeviceId)
            for (groupId in groupIds) {
                // ERROR-1129: only ask peers that are active, trusted members of this specific group.
                if (isActiveGroupMember(members, groupId, peerDeviceId)) {
                    catchUpFrom(groupId, listOf(peerDeviceId))
                }
            }
        }
    }

    /**
     * ERROR-121: the rows a catch-up may carry. The query returns the OLDEST rows after the cursor, 100 at a time, and the
     * time window used to be applied afterwards, so a member with an empty cursor (a new member) of a group with more than
     * 100 older rows received nothing: the first page held only expired rows. The read now starts at the widest window
     * (a swarm offer's 7 days) and keeps paging until it has [wanted] rows inside their own window or the history ends.
     */
    private suspend fun catchUpCandidates(
        frame: GroupWireFrame.SyncRequest,
        v2Group: Boolean,
        nowMs: Long,
        wanted: Int,
        windows: GroupHistoryWindows,
    ): CatchUpScan {
        // ADR-100: the read starts at the widest window the request may use (for an older requester that is the
        // 7-day swarm window, exactly as before) and each row is kept when it is inside the window of its own kind.
        val widest = maxOf(windows.textMs, windows.fileMs)
        if (widest <= 0L) return CatchUpScan(emptyList(), null, exhausted = true)
        val floor = GroupHistoryPolicy.floorMs(nowMs, widest)
        var sinceAt = frame.sinceSentAt
        var sinceId = frame.sinceMessageId
        if (sinceAt < floor) {
            sinceAt = floor
            sinceId = ""
        }
        val page = GroupPolicy.MAX_PENDING_SYNC_MESSAGES
        val usable = ArrayList<MessageEntity>()
        var scanEnd: GroupSyncCursor? = null
        var exhausted = false
        var pages = 0
        scan@ while (pages < GroupPolicy.MAX_CATCH_UP_PAGES) {
            val rows = messageDao.historyAfter(frame.groupId, sinceAt, sinceId, page)
            for (row in rows) {
                scanEnd = GroupSyncCursor(row.sentAt, row.localId)
                if (row.deletedAt == null &&
                    GroupHistoryPolicy.inWindow(row.sentAt, row.swarmRoot != null, nowMs, windows) &&
                    (!v2Group || row.groupSig != null)
                ) {
                    usable.add(row)
                    // The page is full: stop exactly here, so the page end is the last row it carries.
                    if (usable.size >= wanted) break@scan
                }
            }
            if (rows.size < page) {
                exhausted = true
                break
            }
            val last = rows.last()
            sinceAt = last.sentAt
            sinceId = last.localId
            pages++
        }
        return CatchUpScan(usable, scanEnd, exhausted)
    }

    /** The rows a catch-up read found, where it stopped, and whether it reached the end of this holder's history. */
    private class CatchUpScan(val usable: List<MessageEntity>, val scanEnd: GroupSyncCursor?, val exhausted: Boolean)

    /**
     * How many more rows [after] this holder would serve under [windows], counted up to
     * [GroupHistoryPolicy.MAX_REMAINING_COUNT]; `reachedEnd` is false when the bounded read stopped before the end.
     */
    private suspend fun countRemaining(
        groupId: String,
        after: GroupSyncCursor,
        v2Group: Boolean,
        nowMs: Long,
        windows: GroupHistoryWindows,
    ): Pair<Int, Boolean> {
        var sinceAt = after.sentAt
        var sinceId = after.messageId
        var counted = 0
        val page = GroupPolicy.MAX_PENDING_SYNC_MESSAGES
        var pages = 0
        while (pages < GroupPolicy.MAX_CATCH_UP_PAGES) {
            val rows = messageDao.historyAfter(groupId, sinceAt, sinceId, page)
            for (row in rows) {
                if (row.deletedAt == null &&
                    GroupHistoryPolicy.inWindow(row.sentAt, row.swarmRoot != null, nowMs, windows) &&
                    (!v2Group || row.groupSig != null)
                ) {
                    counted++
                    if (counted >= GroupHistoryPolicy.MAX_REMAINING_COUNT) return counted to false
                }
            }
            if (rows.size < page) return counted to true
            sinceAt = rows.last().sentAt
            sinceId = rows.last().localId
            pages++
        }
        return counted to false
    }

    /**
     * Holder side of a SyncRequest: compute the messages this device owns that are newer than
     * the requester's cursor (capped, TTL-bounded), record the round, and broadcast a claim so
     * the co-holders can elect a single pusher deterministically. Rank 0 pushes after the
     * claim window; rank 1 arms the backup timer; the rest stand down.
     */
    private suspend fun handleSyncRequest(frame: GroupWireFrame.SyncRequest) {
        val (maxPerSecond, maxTotal) = GroupPolicy.syncLimits(frame.tier)
        // A v2 group only relays rows that carry their author's signature; an unsigned row (an
        // attachment) could not be verified by the receiver.
        val v2Group = isV2Group(frame.groupId)
        val nowMs = timeSource.nowMs()
        // G11: a member that sends requests back to back (continuations skip the pacing delay and cost a bounded read per
        // page) is answered up to a budget per window; an honest chain sends about one request per page.
        if (!syncRequestBudget.tryConsume("${frame.groupId}|${frame.from}", 1, nowMs)) {
            FlashProbe.emit("group.sync.drop", "group" to FlashProbe.short(frame.groupId), "from" to FlashProbe.short(frame.from), "reason" to "request_rate")
            return
        }
        // ADR-100: every holder enforces the signed ceiling, whatever the requester believes it may ask for. A request
        // without a window (an older build) is served today's 24 h of text and 7 days of file offers, inside the ceiling.
        val ceiling = historyCeilingOf(frame.groupId)
        val windows = GroupHistoryPolicy.holderWindows(ceiling, frame.windowMs, frame.includeFiles)
        val paged = frame.windowMs != null
        val pageSize = if (paged) GroupHistoryPolicy.PAGE_SIZE else maxTotal.coerceAtMost(GroupPolicy.MAX_PENDING_SYNC_MESSAGES)
        val scan = catchUpCandidates(frame, v2Group, nowMs, pageSize, windows)
        val owned = GroupSyncPolicy.ownedMessages(
            messages = scan.usable,
            cursor = GroupSyncCursor(frame.sinceSentAt, frame.sinceMessageId),
            maxTotal = if (paged) pageSize else maxTotal,
            nowMs = nowMs,
            sentAt = { it.sentAt },
            messageId = { it.localId },
            deletedAt = { it.deletedAt },
            ttlMs = { if (it.swarmRoot != null) windows.fileMs else windows.textMs },
        )
        // ADR-100: what follows this page, so the requester can ask for the next one and show "N of about M".
        var pageInfo: SyncPageInfo? = null
        if (paged) {
            val end = owned.lastOrNull()?.let { GroupSyncCursor(it.sentAt, it.localId) }
            val full = owned.size >= pageSize
            val (remaining, reachedEnd) = if (full && end != null) {
                countRemaining(frame.groupId, end, v2Group, nowMs, windows)
            } else {
                0 to scan.exhausted
            }
            val more = remaining > 0 || !reachedEnd
            // A page with nothing usable in a read that stopped early still moves the requester past what was scanned.
            val pageEnd = end ?: if (more) scan.scanEnd else null
            pageInfo = SyncPageInfo(owned.size, remaining, more, pageEnd)
        }
        if (owned.isEmpty()) {
            if (pageInfo != null) sendSyncPage(frame.from, frame.groupId, frame.syncId, pageInfo, frame.keyEpoch)
            return
        }
        // The requester is who the pushes and the ack go back to.
        syncRequesters[frame.syncId] = frame.from
        val round = syncRounds.getOrPut(frame.syncId) {
            SyncRound(
                requestedAtMs = timeSource.nowMs(),
                requesterIsLow = frame.tier == GroupSyncTier.LOW,
                requesterMaxPerSecond = frame.maxPerSecond,
                messageIds = SyncSet(),
                acknowledgedMessageIds = SyncSet(),
                claimants = SyncMap(),
            )
        }
        owned.forEach { round.messageIds.add(it.localId) }
        round.page = pageInfo
        round.claimants[localDeviceId] = syncTier()
        val claim = GroupWireFrame.SyncClaim(
            groupId = frame.groupId,
            syncId = frame.syncId,
            from = localDeviceId,
            messageIds = owned.map { it.localId },
        )
        groupMemberDao?.activeMembers(frame.groupId)
            ?.filter { it.deviceId != localDeviceId }
            ?.forEach { member -> groupTransportSink?.send(member.deviceId, claim) }
        // A continuation page is the requester's next step of a request it already made, so it does not wait out the
        // backup delay again (the first request of a chain does, exactly as before).
        armBackupPush(frame.groupId, frame.syncId, if (frame.continuation) 0L else GroupPolicy.BACKUP_DELAY_MS)
    }

    private suspend fun sendSyncPage(to: String, groupId: String, syncId: String, info: SyncPageInfo, keyEpoch: Long) {
        groupTransportSink?.send(
            to,
            GroupWireFrame.SyncPage(
                groupId = groupId,
                syncId = syncId,
                from = localDeviceId,
                count = info.count,
                remaining = info.remaining,
                more = info.more,
                lastSentAt = info.end?.sentAt ?: 0L,
                lastMessageId = info.end?.messageId ?: "",
                keyEpoch = keyEpoch,
            ),
        )
    }

    /**
     * Co-holder claim for a round this device also holds: merge the claimant so the backup
     * election below sees every contender, and record any message ids it claims that this
     * device also owns.
     */
    private fun handleSyncClaim(frame: GroupWireFrame.SyncClaim) {
        val round = syncRounds[frame.syncId] ?: return
        round.claimants[frame.from] = frame.tier
        frame.messageIds.forEach { if (it in round.messageIds) return@forEach }
    }

    /**
     * The deterministic fallback: after the claim window, if no batch ack arrived, elect one
     * pusher per message over the observed claimants and push if this device wins rank 0.
     * Paced to the requester's [SyncRound.requesterMaxPerSecond].
     */
    private fun armBackupPush(groupId: String, syncId: String, delayMs: Long = GroupPolicy.BACKUP_DELAY_MS) {
        scope.launch(ioDispatcher) {
            delay(delayMs)
            val round = syncRounds[syncId] ?: return@launch
            // Read before any push: the last ack can retire the round (and the requester entry) before the marker below.
            val requesterId = syncRequesters[syncId]
            if (GroupSyncRoundState(round.messageIds.toSet(), round.acknowledgedMessageIds.toSet()).isComplete) {
                return@launch
            }
            val claimsWithSelf = round.claimants.toMap()
            val ids = round.messageIds.toList()
            val winners = ids.associateWith { msgId ->
                GroupSyncPolicy.electRank(claimsWithSelf, msgId).firstOrNull()
            }
            val mine = winners.filterValues { it == localDeviceId }.keys
            if (mine.isEmpty()) return@launch
            val interval = GroupSyncPolicy.pushIntervalMs(round.requesterMaxPerSecond)
            for (msgId in mine.sorted()) {
                val ackState = GroupSyncRoundState(round.messageIds.toSet(), round.acknowledgedMessageIds.toSet())
                if (!ackState.shouldPush(msgId)) continue
                val message = messageDao.getByLocalId(msgId) ?: continue
                groupTransportSink?.send(
                    // The requester is the only non-claimant target the round knows.
                    winners.entries.firstOrNull()?.let { _ -> syncRequesters[syncId] } ?: continue,
                    GroupWireFrame.SyncPush(
                        groupId = groupId,
                        syncId = syncId,
                        from = localDeviceId,
                        message = message.toSyncMessage(),
                    ),
                )
                delay(interval)
            }
            // ADR-100: after the last push of a page, tell the requester how the page ended. Only when this device pushed
            // the whole page, so a marker never vouches for rows another holder was elected to send.
            val info = round.page
            if (info != null && requesterId != null && mine.size == ids.size) {
                sendSyncPage(requesterId, groupId, syncId, info, keyEpoch = 0L)
            }
        }
    }

    private fun MessageEntity.toSyncMessage() = GroupWireFrame.Message(

        groupId = conversationId,

        messageId = localId,

        from = senderId,

        senderName = senderName ?: senderId,

        sentAt = sentAt,

        // A signed (v2) attachment row was signed over "" (see sendGroupAttachment), but a voice note's row keeps its
        // waveform metadata in `text`; sending that would fail the author's signature on every receiver (ERROR-117).
        text = when {
            attachmentTransferId == null -> text
            groupSig == null -> attachmentLabel()
            else -> ""
        },

        replyToId = replyToId,
        replyToPreview = replyToPreview,
        signature = groupSig,
        swarmOffer = swarmOfferOrNull(),
    )

    /**
     * ERROR-108: the offer a relayed file row needs, only when the row is a signed (v2) swarm file; null for everything
     * else, so text, legacy rows and unsigned rows travel exactly as before.
     */
    private fun MessageEntity.swarmOfferOrNull(): GroupWireFrame.SwarmOffer? {
        val root = swarmRoot ?: return null
        val pieceSize = swarmPieceSize ?: return null
        val rootSig = swarmRootSig ?: return null
        val name = attachmentName ?: return null
        if (groupSig == null || attachmentSize <= 0L) return null
        return GroupWireFrame.SwarmOffer(name, attachmentMime ?: "application/octet-stream", attachmentSize, root, pieceSize, rootSig)
    }

    /**
     * The one-line stand-in a catch-up carries for an attachment row in legacy (v1) groups. A sync push
     * never re-sends file bytes, and the row's own `text` is empty (or a voice note's `vmsg:` waveform metadata),
     * so sending it as is would leave the newcomer with an empty bubble or raw metadata. Only legacy groups
     * use this: in v2 groups, `groupSig` covers the author's original `text`, so altering it would invalidate
     * the cryptographic signature.
     */
    private fun MessageEntity.attachmentLabel(): String {
        val mime = attachmentMime.orEmpty()
        val kind = when {
            mime.startsWith("audio/") -> return "[Voice message]"
            mime.startsWith("image/") -> "Photo"
            mime.startsWith("video/") -> "Video"
            else -> "File"
        }
        val name = attachmentName?.trim()?.ifEmpty { null }?.take(SYNC_LABEL_NAME_MAX)
        return if (name == null) "[$kind]" else "[$kind] $name"
    }

    /**
     * The `sentAt` a received message is stored with. A message's timestamp is never allowed far into this device's
     * future (it would pin the message to the end of the chat), so it is clamped to [now]. A **signed** (v2) message
     * is the exception for a small skew (ERROR-117): its signature covers the author's `sentAt`, so a clamped copy
     * can never be relayed in catch-up, every receiver would refuse it as "no valid signature". Phones' clocks differ
     * by seconds, so a receiver that is a little behind its author kept a copy that nobody else could verify.
     */
    private fun storedSentAt(sentAt: Long, now: Long, signed: Boolean): Long =
        if (signed && sentAt <= now + SIGNED_SENT_AT_SKEW_TOLERANCE_MS) sentAt else minOf(sentAt, now)

    /** A reason-coded evidence line for a group frame that was refused; `skewMs` is the author's clock minus this device's. */
    private fun probeGroupMessageDrop(
        name: String,
        groupId: String,
        from: String,
        reason: String,
        sentAt: Long,
        vararg extra: Pair<String, Any?>,
    ) {
        FlashProbe.emit(
            name,
            "group" to FlashProbe.short(groupId),
            "from" to FlashProbe.short(from),
            "reason" to reason,
            "skewMs" to (sentAt - timeSource.nowMs()),
            *extra,
        )
    }

    /** Requester side: an elected holder pushed a message — ingest idempotently by msgId. */
    private suspend fun handleSyncPush(frame: GroupWireFrame.SyncPush) {
        // ADR-044 V1a (F-4): only an answer to a request this device sent, from the peer it asked,
        // for that group. The nested message's `from` is not checked because the wire carries none
        // (see F-9): the codec sets it to the pusher.
        val request = outgoingSyncRequests[frame.syncId]
        if (request == null || !request.acceptsPush(frame.groupId, frame.from, timeSource.nowMs())) {
            probeGroupMessageDrop("group.sync.drop", frame.groupId, frame.from, "no_matching_request", frame.message.sentAt)
            FlashLog.w("CHAT", "Group SyncPush dropped: no matching request (syncId=${frame.syncId} from=${frame.from})")
            return
        }
        // ADR-100: a push of a windowed request is counted when it is SEEN, whatever becomes of it below (stored, a duplicate,
        // or refused as unsigned), because the page marker's count is the number of rows the holder sent.
        // ERROR-1123: reset the lane stall timer on any push (pushedRows = 0), and only count rows that are
        // verified and newly stored toward useful lane progress below.
        if (request.windowMs != null) {
            request.tally.record(GroupSyncCursor(frame.message.sentAt, frame.message.messageId))
            catchUpLanes[request.groupId]?.progress(frame.from, 0, timeSource.nowMs())
        }
        val message = frame.message
        if (message.text.length > GroupPolicy.MAX_MESSAGE_TEXT_LENGTH) {
            probeGroupMessageDrop("group.sync.drop", frame.groupId, frame.from, "too_long", message.sentAt)
            FlashLog.w("CHAT", "Group SyncPush text exceeds length cap (${message.text.length} > ${GroupPolicy.MAX_MESSAGE_TEXT_LENGTH}), dropping")
            return
        }
        // v2: the pusher is only a relay. The message counts only if its named author signed it, and the name
        // stored is that member's signed label (fixes F-9 for v2). The author may have left since — a catch-up
        // must still deliver the history they signed before that (F35 of the 2026-10-22 review); their live
        // frames are refused earlier, by the membership gate on the live lanes.
        var senderName: String? = cleanInboundSenderName(
            message.senderName,
            message.from,
            groupMemberDao?.member(frame.groupId, message.from)?.displayName,
        )
        var groupSig: String? = null
        if (isV2Group(frame.groupId)) {
            val label = signedGroups?.verifiedAuthorLabel(
                frame.groupId, message.from, message.messageId, message.sentAt,
                message.replyToId, message.replyToPreview, message.text, message.signature,
            )
            if (label == null) {
                probeGroupMessageDrop(
                    "group.sync.drop", frame.groupId, frame.from, "bad_signature", message.sentAt,
                    "author" to FlashProbe.short(message.from), "hasOffer" to (message.swarmOffer != null),
                )
                FlashLog.w("CHAT", "SECURITY: group SyncPush message dropped, no valid signature (group=${frame.groupId} msg=${message.messageId} author=${message.from} relay=${frame.from})")
                return
            }
            senderName = HubNames.clean(label) ?: label
            groupSig = message.signature
        }
        // ERROR-108: a file the member missed. The author's announcement signature is checked against the roster key
        // before any field of the offer is believed, so a relaying member cannot swap the file. Without a swarm listener
        // (swarm switched off here) the row is taken as plain text, as before.
        val offer = message.swarmOffer
        val listener = swarmAnnouncementListener
        // ERROR-120: the offer is verified and kept even when swarm is off HERE. Dropping it left an empty message with
        // no file name, and this device could not relay the file's offer to a member that has swarm on.
        val swarmFile = if (offer != null && groupSig != null) {
            val verified = signedGroups?.verifySwarmAnnouncement(
                frame.groupId, message.from, message.messageId, offer.root,
                offer.sizeBytes, offer.fileName, offer.mimeType, message.sentAt, offer.rootSig,
            ) == true
            if (!verified) {
                probeGroupMessageDrop(
                    "group.sync.drop", frame.groupId, frame.from, "bad_offer_signature", message.sentAt,
                    "author" to FlashProbe.short(message.from),
                )
                FlashLog.w("CHAT", "SECURITY: group SyncPush file offer dropped, bad announcement signature (group=${frame.groupId} msg=${message.messageId} author=${message.from} relay=${frame.from})")
                return
            }
            offer
        } else {
            null
        }
        val now = timeSource.nowMs()
        val boundedSentAt = storedSentAt(message.sentAt, now, signed = groupSig != null)
        // PROBE: one line per pushed message; a file the swarm switch here could not use is told apart from a plain row.
        FlashProbe.emit(
            "group.sync.in",
            "group" to FlashProbe.short(frame.groupId),
            "relay" to FlashProbe.short(frame.from),
            "author" to FlashProbe.short(message.from),
            "kind" to when {
                swarmFile != null && listener != null -> "swarm_offer"
                swarmFile != null -> "offer_kept_swarm_off_here"
                message.swarmOffer != null -> "offer_unused_unsigned"
                else -> "text"
            },
            "signed" to (groupSig != null),
            "skewMs" to (message.sentAt - now),
        )
        val inserted = messageDao.insert(
            MessageEntity(
                localId = message.messageId,
                conversationId = frame.groupId,
                senderId = message.from,
                senderName = senderName,
                text = message.text,
                sentAt = boundedSentAt,
                status = "DELIVERED",
                replyToId = message.replyToId,
                replyToPreview = message.replyToPreview,
                groupSig = groupSig,
                attachmentTransferId = swarmFile?.let { message.messageId },
                attachmentName = swarmFile?.fileName,
                attachmentMime = swarmFile?.mimeType,
                attachmentSize = swarmFile?.sizeBytes ?: 0L,
                swarmRoot = swarmFile?.root,
                swarmPieceSize = swarmFile?.pieceSize,
                swarmRootSig = swarmFile?.rootSig,
            ),
        )
        if (inserted != -1L) {
            if (request.windowMs != null) {
                catchUpLanes[request.groupId]?.progress(frame.from, 1, now)
            }
            recordCatchUpArrival(frame.groupId)
            val groupTitle = conversationDao.get(frame.groupId)?.title?.ifBlank { null }
            if (swarmFile != null) {
                alertInboundAttachment(frame.groupId, senderName, swarmFile.fileName, swarmFile.mimeType, groupTitle)
            }
            if (swarmFile != null && listener != null) {
                listener.onSwarmAnnouncement(
                    groupId = frame.groupId,
                    messageId = message.messageId,
                    transferId = message.messageId,
                    from = message.from,
                    root = swarmFile.root,
                    pieceSize = swarmFile.pieceSize,
                    totalSize = swarmFile.sizeBytes,
                    fileName = swarmFile.fileName,
                    mimeType = swarmFile.mimeType,
                    sentAt = message.sentAt,
                    rootSig = swarmFile.rootSig,
                )
            } else if (swarmFile == null) {
                alertInboundText(frame.groupId, senderName, message.text, groupTitle)
            }
        }
        groupTransportSink?.send(
            frame.from,
            GroupWireFrame.SyncAck(
                groupId = frame.groupId,
                syncId = frame.syncId,
                from = localDeviceId,
                messageIds = listOf(message.messageId),
                hasMore = false,
                keyEpoch = frame.keyEpoch,
            ),
        )
        // Chat/group sync audit, step 2. The SyncAck goes to the relay, which may not be the author, and the author
        // is the only device that keeps a delivery row for this message. Tell it directly, as a live delivery
        // would have, or its tick stays at "1/2" until its own retry reaches us (and never moves once its outbox
        // gave up). Only a relayed message needs this: when the pusher is the author, the ack above is the news
        // (see [handleSyncAck]). Dropped without harm when the author has no session with this device.
        if (message.from != localDeviceId && message.from != frame.from) {
            groupTransportSink?.send(
                message.from,
                GroupWireFrame.Receipt(
                    groupId = frame.groupId,
                    messageId = message.messageId,
                    from = localDeviceId,
                    deliveredAt = timeSource.nowMs(),
                ),
            )
        }
    }

    /**
     * Holder side: retire only acknowledged ids and end the round after its full batch is acked.
     *
     * An acknowledged id is also news for the message's author: the requester now holds it. When this device
     * wrote the message, that is a delivery like any other (chat/group sync audit, step 2). Before, this handler
     * only updated the round's in-memory sets, so a member that caught up straight from its author never moved
     * the author's tick.
     */
    private suspend fun handleSyncAck(frame: GroupWireFrame.SyncAck) {
        val round = syncRounds[frame.syncId] ?: return
        val acknowledged = frame.messageIds.filter { it in round.messageIds }
        round.acknowledgedMessageIds.addAll(acknowledged)
        val now = timeSource.nowMs()
        acknowledged.forEach { recordGroupDelivery(it, frame.from, now) }
        val ackState = GroupSyncRoundState(round.messageIds.toSet(), round.acknowledgedMessageIds.toSet())
        if (ackState.isComplete) {
            syncRounds.remove(frame.syncId, round)
            syncRequesters.remove(frame.syncId)
        }
    }

    /**
     * [memberId] holds [messageId]: mark its delivery row done and, when that was the last one, retire the message.
     *
     * Only a message this device wrote has delivery rows, so a name this device merely holds (a sync ack lists
     * every message the round pushed, whoever wrote it) or no longer tracks changes nothing. The guard also stops
     * a receipt that names some other message id (a direct message, say) from marking it delivered and dropping
     * its outbox row. Idempotent: a repeated receipt re-evaluates the same rows.
     */
    private suspend fun recordGroupDelivery(messageId: String, memberId: String, deliveredAt: Long) {
        val deliveries = groupDeliveryDao ?: return
        if (deliveries.memberCount(messageId) == 0) return
        deliveries.markDelivered(messageId, memberId, deliveredAt)
        if (deliveries.pendingForMessage(messageId).isEmpty()) {
            messageDao.updateStatusIfUnacknowledged(messageId, "DELIVERED")
            outboxDao.delete(messageId)
        }
    }

    /**
     * Requester side of a page marker (ADR-100): once every row the holder said it pushed has been seen, the watermark for
     * that holder moves to the page end (never earlier: a page that lost a frame leaves it, and the next session resumes
     * from it), the banner learns how many rows remain, and a page that is not the last asks for the next one.
     */
    private suspend fun handleSyncPage(frame: GroupWireFrame.SyncPage) {
        val request = outgoingSyncRequests[frame.syncId]
        if (request == null || !request.acceptsPush(frame.groupId, frame.from, timeSource.nowMs()) || request.windowMs == null) {
            FlashLog.w("CHAT", "Group SyncPage dropped: no matching request (syncId=${frame.syncId} from=${frame.from})")
            return
        }
        val dao = groupHistoryDao ?: return
        syncPagedHolders.add("${frame.groupId}|${frame.from}")
        val tally = request.tally
        // Frames of one session arrive in order, but handling is not serialised, so give the last push a moment to land.
        val complete = withTimeoutOrNull(SYNC_PAGE_WAIT_MS) {
            tally.seen.first { it >= frame.count }
        } != null
        val seen = tally.seen.value
        val newest = tally.newest
        val now = timeSource.nowMs()
        catchUpLanes[frame.groupId]?.progress(frame.from, 0, now)
        // G12: the marker is believed only as far as the pushes it announced. A claimed end past the newest row actually
        // received is cut back to it, and a scan end with no rows (a count-0 page) is refused when it lies in the future.
        val claimedEnd = if (frame.count > 0 || frame.more) GroupSyncCursor(frame.lastSentAt, frame.lastMessageId) else null
        val pageEnd = when {
            claimedEnd == null -> null
            frame.count > 0 -> if (newest != null && claimedEnd > newest) newest else claimedEnd
            claimedEnd.sentAt > now + MARKER_END_SKEW_MS -> null
            else -> claimedEnd
        }
        if (complete && pageEnd != null) {
            val current = dao.watermark(frame.groupId, frame.from)?.let { GroupSyncCursor(it.sentAt, it.messageId) }
            val next = GroupHistoryPolicy.advanceWatermark(current, pageEnd, frame.count, seen)
            if (next != null && next != current) {
                dao.upsertWatermark(GroupSyncWatermarkEntity(frame.groupId, frame.from, next.sentAt, next.messageId, now))
            }
        }
        FlashProbe.emit(
            "group.sync.page", "group" to FlashProbe.short(frame.groupId), "holder" to FlashProbe.short(frame.from),
            "count" to frame.count, "seen" to seen, "remaining" to frame.remaining, "more" to frame.more, "complete" to complete,
        )
        recordCatchUpPage(frame.groupId, if (frame.more) frame.remaining else null)
        if (complete && frame.more && pageEnd != null && request.pageNo < GroupHistoryPolicy.MAX_CONTINUATION_PAGES) {
            sendHistoryRequest(
                frame.from, frame.groupId, pageEnd,
                GroupHistoryChoice(request.windowMs, request.includeFiles ?: true),
                continuation = true, pageNo = request.pageNo + 1,
            )
            return
        }
        if (complete && !frame.more) {
            // G1: the contact is recorded PER HOLDER, in its watermark (an empty chain leaves a watermark at the start of time,
            // which asks from the window floor exactly as no watermark does), so one holder finishing no longer shortens the
            // window another holder is asked for.
            val mark = dao.watermark(frame.groupId, frame.from)
            dao.upsertWatermark(mark?.copy(updatedAtMs = now) ?: GroupSyncWatermarkEntity(frame.groupId, frame.from, 0L, "", now))
            val state = dao.state(frame.groupId)
            // A row made here (a member from before ADR-100) is a returning member that was served the 7-day floor.
            dao.upsertState(
                (state ?: GroupHistoryStateEntity(frame.groupId, HISTORY_DECIDED, GroupHistoryPolicy.RETURNING_FLOOR_MS, true, now, 0L, now))
                    .copy(lastContactAtMs = now),
            )
        }
        finishLane(frame.groupId, frame.from, complete)
    }

    private fun recordOutgoingSync(
        syncId: String,
        groupId: String,
        askedPeerId: String,
        windowMs: Long? = null,
        includeFiles: Boolean? = null,
        pageNo: Int = 0,
    ) {
        val now = timeSource.nowMs()
        outgoingSyncRequests[syncId] = OutgoingSyncRequest(groupId, askedPeerId, now, windowMs, includeFiles, pageNo)
        OutgoingSyncRequest.keysToDrop(outgoingSyncRequests.toMap(), now).forEach { outgoingSyncRequests.remove(it) }
    }

    /** True when this device already holds any record of [groupId], active or not. */
    private suspend fun isKnownGroup(members: GroupMemberDao, groupId: String): Boolean =
        conversationDao.get(groupId) != null || members.member(groupId, localDeviceId) != null

    /** Paired **and** an active member: legacy membership frames, group media and attachment sends (ADR-044 V2, E3). */
    private suspend fun isActiveTrustedMember(
        members: GroupMemberDao,
        groupId: String,
        deviceId: String,
    ): Boolean = PeerTrustPolicy.mayAdministerGroup(isPaired = isTrustedPeer(deviceId), isOrg = effectiveIsOrgPeer(deviceId)) &&
        members.member(groupId, deviceId)?.isActive == true

    /**
     * ADR-044 V2 (E3): a peer this device accepts group traffic from. Paired, or an active member of a v2 group whose
     * verified certificate names the very key the peer's live TLS session presented. It never reads the pin store, so
     * a device that only knows a member's id, or connected as that id before the vouch replaced its pin, is refused.
     * Public so a host can hand the same predicate to the call layer (a vouched member may join a group call).
     */
    public suspend fun isGroupPeerTrusted(groupId: String, deviceId: String): Boolean =
        !isRevokedForHubGroup(groupId, deviceId) && (isTrustedPeer(deviceId) ||
            signedGroups?.isVouchedMember(groupId, deviceId, peerIdentityKey(deviceId)) == true ||
            isHubGroupMemberPeer(groupId, deviceId))

    private fun isRevokedForHubGroup(groupId: String, deviceId: String): Boolean =
        enterpriseTrustStore?.isGroupLinkedToHub(groupId) == true &&
            (hubGroupRosters?.revocationBlocks(groupId) == true || orgPeerResolver?.isRevokedColleague(deviceId) == true)

    private fun requireHubGroupRevocations(groupId: String) {
        if (enterpriseTrustStore?.isGroupLinkedToHub(groupId) == true) {
            check(hubGroupRosters?.revocationStateReady() != false) { "Hub revocation state unavailable" }
        }
    }

    /**
     * Plan B section 10 gate for a hub group (one linked to the hub that has a hub-signed roster): [deviceId] is an active
     * organisation colleague, it is named by the latest roster statement still inside its validity window, and so is this
     * device. Anything else (a colleague outside the group, an expired or missing statement, a removed member) is false.
     * This grants group TEXT only; it never makes anybody a paired peer (no PTT, no group creation, no administration).
     */
    private fun isHubGroupMemberPeer(groupId: String, deviceId: String): Boolean {
        val rosters = hubGroupRosters ?: return false
        if (enterpriseTrustStore?.isGroupLinkedToHub(groupId) != true) return false
        val now = timeSource.nowMs()
        val roster = rosters.current(groupId, now) ?: return false
        if (now > roster.validUntilMs) return false
        return localDeviceId in roster.memberDeviceIds && deviceId in roster.memberDeviceIds && effectiveIsOrgPeer(deviceId)
    }

    /** True for a hub group whose members are set by the hub's signed roster: nobody adds members on a phone. */
    public fun isHubRosterGroup(groupId: String): Boolean =
        hubGroupRosters?.isHubGroup(groupId) == true && enterpriseTrustStore?.isGroupLinkedToHub(groupId) == true

    /**
     * A colleague offers the newest roster statement it holds (feature `hrs1`). It is ignored unless the sender is an
     * organisation colleague AND a member of the group its own statement names; at most one offer per peer and group per
     * minute is looked at; the statement is verified here against the enrolled root and a lower version never replaces a
     * higher one. An adopted roster updates the roster rows (a removed member is refused from then on).
     */
    private suspend fun handleInboundHubRosterOffer(peerDeviceId: String, frame: GroupWireFrame.HubRosterOffer) {
        val rosters = hubGroupRosters ?: return
        if (peerDeviceId != frame.from) return
        if (!effectiveIsOrgPeer(peerDeviceId)) {
            FlashProbe.emit("org.roster.offer.drop", "group" to FlashProbe.short(frame.groupId), "reason" to "not_org_peer")
            return
        }
        val now = timeSource.nowMs()
        val key = "$peerDeviceId|${frame.groupId}"
        val last = hubRosterOfferSeenAt[key]
        if (last != null && now - last < HUB_ROSTER_OFFER_MIN_INTERVAL_MS) return
        hubRosterOfferSeenAt[key] = now
        // Bounded memory (verifier B4 finding 6): drop entries older than the interval, they no longer limit anything.
        hubRosterOfferSeenAt.toMap().forEach { (k, t) -> if (now - t >= HUB_ROSTER_OFFER_MIN_INTERVAL_MS) hubRosterOfferSeenAt.remove(k) }
        val outcome = rosters.adopt(
            HubRosterOfferPayload(frame.groupId, frame.statementJson, frame.delegationChainJson),
            offeredBy = peerDeviceId,
        )
        FlashProbe.emit("org.roster.offer", "group" to FlashProbe.short(frame.groupId), "outcome" to outcome.name)
        if (outcome == RosterAdoption.STALE) {
            // Plan 10.4 (verifier B4 defect 20): the peer holds an older or equal statement; answer with ours so a removal spreads.
            val mine = rosters.current(frame.groupId, now)
            val payload = rosters.offerFor(frame.groupId, now)
            val sink = lanGroupTransportSink
            if (mine != null && payload != null && sink != null && peerDeviceId in mine.memberDeviceIds) {
                sink.send(peerDeviceId, GroupWireFrame.HubRosterOffer(frame.groupId, localDeviceId, payload.statementJson, payload.delegationChainJson))
            }
            return
        }
        if (outcome != RosterAdoption.ADOPTED) return
        projectHubRosters()
        offerHubRostersToMembers(frame.groupId, except = peerDeviceId)
    }

    /** Sends [groupId]'s statement to the group's members this device is connected to (LAN only, at most the session ceiling). */
    private suspend fun offerHubRostersToMembers(groupId: String, except: String) {
        val rosters = hubGroupRosters ?: return
        val sink = lanGroupTransportSink ?: return
        val now = timeSource.nowMs()
        val roster = rosters.current(groupId, now) ?: return
        val payload = rosters.offerFor(groupId, now) ?: return
        roster.memberDeviceIds.asSequence()
            .filter { it != localDeviceId && it != except && peerFeatures(it).contains(FEATURE_HUB_ROSTER) && effectiveIsOrgPeer(it) }
            .take(HUB_ROSTER_FANOUT_LIMIT)
            .toList()
            .forEach {
                sink.send(it, GroupWireFrame.HubRosterOffer(groupId, localDeviceId, payload.statementJson, payload.delegationChainJson))
            }
    }

    /** A peer session came up: tell an organisation colleague that speaks `hrs1` the rosters of the hub groups both are in. */
    private suspend fun offerHubRostersTo(peerId: String) {
        val rosters = hubGroupRosters ?: return
        val sink = lanGroupTransportSink ?: return
        if (!peerFeatures(peerId).contains(FEATURE_HUB_ROSTER) || !effectiveIsOrgPeer(peerId)) return
        val now = timeSource.nowMs()
        for (groupId in rosters.groupIds()) {
            val roster = rosters.current(groupId, now) ?: continue
            if (localDeviceId !in roster.memberDeviceIds || peerId !in roster.memberDeviceIds) continue
            val payload = rosters.offerFor(groupId, now) ?: continue
            sink.send(peerId, GroupWireFrame.HubRosterOffer(groupId, localDeviceId, payload.statementJson, payload.delegationChainJson))
        }
    }

    /**
     * Reloads the stored hub roster statements and rewrites the roster rows of every hub group from them. Hosts call it after
     * each directory sync: the rows drive fan-out and the active-member gate.
     */
    public suspend fun refreshHubGroupRosters() {
        hubFacade?.invalidate()
        val rosters = hubGroupRosters ?: return
        withContext(ioDispatcher) {
            rosters.refresh()
            projectHubRosters()
        }
    }

    /** Forgets the in-memory rosters (leaving the organisation) and deactivates the rows they produced. */
    public suspend fun clearHubGroupRosters() {
        hubFacade?.onCleared()
        hubGroupE2ee?.clear()
        lastProjectedRosterNames.clear()
        val rosters = hubGroupRosters ?: return
        withContext(ioDispatcher) {
            val members = groupMemberDao
            val groupIds = rosters.groupIds()
            rosters.clear()
            groupIds.forEach { enterpriseTrustStore?.setProjectedHubGroupName(it, null) }
            if (members != null) groupIds.forEach { deactivateHubRosterRows(members, it) }
        }
    }

    private suspend fun deactivateHubRosterRows(members: GroupMemberDao, groupId: String) {
        val rows = members.allMembers(groupId).filter { it.isActive && it.operationId.startsWith(HUB_ROSTER_OP_PREFIX) }
        if (rows.isEmpty()) return
        val version = rows.maxOf { it.membershipVersion } + 1
        runInTransaction {
            rows.forEach { members.upsert(it.copy(isActive = false, membershipVersion = version, operationId = "$HUB_ROSTER_OP_PREFIX$version")) }
        }
    }

    private suspend fun projectHubRosters() {
        val rosters = hubGroupRosters ?: return
        val members = groupMemberDao ?: return
        val trust = enterpriseTrustStore ?: return
        val now = timeSource.nowMs()
        val activeRosterIds = rosters.groupIds()
        for (groupId in activeRosterIds) {
            // An expired statement changes nothing here: the gate already refuses every colleague outside the window.
            val roster = rosters.current(groupId, now) ?: continue
            // ERROR-1127: fall back to the durably stored last Hub name across restarts so Hub renames apply
            // without overwriting intentional local group renames.
            val previousRosterName = lastProjectedRosterNames[groupId]
                ?: trust.getProjectedHubGroupName(groupId)
            lastProjectedRosterNames[groupId] = roster.groupName
            trust.setProjectedHubGroupName(groupId, roster.groupName)
            if (conversationDao.get(groupId) != null) {
                if (localDeviceId in roster.memberDeviceIds) repairHubGroupConversation(groupId, roster, previousRosterName)
            } else {
                // An administrator added this device to a hub group it never joined (Plan B small gap): the verified roster that
                // names this device is the authority, so the chat appears and is linked. A removed device is not named, so no
                // chat comes back for it. Deleting the chat locally while still a member brings it back on the next sync.
                if (localDeviceId !in roster.memberDeviceIds) continue
                conversationDao.upsert(
                    ConversationEntity(
                        id = groupId,
                        title = roster.groupName.ifBlank { groupId },
                        isGroup = true,
                        sortOrder = now,
                        groupCreatedBy = roster.adminDeviceIds.firstOrNull().orEmpty(),
                        groupCreatedAt = now,
                    ),
                )
                trust.linkGroupToHub(groupId)
                FlashProbe.emit("org.roster.conversation", "group" to FlashProbe.short(groupId))
            }
            if (!trust.isGroupLinkedToHub(groupId)) continue
            if (localDeviceId in roster.memberDeviceIds) {
                trust.setPendingJoin(groupId, null)
            }
            val existing = members.allMembers(groupId).associateBy { it.deviceId }
            val op = "$HUB_ROSTER_OP_PREFIX${roster.version}"
            val writes = ArrayList<GroupMemberEntity>()
            for (id in roster.memberDeviceIds) {
                val row = existing[id]
                val fromHub = row != null && row.operationId.startsWith(HUB_ROSTER_OP_PREFIX)
                if (fromHub && row!!.membershipVersion > roster.version) continue
                if (fromHub && row!!.isActive && row.membershipVersion == roster.version) continue
                writes += GroupMemberEntity(
                    groupId = groupId,
                    deviceId = id,
                    displayName = if (id == localDeviceId) {
                        localDisplayName
                    } else {
                        orgPeerResolver?.displayName(id)?.let(HubNames::clean)
                            ?: peerNameResolver(id)?.let(HubNames::clean)
                            ?: id
                    },
                    role = if (id in roster.adminDeviceIds) "admin" else "member",
                    joinedAt = row?.joinedAt ?: now,
                    membershipVersion = roster.version,
                    operationId = op,
                    isActive = true,
                )
            }
            for ((id, row) in existing) {
                if (id in roster.memberDeviceIds || !row.isActive || !row.operationId.startsWith(HUB_ROSTER_OP_PREFIX)) continue
                if (row.membershipVersion > roster.version) continue
                writes += row.copy(isActive = false, membershipVersion = roster.version, operationId = op)
            }
            if (writes.isEmpty()) continue
            runInTransaction { writes.forEach { members.upsert(it) } }
            notifyGroupE2eeMembershipChanged(groupId, roster.version)
            FlashProbe.emit("org.roster.projected", "group" to FlashProbe.short(groupId), "version" to roster.version, "rows" to writes.size)
        }
        // ERROR-1126: deactivate Hub-projected membership rows for Hub-linked groups omitted from the
        // authoritative verified roster set (truncated and failed syncs retain stored rosters in
        // OrgDirectorySync, and personal LAN groups do not carry HUB_ROSTER_OP_PREFIX rows).
        for (groupId in members.activeGroupIdsFor(localDeviceId)) {
            if (groupId in activeRosterIds) continue
            if (!trust.isGroupLinkedToHub(groupId)) continue
            deactivateHubRosterRows(members, groupId)
        }
    }

    /**
     * ERROR-1103: rewrites an existing hub group row that the roster names this device in, keeping its read cursor, pin,
     * mute and position:
     * - a row stored as a direct chat becomes a group again;
     * - a blank title, the group id or "Unknown device" becomes the roster's name;
     * - a hub-side rename is applied while the title still equals the name of the roster seen before ([previousName]).
     */
    private suspend fun repairHubGroupConversation(groupId: String, roster: HubGroupRoster, previousName: String?) {
        runInTransaction {
            val row = conversationDao.get(groupId) ?: return@runInTransaction
            val rosterName = HubNames.clean(roster.groupName)
            var title = repairedGroupTitle(row.title, groupId, rosterName)
            var reason = if (!row.isGroup) "direct" else "placeholder"
            val previous = previousName?.let(HubNames::clean)
            if (title == row.title && rosterName != null && previous != null && previous != rosterName &&
                HubNames.clean(row.title) == previous
            ) {
                title = rosterName
                reason = "rename"
            }
            if (row.isGroup && title == row.title) return@runInTransaction
            conversationDao.upsert(row.copy(isGroup = true, title = title))
            groupTitleCache[groupId] = title
            FlashProbe.emit("org.roster.title", "group" to FlashProbe.short(groupId), "reason" to reason)
        }
    }

    /**
     * [isGroupPeerTrusted] and an active roster row: what group text, receipts, reads, deletes, typing and sync require.
     * A device that is itself no longer a member takes none of it (it left, or the owner removed it), so a member that
     * has not yet heard of the removal cannot keep feeding it messages it would otherwise store.
     */
    private suspend fun isActiveGroupMember(
        members: GroupMemberDao,
        groupId: String,
        deviceId: String,
    ): Boolean = !isRemovedHere(members, groupId) &&
        isGroupPeerTrusted(groupId, deviceId) && members.member(groupId, deviceId)?.isActive == true

    /** True when this device's own roster row says it is no longer a member: it left, or the owner removed it. */
    private suspend fun isRemovedHere(members: GroupMemberDao, groupId: String): Boolean =
        members.member(groupId, localDeviceId)?.isActive == false

    /**
     * A peer allowed into [groupId]'s calls: trusted in the group (paired, or vouched with a matching live key) **and**
     * an active roster member, while this device is itself still a member. [isGroupPeerTrusted] alone is not enough
     * for calls: a paired member the owner removed would otherwise keep ringing and joining the group's calls.
     * Public so a host can hand it to the call layer.
     */
    public suspend fun isGroupCallPeer(groupId: String, deviceId: String): Boolean {
        val members = groupMemberDao ?: return isGroupPeerTrusted(groupId, deviceId)
        return isActiveGroupMember(members, groupId, deviceId)
    }

    /**
     * Whether [deviceId] is somebody a call of [groupId] is offered to at all (ERROR-088): an active roster member this
     * device already trusts (paired) or has been introduced to by the group owner (a verified certificate names a key),
     * while this device is itself still a member. Unlike [isGroupCallPeer] it does not need a live session, so it
     * answers "who is in this group's call", not "may this frame go to, or come from, this connection". The call
     * layer builds a call's member list with it and applies [isGroupCallPeer] when it sends or receives an announcement:
     * a member the caller is not paired with and has no session to yet can still be dialed and invited.
     */
    public suspend fun isGroupCallMember(groupId: String, deviceId: String): Boolean {
        if (isRevokedForHubGroup(groupId, deviceId)) return false
        val members = groupMemberDao ?: return isGroupPeerTrusted(groupId, deviceId)
        if (isRemovedHere(members, groupId)) return false
        if (members.member(groupId, deviceId)?.isActive != true) return false
        return isTrustedPeer(deviceId) || signedGroups?.hasVouchedRosterKey(groupId, deviceId) == true
    }

    /**
     * The names of group [groupId]'s active members as the roster stores them (device id to display name), so a call
     * can label a member this device is not paired with, instead of "Member (a1b2)".
     */
    public suspend fun groupRosterNames(groupId: String): Map<String, String> {
        val members = groupMemberDao ?: return emptyMap()
        return members.activeMembers(groupId)
            .filter { it.displayName.isNotBlank() }
            .associate { it.deviceId to it.displayName }
    }

    private fun selfMembershipOf(row: GroupMemberEntity?): FlashSelfMembership = when {
        row == null || row.isActive -> FlashSelfMembership.Active
        // A leave is issued by the leaver (v2) or carries no issuer (legacy); only an owner tombstone is a removal.
        row.issuerId == null || row.issuerId == localDeviceId -> FlashSelfMembership.Left
        else -> FlashSelfMembership.Removed
    }

    private suspend fun applyMembership(members: GroupMemberDao, candidate: GroupMemberEntity) {
        val current = members.member(candidate.groupId, candidate.deviceId)
        val candidateVersion = GroupMembershipVersion(candidate.membershipVersion, candidate.operationId)
        val currentVersion = current?.let { GroupMembershipVersion(it.membershipVersion, it.operationId) }
        if (membershipUpdateWins(candidateVersion, currentVersion)) {
            members.upsert(candidate)
            notifyGroupE2eeMembershipChanged(candidate.groupId, candidate.membershipVersion)
        }
    }

    private suspend fun notifyGroupE2eeMembershipChanged(groupId: String, rosterVersionHint: Long? = null) {
        val coordinator = hubGroupE2ee ?: return
        val members = groupMemberDao?.activeMembers(groupId)?.mapTo(HashSet()) { it.deviceId }.orEmpty()
        val version = rosterVersionHint
            ?: hubGroupRosters?.current(groupId, timeSource.nowMs())?.version
            ?: groupMemberDao?.allMembers(groupId)?.maxOfOrNull { it.membershipVersion }
            ?: 0L
        coordinator.onMembershipChanged(groupId, members, version)
        hubBridge?.evaluateGroupE2ee(groupId)
    }

    /**
     * Ingests an inbound message wire frame from the network layer. [transportPeerId] is supplied by
     * hosts when the authenticated session identity is available so group typing cannot impersonate
     * another member. It remains optional for source compatibility with non-transport callers.
     */
    /**
     * A file ticket from [from] through the hub (ADR-216): stored as a message plus a `hub_file` row, then acknowledged to
     * the author with a delivery receipt, exactly like a text. A replay is acknowledged again but notifies nothing.
     * False refuses it (the bridge then tells the hub not to redeliver).
     */
    private suspend fun onInboundHubFile(frame: HubFileFrame, from: String): Boolean {
        val files = hubFiles ?: return false
        val groupId = frame.groupId
        var accepted = frame
        if (groupId != null) {
            // ADR-217: a group ticket is taken only from an active member of a hub-linked group, by a device that is still a
            // member itself, and in a signed group only with the author's signature over the message.
            val members = groupMemberDao ?: return false
            val linked = enterpriseTrustStore?.isGroupLinkedToHub(groupId) == true
            if (!linked || !isActiveGroupMember(members, groupId, from)) {
                probeGroupMessageDrop("hubfile.group.drop", groupId, from, if (linked) "sender_not_allowed" else "not_linked", frame.sentAt)
                return false
            }
            if (isV2Group(groupId)) {
                val label = signedGroups?.verifiedAuthorLabel(
                    groupId, from, frame.localId, frame.sentAt, null, null, "", frame.groupSig.orEmpty(),
                )
                if (label == null) {
                    probeGroupMessageDrop("hubfile.group.drop", groupId, from, "bad_signature", frame.sentAt)
                    FlashLog.w("CHAT", "SECURITY: group file ticket dropped, no valid signature (group=${groupId.take(8)} msg=${frame.localId.take(8)})")
                    return false
                }
                accepted = frame.copy(senderName = label)
            }
        }
        val stored = files.accept(accepted, from) as? HubFileMessages.Accepted.Stored ?: return false
        if (groupId != null) {
            if (stored.fresh) {
                runCatching { alertInboundAttachment(groupId, accepted.senderName.ifBlank { null }, stored.fileName, stored.mime, conversationDao.get(groupId)?.title?.ifBlank { null }) }
            }
            groupTransportSink?.send(
                from,
                GroupWireFrame.Receipt(groupId = groupId, messageId = frame.localId, from = localDeviceId, deliveredAt = timeSource.nowMs()),
            )
            return true
        }
        if (stored.fresh) {
            runCatching { alertInboundAttachment(from, frame.senderName.ifBlank { null }, stored.fileName, stored.mime, null) }
            maybeAutoPairColleague(from)
        }
        transportSink?.send(
            from,
            MessageWireFrame.DeliveryReceipt(
                messageId = frame.localId,
                conversationId = from,
                memberId = localDeviceId,
                deliveredAt = timeSource.nowMs(),
            ),
        )
        return true
    }

    /**
     * A direct frame that arrived over the LAN (or any host path that does not vet the sender itself). A 1:1 text must
     * come from a paired device or a verified organisation colleague (SEC-D05-01, [PeerTrustPolicy.mayChat]); the hub and
     * radio paths vet their senders with their own rules and call [handleDirectFrame] without this check.
     */
    public suspend fun onInboundWireFrame(frame: MessageWireFrame, transportPeerId: String? = null) {
        handleDirectFrame(frame, transportPeerId, vetSender = true)
    }

    private suspend fun handleDirectFrame(frame: MessageWireFrame, transportPeerId: String?, vetSender: Boolean) {
        when (frame) {
            is MessageWireFrame.Look -> {
                val peer = transportPeerId ?: return
                val commit = receiveLook ?: return
                if (!vetSender || !liveLookPeer(peer) || FlashLookCodec.encode(frame) == null) return
                lookInboxMutex.withLock {
                    // MSG-02 (review 2026-12-17): no direct chat with this peer (never opened, deleted, or a group) will never
                    // change by retrying, so it is acknowledged and settles on the sender. A dropped session stays silent and
                    // the sender tries again.
                    val applicable = conversationDao.get(peer)?.isGroup == false
                    if (applicable) {
                        if (!liveLookPeer(peer)) return
                        commit(peer, frame)
                    }
                }
                lanTransportSink?.send(peer, MessageWireFrame.DeliveryReceipt(frame.id, peer, localDeviceId, timeSource.nowMs()))
            }
            is MessageWireFrame.TextMessage -> {
                // SENTINEL: Fail closed on claimed-author vs transport-peer mismatch
                if (transportPeerId != null && frame.senderId != transportPeerId) return
                if (vetSender) {
                    val paired = isTrustedPeer(frame.senderId)
                    val org = effectiveIsOrgPeer(frame.senderId)
                    if (!PeerTrustPolicy.mayChat(isPaired = paired, isOrg = org)) {
                        FlashProbe.emit("org.gate.deny", "peer" to FlashProbe.short(frame.senderId), "reason" to "text_not_trusted")
                        return
                    }
                    if (org && !paired) {
                        FlashProbe.emit("org.gate.allow", "peer" to FlashProbe.short(frame.senderId), "policy" to "mayChat", "source" to "snapshot")
                    }
                }
                if (frame.text.length > GroupPolicy.MAX_MESSAGE_TEXT_LENGTH) {
                    FlashLog.w("CHAT", "Inbound 1:1 message exceeds length cap (${frame.text.length} > ${GroupPolicy.MAX_MESSAGE_TEXT_LENGTH}), dropping")
                    return
                }
                // conversationId doubles as the transport routing key (a device id). The sender
                // addressed US by OUR id, so `frame.conversationId` is the receiver's own device id
                // — threading the message under it would key our reply's routing to ourselves (the
                // "one device can't send back" bug). The correct local thread id is the AUTHOR's
                // device id (`frame.senderId`), which is the remote peer from our side and the id our
                // outbound sends must target. Mirrors the delivery-receipt routing fix below.
                val threadId = frame.senderId
                val now = timeSource.nowMs()
                val boundedSentAt = minOf(frame.sentAt, now)
                val cleanedSenderName = cleanInboundSenderName(frame.senderName, frame.senderId)
                val entity = MessageEntity(
                    localId = frame.localId,
                    conversationId = threadId,
                    senderId = frame.senderId,
                    senderName = cleanedSenderName,
                    text = frame.text,
                    sentAt = boundedSentAt,
                    status = "DELIVERED",
                    replyToId = frame.replyToId,
                    replyToPreview = frame.replyToPreview,
                )
                // -1 == IGNORE-conflict: this localId already exists (replayed frame after a
                // reconnect). Only a fresh row notifies (Bug 7 dedupe guarantee).
                // ERROR-087: the row is refreshed, not replaced (its read cursor, pin and mute are the device's own),
                // and in the SAME transaction as the insert so the open chat acknowledging this message cannot be
                // overwritten by a stale copy of the row.
                var insertedRowId = -1L
                runInTransaction {
                    insertedRowId = messageDao.insert(entity)
                    upsertDirectConversation(
                        conversationId = threadId,
                        title = peerNameResolver(threadId)?.let(HubNames::clean)
                            ?: cleanedSenderName
                            ?: frame.senderId,
                        sortOrder = boundedSentAt,
                    )
                }
                if (insertedRowId != -1L) {
                    runCatching {
                        alertInboundText(threadId, cleanedSenderName, frame.text, null)
                    }
                    maybeAutoPairColleague(threadId)
                }

                // Reply with a delivery receipt routed back to the message's AUTHOR. The sink's
                // first argument is the transport routing key (a device id); `frame.senderId` is the
                // author's device id — the correct target. The receipt's conversationId is the
                // author's id for this thread too (== threadId).
                transportSink?.send(
                    frame.senderId,
                    MessageWireFrame.DeliveryReceipt(
                        messageId = frame.localId,
                        conversationId = threadId,
                        memberId = localDeviceId,
                        deliveredAt = timeSource.nowMs(),
                    ),
                )
            }

            is MessageWireFrame.DeliveryReceipt -> {
                if (transportPeerId != null && frame.memberId != transportPeerId) return
                // SEC-D05-04: only the peer a 1:1 message was sent to can acknowledge it. Without this, any connected
                // peer that learned a message id could mark it delivered and retire its outbox row (so it was never
                // sent to the real recipient). An unknown id changes nothing.
                val acknowledged = messageDao.getByLocalId(frame.messageId)
                if (acknowledged == null || acknowledged.senderId != localDeviceId || acknowledged.conversationId != frame.memberId) {
                    FlashLog.w("CHAT", "Ignoring a delivery receipt from a device the message was not sent to")
                    return
                }
                receiptDao.insert(
                    ReceiptEntity(
                        messageId = frame.messageId,
                        memberId = frame.memberId,
                        state = "DELIVERED",
                    ),
                )
                // Guarded, never unconditional: a `ReadReceipt` (which this peer may have sent for the
                // same message just before, or a later one that overtook this frame) sets READ, and an
                // unconditional write would walk the bubble's ticks backwards to DELIVERED. ERROR-031's
                // guard also allows FAILED -> DELIVERED, which is right: the peer proved it has it.
                messageDao.updateStatusIfUnacknowledged(frame.messageId, "DELIVERED")
                // ERROR-031: this is the outbox row's commit point. The drain keeps the row alive
                // through a successful socket write precisely so that a frame the kernel accepted
                // but the peer never got is resent; the receipt is the only proof the peer actually
                // has the message, so it is the only thing allowed to retire the row. Receipts are
                // keyed by the author's own `localId` (the receiver echoes `frame.localId` back),
                // which is the outbox row's primary key — no lookup needed. Idempotent: a replayed
                // receipt deletes nothing the second time.
                outboxDao.delete(frame.messageId)
            }

            is MessageWireFrame.ReadReceipt -> {
                if (transportPeerId != null && frame.memberId != transportPeerId) return
                // The peer reports it has read up to frame.upToMessageId. On OUR device the peer's
                // thread is keyed by the reader's device id (`frame.memberId`), and the messages that
                // should flip to Read are the ones WE authored (`localDeviceId`). The old code instead
                // rewrote our own read cursor with the peer's frame, which never touched delivery
                // status and left our sent bubbles stuck at Delivered.
                messageDao.markReadUpTo(
                    conversationId = frame.memberId,
                    selfId = localDeviceId,
                    upToMessageId = frame.upToMessageId,
                )
            }

            is MessageWireFrame.TypingFrame -> {
                val isGroup = conversationDao.get(frame.conversationId)?.isGroup == true
                val typingConversationId = if (isGroup) {
                    val members = groupMemberDao ?: return
                    if (transportPeerId != null && frame.memberId != transportPeerId) return
                    if (!isActiveGroupMember(members, frame.conversationId, frame.memberId)) return
                    frame.conversationId
                } else {
                    // Direct hosts historically keyed inbound typing under the transport peer rather
                    // than the wire conversation id (which names this receiver). Preserve that behavior.
                    // SEC-D05-03: a direct LAN typing indicator is the peer's own and needs the same standing as chat.
                    if (vetSender && transportPeerId != null) {
                        if (frame.memberId != transportPeerId) return
                        if (!PeerTrustPolicy.mayChat(isPaired = isTrustedPeer(transportPeerId), isOrg = effectiveIsOrgPeer(transportPeerId))) return
                    }
                    transportPeerId ?: frame.conversationId
                }
                val convTyping = typingStates.getOrPut(typingConversationId) { SyncMap() }
                if (frame.isTyping) {
                    convTyping[frame.memberId] = cleanInboundSenderName(frame.memberName, frame.memberId) ?: frame.memberId
                    scheduleTypingExpiry(typingConversationId, frame.memberId)
                } else {
                    convTyping.remove(frame.memberId)
                    cancelTypingExpiry(typingConversationId, frame.memberId)
                }
                publishTyping()
            }

            is MessageWireFrame.DeleteForEveryone -> {
                val peerId = transportPeerId ?: return
                if (peerId != frame.from || frame.conversationId != peerId) return
                val now = timeSource.nowMs()
                val message = messageDao.getByLocalId(frame.messageId)
                if (message != null) {
                    if (message.conversationId != peerId || message.senderId != frame.from) return
                    messageDao.markDeleted(frame.messageId, now)
                } else {
                    messageDao.insert(
                        MessageEntity(
                            localId = frame.messageId,
                            conversationId = peerId,
                            senderId = frame.from,
                            senderName = null,
                            text = "",
                            sentAt = now,
                            status = "DELIVERED",
                            deletedAt = now,
                        ),
                    )
                }
                messageDao.clearReplyPreviews(frame.messageId)
                outboxDao.delete(frame.messageId)
            }

            is MessageWireFrame.ReactionFrame -> {
                if (transportPeerId != null && frame.memberId != transportPeerId) return
                if (conversationDao.get(frame.conversationId)?.isGroup == true) {
                    val members = groupMemberDao ?: return
                    if (!isActiveGroupMember(members, frame.conversationId, frame.memberId)) return
                } else {
                    val peerId = transportPeerId ?: frame.memberId
                    val isPaired = isTrustedPeer(peerId)
                    val isOrg = effectiveIsOrgPeer(peerId)
                    if (!PeerTrustPolicy.mayReact(isPaired = isPaired, isOrg = isOrg)) {
                        FlashProbe.emit("org.gate.deny", "peer" to FlashProbe.short(peerId), "reason" to "reaction_not_trusted")
                        return
                    }
                    if (isOrg && !isPaired) {
                        FlashProbe.emit("org.gate.allow", "peer" to FlashProbe.short(peerId), "policy" to "mayReact", "source" to "snapshot")
                    }
                }
                val msg = messageDao.getByLocalId(frame.messageId)
                if (msg != null && msg.conversationId != frame.conversationId) return
                // Apply the peer's reaction delta to the aggregated row, attributed to its memberId
                // (#7). Self-reaction state is unaffected — that only flips for localDeviceId.
                applyReactionDelta(
                    messageId = frame.messageId,
                    emoji = frame.emoji,
                    reactorId = frame.memberId,
                    isAdded = frame.isAdded,
                )
            }
        }
    }

    /**
     * The durable outbox's retry timer.
     *
     * Not the send path: every producer enqueues and then calls [drainOutboxOnce] itself, so a
     * message's *first* delivery attempt never waits on this loop. All this loop exists to do is
     * re-attempt rows whose `nextAttemptAt` deadline has come round, and notice rows enqueued by
     * someone who did not drain.
     *
     * It used to be `while (true) { drainOutboxOnce(); delay(1000) }`. With a transport attached
     * that was a `dueForDelivery` query against a SQLCipher database every second for the life of
     * the process — on the order of 86,400 a day, almost all of them against a table that is empty
     * — and, because a fixed 1 s grid has nothing to do with the ladder [backoffDelayMs] computes,
     * it *also* left every retry up to a second late. Waking on the ladder is both cheaper and
     * tighter: work can only appear by a write to the `outbox` table, and [drainWake] fires on every
     * such write, so the only thing left for a timer to do is honour a deadline we already know.
     *
     * The one case neither signal covers is a row left future-dated by a previous process: its
     * deadline was computed before this process existed, and there is no DAO query for "earliest
     * `nextAttemptAt`" to recover it from. [OutboxDrainSchedule.IDLE_WAIT_MS] bounds that to a
     * minute — and in practice `notifyPeerSessionUp` gets there first, because a cold start has no
     * peer session yet and the `makePendingDue(now)` it runs on the first session-up makes every
     * leftover row due immediately.
     */
    private suspend fun drainOutboxLoop() {
        while (currentCoroutineContext().isActive) {
            val batchWasFull = try {
                drainOutboxOnce()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FlashLog.w("CHAT", "Outbox drain failed; retrying: ${e::class.simpleName}")
                delay(OutboxDrainSchedule.FAILED_DRAIN_WAIT_MS)
                continue
            }
            if (batchWasFull) {
                // More rows were already due than one batch holds, so there is nothing to wait for.
                // The floor is only here to keep a long backlog from becoming a hot loop.
                delay(OutboxDrainSchedule.MIN_WAIT_MS)
                continue
            }
            val waitMs = OutboxDrainSchedule.waitMs(outboxNextDueAt, timeSource.nowMs())
            // Whichever lands first: a write to the outbox table, or the earliest deadline we hold.
            // Both resume the same next statement — another drain — so it does not matter which won,
            // and a wake that races the timeout costs nothing even if the cancellation discards it.
            withTimeoutOrNull(waitMs) { drainWake.receive() }
        }
    }

    /**
     * One drain pass. Returns true when the batch came back full — i.e. more rows are due *now* than
     * [OUTBOX_BATCH_LIMIT] holds, so the caller should come straight back rather than sleep.
     *
     * Also records the earliest deadline it scheduled in [outboxNextDueAt], which is what
     * [drainOutboxLoop] sleeps until.
     */
    private suspend fun drainOutboxOnce(): Boolean = drainMutex.withLock {
        val now = timeSource.nowMs()
        // A repository may be configured for direct chat, group chat, or both. Do not let an
        // absent direct sink suppress an otherwise deliverable group outbox.
        if (transportSink == null && groupTransportSink == null) return@withLock false
        val items = outboxDao.dueForDelivery(now, limit = OUTBOX_BATCH_LIMIT)
        val scheduled = mutableListOf<Long>()
        for (item in items) {
            // ERROR-1124: pending group DeleteForEveryone tombstones queued for offline LAN members.
            if (item.localId.startsWith(GROUP_DELETE_OUTBOX_PREFIX)) {
                drainGroupDelete(item, now)?.let { nextAttemptAt -> scheduled += nextAttemptAt }
                continue
            }
            // The outbox row stores only the payload, so recover the conversationId, sender name
            // and original sentAt from the durable message row. Reconstructing the frame from
            // `activeConversationId` instead (the old behaviour) mis-routed any message whose
            // conversation was no longer the active one when the drain fired — sending it to
            // the wrong peer, to "general", or nowhere — because conversationId doubles as the
            // transport routing key (see MessageTransportSink).
            val message = messageDao.getByLocalId(item.localId)
            if (message == null) {
                // No backing message: this row can never be delivered. Drop it so the drain
                // loop does not re-claim it on every pass forever. Not reachable in normal flow —
                // sendText inserts the message before enqueueing the outbox row.
                outboxDao.delete(item.localId)
                continue
            }
            if (message.deletedAt != null) {
                // Message was deleted after enqueueing but before it drained. Never transmit a
                // tombstoned message; drop the outbox row so the peer never sees it. (deleteMessage
                // also deletes the row, but the drain may have already claimed this batch.)
                outboxDao.delete(item.localId)
                continue
            }
            val conversation = conversationDao.get(message.conversationId)
            val queuedForMs = maxOf(0L, now - item.createdAt)
            if (item.localId.startsWith(FlashLookCodec.ID_PREFIX)) {
                val peer = message.conversationId
                val look = FlashLookCodec.decode(item.payloadJson)
                if (conversation?.isGroup != false || message.senderId != localDeviceId ||
                    look == null || look.id != item.localId || !mayAcceptLook(peer) ||
                    queuedForMs >= OUTBOX_GIVE_UP_AFTER_MS
                ) {
                    messageDao.updateStatusIfUnacknowledged(item.localId, "FAILED")
                    outboxDao.delete(item.localId)
                    continue
                }
                if (liveLookPeer(peer) && sendWithTimeout(item.localId, peer) {
                        liveLookPeer(peer) && lanTransportSink?.send(peer, look) == true
                    }
                ) messageDao.updateStatusIfUnacknowledged(item.localId, "SENT")
                val deadline = now + backoffDelayMs(item.attempts + 1)
                outboxDao.rescheduleAttempt(item.localId, deadline)
                scheduled += deadline
                continue
            }
            if (conversation?.isGroup == true) {
                // The group branch re-arms on the same ladder as the direct one and must tell the loop so,
                // or its retry waits for the idle net (chat/group sync audit, step 1).
                drainGroupMessage(item, message, now, queuedForMs)?.let { nextAttemptAt ->
                    scheduled += nextAttemptAt
                }
                continue
            }
            val hubFile = hubFiles?.outgoingFor(message)
            if (hubFile != null) {
                drainHubFileTicket(item, message, hubFile, now, queuedForMs)?.let { nextAttemptAt -> scheduled += nextAttemptAt }
                continue
            }
            val wireFrame = MessageWireFrame.TextMessage(
                localId = item.localId,
                conversationId = message.conversationId,
                senderId = localDeviceId,
                senderName = localDisplayName,
                text = message.text,
                sentAt = message.sentAt,
                replyToId = message.replyToId,
                replyToPreview = message.replyToPreview,
            )
            // ERROR-031: a row's life ends at PEER ACKNOWLEDGEMENT, not at socket write. A write
            // into a half-open socket succeeds — the kernel buffers the bytes and no error ever
            // surfaces — so deleting the row on that signal made every frame lost that way
            // permanently unrecoverable: the bubble ticked once and the message never arrived,
            // and force-stopping the app was the only way to get a working session back. The
            // give-up budget therefore has to be tested BEFORE the send, so it also bounds a row
            // whose writes keep "succeeding" into a socket nobody is reading.
            //
            // ERROR-026: that budget is WALL-CLOCK age, not attempt count. The old rule was 8
            // attempts with 1s/2s/4s…60s spacing — roughly two minutes of patience — so any
            // screen-off/Doze window longer than that (routine on Transsion/Xiaomi builds)
            // permanently FAILED every queued message even though the peer came back fine a
            // minute later. `attempts` now only picks the spacing. `createdAt` is stamped at
            // enqueue by every producer.
            // A message the organisation hub holds (or could hold) for its recipient may wait days, not minutes.
            val hubHolds = hubBridge?.wouldHold(item.localId, message.conversationId) == true
            if (queuedForMs >= (if (hubHolds) HUB_GIVE_UP_AFTER_MS else OUTBOX_GIVE_UP_AFTER_MS)) {
                // Unacknowledged for the whole budget: mark the message Failed (surfaces a retry
                // affordance in the bubble) and drop the outbox row so it stops being re-claimed.
                messageDao.updateStatusIfUnacknowledged(item.localId, "FAILED")
                outboxDao.delete(item.localId)
                continue
            }
            val success = sendWithTimeout(wireFrame.localId, wireFrame.conversationId) {
                // The conversation row was already loaded above; use its stored policy instead of a
                // second query. On a busy Android database that extra `SELECT conversations` was
                // measured at 0.3-15 s and delayed the whole send path (RADIO-PATH-01). The
                // in-process override still wins: it exists so a send racing the asynchronous
                // "Never" write cannot go by radio.
                sendDirectViaPaths(
                    wireFrame,
                    radioPolicyNow.value[wireFrame.conversationId]
                        ?: FlashRadioPolicy.fromStorage(conversation?.radioPolicy),
                )
            }
            if (success) {
                // Single tick, unchanged — the bytes are on the wire. The row itself survives
                // until the peer's DeliveryReceipt deletes it (see the DeliveryReceipt branch of
                // [onInboundWireFrame]), which makes the reschedule below double as the resend
                // timer for a frame that was written but never arrived.
                messageDao.updateStatusIfUnacknowledged(item.localId, "SENT")
            } else {
                hubBridge?.refreshIfWaitStale(message.conversationId, queuedForMs)
            }
            // Both outcomes re-arm on the same ladder (#21): a refused send backs off instead of
            // hammering the peer on every pass, and an accepted-but-unacknowledged send resends on
            // that same spacing. A redundant resend is harmless by construction — the receiver's
            // insert is idempotent (IGNORE on localId) and it re-acks every TextMessage whether
            // the row was new or a replay, so the extra frame is precisely what produces the
            // receipt that clears this row.
            // Once the hub has the message the recipient's receipt can take as long as the recipient is away, so the
            // resend spacing is long instead of the retry ladder.
            val nextAttemptAt = now + when {
                success && hubBridge?.isHubAccepted(item.localId) == true -> HUB_RESEND_MS
                // ERROR-869: never retry a radio send at LAN speed; one radio ACK took 9.4 s on real handhelds.
                radioCarried(item.localId) -> RADIO_RESEND_MS
                else -> backoffDelayMs(item.attempts + 1)
            }
            outboxDao.rescheduleAttempt(item.localId, nextAttemptAt)
            scheduled += nextAttemptAt
        }
        // Wake for the earliest deadline still ahead of us, which is not necessarily one this pass set: a row
        // that was not yet due carries a deadline this pass never saw, and forgetting it would sleep straight
        // past that row. So every future deadline is kept, not only the earliest (see [outboxDeadlines]). One
        // already in the past belongs to a row that was acknowledged and deleted, or that this or a later pass
        // has rescheduled further out; it is dropped here rather than left to pin the loop at
        // [OutboxDrainSchedule.MIN_WAIT_MS] forever.
        outboxDeadlines.removeAll { it <= now }
        outboxDeadlines.addAll(scheduled)
        outboxNextDueAt = outboxDeadlines.minOrNull()
        items.size >= OUTBOX_BATCH_LIMIT
    }

    /**
     * The ticket of a file sent through the hub (ADR-216). It goes through the hub only and sealed only (deviation D17): the
     * recipient fetches the file from the hub whatever network it is on, and a LAN copy of the key would add nothing. It
     * waits as long as the file stays on the hub, not the short LAN budget, and gives up when the upload was cancelled or
     * failed or the file expired.
     *
     * @return when this row is next due, or null when the pass ended it.
     */
    private suspend fun drainHubFileTicket(item: OutboxEntity, message: MessageEntity, row: HubFileEntity, now: Long, queuedForMs: Long): Long? {
        val files = hubFiles ?: return null
        val bridge = hubBridge ?: return null
        val frame = files.frameFor(row, message, localDeviceId, localDisplayName)
        if (frame == null || files.isDead(row, now) || queuedForMs >= HUB_GIVE_UP_AFTER_MS) {
            files.giveUp(item.localId, row, row.state.lowercase())
            return null
        }
        val success = sendWithTimeout(item.localId, message.conversationId) {
            bridge.sendHubFile(message.conversationId, item.localId, message.sentAt, frame)
        }
        if (success) messageDao.updateStatusIfUnacknowledged(item.localId, "SENT")
        val nextAttemptAt = now + if (success && bridge.isHubAccepted(item.localId)) HUB_RESEND_MS else backoffDelayMs(item.attempts + 1)
        outboxDao.rescheduleAttempt(item.localId, nextAttemptAt)
        return nextAttemptAt
    }

    /**
     * The tickets of a group file sent through the hub (ADR-217): one sealed ticket per member the direct pipeline could not
     * reach, until that member acknowledges it. The members that got the file another way are not sent a ticket.
     *
     * @return when this row is next due, or null when the pass ended it.
     */
    private suspend fun drainGroupHubFile(
        item: OutboxEntity,
        message: MessageEntity,
        row: HubFileEntity,
        deliveries: GroupDeliveryDao,
        now: Long,
        queuedForMs: Long,
    ): Long? {
        val files = hubFiles ?: return null
        val bridge = hubBridge ?: return null
        val members = groupMemberDao ?: return null
        val groupId = message.conversationId
        val linked = enterpriseTrustStore?.isGroupLinkedToHub(groupId) == true
        val frame = files.frameFor(row, message, localDeviceId, localDisplayName)?.copy(groupId = groupId, groupSig = message.groupSig)
        if (frame == null || !linked || files.isDead(row, now) || queuedForMs >= HUB_GIVE_UP_AFTER_MS) {
            files.giveUpGroup(item.localId, row, if (linked) row.state.lowercase() else "unlinked")
            return null
        }
        val pending = deliveries.pendingForMessage(item.localId)
        if (pending.isEmpty()) {
            messageDao.updateStatusIfUnacknowledged(item.localId, "DELIVERED")
            outboxDao.delete(item.localId)
            return null
        }
        val wanted = files.recipientsOf(row)
        val due = pending.filter { it.memberId in wanted && members.member(groupId, it.memberId)?.isActive == true }
        if (due.isEmpty()) {
            outboxDao.delete(item.localId)
            return null
        }
        val results = coroutineScope {
            due.map { delivery ->
                async {
                    val sent = sendWithTimeout(item.localId, delivery.memberId) {
                        bridge.sendHubFile(delivery.memberId, item.localId, message.sentAt, frame)
                    }
                    delivery.memberId to sent
                }
            }.awaitAll()
        }
        val anySent = results.any { it.second }
        val nextAttemptAt = now + if (anySent && bridge.isHubAccepted(item.localId)) HUB_RESEND_MS else backoffDelayMs(item.attempts + 1)
        for ((memberId, sent) in results) {
            deliveries.reschedule(
                messageId = item.localId,
                memberId = memberId,
                state = if (sent) "SENT" else "PENDING",
                nextAttemptAt = nextAttemptAt,
            )
        }
        if (anySent) messageDao.updateStatusIfUnacknowledged(item.localId, "SENT")
        outboxDao.rescheduleAttempt(item.localId, nextAttemptAt)
        return nextAttemptAt
    }

    /** @return when this row is next due, or null when the pass ended it (given up, delivered, or unsendable). */
    private suspend fun drainGroupMessage(
        item: OutboxEntity,
        message: MessageEntity,
        now: Long,
        queuedForMs: Long,
    ): Long? {
        val deliveries = groupDeliveryDao ?: return null
        hubFiles?.outgoingFor(message)?.takeIf { it.groupId != null }?.let { row ->
            // A group file ticket never falls through to the bare message frame: it would give every receiver an empty bubble.
            return drainGroupHubFile(item, message, row, deliveries, now, queuedForMs)
        }
        val sink = lanGroupTransportSink ?: return null
        val hubHolds = hubBridge != null && enterpriseTrustStore?.isGroupLinkedToHub(message.conversationId) == true
        if (queuedForMs >= (if (hubHolds) HUB_GIVE_UP_AFTER_MS else OUTBOX_GIVE_UP_AFTER_MS)) {
            val delivered = deliveries.deliveredCount(item.localId)
            if (delivered == 0) {
                messageDao.updateStatusIfUnacknowledged(item.localId, "FAILED")
            }
            outboxDao.delete(item.localId)
            return null
        }
        val allPending = deliveries.pendingForMessage(item.localId)
        if (allPending.isEmpty()) {
            messageDao.updateStatusIfUnacknowledged(item.localId, "DELIVERED")
            outboxDao.delete(item.localId)
            return null
        }
        // A member removed (or who left) after this message was queued is no longer a recipient: nothing is sent to
        // it, and the row must not wait for an acknowledgement that can never come (RVW22 F12). Only an explicit
        // tombstone excludes a member; a row this device has no member record for is still sent to, as before.
        val roster = groupMemberDao
        val pending = if (roster == null) {
            allPending
        } else {
            allPending.filter {
                !isRevokedForHubGroup(message.conversationId, it.memberId) &&
                    roster.member(message.conversationId, it.memberId)?.isActive != false
            }
        }
        if (pending.isEmpty()) {
            if (deliveries.deliveredCount(item.localId) == 0) {
                messageDao.updateStatusIfUnacknowledged(item.localId, "FAILED")
            } else {
                messageDao.updateStatusIfUnacknowledged(item.localId, "DELIVERED")
            }
            outboxDao.delete(item.localId)
            return null
        }
        val frame = GroupWireFrame.Message(
            groupId = message.conversationId,
            messageId = message.localId,
            from = localDeviceId,
            senderName = localDisplayName,
            sentAt = message.sentAt,
            text = message.text,
            replyToId = message.replyToId,
            replyToPreview = message.replyToPreview,
            signature = message.groupSig,
        )
        val isLinkedToHub = enterpriseTrustStore?.isGroupLinkedToHub(message.conversationId) == true
        val results = coroutineScope {
            pending.map { delivery ->
                async {
                    val sent = sendWithTimeout(item.localId, delivery.memberId) {
                        sendGroupViaPaths(sink, isLinkedToHub, delivery.memberId, item.localId, message.sentAt, frame)
                    }
                    delivery.memberId to sent
                }
            }.awaitAll()
        }
        var anySent = false
        for ((memberId, sent) in results) {
            if (sent) anySent = true
            deliveries.reschedule(
                messageId = item.localId,
                memberId = memberId,
                state = if (sent) "SENT" else "PENDING",
                nextAttemptAt = now + backoffDelayMs(item.attempts + 1),
            )
        }
        if (anySent) messageDao.updateStatusIfUnacknowledged(item.localId, "SENT")
        val nextAttemptAt = now + backoffDelayMs(item.attempts + 1)
        outboxDao.rescheduleAttempt(item.localId, nextAttemptAt)
        return nextAttemptAt
    }

    /**
     * One outbox wire dispatch, bounded in time and never fatal to the batch.
     *
     * A peer whose TCP window is full blocks `WsConnection.sendText` in a kernel write until the
     * keepalive watchdog eventually closes the socket (~45 s), and the drain holds [drainMutex]
     * across the batch — so one stalled peer stalls delivery for every other peer. Treat a
     * [SEND_TIMEOUT_MS] overrun as "not sent": the row stays in the outbox and re-enters backoff.
     * Re-delivery is safe because ingestion is idempotent on `localId` (C6.2).
     *
     * NOT a substitute for real backpressure — `BoundedSendQueue` is still not wired into
     * `WsConnection` (investigation §1.2 D); that needs an ADR because it changes the transport's
     * write path for chat AND transfer frames.
     */
    private suspend fun sendWithTimeout(
        localId: String,
        target: String,
        send: suspend () -> Boolean,
    ): Boolean {
        // The write MUST run in its own job: `WsConnection.send` blocks inside
        // `synchronized(writeLock)` on the socket stream and never suspends, so a timeout wrapped
        // directly around it could not fire — cancellation is only observed at a suspension point.
        // `await()` is that suspension point; on timeout the orphan job stays blocked until the
        // socket closes, but the drain moves on.
        // Deliberately the scope's own context, not [ioDispatcher]: a stuck write must not occupy
        // the dispatcher the rest of the repository's IO work is serialized on.
        val dispatch = scope.async {
            try {
                send()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FlashLog.w("CHAT", "Transport send failed: $localId -> $target: ${e.message}", e)
                false
            }
        }
        val result = withTimeoutOrNull(SEND_TIMEOUT_MS) { dispatch.await() }
        if (result == null) {
            FlashLog.w("CHAT", "Transport send timed out after ${SEND_TIMEOUT_MS}ms: $localId -> $target")
        }
        return result == true
    }

    /**
     * Exponential backoff (#21) for a failed outbox delivery: `BASE * 2^(attempts-1)`, capped at
     * [OUTBOX_MAX_BACKOFF_MS]. [attempts] is the number of tries already made (>= 1).
     */
    private fun backoffDelayMs(attempts: Int): Long {
        val shift = (attempts - 1).coerceIn(0, 16)
        return (OUTBOX_BASE_BACKOFF_MS shl shift).coerceAtMost(OUTBOX_MAX_BACKOFF_MS)
    }

    /**
     * Bug 5: a peer session came up (first connect OR reconnect). Reset the durable outbox so
     * every queued message is retryable right now (`attempts -> 0`, `nextAttemptAt -> now`) and
     * immediately run one drain pass. Messages queued while the peer was offline therefore send
     * the instant connectivity returns, instead of sitting out a backoff window.
     *
     * Safe to call on every session-up from the network layer. Rows whose peer is still
     * unreachable simply fail once more and re-enter backoff — no message is ever lost until its
     * [OUTBOX_GIVE_UP_AFTER_MS] budget expires.
     */
    public fun notifyPeerSessionUp(peerDeviceId: String? = null) {
        scope.launch(ioDispatcher) {
            val now = timeSource.nowMs()
            // Direct rows stay globally reset (Bug 5 unchanged); a named peer additionally makes
            // that member's group deliveries retryable, so a returning member drains its backlog
            // without waking deliveries for members that are still offline.
            outboxDao.makePendingDue(now)
            peerDeviceId?.let {
                currentConnectedPeers.add(it)
                groupDeliveryDao?.makePendingDueForMember(it, now)
                onPeerSessionUp(it)
            }
            notifyOutboxDrain()
            drainOutboxOnce()
        }
    }

    public fun notifyPeerSessionDown(peerDeviceId: String) {
        currentConnectedPeers.remove(peerDeviceId)
        groupProofSessions?.onSessionDown(peerDeviceId)
    }

    /**
     * ADR-351 negative ack: the peer no longer trusts us. Fail its queued messages now instead of
     * waiting for [OUTBOX_GIVE_UP_AFTER_MS], and stop treating it as online. LAN attachment bubbles
     * track their own transfer and have no outbox row, even when their message status is SENT.
     */
    override fun failPendingToPeer(peerDeviceId: String, reason: String) {
        currentConnectedPeers.remove(peerDeviceId)
        groupProofSessions?.onSessionDown(peerDeviceId)
        scope.launch(ioDispatcher) {
            runInTransaction {
                val pending = outboxDao.unacknowledgedToPeer(peerDeviceId, localDeviceId)
                for (localId in pending) {
                    messageDao.updateStatusIfUnacknowledged(localId, "FAILED")
                    outboxDao.delete(localId)
                }
                if (pending.isNotEmpty()) {
                    FlashLog.w("CHAT", "Failed ${pending.size} queued message(s) to $peerDeviceId: $reason")
                }
            }
        }
    }

    override fun openAttachmentPicker() {}

    private fun escapeSqlLike(query: String): String {
        return query
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")
    }

    override suspend fun searchMessageBodies(query: String): Set<String> =
        searchChats(query).conversationIds

    /**
     * Structured global search (UI-024 upgrade). One Room query matches message text **or the
     * attachment file name**; the rows are then split into message hits (text matched) and file hits
     * (attachment name matched), each with the chat title, sender, snippet and timestamp the result
     * rows need. Previously every row was collapsed to a conversation id, so the UI could not say
     * *what* matched and a file name was not searchable at all.
     *
     * A row whose text and file name both match yields one hit of each kind: they are two different
     * things to find, and the scopes filter them independently. Tombstoned rows are excluded by the
     * DAO query. Titles come from the conversation row (peer name resolver for 1:1 chats), resolved
     * once per distinct conversation per query.
     */
    override suspend fun searchChats(query: String, limit: Int): FlashChatSearchResultsUi {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return FlashChatSearchResultsUi.Empty
        val escaped = escapeSqlLike(trimmed)
        return kotlinx.coroutines.withContext(ioDispatcher) {
            val rows = messageDao.searchMessages(escaped, limit = limit)
            if (rows.isEmpty()) return@withContext FlashChatSearchResultsUi.Empty
            val nowMs = timeSource.nowMs()
            val convIds = rows.map { it.conversationId }.distinct()
            val convEntities = conversationDao.getByIds(convIds).associateBy { it.id }
            val titles = HashMap<String, String>()
            suspend fun titleOf(conversationId: String): String {
                titles[conversationId]?.let { return it }
                val entity = convEntities[conversationId] ?: conversationDao.get(conversationId)
                val title = if (entity?.isGroup == true) {
                    entity.title.ifBlank { conversationId }
                } else {
                    directChatTitle(conversationId, entity?.title, peerNameResolver(conversationId))
                }
                titles[conversationId] = title
                return title
            }
            fun senderOf(row: MessageEntity): String =
                row.senderName?.ifBlank { null }
                    ?: if (row.senderId == localDeviceId) "You" else "Peer"
            val messageHits = ArrayList<FlashMessageSearchHitUi>(rows.size)
            val fileHits = ArrayList<FlashFileSearchHitUi>(rows.size)
            for (row in rows) {
                // The SQL already excludes marker rows from the text match; this keeps one out of a text
                // hit when it was returned because its FILE NAME matched, which is how a voice note is
                // still found. Without it the snippet would be the raw `vmsg:...` blob (F36).
                val textMatches = FlashSearchText.contains(row.text, trimmed) && !isInternalMarkerText(row.text)
                val fileName = row.attachmentName?.takeIf { it.isNotBlank() }
                val nameMatches = fileName != null && FlashSearchText.contains(fileName, trimmed)
                if (!textMatches && !nameMatches) continue
                val title = titleOf(row.conversationId)
                val sender = senderOf(row)
                val timeLabel = formatTimestamp(row.sentAt, nowMs)
                if (textMatches) {
                    messageHits += FlashMessageSearchHitUi(
                        messageId = row.localId,
                        conversationId = row.conversationId,
                        conversationTitle = title,
                        senderName = sender,
                        snippet = FlashSearchText.snippet(row.text, trimmed),
                        timestampMs = row.sentAt,
                        timeLabel = timeLabel,
                        isMine = row.senderId == localDeviceId,
                    )
                }
                // A file hit only when the attachment's own name matched; a text match must not drag an unrelated attachment in.
                if (fileName != null && nameMatches) {
                    fileHits += FlashFileSearchHitUi(
                        messageId = row.localId,
                        conversationId = row.conversationId,
                        conversationTitle = title,
                        senderName = sender,
                        fileName = fileName,
                        fileSizeBytes = row.attachmentSize,
                        mimeType = row.attachmentMime ?: "application/octet-stream",
                        timestampMs = row.sentAt,
                        timeLabel = timeLabel,
                        isMine = row.senderId == localDeviceId,
                    )
                }
            }
            FlashChatSearchResultsUi(messageHits = messageHits, fileHits = fileHits)
        }
    }

    override fun observeRecentSearches(limit: Int): Flow<List<String>> =
        recentSearchDao.observeRecent(limit).map { rows -> rows.map { it.query } }

    override suspend fun recordRecentSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        kotlinx.coroutines.withContext(ioDispatcher) {
            recentSearchDao.upsert(RecentSearchEntity(query = trimmed, usedAt = timeSource.nowMs()))
        }
    }

    override suspend fun clearRecentSearches() {
        kotlinx.coroutines.withContext(ioDispatcher) { recentSearchDao.clearAll() }
    }

    override suspend fun searchColleagues(query: String, limit: Int): Set<String> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptySet()
        val resolver = orgPeerResolver ?: return emptySet()
        return resolver.searchColleagueIds(trimmed, limit)
    }

    override suspend fun searchConversationMessages(
        conversationId: String,
        query: String,
        limit: Int,
    ): List<String> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val escaped = escapeSqlLike(trimmed)
        return kotlinx.coroutines.withContext(ioDispatcher) {
            messageDao.searchConversationMessages(conversationId, escaped, limit)
                .map { it.localId }
        }
    }

    override fun toggleReaction(messageId: String, emoji: String) {
        val activeConv = activeConversationId
        scope.launch(ioDispatcher) {
            val conversationId = messageDao.getByLocalId(messageId)?.conversationId
                ?: activeConv
                ?: return@launch
            val isGroup = conversationDao.get(conversationId)?.isGroup == true
            val members = groupMemberDao
            if (isGroup && members != null && isRemovedHere(members, conversationId)) {
                return@launch
            }
            // Toggle our own reaction: if we already reacted with this emoji, remove it; else add it.
            // H-26: read-then-write under one lock, so two quick taps are add then remove instead of both reading "not reacted".
            val isAdded = reactionToggleLock.withLock {
                val existing = reactionDao.get(messageId, emoji)
                val currentlySelf = existing?.selfReacted == true ||
                    (existing != null && localDeviceId in decodeReactorIds(existing.reactorIdsJson))
                val adding = !currentlySelf
                applyReactionDelta(messageId, emoji, localDeviceId, adding)
                adding
            }
            val frame = MessageWireFrame.ReactionFrame(
                messageId = messageId,
                conversationId = conversationId,
                memberId = localDeviceId,
                emoji = emoji,
                isAdded = isAdded,
            )
            if (isGroup) {
                members?.activeMembers(conversationId)
                    ?.filter { it.deviceId != localDeviceId && isGroupPeerTrusted(conversationId, it.deviceId) }
                    ?.forEach { member -> transportSink?.send(member.deviceId, frame) }
            } else {
                // Broadcast the delta so the peer's aggregate matches (#7).
                transportSink?.send(conversationId, frame)
            }
        }
    }

    override fun setTyping(isTyping: Boolean) {
        val conversationId = activeConversationId ?: return
        scope.launch(ioDispatcher) {
            val isGroup = conversationDao.get(conversationId)?.isGroup == true
            val members = groupMemberDao
            if (isGroup && members != null && isRemovedHere(members, conversationId)) {
                return@launch
            }
            val frame = MessageWireFrame.TypingFrame(
                conversationId = conversationId,
                memberId = localDeviceId,
                memberName = localDisplayName,
                isTyping = isTyping,
                timestampMs = timeSource.nowMs(),
            )
            if (isGroup) {
                members?.activeMembers(conversationId)
                    ?.filter { it.deviceId != localDeviceId && isGroupPeerTrusted(conversationId, it.deviceId) }
                    ?.forEach { member -> transportSink?.send(member.deviceId, frame) }
            } else {
                // Keep the direct route and MessageWireFrame bytes exactly as before F5.3.
                transportSink?.send(conversationId, frame)
            }
        }
    }

    /**
     * Applies a single reactor's add/remove of [emoji] on [messageId] to the aggregated row (#7).
     * Recomputes count + self-flag from the reactor set and removes the row when it empties. Shared
     * by the local toggle and inbound peer frames so both sides converge on the same aggregate.
     */
    private suspend fun applyReactionDelta(
        messageId: String,
        emoji: String,
        reactorId: String,
        isAdded: Boolean,
    ) {
        val existing = reactionDao.get(messageId, emoji)
        val reactors = decodeReactorIds(existing?.reactorIdsJson).toMutableSet()
        if (isAdded) reactors.add(reactorId) else reactors.remove(reactorId)
        if (reactors.isEmpty()) {
            reactionDao.remove(messageId, emoji)
        } else {
            reactionDao.upsert(
                ReactionEntity(
                    messageId = messageId,
                    emoji = emoji,
                    count = reactors.size,
                    selfReacted = localDeviceId in reactors,
                    reactorIdsJson = encodeReactorIds(reactors.toList()),
                ),
            )
        }
    }

    /** Encodes reactor ids as a minimal JSON string array; ids are UUIDs (no escaping needed). */
    private fun encodeReactorIds(ids: List<String>): String =
        ids.joinToString(prefix = "[", postfix = "]", separator = ",") { "\"$it\"" }

    /**
     * F1: bumps a conversation's recency WITHOUT clobbering its identity. Attachment and call
     * rows used to upsert a fresh `ConversationEntity(isGroup = false, title = <raw id>)`, and
     * `@Upsert` is a full-row replace — observed on device: sending a voice note to a group
     * rewrote the thread's title to the groupId and reset `isGroup`, which demoted the whole
     * header back to a direct chat. A group row therefore updates `sortOrder` only; a direct
     * chat keeps the exact prior derivation via [directFallbackTitle].
     */
    private suspend fun touchConversation(
        conversationId: String,
        now: Long,
        directFallbackTitle: String? = null,
    ) {
        // ERROR-087: read-modify-write of the row; in its own write transaction so a read cursor written in between
        // (the open chat acknowledging the message just inserted) is not overwritten with the stale copy.
        runInTransaction { touchConversationInTransaction(conversationId, now, directFallbackTitle) }
    }

    /** [touchConversation] for a caller that is already inside a [runInTransaction] block (a transaction does not nest here). */
    private suspend fun touchConversationInTransaction(
        conversationId: String,
        now: Long,
        directFallbackTitle: String? = null,
    ) {
        val resolved = (directFallbackTitle ?: peerNameResolver(conversationId))
            ?.let(HubNames::clean)
            ?.takeIf { it != conversationId }
        val existing = conversationDao.get(conversationId)
        if (existing != null && existing.isGroup) {
            // ERROR-1103 (A): a group keeps its title, as the KDoc above says. The direct-chat title derivation below
            // threw away a hub group title equal to its id (a console group named "test" has id "test") and stored
            // "Unknown device" on the first send, call or file.
            conversationDao.upsert(existing.copy(sortOrder = now, archived = false))
            return
        }
        if (existing != null) {
            // ADR-353: keep a known name through a revoke; replace only a blank/raw/placeholder title. A resolver
            // answer is fresh and wins, so a rename is reflected.
            val stored = existing.title.let(HubNames::clean)?.takeIf { it != conversationId }
            val title = resolved ?: stored ?: UNKNOWN_DEVICE_TITLE
            conversationDao.upsert(existing.copy(title = title, sortOrder = now, archived = false))
            return
        }
        conversationDao.upsert(
            ConversationEntity(
                id = conversationId,
                title = resolved ?: UNKNOWN_DEVICE_TITLE,
                isGroup = false,
                sortOrder = now,
                archived = false,
            ),
        )
    }

    /** [touchGroupConversationInTransaction] in its own write transaction (ERROR-087, as [touchConversation]). */
    private suspend fun touchGroupConversation(groupId: String, now: Long) {
        runInTransaction { touchGroupConversationInTransaction(groupId, now) }
    }

    /**
     * ERROR-1103 (B): bumps a GROUP's recency. A missing or damaged row is rebuilt as a group row
     * ([groupConversationRowInTransaction]); it never becomes a direct "Unknown device" chat, which is what
     * [touchConversationInTransaction] created for a group file, media or call row that arrived after the chat was deleted.
     */
    private suspend fun touchGroupConversationInTransaction(groupId: String, now: Long) {
        val row = groupConversationRowInTransaction(groupId, now) ?: return
        conversationDao.upsert(row.copy(sortOrder = now, archived = false))
    }

    /**
     * ERROR-1103 (B): true when [id] names a group this device knows, even with no conversation row or with a damaged
     * direct row: a hub roster statement is stored for it, it is linked to the hub, or it has group member rows.
     */
    private suspend fun isKnownGroupId(id: String): Boolean =
        hubGroupRosters?.isHubGroup(id) == true ||
            enterpriseTrustStore?.isGroupLinkedToHub(id) == true ||
            groupMemberDao?.allMembers(id)?.isNotEmpty() == true

    /**
     * ERROR-1103 (B): the group row for [groupId], rebuilt as a group when it is missing or was stored as a direct chat.
     * Null when this device may not have the chat: a hub group whose current roster does not name it (or whose roster
     * cannot be read), or a LAN group it left or was removed from. The caller must not fall back to a direct chat.
     */
    private suspend fun groupConversationRowInTransaction(groupId: String, now: Long): ConversationEntity? {
        val existing = conversationDao.get(groupId)
        if (existing != null && existing.isGroup) return existing
        val rosters = hubGroupRosters
        val roster = rosters?.current(groupId, now)
        if (rosters?.isHubGroup(groupId) == true) {
            if (roster == null || localDeviceId !in roster.memberDeviceIds) return null
        } else {
            val members = groupMemberDao ?: return null
            val rows = members.allMembers(groupId)
            if (rows.none { it.isActive } || isRemovedHere(members, groupId)) return null
        }
        val knownTitle = roster?.groupName?.let(HubNames::clean) ?: groupTitleCache[groupId]?.let(HubNames::clean)
        val row = if (existing != null) {
            existing.copy(isGroup = true, title = repairedGroupTitle(existing.title, groupId, knownTitle))
        } else {
            ConversationEntity(
                id = groupId,
                title = knownTitle ?: groupId,
                isGroup = true,
                sortOrder = now,
                groupCreatedBy = roster?.adminDeviceIds?.firstOrNull().orEmpty(),
                groupCreatedAt = now,
            )
        }
        conversationDao.upsert(row)
        FlashProbe.emit(
            "conv.group.restored",
            "group" to FlashProbe.short(groupId),
            "from" to if (existing == null) "missing" else "direct",
        )
        return row
    }

    /** ERROR-1103: a group title that is blank, the group's id or the direct-chat placeholder is replaced by [knownTitle]. */
    private fun repairedGroupTitle(stored: String, groupId: String, knownTitle: String?): String {
        val clean = HubNames.clean(stored)
        val damaged = clean == null || clean == groupId || clean == UNKNOWN_DEVICE_TITLE
        return if (damaged) knownTitle ?: groupId else stored
    }

    /**
     * ERROR-087: creates or refreshes a DIRECT chat's row WITHOUT replacing what only this device decides about it.
     * `@Upsert` is a full-row replace, so a freshly built [ConversationEntity] reset `lastReadCursor` on every inbound or
     * outbound text (a NULL cursor counts every message the peer ever sent as unread) and put `pinned` / `muted` back to
     * false. A new message brings an archived chat back, as [touchConversationInTransaction] does.
     *
     * Run it inside the same [runInTransaction] block as the message insert it accompanies: it reads the row and writes it
     * back, and a cursor written in between would otherwise be lost.
     */
    private suspend fun upsertDirectConversation(conversationId: String, title: String?, sortOrder: Long) {
        val existing = conversationDao.get(conversationId)
        if (existing != null && existing.isGroup) {
            // ERROR-1103: a direct-chat write never turns a group row into a direct one or renames it.
            FlashLog.w("CHAT", "Direct conversation write for group ${FlashProbe.short(conversationId)} kept as a group")
            conversationDao.upsert(existing.copy(sortOrder = sortOrder, archived = false))
            return
        }
        val resolved = title?.let(HubNames::clean)?.takeIf { it != conversationId }
        if (existing != null) {
            // ADR-353: a revoke clears the name resolver, not the stored name. A known title survives; a raw/blank
            // one is replaced by the new answer or by the neutral placeholder, never by the UUID.
            val stored = existing.title.let(HubNames::clean)?.takeIf { it != conversationId }
            conversationDao.upsert(
                existing.copy(
                    title = resolved ?: stored ?: UNKNOWN_DEVICE_TITLE,
                    sortOrder = sortOrder,
                    archived = false,
                ),
            )
        } else {
            conversationDao.upsert(
                ConversationEntity(
                    id = conversationId,
                    title = resolved ?: UNKNOWN_DEVICE_TITLE,
                    isGroup = false,
                    sortOrder = sortOrder,
                ),
            )
        }
    }

    /**
     * ERROR-087: the legacy (v1) group `Create` / `State` write. An existing row keeps its position, provenance, archive,
     * pin, mute and read cursor and only takes the new [title]; a new row starts at [sortOrder]. Run inside a
     * [runInTransaction] block for the same reason as [upsertDirectConversation].
     */
    private suspend fun upsertLegacyGroupConversation(
        groupId: String,
        title: String,
        sortOrder: Long,
        createdBy: String?,
        createdAt: Long?,
    ) {
        val existing = conversationDao.get(groupId)
        conversationDao.upsert(
            existing?.copy(
                title = title,
                isGroup = true,
                groupCreatedBy = existing.groupCreatedBy ?: createdBy,
                groupCreatedAt = existing.groupCreatedAt ?: createdAt,
            ) ?: ConversationEntity(
                id = groupId,
                title = title,
                isGroup = true,
                sortOrder = sortOrder,
                groupCreatedBy = createdBy,
                groupCreatedAt = createdAt,
            ),
        )
    }


    /** Extracts quoted values from a JSON string array; tolerant of null/blank/legacy rows. */
    private fun decodeReactorIds(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        return JSON_QUOTED_REGEX.findAll(json).map { it.groupValues[1] }.toList()
    }

    override fun enterListSelectionMode(conversationId: String) {
        _chatListState.update { it.copy(selectionMode = true, selectedIds = setOf(conversationId)) }
    }

    override fun toggleListSelection(conversationId: String) {
        _chatListState.update { state ->
            val updated = state.selectedIds.toMutableSet()
            if (conversationId in updated) updated.remove(conversationId) else updated.add(conversationId)
            state.copy(selectedIds = updated, selectionMode = updated.isNotEmpty())
        }
    }

    override fun clearListSelection() {
        _chatListState.update { it.copy(selectionMode = false, selectedIds = emptySet()) }
    }

    override fun archiveConversation(conversationId: String) {
        scope.launch(ioDispatcher) {
            conversationDao.setArchived(conversationId, true)
        }
    }

    override fun deleteMessage(localId: String) {
        scope.launch(ioDispatcher) {
            // Tombstone rather than hard-delete so history keyset pagination stays stable; the
            // observe/history queries filter `deletedAt IS NULL`, so it vanishes from the thread.
            val upload = messageDao.getByLocalId(localId)?.let { hubFiles?.outgoingFor(it) }
            messageDao.markDeleted(localId, timeSource.nowMs())
            if (upload != null && upload.state == HubFileStates.UPLOADING) onHubFileMessageDeleted?.invoke(upload.transferId)
            // Also drop any pending outbox row: a message deleted before it drained must NOT still
            // be transmitted to the peer. The drain loop additionally re-checks the tombstone, so a
            // row already claimed for this tick is discarded rather than sent.
            outboxDao.delete(localId)
        }
    }

    /**
     * Retries a persisted group `DeleteForEveryone` tombstone for a member that was offline when
     * the author deleted the message (ERROR-1124), preserving authorship and active-membership checks.
     */
    private suspend fun drainGroupDelete(item: OutboxEntity, now: Long): Long? {
        val parts = item.localId.removePrefix(GROUP_DELETE_OUTBOX_PREFIX).split('|')
        if (parts.size != 3) {
            outboxDao.delete(item.localId)
            return null
        }
        val (groupId, messageId, targetPeerId) = parts
        if (now - item.createdAt > GROUP_DELETE_MAX_AGE_MS) {
            outboxDao.delete(item.localId)
            return null
        }
        val message = messageDao.getByLocalId(messageId)
        if (message == null ||
            message.conversationId != groupId ||
            message.senderId != localDeviceId ||
            message.deletedAt == null
        ) {
            outboxDao.delete(item.localId)
            return null
        }
        val members = groupMemberDao
        if (members == null || !isActiveGroupMember(members, groupId, targetPeerId)) {
            outboxDao.delete(item.localId)
            return null
        }
        val frame = GroupWireFrame.DeleteForEveryone(
            groupId = groupId,
            messageId = messageId,
            from = localDeviceId,
        )
        val sent = groupTransportSink?.send(targetPeerId, frame) == true
        if (sent) {
            outboxDao.delete(item.localId)
            return null
        }
        val nextAttemptAt = now + backoffDelayMs(item.attempts + 1)
        outboxDao.rescheduleAttempt(item.localId, nextAttemptAt)
        return nextAttemptAt
    }

    override fun deleteMessageForEveryone(localId: String) {
        scope.launch(ioDispatcher) {
            val message = messageDao.getByLocalId(localId) ?: return@launch
            if (message.senderId != localDeviceId || message.deletedAt != null) return@launch
            val conversation = conversationDao.get(message.conversationId) ?: return@launch

            // Apply the local tombstone before attempting the network, and always retire a queued
            // message so an older payload cannot be sent after its deletion action.
            val upload = hubFiles?.outgoingFor(message)
            val nowMs = timeSource.nowMs()
            messageDao.markDeleted(localId, nowMs)
            messageDao.clearReplyPreviews(localId)
            outboxDao.delete(localId)
            upload?.let { onHubFileMessageDeleted?.invoke(it.transferId) }

            if (conversation.isGroup) {
                onGroupMessageDeletedForEveryone?.invoke(conversation.id, localId)
                val members = groupMemberDao ?: return@launch
                val frame = GroupWireFrame.DeleteForEveryone(
                    groupId = conversation.id,
                    messageId = localId,
                    from = localDeviceId,
                )
                var anyQueued = false
                members.activeMembers(conversation.id)
                    .filter { it.deviceId != localDeviceId && isGroupPeerTrusted(conversation.id, it.deviceId) }
                    .forEach { member ->
                        val sent = groupTransportSink?.send(member.deviceId, frame) == true
                        if (!sent) {
                            // ERROR-1124: keep a bounded durable retry so an offline LAN member
                            // receives the delete when its session reconnects.
                            outboxDao.enqueue(
                                OutboxEntity(
                                    localId = "$GROUP_DELETE_OUTBOX_PREFIX${conversation.id}|$localId|${member.deviceId}",
                                    attempts = 0,
                                    nextAttemptAt = nowMs + backoffDelayMs(1),
                                    payloadJson = "",
                                    createdAt = nowMs,
                                ),
                            )
                            anyQueued = true
                        }
                    }
                if (anyQueued) notifyOutboxDrain()
            } else {
                transportSink?.send(
                    conversation.id,
                    MessageWireFrame.DeleteForEveryone(
                        messageId = localId,
                        conversationId = conversation.id,
                        from = localDeviceId,
                    ),
                )
            }
        }
    }

    override fun deleteConversations(ids: Set<String>) {
        if (ids.isEmpty()) return
        val list = ids.toList()
        scope.launch(ioDispatcher) {
            runInTransaction {
                // Hard-delete both tables atomically so a racing notification reply cannot insert
                // a message between the message and conversation deletions.
                messageDao.deleteByConversations(list)
                conversationDao.deleteConversations(list)
                list.forEach { messagePinDao?.clearConversation(it) }
                list.forEach {
                    groupHistoryDao?.deleteState(it)
                    groupHistoryDao?.deleteWatermarks(it)
                }
            }
            // In-flight commits finish before pruning. Later arrivals see the deleted thread.
            lookInboxMutex.withLock { forgetLooks?.invoke(ids) }
            notifyConversationsRemoved(list.toSet())
        }
        clearListSelection()
    }

    private fun notifyConversationsRemoved(ids: Set<String>) {
        runCatching { onConversationsRemoved?.invoke(ids) }
            .onFailure { FlashLog.w("CHAT", "Unable to notify the host of conversation removal", it) }
    }

    override fun setConversationsPinned(ids: Set<String>, pinned: Boolean) {
        if (ids.isEmpty()) return
        scope.launch(ioDispatcher) {
            ids.forEach { conversationDao.setPinned(it, pinned) }
        }
        clearListSelection()
    }

    /** Tells the host about a new message, unless the person muted that chat: it still counts as unread (ERROR-1172). */
    private suspend fun alertInboundText(conversationId: String, senderName: String?, text: String, groupTitle: String?) {
        if (!isMuted(conversationId)) onInboundTextMessageWithGroupTitle(conversationId, senderName, text, groupTitle)
    }

    /** [alertInboundText] for a file. */
    private suspend fun alertInboundAttachment(
        conversationId: String,
        senderName: String?,
        fileName: String,
        mimeType: String,
        groupTitle: String?,
    ) {
        if (!isMuted(conversationId)) {
            onInboundAttachmentWithGroupTitle(conversationId, senderName, fileName, mimeType, groupTitle)
        }
    }

    /** Asks the database, not the chat list, which may not have loaded yet. A failed read alerts rather than hides. */
    private suspend fun isMuted(conversationId: String): Boolean = try {
        conversationDao.get(conversationId)?.muted == true
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        FlashLog.w("CHAT", "Could not read whether a chat is muted; alerting", error)
        false
    }

    override suspend fun isTransferInMutedChat(transferId: String, peerDeviceId: String?): Boolean {
        // Read before the row check: the intro is dropped just before its message is written.
        val introducedGroup = pendingGroupMedia[transferId]?.groupId
        if (messageDao.attachmentInMutedChat(transferId)) return true
        if (messageDao.existsAttachment(transferId)) return false
        return (introducedGroup ?: peerDeviceId)?.let { isMuted(it) } == true
    }

    override fun setConversationsMuted(ids: Set<String>, muted: Boolean) {
        if (ids.isEmpty()) return
        scope.launch(ioDispatcher) {
            ids.forEach { conversationDao.setMuted(it, muted) }
        }
        clearListSelection()
    }

    override fun setRadioPolicy(conversationId: String, policy: FlashRadioPolicy) {
        radioPolicyNow.update { it + (conversationId to policy) }
        scope.launch(ioDispatcher) {
            conversationDao.setRadioPolicy(conversationId, policy.name)
        }
    }

    override fun markConversationUnread(conversationId: String) {
        scope.launch(ioDispatcher) {
            conversationDao.clearLastReadCursor(conversationId)
        }
    }

    override fun markConversationsRead(ids: Set<String>) {
        if (ids.isEmpty()) return
        scope.launch(ioDispatcher) {
            // Advance each thread's read cursor to its newest message so the unread badge clears.
            ids.forEach { id ->
                messageDao.newestLocalId(id)?.let { conversationDao.updateLastReadCursor(id, it) }
            }
        }
        clearListSelection()
    }

    override fun archiveConversations(ids: Set<String>) {
        if (ids.isEmpty()) return
        scope.launch(ioDispatcher) {
            ids.forEach { conversationDao.setArchived(it, true) }
        }
        clearListSelection()
    }

    override fun unarchiveConversation(conversationId: String) {
        scope.launch(ioDispatcher) {
            conversationDao.setArchived(conversationId, false)
        }
    }

    override fun unarchiveConversations(ids: Set<String>) {
        if (ids.isEmpty()) return
        scope.launch(ioDispatcher) {
            ids.forEach { conversationDao.setArchived(it, false) }
        }
        clearListSelection()
    }

    /**
     * Joins an attachment row with its live transfer progress and populates the rich UI attachment
     * fields (B4). Image/video MIME renders an inline thumbnail (video adds a play overlay) **once the
     * bytes are local**; anything else — including media still awaiting acceptance or download —
     * becomes a file card. Text-only rows return unchanged.
     */
    /**
     * Infers an accurate MIME type from filename/path when the stored MIME is generic or missing,
     * ensuring video and image formats (like MKV, MP4, WebM, MOV, JPEG, PNG, etc.) are correctly
     * recognized for in-bubble preview and playback.
     */
    private fun resolveEffectiveMime(storedMime: String?, name: String, path: String?): String {
        if (!storedMime.isNullOrBlank() &&
            storedMime != "application/octet-stream" &&
            storedMime != "*/*" &&
            storedMime != "application/unknown"
        ) {
            return storedMime
        }
        val ext = (name.substringAfterLast('.', "")
            .ifBlank { path?.substringAfterLast('.', "") ?: "" })
            .lowercase()
        return when (ext) {
            "mkv" -> "video/x-matroska"
            "mp4", "m4v" -> "video/mp4"
            "webm" -> "video/webm"
            "mov" -> "video/quicktime"
            "avi" -> "video/x-msvideo"
            "3gp", "3gpp" -> "video/3gpp"
            "ts" -> "video/mp2t"
            "flv" -> "video/x-flv"
            "wmv" -> "video/x-ms-wmv"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "heic" -> "image/heic"
            "heif" -> "image/heif"
            "svg" -> "image/svg+xml"
            "bmp" -> "image/bmp"
            "mp3" -> "audio/mpeg"
            "ogg", "opus" -> "audio/ogg"
            "m4a", "aac" -> "audio/mp4"
            "wav" -> "audio/wav"
            "flac" -> "audio/flac"
            "pdf" -> "application/pdf"
            "apk" -> "application/vnd.android.package-archive"
            "zip" -> "application/zip"
            // Shared table, not `android.webkit.MimeTypeMap`: the framework call is an Android
            // API that hard-fails a JVM compile, which blocks this file's move to `commonMain`
            // (slice 4). `FlashMimeTypes` mirrors these explicit rows one-for-one and covers the
            // common document/archive cases the framework used to answer; anything exotic falls
            // through to the stored MIME / `*/*` — a generic card, never a wrong preview.
            else -> FlashMimeTypes.fromExtension(ext)
                ?: (storedMime?.ifBlank { "*/*" } ?: "*/*")
        }
    }

    private fun resolveAttachmentProgress(
        entity: MessageEntity,
        progressByTransfer: Map<String, FlashAttachmentProgress>,
    ): FlashAttachmentProgress? {
        val transferId = entity.attachmentTransferId ?: return null
        return progressByTransfer[transferId] ?: run {
            val recipientTransfers = groupMessageTransfers[transferId]?.toList().orEmpty().mapNotNull { progressByTransfer[it] }
            if (recipientTransfers.isNotEmpty()) {
                val allDownloaded = recipientTransfers.all { it.status == FlashFileTransferStatus.Downloaded }
                val anyTransferring = recipientTransfers.any { it.status == FlashFileTransferStatus.Transferring }
                val anyPaused = recipientTransfers.any { it.status == FlashFileTransferStatus.Paused }
                val anyAwaiting = recipientTransfers.any { it.status == FlashFileTransferStatus.AwaitingAcceptance }
                val allCancelled = recipientTransfers.all { it.status == FlashFileTransferStatus.Cancelled }
                val allFailed = recipientTransfers.all {
                    it.status == FlashFileTransferStatus.Failed || it.status == FlashFileTransferStatus.Cancelled
                }
                val status = when {
                    allDownloaded -> FlashFileTransferStatus.Downloaded
                    anyTransferring -> FlashFileTransferStatus.Transferring
                    anyPaused -> FlashFileTransferStatus.Paused
                    anyAwaiting -> FlashFileTransferStatus.AwaitingAcceptance
                    allCancelled -> FlashFileTransferStatus.Cancelled
                    allFailed -> FlashFileTransferStatus.Failed
                    else -> FlashFileTransferStatus.Transferring
                }
                val avgProgress = recipientTransfers.map { it.progress }.average().toFloat()
                val totalSpeed = recipientTransfers.sumOf { it.speedMbps.toDouble() }.toFloat()
                val maxEta = recipientTransfers.maxOfOrNull { it.etaSeconds } ?: 0
                val path = recipientTransfers.firstOrNull { !it.localPath.isNullOrBlank() }?.localPath
                val anyCanGoOffline = recipientTransfers.any { it.canGoOffline }
                val maxHolders = recipientTransfers.maxOfOrNull { it.holdersOnline } ?: 0
                val firstWaitReason = recipientTransfers.firstOrNull { it.waitReason != null }?.waitReason
                val firstError = recipientTransfers.firstOrNull { !it.errorMessage.isNullOrBlank() }?.errorMessage
                val sumDone = recipientTransfers.sumOf { it.bytesDone }
                val sumTotal = recipientTransfers.sumOf { it.bytesTotal }
                FlashAttachmentProgress(
                    progress = avgProgress,
                    status = status,
                    localPath = path,
                    speedMbps = totalSpeed,
                    etaSeconds = maxEta,
                    waitReason = firstWaitReason,
                    canGoOffline = anyCanGoOffline,
                    holdersOnline = maxHolders,
                    errorMessage = firstError,
                    bytesDone = sumDone,
                    bytesTotal = sumTotal,
                    pieceBlocks = recipientTransfers.firstOrNull { it.pieceBlocks.isNotEmpty() }?.pieceBlocks.orEmpty(),
                )
            } else null
        }
    }

    private fun applyAttachmentWithLive(
        base: FlashMessageUi,
        entity: MessageEntity,
        live: FlashAttachmentProgress?,
    ): FlashMessageUi {
        val transferId = entity.attachmentTransferId ?: return base
        val name = entity.attachmentName ?: "file"
        // Prefer the live transfer's path (the received file materialises on completion); fall back
        // to the row's stored path (the source URI stamped at send time).
        val path = live?.localPath?.ifBlank { null } ?: entity.attachmentPath
        val mime = resolveEffectiveMime(entity.attachmentMime, name, path)
        val status = live?.status
            ?: if (path != null) FlashFileTransferStatus.Downloaded else FlashFileTransferStatus.NotDownloaded
        val progress = live?.progress ?: if (status == FlashFileTransferStatus.Downloaded) 1f else 0f
        // A media tile can only show bytes that already exist locally. An inbound offer has no path
        // and no permission to fetch one until the user accepts, so it has to fall through to the
        // file card — the only surface carrying Accept/Decline, progress and "Tap to retry". The
        // video branch already guarded this; the image branch did not, which is why a received photo
        // rendered as a dead gradient tile with no way to accept it and nothing to decode.
        val renderable = path != null && status == FlashFileTransferStatus.Downloaded
        return when {
            renderable && (mime.startsWith("image/") || mime.startsWith("video/")) -> base.copy(
                images = listOf(
                    FlashImageAttachmentUi(
                        id = transferId,
                        uri = path,
                        thumbUri = path,
                        mimeType = mime,
                        isVideo = mime.startsWith("video/"),
                    ),
                ),
            )
            mime.startsWith("audio/") -> {
                val (durationMs, amplitudes) = decodeVoiceMeta(entity.text)
                base.copy(
                    // Voice rows have no body text — clear the encoded metadata blob.
                    text = "",
                    voiceAttachments = listOf(
                        FlashVoiceAttachmentUi(
                            id = transferId,
                            uri = path,
                            durationMs = durationMs,
                            amplitudes = amplitudes,
                            mimeType = mime,
                            transferStatus = status,
                        ),
                    ),
                )
            }
            else -> {
                val recipientView = if (base.isMine && live != null && live.recipients.isNotEmpty() &&
                    status != FlashFileTransferStatus.Downloaded
                ) {
                    buildFileRecipientView(
                        recipients = live.recipients,
                        knownRecipientCount = base.deliveredTotal ?: 0,
                        nameOf = { id -> openGroupMemberNames[id] ?: peerNameResolver(id) },
                    )
                } else null
                val detailLine = if (live?.viaHub == true) {
                    hubFileDetailLine(base.isMine, status, live)
                } else if (recipientView != null) {
                    recipientView.summaryLine(live?.canGoOffline == true)
                } else if (base.isMine) {
                    if (live?.canGoOffline == true && status != FlashFileTransferStatus.Downloaded) {
                        if (base.deliveredTo != null && base.deliveredTotal != null && base.deliveredTotal > 0) {
                            "Delivered to ${base.deliveredTo} of ${base.deliveredTotal} · You can go offline now"
                        } else {
                            "You can go offline now"
                        }
                    } else if (base.deliveredTo != null && base.deliveredTotal != null && base.deliveredTotal > 0 && status != FlashFileTransferStatus.Downloaded) {
                        "Delivered to ${base.deliveredTo} of ${base.deliveredTotal}"
                    } else if (!live?.errorMessage.isNullOrBlank()) {
                        live?.errorMessage
                    } else null
                } else {
                    if (live?.waitReason != null) {
                        when (live.waitReason) {
                            "WaitingForSender" -> {
                                val done = live.bytesDone
                                val total = entity.attachmentSize
                                if (done > 0L && total > 0L) {
                                    TransferFailureText.waitingForSenderProgress(base.senderName, done, total)
                                } else {
                                    TransferFailureText.waitingForSender(base.senderName)
                                }
                            }
                            "WaitingForHolders" -> TransferFailureText.WAITING_FOR_MISSING_PARTS
                            "WaitingForNetwork" -> TransferFailureText.WAITING_FOR_WIFI
                            "WaitingForSpace" -> "Not enough free space"
                            "WaitingForStorage" -> TransferFailureText.STORAGE_UNAVAILABLE
                            "WaitingForSystem" -> TransferFailureText.SYSTEM_TIMEOUT
                            "WaitingForSession" -> TransferFailureText.CONNECTING_MEMBERS
                            else -> null
                        }
                    } else if (live == null && path == null && entity.swarmRoot != null && swarmAnnouncementListener == null) {
                        // ERROR-120: the offer is kept but nothing here can fetch it; say so instead of a dead "Tap to download".
                        SWARM_OFF_DETAIL
                    } else if ((live?.holdersOnline ?: 0) > 1 && status == FlashFileTransferStatus.Transferring) {
                        "Getting it from ${live?.holdersOnline} devices"
                    } else if (!live?.errorMessage.isNullOrBlank()) {
                        live?.errorMessage
                    } else null
                }
                base.copy(
                    fileAttachments = listOf(
                        FlashFileAttachmentUi(
                            id = transferId,
                            name = name,
                            sizeBytes = entity.attachmentSize,
                            mimeType = mime,
                            transferStatus = status,
                            // A sender's own bytes are always complete; what it is waiting on is the members' copies.
                            transferProgress = recipientView?.meanProgress ?: progress,
                            transferSpeedMbps = live?.speedMbps ?: 0f,
                            etaSeconds = live?.etaSeconds ?: 0,
                            localUri = path,
                            waitReason = live?.waitReason,
                            canGoOffline = live?.canGoOffline ?: false,
                            holdersOnline = live?.holdersOnline ?: 0,
                            detailLine = detailLine,
                            pieceBlocks = live?.pieceBlocks.orEmpty(),
                            recipients = recipientView?.rows.orEmpty(),
                            recipientsTotal = recipientView?.total ?: 0,
                        ),
                    ),
                )
            }
        }
    }

    /**
     * A hub file's bubble line (ADR-216): the hub's own reason while it waits or after it failed (never "Waiting for
     * Wi-Fi", which is false on mobile data), otherwise which way it is going. The card appends the percentage.
     */
    private fun hubFileDetailLine(isMine: Boolean, status: FlashFileTransferStatus, live: FlashAttachmentProgress): String? =
        when {
            status == FlashFileTransferStatus.Downloaded || status == FlashFileTransferStatus.Paused -> null
            !live.errorMessage.isNullOrBlank() -> live.errorMessage
            status == FlashFileTransferStatus.Transferring -> if (isMine) HubFileText.SENDING else HubFileText.DOWNLOADING
            else -> null
        }

    /**
     * Turns a `cmsg:`-marked row into a call bubble; every other row passes through untouched.
     *
     * The marker lives in the `text` column (same trick as voice notes) so a call log costs no
     * schema migration. Delivery ticks are cleared: a call is not a message in flight.
     */
    private fun applyCallEvent(base: FlashMessageUi, entity: MessageEntity): FlashMessageUi {
        val event = decodeCallMeta(entity.text) ?: return base
        return base.copy(text = "", deliveryStatus = null, callEvent = event)
    }

    /** Packs a call row into the (otherwise unused) text column: `cmsg:<kind>:<0|1>:<durationMs>`. */
    private fun encodeCallMeta(
        kind: FlashCallEventKind,
        video: Boolean,
        durationMs: Long,
    ): String = "$CALL_META_PREFIX${kind.name}:${if (video) 1 else 0}:${durationMs.coerceAtLeast(0L)}"

    /** Inverse of [encodeCallMeta]. Null for any row that is not a call row. */
    private fun decodeCallMeta(text: String?): FlashCallEventUi? {
        if (text == null || !text.startsWith(CALL_META_PREFIX)) return null
        val parts = text.removePrefix(CALL_META_PREFIX).split(':')
        if (parts.size < 3) return null
        // Unknown kind name → not renderable; a future build's row must not crash this one.
        val kind = FlashCallEventKind.values().firstOrNull { it.name == parts[0] } ?: return null
        return FlashCallEventUi(
            kind = kind,
            video = parts[1] == "1",
            durationMs = parts[2].toLongOrNull() ?: 0L,
        )
    }

    /**
     * True when a row's `text` is one of the internal markers rather than something a person wrote: a voice
     * note's waveform or a call event ([MessageTextMarkers]). Such a row's text is never searchable content —
     * its digits match ordinary queries and the blob would be shown as the snippet (F36 of the 2026-10-22
     * review) — while the row itself stays findable through its attachment name and in its own conversation.
     */
    private fun isInternalMarkerText(text: String?): Boolean =
        text != null && (text.startsWith(VOICE_META_PREFIX) || text.startsWith(CALL_META_PREFIX))

    /**
     * Chat-list preview line for a raw `text` column value, or null when there is nothing to show.
     *
     * Rows whose text is a metadata marker have no human-readable body, so they get a label —
     * otherwise `cmsg:`/`vmsg:` blobs leak straight into the chat list.
     */
    private fun previewLabel(raw: String?): String? {
        val text = raw?.ifBlank { null } ?: return null
        decodeCallMeta(text)?.let { event ->
            val what = if (event.video) "Video call" else "Voice call"
            return when (event.kind) {
                FlashCallEventKind.Missed -> "Missed ${what.lowercase()}"
                FlashCallEventKind.Unanswered -> "$what, no answer"
                else -> what
            }
        }
        if (text.startsWith(VOICE_META_PREFIX)) return "Voice message"
        return text
    }

    /** Packs a voice note's duration + waveform into the (otherwise empty) message text column. */
    private fun encodeVoiceMeta(durationMs: Long, amplitudes: List<Int>): String =
        "$VOICE_META_PREFIX$durationMs:${amplitudes.joinToString(",")}"

    /** Inverse of [encodeVoiceMeta]; tolerant of empty/legacy rows (returns 0 + no waveform). */
    private fun decodeVoiceMeta(text: String?): Pair<Long, List<Int>> {
        if (text == null || !text.startsWith(VOICE_META_PREFIX)) return 0L to emptyList()
        val body = text.removePrefix(VOICE_META_PREFIX)
        val sep = body.indexOf(':')
        if (sep < 0) return 0L to emptyList()
        val durationMs = body.substring(0, sep).toLongOrNull() ?: 0L
        val amplitudes = body.substring(sep + 1)
            .split(',')
            .mapNotNull { it.trim().toIntOrNull() }
        return durationMs to amplitudes
    }

    private fun mapStatus(status: String): FlashMessageStatus = when (status) {
        "PENDING" -> FlashMessageStatus.Pending
        "SENT" -> FlashMessageStatus.Sent
        "DELIVERED" -> FlashMessageStatus.Delivered
        "READ" -> FlashMessageStatus.Read
        "FAILED" -> FlashMessageStatus.Failed
        else -> FlashMessageStatus.Delivered
    }

    private fun computeInitials(name: String): String {
        val parts = name.trim().split("\\s+".toRegex()).filter { it.isNotEmpty() }
        return when {
            parts.isEmpty() -> "FL"
            parts.size == 1 -> parts[0].take(2).uppercase()
            else -> "${parts[0].first()}${parts[1].first()}".uppercase()
        }
    }

    private fun formatTime(millis: Long): String = platformFormatTimeOfDay(millis)

    private fun formatTimestamp(millis: Long, nowMs: Long): String {
        val diff = nowMs - millis
        return when {
            diff < 60_000 -> "Now"
            diff < 3600_000 -> "${diff / 60_000}m"
            diff < 86400_000 -> "${diff / 3600_000}h"
            else -> platformFormatMonthDay(millis)
        }
    }

    /** Why a group was not created while an invitee is offline (ERROR-095): the names, so the owner knows whom to wait for. */
    private fun membersOfflineMessage(offline: List<String>): String {
        val names = offline.joinToString(", ") { peerNameResolver(it)?.takeIf { name -> name.isNotBlank() } ?: it }
        return "Wait until $names show as online, then try again. A group made while someone is offline " +
            "can't include them in calls."
    }

    private companion object {
        /** A notification client id is a UUID; anything longer is not one of ours and is not used as a row id. */
        const val MAX_CLIENT_MESSAGE_ID_LENGTH: Int = 64

        /** How far back a notification reply looks for the newest inbound message to acknowledge. */
        const val NOTIFICATION_READ_SCAN_LIMIT: Int = 50

        /** OPT-O25-04: Cached regex for extracting quoted tokens from JSON string arrays. */
        private val JSON_QUOTED_REGEX = Regex("\"([^\"]*)\"")

        /** ADR-174: a failed automatic pairing with a colleague is not tried again for this long. */
        const val AUTO_PAIR_RETRY_MS: Long = 60_000L

        /** HR7: bounded in-session announcement notification deduplication window. */
        const val MAX_NOTIFIED_ANNOUNCEMENT_IDS: Int = 512

        /** ADR-174: how many of the newest messages of a 1:1 chat are read to see whether both sides have written. */
        const val AUTO_PAIR_SCAN: Int = 200

        /** B2.4: Default concurrent dial cap for active organisation colleagues. */
        const val DEFAULT_ORG_DIAL_CAP: Int = 8

        /** B2.4: Activity window (14 days) within which colleague conversations count as dial candidates. */
        const val ORG_CANDIDATE_WINDOW_MS: Long = 14L * 86_400_000L

        /** GM-8: Default timeout for address hint dialing before falling back to discovery (M-03). */
        const val HINT_DIAL_TIMEOUT_MS: Long = 30_000L
        /** Brief async dial settle wait before avoiding premature hintsExhausted on Unit dialers (L-IF-19). */
        const val HINT_ASYNC_SETTLE_MS: Long = 250L
        const val INVITE_PROOF_MAX_RETRIES: Int = 3

        /** One "you were added but cannot join" notice per group per ten minutes, however often the bundle is resent. */
        const val OFFER_REFUSED_NOTICE_INTERVAL_MS: Long = 10 * 60_000L
        const val INVITE_PROOF_RETRY_DELAY_MS: Long = 3_000L

        /** Why a v2 group could not be created or extended: the invitee's key is not verifiably available. */
        const val V2_KEY_UNAVAILABLE: String =
            "Connect to every invited device and try again (its security key could not be verified)"

        /**
         * Neutral conversation state: no thread is open (ERROR-034).
         *
         * This used to be a fabricated `"Messages"` / `"FL"` header. Nothing in the app owns that
         * name, so any window in which it was visible — before the first Room emission, or after
         * [closeConversation] — put an invented identity on the screen. Blank with no call actions
         * is the honest shape, and matches `EmptyFlashChatRepository.emptyConversation`.
         */
        val EMPTY_CONVERSATION = FlashConversationUiState(
            header = FlashChatHeaderUiState(
                title = "",
                avatarInitials = "",
                showCallActions = false,
            ),
            messages = emptyList(),
        )

        // Namespaced marker stored in a voice row's text column: "vmsg:<durationMs>:<csv amplitudes>".
        // Defined in [MessageTextMarkers] so the search queries that must ignore it share one definition.
        const val VOICE_META_PREFIX = MessageTextMarkers.VOICE
        /** Longest file name a catch-up label carries. */
        const val SYNC_LABEL_NAME_MAX = 80

        const val HISTORY_PENDING = GroupHistoryPolicy.STATE_PENDING
        const val HISTORY_DECIDED = GroupHistoryPolicy.STATE_DECIDED
        const val HISTORY_SKIPPED = GroupHistoryPolicy.STATE_SKIPPED

        /** How long a page marker waits for the pushes it counts (ADR-100); frames of one session normally arrive in order. */
        const val SYNC_PAGE_WAIT_MS = 5_000L

        /** G12: a page marker whose scan end lies further than this in the future is not believed. */
        const val MARKER_END_SKEW_MS = 5L * 60L * 1000L

        /** Floor-start requests a holder that never pages may cost per process (ADR-100). */
        const val SYNC_FLOOR_ATTEMPTS = 3

        /** Detail line of a group file whose offer is kept but cannot be fetched because swarm is off on this device. */
        const val SWARM_OFF_DETAIL = "Group file sharing is off on this device"

        /** How far into this device's future a signed message's own `sentAt` may be and still be stored as signed. */
        const val SIGNED_SENT_AT_SKEW_TOLERANCE_MS = 5 * 60_000L
        // Namespaced marker stored in a call row's text column: "cmsg:<KIND>:<video 0|1>:<durationMs>".
        const val CALL_META_PREFIX = MessageTextMarkers.CALL
        // Upper bound on full-history search hits scanned per query (#12); collapsed to conversations.
        const val SEARCH_RESULT_LIMIT = 200
        // Outbox retry policy (#21): back off exponentially from this base, capped at the max,
        // between tries. Give-up is a wall-clock budget (ERROR-026), not an attempt count: an
        // undelivered message stays retryable for half an hour, which comfortably outlasts the
        // screen-off/Doze windows that used to burn through an 8-attempt cap in ~2 minutes.
        const val OUTBOX_GIVE_UP_AFTER_MS = 30 * 60 * 1000L

        /** ADR-122: how long a message the organisation hub holds (or could hold) stays retryable. */
        const val HUB_GIVE_UP_AFTER_MS = 8L * 24 * 60 * 60 * 1000L

        /** ADR-122: resend spacing once the hub has accepted a message. */
        const val HUB_RESEND_MS = 15L * 60 * 1000L

        /** ADR-122: how long a LAN-sent message may go without a delivery receipt before the hub also gets it. */
        const val HUB_FALLBACK_GRACE_MS = 2_000L

        /**
         * ERROR-869: how long the outbox waits before re-sending a message the radio transmitted. A radio
         * round trip measured 3.8-9.4 s on two handhelds (2026-10-28), so 25 s leaves room for a slow ACK and
         * for the half-duplex channel to finish the previous frame. The ACK deletes the outbox row long before.
         */
        const val RADIO_RESEND_MS = 25_000L

        /** Bounded memory of radio-sent ids used by [RADIO_RESEND_MS]. */
        const val MAX_RADIO_SENT_REMEMBERED = 64
        /** Feature token for the hub roster offer frame (Plan B B4). */
        const val FEATURE_HUB_ROSTER = "hrs1"
        const val HUB_ROSTER_OP_PREFIX = "hub-roster-v"
        const val HUB_ROSTER_OFFER_MIN_INTERVAL_MS = 60_000L
        const val HUB_ROSTER_FANOUT_LIMIT = 24

        /** How often undecided join requests are asked again. */
        const val PENDING_JOIN_POLL_MS = 60_000L
        const val OUTBOX_BASE_BACKOFF_MS = 1_000L
        const val OUTBOX_MAX_BACKOFF_MS = 60_000L
        const val GROUP_DELETE_OUTBOX_PREFIX = "gdel:"
        const val GROUP_DELETE_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000L

        // Rows claimed per drain pass. A bound, not a target: it keeps one pass from holding
        // [drainMutex] across an unbounded number of socket writes, and a full batch is the signal
        // [drainOutboxLoop] uses to come straight back instead of waiting on a deadline that has
        // already passed.
        const val OUTBOX_BATCH_LIMIT = 16

        // Per-item wire-dispatch bound (see sendWithTimeout). Well above a healthy LAN write and
        // well below the keepalive watchdog's ~45 s socket close, so a zero-window peer costs the
        // batch seconds, not the full watchdog window.
        const val SEND_TIMEOUT_MS = 10_000L

        // Falling-edge hold for the presence dot (ERROR-026). Long enough to cover the WS layer's
        // own recovery — the dialing side redials from a ~1 s base and the accepting side's backup
        // loop from ~4 s, plus a ~0.2 s handshake — so a self-healing drop never reaches the UI.
        // A peer that really left shows Offline this much later, which is fine for a LAN mesh.
        const val OFFLINE_HOLD_MS = 6_000L

        // Mode-aware gap between attachment-progress values reaching the conversation mapper; see
        // [pacedAttachmentProgress] for tiering policy and delta suppression under ULTRA_LOW.
        const val ATTACHMENT_PROGRESS_THROTTLE_MS = 100L
        const val ATTACHMENT_PROGRESS_THROTTLE_ULTRA_LOW_MS = 1000L
        const val ATTACHMENT_PROGRESS_THROTTLE_LOW_MS = 500L
        const val ATTACHMENT_PROGRESS_THROTTLE_MEDIUM_MS = 250L
        const val ATTACHMENT_PROGRESS_THROTTLE_HIGH_MS = 100L

        fun attachmentProgressThrottleMs(mode: FlashPerformanceMode): Long = when (mode) {
            FlashPerformanceMode.ULTRA_LOW -> ATTACHMENT_PROGRESS_THROTTLE_ULTRA_LOW_MS
            FlashPerformanceMode.LOW -> ATTACHMENT_PROGRESS_THROTTLE_LOW_MS
            FlashPerformanceMode.MEDIUM -> ATTACHMENT_PROGRESS_THROTTLE_MEDIUM_MS
            FlashPerformanceMode.HIGH -> ATTACHMENT_PROGRESS_THROTTLE_HIGH_MS
        }

        // Ephemeral typing indicator TTL. If no heartbeat arrives within this window,
        // typing automatically clears so an inactive or disconnected peer is not stuck typing.
        const val TYPING_EXPIRY_MS = 6_000L
    }

    /**
     * One direct text message over the best path (ADR-122, LAN first; ADR-229 for the radio).
     *
     * 1. A live LAN session carries it.
     * 2. Otherwise the hub, but only when it can deliver *now*: it can carry the message **and** it reports the
     *    recipient online (it holds a relay session for them).
     * 3. Otherwise the radio, when this device holds the peer's radio key and the gateway is connected.
     * 4. Otherwise the hub as a mailbox deposit — what the hub does for an enrolled colleague who is not
     *    connected: the message waits there until they next are.
     *
     * Steps 2 and 4 are the same call; only the recipient's presence differs. Before ADR-229 a mailbox deposit
     * counted as "sent" and came *before* the radio, so the desktop's texts to a colleague the hub was not
     * delivering to never reached the radio at all: they sat in a mailbox nobody read while the radio link was
     * up and idle (ERROR-869 round 3, 2026-10-28).
     *
     * When the LAN write succeeded the hub is only asked after [hubFallbackGraceMs] without a delivery receipt, so
     * a healthy LAN never duplicates through the server. Receivers de-duplicate by message id, so a message that
     * arrives twice is stored once.
     */
    private suspend fun sendDirectViaPaths(
        frame: MessageWireFrame.TextMessage,
        radioPolicy: FlashRadioPolicy,
    ): Boolean {
        val target = frame.conversationId
        val lanOk = lanTransportSink?.send(target, frame) == true
        val bridge = hubBridge
        if (lanOk) {
            pathProbe(frame, target, "lan")
            bridge?.let { b ->
                scheduleHubFallback("${frame.localId}|$target", pending = {
                    val row = messageDao.getByLocalId(frame.localId)
                    row != null && row.deletedAt == null && row.status != "DELIVERED" && row.status != "READ" && row.status != "FAILED"
                }) {
                    if (b.canCarry(target) && !b.isHubAccepted(frame.localId)) {
                        b.sendDirect(target, frame.localId, frame.sentAt, frame)
                    }
                }
            }
            return true
        }

        // Step 2: the hub right away, but only for a colleague it can deliver to at this moment. "It can carry"
        // alone also covers a mailbox deposit, which is not a delivery.
        val hubCanCarry = bridge != null && bridge.canCarry(target)
        if (hubCanCarry && bridge != null && target in hubOnlineSnapshot()) {
            if (bridge.sendDirect(target, frame.localId, frame.sentAt, frame)) {
                pathProbe(frame, target, "hub")
                return true
            }
        }

        // Step 3: the radio. An immediate path when it can carry: an ACK came back in 3.8-9.4 s on real handhelds.
        val radio = radioBridge
        // The radio is an optional per-chat fallback. NEVER is intentionally outbound-only;
        // RadioChatBridge continues to accept a peer's inbound radio messages.
        val radioAllowed = radioPolicy == FlashRadioPolicy.AUTO
        // Read the key and the link separately: when the policy is NEVER the short-circuit used to hide
        // whether the peer was paired, which made `not_reachable` ambiguous (RADIO-PATH-01).
        val radioKeyPresent = radio != null && radio.port.hasRadioPairingKey(target)
        val radioCanSendNow = radio != null && radio.canCarry(target)
        val radioReachable = radioAllowed && radioCanSendNow
        // A permanent radio refusal (too long, an attachment) ends the message where it is; a temporary one
        // (link down, Profile M unconfirmed) must still leave the hub's mailbox available below.
        var radioRefusedForGood = false
        if (radio != null && radioReachable) {
            val again = radioCarried(frame.localId)
            val sent = radio.sendDirect(target, frame)
            radioPathProbe(frame, target, if (sent) "sent" else "refused", radio, radioPolicy, radioKeyPresent)
            if (sent) {
                pathProbe(frame, target, "radio")
                // ERROR-869: a radio ACK measured 3.8-9.4 s on real handhelds, far longer than the LAN retry
                // ladder's first step (1.4 s). Remember the message so its resend waits for the radio's pace.
                radioSentMutex.withLock {
                    radioSentAt[frame.localId] = timeSource.nowMs()
                    while (radioSentAt.size > MAX_RADIO_SENT_REMEMBERED) {
                        val oldest = radioSentAt.keys.firstOrNull() ?: break
                        radioSentAt.remove(oldest)
                    }
                }
                // ADR-229 backstop: the radio carried this message once already and no acknowledgement came back
                // (a peer whose radio is off or out of range). Leave a copy with the hub as well — receivers
                // de-duplicate by message id, so a peer that did hear the first frame still stores it once.
                if (again && hubCanCarry) {
                    bridge?.sendDirect(target, frame.localId, frame.sentAt, frame)
                }
                return true
            }
            radioRefusedForGood = radio.notes.value[frame.localId]?.let { it.isFailure && !it.transient } == true
        }

        // Step 4: the hub's mailbox, the last resort.
        if (!radioRefusedForGood && hubCanCarry && bridge != null) {
            if (bridge.sendDirect(target, frame.localId, frame.sentAt, frame)) {
                pathProbe(frame, target, if (radioReachable) "hub_mailbox" else "hub")
                return true
            }
        }

        // Near-silent by design, which made a desktop send that never reached the radio impossible to see in a
        // log: one line saying the radio step was reached and why it was skipped (ERROR-869).
        if (radio == null) {
            FlashProbe.emit(
                "radio.path",
                "peer" to FlashProbe.short(target),
                "message" to FlashProbe.short(frame.localId),
                "result" to "no_bridge",
                "policy" to radioPolicy.name,
            )
            pathProbe(frame, target, "none")
        } else if (!radioReachable) {
            // RADIO-PATH-01: this line covers three different causes, so it now carries the fields that
            // separate them. `policy=NEVER` is the owner's per-chat choice; `pairKey=false` means this
            // device has no 32-byte key for the peer; `gateway=false`/`connected=false` is the link.
            radioPathProbe(frame, target, "not_reachable", radio, radioPolicy, radioKeyPresent)
            pathProbe(frame, target, "none")
        } else {
            // The radio was offered the frame and refused it; its own radio.path line says why.
            pathProbe(frame, target, "radio_refused")
        }
        return false
    }

    /**
     * ADR-229: the hub's online list right now. Hosts pass [EnterpriseHub.hubOnlinePeerIds], a `StateFlow`, so it
     * is read straight off; the mirror covers any other [Flow] the collector is following.
     */
    private fun hubOnlineSnapshot(): Set<String> =
        (hubOnlinePeerIds as? StateFlow<Set<String>>)?.value ?: hubOnlineNow.value

    /**
     * The radio step's own line: which stage stopped it. `not_reachable` carries both the per-chat `policy`
     * (AUTO/NEVER) and `pairKey`; a `gateway=true connected=true` line is no longer read as "no key" without them
     * (ERROR-985 / ADR-354).
     */
    private fun radioPathProbe(
        frame: MessageWireFrame.TextMessage,
        target: String,
        result: String,
        radio: com.transfer.flash.core.messaging.radio.RadioChatBridge,
        policy: FlashRadioPolicy,
        pairKeyPresent: Boolean,
    ) {
        FlashProbe.emit(
            "radio.path",
            "peer" to FlashProbe.short(target),
            "message" to FlashProbe.short(frame.localId),
            "result" to result,
            "policy" to policy.name,
            "pairKey" to pairKeyPresent,
            "gateway" to radio.port.isGatewayEnabled,
            "connected" to radio.port.isConnected,
        )
    }

    /**
     * Which path carried (or failed to carry) a direct text. One line per attempt, so a message that never
     * leaves the device is visible at all: on 2026-10-28 the desktop's sends produced no radio line because the
     * send path was taken by something earlier, and there was no way to tell which (ERROR-869).
     */
    private fun pathProbe(frame: MessageWireFrame.TextMessage, target: String, path: String) {
        FlashProbe.emit(
            "chat.path",
            "peer" to FlashProbe.short(target),
            "message" to FlashProbe.short(frame.localId),
            "path" to path,
        )
    }

    /** True when the radio carried [messageId] recently, so the outbox must not retry it at LAN speed. */
    private suspend fun radioCarried(messageId: String): Boolean = radioSentMutex.withLock {
        val at = radioSentAt[messageId] ?: return@withLock false
        if (timeSource.nowMs() - at > RADIO_RESEND_MS * 4) {
            radioSentAt.remove(messageId)
            false
        } else {
            true
        }
    }

    private fun canRouteGroupViaHub(groupId: String): Boolean =
        enterpriseTrustStore?.isGroupLinkedToHub(groupId) == true && (allowPersonalHubLink() || isHubRosterGroup(groupId))

    private suspend fun sendGroupViaPaths(
        lan: GroupTransportSink,
        linked: Boolean,
        memberId: String,
        messageId: String,
        sentAt: Long,
        frame: GroupWireFrame.Message,
    ): Boolean {
        val bridge = hubBridge
        if (isRevokedForHubGroup(frame.groupId, memberId)) return false
        val lanOk = lan.send(memberId, frame)
        if (bridge == null || !linked || !canRouteGroupViaHub(frame.groupId)) return lanOk
        if (!lanOk) return bridge.canCarry(memberId, group = true, groupId = frame.groupId) && bridge.sendGroup(memberId, messageId, sentAt, frame)
        scheduleHubFallback("$messageId|$memberId", pending = {
            groupDeliveryDao?.pendingForMessage(messageId)?.any { it.memberId == memberId } == true
        }) {
            if (!isRevokedForHubGroup(frame.groupId, memberId) && canRouteGroupViaHub(frame.groupId) &&
                bridge.canCarry(memberId, group = true, groupId = frame.groupId) && !bridge.isHubAccepted(messageId)
            ) bridge.sendGroup(memberId, messageId, sentAt, frame)
        }
        return true
    }

    /** After [hubFallbackGraceMs], runs [send] when [pending] still holds. One waiting job per [key]. */
    private fun scheduleHubFallback(key: String, pending: suspend () -> Boolean, send: suspend () -> Unit) {
        if (hubFallbackJobs[key]?.isActive == true) return
        val job = scope.launch(ioDispatcher) {
            delay(hubFallbackGraceMs)
            if (runCatching { pending() }.getOrDefault(false)) runCatching { send() }
        }
        hubFallbackJobs[key] = job
        job.invokeOnCompletion { hubFallbackJobs.remove(key) }
    }

    /** The hub's verdict on a message: shown as a note, and a refusal ends a 1:1 message as Failed (a group one keeps trying others). */
    private suspend fun onHubAck(event: HubAckEvent) {
        val bridge = hubBridge ?: return
        val message = messageDao.getByLocalId(event.id)
        val recipient = event.to.ifBlank { message?.conversationId.orEmpty() }
        // ADR-229: what the hub actually said, so a log can tell "delivered", "held in a mailbox" and "no verdict
        // at all" apart. Without this the desktop's 2026-10-28 run could not explain why the phone never got the
        // texts (ERROR-869).
        FlashProbe.emit(
            "hub.ack",
            "peer" to FlashProbe.short(recipient),
            "message" to FlashProbe.short(event.id),
            "kind" to event.kind.name,
        )
        val shouldRetryOnce = bridge.onAckAndCheckRetry(event, peerNameResolver(recipient))
        if (message == null || !event.kind.isFailure) return
        if (conversationDao.get(message.conversationId)?.isGroup == true) return
        if (shouldRetryOnce && recipient.isNotBlank()) {
            outboxDao.makePendingDueForPeer(recipient, localDeviceId, timeSource.nowMs())
            notifyOutboxDrain()
            return
        }
        messageDao.updateStatusIfUnacknowledged(event.id, "FAILED")
        outboxDao.delete(event.id)
    }

    /** Wire-level ids for hub frames that carry no id of their own; deterministic so a resend is a recognisable duplicate. */
    private fun hubFrameId(frame: MessageWireFrame): String = when (frame) {
        is MessageWireFrame.Look -> frame.id
        is MessageWireFrame.TextMessage -> frame.localId
        is MessageWireFrame.DeliveryReceipt -> "dr-${frame.messageId}-${frame.memberId}"
        is MessageWireFrame.ReadReceipt -> "rr-${frame.upToMessageId}-${frame.memberId}-${frame.readAt}"
        is MessageWireFrame.ReactionFrame -> "re-${frame.messageId}-${frame.memberId}-${frame.emoji}-${frame.isAdded}-${timeSource.nowMs()}"
        is MessageWireFrame.DeleteForEveryone -> "del-${frame.messageId}"
        is MessageWireFrame.TypingFrame -> "ty-${frame.memberId}-${frame.timestampMs}"
    }

    private fun hubGroupFrameId(frame: GroupWireFrame): String = when (frame) {
        is GroupWireFrame.Message -> frame.messageId
        is GroupWireFrame.Receipt -> "gdr-${frame.messageId}-${frame.from}"
        is GroupWireFrame.Read -> "grr-${frame.groupId}-${frame.upToMessageId}-${frame.from}-${frame.readAt}"
        is GroupWireFrame.DeleteForEveryone -> "gdel-${frame.messageId}"
        else -> "gx-${frame.groupId}-${timeSource.nowMs()}"
    }

    override suspend fun linkGroupToHub(groupId: String, hubUrl: String?): FlashResult<Unit> {
        val trust = enterpriseTrustStore
            ?: return FlashResult.Failure(FlashError.Unknown("Enterprise trust store unavailable"))
        if (!trust.isEnrolled) {
            return FlashResult.Failure(FlashError.Unknown("Device is not enrolled in an enterprise hub"))
        }
        val conversation = conversationDao.get(groupId)
            ?: return FlashResult.Failure(FlashError.Unknown("Group does not exist: $groupId"))
        if (!conversation.isGroup) {
            return FlashResult.Failure(FlashError.Unknown("Conversation is not a group: $groupId"))
        }
        if (!allowPersonalHubLink() && !isHubRosterGroup(groupId)) {
            return FlashResult.Failure(FlashError.Unknown("Personal groups cannot be linked to the Organization Hub by policy"))
        }

        // Strictly adhere to Zero Cloud Dump Invariant:
        // Linking NEVER reads past rows from messageDao or uploads historical messages.
        trust.linkGroupToHub(groupId)
        notifyGroupE2eeMembershipChanged(groupId)
        return FlashResult.Success(Unit)
    }

    override fun isHubGroup(groupId: String): Boolean = isHubRosterGroup(groupId)

    override suspend fun canCreateHubGroup(): Boolean {
        val client = enterpriseDirectoryClient ?: return false
        val credentials = enterpriseTrustStore?.getCredentials() ?: return false
        val me = (client.fetchMe(credentials.hubUrl) as? FlashResult.Success)?.value ?: return false
        return me.role == com.transfer.flash.core.hubprotocol.rest.HubDirectoryValues.ROLE_ORG_ADMIN ||
            me.role == com.transfer.flash.core.hubprotocol.rest.HubDirectoryValues.ROLE_DEPT_ADMIN
    }

    override suspend fun createHubGroup(
        name: String,
        memberIds: Set<String>,
        departmentId: String,
    ): FlashResult<String> = createHubGroupForRequest(name, memberIds, UuidIdGenerator.newId(), departmentId)

    override suspend fun createHubGroupForRequest(
        name: String,
        memberIds: Set<String>,
        requestId: String,
        departmentId: String,
    ): FlashResult<String> = hubGroupCreateLock.withLock {
        createAndCacheHubGroup(name, memberIds, requestId, departmentId)
    }

    private suspend fun createAndCacheHubGroup(
        name: String,
        memberIds: Set<String>,
        requestId: String,
        departmentId: String,
    ): FlashResult<String> = withContext(ioDispatcher) {
        val groupName = GroupPolicy.normalizedName(name)
            ?: return@withContext FlashResult.Failure(
                FlashError.Unknown("Group name must be 1-${GroupPolicy.MAX_GROUP_NAME_LENGTH} characters"),
            )
        val client = enterpriseDirectoryClient
            ?: return@withContext FlashResult.Failure(FlashError.Unknown("Enterprise directory client unavailable"))
        val trust = enterpriseTrustStore
            ?: return@withContext FlashResult.Failure(FlashError.Unknown("Enterprise trust store unavailable"))
        val credentials = trust.getCredentials()
            ?: return@withContext FlashResult.Failure(FlashError.Unknown("Device is not enrolled in an enterprise hub"))
        val me = (client.fetchMe(credentials.hubUrl) as? FlashResult.Success)?.value
        val resolvedDept = when {
            departmentId.isNotBlank() -> departmentId
            me?.role == com.transfer.flash.core.hubprotocol.rest.HubDirectoryValues.ROLE_DEPT_ADMIN ->
                me.departmentId.ifBlank { me.adminOfDepartments.firstOrNull() ?: credentials.department.orEmpty() }
            else -> ""
        }
        val confirmed = when (val created = client.createHubGroupWithMembers(
            hubUrl = credentials.hubUrl,
            id = requestId,
            name = groupName,
            departmentId = resolvedDept,
            memberIds = memberIds - localDeviceId - credentials.deviceId,
        )) {
            is FlashResult.Failure -> return@withContext created
            is FlashResult.Success -> created.value
        }
        if (confirmed.groupId != requestId) {
            return@withContext FlashResult.Failure(FlashError.Unknown("The Hub returned a different group ID."))
        }
        val groupId = confirmed.groupId
        if (trust.getCredentials() != credentials) {
            return@withContext FlashResult.Failure(FlashError.Unknown("Your Hub enrollment changed. Open Hub to refresh your groups."))
        }
        val now = timeSource.nowMs()
        try {
            runInTransaction {
                if (conversationDao.get(groupId) != null) return@runInTransaction
                upsertLegacyGroupConversation(
                    groupId = groupId,
                    title = confirmed.name,
                    sortOrder = now,
                    createdBy = localDeviceId,
                    createdAt = now,
                )
                groupMemberDao?.upsert(
                    GroupMemberEntity(
                        groupId = groupId,
                        deviceId = localDeviceId,
                        displayName = localDisplayName,
                        role = "admin",
                        joinedAt = now,
                        membershipVersion = 1L,
                        operationId = "$HUB_ROSTER_OP_PREFIX${1L}",
                        isActive = true,
                    ),
                )
                val confirmedMembers = confirmed.memberDeviceIds.toSet() - localDeviceId - credentials.deviceId
                confirmedMembers.forEach { memberId ->
                    groupMemberDao?.upsert(
                        GroupMemberEntity(
                            groupId = groupId,
                            deviceId = memberId,
                            displayName = orgPeerResolver?.displayName(memberId)?.let(HubNames::clean)
                                ?: peerNameResolver(memberId)?.let(HubNames::clean)
                                ?: memberId,
                            role = if (memberId in confirmed.adminDeviceIds) "admin" else "member",
                            joinedAt = now,
                            membershipVersion = 1L,
                            operationId = "$HUB_ROSTER_OP_PREFIX${1L}",
                            isActive = true,
                        ),
                    )
                }
            }
            trust.linkGroupToHub(groupId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FlashLog.w("GROUP", "Hub group created but local cache write failed: ${e::class.simpleName}")
            triggerImmediateOrgSync("group_created_cache_failed")
            return@withContext FlashResult.Failure(
                FlashError.Unknown("The Hub created the group. Reopen Hub to sync it to this device."),
            )
        }
        groupTitleCache[groupId] = confirmed.name
        triggerImmediateOrgSync("group_created")
        refreshHubGroupRosters()
        touchConversationRefresh()
        FlashResult.Success(groupId)
    }

    override fun isGroupLinkedToHub(groupId: String): Boolean {
        return enterpriseTrustStore?.isGroupLinkedToHub(groupId) == true
    }

    override suspend fun unlinkGroupFromHub(groupId: String): FlashResult<Unit> {
        val trust = enterpriseTrustStore
            ?: return FlashResult.Failure(FlashError.Unknown("Enterprise trust store unavailable"))
        trust.unlinkGroupFromHub(groupId)
        groupMemberDao?.let { deactivateHubRosterRows(it, groupId) }
        hubGroupE2ee?.removeGroup(groupId)
        hubBridge?.evaluateGroupE2ee(groupId)
        return FlashResult.Success(Unit)
    }

    override suspend fun fetchEnterpriseDirectoryMembers(departmentId: String?): FlashResult<List<EnterpriseDirectoryMember>> {
        val client = enterpriseDirectoryClient
            ?: return FlashResult.Failure(FlashError.Unknown("Enterprise directory client unavailable"))
        val credentials = enterpriseTrustStore?.getCredentials()
            ?: return FlashResult.Failure(FlashError.Unknown("Device not enrolled"))
        val targetDept = departmentId ?: myDepartment(credentials)
        if (targetDept == null) {
            val deptsResult = client.fetchDepartments(credentials.hubUrl)
            if (deptsResult is FlashResult.Success && deptsResult.value.isNotEmpty()) {
                val allMembers = mutableListOf<EnterpriseDirectoryMember>()
                for (d in deptsResult.value) {
                    val mResult = client.fetchDepartmentMembers(credentials.hubUrl, d.departmentId)
                    if (mResult is FlashResult.Success) {
                        allMembers.addAll(mResult.value)
                    }
                }
                return FlashResult.Success(allMembers.distinctBy { it.deviceId })
            }
            return FlashResult.Failure(FlashError.Unknown("No department specified"))
        }
        return client.fetchDepartmentMembers(credentials.hubUrl, targetDept)
    }

    override suspend fun fetchEnterpriseDirectoryGroups(department: String?): FlashResult<List<EnterpriseDirectoryGroup>> {
        val client = enterpriseDirectoryClient
            ?: return FlashResult.Failure(FlashError.Unknown("Enterprise directory client unavailable"))
        val credentials = enterpriseTrustStore?.getCredentials()
            ?: return FlashResult.Failure(FlashError.Unknown("Device not enrolled"))
        val targetDept = department ?: myDepartment(credentials)
        return client.fetchVisibleGroups(credentials.hubUrl, credentials.deviceId, targetDept)
    }

    override val pendingEnterpriseJoins: StateFlow<Map<String, String>> =
        enterpriseTrustStore?.pendingJoins ?: MutableStateFlow(emptyMap())

    private suspend fun triggerImmediateOrgSync(reason: String) {
        try {
            val custom = onRequestOrgSync
            if (custom != null) {
                custom(reason, true)
            } else {
                hubTabSourcesRef?.requestSync?.invoke(true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            FlashLog.w("GROUP", "Post-create org sync ($reason) failed: ${t::class.simpleName}")
        }
    }

    override suspend fun joinEnterpriseGroup(groupId: String, groupName: String): FlashResult<EnterpriseJoinResult> =
        withContext(ioDispatcher) {
            val client = enterpriseDirectoryClient
                ?: return@withContext FlashResult.Failure(FlashError.Unknown("Enterprise directory client unavailable"))
            val trust = enterpriseTrustStore
            val credentials = trust?.getCredentials()
                ?: return@withContext FlashResult.Failure(FlashError.Unknown("Device not enrolled"))
            when (val answer = client.requestJoin(credentials.hubUrl, groupId)) {
                is FlashResult.Failure -> answer
                is FlashResult.Success -> {
                    val result = answer.value
                    val name = result.name?.takeIf { it.isNotBlank() } ?: groupName
                    when (result.status) {
                        EnterpriseJoinStatus.JOINED -> {
                            val now = timeSource.nowMs()
                            runInTransaction {
                                upsertLegacyGroupConversation(
                                    groupId = groupId,
                                    title = name,
                                    sortOrder = now,
                                    createdBy = localDeviceId,
                                    createdAt = now,
                                )
                                val members = groupMemberDao
                                if (members != null && members.member(groupId, localDeviceId) == null) {
                                    members.upsert(
                                        GroupMemberEntity(
                                            groupId = groupId,
                                            deviceId = localDeviceId,
                                            displayName = localDisplayName,
                                            role = "member",
                                            joinedAt = now,
                                            membershipVersion = 1L,
                                            operationId = "${HUB_ROSTER_OP_PREFIX}1",
                                            isActive = true,
                                        ),
                                    )
                                }
                            }
                            trust.linkGroupToHub(groupId)
                            trust.setPendingJoin(groupId, null)
                            triggerImmediateOrgSync("group_joined")
                            refreshHubGroupRosters()
                            touchConversationRefresh()
                        }
                        EnterpriseJoinStatus.PENDING -> trust.setPendingJoin(groupId, name)
                        EnterpriseJoinStatus.REJECTED -> trust.setPendingJoin(groupId, null)
                    }
                    answer
                }
            }
        }

    override suspend fun refreshPendingEnterpriseJoins(): List<EnterpriseJoinResult> {
        val trust = enterpriseTrustStore ?: return emptyList()
        val decided = mutableListOf<EnterpriseJoinResult>()
        for ((groupId, name) in trust.pendingJoins.value) {
            val answer = joinEnterpriseGroup(groupId, name)
            if (answer is FlashResult.Success && answer.value.status != EnterpriseJoinStatus.PENDING) decided += answer.value
        }
        return decided
    }

    override suspend fun fetchEnterpriseJoinRequests(groupId: String?): FlashResult<List<EnterpriseJoinRequest>> {
        val client = enterpriseDirectoryClient
            ?: return FlashResult.Failure(FlashError.Unknown("Enterprise directory client unavailable"))
        val credentials = enterpriseTrustStore?.getCredentials()
            ?: return FlashResult.Failure(FlashError.Unknown("Device not enrolled"))
        return client.fetchJoinRequests(credentials.hubUrl, groupId)
    }

    override suspend fun decideEnterpriseJoinRequest(requestId: String, approve: Boolean, reason: String?): FlashResult<EnterpriseJoinResult> {
        val client = enterpriseDirectoryClient
            ?: return FlashResult.Failure(FlashError.Unknown("Enterprise directory client unavailable"))
        val credentials = enterpriseTrustStore?.getCredentials()
            ?: return FlashResult.Failure(FlashError.Unknown("Device not enrolled"))
        return client.decideJoinRequest(credentials.hubUrl, requestId, approve, reason)
    }

    override suspend fun startColleagueConversation(deviceId: String): FlashResult<String> = withContext(ioDispatcher) {
        if (deviceId.isBlank()) {
            return@withContext FlashResult.Failure(FlashError.Unknown("This person is not in your company directory."))
        }
        if (deviceId == localDeviceId) {
            return@withContext FlashResult.Failure(FlashError.Unknown("That is you."))
        }
        val resolver = orgPeerResolver
            ?: return@withContext FlashResult.Failure(FlashError.Unknown("Connect to the company network once to load your colleagues."))

        when (resolver.lease.value) {
            is OrgLease.None -> {
                return@withContext FlashResult.Failure(FlashError.Unknown("Connect to the company network once to load your colleagues."))
            }
            is OrgLease.Expired -> {
                return@withContext FlashResult.Failure(FlashError.Unknown("Reconnect to your company network to start a chat with this colleague."))
            }
            is OrgLease.Valid -> {
                // Active valid lease
            }
        }

        if (!resolver.isKnownColleague(deviceId)) {
            val existing = conversationDao.get(deviceId)
            val errorMessage = if (existing != null && !isTrustedPeer(deviceId)) {
                "This person is no longer part of your organisation."
            } else {
                "This person is not in your company directory."
            }
            return@withContext FlashResult.Failure(FlashError.Unknown(errorMessage))
        }

        val colleagueName = resolver.displayName(deviceId) ?: deviceId
        val now = timeSource.nowMs()
        runInTransaction {
            upsertDirectConversation(
                conversationId = deviceId,
                title = peerNameResolver(deviceId)?.ifBlank { null } ?: colleagueName,
                sortOrder = now,
            )
        }
        FlashResult.Success(deviceId)
    }

    /**
     * B2.4: Active ORG candidate device IDs for connection planning.
     * Includes colleagues who are active in the synced directory snapshot and have either:
     * - An active or pending outbox message waiting for delivery,
     * - A direct conversation updated within the last 14 days ([ORG_CANDIDATE_WINDOW_MS]), or
     * - The currently open conversation in the UI ([activeConversationId]).
     * Capped at [limit] (default [DEFAULT_ORG_DIAL_CAP] = 8).
     */
    public suspend fun orgDialCandidates(
        nowMs: Long = timeSource.nowMs(),
        limit: Int = DEFAULT_ORG_DIAL_CAP,
    ): Set<String> = withContext(ioDispatcher) {
        val resolver = orgPeerResolver ?: return@withContext emptySet()
        if (resolver.lease.value !is OrgLease.Valid) return@withContext emptySet()

        val candidates = LinkedHashSet<String>()
        // 1. Currently open conversation if it is an active colleague direct chat
        val openId = activeConversationId
        if (openId != null && !GroupPolicy.isV2GroupId(openId) && resolver.isKnownColleague(openId)) {
            candidates.add(openId)
        }

        // 2. Peers with unsent outbox messages: scan up to 200 outbox entries so that
        // non-colleague outbox entries do not starve colleague discovery (verifier defect 15).
        val outboxRows = outboxDao.dueForDelivery(Long.MAX_VALUE, maxOf(limit * 20, 200))
        for (row in outboxRows) {
            val msg = messageDao.getByLocalId(row.localId) ?: continue
            val target = msg.conversationId
            if (target != localDeviceId && !GroupPolicy.isV2GroupId(target) && resolver.isKnownColleague(target)) {
                candidates.add(target)
                if (candidates.size >= limit) return@withContext candidates
            }
        }

        // 3. Direct conversations with activity in the last 14 days
        val cutoff = nowMs - ORG_CANDIDATE_WINDOW_MS
        val directConversations = if (chatListState.value.items.isNotEmpty()) {
            chatListState.value.items.map { Triple(it.id, it.isGroup, it.sortOrder) }
        } else {
            conversationDao.observeAll().first().map { Triple(it.id, it.isGroup, it.sortOrder) }
        }
        for ((id, isGroup, sortOrder) in directConversations) {
            if (!isGroup && sortOrder >= cutoff && resolver.isKnownColleague(id)) {
                if (candidates.size < limit) {
                    candidates.add(id)
                }
            }
        }
        candidates
    }

    override suspend fun refreshHubAnnouncements(): FlashResult<Unit> = withContext(ioDispatcher) {
        refreshAnnouncementsMutex.withLock {
            val api = hubAnnouncementsApi
                ?: return@withContext FlashResult.Failure(HubAnnouncementError.NotSupportedByHub.toFlashError())
            val dao = hubAnnouncementDao
                ?: return@withContext FlashResult.Failure(FlashError.Unknown("Announcements persistence unavailable"))
            val creds = enterpriseTrustStore?.getCredentials()
                ?: return@withContext FlashResult.Failure(HubAnnouncementError.Offline.toFlashError())
            if (creds.isExpiredAt(timeSource.nowMs())) {
                return@withContext FlashResult.Failure(HubAnnouncementError.Offline.toFlashError())
            }

            val initialState = dao.getState()
            var currentSince = initialState?.seq ?: 0L
            var knownEpoch = initialState?.epoch
            val persistedEpoch = initialState?.epoch
            var loopCount = 0
            val maxLoops = 20

            while (loopCount < maxLoops) {
                loopCount++
                val result = api.fetchFeed(creds.hubUrl, since = currentSince, limit = 100, epoch = knownEpoch)
                val feed = when (result) {
                    is FlashResult.Failure -> return@withContext result
                    is FlashResult.Success -> result.value
                }

                if (knownEpoch != null && feed.epoch != knownEpoch && currentSince > 0L) {
                    // The hub restarted with a new history: this page is a delta of the new epoch, so it cannot be applied on top
                    // of an empty table (items 1..since would be skipped for good). Drop everything and ask again from zero.
                    dao.clearAnnouncements()
                    currentSince = 0L
                    knownEpoch = null
                    continue
                }
                if (feed.fullResync) {
                    dao.clearAnnouncements()
                    currentSince = 0L
                }
                val allowNotifyForFeed = !feed.fullResync && persistedEpoch != null && persistedEpoch == feed.epoch
                knownEpoch = feed.epoch

                for (item in feed.items) {
                    if (item.deleted) {
                        dao.deleteById(item.id)
                    } else {
                        val existing = dao.getById(item.id)
                        val entity = item.toEntity(existingReadAtMs = existing?.readAtMs)
                        dao.upsertOne(entity)

                        // HR7: Eligibility check for announcement notification (after initial epoch bootstrap)
                        if (existing == null && allowNotifyForFeed) {
                            val isAuthor = (item.authorKind == "device" && item.authorRef == localDeviceId) ||
                                item.authorRef == localDeviceId
                            val userDept = creds.deviceCert.department?.takeIf { it.isNotBlank() }
                            val inScope = item.scope == "org" ||
                                (item.scope == "department" && userDept != null && item.departmentId == userDept)
                            if (!isAuthor && inScope && markAnnouncementNotified(item.id)) {
                                val deptName = item.departmentId
                                onNewAnnouncementNotification(item.id, item.title, deptName)
                                onNewAnnouncementNotificationHook?.invoke(item.id, item.title, deptName)
                            }
                        }
                    }
                }

                // A full page continues from its last item, not from the hub's highest seq (ANN verifier defect 2):
                // jumping to feed.seq would skip every announcement between this page and the end.
                val pageEndSeq = feed.nextCursor?.toLongOrNull() ?: feed.items.maxOfOrNull { it.seq }
                val nextSeq = if (feed.nextCursor != null && pageEndSeq != null) {
                    maxOf(currentSince, pageEndSeq)
                } else {
                    maxOf(currentSince, feed.seq)
                }
                val newState = HubAnnouncementStateEntity(
                    id = 1,
                    epoch = feed.epoch,
                    seq = nextSeq,
                    lastSyncAtMs = timeSource.nowMs(),
                )
                dao.setState(newState)
                currentSince = nextSeq

                if (feed.nextCursor == null || feed.items.isEmpty()) {
                    break
                }
            }

            dao.pruneOldAnnouncements(maxKeep = 500)
            FlashResult.Success(Unit)
        }
    }

    override suspend fun searchHubAnnouncements(
        query: String,
        online: Boolean,
    ): FlashResult<List<HubAnnouncementUi>> = withContext(ioDispatcher) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            return@withContext FlashResult.Success(emptyList())
        }

        val dao = hubAnnouncementDao
        val now = timeSource.nowMs()

        if (online) {
            val api = hubAnnouncementsApi
            val creds = enterpriseTrustStore?.getCredentials()
            if (api != null && creds != null && !creds.isExpiredAt(now)) {
                val onlineResult = api.search(creds.hubUrl, trimmed)
                if (onlineResult is FlashResult.Success) {
                    val items = onlineResult.value.items.map { dto ->
                        val localEntity = dao?.getById(dto.id)
                        dto.toUi(isRead = localEntity?.readAtMs != null)
                    }
                    return@withContext FlashResult.Success(items)
                }
            }
        }

        if (dao != null) {
            val folded = foldForSearch(trimmed)
            val localResults = dao.search(folded, now).map { it.toUi() }
            FlashResult.Success(localResults)
        } else {
            FlashResult.Success(emptyList())
        }
    }

    override suspend fun markHubAnnouncementRead(id: String) {
        withContext(ioDispatcher) {
            hubAnnouncementDao?.markRead(id, timeSource.nowMs())
        }
    }

    override suspend fun postHubAnnouncement(
        draft: HubAnnouncementDraft,
    ): FlashResult<HubAnnouncementUi> = withContext(ioDispatcher) {
        val api = hubAnnouncementsApi
            ?: return@withContext FlashResult.Failure(HubAnnouncementError.NotSupportedByHub.toFlashError())
        val creds = enterpriseTrustStore?.getCredentials()
            ?: return@withContext FlashResult.Failure(HubAnnouncementError.Offline.toFlashError())
        if (creds.isExpiredAt(timeSource.nowMs())) {
            return@withContext FlashResult.Failure(HubAnnouncementError.Offline.toFlashError())
        }

        // E2: the same rights the composer shows, from the hub's live record (read again now) when available.
        val allowed = when (val rights = derivePostingRights(creds, refreshHubSelf() ?: hubSelf.value)) {
            is HubPostingRights.OrgWide -> true
            is HubPostingRights.Department -> draft.scope == "department" && draft.departmentId in rights.departmentIds
            HubPostingRights.None -> false
        }
        if (!allowed) {
            return@withContext FlashResult.Failure(HubAnnouncementError.NotAllowed.toFlashError())
        }

        val request = PostAnnouncementRequestDto(
            clientRequestId = UuidIdGenerator.newId(),
            scope = draft.scope,
            departmentId = draft.departmentId,
            title = draft.title,
            body = draft.body,
            pinned = draft.pinned,
            expiresAtMs = draft.expiresAtMs,
        )

        when (val result = api.post(creds.hubUrl, request)) {
            is FlashResult.Failure -> result
            is FlashResult.Success -> {
                val entity = result.value.toEntity(existingReadAtMs = timeSource.nowMs())
                hubAnnouncementDao?.upsertOne(entity)
                FlashResult.Success(entity.toUi())
            }
        }
    }

    override suspend fun editHubAnnouncement(
        id: String,
        draft: HubAnnouncementDraft,
        expectedSeq: Long,
    ): FlashResult<HubAnnouncementUi> = withContext(ioDispatcher) {
        val api = hubAnnouncementsApi
            ?: return@withContext FlashResult.Failure(HubAnnouncementError.NotSupportedByHub.toFlashError())
        val creds = enterpriseTrustStore?.getCredentials()
            ?: return@withContext FlashResult.Failure(HubAnnouncementError.Offline.toFlashError())
        if (creds.isExpiredAt(timeSource.nowMs())) {
            return@withContext FlashResult.Failure(HubAnnouncementError.Offline.toFlashError())
        }

        val request = UpdateAnnouncementRequestDto(
            expectedSeq = expectedSeq,
            title = draft.title,
            body = draft.body,
            pinned = draft.pinned,
            expiresAtMs = draft.expiresAtMs,
        )

        when (val result = api.update(creds.hubUrl, id, request)) {
            is FlashResult.Failure -> result
            is FlashResult.Success -> {
                val existing = hubAnnouncementDao?.getById(id)
                val entity = result.value.toEntity(existingReadAtMs = existing?.readAtMs ?: timeSource.nowMs())
                hubAnnouncementDao?.upsertOne(entity)
                FlashResult.Success(entity.toUi())
            }
        }
    }

    override suspend fun deleteHubAnnouncement(id: String): FlashResult<Unit> = withContext(ioDispatcher) {
        val api = hubAnnouncementsApi
            ?: return@withContext FlashResult.Failure(HubAnnouncementError.NotSupportedByHub.toFlashError())
        val creds = enterpriseTrustStore?.getCredentials()
            ?: return@withContext FlashResult.Failure(HubAnnouncementError.Offline.toFlashError())
        if (creds.isExpiredAt(timeSource.nowMs())) {
            return@withContext FlashResult.Failure(HubAnnouncementError.Offline.toFlashError())
        }

        when (val result = api.delete(creds.hubUrl, id)) {
            is FlashResult.Failure -> result
            is FlashResult.Success -> {
                hubAnnouncementDao?.deleteById(id)
                FlashResult.Success(Unit)
            }
        }
    }

    override suspend fun setHubAnnouncementPinned(id: String, pinned: Boolean): FlashResult<Unit> = withContext(ioDispatcher) {
        val api = hubAnnouncementsApi
            ?: return@withContext FlashResult.Failure(HubAnnouncementError.NotSupportedByHub.toFlashError())
        val creds = enterpriseTrustStore?.getCredentials()
            ?: return@withContext FlashResult.Failure(HubAnnouncementError.Offline.toFlashError())
        if (creds.isExpiredAt(timeSource.nowMs())) {
            return@withContext FlashResult.Failure(HubAnnouncementError.Offline.toFlashError())
        }

        when (val result = api.setPinned(creds.hubUrl, id, pinned)) {
            is FlashResult.Failure -> result
            is FlashResult.Success -> {
                hubAnnouncementDao?.setPinned(id, pinned)
                FlashResult.Success(Unit)
            }
        }
    }

    internal fun signedGroupsForTesting(): SignedGroups? = signedGroups
}
