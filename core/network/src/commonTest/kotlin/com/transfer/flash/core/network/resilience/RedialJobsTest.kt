package com.transfer.flash.core.network.resilience

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** ERROR-1176: a reconnect loop counts as running exactly while it runs. Unconfined starts a loop inside `replace`. */
class RedialJobsTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined + Job())
    private val jobs = RedialJobs(scope)

    @Test
    fun `a loop that ends at once is not left marked as running`() {
        jobs.replace("peer") { }
        assertFalse(jobs.isRunning("peer"))
    }

    @Test
    fun `a new loop cancels the old one and stays listed when the old one ends`() {
        var firstEnded = false
        jobs.replace("peer") { try { awaitCancellation() } finally { firstEnded = true } }
        val finish = CompletableDeferred<Unit>()
        jobs.replace("peer") { finish.await() }
        assertTrue(firstEnded)
        assertTrue(jobs.isRunning("peer"))
        finish.complete(Unit)
        assertFalse(jobs.isRunning("peer"))
    }

    @Test
    fun `cancelling ends one peer's loop or all of them`() {
        listOf("a", "b", "c").forEach { jobs.replace(it) { awaitCancellation() } }
        jobs.cancel("a")
        assertFalse(jobs.isRunning("a"))
        assertTrue(jobs.isRunning("b"))
        jobs.cancelAll()
        assertFalse(jobs.isRunning("b") || jobs.isRunning("c"))
    }

    @Test
    fun `a loop asked for after the network has stopped never counts as running`() {
        scope.cancel()
        jobs.replace("peer") { awaitCancellation() }
        assertFalse(jobs.isRunning("peer"))
    }
}
