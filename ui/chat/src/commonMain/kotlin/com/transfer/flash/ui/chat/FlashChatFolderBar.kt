package com.transfer.flash.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.transfer.flash.core.messaging.model.FlashChatListItemUi
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashShapes
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme

/**
 * Task 7c: the chat-list folder filter bar — All, Unread, Direct, Groups, then the user's folders.
 *
 * Sits as the first row of the chat list, above the archived-chats entry. Chips reuse the search
 * scope chip's visual recipe (accent tint when selected, hairline border otherwise) but are
 * **radio buttons**: exactly one filter is active at a time, so the semantics say so.
 *
 * Each chip appends its unread count when it has one ("Unread · 3") and its spoken label names both
 * the filter and the count. The last chip opens the folder sheet; it is absent when the host has no
 * way to store a change, so it can never be a dead button.
 *
 * [items] must be the **whole** chat list, not the filtered one: every chip counts its own subset.
 */
@Composable
public fun FlashChatFolderBar(
    items: List<FlashChatListItemUi>,
    folders: List<FlashChatFolder>,
    selectedId: String?,
    onSelect: (String?) -> Unit,
    onManage: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val tabFolders = remember(folders) {
        folders.filter { it.kind == FlashChatFolderKind.Custom && it.showInTabBar }
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = FlashSpacing.space12, vertical = FlashSpacing.space8),
        horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlashChatFolderMath.builtInFolders.forEach { folder ->
            FlashChatFolderChip(
                folder = folder,
                unreadCount = FlashChatFolderMath.unreadCount(items, folder),
                selected = when (folder.kind) {
                    FlashChatFolderKind.All -> selectedId == null || selectedId == FlashChatFolderMath.ALL_ID
                    else -> selectedId == folder.id
                },
                onClick = {
                    onSelect(if (folder.kind == FlashChatFolderKind.All) null else folder.id)
                },
            )
        }
        tabFolders.forEach { folder ->
            FlashChatFolderChip(
                folder = folder,
                unreadCount = FlashChatFolderMath.unreadCount(items, folder),
                selected = selectedId == folder.id,
                onClick = { onSelect(folder.id) },
            )
        }
        if (onManage != null) {
            FlashChatFolderManageChip(onClick = onManage)
        }
    }
}

/** One filter chip: accent tint when selected, count appended to the label when there is one. */
@Composable
private fun FlashChatFolderChip(
    folder: FlashChatFolder,
    unreadCount: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FlashTheme.colors
    val label = FlashChatFolderMath.chipLabel(folder, unreadCount)
    val spoken = buildString {
        append(folder.name)
        append(" filter")
        if (unreadCount > 0) append(", $unreadCount unread")
        if (selected) append(", selected")
    }
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = FlashDimensions.minTouchTarget, minHeight = FlashDimensions.minTouchTarget)
            .clip(FlashShapes.chip)
            .background(
                if (selected) colors.accentPrimary.copy(alpha = 0.18f) else colors.backgroundSurfaceSubtle,
            )
            .border(
                width = FlashDimensions.borderHairline,
                color = if (selected) colors.accentPrimary else colors.borderSubtle,
                shape = FlashShapes.chip,
            )
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = FlashSpacing.space12)
            .semantics { contentDescription = spoken },
        contentAlignment = Alignment.Center,
    ) {
        FlashText(
            text = label,
            style = FlashTheme.typography.captionDefault,
            color = if (selected) colors.accentPrimary else colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The "Edit" chip that opens the folder sheet. A button, not a filter, so it is not selectable. */
@Composable
private fun FlashChatFolderManageChip(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FlashTheme.colors
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = FlashDimensions.minTouchTarget, minHeight = FlashDimensions.minTouchTarget)
            .clip(FlashShapes.chip)
            .background(colors.backgroundSurfaceSubtle)
            .border(FlashDimensions.borderHairline, colors.borderSubtle, FlashShapes.chip)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = FlashSpacing.space12)
            .semantics { contentDescription = "Edit chat folders" },
        contentAlignment = Alignment.Center,
    ) {
        FlashText(
            text = "Edit",
            style = FlashTheme.typography.captionDefault,
            color = colors.accentPrimary,
            maxLines = 1,
        )
    }
}

/**
 * Task 7c: the honest empty state of a filter that has no chats, replacing the first-run panel.
 *
 * A folder that matches nothing is not a new install, so it never offers "Find devices"; a custom
 * folder offers the only useful next step instead — choosing which chats belong in it.
 */
@Composable
internal fun FlashChatFolderEmptyState(
    folder: FlashChatFolder,
    onChooseChats: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = FlashSpacing.space24, vertical = FlashSpacing.space32),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
    ) {
        FlashText(
            text = folderEmptyMessage(folder),
            style = typography.bodyEmphasis,
            color = colors.textPrimary,
        )
        FlashText(
            text = folderEmptyHint(folder),
            style = typography.metadataDefault,
            color = colors.textSecondary,
        )
        if (folder.kind == FlashChatFolderKind.Custom && onChooseChats != null) {
            Box(
                modifier = Modifier
                    .heightIn(min = FlashDimensions.minTouchTarget)
                    .clip(FlashShapes.chip)
                    .background(colors.accentFill)
                    .clickable(role = Role.Button, onClick = onChooseChats)
                    .padding(horizontal = FlashSpacing.space16)
                    .semantics { contentDescription = "Choose chats for ${folder.name}" },
                contentAlignment = Alignment.Center,
            ) {
                FlashText(
                    text = "Choose chats",
                    style = typography.bodyEmphasis,
                    color = colors.onAccentFill,
                )
            }
        }
    }
}

private fun folderEmptyMessage(folder: FlashChatFolder): String = when (folder.kind) {
    FlashChatFolderKind.All -> "No chats yet"
    FlashChatFolderKind.Unread -> "No unread chats"
    FlashChatFolderKind.Direct -> "No direct chats"
    FlashChatFolderKind.Groups -> "No group chats"
    FlashChatFolderKind.Custom -> "No chats in this folder"
}

private fun folderEmptyHint(folder: FlashChatFolder): String = when (folder.kind) {
    FlashChatFolderKind.All -> "New conversations appear here."
    FlashChatFolderKind.Unread -> "Everything here has been read."
    FlashChatFolderKind.Direct -> "Group conversations are in Groups."
    FlashChatFolderKind.Groups -> "Group conversations appear here."
    FlashChatFolderKind.Custom -> "Add the conversations you want to see here."
}
