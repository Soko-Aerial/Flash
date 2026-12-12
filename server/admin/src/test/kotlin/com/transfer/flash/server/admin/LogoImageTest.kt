package com.transfer.flash.server.admin

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.util.HexFormat
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The logo pipeline of MASTER-MULTITENANT-PLAN §10.7, check by check, with real PNG and JPEG files. */
class LogoImageTest {

    private fun normalize(bytes: ByteArray) = runBlocking { LogoImage.normalize(bytes) }

    private fun accepted(bytes: ByteArray): LogoImage.Outcome.Normalized = assertIs(normalize(bytes))

    private fun refused(bytes: ByteArray): LogoImage.Refusal = assertIs<LogoImage.Outcome.Refused>(normalize(bytes)).refusal

    /** An image of [width] × [height] in [type], each pixel from [colour]. */
    private fun image(width: Int, height: Int, type: Int = BufferedImage.TYPE_INT_ARGB, colour: (Int, Int) -> Int = { _, _ -> OPAQUE_TEAL }) =
        BufferedImage(width, height, type).also { img -> for (x in 0 until width) for (y in 0 until height) img.setRGB(x, y, colour(x, y)) }

    private fun encode(image: BufferedImage, format: String): ByteArray =
        ByteArrayOutputStream().also { assertTrue(ImageIO.write(image, format, it), format) }.toByteArray()

    private fun decode(png: ByteArray): BufferedImage = ImageIO.read(ByteArrayInputStream(png))

    /** The chunk types of a PNG file in order. */
    private fun chunks(png: ByteArray): List<String> {
        val types = ArrayList<String>()
        var at = 8
        while (at + 8 <= png.size) {
            val length = ((png[at].toInt() and 0xFF) shl 24) or ((png[at + 1].toInt() and 0xFF) shl 16) or
                ((png[at + 2].toInt() and 0xFF) shl 8) or (png[at + 3].toInt() and 0xFF)
            types += String(png, at + 4, 4, Charsets.US_ASCII)
            at += 12 + length
        }
        return types
    }

    private fun assertIsTheStoredForm(out: LogoImage.Outcome.Normalized) {
        val img = decode(out.png)
        assertEquals(LogoImage.SIZE_PIXELS, img.width)
        assertEquals(LogoImage.SIZE_PIXELS, img.height)
        assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(out.png)), out.sha256)
        // A fresh image: header, pixels and the end, never a text, time, EXIF, gamma or colour-profile chunk.
        assertEquals(setOf("IHDR", "IDAT", "IEND"), chunks(out.png).toSet(), chunks(out.png).toString())
    }

    @Test
    fun aPngAJpegAndATransparentPngAreAllRedrawnAt256Square() {
        val png = accepted(encode(image(40, 40), "png"))
        assertIsTheStoredForm(png)
        assertEquals(OPAQUE_TEAL, decode(png.png).getRGB(128, 128))

        val jpeg = accepted(encode(image(300, 300, BufferedImage.TYPE_INT_RGB), "jpeg"))
        assertIsTheStoredForm(jpeg)
        val c = decode(jpeg.png).getRGB(128, 128)
        assertTrue(close(c, OPAQUE_TEAL), "%08X".format(c))

        // Left half fully transparent, right half opaque: the alpha survives.
        val clear = accepted(encode(image(64, 64) { x, _ -> if (x < 32) 0x00000000 else OPAQUE_TEAL }, "png"))
        assertIsTheStoredForm(clear)
        assertEquals(0, decode(clear.png).getRGB(8, 128) ushr 24)
        assertEquals(0xFF, decode(clear.png).getRGB(247, 128) ushr 24)
    }

    @Test
    fun aWideImageIsCroppedToItsCentredSquare() {
        // Red | green | blue thirds: only the green middle survives the crop.
        val wide = image(300, 100) { x, _ -> when { x < 100 -> 0xFFFF0000.toInt(); x < 200 -> 0xFF00FF00.toInt(); else -> 0xFF0000FF.toInt() } }
        val out = decode(accepted(encode(wide, "png")).png)
        for ((x, y) in listOf(16 to 16, 128 to 128, 239 to 239, 16 to 239)) {
            assertTrue(close(out.getRGB(x, y), 0xFF00FF00.toInt()), "($x,$y) %08X".format(out.getRGB(x, y)))
        }
    }

    @Test
    fun theSameUploadAlwaysGivesTheSameBytesAndHash() {
        val upload = encode(image(50, 70), "png")
        val a = accepted(upload)
        val b = accepted(upload)
        assertEquals(a.sha256, b.sha256)
        assertTrue(a.png.contentEquals(b.png))
    }

    @Test
    fun anUploadOverOneMebibyteIsRefusedWhateverItHolds() {
        val big = encode(image(8, 8), "png").copyOf(LogoImage.MAX_BYTES + 1)
        assertEquals(LogoImage.Refusal.TOO_BIG, refused(big))
        assertEquals(LogoImage.Refusal.TOO_BIG, refused(ByteArray(LogoImage.MAX_BYTES + 1)))
    }

    @Test
    fun onlyPngAndJpegMagicBytesAreAccepted() {
        val gif = "GIF89a".toByteArray() + byteArrayOf(8, 0, 8, 0, 0, 0, 0) + ByteArray(32)
        val bmp = encode(image(8, 8, BufferedImage.TYPE_INT_RGB), "bmp")
        val webp = "RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray(Charsets.ISO_8859_1) + ByteArray(32)
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" width="8" height="8"><rect width="8" height="8"/></svg>""".toByteArray()
        for ((name, bytes) in listOf("gif" to gif, "bmp" to bmp, "webp" to webp, "svg" to svg, "empty" to ByteArray(0), "text" to "hello".toByteArray())) {
            assertEquals(LogoImage.Refusal.BAD_TYPE, refused(bytes), name)
        }
    }

    @Test
    fun aSideOver4096PixelsIsRefusedAndExactly4096IsNot() {
        assertEquals(LogoImage.Refusal.TOO_LARGE_PIXELS, refused(encode(image(4097, 1), "png")))
        assertEquals(LogoImage.Refusal.TOO_LARGE_PIXELS, refused(encode(image(1, 4097), "png")))
        assertIsTheStoredForm(accepted(encode(image(4096, 1), "png")))
    }

    @Test
    fun aDecompressionBombIsRefusedFromItsHeaderBeforeAnyPixelIsDecoded() {
        val bomb = pngOfZeros(20_000, 20_000)
        assertTrue(bomb.size < LogoImage.MAX_BYTES, "a bomb is small: ${bomb.size} bytes")
        val started = System.nanoTime()
        assertEquals(LogoImage.Refusal.TOO_LARGE_PIXELS, refused(bomb))
        // Inflating it would be 50 MB of rows; reading the header is nothing. Generous for a loaded CI machine.
        assertTrue(System.nanoTime() - started < 2_000_000_000L, "refused without decoding")
    }

    @Test
    fun aBrokenFileWithTheRightMagicIsUnreadable() {
        val png = encode(image(32, 32), "png")
        assertEquals(LogoImage.Refusal.UNREADABLE, refused(png.copyOf(png.size / 2)))
        assertEquals(LogoImage.Refusal.UNREADABLE, refused(png.copyOf(12)))
        val jpeg = encode(image(32, 32, BufferedImage.TYPE_INT_RGB), "jpeg")
        assertEquals(LogoImage.Refusal.UNREADABLE, refused(jpeg.copyOf(4)))
        assertEquals(LogoImage.Refusal.UNREADABLE, refused(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47) + ByteArray(64) { 7 }))
    }

    @Test
    fun exifWithALocationInAJpegIsGoneFromTheStoredLogo() {
        val jpeg = encode(image(64, 64, BufferedImage.TYPE_INT_RGB), "jpeg")
        val marker = "GPSLatitude=51.5074N;GPSLongitude=0.1278W"
        val exif = "Exif\u0000\u0000MM\u0000*\u0000\u0000\u0000\u0008$marker".toByteArray(Charsets.ISO_8859_1)
        val app1 = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), ((exif.size + 2) shr 8).toByte(), (exif.size + 2).toByte()) + exif
        // After the JFIF segment, where a camera's file has it.
        assertEquals(0xE0, jpeg[3].toInt() and 0xFF, "the JDK writes JFIF first")
        val afterJfif = 4 + (((jpeg[4].toInt() and 0xFF) shl 8) or (jpeg[5].toInt() and 0xFF))
        val withGps = jpeg.copyOfRange(0, afterJfif) + app1 + jpeg.copyOfRange(afterJfif, jpeg.size)
        assertTrue(String(withGps, Charsets.ISO_8859_1).contains(marker), "the upload carries the location")

        val out = accepted(withGps)
        assertIsTheStoredForm(out)
        assertTrue(!String(out.png, Charsets.ISO_8859_1).contains("GPS"), "the stored logo carries none of it")
    }

    @Test
    fun a4096Square16BitRgbaPngIsSubsampledAndNormalizedWithoutHighMemory() {
        assertEquals(1, LogoImage.subsamplingFor(256))
        assertEquals(1, LogoImage.subsamplingFor(1024))
        assertEquals(2, LogoImage.subsamplingFor(2048))
        assertEquals(4, LogoImage.subsamplingFor(4096))
        val upload = png16BitRgbaSolid(4096, 4096)
        assertTrue(upload.size < LogoImage.MAX_BYTES, "4096x4096 solid 16-bit PNG fits under 1 MiB: ${upload.size}")
        val (a, b) = runBlocking {
            val first = async { LogoImage.normalize(upload) }
            val second = async { LogoImage.normalize(upload) }
            first.await() to second.await()
        }
        assertIsTheStoredForm(assertIs(a))
        assertIsTheStoredForm(assertIs(b))
    }

    /** A 16-bit RGBA PNG of [width] × [height] solid teal pixels: tiny compressed, 128 MiB if decoded unsubsampled. */
    private fun png16BitRgbaSolid(width: Int, height: Int): ByteArray {
        val idat = ByteArrayOutputStream()
        DeflaterOutputStream(idat, Deflater(Deflater.BEST_COMPRESSION)).use { z ->
            val row = ByteArray(1 + width * 8)
            row[0] = 0
            for (x in 0 until width) {
                val i = 1 + x * 8
                row[i] = 0x2E; row[i + 1] = 0x2E
                row[i + 2] = 0x7D; row[i + 3] = 0x7D
                row[i + 4] = 0x6B; row[i + 5] = 0x6B
                row[i + 6] = 0xFF.toByte(); row[i + 7] = 0xFF.toByte()
            }
            repeat(height) { z.write(row) }
        }
        val out = ByteArrayOutputStream()
        val data = DataOutputStream(out)
        data.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        fun chunk(type: String, body: ByteArray) {
            data.writeInt(body.size)
            val typed = type.toByteArray(Charsets.US_ASCII) + body
            data.write(typed)
            data.writeInt(CRC32().also { it.update(typed) }.value.toInt())
        }
        // bitDepth=16, colorType=6 (RGBA)
        val ihdr = ByteArrayOutputStream().also { DataOutputStream(it).run { writeInt(width); writeInt(height); write(byteArrayOf(16, 6, 0, 0, 0)) } }.toByteArray()
        chunk("IHDR", ihdr)
        chunk("IDAT", idat.toByteArray())
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    /** A 1-bit greyscale PNG of [width] × [height] all-zero pixels: tiny on disk, huge when inflated. */
    private fun pngOfZeros(width: Int, height: Int): ByteArray {
        val idat = ByteArrayOutputStream()
        DeflaterOutputStream(idat, Deflater(Deflater.BEST_COMPRESSION)).use { z ->
            val row = ByteArray(1 + (width + 7) / 8)
            repeat(height) { z.write(row) }
        }
        val out = ByteArrayOutputStream()
        val data = DataOutputStream(out)
        data.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        fun chunk(type: String, body: ByteArray) {
            data.writeInt(body.size)
            val typed = type.toByteArray(Charsets.US_ASCII) + body
            data.write(typed)
            data.writeInt(CRC32().also { it.update(typed) }.value.toInt())
        }
        val ihdr = ByteArrayOutputStream().also { DataOutputStream(it).run { writeInt(width); writeInt(height); write(byteArrayOf(1, 0, 0, 0, 0)) } }.toByteArray()
        chunk("IHDR", ihdr)
        chunk("IDAT", idat.toByteArray())
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun close(a: Int, b: Int): Boolean =
        (0..3).all { shift -> kotlin.math.abs(((a ushr (shift * 8)) and 0xFF) - ((b ushr (shift * 8)) and 0xFF)) <= 12 }

    private companion object {
        const val OPAQUE_TEAL: Int = 0xFF2E7D6B.toInt()
    }
}
