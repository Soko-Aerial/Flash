package com.transfer.flash

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Structural contracts verifying that P1-2 / P1-3 root state de-scoping, LRU conversation caching,
 * lifecycle-aware collection, and predictive back stay wired in [MainActivity].
 */
class MainActivityNavScopingTest {

    private fun repoFile(relativePath: String): String {
        val base = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .first { File(it, relativePath).isFile }
        return File(base, relativePath).readText()
    }

    @Test
    fun `FlashApp and FlashShell root avoid collecting high-frequency tab or overlay flows`() {
        val main = repoFile("app/src/main/java/com/transfer/flash/MainActivity.kt")
        val flashAppBody = main.substringAfter("private fun FlashApp(")
            .substringBefore("@Composable\nprivate fun PttOverlayHost(")
        val flashShellHead = main.substringAfter("private fun FlashShell(")
            .substringBefore("val conversationScreenForEntry:")

        assertFalse(
            "MainActivity should use collectAsStateWithLifecycle instead of plain collectAsState",
            main.contains(".collectAsState("),
        )
        val rootCollectLines = (flashAppBody + "\n" + flashShellHead)
            .lines()
            .filter { it.contains("collectAsState") }
            .joinToString("\n")

        listOf(
            "rawConversationState",
            "ongoingGroupCalls",
            "chatListState",
            "pacedTransfers",
            "activeCall",
            "discoveredEndpoints",
            "sweepState",
            "activeSessions",
            "radioGatewayController",
            "receivedStorageState",
            "pairing",
            "trustedPeers",
            "chatWallpaper",
            "pendingEnterpriseJoins",
            "hubStatus",
            "orgLease",
        ).forEach { flowName ->
            assertFalse(
                "FlashApp/FlashShell root must not collect $flowName:\n$rootCollectLines",
                rootCollectLines.contains(flowName),
            )
        }
    }

    @Test
    fun `MainActivity wires SaveableStateHolder LRU cache and predictive back preview`() {
        val main = repoFile("app/src/main/java/com/transfer/flash/MainActivity.kt")
        assertTrue(main.contains("val conversationStateHolder = rememberSaveableStateHolder()"))
        assertTrue(main.contains("val recentConversationCache = remember { FlashRecentKeyCache() }"))
        assertTrue(main.contains("conversationStateHolder.SaveableStateProvider(convKey)"))
        assertTrue(main.contains("conversationStateHolder.removeState("))
        assertTrue(main.contains("FlashPredictiveBackEffect("))
        assertTrue(main.contains("backPreviewState = backPreviewEntry"))
        assertTrue(main.contains("predictiveBackProgress = predictiveBackProgress"))
        assertTrue(main.contains("handleOnBackProgressed(backEvent: BackEventCompat)"))
    }

    @Test
    fun `Nearby visibility and 4s polling run only while NearbyDevices is active`() {
        val main = repoFile("app/src/main/java/com/transfer/flash/MainActivity.kt")
        val nearbyBlock = main.substringAfter("val nearbyScreenContent:")
            .substringBefore("val settingsScreenContent:")
        assertTrue(nearbyBlock.contains("val nearbyActive = nav.current.destination == FlashDestination.NearbyDevices"))
        assertTrue(nearbyBlock.contains("DisposableEffect(nearbyActive)"))
        assertTrue(nearbyBlock.contains("LaunchedEffect(nearbyActive, networkRefresh, lifecycle)"))
        assertTrue(nearbyBlock.contains("if (!nearbyActive) return@LaunchedEffect"))
    }

    @Test
    fun `MainActivity wires conversationId and loadMoreHistory into FlashConversationScreen`() {
        val main = repoFile("app/src/main/java/com/transfer/flash/MainActivity.kt")
        val convEntryBlock = main.substringAfter("val conversationScreenForEntry:")
            .substringBefore("val conversationScreenContent:")
        assertTrue(convEntryBlock.contains("val loadMoreHistory = remember(chatRepository, conversationId)"))
        assertTrue(convEntryBlock.contains("chatRepository.loadMoreHistory("))

        val convCallBlock = convEntryBlock.substringAfter("FlashConversationScreen(")
        assertTrue(convCallBlock.contains("conversationId = conversationId"))
        assertTrue(convCallBlock.contains("onLoadMoreHistory = loadMoreHistory"))
    }
}
