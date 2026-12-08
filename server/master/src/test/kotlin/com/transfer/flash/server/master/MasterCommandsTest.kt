package com.transfer.flash.server.master

import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.server.auth.KeyFiles
import com.transfer.flash.server.auth.sha256FingerprintHex
import com.transfer.flash.server.auth.toBase64Spki
import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.security.SecureFiles
import com.transfer.flash.server.security.Totp
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** `master-init` and `master-admin-add` (MASTER-MULTITENANT-PLAN §7.1, MTEN-04). */
class MasterCommandsTest {
    private val dir = Files.createTempDirectory("master-cmd").resolve("master")
    private val db = freshMasterDatabase()
    private var now = 1_765_000_000_000L
    private val auth = MasterAuth(db.also { MasterStore(it) }, SecretBox.ofKey(ByteArray(32)), clock = { now }, passwordIterations = 1000)
    private val audit = MasterAudit(db) { now }

    @AfterTest
    fun cleanUp() {
        db.close()
        dir.parent.toFile().deleteRecursively()
    }

    /** Answers scripted in order; a code answer is computed from the URI the command printed. */
    private inner class Script(vararg answers: String) : MasterPrompt {
        private val buffer = ByteArrayOutputStream()
        override val out = PrintStream(buffer, true)
        private val queue = ArrayDeque(answers.toList())
        val text: String get() = buffer.toString()
        private fun next(): String? = queue.removeFirstOrNull()
        override fun secret(prompt: String): CharArray? = next()?.toCharArray()
        override fun line(prompt: String): String? = when (val a = next()) {
            "<code>" -> Totp.code(Regex("secret: ([A-Z2-7]+)").findAll(text).last().groupValues[1], now / 1000)
            else -> a
        }
    }

    @Test
    fun initCreatesTheKeyAndTheListingKeyAndPrintsTheListingKeyOnly() {
        val out = ByteArrayOutputStream()
        MasterCommands.init(dir, PrintStream(out, true))
        assertTrue(SecureFiles.isOwnerOnly(dir.resolve(MasterKek.FILE_NAME)))
        assertTrue(SecureFiles.isOwnerOnly(dir.resolve(MasterCommands.LISTING_PRIV)))
        val listing = KeyFiles.loadPair(dir.resolve(MasterCommands.LISTING_PRIV), dir.resolve(MasterCommands.LISTING_PUB))!!
        val text = out.toString()
        assertTrue(text.contains(listing.toBase64Spki()))
        assertTrue(text.contains(FlashCrypto.sha256FingerprintHex(listing.toBase64Spki())))
        assertFalse(text.contains(java.util.Base64.getEncoder().encodeToString(listing.private.encoded)), "never the private key")
        MasterKek.load(dir)

        val again = assertFailsWith<MasterSetupException> { MasterCommands.init(dir, PrintStream(ByteArrayOutputStream())) }
        assertTrue(again.message!!.contains("master.kek"))
    }

    @Test
    fun anAdministratorIsCreatedOnlyWithAMatchingPasswordAndAWorkingAuthenticator() {
        val ok = Script("correct horse battery", "correct horse battery", "<code>")
        assertTrue(MasterCommands.addAdmin(auth, audit, "ops", ok))
        assertTrue(ok.text.contains("otpauth://totp/Flash%20Master%3Aops?secret="))
        assertTrue(auth.exists("ops"))
        assertEquals("master.admin.add", audit.page(1, 0).single().action)
        now += 30_000
        val secret = Regex("secret: ([A-Z2-7]+)").find(ok.text)!!.groupValues[1]
        assertIs<MasterLogin.Ok>(auth.login("ops", "correct horse battery", Totp.code(secret, now / 1000)))
    }

    @Test
    fun nothingIsSavedWhenAnyAnswerIsWrong() {
        val cases = listOf(
            "differ" to Script("correct horse battery", "correct horse batterY"),
            "short" to Script("short", "short"),
            "codes" to Script("correct horse battery", "correct horse battery", "000000", "111111", "222222"),
            "cancelled" to Script("correct horse battery"),
            "no terminal" to Script(),
        )
        for ((why, script) in cases) {
            assertFalse(MasterCommands.addAdmin(auth, audit, "ops", script), why)
            assertFalse(auth.exists("ops"), why)
            assertTrue(script.text.contains("Nothing was saved"), "$why: ${script.text}")
        }
        assertFalse(MasterCommands.addAdmin(auth, audit, "bad name", Script()))
        assertEquals(0, audit.count())
    }

    @Test
    fun aSecondAdministratorWithTheSameNameIsRefused() {
        assertTrue(MasterCommands.addAdmin(auth, audit, "ops", Script("correct horse battery", "correct horse battery", "<code>")))
        val again = Script("another password!!", "another password!!", "<code>")
        assertFalse(MasterCommands.addAdmin(auth, audit, "ops", again))
        assertTrue(again.text.contains("--reset-totp"))
    }

    @Test
    fun aLostAuthenticatorIsReplacedWithThePassword() {
        assertTrue(MasterCommands.addAdmin(auth, audit, "ops", Script("correct horse battery", "correct horse battery", "<code>")))
        assertFalse(MasterCommands.resetTotp(auth, audit, "ops", Script("wrong password!!", "<code>")))
        val reset = Script("correct horse battery", "<code>")
        assertTrue(MasterCommands.resetTotp(auth, audit, "ops", reset))
        assertEquals("master.admin.reset_totp", audit.page(1, 0).single().action)
        now += 30_000
        val fresh = Regex("secret: ([A-Z2-7]+)").findAll(reset.text).last().groupValues[1]
        assertIs<MasterLogin.Ok>(auth.login("ops", "correct horse battery", Totp.code(fresh, now / 1000)))
    }
}
