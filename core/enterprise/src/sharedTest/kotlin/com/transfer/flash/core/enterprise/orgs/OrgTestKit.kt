@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.enterprise.orgs

import com.transfer.flash.core.common.protocol.Base64
import com.transfer.flash.core.enterprise.TestCrypto
import com.transfer.flash.core.hubprotocol.rest.OrgListingEntryDto

/** A master for the organisation tests: its URL, its listing key, and entries signed by it. */
class TestMaster(val url: String = "https://flash.example", val listingKey: TestCrypto = TestCrypto()) {
    val endpoint: MasterEndpoint = checkNotNull(MasterEndpoint.parse(url, Base64.encode(listingKey.identityPublicKeyEncoded)))

    fun entry(
        slug: String,
        issuedAtMs: Long,
        name: String = "Org $slug",
        description: String = "The $slug organisation",
        hubUrl: String = "$url/o/$slug",
        rootFingerprint: String = FINGERPRINT,
        logoSha256: String? = null,
        signer: TestCrypto = listingKey,
    ): OrgListingEntryDto {
        val unsigned = OrgListingEntryDto(slug, name, description, hubUrl, rootFingerprint, logoSha256, issuedAtMs)
        return unsigned.copy(signature = Base64.encode(signer.sign(unsigned.canonicalBytes())))
    }

    fun listing(slug: String, logoSha256: String? = null): OrgListing =
        OrgListing(slug, "Org $slug", "The $slug organisation", "$url/o/$slug", FINGERPRINT, logoSha256)

    companion object {
        const val FINGERPRINT: String = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90"
        const val NOW: Long = 1_800_000_000_000L
    }
}
