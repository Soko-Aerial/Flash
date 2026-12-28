@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.desktop

import com.transfer.flash.core.common.logging.FlashLog
import com.transfer.flash.ui.transfers.FlashTransferItemUi
import java.awt.Desktop
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URLConnection
import java.nio.file.Files
import java.nio.file.FileAlreadyExistsException

/**
 * Desktop stubs for the 6 Android-only helpers in `:app`'s `MainActivity.kt` (Phase 21,
 * sub-step 21-4 — the phase file's Step 5, adapted to the symbols that actually exist).
 *
 * Minimal implementations that make the desktop window compile and function for the core
 * transfer flow. Sharing/gallery polish is deliberately deferred (the phase's own Do-NOT).
 */
internal object DesktopHelpers {

    /**
     * Resolves an absolute path or file: URI to a java.io.File, handling URL-encoding and platform schemes.
     */
    fun resolveFile(path: String?): File? {
        if (path.isNullOrBlank()) return null
        return runCatching {
            when {
                path.startsWith("file:", ignoreCase = true) -> {
                    try {
                        File(URI(path))
                    } catch (_: Exception) {
                        try {
                            File(URI(path.replace(" ", "%20")))
                        } catch (_: Exception) {
                            var clean = path.replaceFirst(Regex("^file:", RegexOption.IGNORE_CASE), "")
                            if (clean.startsWith("///")) {
                                clean = clean.substring(2)
                            } else if (clean.startsWith("//")) {
                                clean = clean.substring(1)
                            }
                            if (clean.matches(Regex("^/[A-Za-z]:.*"))) {
                                clean = clean.substring(1)
                            }
                            val decoded = runCatching { java.net.URLDecoder.decode(clean, "UTF-8") }.getOrDefault(clean)
                            File(decoded)
                        }
                    }
                }
                path.startsWith("content://") -> null // Android-only scheme
                else -> File(path)
            }
        }.getOrNull()
    }

    /**
     * Builds the OS-native command to reveal [file] in its file manager.
     * On Windows, paths without whitespace pass `/select,<path>` as a single token so Explorer does
     * not misinterpret a space after the comma; paths with whitespace pass `/select,` and canonical path.
     */
    internal fun buildRevealCommand(osName: String, file: File): List<String>? {
        val os = osName.lowercase()
        val targetPath = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
        return when {
            os.contains("win") -> {
                if (targetPath.none { it.isWhitespace() }) {
                    listOf("explorer.exe", "/select,$targetPath")
                } else {
                    listOf("explorer.exe", "/select,", targetPath)
                }
            }
            os.contains("mac") -> listOf("open", "-R", targetPath)
            else -> {
                val dir = file.parentFile ?: file
                val dirPath = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
                listOf("xdg-open", dirPath)
            }
        }
    }

    /**
     * Opens the system file manager with [file] selected and highlighted on Windows/macOS,
     * or opens the containing directory on Linux.
     */
    fun revealInFileManager(file: File) {
        if (!file.exists()) return
        val os = System.getProperty("os.name", "")
        val command = buildRevealCommand(os, file)
        val success = runCatching {
            when {
                os.lowercase().contains("win") || os.lowercase().contains("mac") -> {
                    if (command != null) {
                        ProcessBuilder(command).start()
                        true
                    } else false
                }
                os.contains("linux") -> {
                    val fileUri = file.toURI().toString()
                    val dbusSuccess = runCatching {
                        val process = ProcessBuilder(
                            "dbus-send",
                            "--session",
                            "--dest=org.freedesktop.FileManager1",
                            "--type=method_call",
                            "/org/freedesktop/FileManager1",
                            "org.freedesktop.FileManager1.ShowItems",
                            "array:string:$fileUri",
                            "string:"
                        ).start()
                        process.waitFor(2, java.util.concurrent.TimeUnit.SECONDS) && process.exitValue() == 0
                    }.getOrDefault(false)
                    if (!dbusSuccess && Desktop.isDesktopSupported()) {
                        Desktop.getDesktop().open(file.parentFile ?: file)
                    }
                    true
                }
                else -> {
                    if (Desktop.isDesktopSupported()) {
                        runCatching {
                            Desktop.getDesktop().open(file.parentFile ?: file)
                            true
                        }.getOrElse {
                            if (command != null) {
                                ProcessBuilder(command).start()
                                true
                            } else false
                        }
                    } else if (command != null) {
                        ProcessBuilder(command).start()
                        true
                    } else false
                }
            }
        }.getOrDefault(false)

        if (!success && Desktop.isDesktopSupported()) {
            runCatching { Desktop.getDesktop().open(file.parentFile ?: file) }
        }
    }

    /**
     * Reveals the transferred file in the system file manager (e.g. Windows Explorer with /select).
     */
    fun shareTransferredFile(item: FlashTransferItemUi) {
        val file = resolveFile(item.localPath) ?: return
        revealInFileManager(file)
    }

    /**
     * Desktop MIME guesser — uses shared FlashMimeTypes table with URLConnection fallback.
     */
    fun guessMimeType(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "")
        return com.transfer.flash.core.messaging.util.FlashMimeTypes.fromExtension(ext)
            ?: URLConnection.guessContentTypeFromName(fileName)
            ?: "*/*"
    }

    /**
     * Desktop URI resolver — replaces FileProvider-based URI resolution. Accepts an absolute
     * path, or a `file:` URI, and returns a `java.net.URI`.
     */
    fun resolveShareableUri(ref: String?): URI? {
        if (ref.isNullOrBlank()) return null
        return runCatching {
            when {
                ref.startsWith("file:", ignoreCase = true) -> URI(ref)
                ref.startsWith("content://") -> null // Android-only scheme; no desktop equivalent
                else -> File(ref).toURI()
            }
        }.getOrNull()
    }

    /**
     * Desktop share — opens the file with the system default application (replaces
     * `Intent.ACTION_SEND`).
     */
    fun shareImageUri(ref: String?, mimeType: @Suppress("UNUSED_PARAMETER") String) {
        val file = resolveFile(ref) ?: return
        if (!file.exists() || !Desktop.isDesktopSupported()) return
        runCatching { Desktop.getDesktop().open(file) }
    }

    /**
     * Resolves the target file extension for saving media into the downloads gallery folder,
     * preserving video/audio/image extensions from [mimeType] (or [sourceFileName] when MIME is
     * generic) instead of defaulting non-images to `.jpg`.
     */
    internal fun resolveGalleryExtension(
        mimeType: String,
        sourceFileName: String? = null,
    ): String {
        val normalized = mimeType.substringBefore(';').trim().lowercase()
        val fromMime = when (normalized) {
            "video/mp4", "video/m4v" -> "mp4"
            "video/webm" -> "webm"
            "video/quicktime" -> "mov"
            "video/x-matroska" -> "mkv"
            "video/3gpp" -> "3gp"
            "video/x-msvideo" -> "avi"
            "audio/mp4", "audio/m4a", "audio/aac" -> "m4a"
            "audio/mpeg", "audio/mp3" -> "mp3"
            "audio/wav", "audio/x-wav" -> "wav"
            "audio/ogg" -> "ogg"
            "audio/flac" -> "flac"
            "audio/webm" -> "weba"
            "image/jpeg", "image/jpg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            "image/heic" -> "heic"
            "image/heif" -> "heif"
            "image/bmp" -> "bmp"
            "image/avif" -> "avif"
            else -> null
        }
        if (fromMime != null) return fromMime
        val fromName = sourceFileName
            ?.substringAfterLast('.', "")
            ?.trim()
            ?.lowercase()
            ?.takeIf { it.isNotEmpty() && it.all(Char::isLetterOrDigit) }
        if (fromName != null) return fromName
        return when {
            normalized.startsWith("video/") -> "mp4"
            normalized.startsWith("audio/") -> "m4a"
            else -> "jpg"
        }
    }

    /**
     * Desktop "save to gallery" — copies the file to `~/Downloads/Flash/` (the closest
     * equivalent to Android's MediaStore; the phase's Do-NOT explicitly blesses this).
     */
    fun saveImageToGallery(
        ref: String?,
        mimeType: String,
        targetDir: File = File(System.getProperty("user.home"), "Downloads/Flash"),
    ) {
        val source = resolveFile(ref) ?: return
        if (!source.exists()) return

        targetDir.mkdirs()
        val ext = resolveGalleryExtension(mimeType, source.name)
        // R-20: a millisecond name with REPLACE_EXISTING let two saves in one millisecond overwrite each other. Take the
        // first free name instead (CREATE_NEW never overwrites) and say in the log when the copy fails.
        val stamp = System.currentTimeMillis()
        runCatching {
            var attempt = 0
            while (true) {
                val name = if (attempt == 0) "flash_$stamp.$ext" else "flash_${stamp}_$attempt.$ext"
                val target = File(targetDir, name)
                try {
                    Files.copy(source.toPath(), target.toPath())
                    return
                } catch (_: FileAlreadyExistsException) {
                    if (++attempt > MAX_SAVE_NAME_ATTEMPTS) throw IOException("no free name for $name")
                }
            }
        }.onFailure { error ->
            FlashLog.w("STORAGE", "save image to ${targetDir.path} failed (${error.message ?: error::class.java.simpleName})")
        }
    }

    private const val MAX_SAVE_NAME_ATTEMPTS = 1_000

    /**
     * Desktop attachment opener — replaces `Intent.ACTION_VIEW` + FileProvider: opens the
     * file with the system default application.
     *
     * Returns `null` on success or a user-facing reason when the file is missing, moved, or could
     * not be opened (ERROR-1121).
     */
    fun openAttachment(path: String?, mimeType: @Suppress("UNUSED_PARAMETER") String): String? {
        val file = resolveFile(path)
            ?: return "File is no longer available — it may have been moved or deleted."
        if (!file.exists()) {
            return "File not found — it may have been moved or deleted."
        }
        if (!Desktop.isDesktopSupported()) {
            return "Opening files is not supported on this desktop."
        }
        if (runsAsProgram(file.name)) {
            // D7: a received program or script would run on click. Show it in its folder instead; the person decides.
            val shown = runCatching {
                val desktop = Desktop.getDesktop()
                if (desktop.isSupported(Desktop.Action.BROWSE_FILE_DIR)) desktop.browseFileDirectory(file) else desktop.open(file.parentFile)
            }.isSuccess
            return if (shown) programNotOpenedMessage(file.name) else "Flash doesn't run programs it received. ${file.name} is in ${file.parent}."
        }
        return runCatching {
            Desktop.getDesktop().open(file)
            null
        }.getOrElse { error ->
            FlashLog.w("STORAGE", "openAttachment failed for ${file.name}: ${error.message ?: error::class.java.simpleName}")
            "Couldn't open ${file.name}."
        }
    }

    /**
     * D7: names the system would run rather than open: programs, installers, scripts and shortcuts on Windows, macOS and
     * Linux. Matched on every extension of the name, so `report.pdf.exe` and `notes.txt.lnk` count. A false positive
     * only means the file is shown in its folder instead of opened.
     */
    internal fun runsAsProgram(fileName: String): Boolean {
        val parts = fileName.trim().trimEnd('.', ' ').lowercase().split('.')
        if (parts.size < 2) return false
        return parts.drop(1).any { it in PROGRAM_EXTENSIONS }
    }

    internal fun programNotOpenedMessage(fileName: String): String =
        "Flash doesn't run programs it received. $fileName is shown in its folder; open it from there only if you trust the sender."

    private val PROGRAM_EXTENSIONS: Set<String> = setOf(
        // Windows
        "exe", "com", "bat", "cmd", "ps1", "psm1", "msi", "msp", "msix", "appx", "scr", "pif", "cpl", "msc", "vbs", "vbe",
        "js", "jse", "wsf", "wsh", "hta", "lnk", "url", "reg", "inf", "scf", "jar", "application", "gadget", "chm",
        // macOS
        "app", "command", "pkg", "mpkg", "workflow", "terminal", "scpt",
        // Linux and Unix
        "sh", "bash", "zsh", "run", "bin", "appimage", "desktop", "deb", "rpm", "py", "pl",
    )

    // ---- received-storage helpers (Settings tab; `:app` scans DiscoveryEngineHolder's root,
    // the desktop equivalent scans DesktopEngine's received root) ----

    /**
     * The entries "Clear received files" may delete and the size card may count (brutal-review F8).
     *
     * The received folder is the user's "Save location": it can be `Downloads` or `Desktop`, so it is NOT all Flash's. Only
     * what the receive pipelines recorded in [DesktopEngine.receivedManifest] counts. The one exception is Flash's own default
     * folder (`~/FlashReceived`), where everything is Flash's and files received before the manifest existed are cleared too.
     */
    internal fun ownedReceivedEntries(engine: DesktopEngine): List<File> {
        val root = engine.receivedDirectory
        if (!root.exists()) return emptyList()
        val recorded = engine.receivedManifest.entriesUnder(root)
        if (!engine.receivedRootIsFlashsOwn) return recorded
        return root.listFiles()?.toList().orEmpty()
    }

    data class ClearReceivedResult(val deletedCount: Int, val failedCount: Int)

    fun clearReceivedFiles(engine: DesktopEngine): ClearReceivedResult {
        // Asks the ENGINE for its root. This used to re-derive `~/FlashReceived` from the user home,
        // which silently ignored `DesktopEngine(receivedRoot = …)` — the constructor every desktop
        // test uses — so it reported and cleared a directory the engine was not writing to.
        val owned = ownedReceivedEntries(engine)
        val deleted = ArrayList<File>(owned.size)
        var failedCount = 0
        for (entry in owned) {
            val removed = runCatching {
                entry.deleteRecursively() && !entry.exists()
            }.getOrDefault(false) || !entry.exists()
            if (removed) {
                deleted.add(entry)
            } else {
                failedCount++
            }
        }
        // ERROR-1119: only forget files that were actually deleted; keep locked/in-use files in the
        // ownership manifest so storage totals remain accurate and a later clear can retry them.
        if (deleted.isNotEmpty()) {
            engine.receivedManifest.forget(deleted)
        }
        return ClearReceivedResult(deletedCount = deleted.size, failedCount = failedCount)
    }

    /**
     * Total bytes of the received files Flash owns (see [ownedReceivedEntries]), or 0 when there are none.
     *
     * Blocking directory walk — call it off the UI thread. Mirrors what `:app` gets from its
     * MediaStore-backed scan; there is no equivalent index on desktop, so the filesystem plus the engine's manifest is the
     * index. The figure is exactly the set a clear would delete, so the confirmation dialog does not overstate it.
     *
     * Answers 0 rather than null on an empty directory **on purpose**: the Settings card's clear
     * control is enabled only for a `totalBytes != null && > 0` scan (see
     * `FlashStorageMath.canClearReceivedFiles`), so `0` is what renders "No received files" with the
     * control correctly disabled. Returning null would instead print "Storage usage unavailable",
     * which is a claim about a failure that did not happen.
     */
    fun receivedFilesBytes(engine: DesktopEngine): Long =
        runCatching {
            ownedReceivedEntries(engine).sumOf { entry -> entry.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
        }.getOrDefault(0L)
}
