package com.transfer.flash.core.radio.connect

import com.transfer.flash.core.radio.connect.RadioConnectCommand.CloseLink
import com.transfer.flash.core.radio.connect.RadioConnectCommand.DetectPairedDevices
import com.transfer.flash.core.radio.connect.RadioConnectCommand.OpenLink
import com.transfer.flash.core.radio.connect.RadioConnectCommand.PairDevice
import com.transfer.flash.core.radio.connect.RadioConnectCommand.SaveRememberedRadio
import com.transfer.flash.core.radio.connect.RadioConnectCommand.StartDiscoveryScan
import com.transfer.flash.core.radio.connect.RadioConnectCommand.StopDiscoveryScan
import com.transfer.flash.core.radio.connect.RadioConnectCommand.UserRequestedTestMessage
import com.transfer.flash.core.radio.connect.RadioConnectEvent as E
import com.transfer.flash.core.radio.connect.RadioConnectState as S
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Finding and connecting a radio: every state with every event. A pair that is not in [moves] must change nothing and ask for
 * nothing, so a late answer (a pairing that succeeds after the switch went off, a drop reported twice) can never open a link.
 */
class RadioConnectTransitionTableTest {

    private val paired = RadioCandidateDevice("VR-N76", "AA:BB:CC:11:22:33", CandidateKind.BLUETOOTH_SERIAL, isPaired = true)
    private val fresh = RadioCandidateDevice("UV-Pro", "AA:BB:CC:44:55:66", CandidateKind.BLUETOOTH_SERIAL, isPaired = false)
    private val radio = RememberedRadio(paired.addressOrPort, "VR-N76")
    private val refused = RadioConnectFailureReason.PAIRING_REFUSED
    private val gone = RadioConnectFailureReason.RADIO_NOT_FOUND

    private val states = listOf(
        S.Off, S.ChecklistShown, S.Detecting, S.ConfirmCandidate(paired), S.ChooseFromList(listOf(paired)), S.Scanning(listOf(paired)),
        S.Pairing(fresh), S.Connecting(paired), S.Connected(radio), S.Failed(gone),
    )

    private val events = listOf(
        E.ToggleGateway(true), E.ToggleGateway(false), E.ChecklistAcknowledged,
        E.DetectionResult(listOf(paired)), E.DetectionResult(listOf(paired, paired.copy(addressOrPort = "AA:BB:CC:77:88:99"))), E.DetectionResult(emptyList()),
        E.CandidateConfirmed(paired), E.CandidateConfirmed(fresh), E.CandidateRejected,
        E.SelectCandidate(paired), E.SelectCandidate(fresh), E.ChooseRadio(paired), E.ChooseRadio(fresh),
        E.StartScanning, E.DeviceDiscovered(fresh), E.DeviceDiscovered(paired), E.StopScanning,
        E.PairingSucceeded(fresh), E.PairingFailed(refused), E.ConnectionSucceeded(radio), E.ConnectionFailed(gone),
        E.LinkDropped, E.SendTestMessage("test", isAuthorised = true), E.SendTestMessage("test", isAuthorised = false), E.Retry,
    )

    private val connect = S.Connecting(paired) to listOf(OpenLink(paired))
    private val pair = S.Pairing(fresh) to listOf(PairDevice(fresh))

    /** What each allowed pair leads to, with no radio remembered. */
    private val moves: Map<Pair<S, E>, Pair<S, List<RadioConnectCommand>>> = buildMap {
        for (s in states) put(s to E.ToggleGateway(false), S.Off to if (s is S.Scanning) listOf(StopDiscoveryScan, CloseLink) else listOf(CloseLink))
        for (s in states) if (s is S.Detecting || s is S.ConfirmCandidate || s is S.ChooseFromList || s is S.Failed) {
            put(s to E.ChooseRadio(paired), connect)
            put(s to E.ChooseRadio(fresh), pair)
        }
        put(S.Off to E.ToggleGateway(true), S.ChecklistShown to emptyList())
        put(S.ChecklistShown to E.ChecklistAcknowledged, S.Detecting to listOf(DetectPairedDevices))

        put(S.Detecting to events[3], S.ConfirmCandidate(paired) to emptyList())
        put(S.Detecting to events[4], S.ChooseFromList((events[4] as E.DetectionResult).candidates) to emptyList())
        put(S.Detecting to events[5], S.Scanning(emptyList()) to listOf(StartDiscoveryScan))

        put(S.ConfirmCandidate(paired) to E.CandidateConfirmed(paired), connect)
        put(S.ConfirmCandidate(paired) to E.CandidateConfirmed(fresh), pair)
        put(S.ConfirmCandidate(paired) to E.CandidateRejected, S.ChooseFromList(emptyList()) to emptyList())

        val list = S.ChooseFromList(listOf(paired))
        put(list to E.SelectCandidate(paired), connect)
        put(list to E.SelectCandidate(fresh), pair)
        put(list to E.StartScanning, S.Scanning(emptyList()) to listOf(StartDiscoveryScan))

        val scanning = S.Scanning(listOf(paired))
        for (pick in listOf(E.SelectCandidate(paired), E.ChooseRadio(paired))) put(scanning to pick, connect.first to listOf(StopDiscoveryScan) + connect.second)
        for (pick in listOf(E.SelectCandidate(fresh), E.ChooseRadio(fresh))) put(scanning to pick, pair.first to listOf(StopDiscoveryScan) + pair.second)
        put(scanning to E.DeviceDiscovered(fresh), S.Scanning(listOf(paired, fresh)) to emptyList())
        put(scanning to E.StopScanning, list to listOf(StopDiscoveryScan))

        val nowPaired = fresh.copy(isPaired = true)
        put(S.Pairing(fresh) to E.PairingSucceeded(fresh), S.Connecting(nowPaired) to listOf(OpenLink(nowPaired)))
        put(S.Pairing(fresh) to E.PairingFailed(refused), S.Failed(refused) to emptyList())

        put(S.Connecting(paired) to E.ConnectionSucceeded(radio), S.Connected(radio) to listOf(SaveRememberedRadio(radio)))
        put(S.Connecting(paired) to E.ConnectionFailed(gone), S.Failed(gone) to emptyList())

        put(S.Connected(radio) to E.LinkDropped, S.Failed(RadioConnectFailureReason.LINK_LOST) to emptyList())
        put(S.Connected(radio) to E.SendTestMessage("test", true), S.Connected(radio) to listOf(UserRequestedTestMessage(radio, "test", true)))

        put(S.Failed(gone) to E.Retry, S.Detecting to listOf(DetectPairedDevices))
    }

    @Test
    fun everyStateAnswersEveryEventAsWrittenHere() = runTest {
        for (state in states) for (event in events) {
            val store = InMemoryRememberedRadioStore()
            val machine = RadioConnectStateMachine(store, initialState = state)
            val commands = machine.transition(event)
            assertEquals(moves[state to event] ?: (state to emptyList()), machine.state to commands, "$state + $event")
            if (event !is E.ConnectionSucceeded || state !is S.Connecting) assertNull(store.load(), "nothing is remembered after $state + $event")
        }
        assertEquals(moves.size, moves.keys.count { (s, e) -> s in states && e in events }, "every line of the table was used")
    }

    @Test
    fun aRememberedRadioIsOpenedOnlyWhenThePersonTurnsRadioOnOrTriesAgain() = runTest {
        for (state in states) for (event in events) {
            val machine = RadioConnectStateMachine(InMemoryRememberedRadioStore(radio), initialState = state)
            val commands = machine.transition(event)
            if ((state is S.Off && event == E.ToggleGateway(true)) || (state is S.Failed && event is E.Retry)) {
                assertEquals(connect, machine.state to commands, "$state + $event")
            } else {
                assertEquals(moves[state to event] ?: (state to emptyList()), machine.state to commands, "$state + $event")
            }
        }
    }
}
