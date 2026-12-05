package com.transfer.flash.desktop

import com.transfer.flash.ui.navigation.FlashBackStackState
import com.transfer.flash.ui.navigation.FlashDestination
import com.transfer.flash.ui.navigation.FlashScreenTransition
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DesktopRetainedTabsTest {

    @Test
    fun `updateRetainedDesktopTabs keeps visited tabs warm, excludes Conversation, and evicts Hub on unenrol`() {
        val initial = updateRetainedDesktopTabs(emptySet(), FlashDestination.ChatList, hubEnrolled = true)
        assertEquals(setOf(FlashDestination.ChatList), initial)

        val withHub = updateRetainedDesktopTabs(initial, FlashDestination.Hub, hubEnrolled = true)
        assertEquals(setOf(FlashDestination.ChatList, FlashDestination.Hub), withHub)

        val withNearby = updateRetainedDesktopTabs(withHub, FlashDestination.NearbyDevices, hubEnrolled = true)
        assertEquals(
            setOf(FlashDestination.ChatList, FlashDestination.Hub, FlashDestination.NearbyDevices),
            withNearby,
        )

        // Revisiting an already-retained tab returns the exact same set instance.
        assertSame(withNearby, updateRetainedDesktopTabs(withNearby, FlashDestination.ChatList, hubEnrolled = true))

        // Conversation is never retained across arbitrary peers as a root tab.
        val withConv = updateRetainedDesktopTabs(withNearby, FlashDestination.Conversation, hubEnrolled = true)
        assertSame(withNearby, withConv)
        assertFalse(FlashDestination.Conversation in withConv)

        // Unenrolling evicts Hub cleanly so org UI state is not kept mounted.
        val unenrolled = updateRetainedDesktopTabs(withNearby, FlashDestination.ChatList, hubEnrolled = false)
        assertEquals(setOf(FlashDestination.ChatList, FlashDestination.NearbyDevices), unenrolled)
        assertFalse(FlashDestination.Hub in unenrolled)
    }

    @Test
    fun `desktopSlotSaveKey separates tab roots from per-conversation keys`() {
        assertEquals("ChatList", desktopSlotSaveKey(FlashBackStackState(FlashDestination.ChatList)))
        assertEquals("Hub", desktopSlotSaveKey(FlashBackStackState(FlashDestination.Hub)))
        assertEquals(
            "Conversation:peer-1",
            desktopSlotSaveKey(FlashBackStackState(FlashDestination.Conversation, conversationId = "peer-1")),
        )
        assertEquals(
            "Conversation:peer-2",
            desktopSlotSaveKey(FlashBackStackState(FlashDestination.Conversation, conversationId = "peer-2")),
        )
    }

    @Test
    fun `resolveDesktopPaneTransition respects reduceMotion and selects lightweight durations`() {
        val chatList = FlashBackStackState(FlashDestination.ChatList)
        val nearby = FlashBackStackState(FlashDestination.NearbyDevices)
        val conv = FlashBackStackState(FlashDestination.Conversation, conversationId = "peer-1")
        val convJump = FlashBackStackState(FlashDestination.Conversation, conversationId = "peer-1", targetMessageId = "m-5")

        assertEquals(
            FlashScreenTransition.None,
            resolveDesktopPaneTransition(chatList, nearby, hubEnrolled = false, reduceMotion = true),
        )
        assertEquals(0, desktopTransitionDurationMillis(FlashScreenTransition.TabForward, reduceMotion = true))
        assertEquals(0, desktopTransitionDurationMillis(FlashScreenTransition.Push, reduceMotion = true))

        assertEquals(
            FlashScreenTransition.TabForward,
            resolveDesktopPaneTransition(chatList, nearby, hubEnrolled = false, reduceMotion = false),
        )
        assertEquals(150, desktopTransitionDurationMillis(FlashScreenTransition.TabForward, reduceMotion = false))
        assertEquals(0.06f, desktopTransitionSlideFraction(FlashScreenTransition.TabForward))

        assertEquals(
            FlashScreenTransition.Push,
            resolveDesktopPaneTransition(chatList, conv, hubEnrolled = false, reduceMotion = false),
        )
        assertEquals(180, desktopTransitionDurationMillis(FlashScreenTransition.Push, reduceMotion = false))
        assertEquals(0.18f, desktopTransitionSlideFraction(FlashScreenTransition.Push))

        assertEquals(
            FlashScreenTransition.None,
            resolveDesktopPaneTransition(conv, convJump, hubEnrolled = false, reduceMotion = false),
        )
    }

    @Test
    fun `computeDesktopTransitionLayer settles cleanly and respects RTL and z-order`() {
        val settled = computeDesktopTransitionLayer(
            transition = FlashScreenTransition.TabForward,
            progress = 1f,
            widthPx = 1000f,
            isEntering = true,
            isRtl = false,
        )
        assertEquals(0f, settled.translationX)
        assertEquals(1f, settled.alpha)

        val ltrStart = computeDesktopTransitionLayer(
            transition = FlashScreenTransition.TabForward,
            progress = 0f,
            widthPx = 1000f,
            isEntering = true,
            isRtl = false,
        )
        assertEquals(60f, ltrStart.translationX)

        val rtlStart = computeDesktopTransitionLayer(
            transition = FlashScreenTransition.TabForward,
            progress = 0f,
            widthPx = 1000f,
            isEntering = true,
            isRtl = true,
        )
        assertEquals(-60f, rtlStart.translationX)

        // Pop places exiting screen above entering screen; Push places entering above exiting.
        assertEquals(1f, desktopTransitionZIndex(FlashScreenTransition.Pop, isEntering = false))
        assertEquals(0f, desktopTransitionZIndex(FlashScreenTransition.Pop, isEntering = true))
        assertEquals(1f, desktopTransitionZIndex(FlashScreenTransition.Push, isEntering = true))
        assertEquals(0f, desktopTransitionZIndex(FlashScreenTransition.Push, isEntering = false))
    }

    @Test
    fun `DesktopShell de-scopes root collectors and wires retained tabs and active-keyed Nearby visibility`() {
        val base = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .first { File(it, "desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/DesktopShell.kt").isFile }
        val shell = File(base, "desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/DesktopShell.kt").readText()

        // Extract the top-level DesktopShell(...) composable body up to the first helper declaration.
        val rootShellBody = shell
            .substringAfter("public fun DesktopShell(")
            .substringBefore("private class DesktopChatSearchController")

        val rootCollectorCount = Regex("""\.collectAsState\(""").findAll(rootShellBody).count()
        assertTrue(
            rootCollectorCount <= 8,
            "Root DesktopShell should stay narrowly scoped (<= 8 collectors including conditional dialogs), found $rootCollectorCount",
        )
        assertFalse(rootShellBody.contains("conversationState.collectAsState"), "conversationState must not be collected at root")
        assertFalse(rootShellBody.contains("pacedTransfers.collectAsState"), "pacedTransfers must not be collected at root")
        assertFalse(rootShellBody.contains("activeCall?.collectAsState"), "activeCall must not be collected at root")
        assertFalse(rootShellBody.contains("activeCall.collectAsState"), "activeCall must not be collected at root")
        assertFalse(rootShellBody.contains("discoveredEndpoints.collectAsState"), "discoveredEndpoints must not be collected at root")

        assertTrue(shell.contains("DesktopRetainedTabHost("))
        assertTrue(shell.contains("movableContentOf<DesktopConversationPaneArgs>"))
        assertTrue(shell.contains("movableContentOf<DesktopListPaneArgs>"))
        assertTrue(shell.contains("DisposableEffect(engine, isActive)"))
    }

    @Test
    fun `DesktopShell wires conversationId and loadMoreHistory into FlashConversationScreen`() {
        val base = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .first { File(it, "desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/DesktopShell.kt").isFile }
        val shell = File(base, "desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/DesktopShell.kt").readText()
        val convPaneBlock = shell.substringAfter("private fun DesktopConversationPane(")
            .substringBefore("private fun DesktopTransfersTabPane(")

        assertTrue(convPaneBlock.contains("val loadMoreHistory = remember(chatRepository, convId)"))
        assertTrue(convPaneBlock.contains("chatRepository.loadMoreHistory("))

        val convCallBlock = convPaneBlock.substringAfter("FlashConversationScreen(")
        assertTrue(convCallBlock.contains("conversationId = convId"))
        assertTrue(convCallBlock.contains("onLoadMoreHistory = loadMoreHistory"))
    }

    /**
     * ERROR-1131: the retained list pane is `remember { movableContentOf { args -> ... } }` with no keys, so any outer value
     * it closes over is frozen at its first composition, which runs before the engine is ready. A frozen null pairing
     * coordinator meant the Nearby tab never showed a pairing request or a trusted peer. Ready-dependent values must come
     * through `args`.
     */
    @Test
    fun `the retained list pane reads ready-dependent values from its args, never by capture`() {
        val base = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .first { File(it, "desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/DesktopShell.kt").isFile }
        val shell = File(base, "desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/DesktopShell.kt").readText()
        val pane = shell.substringAfter("val movableListPane = remember {").substringBefore("val listPaneArgs = DesktopListPaneArgs(")
        assertTrue(pane.length > 1_000, "the list pane block was not found")
        for (name in listOf("pairing", "transfersSource", "pacedTransfers", "transfersReady", "hubStatusFlow", "osReduceMotion")) {
            assertFalse(pane.contains("$name = $name,"), "the list pane captures `$name`; pass it as args.$name")
            assertTrue(pane.contains("$name = args.$name,"), "the list pane no longer passes args.$name")
        }
        assertFalse(Regex("""(?<![.\w])calls(?!\w)""").containsMatchIn(pane), "the list pane captures `calls`; use args.calls")
        assertFalse(Regex("""(?<![.\w])hubCall(?!\w)""").containsMatchIn(pane), "the list pane captures `hubCall`; use args.hubCall")
    }
}
