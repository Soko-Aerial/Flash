package com.transfer.flash.server.orgjoin

import com.transfer.flash.core.hubprotocol.certs.DeviceCert
import com.transfer.flash.core.hubprotocol.certs.DelegationCert
import com.transfer.flash.core.hubprotocol.certs.HubAuth
import com.transfer.flash.core.hubprotocol.rest.OrgJoinRequestCreateDto
import com.transfer.flash.core.hubprotocol.rest.OrgJoinStatus
import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.server.auth.EnrollmentService
import com.transfer.flash.server.auth.InviteScope
import com.transfer.flash.server.auth.generateEcKeyPair
import com.transfer.flash.server.auth.issue
import com.transfer.flash.server.auth.sign
import com.transfer.flash.server.auth.toBase64Spki
import com.transfer.flash.server.identity.IdentityStore
import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.storage.scalarLong
import com.transfer.flash.server.testing.PostgresTestDatabase
import java.security.KeyPair
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Join requests (MASTER-MULTITENANT-PLAN §9): the service against a real database, invites and enrolment included. */
class OrgJoinRequestsTest {
    private val t0 = 1_800_000_000_000L
    private val root = FlashCrypto.generateEcKeyPair()
    private val delegate = FlashCrypto.generateEcKeyPair()
    private val db = PostgresTestDatabase.fresh(poolSize = 6)
    private val identities = IdentityStore.open(db)
    private val delegation = DelegationCert.issue(
        rootPrivateKey = root.private,
        rootPublicKey = root.toBase64Spki(),
        delegatePublicKey = delegate.toBase64Spki(),
        scopes = setOf(DelegationCert.SCOPE_ENROL_MEMBER),
        validFrom = t0 - 60_000,
        validTo = t0 + 400L * 86_400_000L,
        maxDevices = 1_000,
        serial = 1L,
    )
    private val enrollment = EnrollmentService(root.toBase64Spki(), delegate.private, delegation, initialQuota = 1_000, store = identities)
    private val requests = OrgJoinRequests(db, identities, enrollment, SecretBox.ofKey(ByteArray(32) { it.toByte() }), "https://hub.test")
    private val phone = FlashCrypto.generateEcKeyPair()

    @AfterTest
    fun close() = db.close()

    private fun body(
        deviceId: String = "dev-phone",
        key: KeyPair = phone,
        name: String = "Ada Lovelace",
        note: String = "Café team",
        createdAtMs: Long = t0,
        signer: KeyPair = key,
    ): OrgJoinRequestCreateDto {
        val spki = key.toBase64Spki()
        val proof = FlashCrypto.sign(signer.private, HubAuth.orgJoinProofBytes(deviceId, spki, enrollment.serverId, name, note, createdAtMs))
        return OrgJoinRequestCreateDto(deviceId, spki, name, note, createdAtMs, proof)
    }

    private fun created(body: OrgJoinRequestCreateDto = body(), nowMs: Long = t0): OrgJoinCreateOutcome.Created =
        assertIs<OrgJoinCreateOutcome.Created>(requests.create(body, "ip-hash", nowMs))

    private fun enrol(token: String, deviceId: String, key: KeyPair, nowMs: Long) = enrollment.enrollDevice(
        token, deviceId, key.toBase64Spki(),
        FlashCrypto.sign(key.private, HubAuth.enrollProofBytes(token, deviceId, key.toBase64Spki(), enrollment.serverId)),
        currentTimeMs = nowMs,
    )

    private fun storedToken(requestId: String): Long =
        db.withConnection { it.scalarLong("SELECT COUNT(*) FROM org_join_requests WHERE request_id = ? AND invite_token_sealed IS NOT NULL", requestId) }

    // ------------------------------------------------------------------------------------------------ create

    @Test
    fun aNewRequestIsPendingAndItsPollShowsNoToken() {
        val c = created()
        assertEquals(t0 + OrgJoinRequests.PENDING_TTL_MS, c.expiresAtMs)
        val view = assertNotNull(requests.poll(c.requestId, c.pollToken, t0 + 1))
        assertEquals(OrgJoinStatus.PENDING, view.status)
        assertNull(view.enrolToken)
        assertNull(view.rejectReason)
        val listed = requests.get(c.requestId, t0)!!
        assertEquals("Ada Lovelace", listed.displayName)
        assertEquals("Café team", listed.note)
    }

    @Test
    fun aProofThatDoesNotCoverTheFieldsAsSentIsRefused() {
        val signedNote = body(note = "Café team")
        assertEquals(OrgJoinCreateOutcome.Invalid("proof"), requests.create(signedNote.copy(note = "Sales"), "ip", t0))
        assertEquals(OrgJoinCreateOutcome.Invalid("proof"), requests.create(signedNote.copy(displayName = "Eve"), "ip", t0))
        assertEquals(OrgJoinCreateOutcome.Invalid("proof"), requests.create(signedNote.copy(createdAtMs = t0 + 1), "ip", t0))
        assertEquals(OrgJoinCreateOutcome.Invalid("proof"), requests.create(body(signer = FlashCrypto.generateEcKeyPair()), "ip", t0))
        assertEquals(OrgJoinCreateOutcome.Invalid("proof"), requests.create(signedNote.copy(proof = "not base64 !"), "ip", t0))
        // Signed for another hub: the proof names this hub's root fingerprint.
        val spki = phone.toBase64Spki()
        val other = FlashCrypto.sign(phone.private, HubAuth.orgJoinProofBytes("dev-phone", spki, "another-hub", "Ada Lovelace", "", t0))
        assertEquals(
            OrgJoinCreateOutcome.Invalid("proof"),
            requests.create(OrgJoinRequestCreateDto("dev-phone", spki, "Ada Lovelace", "", t0, other), "ip", t0),
        )
        assertEquals(0L, db.withConnection { it.scalarLong("SELECT COUNT(*) FROM org_join_requests") })
    }

    @Test
    fun malformedFieldsAreNamed() {
        assertEquals(OrgJoinCreateOutcome.Invalid("deviceId"), requests.create(body(deviceId = "bad id with spaces"), "ip", t0))
        assertEquals(OrgJoinCreateOutcome.Invalid("subjectPublicKey"), requests.create(body().copy(subjectPublicKey = "AAAA"), "ip", t0))
        assertEquals(OrgJoinCreateOutcome.Invalid("displayName"), requests.create(body(name = "​ \n"), "ip", t0))
        assertEquals(OrgJoinCreateOutcome.Invalid("note"), requests.create(body(note = "x".repeat(OrgJoinStatus.MAX_NOTE_CHARS + 1)), "ip", t0))
        // SCH-09: a lone surrogate would sign as '?', so a validly signed request carrying one is still refused.
        assertEquals(OrgJoinCreateOutcome.Invalid("displayName"), requests.create(body(name = "Ada\uD83D"), "ip", t0))
        assertEquals(OrgJoinCreateOutcome.Invalid("note"), requests.create(body(note = "\uDE00 team"), "ip", t0))
        // The note limit is inclusive and counts after cleaning.
        created(body(note = "x".repeat(OrgJoinStatus.MAX_NOTE_CHARS) + "   \n"))
    }

    @Test
    fun createdAtMsMustBeWithinFiveMinutesOfTheHubClock() {
        val skew = OrgJoinStatus.MAX_CLOCK_SKEW_MS
        assertEquals(OrgJoinCreateOutcome.Invalid("createdAtMs"), requests.create(body(createdAtMs = t0 - skew - 1), "ip", t0))
        assertEquals(OrgJoinCreateOutcome.Invalid("createdAtMs"), requests.create(body(createdAtMs = t0 + skew + 1), "ip", t0))
        created(body(createdAtMs = t0 - skew), nowMs = t0)
    }

    @Test
    fun aReplayedRequestIsRefusedAndAFreshOneKeepsTheIdWithANewToken() {
        val first = body(createdAtMs = t0)
        val c1 = created(first)
        assertEquals(OrgJoinCreateOutcome.Invalid("createdAtMs"), requests.create(first, "ip", t0 + 10), "the same signed body again is a replay")
        assertEquals(OrgJoinCreateOutcome.Invalid("createdAtMs"), requests.create(body(createdAtMs = t0 - 1), "ip", t0 + 10), "older than the last")

        val c2 = created(body(createdAtMs = t0 + 5), nowMs = t0 + 10)
        assertEquals(c1.requestId, c2.requestId)
        assertNotEquals(c1.pollToken, c2.pollToken)
        assertEquals(c1.expiresAtMs, c2.expiresAtMs, "asking again does not extend the wait")
        assertNull(requests.poll(c1.requestId, c1.pollToken, t0 + 11), "the old poll token stops working")
        assertNotNull(requests.poll(c2.requestId, c2.pollToken, t0 + 11))
    }

    @Test
    fun aDifferentKeyWhileARequestWaitsIsAConflict() {
        created()
        val otherKey = FlashCrypto.generateEcKeyPair()
        assertEquals(OrgJoinCreateOutcome.AlreadyWaiting, requests.create(body(key = otherKey, createdAtMs = t0 + 1), "ip", t0 + 2))
    }

    @Test
    fun anActiveMemberCannotAsk() {
        val token = enrollment.createInvite("https://hub.test", InviteScope(expiry = t0 + 60_000), t0).token
        enrol(token, "dev-phone", phone, t0).getOrThrow()
        assertEquals(OrgJoinCreateOutcome.AlreadyMember, requests.create(body(), "ip", t0))
    }

    @Test
    fun theFiveHundredAndFirstWaitingRequestIsRefusedUntilOneLeaves() {
        val made = (1..OrgJoinRequests.MAX_PENDING.toInt()).map { i -> created(body(deviceId = "dev-$i")) }
        assertEquals(OrgJoinCreateOutcome.TooManyWaiting, requests.create(body(deviceId = "dev-extra"), "ip", t0))
        val gone = made.first()
        assertIs<OrgJoinDecision.Done>(requests.cancel(gone.requestId, gone.pollToken, t0))
        created(body(deviceId = "dev-extra"))
        assertEquals(OrgJoinCreateOutcome.TooManyWaiting, requests.create(body(deviceId = "dev-extra-2"), "ip", t0))
    }

    // ------------------------------------------------------------------------------------------------ poll

    @Test
    fun anUnknownIdAndAWrongTokenAnswerTheSame() {
        val c = created()
        assertNull(requests.poll(c.requestId, "wrong", t0))
        assertNull(requests.poll(c.requestId, "", t0))
        assertNull(requests.poll("no-such-request", c.pollToken, t0))
        assertNull(requests.poll("x".repeat(500), c.pollToken, t0))
        assertNull(requests.poll("", c.pollToken, t0))
        assertEquals(OrgJoinDecision.NotFound, requests.cancel(c.requestId, "wrong", t0))
        assertEquals(c.requestId, created(body(createdAtMs = t0 + 1)).requestId, "the misses changed nothing")
    }

    // ------------------------------------------------------------------------------------------------ decisions

    @Test
    fun anAcceptedDeviceEnrolsWithItsOwnKeyAndNoOtherKeyCanSpendTheInvite() {
        val c = created()
        val accepted = assertIs<OrgJoinDecision.Done>(requests.accept(c.requestId, "eng", "alice", t0 + 1_000)).request
        assertEquals(OrgJoinStatus.ACCEPTED, accepted.status)
        assertEquals("eng", accepted.departmentId)
        assertEquals("alice", accepted.decidedBy)
        assertEquals(t0 + 1_000 + OrgJoinRequests.ACCEPTED_TTL_MS, accepted.expiresAtMs)

        val view = requests.poll(c.requestId, c.pollToken, t0 + 2_000)!!
        assertEquals(OrgJoinStatus.ACCEPTED, view.status)
        val token = assertNotNull(view.enrolToken)
        val invite = identities.inviteByToken(token)!!
        assertEquals(1, invite.maxUses)
        assertEquals("member", invite.role)
        assertEquals("eng", invite.department)
        assertEquals(FlashCrypto.sha256FingerprintHexOf(phone), invite.boundSpkiSha256)
        assertEquals("Join request ${c.requestId.take(8)}", invite.note)

        val thief = FlashCrypto.generateEcKeyPair()
        val refused = enrol(token, "dev-thief", thief, t0 + 3_000).exceptionOrNull()
        assertIs<SecurityException>(refused)
        assertEquals(EnrollmentService.MESSAGE_INVITE_BOUND, refused.message)
        assertEquals(0, identities.invite(invite.inviteId)!!.uses, "a refused key consumes nothing")
        assertNull(identities.device("dev-thief"))

        val cert = enrol(token, "dev-phone", phone, t0 + 4_000).getOrThrow().deviceCert
        assertEquals("eng", cert.department)
        val after = requests.poll(c.requestId, c.pollToken, t0 + 5_000)!!
        assertEquals(OrgJoinStatus.ENROLLED, after.status)
        assertNull(after.enrolToken, "the token is not kept once used")
        assertEquals(0L, storedToken(c.requestId))
    }

    @Test
    fun anInviteWithoutABindingStillTakesAnyKey() {
        val token = enrollment.createInvite("https://hub.test", InviteScope(expiry = t0 + 60_000), t0).token
        assertNull(identities.inviteByToken(token)!!.boundSpkiSha256)
        enrol(token, "dev-any", FlashCrypto.generateEcKeyPair(), t0).getOrThrow()
    }

    @Test
    fun aRejectionReachesTheApplicantWithItsReason() {
        val c = created()
        val done = assertIs<OrgJoinDecision.Done>(requests.reject(c.requestId, "We only take staff.", "alice", t0 + 1)).request
        assertEquals(OrgJoinStatus.REJECTED, done.status)
        val view = requests.poll(c.requestId, c.pollToken, t0 + 2)!!
        assertEquals(OrgJoinStatus.REJECTED, view.status)
        assertEquals("We only take staff.", view.rejectReason)
        assertNull(view.enrolToken)
        assertEquals(OrgJoinDecision.NotPending, requests.accept(c.requestId, null, "bob", t0 + 3))
        assertEquals(OrgJoinDecision.NotPending, requests.cancel(c.requestId, c.pollToken, t0 + 3))
        // A rejected device may ask again later.
        val again = created(body(createdAtMs = t0 + 10), nowMs = t0 + 10)
        assertNotEquals(c.requestId, again.requestId)
    }

    @Test
    fun decisionsOnUnknownOrFinishedRequests() {
        assertEquals(OrgJoinDecision.NotFound, requests.accept("nope", null, "alice", t0))
        assertEquals(OrgJoinDecision.NotFound, requests.reject("nope", "", "alice", t0))
        val c = created()
        assertIs<OrgJoinDecision.Done>(requests.cancel(c.requestId, c.pollToken, t0 + 1))
        assertEquals(OrgJoinStatus.CANCELLED, requests.poll(c.requestId, c.pollToken, t0 + 2)!!.status)
        assertEquals(OrgJoinDecision.NotPending, requests.cancel(c.requestId, c.pollToken, t0 + 2))
        assertEquals(OrgJoinDecision.NotPending, requests.accept(c.requestId, null, "alice", t0 + 2))
        assertEquals(OrgJoinDecision.NotPending, requests.reject(c.requestId, "", "alice", t0 + 2))
        assertEquals(0, identities.listInvites().size, "nothing was minted")
    }

    @Test
    fun acceptingNeverMintsAnAdministratorAndAHeadNeedsADepartmentAndTheScope() {
        val c = created()
        assertFailsWith<IllegalArgumentException> { requests.accept(c.requestId, "eng", "alice", t0, DeviceCert.ROLE_ADMIN) }
        assertFailsWith<IllegalArgumentException> { requests.accept(c.requestId, null, "alice", t0, DeviceCert.ROLE_DEPT_ADMIN) }
        // This hub's delegation carries enrol:member only, so a head is refused in words before anything is minted.
        val refused = assertFailsWith<IllegalArgumentException> { requests.accept(c.requestId, "eng", "alice", t0, DeviceCert.ROLE_DEPT_ADMIN) }
        assertTrue(refused.message!!.contains("enrol:dept_admin"))
        assertEquals(OrgJoinStatus.PENDING, requests.get(c.requestId, t0)!!.status)
        assertEquals(0L, db.withConnection { it.scalarLong("SELECT COUNT(*) FROM hub_invites") })
    }

    @Test
    fun acceptingRefusesWhatAConsoleInviteWouldRefuse() {
        val httpsOnly = EnrollmentService(root.toBase64Spki(), delegate.private, delegation, store = identities, requireHttpsInvites = true)
        val plain = OrgJoinRequests(db, identities, httpsOnly, SecretBox.ofKey(ByteArray(32)), "http://hub.test")
        val c = created()
        assertFailsWith<IllegalStateException> { plain.accept(c.requestId, null, "alice", t0) }
        assertEquals(OrgJoinStatus.PENDING, requests.get(c.requestId, t0)!!.status, "nothing changed")
    }

    @Test
    fun aHubWithoutItsDataKeyCannotRunJoinRequests() {
        assertFailsWith<IllegalArgumentException> { OrgJoinRequests(db, identities, enrollment, SecretBox.None, "https://hub.test") }
    }

    @Test
    fun acceptAndCancelRacingLeaveExactlyOneWinner() {
        val pool = Executors.newFixedThreadPool(2)
        try {
            repeat(15) { round ->
                val c = created(body(deviceId = "dev-race-$round"))
                val start = CountDownLatch(1)
                val accept = pool.submit<OrgJoinDecision> { start.await(); requests.accept(c.requestId, null, "alice", t0 + 1) }
                val cancel = pool.submit<OrgJoinDecision> { start.await(); requests.cancel(c.requestId, c.pollToken, t0 + 1) }
                start.countDown()
                val outcomes = listOf(accept.get(30, TimeUnit.SECONDS), cancel.get(30, TimeUnit.SECONDS))
                assertEquals(1, outcomes.count { it is OrgJoinDecision.Done }, "round $round: $outcomes")
                assertEquals(1, outcomes.count { it == OrgJoinDecision.NotPending }, "round $round: $outcomes")
                val status = requests.get(c.requestId, t0 + 2)!!.status
                val minted = db.withConnection { it.scalarLong("SELECT COUNT(*) FROM hub_invites WHERE note = ?", "Join request ${c.requestId.take(8)}") }
                if (outcomes[0] is OrgJoinDecision.Done) {
                    assertEquals(OrgJoinStatus.ACCEPTED, status)
                    assertEquals(1L, minted)
                } else {
                    assertEquals(OrgJoinStatus.CANCELLED, status)
                    assertEquals(0L, minted, "a lost accept leaves no invite behind")
                }
            }
        } finally {
            pool.shutdownNow()
        }
    }

    // ------------------------------------------------------------------------------------------------ expiry

    @Test
    fun aWaitingRequestExpiresAndCanNoLongerBeDecided() {
        val c = created()
        val end = c.expiresAtMs
        assertEquals(OrgJoinStatus.PENDING, requests.poll(c.requestId, c.pollToken, end - 1)!!.status)
        assertEquals(OrgJoinStatus.EXPIRED, requests.poll(c.requestId, c.pollToken, end)!!.status, "expired before the sweep runs")
        assertEquals(OrgJoinDecision.NotPending, requests.accept(c.requestId, null, "alice", end))
        assertEquals(OrgJoinDecision.NotPending, requests.reject(c.requestId, "", "alice", end))
        assertEquals(OrgJoinDecision.NotPending, requests.cancel(c.requestId, c.pollToken, end))

        assertEquals(OrgJoinSweep(1, 0, 0), requests.sweep(end))
        assertEquals(OrgJoinStatus.EXPIRED, requests.poll(c.requestId, c.pollToken, end)!!.status)
        assertEquals(OrgJoinSweep(0, 0, 0), requests.sweep(end), "a second sweep finds nothing")
        // The device may ask again once its request expired.
        created(body(createdAtMs = end), nowMs = end)
    }

    @Test
    fun anExpiredRequestThatWasNeverSweptDoesNotBlockANewOne() {
        val c = created()
        val later = c.expiresAtMs + 1
        val again = created(body(createdAtMs = later), nowMs = later)
        assertNotEquals(c.requestId, again.requestId)
        assertEquals(OrgJoinStatus.EXPIRED, requests.get(c.requestId, later)!!.status)
    }

    @Test
    fun anAcceptedRequestThatIsNeverUsedExpiresAndItsInviteIsRevoked() {
        val c = created()
        requests.accept(c.requestId, null, "alice", t0)
        val token = requests.poll(c.requestId, c.pollToken, t0)!!.enrolToken!!
        val end = t0 + OrgJoinRequests.ACCEPTED_TTL_MS
        assertEquals(OrgJoinStatus.EXPIRED, requests.poll(c.requestId, c.pollToken, end)!!.status)
        assertNull(requests.poll(c.requestId, c.pollToken, end)!!.enrolToken, "no token once expired, even before the sweep")

        assertEquals(OrgJoinSweep(0, 1, 0), requests.sweep(end))
        val invite = identities.inviteByToken(token)!!
        assertEquals(end, invite.revokedAt)
        assertEquals(0L, storedToken(c.requestId))
        assertTrue(enrol(token, "dev-phone", phone, end - 1).isFailure, "a revoked invite cannot be used")
    }

    @Test
    fun finishedRequestsAreDeletedAfterTheRetentionPeriod() {
        val rejected = created()
        requests.reject(rejected.requestId, "", "alice", t0)
        val waiting = created(body(deviceId = "dev-other"))
        val purgeAt = rejected.expiresAtMs + OrgJoinRequests.RETENTION_MS + 1
        val swept = requests.sweep(purgeAt)
        assertEquals(OrgJoinSweep(1, 0, 2), swept, "the waiting one expires and, being past retention too, is deleted")
        assertNull(requests.get(rejected.requestId, purgeAt))
        assertNull(requests.get(waiting.requestId, purgeAt))
        val kept = created(body(deviceId = "dev-new", createdAtMs = purgeAt), nowMs = purgeAt)
        requests.reject(kept.requestId, "", "alice", purgeAt)
        assertEquals(OrgJoinSweep(0, 0, 0), requests.sweep(kept.expiresAtMs + OrgJoinRequests.RETENTION_MS - 1))
        assertNotNull(requests.get(kept.requestId, purgeAt))
    }

    // ------------------------------------------------------------------------------------------------ list

    @Test
    fun theListPagesInCreationOrderAndReadsExpiryTheSameWayAsOneRow() {
        val ids = (1..5).map { i -> created(body(deviceId = "dev-$i", createdAtMs = t0 + i), nowMs = t0 + i).requestId }
        requests.reject(ids[4], "", "alice", t0 + 10)

        val first = requests.list(OrgJoinStatus.PENDING, null, 3, t0 + 10)!!
        assertEquals(ids.take(3), first.items.map { it.requestId })
        val second = requests.list(OrgJoinStatus.PENDING, first.nextCursor, 3, t0 + 10)!!
        assertEquals(listOf(ids[3]), second.items.map { it.requestId })
        assertNull(second.nextCursor)
        assertEquals(listOf(ids[4]), requests.list(OrgJoinStatus.REJECTED, null, 10, t0 + 10)!!.items.map { it.requestId })

        val afterExpiry = t0 + 2 + OrgJoinRequests.PENDING_TTL_MS
        assertEquals(listOf(ids[2], ids[3]), requests.list(OrgJoinStatus.PENDING, null, 10, afterExpiry)!!.items.map { it.requestId })
        val expired = requests.list(OrgJoinStatus.EXPIRED, null, 10, afterExpiry)!!.items
        assertEquals(listOf(ids[0], ids[1]), expired.map { it.requestId })
        assertTrue(expired.all { it.status == OrgJoinStatus.EXPIRED })

        assertNull(requests.list(OrgJoinStatus.PENDING, "garbage!", 3, t0))
        assertFailsWith<IllegalArgumentException> { requests.list("waiting", null, 3, t0) }
        assertFailsWith<IllegalArgumentException> { requests.list(OrgJoinStatus.PENDING, null, OrgJoinRequests.MAX_PAGE + 1, t0) }
    }

    @Test
    fun pollDoesNotTakeTheAdvisoryWriteLock() {
        val c = created()
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pool = Executors.newSingleThreadExecutor()
        try {
            val holder = pool.submit {
                db.withConnection { conn ->
                    conn.autoCommit = false
                    try {
                        conn.createStatement().use { it.execute("SELECT pg_advisory_xact_lock(73918264)") }
                        locked.countDown()
                        release.await(10, TimeUnit.SECONDS)
                    } finally {
                        conn.rollback()
                        conn.autoCommit = true
                    }
                }
            }
            assertTrue(locked.await(5, TimeUnit.SECONDS), "write lock acquired on another connection")
            val view = assertNotNull(requests.poll(c.requestId, c.pollToken, t0 + 1))
            assertEquals(OrgJoinStatus.PENDING, view.status)
            release.countDown()
            holder.get(5, TimeUnit.SECONDS)
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun aDifferentKeyDoesNotLearnActiveMembershipAndARevokedKeyCannotRejoinUnderAnyId() {
        val token = enrollment.createInvite("https://hub.test", InviteScope(expiry = t0 + 60_000), t0).token
        enrol(token, "dev-member", phone, t0).getOrThrow()
        val stranger = FlashCrypto.generateEcKeyPair()
        assertIs<OrgJoinCreateOutcome.Created>(requests.create(body(deviceId = "dev-member", key = stranger, createdAtMs = t0 + 1), "ip", t0 + 2))

        // Revoke dev-member: neither the same id nor a fresh id with that revoked key may ask or enrol.
        identities.setStatus("dev-member", com.transfer.flash.server.identity.DeviceStatus.REVOKED, t0 + 5)
        assertEquals(OrgJoinCreateOutcome.Revoked, requests.create(body(deviceId = "dev-member", key = phone, createdAtMs = t0 + 10), "ip", t0 + 10))
        assertEquals(OrgJoinCreateOutcome.Revoked, requests.create(body(deviceId = "dev-fresh", key = phone, createdAtMs = t0 + 11), "ip", t0 + 11))
        val newInvite = enrollment.createInvite("https://hub.test", InviteScope(expiry = t0 + 120_000), t0 + 12).token
        assertTrue(enrol(newInvite, "dev-fresh", phone, t0 + 12).isFailure, "revoked key cannot enrol under a new deviceId")
    }

    @Test
    fun acceptChecksDepartmentInsideTheTransactionAndRejectAllClearsWaiting() {
        val c1 = created(body(deviceId = "dev-a", createdAtMs = t0 + 1), nowMs = t0 + 1)
        val c2 = created(body(deviceId = "dev-b", createdAtMs = t0 + 2), nowMs = t0 + 2)
        assertEquals(
            OrgJoinDecision.DepartmentNotFound,
            requests.accept(c1.requestId, "dept-deleted", "alice", t0 + 5) { _, _ -> false },
        )
        assertEquals(OrgJoinStatus.PENDING, requests.get(c1.requestId, t0 + 5)!!.status)
        assertEquals(2, requests.rejectAllPending("closed", "alice", t0 + 6))
        assertEquals(OrgJoinStatus.REJECTED, requests.get(c1.requestId, t0 + 6)!!.status)
        assertEquals(OrgJoinStatus.REJECTED, requests.get(c2.requestId, t0 + 6)!!.status)
        assertEquals(0, requests.rejectAllPending("closed", "alice", t0 + 7))
    }

    private fun FlashCrypto.Companion.sha256FingerprintHexOf(pair: KeyPair): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(pair.public.encoded).joinToString("") { "%02X".format(it) }
}
