@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.engine

import com.transfer.flash.core.security.crypto.E2eFrameCodec
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Host app data (FlashAppData): opt-in, trusted peers only, `ad1`-gated, sealed when keyed. */
class FlashAppDataTest {

    private val trusted = mutableSetOf("alpha")
    private val features = mutableMapOf("alpha" to setOf(AppDataCodec.FEATURE))
    private val keys = mutableMapOf<String, ByteArray>()
    private val sent = mutableListOf<Pair<String, String>>()

    private val appData = DefaultFlashAppData(
        isTrusted = { it in trusted },
        peerFeatures = { features[it].orEmpty() },
        sessionKey = { keys[it] },
        sendText = { peer, text -> sent += peer to text; true },
        nowMs = { 42L },
    )

    @Test
    fun roundTripsPlainOverTheSession() = runTest {
        assertTrue(appData.send("alpha", "sigtrack.loc", byteArrayOf(1, 2, 3)))
        val (peer, wire) = sent.single()
        assertEquals("alpha", peer)
        assertTrue(AppDataCodec.matches(wire))

        val receiver = DefaultFlashAppData({ true }, { emptySet() }, { null }, { _, _ -> true }, { 7L })
        // Subscribe first: like any SharedFlow without replay, a message with no collector is not kept.
        val pending = async(start = CoroutineStart.UNDISPATCHED) { receiver.inbound.first() }
        assertTrue(receiver.onInboundText("bravo", wire))
        val msg = pending.await()
        assertEquals("bravo", msg.fromDeviceId)
        assertEquals("sigtrack.loc", msg.type)
        assertContentEquals(byteArrayOf(1, 2, 3), msg.payload)
        assertEquals(7L, msg.receivedAtMs)
    }

    @Test
    fun aKeyedPeerGetsAFlashSecFrame() {
        val key = ByteArray(32) { it.toByte() }
        keys["alpha"] = key
        runTest { assertTrue(appData.send("alpha", "chat", "hi".encodeToByteArray())) }
        val wire = sent.single().second
        assertTrue(E2eFrameCodec.isSecuredFrame(wire))
        val plain = E2eFrameCodec.decryptWireFrame(wire, key)!!
        assertEquals("chat" to "hi", AppDataCodec.decode(plain)!!.let { it.first to it.second.decodeToString() })
    }

    @Test
    fun refusesPeersThatCannotReceive() = runTest {
        features["alpha"] = emptySet() // older Flash: would drop it silently
        assertFalse(appData.send("alpha", "chat", byteArrayOf(1)))
        features["alpha"] = setOf(AppDataCodec.FEATURE)
        trusted.clear()
        assertFalse(appData.send("alpha", "chat", byteArrayOf(1)))
        assertTrue(sent.isEmpty())
    }

    @Test
    fun enforcesTypeAndSize() = runTest {
        assertFalse(appData.send("alpha", "Bad Type", byteArrayOf(1)))
        assertFalse(appData.send("alpha", "", byteArrayOf(1)))
        assertFalse(appData.send("alpha", "x", ByteArray(FlashAppDataLimits.MAX_PAYLOAD_BYTES + 1)))
        assertTrue(appData.send("alpha", "x", ByteArray(FlashAppDataLimits.MAX_PAYLOAD_BYTES)))
    }

    @Test
    fun dropsUntrustedAndMalformedButConsumesThem() {
        val wire = AppDataCodec.encode("chat", byteArrayOf(5))!!
        assertTrue(appData.onInboundText("stranger", wire))
        assertTrue(appData.onInboundText("alpha", "FLASH_APPD type=chat payload=%%%"))
        assertEquals(0, appData.inbound.replayCache.size)
        assertFalse(appData.onInboundText("alpha", "FLASH_MSG text=hi"))
    }

    @Test
    fun routerOffersAppDataOnlyWhenAHandlerIsSet() = runTest {
        val wire = AppDataCodec.encode("chat", byteArrayOf(5))!!
        // No handler (feature off, or an older host): falls through unconsumed, exactly as before.
        assertFalse(FlashInboundRouter.routeInboundText(peerDeviceId = "alpha", text = wire))

        var got: String? = null
        assertTrue(
            FlashInboundRouter.routeInboundText(
                peerDeviceId = "alpha",
                text = wire,
                appDataHandler = { _, t -> got = t; true },
            ),
        )
        assertEquals(wire, got)
    }

    @Test
    fun routerDecryptsFirstAndRejectsAPlaintextDowngrade() = runTest {
        val key = ByteArray(32) { 3 }
        val plain = AppDataCodec.encode("chat", byteArrayOf(9))!!
        var got: String? = null
        val handler: (String, String) -> Boolean = { _, t -> got = t; true }

        assertTrue(
            FlashInboundRouter.routeInboundText(
                peerDeviceId = "alpha",
                text = E2eFrameCodec.encryptToWireFrame(plain, key),
                sessionKeyLookup = { key },
                appDataHandler = handler,
            ),
        )
        assertEquals(plain, got)

        got = null
        assertTrue(
            FlashInboundRouter.routeInboundText(
                peerDeviceId = "alpha",
                text = plain,
                sessionKeyLookup = { key },
                appDataHandler = handler,
            ),
        )
        assertNull(got) // a keyed peer must seal it
    }
}
