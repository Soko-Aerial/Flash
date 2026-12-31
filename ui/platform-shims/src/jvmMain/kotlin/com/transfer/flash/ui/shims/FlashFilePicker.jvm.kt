package com.transfer.flash.ui.shims

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Opens the host's own file window ([LocalFlashFileDialogs], ADR-411).
 *
 * Never `java.awt.FileDialog`: its only filter hook is `setFilenameFilter`, which **Windows ignores outright**, so the
 * composer's Gallery and Audio filters would turn into "all files" with no warning.
 *
 * The window belongs to the screen that opened it. Leaving the screen drops the answer, so a file can never be added to
 * a chat opened in the meantime.
 */
@Composable
public actual fun rememberFlashFilePickerLauncher(
    onPicked: (FlashPickedFile) -> Unit,
): FlashFilePickerLauncher {
    val dialogs = LocalFlashFileDialogs.current
    val owner = LocalFlashHostWindow.current
    val scope = rememberCoroutineScope()
    return remember(onPicked, dialogs, owner, scope) {
        object : FlashFilePickerLauncher {
            override fun launch(mimeTypes: List<String>) {
                scope.launch {
                    val type = fileTypeFor(mimeTypes)
                    val title = type?.let { "Choose ${it.label.lowercase()}" } ?: "Choose files"
                    dialogs.openFiles(title, type, multiple = true, owner = owner).toPicked().forEach(onPicked)
                }
            }
        }
    }
}

/** The ordinary files of an answer, as the chat takes them. */
internal suspend fun List<File>.toPicked(): List<FlashPickedFile> = withContext(Dispatchers.IO) {
    filter { it.isFile }.map { file ->
        // `File.toURI()` yields `file:/C:/…`, the same shape `FlashVoiceRecorder` produces from `Uri.fromFile` on
        // Android, so both sides of the seam speak URIs.
        FlashPickedFile(uri = file.toURI().toString(), name = file.name, size = file.length())
    }
}

/**
 * Translates the Android MIME filter into the file name extensions a desktop file window filters by.
 *
 * Returns `null` when everything is acceptable — the all-files MIME type, an empty list, or a MIME
 * type this mapping does not recognise. Returning `null` (no filter) rather than an empty filter is
 * the safe direction: an unrecognised type must never hide files.
 *
 * `internal` so `jvmTest` can assert the mapping without opening a modal dialog.
 */
internal fun fileTypeFor(mimeTypes: List<String>): FlashFileType? {
    if (mimeTypes.isEmpty() || mimeTypes.any { it == "*/*" }) return null
    val extensions = LinkedHashSet<String>()
    for (mimeType in mimeTypes) {
        val mapped = EXTENSIONS_BY_MIME[mimeType.lowercase()]
            // A concrete type such as `image/png` maps to its own subtype, which is the extension for
            // every format Flash actually sends.
            ?: mimeType.substringAfterLast('/').takeIf { it.isNotBlank() && it != "*" }?.let { setOf(it) }
            ?: return null
        extensions += mapped
    }
    if (extensions.isEmpty()) return null
    val label = LABELS[mimeTypes.map { it.lowercase() }.toSet()] ?: extensions.joinToString(", ") { "*.$it" }
    return FlashFileType(label, extensions.toList())
}

/** What the person reads in the window's type list. */
private val LABELS: Map<Set<String>, String> = mapOf(
    setOf("image/*", "video/*") to "Photos and videos",
    setOf("image/*") to "Photos",
    setOf("video/*") to "Videos",
    setOf("audio/*") to "Audio files",
)

/**
 * The three wildcard families the composer asks for. Kept explicit rather than derived from
 * `MimetypesFileTypeMap`, whose default table is a stub on most JREs and answers
 * `application/octet-stream` for `.m4a` — the extension a Flash voice note actually uses.
 */
private val EXTENSIONS_BY_MIME: Map<String, Set<String>> = mapOf(
    "image/*" to setOf("jpg", "jpeg", "png", "gif", "bmp", "webp", "heic", "heif"),
    "video/*" to setOf("mp4", "m4v", "mkv", "webm", "mov", "avi", "3gp"),
    "audio/*" to setOf("mp3", "m4a", "aac", "wav", "ogg", "opus", "flac", "amr"),
)
