@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.desktop

import com.transfer.flash.ui.settings.FlashInterfaceScale
import com.transfer.flash.ui.settings.FlashMotionPreference
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.transfer.flash.core.calling.CallIceResolution
import com.transfer.flash.core.calling.CallIceServerSpec
import com.transfer.flash.core.calling.CallRouteCapabilities
import com.transfer.flash.core.calling.FlashCallRefusalText
import com.transfer.flash.core.calling.OffLanCallEligibility
import com.transfer.flash.core.calling.parseCallMediaPathPolicy
import com.transfer.flash.core.common.model.FlashDevice
import com.transfer.flash.core.common.model.FlashDeviceId
import com.transfer.flash.core.common.model.FlashDeviceKind
import com.transfer.flash.core.common.model.FlashTransportType
import com.transfer.flash.core.discovery.FlashDiscoveredEndpoint
import com.transfer.flash.core.discovery.FlashDiscoveryState
import com.transfer.flash.core.discovery.core.FlashDiscoveryMode
import com.transfer.flash.core.enterprise.DeviceNameSyncState
import com.transfer.flash.core.hubprotocol.HubNames
import com.transfer.flash.core.messaging.PeerNameDisambiguator
import com.transfer.flash.ui.shims.rememberFlashFilePickerLauncher
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetAdapter
import java.awt.dnd.DropTargetDragEvent
import java.awt.dnd.DropTargetDropEvent
import java.awt.dnd.DropTargetEvent
import java.awt.dnd.DropTargetListener
import java.io.File
import com.transfer.flash.core.common.model.FlashPeerPresence
import com.transfer.flash.core.common.logging.FlashLog
import com.transfer.flash.core.messaging.model.FlashChatHeaderUiState
import com.transfer.flash.core.messaging.model.FlashChatSearchResultsUi
import com.transfer.flash.core.messaging.model.FlashNetworkTransport
import com.transfer.flash.core.security.pairing.FlashPairingCoordinator
import com.transfer.flash.core.security.pairing.FlashTrustedPeer
import com.transfer.flash.core.engine.group.GroupFileSender
import com.transfer.flash.core.transfer.model.FlashTransfer
import com.transfer.flash.core.transfer.model.FlashTransferDirection as DomainDirection
import com.transfer.flash.core.transfer.model.FlashTransferState as DomainState
import com.transfer.flash.core.common.result.getOrNull
import com.transfer.flash.ui.adaptive.FlashAdaptiveMath
import com.transfer.flash.ui.adaptive.FlashWindowSizeClass
import com.transfer.flash.core.ptt.floor.PttFloorState
import com.transfer.flash.ui.calling.FlashCallScreen
import com.transfer.flash.ui.calling.FlashCallShareHost
import com.transfer.flash.ui.calling.PttSessionOverlayContent
import com.transfer.flash.ui.calling.pttPressOutcomeMessage
import com.transfer.flash.ui.chat.FlashChatListScreen
import com.transfer.flash.ui.chat.FlashChatDensity
import com.transfer.flash.ui.theme.FlashPowerSaverEffects
import com.transfer.flash.ui.chat.FlashFolderLayout
import com.transfer.flash.ui.chat.FlashChatAccentCodec
import com.transfer.flash.ui.chat.FlashChatWallpaperCodec
import com.transfer.flash.ui.chat.FlashLookInbox
import com.transfer.flash.ui.chat.FlashLookControls
import com.transfer.flash.ui.chat.FlashChatFolderCodec
import com.transfer.flash.ui.chat.FlashConversationScreen
import com.transfer.flash.ui.chat.FlashSearchScope
import com.transfer.flash.core.common.perf.FlashPerformanceMode
import com.transfer.flash.ui.chat.FlashBrowseOrgGroupsSheet
import com.transfer.flash.ui.chat.FlashCreateGroupSheet
import com.transfer.flash.ui.chat.FlashCreateGroupPeerUi
import com.transfer.flash.ui.chat.FlashPairingPhase
import com.transfer.flash.ui.chat.FlashSharePayloadUi
import com.transfer.flash.ui.chat.FlashShareItemUi
import com.transfer.flash.ui.chat.FlashShareRecipientUi
import com.transfer.flash.ui.chat.FlashShareTargetSheet
import com.transfer.flash.ui.chat.FlashShareTargetMath
import com.transfer.flash.ui.chat.FlashEncryptionBadgeState
import com.transfer.flash.ui.chat.FlashEncryptionSheet
import com.transfer.flash.ui.chat.FlashPairingDialog
import com.transfer.flash.ui.chat.FlashSheetHost
import com.transfer.flash.ui.nearby.FlashManualConnectDialog
import com.transfer.flash.ui.settings.FlashThemeMode
import com.transfer.flash.ui.settings.FlashDisplayNameDialog
import com.transfer.flash.ui.chat.FlashPairingRequestUi
import com.transfer.flash.ui.navigation.FlashAnimatedScreen
import com.transfer.flash.ui.navigation.FlashBackStackState
import com.transfer.flash.ui.navigation.FlashDestination
import com.transfer.flash.ui.navigation.FlashNavigationMath
import com.transfer.flash.ui.navigation.FlashNavigationState
import com.transfer.flash.ui.navigation.rememberFlashNavigationState
import com.transfer.flash.ui.nearby.FlashNearbyMath
import com.transfer.flash.ui.nearby.FlashNearbyScreen
import com.transfer.flash.ui.nearby.NearbyIdentityUi
import com.transfer.flash.ui.nearby.NearbyNetworkScan
import com.transfer.flash.ui.nearby.NearbyScanBlock
import com.transfer.flash.ui.nearby.NearbyPeerUi
import com.transfer.flash.ui.nearby.NearbyTrustedPeerUi
import com.transfer.flash.ui.nearby.NearbyUiState
import com.transfer.flash.core.network.FlashSession
import com.transfer.flash.core.network.sweep.SweepRefusal
import com.transfer.flash.core.network.sweep.SweepState
import com.transfer.flash.ui.settings.FlashHubStatusMath
import com.transfer.flash.ui.settings.FlashDeviceNameSyncStatus
import com.transfer.flash.ui.settings.FlashSettingsMath
import com.transfer.flash.ui.settings.FlashSettingsModel
import com.transfer.flash.ui.settings.FlashSettingsScreen
import com.transfer.flash.ui.shell.FlashBottomNav
import com.transfer.flash.ui.shell.FlashShellTabs
import com.transfer.flash.ui.shell.FlashBottomNavItem
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashShapes
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.ui.theme.FlashThemeLibrary
import com.transfer.flash.ui.theme.FlashColourTheme
import com.transfer.flash.ui.theme.FlashThemePresetCodec
import com.transfer.flash.ui.transfers.FlashTransferDirection
import com.transfer.flash.ui.transfers.FlashTransferItemUi
import com.transfer.flash.ui.transfers.FlashTransferState
import com.transfer.flash.ui.transfers.FlashTransfersScreen
import com.transfer.flash.ui.transfers.TransfersUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch

/**
 * Thin desktop shell (Phase 21 21-3 + Phase 22 22-5) — Option B per the phase file's Step 6
 * analysis: `:app`'s `FlashShell` stays where it is, and this shell composes the four shared
 * `:ui:chat` tab screens directly against `DesktopEngine`'s flows.
 *
 * Mirrors FlashShell's data-shaping discipline (fallback flows remembered UNCONDITIONALLY and
 * swapped after boot; `derivedStateOf` so off-tab mapping never re-executes the shell) but
 * without `:app`-scoped pieces: no pairing coordinator (C2/C4 pairing is Android-wired until a
 * desktop coordinator exists), no calling, no PTT, no notification flows. The conversation
 * screen is reachable only once a chat repository exists (it does not until 09B-2 — see
 * [DesktopEngine.chats]); the Chats tab therefore renders its honest empty/loading state.
 *
 * Phase 22 adds the adaptive arrangement: at Expanded widths (≥840dp) a `DesktopSideBar` takes
 * the left edge and the content area becomes list+detail via [DesktopTwoPane] (transfer / peer
 * selection drives the detail pane); at Compact/Medium the Phase 21 bottom-nav single-pane
 * layout is kept.
 */
@Composable
public fun DesktopShell(
    engine: DesktopEngine,
    /**
     * The Appearance selection, owned by the caller because `FlashTheme` wraps this composable — the
     * state has to live above the theme it selects, so it cannot be held here.
     */
    themeMode: FlashThemeMode,
    onThemeModeSelected: (FlashThemeMode) -> Unit,
    window: java.awt.Window? = null,
    nav: FlashNavigationState = rememberFlashNavigationState(),
    trayNavTick: Int = 0,
    externalShareFiles: List<java.io.File> = emptyList(),
    onClearExternalShareFiles: () -> Unit = {},
    /** Quits the app; the recovery offered when the chat database could not be opened this run (E1). */
    onQuitApp: () -> Unit = {},
    /** UI-058 H9: a Hub route (`hub/announcement/<id>`, `hub/person/<deviceId>`) to open, set at launch or by a notification. */
    pendingHubRoute: kotlinx.coroutines.flow.MutableStateFlow<String?> = kotlinx.coroutines.flow.MutableStateFlow(null),
    /** Application-owned in DesktopMain: a tab or tray transition must not recreate a stored-ON radio. */
    notificationActionError: String? = null,
    onNotificationActionErrorShown: () -> Unit = {},
    /** What the OS reduce-motion setting asks for, so Settings → Animations can explain "Full" (C2). */
    osReduceMotion: Boolean = false,
    /** The launch animation is over (or skipped): the first-run organisation question may appear (UI-080). */
    splashSettled: Boolean = true,
    radioGatewayController: com.transfer.flash.ui.radio.RadioGatewayController = remember(engine) {
        com.transfer.flash.desktop.radio.DesktopRadioGatewayController(
            scope = engine.scope,
            onManagerChanged = com.transfer.flash.desktop.radio.DesktopRadioManagers::publish,
        )
    },
) {
    val scope = rememberCoroutineScope()

    val ready by engine.ready.collectAsState()
    val startError by engine.startError.collectAsState()
    val enterpriseCredentials by engine.enterpriseTrustStore.credentials.collectAsState()

    // UI-080 / MASTER-MULTITENANT-PLAN M7: find an organisation in the signed list and ask to join. Null in a build with no list.
    val orgOnboarding = remember(ready) { if (ready) engine.orgOnboarding else null }
    val orgController = remember(orgOnboarding) {
        orgOnboarding?.let { com.transfer.flash.ui.orgs.FlashOrgOnboardingController(it, scope) }
    }

    // One snackbar surface for the whole window. Declared here, above the collectors that raise
    // messages, so nothing depends on declaration order.
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(notificationActionError) {
        notificationActionError?.let { snackbarHostState.showSnackbar(it) }
        onNotificationActionErrorShown()
    }

    // ── Phase 22: window size + selection state for the two-pane layout ──
    val sizeClass = rememberFlashDesktopWindowSize(window)
    val useNavRail = sizeClass != FlashWindowSizeClass.Compact
    val twoPane = FlashAdaptiveMath.isTwoPaneAllowed(sizeClass)
    val selectedTransferIdState = remember { mutableStateOf<String?>(null) }
    var selectedTransferId by selectedTransferIdState
    val selectedNearbyPeerIdState = remember { mutableStateOf<String?>(null) }
    var selectedNearbyPeerId by selectedNearbyPeerIdState
    var selectedChatConversationId by remember { mutableStateOf<String?>(null) }
    var showRadioGateway by remember { mutableStateOf(false) }

    LaunchedEffect(nav.current.conversationId) {
        val cid = nav.current.conversationId
        if (cid != null) {
            selectedChatConversationId = cid
        }
    }
    LaunchedEffect(nav.current.destination) {
        if (!desktopTabBesideConversation(nav.current.destination) &&
            nav.current.destination != FlashDestination.Conversation
        ) {
            selectedChatConversationId = null
        }
        if (nav.current.destination != FlashDestination.Transfers) {
            selectedTransferId = null
        }
        if (nav.current.destination != FlashDestination.NearbyDevices) {
            selectedNearbyPeerId = null
        }
        if (nav.current.destination != FlashDestination.Settings) {
            showRadioGateway = false
        }
    }
    LaunchedEffect(trayNavTick) {
        if (trayNavTick > 0) {
            if (nav.current.destination != FlashDestination.Hub) selectedChatConversationId = null
            selectedTransferId = null
            selectedNearbyPeerId = null
            showRadioGateway = false
        }
    }

    // ── Chats: the real repository once boot builds it, honest-empty before that ──
    // Keyed on `ready` (not just `engine`): `engine.chats` swaps from the empty stand-in
    // to the durable repository during `assemble()`, and a `remember(engine)` alone would
    // pin whichever one was current at first composition — the empty one — forever.
    val chatRepository = remember(engine, ready) { engine.chats }
    val openConversationEntry = when {
        nav.current.destination == FlashDestination.Conversation -> nav.current.conversationId
        twoPane && desktopTabBesideConversation(nav.current.destination) -> selectedChatConversationId
        else -> null
    }
    var lastOpenConversationEntry by remember { mutableStateOf<String?>(null) }
    var collapsedHubConversation by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(openConversationEntry) {
        if (openConversationEntry == null && lastOpenConversationEntry != null) {
            collapsedHubConversation = lastOpenConversationEntry.takeIf { nav.current.destination == FlashDestination.Hub }
            chatRepository.closeConversation()
        } else if (openConversationEntry != null) {
            if (nav.current.destination == FlashDestination.Hub && collapsedHubConversation == openConversationEntry) {
                chatRepository.openConversation(openConversationEntry)
            }
            collapsedHubConversation = null
        }
        lastOpenConversationEntry = openConversationEntry
    }

    // Search state lives inside a dedicated holder so typing/clearing search only recomposes the
    // chat list pane, not root DesktopShell or the conversation/sidebar panes.
    val searchController = remember { DesktopChatSearchController() }

    // ── Group creation & invite dialog state ──
    var showCreateGroup by remember { mutableStateOf(false) }
    var showBrowseOrgGroups by remember { mutableStateOf(false) }
    var showJoinGroupDialog by remember { mutableStateOf(false) }
    var activeJoinLink by remember { mutableStateOf<String?>(null) }
    var pendingJoinGroupId by remember { mutableStateOf<String?>(null) }
    var pendingJoinStatusSentence by remember { mutableStateOf<String?>(null) }
    var isJoiningGroup by remember { mutableStateOf(false) }
    var joinGroupError by remember { mutableStateOf<String?>(null) }
    var showDeepLinkEnrollDialog by remember { mutableStateOf(false) }
    var activeEnrollLink by remember { mutableStateOf("") }
    var isEnrollingDevice by remember { mutableStateOf(false) }
    var enrollDeviceError by remember { mutableStateOf<String?>(null) }

    val openGroupJoinInvite: (String) -> Unit = { inviteUrl ->
        activeJoinLink = inviteUrl
        joinGroupError = null
        val decodedGroupId = com.transfer.flash.ui.chat.FlashGroupInviteJoinMath.parseInviteUrl(inviteUrl)?.groupId
        if (decodedGroupId == null) {
            pendingJoinGroupId = null
            pendingJoinStatusSentence = null
            showJoinGroupDialog = true
        } else {
            scope.launch {
                val existingStatus = chatRepository.inviteStatusSentence(decodedGroupId)
                if (existingStatus == "Joined") {
                    chatRepository.openConversation(decodedGroupId)
                    selectedChatConversationId = decodedGroupId
                    nav.navigate(FlashDestination.Conversation, conversationId = decodedGroupId)
                } else {
                    if (existingStatus != null && existingStatus != "Cancelled") {
                        pendingJoinGroupId = decodedGroupId
                        pendingJoinStatusSentence = existingStatus
                    } else {
                        pendingJoinGroupId = null
                        pendingJoinStatusSentence = null
                    }
                    showJoinGroupDialog = true
                }
            }
        }
    }

    DesktopActivationInviteEffect(
        ready = ready,
        snackbarHostState = snackbarHostState,
        onGroupInvite = openGroupJoinInvite,
        onEnrollInvite = { invite ->
            activeEnrollLink = invite
            enrollDeviceError = null
            showDeepLinkEnrollDialog = true
        },
    )

    LaunchedEffect(showJoinGroupDialog, pendingJoinGroupId) {
        val gid = pendingJoinGroupId ?: return@LaunchedEffect
        if (!showJoinGroupDialog) return@LaunchedEffect
        while (showJoinGroupDialog && pendingJoinGroupId == gid) {
            val sentence = chatRepository.inviteStatusSentence(gid)
            if (sentence == "Joined") {
                showJoinGroupDialog = false
                activeJoinLink = null
                pendingJoinGroupId = null
                pendingJoinStatusSentence = null
                joinGroupError = null
                chatRepository.openConversation(gid)
                selectedChatConversationId = gid
                nav.navigate(FlashDestination.Conversation, conversationId = gid)
                break
            } else if (sentence != null) {
                pendingJoinStatusSentence = sentence
            }
            delay(1_000L)
        }
    }

    // ── Calls, 33a & Push-to-talk (UI-051 addendum A): handles only; flows collected in leaves ──
    val calls = remember(engine, ready) { engine.calls }
    var dismissedEndedCallId by remember { mutableStateOf<String?>(null) }
    val callKeyRef = remember { CallOverlayKeyRef() }
    val ptt = remember(engine, ready) { engine.ptt }
    LaunchedEffect(ptt, snackbarHostState) {
        ptt?.notices?.collectLatest { notice ->
            snackbarHostState.showSnackbar(message = notice, duration = SnackbarDuration.Short)
        }
    }
    val onPttToggle: () -> Unit = {
        val message = if (ptt == null) {
            "Flash is starting — try again"
        } else {
            pttPressOutcomeMessage(ptt.onPttButton())
        }
        if (message != null) {
            scope.launch { snackbarHostState.showSnackbar(message = message, duration = SnackbarDuration.Short) }
        }
    }

    val fallbackTransfers = remember { MutableStateFlow(emptyList<FlashTransfer>()) }
    val transfersSource = remember(engine, ready) { engine.transfers?.activeTransfers ?: fallbackTransfers }
    val pacedTransfers = remember(transfersSource) {
        transfersSource.throttleLatestDesktop(FLASH_TRANSFERS_THROTTLE_MS)
    }
    val transfersReady = ready && engine.transfers != null

    // ── Nearby: pairing handle only (readyPairing avoids touching lazy before boot) ──
    val pairing = remember(engine, ready) { engine.readyPairing }
    var lastPairingPeer by remember { mutableStateOf<Pair<String, String>?>(null) }
    var lastPairingFailureMessage by remember { mutableStateOf<String?>(null) }
    DesktopPairingSideEffects(
        pairing = pairing,
        snackbarHostState = snackbarHostState,
        onFailureMessage = { lastPairingFailureMessage = it },
    )

    var pendingDesktopShare by remember { mutableStateOf<FlashSharePayloadUi?>(null) }
    var pendingDesktopShareRecipient by remember { mutableStateOf<Pair<String, String>?>(null) }
    var isPairingForDesktopShare by remember { mutableStateOf(false) }
    var showDesktopShareManualConnect by remember { mutableStateOf(false) }

    val activeConversationId = openConversationEntry
    val activeConversationHeaderRef = remember { ActiveConversationHeaderRef() }

    fun placeVoiceCall(
        peerId: String,
        peerName: String,
        isGroup: Boolean,
        knownMemberIds: List<String> = emptyList(),
    ) {
        scope.launch {
            val ok = if (isGroup) {
                val memberIds = knownMemberIds.ifEmpty {
                    chatRepository.groupMembers(peerId).map { it.id }
                }
                calls?.startGroupCall(
                    groupId = peerId,
                    groupName = peerName,
                    memberIds = memberIds,
                    video = false,
                ) == true
            } else {
                calls?.startCall(peerId, peerName, video = false) == true
            }
            if (!ok) {
                snackbarHostState.showSnackbar(
                    message = FlashCallRefusalText.forRefusal(
                        refusal = calls?.lastStartRefusal,
                        relayOnly = engine.settings.value.callsRelayOnly,
                        relayAvailable = engine.enterpriseHub?.validCallIceConfig().hasTurnRelay(),
                        video = false,
                        group = isGroup,
                    ),
                    duration = SnackbarDuration.Short,
                )
            }
        }
    }

    fun placeVideoCall(
        peerId: String,
        peerName: String,
        isGroup: Boolean,
        knownMemberIds: List<String> = emptyList(),
    ) {
        scope.launch {
            val ok = if (isGroup) {
                val memberIds = knownMemberIds.ifEmpty {
                    chatRepository.groupMembers(peerId).map { it.id }
                }
                calls?.startGroupCall(
                    groupId = peerId,
                    groupName = peerName,
                    memberIds = memberIds,
                    video = true,
                ) == true
            } else {
                calls?.startCall(peerId, peerName, video = true) == true
            }
            if (!ok) {
                snackbarHostState.showSnackbar(
                    message = FlashCallRefusalText.forRefusal(
                        refusal = calls?.lastStartRefusal,
                        relayOnly = engine.settings.value.callsRelayOnly,
                        relayAvailable = engine.enterpriseHub?.validCallIceConfig().hasTurnRelay(),
                        video = true,
                        group = isGroup,
                    ),
                    duration = SnackbarDuration.Short,
                )
            }
        }
    }

    fun sendFileToPeer(
        peerId: String,
        peerName: String,
        isGroup: Boolean,
        uri: String,
        displayName: String,
        size: Long,
        mimeType: String = DesktopHelpers.guessMimeType(displayName),
        voiceDurationMs: Long = 0L,
        voiceAmplitudes: List<Int> = emptyList(),
    ) {
        val transfers = engine.transfers ?: return
        val currentDiscovered = engine.discovery?.discoveredEndpoints?.value.orEmpty()
        if (isGroup) {
            val groupFileSender = GroupFileSender(
                localDeviceId = { engine.localDeviceId },
                groupMembers = { groupId -> chatRepository.groupMembers(groupId) },
                deviceFor = { memberId, memberName ->
                    val endpoint = currentDiscovered.firstOrNull { it.deviceId.value == memberId }
                    FlashDevice(
                        id = FlashDeviceId(memberId),
                        friendlyName = memberName,
                        transportType = endpoint?.transportType ?: FlashTransportType.LAN,
                    )
                },
                announce = { groupId, recipientDeviceId, messageId, transferId, wireFileId, fileName, mime, sizeBytes, root, pieceSize, swarm, rootSig ->
                    chatRepository.beginGroupAttachment(
                        groupId = groupId,
                        recipientDeviceId = recipientDeviceId,
                        messageId = messageId,
                        transferId = transferId,
                        wireFileId = wireFileId,
                        fileName = fileName,
                        mimeType = mime,
                        sizeBytes = sizeBytes,
                        root = root,
                        pieceSize = pieceSize,
                        swarm = swarm,
                        rootSig = rootSig,
                    )
                },
                sendFile = { targetDevice, fileUri, fileName, sizeBytes, transferId, wireFileId ->
                    transfers.sendFile(
                        targetDevice,
                        fileUri,
                        fileName,
                        sizeBytes,
                        transferId = transferId,
                        wireFileId = wireFileId,
                    )
                },
                sendGroupAttachment = { groupId, messageId, transferId, fileName, mime, sizeBytes, localPath, dur, amps ->
                    chatRepository.sendGroupAttachment(
                        conversationId = groupId,
                        messageId = messageId,
                        transferId = transferId,
                        fileName = fileName,
                        mimeType = mime,
                        sizeBytes = sizeBytes,
                        localPath = localPath,
                        voiceDurationMs = dur,
                        voiceAmplitudes = amps,
                    )
                },
                idFactory = { java.util.UUID.randomUUID().toString() },
                isV2Group = { groupId -> chatRepository.isV2Group(groupId) },
                peerFeatures = { id -> engine.peerFeatures(id) },
                ensureSession = { id -> engine.ensurePeerSession(id) },
                prepareSwarmOrigin = { groupId, messageId, fileName, mime, sizeBytes, fileUri ->
                    engine.prepareSwarmOrigin(groupId, messageId, fileName, mime, sizeBytes, fileUri)
                },
                recordSwarmOffer = { messageId, root, pieceSize, rootSig ->
                    chatRepository.recordSwarmOffer(messageId, root, pieceSize, rootSig)
                },
                hubGroupFile = { groupId, messageId, fileUri, fileName, _, sizeBytes, recipients ->
                    engine.sendGroupFileThroughHub(groupId, messageId, fileUri, fileName, sizeBytes, recipients)
                },
            )
            scope.launch(Dispatchers.IO) {
                groupFileSender.send(
                    groupId = peerId,
                    uri = uri,
                    displayName = displayName,
                    sizeBytes = size,
                    mimeType = mimeType,
                    voiceDurationMs = voiceDurationMs,
                    voiceAmplitudes = voiceAmplitudes,
                )
            }
        } else {
            val endpoint = currentDiscovered.firstOrNull { it.deviceId.value == peerId }
            val targetDevice = FlashDevice(
                id = FlashDeviceId(peerId),
                friendlyName = peerName,
                transportType = endpoint?.transportType ?: FlashTransportType.LAN,
            )
            scope.launch(Dispatchers.IO) {
                val sendResult = transfers.sendFile(targetDevice, uri, displayName, size)
                if (sendResult is com.transfer.flash.core.common.result.FlashResult.Success) {
                    chatRepository.sendAttachment(
                        conversationId = peerId,
                        transferId = sendResult.value.value,
                        fileName = displayName,
                        mimeType = mimeType,
                        sizeBytes = size,
                        localPath = uri,
                        voiceDurationMs = voiceDurationMs,
                        voiceAmplitudes = voiceAmplitudes,
                    )
                }
            }
        }
    }

    fun forwardToChats(targets: List<FlashShareRecipientUi>, payload: FlashSharePayloadUi) {
        val trustedPeersNow = pairing?.trustedPeers?.value.orEmpty()
        val (readyTargets, unpaired) = targets.distinctBy { it.id }.partition { target ->
            target.isGroup || trustedPeersNow.any { it.id == target.id }
        }
        readyTargets.forEach { target ->
            payload.items.forEach { item ->
                sendFileToPeer(
                    peerId = target.id,
                    peerName = target.name,
                    isGroup = target.isGroup,
                    uri = item.uri,
                    displayName = item.name,
                    size = item.sizeBytes,
                    mimeType = item.mimeType.takeIf { it.isNotBlank() && it != "*/*" }
                        ?: DesktopHelpers.guessMimeType(item.name),
                )
            }
            payload.text?.takeIf { it.isNotBlank() }?.let { chatRepository.sendTextTo(target.id, it) }
        }
        if (unpaired.isNotEmpty()) {
            scope.launch {
                snackbarHostState.showSnackbar(
                    message = "Not sent to ${unpaired.joinToString { it.name }}: pair with them first",
                    duration = SnackbarDuration.Long,
                )
            }
        }
    }

    fun clearPendingDesktopSharePairing() {
        if (isPairingForDesktopShare || pendingDesktopShareRecipient != null) {
            pendingDesktopShareRecipient = null
            isPairingForDesktopShare = false
            pendingDesktopShare = null
        }
    }

    if (pendingDesktopShareRecipient != null) {
        DesktopSharePairingEffect(
            pairing = pairing,
            pendingRecipient = pendingDesktopShareRecipient,
            onPaired = { targetDeviceId, targetDeviceName ->
                pendingDesktopShareRecipient = null
                isPairingForDesktopShare = false
                val share = pendingDesktopShare
                if (share != null) {
                    pendingDesktopShare = null
                    selectedChatConversationId = targetDeviceId
                    chatRepository.openConversation(targetDeviceId)
                    nav.navigate(FlashDestination.Conversation, conversationId = targetDeviceId)
                    share.items.forEach { item ->
                        sendFileToPeer(
                            peerId = targetDeviceId,
                            peerName = targetDeviceName,
                            isGroup = false,
                            uri = item.uri,
                            displayName = item.name,
                            size = item.sizeBytes,
                            mimeType = item.mimeType,
                        )
                    }
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            message = if (share.items.size == 1) "Paired! Sending ${share.items[0].name} to $targetDeviceName" else "Paired! Sending ${share.items.size} files to $targetDeviceName",
                            duration = SnackbarDuration.Short,
                        )
                    }
                }
            },
        )
    }

    LaunchedEffect(externalShareFiles) {
        if (externalShareFiles.isNotEmpty()) {
            // D2: folders are expanded off the UI thread, without following links.
            val expansion = withContext(Dispatchers.IO) { DroppedFiles.expand(externalShareFiles) }
            val shareItems = expansion.entries.map { entry ->
                FlashShareItemUi(
                    uri = entry.file.toURI().toString(),
                    name = entry.relativeName,
                    sizeBytes = entry.sizeBytes,
                    mimeType = DesktopHelpers.guessMimeType(entry.file.name),
                )
            }
            if (expansion.truncated) {
                scope.launch { snackbarHostState.showSnackbar(message = folderTruncatedMessage(), duration = SnackbarDuration.Short) }
            }
            if (shareItems.isNotEmpty()) {
                val existing = pendingDesktopShare?.items ?: emptyList()
                pendingDesktopShare = FlashSharePayloadUi(
                    items = (existing + shareItems).distinctBy { it.uri },
                    text = null,
                )
            } else {
                scope.launch {
                    snackbarHostState.showSnackbar(
                        message = EMPTY_FOLDER_SHARE_MESSAGE,
                        duration = SnackbarDuration.Short,
                    )
                }
            }
            onClearExternalShareFiles()
        }
    }

    val generalFilePicker = rememberFlashFilePickerLauncher { picked ->
        val peerId = activeConversationId
        if (peerId != null) {
            sendFileToPeer(
                peerId = peerId,
                peerName = activeConversationHeaderRef.title,
                isGroup = activeConversationHeaderRef.isGroup,
                uri = picked.uri,
                displayName = picked.name,
                size = picked.size,
            )
        }
    }

    var nearbySendFileTarget by remember { mutableStateOf<NearbyPeerUi?>(null) }
    val nearbyFilePicker = rememberFlashFilePickerLauncher { picked ->
        val target = nearbySendFileTarget ?: return@rememberFlashFilePickerLauncher
        sendFileToPeer(
            peerId = target.id,
            peerName = target.name,
            isGroup = false,
            uri = picked.uri,
            displayName = picked.name,
            size = picked.size,
        )
        scope.launch {
            snackbarHostState.showSnackbar(
                message = "Sending ${picked.name} to ${target.name}",
                duration = SnackbarDuration.Short,
            )
        }
    }

    // Drag-and-drop: dropping files or folders onto the window sends them to the active peer only
    // when that conversation pane is actually visible; otherwise it opens FlashShareTargetSheet.
    // OPT-O19-01: Key DropTarget registration strictly on window lifecycle, decoupling dynamic nav and
    // header state via rememberUpdatedState + ActiveConversationHeaderRef.
    val currentNav by rememberUpdatedState(nav.current)
    val currentTwoPane by rememberUpdatedState(twoPane)
    val currentSelectedChatId by rememberUpdatedState(selectedChatConversationId)
    val currentDropSender by rememberUpdatedState(::sendFileToPeer)

    DisposableEffect(window) {
        val comp = window ?: return@DisposableEffect onDispose {}
        val dropListener = object : DropTargetListener {
            override fun dragEnter(dtde: DropTargetDragEvent) {
                if (dtde.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                    dtde.acceptDrag(DnDConstants.ACTION_COPY)
                } else {
                    dtde.rejectDrag()
                }
            }

            override fun dragOver(dtde: DropTargetDragEvent) {
                if (dtde.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                    dtde.acceptDrag(DnDConstants.ACTION_COPY)
                } else {
                    dtde.rejectDrag()
                }
            }

            override fun dropActionChanged(dtde: DropTargetDragEvent) {
                if (dtde.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                    dtde.acceptDrag(DnDConstants.ACTION_COPY)
                } else {
                    dtde.rejectDrag()
                }
            }

            override fun dragExit(dte: DropTargetEvent) {}

            override fun drop(dtde: DropTargetDropEvent) {
                try {
                    if (dtde.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                        dtde.acceptDrop(DnDConstants.ACTION_COPY)
                        val transferable = dtde.transferable
                        val files = transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<*>
                        val fileList = files?.filterIsInstance<File>() ?: emptyList()
                        if (fileList.isNotEmpty()) {
                            val activePeerId = visibleChatTargetForDrop(
                                destination = currentNav.destination,
                                navConversationId = currentNav.conversationId,
                                selectedChatConversationId = currentSelectedChatId,
                                twoPane = currentTwoPane,
                            )
                            // D2: the drop completes now; folders are expanded off the AWT thread, without following links.
                            dtde.dropComplete(true)
                            scope.launch {
                                val expansion = withContext(Dispatchers.IO) { DroppedFiles.expand(fileList) }
                                val allFiles = expansion.entries
                                if (expansion.truncated) {
                                    launch { snackbarHostState.showSnackbar(message = folderTruncatedMessage(), duration = SnackbarDuration.Short) }
                                }
                                if (allFiles.isEmpty()) {
                                    snackbarHostState.showSnackbar(
                                        message = EMPTY_FOLDER_SHARE_MESSAGE,
                                        duration = SnackbarDuration.Short,
                                    )
                                    return@launch
                                }
                                if (activePeerId != null) {
                                    val targetTitle = activeConversationHeaderRef.title
                                    val targetIsGroup = activeConversationHeaderRef.isGroup
                                    allFiles.forEach { entry ->
                                        currentDropSender(
                                            activePeerId,
                                            targetTitle,
                                            targetIsGroup,
                                            entry.file.toURI().toString(),
                                            entry.relativeName,
                                            entry.sizeBytes,
                                            DesktopHelpers.guessMimeType(entry.relativeName),
                                            0L,
                                            emptyList(),
                                        )
                                    }
                                    val targetName = targetTitle.takeIf { it.isNotBlank() }
                                    val fileLabel = if (allFiles.size == 1) allFiles[0].file.name else "${allFiles.size} files"
                                    val msg = if (targetName != null) "Sending $fileLabel to $targetName" else "Sending $fileLabel"
                                    snackbarHostState.showSnackbar(
                                        message = msg,
                                        duration = SnackbarDuration.Short,
                                    )
                                } else {
                                    val shareItems = allFiles.map { entry ->
                                        FlashShareItemUi(
                                            uri = entry.file.toURI().toString(),
                                            name = entry.relativeName,
                                            sizeBytes = entry.sizeBytes,
                                            mimeType = DesktopHelpers.guessMimeType(entry.file.name),
                                        )
                                    }
                                    pendingDesktopShare = mergeDesktopSharePayload(
                                        existing = pendingDesktopShare,
                                        incomingItems = shareItems,
                                    )
                                }
                            }
                            return
                        }
                        dtde.dropComplete(true)
                    } else {
                        dtde.rejectDrop()
                    }
                } catch (e: Exception) {
                    FlashLog.w("DND", "Drop error: ${e.message}")
                    dtde.dropComplete(false)
                }
            }
        }

        val attached = mutableListOf<java.awt.Component>()
        fun attachRecursively(c: java.awt.Component) {
            try {
                c.dropTarget = DropTarget(c, DnDConstants.ACTION_COPY, dropListener, true)
                attached.add(c)
            } catch (e: Exception) {
                FlashLog.w("DND", "Attach drop target failed for $c: ${e.message}")
            }
            if (c is java.awt.Container) {
                for (child in c.components) {
                    attachRecursively(child)
                }
            }
        }

        attachRecursively(comp)
        if (comp is javax.swing.RootPaneContainer) {
            comp.contentPane?.let { attachRecursively(it) }
            comp.layeredPane?.let { attachRecursively(it) }
            comp.glassPane?.let { attachRecursively(it) }
        }

        onDispose {
            attached.forEach { c ->
                try {
                    c.dropTarget = null
                } catch (_: Exception) {}
            }
            attached.clear()
        }
    }

    // ── Settings & Hub coordination ──
    var showRenameDialog by remember { mutableStateOf(false) }
    var showEncryptionSheet by remember { mutableStateOf(false) }
    val hubObject = remember(ready) { engine.enterpriseHub }
    val hubStatusFlow = remember(hubObject) {
        hubObject?.status ?: kotlinx.coroutines.flow.MutableStateFlow<com.transfer.flash.core.enterprise.HubStatus?>(null)
    }

    // UI-046: per-tab scroll state, like the app shell.
    val chatListScroll = rememberLazyListState()
    val transfersScroll = rememberLazyListState()
    val nearbyScroll = rememberLazyListState()
    val settingsScroll = rememberLazyListState()
    // The open Settings page, kept here so another tab or the radio screen comes back to it (ADR-409).
    val settingsNav = com.transfer.flash.ui.settings.rememberFlashSettingsNavigation()

    // UI-058: the Hub tab replaces Transfers for an enrolled device. Enrolment is trusted only once the
    // engine is ready; the saved navigation state carries the last known value across a restart.
    LaunchedEffect(ready, enterpriseCredentials != null) {
        if (ready) nav.updateHubEnrolled(enterpriseCredentials != null)
    }
    val showBar = FlashNavigationMath.showsBottomBar(nav.current.destination, nav.hubEnrolled, railMode = useNavRail)
    val tabBottomInset = if (useNavRail) 0.dp else FLASH_BOTTOM_NAV_INSET

    DesktopPendingHubRouteEffect(
        pendingHubRoute = pendingHubRoute,
        ready = ready,
        enrolled = enterpriseCredentials != null,
        nav = nav,
        snackbarHostState = snackbarHostState,
    )

    val hubPrefs = remember { DesktopHubUiPrefs() }
    LaunchedEffect(ready, enterpriseCredentials != null) {
        if (ready && enterpriseCredentials == null) hubPrefs.clearDrafts()
    }
    val hubUriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    // Remembered on `calls` so the list pane's args stay equal between recompositions (ERROR-1131).
    val hubCall: (String, String) -> Unit = remember(calls, scope, snackbarHostState, engine) { { id, name ->
        scope.launch {
            if (calls?.startCall(id, name, video = false) != true) {
                snackbarHostState.showSnackbar(
                    message = FlashCallRefusalText.forRefusal(
                        refusal = calls?.lastStartRefusal,
                        relayOnly = engine.settings.value.callsRelayOnly,
                        relayAvailable = engine.enterpriseHub?.validCallIceConfig().hasTurnRelay(),
                        video = false,
                        group = false,
                    ),
                    duration = SnackbarDuration.Short,
                )
            }
        }
    } }

    // UI-024 upgrade: a structured hit opens the conversation AT that message. Search closes first
    // so Escape/back from the chat returns to the list rather than a stale overlay.
    val openSearchHit: (String, String) -> Unit = { conversationId, messageId ->
        val q = searchController.searchQuery.trim()
        if (q.isNotEmpty()) scope.launch { chatRepository.recordRecentSearch(q) }
        selectedChatConversationId = conversationId
        chatRepository.openConversation(conversationId)
        chatRepository.clearListSelection()
        searchController.reset()
        nav.navigate(
            FlashDestination.Conversation,
            conversationId = conversationId,
            targetMessageId = messageId,
        )
    }
    val closeDeletedConversationIfActive: (Set<String>) -> Unit = { deletedIds ->
        if (nav.current.conversationId in deletedIds || selectedChatConversationId in deletedIds) {
            val backToHub = nav.shellTab == FlashDestination.Hub
            selectedChatConversationId = null
            chatRepository.closeConversation()
            if (twoPane) {
                nav.selectTab(if (backToHub) FlashDestination.Hub else FlashDestination.ChatList)
            } else if (nav.current.destination == FlashDestination.Conversation) {
                nav.back()
            }
        }
    }

    // Active conversation content. In two-pane mode, onBack/leave/clear returns to Hub or ChatList without pushing duplicates.
    // Bumped when the Hub tab is tapped while it is already showing; the Hub scrolls to the top (or jumps to News).
    var hubReselectTick by remember { mutableStateOf(0) }

    fun closeActiveConversation() {
        val backToHub = nav.shellTab == FlashDestination.Hub
        selectedChatConversationId = null
        chatRepository.closeConversation()
        if (twoPane) {
            nav.selectTab(if (backToHub) FlashDestination.Hub else FlashDestination.ChatList)
        } else {
            nav.back()
        }
    }

    fun selectDesktopShellTab(destination: FlashDestination) {
        if (twoPane && destination == FlashDestination.Hub) {
            nav.current.conversationId?.let { selectedChatConversationId = it }
        }
        if (destination == FlashDestination.Settings && nav.current.destination == FlashDestination.Settings) {
            settingsNav.open(null)
        }
        selectDesktopShellTab(
            destination = destination,
            nav = nav,
            twoPane = twoPane,
            selectedChatConversationId = selectedChatConversationId,
            onCloseConversation = { chatRepository.closeConversation() },
            onClearSelections = {
                selectedChatConversationId = null
                selectedTransferId = null
                selectedNearbyPeerId = null
                showRadioGateway = false
            },
            onHubReselect = { hubReselectTick++ },
        )
    }

    fun startPeerPairing(peerId: String, peerName: String) {
        lastPairingPeer = peerId to peerName
        val endpoint = engine.discovery?.discoveredEndpoints?.value?.firstOrNull { it.deviceId.value == peerId }
        val net = engine.network
        if (endpoint != null && net != null) {
            scope.launch {
                net.connectManual(endpoint.hostAddress, endpoint.port)
                engine.pairing.beginPair(peerId, peerName)
            }
        } else {
            engine.pairing.beginPair(peerId, peerName)
        }
    }

    fun retryPairingWithTarget(target: Pair<String, String>) {
        val (peerId, peerName) = target
        scope.launch {
            engine.pairing.declineLocal()
            withTimeoutOrNull(500L) {
                (pairing?.pairing ?: MutableStateFlow(null)).firstOrNull { it == null }
            }
            startPeerPairing(peerId, peerName)
        }
    }

    fun openPeerChat(peerId: String, isColleague: Boolean, isTrusted: Boolean) {
        if (isColleague && !isTrusted) {
            scope.launch {
                val outcome = chatRepository.startColleagueConversation(peerId)
                when (outcome) {
                    is com.transfer.flash.core.common.result.FlashResult.Success -> {
                        selectedChatConversationId = peerId
                        chatRepository.openConversation(peerId)
                        nav.navigate(FlashDestination.Conversation, conversationId = peerId)
                    }
                    is com.transfer.flash.core.common.result.FlashResult.Failure -> {
                        val msg = (outcome.error as? com.transfer.flash.core.common.result.FlashError.Unknown)?.message
                            ?: com.transfer.flash.ui.chat.FlashOrgStrings.ORG_START_NOT_MEMBER
                        snackbarHostState.showSnackbar(msg)
                    }
                }
            }
        } else {
            selectedChatConversationId = peerId
            chatRepository.openConversation(peerId)
            nav.navigate(FlashDestination.Conversation, conversationId = peerId)
        }
    }

    // One live screen instance per conversationId, movable between single-pane and two-pane detail
    // when the window resizes across 840dp so composer text, focus, and scroll survive resize.
    val movableConversationPane = remember {
        movableContentOf<DesktopConversationPaneArgs> { args ->
            key(args.conversationId) {
                DesktopConversationPane(args)
            }
        }
    }

    val renderConversationPane: @Composable (String?) -> Unit = { convId ->
        movableConversationPane(
            DesktopConversationPaneArgs(
                engine = engine,
                ready = ready,
                chatRepository = chatRepository,
                calls = calls,
                pairing = pairing,
                conversationId = convId,
                targetMessageId = nav.current.targetMessageId,
                targetNonce = nav.current.targetNonce,
                enterpriseCredentials = enterpriseCredentials,
                snackbarHostState = snackbarHostState,
                scope = scope,
                activeHeaderRef = activeConversationHeaderRef,
                onBack = { closeActiveConversation() },
                onAttachmentClick = { generalFilePicker.launch(listOf("*/*")) },
                onStartCall = { id, title, isGroup, members ->
                    placeVoiceCall(id, title, isGroup = isGroup, knownMemberIds = members)
                },
                onStartVideoCall = { id, title, isGroup, members ->
                    placeVideoCall(id, title, isGroup = isGroup, knownMemberIds = members)
                },
                onSendFileToPeer = ::sendFileToPeer,
                onForwardToChats = ::forwardToChats,
                onStartPeerPairing = ::startPeerPairing,
                onSelectConversation = { newId ->
                    selectedChatConversationId = newId
                    chatRepository.openConversation(newId)
                    nav.navigate(FlashDestination.Conversation, conversationId = newId)
                },
                onOpenGroupJoinInvite = openGroupJoinInvite,
                onFindDevicesClick = { selectDesktopShellTab(FlashDestination.NearbyDevices) },
            ),
        )
    }

    // Retained list/primary pane, movable across Compact/Medium/Expanded window resizes and full-width
    // Settings transitions so visited tabs stay warm in memory without losing scroll or state.
    val movableListPane = remember {
        movableContentOf<DesktopListPaneArgs> { args ->
            val chatFromHub = args.twoPane &&
                args.navCurrent.destination == FlashDestination.Conversation &&
                args.conversationOpenedFromHub
            val listEntry = if (args.twoPane && args.navCurrent.destination == FlashDestination.Conversation) {
                FlashBackStackState(if (chatFromHub) FlashDestination.Hub else FlashDestination.ChatList)
            } else {
                args.navCurrent
            }
            DesktopRetainedTabHost(
                activeEntry = listEntry,
                hubEnrolled = args.hubEnrolled,
                modifier = Modifier.fillMaxSize(),
            ) { entry, isActive ->
                when (entry.destination) {
                    FlashDestination.ChatList -> DesktopChatListPane(
                        engine = engine,
                        ready = args.ready,
                        isActive = isActive,
                        startError = args.startError,
                        chatRepository = args.chatRepository,
                        transfersSource = args.transfersSource,
                        hubEnrolled = args.hubEnrolled,
                        activeConversationId = if (args.twoPane) {
                            args.navCurrent.conversationId ?: args.selectedChatConversationId
                        } else {
                            null
                        },
                        searchController = searchController,
                        chatListScroll = chatListScroll,
                        tabBottomInset = args.tabBottomInset,
                        scope = scope,
                        snackbarHostState = snackbarHostState,
                        onOpenConversation = { id ->
                            selectedChatConversationId = id
                            args.chatRepository.openConversation(id)
                            args.chatRepository.clearListSelection()
                            nav.navigate(FlashDestination.Conversation, conversationId = id)
                        },
                        onOpenSearchHit = openSearchHit,
                        orgController = args.orgController,
                        onOpenOrgRequest = {
                            settingsNav.open(com.transfer.flash.ui.settings.FlashSettingsPage.HUB)
                            nav.selectTab(FlashDestination.Settings)
                        },
                        onSelectNearbyTab = { nav.selectTab(FlashDestination.NearbyDevices) },
                        onOpenTransfers = { nav.openTransfers() },
                        onOpenCreateGroup = { showCreateGroup = true },
                        onOpenJoinGroup = {
                            activeJoinLink = null
                            pendingJoinGroupId = null
                            pendingJoinStatusSentence = null
                            joinGroupError = null
                            showJoinGroupDialog = true
                        },
                        onCloseDeletedConversations = closeDeletedConversationIfActive,
                        onQuitApp = onQuitApp,
                    )
                    // UI-058 (H7/H8/H9): the Hub tab. Scoped inside DesktopHubDestinationScope so
                    // hubStatusFlow / pendingHubRoute emissions do not invalidate sibling tabs or root.
                    FlashDestination.Hub -> DesktopHubDestinationScope(
                        isActive = isActive,
                        hubStatusFlow = args.hubStatusFlow,
                        pendingHubRoute = pendingHubRoute,
                    ) { hubStatus, hubRoute ->
                        val hubHost = remember(args.chatRepository, hubStatus?.hubHost, args.calls, hubRoute) {
                            com.transfer.flash.ui.hub.FlashHubHost(
                                onOpenConversation = { id ->
                                    selectedChatConversationId = id
                                    args.chatRepository.openConversation(id)
                                    nav.navigate(FlashDestination.Conversation, conversationId = id)
                                },
                                onOpenGroup = { groupId ->
                                    selectedChatConversationId = groupId
                                    args.chatRepository.openConversation(groupId)
                                    nav.navigate(FlashDestination.Conversation, conversationId = groupId)
                                },
                                onOpenLink = { url -> runCatching { hubUriHandler.openUri(url) } },
                                onSignOut = {
                                    scope.launch {
                                        val result = engine.enterpriseHub?.unenrol()
                                        snackbarHostState.showSnackbar(
                                            if (result == null) "Flash is still starting. Try again in a moment."
                                            else com.transfer.flash.ui.settings.FlashHubStatusMath.unenrolText(result),
                                            duration = SnackbarDuration.Short,
                                        )
                                    }
                                },
                                onCall = args.hubCall.takeIf { args.calls != null },
                                onPairColleague = { id ->
                                    scope.launch {
                                        val result = args.chatRepository.pairColleagueFromDirectory(id)
                                        snackbarHostState.showSnackbar(
                                            when (result) {
                                                is com.transfer.flash.core.common.result.FlashResult.Success -> "Paired."
                                                is com.transfer.flash.core.common.result.FlashResult.Failure ->
                                                    (result.error as? com.transfer.flash.core.common.result.FlashError.Unknown)?.message ?: "Pairing failed."
                                            },
                                            duration = SnackbarDuration.Short,
                                        )
                                    }
                                },
                                orgHost = hubStatus?.hubHost?.takeIf { it.isNotBlank() },
                                onManageGroupRequests = { showBrowseOrgGroups = true },
                                pendingRoute = hubRoute,
                                onRouteConsumed = { pendingHubRoute.value = null },
                                prefs = hubPrefs,
                                drafts = hubPrefs,
                            )
                        }
                        @Suppress("NAME_SHADOWING")
                        val tabBottomInset = args.tabBottomInset
                        com.transfer.flash.ui.hub.FlashHubRoute(
                            repository = args.chatRepository,
                            link = hubStatus?.state ?: com.transfer.flash.core.enterprise.HubLinkState.NOT_ENROLLED,
                            host = hubHost,
                            modifier = Modifier.fillMaxSize(),
                            reselectSignal = args.hubReselectTick,
                            bottomInset = tabBottomInset,
                        )
                    }
                    FlashDestination.Conversation -> renderConversationPane(entry.conversationId)
                    FlashDestination.Transfers -> DesktopTransfersTabPane(
                        engine = engine,
                        isActive = isActive,
                        transfersSource = args.transfersSource,
                        pacedTransfers = args.pacedTransfers,
                        transfersReady = args.transfersReady,
                        startError = args.startError,
                        twoPane = args.twoPane,
                        hubEnrolled = args.hubEnrolled,
                        stackSize = args.stackSize,
                        selectedTransferIdState = selectedTransferIdState,
                        onBack = {
                            selectedTransferId = null
                            nav.back()
                        },
                        onSelectNearbyTab = { nav.selectTab(FlashDestination.NearbyDevices) },
                        transfersScroll = transfersScroll,
                        tabBottomInset = args.tabBottomInset,
                        snackbarHostState = snackbarHostState,
                        scope = scope,
                    )
                    FlashDestination.NearbyDevices -> DesktopNearbyTabPane(
                        engine = engine,
                        ready = args.ready,
                        isActive = isActive,
                        pairing = args.pairing,
                        twoPane = args.twoPane,
                        lastPairingPeer = lastPairingPeer,
                        onLastPairingPeer = { lastPairingPeer = it },
                        lastPairingFailureMessage = lastPairingFailureMessage,
                        selectedNearbyPeerIdState = selectedNearbyPeerIdState,
                        onStartPeerPairing = ::startPeerPairing,
                        onRetryPairingWithTarget = ::retryPairingWithTarget,
                        onClearPendingSharePairing = ::clearPendingDesktopSharePairing,
                        onOpenPeerChat = ::openPeerChat,
                        nearbyScroll = nearbyScroll,
                        tabBottomInset = args.tabBottomInset,
                    )
                    FlashDestination.Settings -> DesktopSettingsDestination(
                        engine = engine,
                        ready = args.ready,
                        isActive = isActive,
                        themeMode = args.themeMode,
                        onThemeModeSelected = onThemeModeSelected,
                        enterpriseCredentials = args.enterpriseCredentials,
                        hubStatusFlow = args.hubStatusFlow,
                        onEditDisplayName = { showRenameDialog = true },
                        onOpenEncryption = { showEncryptionSheet = true },
                        onOpenTrustedPeers = { nav.selectTab(FlashDestination.NearbyDevices) },
                        snackbarHostState = snackbarHostState,
                        scope = scope,
                        settingsScroll = settingsScroll,
                        settingsNav = settingsNav,
                        tabBottomInset = args.tabBottomInset,
                        window = window,
                        radioGatewayController = radioGatewayController,
                        showRadioGateway = args.showRadioGateway,
                        onOpenRadioGateway = { showRadioGateway = true },
                        onCloseRadioGateway = { showRadioGateway = false },
                        osReduceMotion = args.osReduceMotion,
                        orgController = args.orgController,
                    )
                }
            }
        }
    }

    val listPaneArgs = DesktopListPaneArgs(
        navCurrent = nav.current,
        hubEnrolled = nav.hubEnrolled,
        stackSize = nav.stackSize,
        conversationOpenedFromHub = nav.conversationOpenedFromHub,
        twoPane = twoPane,
        ready = ready,
        startError = startError,
        chatRepository = chatRepository,
        themeMode = themeMode,
        enterpriseCredentials = enterpriseCredentials,
        selectedChatConversationId = selectedChatConversationId,
        showRadioGateway = showRadioGateway,
        hubReselectTick = hubReselectTick,
        tabBottomInset = tabBottomInset,
        pairing = pairing,
        calls = calls,
        hubCall = hubCall,
        hubStatusFlow = hubStatusFlow,
        transfersSource = transfersSource,
        pacedTransfers = pacedTransfers,
        transfersReady = transfersReady,
        osReduceMotion = osReduceMotion,
        orgController = orgController,
    )
    val listPaneContent: @Composable () -> Unit = {
        movableListPane(listPaneArgs)
    }

    val renderTransferDetail: @Composable (FlashTransferItemUi) -> Unit = { item ->
        TransferDetailPane(
            item = item,
            onClose = { selectedTransferId = null },
            onPauseResume = {
                engine.transfers?.let { repo ->
                    val id = com.transfer.flash.core.transfer.model.FlashTransferId(item.id)
                    scope.launch {
                        if (item.state == FlashTransferState.Paused) repo.resumeTransfer(id)
                        else if (item.state == FlashTransferState.Active) repo.pauseTransfer(id)
                    }
                }
            },
            onCancel = {
                engine.transfers?.let { repo ->
                    val id = com.transfer.flash.core.transfer.model.FlashTransferId(item.id)
                    scope.launch { repo.cancelTransfer(id) }
                }
            },
            onRetry = {
                engine.transfers?.let { repo ->
                    val id = com.transfer.flash.core.transfer.model.FlashTransferId(item.id)
                    scope.launch { repo.resumeTransfer(id) }
                }
            },
            onOpen = {
                DesktopHelpers.openAttachment(item.localPath, DesktopHelpers.guessMimeType(item.fileName))
                    ?.let { err -> scope.launch { snackbarHostState.showSnackbar(err, duration = SnackbarDuration.Short) } }
            },
            onReveal = {
                DesktopHelpers.shareTransferredFile(item)
            },
        )
    }

    val renderNearbyDetail: @Composable (NearbyPeerUi, Boolean) -> Unit = { peer, closeSheetOnAction ->
        NearbyDetailPane(
            peer = peer,
            onClose = { selectedNearbyPeerId = null },
            onPair = if (!peer.isTrusted) {
                {
                    if (closeSheetOnAction) selectedNearbyPeerId = null
                    startPeerPairing(peer.id, peer.name)
                }
            } else null,
            onChat = if (peer.isTrusted || peer.isColleague) {
                {
                    if (closeSheetOnAction) selectedNearbyPeerId = null
                    openPeerChat(peer.id, isColleague = peer.isColleague, isTrusted = peer.isTrusted)
                }
            } else null,
            onVoiceCall = if (peer.isTrusted && calls != null) {
                {
                    if (closeSheetOnAction) selectedNearbyPeerId = null
                    placeVoiceCall(peer.id, peer.name, isGroup = false)
                }
            } else null,
            onVideoCall = if (peer.isTrusted && calls != null) {
                {
                    if (closeSheetOnAction) selectedNearbyPeerId = null
                    placeVideoCall(peer.id, peer.name, isGroup = false)
                }
            } else null,
            onSendFile = if (peer.isTrusted && engine.transfers != null) {
                {
                    if (closeSheetOnAction) selectedNearbyPeerId = null
                    nearbySendFileTarget = peer
                    try {
                        nearbyFilePicker.launch(listOf("*/*"))
                    } finally {
                        nearbySendFileTarget = null
                    }
                }
            } else null,
        )
    }

    // The detail pane for two-pane mode: active conversation, transfer info, peer info, or placeholder.
    val detailPaneContent: @Composable () -> Unit = {
        val detailConvId = activeConversationId
        when {
            detailConvId != null -> renderConversationPane(detailConvId)
            nav.current.destination == FlashDestination.Transfers && selectedTransferId != null -> {
                DesktopTransferDetailHost(
                    selectedTransferId = selectedTransferId,
                    transfersSource = transfersSource,
                    pacedTransfers = pacedTransfers,
                    transfersReady = transfersReady,
                    startError = startError,
                    onClearSelection = { selectedTransferId = null },
                    renderDetail = renderTransferDetail,
                    fallback = {
                        PlaceholderDetailPane(
                            onFindDevices = { nav.selectTab(FlashDestination.NearbyDevices) },
                            destination = nav.current.destination,
                        )
                    },
                )
            }
            nav.current.destination == FlashDestination.NearbyDevices && selectedNearbyPeerId != null -> {
                DesktopNearbyDetailHost(
                    engine = engine,
                    ready = ready,
                    pairing = pairing,
                    selectedNearbyPeerId = selectedNearbyPeerId,
                    enterpriseCredentials = enterpriseCredentials,
                    lastPairingFailureMessage = lastPairingFailureMessage,
                    renderDetail = { peer -> renderNearbyDetail(peer, false) },
                    fallback = {
                        PlaceholderDetailPane(
                            onFindDevices = null,
                            destination = nav.current.destination,
                        )
                    },
                )
            }
            nav.current.destination == FlashDestination.Hub ->
                com.transfer.flash.ui.adaptive.FlashPlaceholderDetailPane(
                    subtitle = "Open a chat from People or Groups.",
                )
            else -> PlaceholderDetailPane(
                onFindDevices = if (nav.current.destination != FlashDestination.NearbyDevices) {
                    { nav.selectTab(FlashDestination.NearbyDevices) }
                } else null,
                destination = nav.current.destination,
            )
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(FlashTheme.colors.backgroundApp)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) {
                    val isModifierPressed = event.isCtrlPressed || event.isMetaPressed
                    val activeCallForKey = callKeyRef.ringingCall
                    if (event.key == Key.Escape) {
                        val pttLive = ptt?.state?.value?.let { it !is PttFloorState.Idle } == true
                        val hasSelectedTransferNow = selectedTransferId != null &&
                            nav.current.destination == FlashDestination.Transfers
                        val hasSelectedNearbyNow = selectedNearbyPeerId != null &&
                            nav.current.destination == FlashDestination.NearbyDevices
                        when (
                            resolveDesktopEscapeAction(
                                pttActive = pttLive,
                                isSearching = searchController.isSearching,
                                destination = nav.current.destination,
                                hubEnrolled = nav.hubEnrolled,
                                stackSize = nav.stackSize,
                                twoPane = twoPane,
                                selectedChatConversationId = selectedChatConversationId,
                                hasSelectedTransferItem = hasSelectedTransferNow,
                                hasSelectedNearbyPeer = hasSelectedNearbyNow,
                                hasEndedCallOverlay = activeCallForKey?.state == com.transfer.flash.core.calling.model.FlashCallState.ENDED,
                                hasActiveCallOverlay = activeCallForKey != null && activeCallForKey.state != com.transfer.flash.core.calling.model.FlashCallState.ENDED,
                                showRadioGateway = showRadioGateway,
                                settingsCanGoBack = settingsNav.canGoBack(twoPane),
                            )
                        ) {
                            DesktopEscapeAction.DismissEndedCall -> {
                                activeCallForKey?.let { dismissedEndedCallId = it.callId }
                                true
                            }
                            DesktopEscapeAction.ConsumeInCall -> true
                            DesktopEscapeAction.CloseRadioGateway -> {
                                showRadioGateway = false
                                true
                            }
                            DesktopEscapeAction.SettingsBack -> {
                                settingsNav.back()
                                true
                            }
                            DesktopEscapeAction.StopPtt -> {
                                ptt?.stopLocal()
                                true
                            }
                            DesktopEscapeAction.CloseSearch -> {
                                searchController.reset()
                                true
                            }
                            DesktopEscapeAction.ClearTransferDetail -> {
                                selectedTransferId = null
                                true
                            }
                            DesktopEscapeAction.PopTransfersBack -> {
                                selectedTransferId = null
                                nav.back()
                                true
                            }
                            DesktopEscapeAction.ClearNearbyDetail -> {
                                selectedNearbyPeerId = null
                                true
                            }
                            DesktopEscapeAction.CloseConversation -> {
                                closeActiveConversation()
                                true
                            }
                            DesktopEscapeAction.None -> false
                        }
                    } else if (isModifierPressed) {
                        val action = resolveDesktopShortcut(
                            key = event.key,
                            shiftPressed = event.isShiftPressed,
                            hubEnrolled = nav.hubEnrolled,
                            hasActiveCall = activeCallForKey != null,
                            hasPendingShare = pendingDesktopShare != null,
                        )
                        when (action) {
                            DesktopShortcutAction.OpenSearch -> {
                                if (nav.current.destination != FlashDestination.ChatList &&
                                    nav.current.destination != FlashDestination.Conversation
                                ) {
                                    nav.selectChatsTab(if (twoPane) selectedChatConversationId else null)
                                }
                                searchController.isSearching = true
                                true
                            }
                            is DesktopShortcutAction.SelectTab -> {
                                selectDesktopShellTab(action.destination)
                                true
                            }
                            DesktopShortcutAction.OpenTransfers -> {
                                nav.openTransfers()
                                true
                            }
                            DesktopShortcutAction.TogglePtt -> {
                                onPttToggle()
                                true
                            }
                            DesktopShortcutAction.InterfaceLarger -> {
                                engine.storeUiScale(FlashInterfaceScale.larger(engine.settings.value.uiScale))
                                true
                            }
                            DesktopShortcutAction.InterfaceSmaller -> {
                                engine.storeUiScale(FlashInterfaceScale.smaller(engine.settings.value.uiScale))
                                true
                            }
                            DesktopShortcutAction.InterfaceReset -> {
                                engine.storeUiScale(FlashInterfaceScale.DEFAULT)
                                true
                            }
                            null -> false
                        }
                    } else {
                        false
                    }
                } else {
                    false
                }
            },
    ) {

        if (showRenameDialog) {
            val currentDisplayName by engine.localFriendlyNameState.collectAsState()
            val deviceNameSyncState by engine.deviceNameSyncState.collectAsState()
            FlashDisplayNameDialog(
                initial = currentDisplayName,
                onDismiss = { showRenameDialog = false },
                onConfirm = { name ->
                    showRenameDialog = false
                    scope.launch { engine.renameLocalDevice(name) }
                },
                cleanName = HubNames::clean,
                isAdminLocked = deviceNameSyncState == DeviceNameSyncState.ADMIN_LOCKED,
            )
        }
        if (showEncryptionSheet) {
            val trustedPeers by remember(pairing) {
                pairing?.trustedPeers ?: MutableStateFlow<List<FlashTrustedPeer>>(emptyList())
            }.collectAsState()
            FlashEncryptionSheet(
                state = if (trustedPeers.any { it.verified }) {
                    FlashEncryptionBadgeState.EncryptedTrusted
                } else {
                    FlashEncryptionBadgeState.EncryptedUnverified
                },
                onDismiss = { showEncryptionSheet = false },
                onVerifySecurityCodes = {
                    showEncryptionSheet = false
                    nav.selectTab(FlashDestination.NearbyDevices)
                },
            )
        }
        if (showCreateGroup) {
            DesktopCreateGroupDialogHost(
                engine = engine,
                chatRepository = chatRepository,
                pairing = pairing,
                enterpriseCredentials = enterpriseCredentials,
                snackbarHostState = snackbarHostState,
                scope = scope,
                onDismiss = { showCreateGroup = false },
                onOpenGroup = { groupId ->
                    selectedChatConversationId = groupId
                    chatRepository.openConversation(groupId)
                    nav.navigate(FlashDestination.Conversation, conversationId = groupId)
                },
                onFindDevices = {
                    showCreateGroup = false
                    nav.selectTab(FlashDestination.NearbyDevices)
                },
            )
        }
        if (showBrowseOrgGroups) {
            val pendingJoins by chatRepository.pendingEnterpriseJoins.collectAsState()
            val chatItems by remember(chatRepository) {
                chatRepository.chatListState.map { it.items }
            }.collectAsState(initial = emptyList())
            FlashBrowseOrgGroupsSheet(
                departmentName = enterpriseCredentials?.department.orEmpty(),
                onDismiss = { showBrowseOrgGroups = false },
                onLoadGroups = { chatRepository.fetchEnterpriseDirectoryGroups(enterpriseCredentials?.department.orEmpty()) },
                onJoinGroup = { group -> chatRepository.joinEnterpriseGroup(group.groupId, group.name) },
                onJoined = { group ->
                    showBrowseOrgGroups = false
                    selectedChatConversationId = group.groupId
                    chatRepository.openConversation(group.groupId)
                    nav.navigate(FlashDestination.Conversation, conversationId = group.groupId)
                },
                joinedGroupIds = chatItems.map { it.id }.toSet(),
                pendingGroupIds = pendingJoins.keys,
                onLoadJoinRequests = { groupId -> chatRepository.fetchEnterpriseJoinRequests(groupId) },
                onDecideJoinRequest = { request, approve -> chatRepository.decideEnterpriseJoinRequest(request.requestId, approve) },
            )
        }
        if (showJoinGroupDialog) {
            com.transfer.flash.ui.chat.FlashJoinGroupDialog(
                initialInviteUrl = activeJoinLink,
                pendingStatusSentence = pendingJoinStatusSentence,
                isJoining = isJoiningGroup,
                joinError = joinGroupError,
                resolveInviterName = { invite -> chatRepository.inviterDisplayName(invite.inviterDeviceId) },
                onCancelPendingJoin = pendingJoinGroupId?.let { gid ->
                    {
                        scope.launch {
                            when (val cancelResult = chatRepository.cancelPendingInvite(gid)) {
                                is com.transfer.flash.core.common.result.FlashResult.Success -> {
                                    pendingJoinGroupId = null
                                    pendingJoinStatusSentence = null
                                    showJoinGroupDialog = false
                                    activeJoinLink = null
                                    joinGroupError = null
                                    snackbarHostState.showSnackbar("Join request cancelled", duration = SnackbarDuration.Short)
                                }
                                is com.transfer.flash.core.common.result.FlashResult.Failure -> {
                                    val err = com.transfer.flash.ui.chat.joinGroupErrorMessage(cancelResult.error)
                                    joinGroupError = err
                                    snackbarHostState.showSnackbar(err, duration = SnackbarDuration.Short)
                                }
                            }
                        }
                    }
                },
                onUseAnotherLink = if (pendingJoinGroupId != null) {
                    {
                        pendingJoinGroupId = null
                        pendingJoinStatusSentence = null
                        activeJoinLink = null
                        joinGroupError = null
                    }
                } else {
                    null
                },
                onDismiss = {
                    val pendingMsg = pendingJoinStatusSentence
                    showJoinGroupDialog = false
                    isJoiningGroup = false
                    joinGroupError = null
                    if (pendingJoinGroupId == null) {
                        activeJoinLink = null
                    } else if (!pendingMsg.isNullOrBlank()) {
                        scope.launch {
                            snackbarHostState.showSnackbar(pendingMsg, duration = SnackbarDuration.Long)
                        }
                    }
                },
                onJoin = { inviteUrl ->
                    isJoiningGroup = true
                    joinGroupError = null
                    scope.launch {
                        val result = chatRepository.acceptInvite(inviteUrl)
                        isJoiningGroup = false
                        when (result) {
                            is com.transfer.flash.core.common.result.FlashResult.Success -> {
                                val groupId = result.value
                                val status = chatRepository.inviteStatusSentence(groupId)
                                if (status == "Joined") {
                                    showJoinGroupDialog = false
                                    activeJoinLink = null
                                    pendingJoinGroupId = null
                                    pendingJoinStatusSentence = null
                                    joinGroupError = null
                                    chatRepository.openConversation(groupId)
                                    selectedChatConversationId = groupId
                                    nav.navigate(FlashDestination.Conversation, conversationId = groupId)
                                } else {
                                    pendingJoinGroupId = groupId
                                    pendingJoinStatusSentence = status ?: "Join request sent"
                                }
                            }
                            is com.transfer.flash.core.common.result.FlashResult.Failure -> {
                                val err = com.transfer.flash.ui.chat.joinGroupErrorMessage(result.error)
                                joinGroupError = err
                                snackbarHostState.showSnackbar(err, duration = SnackbarDuration.Short)
                            }
                        }
                    }
                },
            )
        }
        if (showDeepLinkEnrollDialog) {
            com.transfer.flash.ui.settings.FlashEnrollDialog(
                initialLink = activeEnrollLink,
                onDismiss = {
                    showDeepLinkEnrollDialog = false
                    enrollDeviceError = null
                },
                onEnroll = enroll@{ link ->
                    if (orgController?.admitInvite(link) == false) {
                        showDeepLinkEnrollDialog = false
                        return@enroll
                    }
                    val invite = com.transfer.flash.core.hubprotocol.certs.EnrollmentInvite.parseOrNull(link)
                    val hub = engine.enterpriseHub
                    if (invite == null) {
                        enrollDeviceError = "That is not an organisation link. Ask your administrator for a new one."
                    } else if (hub == null) {
                        enrollDeviceError = "Flash is still starting. Try again in a moment."
                    } else {
                        isEnrollingDevice = true
                        enrollDeviceError = null
                        scope.launch {
                            val outcome = hub.enroll(invite)
                            isEnrollingDevice = false
                            when (outcome) {
                                is com.transfer.flash.core.enterprise.EnrollmentOutcome.Enrolled -> {
                                    enrollDeviceError = null
                                    showDeepLinkEnrollDialog = false
                                    snackbarHostState.showSnackbar(
                                        "You joined ${outcome.credentials.hubName.ifBlank { "your organisation" }}",
                                        duration = SnackbarDuration.Long,
                                    )
                                }
                                is com.transfer.flash.core.enterprise.EnrollmentOutcome.Failed -> {
                                    enrollDeviceError = com.transfer.flash.ui.settings.FlashHubStatusMath.enrollFailureText(outcome.reason)
                                }
                            }
                        }
                    }
                },
                isEnrolling = isEnrollingDevice,
                enrollError = enrollDeviceError,
            )
        }

        val currentDesktopShare = pendingDesktopShare
        if (currentDesktopShare != null && !isPairingForDesktopShare) {
            DesktopShareTargetSheetHost(
                engine = engine,
                chatRepository = chatRepository,
                pairing = pairing,
                payload = currentDesktopShare,
                snackbarHostState = snackbarHostState,
                scope = scope,
                onOpenConversation = { id ->
                    selectedChatConversationId = id
                    chatRepository.openConversation(id)
                    nav.navigate(FlashDestination.Conversation, conversationId = id)
                },
                onSendFileToPeer = ::sendFileToPeer,
                onClearShare = { pendingDesktopShare = null },
                onStartPairing = { id, name ->
                    isPairingForDesktopShare = true
                    pendingDesktopShareRecipient = Pair(id, name)
                    lastPairingPeer = id to name
                },
                onDismiss = {
                    pendingDesktopShare = null
                    pendingDesktopShareRecipient = null
                    isPairingForDesktopShare = false
                },
                onManualConnect = { showDesktopShareManualConnect = true },
            )
        }

        if (showDesktopShareManualConnect) {
            DesktopShareManualConnectDialogHost(
                engine = engine,
                chatRepository = chatRepository,
                pairing = pairing,
                pendingDesktopShare = pendingDesktopShare,
                snackbarHostState = snackbarHostState,
                scope = scope,
                onDismiss = { showDesktopShareManualConnect = false },
                onShareDelivered = { peerId ->
                    pendingDesktopShare = null
                    selectedChatConversationId = peerId
                    chatRepository.openConversation(peerId)
                    nav.navigate(FlashDestination.Conversation, conversationId = peerId)
                },
                onStartPairing = { peerId, peerName ->
                    isPairingForDesktopShare = true
                    pendingDesktopShareRecipient = Pair(peerId, peerName)
                    lastPairingPeer = peerId to peerName
                },
                onSendFileToPeer = ::sendFileToPeer,
            )
        }

        if (useNavRail) {
            // Medium (600..839dp) & Expanded (>= 840dp): sidebar on the left edge, matching Android.
            Row(Modifier.fillMaxSize()) {
                DesktopSideBarSlot(
                    engine = engine,
                    chatRepository = chatRepository,
                    ptt = ptt,
                    hubEnrolled = nav.hubEnrolled,
                    selectedTab = nav.shellTab,
                    onTabSelected = ::selectDesktopShellTab,
                    onProfileClick = {
                        selectedChatConversationId = null
                        selectedTransferId = null
                        selectedNearbyPeerId = null
                        showRadioGateway = false
                        settingsNav.open(null)
                        nav.selectTab(FlashDestination.Settings)
                    },
                    onPttToggle = onPttToggle,
                )
                val paneLayoutPrefs = remember { DesktopPaneLayoutPrefs() }
                if (twoPane && !isFullWidthDesktopDestination(nav.current.destination)) {
                    DesktopTwoPane(
                        listPane = listPaneContent,
                        detailPane = detailPaneContent,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        window = window,
                        sizeClass = sizeClass,
                        prefs = paneLayoutPrefs,
                    )
                } else {
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        listPaneContent()
                    }
                }
            }
        } else {
            // Compact (< 600dp): single-pane layout with the hanging bottom nav.
            listPaneContent()
            if (showBar) {
                DesktopCompactBottomBarSlot(
                    chatRepository = chatRepository,
                    ptt = ptt,
                    nav = nav,
                    tabBottomInset = tabBottomInset,
                    chatListScroll = chatListScroll,
                    transfersScroll = transfersScroll,
                    nearbyScroll = nearbyScroll,
                    settingsScroll = settingsScroll,
                    settingsNav = settingsNav,
                    scope = scope,
                    onTabSelected = ::selectDesktopShellTab,
                    onHubReselect = { hubReselectTick++ },
                    onPttToggle = onPttToggle,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    pttModifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = tabBottomInset + 12.dp),
                )
            }
        }

        // UI-080: the first-run organisation chooser, the list and the join sheet, over the shell (under a call),
        // matching MainActivity.kt (ERROR-1150). Dialog-based modals (FlashEnrollDialog) still layer above it.
        if (orgController != null) {
            DesktopOrgOnboardingHost(
                engine = engine,
                controller = orgController,
                currentOrg = enterpriseCredentials?.let { it.hubName.ifBlank { it.hubUrl } },
                splashSettled = splashSettled,
                onInvite = { link ->
                    activeEnrollLink = link
                    enrollDeviceError = null
                    showDeepLinkEnrollDialog = true
                },
                onLeave = {
                    settingsNav.open(com.transfer.flash.ui.settings.FlashSettingsPage.HUB)
                    nav.selectTab(FlashDestination.Settings)
                },
            )
        }

        DesktopPttOverlayHost(
            engine = engine,
            ptt = ptt,
        )

        DesktopCallOverlayHost(
            engine = engine,
            calls = calls,
            pairing = pairing,
            dismissedEndedCallId = dismissedEndedCallId,
            onDismissedEndedCallIdChange = { dismissedEndedCallId = it },
            callKeyRef = callKeyRef,
            scope = scope,
        )

        // Single-pane (!twoPane) modal inspection for Transfers and Nearby Devices.
        if (!twoPane && nav.current.destination == FlashDestination.Transfers && selectedTransferId != null) {
            DesktopTransferDetailSheetHost(
                selectedTransferId = selectedTransferId,
                transfersSource = transfersSource,
                pacedTransfers = pacedTransfers,
                transfersReady = transfersReady,
                startError = startError,
                onDismiss = { selectedTransferId = null },
                renderDetail = renderTransferDetail,
            )
        }
        if (!twoPane && nav.current.destination == FlashDestination.NearbyDevices && selectedNearbyPeerId != null) {
            DesktopNearbyDetailSheetHost(
                engine = engine,
                ready = ready,
                pairing = pairing,
                selectedNearbyPeerId = selectedNearbyPeerId,
                enterpriseCredentials = enterpriseCredentials,
                lastPairingFailureMessage = lastPairingFailureMessage,
                onDismiss = { selectedNearbyPeerId = null },
                renderDetail = { peer -> renderNearbyDetail(peer, true) },
            )
        }

        if (nav.current.destination != FlashDestination.NearbyDevices) {
            DesktopPairingDialogHost(
                engine = engine,
                ready = ready,
                pairing = pairing,
                lastPairingPeer = lastPairingPeer,
                lastPairingFailureMessage = lastPairingFailureMessage,
                enterpriseCredentials = enterpriseCredentials,
                onClearPendingSharePairing = ::clearPendingDesktopSharePairing,
                onRetryPairingWithTarget = ::retryPairingWithTarget,
            )
        }

        // `tabBottomInset` lifts the snackbar clear of the hanging bottom nav in the compact layout; in two-pane there
        // is no nav and the inset is zero.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = tabBottomInset),
            contentAlignment = Alignment.BottomCenter,
        ) {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.align(Alignment.BottomCenter).padding(FlashSpacing.space16),
            ) { data ->
                androidx.compose.material3.Snackbar(
                    snackbarData = data,
                    containerColor = FlashTheme.colors.backgroundSurfaceStrong,
                    contentColor = FlashTheme.colors.textPrimary,
                    actionColor = FlashTheme.colors.accentPrimary,
                    shape = RoundedCornerShape(FlashShapes.radius12),
                )
            }
        }
    }
}

/** Desktop local equivalent of `:app`'s `FlashTransportType.toUiTransport()`. */
private fun FlashTransportType.toDesktopTransport(): FlashNetworkTransport = when (this) {
    FlashTransportType.WIFI_DIRECT -> FlashNetworkTransport.WifiDirect
    FlashTransportType.RELAY, FlashTransportType.MESH -> FlashNetworkTransport.Relay
    FlashTransportType.UNKNOWN, FlashTransportType.BLUETOOTH -> FlashNetworkTransport.Unknown
    FlashTransportType.LAN, FlashTransportType.WEBSOCKET -> FlashNetworkTransport.Lan
}

/** Desktop inline mapper — replaces `:app`'s `TransfersUiMapper.toUiItem` (Option B). */
private fun FlashTransfer.toDesktopTransferItemUi(): FlashTransferItemUi = FlashTransferItemUi(
    id = id.value,
    fileName = fileName,
    direction = when (direction) {
        DomainDirection.Sending -> FlashTransferDirection.Send
        DomainDirection.Receiving -> FlashTransferDirection.Receive
    },
    peerName = peerName,
    bytesTotal = bytesTotal,
    bytesDone = bytesDone,
    state = if (isAwaitingReceiverAcceptance) FlashTransferState.Queued else when (state) {
        DomainState.Offered -> FlashTransferState.Offered
        DomainState.Queued -> FlashTransferState.Queued
        DomainState.Transferring, DomainState.Verifying -> FlashTransferState.Active
        DomainState.Paused -> FlashTransferState.Paused
        DomainState.Completed -> FlashTransferState.Completed
        DomainState.Failed, DomainState.Cancelled -> FlashTransferState.Failed
    },
    speedBytesPerSec = if (state == DomainState.Verifying) 0L else speedBytesPerSec,
    etaSeconds = if (state == DomainState.Verifying) null else etaSeconds.takeIf { it > 0L },
    errorMessage = com.transfer.flash.core.transfer.TransferFailureText.displayReason(errorMessage)
        ?: if (state == DomainState.Cancelled) "Cancelled" else null,
    // ERROR-834: compatibility rows completed without whole-file verification must not show a Verified badge.
    verified = state == DomainState.Completed && errorMessage != "completed without whole-file verification",
    localPath = localPath ?: sourceUri,
    // The one predicate lives on the model so the app, the desktop and the notifications agree.
    retryable = canRetry,
    transportLabel = when {
        viaHub -> com.transfer.flash.core.enterprise.files.HubFileText.VIA_HUB
        groupOrigin || pieceBlocks.isNotEmpty() || recipients.isNotEmpty() -> "Group"
        else -> null
    },
    waitReason = waitReason,
    canGoOffline = canGoOffline,
    holdersOnline = holdersOnline,
    pieceBlocks = pieceBlocks,
    isGroupFile = groupOrigin,
    isVerifying = state == DomainState.Verifying,
    recipients = recipients.map { r ->
        com.transfer.flash.ui.transfers.FlashTransferRecipientUi(
            id = r.peerId,
            name = r.peerId.take(8),
            progress = when {
                r.hasAll -> 1f
                r.bytesTotal > 0L -> (r.bytesHeld.toFloat() / r.bytesTotal.toFloat()).coerceIn(0f, 1f)
                else -> 0f
            },
            hasAll = r.hasAll,
            online = r.online,
            speedMbps = r.rateBytesPerSec / 1_000_000f,
        )
    },
)

/** Desktop twin of `:app`'s `TransfersUiState.fromDomain` (mandatory boot flags, ERROR-034). */
private fun TransfersUiState.Companion.fromDomain(
    transfers: List<FlashTransfer>,
    isLoading: Boolean,
    isError: Boolean,
): TransfersUiState = TransfersUiState.fromItems(transfers.map { it.toDesktopTransferItemUi() })
    .copy(isLoading = isLoading, isError = isError)

/** UI-058: the compact bottom bar's tabs, from the one shared source (see [desktopSideTabs]). */
private fun desktopBottomTabs(hubEnrolled: Boolean, hubBadge: Int = 0): List<FlashBottomNavItem> =
    FlashShellTabs.of(hubEnrolled, hubBadge = hubBadge).map { FlashBottomNavItem(it.destination, it.icon, it.label, it.badgeCount) }

/** Same pacing window the app shell derives from the theme's animation duration. */
private const val FLASH_TRANSFERS_THROTTLE_MS = 75L

/** AGENTS.md §24 tag for pairing; matches `DesktopEngine`'s `TAG_WS` convention. */
private const val TAG_PAIRING = "PAIR"

/** UI-046: the shell bar's content inset. No system navigation bar on desktop, so no inset add. */
private val FLASH_BOTTOM_NAV_INSET = 72.dp

/**
 * Local copy of `:app`'s `UiPacing.throttleLatest` — leading edge first, upstream suspended
 * for the window, newest value always eventually arrives. `:app`'s copy is `internal` to that
 * module and `:core:messaging`'s is `internal` to that one; both KDocs explain why no shared
 * home exists (a published ABI for an app-internal operator). `:desktop` is a third consumer
 * with the same reasoning, so it takes the same deal: a third copy, semantics identical to the
 * other two (change one, change all).
 */
private fun <T> Flow<T>.throttleLatestDesktop(windowMs: Long): Flow<T> = flow {
    if (windowMs <= 0L) {
        collect { emit(it) }
        return@flow
    }
    collect { value ->
        emit(value)
        delay(windowMs)
    }
}

/**
 * Engine pairing phase → the shared UI's phase (the app's `PairingUiMapper`, restated here because
 * `:app` is not a dependency of `:desktop`).
 */
internal fun pairingPhaseOf(
    phase: com.transfer.flash.core.security.pairing.PairingPhase?,
): FlashPairingPhase = when (phase) {
    null, com.transfer.flash.core.security.pairing.PairingPhase.Idle -> FlashPairingPhase.Idle
    // v2 (ADR-042), same mapping as the app's PairingUiMapper: neither side has a code before
    // both nonces are known, so AwaitingPeerReveal and AwaitingPeerNonce stay Idle (never fake 000 000).
    com.transfer.flash.core.security.pairing.PairingPhase.AwaitingPeerReveal,
    com.transfer.flash.core.security.pairing.PairingPhase.AwaitingPeerNonce -> FlashPairingPhase.Idle
    com.transfer.flash.core.security.pairing.PairingPhase.RequestReceived,
    com.transfer.flash.core.security.pairing.PairingPhase.AwaitingLocalDecision ->
        FlashPairingPhase.RequestReceived
    com.transfer.flash.core.security.pairing.PairingPhase.AwaitingPeerConfirmation ->
        FlashPairingPhase.AwaitingPeerConfirmation
    com.transfer.flash.core.security.pairing.PairingPhase.Confirmed -> FlashPairingPhase.Paired
    com.transfer.flash.core.security.pairing.PairingPhase.DeclinedByPeer -> FlashPairingPhase.Declined
    com.transfer.flash.core.security.pairing.PairingPhase.Expired -> FlashPairingPhase.Expired
    com.transfer.flash.core.security.pairing.PairingPhase.Failed -> FlashPairingPhase.Failed
}

/**
 * The conversation header, filled from what the DESKTOP already knows about the peer.
 *
 * The repository's header cannot know the desktop's trust names, so this derives the
 * header from that real data instead of inventing any:
 *
 *  - **title** is the peer's trusted name, falling back to the name discovery is currently reporting;
 *  - **presence** is `Online` (Connected) when a live session exists, and `Reachable` (Online, ring
 *    dot; UI-030b) when discovery can see the peer right now without one. Discovery is the same fact
 *    the Nearby dot is drawn from, not a guess and not a heartbeat;
 *  - **showCallActions is true since 33a.** The voice and video buttons start calls via
 *    the shared coordinator (video live since 33c).
 *
 * Returns null when the conversation is not a known peer, so the caller falls back to the
 * repository's own state rather than to a fabricated one.
 */
internal fun desktopConversationHeader(
    conversationId: String?,
    trusted: List<FlashTrustedPeer>,
    discovered: List<FlashDiscoveredEndpoint>,
    isEncrypted: Boolean = false,
    presence: FlashPeerPresence? = null,
    transport: FlashNetworkTransport? = null,
    hasActiveSession: Boolean = false,
    isColleague: Boolean = false,
    orgName: String? = null,
): FlashChatHeaderUiState? {
    if (conversationId == null) return null
    val trustedName = trusted.firstOrNull { it.id == conversationId }?.name
    val endpoint = discovered.firstOrNull { it.deviceId.value == conversationId }
    val name = trustedName ?: endpoint?.friendlyName ?: return null
    val resolvedPresence = presence ?: when {
        hasActiveSession -> FlashPeerPresence.Online
        endpoint != null -> FlashPeerPresence.Reachable
        else -> FlashPeerPresence.Offline
    }
    val resolvedTransport = transport ?: if (resolvedPresence == FlashPeerPresence.Online) FlashNetworkTransport.Lan else FlashNetworkTransport.Unknown
    val isColleaguePeer = isColleague && trustedName == null
    return FlashChatHeaderUiState(
        title = name,
        avatarInitials = name.trim().split(" ")
            .filter { it.isNotBlank() }
            .take(2)
            .joinToString("") { it.first().uppercase() }
            .ifBlank { "?" },
        avatarSeed = name,
        presence = resolvedPresence,
        transport = resolvedTransport,
        isGroup = false,
        isEncrypted = isEncrypted,
        showCallActions = true,
        isColleague = isColleaguePeer,
        orgName = if (isColleaguePeer) orgName else null,
    )
}

/**
 * The Nearby screen's whole state, from its inputs and nothing else.
 *
 * Top-level and **pure** on purpose. This body used to be inline in a `remember`ed `derivedStateOf`
 * that closed over values computed in the composable body, and two of those were plain `val`s — which
 * a `derivedStateOf` does not track, so both froze at the composition that created it. See the call
 * site for the two measured failures. With every input a parameter there is no enclosing scope left
 * to capture from, and being pure is what lets [DesktopNearbyStateTest] assert it.
 *
 * The invariant the two peer lists hold together: **every peer appears as a trusted row or as a
 * discovered row, never neither.** `trustedIds` filters `peers`, so a trusted list that lags that set
 * by one frame removes a peer from both lists at once — indistinguishable, on screen, from the peer
 * having gone away.
 */
internal fun nearbyUiStateOf(
    trusted: List<FlashTrustedPeer>,
    discovered: List<FlashDiscoveredEndpoint>,
    discoveryState: FlashDiscoveryState,
    ui: FlashPairingCoordinator.PairingUi?,
    ready: Boolean,
    localFriendlyName: String,
    localDeviceId: String,
    liveSessions: Int,
    scan: NearbyNetworkScan = NearbyNetworkScan.Idle,
    isOrgPeer: (String) -> Boolean = { false },
    orgName: String? = null,
    localAddressLabel: String? = null,
    localAddresses: List<String> = emptyList(),
    failureReason: String? = null,
    activeSessionPeerIds: Set<String> = emptySet(),
    peerFingerprint: (String) -> String? = { null },
    peerNameResolver: (String) -> String? = { null },
): NearbyUiState {
    val trustedIds = trusted.mapTo(HashSet()) { it.id }
    // Every discovered peer as a row, BEFORE the trusted filter — the join in `withDeviceKinds`
    // below looks a trusted peer up here, and a trusted peer is deliberately excluded from `peers`.
    val discoveredRows = discovered.map { ep ->
        val peerId = ep.deviceId.value
        val isColleague = isOrgPeer(peerId)
        NearbyPeerUi(
            id = peerId,
            name = ep.friendlyName,
            transport = ep.transportType.toDesktopTransport(),
            isTrusted = false,
            deviceKind = ep.deviceKind,
            isColleague = isColleague,
            orgName = if (isColleague) orgName else null,
        )
    }
    val untrustedPeers = PeerNameDisambiguator.disambiguate(
        items = discoveredRows.filter { it.id !in trustedIds },
        deviceIdOf = { it.id },
        nameOf = { it.name },
        fingerprintOf = { peerFingerprint(it.id) },
        applyName = { row, disambiguated -> row.copy(name = disambiguated) },
    )
    return NearbyUiState(
        identity = NearbyIdentityUi(
            displayName = localFriendlyName,
            deviceIdShort = localDeviceId.take(8).ifBlank { "00000000" },
            port = discoveryState.advertisedPort,
            localAddressLabel = localAddressLabel,
            localAddresses = localAddresses,
        ),
        isScanning = discoveryState.isDiscovering,
        radiosAvailable = !ready || localAddresses.isNotEmpty() || !localAddressLabel.isNullOrBlank() ||
            discovered.isNotEmpty() || liveSessions > 0,
        isLoading = !ready,
        peers = untrustedPeers,
        trustedPeers = FlashNearbyMath.withDeviceKinds(
            trusted = PeerNameDisambiguator.disambiguate(
                items = trusted.map {
                    NearbyTrustedPeerUi(
                        id = it.id,
                        name = peerNameResolver(it.id) ?: it.name,
                        verified = it.verified,
                    )
                },
                deviceIdOf = { it.id },
                nameOf = { it.name },
                fingerprintOf = { peerFingerprint(it.id) },
                applyName = { row, disambiguated -> row.copy(name = disambiguated) },
            ),
            discovered = discoveredRows,
            activeSessionPeerIds = activeSessionPeerIds,
        ),
        pairingRequest = ui?.let { u ->
            val resolvedTransport = (
                u.peerDeviceId?.let { pid -> discoveredRows.firstOrNull { it.id == pid } }
                    ?: discoveredRows.firstOrNull { it.name == u.peerName }
                )?.transport
                ?: FlashNetworkTransport.Unknown
            FlashPairingRequestUi(
                peerName = u.peerName,
                peerInitials = u.peerName.trim().split(" ")
                    .filter { it.isNotBlank() }
                    .take(2)
                    .joinToString("") { it.first().uppercase() }
                    .ifBlank { "?" },
                numericCode = u.numericCode,
                transport = resolvedTransport,
                expiresInSeconds = u.secondsLeft,
                failureReason = failureReason,
                peerDeviceId = u.peerDeviceId,
            )
        },
        pairingPhase = pairingPhaseOf(ui?.phase),
        pairingSecondsLeft = ui?.secondsLeft ?: 0,
        scan = scan,
        discoveryQuiet = FlashNearbyMath.discoveryQuiet(
            pairedPeers = trusted.size,
            discoveredPeers = discovered.size,
            liveSessions = liveSessions,
            isDiscovering = discoveryState.isDiscovering,
        ),
    )
}

/**
 * The sweep's state as the Nearby page shows it (DR3). Twin of `SweepState.toNearbyScan` in the Android host
 * (`MainActivity`), kept identical on purpose: `ui:chat` cannot see `core:network`, and a display rule that
 * differed per host would be a bug. An automatic sweep is shown while it runs (the action must not start a
 * second one) but its outcome is not, because the user did not ask for it.
 */
internal fun SweepState.toNearbyScan(): NearbyNetworkScan = when (this) {
    SweepState.Idle -> NearbyNetworkScan.Idle
    is SweepState.Scanning -> NearbyNetworkScan.Running(if (total == 0) 0 else scanned * 100 / total)
    is SweepState.Finished ->
        if (automatic) NearbyNetworkScan.Idle else NearbyNetworkScan.Done(answered, narrowed)
    is SweepState.Refused -> NearbyNetworkScan.Unavailable(
        when (refusal) {
            SweepRefusal.NO_LAN -> NearbyScanBlock.NO_NETWORK
            // TOO_LARGE is only ever an automatic refusal, which is never shown; a manual sweep narrows instead.
            SweepRefusal.NOT_PRIVATE, SweepRefusal.TOO_LARGE -> NearbyScanBlock.NOT_LOCAL
            SweepRefusal.TOO_SMALL -> NearbyScanBlock.TOO_SMALL
            SweepRefusal.RATE_LIMITED -> NearbyScanBlock.TOO_SOON
        },
    )
}

internal const val EMPTY_FOLDER_SHARE_MESSAGE = "That folder doesn't contain any files to send."

/** D2: shown when a dropped folder held more files than one drop sends. */
internal fun folderTruncatedMessage(): String =
    "Only the first ${DroppedFiles.MAX_FILES} files were added. Send the rest in a second drop."

internal fun visibleChatTargetForDrop(
    destination: FlashDestination,
    navConversationId: String?,
    selectedChatConversationId: String?,
    twoPane: Boolean,
): String? = when (destination) {
    FlashDestination.Conversation -> navConversationId?.takeIf { it.isNotBlank() }
    FlashDestination.ChatList -> if (twoPane) selectedChatConversationId?.takeIf { it.isNotBlank() } else null
    else -> null
}

internal fun canDeliverDesktopShareDirectly(
    recipient: FlashShareRecipientUi,
    trustedPeerIds: Set<String>,
): Boolean = recipient.isGroup || recipient.id in trustedPeerIds

internal fun resolveSelectedNearbyPeer(
    peerId: String?,
    nearby: NearbyUiState,
    discovered: List<FlashDiscoveredEndpoint>,
    orgName: String? = null,
    isOrgPeer: (String) -> Boolean = { false },
    activeSessions: Map<FlashDeviceId, FlashSession> = emptyMap(),
): NearbyPeerUi? {
    val targetId = peerId?.takeIf { it.isNotBlank() } ?: return null
    nearby.peers.firstOrNull { it.id == targetId }?.let { return it }
    val trusted = nearby.trustedPeers.firstOrNull { it.id == targetId } ?: return null
    val endpoint = discovered.firstOrNull { it.deviceId.value == targetId }
    val session = activeSessions[FlashDeviceId(targetId)]
    val isAvailableNearby = endpoint != null
    val isOnline = isAvailableNearby || session != null || trusted.isOnline
    val isColleague = isOrgPeer(targetId)
    return NearbyPeerUi(
        id = trusted.id,
        name = trusted.name,
        transport = endpoint?.transportType?.toDesktopTransport()
            ?: session?.transportType?.toDesktopTransport()
            ?: FlashNetworkTransport.Unknown,
        isTrusted = true,
        deviceKind = endpoint?.deviceKind ?: trusted.deviceKind,
        isColleague = isColleague,
        orgName = if (isColleague) orgName else null,
        isAvailableNearby = isAvailableNearby,
        isOnline = isOnline,
    )
}

internal fun resolveSelectedTransferItem(
    transferId: String?,
    transfersUi: TransfersUiState,
): FlashTransferItemUi? {
    val id = transferId?.takeIf { it.isNotBlank() } ?: return null
    return transfersUi.offers.firstOrNull { it.id == id }
        ?: transfersUi.active.firstOrNull { it.id == id }
        ?: transfersUi.failed.firstOrNull { it.id == id }
        ?: transfersUi.history.firstOrNull { it.id == id }
}

internal fun resolveDesktopPairingRetryTarget(
    peerDeviceId: String?,
    peerName: String,
    lastPairingPeer: Pair<String, String>?,
    discoveredEndpoints: List<FlashDiscoveredEndpoint>,
    trustedPeers: List<FlashTrustedPeer>,
): Pair<String, String>? {
    val cleanId = peerDeviceId?.takeIf { it.isNotBlank() }
    if (cleanId != null) {
        val resolvedName = lastPairingPeer?.takeIf { it.first == cleanId }?.second
            ?: discoveredEndpoints.firstOrNull { it.deviceId.value == cleanId }?.friendlyName
            ?: trustedPeers.firstOrNull { it.id == cleanId }?.name
            ?: peerName
        return cleanId to resolvedName
    }
    return lastPairingPeer?.takeIf { it.second == peerName }
        ?: discoveredEndpoints.firstOrNull { it.friendlyName == peerName }
            ?.let { it.deviceId.value to it.friendlyName }
        ?: trustedPeers.firstOrNull { it.name == peerName }
            ?.let { it.id to it.name }
}

internal fun mergeDesktopSharePayload(
    existing: FlashSharePayloadUi?,
    incomingItems: List<FlashShareItemUi>,
): FlashSharePayloadUi = FlashSharePayloadUi(
    items = ((existing?.items ?: emptyList()) + incomingItems).distinctBy { it.uri },
    text = existing?.text,
)

internal fun selectDesktopShellTab(
    destination: FlashDestination,
    nav: FlashNavigationState,
    twoPane: Boolean,
    selectedChatConversationId: String?,
    onCloseConversation: () -> Unit,
    onClearSelections: () -> Unit,
    onHubReselect: () -> Unit = {},
) {
    if (destination == FlashDestination.ChatList) {
        if (twoPane && nav.shellTab == FlashDestination.Hub) {
            nav.selectChatsTab(nav.current.conversationId ?: selectedChatConversationId)
        } else if (nav.current.destination == FlashDestination.Conversation) {
            onCloseConversation()
            onClearSelections()
            nav.selectTab(FlashDestination.ChatList)
        } else {
            onClearSelections()
            nav.selectTab(FlashDestination.ChatList)
        }
    } else {
        if (destination == FlashDestination.Hub && nav.shellTab == FlashDestination.Hub) {
            onHubReselect()
        } else if (destination != FlashDestination.Hub || !twoPane || nav.shellTab != FlashDestination.ChatList) {
            onClearSelections()
        }
        if (destination == FlashDestination.Transfers) {
            nav.openTransfers()
        } else {
            nav.selectTab(destination)
        }
    }
}

internal enum class DesktopEscapeAction {
    DismissEndedCall,
    ConsumeInCall,
    CloseRadioGateway,
    SettingsBack,
    StopPtt,
    CloseSearch,
    ClearTransferDetail,
    PopTransfersBack,
    ClearNearbyDetail,
    CloseConversation,
    None,
}

internal fun resolveDesktopEscapeAction(
    pttActive: Boolean,
    isSearching: Boolean,
    destination: FlashDestination,
    hubEnrolled: Boolean,
    stackSize: Int,
    twoPane: Boolean,
    selectedChatConversationId: String?,
    hasSelectedTransferItem: Boolean,
    hasSelectedNearbyPeer: Boolean,
    hasEndedCallOverlay: Boolean = false,
    hasActiveCallOverlay: Boolean = false,
    showRadioGateway: Boolean = false,
    settingsCanGoBack: Boolean = false,
): DesktopEscapeAction = when {
    hasEndedCallOverlay -> DesktopEscapeAction.DismissEndedCall
    hasActiveCallOverlay -> DesktopEscapeAction.ConsumeInCall
    pttActive -> DesktopEscapeAction.StopPtt
    isSearching -> DesktopEscapeAction.CloseSearch
    destination == FlashDestination.Settings && showRadioGateway ->
        DesktopEscapeAction.CloseRadioGateway
    destination == FlashDestination.Settings && settingsCanGoBack ->
        DesktopEscapeAction.SettingsBack
    destination == FlashDestination.Transfers && hasSelectedTransferItem ->
        DesktopEscapeAction.ClearTransferDetail
    destination == FlashDestination.Transfers && hubEnrolled && stackSize > 1 ->
        DesktopEscapeAction.PopTransfersBack
    destination == FlashDestination.NearbyDevices && hasSelectedNearbyPeer ->
        DesktopEscapeAction.ClearNearbyDetail
    destination == FlashDestination.Conversation ||
        (twoPane && destination == FlashDestination.ChatList && !selectedChatConversationId.isNullOrBlank()) ->
        DesktopEscapeAction.CloseConversation
    else -> DesktopEscapeAction.None
}

internal sealed interface DesktopShortcutAction {
    data object OpenSearch : DesktopShortcutAction
    /** C1: Ctrl+Plus / Ctrl+Minus / Ctrl+0 step the interface size. */
    data object InterfaceLarger : DesktopShortcutAction
    data object InterfaceSmaller : DesktopShortcutAction
    data object InterfaceReset : DesktopShortcutAction
    data class SelectTab(val destination: FlashDestination) : DesktopShortcutAction
    data object OpenTransfers : DesktopShortcutAction
    data object TogglePtt : DesktopShortcutAction
}

internal fun resolveDesktopShortcut(
    key: Key,
    shiftPressed: Boolean,
    hubEnrolled: Boolean,
    hasActiveCall: Boolean = false,
    hasPendingShare: Boolean = false,
): DesktopShortcutAction? {
    // C1: zoom works even during a call or a pending share (it only changes the layout scale).
    // Ctrl+Shift+= is Ctrl+Plus on US/UK layouts; none of these are text-editing commands.
    when (key) {
        Key.Equals, Key.Plus, Key.NumPadAdd -> return DesktopShortcutAction.InterfaceLarger
        Key.Minus, Key.NumPadSubtract -> return DesktopShortcutAction.InterfaceSmaller
        Key.Zero, Key.NumPad0 -> if (!shiftPressed) return DesktopShortcutAction.InterfaceReset
        else -> Unit
    }
    if (hasActiveCall || hasPendingShare) return null
    val tabs = FlashShellTabs.of(hubEnrolled)
    return when {
        key == Key.F && !shiftPressed -> DesktopShortcutAction.OpenSearch
        key == Key.T && shiftPressed -> DesktopShortcutAction.TogglePtt
        key == Key.T && !shiftPressed -> DesktopShortcutAction.OpenTransfers
        (key == Key.One || key == Key.NumPad1) && !shiftPressed ->
            tabs.getOrNull(0)?.let { DesktopShortcutAction.SelectTab(it.destination) }
        (key == Key.Two || key == Key.NumPad2) && !shiftPressed ->
            tabs.getOrNull(1)?.let { DesktopShortcutAction.SelectTab(it.destination) }
        (key == Key.Three || key == Key.NumPad3) && !shiftPressed ->
            tabs.getOrNull(2)?.let { DesktopShortcutAction.SelectTab(it.destination) }
        (key == Key.Four || key == Key.NumPad4) && !shiftPressed ->
            tabs.getOrNull(3)?.let { DesktopShortcutAction.SelectTab(it.destination) }
        (key == Key.Five || key == Key.NumPad5) && !shiftPressed ->
            DesktopShortcutAction.OpenTransfers
        key == Key.Comma && !shiftPressed ->
            DesktopShortcutAction.SelectTab(FlashDestination.Settings)
        else -> null
    }
}

private fun desktopTabBesideConversation(destination: FlashDestination): Boolean =
    destination == FlashDestination.ChatList || destination == FlashDestination.Hub

internal fun isFullWidthDesktopDestination(destination: FlashDestination): Boolean =
    destination == FlashDestination.Settings

private class DesktopChatSearchController {
    var isSearching by mutableStateOf(false)
    var searchQuery by mutableStateOf("")
    var searchScope by mutableStateOf(FlashSearchScope.All)

    fun reset() {
        isSearching = false
        searchQuery = ""
        searchScope = FlashSearchScope.All
    }
}

private class ActiveConversationHeaderRef {
    var title: String = ""
    var isGroup: Boolean = false
}

private class CallOverlayKeyRef {
    var ringingCall: com.transfer.flash.core.calling.model.FlashCallUiState? = null
}

private data class DesktopListPaneArgs(
    val navCurrent: FlashBackStackState,
    val hubEnrolled: Boolean,
    val stackSize: Int,
    val conversationOpenedFromHub: Boolean,
    val twoPane: Boolean,
    val ready: Boolean,
    val startError: Throwable?,
    val chatRepository: com.transfer.flash.core.messaging.FlashChatRepository,
    val themeMode: FlashThemeMode,
    val enterpriseCredentials: com.transfer.flash.core.security.enterprise.EnrollmentCredentials?,
    val selectedChatConversationId: String?,
    val showRadioGateway: Boolean,
    val hubReselectTick: Int,
    val tabBottomInset: androidx.compose.ui.unit.Dp,
    // Everything below is recomputed when the engine becomes ready. The retained list pane is a `remember`ed
    // `movableContentOf` with no keys, so a value it closed over would stay at its first, pre-ready composition
    // for the life of the window (ERROR-1131: Nearby read a null pairing coordinator, so no pairing request and
    // no trusted peers ever reached it). Pass such values through these args, never by capture.
    val pairing: com.transfer.flash.core.security.pairing.FlashPairingCoordinator?,
    val calls: com.transfer.flash.core.calling.FlashCalling?,
    val hubCall: (String, String) -> Unit,
    val hubStatusFlow: kotlinx.coroutines.flow.StateFlow<com.transfer.flash.core.enterprise.HubStatus?>,
    val transfersSource: kotlinx.coroutines.flow.StateFlow<List<FlashTransfer>>,
    val pacedTransfers: Flow<List<FlashTransfer>>,
    val transfersReady: Boolean,
    val osReduceMotion: Boolean,
    val orgController: com.transfer.flash.ui.orgs.FlashOrgOnboardingController?,
)

private data class DesktopConversationPaneArgs(
    val engine: DesktopEngine,
    val ready: Boolean,
    val chatRepository: com.transfer.flash.core.messaging.FlashChatRepository,
    val calls: com.transfer.flash.core.calling.FlashCalling?,
    val pairing: com.transfer.flash.core.security.pairing.FlashPairingCoordinator?,
    val conversationId: String?,
    val targetMessageId: String?,
    val targetNonce: Int,
    val enterpriseCredentials: com.transfer.flash.core.security.enterprise.EnrollmentCredentials?,
    val snackbarHostState: SnackbarHostState,
    val scope: kotlinx.coroutines.CoroutineScope,
    val activeHeaderRef: ActiveConversationHeaderRef,
    val onBack: () -> Unit,
    val onAttachmentClick: () -> Unit,
    val onStartCall: (peerId: String, title: String, isGroup: Boolean, memberIds: List<String>) -> Unit,
    val onStartVideoCall: (peerId: String, title: String, isGroup: Boolean, memberIds: List<String>) -> Unit,
    val onSendFileToPeer: (
        peerId: String,
        peerName: String,
        isGroup: Boolean,
        uri: String,
        displayName: String,
        size: Long,
        mimeType: String,
        voiceDurationMs: Long,
        voiceAmplitudes: List<Int>,
    ) -> Unit,
    val onForwardToChats: (List<FlashShareRecipientUi>, FlashSharePayloadUi) -> Unit,
    val onStartPeerPairing: (peerId: String, peerName: String) -> Unit,
    val onSelectConversation: (String) -> Unit,
    val onOpenGroupJoinInvite: (String) -> Unit,
    val onFindDevicesClick: () -> Unit,
)

@Composable
private fun DesktopActivationInviteEffect(
    ready: Boolean,
    snackbarHostState: SnackbarHostState,
    onGroupInvite: (String) -> Unit,
    onEnrollInvite: (String) -> Unit,
) {
    val activationInvite by SingleInstanceController.invites.collectAsState()
    val activationInviteError by SingleInstanceController.inviteErrors.collectAsState()
    LaunchedEffect(activationInviteError) {
        val err = activationInviteError ?: return@LaunchedEffect
        SingleInstanceController.consumeInviteError(err)
        snackbarHostState.showSnackbar(err, duration = SnackbarDuration.Long)
    }
    LaunchedEffect(ready, activationInvite) {
        val invite = activationInvite ?: return@LaunchedEffect
        if (!ready) return@LaunchedEffect
        if (isDesktopGroupInviteLink(invite)) {
            onGroupInvite(invite)
        } else {
            onEnrollInvite(invite)
        }
        SingleInstanceController.consumeInvite(invite)
    }
}

@Composable
private fun DesktopPendingHubRouteEffect(
    pendingHubRoute: MutableStateFlow<String?>,
    ready: Boolean,
    enrolled: Boolean,
    nav: FlashNavigationState,
    snackbarHostState: SnackbarHostState,
) {
    val hubRoute by pendingHubRoute.collectAsState()
    LaunchedEffect(hubRoute, ready, enrolled) {
        if (hubRoute == null) return@LaunchedEffect
        when (com.transfer.flash.ui.hub.FlashHubMath.routeDecision(hubRoute, enrolmentKnown = ready, enrolled = enrolled)) {
            com.transfer.flash.ui.hub.FlashHubMath.RouteDecision.Wait -> Unit
            com.transfer.flash.ui.hub.FlashHubMath.RouteDecision.Drop -> pendingHubRoute.value = null
            is com.transfer.flash.ui.hub.FlashHubMath.RouteDecision.OpenHub -> {
                nav.updateHubEnrolled(true)
                nav.selectTab(FlashDestination.Hub)
            }
            com.transfer.flash.ui.hub.FlashHubMath.RouteDecision.NotEnrolled -> {
                nav.selectTab(FlashDestination.ChatList)
                pendingHubRoute.value = null
                snackbarHostState.showSnackbar(com.transfer.flash.ui.hub.FlashHubCopy.ROUTE_NOT_ENROLLED, duration = SnackbarDuration.Short)
            }
        }
    }
}

@Composable
private fun DesktopPairingSideEffects(
    pairing: FlashPairingCoordinator?,
    snackbarHostState: SnackbarHostState,
    onFailureMessage: (String?) -> Unit,
) {
    LaunchedEffect(pairing, snackbarHostState) {
        pairing?.messages?.collectLatest { message ->
            FlashLog.i(TAG_PAIRING, message)
            if (message.startsWith("The other device is running") ||
                message.startsWith("Pairing stopped:") ||
                message.startsWith("Too many pairing attempts")
            ) {
                onFailureMessage(message)
            }
            snackbarHostState.showSnackbar(message = message, duration = SnackbarDuration.Short)
        }
    }
    LaunchedEffect(pairing) {
        pairing?.pairing?.collect { ui ->
            FlashLog.i(
                "PAIRING",
                "[shell] engine pairing state: phase=${ui?.phase} code=${ui?.numericCode} " +
                    "secondsLeft=${ui?.secondsLeft}",
            )
            if (pairingPhaseOf(ui?.phase) != FlashPairingPhase.Failed) {
                onFailureMessage(null)
            }
        }
    }
}

@Composable
private fun DesktopSharePairingEffect(
    pairing: FlashPairingCoordinator?,
    pendingRecipient: Pair<String, String>?,
    onPaired: (targetDeviceId: String, targetDeviceName: String) -> Unit,
) {
    val pairingUi by remember(pairing) {
        pairing?.pairing ?: MutableStateFlow<FlashPairingCoordinator.PairingUi?>(null)
    }.collectAsState()
    val trustedPeers by remember(pairing) {
        pairing?.trustedPeers ?: MutableStateFlow<List<FlashTrustedPeer>>(emptyList())
    }.collectAsState()
    val pairingPhase = pairingPhaseOf(pairingUi?.phase)
    LaunchedEffect(pendingRecipient, pairingPhase, trustedPeers) {
        val target = pendingRecipient ?: return@LaunchedEffect
        val (targetDeviceId, targetDeviceName) = target
        val isNowTrusted = trustedPeers.any { it.id == targetDeviceId }
        val isPairedPhase = pairingPhase == FlashPairingPhase.Paired
        if (isNowTrusted || isPairedPhase) {
            onPaired(targetDeviceId, targetDeviceName)
        }
    }
}

@Composable
private fun DesktopSideBarSlot(
    engine: DesktopEngine,
    chatRepository: com.transfer.flash.core.messaging.FlashChatRepository,
    ptt: com.transfer.flash.core.ptt.FlashPtt?,
    hubEnrolled: Boolean,
    selectedTab: FlashDestination,
    onTabSelected: (FlashDestination) -> Unit,
    onProfileClick: () -> Unit,
    onPttToggle: () -> Unit,
) {
    val totalUnreadCount by remember(chatRepository) {
        chatRepository.chatListState
            .map { state -> state.items.sumOf { it.unreadCount } }
            .distinctUntilChanged()
    }.collectAsState(initial = 0)
    val hubUnread by remember(chatRepository) {
        chatRepository.hubUnreadAnnouncementCount
    }.collectAsState(initial = 0)
    val localFriendlyName by engine.localFriendlyNameState.collectAsState()
    val pttActive by remember(ptt) {
        (ptt?.state ?: MutableStateFlow<PttFloorState>(PttFloorState.Idle))
            .map { it !is PttFloorState.Idle }
            .distinctUntilChanged()
    }.collectAsState(initial = false)

    DesktopSideBar(
        tabs = desktopSideTabs(hubEnrolled),
        hubBadge = hubUnread,
        selectedTab = selectedTab,
        onTabSelected = onTabSelected,
        unreadCount = totalUnreadCount,
        localDisplayName = localFriendlyName,
        onProfileClick = onProfileClick,
        footer = { DesktopPttButton(active = pttActive, onClick = onPttToggle) },
    )
}

@Composable
private fun DesktopCompactBottomBarSlot(
    chatRepository: com.transfer.flash.core.messaging.FlashChatRepository,
    ptt: com.transfer.flash.core.ptt.FlashPtt?,
    nav: FlashNavigationState,
    tabBottomInset: androidx.compose.ui.unit.Dp,
    chatListScroll: androidx.compose.foundation.lazy.LazyListState,
    transfersScroll: androidx.compose.foundation.lazy.LazyListState,
    nearbyScroll: androidx.compose.foundation.lazy.LazyListState,
    settingsScroll: androidx.compose.foundation.lazy.LazyListState,
    settingsNav: com.transfer.flash.ui.settings.FlashSettingsNavigation,
    scope: kotlinx.coroutines.CoroutineScope,
    onTabSelected: (FlashDestination) -> Unit,
    onHubReselect: () -> Unit,
    onPttToggle: () -> Unit,
    modifier: Modifier = Modifier,
    pttModifier: Modifier = Modifier,
) {
    val hubUnread by remember(chatRepository) {
        chatRepository.hubUnreadAnnouncementCount
    }.collectAsState(initial = 0)
    val pttActive by remember(ptt) {
        (ptt?.state ?: MutableStateFlow<PttFloorState>(PttFloorState.Idle))
            .map { it !is PttFloorState.Idle }
            .distinctUntilChanged()
    }.collectAsState(initial = false)

    Box(modifier) {
        FlashBottomNav(
            items = desktopBottomTabs(nav.hubEnrolled, hubUnread),
            selectedTab = nav.shellTab,
            onTabSelected = onTabSelected,
            onTabReselected = { destination ->
                if (!FlashNavigationMath.isTabRoot(nav.current.destination, nav.hubEnrolled)) {
                    nav.selectTab(destination)
                    return@FlashBottomNav
                }
                if (destination == FlashDestination.Hub) {
                    onHubReselect()
                    return@FlashBottomNav
                }
                if (destination == FlashDestination.Settings && settingsNav.page != null) {
                    settingsNav.open(null)
                    return@FlashBottomNav
                }
                val listState = when (destination) {
                    FlashDestination.ChatList -> chatListScroll
                    FlashDestination.Transfers -> transfersScroll
                    FlashDestination.NearbyDevices -> nearbyScroll
                    FlashDestination.Settings -> settingsScroll
                    else -> null
                }
                listState?.let { state ->
                    scope.launch { state.animateScrollToItem(0) }
                }
            },
        )
    }
    DesktopPttButton(
        active = pttActive,
        onClick = onPttToggle,
        modifier = pttModifier,
    )
}

@Composable
private fun DesktopHubDestinationScope(
    isActive: Boolean,
    hubStatusFlow: kotlinx.coroutines.flow.StateFlow<com.transfer.flash.core.enterprise.HubStatus?>,
    pendingHubRoute: MutableStateFlow<String?>,
    content: @Composable (hubStatus: com.transfer.flash.core.enterprise.HubStatus?, hubRoute: String?) -> Unit,
) {
    val hubStatus by remember(hubStatusFlow, isActive) {
        if (isActive) hubStatusFlow else flowOf(hubStatusFlow.value)
    }.collectAsState(initial = hubStatusFlow.value)
    val hubRoute by remember(pendingHubRoute, isActive) {
        if (isActive) pendingHubRoute else flowOf(pendingHubRoute.value)
    }.collectAsState(initial = pendingHubRoute.value)
    content(hubStatus, hubRoute)
}

@Composable
private fun DesktopChatListPane(
    engine: DesktopEngine,
    ready: Boolean,
    isActive: Boolean,
    startError: Throwable?,
    chatRepository: com.transfer.flash.core.messaging.FlashChatRepository,
    transfersSource: kotlinx.coroutines.flow.StateFlow<List<FlashTransfer>>,
    hubEnrolled: Boolean,
    activeConversationId: String?,
    searchController: DesktopChatSearchController,
    chatListScroll: androidx.compose.foundation.lazy.LazyListState,
    tabBottomInset: androidx.compose.ui.unit.Dp,
    scope: kotlinx.coroutines.CoroutineScope,
    snackbarHostState: androidx.compose.material3.SnackbarHostState,
    onOpenConversation: (String) -> Unit,
    onOpenSearchHit: (String, String) -> Unit,
    orgController: com.transfer.flash.ui.orgs.FlashOrgOnboardingController?,
    onOpenOrgRequest: () -> Unit,
    onSelectNearbyTab: () -> Unit,
    onOpenTransfers: () -> Unit,
    onOpenCreateGroup: () -> Unit,
    onOpenJoinGroup: () -> Unit,
    onCloseDeletedConversations: (Set<String>) -> Unit,
    onQuitApp: () -> Unit,
) {
    // E1: a chat database that did not open is shown as such, never as an empty list.
    val chatsUnavailable by engine.chatsUnavailable.collectAsState()
    val chatListState by remember(chatRepository, isActive) {
        if (isActive) chatRepository.chatListState else flowOf(chatRepository.chatListState.value)
    }.collectAsState(initial = chatRepository.chatListState.value)
    // UI-080: the slim banner for a waiting join request, and the 20 s poll while this tab shows it.
    val orgRequest = com.transfer.flash.ui.orgs.rememberFlashOrgSettings(orgController, hubEnrolled)?.card
        ?.takeIf { it.kind == com.transfer.flash.ui.orgs.FlashOrgCardUi.Kind.WAITING }
    DesktopOrgCardVisibility(engine, "chats", isActive && orgRequest != null)
    // Task 7c: the user's chat folders, decoded by the shared codec. Gated on `isActive` like the
    // other list flows so an inactive retained tab keeps a single emission.
    val folderLayout by remember(engine, isActive) {
        if (isActive) engine.settings.map { it.folderLayout }.distinctUntilChanged()
        else flowOf(engine.settings.value.folderLayout)
    }.collectAsState(initial = engine.settings.value.folderLayout)
    val storedChatDensity by remember(engine, isActive) {
        if (isActive) engine.settings.map { it.chatListDensity }.distinctUntilChanged()
        else flowOf(engine.settings.value.chatListDensity)
    }.collectAsState(initial = engine.settings.value.chatListDensity)
    val chatFoldersText by remember(engine, isActive) {
        if (isActive) {
            engine.settings.map { it.chatFolders }.distinctUntilChanged()
        } else {
            flowOf(engine.settings.value.chatFolders)
        }
    }.collectAsState(initial = engine.settings.value.chatFolders)
    val chatFolders = remember(chatFoldersText) { FlashChatFolderCodec.decode(chatFoldersText) }
    var selectedChatFolderId by rememberSaveable { mutableStateOf<String?>(null) }
    val recentSearchesFlow = remember(chatRepository, isActive) {
        if (isActive) chatRepository.observeRecentSearches(8) else flowOf(emptyList())
    }
    val recentSearches by recentSearchesFlow.collectAsState(initial = emptyList())
    val hubPendingJoins by remember(chatRepository, isActive) {
        if (isActive) chatRepository.pendingEnterpriseJoins else flowOf(chatRepository.pendingEnterpriseJoins.value)
    }.collectAsState(initial = chatRepository.pendingEnterpriseJoins.value)
    val transfersActiveCount by remember(transfersSource, hubEnrolled, isActive) {
        if (hubEnrolled && isActive) {
            transfersSource
                .map { list -> list.count { com.transfer.flash.ui.chat.FlashChatListTopBarMath.countsAsActive(it.state) } }
                .distinctUntilChanged()
        } else {
            flowOf(
                if (hubEnrolled) {
                    transfersSource.value.count { com.transfer.flash.ui.chat.FlashChatListTopBarMath.countsAsActive(it.state) }
                } else 0,
            )
        }
    }.collectAsState(
        initial = if (hubEnrolled) {
            transfersSource.value.count { com.transfer.flash.ui.chat.FlashChatListTopBarMath.countsAsActive(it.state) }
        } else 0,
    )

    var messageBodyMatches by remember { mutableStateOf<Set<String>>(emptySet()) }
    var colleagueMatchIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var searchResults by remember { mutableStateOf(FlashChatSearchResultsUi.Empty) }
    LaunchedEffect(chatRepository, searchController.searchQuery, searchController.isSearching) {
        val q = searchController.searchQuery.trim()
        if (!searchController.isSearching || q.isEmpty()) {
            messageBodyMatches = emptySet()
            searchResults = FlashChatSearchResultsUi.Empty
            colleagueMatchIds = emptySet()
            return@LaunchedEffect
        }
        delay(200)
        val structured = chatRepository.searchChats(q)
        searchResults = structured
        messageBodyMatches = structured.conversationIds
        colleagueMatchIds = chatRepository.searchColleagues(q)
    }

    FlashChatListScreen(
        state = chatListState,
        folderRail = FlashFolderLayout.stored(folderLayout).usesRail(
            com.transfer.flash.ui.adaptive.rememberFlashAdaptiveWindowWidthDp(),
        ),
        chatDensity = FlashChatDensity.resolve(storedChatDensity, true, 0f, FlashTheme.ultraLowUi),
        activeConversationId = activeConversationId,
        onConversationClick = onOpenConversation,
        onSearchClick = { searchController.isSearching = true },
        onFindDevicesClick = onSelectNearbyTab,
        onLanClick = onSelectNearbyTab,
        onNewChatClick = onSelectNearbyTab,
        isSearching = searchController.isSearching,
        searchQuery = searchController.searchQuery,
        onSearchQueryChanged = { searchController.searchQuery = it },
        onCloseSearch = { searchController.reset() },
        messageBodyMatches = messageBodyMatches,
        colleagueMatchIds = colleagueMatchIds,
        searchResults = searchResults,
        searchScope = searchController.searchScope,
        onSearchScopeChanged = { searchController.searchScope = it },
        onSearchMessageClick = onOpenSearchHit,
        onSearchFileClick = onOpenSearchHit,
        onSearchSubmit = {
            val q = searchController.searchQuery.trim()
            if (q.isNotEmpty()) scope.launch { chatRepository.recordRecentSearch(q) }
        },
        recentSearches = recentSearches,
        onRecentSearchClick = { recent ->
            searchController.isSearching = true
            searchController.searchQuery = recent
            scope.launch { chatRepository.recordRecentSearch(recent) }
        },
        onClearRecentSearches = { scope.launch { chatRepository.clearRecentSearches() } },
        onConversationLongClick = chatRepository::enterListSelectionMode,
        onToggleSelection = chatRepository::toggleListSelection,
        onArchiveConversation = chatRepository::archiveConversation,
        onUnarchiveConversation = chatRepository::unarchiveConversation,
        onPinConversation = { id, pinned ->
            chatRepository.setConversationsPinned(setOf(id), pinned)
        },
        onMuteConversation = { id, muted ->
            chatRepository.setConversationsMuted(setOf(id), muted)
        },
        onMarkConversationRead = { id ->
            chatRepository.markConversationsRead(setOf(id))
        },
        onDeleteConversation = { id ->
            chatRepository.deleteConversations(setOf(id))
            engine.updateSettings { settings ->
                val raw = settings.chatWallpapers
                settings.copy(chatWallpapers = FlashChatWallpaperCodec.without(raw, setOf(id)))
            }
            onCloseDeletedConversations(setOf(id))
        },
        onCloseSelection = chatRepository::clearListSelection,
        onPinSelected = {
            val selectedItems = (chatListState.items + chatListState.archivedItems)
                .filter { it.id in chatListState.selectedIds }
            val nextPinned = selectedItems.isEmpty() || !selectedItems.all { it.isPinned }
            chatRepository.setConversationsPinned(chatListState.selectedIds, nextPinned)
        },
        onMuteSelected = {
            val selectedItems = (chatListState.items + chatListState.archivedItems)
                .filter { it.id in chatListState.selectedIds }
            val nextMuted = selectedItems.isEmpty() || !selectedItems.all { it.isMuted }
            chatRepository.setConversationsMuted(chatListState.selectedIds, nextMuted)
        },
        onMarkSelectedRead = {
            chatRepository.markConversationsRead(chatListState.selectedIds)
        },
        onArchiveSelected = {
            chatRepository.archiveConversations(chatListState.selectedIds)
        },
        onUnarchiveSelected = {
            chatRepository.unarchiveConversations(chatListState.selectedIds)
        },
        onDeleteSelected = {
            val deletedIds = chatListState.selectedIds
            chatRepository.deleteConversations(deletedIds)
            engine.updateSettings { settings ->
                val raw = settings.chatWallpapers
                settings.copy(chatWallpapers = FlashChatWallpaperCodec.without(raw, deletedIds))
            }
            onCloseDeletedConversations(deletedIds)
        },
        isLoading = (!ready || !chatListState.hasLoaded) && startError == null && chatsUnavailable == null,
        errorMessage = startError?.let { error ->
            error.message?.takeIf { it.isNotBlank() }
                ?: error::class.simpleName
                ?: "Unknown startup failure"
        } ?: chatsUnavailable,
        // E1: the chat database is opened once per run, so the honest recovery is a relaunch, not a no-op retry.
        onRetryLoad = if (startError == null && chatsUnavailable != null) onQuitApp else ({ engine.start() }),
        retryLoadLabel = if (startError == null && chatsUnavailable != null) "Quit Flash" else "Retry",
        onNewGroupClick = onOpenCreateGroup,
        onJoinWithLinkClick = onOpenJoinGroup,
        onBrowseOrgGroupsClick = null,
        onTransfersClick = if (hubEnrolled) onOpenTransfers else null,
        transfersActiveCount = transfersActiveCount,
        pendingApprovals = hubPendingJoins.entries.map { it.key to it.value },
        orgRequest = orgRequest,
        onOpenOrgRequest = if (orgRequest != null) onOpenOrgRequest else null,
        // Task 7c: folders are stored through the shared codec in the same properties file as the
        // rest of the desktop settings.
        folders = chatFolders,
        selectedFolderId = selectedChatFolderId,
        onSelectFolder = { folderId -> selectedChatFolderId = folderId },
        onFoldersChanged = { next ->
            // F7: never persist a silently truncated folder list.
            val encoded = FlashChatFolderCodec.encodeOrNull(next)
            if (encoded == null) {
                scope.launch {
                    snackbarHostState.showSnackbar(
                        "Too many chats in folders to save",
                        duration = SnackbarDuration.Short,
                    )
                }
            } else {
                engine.updateSettings { it.copy(chatFolders = encoded) }
            }
        },
        modifier = Modifier.fillMaxSize(),
        listState = chatListScroll,
        bottomInset = tabBottomInset,
    )
}

@Composable
private fun DesktopConversationPane(args: DesktopConversationPaneArgs) {
    val engine = args.engine
    val chatRepository = args.chatRepository
    val calls = args.calls
    val pairing = args.pairing
    val convId = args.conversationId
    val scope = args.scope

    val repositoryConversation by chatRepository.conversationState.collectAsState()
    val trustedPeersByCoordinator by remember(pairing) {
        pairing?.trustedPeers ?: MutableStateFlow<List<FlashTrustedPeer>>(emptyList())
    }.collectAsState()
    val fallbackEndpoints = remember { MutableStateFlow(emptyList<FlashDiscoveredEndpoint>()) }
    val discoveredEndpoints by (engine.discovery?.discoveredEndpoints ?: fallbackEndpoints).collectAsState()
    val fallbackActiveSessions = remember {
        MutableStateFlow(emptyMap<FlashDeviceId, FlashSession>())
    }
    val activeSessions by (engine.network?.activeSessions ?: fallbackActiveSessions).collectAsState()
    val ongoingGroupCalls by remember(calls) {
        calls?.ongoingGroupCalls ?: MutableStateFlow(emptyMap<String, com.transfer.flash.core.calling.model.OngoingGroupCallUi>())
    }.collectAsState()
    // Task 7b: one collector carries the whole chat appearance (wallpaper + per-conversation
    // accents), so the pane keeps the same number of collectors as before.
    val photoTier by remember(engine) {
        engine.settings.map { it.effectivePerformance() }.distinctUntilChanged()
    }.collectAsState(initial = engine.settings.value.effectivePerformance())
    val lookInbox by remember(engine) {
        engine.settings.map { it.lookInbox }.distinctUntilChanged()
    }.collectAsState(initial = engine.settings.value.lookInbox)
    val chatWallpapers by remember(engine) {
        engine.settings.map { it.chatWallpapers }.distinctUntilChanged()
    }.collectAsState(initial = engine.settings.value.chatWallpapers)
    val chatAppearance by remember(engine) {
        engine.settings
            .map { Triple(it.chatWallpaper, it.chatWallpaperCustom, it.chatAccents) }
            .distinctUntilChanged()
    }.collectAsState(
        initial = Triple(
            engine.settings.value.chatWallpaper,
            engine.settings.value.chatWallpaperCustom,
            engine.settings.value.chatAccents,
        ),
    )
    val hubGroupPolicy by engine.hubGroupPolicy.collectAsState()
    // The relay-only switch and the hub's ICE config must be observed here: reading
    // `engine.settings.value` inside the `remember` below made the call button stale until an
    // unrelated key changed, so toggling Settings never hid or revealed it.
    val paneCallsRelayOnly by remember(engine) {
        engine.settings.map { it.callsRelayOnly }.distinctUntilChanged()
    }.collectAsState(initial = engine.settings.value.callsRelayOnly)
    val emptyHubIceConfig = remember {
        kotlinx.coroutines.flow.MutableStateFlow<com.transfer.flash.core.hubprotocol.rest.HubIceConfigDto?>(null)
    }
    val paneHubIceConfig by (engine.enterpriseHub?.callIceConfig ?: emptyHubIceConfig).collectAsState()
    val recentChatItems by remember(chatRepository) {
        chatRepository.chatListState
            .map { it.items.take(5) }
            .distinctUntilChanged()
    }.collectAsState(initial = emptyList())

    val trustedConversationPeer = trustedPeersByCoordinator.firstOrNull { it.id == convId }
    val conversationIdIsTrusted = trustedConversationPeer != null
    val conversationIdIsVerified = trustedConversationPeer?.verified == true

    val conversationState = remember(
        repositoryConversation,
        convId,
        trustedPeersByCoordinator,
        discoveredEndpoints,
        ongoingGroupCalls,
        activeSessions,
        paneCallsRelayOnly,
        paneHubIceConfig,
    ) {
        val base = repositoryConversation
        if (convId == null) {
            base
        } else if (base.header.isGroup) {
            val ongoing = ongoingGroupCalls[convId]
            if (ongoing != null) {
                base.copy(
                    ongoingCall = com.transfer.flash.core.messaging.model.FlashActiveGroupCallBarUi(
                        callId = ongoing.callId,
                        callerName = ongoing.initiatorId,
                        video = ongoing.video,
                        participantCount = ongoing.participantCount,
                    ),
                )
            } else {
                base
            }
        } else {
            val isDirectPeerOnline = activeSessions.containsKey(FlashDeviceId(convId))
            val isEncrypted = base.header.isEncrypted || (engine.trust.getSessionKey(convId) != null)
            val isColleague = engine.isKnownColleague(convId) || engine.isOrgPeer(convId)
            val fallback = desktopConversationHeader(
                conversationId = convId,
                trusted = trustedPeersByCoordinator,
                discovered = discoveredEndpoints,
                isEncrypted = isEncrypted,
                presence = base.header.presence,
                transport = base.header.transport,
                hasActiveSession = isDirectPeerOnline,
                isColleague = isColleague,
                orgName = engine.enterpriseTrustStore.getCredentials()?.hubName,
            )
            val resolvedTitle = if (base.header.title.isNotBlank() && base.header.title != convId && base.header.title != "Select a conversation") {
                base.header.title
            } else {
                fallback?.title ?: base.header.title
            }
            val resolvedInitials = if (base.header.avatarInitials.isNotBlank() && base.header.avatarInitials != "—") {
                base.header.avatarInitials
            } else {
                fallback?.avatarInitials ?: base.header.avatarInitials
            }
            val resolvedPresence = when {
                base.header.presence == FlashPeerPresence.Typing -> FlashPeerPresence.Typing
                base.header.presence == FlashPeerPresence.Online -> FlashPeerPresence.Online
                isDirectPeerOnline -> FlashPeerPresence.Online
                base.header.presence == FlashPeerPresence.Connecting -> FlashPeerPresence.Connecting
                else -> fallback?.presence ?: base.header.presence
            }
            val resolvedTransport = if (isDirectPeerOnline && base.header.transport == FlashNetworkTransport.Unknown) {
                FlashNetworkTransport.Lan
            } else if (base.header.transport != FlashNetworkTransport.Unknown) {
                base.header.transport
            } else {
                fallback?.transport ?: base.header.transport
            }
            val isColleaguePeer = base.header.isColleague || (fallback?.isColleague == true)
            val isPeerRevoked = engine.trust.isRevoked(FlashDeviceId(convId))
            val offLanCallReady = engine.enterpriseHub?.let { hub ->
                val cfg = hub.validCallIceConfig()
                val relayOnly = paneCallsRelayOnly
                val caps = CallRouteCapabilities(
                    isDirectLanReachable = isDirectPeerOnline,
                    isHubConnected = hub.relay.state.value.canSend,
                    hubSupportsOffLanCalling = cfg?.offLanCallingSupported == true,
                    peerSupportsOffLanCalling = isColleaguePeer || convId in hub.hubOnlinePeerIds.value,
                    isPeerRevoked = isPeerRevoked,
                    mediaPolicy = parseCallMediaPathPolicy(cfg?.mediaPolicy),
                    iceServers = cfg?.iceServers.orEmpty()
                        .filter { it.urls.isNotEmpty() }
                        .map { CallIceServerSpec(it.urls, it.username, it.credential) },
                    userRelayOnly = relayOnly,
                )
                if (relayOnly) caps.resolveCallIce() is CallIceResolution.Ready
                else caps.evaluateOffLanEligibility() is OffLanCallEligibility.Supported
            } == true
            val canShowCallActions = !isPeerRevoked &&
                base.header.showCallActions &&
                (isDirectPeerOnline || (!isColleaguePeer && resolvedTransport != FlashNetworkTransport.Relay) || offLanCallReady)
            val header = base.header.copy(
                title = resolvedTitle,
                avatarInitials = resolvedInitials,
                avatarSeed = resolvedTitle,
                presence = resolvedPresence,
                transport = resolvedTransport,
                typingMemberNames = base.header.typingMemberNames,
                isEncrypted = isEncrypted,
                showCallActions = canShowCallActions,
                isColleague = isColleaguePeer,
                orgName = base.header.orgName ?: fallback?.orgName,
            )
            base.copy(header = header)
        }
    }

    SideEffect {
        args.activeHeaderRef.title = conversationState.header.title
        args.activeHeaderRef.isGroup = conversationState.header.isGroup
    }

    val trustedPeerRoster = remember(trustedPeersByCoordinator) {
        buildTrustedPeerRoster(trustedPeersByCoordinator)
    }
    val desktopPairedRecipients = remember(trustedPeersByCoordinator, discoveredEndpoints, activeSessions) {
        buildDesktopPairedRecipients(trustedPeersByCoordinator, discoveredEndpoints, activeSessions)
    }
    val desktopRecentChatRecipients = remember(recentChatItems) {
        buildDesktopRecentChatRecipients(recentChatItems)
    }
    val loadMoreHistory = remember(chatRepository, convId) {
        convId?.let { cid ->
            { chatRepository.loadMoreHistory(cid) }
        }
    }

    val sendByEnter by remember(engine) {
        engine.settings.map { it.sendByEnter }.distinctUntilChanged()
    }.collectAsState(initial = engine.settings.value.sendByEnter)
    val quickReactions by remember(engine) {
        engine.settings.map { it.quickReactions }.distinctUntilChanged()
    }.collectAsState(initial = engine.settings.value.quickReactions)
    val doubleTapReact by remember(engine) {
        engine.settings.map { it.doubleTapReact }.distinctUntilChanged()
    }.collectAsState(initial = engine.settings.value.doubleTapReact)
    val chatTextScale by remember(engine) {
        engine.settings.map { it.chatTextScale }.distinctUntilChanged()
    }.collectAsState(initial = engine.settings.value.chatTextScale)
    FlashConversationScreen(
        state = conversationState,
        chatWallpaper = chatAppearance.first,
        chatTextScale = chatTextScale,
        doubleTapReact = doubleTapReact,
        quickReactions = quickReactions,
        sendByEnter = sendByEnter,
        chatWallpaperCustom = chatAppearance.second,
        photoHost = com.transfer.flash.ui.chat.FlashPhotoHost(
            engine.wallpaperDirectory.path,
            photoTier == FlashPerformanceMode.LOW || photoTier == FlashPerformanceMode.ULTRA_LOW,
        ),
        lookControls = remember(convId, chatRepository, lookInbox, engine) {
            convId?.let { peer ->
                FlashLookControls(peer, chatRepository, lookInbox) { id, apply ->
                    engine.updateSettings { settings ->
                        if (!chatRepository.mayAcceptLook(peer)) return@updateSettings settings
                        val (answers, walls, accents) = FlashLookInbox.answer(
                            settings.lookInbox, settings.chatWallpapers, settings.chatAccents, peer, id, apply,
                        )
                        settings.copy(lookInbox = answers, chatWallpapers = walls, chatAccents = accents)
                    }
                }
            }
        },
        localWallpaper = remember(chatWallpapers, convId) {
            convId?.let { FlashChatWallpaperCodec.decode(chatWallpapers)[it] }
        },
        onLocalWallpaper = convId?.let { id ->
            { choice ->
                engine.updateSettings {
                    it.copy(chatWallpapers = FlashChatWallpaperCodec.with(it.chatWallpapers, id, choice))
                }
            }
        },
        onGlobalWallpaper = { choice ->
            engine.updateSettings { it.copy(chatWallpaper = choice.preset, chatWallpaperCustom = choice.custom) }
        },
        onSetChatWallpaper = { wallpaper ->
            engine.updateSettings { it.copy(chatWallpaper = wallpaper) }
        },
        onSetChatWallpaperCustom = { hex ->
            engine.updateSettings { it.copy(chatWallpaperCustom = hex) }
        },
        // Task 7b (F6): decode once per (document, chat) and remember the callback, so neither the
        // full map decode nor the lambda identity changes on every recomposition.
        conversationAccent = remember(chatAppearance.third, convId) {
            convId?.let { id -> FlashChatAccentCodec.get(chatAppearance.third, id) }
        },
        onConversationAccentChanged = remember(convId, engine) {
            convId?.let { cid ->
                { accent: androidx.compose.ui.graphics.Color? ->
                    engine.updateSettings {
                        // Base the update on the store's current document, not the pane's captured
                        // snapshot: another chat's accent saved from a different pane must not be lost.
                        it.copy(chatAccents = FlashChatAccentCodec.with(it.chatAccents, cid, accent))
                    }
                }
            }
        },
        onBack = args.onBack,
        onRetryConnection = { engine.reconnectNow() },
        forwardRecipients = (desktopRecentChatRecipients + desktopPairedRecipients).distinctBy { it.id },
        forwardRecentChats = desktopRecentChatRecipients,
        forwardPairedDevices = desktopPairedRecipients,
        onForwardToRecipients = args.onForwardToChats,
        isPeerTrusted = conversationIdIsTrusted,
        onRevokePeerTrust = if (conversationIdIsTrusted) {
            {
                convId?.let { id ->
                    scope.launch {
                        engine.trust.revokeTrust(FlashDeviceId(id))
                    }
                }
            }
        } else {
            null
        },
        onVerifySecurityCodes = {
            convId?.let { id ->
                args.onStartPeerPairing(id, conversationState.header.title)
            }
        },
        localFingerprint = pairing?.localFingerprintHex,
        peerFingerprint = convId?.let { id ->
            pairing?.getPeerFingerprint(id)
        },
        onSendText = { chatRepository.sendText(it) },
        onSendReply = { text, replyToId, replyToPreview ->
            chatRepository.sendReply(text, replyToId, replyToPreview)
        },
        onPersistDraft = { text -> convId?.let { chatRepository.saveDraft(it, text) } },
        onSetMessagePinned = chatRepository::setMessagePinned,
        onToggleReaction = { messageId, emoji ->
            chatRepository.toggleReaction(messageId, emoji)
        },
        onTypingChanged = chatRepository::setTyping,
        onSetRadioPolicy = { policy -> convId?.let { chatRepository.setRadioPolicy(it, policy) } },
        onStartCall = {
            convId?.let { id ->
                args.onStartCall(
                    id,
                    conversationState.header.title,
                    conversationState.header.isGroup,
                    conversationState.members.map { it.id },
                )
            }
        },
        onStartVideoCall = {
            convId?.let { id ->
                args.onStartVideoCall(
                    id,
                    conversationState.header.title,
                    conversationState.header.isGroup,
                    conversationState.members.map { it.id },
                )
            }
        },
        showVideoCallAction = true,
        onAcceptOffer = { tid ->
            engine.transfers?.let { repo ->
                scope.launch {
                    repo.acceptIncoming(com.transfer.flash.core.transfer.model.FlashTransferId(tid))
                }
            }
        },
        onDeclineOffer = { tid ->
            engine.transfers?.let { repo ->
                scope.launch {
                    repo.declineIncoming(com.transfer.flash.core.transfer.model.FlashTransferId(tid))
                }
            }
        },
        onRetryTransfer = { tid ->
            engine.transfers?.let { repo ->
                scope.launch {
                    val recipientIds = chatRepository.getRecipientTransferIds(tid)
                    if (recipientIds.isNotEmpty()) {
                        recipientIds.forEach { subId ->
                            repo.resumeTransfer(com.transfer.flash.core.transfer.model.FlashTransferId(subId))
                        }
                    } else {
                        repo.resumeTransfer(com.transfer.flash.core.transfer.model.FlashTransferId(tid))
                    }
                }
            }
        },
        onRetryMessage = { messageId -> chatRepository.retryMessage(messageId) },
        onStopRadioRetry = { messageId -> chatRepository.stopRadioRetry(messageId) },
        onPauseTransfer = { tid ->
            engine.transfers?.let { repo ->
                scope.launch {
                    val recipientIds = chatRepository.getRecipientTransferIds(tid)
                    if (recipientIds.isNotEmpty()) {
                        recipientIds.forEach { subId ->
                            repo.pauseTransfer(com.transfer.flash.core.transfer.model.FlashTransferId(subId))
                        }
                    } else {
                        repo.pauseTransfer(com.transfer.flash.core.transfer.model.FlashTransferId(tid))
                    }
                }
            }
        },
        onResumeTransfer = { tid ->
            engine.transfers?.let { repo ->
                scope.launch {
                    val recipientIds = chatRepository.getRecipientTransferIds(tid)
                    if (recipientIds.isNotEmpty()) {
                        recipientIds.forEach { subId ->
                            repo.resumeTransfer(com.transfer.flash.core.transfer.model.FlashTransferId(subId))
                        }
                    } else {
                        repo.resumeTransfer(com.transfer.flash.core.transfer.model.FlashTransferId(tid))
                    }
                }
            }
        },
        onCancelTransfer = { tid ->
            engine.transfers?.let { repo ->
                scope.launch {
                    val recipientIds = chatRepository.getRecipientTransferIds(tid)
                    if (recipientIds.isNotEmpty()) {
                        recipientIds.forEach { subId ->
                            repo.cancelTransfer(com.transfer.flash.core.transfer.model.FlashTransferId(subId))
                        }
                    } else {
                        repo.cancelTransfer(com.transfer.flash.core.transfer.model.FlashTransferId(tid))
                    }
                }
            }
        },
        onOpenAttachment = { path, mime, _ ->
            DesktopHelpers.openAttachment(path, mime)
                ?.let { err -> scope.launch { args.snackbarHostState.showSnackbar(err, duration = SnackbarDuration.Short) } }
        },
        onAttachmentClick = args.onAttachmentClick,
        onSendFile = { uri, displayName, size ->
            val peerId = convId
            if (peerId != null) {
                args.onSendFileToPeer(
                    peerId,
                    conversationState.header.title,
                    conversationState.header.isGroup,
                    uri,
                    displayName,
                    size,
                    DesktopHelpers.guessMimeType(displayName),
                    0L,
                    emptyList(),
                )
            }
        },
        onDeleteMessage = { ids -> chatRepository.deleteMessages(ids) },
        onDeleteMessageForEveryone = chatRepository::deleteMessageForEveryone,
        onSaveImage = { uri, mime -> DesktopHelpers.saveImageToGallery(uri, mime) },
        onShareImage = { uri, mime -> DesktopHelpers.shareImageUri(uri, mime) },
        onVoiceRecordingStarting = {
            if (calls?.activeCall?.value != null) null else java.util.UUID.randomUUID().toString()
        },
        onVoiceRecordingStopped = { _ -> },
        onSendVoiceMessage = { localPath, durationMs, amplitudes ->
            val peerId = convId
            if (peerId != null && engine.transfers != null) {
                val fileName = "Voice message.wav"
                val peerName = conversationState.header.title
                val isGroup = conversationState.header.isGroup
                scope.launch {
                    val file = withContext(Dispatchers.IO) {
                        runCatching { engine.persistVoiceRecording(localPath, fileName) }.getOrNull()
                    }
                    if (file == null) {
                        args.snackbarHostState.showSnackbar("Couldn’t save the voice message. Try recording again.")
                        return@launch
                    }
                    args.onSendFileToPeer(
                        peerId,
                        peerName,
                        isGroup,
                        file.toURI().toString(),
                        fileName,
                        file.length(),
                        "audio/wav",
                        durationMs,
                        amplitudes,
                    )
                }
            }
        },
        conversationId = convId,
        targetMessageId = args.targetMessageId,
        targetNonce = args.targetNonce,
        addablePeers = trustedPeerRoster.filter { candidate ->
            conversationState.members.none { it.id == candidate.id }
        },
        onAddGroupMembers = { groupId, memberIds ->
            scope.launch {
                val note = when (val added = chatRepository.addGroupMembers(groupId, memberIds)) {
                    is com.transfer.flash.core.common.result.FlashResult.Success ->
                        chatRepository.addGroupMembersAdvice(groupId, memberIds)
                    is com.transfer.flash.core.common.result.FlashResult.Failure ->
                        (added.error as? com.transfer.flash.core.common.result.FlashError.Unknown)?.message
                            ?: "Couldn't add members"
                }
                if (note != null) {
                    args.snackbarHostState.showSnackbar(message = note, duration = SnackbarDuration.Long)
                }
            }
        },
        onLeaveGroup = { groupId ->
            scope.launch {
                val left = chatRepository.leaveGroup(groupId)
                if (left is com.transfer.flash.core.common.result.FlashResult.Success) {
                    args.onBack()
                } else {
                    args.snackbarHostState.showSnackbar(
                        message = "Couldn't leave the group — try again",
                        duration = SnackbarDuration.Short,
                    )
                }
            }
        },
        onLeaveGroupWithSuccessor = { groupId, successorId ->
            scope.launch {
                val left = chatRepository.leaveGroup(groupId, successorId)
                if (left is com.transfer.flash.core.common.result.FlashResult.Success) {
                    args.onBack()
                } else {
                    args.snackbarHostState.showSnackbar(
                        message = "Couldn't leave the group — try again",
                        duration = SnackbarDuration.Short,
                    )
                }
            }
        },
        onContinueInNewGroup = { groupId ->
            scope.launch {
                val result = chatRepository.continueInNewGroup(groupId)
                when (result) {
                    is com.transfer.flash.core.common.result.FlashResult.Success -> {
                        args.onSelectConversation(result.value)
                    }
                    is com.transfer.flash.core.common.result.FlashResult.Failure -> {
                        val errMessage = (result.error as? com.transfer.flash.core.common.result.FlashError.Unknown)?.message
                            ?: "Couldn't continue in new group"
                        args.snackbarHostState.showSnackbar(
                            message = errMessage,
                            duration = SnackbarDuration.Short,
                        )
                    }
                }
            }
        },
        onVerifyGroupMember = { memberId, memberName ->
            val endpoint = engine.discovery?.discoveredEndpoints?.value?.firstOrNull { it.deviceId.value == memberId }
            val net = engine.network
            if (endpoint != null && net != null) {
                scope.launch {
                    net.connectManual(endpoint.hostAddress, endpoint.port)
                    engine.pairing.beginPair(memberId, memberName)
                }
            } else {
                engine.pairing.beginPair(memberId, memberName)
            }
        },
        onRemoveGroupMember = { groupId, memberId, memberName ->
            scope.launch {
                val removed = chatRepository.removeGroupMember(groupId, memberId)
                if (removed !is com.transfer.flash.core.common.result.FlashResult.Success) {
                    args.snackbarHostState.showSnackbar(
                        message = "Couldn't remove $memberName — try again",
                        duration = SnackbarDuration.Short,
                    )
                }
            }
        },
        onPromoteGroupAdmin = { groupId, memberId ->
            scope.launch {
                val res = chatRepository.promoteAdmin(groupId, memberId)
                if (res !is com.transfer.flash.core.common.result.FlashResult.Success) {
                    args.snackbarHostState.showSnackbar(
                        message = "Couldn't promote to admin — try again",
                        duration = SnackbarDuration.Short,
                    )
                }
            }
        },
        onDemoteGroupAdmin = { groupId, memberId ->
            scope.launch {
                val res = chatRepository.demoteAdmin(groupId, memberId)
                if (res !is com.transfer.flash.core.common.result.FlashResult.Success) {
                    args.snackbarHostState.showSnackbar(
                        message = "Couldn't demote admin — try again",
                        duration = SnackbarDuration.Short,
                    )
                }
            }
        },
        observeMessageInfo = chatRepository::observeMessageInfo,
        onClearConversation = { id ->
            chatRepository.deleteConversations(setOf(id))
            engine.updateSettings { settings ->
                val raw = settings.chatWallpapers
                settings.copy(chatWallpapers = FlashChatWallpaperCodec.without(raw, setOf(id)))
            }
            args.onBack()
        },
        onMarkUnread = chatRepository::markConversationUnread,
        onJoinGroupCall = { callId, video ->
            val peerId = convId
            if (peerId != null) {
                scope.launch(Dispatchers.IO) {
                    val memberIds = if (conversationState.members.isNotEmpty()) {
                        conversationState.members.map { it.id }
                    } else {
                        chatRepository.groupMembers(peerId).map { it.id }
                    }
                    val joined = calls?.joinGroupCall(
                        groupId = peerId,
                        callId = callId,
                        memberIds = memberIds,
                        video = video,
                    ) == true
                    if (!joined) {
                        // A refused join used to be silent on Desktop.
                        args.snackbarHostState.showSnackbar(
                            message = FlashCallRefusalText.forRefusal(
                                refusal = calls?.lastStartRefusal,
                                relayOnly = engine.settings.value.callsRelayOnly,
                                relayAvailable = engine.enterpriseHub?.validCallIceConfig().hasTurnRelay(),
                                video = video,
                                group = true,
                            ),
                            duration = SnackbarDuration.Short,
                        )
                    }
                }
            }
        },
        onApproveJoinRequest = { gid, subjectId ->
            scope.launch {
                val res = chatRepository.approveJoinRequest(gid, subjectId)
                if (res !is com.transfer.flash.core.common.result.FlashResult.Success) {
                    args.snackbarHostState.showSnackbar("Couldn't approve join request", duration = SnackbarDuration.Short)
                }
            }
        },
        onRefuseJoinRequest = { gid, subjectId ->
            scope.launch {
                val res = chatRepository.refuseJoinRequest(gid, subjectId)
                if (res !is com.transfer.flash.core.common.result.FlashResult.Success) {
                    args.snackbarHostState.showSnackbar("Couldn't refuse join request", duration = SnackbarDuration.Short)
                }
            }
        },
        onUpdateGroupSettings = { gid, joinPolicy, inviteSharers, maxMembers, swarmServing, membersMayAdd ->
            scope.launch {
                val res = chatRepository.updateGroupSettings(
                    groupId = gid,
                    joinPolicy = joinPolicy,
                    inviteSharers = inviteSharers,
                    maxMembers = maxMembers,
                    swarmServing = swarmServing,
                    membersMayAdd = membersMayAdd,
                )
                if (res !is com.transfer.flash.core.common.result.FlashResult.Success) {
                    args.snackbarHostState.showSnackbar("Couldn't update settings", duration = SnackbarDuration.Short)
                }
            }
        },
        onUpdateGroupPreferences = { gid, serveToGroup, serveWifiOnly, batteryThreshold, keepDays ->
            scope.launch {
                val res = chatRepository.updateGroupLocalPreferences(
                    groupId = gid,
                    serveToGroup = serveToGroup,
                    serveWifiOnly = serveWifiOnly,
                    batteryThresholdPercent = batteryThreshold,
                    keepAvailableDays = keepDays,
                )
                if (res !is com.transfer.flash.core.common.result.FlashResult.Success) {
                    args.snackbarHostState.showSnackbar("Couldn't update preferences", duration = SnackbarDuration.Short)
                }
            }
        },
        onChangeGroupCode = { gid ->
            scope.launch {
                val res = chatRepository.changeGroupCode(gid)
                if (res !is com.transfer.flash.core.common.result.FlashResult.Success) {
                    args.snackbarHostState.showSnackbar("Couldn't change group code", duration = SnackbarDuration.Short)
                }
            }
        },
        onChooseGroupHistory = { gid, windowMs, includeFiles ->
            scope.launch {
                val res = chatRepository.chooseGroupHistory(gid, windowMs, includeFiles)
                if (res !is com.transfer.flash.core.common.result.FlashResult.Success) {
                    args.snackbarHostState.showSnackbar("Couldn't load earlier history", duration = SnackbarDuration.Short)
                } else if (windowMs > 0L) {
                    val hasNearbyMember = chatRepository.conversationState.value.members
                        .any { it.id != engine.localDeviceId && it.isOnline }
                    val notice = when {
                        hasNearbyMember -> "Requesting earlier messages from nearby members…"
                        chatRepository.isGroupLinkedToHub(gid) ->
                            "Waiting for a nearby member on Wi-Fi to load earlier messages (Hub only replays recent messages)"
                        else -> "Waiting for a group member to come online — earlier messages will load automatically"
                    }
                    args.snackbarHostState.showSnackbar(notice, duration = SnackbarDuration.Long)
                }
            }
        },
        onConfirmHubKeyChange = { peerId, fingerprint ->
            scope.launch { chatRepository.confirmHubKeyChange(peerId, fingerprint) }
        },
        onSkipGroupHistory = { gid ->
            scope.launch {
                val res = chatRepository.skipGroupHistory(gid)
                if (res !is com.transfer.flash.core.common.result.FlashResult.Success) {
                    args.snackbarHostState.showSnackbar("Couldn't save your choice", duration = SnackbarDuration.Short)
                }
            }
        },
        onLoadOlderGroupHistory = { gid, windowMs ->
            scope.launch {
                val res = chatRepository.loadOlderGroupHistory(gid, windowMs)
                if (res !is com.transfer.flash.core.common.result.FlashResult.Success) {
                    args.snackbarHostState.showSnackbar("Couldn't load older messages", duration = SnackbarDuration.Short)
                } else {
                    val hasNearbyMember = chatRepository.conversationState.value.members
                        .any { it.id != engine.localDeviceId && it.isOnline }
                    val notice = when {
                        hasNearbyMember -> "Requesting older messages from nearby members…"
                        chatRepository.isGroupLinkedToHub(gid) ->
                            "Waiting for a nearby member on Wi-Fi to load older messages (Hub only replays recent messages)"
                        else -> "Waiting for a group member to come online — older messages will load automatically"
                    }
                    args.snackbarHostState.showSnackbar(notice, duration = SnackbarDuration.Long)
                }
            }
        },
        onSetGroupHistoryCeiling = { gid, ceiling ->
            scope.launch {
                val res = chatRepository.updateGroupSettings(groupId = gid, historyCeiling = ceiling)
                if (res !is com.transfer.flash.core.common.result.FlashResult.Success) {
                    args.snackbarHostState.showSnackbar("Couldn't update the history limit", duration = SnackbarDuration.Short)
                }
            }
        },
        onRequestInviteLink = { gid ->
            (chatRepository.inviteFor(gid) as? com.transfer.flash.core.common.result.FlashResult.Success)?.value
                ?.let { invite ->
                    val host = System.getProperty("flash.inviteLinkHost").orEmpty()
                    com.transfer.flash.core.common.protocol.InviteAppLink.wrap(host, invite) ?: invite
                }
        },
        onJoinInviteGroup = args.onOpenGroupJoinInvite,
        isEnterpriseEnrolled = args.enterpriseCredentials != null &&
            (hubGroupPolicy.allowPersonalHubLink || (convId != null && chatRepository.isHubGroup(convId))),
        isLinkedToHub = convId?.let { chatRepository.isGroupLinkedToHub(it) } ?: false,
        onToggleLinkToHub = { link ->
            convId?.let { gid ->
                scope.launch {
                    if (link) {
                        chatRepository.linkGroupToHub(gid)
                    } else {
                        chatRepository.unlinkGroupFromHub(gid)
                    }
                }
            }
        },
        isPeerVerified = conversationIdIsVerified,
        onVerifyPeerTrust = convId?.let { id ->
            { args.onStartPeerPairing(id, conversationState.header.title) }
        },
        connectionTransport = conversationState.header.transport,
        onFindDevicesClick = args.onFindDevicesClick,
        localDeviceId = engine.localDeviceId,
        onLoadMoreHistory = loadMoreHistory,
    )
}

@Composable
private fun DesktopTransfersTabPane(
    engine: DesktopEngine,
    isActive: Boolean,
    transfersSource: kotlinx.coroutines.flow.StateFlow<List<FlashTransfer>>,
    pacedTransfers: Flow<List<FlashTransfer>>,
    transfersReady: Boolean,
    startError: Throwable?,
    twoPane: Boolean,
    hubEnrolled: Boolean,
    stackSize: Int,
    selectedTransferIdState: androidx.compose.runtime.MutableState<String?>,
    onBack: () -> Unit,
    onSelectNearbyTab: () -> Unit,
    transfersScroll: androidx.compose.foundation.lazy.LazyListState,
    tabBottomInset: androidx.compose.ui.unit.Dp,
    snackbarHostState: SnackbarHostState,
    scope: kotlinx.coroutines.CoroutineScope,
) {
    var selectedTransferId by selectedTransferIdState
    val domainTransfers by remember(pacedTransfers, isActive) {
        if (isActive) pacedTransfers else flowOf(transfersSource.value)
    }.collectAsState(initial = transfersSource.value)
    val transfersUi by remember(isActive, transfersReady, startError) {
        derivedStateOf {
            TransfersUiState.fromDomain(
                transfers = domainTransfers,
                isLoading = !transfersReady && startError == null,
                isError = startError != null,
            )
        }
    }
    val selectedTransferItem = resolveSelectedTransferItem(selectedTransferId, transfersUi)
    LaunchedEffect(transfersUi.isLoading, selectedTransferId, selectedTransferItem) {
        if (!transfersUi.isLoading && selectedTransferId != null && selectedTransferItem == null) {
            selectedTransferId = null
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (hubEnrolled && stackSize > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = FlashSpacing.space8, vertical = FlashSpacing.space4),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .heightIn(min = FlashDimensions.minTouchTarget)
                        .clip(RoundedCornerShape(FlashShapes.radius8))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(role = Role.Button, onClickLabel = "Back") {
                            onBack()
                        }
                        .padding(horizontal = FlashSpacing.space8),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FlashIcon(
                        icon = FlashIcons.Back,
                        contentDescription = null,
                        tint = FlashTheme.colors.accentFill,
                        size = FlashDimensions.iconSm,
                    )
                    Spacer(Modifier.width(FlashSpacing.space4))
                    FlashText(
                        text = "Back",
                        style = FlashTheme.typography.bodyEmphasis,
                        color = FlashTheme.colors.accentFill,
                    )
                }
            }
        }
        FlashTransfersScreen(
            state = transfersUi,
            onPauseResumeClick = { item ->
                engine.transfers?.let { repo ->
                    val id = com.transfer.flash.core.transfer.model.FlashTransferId(item.id)
                    scope.launch {
                        if (item.state == FlashTransferState.Paused) repo.resumeTransfer(id)
                        else repo.pauseTransfer(id)
                    }
                }
            },
            onCancelClick = { item ->
                engine.transfers?.let { repo ->
                    scope.launch {
                        repo.cancelTransfer(com.transfer.flash.core.transfer.model.FlashTransferId(item.id))
                    }
                }
            },
            onRetryClick = { item ->
                engine.transfers?.let { repo ->
                    scope.launch {
                        repo.resumeTransfer(com.transfer.flash.core.transfer.model.FlashTransferId(item.id))
                    }
                }
            },
            onAcceptOffer = { item ->
                engine.transfers?.let { repo ->
                    scope.launch {
                        repo.acceptIncoming(com.transfer.flash.core.transfer.model.FlashTransferId(item.id))
                    }
                }
            },
            onDeclineOffer = { item ->
                engine.transfers?.let { repo ->
                    scope.launch {
                        repo.declineIncoming(com.transfer.flash.core.transfer.model.FlashTransferId(item.id))
                    }
                }
            },
            onHistoryOpen = { item ->
                if (twoPane) {
                    selectedTransferId = item.id
                } else {
                    DesktopHelpers.openAttachment(item.localPath, DesktopHelpers.guessMimeType(item.fileName))
                        ?.let { err -> scope.launch { snackbarHostState.showSnackbar(err, duration = SnackbarDuration.Short) } }
                }
            },
            onHistoryShare = { item -> DesktopHelpers.shareTransferredFile(item) },
            onFindDevices = onSelectNearbyTab,
            onClearHistory = {
                selectedTransferId = null
                engine.transfers?.clearFinishedHistory()
            },
            onDismissItem = { item ->
                if (selectedTransferId == item.id) selectedTransferId = null
                engine.transfers?.dismissTransfer(com.transfer.flash.core.transfer.model.FlashTransferId(item.id))
            },
            onClearFailed = {
                val failedIds = transfersUi.failed.filter { it.retryable }.map { it.id }
                if (selectedTransferId in failedIds) selectedTransferId = null
                engine.transfers?.let { repo ->
                    failedIds.forEach { id ->
                        repo.dismissTransfer(com.transfer.flash.core.transfer.model.FlashTransferId(id))
                    }
                }
            },
            onClearCancelled = {
                val cancelledIds = transfersUi.failed.filterNot { it.retryable }.map { it.id }
                if (selectedTransferId in cancelledIds) selectedTransferId = null
                engine.transfers?.let { repo ->
                    cancelledIds.forEach { id ->
                        repo.dismissTransfer(com.transfer.flash.core.transfer.model.FlashTransferId(id))
                    }
                }
            },
            onItemClick = { item -> selectedTransferId = item.id },
            onRetryLoad = { engine.start() },
            modifier = Modifier.weight(1f).fillMaxWidth(),
            listState = transfersScroll,
            bottomInset = tabBottomInset,
        )
    }
}

@Composable
private fun DesktopTransferDetailHost(
    selectedTransferId: String?,
    transfersSource: kotlinx.coroutines.flow.StateFlow<List<FlashTransfer>>,
    pacedTransfers: Flow<List<FlashTransfer>>,
    transfersReady: Boolean,
    startError: Throwable?,
    onClearSelection: () -> Unit,
    renderDetail: @Composable (FlashTransferItemUi) -> Unit,
    fallback: @Composable () -> Unit,
) {
    val domainTransfers by pacedTransfers.collectAsState(initial = transfersSource.value)
    val transfersUi = remember(domainTransfers, transfersReady, startError) {
        TransfersUiState.fromDomain(
            transfers = domainTransfers,
            isLoading = !transfersReady && startError == null,
            isError = startError != null,
        )
    }
    val item = resolveSelectedTransferItem(selectedTransferId, transfersUi)
    LaunchedEffect(transfersUi.isLoading, selectedTransferId, item) {
        if (!transfersUi.isLoading && selectedTransferId != null && item == null) {
            onClearSelection()
        }
    }
    if (item != null) renderDetail(item) else fallback()
}

@Composable
private fun DesktopTransferDetailSheetHost(
    selectedTransferId: String?,
    transfersSource: kotlinx.coroutines.flow.StateFlow<List<FlashTransfer>>,
    pacedTransfers: Flow<List<FlashTransfer>>,
    transfersReady: Boolean,
    startError: Throwable?,
    onDismiss: () -> Unit,
    renderDetail: @Composable (FlashTransferItemUi) -> Unit,
) {
    val domainTransfers by pacedTransfers.collectAsState(initial = transfersSource.value)
    val transfersUi = remember(domainTransfers, transfersReady, startError) {
        TransfersUiState.fromDomain(
            transfers = domainTransfers,
            isLoading = !transfersReady && startError == null,
            isError = startError != null,
        )
    }
    val item = resolveSelectedTransferItem(selectedTransferId, transfersUi)
    LaunchedEffect(transfersUi.isLoading, selectedTransferId, item) {
        if (!transfersUi.isLoading && selectedTransferId != null && item == null) {
            onDismiss()
        }
    }
    if (item != null) {
        FlashSheetHost(
            onDismiss = onDismiss,
            containerColor = FlashTheme.colors.backgroundSurface,
        ) {
            renderDetail(item)
        }
    }
}

@Composable
private fun DesktopNearbyTabPane(
    engine: DesktopEngine,
    ready: Boolean,
    isActive: Boolean,
    pairing: FlashPairingCoordinator?,
    twoPane: Boolean,
    lastPairingPeer: Pair<String, String>?,
    onLastPairingPeer: (Pair<String, String>) -> Unit,
    lastPairingFailureMessage: String?,
    selectedNearbyPeerIdState: androidx.compose.runtime.MutableState<String?>,
    onStartPeerPairing: (String, String) -> Unit,
    onRetryPairingWithTarget: (Pair<String, String>) -> Unit,
    onClearPendingSharePairing: () -> Unit,
    onOpenPeerChat: (peerId: String, isColleague: Boolean, isTrusted: Boolean) -> Unit,
    nearbyScroll: androidx.compose.foundation.lazy.LazyListState,
    tabBottomInset: androidx.compose.ui.unit.Dp,
) {
    var selectedNearbyPeerId by selectedNearbyPeerIdState
    // PC5: ECO dials unpaired peers ONLY while Nearby is actively shown (critical with retained slots).
    DisposableEffect(engine, isActive) {
        if (isActive) {
            engine.setNearbyVisible(true)
            onDispose { engine.setNearbyVisible(false) }
        } else {
            onDispose {}
        }
    }

    var localLanAddresses by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(engine, isActive) {
        if (!isActive) return@LaunchedEffect
        while (true) {
            localLanAddresses = withContext(Dispatchers.IO) {
                com.transfer.flash.core.network.sweep.JvmLocalSubnets
                    .lanSubnets(includeVirtual = engine.settings.value.includeVirtualAdapters)
                    .map { it.address }.distinct().sorted()
            }
            delay(4_000L)
        }
    }

    val fallbackEndpoints = remember { MutableStateFlow(emptyList<FlashDiscoveredEndpoint>()) }
    val fallbackDiscoveryState = remember { MutableStateFlow(FlashDiscoveryState()) }
    val fallbackSessions = remember { MutableStateFlow(emptyMap<FlashDeviceId, FlashSession>()) }
    val fallbackPairing = remember { MutableStateFlow<FlashPairingCoordinator.PairingUi?>(null) }
    val fallbackTrusted = remember { MutableStateFlow<List<FlashTrustedPeer>>(emptyList()) }

    val endpointsSource = engine.discovery?.discoveredEndpoints ?: fallbackEndpoints
    val discoveryStateSource = engine.discovery?.state ?: fallbackDiscoveryState
    val sessionsSource = engine.network?.activeSessions ?: fallbackSessions
    val pairingSource = pairing?.pairing ?: fallbackPairing
    val trustedSource = pairing?.trustedPeers ?: fallbackTrusted

    val discoveredEndpoints by remember(endpointsSource, isActive) {
        if (isActive) endpointsSource else flowOf(endpointsSource.value)
    }.collectAsState(initial = endpointsSource.value)
    val discoveryState by remember(discoveryStateSource, isActive) {
        if (isActive) discoveryStateSource else flowOf(discoveryStateSource.value)
    }.collectAsState(initial = discoveryStateSource.value)
    val activeSessions by remember(sessionsSource, isActive) {
        if (isActive) sessionsSource else flowOf(sessionsSource.value)
    }.collectAsState(initial = sessionsSource.value)
    val sweepState by remember(engine, isActive) {
        if (isActive) engine.sweepState else flowOf(engine.sweepState.value)
    }.collectAsState(initial = engine.sweepState.value)
    val pairingUi by remember(pairingSource, isActive) {
        if (isActive) pairingSource else flowOf(pairingSource.value)
    }.collectAsState(initial = pairingSource.value)
    val trustedPeersByCoordinator by remember(trustedSource, isActive) {
        if (isActive) trustedSource else flowOf(trustedSource.value)
    }.collectAsState(initial = trustedSource.value)
    val localFriendlyName by remember(engine, isActive) {
        if (isActive) engine.localFriendlyNameState else flowOf(engine.localFriendlyNameState.value)
    }.collectAsState(initial = engine.localFriendlyNameState.value)

    val nearby by remember(engine, engine.discovery, pairing, isActive) {
        derivedStateOf {
            nearbyUiStateOf(
                trusted = trustedPeersByCoordinator,
                discovered = discoveredEndpoints,
                discoveryState = discoveryState,
                ui = pairingUi,
                ready = ready,
                localFriendlyName = localFriendlyName,
                localDeviceId = engine.localDeviceId,
                liveSessions = activeSessions.size,
                activeSessionPeerIds = activeSessions.keys.mapTo(HashSet()) { it.value },
                scan = sweepState.toNearbyScan(),
                isOrgPeer = { peerId -> engine.hasAuthenticatedOrgSession(peerId) },
                orgName = engine.enterpriseTrustStore.getCredentials()?.hubName,
                localAddresses = localLanAddresses,
                failureReason = lastPairingFailureMessage,
                peerFingerprint = { peerId ->
                    engine.trustStore.getPin(FlashDeviceId(peerId))
                        ?: engine.orgPeerResolver?.resolve(peerId)?.keyFingerprint
                        ?: pairing?.getPeerFingerprint(peerId)
                },
                peerNameResolver = engine.peerNames::nameOf,
            )
        }
    }

    if (isActive) {
        val requestForLog = nearby.pairingRequest
        val phaseForLog = nearby.pairingPhase
        val trustedForLog = nearby.trustedPeers.map { it.id }
        val peersForLog = nearby.peers.map { it.id }
        LaunchedEffect(requestForLog, phaseForLog, trustedForLog, peersForLog) {
            FlashLog.i(
                "PAIRING",
                "[shell] Nearby screen state: requestPresent=${requestForLog != null} " +
                    "phase=$phaseForLog reqCode=${requestForLog?.numericCode} " +
                    "trusted=$trustedForLog peers=$peersForLog",
            )
        }
    }

    val activeNearbyRetryTarget = nearby.pairingRequest?.let { req ->
        resolveDesktopPairingRetryTarget(
            peerDeviceId = req.peerDeviceId ?: pairingUi?.peerDeviceId,
            peerName = req.peerName,
            lastPairingPeer = lastPairingPeer,
            discoveredEndpoints = discoveredEndpoints,
            trustedPeers = trustedPeersByCoordinator,
        )
    }

    FlashNearbyScreen(
        state = nearby,
        onPairClick = { peer ->
            onStartPeerPairing(peer.id, peer.name)
            if (twoPane) selectedNearbyPeerId = peer.id
        },
        onAcceptPairing = { engine.pairing.acceptLocal() },
        onDeclinePairing = {
            onClearPendingSharePairing()
            engine.pairing.declineLocal()
        },
        onChatClick = { peer ->
            onOpenPeerChat(peer.id, peer.isColleague, peer.isTrusted)
        },
        onRevokeClick = { trusted ->
            if (selectedNearbyPeerId == trusted.id && nearby.peers.none { it.id == trusted.id }) {
                selectedNearbyPeerId = null
            }
            engine.pairing.revoke(trusted.id)
        },
        onChatTrustedClick = { trusted ->
            onOpenPeerChat(trusted.id, false, true)
        },
        onVerifyTrustedClick = { trusted ->
            onStartPeerPairing(trusted.id, trusted.name)
            if (twoPane) selectedNearbyPeerId = trusted.id
        },
        onManualConnectSuspend = { host, port ->
            val net = engine.network
            if (net == null) {
                "Flash is still starting up. Try again in a moment."
            } else {
                val result = net.connectManual(host, port)
                if (result is com.transfer.flash.core.common.result.FlashResult.Success) {
                    val peerDevice = result.value.peer
                    onLastPairingPeer(peerDevice.id.value to peerDevice.friendlyName)
                    engine.pairing.beginPair(peerDevice.id.value, peerDevice.friendlyName)
                    if (twoPane) selectedNearbyPeerId = peerDevice.id.value
                    null
                } else {
                    "Couldn't connect to $host:$port. Check that Flash is open on the same network."
                }
            }
        },
        onScanNetwork = { engine.scanNetwork() },
        onRetryPairing = activeNearbyRetryTarget?.let { target ->
            { _ -> onRetryPairingWithTarget(target) }
        },
        onPeerClick = { peer -> selectedNearbyPeerId = peer.id },
        onTrustedPeerClick = { trusted -> selectedNearbyPeerId = trusted.id },
        modifier = Modifier.fillMaxSize(),
        listState = nearbyScroll,
        bottomInset = tabBottomInset,
    )
}

@Composable
private fun DesktopNearbyDetailHost(
    engine: DesktopEngine,
    ready: Boolean,
    pairing: FlashPairingCoordinator?,
    selectedNearbyPeerId: String?,
    enterpriseCredentials: com.transfer.flash.core.security.enterprise.EnrollmentCredentials?,
    lastPairingFailureMessage: String?,
    renderDetail: @Composable (NearbyPeerUi) -> Unit,
    fallback: @Composable () -> Unit,
) {
    val fallbackEndpoints = remember { MutableStateFlow(emptyList<FlashDiscoveredEndpoint>()) }
    val fallbackDiscoveryState = remember { MutableStateFlow(FlashDiscoveryState()) }
    val fallbackSessions = remember { MutableStateFlow(emptyMap<FlashDeviceId, FlashSession>()) }
    val discoveredEndpoints by (engine.discovery?.discoveredEndpoints ?: fallbackEndpoints).collectAsState()
    val discoveryState by (engine.discovery?.state ?: fallbackDiscoveryState).collectAsState()
    val activeSessions by (engine.network?.activeSessions ?: fallbackSessions).collectAsState()
    val sweepState by engine.sweepState.collectAsState()
    val pairingUi by remember(pairing) {
        pairing?.pairing ?: MutableStateFlow<FlashPairingCoordinator.PairingUi?>(null)
    }.collectAsState()
    val trustedPeers by remember(pairing) {
        pairing?.trustedPeers ?: MutableStateFlow<List<FlashTrustedPeer>>(emptyList())
    }.collectAsState()
    val localFriendlyName by engine.localFriendlyNameState.collectAsState()

    val nearby = remember(
        trustedPeers, discoveredEndpoints, discoveryState, pairingUi, ready,
        localFriendlyName, activeSessions, sweepState, lastPairingFailureMessage, pairing,
    ) {
        nearbyUiStateOf(
            trusted = trustedPeers,
            discovered = discoveredEndpoints,
            discoveryState = discoveryState,
            ui = pairingUi,
            ready = ready,
            localFriendlyName = localFriendlyName,
            localDeviceId = engine.localDeviceId,
            liveSessions = activeSessions.size,
            activeSessionPeerIds = activeSessions.keys.mapTo(HashSet()) { it.value },
            scan = sweepState.toNearbyScan(),
            isOrgPeer = { peerId -> engine.hasAuthenticatedOrgSession(peerId) },
            orgName = enterpriseCredentials?.hubName,
            failureReason = lastPairingFailureMessage,
            peerFingerprint = { peerId ->
                engine.trustStore.getPin(FlashDeviceId(peerId))
                    ?: engine.orgPeerResolver?.resolve(peerId)?.keyFingerprint
                    ?: pairing?.getPeerFingerprint(peerId)
            },
            peerNameResolver = engine.peerNames::nameOf,
        )
    }
    val selectedPeer = remember(selectedNearbyPeerId, nearby, discoveredEndpoints, activeSessions, enterpriseCredentials) {
        resolveSelectedNearbyPeer(
            peerId = selectedNearbyPeerId,
            nearby = nearby,
            discovered = discoveredEndpoints,
            orgName = enterpriseCredentials?.hubName,
            isOrgPeer = { peerId -> engine.hasAuthenticatedOrgSession(peerId) },
            activeSessions = activeSessions,
        )
    }
    if (selectedPeer != null) renderDetail(selectedPeer) else fallback()
}

@Composable
private fun DesktopNearbyDetailSheetHost(
    engine: DesktopEngine,
    ready: Boolean,
    pairing: FlashPairingCoordinator?,
    selectedNearbyPeerId: String?,
    enterpriseCredentials: com.transfer.flash.core.security.enterprise.EnrollmentCredentials?,
    lastPairingFailureMessage: String?,
    onDismiss: () -> Unit,
    renderDetail: @Composable (NearbyPeerUi) -> Unit,
) {
    DesktopNearbyDetailHost(
        engine = engine,
        ready = ready,
        pairing = pairing,
        selectedNearbyPeerId = selectedNearbyPeerId,
        enterpriseCredentials = enterpriseCredentials,
        lastPairingFailureMessage = lastPairingFailureMessage,
        renderDetail = { peer ->
            FlashSheetHost(
                onDismiss = onDismiss,
                containerColor = FlashTheme.colors.backgroundSurface,
            ) {
                renderDetail(peer)
            }
        },
        fallback = {},
    )
}

@Composable
private fun DesktopPttOverlayHost(
    engine: DesktopEngine,
    ptt: com.transfer.flash.core.ptt.FlashPtt?,
) {
    val pttState by remember(ptt) {
        ptt?.state ?: MutableStateFlow<PttFloorState>(PttFloorState.Idle)
    }.collectAsState()
    if (ptt != null && pttState !is PttFloorState.Idle) {
        val performanceMode by remember(engine) {
            engine.settings.map { it.effectivePerformance() }.distinctUntilChanged()
        }.collectAsState(initial = engine.settings.value.effectivePerformance())
        PttSessionOverlayContent(
            engine = ptt,
            state = pttState,
            animateLevels = performanceMode != FlashPerformanceMode.LOW,
            scrimModifier = Modifier.pointerInput(Unit) { detectTapGestures { } },
        )
    }
}

@Composable
private fun DesktopCallOverlayHost(
    engine: DesktopEngine,
    calls: com.transfer.flash.core.calling.FlashCalling?,
    pairing: FlashPairingCoordinator?,
    dismissedEndedCallId: String?,
    onDismissedEndedCallIdChange: (String?) -> Unit,
    callKeyRef: CallOverlayKeyRef,
    scope: kotlinx.coroutines.CoroutineScope,
) {
    val activeCall by remember(calls) {
        calls?.activeCall ?: MutableStateFlow(null)
    }.collectAsState()
    LaunchedEffect(activeCall?.callId, activeCall?.state) {
        if (activeCall == null ||
            activeCall?.callId != dismissedEndedCallId ||
            activeCall?.state != com.transfer.flash.core.calling.model.FlashCallState.ENDED
        ) {
            onDismissedEndedCallIdChange(null)
        }
    }
    val ringingCall = activeCall?.takeUnless {
        it.state == com.transfer.flash.core.calling.model.FlashCallState.ENDED &&
            it.callId == dismissedEndedCallId
    }
    SideEffect {
        callKeyRef.ringingCall = ringingCall
    }
    if (ringingCall != null) {
        val peerVerified by remember(pairing, ringingCall.isGroup, ringingCall.peerId) {
            if (ringingCall.isGroup || pairing == null) {
                flowOf(false)
            } else {
                pairing.trustedPeers
                    .map { peers -> peers.any { it.id == ringingCall.peerId } }
                    .distinctUntilChanged()
            }
        }.collectAsState(initial = false)
        FlashCallScreen(
            state = ringingCall,
            session = calls?.media,
            onAccept = { scope.launch { calls?.accept() } },
            onDecline = { scope.launch { calls?.decline() } },
            onHangUp = { scope.launch { calls?.hangUp() } },
            onToggleMute = { calls?.toggleMute() },
            onToggleSpeaker = {
                val next = !(calls?.activeCall?.value?.speakerOn ?: false)
                calls?.setSpeaker(next)
            },
            onToggleCamera = { calls?.toggleCamera() },
            onSwitchCamera = { scope.launch { calls?.switchCamera() } },
            onDismiss = {
                if (ringingCall.state == com.transfer.flash.core.calling.model.FlashCallState.ENDED) {
                    onDismissedEndedCallIdChange(ringingCall.callId)
                }
            },
            onVideoFocus = { peerId -> calls?.setVideoFocus(peerId) },
            onShowFewerVideos = { on -> calls?.setShowFewerVideos(on) },
            onSendSmallerVideo = {
                scope.launch { engine.updateSettings { it.copy(smallerVideoForMany = true) } }
            },
            peerVerified = peerVerified,
            onSetHandRaised = { raised -> calls?.setHandRaised(raised) },
            onSendReaction = { kind -> calls?.sendReaction(kind) ?: false },
            onSetDataSaver = { on -> calls?.setDataSaver(on) },
            onUpgradeToVideo = { scope.launch { calls?.upgradeToVideo() } },
            share = calls?.let { c ->
                FlashCallShareHost(
                    listSources = { c.listShareSources() },
                    usesSystemPicker = c.shareUsesSystemPicker,
                    onStart = { source, quality, takeOver -> scope.launch { c.startScreenShare(source, quality, takeOver) } },
                    onStop = { scope.launch { c.stopScreenShare() } },
                    onSetQuality = { quality -> c.setShareQuality(quality) },
                    onDismissNotice = { c.dismissShareNotice() },
                )
            },
        )
    }
}

@Composable
private fun DesktopPairingDialogHost(
    engine: DesktopEngine,
    ready: Boolean,
    pairing: FlashPairingCoordinator?,
    lastPairingPeer: Pair<String, String>?,
    lastPairingFailureMessage: String?,
    enterpriseCredentials: com.transfer.flash.core.security.enterprise.EnrollmentCredentials?,
    onClearPendingSharePairing: () -> Unit,
    onRetryPairingWithTarget: (Pair<String, String>) -> Unit,
) {
    val pairingUi by remember(pairing) {
        pairing?.pairing ?: MutableStateFlow<FlashPairingCoordinator.PairingUi?>(null)
    }.collectAsState()
    val currentPairing = pairingUi ?: return
    val fallbackEndpoints = remember { MutableStateFlow(emptyList<FlashDiscoveredEndpoint>()) }
    val discoveredEndpoints by (engine.discovery?.discoveredEndpoints ?: fallbackEndpoints).collectAsState()
    val trustedPeers by remember(pairing) {
        pairing?.trustedPeers ?: MutableStateFlow<List<FlashTrustedPeer>>(emptyList())
    }.collectAsState()
    val phase = pairingPhaseOf(currentPairing.phase)
    val resolvedTransport = (
        currentPairing.peerDeviceId?.let { pid ->
            discoveredEndpoints.firstOrNull { it.deviceId.value == pid }
        } ?: discoveredEndpoints.firstOrNull { it.friendlyName == currentPairing.peerName }
        )?.transportType?.toDesktopTransport() ?: FlashNetworkTransport.Unknown
    val request = FlashPairingRequestUi(
        peerName = currentPairing.peerName,
        peerInitials = currentPairing.peerName.trim().split(" ")
            .filter { it.isNotBlank() }
            .take(2)
            .joinToString("") { it.first().uppercase() }
            .ifBlank { "?" },
        numericCode = currentPairing.numericCode,
        transport = resolvedTransport,
        expiresInSeconds = currentPairing.secondsLeft,
        failureReason = lastPairingFailureMessage,
        peerDeviceId = currentPairing.peerDeviceId,
    )
    val retryTarget = resolveDesktopPairingRetryTarget(
        peerDeviceId = request.peerDeviceId ?: currentPairing.peerDeviceId,
        peerName = request.peerName,
        lastPairingPeer = lastPairingPeer,
        discoveredEndpoints = discoveredEndpoints,
        trustedPeers = trustedPeers,
    )
    FlashPairingDialog(
        request = request,
        phase = phase,
        secondsLeft = currentPairing.secondsLeft,
        onAccept = { engine.pairing.acceptLocal() },
        onDecline = {
            onClearPendingSharePairing()
            engine.pairing.declineLocal()
        },
        onDismiss = {
            onClearPendingSharePairing()
            engine.pairing.declineLocal()
        },
        onRetry = retryTarget?.let { target ->
            { onRetryPairingWithTarget(target) }
        },
    )
}

@Composable
private fun DesktopCreateGroupDialogHost(
    engine: DesktopEngine,
    chatRepository: com.transfer.flash.core.messaging.FlashChatRepository,
    pairing: FlashPairingCoordinator?,
    enterpriseCredentials: com.transfer.flash.core.security.enterprise.EnrollmentCredentials?,
    snackbarHostState: SnackbarHostState,
    scope: kotlinx.coroutines.CoroutineScope,
    onDismiss: () -> Unit,
    onOpenGroup: (String) -> Unit,
    onFindDevices: () -> Unit,
) {
    val trustedPeers by remember(pairing) {
        pairing?.trustedPeers ?: MutableStateFlow<List<FlashTrustedPeer>>(emptyList())
    }.collectAsState()
    val hubGroupPolicy by engine.hubGroupPolicy.collectAsState()
    var canCreateHubGroup by remember { mutableStateOf(false) }
    LaunchedEffect(enterpriseCredentials) {
        canCreateHubGroup = if (enterpriseCredentials != null) {
            chatRepository.canCreateHubGroup()
        } else {
            false
        }
    }
    val trustedPeerRoster = remember(trustedPeers) { buildTrustedPeerRoster(trustedPeers) }
    FlashCreateGroupSheet(
        peers = trustedPeerRoster,
        onDismiss = onDismiss,
        isEnterpriseEnrolled = enterpriseCredentials != null,
        allowPersonalHubLink = hubGroupPolicy.allowPersonalHubLink,
        canCreateHubGroup = canCreateHubGroup,
        onCreateHubGroup = { title, memberIds, requestId ->
            val result = chatRepository.createHubGroupForRequest(title, memberIds, requestId)
            val groupId = result.getOrNull()
            if (groupId != null) {
                onOpenGroup(groupId)
                onDismiss()
            } else {
                val reason = ((result as? com.transfer.flash.core.common.result.FlashResult.Failure)?.error
                    as? com.transfer.flash.core.common.result.FlashError.Unknown)?.message
                snackbarHostState.showSnackbar(
                    message = reason ?: "Couldn't create the Hub group",
                    duration = SnackbarDuration.Long,
                )
            }
        },
        onFindDevicesClick = onFindDevices,
        onCreatePersonalGroup = { title, memberIds, linkToHub ->
            val result = chatRepository.createGroup(title, memberIds)
            val groupId = result.getOrNull()
            if (groupId != null) {
                if (linkToHub) {
                    chatRepository.linkGroupToHub(groupId)
                }
                onDismiss()
                onOpenGroup(groupId)
            } else {
                val reason = ((result as? com.transfer.flash.core.common.result.FlashResult.Failure)?.error
                    as? com.transfer.flash.core.common.result.FlashError.Unknown)?.message
                snackbarHostState.showSnackbar(
                    message = reason ?: "Couldn't create the group — check that every member is paired",
                    duration = SnackbarDuration.Long,
                )
            }
        },
    )
}

@Composable
private fun DesktopShareTargetSheetHost(
    engine: DesktopEngine,
    chatRepository: com.transfer.flash.core.messaging.FlashChatRepository,
    pairing: FlashPairingCoordinator?,
    payload: FlashSharePayloadUi,
    snackbarHostState: SnackbarHostState,
    scope: kotlinx.coroutines.CoroutineScope,
    onOpenConversation: (String) -> Unit,
    onSendFileToPeer: (
        peerId: String,
        peerName: String,
        isGroup: Boolean,
        uri: String,
        displayName: String,
        size: Long,
        mimeType: String,
        voiceDurationMs: Long,
        voiceAmplitudes: List<Int>,
    ) -> Unit,
    onClearShare: () -> Unit,
    onStartPairing: (id: String, name: String) -> Unit,
    onDismiss: () -> Unit,
    onManualConnect: () -> Unit,
) {
    val trustedPeers by remember(pairing) {
        pairing?.trustedPeers ?: MutableStateFlow<List<FlashTrustedPeer>>(emptyList())
    }.collectAsState()
    val fallbackEndpoints = remember { MutableStateFlow(emptyList<FlashDiscoveredEndpoint>()) }
    val fallbackDiscoveryState = remember { MutableStateFlow(FlashDiscoveryState()) }
    val fallbackSessions = remember { MutableStateFlow(emptyMap<FlashDeviceId, FlashSession>()) }
    val discoveredEndpoints by (engine.discovery?.discoveredEndpoints ?: fallbackEndpoints).collectAsState()
    val discoveryState by (engine.discovery?.state ?: fallbackDiscoveryState).collectAsState()
    val activeSessions by (engine.network?.activeSessions ?: fallbackSessions).collectAsState()
    val recentChatItems by remember(chatRepository) {
        chatRepository.chatListState.map { it.items.take(5) }.distinctUntilChanged()
    }.collectAsState(initial = emptyList())

    val pairedRecipients = remember(trustedPeers, discoveredEndpoints, activeSessions) {
        buildDesktopPairedRecipients(trustedPeers, discoveredEndpoints, activeSessions)
    }
    val nearbyRecipients = remember(discoveredEndpoints, trustedPeers) {
        buildDesktopNearbyRecipients(discoveredEndpoints, trustedPeers)
    }
    val recentRecipients = remember(recentChatItems) {
        buildDesktopRecentChatRecipients(recentChatItems)
    }

    FlashShareTargetSheet(
        payload = payload,
        pairedDevices = pairedRecipients,
        nearbyDevices = nearbyRecipients,
        recentChats = recentRecipients,
        isScanning = discoveryState.isDiscovering,
        onSelectRecipient = { recipient ->
            val trustedIds = trustedPeers.mapTo(HashSet()) { it.id }
            if (canDeliverDesktopShareDirectly(recipient, trustedIds)) {
                onClearShare()
                onOpenConversation(recipient.id)
                payload.items.forEach { item ->
                    onSendFileToPeer(
                        recipient.id,
                        recipient.name,
                        recipient.isGroup,
                        item.uri,
                        item.name,
                        item.sizeBytes,
                        item.mimeType.takeIf { it.isNotBlank() && it != "*/*" }
                            ?: DesktopHelpers.guessMimeType(item.name),
                        0L,
                        emptyList(),
                    )
                }
                payload.text?.takeIf { it.isNotBlank() }?.let {
                    chatRepository.sendTextTo(recipient.id, it)
                }
                val summary = FlashShareTargetMath.formatItemSummary(payload)
                scope.launch {
                    snackbarHostState.showSnackbar(
                        message = "Sending $summary to ${recipient.name}",
                        duration = SnackbarDuration.Short,
                    )
                }
            } else {
                onStartPairing(recipient.id, recipient.name)
                val endpoint = discoveredEndpoints.firstOrNull { it.deviceId.value == recipient.id }
                val net = engine.network
                if (endpoint != null && net != null) {
                    scope.launch {
                        net.connectManual(endpoint.hostAddress, endpoint.port)
                        engine.pairing.beginPair(recipient.id, recipient.name)
                    }
                } else {
                    engine.pairing.beginPair(recipient.id, recipient.name)
                }
                scope.launch {
                    snackbarHostState.showSnackbar(
                        message = "Initiating pairing with ${recipient.name}...",
                        duration = SnackbarDuration.Short,
                    )
                }
            }
        },
        onDismiss = onDismiss,
        onManualConnect = onManualConnect,
    )
}

@Composable
private fun DesktopShareManualConnectDialogHost(
    engine: DesktopEngine,
    chatRepository: com.transfer.flash.core.messaging.FlashChatRepository,
    pairing: FlashPairingCoordinator?,
    pendingDesktopShare: FlashSharePayloadUi?,
    snackbarHostState: SnackbarHostState,
    scope: kotlinx.coroutines.CoroutineScope,
    onDismiss: () -> Unit,
    onShareDelivered: (peerId: String) -> Unit,
    onStartPairing: (peerId: String, peerName: String) -> Unit,
    onSendFileToPeer: (
        peerId: String,
        peerName: String,
        isGroup: Boolean,
        uri: String,
        displayName: String,
        size: Long,
        mimeType: String,
        voiceDurationMs: Long,
        voiceAmplitudes: List<Int>,
    ) -> Unit,
) {
    val trustedPeers by remember(pairing) {
        pairing?.trustedPeers ?: MutableStateFlow<List<FlashTrustedPeer>>(emptyList())
    }.collectAsState()
    var shareManualConnecting by remember { mutableStateOf(false) }
    var shareManualError by remember { mutableStateOf<String?>(null) }
    FlashManualConnectDialog(
        onDismiss = {
            if (!shareManualConnecting) {
                shareManualError = null
                onDismiss()
            }
        },
        onConnect = { host, port ->
            shareManualConnecting = true
            shareManualError = null
            scope.launch {
                val net = engine.network
                if (net == null) {
                    shareManualConnecting = false
                    shareManualError = "Flash is still starting up. Try again in a moment."
                    return@launch
                }
                val result = net.connectManual(host, port)
                shareManualConnecting = false
                if (result is com.transfer.flash.core.common.result.FlashResult.Success) {
                    onDismiss()
                    val peerDevice = result.value.peer
                    val peerId = peerDevice.id.value
                    val peerName = peerDevice.friendlyName
                    val isTrusted = trustedPeers.any { it.id == peerId }
                    if (isTrusted) {
                        onShareDelivered(peerId)
                        pendingDesktopShare?.items?.forEach { item ->
                            onSendFileToPeer(
                                peerId,
                                peerName,
                                false,
                                item.uri,
                                item.name,
                                item.sizeBytes,
                                item.mimeType,
                                0L,
                                emptyList(),
                            )
                        }
                    } else {
                        onStartPairing(peerId, peerName)
                        engine.pairing.beginPair(peerId, peerName)
                        snackbarHostState.showSnackbar(
                            message = "Connected to $host:$port. Initiating pairing with $peerName...",
                            duration = SnackbarDuration.Short,
                        )
                    }
                } else {
                    shareManualError = "Couldn't connect to $host:$port. Check that Flash is open on the same network."
                }
            }
        },
        isConnecting = shareManualConnecting,
        errorMessage = shareManualError,
        onClearError = { shareManualError = null },
    )
}

private fun buildTrustedPeerRoster(
    trustedPeers: List<FlashTrustedPeer>,
): List<FlashCreateGroupPeerUi> = trustedPeers.map { trusted ->
    val initials = trusted.name.trim().split("\\s+".toRegex())
        .filter { it.isNotEmpty() }
        .take(2)
        .map { it.first().uppercaseChar().toString() }
        .joinToString("")
        .ifBlank { "?" }
    FlashCreateGroupPeerUi(
        id = trusted.id,
        name = trusted.name,
        initials = initials,
    )
}

private fun buildDesktopPairedRecipients(
    trustedPeers: List<FlashTrustedPeer>,
    discoveredEndpoints: List<FlashDiscoveredEndpoint>,
    activeSessions: Map<FlashDeviceId, FlashSession>,
): List<FlashShareRecipientUi> {
    val discoveredMap = discoveredEndpoints.associateBy { it.deviceId.value }
    val sessionPeerIds = activeSessions.keys.map { it.value }.toSet()
    return trustedPeers.map { trusted ->
        val endpoint = discoveredMap[trusted.id]
        val isOnline = endpoint != null || sessionPeerIds.contains(trusted.id)
        FlashShareRecipientUi(
            id = trusted.id,
            name = trusted.name,
            initials = FlashShareTargetMath.initialsFor(trusted.name),
            isOnline = isOnline,
            isGroup = false,
            isPaired = true,
            transport = endpoint?.transportType?.toDesktopTransport() ?: FlashNetworkTransport.Lan,
            deviceKind = FlashDeviceKind.UNKNOWN,
            subtitle = if (isOnline) null else "Offline",
        )
    }
}

private fun buildDesktopNearbyRecipients(
    discoveredEndpoints: List<FlashDiscoveredEndpoint>,
    trustedPeers: List<FlashTrustedPeer>,
): List<FlashShareRecipientUi> {
    val trustedIds = trustedPeers.mapTo(HashSet()) { it.id }
    return discoveredEndpoints
        .filterNot { ep -> trustedIds.contains(ep.deviceId.value) }
        .map { ep ->
            FlashShareRecipientUi(
                id = ep.deviceId.value,
                name = ep.friendlyName,
                initials = FlashShareTargetMath.initialsFor(ep.friendlyName),
                isOnline = true,
                isGroup = false,
                isPaired = false,
                transport = ep.transportType.toDesktopTransport(),
                deviceKind = ep.deviceKind,
                subtitle = "Available nearby",
            )
        }
        .distinctBy { it.id }
}

private fun buildDesktopRecentChatRecipients(
    items: List<com.transfer.flash.core.messaging.model.FlashChatListItemUi>,
): List<FlashShareRecipientUi> = items.take(5).map { chat ->
    FlashShareRecipientUi(
        id = chat.id,
        name = chat.title,
        initials = chat.avatarInitials,
        isOnline = chat.presence == FlashPeerPresence.Online,
        isGroup = chat.isGroup,
        isPaired = true,
        transport = FlashNetworkTransport.Lan,
        deviceKind = FlashDeviceKind.UNKNOWN,
        subtitle = if (chat.isGroup) "Group chat" else null,
    )
}

// OPT-O03-10: Dedicated settings destination isolating high-frequency background/telemetry flows
// (radioUiState at 1-5 Hz, hubDropped, hubSealingKeyState, orgLease, storage usage scan) from
// root DesktopShell so chats, navigation, and window resizing do not recompose when background flows tick.
@Composable
private fun DesktopSettingsDestination(
    engine: DesktopEngine,
    ready: Boolean,
    isActive: Boolean,
    themeMode: FlashThemeMode,
    onThemeModeSelected: (FlashThemeMode) -> Unit,
    enterpriseCredentials: com.transfer.flash.core.security.enterprise.EnrollmentCredentials?,
    hubStatusFlow: kotlinx.coroutines.flow.StateFlow<com.transfer.flash.core.enterprise.HubStatus?>,
    onEditDisplayName: () -> Unit,
    onOpenEncryption: () -> Unit,
    onOpenTrustedPeers: () -> Unit,
    snackbarHostState: SnackbarHostState,
    scope: kotlinx.coroutines.CoroutineScope,
    settingsScroll: androidx.compose.foundation.lazy.LazyListState,
    settingsNav: com.transfer.flash.ui.settings.FlashSettingsNavigation,
    tabBottomInset: androidx.compose.ui.unit.Dp,
    window: java.awt.Window?,
    radioGatewayController: com.transfer.flash.ui.radio.RadioGatewayController,
    showRadioGateway: Boolean,
    onOpenRadioGateway: () -> Unit,
    onCloseRadioGateway: () -> Unit,
    osReduceMotion: Boolean = false,
    orgController: com.transfer.flash.ui.orgs.FlashOrgOnboardingController? = null,
) {
    // UI-080: the waiting card's rows, and the 20 s poll while this tab shows the card.
    val orgSettings = com.transfer.flash.ui.orgs.rememberFlashOrgSettings(orgController, enterpriseCredentials != null)
    DesktopOrgCardVisibility(engine, "settings", isActive && orgSettings?.card?.kind == com.transfer.flash.ui.orgs.FlashOrgCardUi.Kind.WAITING)
    if (showRadioGateway) {
        com.transfer.flash.ui.radio.FlashRadioGatewayScreen(
            controller = radioGatewayController,
            onBack = onCloseRadioGateway,
            bottomInset = tabBottomInset,
        )
        return
    }
    val localFriendlyName by remember(engine, isActive) {
        if (isActive) engine.localFriendlyNameState else flowOf(engine.localFriendlyNameState.value)
    }.collectAsState(initial = engine.localFriendlyNameState.value)
    val deviceNameSyncState by remember(engine, isActive) {
        if (isActive) engine.deviceNameSyncState else flowOf(engine.deviceNameSyncState.value)
    }.collectAsState(initial = engine.deviceNameSyncState.value)
    val deviceNameSyncStatus = remember(deviceNameSyncState) {
        deviceNameSyncState.toFlashSettingsStatus()
    }
    val desktopSettings by remember(engine, isActive) {
        if (isActive) engine.settings else flowOf(engine.settings.value)
    }.collectAsState(initial = engine.settings.value)
    // Task 7a: the selected .flashtheme document drives the chips and the contrast notice here.
    val themePreset = remember(desktopSettings.themePreset) {
        FlashThemePresetCodec.decodeSelection(desktopSettings.themePreset)
    }
    // F6 / 2026-12-01: the imported library (up to FlashThemeLibrary.MAX_IMPORTED documents) is kept
    // separately from the active selection, so choosing a built-in never erases the user's themes.
    val importedThemePresets = remember(desktopSettings.themePresetImported) {
        FlashThemeLibrary.decodeImported(desktopSettings.themePresetImported)
    }
    val themePresetCatalog = remember(importedThemePresets) { FlashThemeLibrary.catalog(importedThemePresets) }
    val themePresetDark = FlashSettingsMath.resolveDarkTheme(
        mode = themeMode,
        systemDark = androidx.compose.foundation.isSystemInDarkTheme(),
    )
    val themePresetNotice = remember(themePreset, themePresetDark) {
        FlashThemeLibrary.clampNotice(themePreset, themePresetDark)
    }
    val pairing = remember(engine, ready) { engine.readyPairing }
    val trustedPeersCount by remember(pairing, isActive) {
        val source = pairing?.trustedPeers
        if (source != null && isActive) {
            source.map { it.size }.distinctUntilChanged()
        } else {
            flowOf(source?.value?.size ?: 0)
        }
    }.collectAsState(initial = pairing?.trustedPeers?.value?.size ?: 0)
    val hubStatus by remember(hubStatusFlow, isActive) {
        if (isActive) hubStatusFlow else flowOf(hubStatusFlow.value)
    }.collectAsState(initial = hubStatusFlow.value)
    var receivedBytes by remember { mutableStateOf<Long?>(null) }
    // The organisation hub (ADR-120): live status, previously linked groups and the content opt-in.
    val hubObject = remember(ready) { engine.enterpriseHub }
    // ADR-126: the sealing key state and the dropped-message counts for the connection details.
    val hubSealingKeyFallback = remember { kotlinx.coroutines.flow.MutableStateFlow(com.transfer.flash.core.enterprise.HubSealingKeyState.IDLE) }
    val hubSealingKeyState by (hubObject?.sealingKeys?.state ?: hubSealingKeyFallback).collectAsState()
    val hubSecurityCode = hubObject?.sealingKeys?.publishedFingerprint?.collectAsState()?.value
    val hubDroppedFlow = remember(engine, ready) { if (ready) engine.chats?.hubDropped else null }
    val hubDroppedFallback = remember { kotlinx.coroutines.flow.MutableStateFlow(com.transfer.flash.core.messaging.hub.HubDropCounts()) }
    val hubDropped by (hubDroppedFlow ?: hubDroppedFallback).collectAsState()
    val hubPreviousLinks by (hubObject?.trustStore?.previousHubLinks
        ?: remember { kotlinx.coroutines.flow.MutableStateFlow(null) }).collectAsState()
    val hubRelinkable = remember(hubObject, hubPreviousLinks, enterpriseCredentials) { hubObject?.relinkableGroups()?.size ?: 0 }
    val orgLeaseFlow = remember(engine, ready) {
        engine.orgPeerResolver?.lease ?: kotlinx.coroutines.flow.MutableStateFlow<com.transfer.flash.core.enterprise.OrgLease>(com.transfer.flash.core.enterprise.OrgLease.None)
    }
    val orgLease by orgLeaseFlow.collectAsState()
    val orgMismatchFlow = remember(engine, ready) {
        engine.orgPeerResolver?.identityMismatch ?: kotlinx.coroutines.flow.MutableStateFlow(false)
    }
    val orgIdentityMismatch by orgMismatchFlow.collectAsState()
    val orgTrustState = remember(orgLease, enterpriseCredentials, orgIdentityMismatch) {
        if (enterpriseCredentials == null) null
        else {
            val clockOk = (orgLease as? com.transfer.flash.core.enterprise.OrgLease.Expired)?.reason != com.transfer.flash.core.enterprise.ExpiredReason.CLOCK
            FlashHubStatusMath.orgTrustState(
                lease = orgLease,
                clockOk = clockOk,
                hubSupports = true,
                identityMismatch = orgIdentityMismatch,
                nowMs = System.currentTimeMillis(),
            )
        }
    }
    var isEnrollingDevice by remember { mutableStateOf(false) }
    var enrollDeviceError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(engine, ready, desktopSettings.saveLocation) {
        if (ready) receivedBytes = withContext(Dispatchers.IO) { DesktopHelpers.receivedFilesBytes(engine) }
    }
    val radioUiState by radioGatewayController.state.collectAsState()
    val trayAvailable = remember { java.awt.SystemTray.isSupported() }
    // "Calls only through a relay": whether the hub offers any TURN relay, read synchronously from the
    // cached ICE config (the suspending refresh belongs to the call path, never to composition).
    val hubIceConfigFallback = remember {
        kotlinx.coroutines.flow.MutableStateFlow<com.transfer.flash.core.hubprotocol.rest.HubIceConfigDto?>(null)
    }
    val hubIceConfig by (hubObject?.callIceConfig ?: hubIceConfigFallback).collectAsState()
    val relayAvailable = hubIceConfig?.let { cfg ->
        cfg.offLanCallingSupported && cfg.iceServers.any { server ->
            server.urls.any { url ->
                url.startsWith("turn:", ignoreCase = true) || url.startsWith("turns:", ignoreCase = true)
            }
        }
    } == true
    val defaultDensity = FlashChatDensity.resolve(null, true, 0f, FlashTheme.ultraLowUi)
    val settings = remember(
        engine, ready, receivedBytes, themeMode, trustedPeersCount, desktopSettings, defaultDensity,
        localFriendlyName, deviceNameSyncStatus, enterpriseCredentials, hubStatus, hubRelinkable,
        hubSealingKeyState, hubSecurityCode, hubDropped, orgTrustState, radioUiState.enabled, relayAvailable
    ) {
        FlashSettingsModel(
            displayName = localFriendlyName,
            deviceNameSyncStatus = deviceNameSyncStatus,
            deviceIdShort = engine.localDeviceId.take(8).ifBlank { "00000000" },
            appVersion = engine.appVersionName,
            protocolVersion = engine.protocolVersionLabel,
            receivedFilesBytes = receivedBytes,
            trustedPeerCount = trustedPeersCount,
            themeMode = themeMode,
            themePresets = themePresetCatalog.map { it.name },
            selectedThemePreset = themePreset?.name,
            themePresetCatalog = themePresetCatalog,
            deletableThemePresets = importedThemePresets.mapTo(HashSet()) { it.name },
            // Desktop has no wallpaper palette, but the switch must still not read ON under a preset.
            dynamicAccentBlockedBy = themePreset?.name,
            chromeGlass = desktopSettings.chromeGlass,
            uiScale = desktopSettings.uiScale,
            motionPreference = FlashMotionPreference.fromToken(desktopSettings.reduceMotionOverride),
            chatTextScale = desktopSettings.chatTextScale,
            doubleTapReact = desktopSettings.doubleTapReact,
            quickReactions = desktopSettings.quickReactions,
            sendByEnter = desktopSettings.sendByEnter,
            folderLayout = FlashFolderLayout.stored(desktopSettings.folderLayout),
            powerSaverEffects = FlashPowerSaverEffects.stored(desktopSettings.powerSaverEffects),
            chatListDensity = FlashChatDensity.stored(desktopSettings.chatListDensity),
            defaultChatDensity = defaultDensity,
            systemReduceMotion = osReduceMotion,
            discoveryMode = desktopSettings.discoveryMode.name,
            lastVisibleMode = desktopSettings.lastVisibleMode.name,
            windowsContextMenu = desktopSettings.windowsContextMenu,
            showWindowsContextMenu = WindowsContextMenuManager.isSupported,
            dynamicAccent = desktopSettings.dynamicAccent,
            autoDownloadVoice = desktopSettings.autoDownloadVoice,
            autoDownloadImage = desktopSettings.autoDownloadImage,
            autoDownloadVideo = desktopSettings.autoDownloadVideo,
            autoDownloadFile = desktopSettings.autoDownloadFile,
            prioritiseVoiceQuality = desktopSettings.prioritiseVoiceQuality,
            smallerVideoForMany = desktopSettings.smallerVideoForMany,
            callsRelayOnly = desktopSettings.callsRelayOnly,
            relayAvailable = relayAvailable,
            performanceMode = desktopSettings.performanceMode,
            detectedPerformanceMode = DesktopPerformance.detected.mode,
            backgroundTransfers = desktopSettings.closeToTray,
            backgroundTransfersDefault = DesktopSettings().closeToTray,
            saveLocationLabel = desktopSettings.saveLocation ?: engine.canonicalRoot.absolutePath,
            swarmHelpShare = desktopSettings.swarmHelpShare,
            swarmKeepFinishedFiles = desktopSettings.swarmKeepFinishedFiles,
            swarmEnabled = desktopSettings.groupSwarmEnabled,
            launchAnimation = desktopSettings.launchAnimation,
            isEnterpriseEnrolled = enterpriseCredentials != null,
            enterpriseHubUrl = enterpriseCredentials?.hubUrl.orEmpty(),
            enterpriseDepartment = enterpriseCredentials?.department.orEmpty(),
            enterpriseRole = enterpriseCredentials?.role ?: "member",
            enterpriseRootFingerprint = enterpriseCredentials?.rootFingerprint.orEmpty(),
            hubStatus = hubStatus,
            hubContentViaHub = desktopSettings.hubContentViaHub,
            announcementNotifications = desktopSettings.announcementNotifications,
            notificationsEnabled = desktopSettings.showNotifications,
            notifyMessages = desktopSettings.notifyMessages,
            notifyMessageText = desktopSettings.notifyMessageText,
            notifyCalls = desktopSettings.notifyCalls,
            notifyTransfers = desktopSettings.notifyTransfers,
            notifyPairing = desktopSettings.notifyPairing,
            hubSealing = if (hubObject?.sealingKeys == null) null else com.transfer.flash.ui.settings.FlashHubSealingUi(
                keyState = hubSealingKeyState,
                unverified = hubDropped.unverified,
                readableOff = hubDropped.readableOff,
                stale = hubDropped.stale,
                securityCode = hubSecurityCode,
            ),
            hubRelinkableGroups = hubRelinkable,
            orgTrustState = orgTrustState,
            radioGatewayEnabled = radioUiState.enabled,
        )
    }

    val onEnrollDeviceAction: (String) -> Unit = enroll@{ link ->
        // An invite link while a request waits asks first (`ojr_pending_vs_invite`, the onboarding layer).
        if (orgController?.admitInvite(link) == false) return@enroll
        val invite = com.transfer.flash.core.hubprotocol.certs.EnrollmentInvite.parseOrNull(link)
        val hub = engine.enterpriseHub
        if (invite == null) {
            enrollDeviceError = "That is not an organisation link. Ask your administrator for a new one."
        } else if (hub == null) {
            enrollDeviceError = "Flash is still starting. Try again in a moment."
        } else {
            isEnrollingDevice = true
            enrollDeviceError = null
            scope.launch {
                val outcome = hub.enroll(invite)
                isEnrollingDevice = false
                when (outcome) {
                    is com.transfer.flash.core.enterprise.EnrollmentOutcome.Enrolled -> {
                        enrollDeviceError = null
                        snackbarHostState.showSnackbar(
                            "You joined ${outcome.credentials.hubName.ifBlank { "your organisation" }}",
                            duration = SnackbarDuration.Long,
                        )
                    }
                    is com.transfer.flash.core.enterprise.EnrollmentOutcome.Failed -> {
                        enrollDeviceError = com.transfer.flash.ui.settings.FlashHubStatusMath.enrollFailureText(outcome.reason)
                    }
                }
            }
        }
    }

    // F6: one import path for the paste dialog and the file picker, so both validate identically.
    // 2026-12-01: FlashThemeLibrary decides (BOM, built-in re-import, cap, same-name replace).
    fun saveThemeDocument(text: String, create: Boolean) {
        var feedback: String? = null
        engine.updateSettings {
            val importedThemePresets = FlashThemeLibrary.decodeImported(it.themePresetImported)
            val result = if (create) FlashColourTheme.insert(text, importedThemePresets)
                else FlashThemeLibrary.import(text, importedThemePresets)
            feedback = FlashThemeLibrary.importMessage(result)
            when (result) {
                is FlashThemeLibrary.ImportResult.Saved -> it.copy(
                    themePreset = FlashThemePresetCodec.encodeSelection(result.preset),
                    themePresetImported = FlashThemeLibrary.encodeImported(result.imported),
                )
                is FlashThemeLibrary.ImportResult.SelectBuiltIn ->
                    it.copy(themePreset = FlashThemePresetCodec.encodeSelection(result.preset))
                else -> it
            }
        }
        feedback?.let { message -> scope.launch { snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Short) } }
    }
    val importThemePresetText: (String) -> Unit = { saveThemeDocument(it, false) }

    FlashSettingsScreen(
        model = settings,
        onEditDisplayName = onEditDisplayName,
        onOpenEncryption = onOpenEncryption,
        onOpenTrustedPeers = onOpenTrustedPeers,
        onHapticsChanged = null,
        showHapticsToggle = false,
        onOpenBatterySettings = null,
        showBatteryOptimization = false,
        onThemeModeSelected = onThemeModeSelected,
        onDiscoveryModeChanged = { modeStr ->
            val mode = runCatching { FlashDiscoveryMode.valueOf(modeStr) }
                .getOrDefault(FlashDiscoveryMode.STANDARD)
            engine.setDiscoveryMode(mode)
        },
        onWindowsContextMenuChanged = { next ->
            scope.launch { engine.updateSettings { it.copy(windowsContextMenu = next) } }
        },
        onDynamicAccentChanged = { next ->
            scope.launch { engine.updateSettings { it.copy(dynamicAccent = next) } }
        },
        onSelectThemePreset = { name ->
            val selectedPreset = FlashThemeLibrary.resolve(name, importedThemePresets)
            scope.launch {
                engine.updateSettings { it.copy(themePreset = FlashThemePresetCodec.encodeSelection(selectedPreset)) }
            }
        },
        onImportThemePreset = importThemePresetText,
        onCreateThemePreset = { saveThemeDocument(it, true) },
        onDeleteThemePreset = { name ->
            scope.launch {
                engine.updateSettings {
                    val remaining = FlashThemeLibrary.delete(name, FlashThemeLibrary.decodeImported(it.themePresetImported))
                    val selectedName = FlashThemePresetCodec.decodeSelection(it.themePreset)?.name
                    it.copy(
                        themePresetImported = FlashThemeLibrary.encodeImported(remaining),
                        // Deleting the theme in use falls back to Default rather than keeping a ghost.
                        themePreset = if (selectedName == name) "" else it.themePreset,
                    )
                }
                snackbarHostState.showSnackbar("Deleted $name", duration = SnackbarDuration.Short)
            }
        },
        onChromeGlassChanged = { next ->
            scope.launch { engine.updateSettings { it.copy(chromeGlass = next) } }
        },
        // C1: a picked step applies at once (plan D3); the window's minimum size follows it.
        onUiScaleSelected = { scale -> engine.storeUiScale(scale) },
        onFolderLayoutChanged = { choice -> engine.updateSettings { it.copy(folderLayout = choice.token) } },
        onPowerEffectsChanged = { choice -> engine.updateSettings { it.copy(powerSaverEffects = choice.token) } },
        onChatDensityChanged = { choice ->
            engine.updateSettings { it.copy(chatListDensity = choice?.token.orEmpty()) }
        },
        onSendByEnterChanged = { choice ->
            scope.launch { engine.updateSettings { it.copy(sendByEnter = choice) } }
        },
        onQuickReactionsChanged = { choice ->
            scope.launch { engine.updateSettings { it.copy(quickReactions = choice) } }
        },
        onDoubleTapReactChanged = { choice ->
            scope.launch { engine.updateSettings { it.copy(doubleTapReact = choice) } }
        },
        onChatTextScaleChanged = { choice ->
            scope.launch { engine.updateSettings { it.copy(chatTextScale = choice) } }
        },
        onMotionPreferenceSelected = { preference ->
            scope.launch { engine.updateSettings { it.copy(reduceMotionOverride = preference.token) } }
        },
        onPickThemeFile = {
            val chooser = javax.swing.JFileChooser().apply {
                dialogTitle = "Import a Flash theme"
                fileFilter = javax.swing.filechooser.FileNameExtensionFilter(
                    "Flash theme (*.flashtheme)",
                    "flashtheme",
                    "json",
                )
            }
            if (chooser.showOpenDialog(window) == javax.swing.JFileChooser.APPROVE_OPTION) {
                val file = chooser.selectedFile
                if (file != null) {
                    scope.launch {
                        val text = withContext(Dispatchers.IO) {
                            // Fix 8 (2026-12-01): read at most MAX_BYTES + 1 bytes whatever
                            // `file.length()` claims (a FIFO, a device or a growing file lies).
                            runCatching {
                                file.inputStream().use { input ->
                                    val limit = FlashThemePresetCodec.MAX_BYTES + 1
                                    val buffer = ByteArray(limit)
                                    var read = 0
                                    while (read < limit) {
                                        val n = input.read(buffer, read, limit - read)
                                        if (n < 0) break
                                        read += n
                                    }
                                    if (read > FlashThemePresetCodec.MAX_BYTES) null else buffer.decodeToString(0, read)
                                }
                            }.getOrNull()
                        }
                        if (text == null) {
                            snackbarHostState.showSnackbar(
                                "That file is too large or unreadable",
                                duration = SnackbarDuration.Short,
                            )
                        } else {
                            importThemePresetText(text)
                        }
                    }
                }
            }
        },
        onExportThemePreset = {
            val presetToExport = themePreset
            if (presetToExport == null) {
                scope.launch {
                    snackbarHostState.showSnackbar("Choose a preset to export first", duration = SnackbarDuration.Short)
                }
            } else {
                val safeName = presetToExport.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                val chooser = javax.swing.JFileChooser().apply {
                    dialogTitle = "Export Flash theme"
                    selectedFile = File("flash-theme-$safeName.flashtheme")
                    fileFilter = javax.swing.filechooser.FileNameExtensionFilter(
                        "Flash theme (*.flashtheme)",
                        "flashtheme",
                    )
                }
                if (chooser.showSaveDialog(window) == javax.swing.JFileChooser.APPROVE_OPTION) {
                    val target = chooser.selectedFile
                    if (target != null) {
                        val text = FlashThemePresetCodec.encode(presetToExport)
                        scope.launch {
                            // File I/O never runs on the Compose/AWT UI thread.
                            val written = withContext(Dispatchers.IO) {
                                runCatching { target.writeText(text) }.isSuccess
                            }
                            snackbarHostState.showSnackbar(
                                if (written) "Theme saved" else "Can't write that file",
                                duration = SnackbarDuration.Short,
                            )
                        }
                    }
                }
            }
        },
        themePresetNotice = themePresetNotice,
        onAutoDownloadVoiceChanged = { next ->
            scope.launch { engine.updateSettings { it.copy(autoDownloadVoice = next) } }
        },
        onAutoDownloadImageChanged = { next ->
            scope.launch { engine.updateSettings { it.copy(autoDownloadImage = next) } }
        },
        onAutoDownloadVideoChanged = { next ->
            scope.launch { engine.updateSettings { it.copy(autoDownloadVideo = next) } }
        },
        onAutoDownloadFileChanged = { next ->
            scope.launch { engine.updateSettings { it.copy(autoDownloadFile = next) } }
        },
        onPrioritiseVoiceQualityChanged = { next ->
            scope.launch { engine.updateSettings { it.copy(prioritiseVoiceQuality = next) } }
        },
        onSmallerVideoForManyChanged = { next ->
            scope.launch { engine.updateSettings { it.copy(smallerVideoForMany = next) } }
        },
        onCallsRelayOnlyChanged = { next ->
            // Applies to the NEXT call (a live connection latches its candidate pool, JSEP).
            scope.launch { engine.updateSettings { it.copy(callsRelayOnly = next) } }
        },
        onPerformanceModeSelected = { next ->
            scope.launch { engine.updateSettings { it.copy(performanceMode = next) } }
        },
        onBackgroundTransfersChanged = { next ->
            scope.launch { engine.updateSettings { it.copy(closeToTray = next) } }
        },
        backgroundListenTitle = "Close to tray",
        backgroundListenSubtitle = if (trayAvailable) {
            "Closing the window keeps Flash running in the notification area"
        } else {
            "This desktop has no notification area, so closing the window quits Flash"
        },
        backgroundListenEnabled = trayAvailable,
        navigation = settingsNav,
        showNotificationMaster = true,
        onNotificationSettingChanged = { setting, on -> engine.updateSettings { it.withNotification(setting, on) } },
        // No desktop system hands Flash a wallpaper palette, so the switch would change nothing.
        showWallpaperColours = false,
        onSwarmHelpShareChanged = { next ->
            scope.launch { engine.updateSettings { it.copy(swarmHelpShare = next) } }
        },
        onSwarmKeepFinishedFilesChanged = { next ->
            scope.launch { engine.updateSettings { it.copy(swarmKeepFinishedFiles = next) } }
        },
        onSwarmEnabledChanged = { next ->
            scope.launch { engine.updateSettings { it.copy(groupSwarmEnabled = next) } }
        },
        onLaunchAnimationChanged = { next ->
            scope.launch { engine.updateSettings { it.copy(launchAnimation = next) } }
        },
        onPickSaveLocation = {
            val chooser = javax.swing.JFileChooser().apply {
                fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY
                dialogTitle = "Select Received Files Folder"
                currentDirectory = engine.canonicalRoot
            }
            if (chooser.showOpenDialog(window) == javax.swing.JFileChooser.APPROVE_OPTION) {
                val selectedFile = chooser.selectedFile
                if (selectedFile != null && selectedFile.isDirectory) {
                    scope.launch {
                        engine.updateSettings { it.copy(saveLocation = selectedFile.absolutePath) }
                        receivedBytes = withContext(Dispatchers.IO) {
                            DesktopHelpers.receivedFilesBytes(engine)
                        }
                    }
                }
            }
        },
        onRefreshStorageUsage = {
            scope.launch {
                receivedBytes = withContext(Dispatchers.IO) {
                    DesktopHelpers.receivedFilesBytes(engine)
                }
            }
        },
        onClearReceivedFiles = {
            scope.launch {
                val result = withContext(Dispatchers.IO) { DesktopHelpers.clearReceivedFiles(engine) }
                receivedBytes = withContext(Dispatchers.IO) {
                    DesktopHelpers.receivedFilesBytes(engine)
                }
                if (result.failedCount > 0) {
                    val label = if (result.failedCount == 1) "1 file is still open in another app and couldn't be removed." else "${result.failedCount} files are still open in another app and couldn't be removed."
                    snackbarHostState.showSnackbar(label, duration = SnackbarDuration.Long)
                }
            }
        },
        onEnrollDevice = onEnrollDeviceAction,
        orgJoin = orgSettings,
        onOrgCardAction = orgController?.let { controller ->
            {
                controller.cardAction { text -> scope.launch { snackbarHostState.showSnackbar(text) } }
            }
        },
        onFindOrganisation = orgController?.let { controller -> { controller.openList(fromChooser = false) } },
        orgLogoFiles = orgController?.logoFiles,
        // Desktop has no debug build type, so no override row (M7 decision 2).
        masterOverride = null,
        onEditMasterOverride = null,
        onDisconnectEnterprise = {
            scope.launch {
                val result = engine.enterpriseHub?.unenrol()
                snackbarHostState.showSnackbar(
                    if (result == null) "Flash is still starting. Try again in a moment."
                    else com.transfer.flash.ui.settings.FlashHubStatusMath.unenrolText(result),
                    duration = SnackbarDuration.Short,
                )
            }
        },
        onLoadApprovals = {
            (engine.enterpriseHub?.pendingApprovals() as? com.transfer.flash.core.common.result.FlashResult.Success)?.value
        },
        onApprove = { approval ->
            engine.enterpriseHub?.approve(approval) is com.transfer.flash.core.common.result.FlashResult.Success
        },
        onRetryHub = { engine.enterpriseHub?.retryNow() },
        onDismissHubRevoked = { engine.enterpriseHub?.dismissRevokedNotice() },
        onSetHubContentViaHub = { enabled -> engine.updateSettings { it.copy(hubContentViaHub = enabled) } },
        onAnnouncementNotificationsChanged = { enabled -> engine.updateSettings { it.copy(announcementNotifications = enabled) } },
        onRestoreHubGroups = {
            scope.launch {
                val restored = engine.enterpriseHub?.relinkPreviousGroups() ?: 0
                snackbarHostState.showSnackbar(
                    if (restored == 1) "Restored 1 group" else "Restored $restored groups",
                    duration = SnackbarDuration.Short,
                )
            }
        },
        onForgetHubGroups = { scope.launch { engine.enterpriseHub?.forgetPreviousGroups() } },
        isEnrollingDevice = isEnrollingDevice,
        enrollDeviceError = enrollDeviceError,
        onOpenRadioGateway = onOpenRadioGateway,
        radioGatewayController = radioGatewayController,
        modifier = Modifier.fillMaxSize(),
        listState = settingsScroll,
        bottomInset = tabBottomInset,
    )
}

internal fun DeviceNameSyncState.toFlashSettingsStatus(): FlashDeviceNameSyncStatus = when (this) {
    DeviceNameSyncState.IDLE -> FlashDeviceNameSyncStatus.IDLE
    DeviceNameSyncState.QUEUED -> FlashDeviceNameSyncStatus.QUEUED
    DeviceNameSyncState.ADMIN_LOCKED -> FlashDeviceNameSyncStatus.ADMIN_LOCKED
}

internal fun isDesktopGroupInviteLink(invite: String): Boolean =
    com.transfer.flash.core.common.protocol.InviteAppLink.isGroupInvite(invite) ||
        com.transfer.flash.core.common.protocol.InviteAppLink.unwrap(invite)?.let(
            com.transfer.flash.core.common.protocol.InviteAppLink::isGroupInvite,
        ) == true

/** Whether a hub ICE configuration offers a TURN relay (`turn:`/`turns:`). */
private fun com.transfer.flash.core.hubprotocol.rest.HubIceConfigDto?.hasTurnRelay(): Boolean =
    this?.iceServers.orEmpty().any { server ->
        server.urls.any { url ->
            url.startsWith("turn:", ignoreCase = true) || url.startsWith("turns:", ignoreCase = true)
        }
    }

/** Reports [screen]'s waiting card to the engine while [visible], so polling runs every 20 s (M7 decision 6). */
@Composable
private fun DesktopOrgCardVisibility(engine: DesktopEngine, screen: String, visible: Boolean) {
    DisposableEffect(engine, screen, visible) {
        engine.setOrgJoinScreenVisible(screen, visible)
        onDispose { engine.setOrgJoinScreenVisible(screen, false) }
    }
}

/**
 * UI-080 over the desktop shell: the first-run chooser, the list, the join sheet and the invite-or-wait question. Its own
 * composable so the state it reads recomposes this layer only, never the whole shell.
 */
@Composable
private fun DesktopOrgOnboardingHost(
    engine: DesktopEngine,
    controller: com.transfer.flash.ui.orgs.FlashOrgOnboardingController,
    currentOrg: String?,
    splashSettled: Boolean,
    onInvite: (String) -> Unit,
    onLeave: () -> Unit,
) {
    val chooserSeen by remember(engine) { engine.settings.map { it.orgChooserSeen }.distinctUntilChanged() }
        .collectAsState(initial = true)
    val pending by controller.onboarding.flow.pending.collectAsState()
    val deviceName by engine.localFriendlyNameState.collectAsState()
    com.transfer.flash.ui.orgs.FlashOrgOnboardingLayer(
        controller = controller,
        showChooser = com.transfer.flash.ui.orgs.FlashOrgJoinMath.shouldShowChooser(
            masterConfigured = true,
            chooserSeen = chooserSeen,
            enrolled = currentOrg != null,
            hasPendingRequest = pending != null,
            splashSettled = splashSettled,
        ),
        onChooserAnswered = { engine.updateSettings { it.copy(orgChooserSeen = true) } },
        onInvite = { onInvite("") },
        deviceName = deviceName,
        currentOrg = currentOrg,
        onLeave = onLeave,
        // The request is already cancelled: the invite dialog opens with the link so the person confirms it.
        onUseInvite = onInvite,
    )
}
