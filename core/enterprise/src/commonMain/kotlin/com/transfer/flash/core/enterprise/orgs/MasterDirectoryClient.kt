@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.core.enterprise.orgs

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.logging.FlashProbe
import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.certs.EcdsaVerifier
import com.transfer.flash.core.hubprotocol.rest.OrgListingEntryDto
import com.transfer.flash.core.hubprotocol.rest.OrgListingPageDto
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.security.enterprise.HubFileHasher
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlin.math.abs

/** One page of the organisation list, or why there is none. */
@FlashInternalApi
public sealed interface OrgListResult {
    /** Verified entries in the master's order; [dropped] entries failed verification and were left out. */
    public data class Page(val entries: List<OrgListing>, val nextCursor: String?, val dropped: Int) : OrgListResult

    /** The master asked to slow down (60 a minute per address, §8.2). */
    public data class RateLimited(val retryAfterSeconds: Int) : OrgListResult

    /** No answer, or an answer that is not a list (a 5xx, a broken body, a refused address). */
    public data object Offline : OrgListResult
}

/** One organisation by slug (§8.2 `GET /api/v1/orgs/{slug}`). */
@FlashInternalApi
public sealed interface OrgEntryResult {
    public data class Found(val listing: OrgListing) : OrgEntryResult

    /** Not listed (or missing, or an entry that failed verification): the master makes no difference between them. */
    public data object NotListed : OrgEntryResult
    public data class RateLimited(val retryAfterSeconds: Int) : OrgEntryResult
    public data object Offline : OrgEntryResult
}

/**
 * The master's signed organisation list (MASTER-MULTITENANT-PLAN §8, §11.2). Every entry is verified before it leaves
 * this class; one that fails any check is dropped and logged as probe `master.list.reject reason=<why>`:
 *
 * 1. `field`: a field outside its limits ([OrgListingEntryDto.invalidField]);
 * 2. `hub_url`: an address other than exactly `<master>/o/<slug>`, so a valid signature cannot send the app elsewhere;
 * 3. `stale`: `issuedAtMs` more than 24 h from this device's clock (entries are signed when served, so a replayed old
 *    entry, or a badly wrong clock, is refused);
 * 4. `signature`: not signed by the listing key built into the app.
 *
 * A logo is used only when its SHA-256 equals the entry's signed `logoSha256` ([logo]); the logo route has no signature of
 * its own.
 */
@FlashInternalApi
public class MasterDirectoryClient(
    private val endpoint: MasterEndpoint,
    private val verifier: EcdsaVerifier,
    private val httpClient: HttpClient,
    private val clock: () -> Long,
    allowCleartext: () -> Boolean = { false },
    ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val rest = OrgRest(allowCleartext, ioDispatcher)

    /**
     * The page after [cursor] (null for the first) of organisations matching [query]. The query is trimmed and cut to the
     * master's limit, so the field's own limit decides what a person can type.
     */
    public suspend fun search(query: String, cursor: String? = null, limit: Int = PAGE_SIZE): OrgListResult {
        val q = query.trim().take(MAX_QUERY_CHARS)
        val answer = rest.exchange(endpoint.url, HubContract.MAX_ORG_LIST_BODY_BYTES) { base ->
            httpClient.get("$base${HubContract.PATH_ORGS}") {
                if (q.isNotEmpty()) parameter("q", q)
                if (cursor != null) parameter("cursor", cursor)
                parameter("limit", limit.coerceIn(1, MAX_PAGE_SIZE))
            }
        }
        return when (answer) {
            OrgRest.Answer.Offline, OrgRest.Answer.Insecure -> OrgListResult.Offline
            is OrgRest.Answer.Reply -> when (answer.status) {
                200 -> {
                    val page = HubRestCodec.decodeOrNull<OrgListingPageDto>(answer.text(), HubContract.MAX_ORG_LIST_BODY_BYTES)
                        ?: return OrgListResult.Offline
                    val now = clock()
                    val kept = page.entries.mapNotNull { accept(it, now) }
                    OrgListResult.Page(kept, page.nextCursor?.takeIf { it.isNotEmpty() }, page.entries.size - kept.size)
                }
                429 -> OrgListResult.RateLimited(answer.retryAfterSeconds() ?: DEFAULT_RETRY_SECONDS)
                else -> OrgListResult.Offline
            }
        }
    }

    /** One organisation, verified like a list entry; the answer must also be the slug that was asked for. */
    public suspend fun get(slug: String): OrgEntryResult {
        if (!OrgListingEntryDto.SLUG.matches(slug)) return OrgEntryResult.NotListed
        val answer = rest.exchange(endpoint.url, HubContract.MAX_REST_BODY_BYTES) { base ->
            httpClient.get("$base${HubContract.PATH_ORGS}/$slug")
        }
        return when (answer) {
            OrgRest.Answer.Offline, OrgRest.Answer.Insecure -> OrgEntryResult.Offline
            is OrgRest.Answer.Reply -> when (answer.status) {
                200 -> {
                    val dto = HubRestCodec.decodeOrNull<OrgListingEntryDto>(answer.text()) ?: return OrgEntryResult.Offline
                    val listing = accept(dto, clock())?.takeIf { it.slug == slug }
                    if (listing == null) OrgEntryResult.NotListed else OrgEntryResult.Found(listing)
                }
                404 -> OrgEntryResult.NotListed
                429 -> OrgEntryResult.RateLimited(answer.retryAfterSeconds() ?: DEFAULT_RETRY_SECONDS)
                else -> OrgEntryResult.Offline
            }
        }
    }

    /**
     * The logo of organisation [slug] as PNG bytes, or null when the master has none, the request failed, or the bytes are
     * not the ones [logoSha256] names. [logoSha256] must come from a verified entry ([OrgListing] or the waiting request).
     */
    public suspend fun logo(slug: String, logoSha256: String): ByteArray? {
        if (!OrgListingEntryDto.SLUG.matches(slug)) return null
        val answer = rest.exchange(endpoint.url, MAX_LOGO_BYTES) { base ->
            httpClient.get("$base${HubContract.PATH_ORGS}/$slug/logo")
        }
        if (answer !is OrgRest.Answer.Reply || answer.status != 200 || answer.body.size > MAX_LOGO_BYTES) return null
        if (sha256Hex(answer.body) != logoSha256) {
            FlashProbe.emit(PROBE_REJECT, "reason", "logo_hash", "slug", slug)
            return null
        }
        return answer.body
    }

    private fun accept(dto: OrgListingEntryDto, nowMs: Long): OrgListing? {
        val reason = when {
            dto.invalidField() != null -> "field"
            dto.hubUrl != endpoint.hubUrlFor(dto.slug) -> "hub_url"
            abs(nowMs - dto.issuedAtMs) > MAX_ENTRY_AGE_MS -> "stale"
            !dto.verify(verifier, endpoint.listingKeySpki) -> "signature"
            else -> null
        }
        if (reason != null) {
            FlashProbe.emit(PROBE_REJECT, "reason", reason, "slug", dto.slug.take(MAX_PROBE_SLUG))
            return null
        }
        return OrgListing(dto.slug, dto.name, dto.description, dto.hubUrl, dto.rootFingerprint, dto.logoSha256)
    }

    public companion object {
        public const val PAGE_SIZE: Int = 20
        public const val MAX_PAGE_SIZE: Int = 50

        /** The master refuses a longer `q` with 400 (§8.2). */
        public const val MAX_QUERY_CHARS: Int = 64

        /** How far a signed entry may be from this device's clock (§11.2). */
        public const val MAX_ENTRY_AGE_MS: Long = 24L * 60 * 60 * 1000

        /** The master stores at most 1 MiB per logo (§10.7). */
        public const val MAX_LOGO_BYTES: Int = 1024 * 1024
        public const val PROBE_REJECT: String = "master.list.reject"
        private const val DEFAULT_RETRY_SECONDS = 60
        private const val MAX_PROBE_SLUG = 32

        internal fun sha256Hex(bytes: ByteArray): String = HubFileHasher().also { it.update(bytes) }.digestHex()
    }
}
