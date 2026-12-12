@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.ui.orgs

import androidx.compose.runtime.Immutable
import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.enterprise.orgs.OrgListResult
import com.transfer.flash.core.enterprise.orgs.OrgListing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the organisation list shows (UI-080). */
@Immutable
public data class FlashOrgListUiState(
    val query: String = "",
    val rows: List<OrgListing> = emptyList(),
    val phase: Phase = Phase.LOADING,
    val hasMore: Boolean = false,
    val loadingMore: Boolean = false,
) {
    public enum class Phase {
        /** The first page of the current query is on its way. */
        LOADING,

        /** Rows (possibly none) for the current query. */
        READY,

        /** No list: no network, or an answer that is not a list. Retry asks again. */
        OFFLINE,

        /** The master asked to slow down. Retry asks again. */
        RATE_LIMITED,
    }
}

/**
 * The organisation list's search and paging, shared by Android and desktop: a query waits [FlashOrgJoinMath.SEARCH_DEBOUNCE_MS]
 * after the last keystroke, a newer query replaces the older one's results (an answer that arrives late is dropped), and
 * only one next page loads at a time.
 */
public class FlashOrgListController(
    private val scope: CoroutineScope,
    private val search: suspend (query: String, cursor: String?) -> OrgListResult,
) {
    private val mutableState = MutableStateFlow(FlashOrgListUiState())
    public val state: StateFlow<FlashOrgListUiState> = mutableState.asStateFlow()

    private var cursor: String? = null
    private var generation = 0
    private var job: Job? = null

    /** Loads the first page of the current query at once (the list opening, or Retry). */
    public fun refresh() {
        load(mutableState.value.query, debounce = false)
    }

    public fun retry(): Unit = refresh()

    /** A new search text; the first page loads once typing pauses. */
    public fun setQuery(text: String) {
        val query = text.take(FlashOrgJoinMath.MAX_QUERY_CHARS)
        if (query == mutableState.value.query) return
        mutableState.update { it.copy(query = query) }
        load(query, debounce = true)
    }

    /** The next page of the current query, when there is one and none is loading. */
    public fun loadMore() {
        val current = mutableState.value
        val next = cursor
        if (current.phase != FlashOrgListUiState.Phase.READY || !current.hasMore || current.loadingMore || next == null) return
        val mine = generation
        mutableState.update { it.copy(loadingMore = true) }
        job = scope.launch {
            val result = search(current.query, next)
            if (mine != generation) return@launch
            when (result) {
                is OrgListResult.Page -> {
                    cursor = result.nextCursor
                    val seen = mutableState.value.rows.mapTo(HashSet()) { it.slug }
                    mutableState.update {
                        it.copy(
                            rows = it.rows + result.entries.filter { e -> e.slug !in seen },
                            hasMore = result.nextCursor != null,
                            loadingMore = false,
                        )
                    }
                }
                // A failed next page keeps the rows; scrolling to the end again asks again.
                else -> mutableState.update { it.copy(loadingMore = false) }
            }
        }
    }

    private fun load(query: String, debounce: Boolean) {
        val mine = ++generation
        job?.cancel()
        cursor = null
        mutableState.update { it.copy(phase = FlashOrgListUiState.Phase.LOADING, rows = emptyList(), hasMore = false, loadingMore = false) }
        job = scope.launch {
            if (debounce) delay(FlashOrgJoinMath.SEARCH_DEBOUNCE_MS)
            val result = search(query, null)
            if (mine != generation) return@launch
            when (result) {
                is OrgListResult.Page -> {
                    cursor = result.nextCursor
                    mutableState.update {
                        it.copy(rows = result.entries, phase = FlashOrgListUiState.Phase.READY, hasMore = result.nextCursor != null)
                    }
                }
                is OrgListResult.RateLimited -> mutableState.update { it.copy(phase = FlashOrgListUiState.Phase.RATE_LIMITED) }
                OrgListResult.Offline -> mutableState.update { it.copy(phase = FlashOrgListUiState.Phase.OFFLINE) }
            }
        }
    }
}
