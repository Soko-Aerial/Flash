@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.transfer.flash.core.enterprise

import com.transfer.flash.core.hubprotocol.certs.RevocationList
import com.transfer.flash.core.common.protocol.Base64
import com.transfer.flash.core.common.time.FlashTimeSource
import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.certs.EnrollmentInvite
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.enterprise.relay.ConnectScript
import com.transfer.flash.core.enterprise.relay.FlashRelayClient
import com.transfer.flash.core.enterprise.relay.RelayFailure
import com.transfer.flash.core.enterprise.relay.RelayFailureKind
import com.transfer.flash.core.enterprise.relay.ScriptedRelayTransport
import com.transfer.flash.core.enterprise.relay.scopeThatEndsWithTheTest
import com.transfer.flash.core.enterprise.relay.stoppedWith
import com.transfer.flash.core.security.enterprise.EnterpriseTrustStore
import com.transfer.flash.core.security.enterprise.MemoryEnterpriseTrustStore
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The organisation façade: unenrol, pending unenrol, revocation confirmation, renewal, relink and live status. */
class EnterpriseHubTest {

    private class Rig(testScope: TestScope, val store: MemoryEnterpriseTrustStore = MemoryEnterpriseTrustStore(), trust: EnterpriseTrustStore = store) {
        val org = TestOrg()
        val device = TestCrypto()
        val fake = FakeHub()
        var now = TestOrg.T0
        val dispatcher = StandardTestDispatcher(testScope.testScheduler)
        val transport = ScriptedRelayTransport { now }
        val scope = testScope.scopeThatEndsWithTheTest(dispatcher)
        var token = 0

        val hub = EnterpriseHub(
            deviceId = "dev-1",
            friendlyName = "Phone",
            crypto = device,
            trustStore = trust,
            scope = scope,
            httpClient = fake.client(),
            clock = { now },
            ioDispatcher = dispatcher,
            reauthJitterMs = { 0L },
            relayFactory = { idp ->
                FlashRelayClient(
                    deviceId = "dev-1", friendlyName = "Phone", hubUrl = "", identityProvider = idp, transport = transport,
                    timeSource = object : FlashTimeSource { override fun nowMs(): Long = now },
                    ioDispatcher = dispatcher, scope = testScope.scopeThatEndsWithTheTest(dispatcher), jitter = { it },
                ).stoppedWith(testScope)
            },
            tickMs = 60_000L,
            maintenanceEveryMs = 1_000L,
        )

        suspend fun enrolled(validTo: Long = TestOrg.T0 + 30 * TestOrg.DAY, hubUrl: String = "https://hub.example.test") {
            store.saveCredentials(org.credentialsFor("dev-1", device, hubUrl = hubUrl, validTo = validTo))
        }

        fun scriptAuth() {
            fake.on("GET", FakeHub.CHALLENGE) { HttpStatusCode.OK to FakeHub.challenge(org.fingerprint) }
            fake.on("POST", FakeHub.VERIFY) { HttpStatusCode.OK to FakeHub.verified("dev-1", "tok-${++token}") }
        }
    }

    private val rigs = mutableListOf<Rig>()

    private fun newRig(
        scope: TestScope,
        store: MemoryEnterpriseTrustStore = MemoryEnterpriseTrustStore(),
        trust: EnterpriseTrustStore = store,
    ): Rig = Rig(scope, store, trust).also { rigs += it }

    /** runTest that always stops every hub it started: their tick loops would otherwise never let virtual time finish. */
    private fun hubTest(block: suspend TestScope.() -> Unit) = runTest {
        try {
            block()
        } finally {
            rigs.forEach { it.hub.shutdown(); it.scope.cancel() }
        }
    }

    private fun failingClear(store: MemoryEnterpriseTrustStore): EnterpriseTrustStore = object : EnterpriseTrustStore by store {
        override suspend fun clearCredentials(): Unit = throw IOException("disk")
    }

    @Test
    fun unenrolTellsTheHubThenClearsAndRemembersTheLinkedGroups() = hubTest {
        val r = newRig(this)
        r.enrolled(); r.scriptAuth()
        r.fake.on("POST", HubContract.PATH_DEVICE_UNENROLL) { HttpStatusCode.OK to FakeHub.ok() }
        r.store.linkGroupToHub("g-1"); r.store.linkGroupToHub("g-2")

        assertEquals(UnenrolResult.DONE, r.hub.unenrol())

        assertNull(r.store.credentials.value)
        assertNull(r.store.pendingUnenrol.value)
        assertEquals(setOf("g-1", "g-2"), r.store.previousHubLinks.value?.groupIds)
        assertEquals(r.org.fingerprint, r.store.previousHubLinks.value?.rootFingerprint)
        assertTrue(r.fake.requests.any { it.path == HubContract.PATH_DEVICE_UNENROLL && it.authorization == "Bearer tok-1" })
    }

    @Test
    fun leavingTheOrganisationAlsoForgetsGroupJoinRequestsThatWereWaitingForApproval() = hubTest {
        val r = newRig(this)
        r.enrolled(); r.scriptAuth()
        r.fake.on("POST", HubContract.PATH_DEVICE_UNENROLL) { HttpStatusCode.OK to FakeHub.ok() }
        r.store.setPendingJoin("g-wait", "Night shift")
        assertEquals(mapOf("g-wait" to "Night shift"), r.store.pendingJoins.value)

        assertEquals(UnenrolResult.DONE, r.hub.unenrol())

        assertTrue(r.store.pendingJoins.value.isEmpty(), "a request to the old organisation must not outlive the enrolment")
    }

    @Test
    fun unenrolWhileOfflineClearsLocallyAndRetriesUntilTheHubIsTold() = hubTest {
        val r = newRig(this)
        r.enrolled(); r.scriptAuth()
        r.fake.on("POST", HubContract.PATH_DEVICE_UNENROLL) { HttpStatusCode.OK to FakeHub.ok() }
        r.fake.online = false

        assertEquals(UnenrolResult.DONE_HUB_NOT_TOLD, r.hub.unenrol())
        assertNull(r.store.credentials.value)
        assertNotNull(r.store.pendingUnenrol.value, "the intention is kept")

        r.hub.maintenanceOnce(force = true)
        assertNotNull(r.store.pendingUnenrol.value, "still offline: kept")

        r.fake.online = true
        r.hub.maintenanceOnce(force = true)
        assertNull(r.store.pendingUnenrol.value, "told at last: forgotten")
        assertEquals(1, r.fake.count(HubContract.PATH_DEVICE_UNENROLL))
    }

    @Test
    fun unenrolThatCannotClearTheStoreReportsFailureAndKeepsTheDeviceEnrolled() = hubTest {
        val store = MemoryEnterpriseTrustStore()
        val r = newRig(this, store, failingClear(store))
        r.enrolled(); r.scriptAuth()
        r.fake.online = false

        assertEquals(UnenrolResult.STORAGE_FAILED, r.hub.unenrol())
        assertNotNull(store.credentials.value)
        assertNull(store.pendingUnenrol.value)
    }

    @Test
    fun aSignedRevocationListNamingThisCertificateWipesTheCredentialsAndKeepsTheNotice() = hubTest {
        val r = newRig(this)
        r.enrolled()
        r.store.linkGroupToHub("g-1")
        r.fake.on("GET", HubContract.PATH_REVOCATIONS) { HttpStatusCode.OK to HubRestCodec.encode(r.org.revocations(serials = setOf(10L))) }

        assertTrue(r.hub.confirmRevocation())

        assertNull(r.store.credentials.value)
        r.hub.start()
        r.runUntilIdle(this)
        assertEquals(HubLinkState.REVOKED, r.hub.status.value.state)
        r.hub.shutdown()
        assertEquals(setOf("g-1"), r.store.previousHubLinks.value?.groupIds)
    }

    @Test
    fun theClientsServerIdIsTheAudienceOfTheHashedList() = hubTest {
        val r = newRig(this)
        assertEquals(r.org.fingerprint, RevocationList.audienceOf(r.org.rootKey), "two independent implementations must agree on the audience")
    }

    @Test
    fun aHashedListFindsThisDevicesHashAndWipesTheCredentials() = hubTest {
        val r = newRig(this)
        r.enrolled()
        r.fake.on("GET", HubContract.PATH_REVOCATIONS) { HttpStatusCode.OK to HubRestCodec.encode(r.org.hashedRevocations(ids = setOf("dev-1"))) }

        assertTrue(r.hub.confirmRevocation())
        assertNull(r.store.credentials.value)
    }

    @Test
    fun aHashedListThatDoesNotHoldThisDevicesHashOrBelongsToAnotherOrganisationWipesNothing() = hubTest {
        val r = newRig(this)
        r.enrolled()
        r.fake.on("GET", HubContract.PATH_REVOCATIONS) { HttpStatusCode.OK to HubRestCodec.encode(r.org.hashedRevocations(ids = setOf("somebody-else"))) }
        assertFalse(r.hub.confirmRevocation(), "the hash of another device")
        assertNotNull(r.store.credentials.value)

        // Signed by our root but issued for another audience: replayed from another hub, so it is not trusted.
        r.fake.on("GET", HubContract.PATH_REVOCATIONS) {
            HttpStatusCode.OK to HubRestCodec.encode(r.org.hashedRevocations(ids = setOf("dev-1"), audience = "ANOTHER-ORGANISATION"))
        }
        assertFalse(r.hub.confirmRevocation(), "wrong audience")
        assertNotNull(r.store.credentials.value)
    }

    @Test
    fun aRevokedFrameWithoutAMatchingSignedListWipesNothing() = hubTest {
        val r = newRig(this)
        r.enrolled()
        // The list is root-signed but does not name this device.
        r.fake.on("GET", HubContract.PATH_REVOCATIONS) { HttpStatusCode.OK to HubRestCodec.encode(r.org.revocations(serials = setOf(99L))) }
        assertFalse(r.hub.confirmRevocation())
        assertNotNull(r.store.credentials.value)

        // A forger lists it, but is not the organisation root.
        val forger = TestOrg()
        r.fake.on("GET", HubContract.PATH_REVOCATIONS) { HttpStatusCode.OK to HubRestCodec.encode(forger.revocations(serials = setOf(10L))) }
        assertFalse(r.hub.confirmRevocation())
        assertNotNull(r.store.credentials.value)

        // The hub cannot be reached for the list.
        r.fake.online = false
        assertFalse(r.hub.confirmRevocation())
        assertNotNull(r.store.credentials.value)
    }

    @Test
    fun theRelayRevokedFrameLeadsToAConfirmedWipeAndAStickyRevokedStatus() = hubTest {
        val r = newRig(this)
        r.enrolled()
        r.fake.on("GET", HubContract.PATH_REVOCATIONS) { HttpStatusCode.OK to HubRestCodec.encode(r.org.revocations(ids = setOf("dev-1"))) }
        r.transport.script = { ConnectScript.Fail(RelayFailure(RelayFailureKind.REVOKED, "ERR_REVOKED", r.now)) }

        r.hub.start()
        r.runUntilIdle(this)

        assertNull(r.store.credentials.value)
        assertEquals(HubLinkState.REVOKED, r.hub.status.value.state)
        r.hub.dismissRevokedNotice()
        r.runUntilIdle(this)
        assertEquals(HubLinkState.NOT_ENROLLED, r.hub.status.value.state)
        r.hub.shutdown()
    }

    @Test
    fun renewalRunsOnlyInsideTheWindow() = hubTest {
        val r = newRig(this)
        r.enrolled()
        assertNull(r.hub.renewIfDue(), "nothing is due 30 days before the end")

        r.store.saveCredentials(r.org.credentialsFor("dev-1", r.device, serial = 10L, validTo = TestOrg.T0 + 12 * TestOrg.HOUR))
        r.fake.on("GET", FakeHub.CHALLENGE) { HttpStatusCode.OK to FakeHub.challenge(r.org.fingerprint) }
        r.fake.on("POST", HubContract.PATH_ENROLL_RENEW) {
            val cert = r.org.deviceCert("dev-1", Base64.encode(r.device.identityPublicKeyEncoded), serial = 11L, validFrom = r.now - TestOrg.HOUR, validTo = r.now + 30 * TestOrg.DAY)
            HttpStatusCode.OK to HubRestCodec.encode(r.org.response(status = "RENEWED", cert = cert))
        }
        assertIs<EnrollmentOutcome.Enrolled>(r.hub.renewIfDue())
        assertEquals(11L, r.store.credentials.value?.deviceCert?.serial)
    }

    @Test
    fun aFailingRenewalShowsUpInTheStatusAsExpiringWhileConnected() = hubTest {
        val r = newRig(this)
        r.enrolled(validTo = TestOrg.T0 + 12 * TestOrg.HOUR)
        r.scriptAuth()
        r.fake.on("POST", HubContract.PATH_ENROLL_RENEW) { HttpStatusCode.InternalServerError to FakeHub.error("ERR_INTERNAL") }
        r.hub.start()
        r.runUntilIdle(this)
        assertEquals(HubLinkState.CERT_EXPIRING, r.hub.status.value.state)
        assertTrue(r.hub.status.value.renewalFailed)
        r.hub.shutdown()
    }

    @Test
    fun theRememberedGroupsAreOfferedOnlyToTheSameOrganisation() = hubTest {
        val r = newRig(this)
        r.enrolled()
        r.store.linkGroupToHub("g-1")
        r.store.clearCredentials()

        // Same organisation again.
        r.enrolled()
        assertEquals(setOf("g-1"), r.hub.relinkableGroups())
        assertEquals(1, r.hub.relinkPreviousGroups())
        assertTrue(r.store.isGroupLinkedToHub("g-1"))
        assertNull(r.store.previousHubLinks.value)

        // A different organisation never inherits them.
        r.store.clearCredentials()
        val other = TestOrg()
        r.store.saveCredentials(other.credentialsFor("dev-1", r.device))
        assertTrue(r.hub.relinkableGroups().isEmpty())
    }

    @Test
    fun enrollingThroughTheFacadeStartsTheRelayAndReportsOnline() = hubTest {
        val r = newRig(this)
        val deviceKey = Base64.encode(r.device.identityPublicKeyEncoded)
        r.fake.respond(
            "POST", HubContract.PATH_ENROLL, HttpStatusCode.OK,
            HubRestCodec.encode(r.org.response(cert = r.org.deviceCert("dev-1", deviceKey, validFrom = r.now - TestOrg.HOUR))),
        )
        r.hub.start()
        r.runUntilIdle(this)
        assertEquals(HubLinkState.NOT_ENROLLED, r.hub.status.value.state)

        val invite = EnrollmentInvite("https://hub.example.test", "tok", r.org.fingerprint)
        assertIs<EnrollmentOutcome.Enrolled>(r.hub.enroll(invite))
        r.runUntilIdle(this)

        val status = r.hub.status.value
        assertEquals(HubLinkState.ONLINE, status.state)
        assertEquals("Acme Hub", status.hubName)
        assertEquals("hub.example.test", status.hubHost)
        assertEquals(30, status.certDaysLeft)
        assertEquals(1, r.transport.connectTimes.size)
        r.hub.shutdown()
    }

    @Test
    fun aStoredCleartextAddressIsNeverDialledAndIsShownAsRefused() = hubTest {
        val r = newRig(this)
        r.enrolled(hubUrl = "http://hub.example.test")
        r.hub.start()
        r.runUntilIdle(this)
        assertTrue(r.transport.connectTimes.isEmpty())
        assertEquals(HubLinkState.OFFLINE, r.hub.status.value.state)
        assertEquals(HubOfflineReason.REFUSED, r.hub.status.value.offlineReason)
        r.hub.shutdown()
    }

    @Test
    fun callIceConfigRecoversFromInitialTransientFailureAndRenewsBeforeTtlExpiryWhileConnected() = hubTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = scopeThatEndsWithTheTest(dispatcher)
        val org = TestOrg()
        val device = TestCrypto()
        val fake = FakeHub()
        val store = MemoryEnterpriseTrustStore()
        var now = TestOrg.T0
        val transport = ScriptedRelayTransport { now }
        var iceCalls = 0

        fake.on("GET", FakeHub.CHALLENGE) { HttpStatusCode.OK to FakeHub.challenge(org.fingerprint) }
        fake.on("POST", FakeHub.VERIFY) { HttpStatusCode.OK to FakeHub.verified("dev-1", "tok-1") }
        fake.on("GET", HubContract.PATH_CALL_ICE) {
            iceCalls++
            when (iceCalls) {
                1 -> HttpStatusCode.ServiceUnavailable to """{"code":"ERR_INTERNAL","message":"temporary"}"""
                2, 3 -> HttpStatusCode.OK to HubRestCodec.encode(
                    com.transfer.flash.core.hubprotocol.rest.HubIceConfigDto(
                        offLanCallingSupported = true,
                        mediaPolicy = "DIRECT_PREFERRED_RELAY_FALLBACK",
                        ttlSeconds = 4L,
                        iceServers = listOf(
                            com.transfer.flash.core.hubprotocol.rest.HubIceServerDto(
                                urls = listOf("turn:turn.flash.local:3478?transport=udp"),
                                username = "u-gen-${iceCalls - 1}",
                                credential = "c-gen-${iceCalls - 1}",
                            ),
                        ),
                    ),
                )
                else -> HttpStatusCode.ServiceUnavailable to """{"code":"ERR_INTERNAL","message":"outage"}"""
            }
        }

        val hub = EnterpriseHub(
            deviceId = "dev-1",
            friendlyName = "Phone",
            crypto = device,
            trustStore = store,
            scope = scope,
            httpClient = fake.client(),
            clock = { now },
            ioDispatcher = dispatcher,
            reauthJitterMs = { 0L },
            relayFactory = { idp ->
                FlashRelayClient(
                    deviceId = "dev-1",
                    friendlyName = "Phone",
                    hubUrl = "",
                    identityProvider = idp,
                    transport = transport,
                    timeSource = object : FlashTimeSource { override fun nowMs(): Long = now },
                    ioDispatcher = dispatcher,
                    scope = scopeThatEndsWithTheTest(dispatcher),
                    jitter = { it },
                ).stoppedWith(this)
            },
            hubPresencePollMs = 0L,
            tickMs = 60_000L,
            callIceRetryInitialMs = 200L,
            callIceRetryMaxMs = 800L,
        )
        store.saveCredentials(org.credentialsFor("dev-1", device, validTo = TestOrg.T0 + 30 * TestOrg.DAY))
        hub.start()
        runCurrent()
        assertEquals(HubLinkState.ONLINE, hub.status.value.state)
        // Initial fetch failed transiently -> null right away
        assertNull(hub.validCallIceConfig(now))

        // Without toggling network or relay, automatic retry recovers after 200ms backoff
        now += 250L
        advanceTimeBy(250L)
        runCurrent()
        val firstCfg = hub.validCallIceConfig(now)
        assertNotNull(firstCfg)
        assertEquals("u-gen-1", firstCfg.iceServers.single().username)

        // Advance past half of 4s TTL (2s) while relay stays connected -> proactively renews before expiry
        now += 2_100L
        advanceTimeBy(2_100L)
        runCurrent()
        val renewedCfg = hub.validCallIceConfig(now)
        assertNotNull(renewedCfg)
        assertEquals("u-gen-2", renewedCfg.iceServers.single().username)

        // Advance past full 4s TTL when later refreshes fail -> expired TURN credentials are no longer returned as valid
        now += 4_500L
        advanceTimeBy(4_500L)
        runCurrent()
        assertNull(hub.validCallIceConfig(now))

        hub.shutdown()
        scope.cancel()
    }

    private fun Rig.runUntilIdle(scope: TestScope) {
        scope.runCurrent()
        scope.advanceTimeBy(100L)
        scope.runCurrent()
    }

    @Test
    fun hubPresenceToleratesOneTransientFailureAndClearsAfterConsecutiveFailures() = hubTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = scopeThatEndsWithTheTest(dispatcher)
        val org = TestOrg()
        val device = TestCrypto()
        val fake = FakeHub()
        var now = TestOrg.T0
        val transport = ScriptedRelayTransport { now }
        var pollRound = 0

        fake.on("GET", FakeHub.CHALLENGE) { HttpStatusCode.OK to FakeHub.challenge(org.fingerprint) }
        fake.on("POST", FakeHub.VERIFY) { HttpStatusCode.OK to FakeHub.verified("dev-1", "tok-1") }
        fake.on("GET", HubContract.PATH_DIRECTORY_PEOPLE) {
            pollRound++
            when (pollRound) {
                1, 5 -> HttpStatusCode.OK to HubRestCodec.encode(
                    com.transfer.flash.core.hubprotocol.rest.PeoplePageDto(
                        people = listOf(
                            com.transfer.flash.core.hubprotocol.rest.PersonDto(
                                deviceId = "colleague-1",
                                displayName = "Alice",
                                departmentId = "",
                                departmentName = "",
                                role = "member",
                                online = true,
                            ),
                        ),
                        nextCursor = null,
                    ),
                )
                else -> HttpStatusCode.ServiceUnavailable to """{"code":"ERR_INTERNAL","message":"down"}"""
            }
        }

        val store = MemoryEnterpriseTrustStore()
        store.saveCredentials(org.credentialsFor("dev-1", device, validTo = TestOrg.T0 + 30 * TestOrg.DAY))
        val hub = EnterpriseHub(
            deviceId = "dev-1",
            friendlyName = "Phone",
            crypto = device,
            trustStore = store,
            scope = scope,
            httpClient = fake.client(),
            clock = { now },
            ioDispatcher = dispatcher,
            reauthJitterMs = { 0L },
            relayFactory = { idp ->
                FlashRelayClient(
                    deviceId = "dev-1",
                    friendlyName = "Phone",
                    hubUrl = "",
                    identityProvider = idp,
                    transport = transport,
                    timeSource = object : FlashTimeSource { override fun nowMs(): Long = now },
                    ioDispatcher = dispatcher,
                    scope = scopeThatEndsWithTheTest(dispatcher),
                    jitter = { it },
                ).stoppedWith(this)
            },
            hubPresencePollMs = 1_000L,
            tickMs = 60_000L,
            maxConsecutivePresenceFailures = 2,
        )

        hub.start()
        runCurrent()
        // Round 1 succeeds -> colleague-1 reported online
        assertEquals(setOf("colleague-1"), hub.hubOnlinePeerIds.value)

        // Round 2 fails transiently (failure 1 < 2) -> retained to avoid blinking
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(setOf("colleague-1"), hub.hubOnlinePeerIds.value)

        // Round 3 fails consecutively (failure 2 >= 2) -> cleared instead of stuck on Relayed forever
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(emptySet(), hub.hubOnlinePeerIds.value)

        // Round 4 also fails -> stays cleared; Round 5 succeeds -> recovers
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(emptySet(), hub.hubOnlinePeerIds.value)

        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(setOf("colleague-1"), hub.hubOnlinePeerIds.value)

        hub.shutdown()
        scope.cancel()
    }

    /**
     * ADR-381 (finding 7): a group call resolves its members concurrently and each may ask for a fresh
     * ICE config. Callers that were already waiting while a fetch ran must take its answer instead of
     * fetching again one after another — with the hub unreachable each extra fetch was another timeout.
     */
    @Test
    fun concurrentEnsureFreshCallIceConfigCallersShareOneFetch() = hubTest {
        val r = newRig(this)
        r.enrolled(); r.scriptAuth()
        r.fake.on("GET", HubContract.PATH_CALL_ICE) {
            HttpStatusCode.ServiceUnavailable to FakeHub.error("ERR_INTERNAL")
        }
        // The first fetch hangs inside the hub's refresh lock while three more callers arrive.
        r.fake.hangingPaths += HubContract.PATH_CALL_ICE
        val first = launch { r.hub.ensureFreshCallIceConfig() }
        runCurrent()
        assertEquals(1, r.fake.count(HubContract.PATH_CALL_ICE), "the first caller is fetching")
        val waiters = List(3) { async { r.hub.ensureFreshCallIceConfig() } }
        runCurrent()

        // The first attempt ends (here: cancelled, the shape of a client timeout) and releases the lock.
        r.fake.hangingPaths.clear()
        first.cancel()
        runCurrent()
        waiters.forEach { assertNull(it.await()) }

        assertEquals(1, r.fake.count(HubContract.PATH_CALL_ICE), "waiting callers must reuse the attempt that just ran")

        // A later, separate request is not coalesced with the finished one: it fetches again.
        assertNull(r.hub.ensureFreshCallIceConfig())
        assertEquals(2, r.fake.count(HubContract.PATH_CALL_ICE))
    }
}
