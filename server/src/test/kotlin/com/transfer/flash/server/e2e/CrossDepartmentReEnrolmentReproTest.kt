@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.server.e2e

import com.transfer.flash.core.common.annotation.FlashInternalApi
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
import com.transfer.flash.core.hubprotocol.relay.RelayFrame
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.hubprotocol.rest.PersonDto
import com.transfer.flash.core.security.enterprise.HubSealingKeyPair
import com.transfer.flash.core.security.enterprise.MemoryEnterpriseTrustStore
import com.transfer.flash.core.security.enterprise.MemoryHubSealingKeyStore
import com.transfer.flash.server.http.HubRateLimits
import com.transfer.flash.server.directory.DirectoryActor
import com.transfer.flash.server.directory.GroupVisibility
import com.transfer.flash.server.directory.JoinMode
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
 * Phase 0 server-side checks S1, S2, and S3 for `docs/plans/CROSS-DEPARTMENT-RELAY-FIX.md`.
 *
 * - `*Guard` tests verify behaviour that already works on today's code (S1 standard unenrol->re-enrol, S2 unenrol->re-enrol).
 * - Un-suffixed S1/S2 repro tests reproduce the server gaps that Phase 1 must fix (active re-enrol leaves old department
 *   admins/groups, fails to kick the open relay session / revoke old bearer tokens, and startup reconcile skips stale rows).
 * - S3 documents the exact current `lookupPerson` (`GET /api/v1/directory/people/{deviceId}`) behaviour for a hidden
 *   department when queried from another department (F10).
 */
class CrossDepartmentReEnrolmentReproTest {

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
                        client.relay.acknowledgeReceipt(d.id)
                    }
                }
            }
            return this
        }

        suspend fun enrolAndConnect(
            department: String? = "dept-a",
            autoJoinGroups: Set<String> = emptySet(),
            waitForSealing: Boolean = true,
        ): KeyedDevice {
            begin()
            val outcome = client.enroll(hub.invite(department = department, autoJoinGroups = autoJoinGroups))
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

    // --------------------------------------------------------------------------------------------------------- S1

    @Test
    fun s1UnenrolAndReEnrolBumpsVersionUpdatesDepartmentAndServesNewSealingKeyGuard() = runBlocking<Unit> {
        val hub = newHub()
        val dir = hub.services.directory
        dir.createDepartment("dept-a", "Alpha", emptyList(), DirectoryActor.CONSOLE)
        dir.createDepartment("dept-b", "Beta", emptyList(), DirectoryActor.CONSOLE)

        val desktop = newDevice(hub, "dev-desktop").enrolAndConnect(department = "dept-a")
        val phone = newDevice(hub, "dev-phone").enrolAndConnect(department = "dept-a")

        val versionBefore = assertNotNull(dir.getDepartmentMember("dev-phone")).version
        val firstKeyB64 = Base64.getEncoder().encodeToString(assertNotNull(phone.keys.load()).publicKeyEncoded)

        assertEquals(UnenrolResult.DONE, phone.client.unenrol())
        assertNull(hub.services.identities.sealingKey("dev-phone"), "unenrol drops old sealing key")

        val reEnrolled = assertIs<EnrollmentOutcome.Enrolled>(phone.client.enroll(hub.invite(department = "dept-b")))
        assertEquals("dept-b", reEnrolled.credentials.deviceCert.department)
        phone.awaitConnected()
        phone.awaitSealingPublished()

        val registryRow = assertNotNull(hub.services.identities.device("dev-phone"))
        assertEquals("dept-b", registryRow.department)
        val memberRow = assertNotNull(dir.getDepartmentMember("dev-phone"))
        assertEquals("dept-b", memberRow.departmentId)
        assertTrue(memberRow.version > versionBefore, "re-enrol must bump member version (${memberRow.version} vs $versionBefore)")
        assertTrue(dir.currentVersion > versionBefore)

        val secondKeyB64 = Base64.getEncoder().encodeToString(assertNotNull(phone.keys.load()).publicKeyEncoded)
        assertNotEquals(firstKeyB64, secondKeyB64, "unenrol + re-enrol generates a new sealing key")

        val deptBMembers = desktop.client.directory.fetchDepartmentMembers(hub.url, "dept-b").ok()
        val seenInB = assertNotNull(deptBMembers.firstOrNull { it.deviceId == "dev-phone" })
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

        val deptAMembers = desktop.client.directory.fetchDepartmentMembers(hub.url, "dept-a").ok()
        assertFalse(deptAMembers.any { it.deviceId == "dev-phone" }, "moved peer is gone from dept-a")

        val sync = assertIs<DirectorySyncPageResult.Success>(
            desktop.client.directory.fetchDirectorySync(hub.url, since = versionBefore),
        )
        val syncedPhone = assertNotNull(sync.dto.members.firstOrNull { it.deviceId == "dev-phone" })
        assertEquals("dept-b", syncedPhone.departmentId)
        assertEquals("dept-b", syncedPhone.statement.departmentId)
    }

    @Test
    fun s1ActiveReEnrolmentUpdatesDepartmentVersionAndSealingKeyGuard() = runBlocking<Unit> {
        val hub = newHub()
        val dir = hub.services.directory
        dir.createDepartment("dept-a", "Alpha", emptyList(), DirectoryActor.CONSOLE)
        dir.createDepartment("dept-b", "Beta", emptyList(), DirectoryActor.CONSOLE)

        val desktop = newDevice(hub, "dev-desktop").enrolAndConnect(department = "dept-a")
        val phone = newDevice(hub, "dev-phone").enrolAndConnect(department = "dept-a")

        val versionBefore = assertNotNull(dir.getDepartmentMember("dev-phone")).version
        val keyBefore = assertNotNull(hub.services.identities.sealingKey("dev-phone")).sealingPublicKey

        // Re-enrol directly while ACTIVE with the same identity key into dept-b.
        val outcome = assertIs<EnrollmentOutcome.Enrolled>(phone.client.enroll(hub.invite(department = "dept-b")))
        assertEquals("dept-b", outcome.credentials.deviceCert.department)

        assertEquals("dept-b", assertNotNull(hub.services.identities.device("dev-phone")).department)
        val updatedMember = assertNotNull(dir.getDepartmentMember("dev-phone"))
        assertEquals("dept-b", updatedMember.departmentId)
        assertTrue(updatedMember.version > versionBefore, "active re-enrol must bump member version")

        val deptBMembers = desktop.client.directory.fetchDepartmentMembers(hub.url, "dept-b").ok()
        val seenInB = assertNotNull(deptBMembers.firstOrNull { it.deviceId == "dev-phone" })
        assertEquals("dept-b", seenInB.department)
        assertEquals(keyBefore, seenInB.sealingPublicKey)
    }

    @Test
    fun s1ActiveReEnrolmentRemovesOldDepartmentAdminAndGroupAccess() = runBlocking<Unit> {
        val hub = newHub()
        val dir = hub.services.directory
        dir.createDepartment("dept-a", "Alpha", emptyList(), DirectoryActor.CONSOLE)
        dir.createDepartment("dept-b", "Beta", emptyList(), DirectoryActor.CONSOLE)
        dir.createGroup("grp-a", "Alpha Group", "dept-a", GroupVisibility.LISTED, JoinMode.OPEN_IN_SCOPE, emptyList(), DirectoryActor.CONSOLE)

        val phone = newDevice(hub, "dev-phone").enrolAndConnect(department = "dept-a", autoJoinGroups = setOf("grp-a"))
        dir.addDepartmentAdmin("dept-a", "dev-phone")
        assertTrue("dev-phone" in assertNotNull(dir.getDepartment("dept-a")).adminDeviceIds)
        assertTrue("dev-phone" in assertNotNull(dir.getGroup("grp-a")).memberDeviceIds)

        // Re-enrol directly into dept-b without prior unenrol.
        assertIs<EnrollmentOutcome.Enrolled>(phone.client.enroll(hub.invite(department = "dept-b")))

        // Fails on unmodified code: HubServices.applyToDirectory does not strip old department admin/group rows.
        assertFalse(
            "dev-phone" in assertNotNull(dir.getDepartment("dept-a")).adminDeviceIds,
            "re-enrolling into dept-b must remove old dept-a admin rights",
        )
        assertFalse(
            "dev-phone" in assertNotNull(dir.getGroup("grp-a")).memberDeviceIds,
            "re-enrolling into dept-b must remove old dept-a group memberships",
        )
    }

    @Test
    fun s1StartupReconcileUpdatesStaleDirectoryDepartmentFromRegistry() = runBlocking<Unit> {
        val hub = newHub()
        val dir = hub.services.directory
        dir.createDepartment("dept-a", "Alpha", emptyList(), DirectoryActor.CONSOLE)
        dir.createDepartment("dept-b", "Beta", emptyList(), DirectoryActor.CONSOLE)

        val phone = newDevice(hub, "dev-phone")
        assertIs<EnrollmentOutcome.Enrolled>(phone.client.enroll(hub.invite(department = "dept-a")))
        assertEquals("dept-a", assertNotNull(dir.getDepartmentMember("dev-phone")).departmentId)

        // Simulate a crash between IdentityStore.enroll (registry updated to dept-b) and HubServices.applyToDirectory.
        assertTrue(hub.services.identities.setDepartment("dev-phone", "dept-b"))
        assertEquals("dept-b", assertNotNull(hub.services.identities.device("dev-phone")).department)
        assertEquals("dept-a", assertNotNull(dir.getDepartmentMember("dev-phone")).departmentId)

        hub.restart()

        // Fails on unmodified code: HubServices.reconcileDirectory skips existing dir_members rows.
        assertEquals(
            "dept-b",
            assertNotNull(hub.services.directory.getDepartmentMember("dev-phone")).departmentId,
            "startup reconcile must repair stale directory department from hub_devices",
        )
    }

    // --------------------------------------------------------------------------------------------------------- S2

    @Test
    fun s2UnenrolThenReEnrolKicksOldRelaySessionGuard() = runBlocking<Unit> {
        val hub = newHub()
        val dir = hub.services.directory
        dir.createDepartment("dept-a", "Alpha", emptyList(), DirectoryActor.CONSOLE)
        dir.createDepartment("dept-b", "Beta", emptyList(), DirectoryActor.CONSOLE)

        val phone = newDevice(hub, "dev-phone").enrolAndConnect(department = "dept-a")
        val oldSession = assertNotNull(hub.services.engine.connectionPool.get("dev-phone"))
        assertEquals("dept-a", oldSession.principal?.departmentId)
        val oldBearer = assertNotNull(phone.client.session.bearer(forceRefresh = true))

        assertEquals(UnenrolResult.DONE, phone.client.unenrol())
        assertTrue(eventually(8_000L) { !oldSession.isOpen }, "unenrol kicks the old relay session")
        val meAfterUnenrol = http.get("${hub.url}${HubContract.PATH_DIRECTORY_ME}") {
            header("Authorization", "Bearer $oldBearer")
        }
        assertEquals(401, meAfterUnenrol.status.value, "unenrol revokes old bearer tokens")

        assertIs<EnrollmentOutcome.Enrolled>(phone.client.enroll(hub.invite(department = "dept-b")))
        phone.awaitConnected()
        val newSession = assertNotNull(hub.services.engine.connectionPool.get("dev-phone"))
        assertTrue(newSession !== oldSession, "re-enrol establishes a new relay session")
        assertEquals("dept-b", newSession.principal?.departmentId)
    }

    @Test
    fun s2ActiveReEnrolmentKicksOpenRelaySessionAndRevokesOldBearer() = runBlocking<Unit> {
        val hub = newHub()
        val dir = hub.services.directory
        dir.createDepartment("dept-a", "Alpha", emptyList(), DirectoryActor.CONSOLE)
        dir.createDepartment("dept-b", "Beta", emptyList(), DirectoryActor.CONSOLE)

        val phone = newDevice(hub, "dev-phone").enrolAndConnect(department = "dept-a")
        val oldSession = assertNotNull(hub.services.engine.connectionPool.get("dev-phone"))
        assertEquals("dept-a", oldSession.principal?.departmentId)
        val oldBearer = assertNotNull(phone.client.session.bearer(forceRefresh = true))

        // Re-enrol directly while ACTIVE and holding an open relay session under dept-a.
        assertIs<EnrollmentOutcome.Enrolled>(phone.client.enroll(hub.invite(department = "dept-b")))

        // Fails on unmodified code: POST /api/v1/enroll does not kick the open relay session or revoke old bearer tokens.
        assertTrue(
            eventually(5_000L) { !oldSession.isOpen },
            "re-enrolling an active device must kick the relay session running under the old principal",
        )
        assertTrue(
            eventually(5_000L) {
                hub.services.engine.connectionPool.get("dev-phone")?.principal?.departmentId == "dept-b"
            },
            "reconnected relay session must carry the new department principal",
        )
        val meWithOldBearer = http.get("${hub.url}${HubContract.PATH_DIRECTORY_ME}") {
            header("Authorization", "Bearer $oldBearer")
        }
        assertEquals(401, meWithOldBearer.status.value, "re-enrolment must revoke old-department bearer tokens")
    }

    // --------------------------------------------------------------------------------------------------------- S3

    @Test
    fun s3LookupPersonForHiddenDepartmentFromAnotherDepartmentCurrentBehaviour() = runBlocking<Unit> {
        val hub = newHub()
        val dir = hub.services.directory
        dir.createDepartment("dept-a", "Alpha", emptyList(), DirectoryActor.CONSOLE)
        dir.createDepartment("dept-b", "Beta", emptyList(), DirectoryActor.CONSOLE)
        dir.setDepartmentHidden("dept-b", true, DirectoryActor.CONSOLE)

        val desktop = newDevice(hub, "dev-desktop").enrolAndConnect(department = "dept-a")
        newDevice(hub, "dev-phone").enrolAndConnect(department = "dept-b")

        // Phase 4A (D7): while dept-b is hidden and externalContact is false, lookup by known id returns 404 (null).
        assertNull(
            assertIs<FlashResult.Success<com.transfer.flash.core.enterprise.EnterpriseDirectoryMember?>>(
                desktop.client.directory.lookupPerson(hub.url, "dev-phone"),
            ).value,
            "hidden closed department member is not resolvable from another department",
        )
        val bearer = assertNotNull(desktop.client.session.bearer(forceRefresh = true))
        val closedLookup = http.get("${hub.url}${HubContract.PATH_DIRECTORY_PEOPLE}/dev-phone") {
            header("Authorization", "Bearer $bearer")
        }
        assertEquals(404, closedLookup.status.value, closedLookup.bodyAsText())

        // Once dept-b enables externalContact, lookup resolves with blanked department/presence fields.
        dir.setDepartmentExternalContact("dept-b", true, DirectoryActor.CONSOLE)
        val lookup = desktop.client.directory.lookupPerson(hub.url, "dev-phone").ok()
        assertNotNull(lookup, "once externalContact is enabled, lookup resolves the member")
        assertEquals("dev-phone", lookup.deviceId)
        assertEquals("Test dev-phone", lookup.friendlyName)
        assertEquals("", lookup.department, "departmentId is blanked for outsiders")
        assertEquals("", lookup.departmentName, "departmentName is blanked for outsiders")
        assertFalse(lookup.online, "presence is hidden (wire online == null)")
        assertNull(lookup.subjectPublicKey)
        assertNull(lookup.sealingPublicKey)

        val rawLookup = http.get("${hub.url}${HubContract.PATH_DIRECTORY_PEOPLE}/dev-phone") {
            header("Authorization", "Bearer $bearer")
        }
        assertEquals(200, rawLookup.status.value, rawLookup.bodyAsText())
        val personDto = HubRestCodec.decode<PersonDto>(rawLookup.bodyAsText())
        assertEquals("", personDto.departmentId)
        assertEquals("", personDto.departmentName)
        assertNull(personDto.online)

        // By contrast, listing /members for the hidden department returns 404 and /people search omits hidden members.
        assertTrue(desktop.client.directory.fetchDepartmentMembers(hub.url, "dept-b") is FlashResult.Failure)
        val searchPage = desktop.client.directory.fetchPeople(hub.url, q = "Test").ok()
        assertFalse(searchPage.people.any { it.deviceId == "dev-phone" })
    }
}
