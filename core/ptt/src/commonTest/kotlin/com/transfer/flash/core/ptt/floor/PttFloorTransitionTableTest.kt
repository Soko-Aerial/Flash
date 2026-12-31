package com.transfer.flash.core.ptt.floor

import com.transfer.flash.core.ptt.floor.PttFloorEffect as Fx
import com.transfer.flash.core.ptt.floor.PttFloorEvent as E
import com.transfer.flash.core.ptt.floor.PttFloorState.Idle
import com.transfer.flash.core.ptt.floor.PttFloorState.Listening
import com.transfer.flash.core.ptt.floor.PttFloorState.Talking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Push-to-talk: every state with every event. A pair that is not in [moves] changes nothing and does nothing. Whatever happens, the
 * microphone and the loudspeaker are switched off on the way out of the state that switched them on.
 */
class PttFloorTransitionTableTest {

    private val config = PttFloorConfig()
    private val t0 = 1_000_000L
    private val late = t0 + config.collisionWindowMs + 1

    private val talking = Talking(sessionId = "mine", startedAtMs = t0, holderId = "m")
    private val announced = talking.copy(announced = true)
    private val listening = heard("theirs", "p", t0)
    private val states = listOf(Idle, talking, announced, listening)

    private fun heard(session: String, holder: String, at: Long) =
        Listening(session, holder, "Name $holder", startedAtMs = at, lastActivityMs = at, sampleRateHz = 16_000, packetMs = 20)

    private fun claim(session: String, holder: String, at: Long) = E.RemoteStart(session, holder, "Name $holder", at, 16_000, 20)
    private fun play(session: String, holder: String) = Fx.StartPlayout(session, "Name $holder", 16_000, 20)

    private val lower = claim("new", "a", t0)
    private val higher = claim("new", "z", t0)
    private val lowerLate = claim("new", "a", late)

    private val events = listOf(
        E.LocalPress(t0, "mine2", "m"), E.LocalPress(t0, " ", "m"), E.LocalStopPress,
        lower, higher, lowerLate,
        E.RemoteStop("theirs", "p"), E.RemoteStop("theirs", "x"), E.RemoteStop("mine", "p"),
        E.StartAnnounced("mine"), E.StartAnnounced("old"),
        E.RemoteLeave("mine", "p"), E.RemoteLeave("old", "p"),
        E.RemoteActivity("theirs", "p", t0 + 5), E.RemoteActivity("theirs", "p", t0 - 5), E.RemoteActivity("theirs", "x", t0 + 5),
        E.Tick(t0), E.Tick(t0 + config.maxBurstMs),
        E.CallStarted, E.MicDenied, E.PeerDisconnected("p"), E.PeerDisconnected("x"),
    )

    private val moves: Map<Pair<PttFloorState, E>, PttTransition> = buildMap {
        put(Idle to events[0], PttTransition(Talking("mine2", t0, "m"), listOf(Fx.StartCapture("mine2"))))
        for (c in listOf(lower, higher, lowerLate)) put(Idle to c, PttTransition(heard("new", c.holderId, c.nowMs), listOf(play("new", c.holderId))))

        for (s in listOf(talking, announced)) {
            val off = listOf(Fx.StopCapture("mine"), Fx.SendStop("mine"))
            for (press in events.take(3)) put(s to press, PttTransition(Idle, off))
            put(s to lower, PttTransition(heard("new", "a", t0), off + play("new", "a")))
            put(s to E.RemoteLeave("mine", "p"), PttTransition(s, listOf(Fx.RemoveMember("mine", "p"))))
            for (peer in listOf("p", "x")) put(s to E.PeerDisconnected(peer), PttTransition(s, listOf(Fx.RemoveMember("mine", peer))))
            put(s to E.Tick(t0 + config.maxBurstMs), PttTransition(Idle, off + Fx.NotifyEnded(PttEndReason.BURST_CAP, null)))
            put(s to E.CallStarted, PttTransition(Idle, off + Fx.NotifyEnded(PttEndReason.CALL_STARTED, null)))
        }
        put(talking to E.StartAnnounced("mine"), PttTransition(announced, listOf(Fx.EnableCapturePackets("mine"))))
        put(talking to E.MicDenied, PttTransition(Idle, listOf(Fx.StopCapture("mine"), Fx.NotifyEnded(PttEndReason.MIC_DENIED, null))))
        put(announced to E.MicDenied, PttTransition(Idle, listOf(Fx.StopCapture("mine"), Fx.SendStop("mine"), Fx.NotifyEnded(PttEndReason.MIC_DENIED, null))))

        fun quiet(why: PttEndReason) = Fx.StopPlayout("theirs", why)
        fun ended(why: PttEndReason) = Fx.NotifyEnded(why, "Name p")
        for (press in events.take(2)) put(listening to press, PttTransition(listening, listOf(Fx.NotifyBusy("Name p"))))
        put(listening to E.LocalStopPress, PttTransition(Idle, listOf(quiet(PttEndReason.LOCAL_STOP), Fx.SendLeave("theirs"))))
        put(listening to lower, PttTransition(heard("new", "a", t0), listOf(quiet(PttEndReason.REMOTE_STOP), play("new", "a"))))
        put(listening to E.RemoteStop("theirs", "p"), PttTransition(Idle, listOf(quiet(PttEndReason.REMOTE_STOP), ended(PttEndReason.REMOTE_STOP))))
        put(listening to E.RemoteActivity("theirs", "p", t0 + 5), PttTransition(listening.copy(lastActivityMs = t0 + 5), emptyList()))
        put(listening to E.CallStarted, PttTransition(Idle, listOf(quiet(PttEndReason.CALL_STARTED), Fx.SendLeave("theirs"), ended(PttEndReason.CALL_STARTED))))
        for (gone in listOf(E.PeerDisconnected("p"), E.Tick(t0 + config.maxBurstMs))) {
            put(listening to gone, PttTransition(Idle, listOf(quiet(PttEndReason.TIMEOUT), ended(PttEndReason.TIMEOUT))))
        }
    }

    @Test
    fun everyStateAnswersEveryEventAsWrittenHere() {
        for (state in states) for (event in events) {
            assertEquals(moves[state to event] ?: PttTransition(state, emptyList()), PttFloorMachine.reduce(state, event, config), "$state + $event")
        }
        assertEquals(moves.size, moves.keys.count { (s, e) -> s in states && e in events }, "every line of the table was used")
    }

    @Test
    fun leavingAStateAlwaysSwitchesOffWhatItSwitchedOn() {
        for (state in states) for (event in events) {
            val (next, effects) = PttFloorMachine.reduce(state, event, config)
            if (state is Talking && next !is Talking) assertTrue(Fx.StopCapture(state.sessionId) in effects, "microphone: $state + $event")
            if (state is Listening && (next as? Listening)?.sessionId != state.sessionId) {
                assertTrue(effects.any { it is Fx.StopPlayout && it.sessionId == state.sessionId }, "loudspeaker: $state + $event")
            }
        }
    }
}
