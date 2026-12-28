package com.transfer.flash.desktop

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/**
 * D2 (review 2026-12-17): expands what was dropped or opened into the files to send.
 *
 * Folders used to be walked with `walkTopDown()` on the AWT event thread, which follows symbolic links: a large tree froze
 * the window and a link back to a parent never finished. This walk runs off the UI thread (callers use `Dispatchers.IO`),
 * never follows a link (a link is skipped, so a loop cannot form), skips what it cannot read, and stops at [maxFiles].
 */
internal object DroppedFiles {

    /** One file to send: [relativeName] keeps the dropped folder's name as its first segment, with `/` separators. */
    data class Entry(val file: File, val relativeName: String, val sizeBytes: Long)

    data class Expansion(val entries: List<Entry>, val truncated: Boolean)

    const val MAX_FILES: Int = 10_000

    fun expand(roots: List<File>, maxFiles: Int = MAX_FILES): Expansion {
        val out = ArrayList<Entry>()
        var truncated = false
        for (root in roots) {
            if (out.size >= maxFiles) {
                truncated = true
                break
            }
            val path = root.toPath()
            val attrs = try {
                Files.readAttributes(path, BasicFileAttributes::class.java, java.nio.file.LinkOption.NOFOLLOW_LINKS)
            } catch (_: IOException) {
                continue
            } catch (_: SecurityException) {
                continue
            }
            when {
                attrs.isRegularFile -> out += Entry(root, root.name, attrs.size())
                attrs.isDirectory -> truncated = walk(path, root.name, out, maxFiles) || truncated
                // A link or special file at the top level was chosen by the person: send it if it resolves to a file.
                attrs.isSymbolicLink && root.isFile -> out += Entry(root, root.name, root.length())
                else -> Unit
            }
        }
        return Expansion(out, truncated)
    }

    /** Walks [dir] without following links; true when [maxFiles] cut it short. */
    private fun walk(dir: Path, rootName: String, out: MutableList<Entry>, maxFiles: Int): Boolean {
        var truncated = false
        try {
            Files.walkFileTree(
                dir,
                object : SimpleFileVisitor<Path>() {
                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        if (!attrs.isRegularFile) return FileVisitResult.CONTINUE
                        if (out.size >= maxFiles) {
                            truncated = true
                            return FileVisitResult.TERMINATE
                        }
                        val relative = dir.relativize(file).toString().replace('\\', '/')
                        out += Entry(file.toFile(), "$rootName/$relative", attrs.size())
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult = FileVisitResult.CONTINUE
                },
            )
        } catch (_: IOException) {
            // What was collected before the failure is still sent.
        } catch (_: SecurityException) {
        }
        return truncated
    }
}
