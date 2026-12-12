package com.transfer.flash.server.identity

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.transfer.flash.core.hubprotocol.certs.DeviceCert
import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.server.admin.AuditFilter
import com.transfer.flash.server.admin.AuditLogger
import com.transfer.flash.server.auth.generateEcKeyPair
import com.transfer.flash.server.auth.issue
import com.transfer.flash.server.auth.toBase64Spki
import com.transfer.flash.server.directory.DepartmentMember
import com.transfer.flash.server.directory.MemberRole
import com.transfer.flash.server.directory.OrganizationDirectory
import com.transfer.flash.server.storage.Migrator
import com.transfer.flash.server.storage.ServerDatabase
import org.slf4j.LoggerFactory
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import com.transfer.flash.server.testing.PostgresTestDatabase

class DeviceNameServiceTest {

    private class Harness {
        var now: Long = 1_800_000_000_000L
        val db = PostgresTestDatabase.fresh()
        val identities = IdentityStore.open(db)
        val directory = OrganizationDirectory.open(db, clock = { now })
        val audit = AuditLogger(db, clock = { now })
        val service = DeviceNameService(identities, directory, audit)
        private val issuer = FlashCrypto.generateEcKeyPair()

        fun enrol(
            deviceId: String,
            friendlyName: String? = "Initial $deviceId",
            department: String? = "eng",
            registerInDirectory: Boolean = true,
        ) {
            val key = FlashCrypto.generateEcKeyPair()
            val tok = "tok-$deviceId-${now++}"
            identities.createInvite(tok, department, "member", emptySet(), emptySet(), now + 100_000, 1, now)
            val outcome = identities.enroll(tok, deviceId, key.toBase64Spki(), friendlyName, now, 100, 1L) { serial, _ ->
                DeviceCert.issue(
                    issuer.private,
                    issuer.toBase64Spki(),
                    deviceId,
                    key.toBase64Spki(),
                    "member",
                    department,
                    now - 1000,
                    now + 100_000,
                    serial,
                )
            }
            val enrolled = assertIs<EnrollOutcome.Enrolled>(outcome)
            if (registerInDirectory) {
                directory.registerMember(
                    DepartmentMember(
                        deviceId = deviceId,
                        departmentId = department.orEmpty(),
                        displayName = enrolled.device.name,
                        role = MemberRole.MEMBER,
                        subjectPublicKey = key.toBase64Spki(),
                    ),
                )
            }
        }
    }

    @Test
    fun deviceRenameUpdatesBothTablesBumpsVersionOnceAndNeverLogsFullName() {
        val h = Harness()
        h.enrol("dev-alpha-01", friendlyName = "  Old\u202E  Name  ")
        assertEquals("Old Name", h.identities.device("dev-alpha-01")!!.name)
        assertEquals("Old Name", h.directory.getDepartmentMember("dev-alpha-01")!!.displayName)
        val versionBefore = h.directory.currentVersion

        val root = LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME) as Logger
        val beforeLevel = root.level
        val appender = ListAppender<ILoggingEvent>().also { it.start() }
        root.level = Level.INFO
        root.addAppender(appender)
        val outcome: NameChangeOutcome
        try {
            outcome = h.service.setName("dev-alpha-01", "  Aurora   Prime\u200B  ", "dev-alpha-01", NameChangeSource.DEVICE)
        } finally {
            root.detachAppender(appender)
            root.level = beforeLevel
        }

        val changed = assertIs<NameChangeOutcome.Changed>(outcome)
        assertEquals("Aurora Prime", changed.name)
        assertFalse(changed.locked)
        assertEquals("Aurora Prime", h.identities.device("dev-alpha-01")!!.name)
        assertEquals("Aurora Prime", h.directory.getDepartmentMember("dev-alpha-01")!!.displayName)
        assertFalse(h.identities.isNameLocked("dev-alpha-01"))
        assertEquals(versionBefore + 1, h.directory.currentVersion)

        val audits = h.audit.query(AuditFilter(actionPrefix = "device.name."))
        assertEquals(1, audits.size)
        assertEquals("device.name.change", audits.single().action)
        assertTrue(audits.single().details.contains("name"))
        assertFalse(audits.single().details.contains("Aurora Prime"), "audit details must never leak full name")

        val infoMessages = appender.list.joinToString("\n") { it.formattedMessage }
        assertFalse(infoMessages.contains("Aurora Prime"), "INFO logs must never leak full name")
    }

    @Test
    fun adminRenameLocksNameDeviceRenameRejectedUntilUnlocked() {
        val h = Harness()
        h.enrol("dev-1", friendlyName = "Initial")
        val v0 = h.directory.currentVersion

        val adminOutcome = h.service.setName("dev-1", "Corp Device", "boss", NameChangeSource.ADMIN)
        val changed = assertIs<NameChangeOutcome.Changed>(adminOutcome)
        assertEquals("Corp Device", changed.name)
        assertTrue(changed.locked)
        assertTrue(h.identities.isNameLocked("dev-1"))
        assertEquals("Corp Device", h.identities.device("dev-1")!!.name)
        assertEquals("Corp Device", h.directory.getDepartmentMember("dev-1")!!.displayName)
        assertEquals(v0 + 1, h.directory.currentVersion)

        val blocked = h.service.setName("dev-1", "My Phone", "dev-1", NameChangeSource.DEVICE)
        val locked = assertIs<NameChangeOutcome.Locked>(blocked)
        assertEquals("Corp Device", locked.currentName)
        assertEquals("Corp Device", h.identities.device("dev-1")!!.name)
        assertEquals("Corp Device", h.directory.getDepartmentMember("dev-1")!!.displayName)
        assertEquals(v0 + 1, h.directory.currentVersion)

        assertTrue(h.service.unlockName("dev-1", "boss"))
        assertFalse(h.identities.isNameLocked("dev-1"))
        val unlockAudits = h.audit.query(AuditFilter(actionPrefix = "device.name.unlock"))
        assertEquals(1, unlockAudits.size)

        val selfAfterUnlock = h.service.setName("dev-1", "My Phone", "dev-1", NameChangeSource.DEVICE)
        val updated = assertIs<NameChangeOutcome.Changed>(selfAfterUnlock)
        assertEquals("My Phone", updated.name)
        assertFalse(updated.locked)
        assertEquals("My Phone", h.identities.device("dev-1")!!.name)
        assertEquals("My Phone", h.directory.getDepartmentMember("dev-1")!!.displayName)
    }

    /**
     * ERROR-1104 (review N1): the client forgets its copy of the lock when it unenrols, so after a local rename it
     * re-enrols offering a different name. The registry keeps the locked name and the lock.
     */
    @Test
    fun reEnrollingKeepsAnAdminLockedName() {
        val h = Harness()
        h.enrol("dev-1", friendlyName = "Initial")
        assertIs<NameChangeOutcome.Changed>(h.service.setName("dev-1", "Corp Device", "boss", NameChangeSource.ADMIN))
        assertTrue(h.identities.setStatus("dev-1", DeviceStatus.UNENROLLED, h.now))

        h.enrol("dev-1", friendlyName = "My Phone")

        val device = h.identities.device("dev-1")!!
        assertEquals(DeviceStatus.ACTIVE, device.status)
        assertEquals("Corp Device", device.name)
        assertTrue(h.identities.isNameLocked("dev-1"))
        assertEquals("Corp Device", h.directory.getDepartmentMember("dev-1")!!.displayName)

        // Without a lock the name offered at re-enrolment is taken, as before.
        assertTrue(h.service.unlockName("dev-1", "boss"))
        assertTrue(h.identities.setStatus("dev-1", DeviceStatus.UNENROLLED, h.now))
        h.enrol("dev-1", friendlyName = "My Phone")
        assertEquals("My Phone", h.identities.device("dev-1")!!.name)
        assertFalse(h.identities.isNameLocked("dev-1"))
    }

    @Test
    fun unchangedOrNormalizationEquivalentNameIsNoOp() {
        val h = Harness()
        h.enrol("dev-1", friendlyName = "Café")
        val v0 = h.directory.currentVersion

        val same = h.service.setName("dev-1", "  Cafe\u0301  ", "dev-1", NameChangeSource.DEVICE)
        val unchanged = assertIs<NameChangeOutcome.Unchanged>(same)
        assertEquals("Café", unchanged.name)
        assertFalse(unchanged.locked)
        assertEquals(v0, h.directory.currentVersion)
        assertTrue(h.audit.query(AuditFilter()).isEmpty())
    }

    @Test
    fun invalidNamesAndInactiveOrMissingDevicesAreRejected() {
        val h = Harness()
        h.enrol("dev-active", friendlyName = "Active")
        h.enrol("dev-revoked", friendlyName = "Revoked")
        h.identities.setStatus("dev-revoked", DeviceStatus.REVOKED, h.now)
        h.enrol("dev-unenrolled", friendlyName = "Left")
        h.identities.setStatus("dev-unenrolled", DeviceStatus.UNENROLLED, h.now)

        assertIs<NameChangeOutcome.InvalidName>(h.service.setName("dev-active", "", "dev-active", NameChangeSource.DEVICE))
        assertIs<NameChangeOutcome.InvalidName>(h.service.setName("dev-active", "   \u0000\u202E\u200B  ", "dev-active", NameChangeSource.DEVICE))
        assertIs<NameChangeOutcome.NotActive>(h.service.setName("dev-revoked", "New", "dev-revoked", NameChangeSource.DEVICE))
        assertIs<NameChangeOutcome.NotActive>(h.service.setName("dev-unenrolled", "New", "dev-unenrolled", NameChangeSource.DEVICE))
        assertIs<NameChangeOutcome.NotActive>(h.service.setName("missing", "New", "missing", NameChangeSource.DEVICE))
    }

    @Test
    fun deviceWithoutDirectoryRowStillRenamesRegistryCleanly() {
        val h = Harness()
        h.enrol("dev-nodir", friendlyName = "Initial", department = null, registerInDirectory = false)
        val v0 = h.directory.currentVersion

        val res = h.service.setName("dev-nodir", "Solo Device", "dev-nodir", NameChangeSource.DEVICE)
        val changed = assertIs<NameChangeOutcome.Changed>(res)
        assertEquals("Solo Device", changed.name)
        assertEquals("Solo Device", h.identities.device("dev-nodir")!!.name)
        assertEquals(v0, h.directory.currentVersion)
    }

    @Test
    fun aDeviceRowWrittenWithoutTheNameLockColumnIsUnlocked() {
        // SQLite step 5 (name lock) is part of the M1 baseline (ADR-394): a 2.3.x row from before it reads as unlocked.
        PostgresTestDatabase.fresh().use { db ->
            // The v1 baseline (ADR-394), as a hub that predates every later identity step left it.
            Migrator(db).apply { register(IdentityStore.COMPONENT, IdentityStore.MIGRATIONS.take(1)); migrate() }
            assertEquals(1, Migrator(db).currentVersion(IdentityStore.COMPONENT))
            db.withTransaction { c ->
                c.createStatement().use {
                    it.execute(
                        "INSERT INTO hub_devices(device_id, subject_public_key, serial, name, department, role, enrolled_at, cert_expiry, " +
                            "status, status_changed_at) VALUES('dev-v4','AAAA',1,'Legacy','eng','member',1,2,'ACTIVE',1)",
                    )
                }
            }

            val store = IdentityStore.open(db)
            assertEquals(IdentityStore.MIGRATIONS.size, Migrator(db).currentVersion(IdentityStore.COMPONENT))
            val dev = store.device("dev-v4")!!
            assertFalse(dev.nameLockedByAdmin)
            assertTrue(store.setNameLocked("dev-v4", true))
            assertTrue(store.isNameLocked("dev-v4"))
            assertTrue(store.device("dev-v4")!!.nameLockedByAdmin)
        }
    }

    @Test
    fun twoHundredConcurrentTwoThreadRenamesKeepBothTablesIdentical() {
        val h = Harness()
        h.enrol("dev-race", friendlyName = "Start")
        val pool = Executors.newFixedThreadPool(2)
        try {
            for (i in 1..200) {
                val ready = CountDownLatch(2)
                val go = CountDownLatch(1)
                val f1 = pool.submit {
                    ready.countDown()
                    go.await()
                    h.service.setName("dev-race", "ThreadA-$i", "dev-race", NameChangeSource.DEVICE)
                }
                val f2 = pool.submit {
                    ready.countDown()
                    go.await()
                    h.service.setName("dev-race", "ThreadB-$i", "dev-race", NameChangeSource.DEVICE)
                }
                assertTrue(ready.await(5, TimeUnit.SECONDS))
                go.countDown()
                f1.get(5, TimeUnit.SECONDS)
                f2.get(5, TimeUnit.SECONDS)

                val registryName = h.identities.device("dev-race")!!.name
                val dirName = h.directory.getDepartmentMember("dev-race")!!.displayName
                assertEquals(registryName, dirName, "iteration $i drifted: registry=$registryName dir=$dirName")
                assertTrue(registryName == "ThreadA-$i" || registryName == "ThreadB-$i", "unexpected final name at $i: $registryName")
            }
        } finally {
            pool.shutdownNow()
        }
    }
}
