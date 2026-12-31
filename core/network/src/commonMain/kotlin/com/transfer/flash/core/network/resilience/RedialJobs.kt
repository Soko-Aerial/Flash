package com.transfer.flash.core.network.resilience

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.concurrent.SyncMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The reconnect loops that are running, at most one per peer.
 *
 * A loop is listed before it starts. The hosts used to start it first and list it afterwards, so a loop that ended at
 * once was listed after it had already removed itself. It then counted as running for ever, and the auto-connect
 * planner leaves a peer alone while a reconnect runs (ERROR-1176).
 */
@OptIn(FlashInternalApi::class)
internal class RedialJobs(private val scope: CoroutineScope) {
    private val jobs = SyncMap<String, Job>()

    /** Runs [loop] for [peerDeviceId] in place of the loop that is running for it, if any. */
    fun replace(peerDeviceId: String, loop: suspend CoroutineScope.() -> Unit) {
        val job = scope.launch(start = CoroutineStart.LAZY, block = loop)
        do {
            jobs.remove(peerDeviceId)?.cancel()
        } while (jobs.getOrPut(peerDeviceId) { job } !== job)
        job.invokeOnCompletion { jobs.remove(peerDeviceId, job) }
        job.start()
    }

    fun cancel(peerDeviceId: String) {
        jobs.remove(peerDeviceId)?.cancel()
    }

    fun cancelAll() {
        jobs.keysSnapshot().forEach(::cancel)
    }

    fun isRunning(peerDeviceId: String): Boolean = jobs[peerDeviceId] != null
}
