package com.transfer.flash.ui.shims

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import java.awt.EventQueue
import java.awt.Window
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import kotlinx.coroutines.suspendCancellableCoroutine

/** One entry of a file window's type list. [extensions] are lower case and have no dot. */
public data class FlashFileType(
    public val label: String,
    public val extensions: List<String>,
)

/**
 * The file windows of a desktop host (ADR-411).
 *
 * **The app stays usable while one is open on Linux**, so a caller must decide what the file is for (which chat, which
 * device) before it asks, not after the answer.
 */
public interface FlashFileDialogs {
    /** The chosen files, or an empty list when the person cancelled. The type list always ends with "All files". */
    public suspend fun openFiles(
        title: String,
        type: FlashFileType? = null,
        multiple: Boolean = false,
        owner: Window? = null,
    ): List<File>

    /** Where to save, or null when the person cancelled. */
    public suspend fun saveFile(
        title: String,
        suggestedName: String,
        type: FlashFileType? = null,
        owner: Window? = null,
    ): File?

    /** The chosen folder, or null when the person cancelled. */
    public suspend fun chooseFolder(title: String, startIn: File? = null, owner: Window? = null): File?
}

/** The file windows this host offers. A host that installs none gets [FlashSwingFileDialogs]. */
public val LocalFlashFileDialogs: ProvidableCompositionLocal<FlashFileDialogs> =
    staticCompositionLocalOf { FlashSwingFileDialogs }

/** Java's own file window: old-looking, but it works on every desktop without help from the system. */
public object FlashSwingFileDialogs : FlashFileDialogs {
    override suspend fun openFiles(title: String, type: FlashFileType?, multiple: Boolean, owner: Window?): List<File> =
        show {
            val chooser = chooser(title, type).apply { isMultiSelectionEnabled = multiple }
            if (chooser.showOpenDialog(owner) != JFileChooser.APPROVE_OPTION) {
                emptyList()
            } else {
                chooser.selectedFiles.orEmpty().toList().ifEmpty { listOfNotNull(chooser.selectedFile) }
            }
        }

    override suspend fun saveFile(title: String, suggestedName: String, type: FlashFileType?, owner: Window?): File? =
        show {
            val chooser = chooser(title, type).apply { selectedFile = File(suggestedName) }
            if (chooser.showSaveDialog(owner) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
        }

    override suspend fun chooseFolder(title: String, startIn: File?, owner: Window?): File? = show {
        val chooser = chooser(title, null).apply {
            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
            currentDirectory = startIn
        }
        if (chooser.showOpenDialog(owner) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
    }

    private fun chooser(title: String, type: FlashFileType?) = JFileChooser().apply {
        dialogTitle = title
        fileSelectionMode = JFileChooser.FILES_ONLY
        // "All files" stays in the list: a file with an unusual extension must not be out of reach.
        if (type != null) fileFilter = FileNameExtensionFilter(type.label, *type.extensions.toTypedArray())
    }

    /**
     * Shows the window in an event of its own. It is modal and runs the event loop itself, so opening it inside the
     * coroutine's own turn would hold up every other coroutine of the Compose scope until it closed.
     */
    private suspend fun <T> show(block: () -> T): T = suspendCancellableCoroutine { waiting ->
        EventQueue.invokeLater { if (waiting.isActive) waiting.resumeWith(runCatching(block)) }
    }
}
