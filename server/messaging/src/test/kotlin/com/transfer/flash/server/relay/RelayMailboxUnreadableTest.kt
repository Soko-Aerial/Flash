@file:OptIn(FlashInternalApi::class, ExperimentalCoroutinesApi::class)

package com.transfer.flash.server.relay

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.hubprotocol.relay.RelayFrame
import com.transfer.flash.server.mailbox.MailboxPage
import com.transfer.flash.server.mailbox.MailboxStore
import com.transfer.flash.server.mailbox.QueuedMessage
import com.transfer.flash.server.testsupport.FakeWebSocketSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.sql.SQLException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the hub does while it cannot read the stored messages of a device that has just connected. Virtual time. */
class RelayMailboxUnreadableTest {
    /** Holds [ids] for "bob"; the reads whose number is in [broken] fail like a database that is away. */
    private class Store(ids: List<String>, private val broken: (Int) -> Boolean) : MailboxStore by MailboxStore.None {
        private val rows = ids.mapIndexed { i, id ->
            QueuedMessage(i + 1L, "alice", "bob", id, "MSG_TEXT", "{}", 1L, 1L, Long.MAX_VALUE)
        }
        var reads = 0

        override suspend fun fetchPageDetailed(target: String, afterSeq: Long, limit: Int): MailboxPage {
            if (broken(++reads)) throw SQLException("the database is away")
            return MailboxPage(rows.filter { it.seq > afterSeq }.take(limit))
        }
    }

    private fun TestScope.connect(store: Store): Pair<RelaySession, FakeWebSocketSession> {
        val router = RelayFrameRouter(
            connectionPool = RelayConnectionPool(),
            mailboxQueue = store,
            policy = RelayPolicy(drainPageSize = 2),
            scope = backgroundScope,
        )
        val ws = FakeWebSocketSession()
        // A scope of its own, as in the hub: it ends with the session.
        val own = CoroutineScope(backgroundScope.coroutineContext + SupervisorJob(backgroundScope.coroutineContext[Job]))
        val session = RelaySession("bob", "Bob", websocketSession = ws, scope = own)
        session.draining = true
        router.register(session)
        router.requestDrain(session)
        return session to ws
    }

    private fun FakeWebSocketSession.delivered() = drainNow().filterIsInstance<RelayFrame.Deliver>().map { it.id }

    @Test
    fun storedMessagesArriveOnceTheMailboxCanBeReadAgain() = runTest {
        val store = Store(listOf("m1", "m2", "m3")) { it <= 2 }
        val (session, ws) = connect(store)
        runCurrent()
        assertEquals(emptyList(), ws.delivered())
        assertTrue(session.draining, "live messages must not overtake the stored ones")
        advanceTimeBy(10_000)
        assertEquals(listOf("m1", "m2", "m3"), ws.delivered())
        assertTrue(session.isOpen)
        assertFalse(session.draining)
    }

    @Test
    fun aReadThatFailsHalfwayRepeatsNothing() = runTest {
        val store = Store(listOf("m1", "m2", "m3")) { it == 2 }
        val (_, ws) = connect(store)
        advanceTimeBy(10_000)
        assertEquals(listOf("m1", "m2", "m3"), ws.delivered())
    }

    /** The device then connects again and starts over, instead of staying online without its messages. */
    @Test
    fun aMailboxThatStaysUnreadableEndsTheConnectionAfterFiveTries() = runTest {
        val store = Store(listOf("m1")) { true }
        val (session, ws) = connect(store)
        advanceTimeBy(3_500)
        assertTrue(session.isOpen, "four tries are not enough to give up")
        advanceTimeBy(60_000)
        assertFalse(session.isOpen)
        assertEquals(5, store.reads)
        assertEquals(emptyList(), ws.delivered())
        assertTrue(ws.closedByHub.get(), "the device must be told, or it waits on a dead connection (ERROR-1196)")
        assertTrue(session.isDisposed)
    }
}
