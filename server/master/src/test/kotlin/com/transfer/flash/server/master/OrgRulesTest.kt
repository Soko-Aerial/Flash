package com.transfer.flash.server.master

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The organisation form's rules (MASTER-MULTITENANT-PLAN §2 and §7.5). */
class OrgRulesTest {
    private fun refused(r: OrgRules.Result<*>): String = (r as OrgRules.Result.Refused).message

    @Test
    fun aSlugIs3To32LowercaseCharactersWithInnerHyphens() {
        for (ok in listOf("abc", "a-b", "acme-2026", "a".repeat(32), "0rg", "x9z")) {
            assertEquals(OrgRules.Result.Ok(ok), OrgRules.slug(ok), ok)
        }
        assertEquals(OrgRules.Result.Ok("acme"), OrgRules.slug("  acme "), "surrounding spaces are trimmed")
        for (bad in listOf("", "ab", "a".repeat(33), "-acme", "acme-", "Acme", "ac_me", "ac me", "acmé", "ac/me", "ac.me", "../x")) {
            assertEquals(MasterStrings.SLUG_FORMAT, refused(OrgRules.slug(bad)), bad)
        }
    }

    @Test
    fun everyReservedTopLevelNameIsRefused() {
        assertEquals(15, OrgRules.RESERVED_SLUGS.size)
        for (name in OrgRules.RESERVED_SLUGS.filter { OrgRules.SLUG.matches(it) }) {
            assertEquals(MasterStrings.SLUG_RESERVED, refused(OrgRules.slug(name)), name)
        }
        assertTrue(OrgRules.RESERVED_SLUGS.containsAll(listOf("flash-relay", "enroll-assets", "o", "console")))
    }

    @Test
    fun aNameIsCleanedAndAtMost64CodePoints() {
        assertEquals(OrgRules.Result.Ok("Acme Works"), OrgRules.displayName("  Acme ‮ Works  "))
        assertEquals(OrgRules.Result.Ok("😀".repeat(64)), OrgRules.displayName("😀".repeat(64)), "64 emoji are 128 UTF-16 units but 64 code points")
        assertEquals(MasterStrings.NAME_TOO_LONG, refused(OrgRules.displayName("a".repeat(65))))
        assertEquals(MasterStrings.NAME_REQUIRED, refused(OrgRules.displayName("")))
        assertEquals(MasterStrings.NAME_REQUIRED, refused(OrgRules.displayName(" ​\u0007 ")))
    }

    @Test
    fun theDeviceLimitIs1To100000() {
        assertEquals(OrgRules.Result.Ok(1), OrgRules.maxDevices(1))
        assertEquals(OrgRules.Result.Ok(100_000), OrgRules.maxDevices(100_000))
        for (bad in listOf(0L, -1L, 100_001L, Long.MAX_VALUE)) assertEquals(MasterStrings.MAX_DEVICES_RANGE, refused(OrgRules.maxDevices(bad)))
    }

    @Test
    fun everyOrganisationGetsTwoLoopbackPortsThatNeverCollide() {
        assertEquals(20_002, OrgRules.publicPort(1))
        assertEquals(20_003, OrgRules.adminPort(1))
        assertEquals(65_535, OrgRules.adminPort(OrgRules.MAX_ORG_ID))
        val ports = (1L..OrgRules.MAX_ORG_ID).flatMap { listOf(OrgRules.publicPort(it), OrgRules.adminPort(it)) }
        assertEquals(ports.size, ports.toSet().size)
        assertTrue(ports.all { it in 20_002..65_535 })
        assertEquals("flash_org_42", OrgRules.databaseName(42))
    }
}
