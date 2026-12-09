package com.transfer.flash.core.hubprotocol.rest

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.protocol.Base64
import com.transfer.flash.core.hubprotocol.certs.AuthCanonicalWriter
import com.transfer.flash.core.hubprotocol.certs.EcdsaVerifier
import kotlinx.serialization.Serializable

/**
 * One organisation in the master's signed list (MASTER-MULTITENANT-PLAN §8.1, M4). The master signs [canonicalBytes] with
 * its listing key at response time; the app trusts an entry only when [verify] succeeds under the key built into it, so
 * the path that delivered the entry does not matter.
 *
 * - [hubUrl]: `<master public url>/o/<slug>`, where the app enrols.
 * - [rootFingerprint]: 64 upper-case hex, the organisation's root key fingerprint (its hub's `serverId`).
 * - [logoSha256]: 64 lower-case hex of the organisation's normalised logo, or null when it has none.
 * - [signature]: Base64 DER ECDSA P-256 / SHA-256 over [canonicalBytes]; not part of them.
 */
@FlashInternalApi
@Serializable
public data class OrgListingEntryDto(
    public val slug: String,
    public val name: String,
    public val description: String,
    public val hubUrl: String,
    public val rootFingerprint: String,
    public val logoSha256: String? = null,
    public val issuedAtMs: Long,
    public val signature: String = "",
) {
    /**
     * Tag `flash-org-listing-v1`, then every field but [signature] in declaration order. The nullable [logoSha256] is
     * written as its presence, then its value only when present.
     */
    public fun canonicalBytes(): ByteArray =
        AuthCanonicalWriter(TAG)
            .text(slug)
            .text(name)
            .text(description)
            .text(hubUrl)
            .text(rootFingerprint)
            .bool(logoSha256 != null)
            .apply { logoSha256?.let { text(it) } }
            .long(issuedAtMs)
            .build()

    /** Null when every field is within its limits, else the name of the first field that is not. Checked before [verify]. */
    public fun invalidField(): String? = when {
        !SLUG.matches(slug) -> "slug"
        name.isBlank() || name.codePointCount() > MAX_NAME_CODE_POINTS -> "name"
        description.codePointCount() > MAX_DESCRIPTION_CODE_POINTS -> "description"
        hubUrl.length > MAX_HUB_URL_CHARS || !hubUrl.startsWith("https://") || !hubUrl.endsWith("/o/$slug") -> "hubUrl"
        !UPPER_HEX_64.matches(rootFingerprint) -> "rootFingerprint"
        logoSha256 != null && !LOWER_HEX_64.matches(logoSha256) -> "logoSha256"
        issuedAtMs <= 0 -> "issuedAtMs"
        signature.isEmpty() || signature.length > MAX_SIGNATURE_CHARS -> "signature"
        else -> null
    }

    /** True when every field is within its limits and [signature] verifies under [listingKeySpki]. Never throws. */
    public fun verify(verifier: EcdsaVerifier, listingKeySpki: ByteArray): Boolean {
        if (invalidField() != null) return false
        return try {
            verifier.verify(publicKeySpki = listingKeySpki, data = canonicalBytes(), signature = Base64.decode(signature))
        } catch (_: Throwable) {
            false
        }
    }

    public companion object {
        public const val TAG: String = "flash-org-listing-v1"
        public const val MAX_NAME_CODE_POINTS: Int = 64
        public const val MAX_DESCRIPTION_CODE_POINTS: Int = 280
        public const val MAX_HUB_URL_CHARS: Int = 2048

        /** A DER P-256 signature is at most 72 bytes, 96 Base64 characters. */
        public const val MAX_SIGNATURE_CHARS: Int = 96

        /** The master's slug rule (§2): 3 to 32 lowercase letters, digits or hyphens, starting and ending with a letter or digit. */
        public val SLUG: Regex = Regex("^[a-z0-9][a-z0-9-]{1,30}[a-z0-9]$")
        private val UPPER_HEX_64 = Regex("^[0-9A-F]{64}$")
        private val LOWER_HEX_64 = Regex("^[0-9a-f]{64}$")

        private fun String.codePointCount(): Int {
            var n = 0
            var i = 0
            while (i < length) {
                i += if (this[i].isHighSurrogate() && i + 1 < length && this[i + 1].isLowSurrogate()) 2 else 1
                n++
            }
            return n
        }
    }
}

/** One page of the list (§8.2); [nextCursor] is null on the last page. */
@FlashInternalApi
@Serializable
public data class OrgListingPageDto(
    public val entries: List<OrgListingEntryDto> = emptyList(),
    public val nextCursor: String? = null,
)
