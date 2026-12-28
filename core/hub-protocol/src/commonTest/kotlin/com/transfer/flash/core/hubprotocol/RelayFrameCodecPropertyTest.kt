package com.transfer.flash.core.hubprotocol

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.hubprotocol.relay.RelayFrame
import com.transfer.flash.core.hubprotocol.relay.RelayFrameCodec
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.of
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Properties of the relay codec over generated text. A failure prints the seed and the smallest failing input it could
 * find; the seed is fixed, so a run is repeatable.
 */
@OptIn(FlashInternalApi::class)
class RelayFrameCodecPropertyTest {

    /** Whole characters of 1, 2, 3 and 4 UTF-8 bytes, and the ones JSON must escape. */
    private val texts: Arb<String> = Arb.list(
        Arb.element("a", "Z", " ", "\"", "\\", "\n", "\u0000", "\u007F", "é", "ß", "€", "中", "\u2028", "😀", "👩", "\u200D"),
        0..400,
    ).map { it.joinToString("") }

    private val ids: Arb<String> = Arb.string(1..HubContract.MAX_ID_LENGTH, Codepoint.of(('a'..'z') + ('0'..'9') + '-'))

    private fun Codepoint.Companion.of(chars: List<Char>): Arb<Codepoint> = Arb.of(chars.map { Codepoint(it.code) })

    private fun bytes(text: String): Int = text.encodeToByteArray().size

    @Test
    fun aMessageOfAnyTextArrivesUnchanged() = runTest {
        checkAll(PropTestConfig(seed = SEED), ids, ids, texts, Arb.long(1L..Long.MAX_VALUE)) { to, id, payload, sentAt ->
            val sent = RelayFrame.Send(to, id, "MSG_TEXT", sentAt, payload)
            assertEquals<RelayFrame?>(sent, RelayFrameCodec.decode(RelayFrameCodec.encode(sent)))
        }
    }

    @Test
    fun piecesFitTheBudgetKeepWholeCharactersAndJoinToTheOriginal() = runTest {
        checkAll(PropTestConfig(seed = SEED), texts, Arb.int(4..64)) { payload, budget ->
            val pieces = RelayFrameCodec.chunkPayload(payload, budget)
            assertEquals(payload, pieces.joinToString(""))
            for (piece in pieces) {
                assertTrue(bytes(piece) <= budget, "a piece of ${bytes(piece)} bytes exceeds $budget")
                // A piece cut inside a character does not survive being sent as UTF-8.
                assertEquals(piece, piece.encodeToByteArray().decodeToString())
            }
        }
    }

    private companion object {
        const val SEED = 20261228L
    }
}
