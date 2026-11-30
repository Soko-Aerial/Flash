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
        assertTrue(stored.startsWith("group-2="), "encode must be sorted for a stable stored value: $stored")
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
}
