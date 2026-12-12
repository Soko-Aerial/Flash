@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.enterprise

import com.transfer.flash.core.common.protocol.Base64
import com.transfer.flash.core.common.protocol.InviteAppLink
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.enterprise.announcements.RealHubAnnouncementsApi
import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.certs.EnrollmentInvite
import com.transfer.flash.core.hubprotocol.rest.AnnouncementFeedDto
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.security.enterprise.MemoryEnterpriseTrustStore
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Plan M2 §6.2: a hub served under a base path (`https://m.example/o/acme`, a proxy strips `/o/acme`).
 *
 * The path is part of the hub's identity: a device enrolled with org `acme` must never send its bearer to org `beta`
 * on the same master, and every REST call must go to `/o/acme/api/v1/...`.
 */
class HubBasePathTest {

    private val acme = "https://m.example/o/acme"
    private val beta = "https://m.example/o/beta"
    private val hub = FakeHub()

    /** Counts every bearer asked for: a refused call must not even ask for one. */
    private class CountingBearer : HubBearerSource {
        var asked = 0
        override suspend fun bearer(forceRefresh: Boolean): String? {
            asked++
            return "tok-acme"
        }
    }

    // ----- enrolment ---------------------------------------------------------------------------------------------

    @Test
    fun anInviteForATenantPathEnrolsUnderThatPathAndPinsIt() = runTest {
        val org = TestOrg()
        val device = TestCrypto()
        val deviceKey = Base64.encode(device.identityPublicKeyEncoded)
        hub.respond(
            "POST", "/o/acme${HubContract.PATH_ENROLL}", HttpStatusCode.OK,
            HubRestCodec.encode(org.response(cert = org.deviceCert("dev-1", deviceKey))),
        )
        // The real link the hub hands out: the slug travels inside the fragment's `server=` URL (plan §6.2).
        val wrapped = InviteAppLink.wrap("m.example", EnrollmentInvite.buildLink(acme, "tok-1", org.fingerprint))
        val invite = assertNotNull(EnrollmentInvite.parseOrNull(assertNotNull(wrapped)))
        assertEquals(acme, invite.serverUrl)

        val store = MemoryEnterpriseTrustStore()
        val outcome = EnterpriseEnrollmentClient(hub.client(), store, Dispatchers.Unconfined, clock = { TestOrg.T0 })
            .enroll(invite, "dev-1", "Phone", device)

        val creds = assertIs<EnrollmentOutcome.Enrolled>(outcome).credentials
        assertEquals(acme, creds.hubUrl)
        assertEquals(acme, store.credentials.value?.hubUrl)
        assertEquals(listOf("/o/acme${HubContract.PATH_ENROLL}"), hub.requests.map { it.path })
    }

    // ----- HubRestExecutor (announcements and files) ---------------------------------------------------------

    @Test
    fun theRestExecutorRefusesAnotherOrganisationOnTheSameMasterBeforeAnyRequest() = runTest {
        hub.respond("GET", "/o/acme${HubContract.PATH_ANNOUNCEMENTS}", HttpStatusCode.OK, HubRestCodec.encode(AnnouncementFeedDto(epoch = "ep", seq = 1L)))
        val bearer = CountingBearer()
        val api = RealHubAnnouncementsApi(hub.client(), Dispatchers.Unconfined, bearer, pinnedHubUrl = { acme })

        assertIs<FlashResult.Failure>(api.fetchFeed(beta, since = 0L))
        assertTrue(hub.requests.isEmpty(), "no request may leave for org beta with org acme's credentials")
        assertEquals(0, bearer.asked, "the bearer is not even fetched for another organisation")

        assertIs<FlashResult.Success<AnnouncementFeedDto>>(api.fetchFeed("$acme/flash-relay", since = 0L))
        assertEquals("/o/acme${HubContract.PATH_ANNOUNCEMENTS}", hub.requests.single().path)
        assertEquals(HubContract.BEARER_PREFIX + "tok-acme", hub.requests.single().authorization)
    }

    // ----- EnterpriseDirectoryClient -------------------------------------------------------------------------

    @Test
    fun theDirectoryClientRefusesAnotherOrganisationOnTheSameMasterBeforeAnyRequest() = runTest {
        hub.respond("GET", "/o/acme${HubContract.PATH_DIRECTORY_DEPARTMENTS}", HttpStatusCode.OK, "[]")
        val bearer = CountingBearer()
        val client = EnterpriseDirectoryClient(hub.client(), Dispatchers.Unconfined, bearer, pinnedHubUrl = { acme })

        assertIs<FlashResult.Failure>(client.fetchDepartments(beta))
        assertIs<FlashResult.Failure>(client.fetchDepartments("https://m.example"))
        assertTrue(hub.requests.isEmpty(), "no request may leave for another organisation or the master root")
        assertEquals(0, bearer.asked, "the bearer is not even fetched for another organisation")

        assertIs<FlashResult.Success<*>>(client.fetchDepartments("$acme/"))
        assertEquals("/o/acme${HubContract.PATH_DIRECTORY_DEPARTMENTS}", hub.requests.single().path)
        assertEquals(HubContract.BEARER_PREFIX + "tok-acme", hub.requests.single().authorization)
    }
}
