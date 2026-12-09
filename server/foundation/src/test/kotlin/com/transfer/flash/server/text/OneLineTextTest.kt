package com.transfer.flash.server.text

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The limit is the caller's and counts code points after cleaning (the cleaning itself is pinned by OrgDescriptionTest). */
class OneLineTextTest {
    @Test
    fun theLimitIsInclusiveAndCountsCodePointsAfterCleaning() {
        assertEquals("x".repeat(200), OneLineText.clean("x".repeat(200), 200))
        assertNull(OneLineText.clean("x".repeat(201), 200))
        assertEquals("😀".repeat(200), OneLineText.clean("😀".repeat(200), 200))
        assertEquals("a b", OneLineText.clean("  a \n​ b  " + " ".repeat(500), 3), "trimmed spaces and dropped marks do not count")
        assertEquals("", OneLineText.clean("\n\t", 0))
        assertNull(OneLineText.clean("a", 0))
    }
}
