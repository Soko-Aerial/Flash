package com.transfer.flash.ui.chat

import com.transfer.flash.core.common.model.FlashChatWallpaper
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FlashChatWallpaperCodecTest {
    private val codec = FlashChatWallpaperCodec
    private val ember = FlashWallpaperChoice(FlashChatWallpaper.Ember)
    private val colour = FlashWallpaperChoice(FlashChatWallpaper.Custom, "#ABCDEF")

    @Test
    fun orderedBoundedAndPruned() {
        val raw = (1..201).joinToString(";") { "group:$it=ember" }
        val map = codec.decode(raw)
        assertEquals(200, map.size)
        assertEquals("group:2", map.keys.first())
        val updated = codec.with(codec.with(raw, "group:2", colour), "peer", ember)
        assertEquals(listOf("group:4", "group:5"), codec.decode(updated).keys.take(2))
        assertEquals("group:2=#ABCDEF", codec.retainOnly(updated, setOf("group:2")))
        val encoded = codec.encode(map + ("extra" to colour))
        assertEquals(200, encoded.split(';').size)
        assertTrue(encoded.startsWith("group:3="))
        assertEquals("", codec.with("peer=ember", "peer", null))
    }

    @Test
    fun corruptDuplicateAndLookup() {
        assertTrue(codec.decode("=bad;a=custom;f=#123;z=alien;bad").isEmpty())
        assertTrue(codec.decode("a=ember;" + "x".repeat(110000)).isEmpty())
        assertEquals(mapOf("a" to colour), codec.decode("a=ember;a=#abcdef;a=broken"))
        assertEquals(colour, codec.resolve(colour, ember))
        assertEquals(ember, codec.resolve(null, ember))
        assertEquals(FlashWallpaperChoice(), codec.resolve(null, null))
        assertEquals("", codec.with("", "in;jected", ember))
    }
}
