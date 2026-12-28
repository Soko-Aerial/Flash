package com.transfer.flash.core.enterprise.orgs

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.logging.FlashProbe
import com.transfer.flash.core.security.enterprise.writeOwnerOnly
import com.transfer.flash.core.security.identity.IdentityKeyVault
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files

/**
 * [PendingOrgJoinStore] for the desktop. The record (with its poll token) is protected by the same vault as the device
 * identity ([IdentityKeyVault]: Windows DPAPI, the keyring or key file on Linux) and written owner-only, whole, through a
 * temporary file. Stronger than the plain enterprise trust store on purpose (MASTER-MULTITENANT-PLAN §15, M7 decision 4).
 *
 * A file that cannot be opened (copied from another account or machine, damaged) is removed and reported as none.
 */
@FlashInternalApi
public class FilePendingOrgJoinStore(
    private val file: File,
    private val vault: IdentityKeyVault,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : PendingOrgJoinStore {

    override suspend fun get(): PendingOrgJoin? = withContext(ioDispatcher) {
        if (Files.notExists(file.toPath())) return@withContext null
        val join = openOnce() ?: run {
            kotlinx.coroutines.delay(RETRY_DELAY_MS)
            openOnce()
        }
        // F-05: one failed open (a locked or busy key vault) is not proof the key is gone; delete only after
        // [UNREADABLE_LIMIT] launches in a row could not open it.
        val counter = File(file.path + ".unreadable")
        if (join == null) {
            val failures = (runCatching { counter.readText().trim().toInt() }.getOrDefault(0)) + 1
            FlashProbe.emit(OrgJoinFlow.PROBE, "step", "store", "result", "unreadable", "count", failures)
            if (failures >= UNREADABLE_LIMIT) {
                runCatching { Files.deleteIfExists(file.toPath()) }
                runCatching { Files.deleteIfExists(counter.toPath()) }
            } else {
                runCatching { counter.writeText(failures.toString()) }
            }
        } else {
            runCatching { Files.deleteIfExists(counter.toPath()) }
        }
        join
    }

    private fun openOnce(): PendingOrgJoin? {
        val plain = runCatching { vault.unprotect(file.readBytes()) }.getOrNull() ?: return null
        return try {
            runCatching { PendingOrgJoin.decode(plain) }.getOrNull()
        } finally {
            plain.fill(0)
        }
    }

    override suspend fun put(join: PendingOrgJoin): Unit = withContext(ioDispatcher) {
        val plain = PendingOrgJoin.encode(join)
        val blob = try {
            vault.protect(plain)
        } finally {
            plain.fill(0)
        }
        writeOwnerOnly(file, blob)
        runCatching { Files.deleteIfExists(File(file.path + ".unreadable").toPath()) }
    }

    override suspend fun clear(): Unit = withContext(ioDispatcher) {
        Files.deleteIfExists(file.toPath())
        runCatching { Files.deleteIfExists(File(file.path + ".unreadable").toPath()) }
        Unit
    }

    private companion object {
        /** F-05: launches in a row that could not open the record before it is treated as lost. */
        const val UNREADABLE_LIMIT: Int = 3
        const val RETRY_DELAY_MS: Long = 250L
    }
}
