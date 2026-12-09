package com.transfer.flash.server.http

import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KeysetCursorTest {
    private fun b64(s: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())

    @Test
    fun aKeyWithPipesColonsAndUnicodeRoundTrips() {
        for (key in listOf("", "acme", "alice | engineering", "1:2|3", "ünïcödé 😀", "|||")) {
            assertEquals(KeysetCursor.Position(key, "dev-1"), KeysetCursor.decode(KeysetCursor.encode(key, "dev-1")))
        }
    }

    @Test
    fun theBytesAreTheFrameThePeopleCursorHasAlwaysWritten() {
        assertEquals(b64("v1|19:alice | engineering|dev-1"), KeysetCursor.encode("alice | engineering", "dev-1"))
    }

    @Test
    fun anUnframedCursorFromAnOlderHubIsStillRead() {
        assertEquals(KeysetCursor.Position("alice", "dev-1"), KeysetCursor.decode(b64("v1|alice|dev-1")))
    }

    @Test
    fun malformedCursorsAreNull() {
        val bad = listOf(
            null, "", "   ", "!!!not-base64", b64("v2|5:alice|dev-1"), b64("v1|9:alice|dev-1"), b64("v1|5:alice-dev-1"),
            b64("v1|5:alice|"), b64("v1|5:alice|" + "d".repeat(129)), b64("v1|alice"),
        )
        bad.forEach { assertNull(KeysetCursor.decode(it), it.toString()) }
    }
}
