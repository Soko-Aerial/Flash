package com.transfer.flash.core.network.ws

import com.transfer.flash.core.common.result.FlashResult
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ERROR-1178: between the end of the greeting and the registry, a connection was in no list that `stop` closes. The
 * other device kept a live connection to a device that had stopped, and went on showing it as online.
 * `localFeatures` is read exactly there, so the test stops the network from inside it.
 */
class StopDuringConnectTest {
    @Test(timeout = 25_000L)
    fun aDeviceThatConnectsWhileThisOneStopsIsDisconnected() {
        runBlocking {
            val stopNow = AtomicBoolean()
            lateinit var host: WsFlashNetwork
            host = WsFlashNetwork(null, "host", "Host", localFeatures = {
                if (stopNow.compareAndSet(true, false)) runBlocking { host.stop() }
                emptySet()
            })
            val client = WsFlashNetwork(null, "client", "Client")
            try {
                val port = (host.start(0) as FlashResult.Success).value
                client.start(0)
                stopNow.set(true)
                client.connectManual("127.0.0.1", port, "host")
                assertFalse("the network was never stopped during the greeting", stopNow.get())
                val dropped = withTimeoutOrNull(5_000L) { while (client.activeSessions.value.isNotEmpty()) delay(25); true }
                assertTrue("the other device still has a connection to a stopped device", dropped == true)
                assertTrue(host.activeSessions.value.isEmpty())
            } finally {
                client.stop()
                host.stop()
            }
        }
    }

    /**
     * The other device hangs up after its greeting and before this one lists it. The close found nothing to take off the
     * list, and the dead connection was listed afterwards: the device looked online with nobody there.
     */
    @Test(timeout = 25_000L)
    fun aDeviceThatHangsUpBeforeItIsListedIsNotShownAsOnline() {
        runBlocking {
            val hangUp = AtomicReference<WsFlashNetwork?>()
            val host = WsFlashNetwork(null, "host", "Host", localFeatures = { hangUpDuringGreeting(hangUp); emptySet() })
            val client = WsFlashNetwork(null, "client", "Client")
            try {
                val port = (host.start(0) as FlashResult.Success).value
                client.start(0)
                hangUp.set(client)
                client.connectManual("127.0.0.1", port, "host")
                delay(AFTER_GREETING_MS)
                assertNull("the greeting never happened", hangUp.get())
                assertTrue("a closed connection is listed as online", host.activeSessions.value.isEmpty())
            } finally {
                client.stop()
                host.stop()
            }
        }
    }

    /** The same device is already connected: a connection that is dead on arrival must not take the place of a working one. */
    @Test(timeout = 25_000L)
    fun aConnectionThatIsAlreadyClosedDoesNotReplaceAWorkingOne() {
        runBlocking {
            val hangUp = AtomicReference<WsFlashNetwork?>()
            val host = WsFlashNetwork(null, "host", "Host", localFeatures = { hangUpDuringGreeting(hangUp); emptySet() })
            val working = WsFlashNetwork(null, "client", "Client")
            val second = WsFlashNetwork(null, "client", "Client")
            try {
                val port = (host.start(0) as FlashResult.Success).value
                working.start(0)
                second.start(0)
                working.connectManual("127.0.0.1", port, "host")
                val session = withTimeoutOrNull(5_000L) { host.activeSessions.first { it.isNotEmpty() } }?.values?.single()
                hangUp.set(second)
                second.connectManual("127.0.0.1", port, "host")
                delay(AFTER_GREETING_MS)
                assertNotNull("the first connection never came up", session)
                assertSame("the working connection was replaced", session, host.activeSessions.value.values.singleOrNull())
            } finally {
                second.stop()
                working.stop()
                host.stop()
            }
        }
    }

    /** Runs on the greeting's own thread: the other device closes, and the wait lets this side notice before it goes on. */
    private fun hangUpDuringGreeting(who: AtomicReference<WsFlashNetwork?>) {
        val other = who.getAndSet(null) ?: return
        runBlocking { other.stop() }
        Thread.sleep(500)
    }

    private companion object {
        /** Longer than the greeting, so the list is read after the decision. */
        const val AFTER_GREETING_MS = 1_500L
    }
}
