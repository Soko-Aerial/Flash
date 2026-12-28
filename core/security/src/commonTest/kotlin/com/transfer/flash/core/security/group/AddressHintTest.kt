package com.transfer.flash.core.security.group

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AddressHintTest {

    @Test
    fun privateLanAddressesAndLocalNamesAreDialable() {
        for (ok in listOf("192.168.1.100:4433", "10.0.0.1:45822", "172.16.5.9:45822", "172.31.255.1:45822", "100.64.0.2:45822", "pixel-7.local:45822")) {
            assertTrue(AddressHint.isDialable(ok), ok)
        }
    }

    @Test
    fun everythingElseIsRefused() {
        for (bad in listOf(
            "127.0.0.1:45822", "0.0.0.0:45822", "169.254.169.254:8080", "8.8.8.8:45822", "172.32.0.1:45822", "100.128.0.1:45822",
            "192.168.1.1:80", "192.168.1.1:99999", "192.168.1.1", "192.168.1.1:", ":4433", "http://192.168.1.1:4433",
            "192.168.1.1:4433/x", "user@192.168.1.1:4433", "example.com:45822", "a..local:45822", "192.168.1.256:4433",
            "[fe80::1]:4433", "192.168.1.1:4433 x", "",
        )) {
            assertFalse(AddressHint.isDialable(bad), bad)
        }
    }

    // NET-01 (review 2026-12-17): hosts dial through parse(), which never falls back to a default port.
    @Test
    fun parseSplitsADialableHintAndRefusesWhatIsDialableRefuses() {
        assertEquals(AddressHint.Endpoint("192.168.1.20", 45822), AddressHint.parse(" 192.168.1.20:45822 "))
        assertEquals(AddressHint.Endpoint("desk-7.local", 4433), AddressHint.parse("desk-7.local:4433"))
        for (bad in listOf("127.0.0.1:1", "[::1]:8443", "example.com:1", "192.168.1.20", "2001:db8::5:8443", "192.168.1.20:0")) {
            assertNull(AddressHint.parse(bad), bad)
        }
    }
}
