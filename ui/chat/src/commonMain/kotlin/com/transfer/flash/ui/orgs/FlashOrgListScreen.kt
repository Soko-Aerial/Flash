@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.ui.orgs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.enterprise.orgs.OrgListing
import com.transfer.flash.ui.hub.FlashHubContentMaxWidth
import com.transfer.flash.ui.hub.FlashHubEmptyState
import com.transfer.flash.ui.hub.FlashHubIconButton
import com.transfer.flash.ui.hub.FlashHubNavRow
import com.transfer.flash.ui.hub.HUB_LIST_MARGIN
import com.transfer.flash.ui.hub.HubShapes
import com.transfer.flash.ui.hub.hubRowPos
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.settings.FlashSettingsSpinner
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme

/**
 * The organisation list (UI-080): Back, an always-visible search, one card of signed listings, more rows near the end.
 * [state] comes from [FlashOrgListController]; a tap on a row opens the join sheet through [onOpen].
 */
@Composable
public fun FlashOrgListScreen(
    state: FlashOrgListUiState,
    onQueryChange: (String) -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onOpen: (OrgListing) -> Unit,
    onBack: () -> Unit,
    logoFiles: FlashOrgLogoFiles,
    modifier: Modifier = Modifier,
) {
    val colors = FlashTheme.colors
    val listState = rememberLazyListState()
    LaunchedEffect(listState, state.rows.size, state.hasMore) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }.collect { last ->
            if (FlashOrgJoinMath.shouldLoadMore(last, state.rows.size, state.hasMore, state.loadingMore)) onLoadMore()
        }
    }
    Box(
        modifier
            .fillMaxSize()
            .background(colors.backgroundApp)
            .pointerInput(Unit) { detectTapGestures {} }
            .safeDrawingPadding()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyUp && event.key == Key.Escape) {
                    onBack()
                    true
                } else {
                    false
                }
            },
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(Modifier.widthIn(max = FlashHubContentMaxWidth).fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = FlashDimensions.headerHeight).padding(horizontal = FlashSpacing.space4),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlashHubIconButton(FlashIcons.Back, FlashOrgJoinCopy.ORGLIST_BACK, onBack)
                FlashText(
                    FlashOrgJoinCopy.ORGLIST_TITLE,
                    modifier = Modifier.weight(1f).padding(horizontal = FlashSpacing.space4).semantics { heading() },
                    style = FlashTheme.typography.headingMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            OrgSearchField(state.query, onQueryChange)
            Spacer(Modifier.height(12.dp))
            when {
                state.phase == FlashOrgListUiState.Phase.LOADING -> Box(
                    Modifier.fillMaxWidth().padding(top = 48.dp).semantics {
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = FlashOrgJoinCopy.ORGLIST_LOADING
                    },
                    contentAlignment = Alignment.TopCenter,
                ) { FlashSettingsSpinner(size = 28.dp, tint = colors.textLink) }
                state.phase == FlashOrgListUiState.Phase.OFFLINE || state.phase == FlashOrgListUiState.Phase.RATE_LIMITED ->
                    FlashHubEmptyState(
                        FlashIcons.Hub,
                        FlashOrgJoinCopy.ORGLIST_OFFLINE,
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        actionLabel = FlashOrgJoinCopy.ORGLIST_RETRY,
                        onAction = onRetry,
                    )
                state.rows.isEmpty() -> FlashHubEmptyState(
                    FlashIcons.Search,
                    if (state.query.isBlank()) FlashOrgJoinCopy.ORGLIST_NONE else FlashOrgJoinCopy.empty(state.query.trim()),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                else -> LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 24.dp)) {
                    itemsIndexed(state.rows, key = { _, row -> row.slug }) { index, row ->
                        FlashHubNavRow(
                            title = row.name,
                            pos = hubRowPos(index, state.rows.size),
                            onClick = { onOpen(row) },
                            line = row.description.ifBlank { null },
                            spoken = FlashOrgJoinCopy.rowSpoken(row.name, row.description),
                            leading = { FlashOrgLogo(row.name, row.slug, row.logoSha256, logoFiles) },
                        )
                    }
                    if (state.loadingMore) {
                        item(key = "more") {
                            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                FlashSettingsSpinner(size = 20.dp, tint = colors.textLink)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OrgSearchField(query: String, onQueryChange: (String) -> Unit) {
    val colors = FlashTheme.colors
    Row(
        Modifier
            .padding(horizontal = HUB_LIST_MARGIN)
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .background(colors.backgroundSurface, HubShapes.control)
            .border(1.dp, colors.borderSubtle, HubShapes.control)
            .padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FlashIcon(FlashIcons.Search, contentDescription = null, tint = colors.textTertiary, size = 20.dp)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                FlashText(FlashOrgJoinCopy.ORGLIST_SEARCH, style = FlashTheme.typography.bodyDefault, color = colors.textTertiary, maxLines = 1)
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = FlashTheme.typography.bodyDefault.copy(color = colors.textPrimary),
                cursorBrush = SolidColor(colors.accentFill),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = FlashOrgJoinCopy.ORGLIST_SEARCH },
            )
        }
        if (query.isNotEmpty()) FlashHubIconButton(FlashIcons.Close, FlashOrgJoinCopy.ORGLIST_CLEAR, { onQueryChange("") })
    }
}
