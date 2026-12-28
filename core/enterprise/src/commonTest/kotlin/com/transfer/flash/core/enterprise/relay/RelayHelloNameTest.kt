package com.transfer.flash.core.enterprise.relay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** SCH-04 (review 2026-12-17): the HELLO name keeps the hubs' UTF-16 bound without splitting a surrogate pair. */
class RelayHelloNameTest {
    @Test
    fun theCutNeverLeavesALoneHighSurrogate() {
        val name = "a" + "😀".repeat(70) // 141 UTF-16 units
        val cut = takeUtf16Whole(name, 128)
        assertEquals(127, cut.length, "the pair that would straddle the bound is left out")
        assertTrue(!cut.last().isHighSurrogate())
        assertEquals("Sam", takeUtf16Whole("Sam", 128))
        assertEquals(128, takeUtf16Whole("😀".repeat(70), 128).length, "an even cut keeps whole pairs")
    }
}
