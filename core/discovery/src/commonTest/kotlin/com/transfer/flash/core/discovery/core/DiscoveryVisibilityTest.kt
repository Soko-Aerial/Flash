package com.transfer.flash.core.discovery.core

import kotlin.test.Test
import kotlin.test.assertEquals

/** ERROR-1169: hiding a device must not lose how hard its owner wanted it to search. */
class DiscoveryVisibilityTest {

    @Test
    fun hidingAndShowingReturnsToTheSearchThatWasChosen() {
        for (chosen in FlashDiscoveryMode.entries - FlashDiscoveryMode.GHOST) {
            var remembered = DiscoveryVisibility.remember(chosen, previous = FlashDiscoveryMode.STANDARD)
            val hidden = DiscoveryVisibility.modeFor(visible = false, remembered = remembered)
            assertEquals(FlashDiscoveryMode.GHOST, hidden)
            remembered = DiscoveryVisibility.remember(hidden, previous = remembered)
            assertEquals(chosen, DiscoveryVisibility.modeFor(visible = true, remembered = remembered))
        }
    }

    @Test
    fun anInstallFromBeforeTheChoiceWasKeptUsesItsCurrentModeAndHiddenOnesUseTheNormalSearch() {
        assertEquals(FlashDiscoveryMode.BOOST, DiscoveryVisibility.restore(stored = null, current = FlashDiscoveryMode.BOOST))
        assertEquals(FlashDiscoveryMode.STANDARD, DiscoveryVisibility.restore(stored = null, current = FlashDiscoveryMode.GHOST))
    }

    @Test
    fun theCurrentModeWinsOverAnOlderStoredOne() {
        // An older version changed the mode after a newer one had stored its choice.
        assertEquals(
            FlashDiscoveryMode.STANDARD,
            DiscoveryVisibility.restore(stored = FlashDiscoveryMode.ECO, current = FlashDiscoveryMode.STANDARD),
        )
        assertEquals(
            FlashDiscoveryMode.ECO,
            DiscoveryVisibility.restore(stored = FlashDiscoveryMode.ECO, current = FlashDiscoveryMode.GHOST),
        )
    }

    @Test
    fun visibleNeverMeansHidden() {
        assertEquals(
            FlashDiscoveryMode.STANDARD,
            DiscoveryVisibility.modeFor(visible = true, remembered = FlashDiscoveryMode.GHOST),
        )
    }
}
