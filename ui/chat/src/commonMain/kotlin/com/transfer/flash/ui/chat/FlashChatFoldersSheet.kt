package com.transfer.flash.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.transfer.flash.core.messaging.model.FlashChatListItemUi
import com.transfer.flash.ui.avatar.FlashAvatar
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashShapes
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme

/**
 * Task 7c: the chat folder manager — create, reorder, fill and delete the user's folders.
 *
 * Everything here is a **pure list replacement**: the sheet never calls a repository, it calls
 * [onFoldersChanged] with the next `List<FlashChatFolder>` and lets the host persist it. That keeps
 * the same screen usable from a preview and from both hosts, and means a reorder cannot race a
 * database write.
 *
 * Reordering is one place at a time with the ↑ / ↓ buttons (disabled at the ends) rather than a drag
 * gesture: a drag would need a reorderable lazy list, and this sheet has at most
 * [FlashChatFolderMath.MAX_FOLDERS] rows.
 */
@Composable
public fun FlashChatFoldersSheet(
    folders: List<FlashChatFolder>,
    /** Every conversation the chooser may offer: the inbox (folders are inbox-only). */
    items: List<FlashChatListItemUi>,
    onDismiss: () -> Unit,
    onFoldersChanged: (List<FlashChatFolder>) -> Unit,
    modifier: Modifier = Modifier,
    /** F7: open straight into this folder's chooser (the empty state's "Choose chats"). */
    initialChoosingFolderId: String? = null,
    /**
     * TGFIX-CHAT: archived chats. Only the ones already in a folder are offered (so they can be taken
     * out again); the folder itself still filters the inbox only.
     */
    archivedItems: List<FlashChatListItemUi> = emptyList(),
) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography

    // Local draft: a tap is reflected immediately, then persisted through the host.
    // TGFIX-CHAT (ERROR-1088): every in-flight commit is tracked, so the host's echo of an older edit
    // can no longer replace a newer draft (edits A then B used to lose B).
    val sync = remember { FlashChatFolderDraftSync(folders) }
    var draft by remember { mutableStateOf(sync.draft) }
    var refusal by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(folders) {
        if (sync.onHost(folders)) draft = sync.draft
    }
    var showNewFolder by rememberSaveable { mutableStateOf(false) }
    var choosingFolderId by rememberSaveable { mutableStateOf<String?>(initialChoosingFolderId) }
    LaunchedEffect(initialChoosingFolderId) {
        if (initialChoosingFolderId != null) choosingFolderId = initialChoosingFolderId
    }
    var renamingFolderId by rememberSaveable { mutableStateOf<String?>(null) }

    val customFolders = FlashChatFolderMath.customFolders(draft)
    val chats = remember(items) { items.distinctBy { it.id } }
    val chatIds = remember(chats) { chats.mapTo(HashSet()) { it.id } }

    fun commit(next: List<FlashChatFolder>) {
        // TGFIX-CHAT: a document the store would refuse is never applied to the draft, so the sheet
        // keeps showing what is actually saved instead of an edit that silently went nowhere.
        if (FlashChatFolderCodec.encodeOrNull(next) == null) {
            sync.revertToHost()
            draft = sync.draft
            refusal = FOLDERS_TOO_LARGE_MESSAGE
            return
        }
        refusal = null
        sync.commit(next)
        draft = sync.draft
        onFoldersChanged(next)
    }

    FlashSheetHost(
        onDismiss = onDismiss,
        containerColor = colors.backgroundSurface,
        modifier = modifier,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(vertical = FlashSpacing.space12)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(colors.borderSubtle),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = FlashSpacing.space20)
                .padding(bottom = FlashSpacing.space24),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FlashText(
                    text = "Chat folders",
                    style = typography.headingMedium,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss) {
                    FlashIcon(
                        icon = FlashIcons.Close,
                        contentDescription = "Close",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(FlashDimensions.iconMd),
                    )
                }
            }

            FlashText(
                text = "All, Unread, Direct and Groups are always here. Your own folders pick the chats you want, in the order you put them.",
                style = typography.metadataDefault,
                color = colors.textSecondary,
                modifier = Modifier.padding(top = FlashSpacing.space4, bottom = FlashSpacing.space16),
            )
            refusal?.let { message ->
                FlashText(
                    text = message,
                    style = typography.metadataDefault,
                    color = colors.textError,
                    modifier = Modifier.padding(bottom = FlashSpacing.space12),
                )
            }

            if (customFolders.isEmpty()) {
                FlashText(
                    text = "No folders yet. Make one to group the chats you check together.",
                    style = typography.bodyDefault,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(bottom = FlashSpacing.space16),
                )
            } else {
                customFolders.forEachIndexed { index, folder ->
                    FlashChatFolderRow(
                        folder = folder,
                        memberCount = folder.includeIds.count { it in chatIds },
                        canMoveUp = index > 0,
                        canMoveDown = index < customFolders.lastIndex,
                        onMoveUp = { commit(FlashChatFolderMath.moveUp(draft, folder.id)) },
                        onMoveDown = { commit(FlashChatFolderMath.moveDown(draft, folder.id)) },
                        onIcon = { icon ->
                            commit(draft.map { if (it.id == folder.id) it.copy(icon = icon) else it })
                        },
                        onRename = { renamingFolderId = folder.id },
                        onShowInTabBarChanged = { visible ->
                            commit(
                                draft.map {
                                    if (it.id == folder.id) it.copy(showInTabBar = visible) else it
                                },
                            )
                        },
                        onChooseChats = { choosingFolderId = folder.id },
                        onDelete = {
                            commit(draft.filterNot { it.id == folder.id })
                            if (choosingFolderId == folder.id) choosingFolderId = null
                        },
                    )
                    HorizontalDivider(
                        thickness = FlashDimensions.borderHairline,
                        color = colors.borderSubtle,
                    )
                }
            }

            val atLimit = customFolders.size >= FlashChatFolderMath.MAX_FOLDERS
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = FlashSpacing.space16)
                    .defaultMinSize(minHeight = FlashDimensions.minTouchTarget)
                    .clip(FlashShapes.chip)
                    .background(if (atLimit) colors.backgroundSurfaceSubtle else colors.accentFill)
                    .clickable(enabled = !atLimit, role = Role.Button) { showNewFolder = true }
                    .semantics {
                        contentDescription = if (atLimit) {
                            "New folder, limit of ${FlashChatFolderMath.MAX_FOLDERS} reached"
                        } else {
                            "New folder"
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                FlashText(
                    text = if (atLimit) {
                        "${FlashChatFolderMath.MAX_FOLDERS} folders is the limit"
                    } else {
                        "New folder"
                    },
                    style = typography.bodyEmphasis,
                    color = if (atLimit) colors.textTertiary else colors.onAccentFill,
                )
            }
        }
    }

    if (showNewFolder) {
        val defaultName = remember {
            var n = customFolders.size + 1
            while (FlashChatFolderMath.isDuplicateName(draft, "Folder $n")) n++
            "Folder $n"
        }
        var name by remember { mutableStateOf(defaultName) }
        val trimmed = name.trim()
        // TGFIX-CHAT: the same case-insensitive duplicate rule the rename dialog applies.
        val duplicate = FlashChatFolderMath.isDuplicateName(draft, trimmed)
        val valid = FlashChatFolderMath.isValidName(trimmed) && !duplicate
        FlashConfirmHost(
            onDismiss = { showNewFolder = false },
            containerColor = colors.backgroundSurface,
            title = {
                FlashText(
                    text = "New folder",
                    style = typography.headingMedium,
                    color = colors.textPrimary,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(FlashSpacing.space8)) {
                    FlashChatFolderNameField(
                        value = name,
                        onValueChange = { name = it },
                        isError = !valid,
                    )
                    FlashText(
                        text = when {
                            duplicate -> "Another folder already has that name."
                            valid -> "Up to ${FlashChatFolderMath.MAX_NAME_LENGTH} characters."
                            else -> "Use 1 to ${FlashChatFolderMath.MAX_NAME_LENGTH} characters, with no control or invisible characters."
                        },
                        style = typography.metadataDefault,
                        color = if (valid) colors.textTertiary else colors.textError,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = valid,
                    onClick = {
                        if (!valid) return@TextButton
                        val folder = FlashChatFolder(
                            id = FlashChatFolderMath.nextFolderId(draft),
                            name = trimmed,
                            kind = FlashChatFolderKind.Custom,
                        )
                        commit(draft + folder)
                        showNewFolder = false
                    },
                ) {
                    Text("Create", color = if (valid) colors.textLink else colors.textTertiary)
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolder = false }) {
                    Text("Cancel", color = colors.textSecondary)
                }
            },
        )
    }

    val renamingFolder = renamingFolderId?.let { id -> draft.firstOrNull { it.id == id } }
    if (renamingFolder != null) {
        var name by remember(renamingFolder.id, renamingFolder.name) {
            mutableStateOf(renamingFolder.name)
        }
        val trimmed = name.trim()
        // F7: a rename must not collide with another folder's name (case-insensitive), because the
        // bar and the sheet are navigated by name.
        val duplicate = FlashChatFolderMath.isDuplicateName(draft, trimmed, exceptId = renamingFolder.id)
        val valid = FlashChatFolderMath.isValidName(trimmed) && !duplicate
        FlashConfirmHost(
            onDismiss = { renamingFolderId = null },
            containerColor = colors.backgroundSurface,
            title = {
                FlashText(
                    text = "Rename folder",
                    style = typography.headingMedium,
                    color = colors.textPrimary,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(FlashSpacing.space8)) {
                    FlashChatFolderNameField(
                        value = name,
                        onValueChange = { name = it },
                        isError = !valid,
                    )
                    FlashText(
                        text = when {
                            duplicate -> "Another folder already has that name."
                            valid -> "Up to ${FlashChatFolderMath.MAX_NAME_LENGTH} characters."
                            else -> "Use 1 to ${FlashChatFolderMath.MAX_NAME_LENGTH} characters, with no control or invisible characters."
                        },
                        style = typography.metadataDefault,
                        color = if (valid) colors.textTertiary else colors.textError,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = valid,
                    onClick = {
                        if (!valid) return@TextButton
                        commit(
                            draft.map {
                                if (it.id == renamingFolder.id) it.copy(name = trimmed) else it
                            },
                        )
                        renamingFolderId = null
                    },
                ) {
                    Text("Save", color = if (valid) colors.textLink else colors.textTertiary)
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingFolderId = null }) {
                    Text("Cancel", color = colors.textSecondary)
                }
            },
        )
    }

    val choosingFolder = choosingFolderId?.let { id -> draft.firstOrNull { it.id == id } }
    if (choosingFolder != null) {
        val archivedIds = remember(archivedItems) { archivedItems.mapTo(HashSet()) { it.id } }
        val chooserChats = remember(chats, archivedItems, choosingFolder) {
            FlashChatFolderMath.chooserItems(chats, archivedItems, choosingFolder)
        }
        FlashConfirmHost(
            onDismiss = { choosingFolderId = null },
            containerColor = colors.backgroundSurface,
            title = {
                FlashText(
                    text = "Chats in ${choosingFolder.name}",
                    style = typography.headingMedium,
                    color = colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            text = {
                if (chooserChats.isEmpty()) {
                    FlashText(
                        text = "There are no conversations to add yet.",
                        style = typography.bodyDefault,
                        color = colors.textSecondary,
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        chooserChats.forEach { chat ->
                            val checked = chat.id in choosingFolder.includeIds
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = FlashDimensions.minTouchTarget)
                                    .toggleable(
                                        value = checked,
                                        role = Role.Checkbox,
                                        onValueChange = { next ->
                                            val includeIds = if (next) {
                                                choosingFolder.includeIds + chat.id
                                            } else {
                                                choosingFolder.includeIds - chat.id
                                            }
                                            commit(
                                                draft.map { folder ->
                                                    if (folder.id == choosingFolder.id) {
                                                        folder.copy(includeIds = includeIds)
                                                    } else {
                                                        folder
                                                    }
                                                },
                                            )
                                        },
                                    )
                                    .padding(vertical = FlashSpacing.space4),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
                            ) {
                                FlashAvatar(
                                    initials = chat.avatarInitials,
                                    seed = chat.avatarSeed,
                                    size = FlashDimensions.avatarSm,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    FlashText(
                                        text = chat.title,
                                        style = typography.bodyDefault,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val subtitle = when {
                                        chat.id in archivedIds -> if (chat.isGroup) "Group · Archived" else "Archived"
                                        chat.isGroup -> "Group"
                                        else -> null
                                    }
                                    if (subtitle != null) {
                                        FlashText(
                                            text = subtitle,
                                            style = typography.metadataDefault,
                                            color = colors.textLink,
                                        )
                                    }
                                }
                                if (checked) {
                                    FlashIcon(
                                        icon = FlashIcons.Check,
                                        contentDescription = null,
                                        tint = colors.accentFill,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { choosingFolderId = null }) {
                    Text("Done", color = colors.textLink)
                }
            },
        )
    }
}

/** One managed folder: name, how many chats it holds, reorder, rename, tab visibility, choose-chats and delete. */
@Composable
private fun FlashChatFolderRow(
    folder: FlashChatFolder,
    memberCount: Int,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onIcon: (FlashFolderIcon?) -> Unit,
    onRename: () -> Unit,
    onShowInTabBarChanged: (Boolean) -> Unit,
    onChooseChats: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = FlashSpacing.space4)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                FlashText(
                    text = folder.name,
                    style = typography.bodyEmphasis,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                FlashText(
                    text = chatCountLabel(memberCount),
                    style = typography.metadataDefault,
                    color = colors.textSecondary,
                )
            }
            FlashChatFolderMoveButton(
                glyph = "↑",
                description = "Move ${folder.name} up",
                enabled = canMoveUp,
                onClick = onMoveUp,
            )
            FlashChatFolderMoveButton(
                glyph = "↓",
                description = "Move ${folder.name} down",
                enabled = canMoveDown,
                onClick = onMoveDown,
            )
            IconButton(onClick = onDelete) {
                FlashIcon(
                    icon = FlashIcons.Delete,
                    contentDescription = "Delete ${folder.name}",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(FlashDimensions.iconMd),
                )
            }
        }
        var choosingIcon by rememberSaveable(folder.id) { mutableStateOf(false) }
        FlowRow(Modifier.fillMaxWidth()) {
            TextButton(
                onClick = { choosingIcon = !choosingIcon },
                modifier = Modifier.semantics {
                    contentDescription = "Icon for ${folder.name}"
                    stateDescription = folder.icon?.name ?: "No icon"
                },
            ) {
                folder.icon?.let { FlashIcon(it.glyph, contentDescription = null, tint = colors.textLink) }
                Text("Icon", color = colors.textLink)
            }
            TextButton(onClick = onChooseChats) {
                Text("Choose chats", color = colors.textLink)
            }
            TextButton(onClick = onRename) {
                Text("Rename", color = colors.textLink)
            }
            TextButton(onClick = { onShowInTabBarChanged(!folder.showInTabBar) }) {
                Text(
                    text = if (folder.showInTabBar) "Hide from bar" else "Show in bar",
                    color = colors.textSecondary,
                )
            }
        }
        if (choosingIcon) {
            FlowRow(Modifier.fillMaxWidth()) {
                FlashFolderIcon.entries.forEach { icon ->
                    IconButton(
                        onClick = { onIcon(icon); choosingIcon = false },
                        modifier = Modifier.size(FlashDimensions.minTouchTarget)
                            .clip(FlashShapes.chip)
                            .semantics { selected = folder.icon == icon }
                            .background(if (folder.icon == icon) colors.backgroundSurfaceSubtle else Color.Transparent),
                    ) {
                        FlashIcon(icon.glyph, contentDescription = "Use ${icon.name} for ${folder.name}", tint = colors.textLink)
                    }
                }
                TextButton(
                    onClick = { onIcon(null); choosingIcon = false },
                    modifier = Modifier.semantics { selected = folder.icon == null },
                ) {
                    Text("No icon", color = colors.textLink)
                }
            }
        }
    }
}

/** A 48 dp reorder button; the glyph dims (and the tap is refused) at the ends of the list. */
@Composable
private fun FlashChatFolderMoveButton(
    glyph: String,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = FlashTheme.colors
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = description },
    ) {
        FlashText(
            text = glyph,
            style = FlashTheme.typography.bodyEmphasis,
            color = if (enabled) colors.textSecondary else colors.textTertiary,
        )
    }
}

/** The folder name field: the composer-input pill recipe, so it matches the create-group sheet. */
@Composable
private fun FlashChatFolderNameField(
    value: String,
    onValueChange: (String) -> Unit,
    isError: Boolean,
) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(FlashShapes.composerInput)
            .background(colors.composerInputBackground)
            .border(
                width = FlashDimensions.borderHairline,
                color = if (isError) colors.textError else colors.borderDefault,
                shape = FlashShapes.composerInput,
            )
            .padding(horizontal = FlashSpacing.space12, vertical = FlashSpacing.space8),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.weight(1f).padding(vertical = FlashSpacing.space4),
            singleLine = true,
            textStyle = typography.bodyDefault.copy(color = colors.textPrimary),
            cursorBrush = SolidColor(colors.accentFill),
            decorationBox = { innerTextField ->
                if (value.isEmpty()) {
                    FlashText(
                        text = "Folder name",
                        style = typography.bodyDefault,
                        color = colors.textTertiary,
                        maxLines = 1,
                    )
                }
                innerTextField()
            },
        )
    }
}

/** The message the hosts also show when a folder document is too large to store. */
internal const val FOLDERS_TOO_LARGE_MESSAGE: String = "Too many chats in folders to save"

private fun chatCountLabel(count: Int): String = if (count == 1) "1 chat" else "$count chats"
