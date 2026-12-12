package com.transfer.flash.core.hubprotocol

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.hubprotocol.certs.toHubHex
import com.transfer.flash.core.hubprotocol.rest.OrgListingEntryDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** The signed organisation list entry (MASTER-MULTITENANT-PLAN §8.1): canonical bytes pinned and field limits. */
@OptIn(FlashInternalApi::class)
class OrgListingEntryTest {
    private val entry = OrgListingEntryDto(
        slug = "acme",
        name = "Acme Ltd",
        description = "Builders of things.",
        hubUrl = "https://flash.example/o/acme",
        rootFingerprint = "AB".repeat(32),
        logoSha256 = null,
        issuedAtMs = 1_700_000_000_000L,
        signature = "c2ln",
    )

    @Test
    fun canonicalBytesArePinnedWithAndWithoutALogo() {
        // Computed by an independent encoder (4-byte big-endian length, then the bytes), not by this class.
        assertEquals(
            "00000014666c6173682d6f72672d6c697374696e672d76310000000461636d650000000841636d65204c7464000000134275696c64657273206f66" +
                "207468696e67732e0000001c68747470733a2f2f666c6173682e6578616d706c652f6f2f61636d650000004041424142414241424142414241" +
                "42414241424142414241424142414241424142414241424142414241424142414241424142414241424142414241424142414200000001000000" +
                "00080000018bcfe56800",
            entry.canonicalBytes().toHubHex(),
        )
        assertEquals(
            "00000014666c6173682d6f72672d6c697374696e672d76310000000461636d650000000841636d65204c7464000000134275696c64657273206f66" +
                "207468696e67732e0000001c68747470733a2f2f666c6173682e6578616d706c652f6f2f61636d650000004041424142414241424142414241" +
                "42414241424142414241424142414241424142414241424142414241424142414241424142414241424142414241424142414200000001010000" +
                "004030313233343536373839616263646566303132333435363738396162636465663031323334353637383961626364656630313233343536" +
                "373839616263646566000000080000018bcfe56800",
            entry.copy(logoSha256 = "0123456789abcdef".repeat(4)).canonicalBytes().toHubHex(),
        )
    }

    @Test
    fun theSignatureIsNotSignedAndAnAbsentLogoDiffersFromAnEmptyOne() {
        assertEquals(entry.canonicalBytes().toHubHex(), entry.copy(signature = "b3RoZXI=").canonicalBytes().toHubHex())
        assertFalse(entry.canonicalBytes().contentEquals(entry.copy(logoSha256 = "").canonicalBytes()))
    }

    @Test
    fun everyFieldIsCheckedBeforeTheSignature() {
        assertNull(entry.invalidField())
        val cases = mapOf(
            "slug" to listOf(entry.copy(slug = "ab"), entry.copy(slug = "-acme"), entry.copy(slug = "Acme"), entry.copy(slug = "a".repeat(33))),
            "name" to listOf(entry.copy(name = " "), entry.copy(name = "x".repeat(65))),
            "description" to listOf(entry.copy(description = "d".repeat(281))),
            "hubUrl" to listOf(
                entry.copy(hubUrl = "http://flash.example/o/acme"),
                entry.copy(hubUrl = "https://flash.example/o/beta"),
                entry.copy(hubUrl = "https://" + "h".repeat(2040) + "/o/acme"),
            ),
            "rootFingerprint" to listOf(entry.copy(rootFingerprint = "ab".repeat(32)), entry.copy(rootFingerprint = "AB".repeat(31))),
            "logoSha256" to listOf(entry.copy(logoSha256 = "AB".repeat(32)), entry.copy(logoSha256 = "")),
            "issuedAtMs" to listOf(entry.copy(issuedAtMs = 0)),
            "signature" to listOf(entry.copy(signature = ""), entry.copy(signature = "A".repeat(97))),
        )
        for ((field, bad) in cases) bad.forEach { assertEquals(field, it.invalidField(), it.toString()) }
        // Limits count code points: 64 emoji are a valid name, 280 emoji a valid description.
        assertNull(entry.copy(name = "😀".repeat(64), description = "😀".repeat(280)).invalidField())
        assertEquals("name", entry.copy(name = "😀".repeat(65)).invalidField())
    }
}
