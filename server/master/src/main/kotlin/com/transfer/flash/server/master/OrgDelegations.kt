package com.transfer.flash.server.master

import com.transfer.flash.core.hubprotocol.certs.DelegationCert
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.server.auth.DelegationIssuer
import com.transfer.flash.server.auth.DelegationManager
import com.transfer.flash.server.auth.HubKeyStore
import com.transfer.flash.server.auth.parsePrivateKeyPkcs8
import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.storage.immediate
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64

/**
 * Issues an organisation's delegation with its sealed root key and writes it where its hub reads it (MASTER-MULTITENANT-PLAN
 * §7.5: first delegation, `max_devices` change, renewal). The hub reloads a replaced file by itself (`watchDelegationFile`).
 *
 * The new serial is one more than the higher of the stored serial and the serial already in the file, so a crash between
 * writing the file and committing the row can never make the next delegation repeat a serial the hub has seen (the hub
 * refuses anything not strictly higher). The file is written inside the row's transaction: when the write fails nothing
 * is committed and the old file stays, when the commit fails the file is ahead and the next issue skips past it.
 */
class OrgDelegations(
    private val store: MasterStore,
    private val audit: MasterAudit,
    private val kek: SecretBox,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** The delegation now in [org]'s data directory, or null when there is none or it cannot be read. */
    fun current(org: OrgRecord): DelegationCert? = read(file(org))

    /**
     * Issues and installs a delegation for [org]'s hub key [hubPublicSpki], valid until [validToMs], for [maxDevices]
     * devices (or, when null, the organisation's current `max_devices` read inside the write lock), and records it as
     * [action] by [actor]. [updateRow] runs in the same transaction (the `max_devices` column).
     */
    fun issue(
        org: OrgRecord,
        hubPublicSpki: String,
        maxDevices: Int?,
        validToMs: Long,
        actor: String,
        action: String,
        updateRow: (java.sql.Connection) -> Unit = {},
    ): DelegationCert = store.db.immediate { conn ->
        val secrets = store.secrets(conn, org.orgId) ?: error("organisation ${org.orgId} has no root key")
        check(secrets.rootPublicSpki.isNotEmpty()) { "organisation ${org.orgId} has no root key" }
        val limit = maxDevices ?: (store.org(conn, org.orgId) ?: error("organisation ${org.orgId} does not exist")).maxDevices
        val file = file(org)
        val serial = maxOf(secrets.delegationSerial, read(file)?.serial ?: 0L) + 1
        val root = FlashCrypto.parsePrivateKeyPkcs8(
            Base64.getEncoder().encodeToString(kek.openBytes(secrets.rootPrivateSealed, MasterSeal.rootPrivateKey(org.orgId))),
        )
        val now = clock()
        val cert = DelegationIssuer.issueUntil(
            rootPrivateKey = root,
            rootPublicSpki = secrets.rootPublicSpki,
            delegatePublicSpki = hubPublicSpki,
            scopes = SCOPES,
            maxDevices = limit,
            validToMs = validToMs,
            serial = serial,
            nowMs = now,
        )
        updateRow(conn)
        store.setDelegation(conn, org.orgId, serial, cert.validTo)
        audit.record(conn, actor, action, "org:${org.orgId}", "serial=$serial maxDevices=$limit validTo=${cert.validTo}")
        DelegationIssuer.write(file, cert)
        cert
    }

    /**
     * [org]'s hub key as the hub stores it (`server-identity.pub`, written by the `HUB_KEY` step). A renewal reads it from
     * there and not from the current delegation, so a missing or damaged delegation file can still be replaced.
     */
    fun hubPublicKey(org: OrgRecord): String {
        val file = HubKeyStore(Path.of(org.dataDir)).delegatePubFile
        check(Files.isRegularFile(file)) { "its hub key is missing" }
        return Files.readString(file).trim()
    }

    /** Where [org]'s hub reads its delegation (the hub's default, `<dataDir>/delegation.cert`). */
    fun file(org: OrgRecord): Path = Path.of(org.dataDir).resolve(FILE_NAME)

    private fun read(file: Path): DelegationCert? =
        if (!Files.isRegularFile(file)) null else runCatching { HubRestCodec.decode<DelegationCert>(Files.readString(file)) }.getOrNull()

    companion object {
        const val FILE_NAME: String = "delegation.cert"

        /** The deploy guide's default scopes (§7.5). `enrol:admin` is not needed: the console creates admins itself. */
        val SCOPES: Set<String> = setOf("enrol:member", "enrol:dept_admin", "revoke:member")

        const val VALID_DAYS: Long = 90
        const val RENEW_BEFORE_DAYS: Long = 30
        const val DAY_MS: Long = DelegationManager.DAY_MS
    }
}
