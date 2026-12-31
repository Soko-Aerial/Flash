package com.transfer.flash.core.security.group

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * Both sides of the proof that two devices know the same group key: every state with every call (test plan, stage 6).
 * A call that does not belong to the state is refused and leaves the state as it was. A proof that failed or was
 * verified stays so.
 */
class GroupProofTransitionTableTest {
    private val group = "group-1"
    private val epoch = 3L
    private val key = ByteArray(32) { 7 }
    private val fpI = ByteArray(32) { 1 }
    private val fpR = ByteArray(32) { 2 }
    private val nonceI = ByteArray(16) { 3 }
    private val nonceR = ByteArray(16) { 4 }

    private fun initiator() = GroupProofInitiator(group, epoch, key, fpI, fpR) { nonceI.copyOf() }
    private fun responder() = GroupProofResponder(group, epoch, key, fpR, fpI) { nonceR.copyOf() }

    private val hello = initiator().createHello()
    private val challenge = responder().receiveHello(hello)
    private val proof = initiator().also { it.createHello() }.receiveChallenge(challenge)
    private val wrongChallenge = GroupProofChallenge(group, epoch, nonceR, ByteArray(32))
    private val wrongProof = GroupProofMac(group, epoch, ByteArray(32))
    private val otherHello = GroupProofHello("group-2", epoch, nonceI)

    /** What a call came to: the answer it gave, or how it was refused. */
    private fun outcome(call: () -> Any): String = try {
        when (val answer = call()) {
            is Boolean -> answer.toString()
            else -> "answers"
        }
    } catch (_: IllegalStateException) {
        "refused"
    } catch (_: GroupProofException) {
        "fails"
    }

    @Test
    fun theSideThatStartsAnswersEveryCallAsWrittenHere() {
        val reach = mapOf<GroupProofInitiator.State, () -> GroupProofInitiator>(
            GroupProofInitiator.State.INITIAL to { initiator() },
            GroupProofInitiator.State.WAITING_CHALLENGE to { initiator().also { it.createHello() } },
            GroupProofInitiator.State.VERIFIED to { initiator().also { it.createHello(); it.receiveChallenge(challenge) } },
            GroupProofInitiator.State.FAILED to {
                initiator().also { side -> side.createHello(); outcome { side.receiveChallenge(wrongChallenge) } }
            },
        )
        assertEquals(GroupProofInitiator.State.entries.toSet(), reach.keys, "a state is missing from the table")
        val calls = mapOf<String, (GroupProofInitiator) -> Any>(
            "start" to { it.createHello() },
            "right challenge" to { it.receiveChallenge(challenge) },
            "wrong challenge" to { it.receiveChallenge(wrongChallenge) },
        )
        val belongs = mapOf(
            (GroupProofInitiator.State.INITIAL to "start") to ("answers" to GroupProofInitiator.State.WAITING_CHALLENGE),
            (GroupProofInitiator.State.WAITING_CHALLENGE to "right challenge") to ("answers" to GroupProofInitiator.State.VERIFIED),
            (GroupProofInitiator.State.WAITING_CHALLENGE to "wrong challenge") to ("fails" to GroupProofInitiator.State.FAILED),
        )
        for ((state, make) in reach) for ((name, call) in calls) {
            val side = make()
            assertEquals(state, side.state, "could not reach $state")
            val said = outcome { call(side) }
            assertEquals(belongs[state to name] ?: ("refused" to state), said to side.state, "$state + $name")
        }
    }

    @Test
    fun theSideThatAnswersDoesSoAsWrittenHere() {
        val reach = mapOf<GroupProofResponder.State, () -> GroupProofResponder>(
            GroupProofResponder.State.WAITING_HELLO to { responder() },
            GroupProofResponder.State.WAITING_PROOF to { responder().also { it.receiveHello(hello) } },
            GroupProofResponder.State.VERIFIED to { responder().also { it.receiveHello(hello); it.receiveProof(proof) } },
            GroupProofResponder.State.FAILED to { responder().also { it.receiveHello(hello); it.receiveProof(wrongProof) } },
        )
        assertEquals(GroupProofResponder.State.entries.toSet(), reach.keys, "a state is missing from the table")
        val calls = mapOf<String, (GroupProofResponder) -> Any>(
            "greeting" to { it.receiveHello(hello) },
            "greeting for another group" to { it.receiveHello(otherHello) },
            "right proof" to { it.receiveProof(proof) },
            "wrong proof" to { it.receiveProof(wrongProof) },
        )
        val belongs = mapOf(
            (GroupProofResponder.State.WAITING_HELLO to "greeting") to ("answers" to GroupProofResponder.State.WAITING_PROOF),
            (GroupProofResponder.State.WAITING_HELLO to "greeting for another group") to ("fails" to GroupProofResponder.State.FAILED),
            (GroupProofResponder.State.WAITING_PROOF to "right proof") to ("true" to GroupProofResponder.State.VERIFIED),
            (GroupProofResponder.State.WAITING_PROOF to "wrong proof") to ("false" to GroupProofResponder.State.FAILED),
        )
        for ((state, make) in reach) for ((name, call) in calls) {
            val side = make()
            assertEquals(state, side.state, "could not reach $state")
            val said = outcome { call(side) }
            assertEquals(belongs[state to name] ?: ("refused" to state), said to side.state, "$state + $name")
        }
    }

    /** One wrong try ends the proof: the right answer afterwards must not count, or a key could be guessed on one connection. */
    @Test
    fun theRightProofAfterAWrongOneDoesNotCount() {
        val side = responder().also { it.receiveHello(hello) }
        assertFalse(side.receiveProof(wrongProof))
        assertEquals("refused", outcome { side.receiveProof(proof) })
        assertEquals(GroupProofResponder.State.FAILED, side.state)
    }
}
