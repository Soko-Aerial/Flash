@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.core.enterprise.orgs

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.enterprise.EnrollmentOutcome
import com.transfer.flash.core.enterprise.EnterpriseEnrollmentClient
import com.transfer.flash.core.hubprotocol.certs.EcdsaVerifier
import com.transfer.flash.core.hubprotocol.certs.EnrollmentInvite
import com.transfer.flash.core.security.crypto.FlashCrypto
import io.ktor.client.HttpClient

/**
 * Everything a host needs for "find an organisation and ask to join" (MASTER-MULTITENANT-PLAN §11.2), built once per
 * process when the build has a master ([MasterEndpoint] not null). The host wires [enroll] to `EnterpriseHub.enroll` and
 * [currentOrgName] to its credentials, runs [OrgJoinFlow.runPolling] in its process scope, and turns [OrgJoinFlow.events]
 * into notifications.
 */
@FlashInternalApi
public class OrgOnboarding(
    public val endpoint: MasterEndpoint,
    deviceId: String,
    crypto: FlashCrypto,
    verifier: EcdsaVerifier,
    store: PendingOrgJoinStore,
    logoDirectory: String,
    currentOrgName: () -> String?,
    enroll: suspend (EnrollmentInvite) -> EnrollmentOutcome,
    clock: () -> Long,
    allowCleartext: () -> Boolean = { false },
    private val httpClient: HttpClient = EnterpriseEnrollmentClient.createDefaultClient(),
) {
    public val directory: MasterDirectoryClient = MasterDirectoryClient(endpoint, verifier, httpClient, clock, allowCleartext)

    public val flow: OrgJoinFlow = OrgJoinFlow(
        deviceId = deviceId,
        crypto = crypto,
        client = OrgJoinRequestClient(httpClient, allowCleartext),
        store = store,
        masterUrl = endpoint.url,
        currentOrgName = currentOrgName,
        enroll = enroll,
        clock = clock,
    )

    private val logos = OrgLogoCache(logoDirectory)

    /**
     * The file of [slug]'s logo whose signed hash is [logoSha256]: from the disk cache, otherwise fetched, checked against the
     * hash and cached. Null when there is none or it cannot be had now. The screens decode the file off the main thread.
     */
    public suspend fun logoFile(slug: String, logoSha256: String?): String? {
        if (logoSha256 == null) return null
        logos.get(logoSha256)?.let { return it }
        val fetched = directory.logo(slug, logoSha256) ?: return null
        return logos.put(logoSha256, fetched)
    }

    /** Saves the logos' use order; call when the list closes. */
    public suspend fun flushLogos(): Unit = logos.flush()

    public fun close() {
        httpClient.close()
    }
}
