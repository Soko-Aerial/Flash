@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.hubprotocol

import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.hubprotocol.rest.OrgJoinRequestCreateDto
import com.transfer.flash.core.hubprotocol.rest.OrgJoinRequestCreatedDto
import com.transfer.flash.core.hubprotocol.rest.OrgJoinRequestStatusDto
import com.transfer.flash.core.hubprotocol.rest.OrgJoinStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** The join request wire (MASTER-MULTITENANT-PLAN §9.2) as JSON: field names, absent nulls, tolerance of new fields. */
class OrgJoinDtosTest {

    @Test
    fun aPendingStatusCarriesNoTokenAndNoReason() {
        val json = HubRestCodec.encode(OrgJoinRequestStatusDto(OrgJoinStatus.PENDING, 5L))
        assertEquals("""{"status":"pending","expiresAtMs":5}""", json)
        val accepted = HubRestCodec.encode(OrgJoinRequestStatusDto(OrgJoinStatus.ACCEPTED, 5L, enrolToken = "tok"))
        assertEquals("""{"status":"accepted","expiresAtMs":5,"enrolToken":"tok"}""", accepted)
    }

    @Test
    fun theCreateBodyRoundTripsAndANewerFieldIsIgnored() {
        val body = OrgJoinRequestCreateDto("dev-a", "spki", "Ada", "", 7L, "proof")
        val json = HubRestCodec.encode(body)
        assertEquals(body, HubRestCodec.decode<OrgJoinRequestCreateDto>(json))
        val newer = json.dropLast(1) + ""","future":1}"""
        assertEquals(body, HubRestCodec.decode<OrgJoinRequestCreateDto>(newer))
        val created = HubRestCodec.decode<OrgJoinRequestCreatedDto>("""{"requestId":"r","pollToken":"p","expiresAtMs":9}""")
        assertEquals(OrgJoinStatus.PENDING, created.status)
        assertNull(HubRestCodec.decode<OrgJoinRequestStatusDto>("""{"status":"expired","expiresAtMs":1}""").enrolToken)
    }

    @Test
    fun theStatesAreTheSixTheTenantDatabaseAllows() {
        assertEquals(setOf("pending", "accepted", "rejected", "cancelled", "expired", "enrolled"), OrgJoinStatus.ALL)
        assertFalse(OrgJoinStatus.POLL_TOKEN_HEADER.equals("Authorization", ignoreCase = true))
    }
}
