package com.transfer.flash.core.network.ws

import com.transfer.flash.core.common.model.FlashDeviceId
import com.transfer.flash.core.common.result.FlashResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** ERROR-026, desktop copy: a device the person disconnected here is not dialled again by the backup loop. */
class JvmLocalDisconnectTest {
    @Test
    fun aDeviceDisconnectedHereIsNotDialledAgain() {
        runBlocking {
            val host = JvmWsFlashNetwork("host", "Host", backupRedialBaseMs = 150L)
            val client = JvmWsFlashNetwork("client", "Client")
            try {
                val port = (host.start(0) as FlashResult.Success).value
                val clientPort = (client.start(0) as FlashResult.Success).value
                host.rememberEndpoint("client", "127.0.0.1", clientPort)
                assertTrue(client.connectManual("127.0.0.1", port) is FlashResult.Success)
                withTimeout(5_000L) { while (host.activeSessions.value.isEmpty()) delay(25) }

                host.disconnect(FlashDeviceId("client"))
                withTimeout(5_000L) { while (host.activeSessions.value.isNotEmpty()) delay(25) }

                assertNotNull(host.endpointOf("client"), "the route must still be known, or nothing is tested")
                // 500 ms covers the 150 ms backup delay and ends before the client's own redial after about 1 s.
                val redialled = withTimeoutOrNull(500L) { while (!host.isReconnectInFlight("client")) delay(5); true }
                assertNull(redialled, "a device the person disconnected was dialled again")
            } finally {
                client.stop()
                host.stop()
            }
        }
    }
}
