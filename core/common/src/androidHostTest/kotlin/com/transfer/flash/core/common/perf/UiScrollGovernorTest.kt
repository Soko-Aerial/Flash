package com.transfer.flash.core.common.perf

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiScrollGovernorTest {

    @After
    fun tearDown() {
        UiScrollGovernor.onScrollChanged(false)
        UiScrollGovernor.onTransitionChanged(false)
    }

    @Test
    fun scroll_and_transition_independently_drive_isBusy() {
        UiScrollGovernor.onScrollChanged(false)
        UiScrollGovernor.onTransitionChanged(false)
        assertFalse(UiScrollGovernor.isScrolling.value)
        assertFalse(UiScrollGovernor.isTransitioning.value)
        assertFalse(UiScrollGovernor.isBusy.value)

        UiScrollGovernor.onTransitionChanged(true)
        assertFalse(UiScrollGovernor.isScrolling.value)
        assertTrue(UiScrollGovernor.isTransitioning.value)
        assertTrue(UiScrollGovernor.isBusy.value)

        UiScrollGovernor.onScrollChanged(true)
        assertTrue(UiScrollGovernor.isScrolling.value)
        assertTrue(UiScrollGovernor.isTransitioning.value)
        assertTrue(UiScrollGovernor.isBusy.value)

        UiScrollGovernor.onTransitionChanged(false)
        assertTrue(UiScrollGovernor.isScrolling.value)
        assertFalse(UiScrollGovernor.isTransitioning.value)
        assertTrue(UiScrollGovernor.isBusy.value)

        UiScrollGovernor.onScrollChanged(false)
        assertFalse(UiScrollGovernor.isScrolling.value)
        assertFalse(UiScrollGovernor.isTransitioning.value)
        assertFalse(UiScrollGovernor.isBusy.value)
    }
}
