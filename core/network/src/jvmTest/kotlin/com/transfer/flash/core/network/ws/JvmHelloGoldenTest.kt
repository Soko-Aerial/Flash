package com.transfer.flash.core.network.ws

import com.transfer.flash.core.common.result.FlashResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The first line of every connection between two devices, byte for byte, as this host dials and as it answers. Installed apps of
 * every age read it, so a changed name or value needs a new field beside the old one and an ADR (docs/protocol.md). A new optional
 * field belongs at the end.
 */
class JvmHelloGoldenTest {

    /** The other end of the socket, with no Flash logic: it keeps the first line and says what the test tells it to. */
    private class Bare(private val answer: String? = null) : WsConnection.Listener {
        val first = CompletableDeferred<String>()
        override suspend fun onTextMessage(connection: WsConnection, text: String) {
            if (first.complete(text) && answer != null) connection.sendText(answer)
        }
        override suspend fun onBinaryMessage(connection: WsConnection, data: ByteArray) = Unit
        override fun onConnectionClosed(connection: WsConnection, reason: String) {
            first.completeExceptionally(IllegalStateException("closed: $reason"))
        }
    }

    private fun network(features: Set<String>) = JvmWsFlashNetwork(localDeviceId = "dev-1", localFriendlyName = "Ama's %= PC", localFeatures = { features })

    private val plain = "FLASH_WS_HELLO version=2 deviceId=dev-1 name=Ama's%20%25%3D%20PC ping=10000 gv=2"

    @Test(timeout = 20_000L)
    fun `the line this host sends when it dials`() = runBlocking {
        for ((features, line) in listOf(emptySet<String>() to plain, setOf("sw1", "ab") to "$plain caps=ab,sw1")) {
            val peer = Bare(answer = "FLASH_WS_HELLO version=2 deviceId=dev-2 name=Old")
            val server = WsTransferServer(peer, { it.start() })
            val network = network(features)
            try {
                val port = server.start(0)
                assertTrue(network.start(0) is FlashResult.Success)
                val dial = async { network.connectManual("127.0.0.1", port) }
                assertEquals(line, withTimeout(10_000) { peer.first.await() })
                assertTrue(dial.await() is FlashResult.Success, "a device that sends only the oldest fields is accepted")
            } finally {
                network.stop()
                server.stop()
            }
        }
    }

    @Test(timeout = 20_000L)
    fun `the line this host answers with`() = runBlocking {
        for ((features, line) in listOf(emptySet<String>() to plain, setOf("sw1", "ab") to "$plain caps=ab,sw1")) {
            val peer = Bare()
            val network = network(features)
            try {
                val port = (network.start(0) as FlashResult.Success).value
                val connection = WsTransferClient(peer).connect("127.0.0.1", port)
                connection.start()
                connection.sendText("FLASH_WS_HELLO version=2 deviceId=dev-2 name=Old later=field")
                assertEquals(line, withTimeout(10_000) { peer.first.await() })
                connection.close("done")
            } finally {
                network.stop()
            }
        }
    }
}
