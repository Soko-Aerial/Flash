package com.transfer.flash.ui.chat

import androidx.compose.ui.unit.IntSize
import kotlin.test.*

class FlashPhotoTest {
    @Test
    fun boundsCropAndColour() {
        assertEquals(8, FlashPhotoMath.sample(10000, 5000, 2048))
        assertEquals(IntSize(1280, 640), FlashPhotoMath.fit(10000, 5000, 1280))
        assertFails { FlashPhotoMath.sample(Int.MAX_VALUE, 2, 2048) }
        assertEquals("#7F7F7F", FlashPhotoMath.average(intArrayOf(-1, 0)))
        val crop = FlashPhotoMath.crop(IntSize(800, 400), IntSize(320, 320), 100, 0)
        assertEquals(400, crop.first.x)
        assertEquals(IntSize(400, 400), crop.second)
        val solid = IntArray(30) { -1 }
        softenPhoto(solid, 5, 6)
        assertTrue(solid.all { it == -1 })
    }

    @Test
    fun onlyBoundedLocalReferencesRoundTrip() {
        val photo = FlashPhoto("a".repeat(64), "#112233", x = 100, y = 0, blurred = "b".repeat(64), blur = true)
        assertEquals(30, photo.dim)
        assertEquals(photo, FlashPhoto.parse(photo.token()))
        assertNull(FlashPhoto.parse(photo.copy(dim = 61).token()))
        assertNull(FlashPhoto.parse(photo.copy(hash = "../private").token()))
        assertEquals(photo.choice(), FlashChatWallpaperCodec.decode("a=${photo.token()}")["a"])
    }
}
