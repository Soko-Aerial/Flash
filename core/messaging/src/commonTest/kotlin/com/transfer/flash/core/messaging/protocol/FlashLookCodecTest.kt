@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.messaging.protocol

import kotlin.random.Random
import kotlin.test.*

class FlashLookCodecTest {
    private val frame = MessageWireFrame.Look("lk1-" + "0".repeat(48), "custom", "11FF88", "ABCDEF")

    @Test
    fun strictDirectFrameRoundTrip() {
        for (look in listOf(frame, frame.copy(preset = "future", custom = null, accent = null))) {
            val raw = assertNotNull(FlashLookCodec.encode(look))
            assertTrue(raw.length <= 128)
            assertTrue(DirectChatFamily.matches(raw))
            assertEquals(look, FlashLookCodec.decode(raw))
            assertEquals(ChatTextFrameCodec.DecodeResult.Frame(look), ChatTextFrameCodec.decode(raw, 0, "peer"))
        }
    }

    @Test
    fun malformedFieldsAndLocalDataNeverCrossWire() {
        val raw = FlashLookCodec.encode(frame)!!
        for (bad in listOf(raw + "|", raw + "\n", raw.repeat(20000), raw.replace(" 1|", " 2|"),
            raw.replace("11FF88", "-"), raw.replace("custom", "signal"), raw.replace("ABCDEF", "abc123"),
            raw.replace("custom", "a".repeat(25)), raw.replace("lk1-", "foo-"))) {
            assertNull(FlashLookCodec.decode(bad))
        }
        for (local in listOf("p1:" + "0".repeat(64), "/tmp/photo", "file:///photo", "device:peer")) {
            assertNull(FlashLookCodec.encode(frame.copy(custom = local)))
            assertNull(FlashLookCodec.encode(frame.copy(accent = local)))
            assertNull(FlashLookCodec.encode(frame.copy(preset = local, custom = null)))
        }
    }

    @Test
    fun fuzzAndMutateCanonicalFrames() {
        val random = Random(405)
        val good = FlashLookCodec.encode(frame)!!
        repeat(12000) { i ->
            val raw = if (i % 2 == 0) random.nextBytes(random.nextInt(256)).decodeToString()
            else good.toCharArray().apply { this[random.nextInt(size)] = random.nextInt(65536).toChar() }.concatToString()
            FlashLookCodec.decode(raw)?.let { assertEquals(raw, FlashLookCodec.encode(it)) }
        }
    }

    @Test
    fun requestsAreOrderedBeforeDispatchEvenOnClockRollback() {
        val order = LookOrder()
        val values = listOf(100L, 100L, 90L, 120L).map(order::next)
        assertTrue(values.zipWithNext().all { (first, second) -> first < second })
    }
}
