package com.transfer.flash.desktop

import com.transfer.flash.ui.shims.FlashFileDialogs
import com.transfer.flash.ui.shims.FlashFileType
import com.transfer.flash.ui.shims.FlashSwingFileDialogs
import java.awt.Window
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame

class FallbackFileDialogsTest {
    private class Answers(private val answer: () -> File?) : FlashFileDialogs {
        var asked = 0
        private fun next(): File? { asked++; return answer() }
        override suspend fun openFiles(title: String, type: FlashFileType?, multiple: Boolean, owner: Window?) = listOfNotNull(next())
        override suspend fun saveFile(title: String, suggestedName: String, type: FlashFileType?, owner: Window?) = next()
        override suspend fun chooseFolder(title: String, startIn: File?, owner: Window?) = next()
    }

    private val java = Answers { File("java") }

    @Test
    fun `the system's window is used and its answer kept`() = runBlocking {
        val dialogs = FallbackFileDialogs(Answers { File("system") }, java)
        assertEquals(listOf(File("system")), dialogs.openFiles("t"))
        assertEquals(File("system"), dialogs.saveFile("t", "n"))
        assertEquals(File("system"), dialogs.chooseFolder("t"))
        assertEquals(0, java.asked)
    }

    @Test
    fun `cancelling the system's window does not open a second one`() = runBlocking {
        val dialogs = FallbackFileDialogs(Answers { null }, java)
        assertEquals(emptyList(), dialogs.openFiles("t"))
        assertNull(dialogs.saveFile("t", "n"))
        assertNull(dialogs.chooseFolder("t"))
        assertEquals(0, java.asked)
    }

    @Test
    fun `without a system window Java's is used even when a native library is missing`() = runBlocking {
        for (problem in listOf(IllegalStateException("no portal"), UnsatisfiedLinkError("no library"))) {
            val dialogs = FallbackFileDialogs(Answers { throw problem }, java)
            assertEquals(listOf(File("java")), dialogs.openFiles("t"))
            assertEquals(File("java"), dialogs.saveFile("t", "n"))
            assertEquals(File("java"), dialogs.chooseFolder("t"))
        }
    }

    @Test
    fun `a request that was replaced or left behind ends quietly`(): Unit = runBlocking {
        val dialogs = FallbackFileDialogs(Answers { throw CancellationException("left") }, java)
        assertFailsWith<CancellationException> { dialogs.openFiles("t") }
        assertEquals(0, java.asked)
    }

    @Test
    fun `Windows and Linux ask the system and other computers use Java's window`() {
        assertIs<FallbackFileDialogs>(desktopFileDialogs("Windows 11"))
        assertIs<FallbackFileDialogs>(desktopFileDialogs("Linux"))
        assertSame(FlashSwingFileDialogs, desktopFileDialogs("Mac OS X"))
    }
}
