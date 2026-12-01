package com.transfer.flash.debug

import com.shepeliev.webrtckmp.IceTransportPolicy
import com.transfer.flash.core.calling.CallIceResolution
import com.transfer.flash.core.calling.CallIceServerSpec
import com.transfer.flash.core.calling.HubCallIceSnapshot
import com.transfer.flash.core.calling.resolvePeerCallIce
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TGFIX finding 1: a process booted in the background (FlashBackgroundService, FlashKeepaliveWorker,
 * FlashTransferActionReceiver) never builds AppEngine, so it never reads the settings store. These
 * tests drive the real gate and the real resolver the holder wires together.
 */
class RelayOnlyCallsGateTest {

    /** The `flash_flags` copy, as SharedPreferences would hold it across a process restart. */
    private class Disk(var stored: Boolean? = null, var failRead: Boolean = false) {
        fun read(): Boolean? = if (failRead) error("prefs unreadable") else stored
        fun write(v: Boolean) { stored = v }
    }

    private fun gate(disk: Disk) = RelayOnlyCallsGate(readCached = disk::read, writeCached = disk::write)

    private val turn = HubCallIceSnapshot(
        offLanCallingSupported = true,
        mediaPolicy = "DIRECT_PREFERRED_RELAY_FALLBACK",
        iceServers = listOf(CallIceServerSpec(listOf("turn:turn.flash.local:3478"), "u", "c")),
        ttlSeconds = 600L,
    )

    /** An incoming call from a paired peer on the LAN — the case that used to leak host candidates. */
    private fun lanCall(relayOnly: Boolean?, cfg: HubCallIceSnapshot? = turn) = runBlocking {
        resolvePeerCallIce(
            userRelayOnly = relayOnly,
            isRevoked = false,
            isEnrolled = true,
            hasLanSession = true,
            discoveredOnLan = true,
            isHubConnected = true,
            peerSupportsOffLanCalling = true,
            cachedConfig = { cfg },
            freshConfig = { cfg },
        )
    }

    @Test
    fun aBackgroundBootHonoursAStoredOn() {
        // Foreground run: AppEngine writes the user's "on" through.
        val disk = Disk()
        gate(disk).set(true)
        assertEquals(true, disk.stored)

        // Process dies; the keepalive worker boots a fresh process. AppEngine never runs.
        val cold = gate(disk)
        assertNull(cold.value)
        cold.loadCachedIfUnknown()
        assertEquals(true, cold.value)

        val res = lanCall(cold.value)
        assertTrue(res is CallIceResolution.Ready)
        assertEquals(IceTransportPolicy.Relay, (res as CallIceResolution.Ready).iceTransportPolicy)
    }

    @Test
    fun beforeAnythingIsKnownACallIsRelayedOrRefusedNeverDirect() {
        val g = gate(Disk(stored = null))
        g.loadCachedIfUnknown()
        assertNull(g.value)
        assertTrue(g.effective)
        assertEquals(IceTransportPolicy.Relay, (lanCall(g.value) as CallIceResolution.Ready).iceTransportPolicy)
        assertTrue(lanCall(g.value, cfg = null) is CallIceResolution.Unavailable)
    }

    @Test
    fun anUnreadableCopyFailsClosed() {
        val g = gate(Disk(stored = false, failRead = true))
        g.loadCachedIfUnknown()
        assertNull(g.value)
        assertTrue(g.effective)
    }

    @Test
    fun aStoredOffStillCallsDirectAndTheSettingsStoreWins() {
        val disk = Disk(stored = false)
        val g = gate(disk)
        g.loadCachedIfUnknown()
        assertEquals(IceTransportPolicy.All, (lanCall(g.value) as CallIceResolution.Ready).iceTransportPolicy)

        // The settings store answers later with "on": it overrides the copy and refreshes it.
        g.set(true)
        assertEquals(true, disk.stored)
        g.loadCachedIfUnknown()
        assertEquals(true, g.value)
        assertEquals(true, g.flow.value)
    }

    @Test
    fun theCopyNeverOverridesAValueTheSettingsStoreAlreadyGave() {
        val disk = Disk(stored = false)
        val g = gate(disk)
        g.set(true)
        disk.stored = false // a stale copy written by an older build
        g.loadCachedIfUnknown()
        assertEquals(true, g.value)
    }
}
