@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.transfer.flash.ui.orgs

import com.transfer.flash.core.enterprise.orgs.OrgListResult
import com.transfer.flash.core.enterprise.orgs.OrgListing
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FlashOrgListControllerTest {
    private fun org(slug: String) = OrgListing(slug, slug.uppercase(), "", "https://flash.example/o/$slug", "F".repeat(64), null)
    private fun page(vararg slugs: String, next: String? = null) = OrgListResult.Page(slugs.map(::org), next, dropped = 0)

    private class Calls {
        val asked = mutableListOf<Pair<String, String?>>()
        val answers = ArrayDeque<CompletableDeferred<OrgListResult>>()
    }

    private fun TestScope.controller(calls: Calls) = FlashOrgListController(backgroundScope) { q, c ->
        calls.asked += q to c
        CompletableDeferred<OrgListResult>().also { calls.answers.addLast(it) }.await()
    }

    @Test
    fun theFirstPageLoadsAndTheNextOneAppends() = runTest {
        val calls = Calls()
        val c = controller(calls)
        c.refresh()
        runCurrent()
        assertEquals(FlashOrgListUiState.Phase.LOADING, c.state.value.phase)
        calls.answers.removeFirst().complete(page("a", "b", next = "c1"))
        runCurrent()
        assertEquals(listOf("a", "b"), c.state.value.rows.map { it.slug })
        assertTrue(c.state.value.hasMore)
        c.loadMore()
        c.loadMore()
        runCurrent()
        assertEquals(listOf("" to null, "" to "c1"), calls.asked, "one next page at a time")
        assertTrue(c.state.value.loadingMore)
        calls.answers.removeFirst().complete(page("b", "d"))
        runCurrent()
        assertEquals(listOf("a", "b", "d"), c.state.value.rows.map { it.slug }, "a row seen on the previous page is not repeated")
        assertFalse(c.state.value.hasMore)
        c.loadMore()
        runCurrent()
        assertEquals(2, calls.asked.size, "nothing after the last page")
    }

    @Test
    fun typingWaitsForAPauseAndALateAnswerIsDropped() = runTest {
        val calls = Calls()
        val c = controller(calls)
        c.setQuery("ac")
        advanceTimeBy(FlashOrgJoinMath.SEARCH_DEBOUNCE_MS - 1)
        runCurrent()
        c.setQuery("acm")
        advanceTimeBy(FlashOrgJoinMath.SEARCH_DEBOUNCE_MS)
        runCurrent()
        assertEquals(listOf<Pair<String, String?>>("acm" to null), calls.asked, "only the paused text is searched")
        val slow = calls.answers.removeFirst()
        c.setQuery("acme")
        advanceTimeBy(FlashOrgJoinMath.SEARCH_DEBOUNCE_MS)
        runCurrent()
        slow.complete(page("old"))
        calls.answers.removeFirst().complete(page("acme"))
        runCurrent()
        assertEquals(listOf("acme"), c.state.value.rows.map { it.slug })
        assertEquals("acme", c.state.value.query)
    }

    @Test
    fun aQueryIsCutToSixtyFourCharacters() = runTest {
        val c = controller(Calls())
        c.setQuery("q".repeat(100))
        assertEquals(64, c.state.value.query.length)
    }

    @Test
    fun offlineAndRateLimitedOfferRetry() = runTest {
        val calls = Calls()
        val c = controller(calls)
        c.refresh()
        runCurrent()
        calls.answers.removeFirst().complete(OrgListResult.Offline)
        runCurrent()
        assertEquals(FlashOrgListUiState.Phase.OFFLINE, c.state.value.phase)
        c.retry()
        runCurrent()
        calls.answers.removeFirst().complete(OrgListResult.RateLimited(60))
        runCurrent()
        assertEquals(FlashOrgListUiState.Phase.RATE_LIMITED, c.state.value.phase)
        c.retry()
        runCurrent()
        calls.answers.removeFirst().complete(page("a", next = "n"))
        runCurrent()
        c.loadMore()
        runCurrent()
        calls.answers.removeFirst().complete(OrgListResult.Offline)
        runCurrent()
        assertEquals(listOf("a"), c.state.value.rows.map { it.slug }, "a failed next page keeps the rows")
        assertEquals(FlashOrgListUiState.Phase.READY, c.state.value.phase)
        assertFalse(c.state.value.loadingMore)
    }
}
