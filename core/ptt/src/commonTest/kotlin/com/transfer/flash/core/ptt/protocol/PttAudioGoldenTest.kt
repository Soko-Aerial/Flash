package com.transfer.flash.core.ptt.protocol

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** The exact bytes of a packet of speech (docs/protocol.md, push-to-talk). All numbers are written lowest byte first. */
class PttAudioGoldenTest {

    @Test
    fun `a packet of speech is written exactly like this and read back the same`() {
        val frame = PttAudioFrame("s1", 0x01020304L, 0x0102030405060708L, byteArrayOf(1, 2, 3, 4))
        val bytes = byteArrayOf(
            0x50, 0x54, 0x54, 0x31, // PTT1
            1, // version
            2, 0, 0x73, 0x31, // length and session id
            4, 3, 2, 1, // number of the packet
            8, 7, 6, 5, 4, 3, 2, 1, // time it was recorded
            1, 2, 3, 4, // sound
        )
        assertContentEquals(bytes, PttAudioFrame.encode(frame))
        assertEquals(frame, PttAudioFrame.decode(bytes))
    }
}
