package com.transfer.flash.core.radio.sim

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class InMemoryLinkTest {
    /** A read that gives up in the very instant bytes arrive must leave them for the next read, as a real port does. */
    @Test
    fun bytesThatArriveAsAReadTimesOutAreNotLost() = runTest {
        val (host, radio) = inMemoryLinkPair()
        val sent = byteArrayOf(1, 2, 3)
        launch { delay(50); radio.write(sent) } // started first, so it comes before the time-out of the same instant
        val buffer = ByteArray(16)
        val first = async { host.read(buffer, timeoutMs = 50) }
        val n = first.await().takeIf { it != 0 } ?: host.read(buffer, timeoutMs = 50)
        assertContentEquals(sent, buffer.copyOf(n))
    }

    @Test
    fun aReadWithNothingToReadGivesUpAfterItsTime() = runTest {
        val (host, _) = inMemoryLinkPair()
        assertEquals(0, host.read(ByteArray(16), timeoutMs = 50))
        assertEquals(50, testScheduler.currentTime)
    }

    @Test
    fun aReadEndsWhenTheOtherSideCloses() = runTest {
        val (host, radio) = inMemoryLinkPair()
        launch { delay(10); radio.close() }
        assertEquals(-1, host.read(ByteArray(16), timeoutMs = 50))
    }
}
