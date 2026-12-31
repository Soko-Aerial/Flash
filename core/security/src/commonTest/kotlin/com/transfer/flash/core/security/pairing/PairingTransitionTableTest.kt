package com.transfer.flash.core.security.pairing

import com.transfer.flash.core.security.pairing.PairingPhase.AwaitingLocalDecision
import com.transfer.flash.core.security.pairing.PairingPhase.AwaitingPeerConfirmation
import com.transfer.flash.core.security.pairing.PairingPhase.AwaitingPeerNonce
import com.transfer.flash.core.security.pairing.PairingPhase.AwaitingPeerReveal
import com.transfer.flash.core.security.pairing.PairingPhase.Confirmed
import com.transfer.flash.core.security.pairing.PairingPhase.DeclinedByPeer
import com.transfer.flash.core.security.pairing.PairingPhase.Expired
import com.transfer.flash.core.security.pairing.PairingPhase.Failed
import com.transfer.flash.core.security.pairing.PairingPhase.Idle
import com.transfer.flash.core.security.pairing.PairingPhase.RequestReceived
import com.transfer.flash.core.security.pairing.PairingSessionEvent as E
import com.transfer.flash.core.security.pairing.PairingSessionStateMachine as M
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Pairing: every step of both sides with every event, the wrong and late ones included. A pair that is not in [moves] must leave
 * the session exactly as it was. Above all, [Confirmed] has only two ways in, and both need this person's own "Accept" first.
 */
class PairingTransitionTableTest {

    private val localFp = "aaaa1111".repeat(8)
    private val peerFp = "bbbb2222".repeat(8)
    private val otherFp = "cccc3333".repeat(8)
    private val localKey = byteArrayOf(4, 5, 6)
    private val peerKey = byteArrayOf(1, 2, 3)
    private val initiatorNonce = ByteArray(PairingV2.NONCE_BYTES) { 1 }
    private val responderNonce = ByteArray(PairingV2.NONCE_BYTES) { 2 }
    private val start = 1_000_000L

    private fun reduce(state: PairingSessionState, vararg events: E): PairingSessionState =
        events.fold(state) { s, e -> M.reduce(s, e, PairingTimeouts(requestExpiryMs = 30_000, decisionWindowMs = 15_000), localFp) }

    private val begin = E.BeginRequested("r", "peer", null, peerFp, start, localKey, initiatorNonce)
    private val nonce = E.PeerNonce("r", peerFp, peerKey, responderNonce, pinnedPeerFingerprintHex = peerFp)
    private val request = E.RequestReceived(
        "r", "peer", "Pixel 9", peerFp, peerKey, start, PairingV2.PROTOCOL_VERSION,
        PairingV2.commitHex(peerFp, peerKey, initiatorNonce), peerFp, localKey, responderNonce,
    )
    private val reveal = E.PeerReveal("r", initiatorNonce)
    private val accepted = E.PeerAccepted("r")

    private val asked = reduce(PairingSessionState.IDLE, begin)
    private val deciding = reduce(asked, nonce)
    private val prompted = reduce(PairingSessionState.IDLE, request)
    private val shown = reduce(prompted, reveal)
    private val responderWaits = reduce(shown, E.LocalAccept)
    private val rightHash = NumericComparisonCode.confirmationHashHex(shown.code6!!)

    private val states: Map<String, PairingSessionState> = linkedMapOf(
        "idle" to PairingSessionState.IDLE,
        "I asked" to asked,
        "I decide" to deciding,
        "I decide, peer accepted" to reduce(deciding, accepted),
        "I accepted" to reduce(deciding, E.LocalAccept),
        "both accepted" to reduce(deciding, E.LocalAccept, accepted),
        "R was asked" to prompted,
        "R has the code" to shown,
        "R decides" to reduce(shown, E.PromptShown(start)),
        "R accepted" to responderWaits,
        "confirmed" to reduce(responderWaits, E.PeerConfirmed(rightHash)),
        "declined" to reduce(deciding, E.PeerDeclined),
        "expired" to reduce(shown, E.Tick(start + 30_000)),
        "failed" to reduce(shown, E.ProtocolError("x")),
    )

    private val events: Map<String, E> = linkedMapOf(
        "begin" to begin,
        "request" to request,
        "request of an old version" to request.copy(protocolVersion = 1),
        "request with another key than the connection" to request.copy(pinnedPeerFingerprintHex = otherFp),
        "nonce" to nonce,
        "nonce of another request" to nonce.copy(requestId = "old"),
        "nonce with another key than the connection" to nonce.copy(pinnedPeerFingerprintHex = otherFp),
        "reveal" to reveal,
        "reveal of another request" to reveal.copy(requestId = "old"),
        "reveal that does not fit" to reveal.copy(nonce = responderNonce),
        "prompt shown" to E.PromptShown(start),
        "accept" to E.LocalAccept,
        "decline" to E.LocalDecline,
        "peer accepted" to accepted,
        "peer accepted another request" to E.PeerAccepted("old"),
        "peer declined" to E.PeerDeclined,
        "right code" to E.PeerConfirmed(rightHash),
        "wrong code" to E.PeerConfirmed("deadbeef"),
        "paired" to E.Paired(peerFp, peerKey),
        "paired with another identity" to E.Paired(otherFp, peerKey),
        "paired with another key" to E.Paired(peerFp, localKey),
        "tick in time" to E.Tick(start + 14_999),
        "tick after the decision window" to E.Tick(start + 15_000),
        "tick just before the end" to E.Tick(start + 29_999),
        "tick at the end" to E.Tick(start + 30_000),
        "error" to E.ProtocolError("broken"),
    )

    private data class To(val phase: PairingPhase, val reason: String? = null)

    private val moves: Map<Pair<String, String>, To> = buildMap {
        put("idle" to "begin", To(AwaitingPeerNonce))
        put("idle" to "request", To(AwaitingPeerReveal))
        put("idle" to "request of an old version", To(Failed, M.REASON_UPDATE_REQUIRED))
        put("idle" to "request with another key than the connection", To(Failed, M.REASON_IDENTITY_MISMATCH))

        put("I asked" to "nonce", To(AwaitingLocalDecision))
        put("I asked" to "nonce with another key than the connection", To(Failed, M.REASON_IDENTITY_MISMATCH))
        put("R was asked" to "reveal", To(RequestReceived))
        put("R was asked" to "reveal that does not fit", To(Failed, M.REASON_COMMIT_MISMATCH))
        put("R has the code" to "prompt shown", To(AwaitingLocalDecision))

        for (s in listOf("I decide", "I decide, peer accepted", "R has the code", "R decides")) put(s to "accept", To(AwaitingPeerConfirmation))
        for (s in listOf("I decide", "I accepted")) put(s to "peer accepted", To(states.getValue(s).phase))
        for (s in listOf("I asked", "I decide", "I decide, peer accepted", "I accepted", "both accepted")) put(s to "peer declined", To(DeclinedByPeer))

        put("both accepted" to "paired", To(Confirmed))
        put("both accepted" to "paired with another identity", To(Failed, M.REASON_PAIRED_MISMATCH))
        put("both accepted" to "paired with another key", To(Failed, M.REASON_PAIRED_MISMATCH))
        put("R accepted" to "right code", To(Confirmed))
        put("R accepted" to "wrong code", To(Failed, M.REASON_CODE_HASH_MISMATCH))

        for (s in active) {
            put(s to "decline", To(Idle))
            put(s to "tick at the end", To(Expired))
            put(s to "error", To(Failed, "broken"))
        }
        put("R decides" to "tick after the decision window", To(Expired))
        put("R decides" to "tick just before the end", To(Expired))
    }

    private val active get() = states.keys - setOf("idle", "confirmed", "declined", "expired", "failed")

    @Test
    fun everyStepAnswersEveryEventAsWrittenHere() {
        for ((stateName, state) in states) for ((eventName, event) in events) {
            val after = reduce(state, event)
            val expected = moves[stateName to eventName]
            if (expected == null) {
                assertEquals(state, after, "$stateName + $eventName changes nothing")
            } else {
                assertEquals(expected, To(after.phase, after.failureReason), "$stateName + $eventName")
            }
        }
        assertEquals(emptySet(), moves.keys.filterNot { (s, e) -> s in states && e in events }.toSet(), "every line of the table was used")
    }

    @Test
    fun aPairingIsConfirmedOnlyAfterThisPersonAccepted() {
        val into = states.flatMap { (s, state) -> events.filter { (_, e) -> state.phase != Confirmed && reduce(state, e).phase == Confirmed }.map { s to it.key } }
        assertEquals(listOf("both accepted" to "paired", "R accepted" to "right code"), into)
    }

    @Test
    fun decliningLeavesNothingOfTheOldSessionBehind() {
        for (s in active) assertEquals(PairingSessionState.IDLE, reduce(states.getValue(s), E.LocalDecline), s)
    }

    @Test
    fun aPeerThatAcceptsFirstIsRemembered() {
        for (s in listOf("I decide", "I accepted")) assertEquals(states.getValue(s).copy(peerAccepted = true), reduce(states.getValue(s), accepted), s)
    }
}
