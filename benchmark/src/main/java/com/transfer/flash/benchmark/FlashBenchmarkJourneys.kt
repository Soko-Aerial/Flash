package com.transfer.flash.benchmark

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until

/**
 * Shared, assertion-backed UI journeys for [BaselineProfileGenerator] and [StartupBenchmark]
 * (OPT-O01-03 / OP-05).
 *
 * Targets shell tabs by their semantic content description (`"<Label> tab"` / `"<Label> tab, N unread"`),
 * matching both `FlashBottomNav` (phones) and `FlashNavigationRail` (tablets/foldables) without
 * colliding with screen header text. Adapts to both unenrolled (`Chats`, `Transfers`, `Nearby`,
 * `Settings`) and Hub-enrolled (`Chats`, `Hub`, `Nearby`, `Settings`) tab sets.
 */
internal object FlashBenchmarkJourneys {
    const val PACKAGE_NAME = "com.transfer.flash"
    const val ARG_CONVERSATION_TITLE = "flash.benchmark.conversationTitle"

    private const val SHELL_READY_TIMEOUT_MS = 10_000L
    private const val TAB_SWITCH_TIMEOUT_MS = 3_000L
    private const val CONVERSATION_OPEN_TIMEOUT_MS = 5_000L

    /**
     * Waits for Flash's process and shell navigation chrome (`Chats tab`) to finish startup and
     * dismiss the launch splash overlay. Fails loudly instead of silently skipping.
     */
    fun MacrobenchmarkScope.waitForShellReady() {
        check(device.wait(Until.hasObject(By.pkg(PACKAGE_NAME).depth(0)), SHELL_READY_TIMEOUT_MS)) {
            "Flash package $PACKAGE_NAME did not enter foreground within ${SHELL_READY_TIMEOUT_MS}ms"
        }
        check(device.wait(Until.hasObject(By.descStartsWith("Chats tab")), SHELL_READY_TIMEOUT_MS)) {
            "Flash shell navigation (Chats tab) did not appear within ${SHELL_READY_TIMEOUT_MS}ms"
        }
        check(device.wait(Until.gone(By.res("flash_launch_overlay")), SHELL_READY_TIMEOUT_MS)) {
            "Flash launch overlay still blocks the shell after ${SHELL_READY_TIMEOUT_MS}ms"
        }
        device.waitForIdle()
    }

    /**
     * Resolves the current 2nd top-level shell tab (`"Hub"` when enrolled, `"Transfers"` otherwise)
     * and visits every shell tab in order, asserting each tab exists and becomes selected.
     *
     * With [scroll] enabled, scrolls down and back up on each scrollable tab so `rememberAutoNavVisible` restores the
     * floating bottom bar before the next tab tap, and asserts `Settings` exposes a scrollable list.
     */
    fun MacrobenchmarkScope.navigateAllTabs(scroll: Boolean = true) {
        val secondTab = when {
            device.hasObject(By.descStartsWith("Hub tab")) -> "Hub"
            device.hasObject(By.descStartsWith("Transfers tab")) -> "Transfers"
            else -> error("Expected either 'Hub tab' (enrolled) or 'Transfers tab' (unenrolled) in Flash shell")
        }

        val tabs = listOf(secondTab, "Nearby", "Settings", "Chats")
        for (tabLabel in tabs) {
            selectTabAndAssert(tabLabel)
            if (scroll) scrollIfPresent(requireScrollable = tabLabel == "Settings", tabLabel = tabLabel)
        }
    }

    /**
     * Optional seeded conversation journey (OP-05): when instrumentation argument
     * `flash.benchmark.conversationTitle` is supplied (for example via
     * `-Pandroid.testInstrumentationRunnerArguments.flash.benchmark.conversationTitle=Alex`),
     * asserts that the matching conversation opens from Chats, scrolls real message rows, and
     * returns to the Chats tab.
     */
    fun MacrobenchmarkScope.openAndScrollSeededConversationIfConfigured() {
        val conversationTitle = seededConversationTitle() ?: return
        selectTabAndAssert("Chats")
        openAndScrollSeededConversation(conversationTitle)
    }

    fun seededConversationTitle(): String? = InstrumentationRegistry.getArguments()
        .getString(ARG_CONVERSATION_TITLE)
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

    fun MacrobenchmarkScope.openAndScrollSeededConversation(conversationTitle: String) {
        val row = device.wait(Until.findObject(By.text(conversationTitle)), CONVERSATION_OPEN_TIMEOUT_MS)
        checkNotNull(row) {
            "Seeded conversation '$conversationTitle' was not found on the Chats tab"
        }
        row.click()
        check(device.wait(Until.hasObject(By.desc("View conversation info")), CONVERSATION_OPEN_TIMEOUT_MS)) {
            "Conversation '$conversationTitle' did not open (header 'View conversation info' not visible)"
        }
        device.waitForIdle()

        val messageList = device.findObject(By.scrollable(true))
        checkNotNull(messageList) {
            "Expected scrollable message list inside seeded conversation '$conversationTitle'"
        }
        messageList.setGestureMargin(device.displayWidth / 5)
        messageList.fling(Direction.UP)
        device.waitForIdle()
        messageList.fling(Direction.DOWN)
        device.waitForIdle()

        device.pressBack()
        check(device.wait(Until.hasObject(By.descStartsWith("Chats tab")), TAB_SWITCH_TIMEOUT_MS)) {
            "Failed to return to Chats tab from seeded conversation '$conversationTitle'"
        }
        device.waitForIdle()
    }

    /**
     * ADR-403 / Phase 4 (`BLUR-02`): opens the seeded conversation and scrolls up and down for
     * [durationMs] (default 20 s) so Macrobenchmark captures sustained scroll frame timings with
     * live backdrop blur active.
     */
    fun MacrobenchmarkScope.scrollSeededConversationForDuration(
        conversationTitle: String,
        durationMs: Long = 20_000L,
    ) {
        val row = device.wait(Until.findObject(By.text(conversationTitle)), CONVERSATION_OPEN_TIMEOUT_MS)
        checkNotNull(row) {
            "Seeded conversation '$conversationTitle' was not found on the Chats tab"
        }
        row.click()
        check(device.wait(Until.hasObject(By.desc("View conversation info")), CONVERSATION_OPEN_TIMEOUT_MS)) {
            "Conversation '$conversationTitle' did not open (header 'View conversation info' not visible)"
        }
        device.waitForIdle()

        val messageList = device.findObject(By.scrollable(true))
        checkNotNull(messageList) {
            "Expected scrollable message list inside seeded conversation '$conversationTitle'"
        }
        messageList.setGestureMargin(device.displayWidth / 5)

        val deadlineNs = System.nanoTime() + durationMs * 1_000_000L
        var scrollUp = true
        while (System.nanoTime() < deadlineNs) {
            messageList.fling(if (scrollUp) Direction.UP else Direction.DOWN)
            device.waitForIdle(500L)
            scrollUp = !scrollUp
        }

        device.pressBack()
        check(device.wait(Until.hasObject(By.descStartsWith("Chats tab")), TAB_SWITCH_TIMEOUT_MS)) {
            "Failed to return to Chats tab from seeded conversation '$conversationTitle'"
        }
        device.waitForIdle()
    }

    /**
     * ADR-403 / Phase 4 (`BLUR-03`): opens the seeded conversation, settles, and remains idle for
     * [durationMs] (default 20 s) to confirm zero idle blur/record churn.
     */
    fun MacrobenchmarkScope.holdSeededConversationIdle(
        conversationTitle: String,
        durationMs: Long = 20_000L,
    ) {
        val row = device.wait(Until.findObject(By.text(conversationTitle)), CONVERSATION_OPEN_TIMEOUT_MS)
        checkNotNull(row) {
            "Seeded conversation '$conversationTitle' was not found on the Chats tab"
        }
        row.click()
        check(device.wait(Until.hasObject(By.desc("View conversation info")), CONVERSATION_OPEN_TIMEOUT_MS)) {
            "Conversation '$conversationTitle' did not open (header 'View conversation info' not visible)"
        }
        device.waitForIdle()

        val deadlineNs = System.nanoTime() + durationMs * 1_000_000L
        while (System.nanoTime() < deadlineNs) {
            val remainingMs = ((deadlineNs - System.nanoTime()) / 1_000_000L).coerceIn(100L, 1_000L)
            device.waitForIdle(remainingMs)
            Thread.sleep(minOf(250L, remainingMs))
        }

        device.pressBack()
        check(device.wait(Until.hasObject(By.descStartsWith("Chats tab")), TAB_SWITCH_TIMEOUT_MS)) {
            "Failed to return to Chats tab from seeded conversation '$conversationTitle'"
        }
        device.waitForIdle()
    }

    /**
     * Optional M1 overflow-menu open/close frame-timing journey (`PARITY-OVF-120HZ`): opens the
     * seeded conversation matching `flash.benchmark.conversationTitle` and cycles opening and
     * dismissing the top-right overflow menu (`Conversation menu`) [cycles] times.
     */
    fun MacrobenchmarkScope.cycleConversationOverflowMenuIfConfigured(cycles: Int = 20) {
        val conversationTitle = InstrumentationRegistry.getArguments()
            .getString(ARG_CONVERSATION_TITLE)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return

        selectTabAndAssert("Chats")
        val row = device.wait(Until.findObject(By.text(conversationTitle)), CONVERSATION_OPEN_TIMEOUT_MS)
        checkNotNull(row) {
            "Seeded conversation '$conversationTitle' was not found on the Chats tab"
        }
        row.click()
        check(device.wait(Until.hasObject(By.desc("View conversation info")), CONVERSATION_OPEN_TIMEOUT_MS)) {
            "Conversation '$conversationTitle' did not open"
        }
        device.waitForIdle()

        repeat(cycles) {
            val menuButton = device.wait(Until.findObject(By.desc("Conversation menu")), TAB_SWITCH_TIMEOUT_MS)
            checkNotNull(menuButton) { "Overflow menu button ('Conversation menu') not found" }
            menuButton.click()
            check(device.wait(Until.hasObject(By.text("Search in conversation")), TAB_SWITCH_TIMEOUT_MS)) {
                "Overflow menu did not open ('Search in conversation' missing)"
            }
            device.pressBack()
            device.wait(Until.gone(By.text("Search in conversation")), TAB_SWITCH_TIMEOUT_MS)
            device.waitForIdle()
        }

        device.pressBack()
        device.waitForIdle()
    }

    fun MacrobenchmarkScope.selectTabAndAssert(tabLabel: String) {
        val description = "$tabLabel tab"
        val tabSelector = By.descStartsWith(description)
        val tab = device.wait(Until.findObject(tabSelector), TAB_SWITCH_TIMEOUT_MS)
        checkNotNull(tab) {
            "Shell navigation tab '$tabLabel' not found (selector descStartsWith='$tabLabel tab')"
        }
        tab.click()
        // Compose can expose the tab's description as a child of the selected accessibility node.
        val selectedTab = By.descStartsWith(description).selected(true)
        val selectedParent = By.selected(true).hasChild(By.descStartsWith(description))
        val selectionVisible = Condition<UiDevice, Boolean> { target ->
            target.hasObject(selectedTab) || target.hasObject(selectedParent)
        }
        check(device.wait(selectionVisible, TAB_SWITCH_TIMEOUT_MS) == true) {
            "Shell navigation tab '$tabLabel' did not become selected after click"
        }
        device.waitForIdle()
    }

    private fun MacrobenchmarkScope.scrollIfPresent(
        requireScrollable: Boolean,
        tabLabel: String,
    ) {
        val scrollable = device.findObject(By.scrollable(true))
        if (scrollable == null) {
            check(!requireScrollable) {
                "Expected a scrollable container on '$tabLabel' tab"
            }
            return
        }
        scrollable.setGestureMargin(device.displayWidth / 5)
        scrollable.fling(Direction.DOWN)
        device.waitForIdle()
        // Re-query to avoid StaleObjectException after recomposition and return to top so
        // auto-hiding bottom navigation chrome is visible before the next tab tap.
        device.findObject(By.scrollable(true))?.let { refreshed ->
            refreshed.setGestureMargin(device.displayWidth / 5)
            refreshed.fling(Direction.UP)
            device.waitForIdle()
        }
    }
}
