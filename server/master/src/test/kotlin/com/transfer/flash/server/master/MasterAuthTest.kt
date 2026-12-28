package com.transfer.flash.server.master

import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.security.Totp
import com.transfer.flash.server.storage.queryOne
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Master console sign-in (MASTER-MULTITENANT-PLAN §7.1, §7.7; D-5: the authenticator is mandatory). */
class MasterAuthTest {
    private val db = freshMasterDatabase()
    private var now = 1_765_000_000_000L
    private val kek = SecretBox.ofKey(ByteArray(32) { 7 })
    private val auth = MasterAuth(db.also { MasterStore(it) }, kek, clock = { now }, passwordIterations = 1000)
    private val password = "correct horse battery"
    private val secret = auth.newTotpSecret()

    @AfterTest
    fun cleanUp() = db.close()

    /** A code of the NEXT 30 s step, so two sign-ins in one test never trip the replay rule by accident. */
    private fun nextCode(): String {
        now += 30_000
        return Totp.code(secret, now / 1000)
    }

    private fun admin(name: String = "ops") = auth.createAdmin(name, password.toCharArray(), secret)

    @Test
    fun passwordAndCodeTogetherOpenASessionAndNeitherIsStoredInTheClear() {
        admin()
        val ok = assertIs<MasterLogin.Ok>(auth.login("ops", password, nextCode()))
        assertEquals("ops", ok.session.username)
        assertEquals(now + MasterAuth.ABSOLUTE_MS, ok.session.expiresAtMs)
        assertEquals(64, ok.token.length)
        val stored = db.withConnection { c ->
            c.queryOne("SELECT password_hash, totp_secret_sealed, (SELECT session_hash FROM master_sessions LIMIT 1) FROM master_admins") {
                Triple(it.getString(1), it.getBytes(2), it.getString(3))
            }
        }!!
        assertTrue(stored.first.startsWith("pbkdf2-sha256$1000$"))
        assertFalse(String(stored.second, Charsets.ISO_8859_1).contains(secret), "the seed is sealed")
        assertNotEquals(ok.token, stored.third, "the session is stored as a hash")
        assertEquals("ops", auth.session(ok.token)?.username)
    }

    @Test
    fun aWrongPasswordCodeOrUserAnswersTheSameAndSaysNothingMore() {
        admin()
        assertEquals(MasterLogin.Failed, auth.login("ops", "wrong password!", nextCode()))
        assertEquals(MasterLogin.Failed, auth.login("ops", password, "000000"))
        assertEquals(MasterLogin.Failed, auth.login("ops", password, ""))
        assertEquals(MasterLogin.Failed, auth.login("nobody", password, nextCode()))
        assertEquals(MasterLogin.Failed, auth.login("", "", ""))
    }

    @Test
    fun aCodeWorksOnceOnly() {
        admin()
        val code = nextCode()
        assertIs<MasterLogin.Ok>(auth.login("ops", password, code))
        assertEquals(MasterLogin.Failed, auth.login("ops", password, code), "a replayed code is refused")
    }

    @Test
    fun fiveFailuresLockTheAccountFor15MinutesEvenAgainstTheRightAnswer() {
        admin()
        repeat(4) { assertEquals(MasterLogin.Failed, auth.login("ops", "wrong password!", "123456")) }
        assertEquals(MasterLogin.Locked(15 * 60), auth.login("ops", "wrong password!", "123456"))
        assertIs<MasterLogin.Locked>(auth.login("ops", password, nextCode()), "locked even with the right answer")
        now += MasterAuth.LOCKOUT_MS
        assertIs<MasterLogin.Ok>(auth.login("ops", password, nextCode()))
        repeat(4) { auth.login("ops", "wrong password!", "123456") }
        assertIs<MasterLogin.Ok>(auth.login("ops", password, nextCode()), "a success resets the count")
    }

    @Test
    fun unknownUsernamesLockOutIdenticallyToRealAccounts() {
        repeat(4) { assertEquals(MasterLogin.Failed, auth.login("ghost", "wrong password!", "123456")) }
        assertEquals(MasterLogin.Locked(15 * 60), auth.login("ghost", "wrong password!", "123456"))
        assertIs<MasterLogin.Locked>(auth.login("ghost", "wrong password!", "123456"))
        now += MasterAuth.LOCKOUT_MS
        assertEquals(MasterLogin.Failed, auth.login("ghost", "wrong password!", "123456"))
    }

    // M2 (review 2026-12-17): console GETs must not each take the single-writer lock to stamp last_seen.
    @Test
    fun lastSeenIsWrittenAtMostOncePerIntervalAndStillKeepsTheSessionAlive() {
        admin()
        val a = assertIs<MasterLogin.Ok>(auth.login("ops", password, nextCode()))
        fun lastSeen(): Long = db.withConnection { c ->
            c.queryOne("SELECT last_seen_ms FROM master_sessions") { it.getLong(1) }
        }!!
        val signedInAt = lastSeen()
        now += 10_000
        repeat(5) { assertEquals("ops", auth.session(a.token)?.username) }
        assertEquals(signedInAt, lastSeen(), "requests inside the interval write nothing")

        now += MasterAuth.LAST_SEEN_WRITE_INTERVAL_MS
        assertEquals("ops", auth.session(a.token)?.username)
        assertEquals(now, lastSeen(), "a stale stamp is refreshed")

        // Busy every 20 minutes for an hour: never idle-expired.
        repeat(3) { now += 20 * 60_000; assertEquals("ops", auth.session(a.token)?.username) }

        auth.logout(a.token)
        assertNull(auth.session(a.token))
    }

    @Test
    fun aSessionEndsAfter30IdleMinutesOr12HoursAndOnSignOut() {
        admin()
        val a = assertIs<MasterLogin.Ok>(auth.login("ops", password, nextCode()))
        now += MasterAuth.IDLE_MS - 1
        assertEquals("ops", auth.session(a.token)?.username, "still in use")
        now += MasterAuth.IDLE_MS
        assertNull(auth.session(a.token), "idle for 30 minutes")

        val b = assertIs<MasterLogin.Ok>(auth.login("ops", password, nextCode()))
        repeat(25) { now += 29 * 60_000; auth.session(b.token) }
        assertNull(auth.session(b.token), "12 hours after sign-in, however busy")

        val c = assertIs<MasterLogin.Ok>(auth.login("ops", password, nextCode()))
        auth.logout(c.token)
        assertNull(auth.session(c.token))
        assertNull(auth.session(null))
        assertNull(auth.session(""))
        assertNull(auth.session("x".repeat(129)))
    }

    @Test
    fun theCsrfTokenBelongsToItsSession() {
        admin()
        val a = assertIs<MasterLogin.Ok>(auth.login("ops", password, nextCode()))
        val b = assertIs<MasterLogin.Ok>(auth.login("ops", password, nextCode()))
        assertTrue(auth.csrfMatches(a.token, a.csrf))
        assertFalse(auth.csrfMatches(a.token, b.csrf))
        assertFalse(auth.csrfMatches(a.token, null))
        assertFalse(auth.csrfMatches(a.token, ""))
        assertFalse(auth.csrfMatches("unknown", a.csrf))
    }

    @Test
    fun aSixthSignInEndsTheOldestSession() {
        admin()
        val sessions = (1..6).map { assertIs<MasterLogin.Ok>(auth.login("ops", password, nextCode())) }
        assertNull(auth.session(sessions.first().token))
        assertTrue(sessions.drop(1).all { auth.session(it.token) != null })
    }

    @Test
    fun usernamesAndPasswordsFollowTheRules() {
        assertFailsWith<IllegalArgumentException> { auth.createAdmin("ab", password.toCharArray(), secret) }
        assertFailsWith<IllegalArgumentException> { auth.createAdmin("bad name", password.toCharArray(), secret) }
        assertFailsWith<IllegalArgumentException> { auth.createAdmin("ops", CharArray(11) { 'a' }, secret) }
        assertFailsWith<IllegalArgumentException> { auth.createAdmin("ops", CharArray(129) { 'a' }, secret) }
        auth.createAdmin("ops", CharArray(12) { 'a' }, secret)
        auth.createAdmin("ops2", CharArray(128) { 'a' }, secret)
        assertFailsWith<IllegalArgumentException> { auth.createAdmin("ops", password.toCharArray(), secret) }
        assertTrue(auth.exists("ops"))
        assertFalse(auth.exists("ops3"))
    }

    @Test
    fun aResetAuthenticatorNeedsThePasswordAndEndsEverySession() {
        admin()
        val a = assertIs<MasterLogin.Ok>(auth.login("ops", password, nextCode()))
        val fresh = auth.newTotpSecret()
        assertFalse(auth.resetTotp("ops", "wrong password!".toCharArray(), fresh))
        assertFalse(auth.resetTotp("nobody", password.toCharArray(), fresh))
        assertEquals("ops", auth.session(a.token)?.username)
        assertTrue(auth.resetTotp("ops", password.toCharArray(), fresh))
        assertNull(auth.session(a.token))
        now += 30_000
        assertEquals(MasterLogin.Failed, auth.login("ops", password, Totp.code(secret, now / 1000)), "the old authenticator no longer works")
        now += 30_000
        assertIs<MasterLogin.Ok>(auth.login("ops", password, Totp.code(fresh, now / 1000)))
    }

    @Test
    fun anotherMastersKeyCannotOpenTheSeed() {
        admin()
        val foreign = MasterAuth(db, SecretBox.ofKey(ByteArray(32) { 9 }), clock = { now }, passwordIterations = 1000)
        assertFailsWith<SecurityException> { foreign.login("ops", password, nextCode()) }
    }
}
