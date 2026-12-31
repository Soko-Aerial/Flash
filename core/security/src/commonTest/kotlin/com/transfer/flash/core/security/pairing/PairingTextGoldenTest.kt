@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.security.pairing

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The exact text of every `FLASH_PAIR` line (docs/protocol.md, pairing). A device that was installed months ago must still
 * be able to pair, so a changed letter here is a break. A deliberate change needs a new pairing version and an ADR.
 */
class PairingTextGoldenTest {

    private val key = ByteArray(32) { it.toByte() }
    private val keyText = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8%3D"
    private val nonce = ByteArray(PairingV2.NONCE_BYTES) { 1 }
    private val nonceText = nonceBase64()

    private fun nonceBase64(): String = com.transfer.flash.core.common.protocol.Base64.encode(nonce).replace("=", "%3D")

    @Test
    fun aGreetingIsWrittenExactlyLikeThis() {
        assertEquals("FLASH_PAIR t=hello fp=ab12 v=2", PairingWireCodec.encodeHello("ab12"))
        assertEquals("FLASH_PAIR t=hello fp=ab12 v=2 hrq=1", PairingWireCodec.encodeHello("ab12", request = true))
        assertEquals(PairingWireCodec.Inbound.Hello("ab12", request = true, protocolVersion = 2), PairingWireCodec.decode("FLASH_PAIR t=hello fp=ab12 v=2 hrq=1"))
    }

    @Test
    fun everyPairingLineIsWrittenExactlyLikeThisAndReadBackTheSame() {
        val lines = listOf(
            FlashPairingFrame.PairRequest("r1", "dev-a", "Ama = 1", "Pixel 9", "ab12", key, 5L, protocolVersion = 2, commitHex = "cd34") to
                "FLASH_PAIR t=req rid=r1 did=dev-a name=Ama%20%3D%201 model=Pixel%209 fp=ab12 epk=$keyText ts=5 v=2 cm=cd34",
            FlashPairingFrame.PairNonce("r1", "ab12", key, nonce) to "FLASH_PAIR t=nonce rid=r1 fp=ab12 epk=$keyText n=$nonceText",
            FlashPairingFrame.PairReveal("r1", nonce) to "FLASH_PAIR t=reveal rid=r1 n=$nonceText",
            FlashPairingFrame.PairAccept("r1") to "FLASH_PAIR t=acc rid=r1",
            FlashPairingFrame.PairConfirm("r1", "ef56") to "FLASH_PAIR t=con rid=r1 ch=ef56",
            FlashPairingFrame.Paired("r1", "ab12", key) to "FLASH_PAIR t=paired rid=r1 fp=ab12 epk=$keyText",
            FlashPairingFrame.PairRevoke("") to "FLASH_PAIR t=revoke",
        )
        for ((frame, line) in lines) {
            assertEquals(line, PairingWireCodec.encode(frame))
            val back = PairingWireCodec.decode(line) as PairingWireCodec.Inbound.Frame
            assertEquals(line, PairingWireCodec.encode(back.frame))
        }
    }
}
