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
        val plain = runCatching { vault.unprotect(file.readBytes()) }.getOrNull()
        val join = try {
            plain?.let(PendingOrgJoin::decode)
        } finally {
            plain?.fill(0)
        }
        if (join == null) {
            FlashProbe.emit(OrgJoinFlow.PROBE, "step", "store", "result", "unreadable")
            runCatching { Files.deleteIfExists(file.toPath()) }
        }
        join
    }

    override suspend fun put(join: PendingOrgJoin): Unit = withContext(ioDispatcher) {
        val plain = PendingOrgJoin.encode(join)
        val blob = try {
            vault.protect(plain)
        } finally {
            plain.fill(0)
        }
        writeOwnerOnly(file, blob)
    }

    override suspend fun clear(): Unit = withContext(ioDispatcher) {
        Files.deleteIfExists(file.toPath())
        Unit
    }
}
