@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.core.enterprise.orgs

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.enterprise.files.HubFileDisk
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Organisation logos on disk, keyed by their SHA-256 (§11.3): at most [maxFiles] files, the least recently used removed
 * first. A file is named by its hash and checked against it when read, so a damaged or swapped file is dropped instead of
 * shown. The use order is kept in a small index file, written when a logo is added and by [flush].
 */
@FlashInternalApi
public class OrgLogoCache(
    private val directory: String,
    private val maxFiles: Int = MAX_FILES,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val root = directory.trimEnd('/', '\\')
    private val lock = Mutex()

    /** Hashes from least to most recently used; loaded on first use. */
    private var order: ArrayDeque<String>? = null
    private var dirty = false

    /**
     * The path of the cached logo with [sha256] (64 lower hex), checked against its hash just now; null when it is not cached
     * or no longer matches its name (the file is then removed).
     */
    public suspend fun get(sha256: String): String? {
        if (!HASH.matches(sha256)) return null
        return withContext(ioDispatcher) {
            lock.withLock {
                val used = load()
                if (sha256 !in used) return@withLock null
                val bytes = runCatching { HubFileDisk.readAll(path(sha256), MasterDirectoryClient.MAX_LOGO_BYTES) }.getOrNull()
                if (bytes == null || MasterDirectoryClient.sha256Hex(bytes) != sha256) {
                    used.remove(sha256)
                    runCatching { HubFileDisk.delete(path(sha256)) }
                    dirty = true
                    return@withLock null
                }
                used.remove(sha256)
                used.addLast(sha256)
                dirty = true
                path(sha256)
            }
        }
    }

    /**
     * Stores [bytes], which the caller verified against [sha256], drops the oldest logos beyond [maxFiles], and returns the
     * stored file's path (null when it could not be written).
     */
    public suspend fun put(sha256: String, bytes: ByteArray): String? {
        if (!HASH.matches(sha256)) return null
        return withContext(ioDispatcher) {
            lock.withLock {
                val used = load()
                runCatching {
                    HubFileDisk.ensureDirectory(root)
                    HubFileDisk.replaceAtomically(path(sha256), bytes)
                }.onFailure { return@withLock null }
                used.remove(sha256)
                used.addLast(sha256)
                while (used.size > maxFiles) {
                    val oldest = used.removeFirst()
                    runCatching { HubFileDisk.delete(path(oldest)) }
                }
                saveIndex(used)
                path(sha256)
            }
        }
    }

    /** Writes the use order when reads changed it (called after a list page, and when the list closes). */
    public suspend fun flush() {
        withContext(ioDispatcher) {
            lock.withLock {
                val used = order ?: return@withLock
                if (dirty) saveIndex(used)
            }
        }
    }

    private fun load(): ArrayDeque<String> {
        order?.let { return it }
        val onDisk = runCatching { HubFileDisk.list(root) }.getOrDefault(emptyList())
            .filter { it.endsWith(SUFFIX) }
            .map { it.removeSuffix(SUFFIX) }
            .filter { HASH.matches(it) }
            .toSet()
        val indexed = runCatching { HubFileDisk.readAll(indexPath(), MAX_INDEX_BYTES) }.getOrNull()
            ?.decodeToString()?.lines()?.filter { it in onDisk }?.distinct().orEmpty()
        // Files the index does not know (an index lost in a crash) count as the oldest.
        val loaded = ArrayDeque((onDisk - indexed.toSet()).sorted() + indexed)
        order = loaded
        return loaded
    }

    private fun saveIndex(used: ArrayDeque<String>) {
        runCatching {
            HubFileDisk.ensureDirectory(root)
            HubFileDisk.replaceAtomically(indexPath(), used.joinToString("\n").encodeToByteArray())
            dirty = false
        }
    }

    private fun path(sha256: String): String = "$root/$sha256$SUFFIX"

    private fun indexPath(): String = "$root/$INDEX"

    public companion object {
        public const val MAX_FILES: Int = 200
        private const val SUFFIX = ".png"
        private const val INDEX = "index"
        private const val MAX_INDEX_BYTES = 64 * 1024
        private val HASH = Regex("^[0-9a-f]{64}$")
    }
}
