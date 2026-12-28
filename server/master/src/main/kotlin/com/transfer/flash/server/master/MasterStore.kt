package com.transfer.flash.server.master

import com.transfer.flash.server.storage.Migrator
import com.transfer.flash.server.storage.ServerDatabase
import com.transfer.flash.server.storage.immediate
import com.transfer.flash.server.storage.query
import com.transfer.flash.server.storage.queryOne
import com.transfer.flash.server.storage.update
import com.transfer.flash.server.tenancy.LogoBlob
import java.sql.Connection
import java.sql.ResultSet

/** The life of an organisation (§7.3 `status`). `degraded` is not stored: it is a running tenant's state ([TenantState]). */
enum class OrgStatus(val db: String) {
    PROVISIONING("provisioning"), ACTIVE("active"), SUSPENDED("suspended"), DELETED("deleted");

    companion object {
        fun of(db: String): OrgStatus = entries.firstOrNull { it.db == db } ?: error("unknown organisation status '$db'")
    }
}

/** One row of `master_orgs`. */
data class OrgRecord(
    val orgId: Long,
    val slug: String,
    val displayName: String,
    val description: String,
    val status: OrgStatus,
    val provisioningStep: ProvisioningStep?,
    val dbName: String,
    val dbRole: String,
    val dataDir: String,
    val rootFingerprint: String?,
    val listingAllowedByMaster: Boolean,
    val listedByOrg: Boolean,
    val maxDevices: Int,
    val publicPort: Int,
    val adminPort: Int,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val suspendedReason: String?,
)

/** One row of `master_org_secrets`; the two secrets stay sealed until [MasterSecrets] opens them. */
data class OrgSecretsRecord(
    val orgId: Long,
    val rootPrivateSealed: ByteArray,
    val rootPublicSpki: String,
    val dbPasswordSealed: ByteArray,
    val kekVersion: Long,
    val delegationSerial: Long,
    val delegationValidToMs: Long,
)

/**
 * The organisation rows of `flash_master` (MASTER-MULTITENANT-PLAN §7.3). Every write holds the database's write lock and
 * bumps `updated_at_ms`. It knows nothing about provisioning order; [OrgProvisioner] does.
 */
class MasterStore(val db: ServerDatabase, private val clock: () -> Long = System::currentTimeMillis) {

    init {
        Migrator(db).apply { register(MasterSchema.COMPONENT, MasterSchema.MIGRATIONS) }.migrate()
    }

    /** The next organisation id, taken from the identity sequence so `db_name` and the ports are known at insert. */
    fun nextOrgId(conn: Connection): Long =
        conn.queryOne("SELECT nextval(pg_get_serial_sequence('master_orgs', 'org_id'))") { it.getLong(1) }
            ?: error("the master_orgs sequence returned nothing")

    /** Inserts a new organisation in `provisioning` (step `ROW`). Throws [SlugTakenException] when the slug exists. */
    fun insertProvisioning(conn: Connection, orgId: Long, slug: String, displayName: String, maxDevices: Int, dataDir: String): OrgRecord {
        if (conn.queryOne("SELECT 1 FROM master_orgs WHERE slug = ?", slug) { 1 } != null) throw SlugTakenException()
        val now = clock()
        val name = OrgRules.databaseName(orgId)
        conn.update(
            "INSERT INTO master_orgs(org_id, slug, display_name, status, provisioning_step, db_name, db_role, data_dir, max_devices, " +
                "public_port, admin_port, created_at_ms, updated_at_ms) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
            orgId, slug, displayName, OrgStatus.PROVISIONING.db, ProvisioningStep.ROW.name, name, name, dataDir, maxDevices.toLong(),
            OrgRules.publicPort(orgId).toLong(), OrgRules.adminPort(orgId).toLong(), now, now,
        )
        return org(conn, orgId) ?: error("organisation $orgId vanished inside its own transaction")
    }

    fun org(orgId: Long): OrgRecord? = db.withConnection { org(it, orgId) }

    fun org(conn: Connection, orgId: Long): OrgRecord? = conn.queryOne("SELECT * FROM master_orgs WHERE org_id = ?", orgId, map = ::orgRow)

    fun orgBySlug(slug: String): OrgRecord? = db.withConnection { conn ->
        conn.queryOne("SELECT * FROM master_orgs WHERE slug = ? AND status <> ?", slug, OrgStatus.DELETED.db, map = ::orgRow)
    }

    /** Every organisation that is not deleted, oldest first. */
    fun orgs(): List<OrgRecord> = db.withConnection { conn ->
        conn.query("SELECT * FROM master_orgs WHERE status <> ? ORDER BY org_id", OrgStatus.DELETED.db, map = ::orgRow)
    }

    fun setStep(conn: Connection, orgId: Long, step: ProvisioningStep) {
        conn.update("UPDATE master_orgs SET provisioning_step = ?, updated_at_ms = ? WHERE org_id = ?", step.name, clock(), orgId)
    }

    fun setRootFingerprint(conn: Connection, orgId: Long, fingerprint: String) {
        conn.update("UPDATE master_orgs SET root_fingerprint = ?, updated_at_ms = ? WHERE org_id = ?", fingerprint, clock(), orgId)
    }

    fun setStatus(conn: Connection, orgId: Long, status: OrgStatus, reason: String? = null) {
        conn.update(
            "UPDATE master_orgs SET status = ?, suspended_reason = ?, provisioning_step = CASE WHEN ? = 'active' THEN NULL ELSE provisioning_step END, " +
                "updated_at_ms = ? WHERE org_id = ?",
            status.db, reason, status.db, clock(), orgId,
        )
    }

    fun setMaxDevices(conn: Connection, orgId: Long, maxDevices: Int) {
        conn.update("UPDATE master_orgs SET max_devices = ?, updated_at_ms = ? WHERE org_id = ?", maxDevices.toLong(), clock(), orgId)
    }

    fun setListingAllowed(conn: Connection, orgId: Long, allowed: Boolean) {
        conn.update("UPDATE master_orgs SET listing_allowed_by_master = ?, updated_at_ms = ? WHERE org_id = ?", if (allowed) 1L else 0L, clock(), orgId)
    }

    /** [text] must already be cleaned by `OrgDescription`. */
    fun setDescription(conn: Connection, orgId: Long, text: String) {
        conn.update("UPDATE master_orgs SET description = ?, updated_at_ms = ? WHERE org_id = ?", text, clock(), orgId)
    }

    fun setListedByOrg(conn: Connection, orgId: Long, listed: Boolean) {
        conn.update("UPDATE master_orgs SET listed_by_org = ?, updated_at_ms = ? WHERE org_id = ?", if (listed) 1L else 0L, clock(), orgId)
    }

    // ------------------------------------------------------------------------------------------------ console logins (§7.8)

    /**
     * Reserves [email] (already normalised) for [orgId] in the index of console sign-ins. True when it is now that
     * organisation's, also when it already was; false when another organisation has it.
     */
    fun reserveConsoleLogin(conn: Connection, email: String, orgId: Long): Boolean {
        conn.update(
            "INSERT INTO master_console_logins(email_lower, org_id, created_at_ms) VALUES(?,?,?) ON CONFLICT (email_lower) DO NOTHING",
            email, orgId, clock(),
        )
        return conn.queryOne("SELECT org_id FROM master_console_logins WHERE email_lower = ?", email) { it.getLong(1) } == orgId
    }

    /** The console sign-ins of [orgId] in the index, sorted. */
    fun consoleLogins(orgId: Long): List<String> = db.withConnection { conn ->
        conn.query("SELECT email_lower FROM master_console_logins WHERE org_id = ? ORDER BY email_lower", orgId) { it.getString(1) }
    }

    /**
     * Rewrites [orgId]'s rows of the index to [emails] (the reconcile job, §7.8): drops the others and adds the missing ones.
     * An address another organisation holds is left with it and reported in [ConsoleLoginSync.conflicts].
     */
    fun syncConsoleLogins(conn: Connection, orgId: Long, emails: Set<String>): ConsoleLoginSync {
        val held = conn.query("SELECT email_lower FROM master_console_logins WHERE org_id = ?", orgId) { it.getString(1) }.toSet()
        val gone = held - emails
        for (email in gone) conn.update("DELETE FROM master_console_logins WHERE email_lower = ? AND org_id = ?", email, orgId)
        val conflicts = ArrayList<String>()
        var added = 0
        for (email in (emails - held).sorted()) {
            if (reserveConsoleLogin(conn, email, orgId)) added++ else conflicts += email
        }
        return ConsoleLoginSync(added, gone.size, conflicts)
    }

    /** The organisation [email] signs in to, or null (the front door's `/console` page, §10.3). */
    fun consoleLoginOrg(email: String): Long? = db.withConnection { conn ->
        conn.queryOne("SELECT org_id FROM master_console_logins WHERE email_lower = ?", email) { it.getLong(1) }
    }

    // ------------------------------------------------------------------------------------------------ logos (§10.7)

    /** Stores [orgId]'s logo: [png] is the normalised 256×256 PNG and [sha256] its 64 lower-hex hash. Replaces an older one. */
    fun setLogo(conn: Connection, orgId: Long, png: ByteArray, sha256: String) {
        conn.update(
            "INSERT INTO master_org_logos(org_id, png, sha256, updated_at_ms) VALUES(?,?,?,?) " +
                "ON CONFLICT (org_id) DO UPDATE SET png = EXCLUDED.png, sha256 = EXCLUDED.sha256, updated_at_ms = EXCLUDED.updated_at_ms",
            orgId, png, sha256, clock(),
        )
    }

    /** True when [orgId] had a logo. */
    fun removeLogo(conn: Connection, orgId: Long): Boolean = conn.update("DELETE FROM master_org_logos WHERE org_id = ?", orgId) > 0

    fun logo(orgId: Long): LogoBlob? = db.withConnection { conn ->
        conn.queryOne("SELECT png, sha256 FROM master_org_logos WHERE org_id = ?", orgId) { LogoBlob(it.getBytes(1), it.getString(2)) }
    }

    fun logoSha256(orgId: Long): String? = db.withConnection { conn ->
        conn.queryOne("SELECT sha256 FROM master_org_logos WHERE org_id = ?", orgId) { it.getString(1) }
    }

    /** Removes an organisation's rows (Discard, §7.5). Only a `provisioning` organisation may be discarded. */
    fun deleteProvisioning(conn: Connection, orgId: Long) {
        conn.update("DELETE FROM master_console_logins WHERE org_id = ?", orgId)
        conn.update("DELETE FROM master_org_logos WHERE org_id = ?", orgId)
        conn.update("DELETE FROM master_org_secrets WHERE org_id = ?", orgId)
        val removed = conn.update("DELETE FROM master_orgs WHERE org_id = ? AND status = ?", orgId, OrgStatus.PROVISIONING.db)
        check(removed == 1) { "only an organisation that is still being set up can be discarded" }
    }

    // ------------------------------------------------------------------------------------------------ secrets

    fun secrets(orgId: Long): OrgSecretsRecord? = db.withConnection { secrets(it, orgId) }

    fun secrets(conn: Connection, orgId: Long): OrgSecretsRecord? =
        conn.queryOne("SELECT * FROM master_org_secrets WHERE org_id = ?", orgId) { rs ->
            OrgSecretsRecord(
                orgId = rs.getLong("org_id"),
                rootPrivateSealed = rs.getBytes("root_private_sealed"),
                rootPublicSpki = rs.getString("root_public_spki"),
                dbPasswordSealed = rs.getBytes("db_password_sealed"),
                kekVersion = rs.getLong("kek_version"),
                delegationSerial = rs.getLong("delegation_serial"),
                delegationValidToMs = rs.getLong("delegation_valid_to_ms"),
            )
        }

    /** Step `ROLE_DB` stores the sealed password first; the root fields are filled by step `ROOT`. */
    fun insertSecrets(conn: Connection, orgId: Long, dbPasswordSealed: ByteArray, kekVersion: Long) {
        conn.update(
            "INSERT INTO master_org_secrets(org_id, root_private_sealed, root_public_spki, db_password_sealed, kek_version, " +
                "delegation_serial, delegation_valid_to_ms) VALUES(?,?,?,?,?,0,0)",
            orgId, ByteArray(0), "", dbPasswordSealed, kekVersion,
        )
    }

    fun setRoot(conn: Connection, orgId: Long, rootPrivateSealed: ByteArray, rootPublicSpki: String) {
        conn.update(
            "UPDATE master_org_secrets SET root_private_sealed = ?, root_public_spki = ? WHERE org_id = ?",
            rootPrivateSealed, rootPublicSpki, orgId,
        )
    }

    /** Records a delegation the master issued. The serial never goes down (the hub refuses a lower one anyway). */
    fun setDelegation(conn: Connection, orgId: Long, serial: Long, validToMs: Long) {
        val changed = conn.update(
            "UPDATE master_org_secrets SET delegation_serial = ?, delegation_valid_to_ms = ? WHERE org_id = ? AND delegation_serial < ?",
            serial, validToMs, orgId, serial,
        )
        check(changed == 1) { "delegation serial $serial is not higher than the stored one" }
    }

    // ------------------------------------------------------------------------------------------------ meta

    fun meta(key: String): String? = db.withConnection { conn -> conn.queryOne("SELECT v FROM master_meta WHERE k = ?", key) { it.getString(1) } }

    fun putMeta(key: String, value: String) {
        db.immediate { conn ->
            conn.update("INSERT INTO master_meta(k, v) VALUES(?, ?) ON CONFLICT (k) DO UPDATE SET v = EXCLUDED.v", key, value)
        }
    }

    private fun orgRow(rs: ResultSet) = OrgRecord(
        orgId = rs.getLong("org_id"),
        slug = rs.getString("slug"),
        displayName = rs.getString("display_name"),
        description = rs.getString("description"),
        status = OrgStatus.of(rs.getString("status")),
        provisioningStep = rs.getString("provisioning_step")?.let { ProvisioningStep.valueOf(it) },
        dbName = rs.getString("db_name"),
        dbRole = rs.getString("db_role"),
        dataDir = rs.getString("data_dir"),
        rootFingerprint = rs.getString("root_fingerprint"),
        listingAllowedByMaster = rs.getLong("listing_allowed_by_master") != 0L,
        listedByOrg = rs.getLong("listed_by_org") != 0L,
        maxDevices = rs.getLong("max_devices").toInt(),
        publicPort = rs.getLong("public_port").toInt(),
        adminPort = rs.getLong("admin_port").toInt(),
        createdAtMs = rs.getLong("created_at_ms"),
        updatedAtMs = rs.getLong("updated_at_ms"),
        suspendedReason = rs.getString("suspended_reason"),
    )
}

/** The slug is already used by another organisation. */
class SlugTakenException : IllegalArgumentException(MasterStrings.SLUG_TAKEN)

/** M1: every organisation id up to [OrgRules.MAX_ORG_ID] is used, so there is no loopback port pair left for another. */
class MasterFullException : IllegalStateException(MasterStrings.MASTER_FULL)

/** What [MasterStore.syncConsoleLogins] changed. */
data class ConsoleLoginSync(val added: Int, val removed: Int, val conflicts: List<String>)

/** The first administrator's address already signs in to another organisation (§7.5). */
class EmailTakenException : IllegalArgumentException(MasterStrings.EMAIL_TAKEN)
