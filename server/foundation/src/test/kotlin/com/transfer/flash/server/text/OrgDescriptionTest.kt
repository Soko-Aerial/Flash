package com.transfer.flash.server.text

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OrgDescriptionTest {
    @Test
    fun lineBreaksTabsAndRunsOfSpaceFoldToOneSpaceAndTheEndsAreTrimmed() {
        assertEquals("Builders of things. Since 1990.", OrgDescription.clean("  Builders\tof   things.\r\n\nSince 1990.  "))
        assertEquals("", OrgDescription.clean(" \n\t "))
    }

    @Test
    fun bidiControlsZeroWidthAndOtherControlsAreRemoved() {
        assertEquals("abc def", OrgDescription.clean("a‮b⁦c​ \u0007def﻿‏"))
    }

    @Test
    fun textIsNfcAndTheLimitCountsCodePointsAfterCleaning() {
        assertEquals("é", OrgDescription.clean("é"))
        assertEquals(280, OrgDescription.clean("😀".repeat(280))!!.codePointCount(0, 560))
        assertNull(OrgDescription.clean("😀".repeat(281)))
        assertEquals("x".repeat(280), OrgDescription.clean("  " + "x".repeat(280) + "​​  "))
    }

    @Test
    fun cleaningIsIdempotent() {
        val samples = listOf("  a \n b ", "a‮b", "é x", "😀 😀", "x".repeat(280))
        samples.forEach { val once = OrgDescription.clean(it)!!; assertEquals(once, OrgDescription.clean(once)) }
    }

    @Test
    fun anUnpairedSurrogateIsDropped() {
        assertEquals("ab", OrgDescription.clean("a\uD83Db"))
    }
}
