package com.transfer.flash.server.tenancy

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A standalone hub's [MasterHooks.None]: never listed, every change refused by name (§7.8). */
class MasterHooksNoneTest {
    @Test
    fun aStandaloneHubIsNeverListedAndRefusesListingChanges() = runBlocking<Unit> {
        val none = MasterHooks.None
        assertNull(none.orgId)
        assertFalse(none.listingState().visible)
        val refused = assertFailsWith<NotATenantException> { none.setListedByOrg(true) }
        assertEquals("This hub does not run under a master.", refused.message)
        assertFailsWith<NotATenantException> { none.setDescription("hello") }
    }

    @Test
    fun anEntryIsVisibleOnlyWhenAllThreeConditionsHold() {
        for (mask in 0 until 8) {
            val state = ListingState(mask and 1 != 0, mask and 2 != 0, mask and 4 != 0)
            assertEquals(mask == 7, state.visible, "mask $mask")
        }
        assertTrue(ListingState(allowedByMaster = true, listedByOrg = true, active = true).visible)
    }
}
