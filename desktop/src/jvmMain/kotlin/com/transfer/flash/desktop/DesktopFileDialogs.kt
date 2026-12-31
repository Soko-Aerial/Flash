@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.desktop

import com.transfer.flash.core.common.logging.FlashLog
import com.transfer.flash.desktop.linux.PortalFileDialogs
import com.transfer.flash.ui.shims.FlashFileDialogs
import com.transfer.flash.ui.shims.FlashFileType
import com.transfer.flash.ui.shims.FlashSwingFileDialogs
import java.awt.Window
import java.io.File
import kotlinx.coroutines.CancellationException

/** The file windows of this computer (ADR-411): the system's own, or Java's where the system offers none. */
internal fun desktopFileDialogs(osName: String = System.getProperty("os.name").orEmpty()): FlashFileDialogs = when {
    osName.startsWith("Windows", ignoreCase = true) -> FallbackFileDialogs(WindowsFileDialogs())
    osName.startsWith("Linux", ignoreCase = true) -> FallbackFileDialogs(PortalFileDialogs())
    else -> FlashSwingFileDialogs
}

/** Asks [system] first and opens [fallback] when that fails, so picking a file never stops working. */
internal class FallbackFileDialogs(
    private val system: FlashFileDialogs,
    private val fallback: FlashFileDialogs = FlashSwingFileDialogs,
) : FlashFileDialogs {
    override suspend fun openFiles(title: String, type: FlashFileType?, multiple: Boolean, owner: Window?): List<File> =
        either { it.openFiles(title, type, multiple, owner) }

    override suspend fun saveFile(title: String, suggestedName: String, type: FlashFileType?, owner: Window?): File? =
        either { it.saveFile(title, suggestedName, type, owner) }

    override suspend fun chooseFolder(title: String, startIn: File?, owner: Window?): File? =
        either { it.chooseFolder(title, startIn, owner) }

    private suspend fun <T> either(ask: suspend (FlashFileDialogs) -> T): T =
        try {
            ask(system)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            // The type only: a message can hold a path.
            FlashLog.w("FileDialogs", "The system's file window is not available (${t.javaClass.simpleName}), using Java's")
            ask(fallback)
        }
}
