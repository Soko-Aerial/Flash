package com.transfer.flash.server.master

import com.transfer.flash.server.security.SecureFiles
import com.transfer.flash.server.security.hexToBytes
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** `master.kek` and the sealing of the master's secrets (MASTER-MULTITENANT-PLAN §7.4). */
class MasterKekTest {
    private val dir = Files.createTempDirectory("master-kek")

    @AfterTest
    fun cleanUp() {
        dir.toFile().deleteRecursively()
    }

    @Test
    fun theKeyIs32OwnerOnlyBytesAndIsNeverReplaced() {
        val file = MasterKek.create(dir)
        assertEquals(32, Files.size(file))
        assertTrue(SecureFiles.isOwnerOnly(file))
        val before = Files.readAllBytes(file)
        val refused = assertFailsWith<MasterSetupException> { MasterKek.create(dir) }
        assertTrue(refused.message!!.contains("refusing to replace"))
        assertContentEquals(before, Files.readAllBytes(file))
    }

    @Test
    fun aMissingShortLongOrSharedKeyStopsTheMaster() {
        assertTrue(assertFailsWith<MasterSetupException> { MasterKek.load(dir) }.message!!.contains("master-init"))
        val file = dir.resolve(MasterKek.FILE_NAME)
        for (size in listOf(0, 31, 33, 44)) {
            SecureFiles.writeOwnerOnly(file, ByteArray(size))
            assertTrue(assertFailsWith<MasterSetupException>("size $size") { MasterKek.load(dir) }.message!!.contains("exactly 32 bytes"))
        }
        SecureFiles.writeOwnerOnly(file, ByteArray(32))
        MasterKek.load(dir)
        makeWorldReadable(file)
        assertTrue(assertFailsWith<MasterSetupException> { MasterKek.load(dir) }.message!!.contains("other users"))
    }

    @Test
    fun theSealedFormIsNonceCiphertextTagAsInTheNistGcmVectors() {
        // NIST GCM specification, test cases 13 and 14: 256-bit zero key, zero 96-bit IV, no AAD (an empty context).
        SecureFiles.writeOwnerOnly(dir.resolve(MasterKek.FILE_NAME), ByteArray(32))
        val kek = MasterKek.load(dir)
        val iv = ByteArray(12)
        assertContentEquals(ByteArray(0), kek.openBytes(iv + "530f8afbc74536b9a963b4f1c4cb738b".hexToBytes(), ""))
        assertContentEquals(
            ByteArray(16),
            kek.openBytes(iv + "cea7403d4d606b6e074ec5d3baf39d18d0d1c8a799996bf0265b98b5d48ab919".hexToBytes(), ""),
        )
    }

    @Test
    fun aSealedSecretOpensOnlyInItsOwnRowWithItsOwnKey() {
        MasterKek.create(dir)
        val kek = MasterKek.load(dir)
        val secret = "db-password-of-org-7".toByteArray()
        val sealed = kek.sealBytes(secret, MasterSeal.dbPassword(7))
        assertContentEquals(secret, kek.openBytes(sealed, MasterSeal.dbPassword(7)))
        assertNotEquals(sealed.toList(), kek.sealBytes(secret, MasterSeal.dbPassword(7)).toList(), "a fresh nonce each time")

        assertFailsWith<SecurityException>("another organisation") { kek.openBytes(sealed, MasterSeal.dbPassword(8)) }
        assertFailsWith<SecurityException>("another column") { kek.openBytes(sealed, MasterSeal.rootPrivateKey(7)) }
        for (index in listOf(0, 11, 12, sealed.size - 1)) {
            val tampered = sealed.copyOf().also { it[index] = (it[index].toInt() xor 1).toByte() }
            assertFailsWith<SecurityException>("byte $index flipped") { kek.openBytes(tampered, MasterSeal.dbPassword(7)) }
        }
        val other = Files.createTempDirectory("master-kek-other")
        try {
            MasterKek.create(other)
            assertFailsWith<SecurityException>("another master's key") { MasterKek.load(other).openBytes(sealed, MasterSeal.dbPassword(7)) }
        } finally {
            other.toFile().deleteRecursively()
        }
    }

    @Test
    fun everyContextNamesItsRow() {
        assertEquals("flash-master-root-v1|12", MasterSeal.rootPrivateKey(12))
        assertEquals("flash-master-dbpw-v1|12", MasterSeal.dbPassword(12))
        assertEquals("flash-master-totp-v1|ops", MasterSeal.adminTotp("ops"))
    }
}
