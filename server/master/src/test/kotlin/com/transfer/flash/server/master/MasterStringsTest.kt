package com.transfer.flash.server.master

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every sentence the master sends is the plan's sentence (quality contract §5.10), read from the plan itself. */
class MasterStringsTest {
    private val plan = File("../../docs/plans/MASTER-MULTITENANT-PLAN.md").readText()

    /**
     * `| `id` | text |` rows of §10.5 and §10.5a. The master answers in §10.5a's words, and in §10.5's where it speaks for an
     * organisation's console (the `/console` page, an address that is taken or malformed).
     */
    private val table: Map<String, String> by lazy {
        val section = plan.substringAfter("### 10.5 Console strings (exact)").substringBefore("### 10.6 ")
        Regex("""^\| `([a-z_]+)` \| (.+) \|$""", RegexOption.MULTILINE).findAll(section)
            .associate { it.groupValues[1] to it.groupValues[2] }
    }

    @Test
    fun theTableWasFound() {
        assertTrue(table.size >= 60, "found ${table.size} rows")
    }

    @Test
    fun everyServerSentenceIsThePlansSentence() {
        for ((id, text) in MasterStrings.BY_ID) {
            assertEquals(table[id], text, "string $id")
        }
    }

    @Test
    fun placeholdersAreFilledByName() {
        assertEquals("Too many tries. Try again in 15 minutes.", MasterStrings.fill(MasterStrings.LOGIN_LOCKED, "minutes" to 15))
        assertEquals("Acme already has 12 devices.", MasterStrings.fill(MasterStrings.MAX_DEVICES_LOW, "org" to "Acme", "n" to 12))
    }
}
