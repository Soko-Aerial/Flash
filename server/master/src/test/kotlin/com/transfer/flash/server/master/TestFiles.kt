package com.transfer.flash.server.master

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.attribute.PosixFilePermissions

/** Makes [file] readable by every user (POSIX 644, or an `Everyone` read entry on NTFS), whatever the platform. */
internal fun makeWorldReadable(file: Path) {
    Files.getFileAttributeView(file, PosixFileAttributeView::class.java)?.let {
        it.setPermissions(PosixFilePermissions.fromString("rw-r--r--"))
        return
    }
    val view = Files.getFileAttributeView(file, AclFileAttributeView::class.java) ?: error("no permission model on $file")
    val everyone = file.fileSystem.userPrincipalLookupService.lookupPrincipalByName("Everyone")
    view.acl = view.acl + AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(everyone)
        .setPermissions(AclEntryPermission.READ_DATA).build()
}
