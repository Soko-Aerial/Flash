package com.transfer.flash.server.admin

import com.transfer.flash.server.config.ServerConfig
import com.transfer.flash.server.security.encodeBase32
import com.transfer.flash.server.storage.ServerDatabase
import com.transfer.flash.server.storage.immediate
import com.transfer.flash.server.storage.queryOne
import com.transfer.flash.server.storage.scalarLong
import com.transfer.flash.server.storage.update
import java.net.URI
import java.security.SecureRandom
import java.sql.Connection
import java.util.Base64

/** What a one-time console link does, how long it lives and which console page opens it (§10.2). */
enum class LinkPurpose(val dbValue: String, val ttlMs: Long, val page: String) {
    SETUP("setup", 72L * HOUR_MS, "setup"),
    RESET("reset", HOUR_MS, "reset"),
    EMAIL_CHANGE("email_change", 24L * HOUR_MS, "confirm-email"),
}

private const val HOUR_MS = 60L * 60 * 1000

/**
 * The administrator a valid link acts on. [newEmail] is set only for [LinkPurpose.EMAIL_CHANGE]; [createdBy] is `master` for a
 * link the master operator made (the first admin's setup link), else the username that made it, or `self`.
 */
data class LinkTarget(val username: String, val email: String, val newEmail: String?, val createdBy: String)

/** The result of confirming an email change (§10.2). */
sealed interface EmailConfirm {
    data class Changed(val username: String, val oldEmail: String, val newEmail: String) : EmailConfirm
    data object LinkBad : EmailConfirm
    data object Taken : EmailConfirm
}

/** A link just made: the token for the address, never stored, and when it stops working. */
data class IssuedLink(val token: String, val expiresAtMs: Long)

/** A SIMPLE administrator created with a setup link. */
data class CreatedAdmin(val admin: AdminUser, val link: IssuedLink)

/** The result of removing an administrator (§10.4). */
sealed interface AdminRemoval {
    data class Removed(val email: String?) : AdminRemoval
    data object LastOwner : AdminRemoval
    data object NotFound : AdminRemoval
}

/**
 * SIMPLE console accounts (MASTER-MULTITENANT-PLAN §10.1a, §10.2): administrators named by email and created without a
 * password, and their one-time links. A link token is 32 random bytes; only its SHA-256 is stored, so the database never holds
 * a usable link. A new link of the same purpose for the same administrator voids the older unused ones. Taking a link uses it,
 * in the same statement that checks it is unused and unexpired, so two requests can never both succeed.
 *
 * The global index of console emails lives on the master (`MasterHooks.reserveConsoleEmail`); the routes reserve before they
 * call in here and release in a `finally` when this side refuses.
 */
class ConsoleAccounts(
    private val admins: AdminAuthService,
    /** `<origin of the public URL><console base path>`, e.g. `https://flash.example/o/acme/console`. */
    private val consoleUrl: String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
) {
    private val db: ServerDatabase get() = admins.database

    /** The address an administrator opens for [token]; the token is in the fragment, so no server log or Referer sees it. */
    fun linkUrl(purpose: LinkPurpose, token: String): String = "$consoleUrl/#/${purpose.page}/$token"

    /**
     * Creates an administrator for the normalised [email] with no password and authenticator codes off, plus its setup link.
     * Returns null when the address already belongs to an administrator here.
     */
    fun createAdmin(email: String, role: String, departments: Collection<String>, createdBy: String): CreatedAdmin? {
        require(role == AdminUser.ROLE_ORG_ADMIN || role == AdminUser.ROLE_DEPT_HEAD) { "unknown role" }
        return db.immediate { conn ->
            if (conn.scalarLong("SELECT COUNT(*) FROM admin_users WHERE email = ?", email) > 0) return@immediate null
            insert(conn, email, role, departments, createdBy)
        }
    }

    private fun insert(conn: Connection, email: String, role: String, departments: Collection<String>, createdBy: String): CreatedAdmin {
        val admin = AdminUser(newUsername(conn), AdminUser.NO_PASSWORD, null, role, null, false, clock(), createdBy, email = email, totpEnabled = false)
        admins.insertAdmin(conn, admin)
        if (role == AdminUser.ROLE_DEPT_HEAD) admins.writeHeadDepartments(conn, admin.username, departments, createdBy)
        return CreatedAdmin(admin, newLink(conn, admin.username, email, LinkPurpose.SETUP, null, createdBy))
    }

    /**
     * The organisation's first administrator for [email] (§7.5 step `ADMIN`), with a setup link the master made. Repeated for
     * the same address while that administrator has no password yet, it issues a fresh link instead. Null when any other
     * administrator exists.
     */
    fun createFirstAdmin(email: String): CreatedAdmin? = db.immediate { conn ->
        val existing = conn.queryOne("SELECT username, password_hash FROM admin_users WHERE email = ?", email) { it.getString(1) to it.getString(2) }
        if (existing != null) {
            val (username, hash) = existing
            if (hash != AdminUser.NO_PASSWORD || conn.scalarLong("SELECT COUNT(*) FROM admin_users WHERE username <> ?", username) > 0) return@immediate null
            val admin = checkNotNull(admins.getAdmin(conn, username))
            return@immediate CreatedAdmin(admin, newLink(conn, username, email, LinkPurpose.SETUP, null, LINK_BY_MASTER))
        }
        if (conn.scalarLong("SELECT COUNT(*) FROM admin_users") > 0) return@immediate null
        insert(conn, email, AdminUser.ROLE_ORG_ADMIN, emptyList(), LINK_BY_MASTER)
    }

    /** A new [purpose] link for [username], voiding its older unused ones. Throws [IllegalStateException] for an unknown admin. */
    fun createLink(username: String, purpose: LinkPurpose, newEmail: String?, createdBy: String): IssuedLink = db.immediate { conn ->
        val email = conn.queryOne("SELECT email FROM admin_users WHERE username = ?", username) { it.getString(1) }
        checkNotNull(email) { "Administrator not found" }
        newLink(conn, username, email, purpose, newEmail, createdBy)
    }

    /**
     * Starts a password reset for [email] (§10.6.3): the token of a new reset link when an enabled administrator has that
     * address, else null. Both paths draw and hash a token, so the work does not tell them apart.
     */
    fun requestReset(email: String): Pair<AdminUser, IssuedLink>? {
        val admin = admins.loadAdminByEmail(email)?.takeIf { !it.disabled }
        if (admin == null) {
            sha256Hex(newToken())
            return null
        }
        return admin to createLink(admin.username, LinkPurpose.RESET, null, "self")
    }

    /** The target of [token] for [purpose] while it is unused and unexpired, without using it. */
    fun peek(token: String, purpose: LinkPurpose): LinkTarget? = db.withConnection { conn -> peek(conn, token, purpose) }

    private fun peek(conn: Connection, token: String, purpose: LinkPurpose): LinkTarget? =
        conn.queryOne(
            "SELECT username, email, new_email, created_by FROM admin_setup_links WHERE token_hash = ? AND purpose = ? AND used_at_ms IS NULL AND expires_at_ms > ?",
            hashOf(token), purpose.dbValue, clock(),
        ) { LinkTarget(it.getString(1), it.getString(2), it.getString(3), it.getString(4)) }

    /** Uses [token] for [purpose] and returns its target, or null when it is unknown, used or expired. */
    fun consume(token: String, purpose: LinkPurpose): LinkTarget? = db.immediate { conn -> consume(conn, token, purpose) }

    /** [consume] inside the caller's transaction, so using the link and acting on it commit together. */
    fun consume(conn: Connection, token: String, purpose: LinkPurpose): LinkTarget? {
        val now = clock()
        return conn.prepareStatement(
            "UPDATE admin_setup_links SET used_at_ms = ? WHERE token_hash = ? AND purpose = ? AND used_at_ms IS NULL AND expires_at_ms > ? " +
                "RETURNING username, email, new_email, created_by",
        ).use { st ->
            st.setLong(1, now)
            st.setString(2, hashOf(token))
            st.setString(3, purpose.dbValue)
            st.setLong(4, now)
            st.executeQuery().use { rs -> if (rs.next()) LinkTarget(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)) else null }
        }
    }

    /**
     * Sets [password] through a [LinkPurpose.SETUP] or [LinkPurpose.RESET] link: uses the link and sets the password in one
     * transaction, then ends every session. Returns the administrator, or null when the link is not valid. A reset never touches
     * the authenticator (§10.2).
     */
    fun setPasswordByLink(token: String, purpose: LinkPurpose, password: String): AdminUser? {
        require(purpose == LinkPurpose.SETUP || purpose == LinkPurpose.RESET)
        require(admins.acceptsPassword(password)) { "password rule" }
        val hash = admins.hashPassword(password)
        val target = db.immediate { conn ->
            val target = consume(conn, token, purpose) ?: return@immediate null
            val changed = conn.update("UPDATE admin_users SET password_hash = ? WHERE username = ? AND disabled = 0", hash, target.username)
            if (changed == 1) target else null
        } ?: return null
        admins.revokeAllSessions(target.username)
        return admins.getAdmin(target.username)
    }

    /**
     * Confirms an email change through its link: uses the link and moves the sign-in email in one transaction, then ends every
     * session of that administrator (they sign in again with the new address). [EmailConfirm.Taken] when another administrator
     * here took the address meanwhile; the link then stays unused.
     */
    fun confirmEmail(token: String): EmailConfirm {
        val result = db.immediate { conn ->
            val target = peek(conn, token, LinkPurpose.EMAIL_CHANGE) ?: return@immediate EmailConfirm.LinkBad
            val newEmail = target.newEmail ?: return@immediate EmailConfirm.LinkBad
            if (conn.scalarLong("SELECT COUNT(*) FROM admin_users WHERE email = ? AND username <> ?", newEmail, target.username) > 0) {
                return@immediate EmailConfirm.Taken
            }
            val used = consume(conn, token, LinkPurpose.EMAIL_CHANGE) ?: return@immediate EmailConfirm.LinkBad
            if (conn.update("UPDATE admin_users SET email = ? WHERE username = ?", newEmail, used.username) != 1) return@immediate EmailConfirm.LinkBad
            conn.update("UPDATE admin_setup_links SET used_at_ms = ? WHERE username = ? AND used_at_ms IS NULL", clock(), used.username)
            EmailConfirm.Changed(used.username, used.email, newEmail)
        }
        if (result is EmailConfirm.Changed) admins.revokeAllSessions(result.username)
        return result
    }

    /**
     * Moves [username]'s sign-in email to [newEmail] and ends every session. Returns false when another administrator here
     * already has that address. The master's index is the caller's to update.
     */
    fun setEmail(username: String, newEmail: String): Boolean {
        val ok = db.immediate { conn ->
            if (conn.scalarLong("SELECT COUNT(*) FROM admin_users WHERE email = ? AND username <> ?", newEmail, username) > 0) return@immediate false
            check(conn.update("UPDATE admin_users SET email = ? WHERE username = ?", newEmail, username) == 1) { "Administrator not found" }
            conn.update("UPDATE admin_setup_links SET used_at_ms = ? WHERE username = ? AND used_at_ms IS NULL", clock(), username)
            true
        }
        if (ok) admins.revokeAllSessions(username)
        return ok
    }

    /**
     * Removes [username] with its sessions, links and departments. The last enabled organisation admin cannot be removed
     * ([AdminRemoval.LastOwner]).
     */
    fun removeAdmin(username: String): AdminRemoval {
        val result = db.immediate { conn ->
            val row = conn.queryOne("SELECT role, email, disabled FROM admin_users WHERE username = ?", username) {
                Triple(it.getString(1), it.getString(2), it.getLong(3) != 0L)
            } ?: return@immediate AdminRemoval.NotFound
            val (role, email, disabled) = row
            if (role == AdminUser.ROLE_ORG_ADMIN && !disabled) {
                val others = conn.scalarLong(
                    "SELECT COUNT(*) FROM admin_users WHERE role = ? AND disabled = 0 AND username <> ?", AdminUser.ROLE_ORG_ADMIN, username,
                )
                if (others == 0L) return@immediate AdminRemoval.LastOwner
            }
            conn.update("DELETE FROM admin_setup_links WHERE username = ?", username)
            conn.update("DELETE FROM admin_user_departments WHERE username = ?", username)
            conn.update("DELETE FROM admin_users WHERE username = ?", username)
            AdminRemoval.Removed(email)
        }
        if (result is AdminRemoval.Removed) admins.revokeAllSessions(username)
        return result
    }

    private fun newLink(conn: Connection, username: String, email: String, purpose: LinkPurpose, newEmail: String?, createdBy: String): IssuedLink {
        val now = clock()
        conn.update(
            "UPDATE admin_setup_links SET used_at_ms = ? WHERE username = ? AND purpose = ? AND used_at_ms IS NULL",
            now, username, purpose.dbValue,
        )
        val token = newToken()
        conn.update(
            "INSERT INTO admin_setup_links(token_hash, username, email, purpose, new_email, expires_at_ms, used_at_ms, created_by, created_at_ms) " +
                "VALUES(?,?,?,?,?,?,NULL,?,?)",
            hashOf(token), username, email, purpose.dbValue, newEmail, now + purpose.ttlMs, createdBy, now,
        )
        return IssuedLink(token, now + purpose.ttlMs)
    }

    private fun newToken(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(TOKEN_BYTES).also(random::nextBytes))

    /** `adm_` + 16 lower-case base32 characters (80 random bits): immutable, matches the username rule, shown nowhere (§10.1a). */
    private fun newUsername(conn: Connection): String {
        while (true) {
            val name = "adm_" + encodeBase32(ByteArray(10).also(random::nextBytes)).trimEnd('=').lowercase()
            if (conn.scalarLong("SELECT COUNT(*) FROM admin_users WHERE username = ?", name) == 0L) return name
        }
    }

    companion object {
        private const val TOKEN_BYTES = 32
        private val TOKEN = Regex("^[A-Za-z0-9_-]{43}$")

        /** The hash a token is stored under. A malformed token still costs one hash and matches nothing. */
        private fun hashOf(token: String): String = sha256Hex(if (TOKEN.matches(token)) token else "!$token")

        /** `<scheme>://<host[:port]>` of [ServerConfig.externalUrl] followed by [ServerConfig.consoleBasePath]. */
        fun consoleUrl(config: ServerConfig): String {
            val uri = URI.create(config.externalUrl)
            return "${uri.scheme}://${uri.rawAuthority}${config.consoleBasePath.trimEnd('/')}"
        }

        val MIGRATION: com.transfer.flash.server.storage.Migration = com.transfer.flash.server.storage.Migration(
            3, "admin: one-time setup, reset and email-change links (MASTER-MULTITENANT-PLAN §10.2)",
        ) { conn ->
            conn.createStatement().use { st ->
                st.execute(
                    """
                    CREATE TABLE IF NOT EXISTS admin_setup_links (
                      token_hash    TEXT   PRIMARY KEY,
                      username      TEXT   NOT NULL,
                      email         TEXT   NOT NULL,
                      purpose       TEXT   NOT NULL CHECK (purpose IN ('setup','reset','email_change')),
                      new_email     TEXT,
                      expires_at_ms BIGINT NOT NULL,
                      used_at_ms    BIGINT,
                      created_by    TEXT   NOT NULL,
                      created_at_ms BIGINT NOT NULL
                    )
                    """.trimIndent(),
                )
                st.execute("CREATE INDEX IF NOT EXISTS admin_setup_links_user ON admin_setup_links(username, purpose)")
            }
        }
    }
}
