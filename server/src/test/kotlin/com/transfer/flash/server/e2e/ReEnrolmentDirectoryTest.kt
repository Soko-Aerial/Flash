@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.server.e2e

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.protocol.FlashEnvelope
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.enterprise.DirectorySyncPageResult
import com.transfer.flash.core.enterprise.EnrollmentOutcome
import com.transfer.flash.core.enterprise.EnterpriseHub
import com.transfer.flash.core.enterprise.HubSealingKeyState
import com.transfer.flash.core.enterprise.UnenrolResult
import com.transfer.flash.core.enterprise.relay.FlashRelayClient
import com.transfer.flash.core.enterprise.relay.KtorRelayTransport
import com.transfer.flash.core.enterprise.relay.RelaySessionState
import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.certs.HubAuth
import com.transfer.flash.core.hubprotocol.relay.RelayFrame
import com.transfer.flash.core.hubprotocol.rest.EnrollRequest
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.hubprotocol.rest.SealingKeyRequest
import com.transfer.flash.core.security.enterprise.HubSealingKeyPair
import com.transfer.flash.core.security.enterprise.MemoryEnterpriseTrustStore
import com.transfer.flash.core.security.enterprise.MemoryHubSealingKeyStore
import com.transfer.flash.server.auth.HubRateLimits
import com.transfer.flash.server.cleanupDepartmentTransition
import com.transfer.flash.server.directory.DepartmentMember
import com.transfer.flash.server.directory.DirectoryActor
import com.transfer.flash.server.directory.GroupVisibility
import com.transfer.flash.server.directory.JoinMode
import com.transfer.flash.server.directory.JoinRequestResult
import com.transfer.flash.server.directory.MemberRole
import com.transfer.flash.server.identity.DeviceStatus
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Phase 1 verification suite for `docs/plans/CROSS-DEPARTMENT-RELAY-FIX.md` (A1.1–A1.4 & edge cases):
 * - Re-enrolment with an existing deviceId (unenrolled or active, cross-department or same-department)
 *   bumps the member's directory version, updates `department_id`, re-signs `OrgMemberStatement`, and
 *   serves the new sealing key.
 * - Old department admin rights, group memberships, pre-authorisations, and pending join requests are
 *   cleared via the shared department-move cleanup helper while org-wide groups remain intact.
 * - Open relay sessions are kicked with `re_enrolled` and old bearer tokens are revoked.
 * - Mid-delivery in-flight messages spill to the mailbox and replay once without loss or duplication.
 * - Startup `reconcileDirectory` repairs stale directory departments/roles/scope from `hub_devices`.
 */
class ReEnrolmentDirectoryTest {

    private val hubs = ArrayList<E2eHub>()
    private val devices = ArrayList<KeyedDevice>()
    private val http = HttpClient(CIO)

    @AfterTest
    fun cleanUp() {
        http.close()
        devices.forEach { it.shutdown() }
        hubs.forEach { it.close() }
    }

    private class KeyedDevice(val id: String, val hub: E2eHub) {
        val crypto = E2eCrypto()
        val trust = MemoryEnterpriseTrustStore()
        val keys = MemoryHubSealingKeyStore()
        val received = CopyOnWriteArrayList<RelayFrame.Deliver>()
        @Volatile
        var autoAck: Boolean = true
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val http = HttpClient(CIO) {
            install(HttpTimeout) { requestTimeoutMillis = 15_000; connectTimeoutMillis = 5_000 }
            install(WebSockets)
        }
        private var collecting = false

        val client: EnterpriseHub = EnterpriseHub(
            deviceId = id,
            friendlyName = "Test $id",
            crypto = crypto,
            trustStore = trust,
            scope = scope,
            httpClient = http,
            ownsHttpClient = false,
            allowCleartext = { true },
            clock = hub.clock::now,
            ioDispatcher = Dispatchers.IO,
            sealingKeyStore = keys,
            reauthJitterMs = { 0L },
            relayFactory = { identity ->
                FlashRelayClient(
                    deviceId = id,
                    friendlyName = "Test $id",
                    hubUrl = trust.credentials.value?.hubUrl.orEmpty(),
                    identityProvider = identity,
                    transport = KtorRelayTransport(client = http),
                    jitter = { 0L },
                )
            },
            tickMs = 250L,
            maintenanceEveryMs = 0L,
        )

        fun begin(): KeyedDevice {
            client.start()
            if (!collecting) {
                collecting = true
                scope.launch {
                    client.relay.incomingDeliveries.collect { d ->
                        received += d
                        if (autoAck) client.relay.acknowledgeReceipt(d.id)
                    }
                }
            }
            return this
        }

        suspend fun enrolAndConnect(
            department: String? = "dept-a",
            autoJoinGroups: Set<String> = emptySet(),
            allowedGroups: Set<String> = emptySet(),
            waitForSealing: Boolean = true,
        ): KeyedDevice {
            begin()
            val outcome = client.enroll(
                hub.invite(
                    department = department,
                    autoJoinGroups = autoJoinGroups,
                    allowedGroups = allowedGroups,
                ),
            )
            check(outcome is EnrollmentOutcome.Enrolled) { "enrol failed for $id: $outcome" }
            awaitConnected()
            if (waitForSealing) awaitSealingPublished()
            return this
        }

        suspend fun awaitConnected(timeoutMs: Long = 10_000L) {
            check(eventually(timeoutMs) { client.relay.state.value == RelaySessionState.CONNECTED }) {
                "relay of $id did not connect (state=${client.relay.state.value}, failure=${client.relay.failure.value})"
            }
        }

        suspend fun awaitSealingPublished(timeoutMs: Long = 10_000L) {
            check(eventually(timeoutMs) { client.sealingKeys!!.state.value == HubSealingKeyState.PUBLISHED }) {
                "sealing key of $id not published (state=${client.sealingKeys?.state?.value})"
            }
        }

        fun shutdown() {
            runCatching { client.shutdown() }
            scope.cancel()
            runCatching { http.close() }
        }
    }

    private fun newHub(): E2eHub =
        E2eHub(limits = { HubRateLimits.unlimited() }).provision().start().also { hubs += it }

    private fun newDevice(hub: E2eHub, id: String): KeyedDevice =
        KeyedDevice(id, hub).also { devices += it }

    private fun <T> FlashResult<T>.ok(): T = (this as? FlashResult.Success)?.value
        ?: error("expected FlashResult.Success but got $this")

    private fun envelope(id: String, sender: String, body: String = "opaque-$id") =
        FlashEnvelope(id = id, type = "MSG_TEXT", payloadJson = body, senderId = sender, sentAt = System.currentTimeMillis())

    // ------------------------------------------------------------------------------------------------ A1.1

    @Test
    fun reEnrolmentIntoNewDepartmentBumpsVersionUpdatesDepartmentAndServesNewKey() = runBlocking<Unit> {
        val hub = newHub()
        val dir = hub.services.directory
        dir.createDepartment("dept-a", "Alpha", emptyList(), DirectoryActor.CONSOLE)
        dir.createDepartment("dept-b", "Beta", emptyList(), DirectoryActor.CONSOLE)

        val desktop = newDevice(hub, "dev-desktop").enrolAndConnect(department = "dept-a")
        val phone = newDevice(hub, "dev-phone").enrolAndConnect(department = "dept-a")

        val versionBefore = assertNotNull(dir.getDepartmentMember("dev-phone")).version
        val firstKeyB64 = Base64.getEncoder().encodeToString(assertNotNull(phone.keys.load()).publicKeyEncoded)

        assertEquals(UnenrolResult.DONE, phone.client.unenrol())
        assertNull(hub.services.identities.sealingKey("dev-phone"), "unenrol removes sealing key")

        val reEnrolled = assertIs<EnrollmentOutcome.Enrolled>(phone.client.enroll(hub.invite(department = "dept-b")))
        assertEquals("dept-b", reEnrolled.credentials.deviceCert.department)
        phone.awaitConnected()
        phone.awaitSealingPublished()

        val registry = assertNotNull(hub.services.identities.device("dev-phone"))
        assertEquals("dept-b", registry.department)
        val member = assertNotNull(dir.getDepartmentMember("dev-phone"))
        assertEquals("dept-b", member.departmentId)
        assertTrue(member.version > versionBefore, "re-enrolment must bump member version")

        val secondKeyB64 = Base64.getEncoder().encodeToString(assertNotNull(phone.keys.load()).publicKeyEncoded)
        assertNotEquals(firstKeyB64, secondKeyB64)

        val deptB = desktop.client.directory.fetchDepartmentMembers(hub.url, "dept-b").ok()
        val seenInB = assertNotNull(deptB.firstOrNull { it.deviceId == "dev-phone" })
        assertEquals("dept-b", seenInB.department)
        assertEquals(secondKeyB64, seenInB.sealingPublicKey)
        assertTrue(
            HubSealingKeyPair.verifyBinding(
                Base64.getDecoder().decode(assertNotNull(seenInB.subjectPublicKey)),
                "dev-phone",
                Base64.getDecoder().decode(assertNotNull(seenInB.sealingPublicKey)),
                assertNotNull(seenInB.sealingSignature),
            ),
        )
        assertFalse(desktop.client.directory.fetchDepartmentMembers(hub.url, "dept-a").ok().any { it.deviceId == "dev-phone" })

        val sync = assertIs<DirectorySyncPageResult.Success>(
            desktop.client.directory.fetchDirectorySync(hub.url, since = versionBefore),
        )
        val synced = assertNotNull(sync.dto.members.firstOrNull { it.deviceId == "dev-phone" })
        assertEquals("dept-b", synced.departmentId)
        assertEquals("dept-b", synced.statement.departmentId)
    }

    // ------------------------------------------------------------------------------------------------ A1.3 + auto-join

    @Test
    fun activeReEnrolmentClearsOldDeptAdminsGroupsPreAuthPendingAndAutoJoinsNewDeptGroups() = runBlocking<Unit> {
        val hub = newHub()
        val dir = hub.services.directory
        dir.createDepartment("dept-a", "Alpha", emptyList(), DirectoryActor.CONSOLE)
        dir.createDepartment("dept-b", "Beta", emptyList(), DirectoryActor.CONSOLE)
        dir.createGroup("grp-a", "Alpha Group", "dept-a", GroupVisibility.LISTED, JoinMode.OPEN_IN_SCOPE, emptyList(), DirectoryActor.CONSOLE)
        dir.createGroup("grp-a-pre", "Alpha Preauth", "dept-a", GroupVisibility.LISTED, JoinMode.ADMIN_ONLY, emptyList(), DirectoryActor.CONSOLE)
        dir.createGroup("grp-a-req", "Alpha Approval", "dept-a", GroupVisibility.LISTED, JoinMode.REQUEST_APPROVAL, emptyList(), DirectoryActor.CONSOLE)
        dir.createGroup("grp-b", "Beta Group", "dept-b", GroupVisibility.LISTED, JoinMode.OPEN_IN_SCOPE, emptyList(), DirectoryActor.CONSOLE)
        dir.createGroup("grp-org", "All Staff", "", GroupVisibility.LISTED, JoinMode.OPEN_IN_SCOPE, emptyList(), DirectoryActor.CONSOLE)

        val phone = newDevice(hub, "dev-phone").enrolAndConnect(
            department = "dept-a",
            autoJoinGroups = setOf("grp-a", "grp-org"),
            allowedGroups = setOf("grp-a-pre"),
        )
        dir.addDepartmentAdmin("dept-a", "dev-phone")
        dir.setGroupAdmins("grp-a", listOf("dev-phone"), DirectoryActor.CONSOLE)
        assertIs<JoinRequestResult.Pending>(dir.requestJoinGroup("grp-a-req", "dev-phone", "dept-a", "please"))

        assertTrue("dev-phone" in assertNotNull(dir.getDepartment("dept-a")).adminDeviceIds)
        assertTrue("dev-phone" in assertNotNull(dir.getGroup("grp-a")).memberDeviceIds)
        assertTrue("dev-phone" in assertNotNull(dir.getGroup("grp-a")).adminDeviceIds)
        assertTrue("dev-phone" in assertNotNull(dir.getGroup("grp-org")).memberDeviceIds)

        // Active re-enrol directly into dept-b with auto-join on grp-b.
        assertIs<EnrollmentOutcome.Enrolled>(
            phone.client.enroll(hub.invite(department = "dept-b", autoJoinGroups = setOf("grp-b"))),
        )

        assertFalse("dev-phone" in assertNotNull(dir.getDepartment("dept-a")).adminDeviceIds, "old dept admin cleared")
        assertFalse("dev-phone" in assertNotNull(dir.getGroup("grp-a")).memberDeviceIds, "old dept group member cleared")
        assertFalse("dev-phone" in assertNotNull(dir.getGroup("grp-a")).adminDeviceIds, "old dept group admin cleared")
        assertTrue(dir.listPendingJoinRequests(DirectoryActor.CONSOLE).none { it.deviceId == "dev-phone" && it.groupId == "grp-a-req" })
        val preAuthCount = hub.services.database.withConnection { c ->
            c.prepareStatement("SELECT COUNT(*) FROM dir_preauth WHERE group_id = 'grp-a-pre' AND device_id = 'dev-phone'").use { st ->
                st.executeQuery().use { rs -> rs.next(); rs.getInt(1) }
            }
        }
        assertEquals(0, preAuthCount, "old department pre-authorisation cleared")

        assertTrue("dev-phone" in assertNotNull(dir.getGroup("grp-org")).memberDeviceIds, "org-wide group preserved")
        assertTrue("dev-phone" in assertNotNull(dir.getGroup("grp-b")).memberDeviceIds, "new dept auto-join group added")
        assertEquals("dept-b", assertNotNull(dir.getDepartmentMember("dev-phone")).departmentId)
        assertEquals("dept-b", assertNotNull(dir.getMemberStatement("dev-phone")).departmentId)
    }

    // ------------------------------------------------------------------------------------------------ A1.2

    @Test
    fun activeReEnrolmentKicksOpenRelaySessionAndRevokesOldBearerTokens() = runBlocking<Unit> {
        val hub = newHub()
        val dir = hub.services.directory
        dir.createDepartment("dept-a", "Alpha", emptyList(), DirectoryActor.CONSOLE)
        dir.createDepartment("dept-b", "Beta", emptyList(), DirectoryActor.CONSOLE)

        val phone = newDevice(hub, "dev-phone").enrolAndConnect(department = "dept-a")
        val oldSession = assertNotNull(hub.services.engine.connectionPool.get("dev-phone"))
        assertEquals("dept-a", oldSession.principal?.departmentId)
        val oldBearer = assertNotNull(phone.client.session.bearer(forceRefresh = true))

        assertIs<EnrollmentOutcome.Enrolled>(phone.client.enroll(hub.invite(department = "dept-b")))

        assertTrue(eventually(5_000L) { !oldSession.isOpen }, "old relay session must be kicked")
        assertEquals("re_enrolled", oldSession.reasonClosed)
        assertTrue(
            eventually(5_000L) {
                hub.services.engine.connectionPool.get("dev-phone")?.principal?.departmentId == "dept-b"
            },
            "reconnected relay session must carry new department principal",
        )
        val meWithOldBearer = http.get("${hub.url}${HubContract.PATH_DIRECTORY_ME}") {
            header("Authorization", "Bearer $oldBearer")
        }
        assertEquals(401, meWithOldBearer.status.value, "old bearer must be revoked on re-enrolment")
    }

    // ------------------------------------------------------------------------------------------------ same-dept + idempotency + double

    @Test
    fun sameDepartmentReEnrolmentStillBumpsVersionAndKicksRelaySession() = runBlocking<Unit> {
        val hub = newHub()
        val dir = hub.services.directory
        dir.createDepartment("dept-a", "Alpha", emptyList(), DirectoryActor.CONSOLE)
        dir.createGroup("grp-a", "Alpha Group", "dept-a", GroupVisibility.LISTED, JoinMode.OPEN_IN_SCOPE, emptyList(), DirectoryActor.CONSOLE)

        val phone = newDevice(hub, "dev-phone").enrolAndConnect(department = "dept-a", autoJoinGroups = setOf("grp-a"))
        val oldSession = assertNotNull(hub.services.engine.connectionPool.get("dev-phone"))
        val oldBearer = assertNotNull(phone.client.session.bearer(forceRefresh = true))
        val versionBefore = assertNotNull(dir.getDepartmentMember("dev-phone")).version

        assertIs<EnrollmentOutcome.Enrolled>(phone.client.enroll(hub.invite(department = "dept-a")))

        val memberAfter = assertNotNull(dir.getDepartmentMember("dev-phone"))
        assertEquals("dept-a", memberAfter.departmentId)
        assertTrue(memberAfter.version > versionBefore, "same-department re-enrol must still bump member version")
        assertTrue(dir.currentVersion > versionBefore)
        assertTrue("dev-phone" in assertNotNull(dir.getGroup("grp-a")).memberDeviceIds, "same-department groups stay intact")
        assertTrue(eventually(5_000L) { !oldSession.isOpen }, "same-department active re-enrol still kicks stale session")
        assertEquals("re_enrolled", oldSession.reasonClosed)
        assertEquals(
            401,
            http.get("${hub.url}${HubContract.PATH_DIRECTORY_ME}") { header("Authorization", "Bearer $oldBearer") }.status.value,
        )
    }

    @Test
    fun secondIdenticalReEnrolmentIsIdempotentAndBumpsVersionOnce() = runBlocking<Unit> {
        val hub = newHub()
        val dir = hub.services.directory
        dir.createDepartment("dept-a", "Alpha", emptyList(), DirectoryActor.CONSOLE)
        dir.createDepartment("dept-b", "Beta", emptyList(), DirectoryActor.CONSOLE)
        dir.createGroup("grp-b", "Beta Group", "dept-b", GroupVisibility.LISTED, JoinMode.OPEN_IN_SCOPE, emptyList(), DirectoryActor.CONSOLE)
        dir.createGroup("grp-b-pre", "Beta Preauth", "dept-b", GroupVisibility.LISTED, JoinMode.ADMIN_ONLY, emptyList(), DirectoryActor.CONSOLE)

        val phone = newDevice(hub, "dev-phone").enrolAndConnect(department = "dept-a")

        assertIs<EnrollmentOutcome.Enrolled>(
            phone.client.enroll(hub.invite(department = "dept-b", autoJoinGroups = setOf("grp-b"), allowedGroups = setOf("grp-b-pre"))),
        )
        val dirVerAfterFirst = dir.currentVersion
        val memberAfterFirst = assertNotNull(dir.getDepartmentMember("dev-phone"))
        assertEquals("dept-b", memberAfterFirst.departmentId)

        // Second identical re-enrolment into dept-b with the same autoJoin/allowed groups.
        assertIs<EnrollmentOutcome.Enrolled>(
            phone.client.enroll(hub.invite(department = "dept-b", autoJoinGroups = setOf("grp-b"), allowedGroups = setOf("grp-b-pre"))),
        )
        val dirVerAfterSecond = dir.currentVersion
        val memberAfterSecond = assertNotNull(dir.getDepartmentMember("dev-phone"))

        assertEquals(dirVerAfterFirst + 1L, dirVerAfterSecond, "second identical re-enrolment bumps directory version exactly once")
        assertEquals(dirVerAfterSecond, memberAfterSecond.version)
        assertEquals("dept-b", memberAfterSecond.departmentId)
        assertEquals(1, assertNotNull(dir.getGroup("grp-b")).memberDeviceIds.count { it == "dev-phone" })
        assertEquals(dirVerAfterSecond, assertNotNull(dir.getMemberStatement("dev-phone")).statementSerial)
    }

    @Test
    fun doubleQuickReEnrolmentAcrossThreeDepartmentsCleansUpEachPreviousDepartment() = runBlocking<Unit> {
        val hub = newHub()
        val dir = hub.services.directory
        dir.createDepartment("dept-a", "Alpha", emptyList(), DirectoryActor.CONSOLE)
        dir.createDepartment("dept-b", "Beta", emptyList(), DirectoryActor.CONSOLE)
        dir.createDepartment("dept-c", "Gamma", emptyList(), DirectoryActor.CONSOLE)
        dir.createGroup("grp-a", "G-A", "dept-a", GroupVisibility.LISTED, JoinMode.OPEN_IN_SCOPE, emptyList(), DirectoryActor.CONSOLE)
        dir.createGroup("grp-b", "G-B", "dept-b", GroupVisibility.LISTED, JoinMode.OPEN_IN_SCOPE, emptyList(), DirectoryActor.CONSOLE)
        dir.createGroup("grp-c", "G-C", "dept-c", GroupVisibility.LISTED, JoinMode.OPEN_IN_SCOPE, emptyList(), DirectoryActor.CONSOLE)

        val phone = newDevice(hub, "dev-phone").enrolAndConnect(department = "dept-a", autoJoinGroups = setOf("grp-a"))
        dir.addDepartmentAdmin("dept-a", "dev-phone")

        assertIs<EnrollmentOutcome.Enrolled>(phone.client.enroll(hub.invite(department = "dept-b", autoJoinGroups = setOf("grp-b"))))
        dir.addDepartmentAdmin("dept-b", "dev-phone")
        assertIs<EnrollmentOutcome.Enrolled>(phone.client.enroll(hub.invite(department = "dept-c", autoJoinGroups = setOf("grp-c"))))

        assertEquals("dept-c", assertNotNull(dir.getDepartmentMember("dev-phone")).departmentId)
        assertFalse("dev-phone" in assertNotNull(dir.getDepartment("dept-a")).adminDeviceIds)
        assertFalse("dev-phone" in assertNotNull(dir.getDepartment("dept-b")).adminDeviceIds)
        assertFalse("dev-phone" in assertNotNull(dir.getGroup("grp-a")).memberDeviceIds)
        assertFalse("dev-phone" in assertNotNull(dir.getGroup("grp-b")).memberDeviceIds)
        assertTrue("dev-phone" in assertNotNull(dir.getGroup("grp-c")).memberDeviceIds)
        phone.awaitConnected()
        assertEquals("dept-c", hub.services.engine.connectionPool.get("dev-phone")?.principal?.departmentId)
    }

    // ------------------------------------------------------------------------------------------------ mid-delivery + restart

    @Test
    fun reEnrolmentWhileOldSessionIsMidDeliverySpillsAndDeliversExactlyOnce() = runBlocking<Unit> {
        val hub = newHub()
        val dir = hub.services.directory
        dir.createDepartment("dept-a", "Alpha", emptyList(), DirectoryActor.CONSOLE)
        dir.createDepartment("dept-b", "Beta", emptyList(), DirectoryActor.CONSOLE)

        val desktop = newDevice(hub, "dev-desktop").enrolAndConnect(department = "dept-a")
        val phone = newDevice(hub, "dev-phone").enrolAndConnect(department = "dept-a")
        phone.autoAck = false

        assertTrue(desktop.client.relay.sendEnvelope("dev-phone", envelope("mid-1", "dev-desktop")))
        assertNotNull(awaitItem(phone.received) { it.id == "mid-1" })
        val oldSession = assertNotNull(hub.services.engine.connectionPool.get("dev-phone"))
        assertTrue(oldSession.inFlight.containsKey("mid-1"), "message is unacknowledged in-flight on old session")

        // Enable auto-ack and clear received list right before re-enrolling so replay is observed cleanly.
        phone.received.clear()
        phone.autoAck = true

        assertIs<EnrollmentOutcome.Enrolled>(phone.client.enroll(hub.invite(department = "dept-b")))

        val replayed = assertNotNull(awaitItem(phone.received, 10_000L) { it.id == "mid-1" && it.replay })
        assertEquals("dev-desktop", replayed.from)
        delay(250)
        assertEquals(1, phone.received.count { it.id == "mid-1" }, "must not duplicate replayed mailbox item")
        assertTrue(eventually(5_000L) { hub.mailboxRows("dev-phone") == 0 })
    }

    @Test
    fun hubRestartBetweenUnenrolAndReEnrolPreservesCleanStateAndServesNewKey() = runBlocking<Unit> {
        val hub = newHub()
        val dir = hub.services.directory
        dir.createDepartment("dept-a", "Alpha", emptyList(), DirectoryActor.CONSOLE)
        dir.createDepartment("dept-b", "Beta", emptyList(), DirectoryActor.CONSOLE)

        val desktop = newDevice(hub, "dev-desktop").enrolAndConnect(department = "dept-a")
        val phone = newDevice(hub, "dev-phone").enrolAndConnect(department = "dept-a")
        val firstKeyB64 = Base64.getEncoder().encodeToString(assertNotNull(phone.keys.load()).publicKeyEncoded)

        assertEquals(UnenrolResult.DONE, phone.client.unenrol())
        assertNull(hub.services.identities.sealingKey("dev-phone"))
        assertNull(hub.services.directory.getDepartmentMember("dev-phone"))

        hub.restart()

        assertEquals(DeviceStatus.UNENROLLED, hub.services.identities.device("dev-phone")?.status)
        assertNull(hub.services.identities.sealingKey("dev-phone"))
        assertNull(hub.services.directory.getDepartmentMember("dev-phone"))

        assertIs<EnrollmentOutcome.Enrolled>(phone.client.enroll(hub.invite(department = "dept-b")))
        phone.awaitConnected()
        phone.awaitSealingPublished()
        desktop.awaitConnected()

        val secondKeyB64 = Base64.getEncoder().encodeToString(assertNotNull(phone.keys.load()).publicKeyEncoded)
        assertNotEquals(firstKeyB64, secondKeyB64)
        val seen = assertNotNull(
            desktop.client.directory.fetchDepartmentMembers(hub.url, "dept-b").ok().firstOrNull { it.deviceId == "dev-phone" },
        )
        assertEquals("dept-b", seen.department)
        assertEquals(secondKeyB64, seen.sealingPublicKey)
    }

    // ------------------------------------------------------------------------------------------------ A1.4 startup reconcile

    @Test
    fun startupReconcileRepairsStaleDepartmentCleansOldScopeAndPreservesMatchingDevices() = runBlocking<Unit> {
        val hub = newHub()
        val dir = hub.services.directory
        dir.createDepartment("dept-a", "Alpha", emptyList(), DirectoryActor.CONSOLE)
        dir.createDepartment("dept-b", "Beta", emptyList(), DirectoryActor.CONSOLE)
        dir.createGroup("grp-a", "Alpha Group", "dept-a", GroupVisibility.LISTED, JoinMode.OPEN_IN_SCOPE, emptyList(), DirectoryActor.CONSOLE)

        val desktop = newDevice(hub, "dev-desktop").enrolAndConnect(department = "dept-a")
        val phone = newDevice(hub, "dev-phone").enrolAndConnect(department = "dept-a", autoJoinGroups = setOf("grp-a"))
        dir.addDepartmentAdmin("dept-a", "dev-phone")
        val desktopVersionBefore = assertNotNull(dir.getDepartmentMember("dev-desktop")).version

        // Simulate crash between registry update (dept-b) and directory update (still dept-a).
        assertTrue(hub.services.identities.setDepartment("dev-phone", "dept-b"))

        hub.restart()

        val repaired = assertNotNull(hub.services.directory.getDepartmentMember("dev-phone"))
        assertEquals("dept-b", repaired.departmentId)
        assertEquals("Test dev-phone", repaired.displayName, "displayName preserved on reconcile")
        assertFalse("dev-phone" in assertNotNull(hub.services.directory.getDepartment("dept-a")).adminDeviceIds)
        assertFalse("dev-phone" in assertNotNull(hub.services.directory.getGroup("grp-a")).memberDeviceIds)
        assertEquals(
            desktopVersionBefore,
            assertNotNull(hub.services.directory.getDepartmentMember("dev-desktop")).version,
            "devices whose department matches registry must not bump version on restart",
        )
    }

    // ------------------------------------------------------------------------------------------------ Adversarial Pass 2

    @Test
    fun failedReEnrolmentLeavesActiveSessionBearerTokenAndDepartmentIntact() = runBlocking<Unit> {
        val hub = newHub()
        val dir = hub.services.directory
        dir.createDepartment("dept-a", "Alpha", emptyList(), DirectoryActor.CONSOLE)
        dir.createDepartment("dept-b", "Beta", emptyList(), DirectoryActor.CONSOLE)

        val phone = newDevice(hub, "dev-phone").enrolAndConnect(department = "dept-a")
        val oldSession = assertNotNull(hub.services.engine.connectionPool.get("dev-phone"))
        val oldBearer = assertNotNull(phone.client.session.bearer(forceRefresh = true))

        // 1. Expired invite fails cleanly.
        val expiredInvite = hub.invite(department = "dept-b", expiresInMs = 2_000L)
        hub.clock.advance(10_000L)
        assertIs<EnrollmentOutcome.Failed>(phone.client.enroll(expiredInvite))

        // 2. Different key trying to hijack dev-phone fails with 409 DEVICE_CONFLICT.
        val impostor = E2eCrypto()
        val impostorSpki = Base64.getEncoder().encodeToString(impostor.identityPublicKeyEncoded)
        val liveInvite = hub.invite(department = "dept-b")
        val proof = Base64.getEncoder().encodeToString(
            impostor.sign(HubAuth.enrollProofBytes(liveInvite.token, "dev-phone", impostorSpki, hub.serverId)),
        )
        val conflictRes = http.post("${hub.url}${HubContract.PATH_ENROLL}") {
            contentType(ContentType.Application.Json)
            setBody(HubRestCodec.encode(EnrollRequest(liveInvite.token, "dev-phone", impostorSpki, "Impostor", proof)))
        }
        assertEquals(409, conflictRes.status.value)

        // Old session, bearer, and department are untouched.
        assertTrue(oldSession.isOpen, "failed re-enrolment must never kick active session")
        assertEquals("dept-a", assertNotNull(dir.getDepartmentMember("dev-phone")).departmentId)
        assertEquals(
            200,
            http.get("${hub.url}${HubContract.PATH_DIRECTORY_ME}") { header("Authorization", "Bearer $oldBearer") }.status.value,
        )
    }

    @Test
    fun sealingKeyDeleteAndUnenrolTriggerClearKeyAndRetiredListForRePublish() = runBlocking<Unit> {
        val hub = newHub()
        val dir = hub.services.directory
        dir.createDepartment("dept-a", "Alpha", emptyList(), DirectoryActor.CONSOLE)
        dir.createDepartment("dept-b", "Beta", emptyList(), DirectoryActor.CONSOLE)

        val desktop = newDevice(hub, "dev-desktop").enrolAndConnect(department = "dept-a")
        val phone = newDevice(hub, "dev-phone").enrolAndConnect(department = "dept-a")
        val bearer = assertNotNull(phone.client.session.bearer(forceRefresh = true))

        // Explicit DELETE /api/v1/device/sealing-key drops the key.
        val delRes = http.delete("${hub.url}${HubContract.PATH_DEVICE_SEALING_KEY}") {
            header("Authorization", "Bearer $bearer")
        }
        assertEquals(200, delRes.status.value)
        assertNull(hub.services.identities.sealingKey("dev-phone"))
        assertNull(
            desktop.client.directory.fetchDepartmentMembers(hub.url, "dept-a").ok().first { it.deviceId == "dev-phone" }.sealingPublicKey,
        )

        // Publish K2 manually, then rotate to K3 so K2 enters hub_sealing_retired, then unenrol.
        val k2 = HubSealingKeyPair.generate()
        val k3 = HubSealingKeyPair.generate()
        val put2 = http.put("${hub.url}${HubContract.PATH_DEVICE_SEALING_KEY}") {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer $bearer")
            setBody(HubRestCodec.encode(SealingKeyRequest(Base64.getEncoder().encodeToString(k2.publicKeyEncoded), k2.bindingSignature(phone.crypto, "dev-phone"))))
        }
        assertEquals(200, put2.status.value)
        val put3 = http.put("${hub.url}${HubContract.PATH_DEVICE_SEALING_KEY}") {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer $bearer")
            setBody(HubRestCodec.encode(SealingKeyRequest(Base64.getEncoder().encodeToString(k3.publicKeyEncoded), k3.bindingSignature(phone.crypto, "dev-phone"))))
        }
        assertEquals(200, put3.status.value)

        assertEquals(UnenrolResult.DONE, phone.client.unenrol())
        val retiredLeft = hub.services.database.withConnection { c ->
            c.prepareStatement("SELECT COUNT(*) FROM hub_sealing_retired WHERE device_id = 'dev-phone'").use { st ->
                st.executeQuery().use { rs -> rs.next(); rs.getInt(1) }
            }
        }
        assertEquals(0, retiredLeft, "status trigger clears hub_sealing_keys and hub_sealing_retired on unenrol")

        assertIs<EnrollmentOutcome.Enrolled>(phone.client.enroll(hub.invite(department = "dept-b")))
        phone.awaitConnected()
        phone.awaitSealingPublished()
        val served = assertNotNull(
            desktop.client.directory.fetchDepartmentMembers(hub.url, "dept-b").ok().firstOrNull { it.deviceId == "dev-phone" },
        )
        assertEquals(
            Base64.getEncoder().encodeToString(assertNotNull(phone.keys.load()).publicKeyEncoded),
            served.sealingPublicKey,
        )
    }

    @Test
    fun reconcileDirectoryRemovesUnenrolledStaleMemberOnRestart() = runBlocking<Unit> {
        val hub = newHub()
        val dir = hub.services.directory
        dir.createDepartment("dept-a", "Alpha", emptyList(), DirectoryActor.CONSOLE)
        dir.createGroup("grp-a", "Alpha Group", "dept-a", GroupVisibility.LISTED, JoinMode.OPEN_IN_SCOPE, emptyList(), DirectoryActor.CONSOLE)

        newDevice(hub, "dev-phone").enrolAndConnect(department = "dept-a", autoJoinGroups = setOf("grp-a"))
        dir.addDepartmentAdmin("dept-a", "dev-phone")

        // Simulate crash after marking device UNENROLLED in hub_devices, before directory.removeDevice ran.
        hub.services.database.withConnection { c ->
            c.prepareStatement("UPDATE hub_devices SET status = 'UNENROLLED' WHERE device_id = 'dev-phone'").use { it.executeUpdate() }
        }

        hub.restart()

        assertNull(hub.services.directory.getDepartmentMember("dev-phone"))
        assertFalse("dev-phone" in assertNotNull(hub.services.directory.getDepartment("dept-a")).adminDeviceIds)
        assertFalse("dev-phone" in assertNotNull(hub.services.directory.getGroup("grp-a")).memberDeviceIds)
    }

    @Test
    fun deptAdminReEnrollingAsMemberInSameDepartmentLosesAdminRight() = runBlocking<Unit> {
        val hub = newHub()
        val dir = hub.services.directory
        dir.createDepartment("dept-a", "Alpha", emptyList(), DirectoryActor.CONSOLE)
        dir.addDepartmentMember("dept-a", "dev-head", "Head", MemberRole.DEPT_ADMIN, "SPKI")
        dir.addDepartmentAdmin("dept-a", "dev-head")
        assertTrue("dev-head" in assertNotNull(dir.getDepartment("dept-a")).adminDeviceIds)

        dir.applyEnrollment(
            DepartmentMember("dev-head", "dept-a", "Head", MemberRole.MEMBER, "SPKI"),
            autoJoinGroups = emptySet(),
            allowedGroups = emptySet(),
        )
        assertFalse("dev-head" in assertNotNull(dir.getDepartment("dept-a")).adminDeviceIds)
        assertEquals(MemberRole.MEMBER, assertNotNull(dir.getDepartmentMember("dev-head")).role)
    }

    @Test
    fun sharedCleanupDepartmentTransitionRemovesOldScopeAndKicksSession() = runBlocking<Unit> {
        val hub = newHub()
        val dir = hub.services.directory
        dir.createDepartment("dept-a", "Alpha", emptyList(), DirectoryActor.CONSOLE)
        dir.createDepartment("dept-b", "Beta", emptyList(), DirectoryActor.CONSOLE)
        dir.createGroup("grp-a", "Alpha Group", "dept-a", GroupVisibility.LISTED, JoinMode.OPEN_IN_SCOPE, emptyList(), DirectoryActor.CONSOLE)

        val phone = newDevice(hub, "dev-phone").enrolAndConnect(department = "dept-a", autoJoinGroups = setOf("grp-a"))
        dir.addDepartmentAdmin("dept-a", "dev-phone")
        val oldSession = assertNotNull(hub.services.engine.connectionPool.get("dev-phone"))
        val oldBearer = assertNotNull(phone.client.session.bearer(forceRefresh = true))

        cleanupDepartmentTransition(
            deviceId = "dev-phone",
            previousDepartment = "dept-a",
            newDepartment = "dept-b",
            directory = dir,
            bearerTokens = hub.services.bearerTokens,
            router = hub.services.engine.relayFrameRouter,
            kickReason = "department_changed",
        )

        assertFalse("dev-phone" in assertNotNull(dir.getDepartment("dept-a")).adminDeviceIds)
        assertFalse("dev-phone" in assertNotNull(dir.getGroup("grp-a")).memberDeviceIds)
        assertTrue(eventually(5_000L) { !oldSession.isOpen })
        assertEquals("department_changed", oldSession.reasonClosed)
        assertNull(hub.services.bearerTokens.resolve(oldBearer, hub.clock.now()))
    }
}
