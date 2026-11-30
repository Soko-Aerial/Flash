package com.transfer.flash.core.transfer.chunked

import java.io.File
import java.nio.file.Files
import okio.FileSystem
import okio.IOException
import okio.Path.Companion.toPath
import okio.buffer
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * ADR-252: [openSourceAt] is the path-based positional half of the resume seam. The interesting
 * part is not "an offset works" — it is that the descriptor is released, because okio only frees
 * the OS handle when the handle AND its stream are closed (see the function's KDoc). Every check
 * here uses a real file on disk, so a leaked handle shows up as a failed delete on Windows.
 */
class SeekableFileSourceTest {

    private val tempDirs = mutableListOf<File>()

    private fun tempDir(prefix: String): File =
        Files.createTempDirectory(prefix).toFile().also { tempDirs += it }

    @Test
    fun `reads from the requested offset`() {
        val dir = tempDir("flash-open-at")
        val file = File(dir, "sample.bin")
        val data = ByteArray(64) { (it * 7).toByte() }
        file.writeBytes(data)

        FileSystem.SYSTEM.openSourceAt(file.absolutePath.toPath(), 20L).buffer().use { source ->
            assertTrue(
                data.copyOfRange(20, data.size).contentEquals(source.readByteArray()),
                "the source must start at the requested offset",
            )
        }
    }

    @Test
    fun `closing releases the handle so the file can be deleted`() {
        val dir = tempDir("flash-open-at-close")
        val file = File(dir, "sample.bin")
        file.writeBytes(ByteArray(16))

        val source = FileSystem.SYSTEM.openSourceAt(file.absolutePath.toPath(), 4L)
        source.buffer().readByteArray()
        source.close()

        // Windows refuses to delete a file that still has a live handle.
        assertTrue(file.delete(), "the file must be deletable after close()")
        assertFalse(file.exists())
        assertTrue(dir.delete())
    }

    @Test
    fun `double close is a no-op`() {
        val dir = tempDir("flash-open-at-idempotent")
        val file = File(dir, "sample.bin")
        file.writeBytes(ByteArray(8))

        val source = FileSystem.SYSTEM.openSourceAt(file.absolutePath.toPath(), 2L)
        source.close()
        source.close()

        assertTrue(file.delete())
    }

    @Test
    fun `an offset at the end reads EOF instead of failing`() {
        val dir = tempDir("flash-open-at-eof")
        val file = File(dir, "sample.bin")
        file.writeBytes(ByteArray(10) { 1 })

        FileSystem.SYSTEM.openSourceAt(file.absolutePath.toPath(), 10L).buffer().use { source ->
            assertEquals(0, source.readByteArray().size)
        }
    }

    @Test
    fun `an offset past the end is rejected and the opened handle is released`() {
        val dir = tempDir("flash-open-past-eof")
        val file = File(dir, "sample.bin")
        file.writeBytes(ByteArray(10))

        assertFailsWith<IOException> {
            FileSystem.SYSTEM.openSourceAt(file.absolutePath.toPath(), 11L).close()
        }
        assertTrue(file.delete(), "a rejected offset must release the file handle")
    }

    @Test
    fun `a missing file throws and leaves no handle behind`() {
        val dir = tempDir("flash-open-at-missing")
        val missing = File(dir, "absent.bin")

        assertFailsWith<IOException> {
            FileSystem.SYSTEM.openSourceAt(missing.absolutePath.toPath(), 0L)
        }
        assertFalse(missing.exists())
        // Nothing was created or left open: the directory is still removable.
        assertTrue(dir.delete())
    }

    @Test
    fun `a negative offset is rejected before any handle is opened`() {
        val dir = tempDir("flash-open-at-negative")
        val file = File(dir, "sample.bin")
        file.writeBytes(ByteArray(4))

        assertFailsWith<IllegalArgumentException> {
            FileSystem.SYSTEM.openSourceAt(file.absolutePath.toPath(), -1L)
        }
    }

    @AfterTest
    fun tearDown() {
        tempDirs.forEach { runCatching { it.deleteRecursively() } }
        tempDirs.clear()
    }
}
