package com.transfer.flash.server.master

import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.server.auth.HubKeyStore
import com.transfer.flash.server.auth.generateEcKeyPair
import com.transfer.flash.server.auth.sha256FingerprintHex
import com.transfer.flash.server.auth.toBase64Spki
import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.security.SecureFiles
import com.transfer.flash.server.storage.immediate
import java.nio.file.Files
import java.nio.file.Path
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.slf4j.LoggerFactory

/** What the operator typed into the Create form (§7.5; M3 has no description and no email, §15 M3 decisions 2 and 4). */
data class NewOrg(val displayName: String, val slug: String, val maxDevices: Long)

/** How the first admin of a new organisation gets in (§15 M3 decision 2): the hub's own setup page and its one-time code. */
data class SetupCode(val address: String, val code: String)

sealed interface ProvisionOutcome {
    /** A form field was refused; nothing was created. [field] is `name`, `slug` or `maxDevices`. */
    data class Refused(val field: String, val message: String) : ProvisionOutcome

    /** The organisation is active. [setup] is null once its first admin exists. */
    data class Ready(val org: OrgRecord, val setup: SetupCode?) : ProvisionOutcome

    /** [step] failed; the organisation stays `provisioning` and the console offers Retry and Discard. */
    data class Stopped(val org: OrgRecord, val step: ProvisioningStep, val error: String) : ProvisionOutcome
}

/**
 * Creates organisations (MASTER-MULTITENANT-PLAN §7.5). Each step checks what already exists before it acts and records
 * itself in `master_orgs.provisioning_step` when it completes, so Retry continues after the last completed step and a
 * crash at any point leaves nothing that Retry or Discard cannot finish.
 *
 * The root private key exists only in memory and, sealed under the master key, in `master_org_secrets`. The tenant's
 * database password exists only sealed. Neither is ever logged; a failed step reports its own short reason.
 *
 * @param orgsRoot the directory that holds one data directory per organisation (`<orgsRoot>/<orgId>`).
 * @param publicUrl the master's public URL, for the setup address shown to the operator.
 * @param onStep called when a step has done its work but before it is recorded, and on each failure: the production
 *   caller logs it as a probe line. An exception it throws stops the step there, which is how the tests crash every step
 *   at its worst moment.
 */
class OrgProvisioner(
    private val store: MasterStore,
    private val audit: MasterAudit,
    private val kek: SecretBox,
    private val databases: TenantDatabases,
    private val runtimes: TenantRuntimes,
    private val delegations: OrgDelegations,
    private val orgsRoot: Path,
    private val publicUrl: String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
    private val onStep: (orgId: Long, step: ProvisioningStep, failure: Throwable?) -> Unit = ::logStep,
) {
    private val locks = ConcurrentHashMap<Long, Mutex>()

    /** Validates the form, inserts the row and runs every step. */
    suspend fun create(input: NewOrg, actor: String): ProvisionOutcome {
        val name = when (val r = OrgRules.displayName(input.displayName)) {
            is OrgRules.Result.Ok -> r.value
            is OrgRules.Result.Refused -> return ProvisionOutcome.Refused("name", r.message)
        }
        val slug = when (val r = OrgRules.slug(input.slug)) {
            is OrgRules.Result.Ok -> r.value
            is OrgRules.Result.Refused -> return ProvisionOutcome.Refused("slug", r.message)
        }
        val maxDevices = when (val r = OrgRules.maxDevices(input.maxDevices)) {
            is OrgRules.Result.Ok -> r.value
            is OrgRules.Result.Refused -> return ProvisionOutcome.Refused("maxDevices", r.message)
        }
        val org = try {
            store.db.immediate { conn ->
                val id = store.nextOrgId(conn)
                check(id <= OrgRules.MAX_ORG_ID) { "the master is full: no ports are left for another organisation" }
                store.insertProvisioning(conn, id, slug, name, maxDevices, orgsRoot.resolve(id.toString()).toString()).also {
                    audit.record(conn, actor, "org.create.start", "org:$id", "slug=$slug maxDevices=$maxDevices")
                }
            }
        } catch (e: SlugTakenException) {
            return ProvisionOutcome.Refused("slug", MasterStrings.SLUG_TAKEN)
        }
        onStep(org.orgId, ProvisioningStep.ROW, null)
        return advance(org.orgId, actor)
    }

    /** Continues an organisation that stopped. An active one answers [ProvisionOutcome.Ready] and nothing runs. */
    suspend fun retry(orgId: Long, actor: String): ProvisionOutcome? {
        store.org(orgId) ?: return null
        return advance(orgId, actor)
    }

    /**
     * Removes an organisation that is still being set up: its hub, database, role, directory and rows. Returns false when
     * it is not `provisioning` (an active organisation is never discarded; M8 adds deletion with its own safeguards).
     */
    suspend fun discard(orgId: Long, actor: String): Boolean = lock(orgId).withLock {
        val org = store.org(orgId) ?: return@withLock false
        if (org.status != OrgStatus.PROVISIONING) return@withLock false
        runtimes.stop(orgId)
        databases.drop(org.dbName)
        deleteDataDir(org)
        store.db.immediate { conn ->
            store.deleteProvisioning(conn, orgId)
            audit.record(conn, actor, "org.discard", "org:$orgId", "slug=${org.slug}")
        }
        locks.remove(orgId)
        true
    }

    /** The setup address and code while [org]'s hub has no administrator; null once it has one or when it is not running. */
    suspend fun setupCode(org: OrgRecord): SetupCode? {
        val code = runtimes.running(org.orgId)?.admins?.setupCode() ?: return null
        return SetupCode("${publicUrl.trimEnd('/')}/o/${org.slug}/console/#/setup", code)
    }

    private fun lock(orgId: Long): Mutex = locks.computeIfAbsent(orgId) { Mutex() }

    private suspend fun advance(orgId: Long, actor: String): ProvisionOutcome = lock(orgId).withLock {
        var org = store.org(orgId) ?: error("organisation $orgId does not exist")
        if (org.status != OrgStatus.PROVISIONING) return@withLock ProvisionOutcome.Ready(org, setupCode(org))
        var next = (org.provisioningStep ?: ProvisioningStep.ROW).next
        while (next != null) {
            val step: ProvisioningStep = next
            try {
                run(org, step, actor)
                onStep(orgId, step, null)
            } catch (e: Exception) {
                onStep(orgId, step, e)
                val reason = reason(e)
                audit.record(actor, "org.create.stopped", "org:$orgId", "step=${step.name} error=$reason")
                return@withLock ProvisionOutcome.Stopped(store.org(orgId) ?: org, step, reason)
            }
            if (step != ProvisioningStep.ACTIVE) store.db.immediate { conn -> store.setStep(conn, orgId, step) }
            org = store.org(orgId) ?: error("organisation $orgId vanished")
            next = step.next
        }
        ProvisionOutcome.Ready(org, setupCode(org))
    }

    private suspend fun run(org: OrgRecord, step: ProvisioningStep, actor: String) {
        when (step) {
            ProvisioningStep.ROW -> Unit
            ProvisioningStep.DIR -> makeDataDir(org)
            ProvisioningStep.ROLE_DB -> roleAndDatabase(org)
            ProvisioningStep.ROOT -> rootKey(org)
            ProvisioningStep.HUB_KEY -> HubKeyStore(Path.of(org.dataDir)).loadOrCreateDelegateKey()
            ProvisioningStep.DELEGATION -> firstDelegation(org, actor)
            ProvisioningStep.RUNTIME -> runtimes.start(org)
            ProvisioningStep.ADMIN -> (runtimes.running(org.orgId) ?: runtimes.start(org)).admins.listAdmins()
            ProvisioningStep.ACTIVE -> store.db.immediate { conn ->
                store.setStatus(conn, org.orgId, OrgStatus.ACTIVE)
                audit.record(conn, actor, "org.create", "org:${org.orgId}", "slug=${org.slug}")
            }
        }
    }

    private fun makeDataDir(org: OrgRecord) {
        val dir = dataDir(org)
        Files.createDirectories(dir)
        check(SecureFiles.restrictDirectory(dir)) { "the organisation's directory could not be made private" }
    }

    private fun roleAndDatabase(org: OrgRecord) {
        val sealed = store.secrets(org.orgId)?.dbPasswordSealed ?: run {
            val password = ByteArray(32).also(random::nextBytes).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
            val box = kek.sealBytes(password.toByteArray(Charsets.US_ASCII), MasterSeal.dbPassword(org.orgId))
            store.db.immediate { conn -> store.insertSecrets(conn, org.orgId, box, KEK_VERSION) }
            box
        }
        val password = String(kek.openBytes(sealed, MasterSeal.dbPassword(org.orgId)), Charsets.US_ASCII)
        databases.ensure(org.dbName, password)
    }

    private fun rootKey(org: OrgRecord) {
        val secrets = store.secrets(org.orgId) ?: error("the database step did not store its secrets")
        if (secrets.rootPublicSpki.isNotEmpty()) return
        val pair = FlashCrypto.generateEcKeyPair()
        val spki = pair.toBase64Spki()
        val encoded = pair.private.encoded
        val sealed = try {
            kek.sealBytes(encoded, MasterSeal.rootPrivateKey(org.orgId))
        } finally {
            encoded.fill(0)
        }
        store.db.immediate { conn ->
            store.setRoot(conn, org.orgId, sealed, spki)
            store.setRootFingerprint(conn, org.orgId, FlashCrypto.sha256FingerprintHex(spki))
        }
    }

    private fun firstDelegation(org: OrgRecord, actor: String) {
        val secrets = store.secrets(org.orgId) ?: error("the database step did not store its secrets")
        if (secrets.delegationSerial > 0 && Files.isRegularFile(delegations.file(org))) return
        delegations.issue(
            org, delegations.hubPublicKey(org), org.maxDevices, validToMs = clock() + OrgDelegations.VALID_DAYS * OrgDelegations.DAY_MS,
            actor = actor, action = "org.delegation.issue",
        )
    }

    private fun dataDir(org: OrgRecord): Path {
        val dir = Path.of(org.dataDir).toAbsolutePath().normalize()
        check(dir.parent == orgsRoot.toAbsolutePath().normalize()) { "organisation ${org.orgId}'s directory is outside the organisations' root" }
        return dir
    }

    private fun deleteDataDir(org: OrgRecord) {
        val dir = dataDir(org)
        if (Files.exists(dir)) check(dir.toFile().deleteRecursively()) { "the organisation's directory could not be deleted" }
    }

    companion object {
        /** `master_org_secrets.kek_version` of every row sealed with today's `master.kek` (rotation is M8). */
        const val KEK_VERSION: Long = 1

        private val log = LoggerFactory.getLogger(OrgProvisioner::class.java)

        /** The production [onStep]: one probe line per step, the failure's short reason and never a secret. */
        fun logStep(orgId: Long, step: ProvisioningStep, failure: Throwable?) {
            if (failure == null) {
                log.info("master.org.step org={} step={} result=done", orgId, step)
            } else {
                log.warn("master.org.step org={} step={} result=failed error={}", orgId, step, reason(failure))
            }
        }

        /** The operator's one-line reason: the exception's own message, which every step words without secrets. */
        private fun reason(e: Throwable): String = (e.message ?: e.javaClass.simpleName).replace(Regex("\\s+"), " ").take(200)
    }
}
