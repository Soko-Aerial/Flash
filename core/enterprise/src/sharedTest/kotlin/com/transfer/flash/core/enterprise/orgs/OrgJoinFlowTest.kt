@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.transfer.flash.core.enterprise.orgs

import com.transfer.flash.core.common.protocol.Base64
import com.transfer.flash.core.enterprise.EnrollFailureReason
import com.transfer.flash.core.enterprise.EnrollmentOutcome
import com.transfer.flash.core.enterprise.FakeHub
import com.transfer.flash.core.enterprise.TestCrypto
import com.transfer.flash.core.enterprise.TestOrg
import com.transfer.flash.core.enterprise.credentialsFor
import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.HubErrorCodes
import com.transfer.flash.core.hubprotocol.certs.EnrollmentInvite
import com.transfer.flash.core.hubprotocol.certs.HubAuth
import com.transfer.flash.core.hubprotocol.rest.ErrorBody
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.hubprotocol.rest.OrgJoinRequestCreateDto
import com.transfer.flash.core.hubprotocol.rest.OrgJoinRequestCreatedDto
import com.transfer.flash.core.hubprotocol.rest.OrgJoinRequestStatusDto
import com.transfer.flash.core.hubprotocol.rest.OrgJoinStatus
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OrgJoinFlowTest {
    private val master = TestMaster()
    private val acme = master.listing("acme", logoSha256 = "b".repeat(64))
    private val path = "/o/acme${HubContract.PATH_ORG_JOIN_REQUESTS}"
    private val id = "REQUESTREQUESTREQUEST1"
    private val pollPath = "$path/$id"
    private val fake = FakeHub()
    private val device = TestCrypto()
    private val store = RecordingStore()
    private var now = TestMaster.NOW
    private var currentOrg: String? = null
    private val invites = mutableListOf<EnrollmentInvite>()
    private var enrollOutcome: EnrollmentOutcome = EnrollmentOutcome.Enrolled(TestOrg().credentialsFor("dev-1", device))

    private fun flow(clock: () -> Long = { now }) = OrgJoinFlow(
        deviceId = "dev-1",
        crypto = device,
        client = OrgJoinRequestClient(fake.client(), ioDispatcher = Dispatchers.Unconfined),
        store = store,
        masterUrl = master.url,
        currentOrgName = { currentOrg },
        enroll = { invite ->
            invites += invite
            enrollOutcome
        },
        clock = clock,
    )

    private fun created(expiresAt: Long = now + 14 * DAY) =
        fake.respond("POST", path, HttpStatusCode.Created, HubRestCodec.encode(OrgJoinRequestCreatedDto(id, "poll-1", OrgJoinStatus.PENDING, expiresAt)))

    private fun status(value: String, token: String? = null, reason: String? = null) = fake.respond(
        "GET", pollPath, HttpStatusCode.OK, HubRestCodec.encode(OrgJoinRequestStatusDto(value, now + DAY, token, reason)),
    )

    private suspend fun pendingFlow(): OrgJoinFlow {
        created()
        return flow().also { assertIs<OrgJoinState.Pending>(it.submit(acme, " Ada ", " hi ")) }
    }

    private fun polls() = fake.requests.count { it.method == "GET" }

    @Test
    fun aRequestIsSignedByThisDeviceForThatHubAndKept() = runTest {
        created()
        val flow = flow()
        val state = assertIs<OrgJoinState.Pending>(flow.submit(acme, "  Ada Lovelace ", " Second floor "))
        val sent = HubRestCodec.decode<OrgJoinRequestCreateDto>(fake.requests.single().body)
        assertEquals("Ada Lovelace", sent.displayName)
        assertEquals("Second floor", sent.note)
        assertEquals(Base64.encode(device.identityPublicKeyEncoded), sent.subjectPublicKey)
        assertEquals(now, sent.createdAtMs)
        val signed = HubAuth.orgJoinProofBytes("dev-1", sent.subjectPublicKey, acme.rootFingerprint, sent.displayName, sent.note, sent.createdAtMs)
        assertTrue(device.verify(Base64.decode(sent.proof), signed, device.identityPublicKeyEncoded), "the proof binds the hub's root")
        val kept = assertNotNull(store.record)
        assertEquals(state.join, kept)
        assertEquals(PendingOrgJoin(master.url, "acme", acme.name, acme.hubUrl, acme.rootFingerprint, id, "poll-1", now, now + 14 * DAY, acme.logoSha256), kept)
        assertEquals(kept, flow.pending.value)
    }

    @Test
    fun noRequestWhileThisDeviceIsInAnOrganisation() = runTest {
        currentOrg = "Beta"
        val state = assertIs<OrgJoinState.Failed>(flow().submit(acme, "Ada", ""))
        assertEquals(OrgJoinFailure.ALREADY_IN_ORG, state.failure)
        assertTrue(fake.requests.isEmpty())
        assertNull(store.record)
    }

    @Test
    fun noSecondRequestWhileOneIsWaiting() = runTest {
        val flow = pendingFlow()
        val waiting = assertNotNull(store.record)
        val state = assertIs<OrgJoinState.Failed>(flow.submit(master.listing("beta"), "Ada", ""))
        assertEquals(OrgJoinState.Failed(OrgJoinFailure.ALREADY_WAITING, waiting), state)
        assertEquals(1, fake.requests.size)
        flow.dismissOutcome()
        assertEquals(OrgJoinState.Pending(waiting), flow.state.value, "dismissing returns to the request still waiting")
    }

    @Test
    fun aNameOrNoteOutsideItsLimitsIsAProgrammingError() = runTest {
        assertFailsWith<IllegalArgumentException> { flow().submit(acme, "   ", "") }
        assertFailsWith<IllegalArgumentException> { flow().submit(acme, "x".repeat(65), "") }
        assertFailsWith<IllegalArgumentException> { flow().submit(acme, "Ada", "n".repeat(201)) }
        assertTrue(OrgJoinFlow.isValidRequest("😀".repeat(64), "n".repeat(200)), "limits count code points")
        assertTrue(fake.requests.isEmpty())
    }

    @Test
    fun everyCreateRefusalIsAFailureAndNothingIsKept() = runTest {
        val cases = listOf(
            Triple(HttpStatusCode.Conflict, HubRestCodec.encode(ErrorBody(HubErrorCodes.ERR_CONFLICT, OrgJoinStatus.CONFLICT_ALREADY_MEMBER)), OrgJoinFailure.ALREADY_MEMBER),
            Triple(HttpStatusCode.Conflict, HubRestCodec.encode(ErrorBody(HubErrorCodes.ERR_CONFLICT, OrgJoinStatus.CONFLICT_ALREADY_WAITING)), OrgJoinFailure.ALREADY_WAITING),
            Triple(HttpStatusCode.NotFound, FakeHub.error(HubErrorCodes.ERR_NOT_FOUND), OrgJoinFailure.NOT_LISTED),
            Triple(HttpStatusCode.TooManyRequests, FakeHub.error("ERR_RATE_LIMIT"), OrgJoinFailure.TOO_MANY),
            Triple(HttpStatusCode.BadRequest, FakeHub.error(HubErrorCodes.ERR_BAD_REQUEST), OrgJoinFailure.REFUSED),
            Triple(HttpStatusCode.InternalServerError, "", OrgJoinFailure.SEND_FAILED),
        )
        for ((code, body, failure) in cases) {
            fake.respond("POST", path, code, body)
            val flow = flow()
            assertEquals(OrgJoinState.Failed(failure, null), flow.submit(acme, "Ada", ""), failure.name)
            assertNull(store.record)
            assertNull(flow.pending.value)
        }
        fake.online = false
        assertEquals(OrgJoinState.Failed(OrgJoinFailure.SEND_FAILED, null), flow().submit(acme, "Ada", ""))
    }

    @Test
    fun aRequestThatCannotBeStoredIsCancelledOnTheHub() = runTest {
        created()
        fake.respond("DELETE", pollPath, HttpStatusCode.NoContent, "")
        store.failPut = true
        assertEquals(OrgJoinState.Failed(OrgJoinFailure.STORAGE_FAILED, null), flow().submit(acme, "Ada", ""))
        assertEquals(listOf("POST", "DELETE"), fake.requests.map { it.method })
        assertEquals("poll-1", fake.requests.last().headers[OrgJoinStatus.POLL_TOKEN_HEADER])
    }

    @Test
    fun waitingAndUnreachableStayPending() = runTest {
        val flow = pendingFlow()
        status(OrgJoinStatus.PENDING)
        assertIs<OrgJoinState.Pending>(flow.poll())
        fake.online = false
        assertIs<OrgJoinState.Pending>(flow.poll())
        assertNotNull(store.record)
    }

    @Test
    fun anAcceptedRequestEnrolsThroughTheGivenEnrolAndIsForgotten() = runTest {
        val flow = pendingFlow()
        val events = mutableListOf<OrgJoinEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { flow.events.collect { events += it } }
        status(OrgJoinStatus.ACCEPTED, token = "enrol-1")
        assertEquals(OrgJoinState.Enrolled(acme.name), flow.poll())
        assertEquals(listOf(EnrollmentInvite(acme.hubUrl, "enrol-1", acme.rootFingerprint)), invites)
        assertNull(store.record)
        assertNull(flow.pending.value)
        assertEquals(listOf<OrgJoinEvent>(OrgJoinEvent.Accepted(acme.name)), events)
        assertEquals(null, flow.pollDelayMs(true), "nothing left to poll")
    }

    @Test
    fun aFailedEnrolmentKeepsTheRequestAndTheNextPollRetries() = runTest {
        val flow = pendingFlow()
        status(OrgJoinStatus.ACCEPTED, token = "enrol-1")
        enrollOutcome = EnrollmentOutcome.Failed(EnrollFailureReason.UNREACHABLE)
        val failed = assertIs<OrgJoinState.Failed>(flow.poll())
        assertEquals(OrgJoinFailure.ENROLL_FAILED, failed.failure)
        assertEquals(EnrollFailureReason.UNREACHABLE, failed.enrollFailure)
        assertNotNull(failed.join)
        assertNotNull(store.record, "kept for a retry")
        enrollOutcome = EnrollmentOutcome.Enrolled(TestOrg().credentialsFor("dev-1", device))
        now += OrgJoinFlow.FOREGROUND_POLL_MS
        assertEquals(OrgJoinState.Enrolled(acme.name), flow.poll())
        assertEquals(2, invites.size)
    }

    @Test
    fun aLostEnrolmentAnswerFinishesAsEnrollLostInsteadOfExpired() = runTest {
        val flow = pendingFlow()
        val events = mutableListOf<OrgJoinEvent>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { flow.events.collect { events += it } }
        status(OrgJoinStatus.ACCEPTED, token = "enrol-1")
        enrollOutcome = EnrollmentOutcome.Failed(EnrollFailureReason.UNREACHABLE)
        val failed = assertIs<OrgJoinState.Failed>(flow.poll())
        assertEquals(OrgJoinFailure.ENROLL_FAILED, failed.failure)
        // Hub actually committed enrolment before the reply dropped, so the next poll reports ENROLLED.
        status(OrgJoinStatus.ENROLLED)
        now += OrgJoinFlow.FOREGROUND_POLL_MS
        assertEquals(OrgJoinState.Failed(OrgJoinFailure.ENROLL_LOST, null), flow.poll())
        assertNull(store.record, "request cleared so polling stops")
        assertTrue(events.isEmpty(), "no false Expired notification")
        job.cancel()
    }

    @Test
    fun permanentEnrollFailureAndAlreadyInOrgStopRetryingAndStaleRecordsExpireLocally() = runTest {
        // #18a: permanent enrolment refusal clears the request instead of looping for 7 days.
        val flow1 = pendingFlow()
        status(OrgJoinStatus.ACCEPTED, token = "enrol-bad")
        enrollOutcome = EnrollmentOutcome.Failed(EnrollFailureReason.WRONG_ORGANISATION)
        val perm = assertIs<OrgJoinState.Failed>(flow1.poll())
        assertEquals(OrgJoinFailure.ENROLL_FAILED, perm.failure)
        assertEquals(EnrollFailureReason.WRONG_ORGANISATION, perm.enrollFailure)
        assertNull(perm.join)
        assertNull(store.record)

        // #18b: D-2 check on accepted status when the device joined another org in the meantime.
        val flow2 = pendingFlow()
        status(OrgJoinStatus.ACCEPTED, token = "enrol-2")
        currentOrg = "Beta"
        val inOrg = assertIs<OrgJoinState.Failed>(flow2.poll())
        assertEquals(OrgJoinFailure.ALREADY_IN_ORG, inOrg.failure)
        assertNull(store.record)
        assertEquals(1, invites.size, "enroll was not called while already in another org")
        currentOrg = null

        // #17: a stale pending record past expiresAtMs + grace expires locally without hitting the network.
        val flow3 = pendingFlow()
        val pollsBefore = polls()
        now = store.record!!.expiresAtMs + OrgJoinFlow.EXPIRY_GRACE_MS
        assertEquals(OrgJoinState.Expired(acme.name), flow3.poll())
        assertNull(store.record)
        assertEquals(pollsBefore, polls(), "expired locally without a network poll")
        assertEquals(30_000L, OrgJoinFlow.FOREGROUND_POLL_MS)
    }

    @Test
    fun anAcceptedAnswerWithoutATokenKeepsWaiting() = runTest {
        val flow = pendingFlow()
        status(OrgJoinStatus.ACCEPTED, token = null)
        assertIs<OrgJoinState.Pending>(flow.poll())
        assertTrue(invites.isEmpty())
    }

    @Test
    fun theEndingsClearTheRequestAndNotifyWhenThePersonMustKnow() = runTest {
        data class Case(val answer: () -> Unit, val state: OrgJoinState, val event: OrgJoinEvent?, val enrolled: String? = null)
        val cases = listOf(
            Case({ status(OrgJoinStatus.REJECTED, reason = "Not staff") }, OrgJoinState.Rejected(acme.name, "Not staff"), OrgJoinEvent.Rejected(acme.name, "Not staff")),
            Case({ status(OrgJoinStatus.REJECTED, reason = " ") }, OrgJoinState.Rejected(acme.name, null), OrgJoinEvent.Rejected(acme.name, null)),
            Case({ status(OrgJoinStatus.EXPIRED) }, OrgJoinState.Expired(acme.name), OrgJoinEvent.Expired(acme.name)),
            Case({ status(OrgJoinStatus.CANCELLED) }, OrgJoinState.Cancelled(acme.name), null),
            Case({ fake.respond("GET", pollPath, HttpStatusCode.NotFound, "") }, OrgJoinState.Expired(acme.name), OrgJoinEvent.Expired(acme.name)),
            Case({ status(OrgJoinStatus.ENROLLED) }, OrgJoinState.Enrolled(acme.name), null, enrolled = acme.name),
            Case({ status(OrgJoinStatus.ENROLLED) }, OrgJoinState.Failed(OrgJoinFailure.ENROLL_LOST, null), null),
        )
        for (case in cases) {
            currentOrg = null
            val flow = pendingFlow()
            val events = mutableListOf<OrgJoinEvent>()
            val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { flow.events.collect { events += it } }
            case.answer()
            currentOrg = case.enrolled
            assertEquals(case.state, flow.poll())
            assertNull(store.record, case.state.toString())
            assertEquals(listOfNotNull(case.event), events, case.state.toString())
            job.cancel()
            flow.dismissOutcome()
            assertEquals(OrgJoinState.Idle, flow.state.value)
        }
    }

    @Test
    fun aRateLimitPausesPollingForAtLeastFiveMinutesAndAtMostAnHour() = runTest {
        val flow = pendingFlow()
        fake.onSuspendWithHeaders("GET", pollPath) {
            Triple(HttpStatusCode.TooManyRequests, headersOf(HubContract.HEADER_RETRY_AFTER, "30"), "")
        }
        flow.poll()
        assertEquals(1, polls())
        now += OrgJoinFlow.MIN_BACKOFF_MS - 1
        flow.poll()
        assertEquals(1, polls(), "still inside the five minutes")
        assertEquals(1L, flow.pollDelayMs(screenVisible = true))
        now += 1
        fake.onSuspendWithHeaders("GET", pollPath) {
            Triple(HttpStatusCode.TooManyRequests, headersOf(HubContract.HEADER_RETRY_AFTER, "7200"), "")
        }
        flow.poll()
        assertEquals(2, polls())
        assertEquals(OrgJoinFlow.MAX_BACKOFF_MS, flow.pollDelayMs(screenVisible = false), "capped at an hour")
    }

    @Test
    fun aRestartContinuesTheWaitingRequest() = runTest {
        pendingFlow()
        val restarted = flow()
        assertEquals(OrgJoinState.Idle, restarted.state.value)
        restarted.restore()
        val pending = assertIs<OrgJoinState.Pending>(restarted.state.value)
        assertEquals(id, pending.join.requestId)
        assertEquals(0L, restarted.pollDelayMs(screenVisible = false), "the first poll after a restart is due at once")
        status(OrgJoinStatus.ACCEPTED, token = "enrol-2")
        assertEquals(OrgJoinState.Enrolled(acme.name), restarted.poll())
        assertEquals("enrol-2", invites.single().token)
    }

    @Test
    fun cancellingForgetsTheRequestOnlyWhenTheHubWasReached() = runTest {
        val flow = pendingFlow()
        fake.online = false
        assertEquals(OrgJoinCancelOutcome.OFFLINE, flow.cancel())
        assertNotNull(store.record)
        fake.online = true
        fake.respond("DELETE", pollPath, HttpStatusCode.Conflict, "")
        assertEquals(OrgJoinCancelOutcome.CANCELLED, flow.cancel())
        assertEquals(OrgJoinState.Cancelled(acme.name), flow.state.value)
        assertNull(store.record)
        assertEquals(OrgJoinCancelOutcome.NOTHING_WAITING, flow.cancel())
    }

    @Test
    fun anInviteLinkAbandonsTheRequestEvenOffline() = runTest {
        val flow = pendingFlow()
        fake.online = false
        flow.abandonForInvite()
        assertNull(store.record)
        assertEquals(OrgJoinState.Idle, flow.state.value)
    }

    @Test
    fun theCadenceFollowsTheScreen() = runTest {
        val flow = flow()
        assertNull(flow.pollDelayMs(true), "nothing waiting, nothing to poll")
        pendingFlow().let { pending ->
            assertEquals(OrgJoinFlow.FOREGROUND_POLL_MS, pending.pollDelayMs(screenVisible = true))
            assertEquals(OrgJoinFlow.RUNNING_POLL_MS, pending.pollDelayMs(screenVisible = false))
            now += 15_000
            assertEquals(OrgJoinFlow.FOREGROUND_POLL_MS - 15_000, pending.pollDelayMs(screenVisible = true))
        }
    }

    @Test
    fun thePollingLoopWaitsAMinuteAndShortensWhenTheCardIsShown() = runTest {
        created()
        val clockFlow = flow { testScheduler.currentTime + TestMaster.NOW }
        assertIs<OrgJoinState.Pending>(clockFlow.submit(acme, "Ada", ""))
        status(OrgJoinStatus.PENDING)
        val visible = MutableStateFlow(false)
        backgroundScope.launch { clockFlow.runPolling(visible) }
        advanceTimeBy(OrgJoinFlow.RUNNING_POLL_MS - 1)
        runCurrent()
        assertEquals(0, polls())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, polls(), "one poll after a minute in the background")
        advanceTimeBy(10_000)
        visible.value = true
        runCurrent()
        assertEquals(1, polls())
        advanceTimeBy(OrgJoinFlow.FOREGROUND_POLL_MS - 10_000)
        runCurrent()
        assertEquals(2, polls(), "30 s after the last poll once the card is shown")
        status(OrgJoinStatus.REJECTED)
        advanceTimeBy(OrgJoinFlow.FOREGROUND_POLL_MS)
        runCurrent()
        assertEquals(3, polls())
        advanceTimeBy(10 * OrgJoinFlow.RUNNING_POLL_MS)
        runCurrent()
        assertEquals(3, polls(), "nothing is polled once the request ended")
    }

    /** A store that remembers the last record and can refuse to write. */
    private class RecordingStore : PendingOrgJoinStore {
        var record: PendingOrgJoin? = null
        var failPut = false

        override suspend fun get(): PendingOrgJoin? = record

        override suspend fun put(join: PendingOrgJoin) {
            check(!failPut) { "disk full" }
            record = join
        }

        override suspend fun clear() {
            record = null
        }
    }

    private companion object {
        const val DAY = 24L * 60 * 60 * 1000
    }
}

