package com.transfer.flash.server.security

import java.security.SecureRandom
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The console crypto shared by the hub and the master since M3 (Totp, PasswordHash, AuditChain, Encoding). The vectors are
 * independent of this code: RFC 6238 Appendix B, RFC 4648 §10, and SHA-256 / PBKDF2 values computed with Python's hashlib.
 */
class SharedAuthCryptoTest {
    private val rfcSecret = encodeBase32("12345678901234567890".toByteArray())

    @Test
    fun totpMatchesTheRfc6238Sha1Vectors() {
        // RFC 6238 Appendix B (SHA1), last 6 of the 8 digits.
        assertEquals("287082", Totp.code(rfcSecret, 59))
        assertEquals("081804", Totp.code(rfcSecret, 1111111109))
        assertEquals("050471", Totp.code(rfcSecret, 1111111111))
        assertEquals("005924", Totp.code(rfcSecret, 1234567890))
        assertEquals("279037", Totp.code(rfcSecret, 2000000000))
    }

    @Test
    fun aCodeMatchesOnlyWithinOneStepAndReturnsItsStep() {
        val code = Totp.code(rfcSecret, 1234567890)
        assertEquals(1234567890L / 30, Totp.matchStep(rfcSecret, code, 1234567890))
        assertEquals(1234567890L / 30, Totp.matchStep(rfcSecret, code, 1234567890 + 30), "one step late is accepted")
        assertNull(Totp.matchStep(rfcSecret, code, 1234567890 + 90), "three steps late is refused")
        assertNull(Totp.matchStep(rfcSecret, "12345", 1234567890), "too short")
        assertNull(Totp.matchStep(rfcSecret, "12a456", 1234567890), "not digits")
        assertNull(Totp.matchStep(rfcSecret, "", 1234567890))
    }

    @Test
    fun aNewSecretIs160BitsOfStrictBase32AndTheUriNamesIssuerAndAccount() {
        val a = Totp.newSecret(SecureRandom())
        val b = Totp.newSecret(SecureRandom())
        assertEquals(32, a.length)
        assertTrue(isStrictBase32(a))
        assertNotEquals(a, b)
        assertEquals(20, decodeBase32(a).size)
        assertEquals(
            "otpauth://totp/Flash%20Master%3Aops%20one?secret=$a&issuer=Flash+Master",
            Totp.otpAuthUri("ops one", a, "Flash Master"),
        )
    }

    @Test
    fun base32FollowsRfc4648AndRefusesForeignCharacters() {
        assertEquals("MZXW6YTBOI", encodeBase32("foobar".toByteArray()))
        assertEquals("", encodeBase32(ByteArray(0)))
        assertEquals("foobar", String(decodeBase32("mzxw6ytboi======")))
        assertFailsWith<IllegalArgumentException> { decodeBase32("MZXW1YTB") }
        assertFailsWith<IllegalArgumentException> { decodeBase32("") }
        assertEquals("00ff10", byteArrayOf(0, -1, 16).toHex())
        assertEquals(listOf<Byte>(0, -1, 16), "00FF10".hexToBytes().toList())
        assertFailsWith<IllegalArgumentException> { "abc".hexToBytes() }
        assertFailsWith<IllegalArgumentException> { "zz".hexToBytes() }
    }

    @Test
    fun aPasswordHashMatchesAnIndependentPbkdf2Vector() {
        val salt = ByteArray(16) { it.toByte() }
        assertEquals(
            "pbkdf2-sha256\$1000\$000102030405060708090a0b0c0d0e0f\$02169e674d80c0fc7292e8610c8f17be140df062af9aa33ea85eaabecffdf08d",
            PasswordHash.hash("correct horse battery", salt, iterations = 1000),
        )
    }

    @Test
    fun aPasswordVerifiesOnlyItselfAndMalformedHashesNeverVerify() {
        val stored = PasswordHash.hash("correct horse battery", iterations = 1000)
        assertTrue(PasswordHash.verify("correct horse battery", stored))
        assertFalse(PasswordHash.verify("correct horse batterY", stored))
        assertFalse(PasswordHash.verify("", stored))
        assertFalse(PasswordHash.verify("x", "pbkdf2-sha256\$1000\$00"))
        assertFalse(PasswordHash.verify("x", "pbkdf2-sha256\$0\$00\$00"))
        assertFalse(PasswordHash.verify("x", "pbkdf2-sha256\$99999999\$00\$00"), "an absurd iteration count is refused, not run")
        assertFalse(PasswordHash.verify("x", "not-a-hash"))
        assertFalse(PasswordHash.verify("x", "zz:zz"))
        assertTrue(PasswordHash.needsUpgrade(stored, PasswordHash.ITERATIONS))
        assertFalse(PasswordHash.needsUpgrade(stored, 1000))
        assertTrue(PasswordHash.needsUpgrade("0011:2233", 1000), "the legacy form always needs an upgrade")
    }

    @Test
    fun theAuditChainHashMatchesIndependentVectorsForBothVersions() {
        val genesis = AuditChain.GENESIS_HASH
        assertEquals(
            "ca9d3daf62be439db291f94da3e181336682468cd2766c8b00b84a7b31c1168a",
            AuditChain.hash(2, genesis, 1_700_000_000_000, "ops", "org.create", "slug=acme name=Acmé"),
        )
        assertEquals(
            "ac86ad801774d64e98d311d9a2e83925e54ffe0fc9d978e29913cea0f2d3b65b",
            AuditChain.hash(1, genesis, 1_700_000_000_000, "ops", "org.create", "slug=acme"),
        )
        // Version 2 has no separator to forge: moving a '|' between fields changes the hash.
        assertNotEquals(
            AuditChain.hash(2, genesis, 1, "a|b", "c", "d"),
            AuditChain.hash(2, genesis, 1, "a", "b|c", "d"),
        )
    }
}
