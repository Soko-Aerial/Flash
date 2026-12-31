package com.transfer.flash.core.security.pairing

import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.common.time.FlashTimeSource
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * ERROR-1189: the person's tap, the other device's frames and the clock reach the protocol on different threads. Each one
 * read the state, worked out the next and wrote it back, so two at once could undo each other. The tap on "Accept" was
 * lost and the prompt stayed. Every round lets two of them meet at the same moment.
 */
class PairingRaceTest {
    private val aliceFp = "aaaa0000".repeat(8)
    private val bobFp = "bbbb1111".repeat(8)
    private val pins = mapOf("dev-a" to aliceFp, "dev-b" to bobFp)
    private val clock = object : FlashTimeSource { override fun nowMs(): Long = 1_000L }
    private val threads = Executors.newFixedThreadPool(2)

    @AfterTest
    fun tearDown() {
        threads.shutdownNow()
    }

    @Test
    fun `accepting at the moment the other device's answer arrives keeps both and reports them once`() {
        repeat(ROUNDS) { round ->
            val (protocol, requestId) = initiatorAskedToAccept()
            val goAheads = AtomicInteger()
            val collector = CoroutineScope(Dispatchers.Unconfined).launch {
                protocol.events.collect { if (it is FlashPairingEvent.PeerAccepted) goAheads.incrementAndGet() }
            }
            meet({ protocol.respondAccept() }, { protocol.onFrame(FlashPairingFrame.PairAccept(requestId)) })
            collector.cancel()
            assertEquals(PairingPhase.AwaitingPeerConfirmation, protocol.session.value.phase, "round $round: the tap was lost")
            assertTrue(protocol.session.value.peerAccepted, "round $round: the other device's answer was lost")
            assertEquals(1, goAheads.get(), "round $round: PAIR_CONFIRM is sent once, after both accepted")
        }
    }

    @Test
    fun `accepting as the clock ticks keeps the tap`() {
        repeat(ROUNDS) { round ->
            val (protocol, _) = initiatorAskedToAccept()
            meet({ protocol.respondAccept() }, { protocol.onTick(2_000L) })
            assertEquals(PairingPhase.AwaitingPeerConfirmation, protocol.session.value.phase, "round $round: the tap was lost")
        }
    }

    @Test
    fun `two taps at once count as one`() {
        repeat(ROUNDS) { round ->
            val sent = AtomicInteger()
            val responder = responderAskedToAccept { if (it is FlashPairingFrame.PairAccept) sent.incrementAndGet() }
            meet({ responder.respondAccept() }, { responder.respondAccept() })
            assertEquals(1, sent.get(), "round $round")
        }
    }

    /** Runs both on their own thread, released together by spinning: a lock would wake them one after the other. */
    private fun meet(first: suspend () -> Unit, second: suspend () -> Unit) {
        val ready = AtomicInteger()
        listOf(first, second).map { action ->
            threads.submit(
                Callable {
                    ready.incrementAndGet()
                    while (ready.get() < 2) Thread.onSpinWait()
                    runBlocking { action() }
                },
            )
        }.forEach { it.get(20, TimeUnit.SECONDS) }
    }

    private fun protocol(id: String, name: String, fingerprint: String, send: (FlashPairingFrame) -> Unit) = DefaultFlashPairingProtocol(
        localFingerprintHex = fingerprint,
        localDeviceId = id,
        localName = name,
        localModel = "Flash-Test-1",
        ephemeralPublicKeyProvider = { byteArrayOf(id.last().code.toByte(), 42) },
        sendFrame = send,
        peerIdentityPin = { pins[it] },
        timeSource = clock,
    )

    private fun initiatorAskedToAccept(): Pair<DefaultFlashPairingProtocol, String> {
        val (alice, _) = exchange(onResponderSends = {})
        assertEquals(PairingPhase.AwaitingLocalDecision, alice.session.value.phase)
        return alice to alice.session.value.requestId!!
    }

    private fun responderAskedToAccept(onSend: (FlashPairingFrame) -> Unit): DefaultFlashPairingProtocol {
        val (_, bob) = exchange(onSend)
        assertEquals(PairingPhase.RequestReceived, bob.session.value.phase)
        return bob
    }

    /** Request, nonce and reveal: afterwards both devices show the code. */
    private fun exchange(onResponderSends: (FlashPairingFrame) -> Unit): Pair<DefaultFlashPairingProtocol, DefaultFlashPairingProtocol> = runBlocking {
        val fromAlice = ArrayDeque<FlashPairingFrame>()
        val fromBob = ArrayDeque<FlashPairingFrame>()
        val alice = protocol("dev-a", "Alice", aliceFp) { fromAlice += it }
        val bob = protocol("dev-b", "Bob", bobFp) { fromBob += it; onResponderSends(it) }
        assertTrue(alice.beginRequest("dev-b", "Bob", bobFp) is FlashResult.Success)
        bob.onFrame(fromAlice.removeFirst())
        alice.onFrame(fromBob.removeFirst())
        bob.onFrame(fromAlice.removeFirst())
        alice to bob
    }

    private companion object {
        const val ROUNDS = 20_000
    }
}
