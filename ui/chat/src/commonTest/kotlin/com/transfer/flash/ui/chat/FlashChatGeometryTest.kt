package com.transfer.flash.ui.chat

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * TGFIX-CHAT-05 / -09: the per-conversation geometry registry and the reaction-flight rules that
 * use it.
 */
class FlashChatGeometryTest {

    private fun r(left: Float, top: Float) = Rect(left, top, left + 100f, top + 100f)

    @Test
    fun `tiles of one multi-photo message keep their own bounds`() {
        val g = FlashChatGeometry()
        g.putTile("m", 0, "img-0", r(0f, 0f))
        g.putTile("m", 1, "img-1", r(100f, 0f))
        g.putTile("m", 2, "img-2", r(200f, 0f))
        assertEquals(r(100f, 0f), g.tile("m", 1))
        assertEquals(r(0f, 0f), g.tile("m", 0), "a later tile must not overwrite tile 0")
        assertEquals(r(200f, 0f), g.boundsForImage("img-2"), "the viewer resolves its page by image id")
    }

    @Test
    fun `any member resolves to its row and a scrolled-out row is forgotten with its tiles`() {
        val g = FlashChatGeometry()
        g.putRow("a", listOf("a", "b", "c"), r(0f, 500f))
        g.putTile("b", 0, "img-b", r(50f, 520f))
        assertEquals(r(0f, 500f), g.rowFor("c"))
        assertTrue(g.isAlbumMember("b"))
        g.forgetRow("a")
        assertNull(g.rowFor("c"))
        assertNull(g.tile("b", 0))
        assertNull(g.boundsForImage("img-b"))
        assertFalse(g.hasRowFor("a"))
    }

    @Test
    fun `a row whose membership changed re-indexes its members`() {
        val g = FlashChatGeometry()
        g.putRow("a", listOf("a", "b"), r(0f, 0f))
        g.putRow("a", listOf("b"), r(0f, 0f))
        assertNull(g.rowFor("x"))
        assertEquals(r(0f, 0f), g.rowFor("b"))
        // The retained key still resolves (the head was deleted, the key kept).
        assertEquals(r(0f, 0f), g.rowFor("a"))
    }

    @Test
    fun `the registry is bounded`() {
        val g = FlashChatGeometry(maxEntries = 8)
        for (i in 0 until 50) {
            g.putTile("m$i", 0, "img$i", r(i.toFloat(), 0f))
            g.putRow("m$i", listOf("m$i"), r(i.toFloat(), 0f))
        }
        assertEquals(8, g.tileCount)
        assertEquals(8, g.rowCount)
        assertNull(g.tile("m0", 0))
        assertEquals(8, g.indexedMessageCount, "the reverse indexes are bounded too")
        assertEquals(r(49f, 0f), g.tile("m49", 0))
    }

    @Test
    fun `a reaction on an album member lands on its own tile`() {
        val g = FlashChatGeometry()
        g.putRow("a", listOf("a", "b"), Rect(0f, 500f, 300f, 800f))
        g.putTile("b", 0, "img-b", Rect(150f, 520f, 290f, 660f))
        assertEquals(Offset(220f, 530f), FlashReactionFlightMath.landingPoint(g, "b"))
        g.putRow("t", listOf("t"), Rect(0f, 0f, 200f, 50f))
        assertEquals(Offset(100f, 10f), FlashReactionFlightMath.landingPoint(g, "t"))
        assertNull(FlashReactionFlightMath.landingPoint(g, "gone"))
    }

    @Test
    fun `a flight whose target scrolled out is dropped`() {
        val flight = FlashReactionFlight("👍", Offset.Zero, Offset(1f, 1f), startedAtMs = 0L, targetMessageId = "m")
        val untargeted = flight.copy(targetMessageId = null)
        assertEquals(listOf(flight), FlashReactionFlightMath.live(listOf(flight), 10L, targetVisible = { true }))
        assertTrue(FlashReactionFlightMath.live(listOf(flight), 10L, targetVisible = { false }).isEmpty())
        assertEquals(listOf(untargeted), FlashReactionFlightMath.live(listOf(untargeted), 10L, targetVisible = { false }))
        assertTrue(FlashReactionFlightMath.live(listOf(flight), 10_000L, targetVisible = { true }).isEmpty())
    }
}
