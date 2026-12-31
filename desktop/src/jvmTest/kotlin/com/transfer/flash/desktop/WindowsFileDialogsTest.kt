package com.transfer.flash.desktop

import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.transfer.flash.ui.shims.FlashFileType
import java.io.File
import java.nio.file.Files
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Opens the real Windows windows for a moment and presses their buttons. Every method number the class uses is called here. */
class WindowsFileDialogsTest {
    private val folder = Files.createTempDirectory("flash dialogs").toFile().canonicalFile
    private var setUp: (WindowsFileDialog) -> Unit = {}
    private val dialogs = WindowsFileDialogs { setUp(it) }

    @Before
    fun onlyOnWindows() {
        assumeTrue("Windows only", System.getProperty("os.name").startsWith("Windows"))
        listOf("a b.jpg", "été.png", "c.txt").forEach { File(folder, it).writeText("x") }
    }

    @After
    fun cleanUp() {
        folder.deleteRecursively()
    }

    /** Presses [button] in the window with one of these [titles] (Wine calls every folder window "Select Folder"). */
    private fun press(button: Int, vararg titles: String) = thread(isDaemon = true) {
        repeat(300) {
            titles.firstNotNullOfOrNull { User32.INSTANCE.FindWindow(null, it) }?.let { window ->
                Thread.sleep(700) // the window fills its list first
                User32.INSTANCE.PostMessage(window, WM_COMMAND, WinDef.WPARAM(button.toLong()), WinDef.LPARAM(0))
                return@thread
            }
            Thread.sleep(50)
        }
    }

    private fun <T> answer(block: suspend () -> T): T = runBlocking { withTimeout(30_000) { block() } }

    @Test
    fun `one file`() {
        setUp = {
            it.setFolder(folder)
            it.setFileName("a b.jpg")
            assertEquals("a b.jpg", it.fileName())
            assertEquals(folder, it.folder().canonicalFile)
            assertEquals(0, it.options() and MANY)
        }
        press(OK, "Choose photos")
        val files = answer { dialogs.openFiles("Choose photos", FlashFileType("Photos and videos", listOf("jpg", "png"))) }
        assertEquals(listOf(File(folder, "a b.jpg")), files.map { it.canonicalFile })
    }

    @Test
    fun `several files`() {
        setUp = {
            it.setFolder(folder)
            it.setFileName("\"a b.jpg\" \"été.png\"")
        }
        press(OK, "Choose files")
        val files = answer { dialogs.openFiles("Choose files", multiple = true) }
        assertEquals(setOf("a b.jpg", "été.png"), files.map { it.name }.toSet())
    }

    @Test
    fun `cancelling chooses nothing and the next window opens`() {
        for (title in listOf("Cancel one", "Cancel two")) {
            press(CANCEL, title)
            assertEquals(emptyList(), answer { dialogs.openFiles(title) })
        }
    }

    @Test
    fun `saving adds the extension and asks before replacing`() {
        setUp = {
            it.setFolder(folder)
            assertEquals("my theme", it.fileName())
            assertTrue(it.options() and ASK_BEFORE_REPLACING != 0)
        }
        press(OK, "Export")
        val file = answer { dialogs.saveFile("Export", "my theme", FlashFileType("Flash theme", listOf("flashtheme"))) }
        assertEquals(File(folder, "my theme.flashtheme"), file?.let { File(it.parentFile.canonicalFile, it.name) })
    }

    @Test
    fun `choosing a folder starts in the given one`() {
        setUp = {
            assertEquals(folder, it.folder().canonicalFile)
            it.setFileName(folder.path)
        }
        press(OK, "Pick folder", "Select Folder")
        assertEquals(folder, answer { dialogs.chooseFolder("Pick folder", folder) }?.canonicalFile)
    }

    @Test
    fun `a starting folder that is gone is no reason to refuse`() {
        press(CANCEL, "Pick again", "Select Folder")
        assertNull(answer { dialogs.chooseFolder("Pick again", File(folder, "gone")) })
    }

    private companion object {
        const val WM_COMMAND = 0x0111
        const val OK = 1
        const val CANCEL = 2
        const val MANY = 0x200
        const val ASK_BEFORE_REPLACING = 0x2
    }
}
