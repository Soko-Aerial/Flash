package com.transfer.flash.ui.chat

import com.transfer.flash.core.common.model.FlashChatWallpaper
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest

/** App-private JPEGs. Paths are always generated locally from validated SHA-256 digests. */
object FlashPhotoFiles {
    private val fileName = Regex("[a-f0-9]{64}\\.jpg")
    private val lock = Any()

    internal fun file(host: FlashPhotoHost, hash: String): File {
        require(FlashPhoto.digest.matches(hash))
        return File(host.directory, "$hash.jpg")
    }

    internal fun save(host: FlashPhotoHost, encode: (OutputStream) -> Unit): String = synchronized(lock) {
        val dir = File(host.directory)
        check(dir.isDirectory || dir.mkdirs())
        val temp = File.createTempFile("pending-", ".tmp", dir)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            java.security.DigestOutputStream(temp.outputStream().buffered(), digest).use(encode)
            check(temp.length() > 0)
            val hash = digest.digest().joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
            val destination = file(host, hash)
            // A restored or truncated file must be repairable by choosing the original again.
            if (destination.exists()) {
                val existing = MessageDigest.getInstance("SHA-256")
                destination.inputStream().buffered().use { input ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        existing.update(buffer, 0, read)
                    }
                }
                val fingerprint = existing.digest().joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
                if (fingerprint != hash) check(destination.delete())
            }
            if (!destination.exists()) check(temp.renameTo(destination))
            hash
        } finally {
            temp.delete()
        }
    }

    /** Run before importing. Ignore unrelated files, preserve the active and blurred variants. */
    fun cleanup(directory: File, global: FlashChatWallpaper, custom: String, overrides: String) = synchronized(lock) {
        val keep = mutableSetOf<String>()
        fun retain(value: String) {
            val photo = FlashPhoto.parse(value) ?: return
            keep += "${photo.hash}.jpg"
            photo.blurred?.let { keep += "$it.jpg" }
        }
        if (global == FlashChatWallpaper.Custom) retain(custom)
        FlashChatWallpaperCodec.decode(overrides).values.forEach { retain(it.custom) }
        directory.listFiles()?.forEach {
            val stale = it.name !in keep && fileName.matches(it.name)
            if (it.isFile && (stale || it.name.startsWith("pending-") && it.name.endsWith(".tmp"))) it.delete()
        }
    }
}
