package com.transfer.flash.server.calls

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * M2b-4: the call-signal bookkeeping the relay router used to keep inline (HR9). The router's own call-signal tests
 * (`CallSignalingAndIceConfigTest`) still cover forwarding end to end; these pin the extracted policy.
 */
class CallSignalPolicyTest {
    private val ttl = ActiveCallTracker.ACTIVE_CALL_TTL_MS

    @Test
    fun anInviteNeverQualifiesEvenForACallInProgress() {
        val calls = ActiveCallTracker()
        calls.onForwarded("c1", "alice", "bob", "offer", now = 1_000)
        assertFalse(calls.mayForward("c1", "alice", "bob", "invite", now = 1_001))
        assertTrue(calls.mayForward("c1", "alice", "bob", "answer", now = 1_001))
    }

    @Test
    fun onlyACallThatWasForwardedQualifies() {
        val calls = ActiveCallTracker()
        assertFalse(calls.mayForward("c1", "alice", "bob", "hangup", now = 1_000))
        assertFalse(calls.mayForward("c1", "alice", "bob", null, now = 1_000))
        calls.onForwarded("c1", "alice", "bob", "offer", now = 1_000)
        assertFalse(calls.mayForward("c2", "alice", "bob", "hangup", now = 1_001), "another call id")
        assertFalse(calls.mayForward("c1", "alice", "carol", "hangup", now = 1_001), "another device")
        assertTrue(calls.mayForward("c1", "alice", "bob", null, now = 1_001), "a signal without an action")
    }

    @Test
    fun theCallIsTheSameInBothDirections() {
        val calls = ActiveCallTracker()
        calls.onForwarded("c1", "bob", "alice", "offer", now = 1_000)
        assertTrue(calls.mayForward("c1", "alice", "bob", "answer", now = 1_001))
        assertTrue(calls.mayForward("c1", "bob", "alice", "candidate", now = 1_001))
        assertEquals(1, calls.size)
    }

    @Test
    fun hangupRejectAndBusyEndTheCall() {
        for (end in listOf("hangup", "reject", "busy")) {
            val calls = ActiveCallTracker()
            calls.onForwarded("c1", "alice", "bob", "offer", now = 1_000)
            calls.onForwarded("c1", "bob", "alice", end, now = 2_000)
            assertFalse(calls.mayForward("c1", "alice", "bob", "candidate", now = 2_001), "$end ends the call")
            assertEquals(0, calls.size, "$end removes the entry")
        }
    }

    @Test
    fun aCallLastsTwelveHoursAfterItsLastForwardedSignal() {
        val calls = ActiveCallTracker()
        calls.onForwarded("c1", "alice", "bob", "offer", now = 0)
        calls.onForwarded("c1", "bob", "alice", "answer", now = 1_000)
        assertTrue(calls.mayForward("c1", "alice", "bob", "hangup", now = 1_000 + ttl), "exactly the TTL is still live")
        assertFalse(calls.mayForward("c1", "alice", "bob", "hangup", now = 1_000 + ttl + 1), "past the TTL")
        assertEquals(0, calls.size, "the expired entry is dropped")
    }

    @Test
    fun aFullTableDropsExpiredCallsFirst() {
        val calls = ActiveCallTracker()
        val max = ActiveCallTracker.MAX_ACTIVE_CALLS
        for (i in 0 until max - 1) calls.onForwarded("old-$i", "a$i", "b$i", "offer", now = 0)
        calls.onForwarded("live", "alice", "bob", "offer", now = ttl)
        assertEquals(max, calls.size)
        calls.onForwarded("new", "carol", "dave", "offer", now = ttl + 1)
        assertEquals(2, calls.size, "every call older than the TTL went, the live and the new one stayed")
        assertTrue(calls.mayForward("live", "alice", "bob", "hangup", now = ttl + 2))
        assertTrue(calls.mayForward("new", "carol", "dave", "hangup", now = ttl + 2))
    }

    @Test
    fun aTableFullOfLiveCallsIsClearedRatherThanGrown() {
        val calls = ActiveCallTracker()
        val max = ActiveCallTracker.MAX_ACTIVE_CALLS
        for (i in 0 until max) calls.onForwarded("c$i", "a$i", "b$i", "offer", now = 1_000)
        calls.onForwarded("new", "carol", "dave", "offer", now = 1_001)
        assertEquals(1, calls.size)
        assertFalse(calls.mayForward("c0", "a0", "b0", "hangup", now = 1_002))
        assertTrue(calls.mayForward("new", "carol", "dave", "hangup", now = 1_002))
    }

    @Test
    fun theActionIsTheLowerCasedActionWordOfThePayload() {
        assertEquals("offer", CallSignalPolicy.actionOf("v=1 action=Offer sdp=abc"))
        assertEquals("hangup", CallSignalPolicy.actionOf("action=HANGUP"))
        assertNull(CallSignalPolicy.actionOf("v=1 sdp=abc"))
        assertNull(CallSignalPolicy.actionOf(""))
    }

    @Test
    fun theHubPolicyIsTheInMemoryTracker() {
        val calls = CallSignalPolicy.inMemory()
        calls.onForwarded("c1", "alice", "bob", "offer", now = 1_000)
        assertTrue(calls.mayForward("c1", "bob", "alice", "answer", now = 1_001))
        assertFalse(CallSignalPolicy.inMemory().mayForward("c1", "bob", "alice", "answer", now = 1_001), "each policy has its own table")
    }
}
