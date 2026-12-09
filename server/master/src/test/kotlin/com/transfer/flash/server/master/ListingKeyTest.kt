package com.transfer.flash.server.master

import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.server.auth.generateEcKeyPair
import com.transfer.flash.server.auth.toBase64Spki
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The listing signing key `serve-master` loads (MASTER-MULTITENANT-PLAN §8.1): never made at start, refused when damaged. */
class ListingKeyTest {
    private val dir = Files.createTempDirectory("master-listing")

    @AfterTest
    fun cleanUp() {
        dir.toFile().deleteRecursively()
    }

    @Test
    fun theKeyMasterInitWroteIsTheOneLoaded() {
        MasterCommands.init(dir, PrintStream(ByteArrayOutputStream()))
        val pub = Base64.getDecoder().decode(Files.readString(dir.resolve(MasterCommands.LISTING_PUB)).trim())
        val key = ListingKey.load(dir)
        val signature = java.security.Signature.getInstance("SHA256withECDSA").run { initSign(key); update(byteArrayOf(1, 2, 3)); sign() }
        val verifies = java.security.Signature.getInstance("SHA256withECDSA").run {
            initVerify(java.security.KeyFactory.getInstance("EC").generatePublic(java.security.spec.X509EncodedKeySpec(pub)))
            update(byteArrayOf(1, 2, 3))
            verify(signature)
        }
        assertTrue(verifies)
    }

    @Test
    fun aMissingKeyIsNeverReplacedAndStopsTheMaster() {
        val refused = assertFailsWith<MasterSetupException> { ListingKey.load(dir) }
        assertTrue(refused.message!!.contains("master-init"), refused.message)
        assertTrue(Files.list(dir).use { it.count() } == 0L, "nothing was written")
    }

    @Test
    fun aHalfPairAMismatchedPairOrASharedKeyStopsTheMaster() {
        MasterCommands.init(dir, PrintStream(ByteArrayOutputStream()))
        val pubFile = dir.resolve(MasterCommands.LISTING_PUB)
        val original = Files.readAllBytes(pubFile)

        Files.delete(pubFile)
        assertTrue(assertFailsWith<MasterSetupException> { ListingKey.load(dir) }.message!!.contains("cannot be used"))

        Files.writeString(pubFile, FlashCrypto.generateEcKeyPair().toBase64Spki())
        assertTrue(assertFailsWith<MasterSetupException> { ListingKey.load(dir) }.message!!.contains("cannot be used"))

        Files.write(pubFile, original)
        ListingKey.load(dir)
        makeWorldReadable(dir.resolve(MasterCommands.LISTING_PRIV))
        assertTrue(assertFailsWith<MasterSetupException> { ListingKey.load(dir) }.message!!.contains("other users"))
        assertContentEquals(original, Files.readAllBytes(pubFile), "the key files are never rewritten")
    }
}
