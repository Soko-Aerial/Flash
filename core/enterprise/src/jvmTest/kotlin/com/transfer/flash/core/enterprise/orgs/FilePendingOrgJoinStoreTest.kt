@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.enterprise.orgs

import com.transfer.flash.core.security.identity.IdentityKeyVault
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FilePendingOrgJoinStoreTest {
    private val dir: File = Files.createTempDirectory("org-join").toFile()
    private val file = File(dir, "org_join.bin")
    private val join = PendingOrgJoin(
        "https://flash.example", "acme", "Acme", "https://flash.example/o/acme", TestMaster.FINGERPRINT,
        "REQUESTREQUESTREQUEST1", "poll-secret-token", 1L, 2L, null,
    )

    /** A vault that reverses and flips bytes: enough to prove the file never holds the plain record. */
    private var failOpen = false
    private val vault = IdentityKeyVault(
        protectFn = { plain -> plain.reversedArray().map { (it.toInt() xor 0x5A).toByte() }.toByteArray() },
        unprotectFn = { blob ->
            check(!failOpen) { "another user's blob" }
            blob.map { (it.toInt() xor 0x5A).toByte() }.toByteArray().reversedArray()
        },
    )
    private val store = FilePendingOrgJoinStore(file, vault)

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    @Test
    fun aRecordIsSealedOnDiskAndReadBack() = runTest {
        assertNull(store.get())
        store.put(join)
        assertFalse(file.readText(Charsets.ISO_8859_1).contains("poll-secret-token"), "the token is never written in clear")
        assertEquals(join, FilePendingOrgJoinStore(file, vault).get())
        store.clear()
        assertFalse(file.exists())
        assertNull(store.get())
    }

    // F-05 (review 2026-12-17): one failed open is not proof the key is gone; the request survives a transient failure.
    @Test
    fun aTransientOpenFailureKeepsTheRequest() = runTest {
        store.put(join)
        failOpen = true
        assertNull(store.get())
        assertTrue(file.exists(), "kept after one failed launch")
        failOpen = false
        assertEquals(join, store.get(), "readable again once the vault answers")
        assertFalse(File(file.path + ".unreadable").exists(), "the failure count was reset")
    }

    @Test
    fun aRecordThatCannotBeOpenedOnThreeLaunchesIsNoneAndRemoved() = runTest {
        store.put(join)
        failOpen = true
        repeat(2) {
            assertNull(store.get())
            assertTrue(file.exists())
        }
        assertNull(store.get())
        assertFalse(file.exists())
        failOpen = false
        file.writeBytes(vault.protect("not a record".encodeToByteArray()))
        repeat(3) { assertNull(store.get()) }
        assertFalse(file.exists())
    }
}
