package com.transfer.flash.server.text

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ConsoleEmailTest {
    @Test
    fun aValidAddressIsTrimmedAndLowerCased() {
        assertEquals("ada@example.com", ConsoleEmail.normalize("  Ada@Example.COM "))
        assertEquals("a.b+tag@mail.example.co.uk", ConsoleEmail.normalize("a.b+tag@mail.example.co.uk"))
    }

    @Test
    fun everyRuleOfThePlanRefuses() {
        val refused = listOf(
            "", "   ", "no-at.example.com", "@example.com", "two@@example.com", "a@b@example.com", "ada@localhost",
            "ada@.example.com", "ada@example.com.", "ada@example..com", "ad a@example.com", "ada@exa\tmple.com",
            "ada\u0000@example.com", "ada​@example.com", "ada@ex‮ample.com",
        )
        for (raw in refused) assertNull(ConsoleEmail.normalize(raw), "should refuse '$raw'")
    }

    @Test
    fun theLengthLimitIs254() {
        val domain = "@example.com"
        val longest = "a".repeat(ConsoleEmail.MAX_CHARS - domain.length) + domain
        assertEquals(longest, ConsoleEmail.normalize(longest))
        assertNull(ConsoleEmail.normalize("a$longest"))
    }

    @Test
    fun maskKeepsOnlyTheFirstLetterAndTheDomain() {
        assertEquals("j***@example.com", ConsoleEmail.mask("Jane.Doe@Example.com"))
        assertEquals("***", ConsoleEmail.mask("not an address"))
    }
}
