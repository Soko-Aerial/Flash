package com.transfer.flash.server.directory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The lookup limits are one instance per hub (M3, MASTER-MULTITENANT-PLAN §7.6 and M0 Part D): two hubs in one JVM under a
 * master never use up or reset each other's limits. Before M3 the map was one file-level object for the whole JVM.
 */
class LookupMissLimitersTest {
    private var now = 1_000_000L
    private fun limiters(maxEntries: Int = LookupMissLimiters.MAX_LOOKUP_LIMITERS) =
        LookupMissLimiters(maxEntries) { DirectoryPrivacy.LookupMissLimiter(clock = { now }) }

    @Test
    fun oneHubsMissesDoNotUseUpAnotherHubsLimit() {
        val acme = limiters()
        val beta = limiters()
        // The same device id in two organisations (ids are per hub, so they can collide).
        repeat(10) { assertTrue(acme.forDevice("dev-1").check("dev-1", isMiss = true)) }
        assertFalse(acme.forDevice("dev-1").check("dev-1", isMiss = true), "the 11th miss in a minute is refused")
        assertTrue(beta.forDevice("dev-1").check("dev-1", isMiss = true), "the other hub is untouched")
    }

    @Test
    fun theSizeCapEvictsOnlyItsOwnHubsLeastRecentDevice() {
        val acme = limiters(maxEntries = 3)
        val beta = limiters(maxEntries = 3)
        val betaLimiter = beta.forDevice("kept")
        repeat(3) { acme.forDevice("dev-$it") }
        assertEquals(3, acme.size)
        val busy = acme.forDevice("dev-0") // used again, so dev-1 is now the least recent
        acme.forDevice("dev-3")
        assertEquals(3, acme.size, "SRV-07: the cap evicts one device, it does not reset the map")
        assertSame(busy, acme.forDevice("dev-0"), "a device in use keeps its budget")
        assertSame(betaLimiter, beta.forDevice("kept"), "the other hub's limiter survives")
    }

    @Test
    fun aDeviceKeepsItsLimiterUntilTheCap() {
        val acme = limiters()
        assertSame(acme.forDevice("a"), acme.forDevice("a"))
        assertNotSame(acme.forDevice("a"), acme.forDevice("b"))
    }
}
