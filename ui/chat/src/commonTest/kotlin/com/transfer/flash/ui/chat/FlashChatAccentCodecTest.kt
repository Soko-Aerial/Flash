package com.transfer.flash.ui.chat

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Task 7b: the persisted `conversationId=#RRGGBB;...` accent map. */
class FlashChatAccentCodecTest {

    private val teal = Color(0xFF0D9488)
    private val violet = Color(0xFF553BD8)

    @Test
    fun `a map round trips through encode and decode`() {
        val stored = FlashChatAccentCodec.encode(mapOf("peer-1" to teal, "group-2" to violet))
        assertEquals(mapOf("peer-1" to teal, "group-2" to violet), FlashChatAccentCodec.decode(stored))
        // 2026-12-01 (fix 5): insertion order is kept, oldest first, so eviction can find the oldest.
        assertTrue(stored.startsWith("peer-1="), "encode keeps recency order: $stored")
    }

    @Test
    fun `with adds replaces and removes one conversation`() {
        val empty = FlashChatAccentCodec.with("", "peer-1", teal)
        assertEquals(teal, FlashChatAccentCodec.get(empty, "peer-1"))
        assertNull(FlashChatAccentCodec.get(empty, "peer-2"))

        val added = FlashChatAccentCodec.with(empty, "peer-2", violet)
        assertEquals(teal, FlashChatAccentCodec.get(added, "peer-1"))
        assertEquals(violet, FlashChatAccentCodec.get(added, "peer-2"))

        val replaced = FlashChatAccentCodec.with(added, "peer-1", violet)
        assertEquals(violet, FlashChatAccentCodec.get(replaced, "peer-1"))

        val removed = FlashChatAccentCodec.with(replaced, "peer-1", null)
        assertNull(FlashChatAccentCodec.get(removed, "peer-1"))
        assertEquals(violet, FlashChatAccentCodec.get(removed, "peer-2"))

        assertEquals("", FlashChatAccentCodec.with(removed, "peer-2", null))
    }

    @Test
    fun `removing an accent that is not stored leaves the value untouched`() {
        val stored = "peer-1=#0D9488"
        assertEquals(stored, FlashChatAccentCodec.with(stored, "peer-9", null))
    }

    @Test
    fun `malformed and unparseable entries are dropped`() {
        val decoded = FlashChatAccentCodec.decode(
            "good=#0D9488;bad-hex=#ZZZZZZ;short=#12345;no-separator;#123456;=#445566;trailing;",
        )
        assertEquals(mapOf("good" to teal), decoded)
    }

    @Test
    fun `ids with separators are never stored`() {
        assertEquals("", FlashChatAccentCodec.encode(mapOf("a;b" to teal)))
        assertEquals("", FlashChatAccentCodec.encode(mapOf("a=b" to teal)))
        assertEquals("", FlashChatAccentCodec.encode(mapOf("#abc" to teal)))
        assertEquals("", FlashChatAccentCodec.encode(mapOf("  " to teal)))
        // A blank conversation id can never resolve, and a bad one is not a rewrite trigger.
        assertNull(FlashChatAccentCodec.get("a=#112233", ""))
        assertEquals("a=#112233", FlashChatAccentCodec.with("a=#112233", " ", teal))
    }

    @Test
    fun `encode caps the number of entries`() {
        val many = (0 until FlashChatAccentCodec.MAX_ENTRIES + 25)
            .associate { "id-$it" to teal }
        val stored = FlashChatAccentCodec.encode(many)
        assertEquals(FlashChatAccentCodec.MAX_ENTRIES, FlashChatAccentCodec.decode(stored).size)
    }

    @Test
    fun `a new accent at the cap evicts an older entry instead of itself`() {
        // 200 ids that all sort before "zzz-new", so the old sort-then-truncate dropped the new one.
        val full = (0 until FlashChatAccentCodec.MAX_ENTRIES)
            .associate { "id-${it.toString().padStart(3, '0')}" to teal }
        val stored = FlashChatAccentCodec.encode(full)

        val updated = FlashChatAccentCodec.with(stored, "zzz-new", Color(0xFFFF0000))

        val decoded = FlashChatAccentCodec.decode(updated)
        assertEquals(FlashChatAccentCodec.MAX_ENTRIES, decoded.size)
        assertEquals(Color(0xFFFF0000), decoded["zzz-new"], "the newest selection must survive the cap")
        assertNull(decoded["id-000"], "an older entry is the one evicted")
    }

    @Test
    fun `garbage decodes to an empty map and an unknown id reads as null`() {
        assertEquals(emptyMap<String, Color>(), FlashChatAccentCodec.decode(""))
        assertEquals(emptyMap<String, Color>(), FlashChatAccentCodec.decode("   "))
        assertEquals(emptyMap<String, Color>(), FlashChatAccentCodec.decode("this is not an accent map"))
        assertEquals(emptyMap<String, Color>(), FlashChatAccentCodec.decode("#112233"))
        assertEquals(emptyMap<String, Color>(), FlashChatAccentCodec.decode(";".repeat(50)))
        assertNull(FlashChatAccentCodec.get("a=#112233", "b"))
    }

    @Test
    fun `an oversized stored value is treated as garbage`() {
        val oversized = "a=" + "#112233;".repeat(FlashChatAccentCodec.MAX_BYTES)
        assertTrue(oversized.length > FlashChatAccentCodec.MAX_BYTES)
        assertEquals(emptyMap<String, Color>(), FlashChatAccentCodec.decode(oversized))
    }

    @Test
    fun `a translucent colour is stored as its opaque rgb`() {
        val stored = FlashChatAccentCodec.encode(mapOf("peer-1" to Color(0x800D9488)))
        assertEquals("#0D9488", stored.substringAfter('='))
        assertEquals(teal, FlashChatAccentCodec.decode(stored)["peer-1"])
    }

    @Test
    fun `eviction drops the least recently set entry, not the smallest id`() {
        var stored = ""
        // "zzz" is set first, so it is the oldest even though it sorts last.
        stored = FlashChatAccentCodec.with(stored, "zzz-oldest", teal)
        for (index in 1 until FlashChatAccentCodec.MAX_ENTRIES) {
            stored = FlashChatAccentCodec.with(stored, "aaa-${index.toString().padStart(3, '0')}", teal)
        }
        val updated = FlashChatAccentCodec.with(stored, "mmm-new", violet)
        val decoded = FlashChatAccentCodec.decode(updated)
        assertEquals(FlashChatAccentCodec.MAX_ENTRIES, decoded.size)
        assertNull(decoded["zzz-oldest"], "the oldest entry is evicted")
        assertEquals(teal, decoded["aaa-001"], "a lexicographically small but newer id survives")
        assertEquals(violet, decoded["mmm-new"])
    }

    @Test
    fun `re-setting an accent makes it the most recent`() {
        var stored = ""
        for (index in 0 until FlashChatAccentCodec.MAX_ENTRIES) {
            stored = FlashChatAccentCodec.with(stored, "id-$index", teal)
        }
        stored = FlashChatAccentCodec.with(stored, "id-0", violet) // touch the oldest
        val decoded = FlashChatAccentCodec.decode(FlashChatAccentCodec.with(stored, "id-new", teal))
        assertEquals(violet, decoded["id-0"], "a re-set entry is no longer the oldest")
        assertNull(decoded["id-1"])
    }

    @Test
    fun `the byte budget fits the entry cap of long ids and never drops the new entry`() {
        var stored = ""
        for (index in 0 until FlashChatAccentCodec.MAX_ENTRIES) {
            val longId = "g-" + index.toString().padStart(62, '0') // 64-character group id
            stored = FlashChatAccentCodec.with(stored, longId, teal)
        }
        assertTrue(stored.length <= FlashChatAccentCodec.MAX_BYTES, "length ${stored.length}")
        assertEquals(FlashChatAccentCodec.MAX_ENTRIES, FlashChatAccentCodec.decode(stored).size)

        // Ids far longer than realistic: the budget evicts old entries, the newest is still stored.
        var huge = ""
        repeat(60) { index -> huge = FlashChatAccentCodec.with(huge, "x".repeat(400) + index, teal) }
        val decoded = FlashChatAccentCodec.decode(huge)
        assertTrue(huge.length <= FlashChatAccentCodec.MAX_BYTES)
        assertEquals(teal, decoded["x".repeat(400) + 59], "the newest long id must survive the budget")
        assertNull(decoded["x".repeat(400) + 0])
    }

    @Test
    fun `retainOnly prunes deleted chats and is a no-op otherwise`() {
        val stored = FlashChatAccentCodec.encode(mapOf("peer-1" to teal, "gone" to violet, "group-2" to violet))
        val pruned = FlashChatAccentCodec.retainOnly(stored, setOf("peer-1", "group-2", "unrelated"))
        assertEquals(mapOf("peer-1" to teal, "group-2" to violet), FlashChatAccentCodec.decode(pruned))
        assertTrue(pruned.startsWith("peer-1="), "pruning keeps recency order")
        val same = FlashChatAccentCodec.retainOnly(pruned, setOf("peer-1", "group-2"))
        assertTrue(same === pruned, "nothing to drop returns the same value so a host can skip the write")
        assertEquals("", FlashChatAccentCodec.retainOnly(stored, emptySet()))
    }
}
