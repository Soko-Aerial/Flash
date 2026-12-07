package com.transfer.flash.ui.chat

import com.transfer.flash.core.messaging.model.FlashHubNoticeKind
import com.transfer.flash.core.messaging.model.FlashHubNoticeUi
import com.transfer.flash.core.messaging.model.FlashMessageStatus
import com.transfer.flash.core.messaging.model.FlashMessageUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** ADR-126: the hub notice copy is calm, names the colleague, and is honest that groups are not sealed yet. */
class FlashHubNoticeMathTest {

    private fun n(kind: FlashHubNoticeKind, name: String = "Bob", notVisibleCount: Int = 0) =
        FlashHubNoticeUi(
            kind = kind,
            peerId = "bob",
            peerName = name,
            newCode = "1111 2222 3333 4444",
            oldCode = "aaaa bbbb cccc dddd",
            notVisibleCount = notVisibleCount,
        )

    @Test
    fun `a changed key names the colleague and shows both codes`() {
        val notice = n(FlashHubNoticeKind.KEY_CHANGED)
        assertEquals("Bob's security key changed", FlashHubNoticeMath.title(notice))
        val body = FlashHubNoticeMath.body(notice)
        assertTrue("1111 2222 3333 4444" in body && "aaaa bbbb cccc dddd" in body)
        assertTrue(FlashHubNoticeMath.needsDecision(notice))
    }

    @Test
    fun `only a changed key asks for a decision`() {
        FlashHubNoticeKind.entries.filter { it != FlashHubNoticeKind.KEY_CHANGED }.forEach {
            assertFalse(FlashHubNoticeMath.needsDecision(n(it)), it.name)
        }
    }

    @Test
    fun `the key banner calls out pending outgoing messages`() {
        val message = FlashMessageUi("one", "You", "Y", "12:00", "Hello", isMine = true)
        val waitingMessage = message.copy(deliveryStatus = FlashMessageStatus.Pending)
        assertEquals("Messages are waiting to send through the Hub.", hubKeyBannerMessage(listOf(waitingMessage)))
        val verifyMessage = "Verify the new key to send through the Hub."
        assertEquals(verifyMessage, hubKeyBannerMessage(emptyList()))
        assertEquals(verifyMessage, hubKeyBannerMessage(listOf(waitingMessage.copy(isMine = false))))
        assertEquals(verifyMessage, hubKeyBannerMessage(listOf(message.copy(deliveryStatus = FlashMessageStatus.Delivered))))
    }

    @Test
    fun `waiting for an update uses the colleague name`() {
        assertEquals("Waiting for Bob to update the app", FlashHubNoticeMath.title(n(FlashHubNoticeKind.PEER_NEEDS_UPDATE)))
        assertEquals("Waiting for your colleague to update the app", FlashHubNoticeMath.title(n(FlashHubNoticeKind.PEER_NEEDS_UPDATE, name = "")))
    }

    @Test
    fun `group copy says truthfully whether groups are readable or end-to-end encrypted`() {
        assertTrue("not sealed" in FlashHubNoticeMath.body(n(FlashHubNoticeKind.GROUP_READABLE)))
        assertTrue("not sealed" in FlashHubNoticeMath.body(n(FlashHubNoticeKind.GROUP_HUB_OFF)))
        assertTrue("end-to-end encrypted" in FlashHubNoticeMath.title(n(FlashHubNoticeKind.GROUP_ENCRYPTED)))
        assertTrue("cannot read them" in FlashHubNoticeMath.body(n(FlashHubNoticeKind.GROUP_ENCRYPTED)))
        assertTrue("paused" in FlashHubNoticeMath.title(n(FlashHubNoticeKind.GROUP_E2EE_BLOCKED)))
        assertTrue("paused instead of falling back" in FlashHubNoticeMath.body(n(FlashHubNoticeKind.GROUP_E2EE_BLOCKED)))
        assertEquals(
            "This colleague can't be reached through the Hub. Their department may be hidden or closed to other departments.",
            FlashHubNoticeMath.body(n(FlashHubNoticeKind.PEER_NOT_VISIBLE)),
        )
        assertEquals("1 member can't be reached through the Hub", FlashHubNoticeMath.title(n(FlashHubNoticeKind.GROUP_PARTIAL_NOT_VISIBLE, notVisibleCount = 1)))
        assertEquals("2 members can't be reached through the Hub", FlashHubNoticeMath.title(n(FlashHubNoticeKind.GROUP_PARTIAL_NOT_VISIBLE, notVisibleCount = 2)))
        assertFalse("legacy" in FlashHubNoticeMath.contentDescription(n(FlashHubNoticeKind.GROUP_PARTIAL_NOT_VISIBLE, notVisibleCount = 1)).lowercase())
        assertFalse("older app" in FlashHubNoticeMath.contentDescription(n(FlashHubNoticeKind.GROUP_PARTIAL_NOT_VISIBLE, notVisibleCount = 1)).lowercase())
    }

    @Test
    fun `no notice copy contains protocol words`() {
        FlashHubNoticeKind.entries.forEach {
            val text = FlashHubNoticeMath.contentDescription(n(it)).lowercase()
            listOf("sealed_v1", "fingerprint", "p-256", "ecdh", "error_", "409").forEach { bad -> assertFalse(bad in text, "$it: $bad") }
        }
    }
}
