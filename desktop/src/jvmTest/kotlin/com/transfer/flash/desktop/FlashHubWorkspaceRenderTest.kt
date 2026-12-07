@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.transfer.flash.desktop

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.transfer.flash.core.common.result.FlashError
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.common.model.FlashPeerPresence
import com.transfer.flash.core.enterprise.HubLinkState
import com.transfer.flash.core.enterprise.OrgLease
import com.transfer.flash.core.messaging.model.*
import com.transfer.flash.core.messaging.util.sampleFlashConversationState
import com.transfer.flash.ui.chat.FlashConversationScreen
import com.transfer.flash.ui.hub.*
import com.transfer.flash.ui.adaptive.FlashNavigationRail
import com.transfer.flash.ui.adaptive.FlashNavigationRailTab
import com.transfer.flash.ui.navigation.FlashDestination
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.shell.FlashBottomNav
import com.transfer.flash.ui.shell.FlashBottomNavItem
import com.transfer.flash.ui.theme.rememberFlashMotion
import com.transfer.flash.ui.theme.FlashTheme
import java.io.File
import javax.swing.SwingUtilities
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Opt-in native render evidence, with sample data only. Set FLASH_HUB_RENDER_DIR to an output directory. */
class FlashHubWorkspaceRenderTest {
    @Test fun renderKeyChangeInActiveConversation() {
        val output = System.getenv("FLASH_HUB_RENDER_DIR")
        assumeTrue("Set FLASH_HUB_RENDER_DIR to capture the Hub review matrix", output != null)
        val directory = File(output!!).apply { mkdirs() }
        val peerId = "colleague"
        val notice = FlashHubNoticeUi(
            FlashHubNoticeKind.KEY_CHANGED,
            peerId,
            "Amara Okafor",
            newCode = "0123 4567 89ab cdef",
            oldCode = "aaaa bbbb cccc dddd",
            pendingFingerprint = "0123456789abcdef".repeat(4),
        )
        val sample = sampleFlashConversationState()
        val conversation = sample.copy(
            header = sample.header.copy(
                title = notice.peerName, avatarInitials = "AO", isGroup = false,
                presence = FlashPeerPresence.Online, transport = FlashNetworkTransport.Relay,
            ),
            messages = List(32) { index ->
                FlashMessageUi(
                    id = "message-$index",
                    senderName = if (index == 31) "You" else notice.peerName,
                    senderInitials = "AO",
                    timeLabel = "12:${index.toString().padStart(2, '0')}",
                    text = if (index == 31) "Can you send the notes?" else "Earlier conversation",
                    isMine = index == 31,
                    deliveryStatus = if (index == 31) FlashMessageStatus.Pending else null,
                )
            },
            hubNotice = notice,
        )
        data class KeyCase(val name: String, val width: Int, val height: Int, val scale: Float = 1f, val dark: Boolean = false)
        val cases = listOf(KeyCase("desktop", 1100, 720, dark = true), KeyCase("phone", 390, 800), KeyCase("large-text", 320, 800, 2f))
        SwingUtilities.invokeAndWait {
            for (case in cases) {
                var trustedKey: Pair<String, String>? = null
                val scene = ImageComposeScene(case.width, case.height, density = Density(1f, case.scale)) {
                    FlashTheme(darkTheme = case.dark, motion = rememberFlashMotion(reduceMotion = true)) {
                        FlashConversationScreen(
                            state = conversation,
                            conversationId = peerId,
                            isPeerTrusted = true,
                            onBack = {},
                            onSendText = {},
                            onAttachmentClick = {},
                            onConfirmHubKeyChange = { peer, key -> trustedKey = peer to key },
                        )
                    }
                }
                try {
                    scene.render(0).close()
                    scene.render(100_000_000).use { frame ->
                        frame.encodeToData()!!.use { File(directory, "key-banner-${case.name}.png").writeBytes(it.bytes) }
                    }
                    if (case.name == "desktop") {
                        val verify = Offset(1046f, 628f)
                        scene.tap(verify)
                        scene.render(200_000_000).close()
                        scene.render(300_000_000).use { frame ->
                            frame.encodeToData()!!.use { File(directory, "key-verification-desktop.png").writeBytes(it.bytes) }
                        }
                        assertNull(trustedKey, "Opening the comparison must not trust the new key")
                        scene.tap(Offset(612f, 456f)) // Cancel in the fixed-size desktop fixture.
                        scene.render(400_000_000).close()
                        assertNull(trustedKey, "Cancel must leave the key pending")
                        scene.tap(verify)
                        scene.render(500_000_000).close()
                        scene.tap(Offset(710f, 456f)) // Trust new key.
                        scene.render(600_000_000).close()
                        assertEquals(peerId, trustedKey?.first)
                        assertEquals(notice.pendingFingerprint, trustedKey?.second)
                    }
                } finally {
                    scene.close()
                }
            }
        }
    }

    private fun ImageComposeScene.tap(position: Offset) {
        sendPointerEvent(PointerEventType.Press, position, type = PointerType.Touch)
        sendPointerEvent(PointerEventType.Release, position, type = PointerType.Touch)
    }

    @Test fun renderWorkspaceStates() {
        val output = System.getenv("FLASH_HUB_RENDER_DIR")
        assumeTrue("Set FLASH_HUB_RENDER_DIR to capture the Hub review matrix", output != null)
        val directory = File(output!!).apply { mkdirs() }
        val now = 1_800_000_100_000L
        val announcement = HubAnnouncementUi(
            "review-news", "org", null, "A space to keep everyone connected",
            "Find colleagues, catch up on company updates and join your department’s conversations here in Flash.",
            "Dana Kruger", "admin", now - 3_600_000L, now - 3_600_000L, false, true, null, 1L, false,
        )
        val latestNews = announcement.copy(
            id = "review-news-2", title = "Test rig B is back in service", pinned = false, authorName = "Priya Raman",
            createdAtMs = now - 3 * 3_600_000L, updatedAtMs = now - 3 * 3_600_000L, isRead = true,
        )
        val base = FlashHubScreenData(
            state = HubSampleData.state, nowMs = now, people = HubSampleData.people.map { if (it.isSelf) it.copy(displayName = "Jordan Ellis") else it },
            departments = HubSampleData.departments, groups = HubSampleData.groups, news = listOf(announcement),
        )
        val tabs = listOf(
            FlashNavigationRailTab(FlashDestination.ChatList, FlashIcons.Chat, "Chats"),
            FlashNavigationRailTab(FlashDestination.Hub, FlashIcons.Hub, "Hub"),
            FlashNavigationRailTab(FlashDestination.NearbyDevices, FlashIcons.Nearby, "Nearby"),
            FlashNavigationRailTab(FlashDestination.Settings, FlashIcons.Settings, "Settings"),
        )
        val actions = FlashHubActions(
            onRefresh = {}, onSignOut = {}, onMarkRead = {}, onOpenConversation = {},
            startConversation = { FlashResult.Success(it) },
            postAnnouncement = { FlashResult.Success(announcement) },
            editAnnouncement = { _, _, _ -> FlashResult.Success(announcement) },
            deleteAnnouncement = { FlashResult.Success(Unit) }, pinAnnouncement = { _, _ -> FlashResult.Success(Unit) },
            onOpenLink = {}, groupAction = { FlashResult.Failure(FlashError.Unknown("Preview only")) },
            onOpenGroup = {}, onRetryGroups = {}, onDismissTip = {}, onRouteConsumed = {},
        )
        data class Case(val name: String, val width: Int, val height: Int, val dark: Boolean = false,
            val data: FlashHubScreenData = base, val selection: FlashHubSelection = FlashHubSelection(), val fontScale: Float = 1f,
            val splitChat: Boolean = false, val sheet: (@androidx.compose.runtime.Composable () -> Unit)? = null)
        val thirdNews = announcement.copy(
            id = "review-news-3", title = "New parking rules from January", pinned = false, authorName = "Kofi Mensah",
            body = "Visitors use the north entrance. Staff permits stay valid until they are renewed.",
            createdAtMs = now - 26 * 3_600_000L, updatedAtMs = now - 26 * 3_600_000L, isRead = true,
        )
        val newsList = listOf(announcement, latestNews.copy(isRead = false), thirdNews)
        val adminNews = base.copy(news = newsList, state = base.state.copy(myRole = HubPersonRole.ADMIN), posting = HubPostingRights.OrgWide())
        val firstDept = HubSampleData.departments.first()
        val cases = listOf(
            // Hub v4 other screens (design/hub-v4-screens/index.html, screens 1-9).
            Case("v4-1-news", 390, 844, data = adminNews, selection = FlashHubSelection(segment = FlashHubSegment.NEWS)),
            Case("v4-1-news-dark", 390, 844, dark = true, data = adminNews, selection = FlashHubSelection(segment = FlashHubSegment.NEWS)),
            Case("v4-2-reader", 390, 844, data = adminNews, selection = FlashHubSelection(segment = FlashHubSegment.NEWS, announcementId = announcement.id)),
            Case("v4-2-reader-dark", 390, 844, dark = true, data = adminNews, selection = FlashHubSelection(segment = FlashHubSegment.NEWS, announcementId = announcement.id)),
            Case("v4-3-people", 390, 844, selection = FlashHubSelection(segment = FlashHubSegment.PEOPLE)),
            Case("v4-3-people-dark", 390, 844, dark = true, selection = FlashHubSelection(segment = FlashHubSegment.PEOPLE)),
            Case("v4-4-person", 390, 844, sheet = {
                FlashHubPersonSheetReview(base.people.first { !it.isSelf })
            }),
            Case("v4-4-person-dark", 390, 844, dark = true, sheet = {
                FlashHubPersonSheetReview(base.people.first { !it.isSelf })
            }),
            Case("v4-5-departments", 390, 844, selection = FlashHubSelection(segment = FlashHubSegment.DEPARTMENTS)),
            Case("v4-6-department", 390, 844, data = base.copy(departmentMembers = base.people.filter { it.departmentId == firstDept.id }.ifEmpty { base.people }),
                selection = FlashHubSelection(segment = FlashHubSegment.DEPARTMENTS, departmentId = firstDept.id)),
            Case("v4-6-department-dark", 390, 844, dark = true, data = base.copy(departmentMembers = base.people.filter { it.departmentId == firstDept.id }.ifEmpty { base.people }),
                selection = FlashHubSelection(segment = FlashHubSegment.DEPARTMENTS, departmentId = firstDept.id)),
            Case("v4-7-groups", 390, 844, selection = FlashHubSelection(segment = FlashHubSegment.GROUPS)),
            Case("v4-7-groups-dark", 390, 844, dark = true, selection = FlashHubSelection(segment = FlashHubSegment.GROUPS)),
            Case("v4-8-status", 390, 844, sheet = { FlashHubStatusSheetReview(base.copy(state = base.state.copy(lastSyncedAtMs = now - 120_000L)) ) }),
            Case("v4-8-status-dark", 390, 844, dark = true, sheet = {
                FlashHubStatusSheetReview(base.copy(state = base.state.copy(lastSyncedAtMs = now - 120_000L, lease = OrgLease.Valid(now + 2 * 86_400_000L))))
            }),
            Case("v4-9-search", 390, 844, data = adminNews, selection = FlashHubSelection(segment = FlashHubSegment.PEOPLE, searchOpen = true, query = "a")),
            Case("v4-3-people-large-text", 390, 844, fontScale = 2f, selection = FlashHubSelection(segment = FlashHubSegment.PEOPLE)),
            Case("v4-7-groups-large-text", 390, 844, fontScale = 2f, selection = FlashHubSelection(segment = FlashHubSegment.GROUPS)),
            // Hub v4 "Badge" home (docs/ui/hub-v4-badge.md): the landing view in the mock's states.
            Case("phone-front", 390, 844),
            Case("phone-front-latest", 390, 844, data = base.copy(news = listOf(announcement, latestNews))),
            Case("phone-front-latest-dark", 390, 844, dark = true, data = base.copy(news = listOf(announcement, latestNews))),
            Case("phone-front-dark", 390, 844, dark = true),
            Case("phone-front-trust", 390, 844, data = base.copy(state = base.state.copy(lease = OrgLease.Valid(now + 2 * 86_400_000L)))),
            Case("phone-front-trust-dark", 390, 844, dark = true, data = base.copy(state = base.state.copy(lease = OrgLease.Valid(now + 2 * 86_400_000L)))),
            Case("phone-front-no-news", 390, 844, data = base.copy(news = emptyList())),
            Case(
                "phone-front-never", 390, 844,
                data = base.copy(
                    link = HubLinkState.OFFLINE, people = emptyList(), groups = emptyList(), news = emptyList(),
                    state = base.state.copy(syncStatus = HubSyncStatus.FAILED_OFFLINE, peopleCount = 0, lastSyncedAtMs = null),
                ),
            ),
            Case("phone-front-removed", 390, 844, data = base.copy(link = HubLinkState.REVOKED)),
            Case("desktop-front-reader", 1200, 800, selection = FlashHubSelection(announcementId = announcement.id)),
            Case("phone-people", 390, 844, selection = FlashHubSelection(segment = FlashHubSegment.PEOPLE)),
            Case("phone-dark", 390, 844, dark = true, selection = FlashHubSelection(segment = FlashHubSegment.PEOPLE)),
            Case("phone-admin-news", 390, 844, data = base.copy(state = base.state.copy(myRole = HubPersonRole.ADMIN), posting = HubPostingRights.OrgWide()), selection = FlashHubSelection(segment = FlashHubSegment.NEWS)),
            Case("phone-offline", 390, 844, data = base.copy(link = HubLinkState.OFFLINE, state = base.state.copy(syncStatus = HubSyncStatus.FAILED_OFFLINE))),
            Case(
                "phone-loading", 390, 844,
                data = base.copy(
                    people = emptyList(),
                    state = base.state.copy(syncStatus = HubSyncStatus.NEVER, peopleCount = 0, lastSyncedAtMs = null, isRefreshing = true),
                ),
            ),
            Case("phone-refreshing-dark", 390, 844, dark = true, data = base.copy(state = base.state.copy(isRefreshing = true))),
            Case(
                "phone-loading-large-text", 390, 844, fontScale = 2f,
                data = base.copy(people = emptyList(), state = base.state.copy(loaded = false)),
            ),
            Case("phone-large-text", 390, 844, fontScale = 2f),
            Case("desktop-departments", 1200, 800, selection = FlashHubSelection(segment = FlashHubSegment.DEPARTMENTS)),
            Case("desktop-hub-chat", 1200, 800, dark = true, splitChat = true),
            Case("desktop-person", 1200, 800, data = base.copy(openedPerson = base.people.first()), selection = FlashHubSelection(personId = base.people.first().deviceId)),
            Case("phone-empty", 390, 844, data = base.copy(people = emptyList(), state = base.state.copy(peopleCount = 0))),
            Case("phone-groups-error", 390, 844, data = base.copy(groups = emptyList(), groupsLoadError = "Groups could not be loaded. Try again."), selection = FlashHubSelection(segment = FlashHubSegment.GROUPS)),
        )
        for (case in cases) {
            lateinit var scene: ImageComposeScene
            SwingUtilities.invokeAndWait {
                scene = ImageComposeScene(case.width, case.height, density = Density(1f, case.fontScale)) {
                    FlashTheme(darkTheme = case.dark, motion = rememberFlashMotion(reduceMotion = true)) {
                        val sheet = case.sheet
                        if (sheet != null) {
                            Box(Modifier.fillMaxSize().background(FlashTheme.colors.backgroundApp), contentAlignment = Alignment.BottomCenter) {
                                Box(Modifier.fillMaxWidth().background(FlashTheme.colors.sheetSurface).padding(top = 20.dp)) { sheet() }
                            }
                        } else if (case.width >= 840) {
                            Row(Modifier.fillMaxSize().background(FlashTheme.colors.backgroundApp)) {
                                FlashNavigationRail(tabs, FlashDestination.Hub, {}, localDisplayName = "You")
                                if (case.splitChat) {
                                    DesktopTwoPane(
                                        listPane = { FlashHubScreen(case.data, case.selection, {}, actions) },
                                        detailPane = {
                                            FlashConversationScreen(
                                                state = sampleFlashConversationState(),
                                                onBack = {},
                                                onSendText = {},
                                                onAttachmentClick = {},
                                            )
                                        },
                                        modifier = Modifier.weight(1f).fillMaxHeight(),
                                    )
                                } else {
                                    Box(Modifier.weight(1f)) { FlashHubScreen(case.data, case.selection, {}, actions) }
                                }
                            }
                        } else {
                            Box(Modifier.fillMaxSize().background(FlashTheme.colors.backgroundApp)) {
                                FlashHubScreen(case.data, case.selection, {}, actions, Modifier.padding(bottom = 84.dp))
                                FlashBottomNav(
                                    tabs.map { FlashBottomNavItem(it.destination, it.icon, it.label) },
                                    FlashDestination.Hub, {}, Modifier.align(Alignment.BottomCenter),
                                )
                            }
                        }
                    }
                }
            }
            var lastFrame: org.jetbrains.skia.Image? = null
            try {
                repeat(30) { frame ->
                    SwingUtilities.invokeAndWait {
                        if (lastFrame == null || scene.hasInvalidations()) {
                            val next = scene.render(frame * 100_000_000L)
                            lastFrame?.close()
                            lastFrame = next
                        }
                    }
                    Thread.sleep(100)
                }
                lastFrame!!.encodeToData()!!.use { File(directory, "${case.name}.png").writeBytes(it.bytes) }
            } finally {
                lastFrame?.close()
                SwingUtilities.invokeAndWait { scene.close() }
            }
        }
    }
}
