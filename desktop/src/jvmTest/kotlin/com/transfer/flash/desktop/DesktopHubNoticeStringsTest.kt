package com.transfer.flash.desktop

import com.transfer.flash.core.messaging.model.FlashHubNoticeKind
import com.transfer.flash.core.messaging.model.FlashHubNoticeUi
import com.transfer.flash.ui.chat.FlashHubNoticeMath
import com.transfer.flash.ui.chat.FlashOrgStrings
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Verifies Phase 4 / §2.5 Desktop strings, [FlashHubNoticeMath] mappings, and [DesktopEngine]
 * Q2b group-member sealing lookup wiring (`A4.1`, `A4.4`).
 */
class DesktopHubNoticeStringsTest {

    private fun repoFile(relativePath: String): File {
        val base = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .first { File(it, relativePath).isFile }
        return File(base, relativePath)
    }

    @Test
    fun desktopMapsPeerNotVisibleAndGroupPartialNotVisibleCorrectly() {
        val directNotice = FlashHubNoticeUi(
            kind = FlashHubNoticeKind.PEER_NOT_VISIBLE,
            peerId = "phone-p",
            peerName = "Phone",
        )
        assertEquals(FlashOrgStrings.HUB_PEER_NOT_VISIBLE_TITLE, FlashHubNoticeMath.title(directNotice))
        assertEquals(
            "This colleague can't be reached through the Hub. Their department may be hidden or closed to other departments.",
            FlashHubNoticeMath.body(directNotice),
        )
        assertFalse(FlashHubNoticeMath.needsDecision(directNotice))

        val oneMissing = FlashHubNoticeUi(
            kind = FlashHubNoticeKind.GROUP_PARTIAL_NOT_VISIBLE,
            peerId = "grp-1",
            peerName = "",
            notVisibleCount = 1,
        )
        assertEquals("1 member can't be reached through the Hub", FlashHubNoticeMath.title(oneMissing))
        assertFalse("legacy" in FlashHubNoticeMath.contentDescription(oneMissing).lowercase())
        assertFalse("older app" in FlashHubNoticeMath.contentDescription(oneMissing).lowercase())

        val twoMissing = oneMissing.copy(notVisibleCount = 2)
        assertEquals("2 members can't be reached through the Hub", FlashHubNoticeMath.title(twoMissing))
    }

    @Test
    fun desktopEngineWiresGroupAwareSealingLookupAndRefresh() {
        val engine = repoFile("desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/DesktopEngine.kt").readText()
        assertTrue(engine.contains("groupMemberLookup = { groupId, deviceId -> hub.peers.lookupGroupMember(groupId, deviceId) }"))
        assertTrue(engine.contains("groupMemberRefresh = { groupId, deviceId -> hub.peers.refreshGroupMember(groupId, deviceId) }"))
    }
}
