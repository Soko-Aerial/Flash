package com.transfer.flash.ui.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.transfer.flash.core.common.model.FlashPeerPresence
import com.transfer.flash.core.messaging.model.FlashChatHeaderUiState
import com.transfer.flash.core.messaging.model.FlashNetworkTransport
import com.transfer.flash.core.messaging.util.sampleDirectChatHeader
import com.transfer.flash.core.messaging.util.sampleFlashConversationState
import com.transfer.flash.ui.avatar.FlashAvatar
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.icons.FlashIconSpec
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.theme.FlashChromeRole
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashHaptic
import com.transfer.flash.ui.theme.FlashShapes
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.ui.theme.flashPressScale
import com.transfer.flash.ui.theme.rememberFlashHaptics
import org.jetbrains.compose.ui.tooling.preview.Preview

@Composable
fun FlashChatHeader(
    state: FlashChatHeaderUiState,
    onBack: () -> Unit,
    onAvatarClick: () -> Unit,
    modifier: Modifier = Modifier,
    onCallClick: () -> Unit = {},
    onVideoCallClick: () -> Unit = {},
    /**
     * Whether the video button renders alongside the voice button (Phase 33a).
     *
     * Defaulted true so existing hosts are unchanged. The desktop passes false until 33c:
     * 33a is audio-only, and a visible video button with nowhere to go would be the dead-
     * control trap again.
     */
    showVideoCallAction: Boolean = true,
    onMenuClick: () -> Unit = {},
    /**
     * UI-031: verification-aware encryption trust state for the status-line badge. When not
     * [FlashEncryptionBadgeState.None], the tappable [FlashEncryptionBadge] replaces the static
     * lock icon and [onEncryptionClick] opens the trust sheet. Defaults to None so callers that
     * don't wire encryption (previews) keep the legacy static [state.isEncrypted] lock icon.
     */
    encryptionState: FlashEncryptionBadgeState = FlashEncryptionBadgeState.None,
    onEncryptionClick: () -> Unit = {},
    /**
     * False for a peer whose pairing was revoked (ADR-351). The transport may still be up because
     * Flash admits unpaired sessions for pairing, so presence alone must not say "Connected".
     */
    isPeerTrusted: Boolean = true,
    /** Anchored menu slot placed directly under the More button on the top right. */
    menuContent: @Composable () -> Unit = {},
    /**
     * Task 7b: the optional per-conversation accent, already clamped for the active theme. It tints
     * the conversation title only; the status line, the actions and the background are untouched,
     * and null (the default) keeps today's `textPrimary`.
     */
    titleAccent: Color? = null,
) {
    val colors = FlashTheme.colors
    val haptics = rememberFlashHaptics()
    // UI-037 conversation-open handoff: the avatar springs up from 0.85 and the title slides in
    // from the leading edge while the message list runs its own messageEnter() stagger. Keyed on
    // the conversation identity so switching peers replays it; both reads are deferred into
    // graphicsLayer, so the header does not recompose per frame. Collapses under reduce-motion
    // (rememberStaggerProgress starts at 1f).
    val entryKey = state.avatarSeed
    val avatarEntry = FlashTheme.motion.rememberStaggerProgress(index = 0, key = entryKey)
    val titleEntry = FlashTheme.motion.rememberStaggerProgress(index = 1, key = entryKey)
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    Column(
        modifier = modifier
            .fillMaxWidth()
            // T9: the one chrome surface that may be translucent; it falls back to the opaque
            // surface under reduced motion, minimal chrome or the ultra-low tier.
            .flashChromeGlass(FlashChromeRole.Header, colors.backgroundSurface)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .padding(horizontal = FlashSpacing.space2),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlashHeaderIconButton(
                onClick = {
                    haptics(FlashHaptic.Tick)
                    onBack()
                },
                description = "Back",
            ) {
                FlashIcon(icon = FlashIcons.Back)
            }

            val avatarEntryModifier = Modifier.graphicsLayer {
                val scale = AvatarEntryScale + (1f - AvatarEntryScale) * avatarEntry.value
                scaleX = scale
                scaleY = scale
                alpha = avatarEntry.value
            }

            if (state.isGroup && state.memberInitials.size >= 2) {
                // UI-028: collage identity built from member initials.
                FlashGroupAvatar(
                    initials = state.memberInitials,
                    seed = state.avatarSeed,
                    size = 34.dp,
                    modifier = avatarEntryModifier
                        .clip(CircleShape)
                        .clickable(onClick = onAvatarClick)
                        // UI-038: group collage opens group info — expose as a labeled button.
                        .semantics {
                            role = Role.Button
                            contentDescription = "View conversation info"
                        },
                )
            } else {
                FlashAvatar(
                    initials = state.avatarInitials,
                    seed = state.avatarSeed,
                    size = 34.dp,
                    modifier = avatarEntryModifier
                        .clip(CircleShape)
                        .clickable(onClick = onAvatarClick)
                        // UI-038: avatar opens the peer/group profile — expose as a labeled button.
                        .semantics {
                            role = Role.Button
                            contentDescription = "View conversation info"
                        },
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = FlashSpacing.space4)
                    .graphicsLayer {
                        val travel = (1f - titleEntry.value) * TitleEntryTravel.toPx()
                        translationX = if (isRtl) travel else -travel
                        alpha = titleEntry.value
                    },
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
                ) {
                    FlashText(
                        text = state.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = FlashTheme.typography.headingConversation,
                        color = titleAccent ?: colors.textPrimary,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (state.isColleague && !state.isGroup) {
                        FlashColleagueTrustChip(orgName = state.orgName)
                    }
                }
                FlashChatHeaderStatusLine(
                    state = state,
                    encryptionState = encryptionState,
                    onEncryptionClick = onEncryptionClick,
                    isPeerTrusted = isPeerTrusted,
                )
            }

            FlashChatHeaderActions(
                state = state,
                onCallClick = onCallClick,
                onVideoCallClick = onVideoCallClick,
                showVideoCallAction = showVideoCallAction,
                onMenuClick = onMenuClick,
                menuContent = menuContent,
            )
        }
        // Hairline divider (design-system drawn; no Material divider component)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(FlashDimensions.borderHairline)
                .background(colors.borderSubtle),
        )
    }
}

@Composable
private fun FlashChatHeaderStatusLine(
    state: FlashChatHeaderUiState,
    encryptionState: FlashEncryptionBadgeState = FlashEncryptionBadgeState.None,
    onEncryptionClick: () -> Unit = {},
    isPeerTrusted: Boolean = true,
) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    val statusKey = remember(
        state.presence, state.memberSummary, state.transport, state.isEncrypted,
        state.memberCount, state.onlineCount, state.typingMemberNames, encryptionState, isPeerTrusted,
    ) {
        "${state.presence}:${state.memberSummary}:${state.transport}:${state.isEncrypted}:" +
            "${state.memberCount}:${state.onlineCount}:${state.typingMemberNames}:$encryptionState:$isPeerTrusted"
    }

    val motion = FlashTheme.motion
    AnimatedContent(
        targetState = statusKey,
        transitionSpec = { motion.statusCrossfade() },
        label = "flashChatHeaderStatus",
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space2),
        ) {
            val showTypingDots = state.presence != FlashPeerPresence.Offline &&
                (state.presence == FlashPeerPresence.Typing || state.typingMemberNames.isNotEmpty())
            val typingLabel = if (showTypingDots) {
                FlashGroupHeaderMath.typingStatusLabel(state.typingMemberNames)
                    ?: if (state.isGroup) "typing…" else null
            } else {
                null
            }

            when {
                // Named multi-person typing (groups): dots + who is typing.
                showTypingDots && state.isGroup -> {
                    FlashHeaderTypingStatus()
                    if (typingLabel != null) {
                        Spacer(modifier = Modifier.width(FlashSpacing.space4))
                        FlashText(
                            text = typingLabel,
                            style = typography.metadataEmphasis,
                            color = colors.textLink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                showTypingDots -> {
                    FlashHeaderTypingStatus()
                }

                else -> {
                    if (isPeerTrusted && !state.isGroup) {
                        // UI-030b: solid = Connected, ring = Online (seen, no session).
                        FlashPresenceDot(presence = state.presence, size = 8.dp)
                    }
                    val label = headerStatusLabel(state, isPeerTrusted)
                        ?: FlashGroupHeaderMath.groupSubtitle(state.memberSummary, state.memberCount, state.onlineCount)
                        ?: ""
                    FlashText(
                        text = label,
                        modifier = Modifier.weight(1f, fill = false),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = typography.metadataDefault,
                        color = colors.textSecondary,
                    )
                    FlashChatHeaderTransportIcon(state.transport)
                    // UI-031: verification-aware, tappable badge when the host wires encryption
                    // state; otherwise fall back to the legacy static lock icon.
                    if (encryptionState != FlashEncryptionBadgeState.None) {
                        FlashEncryptionBadge(
                            state = encryptionState,
                            compact = true,
                            onClick = onEncryptionClick,
                        )
                    } else if (state.isEncrypted) {
                        FlashIcon(
                            icon = FlashIcons.Encryption,
                            contentDescription = "Encrypted",
                            size = FlashDimensions.iconSm,
                            tint = colors.textTertiary,
                        )
                    }
                }
            }
        }
    }
}

/** Non-null unless both group subtitle sources are unavailable and presence has no copy. */
internal fun headerStatusLabel(
    state: FlashChatHeaderUiState,
    isPeerTrusted: Boolean = true,
): String? {
    if (state.isGroup) {
        return null // groups use the computed/explicit group subtitle path
    }
    // ADR-351: an unpaired session is still a session; it must not read "Connected".
    if (!isPeerTrusted) return "Not paired"
    return when (state.presence) {
        // UI-030b / owner decision P3: a live session reads "Connected"; seen without one, "Online".
        FlashPeerPresence.Online -> "Connected"
        FlashPeerPresence.Reachable -> "Online"
        // ADR-228: no Wi-Fi, but the radio can carry a text. Never "Offline" over a path that works.
        FlashPeerPresence.RadioOnly -> FlashCopyPresence.RADIO_ONLY
        FlashPeerPresence.Offline -> "Offline"
        FlashPeerPresence.Connecting -> "Connecting…"
        FlashPeerPresence.Typing -> "typing…"
    }
}

/**
 * ADR-228 copy for the one new presence state. Kept next to the other header strings so the Android and
 * desktop shells cannot drift; a test asserts the exact sentence ([FlashChatHeaderMathTest]).
 */
object FlashCopyPresence {
    /**
     * Short enough for the header line, and it does not promise an answer: a station cannot be polled, so
     * this says the text can go out, not that anyone is listening.
     */
    const val RADIO_ONLY: String = "Radio only · texts go over the air"
}

@Composable
private fun FlashChatHeaderTransportIcon(transport: FlashNetworkTransport) {
    val spec = transport.iconSpec() ?: return
    FlashIcon(
        icon = spec,
        size = FlashSpacing.space12,
        tint = FlashTheme.colors.textTertiary,
    )
}

@Composable
private fun FlashChatHeaderActions(
    state: FlashChatHeaderUiState,
    onCallClick: () -> Unit,
    onVideoCallClick: () -> Unit,
    showVideoCallAction: Boolean,
    onMenuClick: () -> Unit,
    menuContent: @Composable () -> Unit = {},
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (state.showCallActions) {
            FlashHeaderIconButton(onClick = onCallClick, description = "Voice call") {
                FlashIcon(icon = FlashIcons.Call)
            }
            if (showVideoCallAction) {
                FlashHeaderIconButton(onClick = onVideoCallClick, description = "Video call") {
                    FlashIcon(icon = FlashIcons.VideoCall)
                }
            }
        }
        Box {
            val menuAnchorFocusRequester = remember { FocusRequester() }
            FlashHeaderIconButton(
                onClick = onMenuClick,
                description = "Conversation menu",
                modifier = Modifier.focusRequester(menuAnchorFocusRequester),
            ) {
                FlashIcon(icon = FlashIcons.More)
            }
            CompositionLocalProvider(LocalFlashPopupAnchorFocusRequester provides menuAnchorFocusRequester) {
                menuContent()
            }
        }
    }
}

/** Custom 48dp touch-target header action — no Material IconButton. */
@Composable
private fun FlashHeaderIconButton(
    onClick: () -> Unit,
    description: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(FlashDimensions.minTouchTarget)
            // House press feel instead of a Material ripple, matching FlashChatListRow.
            .flashPressScale(interaction)
            .clip(CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .semantics {
                role = Role.Button
                contentDescription = description
            },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/** Scale the conversation avatar springs up from on open. */
private const val AvatarEntryScale = 0.85f

/** Distance the title/status block slides in from the leading edge on open. */
private val TitleEntryTravel: Dp = 12.dp

private fun FlashNetworkTransport.iconSpec(): FlashIconSpec? = when (this) {
    FlashNetworkTransport.Lan -> FlashIcons.Wifi
    FlashNetworkTransport.WifiDirect -> FlashIcons.WifiDirect
    FlashNetworkTransport.Relay -> FlashIcons.Relay
    // ADR-228: a radio-only peer shows the Bluetooth mark, the same one the Radio screen uses.
    FlashNetworkTransport.Radio -> FlashIcons.Bluetooth
    FlashNetworkTransport.Unknown -> null
}

@Preview(name = "Header — group LAN", showBackground = true, widthDp = 390)
@Composable
private fun FlashChatHeaderGroupPreview() {
    FlashTheme {
        FlashChatHeader(
            state = sampleFlashConversationState().header,
            onBack = {},
            onAvatarClick = {},
        )
    }
}

@Preview(name = "Header — direct Wi‑Fi Direct", showBackground = true, widthDp = 390)
@Composable
private fun FlashChatHeaderDirectPreview() {
    FlashTheme {
        FlashChatHeader(
            state = sampleDirectChatHeader(),
            onBack = {},
            onAvatarClick = {},
        )
    }
}

@Preview(name = "Header — typing", showBackground = true, widthDp = 390)
@Composable
private fun FlashChatHeaderTypingPreview() {
    FlashTheme {
        FlashChatHeader(
            state = sampleDirectChatHeader().copy(presence = FlashPeerPresence.Typing),
            onBack = {},
            onAvatarClick = {},
        )
    }
}

@Preview(name = "Header — dark", showBackground = true, widthDp = 390)
@Composable
private fun FlashChatHeaderDarkPreview() {
    FlashTheme(darkTheme = true) {
        FlashChatHeader(
            state = sampleDirectChatHeader().copy(transport = FlashNetworkTransport.Relay),
            onBack = {},
            onAvatarClick = {},
        )
    }
}

/**
 * Plan B Phase B3: Trust chip displayed in the conversation header and chat list
 * for verified organisation colleagues.
 */
@Composable
fun FlashColleagueTrustChip(
    orgName: String?,
    modifier: Modifier = Modifier,
) {
    val colors = FlashTheme.colors
    val a11yDesc = if (!orgName.isNullOrBlank()) "Colleague verified by $orgName" else FlashOrgStrings.ORG_CHIP_A11Y
    Box(
        modifier = modifier
            .clip(FlashShapes.chip)
            .background(colors.backgroundSurfaceSubtle)
            .border(FlashDimensions.borderHairline, colors.borderSubtle, FlashShapes.chip)
            .padding(horizontal = FlashSpacing.space8, vertical = FlashSpacing.space2)
            .semantics { contentDescription = a11yDesc },
        contentAlignment = Alignment.Center,
    ) {
        FlashText(
            text = FlashOrgStrings.chipText(orgName),
            style = FlashTheme.typography.captionEmphasis,
            color = colors.textLink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

