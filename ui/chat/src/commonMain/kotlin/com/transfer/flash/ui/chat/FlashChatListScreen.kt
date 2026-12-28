package com.transfer.flash.ui.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.transfer.flash.core.messaging.model.FlashChatListItemUi
import com.transfer.flash.core.messaging.model.FlashChatListUiState
import com.transfer.flash.core.messaging.model.FlashChatSearchResultsUi
import com.transfer.flash.core.messaging.util.sampleFlashChatListState
import com.transfer.flash.ui.avatar.FlashAvatar
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.shims.FlashBackHandler
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.ui.theme.flashAnimateItem
import org.jetbrains.compose.ui.tooling.preview.Preview

@Composable
fun FlashChatListScreen(
    state: FlashChatListUiState,
    onConversationClick: (String) -> Unit,
    /**
     * Opens chat search. Nullable so a host that cannot deliver results HIDES the icon rather than
     * rendering a dead button — see [onNewGroupClick]. Android passes a real handler; the desktop
     * shell did not, and showed a search icon that did nothing.
     */
    onSearchClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    chatDensity: FlashChatDensity = FlashChatDensity.Compact,
    folderRail: Boolean = false,
    /** Space the hanging shell bar occupies; rows scroll under it (UI-046). */
    bottomInset: Dp = 0.dp,
    onLanClick: (() -> Unit)? = null,
    onNewChatClick: (() -> Unit)? = null,
    onConversationLongClick: (String) -> Unit = {},
    onArchiveConversation: (String) -> Unit = {},
    onUnarchiveConversation: (String) -> Unit = {},
    onPinConversation: ((id: String, pinned: Boolean) -> Unit)? = null,
    onMuteConversation: ((id: String, muted: Boolean) -> Unit)? = null,
    onMarkConversationRead: ((id: String) -> Unit)? = null,
    onDeleteConversation: ((id: String) -> Unit)? = null,
    onToggleSelection: (String) -> Unit = {},
    // UI-013 selection-mode bulk actions (contextual action bar replaces the top bar)
    onCloseSelection: () -> Unit = {},
    onPinSelected: () -> Unit = {},
    onMuteSelected: () -> Unit = {},
    onMarkSelectedRead: () -> Unit = {},
    onArchiveSelected: () -> Unit = {},
    onUnarchiveSelected: () -> Unit = {},
    onDeleteSelected: () -> Unit = {},
    // UI-025 / UI-026 / UI-027 system states
    isLoading: Boolean = false,
    errorMessage: String? = null,
    isErrorEnvironmental: Boolean = false,
    onRetryLoad: () -> Unit = {},
    /** The label of the error state's action; a host whose only recovery is a relaunch names it (E1). */
    retryLoadLabel: String = "Retry",
    onFindDevicesClick: () -> Unit = {},
    // UI-024 global / chat-list search
    isSearching: Boolean = false,
    searchQuery: String = "",
    onSearchQueryChanged: (String) -> Unit = {},
    onCloseSearch: () -> Unit = {},
    recentSearches: List<String> = emptyList(),
    onRecentSearchClick: (String) -> Unit = {},
    onClearRecentSearches: () -> Unit = {},
    /** Conversation ids with a full-history message-body match for [searchQuery] (#12), resolved by
     *  the repository; folded into the client-side title/preview filter so buried matches surface. */
    messageBodyMatches: Set<String> = emptySet(),
    /** Plan B Phase B3: Colleague device IDs matching the search query against the organisation snapshot. */
    colleagueMatchIds: Set<String> = emptySet(),
    /**
     * UI-024 upgrade: structured cross-conversation hits (message snippets + attachment names) from
     * the repository. Replaces the old behaviour where search only filtered conversation rows with no
     * indication of what matched. Empty for lightweight hosts.
     */
    searchResults: FlashChatSearchResultsUi = FlashChatSearchResultsUi(),
    /** Active result scope chip (All / Chats / Messages / Files / Media / Links). */
    searchScope: FlashSearchScope = FlashSearchScope.All,
    onSearchScopeChanged: (FlashSearchScope) -> Unit = {},
    /** Deep-link: opens [conversationId] scrolled to [messageId] with a pulse highlight. */
    onSearchMessageClick: (conversationId: String, messageId: String) -> Unit = { _, _ -> },
    /** Deep-link for a file hit (same destination, different glyph in the row). */
    onSearchFileClick: (conversationId: String, messageId: String) -> Unit = { _, _ -> },
    /** IME "Search": the host records the query in the recent-search history. */
    onSearchSubmit: () -> Unit = {},
    /**
     * Group Phase 1A: opens the create-group sheet; null HIDES the action.
     *
     * This was `() -> Unit = {}` — non-null, so it could never be null, and it was forwarded to
     * `FlashChatListTopBar`'s nullable parameter where the `!= null` check therefore always passed.
     * A host that did not supply one got a rendered, tappable "New group" button that did nothing.
     */
    onNewGroupClick: (() -> Unit)? = null,
    /** GM-10: opens join-group-with-link dialog; null hides the action. */
    onJoinWithLinkClick: (() -> Unit)? = null,
    /** Browse department groups on the enterprise hub; null hides the action. */
    onBrowseOrgGroupsClick: (() -> Unit)? = null,
    /** UI-058: Transfers action of an enrolled device (its Transfers tab became Hub); null hides it. */
    onTransfersClick: (() -> Unit)? = null,
    /** Transfers in progress, shown on the [onTransfersClick] action. */
    transfersActiveCount: Int = 0,
    /** Active conversation id in two-pane mode to highlight the currently open chat. */
    activeConversationId: String? = null,
    /**
     * Names of organisation groups this device asked to join and is waiting on (CLI-04). Each shows as a
     * "Waiting for approval" row at the top; the row becomes a normal chat once an admin approves.
     */
    pendingApprovalGroupNames: List<String> = emptyList(),
    /**
     * Keyed pending approvals `(groupId, groupName)` so two groups with identical display names never
     * collide in the LazyColumn key space. Takes precedence over [pendingApprovalGroupNames] when non-empty.
     */
    pendingApprovals: List<Pair<String, String>> = emptyList(),
    /**
     * Task 7c: the user-defined chat folders (custom only — the four built-ins are implicit). Empty by
     * default so every existing caller and preview renders exactly the list it rendered before.
     */
    folders: List<FlashChatFolder> = emptyList(),
    /**
     * Task 7c: the folder the list should open on. This is the **initial** value only — the selection
     * then belongs to the screen (`rememberSaveable`), because the hosts do not persist "which tab was
     * open" and a rotation must not silently jump back to All.
     */
    selectedFolderId: String? = null,
    /**
     * Task 7c: called with the new selection (`null` = All). Null (the default) HIDES the whole folder
     * bar, so a host that cannot keep a selection never shows a filter that does nothing.
     */
    onSelectFolder: ((String?) -> Unit)? = null,
    /**
     * Task 7c: called with the whole next folder list when the user creates, reorders, fills or deletes
     * a folder. Null HIDES the Edit chip and the sheet — the bar is then read-only.
     */
    onFoldersChanged: ((List<FlashChatFolder>) -> Unit)? = null,
    /**
     * TGFIX-CHAT (ERROR-1087): false while the host is still loading [folders]. A selection that does
     * not resolve is only cleared once this is true, so a loading frame can never erase the stored
     * selection. Defaults to true for hosts whose folders are available synchronously.
     */
    foldersLoaded: Boolean = true,
    /**
     * UI-080: this device's waiting request to join an organisation, shown as a slim banner above the list (also over the
     * first-run empty state, which is where a new device usually is). Null, or no [onOpenOrgRequest], shows nothing.
     */
    orgRequest: com.transfer.flash.ui.orgs.FlashOrgCardUi? = null,
    /** Opens Settings → Enterprise & Organization, where the request's card is. */
    onOpenOrgRequest: (() -> Unit)? = null,
) {
    val colors = FlashTheme.colors
    val motion = FlashTheme.motion
    val statusSwap = motion.statusCrossfade()

    var viewingArchived by rememberSaveable { mutableStateOf(false) }
    var showBulkDeleteConfirm by remember { mutableStateOf(false) }
    var pendingSingleDeleteItem by remember { mutableStateOf<FlashChatListItemUi?>(null) }
    // Task 7c: screen-owned folder state. The host seeds it through `selectedFolderId` and hears
    // about every change through `onSelectFolder`, but the screen is the authority while it is on
    // screen, so a host that does not store the selection cannot desynchronise it.
    var selectedFolderIdState by rememberSaveable { mutableStateOf(selectedFolderId) }
    var showFoldersSheet by rememberSaveable { mutableStateOf(false) }
    // F7: the folder whose "Choose chats" was pressed from the empty state, so the sheet opens
    // directly in its chooser instead of on the folder list.
    var pendingChoosingFolderId by rememberSaveable { mutableStateOf<String?>(null) }

    FlashBackHandler(enabled = viewingArchived) {
        // This handler is composed after the host's search handler and so wins: close an open search first, otherwise Back
        // left the archive with the search bar and query still active over the inbox.
        if (isSearching) onCloseSearch() else viewingArchived = false
    }

    val activeItems = if (viewingArchived) state.archivedItems else state.items
    // Task 7c: the folder filter is applied to the archive-swapped list, so it composes with search
    // instead of replacing it. `null` resolves to All.
    val selectedFolder = remember(folders, selectedFolderIdState) {
        FlashChatFolderMath.resolve(folders, selectedFolderIdState)
    }
    // F7: the archive is its own view, never a folder. Before, opening the archive with a folder
    // selected filtered the archived chats by that folder (usually to nothing) and the archived row
    // stayed visible underneath, so "Archived" looked empty.
    // TGFIX-CHAT: `searchAllFolders` is declared below with the search state; a saveable is read here.
    var searchAllFoldersState by rememberSaveable { mutableStateOf(false) }
    val effectiveFolder = FlashChatFolderMath.listFolder(
        selected = selectedFolder,
        viewingArchived = viewingArchived,
        searchingAllFolders = isSearching && searchAllFoldersState,
    )
    val visibleItems = remember(activeItems, effectiveFolder) {
        FlashChatFolderMath.filter(activeItems, effectiveFolder)
    }
    // F7: a selected folder that no longer exists (deleted on another pane or by another session)
    // must reset the stored selection, not keep pointing at an id that may be reused later.
    // TGFIX-CHAT (ERROR-1087): only once the folders have actually loaded. Android's store emits after
    // the first frame; resetting on that frame erased the persisted selection on every recreation.
    LaunchedEffect(selectedFolderIdState, folders, foldersLoaded) {
        if (FlashChatFolderMath.shouldResetSelection(folders, selectedFolderIdState, foldersLoaded)) {
            selectedFolderIdState = null
            onSelectFolder?.invoke(null)
        }
    }
    // TGFIX-CHAT: a search inside a folder can be widened to every chat for this search only; the
    // folder selection itself is untouched and the widening ends with the search.
    LaunchedEffect(isSearching) { if (!isSearching) searchAllFoldersState = false }
    // TGFIX-CHAT: deleting a chat also removes it from every folder, so `includeIds` cannot grow
    // with ids of chats that no longer exist.
    val pruneFoldersOf: (Set<String>) -> Unit = { deleted ->
        val changed = onFoldersChanged
        if (changed != null) {
            val next = FlashChatFolderMath.pruneDeleted(folders, deleted)
            if (next !== folders) changed(next)
        }
    }
    // TGFIX-CHAT folder motion: changing folder slides the rows in from the side of the tab that was
    // picked (toward the end = from the right), on a spring. The offset is read in the draw phase only;
    // reduced motion and the ultra-low tier snap.
    val folderTabIndex = FlashChatFolderMath.tabIndex(folders, effectiveFolder?.id)
    val folderSlide = remember { Animatable(0f) }
    val folderSlidePx = with(LocalDensity.current) { 28.dp.toPx() }
    val folderMotionOn = !motion.reduceMotion && !FlashTheme.ultraLowUi
    val lastFolderTab = remember { intArrayOf(folderTabIndex) }
    LaunchedEffect(folderTabIndex) {
        val previous = lastFolderTab[0]
        lastFolderTab[0] = folderTabIndex
        if (!folderMotionOn || previous == folderTabIndex) return@LaunchedEffect
        folderSlide.snapTo(if (folderTabIndex > previous) folderSlidePx else -folderSlidePx)
        folderSlide.animateTo(0f, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow))
    }
    // Only rows of a moving list get a layer; at rest no row pays for one (`isRunning` flips twice per
    // change, `value` is read in the layer block only).
    val folderSlideModifier = if (folderMotionOn && folderSlide.isRunning) {
        Modifier.graphicsLayer {
            translationX = folderSlide.value
            alpha = 1f - (kotlin.math.abs(folderSlide.value) / folderSlidePx) * 0.6f
        }
    } else {
        Modifier
    }
    val selectedItems = remember(activeItems, state.selectedIds) {
        if (state.selectedIds.isEmpty()) emptyList() else activeItems.filter { it.id in state.selectedIds }
    }
    val isAllSelectedPinned = selectedItems.isNotEmpty() && selectedItems.all { it.isPinned }
    val isAllSelectedMuted = selectedItems.isNotEmpty() && selectedItems.all { it.isMuted }
    val searchActive = FlashChatListSearchMath.isSearchActive(searchQuery)
    val showSearchResults = isSearching && searchActive
    val displayItems = if (!isSearching && searchActive) {
        remember(visibleItems, searchQuery, messageBodyMatches, colleagueMatchIds) {
            FlashChatListSearchMath.filterChats(visibleItems, searchQuery, messageBodyMatches, colleagueMatchIds)
        }
    } else visibleItems
    val searchPresentation = if (showSearchResults) {
        // Body-only matches have separate message/file rows. The chat section uses title and preview matches.
        val titleMatchedChats = remember(visibleItems, searchQuery, colleagueMatchIds) {
            FlashChatListSearchMath.filterChats(visibleItems, searchQuery, colleagueMatchIds = colleagueMatchIds)
        }
        // Repository hits span all chats. Build the folder/archive lookup once per visible list.
        val allowedIds = if (viewingArchived || effectiveFolder != null) {
            remember(visibleItems) { visibleItems.mapTo(HashSet()) { it.id } }
        } else null
        // F5: the inbox's message and file hits respect the archive boundary like its chat section does.
        val archivedIds = if (allowedIds == null) {
            remember(state.archivedItems) { state.archivedItems.mapTo(HashSet()) { it.id } }
        } else null
        val visibleSearchResults = if (allowedIds == null && archivedIds.isNullOrEmpty()) searchResults else {
            remember(searchResults, allowedIds, archivedIds) {
                val keep: (String) -> Boolean = { id -> if (allowedIds != null) id in allowedIds else id !in archivedIds.orEmpty() }
                FlashChatSearchResultsUi(
                    messageHits = searchResults.messageHits.filter { keep(it.conversationId) },
                    fileHits = searchResults.fileHits.filter { keep(it.conversationId) },
                )
            }
        }
        remember(searchScope, titleMatchedChats, visibleSearchResults) {
            FlashSearchResultMath.entries(searchScope, titleMatchedChats, visibleSearchResults) to
                FlashSearchResultMath.scopeCount(searchScope, titleMatchedChats, visibleSearchResults)
        }
    } else null
    val searchEntries = searchPresentation?.first
    val scopedResultCount = searchPresentation?.second
    val showRecents = isSearching && !searchActive && recentSearches.isNotEmpty()
    val pendingEntries = remember(pendingApprovals, pendingApprovalGroupNames) {
        resolvePendingApprovalItems(pendingApprovals, pendingApprovalGroupNames)
    }
    val showPending = pendingEntries.isNotEmpty() && !viewingArchived && !isSearching
    // Task 7c: a filter that matches nothing is not a new install. When any folder is selected the
    // first-run panel is suppressed and the folder's own empty state is shown instead.
    val showEmptyState = !isLoading && errorMessage == null && activeItems.isEmpty() &&
        !isSearching && !showPending && effectiveFolder == null
    val showFolderEmpty = effectiveFolder != null && visibleItems.isEmpty() && !isSearching && !showPending

    Scaffold(
        modifier = modifier,
        topBar = {
          Column {
            if (state.selectionMode) {
                FlashChatListSelectionBar(
                    selectedCount = state.selectedIds.size,
                    onClose = onCloseSelection,
                    onPin = onPinSelected,
                    onMute = onMuteSelected,
                    onMarkRead = onMarkSelectedRead,
                    onArchive = onArchiveSelected,
                    onDelete = { showBulkDeleteConfirm = true },
                    isArchivedView = viewingArchived,
                    onUnarchive = onUnarchiveSelected,
                    isAllPinned = isAllSelectedPinned,
                    isAllMuted = isAllSelectedMuted,
                )
            } else if (isSearching) {
                FlashChatListSearchBar(
                    query = searchQuery,
                    onQueryChanged = onSearchQueryChanged,
                    onClose = onCloseSearch,
                    resultCount = scopedResultCount,
                    onSearchSubmit = onSearchSubmit,
                )
            } else if (viewingArchived) {
                FlashArchivedChatsTopBar(
                    onBackClick = { viewingArchived = false },
                    onSearchClick = onSearchClick,
                )
            } else {
                FlashChatListTopBar(
                    onSearchClick = onSearchClick,
                    onLanClick = onLanClick,
                    onNewChatClick = onNewChatClick,
                    onNewGroupClick = onNewGroupClick,
                    onJoinWithLinkClick = onJoinWithLinkClick,
                    onBrowseOrgGroupsClick = onBrowseOrgGroupsClick,
                    onTransfersClick = onTransfersClick,
                    transfersActiveCount = transfersActiveCount,
                )
            }
            // UI-080: a waiting organisation request, under the bar so it also shows over the first-run empty state.
            if (onOpenOrgRequest != null) {
                com.transfer.flash.ui.orgs.FlashOrgPendingBanner(
                    card = orgRequest.takeIf { !viewingArchived && !isSearching && !state.selectionMode },
                    onOpen = onOpenOrgRequest,
                )
            }
          }
        },
    ) { innerPadding ->
        val showFilters = FlashChatFolderMath.showsFolderBar(
            hostSupportsFolders = onSelectFolder != null,
            viewingArchived = viewingArchived,
            isSearching = isSearching,
            selectionMode = state.selectionMode,
        )
        val pageState = chatListPageState(errorMessage, isLoading, showEmptyState)
        var filtersFocused by remember { mutableStateOf(false) }
        val filterModifier = Modifier.onFocusChanged { filtersFocused = it.hasFocus }.focusGroup()
        // Sample focus before the old controls detach. Leave search and the composer alone.
        val selectedFocus: () -> Boolean = remember(folderRail, showFilters, pageState) {
            var pending = filtersFocused && showFilters && pageState == ChatListPageState.Content
            val restore = { pending.also { pending = false } }
            restore
        }
        LaunchedEffect(folderRail) {
            if (!folderRail && filtersFocused && showFilters) listState.scrollToItem(0)
        }
        val selectFolder: (String?) -> Unit = { folderId ->
            selectedFolderIdState = folderId
            onSelectFolder?.invoke(folderId)
        }
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(colors.backgroundApp),
        ) {
            if (showFilters && folderRail && pageState == ChatListPageState.Content) {
                FlashFolderRail(
                    activeItems, folders, effectiveFolder?.id, selectFolder,
                    modifier = filterModifier,
                    selectedFocus = selectedFocus,
                    onManage = onFoldersChanged?.let { { showFoldersSheet = true } },
                )
            }
            // UI-025/026/027 branches crossfade instead of hard-swapping. The target is the
            // branch identity only, so list updates never restart the transition.
            AnimatedContent(
                targetState = pageState,
                modifier = Modifier.weight(1f),
                transitionSpec = { statusSwap },
                contentAlignment = Alignment.Center,
                label = "chatListPageState",
            ) { page ->
                when (page) {
                    // UI-027 container-level failure — replaces the data region entirely.
                    ChatListPageState.Error -> FlashErrorState(
                        title = if (isErrorEnvironmental) {
                            "Can't reach any devices"
                        } else {
                            "Couldn't load conversations"
                        },
                        message = errorMessage.orEmpty(),
                        severity = if (isErrorEnvironmental) {
                            FlashErrorSeverity.Environmental
                        } else {
                            FlashErrorSeverity.Failure
                        },
                        onRetry = onRetryLoad,
                        retryLabel = retryLoadLabel,
                    )
                    // UI-026 layout-matched skeletons while data resolves.
                    ChatListPageState.Loading -> FlashSkeletonChatList()
                    // UI-025 first-run empty state with the P2P next action.
                    ChatListPageState.Empty -> FlashEmptyState(
                        kind = if (viewingArchived) {
                            FlashStateCopy.EmptyKind.ArchivedChatsEmpty
                        } else {
                            FlashStateCopy.EmptyKind.ChatListFirstRun
                        },
                        onAction = if (viewingArchived) {
                            { viewingArchived = false }
                        } else {
                            onFindDevicesClick
                        },
                    )
                    ChatListPageState.Content -> LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        state = listState,
                        // Rows scroll under the hanging shell bar (UI-046) instead of being
                        // clipped above it.
                        contentPadding = PaddingValues(bottom = bottomInset),
                    ) {
                        // Task 7c: the folder filter bar is the first row of the list, and only in the
                        // inbox — search owns the top bar and the archive has its own top bar, so the
                        // bar must not appear in either. F7: it also hides during multi-select, where a
                        // stray tap would change the filter under the selection.
                        if (showFilters && !folderRail) {
                            item(key = "flash-chat-folder-bar", contentType = "folder_bar") {
                                FlashChatFolderBar(
                                    modifier = filterModifier,
                                    selectedFocus = selectedFocus,
                                    items = activeItems,
                                    folders = folders,
                                    // The resolved folder, not the raw state: after deleting the
                                    // selected folder, the bar must highlight All again.
                                    selectedId = effectiveFolder?.id,
                                    onSelect = selectFolder,
                                    onManage = onFoldersChanged?.let { { showFoldersSheet = true } },
                                )
                            }
                        }
                        // TGFIX-CHAT: search hides the bar, so say which folder the results come from
                        // and offer a one-tap widening for this search.
                        val scopeLabel = if (isSearching && !viewingArchived) {
                            FlashChatFolderMath.searchScopeLabel(effectiveFolder)
                        } else {
                            null
                        }
                        if (scopeLabel != null) {
                            item(key = "flash-chat-folder-search-scope", contentType = "folder_search_scope") {
                                FlashChatFolderSearchScope(
                                    label = scopeLabel,
                                    onSearchAll = { searchAllFoldersState = true },
                                )
                            }
                        }
                        if (showPending) {
                            items(
                                items = pendingEntries,
                                key = { it.key },
                                contentType = { "pending_join" },
                            ) { entry -> FlashPendingJoinRow(entry.groupName) }
                        }
                        if (showRecents) {
                            item(key = "flash-recent-searches", contentType = "recent_searches") {
                                FlashRecentSearchChips(
                                    recents = recentSearches,
                                    onRecentClick = onRecentSearchClick,
                                    onClearAll = onClearRecentSearches,
                                )
                            }
                        }
                        if (searchEntries != null) {
                            // UI-024 upgrade: scoped, sectioned results (chats + message snippets +
                            // files) in the SAME LazyColumn, so scrolling and recycling are unchanged.
                            item(
                                key = FlashSearchResultMath.key(FlashSearchListEntry.ScopeRow),
                                contentType = "search_scope",
                            ) {
                                FlashSearchScopeRow(
                                    scopes = GlobalSearchScopes,
                                    selected = searchScope,
                                    onSelect = onSearchScopeChanged,
                                )
                            }
                            items(
                                count = searchEntries.size,
                                key = { index -> FlashSearchResultMath.key(searchEntries[index]) },
                                contentType = { index ->
                                    when (searchEntries[index]) {
                                        is FlashSearchListEntry.SectionHeader -> "search_header"
                                        is FlashSearchListEntry.Chat -> "search_chat"
                                        is FlashSearchListEntry.Message -> "search_message"
                                        is FlashSearchListEntry.File -> "search_file"
                                        else -> "search_empty"
                                    }
                                },
                            ) { index ->
                                when (val entry = searchEntries[index]) {
                                    is FlashSearchListEntry.SectionHeader -> FlashSearchSectionHeader(
                                        title = entry.title,
                                        count = entry.count,
                                        showSeeAll = entry.showSeeAll,
                                        onSeeAll = { onSearchScopeChanged(entry.scope) },
                                    )
                                    is FlashSearchListEntry.Chat -> FlashChatListRow(
                                        item = entry.item,
                                        density = chatDensity,
                                        onClick = {
                                            if (state.selectionMode) {
                                                onToggleSelection(entry.item.id)
                                            } else {
                                                onConversationClick(entry.item.id)
                                            }
                                        },
                                        onLongClick = {
                                            if (state.selectionMode) {
                                                onToggleSelection(entry.item.id)
                                            } else {
                                                onConversationLongClick(entry.item.id)
                                            }
                                        },
                                        onArchive = if (viewingArchived) onUnarchiveConversation else onArchiveConversation,
                                        swipeActionLabel = if (viewingArchived) "Unarchive" else "Archive",
                                        onPinToggle = onPinConversation?.let { cb -> { cb(entry.item.id, !entry.item.isPinned) } },
                                        onMuteToggle = onMuteConversation?.let { cb -> { cb(entry.item.id, !entry.item.isMuted) } },
                                        onMarkRead = onMarkConversationRead?.let { cb -> { cb(entry.item.id) } },
                                        onDelete = onDeleteConversation?.let { { pendingSingleDeleteItem = entry.item } },
                                        isSelected = entry.item.id in state.selectedIds ||
                                            (!state.selectionMode && activeConversationId != null && entry.item.id == activeConversationId),
                                        selectionMode = state.selectionMode,
                                        showDivider = true,
                                        modifier = flashAnimateItem(motion),
                                    )
                                    is FlashSearchListEntry.Message -> FlashMessageSearchResultRow(
                                        hit = entry.hit,
                                        query = searchQuery,
                                        onClick = {
                                            onSearchMessageClick(entry.hit.conversationId, entry.hit.messageId)
                                        },
                                    )
                                    is FlashSearchListEntry.File -> FlashFileSearchResultRow(
                                        hit = entry.hit,
                                        query = searchQuery,
                                        onClick = {
                                            onSearchFileClick(entry.hit.conversationId, entry.hit.messageId)
                                        },
                                    )
                                    is FlashSearchListEntry.NoResults -> FlashSearchNoResults(
                                        query = searchQuery,
                                        scopeLabel = entry.scopeLabel,
                                    )
                                    FlashSearchListEntry.ScopeRow -> Unit
                                }
                            }
                        } else {
                            if (isSearching && !searchActive && !showRecents && displayItems.isEmpty()) {
                                item(key = "flash-search-prompt", contentType = "search_empty") {
                                    FlashSearchNoResults(
                                        query = "",
                                        scopeLabel = FlashSearchScope.All.label,
                                    )
                                }
                            }
                            if (!viewingArchived && state.archivedItems.isNotEmpty() && !isSearching &&
                                effectiveFolder == null
                            ) {
                                item(key = "flash-archived-chats-row", contentType = "archived_chats") {
                                    val unreadArchived = remember(state.archivedItems) {
                                        state.archivedItems.sumOf { it.unreadCount }
                                    }
                                    FlashArchivedChatsRow(
                                        archivedCount = state.archivedItems.size,
                                        unreadCount = unreadArchived,
                                        onClick = { viewingArchived = true },
                                    )
                                }
                            }
                            // Task 7c: the selected filter has nothing to show. An honest small empty
                            // state replaces the first-run panel, which would wrongly offer "Find
                            // devices" to someone who already has conversations.
                            effectiveFolder?.takeIf { showFolderEmpty }?.let { folderForEmptyState ->
                                item(key = "flash-chat-folder-empty", contentType = "folder_empty") {
                                    FlashChatFolderEmptyState(
                                        folder = folderForEmptyState,
                                        onChooseChats = onFoldersChanged?.let {
                                            {
                                                pendingChoosingFolderId = folderForEmptyState.id
                                                showFoldersSheet = true
                                            }
                                        },
                                    )
                                }
                            }
                            // BOLT: contentType differentiation for direct vs group rows to optimize LazyColumn composition slot recycling
                            itemsIndexed(
                                items = displayItems,
                                key = { _, item -> item.id },
                                contentType = { _, item -> if (item.isGroup) "group" else "direct" },
                            ) { index, item ->
                                val isLastRow =
                                    !showRecents && index == displayItems.lastIndex
                                FlashChatListRow(
                                    item = item,
                                    density = chatDensity,
                                    onClick = {
                                        if (state.selectionMode) {
                                            onToggleSelection(item.id)
                                        } else {
                                            onConversationClick(item.id)
                                        }
                                    },
                                    onLongClick = {
                                        if (state.selectionMode) {
                                            onToggleSelection(item.id)
                                        } else {
                                            onConversationLongClick(item.id)
                                        }
                                    },
                                    onArchive = if (viewingArchived) onUnarchiveConversation else onArchiveConversation,
                                    swipeActionLabel = if (viewingArchived) "Unarchive" else "Archive",
                                    onPinToggle = onPinConversation?.let { cb -> { cb(item.id, !item.isPinned) } },
                                    onMuteToggle = onMuteConversation?.let { cb -> { cb(item.id, !item.isMuted) } },
                                    onMarkRead = onMarkConversationRead?.let { cb -> { cb(item.id) } },
                                    onDelete = onDeleteConversation?.let { { pendingSingleDeleteItem = item } },
                                    isSelected = item.id in state.selectedIds || (!state.selectionMode && activeConversationId != null && item.id == activeConversationId),
                                    selectionMode = state.selectionMode,
                                    showDivider = showRecents || !isLastRow,
                                    modifier = flashAnimateItem(motion).then(folderSlideModifier),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showBulkDeleteConfirm) {
        val count = state.selectedIds.size
        FlashConfirmHost(
            onDismiss = { showBulkDeleteConfirm = false },
            containerColor = colors.backgroundSurface,
            title = {
                FlashText(
                    text = if (count == 1) "Delete conversation?" else "Delete $count conversations?",
                    style = FlashTheme.typography.headingMedium,
                    color = colors.textPrimary,
                )
            },
            text = {
                FlashText(
                    text = if (count == 1) {
                        "This removes the conversation and its messages from this device."
                    } else {
                        "This removes $count conversations and their messages from this device."
                    },
                    style = FlashTheme.typography.bodyDefault,
                    color = colors.textSecondary,
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        showBulkDeleteConfirm = false
                        val deleted = state.selectedIds
                        onDeleteSelected()
                        pruneFoldersOf(deleted)
                    },
                ) {
                    Text("Delete", color = colors.textError)
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { showBulkDeleteConfirm = false }) {
                    Text("Cancel", color = colors.textSecondary)
                }
            },
        )
    }

    pendingSingleDeleteItem?.let { item ->
        FlashConfirmHost(
            onDismiss = { pendingSingleDeleteItem = null },
            containerColor = colors.backgroundSurface,
            title = {
                FlashText(
                    text = "Delete \"${item.title}\"?",
                    style = FlashTheme.typography.headingMedium,
                    color = colors.textPrimary,
                )
            },
            text = {
                FlashText(
                    text = "This removes the conversation and its messages from this device.",
                    style = FlashTheme.typography.bodyDefault,
                    color = colors.textSecondary,
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        val targetId = item.id
                        pendingSingleDeleteItem = null
                        onDeleteConversation?.invoke(targetId)
                        pruneFoldersOf(setOf(targetId))
                    },
                ) {
                    Text("Delete", color = colors.textError)
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { pendingSingleDeleteItem = null }) {
                    Text("Cancel", color = colors.textSecondary)
                }
            },
        )
    }

    // Task 7c: the folder manager. Only reachable when the host can persist a change, so it can never
    // open a sheet whose edits go nowhere.
    val foldersChanged = onFoldersChanged
    if (showFoldersSheet && foldersChanged != null) {
        FlashChatFoldersSheet(
            folders = folders,
            // F7: folders filter the inbox only. TGFIX-CHAT: the chooser still lists an archived chat
            // that is in the folder, so it can be taken out (it used to be impossible to remove).
            items = state.items,
            archivedItems = state.archivedItems,
            initialChoosingFolderId = pendingChoosingFolderId,
            onDismiss = {
                showFoldersSheet = false
                pendingChoosingFolderId = null
            },
            onFoldersChanged = foldersChanged,
        )
    }
}

/** Keyed entry for [FlashPendingJoinRow] so duplicate group names never collide in LazyColumn. */
internal data class PendingApprovalItem(val key: String, val groupName: String)

internal fun resolvePendingApprovalItems(
    pendingApprovals: List<Pair<String, String>>,
    pendingApprovalGroupNames: List<String>,
): List<PendingApprovalItem> = if (pendingApprovals.isNotEmpty()) {
    pendingApprovals.map { (groupId, name) ->
        PendingApprovalItem(key = "flash-pending-join-id-$groupId", groupName = name)
    }
} else {
    pendingApprovalGroupNames.mapIndexed { index, name ->
        PendingApprovalItem(key = "flash-pending-join-$index-$name", groupName = name)
    }
}

/** A group the device asked to join that still needs an admin's approval. */
@Composable
private fun FlashPendingJoinRow(groupName: String) {
    val colors = FlashTheme.colors
    Column(modifier = Modifier.fillMaxWidth().background(colors.backgroundSurface)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = FlashSpacing.space16, vertical = FlashSpacing.space12)
                .semantics(mergeDescendants = true) { contentDescription = "$groupName, waiting for approval" },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space12),
        ) {
            FlashAvatar(
                initials = groupName.take(2).uppercase(),
                seed = groupName,
                size = FlashDimensions.avatarLg,
            )
            Column(Modifier.weight(1f)) {
                FlashText(text = groupName, style = FlashTheme.typography.bodyEmphasis, color = colors.textPrimary, maxLines = 1)
                FlashText(
                    text = "Waiting for approval",
                    style = FlashTheme.typography.metadataDefault,
                    color = colors.textSecondary,
                )
            }
        }
        HorizontalDivider(
            modifier = Modifier.padding(
                start = FlashSpacing.space16 + FlashDimensions.avatarLg + FlashSpacing.space12,
            ),
            thickness = FlashDimensions.borderHairline,
            color = colors.borderSubtle,
        )
    }
}

/** Which of the four chat-list branches is on screen (drives the crossfade). */
private enum class ChatListPageState { Error, Loading, Empty, Content }

private fun chatListPageState(
    errorMessage: String?,
    isLoading: Boolean,
    showEmptyState: Boolean,
): ChatListPageState = when {
    errorMessage != null -> ChatListPageState.Error
    isLoading -> ChatListPageState.Loading
    showEmptyState -> ChatListPageState.Empty
    else -> ChatListPageState.Content
}

@Preview(name = "Chat list — light", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun FlashChatListScreenLightPreview() {
    FlashTheme {
        FlashChatListScreen(
            state = sampleFlashChatListState(),
            onConversationClick = {},
            onSearchClick = {},
        )
    }
}

@Preview(name = "Chat list — dark", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun FlashChatListScreenDarkPreview() {
    FlashTheme(darkTheme = true) {
        FlashChatListScreen(
            state = sampleFlashChatListState(),
            onConversationClick = {},
            onSearchClick = {},
        )
    }
}

@Preview(name = "Chat list — selection", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun FlashChatListScreenSelectionPreview() {
    FlashTheme {
        FlashChatListScreen(
            state = sampleFlashChatListState().copy(
                selectionMode = true,
                selectedIds = setOf("conv-false-school", "conv-design"),
            ),
            onConversationClick = {},
            onSearchClick = {},
        )
    }
}

@Preview(name = "Chat list — skeleton loading", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun FlashChatListScreenLoadingPreview() {
    FlashTheme {
        FlashChatListScreen(
            state = FlashChatListUiState(),
            onConversationClick = {},
            onSearchClick = {},
            isLoading = true,
        )
    }
}

@Preview(name = "Chat list — empty first run", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun FlashChatListScreenEmptyPreview() {
    FlashTheme {
        FlashChatListScreen(
            state = FlashChatListUiState(),
            onConversationClick = {},
            onSearchClick = {},
        )
    }
}

@Preview(name = "Chat list — error", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun FlashChatListScreenErrorPreview() {
    FlashTheme {
        FlashChatListScreen(
            state = FlashChatListUiState(),
            onConversationClick = {},
            onSearchClick = {},
            errorMessage = "We couldn't load your conversations. Check the connection and try again.",
        )
    }
}
