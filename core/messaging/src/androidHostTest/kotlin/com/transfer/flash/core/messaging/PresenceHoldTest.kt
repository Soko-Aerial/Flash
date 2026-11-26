package com.transfer.flash.core.messaging

import java.util.Collections
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Presence grace-window logic (ERROR-031). The field symptom these guard is a peer reported
 * **Online while its app was not running**: a send then single-ticked into a socket that no longer
 * existed and never arrived.
 */
class PresenceHoldTest {

    @Test
    fun `a departing peer is Connecting for the grace window and absent after it`() = runBlocking {
        val sessions = MutableStateFlow(setOf("peer"))
        val seen = Collections.synchronizedList(mutableListOf<PresenceSnapshot>())
        val collector = launch { sessions.withReconnectGrace(HOLD_MS).collect { seen.add(it) } }

        // Rising edge is instant.
        awaitUntil(seen) { it.online == setOf("peer") && it.connecting.isEmpty() }

        val departedAt = System.currentTimeMillis()
        sessions.value = emptySet()

        // Falling edge is instant too — but into Connecting, not Online and not Offline.
        awaitUntil(seen) { it.online.isEmpty() && it.connecting == setOf("peer") }

        // …and the peer only becomes fully absent once its own deadline passes.
        awaitUntil(seen) { it.online.isEmpty() && it.connecting.isEmpty() }
        val absentAfterMs = System.currentTimeMillis() - departedAt
        assertTrue("went absent after only ${absentAfterMs}ms", absentAfterMs >= HOLD_MS - 50)

        collector.cancel()
    }

    @Test
    fun `a seen peer without a session is reachable, and a session or the grace outranks it`() = runBlocking {
        // PC3 (UI-030b): discovery alone is "Online" (ring); it never claims a link.
        val sessions = MutableStateFlow(emptySet<String>())
        val discovered = MutableStateFlow(setOf("peer", "other"))
        val seen = Collections.synchronizedList(mutableListOf<PresenceSnapshot>())
        val collector = launch {
            sessions.withReconnectGrace(HOLD_MS).withReachable(discovered).collect { seen.add(it) }
        }
        awaitUntil(seen) { it.reachable == setOf("peer", "other") && it.online.isEmpty() }

        sessions.value = setOf("peer")
        awaitUntil(seen) { it.online == setOf("peer") && it.reachable == setOf("other") }

        // Session drops while discovery still sees the peer: the grace wins (Connecting), not Reachable.
        sessions.value = emptySet()
        awaitUntil(seen) { it.connecting == setOf("peer") && it.reachable == setOf("other") }
        // After the grace it falls back to Reachable, because discovery still sees it.
        awaitUntil(seen) { it.connecting.isEmpty() && it.reachable == setOf("peer", "other") }

        discovered.value = emptySet()
        awaitUntil(seen) { it.reachable.isEmpty() && it.online.isEmpty() && it.connecting.isEmpty() }
        collector.cancel()
    }

    @Test
    fun `an absent peer is never reported Online no matter how often it reappears`() = runBlocking {
        val sessions = MutableStateFlow(setOf("peer"))
        val seen = Collections.synchronizedList(mutableListOf<PresenceSnapshot>())
        val collector = launch { sessions.withReconnectGrace(HOLD_MS).collect { seen.add(it) } }
        awaitUntil(seen) { it.online == setOf("peer") }

        // Five reconnect cycles, each far shorter than the grace window — the exact shape of a
        // Doze/screen-off flap. The old hold lived inside transformLatest and re-emitted
        // `shown + live` on every upstream set, so the peer was published as ONLINE throughout
        // these gaps while the session set was empty, and the pending Offline verdict was
        // cancelled before it could ever fire.
        val flapStartedAt = System.currentTimeMillis()
        repeat(5) {
            sessions.value = emptySet()
            awaitUntil(seen) { it.online.isEmpty() && it.connecting == setOf("peer") }
            delay(40)
            sessions.value = setOf("peer")
            awaitUntil(seen) { it.online == setOf("peer") && it.connecting.isEmpty() }
            delay(40)
        }
        val flappedForMs = System.currentTimeMillis() - flapStartedAt
        assertTrue("flap ($flappedForMs ms) must outlast the grace window", flappedForMs > HOLD_MS)

        // The peer finally stays away: it goes absent on its own deadline, measured from the LAST
        // departure and nothing else.
        sessions.value = emptySet()
        awaitUntil(seen) { it.online.isEmpty() && it.connecting.isEmpty() }

        // No snapshot ever claimed a peer was Online and reconnecting at the same time.
        synchronized(seen) {
            seen.forEach { assertTrue("states must be disjoint: $it", (it.online intersect it.connecting).isEmpty()) }
        }

        collector.cancel()
    }

    @Test
    fun `one peer's churn cannot postpone another peer's Offline verdict`() = runBlocking {
        val sessions = MutableStateFlow(setOf("quiet", "chatty"))
        val seen = Collections.synchronizedList(mutableListOf<PresenceSnapshot>())
        val collector = launch { sessions.withReconnectGrace(HOLD_MS).collect { seen.add(it) } }
        awaitUntil(seen) { it.online == setOf("quiet", "chatty") }

        // "quiet" leaves once and never returns. "chatty" then reconnects continuously for longer
        // than the grace window: under the transformLatest hold every one of those emissions
        // cancelled the shared delay, so ONE flapping peer kept EVERY departed peer latched Online.
        val departedAt = System.currentTimeMillis()
        sessions.value = setOf("chatty")

        val churnUntil = departedAt + HOLD_MS * 2
        while (System.currentTimeMillis() < churnUntil) {
            sessions.value = emptySet()
            delay(30)
            sessions.value = setOf("chatty")
            delay(30)
        }

        val latest = seen.last()
        assertEquals("quiet must not be Online", false, "quiet" in latest.online)
        assertEquals("quiet's grace must have expired", false, "quiet" in latest.connecting)

        collector.cancel()
    }

    @Test
    fun `hub presence is a real link, outranks discovery, and yields to a live LAN session`() = runBlocking {
        // A colleague on another network: no LAN session, not necessarily seen by discovery, but the
        // organisation hub holds its socket. The header must say Online with the relay as transport
        // (before this input existed it said Offline while the hub relayed the messages).
        val sessions = MutableStateFlow(emptySet<String>())
        val discovered = MutableStateFlow(setOf("peer"))
        val reported = MutableStateFlow(setOf("peer", "remote"))
        val seen = Collections.synchronizedList(mutableListOf<PresenceSnapshot>())
        val collector = launch {
            sessions.withReconnectGrace(HOLD_MS)
                .withReachable(discovered)
                .withHubOnline(reported)
                .collect { seen.add(it) }
        }

        awaitUntil(seen) { it.hubOnline == setOf("peer", "remote") }
        // Local LAN reachability stays visible alongside hub presence so group headers know
        // LAN recovery is possible, while 1:1 directLinkUi still names the relay ahead of discovery.
        assertEquals(setOf("peer"), seen.last().reachable)
        val direct = directLinkUi("peer", seen.last(), typingNames = emptyList())
        assertEquals(com.transfer.flash.core.common.model.FlashPeerPresence.Online, direct.presence)
        assertEquals(com.transfer.flash.core.messaging.model.FlashNetworkTransport.Relay, direct.transport)

        // The same peer with a live LAN session is Online on the LAN path, not on the hub path.
        sessions.value = setOf("peer")
        awaitUntil(seen) { it.online == setOf("peer") && it.hubOnline == setOf("remote") && it.reachable.isEmpty() }

        // The hub goes quiet: the peer that was only hub-online is no longer claimed.
        reported.value = emptySet()
        awaitUntil(seen) { it.hubOnline.isEmpty() && it.online == setOf("peer") }

        // No snapshot ever claims the same peer has both a live LAN session and hub-only presence.
        synchronized(seen) {
            seen.forEach {
                assertTrue("paths must be disjoint: $it", (it.online intersect it.hubOnline).isEmpty())
            }
        }
        collector.cancel()
    }

    @Test
    fun `radio-only is the last resort and yields to every stronger claim`() = runBlocking {
        // ADR-228: no session, no sighting, no hub socket — but a radio key and a live gateway, so a text
        // can still go out. Every other source has already taken the peer out of this set; this also proves
        // the sets stay disjoint while the inputs churn.
        val sessions = MutableStateFlow(emptySet<String>())
        val discovered = MutableStateFlow(emptySet<String>())
        val reported = MutableStateFlow(emptySet<String>())
        val radio = MutableStateFlow(setOf("peer"))
        val seen = Collections.synchronizedList(mutableListOf<PresenceSnapshot>())
        val collector = launch {
            sessions.withReconnectGrace(HOLD_MS)
                .withReachable(discovered)
                .withHubOnline(reported)
                .withRadioOnly(radio)
                .collect { seen.add(it) }
        }

        awaitUntil(seen) { it.radioOnly == setOf("peer") }

        // A discovery sighting gets first claim: a send tries the LAN first, so the header must not
        // promise the slower path.
        discovered.value = setOf("peer")
        awaitUntil(seen) { it.reachable == setOf("peer") && it.radioOnly.isEmpty() }
        discovered.value = emptySet()

        // A live session outranks it.
        sessions.value = setOf("peer")
        awaitUntil(seen) { it.online == setOf("peer") && it.radioOnly.isEmpty() }

        // So does the reconnect grace after the session drops.
        sessions.value = emptySet()
        awaitUntil(seen) { it.connecting == setOf("peer") && it.radioOnly.isEmpty() }
        awaitUntil(seen) { it.connecting.isEmpty() && it.radioOnly == setOf("peer") }

        // The gateway going down takes the claim away with it.
        radio.value = emptySet()
        awaitUntil(seen) { it.radioOnly.isEmpty() }

        synchronized(seen) {
            seen.forEach {
                assertTrue("disjoint: $it", (it.radioOnly intersect it.online).isEmpty())
                assertTrue("disjoint: $it", (it.radioOnly intersect it.connecting).isEmpty())
                assertTrue("disjoint: $it", (it.radioOnly intersect it.reachable).isEmpty())
                assertTrue("disjoint: $it", (it.radioOnly intersect it.hubOnline).isEmpty())
            }
        }
        collector.cancel()
    }

    /** Polls the collected snapshots until the newest one satisfies [condition]. */
    private suspend fun awaitUntil(
        seen: List<PresenceSnapshot>,
        timeoutMs: Long = 3_000,
        condition: (PresenceSnapshot) -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (seen.lastOrNull()?.let(condition) == true) return
            delay(10)
        }
        throw AssertionError("condition never met; last snapshot was ${seen.lastOrNull()}")
    }

    private companion object {
        /** Short stand-in for `RealFlashChatRepository.OFFLINE_HOLD_MS` so the flaps run in ms. */
        const val HOLD_MS = 300L
    }
}
