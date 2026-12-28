package com.transfer.flash.ui.chat

import com.transfer.flash.ui.settings.FlashEnterMode
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.transfers.FlashCancelCopy
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashShapes
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.theme.FlashText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.transfer.flash.core.common.model.FlashPeerPresence
import com.transfer.flash.core.common.model.FlashRadioPolicy
import com.transfer.flash.core.messaging.model.FlashConversationUiState
import com.transfer.flash.core.messaging.model.FlashFileTransferStatus
import com.transfer.flash.core.messaging.model.FlashGroupHistoryUi
import com.transfer.flash.core.messaging.model.FlashGroupMemberUi
import com.transfer.flash.core.messaging.model.FlashGroupSyncUi
import com.transfer.flash.core.messaging.model.FlashHubNoticeUi
import com.transfer.flash.core.messaging.model.FlashFileAttachmentUi
import com.transfer.flash.core.messaging.model.FlashImageAttachmentUi
import com.transfer.flash.core.messaging.model.FlashMemberRole
import com.transfer.flash.core.messaging.model.FlashMessageInfoUi
import com.transfer.flash.core.common.model.FlashChatWallpaper
import com.transfer.flash.core.messaging.model.FlashMessageUi
import com.transfer.flash.core.messaging.model.FlashNetworkTransport
import com.transfer.flash.core.messaging.model.FlashQuotedReplyUi
import com.transfer.flash.core.messaging.model.FlashReaction
import com.transfer.flash.core.messaging.model.FlashSelfMembership
import com.transfer.flash.core.messaging.util.sampleFlashConversationState
import com.transfer.flash.ui.shims.FlashBackHandler
import com.transfer.flash.ui.shims.FlashPermission
import com.transfer.flash.ui.shims.FlashProgressiveMedia
import com.transfer.flash.ui.shims.rememberFlashCameraCaptureLauncher
import com.transfer.flash.ui.shims.rememberFlashClipboard
import com.transfer.flash.ui.shims.rememberFlashFilePickerLauncher
import com.transfer.flash.ui.shims.rememberFlashPermissionRequester
import com.transfer.flash.ui.shims.rememberFlashVoiceRecorder
import com.transfer.flash.ui.theme.FlashChromeGlassMode
import com.transfer.flash.ui.theme.FlashChromeGlassPolicy
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.ui.tooling.preview.Preview

private class FlashConversationDraftState(initialText: String = "") {
    var text by mutableStateOf(initialText)
}

private sealed interface FlashConversationConfirm {
    data class ClearConversation(val conversationId: String) : FlashConversationConfirm
    data class DeleteMessages(val messageIds: Set<String>) : FlashConversationConfirm
    data class DeleteForEveryone(val messageId: String) : FlashConversationConfirm
    data class RevokeTrust(val peerTitle: String) : FlashConversationConfirm
}

private data class ConfirmDialogSpec(
    val title: String,
    val body: String,
    val confirmLabel: String,
    val action: () -> Unit,
)

/** How often "typing…" is repeated while the composer holds text; the receiver forgets it after 6 s (TYPING_EXPIRY_MS). */
private const val TYPING_KEEPALIVE_MS: Long = 3_000L

@Composable
fun FlashConversationScreen(
    state: FlashConversationUiState,
    onBack: () -> Unit,
    /**
     * UI-032: legacy host hook for the peer-details affordance. The details are now shown by an
     * in-screen [FlashPeerDetailsSheet] driven by the header, so this defaults to a no-op; hosts
     * may still observe the tap. Trust status/revoke arrive via [isPeerTrusted]/[onRevokePeerTrust].
     */
    onOpenPeerDetails: () -> Unit = {},
    /** UI-032: whether the 1:1 peer is a paired/trusted device (drives the details sheet). */
    isPeerTrusted: Boolean = false,
    /** UI-032: drop the pairing for this peer, supplied by :app when [isPeerTrusted]. */
    onRevokePeerTrust: (() -> Unit)? = null,
    /** UI-031/UI-032: trigger interactive security code verification with the peer. */
    onVerifySecurityCodes: (() -> Unit)? = null,
    /** UI-031/UI-032: local device identity fingerprint for fingerprint comparison. */
    localFingerprint: String? = null,
    /** UI-031/UI-032: peer device identity fingerprint for fingerprint comparison. */
    peerFingerprint: String? = null,
    onSendText: (String) -> Unit,
    /**
     * Send a reply/quote (#8): body plus the quoted message's id and a short preview snapshot.
     * Defaults to routing through [onSendText] so lightweight callers/previews still send the body.
     */
    onSendReply: (text: String, replyToId: String, replyToPreview: String) -> Unit =
        { text, _, _ -> onSendText(text) },
    /**
     * Persist the current unsent composer text (#9) when leaving the screen, so it is restored via
     * [FlashConversationUiState.draftText] on the next open. Default no-op for previews.
     */
    onPersistDraft: (String) -> Unit = {},
    /**
     * Pin or unpin a message on this device (stored, so it survives leaving the chat; never sent to the peer or group).
     * Default no-op for previews: the pin then lasts only while the screen is open.
     */
    onSetMessagePinned: (messageId: String, pinned: Boolean) -> Unit = { _, _ -> },
    /**
     * Persist + broadcast a reaction toggle (#7). Defaults to no-op; the local optimistic update in
     * [toggleMessageReaction] still runs so the chip flips instantly regardless.
     */
    onToggleReaction: (messageId: String, emoji: String) -> Unit = { _, _ -> },
    /** Broadcast the local user's typing state for the live typing indicator (#11). */
    onTypingChanged: (Boolean) -> Unit = {},
    /** Persists the direct chat's outbound radio-fallback choice. */
    onSetRadioPolicy: (com.transfer.flash.core.common.model.FlashRadioPolicy) -> Unit = {},
    onAttachmentClick: () -> Unit,
    onSendFile: (uri: String, displayName: String, size: Long) -> Unit = { _, _, _ -> },
    /** Local-only tombstone used by the existing Delete action and multi-select toolbar. */
    onDeleteMessage: (Set<String>) -> Unit = {},
    /** Shared tombstone request; shown only for a locally authored focused message. */
    onDeleteMessageForEveryone: (messageId: String) -> Unit = {},
    /**
     * Open an attachment outside the in-app image viewer: video playback and generic files hand off
     * to the system via an ACTION_VIEW intent (wired in :app). Images keep the in-app viewer (B4).
     */
    onOpenAttachment: (localPath: String?, mimeType: String, fileName: String) -> Unit = { _, _, _ -> },
    /**
     * UI-018: save a viewed image to the device gallery (MediaStore). Wired in :app; default no-op
     * keeps previews inert.
     */
    onSaveImage: (uri: String?, mimeType: String) -> Unit = { _, _ -> },
    /**
     * UI-018: share a viewed image out via the system chooser (ACTION_SEND). Wired in :app; default
     * no-op keeps previews inert.
     */
    onShareImage: (uri: String?, mimeType: String) -> Unit = { _, _ -> },
    /**
     * Copies a received file of any type (a document, an APK) to the device's Downloads. Null hides
     * the menu item: a host whose received files are already in a folder the user can open passes null.
     */
    onSaveFile: ((localPath: String, mimeType: String, fileName: String) -> Unit)? = null,
    /**
     * B9: send a captured voice note. [localPath] is a `file://` URI to the recorded audio; the
     * host (:app) routes it through the transfer pipeline + writes a chat row (wired in MainActivity).
     */
    onSendVoiceMessage: (localPath: String, durationMs: Long, amplitudes: List<Int>) -> Unit = { _, _, _ -> },
    /**
     * Host-owned mic arbitration. Return an opaque lease id when capture is acquired, or null when
     * PTT/calling owns it; [onVoiceRecordingStopped] releases only that matching acquisition.
     */
    onVoiceRecordingStarting: () -> String? = { "preview" },
    onVoiceRecordingStopped: (String) -> Unit = {},
    /**
     * Accept a pending inbound file/video offer from within the chat bubble (Bug 3). [file.id] is
     * the wire transferId; the host (:app) routes it to the transfer repository's acceptIncoming.
     * Default no-op keeps previews inert.
     */
    onAcceptOffer: (transferId: String) -> Unit = {},
    /**
     * Decline a pending inbound file/video offer from within the chat bubble (Bug 3). [transferId]
     * routes to the transfer repository's declineIncoming. Default no-op keeps previews inert.
     */
    onDeclineOffer: (transferId: String) -> Unit = {},
    /**
     * Retry a failed attachment transfer from its chat bubble. [transferId] is the attachment id;
     * the host (:app) routes it to the transfer repository's resumeTransfer, which restarts the
     * send from whatever the receiver already has. Default no-op keeps previews inert.
     */
    onRetryTransfer: (transferId: String) -> Unit = {},
    /**
     * ERROR-089: retry a failed outgoing message from its chat bubble. [messageId] is the localId;
     * host routes it to [FlashChatRepository.retryMessage]. Default no-op keeps previews inert.
     */
    onRetryMessage: (messageId: String) -> Unit = {},
    /** Stop retrying one text that is awaiting a radio acknowledgement. */
    onStopRadioRetry: (messageId: String) -> Unit = {},
    /** Pause an active attachment transfer. */
    onPauseTransfer: (transferId: String) -> Unit = {},
    /** Resume a paused attachment transfer. */
    onResumeTransfer: (transferId: String) -> Unit = {},
    /** Cancel an in-flight attachment transfer. */
    onCancelTransfer: (transferId: String) -> Unit = {},
    /**
     * C7: start a voice call with the conversation's peer (1:1 only). The host (:app) routes this
     * to the engine's CallCoordinator + starts the call foreground service. Default no-op keeps
     * previews inert.
     */
    onStartCall: () -> Unit = {},
    /**
     * C7: start a video call with the conversation's peer (1:1 only). Default no-op keeps
     * previews inert.
     */
    onStartVideoCall: () -> Unit = {},
    /**
     * Whether the header's video button renders (Phase 33a). Defaulted true so existing
     * hosts are unchanged; a host that only implements voice calls passes false rather
     * than showing a button with nowhere to go.
     */
    showVideoCallAction: Boolean = true,
    /**
     * Joins an ongoing group call advertised by peer presence.
     */
    onJoinGroupCall: (callId: String, video: Boolean) -> Unit = { _, _ -> },
    /**
     * Re-arm the P2P link behind the connection banner's Retry button: the host (:app) restarts
     * discovery browsing and re-dials known peers. Returns false when the engine has not booted, so
     * the banner can say so instead of pretending. Default reports "nothing to retry".
     */
    onRetryConnection: () -> Boolean = { false },
    /**
     * Forward message text out of the app via the system chooser (ACTION_SEND). In-app forwarding
     * falls back to this when [forwardRecipients] is empty. Default no-op keeps previews inert.
     */
    /** Null on hosts with no system share sheet (desktop): the invite sheet then hides its Share button. */
    onShareText: ((String) -> Unit)? = null,
    /**
     * In-app forwarding candidate recipients (recent chats, groups, paired devices).
     */
    forwardRecipients: List<FlashShareRecipientUi> = emptyList(),
    /**
     * Optional separate list of recent chats for the in-app forward sheet. When empty, derived from [forwardRecipients].
     */
    forwardRecentChats: List<FlashShareRecipientUi> = emptyList(),
    /**
     * Optional separate list of paired devices for the in-app forward sheet. When empty, derived from [forwardRecipients].
     */
    forwardPairedDevices: List<FlashShareRecipientUi> = emptyList(),
    /**
     * Host callback when forwarding a payload to selected in-app recipients.
     */
    onForwardToRecipients: (recipients: List<FlashShareRecipientUi>, payload: FlashSharePayloadUi) -> Unit = { _, _ -> },
    /**
     * Group Phase D: add trusted peers to this group (empty members is a no-op). Default no-op
     * keeps previews inert; the host routes to the repository's addGroupMembers.
     */
    onAddGroupMembers: (groupId: String, memberIds: Set<String>) -> Unit = { _, _ -> },
    /**
     * Group Phase D: leave this group. Default no-op keeps previews inert; the host routes to the
     * repository's leaveGroup and navigates back on success.
     */
    onLeaveGroup: (groupId: String) -> Unit = {},
    /**
     * Option D (GO-23): Continue group under new ownership. Creates a new group with the active members
     * of [groupId] and navigates to it.
     */
    onContinueInNewGroup: ((groupId: String) -> Unit)? = null,
    /**
     * ADR-044 V2: run pairing with a group member the owner introduced (they show "Added by <owner>"). Null hides the
     * Verify action; the host routes to the same pairing flow as the Nearby screen.
     */
    onVerifyGroupMember: ((memberId: String, name: String) -> Unit)? = null,
    /**
     * ADR-044 V2 (E5): the owner of a v2 group removes a member, after a confirmation. Null hides the action; it is also
     * hidden unless the state says [FlashConversationUiState.canRemoveMembers]. The host routes to the repository's
     * removeGroupMember and reports a failure.
     */
    onRemoveGroupMember: ((groupId: String, memberId: String, name: String) -> Unit)? = null,
    /** ADR-063: Promote a member to admin in a v2 group (owner only). */
    onPromoteGroupAdmin: ((groupId: String, memberId: String) -> Unit)? = null,
    /** ADR-063: Demote an admin to regular member in a v2 group (owner only). */
    onDemoteGroupAdmin: ((groupId: String, memberId: String) -> Unit)? = null,
    /** ADR-063: Leave a group, optionally promoting a successor before leaving if owner. */
    onLeaveGroupWithSuccessor: ((groupId: String, successorId: String?) -> Unit)? = null,
    /**
     * UI-051 Message Info: live recipients (read / delivered / not yet) of one group message this device sent, from the
     * repository's `observeMessageInfo`. Null hides Message Info in a group (a host without the source); a one-to-one
     * chat never needs it, its single recipient is built from the bubble's own status.
     */
    observeMessageInfo: ((messageId: String) -> Flow<FlashMessageInfoUi?>)? = null,
    /**
     * Group Phase D: trusted peers that could be added to this group (host filters out current
     * members); drives the Add-members sheet's roster. Default empty keeps previews inert.
     */
    addablePeers: List<FlashCreateGroupPeerUi> = emptyList(),
    /**
     * Group Phase D: clear (hard-delete) this conversation, behind the direct-chat menu.
     * Default no-op keeps previews inert; the host routes to deleteConversations + nav back.
     */
    onClearConversation: (conversationId: String) -> Unit = {},
    /** Mark this conversation unread while keeping the thread open. */
    onMarkUnread: (conversationId: String) -> Unit = {},
    /** GM-10: approve a pending join request. */
    onApproveJoinRequest: ((groupId: String, subjectId: String) -> Unit)? = null,
    /** GM-10: refuse a pending join request. */
    onRefuseJoinRequest: ((groupId: String, subjectId: String) -> Unit)? = null,
    /** GM-10: update signed group settings. */
    onUpdateGroupSettings: ((groupId: String, joinPolicy: String?, inviteSharers: String?, maxMembers: Int?, swarmServing: Boolean?, membersMayAdd: Boolean?) -> Unit)? = null,
    /** GM-10: update device-local preferences. */
    onUpdateGroupPreferences: ((groupId: String, serveToGroup: Boolean?, serveWifiOnly: Boolean?, batteryThreshold: Int?, keepDays: Int?) -> Unit)? = null,
    /** GM-10: rotate group code. */
    onChangeGroupCode: ((groupId: String) -> Unit)? = null,
    /** ADR-100 / UI-057: the join card's "Catch up" (window in ms, whether file offers come too). */
    onChooseGroupHistory: ((groupId: String, windowMs: Long, includeFiles: Boolean) -> Unit)? = null,
    /** ADR-100 / UI-057: the join card's "Not now" / "OK". */
    onSkipGroupHistory: ((groupId: String) -> Unit)? = null,
    /** ADR-126: the user chose Continue on a changed colleague key; the host confirms the new sealing key. Null hides the choice. */
    onConfirmHubKeyChange: ((peerDeviceId: String, fingerprint: String) -> Unit)? = null,
    /** ADR-100 / UI-057: "Load older messages" in the group settings sheet. */
    onLoadOlderGroupHistory: ((groupId: String, windowMs: Long) -> Unit)? = null,
    /** ADR-100 / UI-057: an admin changes the signed history ceiling (a `GroupHistoryCeiling` name). */
    onSetGroupHistoryCeiling: ((groupId: String, ceiling: String) -> Unit)? = null,
    /** GM-10: request an invite link for sharing. */
    onRequestInviteLink: (suspend (groupId: String) -> String?)? = null,
    /** GM-10 (O-14): join a group from an inline invite link card. */
    onJoinInviteGroup: ((inviteUri: String) -> Unit)? = null,
    /**
     * Group Phase D: the id of the conversation this screen renders. Required for the group menu
     * actions (add members / leave) to address the right group; null keeps previews inert.
     */
    conversationId: String? = null,
    isEnterpriseEnrolled: Boolean = false,
    isLinkedToHub: Boolean = false,
    onToggleLinkToHub: ((Boolean) -> Unit)? = null,
    /**
     * ADR-355: the app-wide chat wallpaper. Presentation only; the host reads and writes the stored
     * value and passes it here. Default keeps every preview and older caller on the shipped surface.
     */
    chatWallpaper: FlashChatWallpaper = FlashChatWallpaper.Default,
    /** Local chat_text_scale preference. */
    chatTextScale: FlashChatTextScale = FlashChatTextScale.Normal,
    /** Local double_tap_react preference. */
    doubleTapReact: Boolean = true,
    /** Local quick_reactions preference. */
    quickReactions: List<String> = FlashQuickReactionsCodec.defaults,
    /** Local send_by_enter preference. */
    sendByEnter: FlashEnterMode = FlashEnterMode.Platform,
    /** ADR-355: the "Yours" ground, only read when [chatWallpaper] is Custom. */
    chatWallpaperCustom: String = FlashChatWallpaper.DefaultCustomColour,
    /** Null keeps the row visible but inert for previews. */
    onSetChatWallpaper: ((FlashChatWallpaper) -> Unit)? = null,
    onSetChatWallpaperCustom: ((String) -> Unit)? = null,
    localWallpaper: FlashWallpaperChoice? = null,
    lookControls: FlashLookControls? = null,
    photoHost: FlashPhotoHost? = null,
    onLocalWallpaper: ((FlashWallpaperChoice?) -> Unit)? = null,
    onGlobalWallpaper: ((FlashWallpaperChoice) -> Unit)? = null,
    /**
     * Task 7b: the optional per-conversation accent seed. The host reads it from the stored
     * `conversationId=#RRGGBB` map ([FlashChatAccentCodec]) and passes the decoded colour here; this
     * screen clamps it for the active theme ([FlashConversationAccentMath]) and tints the header
     * title, the group sender names and the incoming quoted-reply bar/sender only. Null (the
     * default) keeps today's rendering.
     */
    conversationAccent: Color? = null,
    /** Task 7b: the appearance sheet's conversation-colour chips. Null hides that section. */
    onConversationAccentChanged: ((Color?) -> Unit)? = null,
    /**
     * UI-024 upgrade: a message to open at, set when a global search result (or a file hit) is
     * tapped. The screen scrolls to it and pulses its bubble once; null renders the thread at the
     * newest position as before.
     */
    targetMessageId: String? = null,
    targetNonce: Int = 0,
    isPeerVerified: Boolean = isPeerTrusted,
    onVerifyPeerTrust: (() -> Unit)? = onVerifySecurityCodes,
    connectionTransport: FlashNetworkTransport = state.header.transport,
    onFindDevicesClick: (() -> Unit)? = null,
    localDeviceId: String? = null,
    /** OPT-O04-01 / P1-1: loads the next older page of local history near the top edge. */
    onLoadMoreHistory: (() -> Unit)? = null,
    /**
     * Task 4: a chunk-aware source for a video attachment whose file is still being received, keyed
     * by the attachment's local path. A null answer (the default, and every non-Android host) keeps
     * the existing behaviour: the card's tap asks for a finished file and cannot play a partial one.
     */
    progressiveFor: (String) -> FlashProgressiveMedia? = { null },
    /**
     * Task 4 (rotation-safe form): the same source keyed by the attachment/transfer id. A viewer
     * restored from saved state after a rotation still holds the partial path the file had while it
     * was arriving, while the transfer row already points at the published final file. The host
     * resolves the current path by id, so playback finds the file either way. Defaults to null for
     * every host that does not implement it.
     */
    progressiveForTransfer: (String) -> FlashProgressiveMedia? = { null },
) {
    val motion = FlashTheme.motion
    val ultraLowUi = FlashTheme.ultraLowUi
    val minimalChrome = FlashTheme.minimalChrome
    // Task 7b: one clamp per theme for the whole screen. `FlashColors.withAccent` guarantees the
    // sender name keeps >= 4.5:1 on the incoming bubble in light and dark, so no colour maths is
    // repeated at the call sites below and null leaves the theme's own colours alone.
    val accentThemeColors = FlashTheme.colors
    val accentTokens = remember(conversationId, accentThemeColors, conversationAccent) {
        FlashConversationAccentMath.tokens(conversationAccent, accentThemeColors)
    }
    val coroutineScope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    // D7a: every transient message on this screen goes through one SnackbarHostState instead of the
    // 13 Toast.makeText calls it used to make. Dismissing the current message before showing the next
    // keeps Toast's newest-wins feel: SnackbarHostState otherwise queues, so a message raised while
    // another was showing would surface seconds after the action that caused it.
    val snackbarHostState = remember { SnackbarHostState() }
    fun showMessage(text: String) {
        coroutineScope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message = text, duration = SnackbarDuration.Short)
        }
    }

    val clipboard = rememberFlashClipboard()
    fun copyText(text: String) {
        clipboard.copy(text)
        showMessage("Copied to clipboard")
    }

    // Task 3.2: Staged attachments awaiting dispatch with optional message caption.
    var stagedAttachments by remember { mutableStateOf(emptyList<FlashShareItemUi>()) }

    // UI-012: system document picker for attachments. The shim resolves the display name + size from
    // the platform (content resolver on Android) and takes the persistable read grant, so the transfer
    // can still stream the file after this screen dies; the callback fires only when a file was picked.
    val filePicker = rememberFlashFilePickerLauncher { picked ->
        val ext = picked.name.substringAfterLast('.', "").lowercase()
        val mime = when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "heic", "heif" -> "image/heic"
            "mp4", "mkv", "mov", "webm" -> "video/mp4"
            "mp3", "m4a", "wav", "ogg", "aac" -> "audio/mp4"
            "3gp" -> "audio/3gpp"
            "pdf" -> "application/pdf"
            "txt" -> "text/plain"
            "zip" -> "application/zip"
            else -> "*/*"
        }
        val (updated, added) = FlashStagingMath.appendUpToLimit(
            stagedAttachments,
            FlashShareItemUi(
                uri = picked.uri,
                name = picked.name,
                sizeBytes = picked.size,
                mimeType = mime,
            ),
        )
        stagedAttachments = updated
        if (!added) {
            showMessage("Maximum ${FlashStagingMath.MAX_STAGED_ATTACHMENTS} attachments at once")
        }
    }

    val cameraLauncher = rememberFlashCameraCaptureLauncher(
        onCaptured = { captured ->
            val (updated, added) = FlashStagingMath.appendUpToLimit(
                stagedAttachments,
                FlashShareItemUi(
                    uri = captured.uri,
                    name = captured.name,
                    sizeBytes = captured.size,
                    mimeType = "image/jpeg",
                ),
            )
            stagedAttachments = updated
            if (!added) {
                showMessage("Maximum ${FlashStagingMath.MAX_STAGED_ATTACHMENTS} attachments at once")
            }
        },
        onFailure = { message -> showMessage(message) },
    )

    // B9: real microphone capture for voice messages. The recorder lives at screen scope so its
    // encoder survives the composer's gesture recompositions; released when the screen leaves.
    val voiceRecorder = rememberFlashVoiceRecorder()
    var voiceRecordingLeaseId by remember { mutableStateOf<String?>(null) }
    fun releaseVoiceRecordingLease() {
        val leaseId = voiceRecordingLeaseId ?: return
        voiceRecordingLeaseId = null
        onVoiceRecordingStopped(leaseId)
    }
    DisposableEffect(voiceRecorder) {
        onDispose {
            voiceRecorder.cancel()
            releaseVoiceRecordingLease()
        }
    }
    // Microphone access is requested lazily on the first hold. We can't retroactively start the
    // capture the user just attempted, so a granted result simply enables the next hold to record.
    val permissions = rememberFlashPermissionRequester()
    val uriHandler = LocalUriHandler.current

    // OPT-O24-01: the optimistic echo overlays the outbox row while the SQLite write and the Room
    // emit are still in flight. It is presentation only — the durable row is still written by
    // onSendText / onSendReply below, and nothing here claims a message was stored.
    var pendingOptimisticEchoes by remember(conversationId) { mutableStateOf<List<FlashOptimisticEcho>>(emptyList()) }
    // F3 (review 2026-12-17): reaction toggles not yet echoed by the durable list. A reseed (any new message or status)
    // used to drop them until the echo arrived, so the reaction blinked off or reverted on a slow write.
    var pendingReactions by remember(conversationId) { mutableStateOf<Map<String, Map<String, Boolean>>>(emptyMap()) }
    var localMessages by remember(state.messages) { mutableStateOf(FlashPendingReactions.apply(state.messages, pendingReactions)) }
    fun toggleReactionLocally(messageId: String, emoji: String) {
        val updated = toggleMessageReaction(localMessages, messageId, emoji)
        localMessages = updated
        val selfNow = updated.firstOrNull { it.id == messageId }?.reactions?.any { it.emoji == emoji && it.isSelfReacted } ?: return
        pendingReactions = FlashPendingReactions.record(pendingReactions, messageId, emoji, selfNow)
    }
    LaunchedEffect(state.messages) {
        if (pendingReactions.isNotEmpty()) pendingReactions = FlashPendingReactions.settle(state.messages, pendingReactions)
    }
    // The echoes and the rows are combined in the same derivation that renders the list, so an echo
    // and its own durable row can never be on screen in the same frame. `localMessages` is the durable
    // list (a local reaction toggle never changes ids), and it is a key, so the captured list cannot
    // be stale.
    val displayedMessages = remember(localMessages, pendingOptimisticEchoes) {
        // Integrator: only concatenate when an echo is actually unmatched. `localMessages + emptyList()`
        // still copies the whole thread, and this derivation runs on every Room emission — with echoes
        // in flight almost never and the thread potentially thousands of rows, the copy was the common
        // case and the echoes the rare one.
        val unmatched = FlashOptimisticEchoMath.unmatched(localMessages, pendingOptimisticEchoes)
        if (unmatched.isEmpty()) localMessages else localMessages + unmatched.map { it.message }
    }

    // Retire echoes whose row has arrived. The list is already correct without this — the effect only
    // keeps the echo state from growing, and stops a retired echo from coming back if its row is later
    // deleted.
    LaunchedEffect(state.messages, pendingOptimisticEchoes) {
        if (pendingOptimisticEchoes.isEmpty()) return@LaunchedEffect
        val remaining = FlashOptimisticEchoMath.unmatched(localMessages, pendingOptimisticEchoes)
        if (remaining.size != pendingOptimisticEchoes.size) {
            pendingOptimisticEchoes = remaining
        }
    }

    val draftState = remember { FlashConversationDraftState() }
    // #11: whether we've told the peer we're currently typing, so we only send on transitions.
    var isTypingSignalled by remember { mutableStateOf(false) }

    // #9: seed the composer from the persisted draft the first time it arrives (and the user has
    // not started typing). Keyed on the restored text so a late-arriving draft flow still lands.
    LaunchedEffect(state.draftText) {
        if (draftState.text.isEmpty() && state.draftText.isNotEmpty()) {
            draftState.text = state.draftText
        }
    }
    // Persist the in-progress composer text when the screen leaves (navigation / process death).
    // OPT-O03-03: The dispose closure reads directly from stable draftState rather than
    // reading draft snapshot state in the root ConversationScreen composition scope.
    DisposableEffect(draftState) {
        onDispose { onPersistDraft(draftState.text) }
    }
    // Back: the host closes the repository's active conversation inside onBack, after which the typing signal (and, before the
    // draft became id-aware, the draft) could no longer be sent. So stop typing first, then leave.
    val latestOnTypingChanged by rememberUpdatedState(onTypingChanged)
    val leaveConversation: () -> Unit = {
        if (isTypingSignalled) {
            isTypingSignalled = false
            latestOnTypingChanged(false)
        }
        onBack()
    }
    // 4: the receiver expires "typing…" after 6 s, so a long message needs the signal repeated while it is being written.
    LaunchedEffect(isTypingSignalled) {
        while (isTypingSignalled) {
            delay(TYPING_KEEPALIVE_MS)
            if (isTypingSignalled) latestOnTypingChanged(true)
        }
    }
    var focusedMessage by remember { mutableStateOf<FlashMessageUi?>(null) }
    var pendingLinkConfirm by remember { mutableStateOf<FlashLinkConfirmationUi?>(null) }
    var emojiPickerMessage by remember { mutableStateOf<FlashMessageUi?>(null) }
    var reactionDetailsTarget by remember { mutableStateOf<Pair<FlashMessageUi, String?>?>(null) }
    // UI-051: the message whose info sheet is open (its id, so the content follows the live list).
    var messageInfoId by remember { mutableStateOf<String?>(null) }
    val messageInfoOffered = !state.header.isGroup || observeMessageInfo != null
    var replyingToMessage by remember { mutableStateOf<FlashMessageUi?>(null) }
    var highlightedMessageId by remember { mutableStateOf<String?>(null) }
    var selectedMessageIds by remember { mutableStateOf(emptySet<String>()) }
    var showAttachmentSheet by remember { mutableStateOf(false) }
    var mediaViewerVisible by rememberSaveable { mutableStateOf(false) }
    var mediaViewerItems by rememberSaveable(stateSaver = FlashMediaViewerItemsSaver) {
        mutableStateOf(emptyList())
    }
    var mediaViewerStartIndex by rememberSaveable { mutableStateOf(0) }
    // T8 / TGFIX-CHAT-05/-09: the measured rows and photo tiles of THIS conversation - keyed by
    // (message id, tile index) and by image id, bounded, and forgotten when a row scrolls out. The
    // viewer's current page resolves its thumbnail with `chatGeometry.boundsForImage(image.id)`.
    val chatGeometry = remember(conversationId) { FlashChatGeometry() }
    var pendingViewerOrigin by remember { mutableStateOf<Rect?>(null) }
    // T8: send morph and reaction flight geometry, all measured rather than guessed.
    var composerBounds by remember { mutableStateOf<Rect?>(null) }
    var sendMorph by remember(conversationId) { mutableStateOf<SendMorphToken?>(null) }
    var reactionFlights by remember(conversationId) { mutableStateOf<List<FlashReactionFlight>>(emptyList()) }
    val emojiBounds = remember { mutableMapOf<String, Rect>() }
    // The content Box's window origin: the overlays below position with window coordinates, but
    // they draw inside this Box, which starts under the header.
    var contentOrigin by remember { mutableStateOf(Offset.Zero) }

    // T8: one reaction glyph flies from the tapped emoji to the bubble. Gated on the same
    // reduced-motion / ultra-low rules as the rest of the motion language; missing geometry skips it.
    fun launchReactionFlight(messageId: String, emoji: String, from: Rect?) {
        if (motion.reduceMotion || ultraLowUi) return
        // TGFIX-CHAT-09: a member of an album lands on its own tile; anything else on its row.
        val target = FlashReactionFlightMath.landingPoint(chatGeometry, messageId) ?: return
        val start = from?.center ?: return
        reactionFlights = FlashReactionFlightMath.add(
            reactionFlights,
            FlashReactionFlight(
                emoji = emoji,
                from = start,
                to = target,
                startedAtMs = reactionFlightNowMs(),
                targetMessageId = messageId,
            ),
        )
    }
    // Task 4: one place that opens the viewer on a video card, so the plain tap and the
    // progressive-probe tap cannot build different items.
    val openVideoViewer: (FlashFileAttachmentUi, Boolean) -> Unit = { file, isMine ->
        // A file card has no measured tile, and an older image's origin must not leak into it.
        pendingViewerOrigin = null
        mediaViewerItems = listOf(
            FlashMediaViewerItem(
                image = FlashImageAttachmentUi(
                    id = file.id,
                    uri = file.localUri,
                    thumbUri = file.localUri,
                    mimeType = file.mimeType,
                    isVideo = true,
                ),
                senderName = file.name,
                timeLabel = "",
                // ERROR-1072: a receive in progress is never handed to the plain player.
                arriving = !isMine && file.transferStatus == FlashFileTransferStatus.Transferring,
            ),
        )
        mediaViewerStartIndex = 0
        mediaViewerVisible = true
    }

    // UI-029: group member sheet. The roster is derived from the live header (member initials +
    // online count), not from sample data — the older "demo roster" comment here was stale.
    // Known gap: the header carries initials only, so a member's row shows "AC" rather than
    // "Alex Chen" until the repository supplies full member names.
    var showGroupMembers by remember { mutableStateOf(false) }
    // Group Phase B: prefer the repository's real roster (names, online flags, roles). The
    // header-derived fallback keeps older states rendering instead of an empty sheet.
    val groupMembers = remember(state.members, state.header) {
        state.members.ifEmpty { groupMembersFromHeader(state.header) }
    }

    // UI-032: 1:1 peer details sheet (opened from the header avatar for non-group chats).
    var showPeerDetails by remember { mutableStateOf(false) }
    // ADR-355: the wallpaper picker, opened from the conversation menu.
    var showChatAppearance by remember { mutableStateOf(false) }
    // Task 3.3: Per-conversation shared content sheet.
    var showSharedContent by remember { mutableStateOf(false) }
    // Task 3.4: Pinned message banner.
    // Device-local pins (newest first). The stored list is the truth; the local copy makes a tap show at once and keeps a
    // host without storage working for the life of the screen.
    var pinnedMessageIds by remember { mutableStateOf(state.pinnedMessageIds) }
    LaunchedEffect(state.pinnedMessageIds) { pinnedMessageIds = state.pinnedMessageIds }
    var pinBannerIndex by remember { mutableStateOf(0) }
    val setPinned: (String, Boolean) -> Unit = { id, pinned ->
        pinnedMessageIds = if (pinned) listOf(id) + pinnedMessageIds.filter { it != id } else pinnedMessageIds - id
        onSetMessagePinned(id, pinned)
        showMessage(FlashPinnedMessageMath.toastText(pinned))
    }

    // UI-031: encryption trust sheet, opened from the header badge. Trust state comes from the
    // engine via isPeerTrusted (verified) + header.isEncrypted (channel encrypted). Groups keep
    // the legacy static lock (per-member verification isn't modeled yet).
    var showEncryptionSheet by remember { mutableStateOf(false) }
    var showFingerprintSheet by remember { mutableStateOf(false) }

    // Group Phase D: three-dot menu state. Items are derived per conversation type; a group with
    // only this device left (memberCount <= 1) cannot offer Leave.
    var menuExpanded by remember { mutableStateOf(false) }
    var showAddMembers by remember { mutableStateOf(false) }
    var showLeaveConfirm by remember { mutableStateOf(false) }
    var showGroupSettings by remember { mutableStateOf(false) }
    var showGroupInvite by remember { mutableStateOf(false) }
    var inviteUrl by remember { mutableStateOf<String?>(null) }
    var memberToRemove by remember { mutableStateOf<FlashGroupMemberUi?>(null) }
    var pendingCancelFileId by remember { mutableStateOf<String?>(null) }
    var pendingConfirm by remember { mutableStateOf<FlashConversationConfirm?>(null) }
    var pendingForwardPayload by remember { mutableStateOf<FlashSharePayloadUi?>(null) }
    val hubKeyNotice = state.hubNotice?.takeIf {
        FlashHubNoticeMath.needsDecision(it) && (conversationId == null || it.peerId == conversationId)
    }
    val scrollableHubNotice = state.hubNotice?.takeUnless(FlashHubNoticeMath::needsDecision)
    val hasScrollableBanners = (state.groupHistory != null && conversationId != null) || scrollableHubNotice != null
    val pendingHubFingerprint = hubKeyNotice?.pendingFingerprint
    var showHubKeyVerification by remember(conversationId, hubKeyNotice?.peerId, pendingHubFingerprint) {
        mutableStateOf(false)
    }
    val menuItems = if (state.header.isGroup) {
        FlashConversationMenuMath.groupItems(
            canLeave = state.header.memberCount > 1,
            isMember = state.selfMembership == FlashSelfMembership.Active,
            canAddMembers = state.canAddMembers,
            canContinueInNewGroup = state.canContinueInNewGroup && onContinueInNewGroup != null,
            canShareInvite = state.canShareInvite,
            isV2 = state.isGroupV2,
        )
    } else {
        FlashConversationMenuMath.directItems(canRevokeTrust = isPeerTrusted && onRevokePeerTrust != null)
    }
    val encryptionState = if (state.header.isGroup) {
        FlashEncryptionBadgeState.None
    } else {
        FlashEncryptionMath.badgeState(
            isEncrypted = state.header.isEncrypted,
            isVerified = isPeerVerified,
        )
    }

    // UI-023: in-chat search state.
    var isSearchActive by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var activeResultIndex by remember { mutableIntStateOf(-1) }
    // UI-023 upgrade: scope filter + the results drawer (list every match, not only a stepper).
    var searchScope by remember { mutableStateOf(FlashSearchScope.All) }
    var searchResultsExpanded by remember { mutableStateOf(false) }
    val searchHits = remember(searchQuery, localMessages, searchScope) {
        FlashChatSearchHits.hits(localMessages, searchQuery, searchScope)
    }
    val searchMatches = remember(searchHits) { searchHits.map { it.messageId } }

    fun closeSearch() {
        isSearchActive = false
        searchQuery = ""
        activeResultIndex = -1
        searchScope = FlashSearchScope.All
        searchResultsExpanded = false
    }

    val inSelectionMode = selectedMessageIds.isNotEmpty()

    // UI-030: connection health derived from header state. A Connecting peer still counts as one
    // known peer (ERROR-031): the repository now emits Connecting while a dropped session is being
    // re-established, and counting only Online/Typing collapsed that window straight to the
    // "Offline — no peers" banner, contradicting the "Connecting…" the header was showing.
    val connectionHealth = FlashNetworkStatusMath.resolveHealth(
        transport = state.header.transport,
        peerPresence = state.header.presence,
        peerCount = when (state.header.presence) {
            FlashPeerPresence.Online, FlashPeerPresence.Typing, FlashPeerPresence.Connecting,
            FlashPeerPresence.Reachable,
            // ADR-228: no session, but the peer is not "nobody reachable" either — a text still goes out,
            // so counting 0 would make the banner say "Searching for devices…" over a working path.
            FlashPeerPresence.RadioOnly -> 1
            else -> 0
        },
    )

    // Hardware back press exits media viewer → search → selection mode
    FlashBackHandler(enabled = mediaViewerVisible) {
        mediaViewerVisible = false
    }
    FlashBackHandler(enabled = isSearchActive && !mediaViewerVisible) {
        closeSearch()
    }
    FlashBackHandler(enabled = inSelectionMode && !isSearchActive && !mediaViewerVisible) {
        selectedMessageIds = emptySet()
    }

    // Auto-clear message highlight after 700ms pulse glow
    LaunchedEffect(highlightedMessageId) {
        if (highlightedMessageId != null) {
            delay(700L)
            highlightedMessageId = null
        }
    }

    val look = lookControls?.takeIf { !state.header.isGroup && it.peer == conversationId }
    val incomingLook = look?.takeIf { it.offer != null && it.repository.mayAcceptLook(it.peer) }
    val currentPeerTypingName = if (state.header.presence != FlashPeerPresence.Offline) {
        state.header.typingMemberNames.firstOrNull()
            ?: if (state.header.presence == FlashPeerPresence.Typing) state.header.title else null
    } else null

    fun jumpToMessage(targetId: String) {
        // The list renders ROWS, which may fold several photos into one item. Resolving the message
        // index directly against the message list would land on the wrong row (or past the end) in
        // any photo-heavy thread.
        val rows = FlashAlbumMath.buildRows(displayedMessages).asReversed()
        val targetIndex = FlashAlbumMath.rowIndexForMessage(rows, targetId)
        val scrollIndex = FlashChatScrollMath.targetScrollIndex(
            messageIndexInReversedList = targetIndex,
            hasTypingBubble = FlashChatScrollMath.hasTypingBubble(currentPeerTypingName) || incomingLook != null,
        )
        if (scrollIndex >= 0) {
            coroutineScope.launch {
                if (motion.reduceMotion) {
                    listState.scrollToItem(scrollIndex)
                } else {
                    // OPT-O04-07: When target distance > 15 items, pre-jump to within 10 items to prevent
                    // measuring and laying out hundreds of intervening items during fling animation.
                    val currentIndex = listState.firstVisibleItemIndex
                    val distance = kotlin.math.abs(scrollIndex - currentIndex)
                    if (distance > 15) {
                        val preJumpIndex = if (scrollIndex > currentIndex) scrollIndex - 10 else scrollIndex + 10
                        listState.scrollToItem(preJumpIndex)
                    }
                    listState.animateScrollToItem(scrollIndex)
                }
                highlightedMessageId = targetId
            }
        }
    }

    fun stepSearchResult(forward: Boolean) {
        if (searchMatches.isEmpty()) return
        activeResultIndex = FlashChatSearchMath.stepIndex(activeResultIndex, searchMatches.size, forward)
        searchMatches.getOrNull(activeResultIndex)?.let { jumpToMessage(it) }
    }

    // UI-024 upgrade: deep link from a global search result. The target may arrive before the
    // thread's first Room emission, so the effect waits until the message is actually present and
    // then jumps exactly once per target (new messages must not re-scroll the thread).
    var targetJumpDone by remember(targetMessageId, targetNonce) { mutableStateOf(false) }
    LaunchedEffect(targetMessageId, targetNonce, localMessages.size) {
        val target = targetMessageId ?: return@LaunchedEffect
        if (targetJumpDone || localMessages.none { it.id == target }) return@LaunchedEffect
        targetJumpDone = true
        jumpToMessage(target)
    }

    // ADR-403: one backdrop capture holder per conversation, provided only to this Scaffold so
    // sheets, dialogs, and overlays drawn outside the Scaffold never see or capture into it (D2, D7).
    val chromeGlassMode = FlashChromeGlassPolicy.mode(
        minimalChrome = FlashTheme.minimalChrome,
        ultraLowUi = FlashTheme.ultraLowUi,
        reduceMotion = FlashTheme.motion.reduceMotion,
        userEnabled = FlashTheme.chromeGlass,
        systemTransparency = FlashTheme.systemTransparency,
        blurCapability = FlashTheme.blurCapability,
        highTier = FlashTheme.highTier,
    )
    val conversationBackdrop = rememberFlashBackdrop(enabled = chromeGlassMode == FlashChromeGlassMode.Blur)
    val globalWallpaper = remember(chatWallpaper, chatWallpaperCustom) { FlashWallpaperChoice(chatWallpaper, chatWallpaperCustom) }
    val photoFrame = rememberPhotoFrame(
        photoHost, FlashChatWallpaperCodec.resolve(localWallpaper, globalWallpaper), globalWallpaper,
    )
    val activeWallpaper = photoFrame.choice
    val wallpaperGround = flashChatWallpaperGround(activeWallpaper.preset, activeWallpaper.custom)

    CompositionLocalProvider(LocalFlashBackdrop provides conversationBackdrop) {
    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        // The wallpaper is the conversation's ground; the Scaffold must not show the Material
        // scheme when the thread overscrolls or is empty.
        containerColor = wallpaperGround,
        topBar = {
            AnimatedContent(
                targetState = inSelectionMode to isSearchActive,
                transitionSpec = { motion.statusCrossfade() },
                label = "conversation_header_swap",
            ) { headerMode ->
                val (isSelecting, isSearching) = headerMode
                when {
                    isSelecting -> {
                        FlashSelectionToolbar(
                            selectedCount = selectedMessageIds.size,
                            onClose = { selectedMessageIds = emptySet() },
                            onCopy = {
                                val selectedTexts = localMessages
                                    .filter { it.id in selectedMessageIds && it.text.isNotBlank() }
                                    .joinToString("\n") { it.text }
                                if (selectedTexts.isNotBlank()) {
                                    copyText(selectedTexts)
                                } else {
                                    showMessage("No text in selected messages")
                                }
                                selectedMessageIds = emptySet()
                            },
                            onReply = {
                                val singleId = selectedMessageIds.firstOrNull()
                                val msg = localMessages.firstOrNull { it.id == singleId }
                                if (msg != null) {
                                    replyingToMessage = msg
                                }
                                selectedMessageIds = emptySet()
                            },
                            onForward = {
                                val selected = localMessages.filter { it.id in selectedMessageIds }
                                val payload = FlashShareTargetMath.buildMultiForwardPayload(selected)
                                if (payload == null) {
                                    if (FlashShareTargetMath.hasUnforwardableAttachments(selected)) {
                                        showMessage("Selected attachments are not downloaded yet")
                                    } else {
                                        showMessage("Nothing to forward")
                                    }
                                } else {
                                    if (forwardRecipients.isNotEmpty() || forwardRecentChats.isNotEmpty() || forwardPairedDevices.isNotEmpty()) {
                                        pendingForwardPayload = payload
                                    } else {
                                        val text = payload.text
                                        if (text != null) {
                                            onShareText?.invoke(text) ?: showMessage("Sharing isn't available here")
                                        } else if (payload.items.isNotEmpty()) {
                                            val first = payload.items.first()
                                            onShareImage(first.uri, first.mimeType)
                                        }
                                    }
                                }
                                selectedMessageIds = emptySet()
                            },
                            onDelete = {
                                pendingConfirm = FlashConversationConfirm.DeleteMessages(selectedMessageIds)
                            },
                        )
                    }

                    isSearching -> {
                        // UI-023: in-chat search replaces the header while active. The upgraded
                        // version adds scope chips and an expandable results drawer under the bar,
                        // so a long thread can be searched without stepping 1/18 results.
                        Column {
                            FlashChatSearchBar(
                                query = searchQuery,
                                onQueryChanged = { newQuery ->
                                    searchQuery = newQuery
                                    activeResultIndex = FlashChatSearchMath.initialResultIndex(
                                        FlashChatSearchHits.hits(localMessages, newQuery, searchScope).size,
                                    )
                                },
                                activeResultIndex = activeResultIndex,
                                resultCount = searchMatches.size,
                                onClose = { closeSearch() },
                                onPrevious = { stepSearchResult(forward = false) },
                                onNext = { stepSearchResult(forward = true) },
                                resultsExpanded = searchResultsExpanded,
                                onToggleResults = { searchResultsExpanded = !searchResultsExpanded },
                            )
                            if (searchResultsExpanded) {
                                FlashChatSearchResultsPanel(
                                    query = searchQuery,
                                    hits = searchHits,
                                    scope = searchScope,
                                    onScopeChanged = { scope ->
                                        searchScope = scope
                                        activeResultIndex = FlashChatSearchMath.initialResultIndex(
                                            FlashChatSearchHits.hits(localMessages, searchQuery, scope).size,
                                        )
                                    },
                                    onHitClick = { hit ->
                                        jumpToMessage(hit.messageId)
                                        searchResultsExpanded = false
                                    },
                                )
                            }
                        }
                    }

                    else -> {
                        Column {
                            FlashChatHeader(
                                state = state.header,
                                isPeerTrusted = isPeerTrusted,
                                onBack = leaveConversation,
                                showVideoCallAction = showVideoCallAction,
                                titleAccent = accentTokens?.senderName,
                                onAvatarClick = {
                                    if (state.header.isGroup) {
                                        showGroupMembers = true
                                    } else {
                                        showPeerDetails = true
                                    }
                                },
                                encryptionState = encryptionState,
                                onEncryptionClick = { showEncryptionSheet = true },
                                onCallClick = {
                                    val ongoing = state.ongoingCall
                                    if (ongoing != null) {
                                        onJoinGroupCall(ongoing.callId, false)
                                    } else {
                                        onStartCall()
                                    }
                                },
                                onVideoCallClick = {
                                    val ongoing = state.ongoingCall
                                    if (ongoing != null) {
                                        onJoinGroupCall(ongoing.callId, ongoing.video)
                                    } else {
                                        onStartVideoCall()
                                    }
                                },
                                // Group Phase D: the header's More button finally does something —
                                // it opens the conversation menu anchored to it.
                                onMenuClick = { menuExpanded = true },
                                menuContent = {
                                    FlashConversationMenu(
                                        expanded = menuExpanded,
                                        items = menuItems,
                                        onDismiss = { menuExpanded = false },
                                        onItemSelected = { item ->
                                            when (item) {
                                                FlashConversationMenuItem.VIEW_PROFILE -> showPeerDetails = true
                                                FlashConversationMenuItem.SEARCH -> isSearchActive = true
                                                FlashConversationMenuItem.CHAT_APPEARANCE ->
                                                    showChatAppearance = true
                                                FlashConversationMenuItem.REVOKE_TRUST -> {
                                                    if (onRevokePeerTrust != null) {
                                                        pendingConfirm = FlashConversationConfirm.RevokeTrust(state.header.title)
                                                    }
                                                }
                                                FlashConversationMenuItem.MARK_UNREAD ->
                                                    conversationId?.let { onMarkUnread(it) }
                                                FlashConversationMenuItem.CLEAR_CONVERSATION ->
                                                    conversationId?.let {
                                                        pendingConfirm = FlashConversationConfirm.ClearConversation(it)
                                                    }
                                                FlashConversationMenuItem.GROUP_INFO -> showGroupMembers = true
                                                FlashConversationMenuItem.GROUP_SETTINGS -> showGroupSettings = true
                                                FlashConversationMenuItem.INVITE_LINK -> showGroupInvite = true
                                                FlashConversationMenuItem.ADD_MEMBERS -> showAddMembers = true
                                                FlashConversationMenuItem.CONTINUE_IN_NEW_GROUP ->
                                                    conversationId?.let { onContinueInNewGroup?.invoke(it) }
                                                FlashConversationMenuItem.LEAVE_GROUP ->
                                                    conversationId?.let { showLeaveConfirm = true }
                                            }
                                        },
                                    )
                                },
                            )
                            // UI-030 connection banner — hidden while fully connected.
                            AnimatedVisibility(
                                visible = connectionHealth != FlashConnectionHealth.Connected,
                                enter = fadeIn(motion.tweenNormalSpec()),
                                exit = fadeOut(motion.tweenFastSpec()),
                            ) {
                                FlashConnectionBanner(
                                    health = connectionHealth,
                                    onRetry = {
                                        // Used to be a bare "Reconnecting…" toast with no work behind
                                        // it. Now it re-arms discovery + re-dials the peer, and says
                                        // so only when there is an engine to do it.
                                        val armed = onRetryConnection()
                                        showMessage(
                                            if (armed) {
                                                "Reconnecting…"
                                            } else {
                                                "Still starting up — try again in a moment"
                                            },
                                        )
                                    },
                                    transport = connectionTransport,
                                    peerName = if (state.header.isGroup) null else state.header.title,
                                )
                            }
                            var lastOngoingCall by remember { mutableStateOf<com.transfer.flash.core.messaging.model.FlashActiveGroupCallBarUi?>(null) }
                            if (state.ongoingCall != null) {
                                lastOngoingCall = state.ongoingCall
                            }
                            // Ongoing group call banner — displayed when active call presence is detected.
                            AnimatedVisibility(
                                visible = state.ongoingCall != null,
                                enter = fadeIn(motion.tweenNormalSpec()),
                                exit = fadeOut(motion.tweenFastSpec()),
                            ) {
                                (state.ongoingCall ?: lastOngoingCall)?.let { ongoing ->
                                    FlashOngoingCallBanner(
                                        ongoingCall = ongoing,
                                        onJoin = { onJoinGroupCall(ongoing.callId, ongoing.video) },
                                    )
                                }
                            }
                            var lastGroupSync by remember { mutableStateOf<FlashGroupSyncUi?>(null) }
                            if (state.groupSync != null) {
                                lastGroupSync = state.groupSync
                            }
                            // UI-052: earlier messages of this group are arriving (catch-up). Shown only while true.
                            AnimatedVisibility(
                                visible = state.groupSync != null,
                                enter = fadeIn(motion.tweenNormalSpec()),
                                exit = fadeOut(motion.tweenFastSpec()),
                            ) {
                                (state.groupSync ?: lastGroupSync)?.let { sync -> FlashGroupSyncBanner(sync = sync) }
                            }

                            // Task 3.4: Pinned message banner.
                            // Only pins whose message is in the loaded window can be shown; the rest stay stored.
                            val pinnedMessages = remember(pinnedMessageIds, localMessages) {
                                pinnedMessageIds.mapNotNull { id -> localMessages.firstOrNull { it.id == id } }
                            }
                            val pinnedIndex = FlashPinnedMessageMath.clampIndex(pinBannerIndex, pinnedMessages.size)
                            val pinnedMessage = pinnedMessages.getOrNull(pinnedIndex)
                            AnimatedVisibility(
                                visible = pinnedMessage != null,
                                enter = fadeIn(motion.tweenNormalSpec()),
                                exit = fadeOut(motion.tweenFastSpec()),
                            ) {
                                if (pinnedMessage != null) {
                                    FlashPinnedMessageBanner(
                                        message = pinnedMessage,
                                        position = pinnedIndex,
                                        total = pinnedMessages.size,
                                        onClick = {
                                            // The list is reverse-layout: jumpToMessage maps the id to the mirrored item index.
                                            jumpToMessage(pinnedMessage.id)
                                            pinBannerIndex = FlashPinnedMessageMath.nextIndex(pinnedIndex, pinnedMessages.size)
                                        },
                                        onUnpin = { setPinned(pinnedMessage.id, false) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        bottomBar = {
            Column {
                hubKeyNotice?.let { notice ->
                    FlashHubKeyChangeBanner(
                        notice = notice,
                        message = remember(state.messages) { hubKeyBannerMessage(state.messages) },
                        onVerify = if (onConfirmHubKeyChange != null && pendingHubFingerprint != null) {
                            { showHubKeyVerification = true }
                        } else null,
                    )
                }
                // A direct chat set to Never looked exactly like an unreachable peer: the header drops
                // the radio-only claim and the composer accepts text, but the radio step will refuse.
                // Say it where the operator is about to type, with the one-tap way out.
                if (state.radioPolicy == FlashRadioPolicy.NEVER &&
                    state.header.presence == FlashPeerPresence.Offline &&
                    state.selfMembership == FlashSelfMembership.Active
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(FlashTheme.colors.backgroundSurfaceStrong)
                            .padding(horizontal = FlashSpacing.space16, vertical = FlashSpacing.space8),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FlashText(
                            text = "Radio fallback is off for this chat.",
                            modifier = Modifier.weight(1f),
                            style = FlashTheme.typography.captionDefault,
                            color = FlashTheme.colors.textSecondary,
                        )
                        FlashText(
                            text = "Turn on",
                            modifier = Modifier
                                .clip(FlashShapes.attachment)
                                .clickable { onSetRadioPolicy(FlashRadioPolicy.AUTO) }
                                .padding(horizontal = FlashSpacing.space8, vertical = FlashSpacing.space4)
                                .semantics {
                                    role = Role.Button
                                    contentDescription = "Turn on radio fallback for this chat"
                                },
                            style = FlashTheme.typography.captionDefault.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                            color = FlashTheme.colors.accentFill,
                        )
                    }
                }
                // UI-029 addendum 3: a device that left or was removed has nothing to type into; say so instead.
                if (state.selfMembership != FlashSelfMembership.Active) {
                    FlashGroupSelfNotice(membership = state.selfMembership)
                } else FlashComposer(
                sendByEnter = sendByEnter,
                draft = draftState.text,
                onDraftChanged = {
                    val capped = FlashPinnedMessageMath.capLength(it, com.transfer.flash.core.messaging.protocol.GroupPolicy.MAX_MESSAGE_TEXT_LENGTH)
                    draftState.text = capped
                    // #11: fire only on transitions (not every keystroke) to keep the wire quiet.
                    val typingNow = capped.isNotBlank()
                    if (typingNow != isTypingSignalled) {
                        isTypingSignalled = typingNow
                        onTypingChanged(typingNow)
                    }
                },
                onAttachmentClick = {
                    if (state.radioOnlyForAttachments) {
                        // The engine's own sentence, so the composer and the bubble cannot drift apart.
                        showMessage(com.transfer.flash.core.messaging.radio.RadioDeliveryNote.REFUSAL_ATTACHMENT)
                    } else {
                        showAttachmentSheet = true
                    }
                },
                isAttachmentExpanded = showAttachmentSheet,
                replyingTo = replyingToMessage,
                onDismissReply = { replyingToMessage = null },
                stagedAttachments = stagedAttachments,
                placeholderText = FlashStagingMath.composerPlaceholder(stagedAttachments.size),
                onRemoveStagedAttachment = { item ->
                    stagedAttachments = stagedAttachments.filter { it.id != item.id }
                },
                onSend = {
                    val text = draftState.text.trim()
                    val itemsToSend = stagedAttachments.filterNot { it.isSending }
                    val hasAttachments = itemsToSend.isNotEmpty()
                    if (text.isNotEmpty() || hasAttachments) {
                        val quoted = replyingToMessage
                        if (itemsToSend.isNotEmpty()) {
                            // Consume the draft entries before invoking the host send callbacks.
                            stagedAttachments = stagedAttachments.filter { it.isSending }
                            itemsToSend.forEach { item ->
                                onSendFile(item.uri, item.name, item.sizeBytes)
                            }
                        }
                        if (text.isNotEmpty()) {
                            // OPT-O24-01: the echo appears as soon as this click handler records it — the
                            // same recomposition — so it is on screen before a durable row could have come
                            // back from the database. It is presentation only: onSendText / onSendReply
                            // below still write the outbox row, and nothing here claims one was stored.
                            val optimisticId = "opt_${kotlin.random.Random.nextLong().toString(16)}"
                            val optimisticMsg = FlashMessageUi(
                                id = optimisticId,
                                // OPT-O24-01 compile repair: `state.title` does not exist on
                                // FlashConversationUiState (the title lives on the header). The echo is
                                // drawn with showSenderHeader = false, so this name is not rendered.
                                senderName = state.header.title,
                                senderInitials = "",
                                timeLabel = "Just now",
                                text = text,
                                isMine = true,
                                replyTo = quoted?.let { q ->
                                    val fallbackText = q.text.ifBlank {
                                        when {
                                            q.voiceAttachments.isNotEmpty() -> "Voice message"
                                            q.images.isNotEmpty() -> "Photo"
                                            q.fileAttachments.isNotEmpty() -> q.fileAttachments.first().name.ifBlank { "File" }
                                            else -> "Attachment"
                                        }
                                    }
                                    com.transfer.flash.core.messaging.model.FlashQuotedReplyUi(
                                        messageId = q.id,
                                        senderName = q.senderName,
                                        textSnippet = FlashPinnedMessageMath.previewSnippet(fallbackText, maxChars = 120),
                                    )
                                },
                                deliveryStatus = com.transfer.flash.core.messaging.model.FlashMessageStatus.Pending,
                                groupPosition = com.transfer.flash.core.messaging.model.FlashMessageGroupPosition.SINGLE,
                                showSenderHeader = false,
                            )
                            pendingOptimisticEchoes = pendingOptimisticEchoes + FlashOptimisticEcho(
                                message = optimisticMsg,
                                // The outgoing rows that exist right now: only a row outside this set
                                // can be this echo's durable row.
                                knownOutgoingIds = localMessages.asSequence().filter { it.isMine }.map { it.id }.toSet(),
                            )

                            // T8: a single plain text send may morph from the composer into its
                            // bubble. Geometry is measured; a missing rect or a restricted tier
                            // simply skips the overlay, and the send below never waits for it.
                            val morphFrom = composerBounds
                            if (quoted == null && itemsToSend.isEmpty() && morphFrom != null &&
                                !motion.reduceMotion && !ultraLowUi && !minimalChrome
                            ) {
                                sendMorph = SendMorphToken(
                                    text = text,
                                    targetId = optimisticId,
                                    from = morphFrom,
                                )
                            }

                            if (quoted != null) {
                                val fallbackText = quoted.text.ifBlank {
                                    when {
                                        quoted.voiceAttachments.isNotEmpty() -> "Voice message"
                                        quoted.images.isNotEmpty() -> "Photo"
                                        quoted.fileAttachments.isNotEmpty() -> quoted.fileAttachments.first().name.ifBlank { "File" }
                                        else -> "Attachment"
                                    }
                                }
                                // #8: carry the quoted id + a trimmed preview so the peer renders the quote.
                                onSendReply(text, quoted.id, FlashPinnedMessageMath.previewSnippet(fallbackText, maxChars = 120))
                            } else {
                                onSendText(text)
                            }
                        }
                        draftState.text = ""
                        replyingToMessage = null
                        // Sending clears the composer → stop the typing indicator (#11).
                        if (isTypingSignalled) {
                            isTypingSignalled = false
                            onTypingChanged(false)
                        }
                    }
                },
                onSendVoice = { voice ->
                    // Stop capture → file:// URI; route the recording out to :app for real sending.
                    val path = voiceRecorder.stop()
                    releaseVoiceRecordingLease()
                    if (path != null) {
                        onSendVoiceMessage(path, voice.durationMs, voice.amplitudes)
                    } else {
                        showMessage("Recording too short")
                    }
                },
                onVoiceRecordStart = {
                    if (!permissions.isGranted(FlashPermission.Microphone)) {
                        // The request is asynchronous and this callback has to answer the composer
                        // now, so the hold that triggered it cannot record; the result only decides
                        // which message the user reads before their next attempt.
                        coroutineScope.launch {
                            val granted = permissions.ensureGranted(FlashPermission.Microphone)
                            showMessage(
                                if (granted) {
                                    "Microphone ready — hold to record"
                                } else {
                                    "Microphone permission is required for voice messages"
                                },
                            )
                        }
                        false
                    } else {
                        val leaseId = onVoiceRecordingStarting()
                        if (leaseId == null) {
                            showMessage("PTT session active — voice recording unavailable")
                            false
                        } else {
                            voiceRecordingLeaseId = leaseId
                            val started = voiceRecorder.start()
                            if (!started) {
                                releaseVoiceRecordingLease()
                                // A busy/missing encoder used to leave the mic looking dead with no
                                // explanation. Tell the user capture did not start.
                                showMessage("Couldn’t start recording — check the microphone")
                            }
                            started
                        }
                    }
                },
                onVoiceRecordCancel = {
                    voiceRecorder.cancel()
                    releaseVoiceRecordingLease()
                },
                onVoiceRecordPauseChanged = { paused ->
                    voiceRecorder.setPaused(paused).also { changed ->
                        if (!changed) showMessage("Microphone unavailable. Recording discarded.")
                    }
                },
                voiceAmplitudeProvider = { voiceRecorder.maxAmplitude() },
                onVoiceTapTooShort = {},
                onVoiceRecordingTooShort = {},
                onInputBounds = { composerBounds = it },
            )
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { contentOrigin = it.boundsInWindow().topLeft },
        ) {
            // ADR-403 D2: only the wallpaper + message list (and empty state) enter the backdrop
            // source; send morph, reaction flights, context menus, and sheets draw after it.
            // Painting [wallpaperGround] inside the source Box guarantees 100% opaque pixels in
            // `sourceLayer` so BlurEffect never blurs bubbles against transparent alpha=0 gaps.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .flashBackdropSource(conversationBackdrop)
                    .background(wallpaperGround),
            ) {
            FlashMessageList(
                chatTextScale = chatTextScale,
                messages = displayedMessages,
                onOpenMessageActions = { msg -> focusedMessage = msg },
                selectedMessageIds = selectedMessageIds,
                inSelectionMode = inSelectionMode,
                onJoinInvite = onJoinInviteGroup,
                onLinkClick = { span ->
                    if (span.kind == FlashLinkify.Kind.INVITE && onJoinInviteGroup != null) {
                        onJoinInviteGroup(span.normalizedUri)
                    } else {
                        pendingLinkConfirm = FlashLinkConfirmMath.build(span)
                    }
                },
                onSelectToggle = { id ->
                    selectedMessageIds = if (id in selectedMessageIds) {
                        selectedMessageIds - id
                    } else {
                        selectedMessageIds + id
                    }
                },
                onSetAlbumSelected = { ids, selected ->
                    // One state update for the whole album: the old per-id loop emitted N updates and
                    // could leave a half-selected mosaic if a recomposition landed mid-loop.
                    selectedMessageIds = if (selected) {
                        selectedMessageIds + ids
                    } else {
                        selectedMessageIds - ids.toSet()
                    }
                },
                geometry = chatGeometry,
                // TGFIX-CHAT layout: the list draws behind the header and composer; it pads its
                // content (and its floating pill) by their heights instead of being shrunk by them.
                chromePadding = innerPadding,
                onRowBounds = { key, bounds ->
                    val current = sendMorph
                    if (current != null && current.targetId == key && current.to == null) {
                        sendMorph = current.copy(to = bounds)
                    }
                },
                morphTargetId = sendMorph?.takeIf { it.to != null }?.targetId,
                onToggleReaction = { messageId, emoji ->
                    toggleReactionLocally(messageId, emoji)
                    onToggleReaction(messageId, emoji)
                },
                onOpenReactionDetails = { msg, reaction ->
                    reactionDetailsTarget = msg to reaction?.emoji
                },
                onReplySwipe = { msg ->
                    replyingToMessage = msg
                },
                onJumpToMessage = { targetId ->
                    jumpToMessage(targetId)
                },
                onImageClick = { msg, index ->
                    if (msg.images.isNotEmpty()) {
                        mediaViewerItems = msg.images.map { img ->
                            FlashMediaViewerItem(
                                image = img,
                                senderName = msg.senderName,
                                timeLabel = msg.timeLabel,
                            )
                        }
                        mediaViewerStartIndex = index
                        // T8 / TGFIX-CHAT-05: open from the tile that was actually tapped.
                        pendingViewerOrigin = chatGeometry.tile(msg.id, index)
                            ?: msg.images.getOrNull(index)?.let { chatGeometry.boundsForImage(it.id) }
                        mediaViewerVisible = true
                    }
                },
                // Task 7d (part two): an album is N photo messages rendered as one mosaic. The viewer
                // gets one item per member — eligibility guarantees each member carries exactly one
                // image, so the tapped tile index is also the message index.
                onAlbumImageClick = { members, index ->
                    val items = members.mapNotNull { member ->
                        member.images.firstOrNull()?.let { image ->
                            FlashMediaViewerItem(
                                image = image,
                                senderName = member.senderName,
                                timeLabel = member.timeLabel,
                            )
                        }
                    }
                    if (index in items.indices) {
                        mediaViewerItems = items
                        mediaViewerStartIndex = index
                        // T8: the album member whose tile was tapped.
                        pendingViewerOrigin = members.getOrNull(index)?.let { chatGeometry.tile(it.id, 0) }
                        mediaViewerVisible = true
                    }
                },
                onAlbumLongPress = { message -> focusedMessage = message },
                onFileClick = { msg, file ->
                    // What a tap does is decided in flashFileTapAction (failed -> retry, offer -> download,
                    // downloaded video -> in-app viewer, downloaded file -> external viewer). An in-progress
                    // receive is different: its destination is pre-allocated and zero-filled, so the host must
                    // confirm a chunk-aware source first (on Dispatchers.IO — it opens a file and probes the
                    // MP4 boxes) before the viewer may open. Without that confirmation the card stays
                    // Download-Only and the plain player never touches the zeros.
                    if (flashFileNeedsProgressiveProbe(file, isMine = msg.isMine)) {
                        val probeUri = file.localUri
                        coroutineScope.launch {
                            val source = withContext(Dispatchers.IO) {
                                runCatching { progressiveForTransfer(file.id) }.getOrNull()
                                    ?: probeUri?.let { uri ->
                                        runCatching { progressiveFor(uri) }.getOrNull()
                                    }
                            }
                            val ready = source != null
                            // The probe only answers "may this open"; the viewer acquires its own
                            // reference when the page actually plays, so this one is released now.
                            source?.close()
                            if (flashFileTapAction(file, progressiveReady = ready) == FlashFileTapAction.PlayVideo) {
                                openVideoViewer(file, msg.isMine)
                            } else if (!ready) {
                                showMessage(flashFileArrivingFeedback(file) ?: "Video is still downloading")
                            }
                        }
                    } else {
                        when (flashFileTapAction(file, isMine = msg.isMine)) {
                            FlashFileTapAction.Resume -> onResumeTransfer(file.id)
                            FlashFileTapAction.Accept -> onAcceptOffer(file.id)
                            FlashFileTapAction.PlayVideo -> openVideoViewer(file, msg.isMine)
                            FlashFileTapAction.Open -> onOpenAttachment(file.localUri, file.mimeType, file.name)
                            FlashFileTapAction.Nothing ->
                                flashFileArrivingFeedback(file, isMine = msg.isMine)?.let { showMessage(it) }
                        }
                    }
                },
                onAcceptOffer = { _, file ->
                    onAcceptOffer(file.id)
                },
                onDeclineOffer = { _, file ->
                    onDeclineOffer(file.id)
                },
                onPauseTransfer = { _, file ->
                    onPauseTransfer(file.id)
                },
                onResumeTransfer = { _, file ->
                    onResumeTransfer(file.id)
                },
                onCancelTransfer = { msg, file ->
                    if (msg.isMine) {
                        pendingCancelFileId = file.id
                    } else {
                        onCancelTransfer(file.id)
                    }
                },
                onRetryMessage = onRetryMessage,
                onStopRadioRetry = onStopRadioRetry,
                onOpenMessageInfo = if (messageInfoOffered) { msg -> messageInfoId = msg.id } else null,
                highlightedMessageId = highlightedMessageId,
                wallpaper = activeWallpaper.preset,
                wallpaperCustom = activeWallpaper.custom,
                wallpaperImage = photoFrame.image,
                topBanners = if (hasScrollableBanners) {
                    {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            state.groupHistory?.let { history ->
                                conversationId?.let { cid ->
                                    FlashGroupHistoryCard(
                                        history = history,
                                        onChoose = { windowMs, includeFiles ->
                                            onChooseGroupHistory?.invoke(cid, windowMs, includeFiles)
                                        },
                                        onSkip = { onSkipGroupHistory?.invoke(cid) },
                                    )
                                }
                            }
                            scrollableHubNotice?.let { notice ->
                                FlashHubNotice(
                                    notice = notice,
                                    onContinue = {},
                                    onVerify = {},
                                )
                            }
                        }
                    }
                } else {
                    null
                },
                peerTypingName = currentPeerTypingName,
                incomingLook = incomingLook,
                listState = listState,
                showSenderHeaders = state.header.isGroup,
                reactionsAllowed = state.selfMembership == FlashSelfMembership.Active,
                doubleTapReact = doubleTapReact,
                senderAccent = accentTokens?.senderName,
                quoteBarAccent = accentTokens?.bar,
                quoteSenderAccent = accentTokens?.senderName,
                searchQuery = if (isSearchActive) searchQuery else null,
                conversationKey = conversationId,
                onLoadMoreHistory = onLoadMoreHistory,
                modifier = Modifier.fillMaxSize(),
                // NOTE: no .imePadding() here — the composer bottomBar already grows with
                // the IME, and innerPadding reaches the list as `chromePadding`; adding the IME
                // again doubles the inset (ERROR-009).
            )

            if (displayedMessages.isEmpty() && !hasScrollableBanners && incomingLook == null) {
                FlashEmptyState(
                    kind = FlashStateCopy.EmptyKind.ConversationEmpty,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(innerPadding)
                        .padding(bottom = FlashSpacing.space40),
                )
            }
            }

            // T8: the send morph overlay. It is drawn above the list, never changes the list's
            // layout, and the send itself has already been persisted by the time it starts.
            sendMorph?.let { morph ->
                val to = morph.to
                if (to != null) {
                    val progress = remember(morph.targetId) { Animatable(0f) }
                    LaunchedEffect(morph.targetId, to) {
                        progress.animateTo(
                            1f,
                            tween(
                                durationMillis = FlashSendMorphMath.DURATION_MS,
                                easing = FastOutSlowInEasing,
                            ),
                        )
                        if (sendMorph?.targetId == morph.targetId) sendMorph = null
                    }
                    // TGFIX-CHAT-08: the progress is read in the layout and draw phases only, so the
                    // 180 ms morph recomposes nothing per frame (it used to recompose the whole
                    // content Box, list call included, on every frame).
                    Box(
                        modifier = Modifier
                            .offset {
                                val rect = FlashSendMorphMath.overlayRect(morph.from, to, progress.value)
                                IntOffset(
                                    (rect.left - contentOrigin.x).roundToInt(),
                                    (rect.top - contentOrigin.y).roundToInt(),
                                )
                            }
                            .graphicsLayer { alpha = FlashSendMorphMath.overlayAlpha(progress.value) }
                            .clip(FlashShapes.bubbleGrouped)
                            .background(FlashTheme.colors.chatBgOutgoing)
                            .padding(horizontal = FlashSpacing.space12, vertical = FlashSpacing.space8),
                    ) {
                        FlashText(
                            text = morph.text,
                            style = FlashTheme.typography.bodyDefault,
                            color = FlashTheme.colors.chatTextOutgoing,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    // The echo row was replaced before it measured: expire quietly.
                    LaunchedEffect(morph.targetId) {
                        delay(FlashSendMorphMath.DURATION_MS * 2L)
                        if (sendMorph?.targetId == morph.targetId && sendMorph?.to == null) {
                            sendMorph = null
                        }
                    }
                }
            }

            // T8: bounded reaction flights, drawn above the list. The glyph and count update
            // immediately; this is only the flourish.
            //
            // TGFIX-CHAT-08/-09: the frame clock lives inside the overlay and is read only in the
            // glyphs' layout/draw lambdas, so a flight no longer recomposes this whole content Box
            // every frame. A flight whose target row scrolled out is dropped at once.
            if (reactionFlights.isNotEmpty()) {
                FlashReactionFlightOverlay(
                    flights = reactionFlights,
                    contentOrigin = { contentOrigin },
                    targetVisible = chatGeometry::hasRowFor,
                    onFlightsChanged = { live -> reactionFlights = live },
                )
            }
        }
    }
    }

    if (showHubKeyVerification && hubKeyNotice != null && pendingHubFingerprint != null && onConfirmHubKeyChange != null) {
        FlashHubKeyVerification(
            notice = hubKeyNotice,
            onDismiss = { showHubKeyVerification = false },
            onTrust = {
                showHubKeyVerification = false
                onConfirmHubKeyChange(hubKeyNotice.peerId, pendingHubFingerprint)
            },
        )
    }

    // A message deleted for everyone while its overlay is open must close the overlay: Reply / Copy / Forward on a message
    // nobody has any more would act on a stale snapshot.
    LaunchedEffect(localMessages, focusedMessage?.id) {
        val open = focusedMessage
        if (open != null && localMessages.none { it.id == open.id }) focusedMessage = null
    }

    // UI-007 / UI-008 Immersive Message Focus Overlay & Context Menu (in-screen, not a Dialog)
    focusedMessage?.let { msg ->
        // F7: selecting an album from its focus overlay selects every member, not just the photo
        // that was long-pressed. Resolved from the live rows so a deleted head photo is handled.
        val focusedAlbumMemberIds = remember(msg.id, localMessages) {
            FlashAlbumMath.buildRows(localMessages)
                .firstOrNull { row -> row.messages.any { it.id == msg.id } }
                ?.takeIf { it.isAlbum }
                ?.messages
                ?.map { it.id }
                .orEmpty()
        }
        FlashMessageFocusOverlay(
            chatTextScale = chatTextScale,
            quickReactions = quickReactions,
            message = localMessages.firstOrNull { it.id == msg.id } ?: msg,
            onDismiss = { focusedMessage = null },
            onReactionSelect = { reaction ->
                toggleReactionLocally(msg.id, reaction)
                onToggleReaction(msg.id, reaction)
                launchReactionFlight(msg.id, reaction, emojiBounds[reaction])
                showMessage("Reacted $reaction")
            },
            onOpenEmojiPicker = {
                emojiPickerMessage = msg
                focusedMessage = null
            },
            onReply = {
                replyingToMessage = msg
            },
            onCopy = {
                copyText(msg.text)
            },
            onCopyLink = remember(msg.id, msg.text) {
                FlashLinkify.find(msg.text).firstOrNull()?.let { link ->
                    { copyText(link.rawUrl) }
                }
            },
            onForward = {
                val payload = FlashShareTargetMath.buildMultiForwardPayload(listOf(msg))
                if (payload == null) {
                    if (FlashShareTargetMath.hasUnforwardableAttachments(listOf(msg))) {
                        showMessage("Attachments are not downloaded yet")
                    } else {
                        showMessage("Nothing to forward yet")
                    }
                } else if (forwardRecipients.isNotEmpty() || forwardRecentChats.isNotEmpty() || forwardPairedDevices.isNotEmpty()) {
                    pendingForwardPayload = payload
                } else {
                    val text = payload.text
                    if (text != null) {
                        onShareText?.invoke(text) ?: showMessage("Sharing isn't available here")
                    } else if (payload.items.isNotEmpty()) {
                        val first = payload.items.first()
                        onShareImage(first.uri, first.mimeType)
                    } else {
                        showMessage("Nothing to forward yet")
                    }
                }
                focusedMessage = null
            },
            onSelectMultiple = {
                selectedMessageIds = (focusedAlbumMemberIds.ifEmpty { listOf(msg.id) }).toSet()
            },
            onPin = { setPinned(msg.id, !FlashPinnedMessageMath.isPinnedIn(msg.id, pinnedMessageIds)) },
            isPinned = FlashPinnedMessageMath.isPinnedIn(msg.id, pinnedMessageIds),
            onStopRadioRetry = if (
                msg.isMine && msg.radioNote?.isDelivered == false && msg.radioNote?.isFailure == false
            ) {
                { onStopRadioRetry(msg.id) }
            } else {
                null
            },
            onDelete = {
                pendingConfirm = FlashConversationConfirm.DeleteMessages(setOf(msg.id))
                focusedMessage = null
            },
            onDeleteForEveryone = if (msg.isMine) {
                {
                    pendingConfirm = FlashConversationConfirm.DeleteForEveryone(msg.id)
                    focusedMessage = null
                }
            } else {
                null
            },
            onMessageInfo = if (messageInfoOffered && FlashMessageInfoMath.isAvailable(msg)) {
                { messageInfoId = msg.id }
            } else {
                null
            },
            onEmojiBounds = { emoji, bounds -> emojiBounds[emoji] = bounds },
            onSaveFile = onSaveFile?.let { save ->
                flashSavableFile(localMessages.firstOrNull { it.id == msg.id } ?: msg)?.let { file ->
                    { file.localUri?.let { path -> save(path, file.mimeType, file.name) } }
                }
            },
        )
    }

    // UI-009 Extended emoji picker sheet opened from "More reactions" in the focus overlay
    emojiPickerMessage?.let { targetMsg ->
        FlashExtendedEmojiPickerSheet(
            onSelectEmoji = { emoji ->
                toggleReactionLocally(targetMsg.id, emoji)
                onToggleReaction(targetMsg.id, emoji)
                showMessage("Reacted $emoji")
            },
            onDismiss = { emojiPickerMessage = null },
        )
    }

    // UI-009 Reactions who-reacted sheet opened from +N overflow or chip long-press
    reactionDetailsTarget?.let { (targetMsg, initialEmoji) ->
        val liveMsg = localMessages.firstOrNull { it.id == targetMsg.id } ?: targetMsg
        if (liveMsg.reactions.isEmpty()) {
            LaunchedEffect(targetMsg.id, liveMsg.reactions.size) {
                reactionDetailsTarget = null
            }
        } else {
            FlashReactionsDetailSheet(
                reactions = liveMsg.reactions,
                initialEmoji = initialEmoji,
                members = groupMembers,
                peerTitle = state.header.title,
                isGroup = state.header.isGroup,
                onToggleReaction = { emoji ->
                    toggleReactionLocally(liveMsg.id, emoji)
                    onToggleReaction(liveMsg.id, emoji)
                },
                onDismiss = { reactionDetailsTarget = null },
                selfDeviceId = localDeviceId,
            )
        }
    }

    // Destructive confirmations (Clear conversation, Delete message(s), Delete for everyone)
    pendingConfirm?.let { confirm ->
        val colors = FlashTheme.colors
        val spec = when (confirm) {
            is FlashConversationConfirm.ClearConversation -> ConfirmDialogSpec(
                title = "Clear conversation?",
                body = "All messages in this chat will be removed from this device. This cannot be undone.",
                confirmLabel = "Clear",
                action = { onClearConversation(confirm.conversationId) },
            )
            is FlashConversationConfirm.DeleteMessages -> ConfirmDialogSpec(
                title = if (confirm.messageIds.size == 1) "Delete message?" else "Delete ${confirm.messageIds.size} messages?",
                body = if (confirm.messageIds.size == 1) "This message will be removed from this device."
                else "These messages will be removed from this device.",
                confirmLabel = "Delete",
                action = {
                    onDeleteMessage(confirm.messageIds)
                    selectedMessageIds = selectedMessageIds - confirm.messageIds
                },
            )
            is FlashConversationConfirm.DeleteForEveryone -> ConfirmDialogSpec(
                title = "Delete for everyone?",
                body = "This message will be removed for everyone in this chat who is online or syncs later.",
                confirmLabel = "Delete for everyone",
                action = { onDeleteMessageForEveryone(confirm.messageId) },
            )
            is FlashConversationConfirm.RevokeTrust -> ConfirmDialogSpec(
                title = if (confirm.peerTitle.isNotBlank()) "Unpair ${confirm.peerTitle}?" else "Unpair device?",
                body = if (confirm.peerTitle.isNotBlank()) {
                    "You won't be able to message or send files to ${confirm.peerTitle} until you pair again with a 6-digit code."
                } else {
                    "You won't be able to message or send files to this device until you pair again with a 6-digit code."
                },
                confirmLabel = "Unpair",
                action = { onRevokePeerTrust?.invoke() },
            )
        }
        FlashConfirmHost(
            onDismiss = { pendingConfirm = null },
            containerColor = colors.backgroundSurface,
            title = {
                FlashText(
                    text = spec.title,
                    style = FlashTheme.typography.headingMedium,
                    color = colors.textPrimary,
                )
            },
            text = {
                FlashText(
                    text = spec.body,
                    style = FlashTheme.typography.bodyDefault,
                    color = colors.textSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingConfirm = null
                        spec.action()
                    },
                ) {
                    Text(spec.confirmLabel, color = colors.textError)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingConfirm = null }) {
                    Text("Cancel", color = colors.textSecondary)
                }
            },
        )
    }

    // UI-051 Message Info sheet. It is closed when its message disappears (deleted for everyone, or cleared).
    messageInfoId?.let { id ->
        val infoMessage = localMessages.firstOrNull { it.id == id }
        if (infoMessage == null) {
            LaunchedEffect(id) { messageInfoId = null }
        } else {
            FlashMessageInfoHost(
                message = infoMessage,
                isGroup = state.header.isGroup,
                peerId = conversationId ?: state.header.avatarSeed,
                peerName = state.header.title,
                peerInitials = state.header.avatarInitials,
                observeMessageInfo = observeMessageInfo,
                onDismiss = { messageInfoId = null },
            )
        }
    }

    // UI-012 Modal Attachment Sheet & Palette
    if (showAttachmentSheet) {
        FlashAttachmentSheet(
            onDismiss = { showAttachmentSheet = false },
            hiddenActions = if (cameraLauncher.capturesFromCamera) emptySet() else setOf(FlashAttachmentType.Camera),
            onSelectAction = { action ->
                showAttachmentSheet = false
                // Map the tapped palette action to a document-picker MIME filter and launch SAF.
                // Camera has no picker (would need a capture intent); keep the existing hook for it.
                val mimeTypes = when (action) {
                    // Videos belong in the gallery picker: chat bubbles render video thumbnails and
                    // the viewer plays them, but "Gallery" filtered to image/* meant a clip could
                    // only be sent through the generic Files action.
                    FlashAttachmentType.Gallery -> listOf("image/*", "video/*")
                    FlashAttachmentType.Audio -> listOf("audio/*")
                    FlashAttachmentType.Files -> listOf("*/*")
                    FlashAttachmentType.Camera -> null
                }
                if (action == FlashAttachmentType.Camera) {
                    // The system camera intent throws unless CAMERA is granted (the app declares it for calls), so ask first.
                    coroutineScope.launch {
                        if (permissions.ensureGranted(FlashPermission.Camera)) {
                            cameraLauncher.launch()
                        } else {
                            showMessage("Camera permission is required to take a photo")
                        }
                    }
                } else if (mimeTypes != null) {
                    filePicker.launch(mimeTypes)
                } else {
                    onAttachmentClick()
                }
            },
        )
    }


    // UI-029 Group members sheet
    if (showGroupMembers) {
        FlashGroupMembersSheet(
            members = groupMembers,
            onDismiss = { showGroupMembers = false },
            isOwner = state.isGroupOwner,
            isAdmin = state.isGroupAdmin,
            canShareInvite = state.canShareInvite,
            onInviteClick = if (state.canShareInvite) {
                {
                    showGroupMembers = false
                    showGroupInvite = true
                }
            } else null,
            pendingJoinRequests = state.pendingJoinRequests,
            onApproveJoinRequest = if (onApproveJoinRequest != null && conversationId != null) {
                { req -> onApproveJoinRequest(conversationId, req.subjectId) }
            } else null,
            onRefuseJoinRequest = if (onRefuseJoinRequest != null && conversationId != null) {
                { req -> onRefuseJoinRequest(conversationId, req.subjectId) }
            } else null,
            onVerifyMember = onVerifyGroupMember?.let { verify -> { member -> verify(member.id, member.name) } },
            onRemoveMember = if (state.canRemoveMembers && conversationId != null && onRemoveGroupMember != null) {
                { member -> memberToRemove = member }
            } else {
                null
            },
            onPromoteAdmin = if (state.canPromoteAdmin && conversationId != null && onPromoteGroupAdmin != null) {
                { member -> onPromoteGroupAdmin(conversationId, member.id) }
            } else {
                null
            },
            onDemoteAdmin = if (state.canPromoteAdmin && conversationId != null && onDemoteGroupAdmin != null) {
                { member -> onDemoteGroupAdmin(conversationId, member.id) }
            } else {
                null
            },
            onOpenSharedContent = { showSharedContent = true },
            onOpenGroupSettings = if (
                state.isGroupV2 && state.selfMembership == FlashSelfMembership.Active && conversationId != null
            ) {
                { showGroupSettings = true }
            } else {
                null
            },
        )
    }

    // Group Phase D: add members (trusted peers supplied by the host) and the leave confirmation.
    if (showAddMembers && conversationId != null) {
        FlashAddMembersSheet(
            availablePeers = addablePeers,
            onDismiss = { showAddMembers = false },
            onAdd = { memberIds -> onAddGroupMembers(conversationId, memberIds) },
            onFindDevicesClick = onFindDevicesClick?.let { find ->
                {
                    showAddMembers = false
                    find()
                }
            },
        )
    }
    memberToRemove?.let { member ->
        if (conversationId != null && onRemoveGroupMember != null) {
            FlashRemoveMemberDialog(
                memberName = member.name,
                onConfirm = {
                    memberToRemove = null
                    onRemoveGroupMember(conversationId, member.id, member.name)
                },
                onDismiss = { memberToRemove = null },
            )
        }
    }
    if (showLeaveConfirm && conversationId != null) {
        FlashLeaveGroupDialog(
            isOwner = state.isGroupOwner,
            eligibleSuccessors = groupMembers.filter { it.role != FlashMemberRole.Owner },
            onConfirm = {
                showLeaveConfirm = false
                onLeaveGroup(conversationId)
            },
            onConfirmWithSuccessor = { successorId ->
                showLeaveConfirm = false
                if (onLeaveGroupWithSuccessor != null) {
                    onLeaveGroupWithSuccessor(conversationId, successorId)
                } else {
                    onLeaveGroup(conversationId)
                }
            },
            onDismiss = { showLeaveConfirm = false },
        )
    }

    // UI-053 Group settings sheet
    if (showGroupSettings && conversationId != null) {
        FlashGroupSettingsSheet(
            settings = state.groupSettings,
            preferences = state.groupLocalPreferences,
            isOwner = state.isGroupOwner,
            isAdmin = state.isGroupAdmin,
            canShareInvite = state.canShareInvite,
            onDismiss = { showGroupSettings = false },
            onUpdateSettings = { joinPolicy, inviteSharers, maxMembers, swarmServing, membersMayAdd ->
                onUpdateGroupSettings?.invoke(conversationId, joinPolicy, inviteSharers, maxMembers, swarmServing, membersMayAdd)
            },
            onUpdatePreferences = { serveToGroup, serveWifiOnly, batteryThreshold, keepDays ->
                onUpdateGroupPreferences?.invoke(conversationId, serveToGroup, serveWifiOnly, batteryThreshold, keepDays)
            },
            onShareInvite = if (state.canShareInvite) {
                {
                    showGroupSettings = false
                    showGroupInvite = true
                }
            } else null,
            onChangeGroupCode = if (state.isGroupOwner || state.isGroupAdmin) {
                { onChangeGroupCode?.invoke(conversationId) }
            } else null,
            canChangeHistoryCeiling = state.canChangeHistoryCeiling,
            onUpdateHistoryCeiling = { ceiling -> onSetGroupHistoryCeiling?.invoke(conversationId, ceiling.name) },
            onLoadOlderHistory = if (onLoadOlderGroupHistory != null && (state.isGroupV2 || isLinkedToHub)) {
                { windowMs -> onLoadOlderGroupHistory.invoke(conversationId, windowMs) }
            } else null,
            isEnterpriseEnrolled = isEnterpriseEnrolled,
            isLinkedToHub = isLinkedToHub,
            onToggleLinkToHub = onToggleLinkToHub,
            hubConfidentialityNotice = state.hubNotice?.let { notice ->
                if (notice.kind.name.startsWith("GROUP_")) {
                    "${FlashHubNoticeMath.title(notice)}: ${FlashHubNoticeMath.body(notice)}"
                } else {
                    null
                }
            },
        )
    }

    // UI-054 Group invite sheet
    LaunchedEffect(showGroupInvite, conversationId) {
        if (showGroupInvite && conversationId != null) {
            // Drop the previous link first: after "Change group code" the old one must never flash on screen.
            inviteUrl = null
            val url = onRequestInviteLink?.invoke(conversationId)
            if (url == null) {
                showGroupInvite = false
                showMessage("Couldn't create an invite link")
            } else {
                inviteUrl = url
            }
        }
    }
    if (showGroupInvite && inviteUrl != null) {
        FlashGroupInviteSheet(
            inviteUrl = inviteUrl!!,
            groupName = state.header.title,
            onDismiss = { showGroupInvite = false },
            onShare = onShareText,
        )
    }

    if (pendingCancelFileId != null) {
        val colors = FlashTheme.colors
        FlashConfirmHost(
            onDismiss = { pendingCancelFileId = null },
            containerColor = colors.backgroundSurface,
            title = {
                FlashText(
                    text = FlashCancelCopy.title(state.header.isGroup),
                    style = FlashTheme.typography.headingMedium,
                    color = colors.textPrimary,
                )
            },
            text = {
                FlashText(
                    text = FlashCancelCopy.body(state.header.isGroup),
                    style = FlashTheme.typography.bodyDefault,
                    color = colors.textSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val fid = pendingCancelFileId
                    pendingCancelFileId = null
                    if (fid != null) {
                        onCancelTransfer(fid)
                    }
                }) {
                    Text(FlashCancelCopy.confirm(state.header.isGroup), color = colors.textError)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingCancelFileId = null }) {
                    Text("Keep transfer", color = colors.textSecondary)
                }
            },
        )
    }

    // B6 (D7, Q3): ask before opening any tapped link outside Flash invite cards.
    pendingLinkConfirm?.let { confirm ->
        val colors = FlashTheme.colors
        val typography = FlashTheme.typography
        FlashConfirmHost(
            onDismiss = { pendingLinkConfirm = null },
            containerColor = colors.backgroundSurface,
            title = {
                FlashText(
                    text = "Open this link?",
                    style = typography.headingMedium,
                    color = colors.textPrimary,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(FlashSpacing.space8)) {
                    FlashText(
                        text = confirm.normalizedUri,
                        style = typography.bodyDefault,
                        color = colors.textPrimary,
                    )
                    val hostLabel = buildString {
                        append("Scheme: ")
                        append(confirm.scheme.uppercase())
                        if (confirm.displayHost.isNotBlank()) {
                            append(" • Host: ")
                            append(confirm.displayHost)
                        }
                    }
                    FlashText(
                        text = hostLabel,
                        style = typography.captionDefault,
                        color = colors.textSecondary,
                    )
                    if (confirm.isPunycodeDifferent) {
                        FlashText(
                            text = "Punycode host: ${confirm.punycodeHost}",
                            style = typography.captionEmphasis,
                            color = colors.textError,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = pendingLinkConfirm
                    pendingLinkConfirm = null
                    if (target != null) {
                        if (!target.isOpenableScheme) {
                            showMessage("No app can open this link")
                        } else {
                            try {
                                uriHandler.openUri(target.normalizedUri)
                            } catch (_: Exception) {
                                showMessage("No app can open this link")
                            }
                        }
                    }
                }) {
                    Text("Open", color = colors.accentPrimary)
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8)) {
                    TextButton(onClick = { pendingLinkConfirm = null }) {
                        Text("Cancel", color = colors.textSecondary)
                    }
                    TextButton(onClick = {
                        val raw = pendingLinkConfirm?.rawUrl
                        pendingLinkConfirm = null
                        if (raw != null) {
                            copyText(raw)
                        }
                    }) {
                        Text("Copy", color = colors.textPrimary)
                    }
                }
            },
        )
    }

    // ADR-355: the chat wallpaper picker. Task 7b adds the per-conversation accent section to it.
    if (showChatAppearance) {
        FlashChatAppearanceSheet(
            look = look,
            peerName = state.header.title,
            photoHost = photoHost,
            localWallpaper = localWallpaper,
            onLocalWallpaper = onLocalWallpaper,
            onGlobalWallpaper = onGlobalWallpaper,
            wallpaper = chatWallpaper,
            custom = chatWallpaperCustom,
            onSelect = { onSetChatWallpaper?.invoke(it) },
            onCustom = { onSetChatWallpaperCustom?.invoke(it) },
            onDismiss = { showChatAppearance = false },
            conversationId = conversationId,
            accent = conversationAccent,
            onAccent = onConversationAccentChanged,
        )
    }

    // UI-032 1:1 peer details sheet
    if (showPeerDetails) {
        FlashPeerDetailsSheet(
            header = state.header,
            onDismiss = { showPeerDetails = false },
            isTrusted = isPeerTrusted,
            onRevokeTrust = onRevokePeerTrust,
            onOpenSharedContent = { showSharedContent = true },
            radioPolicy = state.radioPolicy,
            onSetRadioPolicy = onSetRadioPolicy,
            isVerified = isPeerVerified,
            onVerifyTrust = onVerifyPeerTrust,
        )
    }

    // Task 3.3: Per-conversation shared content sheet
    if (showSharedContent) {
        FlashSharedContentSheet(
            title = state.header.title,
            messages = localMessages,
            onDismiss = { showSharedContent = false },
            onOpenMedia = { index, items ->
                mediaViewerItems = items
                mediaViewerStartIndex = index
                mediaViewerVisible = true
                showSharedContent = false
            },
            onOpenFile = { localUri, mimeType, fileName ->
                if (localUri != null) {
                    onOpenAttachment(localUri, mimeType, fileName)
                } else {
                    showMessage("File not downloaded yet")
                }
            },
            onDownloadFile = { transferId ->
                onAcceptOffer(transferId)
                showMessage("Download started")
            },
            onResumeTransfer = { transferId ->
                onResumeTransfer(transferId)
                showMessage("Resuming transfer")
            },
            onOpenUrl = { url ->
                // A tap on a link opens it. It used to call the share chooser, which sent the link away instead.
                // F4: the same confirm sheet as a link in a bubble (ADR-355: scheme and punycode checks), never a bare open.
                val span = FlashLinkify.find(url).firstOrNull { it.rawUrl.trim() == url.trim() } ?: FlashLinkify.find(url).firstOrNull()
                if (span == null) {
                    showMessage("This link can't be opened")
                } else if (span.kind == FlashLinkify.Kind.INVITE && onJoinInviteGroup != null) {
                    onJoinInviteGroup(span.normalizedUri)
                } else {
                    pendingLinkConfirm = FlashLinkConfirmMath.build(span)
                }
            },
            onJoinInviteGroup = onJoinInviteGroup,
            onJumpToMessage = { targetId ->
                showSharedContent = false
                jumpToMessage(targetId)
            },
        )
    }

    // UI-031 encryption trust sheet
    if (showEncryptionSheet) {
        FlashEncryptionSheet(
            state = encryptionState,
            onDismiss = { showEncryptionSheet = false },
            onVerifySecurityCodes = onVerifySecurityCodes?.let { verify ->
                {
                    showEncryptionSheet = false
                    verify()
                }
            },
            onViewFingerprint = {
                showEncryptionSheet = false
                showFingerprintSheet = true
            },
        )
    }

    // UI-031 device fingerprint sheet
    if (showFingerprintSheet) {
        FlashFingerprintSheet(
            peerTitle = state.header.title,
            isVerified = isPeerVerified,
            localFingerprint = localFingerprint,
            peerFingerprint = peerFingerprint,
            onDismiss = { showFingerprintSheet = false },
        )
    }

    // UI-018 Full-screen media viewer overlay.
    // Items intentionally persist after dismissal so the exit animation fades out real content;
    // they are replaced on next open and only composed while the overlay is visible/leaving.
    // Hero v2: when the viewer may morph it animates itself (open from the tile, close back to it
    // or fly away), so the host adds no scale of its own; reduced motion and the low tiers keep the
    // quick fade (media-viewer.md "Hero v2").
    val viewerSelfAnimates = !motion.reduceMotion && !ultraLowUi && !FlashTheme.minimalChrome
    AnimatedVisibility(
        visible = mediaViewerVisible,
        enter = if (viewerSelfAnimates && pendingViewerOrigin != null) EnterTransition.None else motion.mediaOpenEnter(),
        exit = if (viewerSelfAnimates) ExitTransition.None else motion.mediaOpenExit(),
    ) {
        if (mediaViewerItems.isNotEmpty()) {
            FlashMediaViewer(
                items = mediaViewerItems,
                initialIndex = mediaViewerStartIndex,
                initialPlayVideo = mediaViewerItems.getOrNull(mediaViewerStartIndex)?.image?.isVideo == true,
                progressiveFor = progressiveFor,
                progressiveForTransfer = progressiveForTransfer,
                originBounds = pendingViewerOrigin,
                originBoundsFor = { page -> mediaViewerItems.getOrNull(page)?.image?.id?.let { chatGeometry.boundsForImage(it) } },
                onDismiss = {
                    mediaViewerVisible = false
                    pendingViewerOrigin = null
                },
                onSave = { index ->
                    val image = mediaViewerItems.getOrNull(index)?.image
                    if (image?.uri != null) {
                        val resolvedMime = if (image.isVideo && !image.mimeType.startsWith("video/", ignoreCase = true)) {
                            "video/mp4"
                        } else {
                            image.mimeType
                        }
                        onSaveImage(image.uri, resolvedMime)
                    } else {
                        showMessage(notReadyLabel(image))
                    }
                },
                onShare = { index ->
                    val image = mediaViewerItems.getOrNull(index)?.image
                    if (image?.uri != null) {
                        onShareImage(image.uri, image.mimeType)
                    } else {
                        showMessage(notReadyLabel(image))
                    }
                },
                onForward = { index ->
                    val image = mediaViewerItems.getOrNull(index)?.image
                    val imgUri = image?.uri
                    if (imgUri != null) {
                        val payload = FlashSharePayloadUi(
                            items = listOf(FlashShareItemUi(uri = imgUri, name = "Media", mimeType = image.mimeType)),
                        )
                        if (forwardRecipients.isNotEmpty() || forwardRecentChats.isNotEmpty() || forwardPairedDevices.isNotEmpty()) {
                            pendingForwardPayload = payload
                        } else {
                            onShareImage(imgUri, image.mimeType)
                        }
                    } else {
                        showMessage(notReadyLabel(image))
                    }
                },
                onPlayVideo = { index ->
                    // The error banner opens the system player when inline playback fails.
                    val item = mediaViewerItems.getOrNull(index)
                    val uri = item?.image?.uri
                    if (item != null && uri != null) {
                        onOpenAttachment(uri, item.image.mimeType, item.senderName)
                    } else {
                        showMessage("Video not available yet")
                    }
                },
            )
        }
    }

    // Task 3.1: Native In-App Forwarding Sheet
    pendingForwardPayload?.let { payload ->
        val effectiveRecentChats = remember(forwardRecentChats, forwardRecipients) {
            if (forwardRecentChats.isNotEmpty()) {
                forwardRecentChats.distinctBy { it.id }
            } else {
                forwardRecipients.filter { it.isGroup || !it.isPaired }.distinctBy { it.id }
            }
        }
        val effectivePairedDevices = remember(forwardPairedDevices, forwardRecipients) {
            if (forwardPairedDevices.isNotEmpty()) {
                forwardPairedDevices.distinctBy { it.id }
            } else {
                forwardRecipients.filter { it.isPaired && !it.isGroup }.distinctBy { it.id }
            }
        }
        FlashShareTargetSheet(
            payload = payload,
            title = "Forward message",
            pairedDevices = effectivePairedDevices,
            recentChats = effectiveRecentChats,
            nearbyDevices = emptyList(),
            isScanning = false,
            onSelectRecipient = { recipient ->
                onForwardToRecipients(listOf(recipient), payload)
                pendingForwardPayload = null
                showMessage("Forwarded to ${recipient.name}")
            },
            onForward = { chosen ->
                onForwardToRecipients(chosen, payload)
                pendingForwardPayload = null
                showMessage("Forwarded to ${chosen.size} chats")
            },
            onDismiss = { pendingForwardPayload = null },
        )
    }

    // D7a: the snackbar host is the LAST sibling of this screen, not the Scaffold's `snackbarHost`
    // slot. Six of the messages raised here come from inside the focus overlay and the media viewer,
    // both emitted after the Scaffold and therefore painted over anything the Scaffold owns — a host
    // in that slot would have shown them underneath a full-screen overlay. An idle SnackbarHost
    // composes nothing and this Box takes no pointer input, so it costs nothing when nothing is shown.
    // The insets keep the message off the navigation bar and above the keyboard, where a Toast sat.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .imePadding(),
        contentAlignment = Alignment.BottomCenter,
    ) {
        SnackbarHost(hostState = snackbarHostState)
    }
}

/**
 * UI-009 Pure reaction toggling logic for message list.
 */
/**
 * F3: the local reaction toggles the durable list has not echoed yet, as `messageId → emoji → self reacted`.
 * [apply] is idempotent: it only toggles where the durable row still differs, so an echoed entry is a no-op until
 * [settle] drops it.
 */
internal object FlashPendingReactions {
    fun record(pending: Map<String, Map<String, Boolean>>, messageId: String, emoji: String, selfReacted: Boolean): Map<String, Map<String, Boolean>> =
        pending + (messageId to (pending[messageId].orEmpty() + (emoji to selfReacted)))

    fun apply(messages: List<FlashMessageUi>, pending: Map<String, Map<String, Boolean>>): List<FlashMessageUi> {
        if (pending.isEmpty()) return messages
        var out = messages
        for ((messageId, wanted) in pending) {
            for ((emoji, self) in wanted) {
                val msg = out.firstOrNull { it.id == messageId } ?: break
                if (selfReacted(msg, emoji) != self) out = toggleMessageReaction(out, messageId, emoji)
            }
        }
        return out
    }

    /** Drops what the durable list now shows, and toggles on messages that are gone. */
    fun settle(messages: List<FlashMessageUi>, pending: Map<String, Map<String, Boolean>>): Map<String, Map<String, Boolean>> {
        val byId = messages.associateBy { it.id }
        return pending.mapNotNull { (messageId, wanted) ->
            val msg = byId[messageId] ?: return@mapNotNull null
            val left = wanted.filter { (emoji, self) -> selfReacted(msg, emoji) != self }
            if (left.isEmpty()) null else messageId to left
        }.toMap()
    }

    private fun selfReacted(msg: FlashMessageUi, emoji: String): Boolean =
        msg.reactions.any { it.emoji == emoji && it.isSelfReacted }
}

fun toggleMessageReaction(
    messages: List<FlashMessageUi>,
    messageId: String,
    emoji: String,
): List<FlashMessageUi> {
    return messages.map { msg ->
        if (msg.id != messageId) return@map msg

        val existingIndex = msg.reactions.indexOfFirst { it.emoji == emoji }
        val updatedReactions = if (existingIndex >= 0) {
            val existing = msg.reactions[existingIndex]
            if (existing.isSelfReacted) {
                if (existing.count <= 1) {
                    msg.reactions.filterIndexed { i, _ -> i != existingIndex }
                } else {
                    msg.reactions.mapIndexed { i, r ->
                        if (i == existingIndex) r.copy(count = r.count - 1, isSelfReacted = false) else r
                    }
                }
            } else {
                msg.reactions.mapIndexed { i, r ->
                    if (i == existingIndex) r.copy(count = r.count + 1, isSelfReacted = true) else r
                }
            }
        } else {
            msg.reactions + FlashReaction(emoji = emoji, count = 1, isSelfReacted = true)
        }
        msg.copy(reactions = updatedReactions)
    }
}

/**
 * Copy for a viewer action on a page whose bytes have not landed yet. The album mixes photos and
 * clips, so a hardcoded "Image not available yet" was wrong on half its pages.
 */
private fun notReadyLabel(image: FlashImageAttachmentUi?): String =
    if (image?.isVideo == true) "Video not available yet" else "Image not available yet"

/**
 * Ongoing call banner displayed at top of group conversation when an active call is ongoing.
 */
@Composable
fun FlashOngoingCallBanner(
    ongoingCall: com.transfer.flash.core.messaging.model.FlashActiveGroupCallBarUi,
    modifier: Modifier = Modifier,
    onJoin: () -> Unit = {},
) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    val callGreen = Color(0xFF22C55E)
    val background = callGreen.copy(alpha = 0.12f)
    val contentColor = colors.textPrimary

    val typeLabel = if (ongoingCall.video) "Ongoing video call" else "Ongoing call"
    val countLabel = if (ongoingCall.participantCount > 0) {
        "$typeLabel • ${ongoingCall.participantCount} in call"
    } else {
        typeLabel
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .background(background)
            .padding(horizontal = FlashSpacing.space16, vertical = FlashSpacing.space8)
            .semantics(mergeDescendants = true) {
                contentDescription = countLabel
            },
    ) {
        FlashIcon(
            icon = if (ongoingCall.video) FlashIcons.VideoCall else FlashIcons.Call,
            contentDescription = null,
            tint = callGreen,
            size = FlashDimensions.iconSm,
        )
        FlashText(
            text = countLabel,
            style = typography.metadataEmphasis,
            color = contentColor,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier
                .clip(FlashShapes.chip)
                .background(callGreen)
                .defaultMinSize(minHeight = 32.dp)
                .clickable(onClick = onJoin)
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    contentDescription = "Join call"
                }
                .padding(horizontal = 14.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            FlashText(
                text = "Join",
                style = typography.metadataEmphasis,
                color = Color.White,
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun FlashConversationScreenPreview() {
    FlashTheme {
        FlashConversationScreen(
            state = sampleFlashConversationState(),
            onBack = {},
            onOpenPeerDetails = {},
            onSendText = {},
            onAttachmentClick = {},
        )
    }
}

/** T8: one in-flight send morph; the destination rect arrives after the echo row is measured. */
private data class SendMorphToken(
    val text: String,
    val targetId: String,
    val from: Rect,
    val to: Rect? = null,
)

/** T8: monotonic clock shared by the reaction-flight overlay and its tokens. */
private val reactionFlightClock = kotlin.time.TimeSource.Monotonic.markNow()

private fun reactionFlightNowMs(): Long = reactionFlightClock.elapsedNow().inWholeMilliseconds

/**
 * TGFIX-CHAT-08/-09: the reaction flights, drawn above the list. Owns its frame clock so that only
 * the glyphs' offset and alpha lambdas read it; the caller recomposes only when a flight starts or
 * ends. [targetVisible] drops a flight whose destination row has left the screen.
 */
@Composable
private fun FlashReactionFlightOverlay(
    flights: List<FlashReactionFlight>,
    contentOrigin: () -> Offset,
    targetVisible: (String) -> Boolean,
    onFlightsChanged: (List<FlashReactionFlight>) -> Unit,
) {
    val clock = remember { androidx.compose.runtime.mutableLongStateOf(reactionFlightNowMs()) }
    val currentFlights by rememberUpdatedState(flights)
    val currentOnChanged by rememberUpdatedState(onFlightsChanged)
    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos { clock.longValue = reactionFlightNowMs() }
            val all = currentFlights
            val live = FlashReactionFlightMath.live(all, clock.longValue, targetVisible)
            if (live.size != all.size) currentOnChanged(live)
            if (live.isEmpty()) break
        }
    }
    flights.forEach { flight ->
        val typography = FlashTheme.typography
        FlashText(
            text = flight.emoji,
            style = typography.headingMedium,
            color = FlashTheme.colors.textPrimary,
            modifier = Modifier
                .offset {
                    val progress = flightProgress(flight, clock.longValue)
                    val point = FlashReactionFlightMath.pointAt(flight.from, flight.to, progress)
                    val origin = contentOrigin()
                    IntOffset((point.x - origin.x).roundToInt(), (point.y - origin.y).roundToInt())
                }
                .graphicsLayer {
                    val raw = (clock.longValue - flight.startedAtMs).toFloat() / FlashReactionFlightMath.DURATION_MS
                    alpha = if (raw < 0f || raw > 1f) 0f else 1f - raw * 0.35f
                },
        )
    }
}

private fun flightProgress(flight: FlashReactionFlight, nowMs: Long): Float =
    ((nowMs - flight.startedAtMs).toFloat() / FlashReactionFlightMath.DURATION_MS).coerceIn(0f, 1f)
