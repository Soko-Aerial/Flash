@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.enterprise

import app.cash.turbine.test
import com.transfer.flash.core.common.result.FlashError
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.hubprotocol.certs.DeviceCert
import com.transfer.flash.core.security.enterprise.EnrollmentCredentials
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The order in which a hub's group policy is given and withdrawn, in virtual time. */
class HubGroupPolicyMonitorFlowTest {

    private val personalLinks = HubGroupPolicy(allowPersonalHubLink = true)
    private val safe = HubGroupPolicyMonitor.SAFE_DEFAULT

    private fun HubGroupPolicyMonitor.published(online: Flow<Boolean>): Flow<HubGroupPolicy> =
        channelFlow { watch(online) { trySend(it) } }

    @Test
    fun goingOfflineWithdrawsThePolicyAndComingBackAsksAgain() = runTest {
        val online = MutableStateFlow(true)
        var asked = 0
        val monitor = HubGroupPolicyMonitor(MutableStateFlow(enrolled("hub")), { online.value }) {
            asked++
            FlashResult.Success(personalLinks)
        }
        monitor.published(online).test {
            assertEquals(safe, awaitItem(), "nothing is allowed before the hub has answered")
            assertEquals(personalLinks, awaitItem())
            online.value = false
            assertEquals(safe, awaitItem(), "offline")
            expectNoEvents()
            assertEquals(1, asked, "an offline hub is not asked")
            online.value = true
            assertEquals(safe, awaitItem())
            assertEquals(personalLinks, awaitItem())
            assertEquals(2, asked)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun aRefreshTheHubDoesNotAnswerWithdrawsThePolicyUntilItDoes() = runTest {
        var reply: FlashResult<HubGroupPolicy> = FlashResult.Success(personalLinks)
        val monitor = HubGroupPolicyMonitor(MutableStateFlow(enrolled("hub")), { true }) { reply }
        monitor.published(MutableStateFlow(true)).test {
            assertEquals(safe, awaitItem())
            assertEquals(personalLinks, awaitItem())
            reply = FlashResult.Failure(FlashError.Unknown("unavailable"))
            assertEquals(safe, awaitItem())
            reply = FlashResult.Success(personalLinks)
            assertEquals(personalLinks, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }
    private fun enrolled(name: String): EnrollmentCredentials = EnrollmentCredentials(
        hubUrl = "https://$name.example",
        rootFingerprint = name,
        rootPublicKey = "root",
        deviceCert = DeviceCert(
            deviceId = "device",
            subjectPublicKey = "key",
            role = DeviceCert.ROLE_MEMBER,
            validFrom = 1L,
            validTo = 10_000L,
            serial = 1L,
            issuerPublicKey = "root",
            issuerSignature = "signature",
        ),
    )
}
