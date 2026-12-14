package com.transfer.flash.ui.chat

import com.transfer.flash.core.common.model.FlashChatWallpaper
import com.transfer.flash.core.messaging.protocol.MessageWireFrame
import kotlin.test.*

class FlashLookInboxTest {
    private fun offer(i: Int) = MessageWireFrame.Look(
        "lk1-" + i.toString(16).padStart(48, '0'), "custom", "FFFFFF", "000000",
    )

    @Test
    fun applyIsScopedAndOneShotIncludingReplayAndStaleButtons() {
        val old = FlashLookInbox.receive("", "peer", offer(1))
        val latest = FlashLookInbox.receive(old, "peer", offer(2))
        val walls = "other=signal"
        val accents = "other=#AABBCC"
        assertEquals(Triple(latest, walls, accents), FlashLookInbox.answer(latest, walls, accents, "peer", offer(1).id, true))
        val (saved, next, tint) = FlashLookInbox.answer(latest, walls, accents, "peer", offer(2).id, true)
        assertEquals("other=signal;peer=#FFFFFF", next)
        assertEquals("other=#AABBCC;peer=#000000", tint)
        assertEquals('A', FlashLookInbox.read(saved, "peer")?.answer)
        assertEquals(saved, FlashLookInbox.receive(saved, "peer", offer(2)))
        assertEquals(saved, FlashLookInbox.receive(saved, "peer", offer(1)))
        assertEquals(Triple(saved, walls, accents), FlashLookInbox.answer(saved, walls, accents, "peer", offer(2).id, true))
    }

    @Test
    fun unknownOffersCanOnlyBeKeptAndPhotosNeverEnterWire() {
        val unknown = offer(1).copy(preset = "future", custom = null)
        val inbox = FlashLookInbox.receive("", "peer", unknown)
        assertNull(FlashLookInbox.read(inbox, "peer")?.choice)
        assertEquals(Triple(inbox, "w", "a"), FlashLookInbox.answer(inbox, "w", "a", "peer", unknown.id, true))
        val (kept, w, a) = FlashLookInbox.answer(inbox, "w", "a", "peer", unknown.id, false)
        assertEquals('K', FlashLookInbox.read(kept, "peer")?.answer)
        assertEquals("w", w)
        assertEquals("a", a)
        assertFalse(FlashLookInbox.shareable(FlashPhoto("a".repeat(64), "#ABCDEF").choice()))
        assertTrue(FlashLookInbox.shareable(FlashWallpaperChoice(FlashChatWallpaper.Custom, "#ABCDEF")))
    }

    @Test
    fun floodLeavesOnlyTheLatestPerChatAndDeletionPrunesIt() {
        var inbox = "bad"
        repeat(500) { inbox = FlashLookInbox.receive(inbox, "peer", offer(it)) }
        assertEquals(offer(499), FlashLookInbox.read(inbox, "peer")?.frame)
        assertEquals("", FlashLookInbox.without(inbox, setOf("peer")))
        repeat(205) { inbox = FlashLookInbox.receive(inbox, "chat$it", offer(it)) }
        assertEquals(200, inbox.split(';').size)
        assertNull(FlashLookInbox.read(inbox, "peer"))
        assertNull(FlashLookInbox.read(".".repeat(100000), "peer"))
    }

    @Test
    fun applyNeverEvictsAnotherChatAtEitherLimit() {
        val offer = offer(10)
        val raw = FlashLookInbox.receive("", "peer", offer)
        for (full in listOf(true, false)) {
            val walls = if (full) (1..200).joinToString(";") { "id$it=signal" } else ""
            val accents = if (full) "" else (1..200).joinToString(";") { "id$it=#123456" }
            val (pending, w, a) = FlashLookInbox.answer(raw, walls, accents, "peer", offer.id, true)
            assertEquals('F', FlashLookInbox.read(pending, "peer")?.answer)
            assertEquals(walls, w)
            assertEquals(accents, a)
            val result = FlashLookInbox.answer(pending, "", "", "peer", offer.id, true)
            assertEquals('A', FlashLookInbox.read(result.first, "peer")?.answer)
        }
    }
}
