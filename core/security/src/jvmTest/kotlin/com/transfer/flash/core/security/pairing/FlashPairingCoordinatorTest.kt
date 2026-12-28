@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.security.pairing

import com.transfer.flash.core.common.model.FlashDeviceId
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.security.trust.FlashTrustStore
import com.transfer.flash.core.security.trust.VouchVerdict
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * End-to-end test of [FlashPairingCoordinator] with two instances wired directly to each other —
 * no sockets, no phone, no desktop UI.
 *
 * It exists because this coordinator is the ONE implementation shared by `:desktop:run` and the
 * interop harness (`HarnessPairingConsole`), i.e. by both things the hardware ladder uses to check
 * pairing. A defect here is a defect in both, and before this file the desktop's copy had no test at
 * all — the app's twin was covered, the desktop's was covered only by a hand-run gate.
 *
 * What it pins, in the order the ladder exercises it:
 * - both sides derive the **same** 6-digit code (L2 step c — the security check);
 * - both sides persist trust in their own store, and publish it for the UI (L2 step e);
 * - `beginPair` **before** the peer's hello arrives still completes (the `fingerprintKnown=false`
 *   case the phone hit on 2026-09-14, where the tap lands ahead of the hello);
 * - the two failure messages keep distinct causes — no session (`Couldn't reach`) versus a silent
 *   peer (`Still can't reach`) — because those strings are the human's whole diagnostic surface.
 *
 * Expiry is NOT tested here: it needs the state machine's real 30 s clock. `PairingSessionStateMachineTest`
 * owns that, and it can drive the clock.
 */
class FlashPairingCoordinatorTest {

    private class RecordingTrustStore : FlashTrustStore {

        // Vouched pins (ADR-044 V2): this fake does not exercise them.

        override fun vouchingGroups(deviceId: FlashDeviceId): Set<String> = emptySet()

        override fun applyVouch(deviceId: FlashDeviceId, fingerprintHex: String, groupId: String): VouchVerdict = VouchVerdict.INVALID

        override fun revokeVouch(deviceId: FlashDeviceId, groupId: String) = Unit

        val trusted = ConcurrentHashMap<FlashDeviceId, String>()

        override fun isTrusted(deviceId: FlashDeviceId): Boolean = trusted.containsKey(deviceId)

        override fun trustPeer(deviceId: FlashDeviceId, friendlyName: String): FlashResult<Unit> {
            trusted[deviceId] = friendlyName
            return FlashResult.Success(Unit)
        }

        override fun revokeTrust(deviceId: FlashDeviceId): FlashResult<Unit> {
            trusted.remove(deviceId)
            return FlashResult.Success(Unit)
        }

        override fun getTrustedPeers(): Map<FlashDeviceId, String> = trusted.toMap()

        /** What TLS pinned per peer. v2 pairing refuses a fingerprint that is not this key (ADR-042). */
        val pins = ConcurrentHashMap<FlashDeviceId, String>()
        val verified: MutableSet<FlashDeviceId> = ConcurrentHashMap.newKeySet()

        override fun getPin(deviceId: FlashDeviceId): String? = pins[deviceId]

        override fun savePin(deviceId: FlashDeviceId, fingerprintHex: String): FlashResult<Unit> {
            pins[deviceId] = fingerprintHex
            return FlashResult.Success(Unit)
        }

        override fun markVerified(deviceId: FlashDeviceId): FlashResult<Unit> {
            verified += deviceId
            return FlashResult.Success(Unit)
        }

        override fun isVerified(deviceId: FlashDeviceId): Boolean = deviceId in verified
    }

    /** Two coordinators, each one's `sendToPeer` delivering straight into the other's `onInbound`. */
    private class Pair(
        fpA: String = FP_A,
        fpB: String = FP_B,
        /** False: the connection was inbound, so no pin was stored; the key sits only in the observed table. */
        pinned: Boolean = true,
        /** True: both sides advertise `pr1`, so a local revoke sends the ADR-351 notice. */
        pr1: Boolean = false,
        peerNameResolverB: (String) -> String? = { null },
        verifiedNameResolverB: (String) -> String? = { null },
        rewriteAToB: (String) -> String = { it },
    ) {
        val trustA = RecordingTrustStore()
        val trustB = RecordingTrustStore()
        val messagesA = mutableListOf<String>()
        val messagesB = mutableListOf<String>()
        val revokedA = mutableListOf<String>()
        val revokedB = mutableListOf<String>()

        /** Flip to simulate "there is no live session in that direction". */
        var deliverable = true

        lateinit var a: FlashPairingCoordinator
        lateinit var b: FlashPairingCoordinator

        init {
            // Stand-in for the TLS handshake: each side pinned the other's real identity key.
            if (pinned) {
                trustA.pins[FlashDeviceId(ID_B)] = fpB
                trustB.pins[FlashDeviceId(ID_A)] = fpA
            }
            // Unconfined so the coordinators' own collectors subscribe DURING construction: a
            // MutableSharedFlow with no subscriber drops its first emission, and this test drives the
            // protocol synchronously — a dropped event would read as a protocol failure.
            val scope = CoroutineScope(Dispatchers.Unconfined)
            a = FlashPairingCoordinator(
                localFingerprintHex = fpA,
                localDeviceId = ID_A,
                localName = "Harness A",
                localModel = "desktop",
                ephemeralPublicKey = byteArrayOf(1, 2, 3),
                trustStore = trustA,
                scope = scope,
                observedPeerPin = { id -> fpB.takeIf { !pinned && id == ID_B } },
                peerFeatures = { if (pr1) setOf(PairingWireCodec.FEATURE_PAIR_REVOKE) else emptySet() },
                onPeerRevoked = { revokedA += it },
                sendToPeer = { _, text ->
                    if (deliverable) {
                        b.onInbound(ID_A, rewriteAToB(text))
                        true
                    } else {
                        false
                    }
                },
            )
            b = FlashPairingCoordinator(
                localFingerprintHex = fpB,
                localDeviceId = ID_B,
                localName = "Harness B",
                localModel = "phone",
                ephemeralPublicKey = byteArrayOf(4, 5, 6),
                trustStore = trustB,
                scope = scope,
                observedPeerPin = { id -> fpA.takeIf { !pinned && id == ID_A } },
                peerFeatures = { if (pr1) setOf(PairingWireCodec.FEATURE_PAIR_REVOKE) else emptySet() },
                onPeerRevoked = { revokedB += it },
                peerNameResolver = peerNameResolverB,
                verifiedNameResolver = verifiedNameResolverB,
                sendToPeer = { _, text ->
                    a.onInbound(ID_B, text)
                    true
                },
            )
            scope.launch { a.messages.collect { messagesA += it } }
            scope.launch { b.messages.collect { messagesB += it } }
        }
    }

    @Test
    fun aRevokeNoticeRemovesThePeerOnTheOtherSide() = runBlocking {
        val pair = Pair(pr1 = true)
        pair.trustB.trustPeer(FlashDeviceId(ID_A), "Harness A")

        pair.a.revoke(ID_B)

        waitUntil("B must receive the revoke notice") { pair.revokedB.contains(ID_A) }
        assertFalse(
            pair.trustB.isTrusted(FlashDeviceId(ID_A)),
            "the revoked peer must lose its pairing on its own side",
        )
        assertTrue(
            pair.messagesB.any { it.contains("no longer trusts you") },
            "B must be told; messages=${pair.messagesB}",
        )
    }

    @Test
    fun bothSidesDeriveTheSameCode_andEachPersistsTrustInItsOwnStore() = runBlocking {
        val pair = Pair()
        // Both hosts send their hello on the session-up edge; that is what teaches each side the
        // other's fingerprint, and without it neither can derive a code.
        pair.a.onSessionUp(ID_B)
        pair.b.onSessionUp(ID_A)

        pair.a.beginPair(ID_B, "Harness B")
        waitUntil("B must see the request") {
            pair.b.pairing.value?.phase == PairingPhase.RequestReceived
        }

        val codeB = assertNotNull(pair.b.pairing.value, "responder must display a code").numericCode
        val codeA = assertNotNull(pair.a.pairing.value, "initiator must display a code").numericCode
        assertEquals(codeA, codeB, "THE security check: both screens must show the same 6 digits")
        assertEquals(6, codeB.length, "the code is always 6 digits (`NumericComparisonCode.derive`)")

        // SEC-D03-01: the initiator is asked to confirm the code too; one device's Accept alone pairs nobody.
        assertEquals(PairingPhase.AwaitingLocalDecision, pair.a.pairing.value?.phase, "the initiator must be asked to accept as well")
        pair.b.acceptLocal()
        delay(500)
        assertTrue(pair.trustA.trusted.isEmpty() && pair.trustB.trusted.isEmpty(), "responder-only acceptance must not pair")
        pair.a.acceptLocal()

        waitUntil("both sides must trust each other") {
            pair.trustA.trusted.containsKey(FlashDeviceId(ID_B)) &&
                pair.trustB.trusted.containsKey(FlashDeviceId(ID_A))
        }
        // The published list is what the desktop's Nearby row reads; it must have moved too, or the
        // row keeps showing "Pair" after a successful pairing (the bug the flow exists to fix).
        assertTrue(pair.a.trustedPeers.value.any { it.id == ID_B }, "A must publish the new trusted peer")
        assertTrue(pair.b.trustedPeers.value.any { it.id == ID_A }, "B must publish the new trusted peer")
        // ADR-042: a v2 pairing is recorded as verified on both sides and published as such.
        assertTrue(FlashDeviceId(ID_B) in pair.trustA.verified && FlashDeviceId(ID_A) in pair.trustB.verified)
        assertTrue(pair.a.trustedPeers.value.single { it.id == ID_B }.verified)
    }

    @Test
    fun aPairingOverAnUnpinnedInboundConnection_pinsTheKeyTheCodeCovered() = runBlocking {
        // SEC-D02-02: an inbound first contact is no longer pinned by TLS; finishing the pairing must pin it, or the
        // paired device has no pin and a group that needs its verified key cannot be created.
        val pair = Pair(pinned = false)
        pair.a.onSessionUp(ID_B)
        pair.b.onSessionUp(ID_A)
        pair.a.beginPair(ID_B, "Harness B")
        waitUntil("B must see the request") { pair.b.pairing.value?.phase == PairingPhase.RequestReceived }
        pair.b.acceptLocal()
        waitUntil("A must be asked to accept too") { pair.a.pairing.value?.phase == PairingPhase.AwaitingLocalDecision }
        pair.a.acceptLocal()
        waitUntil("both sides must trust each other") {
            pair.trustA.trusted.containsKey(FlashDeviceId(ID_B)) && pair.trustB.trusted.containsKey(FlashDeviceId(ID_A))
        }
        assertEquals(FP_B, pair.trustA.pins[FlashDeviceId(ID_B)])
        assertEquals(FP_A, pair.trustB.pins[FlashDeviceId(ID_A)])
    }

    @Test
    fun aHostThatOnlyHoldsTheFlashPairingInterface_canCompleteAPairing() = runBlocking {
        // The library's embedding surface (`FlashEngine.pairing`, Flash Watch): a host sees only FlashPairing and
        // never feeds frames in. Pins that begin / code / accept / trusted-peers is the whole flow.
        val pair = Pair()
        val initiator: FlashPairing = pair.a
        val responder: FlashPairing = pair.b
        pair.a.onSessionUp(ID_B)
        pair.b.onSessionUp(ID_A)

        initiator.beginPair(ID_B, "Harness B")
        waitUntil("the responder sees the request") { responder.pairing.value?.phase == PairingPhase.RequestReceived }
        assertEquals(initiator.pairing.value?.numericCode, responder.pairing.value?.numericCode)

        responder.acceptLocal()
        initiator.acceptLocal()
        waitUntil("both publish the other as trusted") {
            initiator.trustedPeers.value.any { it.id == ID_B } && responder.trustedPeers.value.any { it.id == ID_A }
        }

        initiator.revoke(ID_B)
        assertTrue(initiator.trustedPeers.value.none { it.id == ID_B }, "revoke removes the peer from the published list")
    }

    @Test
    fun aRenamedDevice_asksToPairUnderItsNewName() = runBlocking {
        // Chat/group sync audit, step 5: the coordinator captured its name at construction, so a renamed
        // desktop kept introducing itself under the old one in every pairing request.
        val pair = Pair()
        pair.a.onSessionUp(ID_B)
        pair.b.onSessionUp(ID_A)

        pair.a.updateLocalName("  Ada Desktop ")
        pair.a.beginPair(ID_B, "Harness B")

        waitUntil("B must see the request") {
            pair.b.pairing.value?.phase == PairingPhase.RequestReceived
        }
        assertEquals("Ada Desktop", pair.b.pairing.value?.peerName, "the request names the renamed device, trimmed")
    }

    @Test
    fun aRenameDuringAPairingDoesNotDisturbIt() = runBlocking {
        val pair = Pair()
        pair.a.onSessionUp(ID_B)
        pair.b.onSessionUp(ID_A)
        pair.a.beginPair(ID_B, "Harness B")
        waitUntil("B must see the request") { pair.b.pairing.value?.phase == PairingPhase.RequestReceived }
        val codeBefore = pair.b.pairing.value?.numericCode

        pair.a.updateLocalName("Ada Desktop")

        assertEquals(PairingPhase.RequestReceived, pair.b.pairing.value?.phase, "the request on screen survives the rename")
        assertEquals(codeBefore, pair.b.pairing.value?.numericCode)
        assertEquals("Harness A", pair.b.pairing.value?.peerName, "and it keeps the name it started with")
    }

    @Test
    fun aPeerAdvertisingOnlyV1_isRefusedWithAnUpdateMessage() = runBlocking {
        // Owner decision 2026-09-23: no new pairing with a v1 peer, whose code could be forced.
        val pair = Pair()
        // A 2.0.0-beta hello: no `v` field.
        pair.a.onInbound(ID_B, "FLASH_PAIR t=hello fp=$FP_B")

        pair.a.beginPair(ID_B, "Old Phone")

        waitUntil("A must tell the user to update the other device") {
            pair.messagesA.any { it.contains("older Flash") }
        }
        assertTrue(pair.b.pairing.value == null, "no request may reach the v1 peer")
    }

    @Test
    fun aClaimedFingerprintThatIsNotTheTlsPin_neverShowsACode() = runBlocking {
        // B's TLS handshake pinned a DIFFERENT key for A than the one A's pairing frames claim, which is
        // what a man-in-the-middle relaying the real fingerprints looks like.
        val pair = Pair()
        pair.trustB.pins[FlashDeviceId(ID_A)] = "ffff000011112222"
        pair.a.onSessionUp(ID_B)
        pair.b.onSessionUp(ID_A)

        pair.a.beginPair(ID_B, "Harness B")
        delay(FINGERPRINT_POLL_WINDOW_MS)

        assertTrue(pair.b.pairing.value?.numericCode.isNullOrEmpty(), "no code for an unauthenticated claimant")
        assertTrue(pair.trustB.trusted.isEmpty(), "and no trust")
    }

    @Test
    fun beginPair_beforeThePeersHelloArrives_stillCompletes() = runBlocking {
        // The exact shape the phone hits: the user taps Pair while the peer's hello is still in
        // flight, so there is no fingerprint yet. `beginPair` must record the intent, prompt the peer
        // for its hello, and pick the fingerprint up when it lands — not fail.
        val pair = Pair()
        pair.a.beginPair(ID_B, "Harness B")
        waitUntil("A must report that it is trying") { pair.messagesA.isNotEmpty() }

        // The peer's session comes up mid-poll (the poll runs every 100 ms for up to 3 s).
        delay(FINGERPRINT_POLL_WINDOW_MS)
        pair.b.onSessionUp(ID_A)

        waitUntil("the request must still go out") {
            pair.b.pairing.value?.phase == PairingPhase.RequestReceived
        }
        pair.b.acceptLocal()
        pair.a.acceptLocal()
        waitUntil("pairing must complete") { pair.trustA.trusted.containsKey(FlashDeviceId(ID_B)) }
    }

    @Test
    fun beginPair_withNoSession_reportsCouldntReach_thenTheTimeoutWording() = runBlocking {
        val pair = Pair()
        pair.deliverable = false
        val retries = mutableListOf<String>()

        pair.a.beginPair(ID_B, "Harness B") { retries += it }

        // No session at all is the `delivered == false` branch, reported before any waiting happens.
        waitUntil("must report the unreachable peer") {
            pair.messagesA.any { it.startsWith("Couldn't reach") }
        }
        // With nothing delivered there is no fingerprint coming, so the retry callback still fires —
        // with the OTHER wording. Two strings, two causes; the runbook's decoder depends on that.
        waitUntil("must report the silent peer", timeoutMs = RETRY_WAIT_MS) { retries.isNotEmpty() }
        assertTrue(
            retries.single().startsWith("Still can't reach"),
            "expected the timeout wording, got: ${retries.single()}",
        )
    }

    @Test
    fun theCodeIsBoundToTheTwoIdentities_notAConstant() = runBlocking {
        // Guards against the test above passing for a trivial reason. If `derive` were broken into a
        // constant (or the coordinator displayed a fixed string), two devices would "agree" and the
        // security check would be theatre: the whole point is that a DIFFERENT peer yields a
        // DIFFERENT code, so a man in the middle cannot show the same six digits.
        val codeOne = codeFor(Pair())
        val codeOther = codeFor(Pair(fpA = "1111222233334444", fpB = "5555666677778888"))

        assertTrue(codeOne != codeOther, "different identities must not produce the same code")
        assertTrue(codeOne.all { it.isDigit() }, "the displayed code must be digits only: $codeOne")
    }

    @Test
    fun failedPairing_exposesPeerDeviceId_staysVisible_andRetrySucceeds() = runBlocking {
        val pair = Pair()
        pair.a.onSessionUp(ID_B)
        pair.b.onSessionUp(ID_A)
        // Force a pin mismatch on A so pairing transitions to Failed.
        pair.trustA.pins[FlashDeviceId(ID_B)] = "ffff000011112222"

        pair.a.beginPair(ID_B, "Harness B")
        waitUntil("A must fail on pin mismatch") {
            pair.a.pairing.value?.phase == PairingPhase.Failed
        }
        assertEquals(ID_B, pair.a.pairing.value?.peerDeviceId)

        // Must stay visible past the old 2.5s terminal linger until user dismisses or retries.
        delay(2_700L)
        assertEquals(PairingPhase.Failed, pair.a.pairing.value?.phase)

        // Fix the pin and retry: must complete cleanly.
        pair.trustA.pins[FlashDeviceId(ID_B)] = FP_B
        pair.b.declineLocal()
        pair.a.declineLocal()
        waitUntil("both sides reset to idle") {
            pair.a.pairing.value == null && pair.b.pairing.value == null
        }

        pair.a.beginPair(ID_B, "Harness B")
        waitUntil("B must see retried request") {
            pair.b.pairing.value?.phase == PairingPhase.RequestReceived
        }
        assertEquals(ID_A, pair.b.pairing.value?.peerDeviceId)
        pair.b.acceptLocal()
        pair.a.acceptLocal()
        waitUntil("retry pairing must complete") {
            pair.trustA.trusted.containsKey(FlashDeviceId(ID_B))
        }
    }

    @Test
    fun newPairingStartedDuringPairedLinger_isNotWipedByOldLingerJob() = runBlocking {
        val pair = Pair()
        pair.a.onSessionUp(ID_B)
        pair.b.onSessionUp(ID_A)

        pair.a.beginPair(ID_B, "Harness B")
        waitUntil("B sees request") { pair.b.pairing.value?.phase == PairingPhase.RequestReceived }
        pair.b.acceptLocal()
        pair.a.acceptLocal()
        waitUntil("both sides enter Confirmed linger") {
            pair.a.pairing.value?.phase == PairingPhase.Confirmed &&
                pair.b.pairing.value?.phase == PairingPhase.Confirmed
        }

        // Start a fresh pairing immediately while the 1.8s PAIRED_LINGER_MS timer is active on both sides.
        pair.a.beginPair(ID_B, "Harness B")
        waitUntil("retried pairing is active on both sides") {
            pair.a.pairing.value?.phase == PairingPhase.AwaitingLocalDecision &&
                pair.b.pairing.value?.phase == PairingPhase.RequestReceived
        }

        // Wait past the first pairing's 1.8s PAIRED_LINGER_MS; the new pairing must NOT be wiped.
        delay(2_100L)
        assertEquals(PairingPhase.AwaitingLocalDecision, pair.a.pairing.value?.phase)
        assertEquals(PairingPhase.RequestReceived, pair.b.pairing.value?.phase)
    }

    @Test
    fun inboundPairingRequestName_isCleanedViaHubNamesBeforeDisplayAndStorage() = runBlocking {
        val pair = Pair(
            rewriteAToB = { line ->
                val decoded = PairingWireCodec.decode(line)
                if (decoded is PairingWireCodec.Inbound.Frame && decoded.frame is FlashPairingFrame.PairRequest) {
                    val overlongDirty = "  \u202EAlice\u009B\u200B   e\u0301  " + "x".repeat(200)
                    PairingWireCodec.encode(decoded.frame.copy(senderName = overlongDirty))
                } else {
                    line
                }
            },
        )
        pair.a.onSessionUp(ID_B)
        pair.b.onSessionUp(ID_A)

        pair.a.beginPair(ID_B, "Harness B")
        waitUntil("B must see cleaned request name") {
            pair.b.pairing.value?.phase == PairingPhase.RequestReceived
        }
        val expected = "Alice é " + "x".repeat(HubContract.MAX_NAME_LENGTH - "Alice é ".length)
        assertEquals(expected, pair.b.pairing.value?.peerName)

        pair.b.acceptLocal()
        pair.a.acceptLocal()
        waitUntil("both sides trust each other") {
            pair.trustB.trusted.containsKey(FlashDeviceId(ID_A)) &&
                pair.b.trustedPeers.value.any { it.id == ID_A } &&
                pair.messagesB.any { it.startsWith("Paired with ") }
        }
        assertEquals(expected, pair.trustB.trusted[FlashDeviceId(ID_A)])
        assertEquals(expected, pair.b.trustedPeers.value.single { it.id == ID_A }.name)
        assertTrue(pair.messagesB.any { it == "Paired with $expected." })
    }

    @Test
    fun inboundGarbagePairingRequestName_keepsExistingTrustedName() = runBlocking {
        val pair = Pair(
            rewriteAToB = { line ->
                val decoded = PairingWireCodec.decode(line)
                if (decoded is PairingWireCodec.Inbound.Frame && decoded.frame is FlashPairingFrame.PairRequest) {
                    PairingWireCodec.encode(
                        decoded.frame.copy(senderName = "\u0085\u009B\u202E\u200B\uFEFF   "),
                    )
                } else {
                    line
                }
            },
        )
        pair.trustB.trustPeer(FlashDeviceId(ID_A), "Existing Alice")
        pair.a.onSessionUp(ID_B)
        pair.b.onSessionUp(ID_A)

        pair.a.beginPair(ID_B, "Harness B")
        waitUntil("B must see existing stored name") {
            pair.b.pairing.value?.phase == PairingPhase.RequestReceived
        }
        assertEquals("Existing Alice", pair.b.pairing.value?.peerName)

        pair.b.acceptLocal()
        pair.a.acceptLocal()
        waitUntil("pairing completes") {
            pair.b.pairing.value?.phase == PairingPhase.Confirmed &&
                pair.b.trustedPeers.value.any { it.id == ID_A } &&
                pair.messagesB.any { it.startsWith("Paired with ") }
        }
        assertEquals("Existing Alice", pair.trustB.trusted[FlashDeviceId(ID_A)])
        assertEquals("Existing Alice", pair.b.trustedPeers.value.single { it.id == ID_A }.name)
    }

    @Test
    fun inboundGarbagePairingRequestName_forUnknownPeer_fallsBackToShortId() = runBlocking {
        val pair = Pair(
            rewriteAToB = { line ->
                val decoded = PairingWireCodec.decode(line)
                if (decoded is PairingWireCodec.Inbound.Frame && decoded.frame is FlashPairingFrame.PairRequest) {
                    PairingWireCodec.encode(
                        decoded.frame.copy(senderName = "\u0085\u009B\u202E\u200B\uFEFF   "),
                    )
                } else {
                    line
                }
            },
        )
        pair.a.onSessionUp(ID_B)
        pair.b.onSessionUp(ID_A)

        pair.a.beginPair(ID_B, "Harness B")
        waitUntil("B must see short id fallback") {
            pair.b.pairing.value?.phase == PairingPhase.RequestReceived
        }
        val expectedFallback = ID_A.take(8)
        assertEquals(expectedFallback, pair.b.pairing.value?.peerName)

        pair.b.acceptLocal()
        pair.a.acceptLocal()
        waitUntil("pairing completes") {
            pair.trustB.trusted.containsKey(FlashDeviceId(ID_A)) &&
                pair.b.trustedPeers.value.any { it.id == ID_A }
        }
        assertEquals(expectedFallback, pair.trustB.trusted[FlashDeviceId(ID_A)])
    }

    @Test
    fun updateLocalName_cleansDirtyName_andIgnoresControlOnlyInput() = runBlocking {
        val pair = Pair()
        pair.a.onSessionUp(ID_B)
        pair.b.onSessionUp(ID_A)

        pair.a.updateLocalName("  \u202EAda\u0007\u200B  Desktop  ")
        pair.a.updateLocalName("\u0000\u0007\u202E\u200B   ")
        pair.a.beginPair(ID_B, "Harness B")

        waitUntil("B sees cleaned name, not overwritten by garbage") {
            pair.b.pairing.value?.phase == PairingPhase.RequestReceived
        }
        assertEquals("Ada Desktop", pair.b.pairing.value?.peerName)
    }

    @Test
    fun pairVerifiedColleague_cleansName_andKeepsExistingOnGarbage() {
        val pair = Pair()
        assertTrue(pair.a.pairVerifiedColleague(ID_B, "  \u202EBob\u0007   Corp  "))
        assertEquals("Bob Corp", pair.trustA.trusted[FlashDeviceId(ID_B)])

        assertTrue(pair.a.pairVerifiedColleague(ID_B, "\u0000\u0007\u202E\u200B   "))
        assertEquals("Bob Corp", pair.trustA.trusted[FlashDeviceId(ID_B)])
    }

    // SCH-11 (review 2026-12-17): for a known peer the prompt shows the verified name, not the one the device sends.
    @Test
    fun aKnownPeerIsNamedByTheDirectoryAndTrustStoreNotByItsOwnClaim() = runBlocking {
        val pair = Pair(verifiedNameResolverB = { id -> if (id == ID_A) "Alice Hub Corp" else null })
        pair.trustB.trustPeer(FlashDeviceId(ID_A), "Existing Alice")
        pair.a.onSessionUp(ID_B)
        pair.b.onSessionUp(ID_A)
        pair.a.updateLocalName("Your Bank")
        pair.a.beginPair(ID_B, "Harness B")

        waitUntil("B must see the request") { pair.b.pairing.value?.phase == PairingPhase.RequestReceived }
        assertEquals("Alice Hub Corp", pair.b.pairing.value?.peerName)
    }

    @Test
    fun anUnknownPeerIsNamedByItsRequestNotByAnOlderLiveName() = runBlocking {
        val pair = Pair(peerNameResolverB = { id -> if (id == ID_A) "Name Before Rename" else null })
        pair.a.onSessionUp(ID_B)
        pair.b.onSessionUp(ID_A)
        pair.a.updateLocalName("Ada Desktop")
        pair.a.beginPair(ID_B, "Harness B")

        waitUntil("B must see the request") { pair.b.pairing.value?.phase == PairingPhase.RequestReceived }
        assertEquals("Ada Desktop", pair.b.pairing.value?.peerName)
    }

    @Test
    fun revokeNotice_usesPeerNameResolverWhenProvided() = runBlocking {
        val pair = Pair(
            pr1 = true,
            peerNameResolverB = { id -> if (id == ID_A) "Alice Hub Corp" else null },
        )
        pair.trustB.trustPeer(FlashDeviceId(ID_A), "Stale Local Name")

        pair.a.revoke(ID_B)

        waitUntil("B must receive revoke notice") { pair.revokedB.contains(ID_A) }
        assertTrue(
            pair.messagesB.any { it == "Alice Hub Corp no longer trusts you. Pair again to reconnect." },
            "expected resolved name in revoke notice; messages=${pair.messagesB}",
        )
    }

    /** Drives a pair to the point where the responder displays its code, and returns it. */
    private suspend fun codeFor(pair: Pair): String {
        pair.a.onSessionUp(ID_B)
        pair.b.onSessionUp(ID_A)
        pair.a.beginPair(ID_B, "Harness B")
        waitUntil("responder must display a code") {
            pair.b.pairing.value?.numericCode?.isNotEmpty() == true
        }
        return assertNotNull(pair.b.pairing.value).numericCode
    }

    private suspend fun waitUntil(
        what: String,
        timeoutMs: Long = 5_000L,
        condition: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            delay(20)
        }
        throw AssertionError("timed out waiting: $what")
    }

    private companion object {
        const val ID_A = "aaaaaaaa-0000-0000-0000-000000000001"
        const val ID_B = "bbbbbbbb-0000-0000-0000-000000000002"
        const val FP_A = "a1b2c3d4e5f60718"
        const val FP_B = "0f1e2d3c4b5a6978"

        /** Comfortably inside the coordinator's 3 s fingerprint poll window, and past one tick. */
        const val FINGERPRINT_POLL_WINDOW_MS = 200L

        /** The retry callback fires only after that 3 s window closes. */
        const val RETRY_WAIT_MS = 6_000L
    }
}
