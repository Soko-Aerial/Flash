package com.transfer.flash.ui.orgs

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The app's onboarding sentences are the plan's §11.4 table, row for row (MASTER-MULTITENANT-PLAN M7 decision 8). */
class FlashOrgJoinCopyTest {

    private fun planTable(): Map<String, String> {
        val plan = File("../../docs/plans/MASTER-MULTITENANT-PLAN.md").readText().replace("\r\n", "\n")
        val start = plan.indexOf("### 11.4 App strings (exact)")
        val end = plan.indexOf("**Exit:**", start)
        assertTrue(start >= 0 && end > start, "the plan's §11.4 table was not found")
        val row = Regex("^\\| `([a-z_]+)` \\| (.+) \\|$", RegexOption.MULTILINE)
        return row.findAll(plan.substring(start, end)).associate { it.groupValues[1] to it.groupValues[2] }
    }

    @Test
    fun everySentenceIsThePlansAndNoneIsMissing() {
        val table = planTable()
        assertTrue(table.size >= 33, "the table has at least the 33 rows of the plan")
        assertEquals(table.keys, FlashOrgJoinCopy.BY_ID.keys)
        for ((id, text) in table) assertEquals(text, FlashOrgJoinCopy.BY_ID[id], id)
    }

    @Test
    fun placeholdersAreFilledAndNoneIsLeftBehind() {
        assertEquals("You're in Acme", FlashOrgJoinCopy.withOrg(FlashOrgJoinCopy.OJR_ACCEPTED, "Acme"))
        assertEquals("No organisations match \"zz\".", FlashOrgJoinCopy.empty("zz"))
        assertEquals("You're in Beta. To join another organisation, leave Beta first.", FlashOrgJoinCopy.alreadyInOrg("Beta"))
        assertEquals("Leave Beta", FlashOrgJoinCopy.leave("Beta"))
        assertEquals("Reason: Not staff", FlashOrgJoinCopy.rejectedReason("Not staff"))
        assertEquals("Sent 5 minutes ago", FlashOrgJoinCopy.sentAgo("5 minutes ago"))
        assertEquals("12/200", FlashOrgJoinCopy.noteCounter(12))
        assertEquals("12 of 200 characters", FlashOrgJoinCopy.noteCounterSpoken(12))
        assertEquals("Acme, Payments", FlashOrgJoinCopy.rowSpoken("Acme", "Payments"))
        assertEquals("Acme", FlashOrgJoinCopy.rowSpoken("Acme", " "))
        assertEquals("{org} is {org}", FlashOrgJoinCopy.fill("{org} is {org}"), "no values, nothing replaced")
        assertEquals("\$5 for {org}", FlashOrgJoinCopy.fill("{x} for {org}", "x" to "\$5"), "a value is inserted as text")
    }
}
