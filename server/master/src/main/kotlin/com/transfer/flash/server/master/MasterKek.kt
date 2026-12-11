package com.transfer.flash.server.master

import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.security.SecureFiles
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.security.SecureRandom

/**
 * The master's key-encryption key (MASTER-MULTITENANT-PLAN §7.4): 32 random bytes in `<FLASH_MASTER_DATA_DIR>/master.kek`,
 * owner-only. Every secret the master keeps in `flash_master` (organisation root keys, tenant database passwords, master
 * admin authenticator seeds) is sealed under it with [SecretBox] and a context naming the row ([MasterSeal]).
 *
 * It is created once, by `master-init`, and never by `serve-master`: a master that starts without its key must stop rather
 * than make a new one, because a new key makes every sealed value unreadable.
 */
object MasterKek {
    const val FILE_NAME: String = "master.kek"
    const val SIZE_BYTES: Int = 32

    /** Writes a new key. Refuses when one exists (replacing it would lose every organisation's root key). */
    fun create(dataDir: Path, random: SecureRandom = SecureRandom()): Path {
        val file = dataDir.resolve(FILE_NAME)
        if (Files.exists(file)) throw MasterSetupException("$file already exists; refusing to replace the master key.")
        val key = ByteArray(SIZE_BYTES).also(random::nextBytes)
        try {
            SecureFiles.writeOwnerOnly(file, key)
        } finally {
            key.fill(0)
        }
        return file
    }

    /** Loads the key of [dataDir]. Throws [MasterSetupException] when it is missing, the wrong size or readable by others. */
    fun load(dataDir: Path): SecretBox {
        val file = dataDir.resolve(FILE_NAME)
        if (!Files.isRegularFile(file)) {
            throw MasterSetupException("$file is missing. Run `server master-init --data $dataDir` once, or restore the key from backup.")
        }
        if (!SecureFiles.isOwnerOnly(file)) {
            throw MasterSetupException("$file can be read by other users. Restrict it to the master's account (chmod 600) and start again.")
        }
        val bytes = try {
            Files.readAllBytes(file)
        } catch (e: IOException) {
            throw MasterSetupException("$file could not be read (${e.javaClass.simpleName}).", e)
        }
        try {
            if (bytes.size != SIZE_BYTES) {
                throw MasterSetupException("$file must hold exactly $SIZE_BYTES bytes, has ${bytes.size}. Restore it from backup.")
            }
            return SecretBox.ofKey(bytes)
        } finally {
            bytes.fill(0)
        }
    }
}

/** The sealing contexts (AAD) of the master's secrets: a value cannot be moved to another row or column (§7.3, §7.4). */
object MasterSeal {
    fun rootPrivateKey(orgId: Long): String = "flash-master-root-v1|$orgId"
    fun dbPassword(orgId: Long): String = "flash-master-dbpw-v1|$orgId"
    fun adminTotp(username: String): String = "flash-master-totp-v1|$username"

    /** A pool account's Cloudflare API token (INTERNET-CALLS-CLOUDFLARE-PLAN §4.5). */
    fun cfToken(cfId: Long): String = "flash-master-cf-token-v1|$cfId"

    /** The secret of the TURN key made for [orgId] in account [cfId] (§4.5). */
    fun cfTurnKey(orgId: Long, cfId: Long): String = "flash-master-cf-turnkey-v1|$orgId|$cfId"
}

/** The master cannot start or a master command cannot run; the message says what to do. */
class MasterSetupException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)
