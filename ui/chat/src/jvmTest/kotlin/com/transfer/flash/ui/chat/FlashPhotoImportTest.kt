package com.transfer.flash.ui.chat

import com.transfer.flash.core.common.model.FlashChatWallpaper
import java.awt.image.BufferedImage
import java.io.File
import java.lang.management.ManagementFactory
import java.lang.management.MemoryType
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.*

class FlashPhotoImportTest {
    @Test
    fun largePhotoIsSampledDeduplicatedAndCleaned() {
        val root = Files.createTempDirectory("photo-test").toFile()
        try {
            val source = File(root, "large.png")
            val dir = File(root, "wallpapers")
            val host = FlashPhotoHost(dir.path, false)
            ImageIO.write(BufferedImage(10_000, 5_000, BufferedImage.TYPE_BYTE_BINARY), "png", source)
            val heap = ManagementFactory.getMemoryPoolMXBeans().filter { it.type == MemoryType.HEAP }
            heap.forEach { it.resetPeakUsage() }
            val before = heap.sumOf { it.usage.used }
            val photo = importPhoto(host, source)
            val peak = heap.sumOf { it.peakUsage.used }
            println("50MP JVM heap before=$before sumPoolPeaks=$peak bytes")
            val file = dir.listFiles()!!.single()
            assertEquals("${photo.hash}.jpg", file.name)
            assertEquals(2000, ImageIO.read(file).width)
            assertEquals(photo, importPhoto(host, source))
            assertEquals(1, dir.listFiles()!!.size)
            file.writeText("damaged")
            assertEquals(photo, importPhoto(host, source))
            assertEquals(2000, ImageIO.read(file).width)
            // ceil(10000 / 1280) = 8. ImageIO samples every eighth pixel.
            assertEquals(1250, ImageIO.read(FlashPhotoFiles.file(host, importPhoto(host.copy(low = true), source).hash)).width)
            val blurred = photo.copy(blurred = blurPhoto(host, photo.hash), blur = true)
            val raw = FlashChatWallpaperCodec.with("", "team", blurred.choice())
            FlashPhotoFiles.cleanup(dir, FlashChatWallpaper.Default, "", raw)
            assertEquals(2, dir.listFiles()!!.size)
            FlashPhotoFiles.cleanup(dir, FlashChatWallpaper.Custom, photo.token(), "")
            assertEquals(file, dir.listFiles()!!.single())
            assertNull(loadPhoto(host, photo.hash, true))
            FlashPhotoFiles.cleanup(dir, FlashChatWallpaper.Default, "", "")
            assertTrue(dir.listFiles()!!.isEmpty())
            assertFails { loadPhoto(host, photo.hash, true) }
            source.writeText("garbage")
            assertFails { importPhoto(host, source) }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rotatesExifBeforeEncoding() {
        val root = Files.createTempDirectory("orientation").toFile()
        try {
            val source = File(root, "raw.jpg")
            val host = FlashPhotoHost(File(root, "photos").path, false)
            val image = BufferedImage(80, 40, BufferedImage.TYPE_INT_RGB)
            for (y in 0 until 20) for (x in 0 until 40) image.setRGB(x, y, -1)
            ImageIO.write(image, "jpg", source)
            val data = source.readBytes()
            for ((orientation, angle) in mapOf(6 to 90, 3 to 180, 8 to 270)) {
                val exif = byteArrayOf(
                    -1, -31, 0, 34, 69, 120, 105, 102, 0, 0, 73, 73, 42, 0, 8, 0, 0, 0,
                    1, 0, 18, 1, 3, 0, 1, 0, 0, 0, orientation.toByte(), 0, 0, 0, 0, 0, 0, 0,
                )
                source.writeBytes(data.copyOfRange(0, 2) + exif + data.copyOfRange(2, data.size))
                val output = ImageIO.read(FlashPhotoFiles.file(host, importPhoto(host, source).hash))
                assertEquals(if (angle == 180) 80 else 40, output.width)
                val x = if (angle == 270) 5 else output.width - 5
                val y = if (angle == 90) 5 else output.height - 5
                assertTrue((output.getRGB(x, y) and 255) > 200)
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
