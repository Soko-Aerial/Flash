package com.transfer.flash.core.messaging

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking

/**
 * Scopes for repositories that read a real database. `RealFlashChatRepository.close()` cancels its work but does not wait
 * for it, so a test that closes the database next can pull it from under a running query. The error then lands on
 * whichever test runs next (ERROR-1177). Call [cancelAndJoin] before closing the database.
 */
internal class RepositoryScopes {
    private val jobs = mutableListOf<Job>()

    fun open(dispatcher: CoroutineDispatcher = Dispatchers.IO): CoroutineScope =
        CoroutineScope(dispatcher + SupervisorJob()).also { jobs += it.coroutineContext.job }

    fun cancelAndJoin() {
        runBlocking { jobs.forEach { it.cancelAndJoin() } }
        jobs.clear()
    }
}
