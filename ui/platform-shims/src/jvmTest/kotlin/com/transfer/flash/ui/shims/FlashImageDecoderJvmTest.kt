package com.transfer.flash.ui.shims

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Drives the desktop image decoder against real files on disk.
 *
 * The public seam is a `@Composable` factory and this repo has no Compose UI-test harness, so
 * [JvmImageDecoder] is reached directly — R3.1's "an `actual` that is only compiled is not verified"
 * is precisely about a file like this one. Everything under test is behaviour a compile cannot show:
 * that `setSourceSubsampling` really bounds the result (and is not silently a full-size decode), that
 * the two URI shapes the desktop picker and recorder emit both resolve, that the documented gaps
 * (video, `content://`) return null instead of throwing, and that the memo cache is keyed by size as
 * well as source.
 *
 * `JvmImageDecoder` is an `object` with one process-wide cache, so every test writes its own file.
 */
class FlashImageDecoderJvmTest {

    private val tempDir: File = Files.createTempDirectory("flash-image-decoder").toFile()

    @AfterTest
    fun deleteTempFiles() {
        tempDir.listFiles()?.forEach { it.delete() }
        tempDir.delete()
    }

    /**
     * The subsampling rule `:ui:chat` passes in — restated here rather than imported, because
     * `FlashMediaViewerMath` lives in the module that depends on this one and reaching for it would be
     * the dependency cycle the `computeInSampleSize` parameter exists to avoid. Halve while the next
     * halving still clears the budget: the classic power-of-two rule both platforms' decoders want.
     */
    private fun sampleSize(width: Int, height: Int, maxLongEdge: Int): Int {
        var sample = 1
        var longEdge = maxOf(width, height)
        while (longEdge / 2 >= maxLongEdge) {
            sample *= 2
            longEdge /= 2
        }
        return sample
    }

    private fun writePng(name: String, width: Int, height: Int): File {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        // A gradient rather than a flat fill, so a decode that returned the wrong region would not
        // happen to look right.
        for (x in 0 until width) {
            for (y in 0 until height) {
                image.setRGB(x, y, (x * 255 / width shl 16) or (y * 255 / height shl 8))
            }
        }
        val file = File(tempDir, name)
        assertTrue(ImageIO.write(image, "png", file), "ImageIO could not write $name")
        return file
    }

    private fun decode(source: String?, isVideo: Boolean = false, maxLongEdge: Int = 720, memoize: Boolean = true) =
        JvmImageDecoder.decode(
            source = source,
            isVideo = isVideo,
            maxLongEdge = maxLongEdge,
            memoize = memoize,
            lowColorDepth = false,
            computeInSampleSize = ::sampleSize,
        )

    @Test
    fun `a large still is subsampled down to the requested budget`() {
        val file = writePng("wide.png", width = 1600, height = 800)

        val bitmap = assertNotNull(decode(file.absolutePath, maxLongEdge = 400, memoize = false))

        // sampleSize(1600, 800, 400) is 4, and a subsampled read divides both edges by it. If
        // `setSourceSubsampling` were not being applied this would be 1600x800 — a 5 MB bitmap per
        // tile instead of 320 KB.
        assertEquals(400, bitmap.width)
        assertEquals(200, bitmap.height)
    }

    @Test
    fun `a still already inside the budget decodes at full size`() {
        val file = writePng("small.png", width = 120, height = 90)

        val bitmap = assertNotNull(decode(file.absolutePath, memoize = false))

        // sampleSize returns 1 here, and `decodeStill` must then skip setSourceSubsampling entirely
        // rather than pass a factor of 1 that some readers reject.
        assertEquals(120, bitmap.width)
        assertEquals(90, bitmap.height)
    }

    @Test
    fun `a file uri decodes the same source as a bare path`() {
        val file = writePng("uri.png", width = 200, height = 100)

        // `file:/...` is what the desktop picker and voice recorder both hand across the seam
        // (`File.toURI()`), so this branch of `openStream` is on the real path, not a nicety.
        val viaUri = assertNotNull(decode(file.toURI().toString(), memoize = false))
        val viaPath = assertNotNull(decode(file.absolutePath, memoize = false))

        assertEquals(viaPath.width, viaUri.width)
        assertEquals(viaPath.height, viaUri.height)
    }

    @Test
    fun `a video has no desktop decoder and reports nothing`() {
        // Not a stub to force a compile (R2): the JDK ships no demuxer, and null is the same answer
        // Android gives for a file still in flight, which every call site already renders a
        // placeholder for. Recorded as a gap in the actual's KDoc and on the backlog.
        val file = writePng("frame.png", width = 100, height = 100)

        assertNull(decode(file.absolutePath, isVideo = true, memoize = false))
    }

    @Test
    fun `an android content uri resolves to nothing instead of being read as a path`() {
        // Without the explicit `content://` branch this string would fall through to `File(source)`,
        // which on Windows is a legal-looking relative path — a silent miss rather than a clean null.
        assertNull(decode("content://media/external/images/media/42", memoize = false))
    }

    @Test
    fun `a missing, empty or absent source decodes to nothing`() {
        val empty = File(tempDir, "empty.png").apply { createNewFile() }

        assertNull(decode(File(tempDir, "does-not-exist.png").absolutePath, memoize = false))
        // A zero-length file is what a partially-received transfer looks like on disk.
        assertNull(decode(empty.absolutePath, memoize = false))
        assertNull(decode(null, memoize = false))
        assertNull(decode("   ", memoize = false))
    }

    @Test
    fun `a source that is not an image decodes to nothing rather than throwing`() {
        // No ImageIO reader claims this, so `getImageReaders` is empty. The bubble shows its
        // placeholder; nothing propagates into the producer coroutine.
        val text = File(tempDir, "note.txt").apply { writeText("not an image") }

        assertNull(decode(text.absolutePath, memoize = false))
    }

    @Test
    fun `memoized decodes of the same tile hand back the same bitmap`() {
        val file = writePng("memo.png", width = 300, height = 300)

        val first = assertNotNull(decode(file.absolutePath))
        val second = assertNotNull(decode(file.absolutePath))

        // The grid re-decodes on every scroll pass; without the cache each pass would re-read the
        // file and allocate again.
        assertSame(first, second)
    }

    @Test
    fun `the memo key includes the size budget`() {
        val file = writePng("budget.png", width = 1000, height = 1000)

        val tile = assertNotNull(decode(file.absolutePath, maxLongEdge = 250))
        val full = assertNotNull(decode(file.absolutePath, maxLongEdge = 1000))

        // Keyed on source alone, the viewer's full-size request would be served the 250 px tile — a
        // full-screen image at thumbnail resolution.
        assertNotSame(tile, full)
        assertEquals(250, tile.width)
        assertEquals(1000, full.width)
    }

    @Test
    fun `an unmemoized decode does not populate the cache`() {
        val file = writePng("no-memo.png", width = 400, height = 400)

        val first = assertNotNull(decode(file.absolutePath, memoize = false))
        val second = assertNotNull(decode(file.absolutePath, memoize = false))

        // `memoize = false` is what the full-screen viewer passes so a single 4096 px bitmap cannot
        // evict every thumbnail in the conversation.
        assertNotSame(first, second)
    }

    /**
     * A minimal JPEG whose APP1 segment carries one EXIF orientation entry, optionally preceded by
     * [fillBytes] `0xFF` fill bytes. ITU T.81 B.1.1.2 allows any number of them before a marker.
     */
    private fun exifJpeg(name: String, orientation: Int, fillBytes: Int = 0): File {
        val bytes = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), // SOI
        ) + ByteArray(fillBytes) { 0xFF.toByte() } + byteArrayOf(
            0xFF.toByte(), 0xE1.toByte(), // APP1
            0x00.toByte(), 0x22.toByte(), // segment length: 34 bytes (including 2 length bytes)
            'E'.code.toByte(), 'x'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(), 0x00.toByte(), 0x00.toByte(),
            'I'.code.toByte(), 'I'.code.toByte(), 42.toByte(), 0x00.toByte(), // TIFF little-endian
            0x08.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), // IFD offset 8
            0x01.toByte(), 0x00.toByte(), // 1 tag entry
            0x12.toByte(), 0x01.toByte(), // Tag 0x0112 (Orientation)
            0x03.toByte(), 0x00.toByte(), // Type SHORT
            0x01.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), // Count 1
            orientation.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), // Value (6 = 90 CW)
            0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), // Next IFD
            0xFF.toByte(), 0xD9.toByte(), // EOI
        )
        return File(tempDir, name).apply { writeBytes(bytes) }
    }

    @Test
    fun `exif orientation is read correctly from jpeg headers`() {
        val nonJpeg = writePng("plain.png", 100, 100)
        assertEquals(1, JvmImageDecoder.readExifOrientation(nonJpeg.absolutePath))

        // Construct minimal JPEG with EXIF orientation = 6 (rotate 90 CW)
        assertEquals(6, JvmImageDecoder.readExifOrientation(exifJpeg("portrait.jpg", 6).absolutePath))
    }

    @Test
    fun `exif orientation is read behind jpeg fill bytes`() {
        // Fill bytes are legal and encoders emit them. The marker loop used to take the second 0xFF of
        // "FF FF FF FF E1" as the marker, so 0xE1 became the length high byte: the APP1 block was
        // skipped as a 57 600-byte blob and the photo came out sideways.
        assertEquals(6, JvmImageDecoder.readExifOrientation(exifJpeg("filled.jpg", 6, fillBytes = 3).absolutePath))
    }

    @Test
    fun `video decoding degrades safely to null on non-video files without throwing`() {
        val notVideo = File(tempDir, "fake.mp4").apply { writeText("not a real mp4") }
        assertNull(decode(notVideo.absolutePath, isVideo = true, memoize = false))
    }

    @Test
    fun `cache key differentiates still and video decodes of the same source`() {
        val file = writePng("dual.png", 100, 100)
        val still = assertNotNull(decode(file.absolutePath, isVideo = false, memoize = true))

        // A video decode for the same source must not return the cached still bitmap.
        val video = decode(file.absolutePath, isVideo = true, memoize = true)
        assertNull(video)
    }

    private fun testBitmap(width: Int, height: Int): ImageBitmap =
        BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB).toComposeImageBitmap()

    @Test
    fun `byte-bounded cache evicts least-recently-used entries when byte budget is exceeded`() {
        // Each 100x100 ARGB bitmap is 40,000 bytes. Budget of 90,000 allows at most 2 entries.
        val cache = ByteBoundedBitmapCache(maxBytes = 90_000L, maxCount = 32)
        val b1 = testBitmap(100, 100)
        val b2 = testBitmap(100, 100)
        val b3 = testBitmap(100, 100)

        cache.put("k1", b1)
        cache.put("k2", b2)
        assertEquals(2, cache.count())
        assertEquals(80_000L, cache.totalBytes())

        // Touch k1 so k2 becomes the eldest entry.
        assertSame(b1, cache.get("k1"))

        cache.put("k3", b3)
        assertEquals(2, cache.count())
        assertEquals(80_000L, cache.totalBytes())
        assertSame(b1, cache.get("k1"))
        assertNull(cache.get("k2"))
        assertSame(b3, cache.get("k3"))
    }

    @Test
    fun `byte-bounded cache enforces count guard even when total bytes stay under budget`() {
        val cache = ByteBoundedBitmapCache(maxBytes = 10_000_000L, maxCount = 2)
        val b1 = testBitmap(10, 10)
        val b2 = testBitmap(10, 10)
        val b3 = testBitmap(10, 10)

        cache.put("k1", b1)
        cache.put("k2", b2)
        cache.put("k3", b3)

        assertEquals(2, cache.count())
        assertNull(cache.get("k1"))
        assertSame(b2, cache.get("k2"))
        assertSame(b3, cache.get("k3"))
    }

    @Test
    fun `byte-bounded cache ignores single entry larger than total byte budget without evicting existing entries`() {
        val cache = ByteBoundedBitmapCache(maxBytes = 50_000L, maxCount = 32)
        val small = testBitmap(50, 50) // 10,000 bytes
        val huge = testBitmap(200, 200) // 160,000 bytes > 50,000 budget

        cache.put("small", small)
        cache.put("huge", huge)

        assertEquals(1, cache.count())
        assertEquals(10_000L, cache.totalBytes())
        assertSame(small, cache.get("small"))
        assertNull(cache.get("huge"))
    }

    @Test
    fun `concurrent decodes for the same key share one in-flight job and clean up after completion`() {
        val file = writePng("concurrent.png", width = 400, height = 400)
        val decodeStarted = CountDownLatch(1)
        val allowFinish = CountDownLatch(1)
        val invocations = AtomicInteger(0)

        var first: ImageBitmap? = null
        var second: ImageBitmap? = null

        val t1 = thread {
            first = JvmImageDecoder.decode(
                source = file.absolutePath,
                isVideo = false,
                maxLongEdge = 200,
                memoize = false,
                lowColorDepth = false,
            ) { w, h, max ->
                invocations.incrementAndGet()
                decodeStarted.countDown()
                assertTrue(allowFinish.await(5, TimeUnit.SECONDS))
                sampleSize(w, h, max)
            }
        }
        assertTrue(decodeStarted.await(5, TimeUnit.SECONDS))

        val t2 = thread {
            second = JvmImageDecoder.decode(
                source = file.absolutePath,
                isVideo = false,
                maxLongEdge = 200,
                memoize = false,
                lowColorDepth = false,
            ) { w, h, max ->
                invocations.incrementAndGet()
                sampleSize(w, h, max)
            }
        }

        // Give t2 a moment to block on the in-flight latch before releasing t1.
        Thread.sleep(60)
        allowFinish.countDown()
        t1.join(5_000)
        t2.join(5_000)

        assertEquals(1, invocations.get())
        assertNotNull(first)
        assertSame(first, second)

        // Verify the in-flight entry was removed so a subsequent unmemoized decode runs fresh.
        val third = decode(file.absolutePath, maxLongEdge = 200, memoize = false)
        assertNotNull(third)
        assertNotSame(first, third)
    }

    @Test
    fun `failed in-flight decode cleans up entry and unblocks followers`() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val key = "fail-key-${System.nanoTime()}"
        var followerResult: ImageBitmap? = testBitmap(8, 8)

        val owner = thread {
            runCatching {
                JvmImageDecoder.decodeDeduplicated(key, memoize = false) {
                    entered.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    error("boom")
                }
            }
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val follower = thread {
            followerResult = JvmImageDecoder.decodeDeduplicated(key, memoize = false) {
                testBitmap(8, 8)
            }
        }
        Thread.sleep(50)
        release.countDown()
        owner.join(5_000)
        follower.join(5_000)

        assertNull(followerResult)
        val retryBitmap = testBitmap(8, 8)
        val retried = JvmImageDecoder.decodeDeduplicated(key, memoize = false) { retryBitmap }
        assertSame(retryBitmap, retried)
    }
}
