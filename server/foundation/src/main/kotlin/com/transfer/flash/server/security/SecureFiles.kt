package com.transfer.flash.server.security

import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryFlag
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.attribute.PosixFilePermission

/** A secret file ([SecureFiles.readSecretFile]) is missing, empty or open to others. */
class SecretFileException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

/** Owner-only file helpers (POSIX mode 600, or an owner-only ACL on Windows/NTFS). */
object SecureFiles {

    /** Restricts an existing [path] to its owner. Throws [IOException] when the file system supports neither model. */
    fun restrictToOwner(path: Path) {
        val posix = Files.getFileAttributeView(path, PosixFileAttributeView::class.java)
        if (posix != null) {
            posix.setPermissions(setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE))
            return
        }
        val acl = Files.getFileAttributeView(path, AclFileAttributeView::class.java)
            ?: throw IOException("file system supports neither POSIX permissions nor ACLs: $path")
        acl.acl = privateAcl(Files.getOwner(path), inheritable = false)
    }

    /**
     * Makes [dir] and everything the hub creates in it from now on private to the hub's account (REV-03): POSIX mode 700; on NTFS an
     * inheritable ACL for the owner, SYSTEM and the Administrators group only (SYSTEM and Administrators stay so backup agents and an
     * administrator who has to repair the host keep working; every other user, including `Users` and `Everyone`, loses access).
     * Returns false (and logs nothing) when the file system or the account's rights do not allow it; the caller warns.
     */
    fun restrictDirectory(dir: Path): Boolean = try {
        Files.createDirectories(dir)
        val posix = Files.getFileAttributeView(dir, PosixFileAttributeView::class.java)
        if (posix != null) {
            posix.setPermissions(setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE))
            true
        } else {
            val view = Files.getFileAttributeView(dir, AclFileAttributeView::class.java)
            if (view == null) {
                false
            } else {
                view.acl = privateAcl(Files.getOwner(dir), inheritable = true)
                true
            }
        }
    } catch (_: IOException) {
        false
    } catch (_: UnsupportedOperationException) {
        false
    }

    /** Owner-only (plus SYSTEM and Administrators on NTFS) for one existing file; false when it could not be done. */
    fun restrictDataFile(path: Path): Boolean = try {
        val posix = Files.getFileAttributeView(path, PosixFileAttributeView::class.java)
        if (posix != null) {
            posix.setPermissions(setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE))
            true
        } else {
            val view = Files.getFileAttributeView(path, AclFileAttributeView::class.java)
            if (view == null) {
                false
            } else {
                view.acl = privateAcl(Files.getOwner(path), inheritable = false)
                true
            }
        }
    } catch (_: IOException) {
        false
    } catch (_: UnsupportedOperationException) {
        false
    }

    /** True when nobody but the owner (and, on NTFS, SYSTEM and Administrators) is granted access to [path]. */
    fun isPrivateToHubAccount(path: Path): Boolean {
        val posix = Files.getFileAttributeView(path, PosixFileAttributeView::class.java)
        if (posix != null) {
            return posix.readAttributes().permissions().none {
                it.name.startsWith("GROUP_") || it.name.startsWith("OTHERS_")
            }
        }
        val acl = Files.getFileAttributeView(path, AclFileAttributeView::class.java) ?: return false
        val owner = Files.getOwner(path).name.lowercase()
        return acl.acl.none { entry ->
            val name = entry.principal().name.lowercase()
            entry.type() == AclEntryType.ALLOW && name != owner && !name.endsWith("\\system") && !name.endsWith("\\administrators") &&
                name != "system" && name != "administrators"
        }
    }

    private val WINDOWS_ADMIN_PRINCIPALS = listOf("NT AUTHORITY\\SYSTEM", "BUILTIN\\Administrators")

    private fun privateAcl(owner: java.nio.file.attribute.UserPrincipal, inheritable: Boolean): List<AclEntry> {
        val lookup = java.nio.file.FileSystems.getDefault().userPrincipalLookupService
        val principals = buildList {
            add(owner)
            for (name in WINDOWS_ADMIN_PRINCIPALS) runCatching { lookup.lookupPrincipalByName(name) }.getOrNull()?.let { add(it) }
        }
        val flags = if (inheritable) setOf(AclEntryFlag.FILE_INHERIT, AclEntryFlag.DIRECTORY_INHERIT) else emptySet()
        return principals.map {
            AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(it).setFlags(*flags.toTypedArray())
                .setPermissions(AclEntryPermission.entries.toSet()).build()
        }
    }

    /**
     * The trimmed text of the secret file [path] that [envName] names (a password file). A file others can read is restricted to
     * its owner first; a file that is missing, empty or cannot be restricted throws [SecretFileException] with a sentence for the
     * operator. The text itself is never in an exception or a log.
     */
    fun readSecretFile(path: Path, envName: String): String {
        if (!Files.isRegularFile(path)) throw SecretFileException("$envName $path does not exist.")
        if (!isOwnerOnly(path)) {
            try {
                restrictToOwner(path)
            } catch (e: IOException) {
                throw SecretFileException("$envName $path is readable by others and could not be restricted.", e)
            }
        }
        val text = String(Files.readAllBytes(path), Charsets.UTF_8).trim()
        if (text.isEmpty()) throw SecretFileException("$envName $path is empty.")
        return text
    }

    /** True when only the owner can read [path]. */
    fun isOwnerOnly(path: Path): Boolean {
        val posix = Files.getFileAttributeView(path, PosixFileAttributeView::class.java)
        if (posix != null) {
            val perms = posix.readAttributes().permissions()
            return perms.none {
                it == PosixFilePermission.GROUP_READ || it == PosixFilePermission.GROUP_WRITE || it == PosixFilePermission.GROUP_EXECUTE ||
                    it == PosixFilePermission.OTHERS_READ || it == PosixFilePermission.OTHERS_WRITE || it == PosixFilePermission.OTHERS_EXECUTE
            }
        }
        return isPrivateToHubAccount(path)
    }

    /**
     * Writes [bytes] to [path] atomically: a sibling temp file is created owner-only BEFORE any content is written,
     * forced to disk, then moved over [path]. A reader never sees a half-written key, and the content is never world-readable.
     */
    fun writeOwnerOnly(path: Path, bytes: ByteArray) {
        val dir = path.toAbsolutePath().parent ?: throw IOException("no parent directory for $path")
        Files.createDirectories(dir)
        val tmp = Files.createTempFile(dir, path.fileName.toString(), ".tmp")
        try {
            restrictToOwner(tmp)
            java.nio.channels.FileChannel.open(tmp, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING).use { channel ->
                val buffer = java.nio.ByteBuffer.wrap(bytes)
                while (buffer.hasRemaining()) channel.write(buffer)
                // On disk before the rename (M3 §7.5): after a crash the file is the old one or the whole new one.
                channel.force(true)
            }
            try {
                Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING)
            }
            restrictToOwner(path)
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    /** Copies [path] to `<name>.bak-<millis>` (owner-only) and returns the backup, or null when [path] does not exist. */
    fun backup(path: Path, nowMs: Long = System.currentTimeMillis()): Path? {
        if (!Files.exists(path)) return null
        val bak = path.resolveSibling("${path.fileName}.bak-$nowMs")
        writeOwnerOnly(bak, Files.readAllBytes(path))
        return bak
    }
}
