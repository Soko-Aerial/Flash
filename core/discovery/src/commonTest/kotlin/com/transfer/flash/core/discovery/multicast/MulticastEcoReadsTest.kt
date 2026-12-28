// FlashProtocol is @FlashInternalApi; this suite is inside the owning module.
@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.discovery.multicast

import com.transfer.flash.core.common.model.FlashDeviceId
import com.transfer.flash.core.common.protocol.FlashProtocol
import com.transfer.flash.core.discovery.core.DiscoveryModePolicy
import com.transfer.flash.core.discovery.core.FlashAdvertisedIdentity
import com.transfer.flash.core.discovery.core.FlashDiscoveryMode
import com.transfer.flash.core.discovery.core.FlashTransportEvent
import com.transfer.flash.core.discovery.core.StandardEndpointDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** ERROR-1170: "Search less to save battery" wakes the desktop less often and still loses nobody. */
class MulticastEcoReadsTest {

    /** A socket that keeps what arrives until it is read, as the kernel does. */
    private class BufferingBinding : MulticastSocketBinding {
        override val label = "test0"
        val waiting = ArrayDeque<MulticastDatagram>()
        var reads = 0
        var sent = 0
        override fun send(payload: ByteArray): Boolean = true.also { sent++ }
        override fun receive(timeoutMs: Int): MulticastDatagram? {
            reads++
            return waiting.removeFirstOrNull()
        }
        override fun close() = Unit
    }

    private val interval = MulticastTransport.ECO_READ_INTERVAL_MS

    private fun identity(id: String) = FlashAdvertisedIdentity(
        deviceId = FlashDeviceId(id),
        friendlyName = id,
        deviceModel = "Test",
        protocolVersion = FlashProtocol.VERSION,
    )

    private fun announcement(id: String) =
        MulticastDatagram(MulticastProtocol.encode(identity(id), 45822).encodeToByteArray(), "192.168.0.10")

    private fun withTransport(
        batchReadsInEco: Boolean,
        block: suspend TestScope.(MulticastTransport, BufferingBinding, List<FlashTransportEvent>) -> Unit,
    ) = runTest {
        val binding = BufferingBinding()
        val transport = MulticastTransport(
            socketFactory = object : MulticastSocketFactory {
                override fun bind(group: String, port: Int): List<MulticastSocketBinding> = listOf(binding)
                override fun close() = Unit
            },
            directory = StandardEndpointDirectory(),
            dispatcher = StandardTestDispatcher(testScheduler),
            timeSourceMs = { currentTime },
            batchReadsInEco = batchReadsInEco,
            logInfo = {},
            logWarn = { _, _ -> },
        )
        val seen = mutableListOf<FlashTransportEvent>()
        val collector = launch(Dispatchers.Unconfined) { transport.events.collect { seen += it } }
        try {
            transport.startBrowsing()
            transport.setMode(DiscoveryModePolicy.forMode(FlashDiscoveryMode.ECO))
            runCurrent()
            block(transport, binding, seen)
        } finally {
            transport.stop()
            collector.cancel()
        }
    }

    private fun List<FlashTransportEvent>.found() =
        filterIsInstance<FlashTransportEvent.Found>().map { it.endpoint.deviceId.value }

    @Test
    fun searchingLess_readsOncePerInterval_andFindsEveryoneWhoCalledMeanwhile() =
        withTransport(batchReadsInEco = true) { _, binding, seen ->
            binding.reads = 0
            binding.waiting += listOf(announcement("a"), announcement("b"), announcement("c"))
            advanceTimeBy(interval - 1)
            assertEquals(0, binding.reads, "nothing may be read inside the interval")

            advanceTimeBy(2)
            assertEquals(listOf("a", "b", "c"), seen.found())

            binding.reads = 0
            advanceTimeBy(6 * interval)
            assertEquals(6, binding.reads, "an idle network costs one read per interval")
        }

    @Test
    fun leavingEco_readsAtOnce() = withTransport(batchReadsInEco = true) { transport, binding, seen ->
        advanceTimeBy(1_000)
        binding.waiting += announcement("a")
        transport.setMode(DiscoveryModePolicy.forMode(FlashDiscoveryMode.STANDARD))
        runCurrent()
        assertEquals(listOf("a"), seen.found())
    }

    /** The slowest announcer (24 s apart) with every second announcement lost, for ten minutes. */
    @Test
    fun aPeerThatKeepsAnnouncing_isNeverLost_evenWhenAnnouncementsGoMissing() =
        withTransport(batchReadsInEco = true) { _, binding, seen ->
            repeat(25) { n ->
                if (n % 2 == 0) binding.waiting += announcement("a")
                advanceTimeBy(24_000)
            }
            assertEquals(listOf("a"), seen.found())
            assertTrue(seen.none { it is FlashTransportEvent.Lost })
        }

    @Test
    fun thisDeviceAnnouncesAsOftenAsBefore() = withTransport(batchReadsInEco = true) { transport, binding, _ ->
        transport.startAdvertising(45822, identity("self"))
        advanceTimeBy(5_000) // the start-up burst
        binding.sent = 0
        advanceTimeBy(200_000)
        assertTrue(binding.sent in 8..13, "200 s at one announcement per 20 s ± 20 %, was ${binding.sent}")
    }

    @Test
    fun aHostThatDoesNotAskForIt_keepsReadingContinuously() = withTransport(batchReadsInEco = false) { _, binding, seen ->
        binding.waiting += announcement("a")
        advanceTimeBy(1_000)
        assertEquals(listOf("a"), seen.found())
    }
}
