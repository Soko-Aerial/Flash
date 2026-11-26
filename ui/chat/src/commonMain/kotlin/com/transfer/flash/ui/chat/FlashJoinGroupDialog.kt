package com.transfer.flash.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.transfer.flash.ui.avatar.FlashAvatar
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashShapes
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme

/**
 * UI-054: Join group confirmation dialog and manual link paste entry point.
 */
@Composable
public fun FlashJoinGroupDialog(
    onDismiss: () -> Unit,
    onJoin: (String) -> Unit,
    modifier: Modifier = Modifier,
    initialInviteUrl: String? = null,
    pendingStatusSentence: String? = null,
    onCancelPendingJoin: (() -> Unit)? = null,
    onUseAnotherLink: (() -> Unit)? = null,
    isJoining: Boolean = false,
    joinError: String? = null,
    /** The name this device knows the inviter by, or null when it is a stranger (the dialog then says so). */
    resolveInviterName: (com.transfer.flash.core.security.group.GroupInvite) -> String? = { null },
) {
    val colors = FlashTheme.colors
    val clipboardManager = LocalClipboardManager.current
    var inputUrl by remember(initialInviteUrl) { mutableStateOf(initialInviteUrl.orEmpty()) }
    val parsedInvite = remember(inputUrl) {
        if (inputUrl.isNotBlank()) FlashGroupInviteJoinMath.parseInviteUrl(inputUrl) else null
    }

    val hubInvite = remember(inputUrl) { FlashGroupInviteJoinMath.isHubGroupInvite(inputUrl) }

    FlashConfirmHost(
        onDismiss = onDismiss,
        containerColor = colors.backgroundSurface,
        modifier = modifier,
        title = {
            if (pendingStatusSentence != null) {
                FlashText(
                    text = "Joining Group",
                    style = FlashTheme.typography.headingMedium,
                    color = colors.textPrimary,
                )
            } else if (parsedInvite != null) {
                FlashText(
                    text = FlashGroupInviteJoinMath.joinConfirmationTitle(parsedInvite.groupName),
                    style = FlashTheme.typography.headingMedium,
                    color = colors.textPrimary,
                )
            } else {
                FlashText(
                    text = if (hubInvite) "Join Hub group?" else "Join with invite link",
                    style = FlashTheme.typography.headingMedium,
                    color = colors.textPrimary,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = FlashSpacing.space8),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(FlashSpacing.space12),
            ) {
                if (pendingStatusSentence != null) {
                    // Pending state
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(colors.accentFill.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        FlashIcon(
                            icon = FlashIcons.Clock,
                            contentDescription = "Pending",
                            tint = colors.accentFill,
                        )
                    }
                    FlashText(
                        text = pendingStatusSentence,
                        style = FlashTheme.typography.bodyDefault,
                        color = colors.textPrimary,
                        textAlign = TextAlign.Center,
                    )
                    if (onUseAnotherLink != null) {
                        TextButton(
                            onClick = {
                                inputUrl = ""
                                onUseAnotherLink()
                            },
                        ) {
                            androidx.compose.material3.Text("Use another link", color = colors.textLink)
                        }
                    }
                } else if (parsedInvite != null) {
                    // Decoded preview state
                    FlashAvatar(
                        initials = parsedInvite.groupName.take(2).uppercase().ifEmpty { "GP" },
                        seed = parsedInvite.groupId,
                        size = 56.dp,
                    )
                    FlashText(
                        text = FlashGroupInviteJoinMath.joinConfirmationMessage(
                            parsedInvite.groupName,
                            resolveInviterName(parsedInvite),
                        ),
                        style = FlashTheme.typography.bodyDefault,
                        color = colors.textSecondary,
                        textAlign = TextAlign.Center,
                    )
                    if (parsedInvite.addressHints.isNotEmpty()) {
                        FlashText(
                            text = "${parsedInvite.addressHints.size} network address hint(s) provided",
                            style = FlashTheme.typography.metadataDefault,
                            color = colors.textTertiary,
                            textAlign = TextAlign.Center,
                        )
                    }
                } else if (hubInvite) {
                    FlashText(
                        text = "This link uses your current Hub enrollment. The group may need an administrator to approve your request.",
                        style = FlashTheme.typography.bodyDefault,
                        color = colors.textSecondary,
                        textAlign = TextAlign.Center,
                    )
                } else {
                    // Link input state
                    FlashText(
                        text = "Paste the Flash group invite link to join.",
                        style = FlashTheme.typography.bodyDefault,
                        color = colors.textSecondary,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(FlashShapes.composerInput)
                            .background(colors.composerInputBackground)
                            .border(FlashDimensions.borderHairline, colors.borderDefault, FlashShapes.composerInput)
                            .padding(horizontal = FlashSpacing.space12, vertical = FlashSpacing.space8),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BasicTextField(
                            value = inputUrl,
                            onValueChange = { inputUrl = it },
                            modifier = Modifier
                                .weight(1f)
                                .padding(vertical = FlashSpacing.space4),
                            maxLines = 2,
                            textStyle = FlashTheme.typography.bodyDefault.copy(color = colors.textPrimary),
                            cursorBrush = SolidColor(colors.accentFill),
                            decorationBox = { innerTextField ->
                                if (inputUrl.isEmpty()) {
                                    FlashText(
                                        text = "Invite link",
                                        style = FlashTheme.typography.bodyDefault,
                                        color = colors.textTertiary,
                                    )
                                }
                                innerTextField()
                            },
                        )
                        if (inputUrl.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .clickable { inputUrl = "" }
                                    .semantics { role = Role.Button; contentDescription = "Clear invite link" },
                                contentAlignment = Alignment.Center,
                            ) {
                                FlashIcon(
                                    icon = FlashIcons.Close,
                                    contentDescription = null,
                                    size = FlashDimensions.iconSm,
                                    tint = colors.textSecondary,
                                )
                            }
                        }
                    }
                    // Paste Button
                    Row(
                        modifier = Modifier
                            .clip(FlashShapes.chip)
                            .background(colors.backgroundSurfaceSubtle)
                            .clickable {
                                clipboardManager.getText()?.text?.let { pasted ->
                                    if (FlashGroupInviteJoinMath.isInviteUrl(pasted)) {
                                        inputUrl = FlashGroupInviteJoinMath.extractInviteUrl(pasted) ?: pasted
                                    } else {
                                        inputUrl = pasted
                                    }
                                }
                            }
                            .padding(horizontal = FlashSpacing.space12, vertical = FlashSpacing.space8),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
                    ) {
                        FlashIcon(
                            icon = FlashIcons.Copy,
                            contentDescription = "Paste",
                            tint = colors.textLink,
                        )
                        FlashText(
                            text = "Paste from clipboard",
                            style = FlashTheme.typography.metadataEmphasis,
                            color = colors.textLink,
                        )
                    }
                    if (inputUrl.isNotBlank() && parsedInvite == null) {
                        FlashText(
                            text = "That group invite link is invalid.",
                            style = FlashTheme.typography.metadataDefault,
                            color = colors.textError,
                        )
                    }
                }
                if (!joinError.isNullOrBlank() && pendingStatusSentence == null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(FlashShapes.chip)
                            .background(colors.backgroundSurfaceSubtle)
                            .padding(FlashSpacing.space12),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
                    ) {
                        FlashIcon(
                            icon = FlashIcons.Failed,
                            contentDescription = null,
                            tint = colors.textError,
                            size = FlashDimensions.iconSm,
                        )
                        FlashText(
                            text = joinError,
                            style = FlashTheme.typography.metadataEmphasis,
                            color = colors.textError,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (pendingStatusSentence != null) {
                if (onCancelPendingJoin != null) {
                    TextButton(onClick = onCancelPendingJoin) {
                        androidx.compose.material3.Text("Cancel request", color = colors.textError)
                    }
                }
            } else if (parsedInvite != null || hubInvite) {
                TextButton(
                    enabled = !isJoining,
                    onClick = { onJoin(inputUrl) },
                ) {
                    androidx.compose.material3.Text(
                        if (isJoining) "Joining..." else "Join group",
                        color = if (isJoining) colors.textTertiary else colors.textLink,
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                androidx.compose.material3.Text("Close", color = colors.textSecondary)
            }
        },
    )
}

/** Maps a [com.transfer.flash.core.common.result.FlashError] from joining a group invite to a user-readable message. */
public fun joinGroupErrorMessage(error: com.transfer.flash.core.common.result.FlashError): String = when (error) {
    is com.transfer.flash.core.common.result.FlashError.NetworkUnavailable ->
        error.message?.takeIf { it.isNotBlank() } ?: "Couldn't reach the Hub. Check your connection and try again."
    is com.transfer.flash.core.common.result.FlashError.ConnectionTimeout ->
        error.message?.takeIf { it.isNotBlank() } ?: "Connection timed out. Try again."
    is com.transfer.flash.core.common.result.FlashError.PeerUnavailable ->
        error.message?.takeIf { it.isNotBlank() } ?: "Peer unavailable. Try again when a member is online."
    is com.transfer.flash.core.common.result.FlashError.Domain ->
        error.message.ifBlank { "Couldn't join group" }
    is com.transfer.flash.core.common.result.FlashError.Unknown ->
        error.message.ifBlank { "Couldn't join group" }
    is com.transfer.flash.core.common.result.FlashError.TransferFailed ->
        error.reason.ifBlank { "Couldn't join group" }
    is com.transfer.flash.core.common.result.FlashError.StorageError ->
        error.message.ifBlank { "Couldn't join group" }
    is com.transfer.flash.core.common.result.FlashError.Cancelled ->
        error.reason?.takeIf { it.isNotBlank() } ?: "Join request cancelled."
    is com.transfer.flash.core.common.result.FlashError.ProtocolMismatch ->
        "Incompatible Flash version (expected ${error.expected}, got ${error.actual})."
    is com.transfer.flash.core.common.result.FlashError.VerificationFailed ->
        "Invite verification failed."
}
