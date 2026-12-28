package com.transfer.flash.server.master

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.transfer.flash.core.hubprotocol.certs.DelegationCert
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.server.auth.DelegationManager
import com.transfer.flash.server.auth.HubKeyStore
import com.transfer.flash.server.auth.JvmEcdsaVerifier
import com.transfer.flash.server.auth.sha256FingerprintHex
import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.security.SecureFiles
import com.transfer.flash.server.storage.immediate
import com.transfer.flash.server.storage.queryOne
import com.transfer.flash.server.tenancy.MailTemplateId
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Creating, retrying and discarding organisations (MASTER-MULTITENANT-PLAN §7.5; §15 M3 guards 1 and 4). */
class OrgProvisionerTest {
    private val db = freshMasterDatabase()
    private val root = Files.createTempDirectory("orgs")
    private var now = 1_765_000_000_000L
    private val kek = SecretBox.ofKey(ByteArray(32) { 3 })
    private val store = MasterStore(db) { now }.also { TestMasterRole.reserveOrgIds(db) }
    private val audit = MasterAudit(db) { now }
    private val databases = TestMasterRole.databases()
    private val runtimes = FakeRuntimes()
    private val delegations = OrgDelegations(store, audit, kek) { now }
    private val failOnce = HashSet<ProvisioningStep>()
    private val steps = ArrayList<String>()
    private val hooks = TestHooks(store, audit)

    /** Throws once after each step in [failOnce] completed but before it is recorded: a crash at the worst moment. */
    private val provisioner = OrgProvisioner(
        store, audit, kek, databases, runtimes, delegations, root, hooks::hooksFor,
        clock = { now },
        onStep = { orgId, step, failure ->
            OrgProvisioner.logStep(orgId, step, failure)
            steps += "$step:${if (failure == null) "done" else "failed"}"
            if (failure == null && failOnce.remove(step)) throw IllegalStateException("injected after $step")
        },
    )

    @AfterTest
    fun cleanUp() {
        store.orgs().forEach { databases.drop(it.dbName) }
        db.close()
        root.toFile().deleteRecursively()
    }

    private fun create(slug: String = "acme", name: String = "Acme Works", max: Long = 50, email: String = BOSS) =
        runBlocking { provisioner.create(NewOrg(name, slug, max, email), "ops") }

    @Test
    fun anOrganisationGetsADatabaseARootAHubKeyAndADelegationAndIsActive() {
        val ready = assertIs<ProvisionOutcome.Ready>(create())
        val org = ready.org
        assertEquals(OrgStatus.ACTIVE, org.status)
        assertNull(org.provisioningStep)
        val first = assertNotNull(ready.firstAdmin, "the operator sees the first admin's link once")
        assertEquals(BOSS, first.link.email)
        assertTrue(first.mailSent)
        assertEquals(listOf(Mailed(org.orgId, BOSS, MailTemplateId.ADMIN_WELCOME, mapOf("link" to first.link.link))), hooks.mailed)
        assertEquals(listOf(BOSS), runBlocking { runtimes.runtimes.getValue(org.orgId).admins.listAdmins() }.map { it.email })
        assertEquals(listOf(BOSS), store.consoleLogins(org.orgId), "the address is the organisation's in the master's index")
        assertTrue(databases.exists(org.dbName))
        assertTrue(SecureFiles.isPrivateToHubAccount(Path.of(org.dataDir)))

        val secrets = store.secrets(org.orgId)!!
        assertEquals(FlashCrypto.sha256FingerprintHex(secrets.rootPublicSpki), org.rootFingerprint)
        val cert = HubRestCodec.decode<DelegationCert>(Files.readString(Path.of(org.dataDir, "delegation.cert")))
        assertEquals(secrets.rootPublicSpki, cert.rootPublicKey)
        assertEquals(HubKeyStore(Path.of(org.dataDir)).loadOrCreateDelegateKey().publicKey, cert.delegatePublicKey)
        assertTrue(cert.verifySignature(JvmEcdsaVerifier), "signed by the sealed root")
        assertEquals(1, cert.serial)
        assertEquals(50, cert.maxDevices)
        assertEquals(OrgDelegations.SCOPES, cert.scopes)
        assertEquals(now + 90 * DelegationManager.DAY_MS, cert.validTo)
        assertEquals(cert.validTo, secrets.delegationValidToMs)
        assertEquals(DelegationManager.rootFingerprint(cert), org.rootFingerprint)
        assertFalse(Files.list(Path.of(org.dataDir)).anyMatch { it.fileName.toString().startsWith("root-identity") }, "the root key never touches disk")
        assertEquals(listOf(org.orgId), runtimes.started)
        assertEquals(listOf("org.create.start", "org.delegation.issue", "org.admin.first", "org.create"), audit.page(10, 0).reversed().map { it.action })
        assertFalse(audit.page(10, 0).any { it.details.contains(BOSS) }, "the audit masks the address")
        assertTrue(audit.verify().ok)
    }

    @Test
    fun aCrashAfterAnyStepIsFinishedByRetryWithoutRedoingWhatWasDone() {
        failOnce += ProvisioningStep.entries.drop(1)
        var outcome = create()
        val id = (outcome as ProvisionOutcome.Stopped).org.orgId
        val seen = ArrayList<ProvisioningStep>()
        var fingerprint: String? = null
        while (outcome is ProvisionOutcome.Stopped) {
            seen += outcome.step
            assertEquals("injected after ${outcome.step}", outcome.error)
            if (outcome.step > ProvisioningStep.ROOT) {
                val current = store.org(id)!!.rootFingerprint
                if (fingerprint != null) assertEquals(fingerprint, current, "the root is made once")
                fingerprint = current
            }
            outcome = runBlocking { provisioner.retry(id, "ops") }!!
        }
        assertEquals(ProvisioningStep.entries.drop(1), seen)
        val ready = assertIs<ProvisionOutcome.Ready>(outcome)
        assertEquals(OrgStatus.ACTIVE, ready.org.status)
        assertEquals(1, store.secrets(id)!!.delegationSerial, "the first delegation was not issued twice")
        assertEquals(fingerprint, ready.org.rootFingerprint)
        assertEquals(listOf(id), runtimes.started)
        assertEquals(1, runBlocking { runtimes.runtimes.getValue(id).admins.listAdmins() }.size, "a repeated ADMIN step makes no second admin")
        assertEquals(listOf(BOSS), store.consoleLogins(id))
        assertTrue(audit.verify().ok)
    }

    @Test
    fun aStoppedOrganisationCanBeDiscardedWithoutATrace() {
        runtimes.failStart = "port 20003 is in use"
        val stopped = assertIs<ProvisionOutcome.Stopped>(create())
        assertEquals(ProvisioningStep.RUNTIME, stopped.step)
        assertEquals("port 20003 is in use", stopped.error)
        val org = stopped.org
        assertTrue(databases.exists(org.dbName))

        assertTrue(runBlocking { provisioner.discard(org.orgId, "ops") })
        assertFalse(databases.exists(org.dbName))
        assertFalse(Files.exists(Path.of(org.dataDir)))
        assertNull(store.org(org.orgId))
        assertNull(store.secrets(org.orgId))
        assertNull(store.consoleLoginOrg(BOSS), "the first admin's address is free again")
        assertEquals("org.discard", audit.page(1, 0).single().action)
        assertTrue(audit.verify().ok)

        runtimes.failStart = null
        assertIs<ProvisionOutcome.Ready>(create(), "the slug is free again")
    }

    @Test
    fun anActiveOrganisationIsNeverDiscarded() {
        val org = assertIs<ProvisionOutcome.Ready>(create()).org
        assertFalse(runBlocking { provisioner.discard(org.orgId, "ops") })
        assertTrue(databases.exists(org.dbName))
        assertEquals(OrgStatus.ACTIVE, store.org(org.orgId)?.status)
        assertFalse(runBlocking { provisioner.discard(424242, "ops") })
    }

    @Test
    fun theFormIsCheckedBeforeAnythingIsCreated() {
        assertEquals(ProvisionOutcome.Refused("name", MasterStrings.NAME_REQUIRED), create(name = " "))
        assertEquals(ProvisionOutcome.Refused("slug", MasterStrings.SLUG_RESERVED), create(slug = "console"))
        assertEquals(ProvisionOutcome.Refused("slug", MasterStrings.SLUG_FORMAT), create(slug = "-x-"))
        assertEquals(ProvisionOutcome.Refused("maxDevices", MasterStrings.MAX_DEVICES_RANGE), create(max = 0))
        assertEquals(ProvisionOutcome.Refused("adminEmail", MasterStrings.EMAIL_INVALID), create(email = "boss at acme"))
        assertEquals(emptyList(), store.orgs())
        assertIs<ProvisionOutcome.Ready>(create())
        assertEquals(ProvisionOutcome.Refused("slug", MasterStrings.SLUG_TAKEN), create(name = "Other"))
        assertEquals(
            ProvisionOutcome.Refused("adminEmail", MasterStrings.EMAIL_TAKEN), create(slug = "other", email = " Boss@ACME.example "),
            "one address signs in to one organisation (§7.8)",
        )
        assertEquals(1, store.orgs().size, "the refused organisation's row is rolled back with the reservation")
    }

    // M1 (review 2026-12-17): a full master refuses with a sentence; it used to throw into a generic 500.
    @Test
    fun aFullMasterRefusesWithASentence() {
        db.withConnection { c ->
            c.createStatement().use { st ->
                st.execute("SELECT setval(pg_get_serial_sequence('master_orgs', 'org_id'), ${OrgRules.MAX_ORG_ID + 1}, false)")
            }
        }
        assertEquals(ProvisionOutcome.Refused("name", MasterStrings.MASTER_FULL), create())
        assertEquals(emptyList(), store.orgs())
    }

    @Test
    fun withMailOffTheLinkIsOnlyShownAndARetryOfAnActiveOrganisationShowsNoLink() {
        hooks.mailOn = false
        val ready = assertIs<ProvisionOutcome.Ready>(create())
        val first = assertNotNull(ready.firstAdmin)
        assertFalse(first.mailSent)
        assertEquals(emptyList(), hooks.mailed)
        assertNull(assertIs<ProvisionOutcome.Ready>(runBlocking { provisioner.retry(ready.org.orgId, "ops") }).firstAdmin)
    }

    @Test
    fun anOrganisationWithoutAReservedAddressFinishesWithoutAnAdministrator() {
        failOnce += ProvisioningStep.HUB_KEY
        val id = assertIs<ProvisionOutcome.Stopped>(create()).org.orgId
        db.immediate { it.createStatement().use { st -> st.execute("DELETE FROM master_console_logins") } }
        val ready = assertIs<ProvisionOutcome.Ready>(runBlocking { provisioner.retry(id, "ops") })
        assertNull(ready.firstAdmin, "an organisation from before M6 gets its first admin from its page")
        assertEquals(emptyList(), runBlocking { runtimes.runtimes.getValue(id).admins.listAdmins() })
        assertEquals(OrgStatus.ACTIVE, ready.org.status)
    }

    @Test
    fun noSecretReachesTheLogOrTheAudit() {
        val appender = ListAppender<ILoggingEvent>().also { it.start() }
        val logger = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
        logger.addAppender(appender)
        try {
            failOnce += ProvisioningStep.DELEGATION
            val id = assertIs<ProvisionOutcome.Stopped>(create()).org.orgId
            runBlocking { provisioner.retry(id, "ops") }
        } finally {
            logger.detachAppender(appender)
        }
        val org = store.orgs().single()
        val secrets = store.secrets(org.orgId)!!
        val password = String(kek.openBytes(secrets.dbPasswordSealed, MasterSeal.dbPassword(org.orgId)))
        val rootKey = java.util.Base64.getEncoder().encodeToString(kek.openBytes(secrets.rootPrivateSealed, MasterSeal.rootPrivateKey(org.orgId)))
        val setupLink = hooks.mailed.single().params.getValue("link")
        val logged = appender.list.joinToString("\n") { it.formattedMessage + (it.throwableProxy?.message ?: "") }
        val audited = audit.page(100, 0).joinToString("\n") { "${it.action} ${it.target} ${it.details}" }
        assertTrue(logged.contains("master.org.step org=${org.orgId} step=DELEGATION result=done"), logged)
        for ((what, secret) in listOf("password" to password, "root key" to rootKey, "setup link" to setupLink, "setup token" to setupLink.substringAfterLast('/'))) {
            assertFalse(logged.contains(secret), "$what in the log")
            assertFalse(audited.contains(secret), "$what in the audit")
        }
        val stored = db.withConnection { c -> c.queryOne("SELECT db_password_sealed FROM master_org_secrets") { it.getBytes(1) } }!!
        assertFalse(String(stored, Charsets.ISO_8859_1).contains(password), "sealed at rest")
        assertEquals(listOf("ROW:done", "DIR:done", "ROLE_DB:done", "ROOT:done", "HUB_KEY:done", "DELEGATION:done", "DELEGATION:failed"), steps.take(7))
    }

    @Test
    fun createRefusesPreExistingNonEmptyDirectoryAndTouchesNothing() {
        val nextId = db.withConnection { c -> c.queryOne("SELECT last_value + CASE WHEN is_called THEN 1 ELSE 0 END FROM master_orgs_org_id_seq") { it.getLong(1) } }!!
        val existingDir = root.resolve(nextId.toString())
        Files.createDirectories(existingDir)
        val sentinel = existingDir.resolve("server-identity.pk8")
        Files.writeString(sentinel, "other-org-key")

        val stopped = assertIs<ProvisionOutcome.Stopped>(create(slug = "globex", name = "Globex"))
        assertEquals(ProvisioningStep.DIR, stopped.step)
        assertTrue(stopped.error.contains("not empty"), stopped.error)
        assertEquals("other-org-key", Files.readString(sentinel), "existing files untouched")

        val retried = assertIs<ProvisionOutcome.Stopped>(runBlocking { provisioner.retry(stopped.org.orgId, "ops") })
        assertEquals(ProvisioningStep.DIR, retried.step)
        assertEquals("other-org-key", Files.readString(sentinel))
    }

    @Test
    fun createRefusesPreExistingRoleOrDatabaseFromAnotherMaster() {
        val nextId = db.withConnection { c -> c.queryOne("SELECT last_value + CASE WHEN is_called THEN 1 ELSE 0 END FROM master_orgs_org_id_seq") { it.getLong(1) } }!!
        val orphanDb = "flash_org_$nextId"
        databases.ensure(orphanDb, "original-password-not-to-be-touched")
        try {
            val stopped = assertIs<ProvisionOutcome.Stopped>(create(slug = "globex", name = "Globex"))
            assertEquals(ProvisioningStep.ROLE_DB, stopped.step)
            assertTrue(stopped.error.contains("already exists"), stopped.error)
            assertNull(store.secrets(stopped.org.orgId), "secrets row not inserted before absence check")

            val retried = assertIs<ProvisionOutcome.Stopped>(runBlocking { provisioner.retry(stopped.org.orgId, "ops") })
            assertEquals(ProvisioningStep.ROLE_DB, retried.step)
            assertTrue(retried.error.contains("already exists"), retried.error)
        } finally {
            databases.drop(orphanDb)
        }
    }

    private companion object {
        const val BOSS = "boss@acme.example"
    }
}
