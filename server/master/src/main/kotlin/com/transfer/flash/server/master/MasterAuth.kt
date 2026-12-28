package com.transfer.flash.server.master

import com.transfer.flash.server.security.PasswordHash
import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.security.Totp
import com.transfer.flash.server.security.toHex
import com.transfer.flash.server.storage.ServerDatabase
import com.transfer.flash.server.storage.immediate
import com.transfer.flash.server.storage.query
import com.transfer.flash.server.storage.queryOne
import com.transfer.flash.server.storage.update
import java.security.MessageDigest
import java.security.SecureRandom

/** A signed-in master console session. The token and the CSRF token are only ever stored as SHA-256 hashes. */
data class MasterSession(val username: String, val createdAtMs: Long, val expiresAtMs: Long)

sealed interface MasterLogin {
    /** [token] goes into the session cookie and [csrf] into the page; neither is stored in the clear. */
    data class Ok(val token: String, val csrf: String, val session: MasterSession) : MasterLogin
    data object Failed : MasterLogin
    data class Locked(val retryAfterSeconds: Long) : MasterLogin
}

/**
 * Master console administrators (MASTER-MULTITENANT-PLAN §7.1 and §7.7): username, password and a mandatory authenticator
 * (D-5). Five failed sign-ins lock the account for 15 minutes. A session ends after 30 minutes without use and 12 hours
 * after sign-in, whichever comes first, and every write needs its CSRF token.
 *
 * The password hash and the TOTP code are the hub console's own ([PasswordHash], [Totp]). The authenticator seed is sealed
 * under the master key with the username as context. A code is accepted once: `last_totp_step` refuses a replay.
 */
class MasterAuth(
    private val db: ServerDatabase,
    private val kek: SecretBox,
    private val clock: () -> Long = System::currentTimeMillis,
    private val passwordIterations: Int = PasswordHash.ITERATIONS,
    private val random: SecureRandom = SecureRandom(),
) {
    /** Hashing a dummy password for an unknown username keeps the answer time the same as for a known one. */
    private val dummyHash: String by lazy { PasswordHash.hash("not-a-master-password-" + random.nextLong(), iterations = passwordIterations) }

    fun newTotpSecret(): String = Totp.newSecret(random)

    fun otpAuthUri(username: String, secret: String): String = Totp.otpAuthUri(username, secret, ISSUER)

    /** True when [code] is a current code of [secret] (used by `master-admin-add` to confirm the authenticator works). */
    fun codeMatches(secret: String, code: String): Boolean = Totp.matchStep(secret, code, clock() / 1000L) != null

    fun exists(username: String): Boolean = db.withConnection { conn ->
        conn.queryOne("SELECT 1 FROM master_admins WHERE username = ?", username.trim()) { 1 } != null
    }

    /** Adds an administrator. Throws [IllegalArgumentException] with the rule broken. */
    fun createAdmin(username: String, password: CharArray, totpSecret: String) {
        val name = checkUsername(username)
        checkPassword(password)
        val hash = PasswordHash.hash(String(password), iterations = passwordIterations)
        db.immediate { conn ->
            require(conn.queryOne("SELECT 1 FROM master_admins WHERE username = ?", name) { 1 } == null) { "A master administrator named $name already exists." }
            conn.update(
                "INSERT INTO master_admins(username, password_hash, totp_secret_sealed, created_at_ms) VALUES(?,?,?,?)",
                name, hash, kek.sealBytes(totpSecret.toByteArray(Charsets.US_ASCII), MasterSeal.adminTotp(name)), clock(),
            )
        }
    }

    /** `master-admin-add --reset-totp`: the password must be right; the new seed replaces the old one and ends every session. */
    fun resetTotp(username: String, password: CharArray, newSecret: String): Boolean {
        val name = username.trim()
        val stored = db.withConnection { conn -> conn.queryOne("SELECT password_hash FROM master_admins WHERE username = ?", name) { it.getString(1) } }
        if (!PasswordHash.verify(String(password), stored ?: dummyHash) || stored == null) return false
        db.immediate { conn ->
            conn.update(
                "UPDATE master_admins SET totp_secret_sealed = ?, last_totp_step = -1, failed_count = 0, locked_until_ms = 0 WHERE username = ?",
                kek.sealBytes(newSecret.toByteArray(Charsets.US_ASCII), MasterSeal.adminTotp(name)), name,
            )
            conn.update("DELETE FROM master_sessions WHERE username = ?", name)
        }
        return true
    }

    /** Checks password and code. A wrong answer never says which part was wrong. */
    fun login(username: String, password: String, code: String): MasterLogin {
        val name = username.trim().take(64)
        val now = clock()
        val row = db.withConnection { conn ->
            conn.queryOne("SELECT password_hash, totp_secret_sealed, locked_until_ms FROM master_admins WHERE username = ?", name) { rs ->
                Triple(rs.getString(1), rs.getBytes(2), rs.getLong(3))
            }
        }
        if (row == null) {
            val locked = checkUnknownLockout(name, now)
            if (locked != null) return locked
            PasswordHash.verify(password, dummyHash)
            return recordUnknownFailure(name, now)
        }
        val (hash, sealedSecret, lockedUntil) = row
        if (lockedUntil > now) return MasterLogin.Locked((lockedUntil - now + 999) / 1000)
        val passwordOk = PasswordHash.verify(password, hash)
        val step = if (passwordOk) {
            val secret = String(kek.openBytes(sealedSecret, MasterSeal.adminTotp(name)), Charsets.US_ASCII)
            Totp.matchStep(secret, code, now / 1000L)
        } else {
            null
        }
        if (step != null) {
            val consumed = db.immediate { conn ->
                conn.update(
                    "UPDATE master_admins SET last_totp_step = ?, failed_count = 0, locked_until_ms = 0 WHERE username = ? AND last_totp_step < ?",
                    step, name, step,
                ) == 1
            }
            if (consumed) return openSession(name, now)
        }
        return recordFailure(name, now)
    }

    private class UnknownState(var failures: Int = 0, var lockedUntilMs: Long = 0L, var touchedMs: Long = 0L)

    private val unknownAttempts = java.util.concurrent.ConcurrentHashMap<String, UnknownState>()

    private fun checkUnknownLockout(name: String, now: Long): MasterLogin.Locked? {
        val state = unknownAttempts[name] ?: return null
        synchronized(state) {
            if (state.lockedUntilMs > now) return MasterLogin.Locked((state.lockedUntilMs - now + 999) / 1000)
        }
        return null
    }

    private fun recordUnknownFailure(name: String, now: Long): MasterLogin {
        if (unknownAttempts.size >= MAX_UNKNOWN_TRACKED) {
            unknownAttempts.entries.removeIf { now - it.value.touchedMs > LOCKOUT_MS }
        }
        val key = if (unknownAttempts.size >= MAX_UNKNOWN_TRACKED && !unknownAttempts.containsKey(name)) "\u0000overflow" else name
        val state = unknownAttempts.computeIfAbsent(key) { UnknownState() }
        synchronized(state) {
            state.touchedMs = now
            if (state.lockedUntilMs > now) return MasterLogin.Locked((state.lockedUntilMs - now + 999) / 1000)
            state.failures++
            return if (state.failures >= MAX_FAILED_ATTEMPTS) {
                state.failures = 0
                state.lockedUntilMs = now + LOCKOUT_MS
                MasterLogin.Locked(LOCKOUT_MS / 1000)
            } else {
                MasterLogin.Failed
            }
        }
    }

    private fun recordFailure(name: String, now: Long): MasterLogin = db.immediate { conn ->
        val failures = (conn.queryOne("SELECT failed_count FROM master_admins WHERE username = ?", name) { it.getLong(1) } ?: 0L) + 1
        val lockedUntil = if (failures >= MAX_FAILED_ATTEMPTS) now + LOCKOUT_MS else 0L
        conn.update(
            "UPDATE master_admins SET failed_count = ?, locked_until_ms = ? WHERE username = ?",
            if (lockedUntil > 0) 0L else failures, lockedUntil, name,
        )
        if (lockedUntil > 0) MasterLogin.Locked(LOCKOUT_MS / 1000) else MasterLogin.Failed
    }

    private fun openSession(name: String, now: Long): MasterLogin.Ok {
        val token = ByteArray(32).also(random::nextBytes).toHex()
        val csrf = ByteArray(24).also(random::nextBytes).toHex()
        val session = MasterSession(name, now, now + ABSOLUTE_MS)
        db.immediate { conn ->
            conn.update("DELETE FROM master_sessions WHERE expires_at_ms <= ? OR last_seen_ms <= ?", now, now - IDLE_MS)
            // At most MAX_SESSIONS per admin: a new sign-in ends the oldest.
            val ids = conn.query("SELECT session_hash FROM master_sessions WHERE username = ? ORDER BY created_at_ms DESC", name) { it.getString(1) }
            ids.drop(MAX_SESSIONS - 1).forEach { conn.update("DELETE FROM master_sessions WHERE session_hash = ?", it) }
            conn.update(
                "INSERT INTO master_sessions(session_hash, username, csrf_hash, created_at_ms, expires_at_ms, last_seen_ms) VALUES(?,?,?,?,?,?)",
                sha256Hex(token), name, sha256Hex(csrf), now, session.expiresAtMs, now,
            )
        }
        return MasterLogin.Ok(token, csrf, session)
    }

    /** The session of [token], refreshed, or null when it is unknown, idle for 30 minutes or older than 12 hours. */
    fun session(token: String?): MasterSession? {
        if (token.isNullOrEmpty() || token.length > 128) return null
        val now = clock()
        val hash = sha256Hex(token)
        // M2: a console request is a read; only an expired session or a stale last_seen takes the single-writer lock, so
        // console GETs no longer queue behind (and block) tenant writes.
        val s = db.withConnection { conn ->
            conn.queryOne("SELECT username, created_at_ms, expires_at_ms, last_seen_ms FROM master_sessions WHERE session_hash = ?", hash) { rs ->
                Pair(MasterSession(rs.getString(1), rs.getLong(2), rs.getLong(3)), rs.getLong(4))
            }
        } ?: return null
        if (s.first.expiresAtMs <= now || s.second <= now - IDLE_MS) {
            db.immediate { it.update("DELETE FROM master_sessions WHERE session_hash = ?", hash) }
            return null
        }
        if (now - s.second >= LAST_SEEN_WRITE_INTERVAL_MS) {
            val touched = db.immediate {
                it.update(
                    "UPDATE master_sessions SET last_seen_ms = ? WHERE session_hash = ? AND last_seen_ms < ?",
                    now, hash, now,
                )
            }
            // Signed out (or ended by a newer sign-in) between the read and the write.
            if (touched == 0 && db.withConnection { conn ->
                    conn.queryOne("SELECT 1 FROM master_sessions WHERE session_hash = ?", hash) { 1 }
                } == null
            ) {
                return null
            }
        }
        return s.first
    }

    /** True when [csrf] is the CSRF token issued with the session of [token]; compared in constant time. */
    fun csrfMatches(token: String, csrf: String?): Boolean {
        if (csrf.isNullOrEmpty() || csrf.length > 128) return false
        val stored = db.withConnection { conn ->
            conn.queryOne("SELECT csrf_hash FROM master_sessions WHERE session_hash = ?", sha256Hex(token)) { it.getString(1) }
        } ?: return false
        return MessageDigest.isEqual(stored.toByteArray(), sha256Hex(csrf).toByteArray())
    }

    /**
     * A new CSRF token for the session [token], replacing the old one. The stored token is a hash, so a reloaded console
     * cannot be given the old one back. Null when the session does not exist.
     */
    fun rotateCsrf(token: String): String? {
        val csrf = ByteArray(24).also(random::nextBytes).toHex()
        val changed = db.immediate { it.update("UPDATE master_sessions SET csrf_hash = ? WHERE session_hash = ?", sha256Hex(csrf), sha256Hex(token)) }
        return csrf.takeIf { changed == 1 }
    }

    fun logout(token: String) {
        db.immediate { it.update("DELETE FROM master_sessions WHERE session_hash = ?", sha256Hex(token)) }
    }

    private fun checkUsername(raw: String): String {
        val name = raw.trim()
        require(USERNAME.matches(name)) { USERNAME_RULE }
        return name
    }

    private fun checkPassword(password: CharArray) {
        require(password.size in MIN_PASSWORD_CHARS..MAX_PASSWORD_CHARS) {
            "The password must be $MIN_PASSWORD_CHARS to $MAX_PASSWORD_CHARS characters."
        }
    }

    private fun sha256Hex(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).toHex()

    companion object {
        const val ISSUER: String = "Flash Master"
        const val MIN_PASSWORD_CHARS: Int = 12
        const val MAX_PASSWORD_CHARS: Int = 128
        const val MAX_FAILED_ATTEMPTS: Int = 5
        const val LOCKOUT_MS: Long = 15 * 60_000L
        const val IDLE_MS: Long = 30 * 60_000L
        /** M2: how stale last_seen may get before a request writes it; far inside [IDLE_MS]. */
        const val LAST_SEEN_WRITE_INTERVAL_MS: Long = 60_000L
        const val ABSOLUTE_MS: Long = 12 * 60 * 60_000L
        const val MAX_SESSIONS: Int = 5
        private const val MAX_UNKNOWN_TRACKED: Int = 10_000
        const val USERNAME_RULE: String = "The username must be 3 to 64 letters, digits or . _ @ -"
        private val USERNAME = Regex("^[A-Za-z0-9._@-]{3,64}$")

        fun isValidUsername(raw: String): Boolean = USERNAME.matches(raw.trim())
    }
}
