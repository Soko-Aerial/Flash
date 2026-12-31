package com.transfer.flash.core.discovery.multicast

import com.transfer.flash.core.common.model.FlashDeviceId
import com.transfer.flash.core.discovery.core.FlashAdvertisedIdentity
import com.transfer.flash.core.discovery.core.TxtCodec
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * What a device tells the network about itself, exactly. Devices of any age find each other by this, so a renamed key or a
 * new required one hides installed apps from new ones. A deliberate change needs a new optional key and an ADR.
 */
class DiscoveryTextGoldenTest {

    private val full = FlashAdvertisedIdentity(FlashDeviceId("dev-a"), "Ama = 1", "Pixel 9", 3, linkedSetOf("b1", "a1"), "0a1b2c3d")
    private val plain = FlashAdvertisedIdentity(FlashDeviceId("dev-a"), "Ama", "Pixel 9", 3, emptySet(), null)

    @Test
    fun theRecordsOfAServiceAreExactlyTheseAndReadBackTheSame() {
        val records = mapOf("device_id" to "dev-a", "name" to "Ama = 1", "model" to "Pixel 9", "proto" to "3", "caps" to "b1,a1", "fp8" to "0a1b2c3d")
        assertEquals(records, TxtCodec.encode(full))
        assertEquals(full, TxtCodec.decode(records))
        assertEquals(mapOf("device_id" to "dev-a", "name" to "Ama", "model" to "Pixel 9", "proto" to "3"), TxtCodec.encode(plain))
    }

    @Test
    fun anAnnouncementIsWrittenExactlyLikeThisAndReadBackTheSame() {
        for ((identity, line) in listOf(
            full to "FLASH_MCAST device_id=dev-a name=Ama%20%3D%201 model=Pixel%209 proto=3 caps=b1,a1 fp8=0a1b2c3d v=1 port=45821",
            plain to "FLASH_MCAST device_id=dev-a name=Ama model=Pixel%209 proto=3 v=1 port=45821",
        )) {
            assertEquals(line, MulticastProtocol.encode(identity, 45_821))
            assertEquals(MulticastProtocol.Announcement(identity, 45_821), MulticastProtocol.decode(line))
        }
    }
}
