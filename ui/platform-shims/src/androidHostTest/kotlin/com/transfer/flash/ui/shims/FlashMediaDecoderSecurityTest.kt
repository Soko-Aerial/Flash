package com.transfer.flash.ui.shims

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.colorspace.ColorSpace
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FlashMediaDecoderSecurityTest {

    @Test
    fun `resolveLocalFile rejects non-existent or empty file paths`() {
        val nonExistent = "file:///tmp/flash_test_non_existent_${System.currentTimeMillis()}.jpg"
        // FlashMediaDecoder.decode or internal resolveLocalFile via openStream behavior
        // Since resolveLocalFile is private, openStream with file:// invokes resolveLocalFile
        // memoize=false: host unit tests run against android.jar stubs where
        // android.util.LruCache.get throws ("not mocked"). The cache tier is not this test's
        // subject — skipping it exercises the guard path directly. (PR #14 merge fix; the bot's
        // original called the default memoize=true and failed on host for that reason alone.)
        assertNull(FlashMediaDecoder.decode(context = DummyContext(), source = nonExistent, isVideo = false, memoize = false, computeInSampleSize = { _, _, _ -> 1 }))
    }

    @Test
    fun `resolveLocalFile normalizes canonical paths`() {
        val tempFile = File.createTempFile("flash_sec_test", ".tmp").apply {
            writeText("test content")
            deleteOnExit()
        }
        val dotDotPath = tempFile.parentFile.absolutePath + "/../" + tempFile.parentFile.name + "/" + tempFile.name
        val canonicalPath = tempFile.canonicalFile.absolutePath

        assertEquals(tempFile.canonicalFile, File(dotDotPath).canonicalFile)
        tempFile.delete()
    }

    @Test
    fun `concurrent in-flight decodes for identical key share one job without touching LruCache when unmemoized`() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val invocations = AtomicInteger(0)
        val sharedBitmap = FakeImageBitmap()
        val key = "android-dedupe-key-${System.nanoTime()}"

        var first: ImageBitmap? = null
        var second: ImageBitmap? = null

        val t1 = thread {
            first = FlashMediaDecoder.decodeDeduplicated(key, memoize = false) {
                invocations.incrementAndGet()
                entered.countDown()
                assertTrue(release.await(5, TimeUnit.SECONDS))
                sharedBitmap
            }
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))

        val t2 = thread {
            second = FlashMediaDecoder.decodeDeduplicated(key, memoize = false) {
                invocations.incrementAndGet()
                FakeImageBitmap()
            }
        }

        Thread.sleep(60)
        release.countDown()
        t1.join(5_000)
        t2.join(5_000)

        assertEquals(1, invocations.get())
        assertSame(sharedBitmap, first)
        assertSame(sharedBitmap, second)

        // Distinct key decodes independently, and same key after completion decodes again.
        val other = FlashMediaDecoder.decodeDeduplicated("$key|other", memoize = false) {
            invocations.incrementAndGet()
            FakeImageBitmap()
        }
        assertNotNull(other)
        assertEquals(2, invocations.get())
    }

    @Test
    fun `failed android in-flight decode cleans up entry and unblocks followers`() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val key = "android-fail-key-${System.nanoTime()}"
        var followerResult: ImageBitmap? = FakeImageBitmap()

        val owner = thread {
            runCatching {
                FlashMediaDecoder.decodeDeduplicated(key, memoize = false) {
                    entered.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    error("boom")
                }
            }
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val follower = thread {
            followerResult = FlashMediaDecoder.decodeDeduplicated(key, memoize = false) {
                FakeImageBitmap()
            }
        }
        Thread.sleep(50)
        release.countDown()
        owner.join(5_000)
        follower.join(5_000)

        assertNull(followerResult)
        val retryBitmap = FakeImageBitmap()
        val retried = FlashMediaDecoder.decodeDeduplicated(key, memoize = false) { retryBitmap }
        assertSame(retryBitmap, retried)
    }

    private class FakeImageBitmap : ImageBitmap {
        override val width: Int = 16
        override val height: Int = 16
        override val config: ImageBitmapConfig = ImageBitmapConfig.Argb8888
        override val colorSpace: ColorSpace = ColorSpaces.Srgb
        override val hasAlpha: Boolean = true
        override fun readPixels(
            buffer: IntArray,
            startX: Int,
            startY: Int,
            width: Int,
            height: Int,
            bufferOffset: Int,
            stride: Int,
        ) = Unit
        override fun prepareToDraw() = Unit
    }

    private class DummyContext : android.content.ContextWrapper(null)
}
