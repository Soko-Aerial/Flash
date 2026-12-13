package com.transfer.flash.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme
import org.jetbrains.compose.ui.tooling.preview.Preview

/**
 * Contextual chat-list action bar (UI-013). Replaces [FlashChatListTopBar] while the list is in
 * selection mode (entered via long-press). Shows the selected count and the bulk actions the
 * Room-backed repository can service: pin/unpin, mute/unmute, mark-read, archive/unarchive, delete.
 */
@Composable
fun FlashChatListSelectionBar(
    selectedCount: Int,
    onClose: () -> Unit,
    onPin: () -> Unit,
    onMute: () -> Unit,
    onMarkRead: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    isArchivedView: Boolean = false,
    onUnarchive: () -> Unit = onArchive,
    isAllPinned: Boolean = false,
    isAllMuted: Boolean = false,
) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography

    val pinLabel = if (isAllPinned) "Unpin conversations" else "Pin conversations"
    val muteLabel = if (isAllMuted) "Unmute conversations" else "Mute conversations"
    val archiveLabel = if (isArchivedView) "Unarchive conversations" else "Archive conversations"

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.backgroundSurface)
            .statusBarsPadding(),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val compactBar = maxWidth < 408.dp
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(FlashDimensions.headerHeight)
                    .padding(horizontal = FlashSpacing.space4),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(FlashDimensions.minTouchTarget),
                ) {
                    FlashIcon(icon = FlashIcons.Close, contentDescription = "Exit selection")
                }
                FlashText(
                    text = "$selectedCount selected",
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = FlashSpacing.space4)
                        .semantics { contentDescription = "$selectedCount selected" },
                    style = typography.headingSmall,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton(
                    onClick = onPin,
                    modifier = Modifier.size(FlashDimensions.minTouchTarget),
                ) {
                    FlashIcon(
                        icon = FlashIcons.Pin,
                        contentDescription = pinLabel,
                        tint = if (isAllPinned) colors.accentFill else colors.textPrimary,
                    )
                }
                IconButton(
                    onClick = onMute,
                    modifier = Modifier.size(FlashDimensions.minTouchTarget),
                ) {
                    FlashIcon(
                        icon = FlashIcons.NotificationOff,
                        contentDescription = muteLabel,
                        tint = if (isAllMuted) colors.accentFill else colors.textPrimary,
                    )
                }
                if (!compactBar) {
                    IconButton(
                        onClick = onMarkRead,
                        modifier = Modifier.size(FlashDimensions.minTouchTarget),
                    ) {
                        FlashIcon(icon = FlashIcons.Read, contentDescription = "Mark read")
                    }
                    IconButton(
                        onClick = if (isArchivedView) onUnarchive else onArchive,
                        modifier = Modifier.size(FlashDimensions.minTouchTarget),
                    ) {
                        FlashIcon(
                            icon = FlashIcons.Archive,
                            contentDescription = archiveLabel,
                        )
                    }
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(FlashDimensions.minTouchTarget),
                ) {
                    FlashIcon(
                        icon = FlashIcons.Delete,
                        contentDescription = "Delete conversations",
                        tint = colors.textError,
                    )
                }
                if (compactBar) {
                    Box {
                        val menu = remember { FlashPopupMenuState() }
                        IconButton(
                            onClick = menu::open,
                            modifier = Modifier.focusRequester(menu.anchor).size(FlashDimensions.minTouchTarget),
                        ) {
                            FlashIcon(
                                icon = FlashIcons.More,
                                contentDescription = "More selection actions",
                            )
                        }
                        FlashPopupMenu(menu, "More selection actions") {
                            action("Mark as read", FlashIcons.Read, onClick = onMarkRead)
                            action(
                                if (isArchivedView) "Unarchive" else "Archive",
                                FlashIcons.Archive,
                                onClick = if (isArchivedView) onUnarchive else onArchive,
                            )
                        }
                    }
                }
            }
        }
        HorizontalDivider(
            thickness = FlashDimensions.borderHairline,
            color = colors.borderSubtle,
        )
    }
}

@Preview(showBackground = true, widthDp = 390)
@Composable
private fun FlashChatListSelectionBarPreview() {
    FlashTheme {
        FlashChatListSelectionBar(
            selectedCount = 3,
            onClose = {},
            onPin = {},
            onMute = {},
            onMarkRead = {},
            onArchive = {},
            onDelete = {},
        )
    }
}
