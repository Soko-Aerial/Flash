package com.transfer.flash.desktop

import com.transfer.flash.core.transfer.FileSourceOpener
import com.transfer.flash.ui.transfers.FlashTransferDirection
import com.transfer.flash.ui.transfers.FlashTransferItemUi
import com.transfer.flash.ui.transfers.FlashTransferState
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.buffer
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Verification for Phase 30 / desktop outbound transfer plumbing:
 * - MIME guessing parity for desktop transfers
 * - file:// and raw path resolution
 * - Desktop FileSourceOpener handles file:// URIs without throwing on Windows/JVM
 */
class DesktopOutboundTransferTest {

    private val tempDirs = mutableListOf<File>()

    @AfterTest
    fun tearDown() {
        tempDirs.forEach { runCatching { it.deleteRecursively() } }
        tempDirs.clear()
    }

    @Test
    fun mimeTypeGuesser_resolvesStandardTypes() {
        assertEquals("image/png", DesktopHelpers.guessMimeType("photo.png"))
        assertEquals("image/jpeg", DesktopHelpers.guessMimeType("photo.jpg"))
        assertEquals("video/mp4", DesktopHelpers.guessMimeType("clip.mp4"))
        assertEquals("audio/wav", DesktopHelpers.guessMimeType("voice.wav"))
        assertEquals("application/pdf", DesktopHelpers.guessMimeType("document.pdf"))
        assertEquals("*/*", DesktopHelpers.guessMimeType("unknown.xyz123_custom_ext"))
    }

    @Test
    fun resolveShareableUri_resolvesLocalFile() {
        val tempFile = File.createTempFile("flash-test", ".txt")
        tempFile.deleteOnExit()
        val uri = DesktopHelpers.resolveShareableUri(tempFile.absolutePath)
        assertNotNull(uri)
        assertEquals("file", uri.scheme)

        val fileUri = tempFile.toURI().toString()
        val uriFromFileUri = DesktopHelpers.resolveShareableUri(fileUri)
        assertNotNull(uriFromFileUri)
        assertEquals(tempFile.canonicalPath, File(uriFromFileUri).canonicalPath)
    }

    @Test
    fun desktopFileSourceOpener_readsFileFromUriAndRawPath() {
        val tempDir = Files.createTempDirectory("flash-opener-test").toFile()
        tempDirs += tempDir
        val sampleFile = File(tempDir, "sample.dat")
        val expectedBytes = byteArrayOf(1, 2, 3, 4, 42, 99)
        sampleFile.writeBytes(expectedBytes)

        val opener = FileSourceOpener { uriString ->
            val file = runCatching {
                if (uriString.startsWith("file:", ignoreCase = true)) {
                    java.io.File(java.net.URI(uriString))
                } else {
                    java.io.File(uriString)
                }
            }.getOrElse {
                java.io.File(uriString)
            }
            FileSystem.SYSTEM.source(file.absolutePath.toPath())
        }

        // Test with file: URI
        val uri = sampleFile.toURI().toString()
        val sourceFromUri = opener.open(uri)
        val readFromUri = sourceFromUri.buffer().readByteArray()
        assertTrue(expectedBytes.contentEquals(readFromUri), "Bytes read via URI must match source")

        // Test with raw absolute path
        val sourceFromPath = opener.open(sampleFile.absolutePath)
        val readFromPath = sourceFromPath.buffer().readByteArray()
        assertTrue(expectedBytes.contentEquals(readFromPath), "Bytes read via raw path must match source")
    }

    // ---- ADR-252: the desktop opener can also open at an offset ------------------------------

    @Test
    fun `desktop opener openAt reads from the offset for a file uri and a raw path`() {
        val tempDir = Files.createTempDirectory("flash-opener-seek").toFile()
        tempDirs += tempDir
        val sampleFile = File(tempDir, "sample.dat")
        val expectedBytes = ByteArray(200) { (it * 3 + 7).toByte() }
        sampleFile.writeBytes(expectedBytes)
        val offset = 40L
        val expectedTail = expectedBytes.copyOfRange(offset.toInt(), expectedBytes.size)

        // file: URI - the form the desktop app produces for a picked file.
        DesktopTransferSources.openAt(sampleFile.toURI().toString(), offset)!!.buffer().use { source ->
            assertTrue(
                expectedTail.contentEquals(source.readByteArray()),
                "openAt(file:) must start at the offset",
            )
        }

        // Raw absolute path, including the Windows drive letter and separators.
        DesktopTransferSources.openAt(sampleFile.absolutePath, offset)!!.buffer().use { source ->
            assertTrue(
                expectedTail.contentEquals(source.readByteArray()),
                "openAt(raw path) must start at the offset",
            )
        }
    }

    @Test
    fun `desktop opener openAt on a missing file returns null`() {
        val tempDir = Files.createTempDirectory("flash-opener-missing").toFile()
        tempDirs += tempDir
        val missing = File(tempDir, "absent.dat")

        assertNull(DesktopTransferSources.openAt(missing.absolutePath, 0L))
        assertNull(DesktopTransferSources.openAt(missing.toURI().toString(), 8L))
    }

    @Test
    fun `desktop opener openAt past EOF returns null`() {
        val tempDir = Files.createTempDirectory("flash-opener-past-eof").toFile()
        tempDirs += tempDir
        val sampleFile = File(tempDir, "sample.dat")
        sampleFile.writeBytes(byteArrayOf(1, 2, 3))

        assertNull(DesktopTransferSources.openAt(sampleFile.absolutePath, 4L)?.use { true })
    }

    @Test
    fun transferItemUi_modelsDirectionsAndStatesCorrectly() {
        val sendItem = FlashTransferItemUi(
            id = "xfer-1",
            fileName = "movie.mp4",
            direction = FlashTransferDirection.Send,
            peerName = "Pixel Phone",
            bytesTotal = 1000L,
            bytesDone = 500L,
            state = FlashTransferState.Active,
            speedBytesPerSec = 250_000L,
        )
        assertEquals(FlashTransferDirection.Send, sendItem.direction)
        assertEquals(FlashTransferState.Active, sendItem.state)
        assertEquals(1000L, sendItem.bytesTotal)
        assertEquals(500L, sendItem.bytesDone)
    }
}
