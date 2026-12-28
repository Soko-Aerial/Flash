package com.transfer.flash.server.master

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * MTEN-R-014 (docs/testing/BUSINESS-RULES.md; multi-tenant review finding J1): master backups must never store
 * `master.kek` or unencrypted private keys / `data.key` / `join-links.key` on disk. `tools/master-test-server/backup.sh`
 * excludes `./master.kek`, streams the data directory through `openssl enc -aes-256-cbc -pbkdf2` into `data.tar.gz.enc`
 * using `master.kek` on fd 3, writes owner-only permissions (`umask 077` / `chmod 600`), and `restore-drill.sh` refuses
 * any backup that contains plaintext `data.tar.gz` or unencrypted key files.
 *
 * Expected tokens are literals from the requirement (J1 / ADR-395), not read from the scripts.
 * Mutation check: remove `--exclude=./master.kek` from `tools/master-test-server/backup.sh`.
 */
class MasterBackupScriptContractTest {

    private fun repoFile(relativePath: String): File {
        val base = generateSequence(File(System.getProperty("user.dir") ?: ".")) { it.parentFile }
            .first { File(it, relativePath).isFile }
        return File(base, relativePath)
    }

    @Test
    fun backupScriptExcludesMasterKekAndEncryptsDataArchiveWithPbkdf2() {
        val lines = repoFile("tools/master-test-server/backup.sh").readLines()
        val active = lines.filterNot { it.trimStart().startsWith("#") }.joinToString("\n")

        assertTrue(active.contains("umask 077"), "backup script must set umask 077")
        assertTrue(active.contains("--exclude=./master.kek"), "tar must exclude ./master.kek")
        assertTrue(active.contains("openssl enc -aes-256-cbc -pbkdf2"), "data archive must be encrypted with AES-256-CBC + PBKDF2")
        assertTrue(active.contains("-pass fd:3"), "passphrase must travel on fd:3, never on argv")
        assertTrue(active.contains("data.tar.gz.enc"), "encrypted archive must be named data.tar.gz.enc")
        assertTrue(active.contains("chmod 600 \"\$TMP/data.tar.gz.enc\""), "encrypted archive must be chmod 600")
        assertFalse(
            Regex("""(?<![A-Za-z0-9_.-])data\.tar\.gz(?!\.enc)""").containsMatchIn(active),
            "backup script must never create or checksum plaintext data.tar.gz",
        )
    }

    @Test
    fun restoreDrillRefusesPlaintextDataTarGzOrExposedKeysAndDecryptsWithMasterKek() {
        val lines = repoFile("tools/master-test-server/restore-drill.sh").readLines()
        val active = lines.filterNot { it.trimStart().startsWith("#") }.joinToString("\n")

        assertTrue(active.contains("[ ! -e \"\$BACKUP/data.tar.gz\" ]"), "drill must refuse plaintext data.tar.gz")
        assertTrue(active.contains("[ -f \"\$BACKUP/data.tar.gz.enc\" ]"), "drill must require data.tar.gz.enc")
        assertTrue(active.contains("gzip -t \"\$BACKUP/data.tar.gz.enc\""), "drill must reject unencrypted gzip disguised as .enc")
        assertTrue(active.contains("-name '*.pk8'"), "drill must reject plaintext .pk8 key files in backup dir")
        assertTrue(active.contains("-name 'data.key'"), "drill must reject plaintext data.key in backup dir")
        assertTrue(active.contains("openssl enc -d -aes-256-cbc -pbkdf2"), "drill must decrypt with AES-256-CBC + PBKDF2")
    }
}
