package com.transfer.flash.core.enterprise.orgs

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.protocol.Base64
import com.transfer.flash.core.enterprise.HubUrlPolicy

/**
 * The master server this build lists organisations from (MASTER-MULTITENANT-PLAN §11.1): its public URL and the P-256
 * key that signs every listing entry. A build with an empty URL has no endpoint, and every organisation-list entry point
 * is hidden (invite links still work).
 */
@FlashInternalApi
public class MasterEndpoint private constructor(
    /** `https://host[:port]`, no path, no trailing slash. */
    public val url: String,
    listingKeySpki: ByteArray,
) {
    private val key: ByteArray = listingKeySpki.copyOf()

    /** The listing key as DER SubjectPublicKeyInfo (a copy). */
    public val listingKeySpki: ByteArray get() = key.copyOf()

    /** The address an entry for [slug] must carry: the master's own forwarding path, nothing else (§8.1). */
    public fun hubUrlFor(slug: String): String = "$url/o/$slug"

    override fun equals(other: Any?): Boolean = other is MasterEndpoint && other.url == url && other.key.contentEquals(key)

    override fun hashCode(): Int = 31 * url.hashCode() + key.contentHashCode()

    override fun toString(): String = "MasterEndpoint($url)"

    public companion object {
        /**
         * The DER prefix of every uncompressed P-256 SubjectPublicKeyInfo (`id-ecPublicKey`, `prime256v1`, a 66-byte BIT
         * STRING); the 65 key bytes follow. The build checks the same rule with `KeyFactory` (§11.1).
         */
        private val P256_SPKI_PREFIX: ByteArray = byteArrayOf(
            0x30, 0x59, 0x30, 0x13, 0x06, 0x07, 0x2a, 0x86.toByte(), 0x48, 0xce.toByte(), 0x3d, 0x02, 0x01, 0x06, 0x08, 0x2a,
            0x86.toByte(), 0x48, 0xce.toByte(), 0x3d, 0x03, 0x01, 0x07, 0x03, 0x42, 0x00, 0x04,
        )
        private const val P256_SPKI_BYTES = 91
        private const val HTTPS = "https://"

        /**
         * An endpoint from build or override values, or null when [url] is empty or either value is unusable:
         * - [url] must be `https://host[:port]` with no path, query, fragment or trailing slash. A listing entry's address
         *   must be https (`OrgListingEntryDto.invalidField`), so an http master could never list anything.
         * - [listingKeyBase64] must be Base64 of an uncompressed P-256 SubjectPublicKeyInfo.
         */
        public fun parse(url: String, listingKeyBase64: String): MasterEndpoint? {
            val trimmed = url.trim()
            // Checked on the raw text: HubUrlPolicy.parse strips a relay segment, which must not make a path acceptable here.
            if (!trimmed.startsWith(HTTPS) || trimmed.indexOfAny(charArrayOf('/', '?', '#'), HTTPS.length) >= 0) return null
            if (HubUrlPolicy.parse(trimmed) == null) return null
            val spki = runCatching { Base64.decode(listingKeyBase64.trim()) }.getOrNull() ?: return null
            if (!isP256Spki(spki)) return null
            return MasterEndpoint(trimmed, spki)
        }

        /**
         * The endpoint this run uses: the stored override when [allowOverride] (a debuggable Android build) and the override
         * parses, otherwise the built-in values. A release build never reads an override, however it got stored (§11.1).
         */
        public fun resolve(
            builtInUrl: String,
            builtInKey: String,
            overrideUrl: String?,
            overrideKey: String?,
            allowOverride: Boolean,
        ): MasterEndpoint? {
            if (allowOverride && !overrideUrl.isNullOrBlank() && overrideKey != null) {
                parse(overrideUrl, overrideKey)?.let { return it }
            }
            return parse(builtInUrl, builtInKey)
        }

        public fun isP256Spki(bytes: ByteArray): Boolean =
            bytes.size == P256_SPKI_BYTES && P256_SPKI_PREFIX.indices.all { bytes[it] == P256_SPKI_PREFIX[it] }
    }
}

/**
 * One organisation from the master's list, after [MasterDirectoryClient] verified its signature, its address and its
 * age. Only verified entries exist in this type; the UI never sees a [com.transfer.flash.core.hubprotocol.rest.OrgListingEntryDto].
 */
@FlashInternalApi
public data class OrgListing(
    val slug: String,
    val name: String,
    val description: String,
    val hubUrl: String,
    /** 64 upper hex: the organisation hub's root fingerprint, pinned at enrolment and bound into the join proof. */
    val rootFingerprint: String,
    /** 64 lower hex of the normalised PNG, or null when the organisation has no logo. */
    val logoSha256: String?,
)
