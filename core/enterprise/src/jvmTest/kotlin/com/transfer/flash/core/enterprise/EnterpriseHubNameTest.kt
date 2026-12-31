@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.transfer.flash.core.enterprise

import com.transfer.flash.core.common.protocol.Base64
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.common.time.FlashTimeSource
import com.transfer.flash.core.enterprise.relay.FlashRelayClient
import com.transfer.flash.core.enterprise.relay.RelayIdentity
import com.transfer.flash.core.enterprise.relay.ScriptedRelayTransport
import com.transfer.flash.core.enterprise.relay.scopeThatEndsWithTheTest
import com.transfer.flash.core.enterprise.relay.stoppedWith
import com.transfer.flash.core.enterprise.relay.testIdentity
import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.HubErrorCodes
import com.transfer.flash.core.hubprotocol.certs.EnrollmentInvite
import com.transfer.flash.core.hubprotocol.rest.DeviceNameRequest
import com.transfer.flash.core.hubprotocol.rest.DeviceNameResponse
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.hubprotocol.rest.MeDto
import com.transfer.flash.core.hubprotocol.rest.RenewRequest
import com.transfer.flash.core.security.enterprise.MemoryEnterpriseTrustStore
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Phase 3 core tests for live device-name provider, queued Hub rename sync (`PUT /api/v1/device/name`),
 * admin-lock reconciliation, backoff/Retry-After, old-Hub compatibility, and live relay identity Hello.
 */
class EnterpriseHubNameTest {

    private class Rig(
        private val testScope: TestScope,
        val store: MemoryEnterpriseTrustStore = MemoryEnterpriseTrustStore(),
        initialName: String = "Phone",
        val onLocked: (String) -> Unit = {},
    ) {
        val org = TestOrg()
        val device = TestCrypto()
        val fake = FakeHub()
        var now = TestOrg.T0
        var localName: String = initialName
        val dispatcher = StandardTestDispatcher(testScope.testScheduler)
        val transport = ScriptedRelayTransport { now }
        val scope = testScope.scopeThatEndsWithTheTest(dispatcher)
        var token = 0
        val lockedCallbacks = mutableListOf<String>()

        val namePuts: List<RecordedRequest>
            get() = fake.requests.filter { it.method == "PUT" && it.path == HubContract.PATH_DEVICE_NAME }

        val hub = createHub()

        fun createHub(
            newScope: CoroutineScope = scope,
            newTransport: ScriptedRelayTransport = transport,
        ): EnterpriseHub = EnterpriseHub(
            deviceId = "dev-1",
            friendlyNameProvider = { localName },
            crypto = device,
            trustStore = store,
            scope = newScope,
            httpClient = fake.client(),
            clock = { now },
            ioDispatcher = dispatcher,
            reauthJitterMs = { 0L },
            relayFactory = { idp ->
                FlashRelayClient(
                    deviceId = "dev-1",
                    friendlyNameProvider = { localName },
                    hubUrl = "",
                    identityProvider = idp,
                    transport = newTransport,
                    timeSource = object : FlashTimeSource { override fun nowMs(): Long = now },
                    ioDispatcher = dispatcher,
                    scope = testScope.scopeThatEndsWithTheTest(dispatcher),
                    jitter = { it },
                ).stoppedWith(testScope)
            },
            hubPresencePollMs = 0L,
            tickMs = 3_600_000L,
            maintenanceEveryMs = 1_000L,
            onAdminLockedName = { hubName ->
                lockedCallbacks += hubName
                onLocked(hubName)
            },
        )

        init {
            fake.on("GET", FakeHub.CHALLENGE) { HttpStatusCode.OK to FakeHub.challenge(org.fingerprint) }
            fake.on("POST", FakeHub.VERIFY) { HttpStatusCode.OK to FakeHub.verified("dev-1", "tok-${++token}") }
            fake.on("PUT", HubContract.PATH_DEVICE_NAME) { req ->
                val decoded = HubRestCodec.decode<DeviceNameRequest>(req.body)
                HttpStatusCode.OK to HubRestCodec.encode(DeviceNameResponse(name = decoded.name, locked = false))
            }
        }

        suspend fun enrolled(serial: Long = 10L, validTo: Long = TestOrg.T0 + 30 * TestOrg.DAY) {
            store.saveCredentials(org.credentialsFor("dev-1", device, serial = serial, validTo = validTo))
        }

        fun settle(t: TestScope, ms: Long = 50L) {
            t.runCurrent()
            t.advanceTimeBy(ms)
            t.runCurrent()
        }
    }

    private val extraHubs = mutableListOf<Pair<EnterpriseHub, CoroutineScope>>()

    private fun TestScope.rig(
        store: MemoryEnterpriseTrustStore = MemoryEnterpriseTrustStore(),
        initialName: String = "Phone",
        onLocked: (String) -> Unit = {},
    ): Rig = Rig(this, store, initialName, onLocked).also { extraHubs += it.hub to it.scope }

    private fun hubTest(block: suspend TestScope.() -> Unit) = runTest {
        try {
            block()
        } finally {
            extraHubs.forEach { (h, s) -> h.shutdown(); s.cancel() }
        }
    }

    @Test
    fun onlineRenameSendsOnePutWithCleanedName() = hubTest {
        val r = rig()
        r.enrolled()
        r.hub.start()
        r.settle(this)

        r.localName = "  Aurora\u0007\u202E  "
        r.hub.onLocalNameChanged(r.localName)
        r.settle(this)

        assertEquals(1, r.namePuts.size)
        val sent = HubRestCodec.decode<DeviceNameRequest>(r.namePuts.single().body)
        assertEquals("Aurora", sent.name)
        assertNull(r.store.getPendingDeviceName())
        assertEquals(DeviceNameSyncState.IDLE, r.hub.deviceNameSyncState.value)
    }

    @Test
    fun rapidDoubleRenameSendsFinalValueAndOlderInFlightDoesNotClobber() = hubTest {
        val r = rig()
        r.enrolled()
        val firstGate = CompletableDeferred<Unit>()
        var putCall = 0
        r.fake.onSuspendWithHeaders("PUT", HubContract.PATH_DEVICE_NAME) { req ->
            putCall++
            if (putCall == 1) firstGate.await()
            val decoded = HubRestCodec.decode<DeviceNameRequest>(req.body)
            Triple(
                HttpStatusCode.OK,
                Headers.Empty,
                HubRestCodec.encode(DeviceNameResponse(name = decoded.name, locked = false)),
            )
        }

        r.hub.start()
        r.settle(this)

        // Start first PUT ("Alpha"), which suspends on firstGate.
        r.localName = "Alpha"
        r.hub.onLocalNameChanged("Alpha")
        runCurrent()
        assertEquals(1, r.namePuts.size)

        // While first PUT is still in flight, user renames to "Beta".
        r.localName = "Beta"
        r.hub.onLocalNameChanged("Beta")
        assertEquals("Beta", r.store.getPendingDeviceName())
        assertEquals(DeviceNameSyncState.QUEUED, r.hub.deviceNameSyncState.value)

        // Older PUT("Alpha") finishes: must NOT clear "Beta" or reset state to IDLE.
        firstGate.complete(Unit)
        r.settle(this)

        assertEquals(2, r.namePuts.size)
        assertEquals("Alpha", HubRestCodec.decode<DeviceNameRequest>(r.namePuts[0].body).name)
        assertEquals("Beta", HubRestCodec.decode<DeviceNameRequest>(r.namePuts[1].body).name)
        assertNull(r.store.getPendingDeviceName())
        assertEquals(DeviceNameSyncState.IDLE, r.hub.deviceNameSyncState.value)
    }

    @Test
    fun rapidDoubleRenameBeforeSendSendsOnlyLatest() = hubTest {
        val r = rig()
        r.enrolled()
        r.hub.start()
        r.settle(this)

        r.hub.onLocalNameChanged("First")
        r.hub.onLocalNameChanged("Second")
        r.settle(this)

        assertEquals(1, r.namePuts.size)
        assertEquals("Second", HubRestCodec.decode<DeviceNameRequest>(r.namePuts.single().body).name)
        assertEquals(DeviceNameSyncState.IDLE, r.hub.deviceNameSyncState.value)
    }

    @Test
    fun offlineRenamePersistsAcrossRecreatedHubAndFlushesOnReconnect() = hubTest {
        val store = MemoryEnterpriseTrustStore()
        val r1 = rig(store = store)
        r1.enrolled()
        r1.fake.online = false
        r1.hub.start()
        r1.settle(this)

        r1.localName = "Aurora"
        r1.hub.onLocalNameChanged("Aurora")
        r1.settle(this)

        assertEquals("Aurora", store.getPendingDeviceName())
        assertEquals(DeviceNameSyncState.QUEUED, r1.hub.deviceNameSyncState.value)
        assertEquals(0, r1.namePuts.size)

        // Simulate app restart with a fresh EnterpriseHub sharing the persisted trust store.
        r1.hub.shutdown()
        r1.scope.cancel()

        val scope2 = scopeThatEndsWithTheTest(r1.dispatcher)
        val transport2 = ScriptedRelayTransport { r1.now }
        val hub2 = r1.createHub(newScope = scope2, newTransport = transport2)
        extraHubs += hub2 to scope2

        assertEquals(DeviceNameSyncState.QUEUED, hub2.deviceNameSyncState.value)
        r1.fake.online = true
        hub2.start()
        r1.settle(this)

        assertEquals(1, r1.namePuts.size)
        assertEquals("Aurora", HubRestCodec.decode<DeviceNameRequest>(r1.namePuts.single().body).name)
        assertNull(store.getPendingDeviceName())
        assertEquals(DeviceNameSyncState.IDLE, hub2.deviceNameSyncState.value)
    }

    @Test
    fun locked409AdoptsHubNameStopsRetryingAndPreventsPingPong() = hubTest {
        lateinit var hubRef: EnterpriseHub
        val r = rig(onLocked = { hubName ->
            // Simulate a buggy or echoing host callback; ping-pong guard must emit 0 extra PUTs.
            hubRef.onLocalNameChanged(hubName)
        })
        hubRef = r.hub
        r.enrolled()
        r.fake.on("PUT", HubContract.PATH_DEVICE_NAME) {
            HttpStatusCode.Conflict to HubRestCodec.encode(DeviceNameResponse(name = "Corp Managed", locked = true))
        }

        r.hub.start()
        r.settle(this)

        r.localName = "Personal Name"
        r.hub.onLocalNameChanged("Personal Name")
        r.settle(this)

        assertEquals(listOf("Corp Managed"), r.lockedCallbacks)
        assertTrue(r.store.isDeviceNameLocked())
        assertNull(r.store.getPendingDeviceName())
        assertEquals(DeviceNameSyncState.ADMIN_LOCKED, r.hub.deviceNameSyncState.value)
        assertEquals(1, r.namePuts.size)

        // Advance well past backoff ceilings to confirm no retry storm.
        advanceTimeBy(60L * 60L * 1000L)
        runCurrent()
        assertEquals(1, r.namePuts.size)
    }

    @Test
    fun fetchMeAdminLockAdoptsHubNameAndPreventsPingPong() = hubTest {
        val r = rig(initialName = "Phone")
        r.enrolled()
        r.fake.on("GET", HubContract.PATH_DIRECTORY_ME) {
            HttpStatusCode.OK to HubRestCodec.encode(
                MeDto(
                    deviceId = "dev-1",
                    displayName = "Admin Assigned",
                    nameLocked = true,
                ),
            )
        }

        r.hub.start()
        r.settle(this)

        assertEquals(listOf("Admin Assigned"), r.lockedCallbacks)
        assertTrue(r.store.isDeviceNameLocked())
        assertEquals(DeviceNameSyncState.ADMIN_LOCKED, r.hub.deviceNameSyncState.value)

        // Echoing back the Hub's name must not send a PUT.
        r.hub.onLocalNameChanged("Admin Assigned")
        r.settle(this)
        assertEquals(0, r.namePuts.size)

        // Verify EnterpriseDirectoryClient.fetchEnterpriseMe also maps nameLocked.
        val me = assertIs<FlashResult.Success<EnterpriseMe>>(r.hub.directory.fetchEnterpriseMe("https://hub.example.test")).value
        assertTrue(me.nameLocked)
        assertEquals("Admin Assigned", me.displayName)
    }

    @Test
    fun forbidden403DropsPendingRenameAndStops() = hubTest {
        val r = rig()
        r.enrolled()
        r.fake.on("PUT", HubContract.PATH_DEVICE_NAME) {
            HttpStatusCode.Forbidden to FakeHub.error(HubErrorCodes.ERR_FORBIDDEN)
        }

        r.hub.start()
        r.settle(this)

        r.hub.onLocalNameChanged("Aurora")
        r.settle(this)

        assertEquals(1, r.namePuts.size)
        assertNull(r.store.getPendingDeviceName())
        assertEquals(DeviceNameSyncState.IDLE, r.hub.deviceNameSyncState.value)

        advanceTimeBy(60L * 60L * 1000L)
        runCurrent()
        assertEquals(1, r.namePuts.size)
    }

    @Test
    fun rateLimited429HonoursRetryAfterHeader() = hubTest {
        val r = rig()
        r.enrolled()
        var attempts = 0
        r.fake.onSuspendWithHeaders("PUT", HubContract.PATH_DEVICE_NAME) { req ->
            attempts++
            if (attempts == 1) {
                Triple(
                    HttpStatusCode.TooManyRequests,
                    headersOf(HttpHeaders.RetryAfter, "5"),
                    FakeHub.error(HubErrorCodes.ERR_RATE_LIMIT),
                )
            } else {
                val decoded = HubRestCodec.decode<DeviceNameRequest>(req.body)
                Triple(
                    HttpStatusCode.OK,
                    Headers.Empty,
                    HubRestCodec.encode(DeviceNameResponse(name = decoded.name, locked = false)),
                )
            }
        }

        r.hub.start()
        r.settle(this)

        r.hub.onLocalNameChanged("Aurora")
        r.settle(this)
        assertEquals(1, r.namePuts.size)
        assertEquals(DeviceNameSyncState.QUEUED, r.hub.deviceNameSyncState.value)

        // Still inside 5 s Retry-After window -> no second attempt yet.
        advanceTimeBy(4_000L)
        runCurrent()
        assertEquals(1, r.namePuts.size)

        // Past 5 s Retry-After -> retries and succeeds.
        advanceTimeBy(1_500L)
        runCurrent()
        assertEquals(2, r.namePuts.size)
        assertEquals(DeviceNameSyncState.IDLE, r.hub.deviceNameSyncState.value)
        assertNull(r.store.getPendingDeviceName())
    }

    @Test
    fun oldHub404And405StopWithoutErrorUntilRestart() = hubTest {
        for (status in listOf(HttpStatusCode.NotFound, HttpStatusCode.MethodNotAllowed)) {
            val r = rig()
            r.enrolled()
            r.fake.on("PUT", HubContract.PATH_DEVICE_NAME) {
                status to FakeHub.error(HubErrorCodes.ERR_NOT_FOUND)
            }

            r.hub.start()
            r.settle(this)

            r.hub.onLocalNameChanged("Aurora")
            r.settle(this)

            assertEquals(1, r.namePuts.size, "expected 1 probe PUT for HTTP ${status.value}")
            assertNull(r.store.getPendingDeviceName())
            assertEquals(DeviceNameSyncState.IDLE, r.hub.deviceNameSyncState.value)

            // Another rename in the same app session must not retry the unsupported route.
            r.hub.onLocalNameChanged("Second")
            r.settle(this)
            advanceTimeBy(60L * 60L * 1000L)
            runCurrent()
            assertEquals(1, r.namePuts.size, "no retry storm for HTTP ${status.value}")
        }
    }

    @Test
    fun notEnrolledSendsNothingAndQueuesNothing() = hubTest {
        val r = rig()
        r.hub.start()
        r.settle(this)

        r.hub.onLocalNameChanged("Aurora")
        r.settle(this)

        assertNull(r.store.getPendingDeviceName())
        assertEquals(DeviceNameSyncState.IDLE, r.hub.deviceNameSyncState.value)
        assertEquals(0, r.namePuts.size)
    }

    @Test
    fun sameNameAndControlOnlyInputsSendNothing() = hubTest {
        val r = rig(initialName = "Phone")
        r.enrolled()
        r.hub.start()
        r.settle(this)

        // Initial name and control-only / blank strings produce 0 PUTs.
        r.hub.onLocalNameChanged("Phone")
        r.hub.onLocalNameChanged("   \u0000\u200B\u202E   ")
        r.settle(this)
        assertEquals(0, r.namePuts.size)

        // Rename once, then repeat equivalent dirty string -> still 1 PUT total.
        r.hub.onLocalNameChanged("Aurora")
        r.settle(this)
        assertEquals(1, r.namePuts.size)

        r.hub.onLocalNameChanged("  Aurora\u200B  ")
        r.settle(this)
        assertEquals(1, r.namePuts.size)
    }

    @Test
    fun relayIdentityAndFlashRelayClientUseLiveNameOnReconnectAfterRename() = hubTest {
        val r = rig(initialName = "Phone")
        r.enrolled()
        r.hub.start()
        r.settle(this)

        assertEquals(listOf("Phone"), r.transport.connectNames)

        r.localName = "Aurora"
        r.hub.onLocalNameChanged("Aurora")
        r.transport.dropSession()
        r.settle(this, ms = FlashRelayClient.INITIAL_BACKOFF_MS + 100L)

        assertEquals(listOf("Phone", "Aurora"), r.transport.connectNames)

        // Direct FlashRelayClient with friendlyNameProvider + stale identityProvider still sends live name.
        var directName = "Desktop Old"
        val directTransport = ScriptedRelayTransport { r.now }
        val directClient = FlashRelayClient(
            deviceId = "dev-2",
            friendlyNameProvider = { directName },
            hubUrl = "wss://hub.example.test/flash-relay",
            identityProvider = { testIdentity(deviceId = "dev-2") },
            transport = directTransport,
            timeSource = object : FlashTimeSource { override fun nowMs(): Long = r.now },
            ioDispatcher = r.dispatcher,
            scope = scopeThatEndsWithTheTest(r.dispatcher),
            jitter = { 0L },
        ).stoppedWith(this)
        directClient.start()
        runCurrent()
        directName = "Desktop Live"
        directTransport.dropSession()
        runCurrent()
        advanceTimeBy(FlashRelayClient.INITIAL_BACKOFF_MS + 100L)
        runCurrent()
        directClient.stop()

        assertEquals(listOf("Desktop Old", "Desktop Live"), directTransport.connectNames)
    }

    @Test
    fun renewForwardsCleanedFriendlyNameAndFlushesPendingRename() = hubTest {
        val r = rig(initialName = "Aurora")
        r.enrolled(serial = 10L, validTo = TestOrg.T0 + 12 * TestOrg.HOUR)
        r.fake.on("POST", HubContract.PATH_ENROLL_RENEW) {
            val cert = r.org.deviceCert(
                "dev-1",
                Base64.encode(r.device.identityPublicKeyEncoded),
                serial = 11L,
                validFrom = r.now - TestOrg.HOUR,
                validTo = r.now + 30 * TestOrg.DAY,
            )
            HttpStatusCode.OK to HubRestCodec.encode(r.org.response(status = "RENEWED", cert = cert))
        }

        // Seed a pending rename while offline, then bring hub online and renew inside maintenance window.
        r.fake.online = false
        r.hub.start()
        r.settle(this)
        r.localName = "Aurora Renewed"
        r.hub.onLocalNameChanged("Aurora Renewed")
        r.settle(this)
        assertEquals("Aurora Renewed", r.store.getPendingDeviceName())

        r.fake.online = true
        val outcome = r.hub.renewIfDue()
        assertIs<EnrollmentOutcome.Enrolled>(outcome)
        r.settle(this)

        val renewReq = HubRestCodec.decode<RenewRequest>(
            r.fake.requests.single { it.path == HubContract.PATH_ENROLL_RENEW }.body,
        )
        assertEquals("Aurora Renewed", renewReq.friendlyName)
        assertEquals(1, r.namePuts.size)
        assertEquals("Aurora Renewed", HubRestCodec.decode<DeviceNameRequest>(r.namePuts.single().body).name)
        assertNull(r.store.getPendingDeviceName())
        assertEquals(DeviceNameSyncState.IDLE, r.hub.deviceNameSyncState.value)
    }

    @Test
    fun enrollUsesCurrentLiveNameFromProvider() = hubTest {
        val r = rig(initialName = "Phone")
        val deviceKey = Base64.encode(r.device.identityPublicKeyEncoded)
        r.fake.respond(
            "POST",
            HubContract.PATH_ENROLL,
            HttpStatusCode.OK,
            HubRestCodec.encode(r.org.response(cert = r.org.deviceCert("dev-1", deviceKey, validFrom = r.now - TestOrg.HOUR))),
        )
        r.localName = "Updated Before Enroll"
        val outcome = r.hub.enroll(EnrollmentInvite("https://hub.example.test", "tok", r.org.fingerprint))
        assertIs<EnrollmentOutcome.Enrolled>(outcome)
        val enrollBody = r.fake.requests.single { it.path == HubContract.PATH_ENROLL }.body
        assertTrue(enrollBody.contains("Updated Before Enroll"))
    }
}
