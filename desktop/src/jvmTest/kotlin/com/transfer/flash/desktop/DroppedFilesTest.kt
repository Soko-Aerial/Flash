package com.transfer.flash.desktop

import java.io.File
import java.nio.file.Files
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** D2 (review 2026-12-17): the walk behind a dropped or opened folder. */
class DroppedFilesTest {

    private val root: File = createTempDirectory("flash-drop").toFile()

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    private fun file(path: String, text: String = "x"): File =
        File(root, path).also { it.parentFile.mkdirs(); it.writeText(text) }

    @Test
    fun aFolderExpandsToItsFilesUnderItsOwnName() {
        file("photos/a.jpg", "12345")
        file("photos/trip/b.jpg")
        val single = file("note.txt")

        val result = DroppedFiles.expand(listOf(File(root, "photos"), single))

        assertFalse(result.truncated)
        assertEquals(
            setOf("photos/a.jpg", "photos/trip/b.jpg", "note.txt"),
            result.entries.map { it.relativeName }.toSet(),
        )
        assertEquals(5L, result.entries.single { it.relativeName == "photos/a.jpg" }.sizeBytes)
    }

    @Test
    fun aLinkBackToAParentDoesNotLoop() {
        file("tree/inner/c.txt")
        val link = File(root, "tree/inner/loop").toPath()
        val made = runCatching { Files.createSymbolicLink(link, File(root, "tree").toPath()) }.isSuccess

        val result = DroppedFiles.expand(listOf(File(root, "tree")))

        assertEquals(listOf("tree/inner/c.txt"), result.entries.map { it.relativeName })
        if (!made) println("symbolic links unavailable here; the loop case was not exercised")
    }

    @Test
    fun aHugeFolderStopsAtTheCapAndSaysSo() {
        repeat(12) { file("many/f$it.bin") }

        val result = DroppedFiles.expand(listOf(File(root, "many")), maxFiles = 10)

        assertTrue(result.truncated)
        assertEquals(10, result.entries.size)
    }

    @Test
    fun anEmptyFolderGivesNothing() {
        File(root, "empty/also-empty").mkdirs()

        val result = DroppedFiles.expand(listOf(File(root, "empty")))

        assertTrue(result.entries.isEmpty())
        assertFalse(result.truncated)
    }
}
