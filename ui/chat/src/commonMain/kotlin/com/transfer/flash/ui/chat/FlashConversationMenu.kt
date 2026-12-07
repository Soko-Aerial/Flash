package com.transfer.flash.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.transfer.flash.ui.icons.FlashIconSpec
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.theme.FlashHaptic
import com.transfer.flash.ui.theme.rememberFlashHaptics

/**
 * Pure visibility rules for the conversation three-dot menu (group Phase D). The app composes
 * them with its own capability flags so the menu stays data-driven and testable.
 */
public object FlashConversationMenuMath {
    /** Items for a 1:1 conversation. */
    public fun directItems(
        canRevokeTrust: Boolean,
    ): List<FlashConversationMenuItem> = buildList {
        add(FlashConversationMenuItem.VIEW_PROFILE)
        add(FlashConversationMenuItem.SEARCH)
        add(FlashConversationMenuItem.CHAT_APPEARANCE)
        if (canRevokeTrust) add(FlashConversationMenuItem.REVOKE_TRUST)
        add(FlashConversationMenuItem.MARK_UNREAD)
        add(FlashConversationMenuItem.CLEAR_CONVERSATION)
    }

    /**
     * Items for a group conversation. Leave is hidden when the device is the sole member. A device that is no longer a
     * member ([isMember] false: it left, or the owner removed it) can still read, search and mark as unread, but adding
     * members and leaving would both fail, so they are not offered.
     * [canAddMembers]: only the owner in v2 groups, or active members in legacy groups, can add members (GO-24).
     * [canContinueInNewGroup]: Option D (GO-23), offers continuing the group under new ownership.
     */
    public fun groupItems(
        canLeave: Boolean,
        isMember: Boolean = true,
        canAddMembers: Boolean = true,
        canContinueInNewGroup: Boolean = false,
        canShareInvite: Boolean = false,
        isV2: Boolean = false,
    ): List<FlashConversationMenuItem> = buildList {
        add(FlashConversationMenuItem.GROUP_INFO)
        if (isMember && isV2) add(FlashConversationMenuItem.GROUP_SETTINGS)
        if (isMember && canShareInvite) add(FlashConversationMenuItem.INVITE_LINK)
        if (isMember && canAddMembers) add(FlashConversationMenuItem.ADD_MEMBERS)
        if (isMember && canContinueInNewGroup) add(FlashConversationMenuItem.CONTINUE_IN_NEW_GROUP)
        add(FlashConversationMenuItem.SEARCH)
        add(FlashConversationMenuItem.CHAT_APPEARANCE)
        add(FlashConversationMenuItem.MARK_UNREAD)
        if (canLeave && isMember) add(FlashConversationMenuItem.LEAVE_GROUP)
    }
}

public enum class FlashConversationMenuItem(
    val label: String,
    val icon: FlashIconSpec,
    val isDestructive: Boolean = false,
) {
    VIEW_PROFILE("View profile", FlashIcons.Device),
    SEARCH("Search in conversation", FlashIcons.Search),
    /** ADR-355: the app-wide wallpaper picker. New item, proposed with the redesign. */
    CHAT_APPEARANCE("Chat appearance", FlashIcons.Gallery),
    REVOKE_TRUST("Revoke trust", FlashIcons.Close, isDestructive = true),
    MARK_UNREAD("Mark as unread", FlashIcons.Read),
    CLEAR_CONVERSATION("Clear conversation", FlashIcons.Delete, isDestructive = true),
    GROUP_INFO("Group info", FlashIcons.Group),
    GROUP_SETTINGS("Group settings", FlashIcons.Settings),
    INVITE_LINK("Invite link", FlashIcons.Share),
    ADD_MEMBERS("Add members", FlashIcons.Connection),
    CONTINUE_IN_NEW_GROUP("Continue in new group", FlashIcons.Forward),
    LEAVE_GROUP("Leave group", FlashIcons.Close, isDestructive = true),
}

/**
 * The conversation three-dot menu (group Phase D, migrated to [FlashPopupMenu] in
 * `CHAT-BUBBLES-TELEGRAM-UPGRADE.md` Phase 9 / `M1` with Flash tokens, elevation, icons,
 * destructive styling, press feedback, and keyboard/accessibility support).
 */
@Composable
public fun FlashConversationMenu(
    expanded: Boolean,
    items: List<FlashConversationMenuItem>,
    onItemSelected: (FlashConversationMenuItem) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberFlashHaptics()

    FlashPopupMenu(
        expanded = expanded,
        onDismiss = onDismiss,
        modifier = modifier,
        itemCount = items.size,
        paneTitle = "Conversation menu",
    ) {
        items.forEachIndexed { index, item ->
            if (item.isDestructive && index > 0 && !items[index - 1].isDestructive) {
                Separator()
            }
            Item(
                label = item.label,
                icon = item.icon,
                isDestructive = item.isDestructive,
                index = index,
                itemCount = items.size,
                onClick = {
                    haptics(FlashHaptic.Tick)
                    onDismiss()
                    onItemSelected(item)
                },
            )
        }
    }
}
