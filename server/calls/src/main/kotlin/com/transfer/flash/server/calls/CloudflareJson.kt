@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.server.calls

import com.transfer.flash.core.hubprotocol.rest.HubIceServerDto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant

/** The ICE servers Cloudflare gave, after validation, and how many URLs or entries were dropped. */
public class ParsedIceServers(public val servers: List<HubIceServerDto>, public val dropped: Int)

/** A TURN key Cloudflare created: [uid] identifies it, [secret] is its bearer token (never logged, sealed at once). */
public class CreatedTurnKey(public val uid: String, public val secret: String) {
    override fun toString(): String = "CreatedTurnKey(uid=${uid.take(6)}…)"
}

/** One key of `GET .../turn_keys`; [createdAtMs] is null when Cloudflare's `created` could not be read. */
public data class TurnKeyInfo(val uid: String, val name: String, val createdAtMs: Long?)

/** One row of `callsTurnUsageAdaptiveGroups` grouped by `keyId`. */
public data class KeyUsage(val keyId: String, val egressBytes: Long, val ingressBytes: Long)

/** Aggregated SFU bandwidth usage parsed from Cloudflare GraphQL (`callsUsageAdaptiveGroups` / `accountCallsUsageAdaptiveGroups`, *reported*). */
public data class SfuUsageSummary(val egressBytes: Long, val ingressBytes: Long)

/**
 * Readers for Cloudflare's answers (INTERNET-CALLS-CLOUDFLARE-PLAN §4.1, §4.5, §5). Each returns null for an answer it cannot
 * read, never throws, and never puts any part of the body into a message: the caller logs the status only.
 *
 * Field names were read from the Cloudflare documentation on 2026-12-10 (ADR-398): `iceServers[].urls|username|credential`,
 * `result.uid|secret`, `result[].uid|name|created`, `errors[].code`, and
 * `data.viewer.accounts[].callsTurnUsageAdaptiveGroups[].dimensions.keyId|sum.egressBytes|sum.ingressBytes`.
 */
public object CloudflareJson {
    /** At most this many URLs and entries reach a client (§4.1 step 3). */
    public const val MAX_URLS: Int = 8
    public const val MAX_ENTRIES: Int = 4
    private const val MAX_FIELD_CHARS = 512
    private val SCHEMES = listOf("stun:", "turn:", "turns:")
    private val json = Json { ignoreUnknownKeys = true }

    private fun parse(body: String): JsonElement? =
        if (body.isEmpty() || body.length > CloudflareApi.MAX_BODY_CHARS) null else runCatching { json.parseToJsonElement(body) }.getOrNull()

    private fun JsonElement?.obj(): JsonObject? = this as? JsonObject
    private fun JsonElement?.arr(): JsonArray? = this as? JsonArray
    private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** A byte count: an integer, or a number written with a fraction or an exponent (GraphQL sums can be). Negative is unreadable. */
    private fun JsonElement?.bytes(): Long? {
        val p = this as? JsonPrimitive ?: return null
        if (p is JsonNull || p.isString) return null
        val value = p.content.toBigDecimalOrNull() ?: return null
        if (value.signum() < 0) return null
        return runCatching { value.toBigInteger().longValueExact() }.getOrNull()
    }

    /**
     * `generate-ice-servers`: `iceServers` is an array of entries (the older `credentials/generate` endpoint answered a single
     * object, which is accepted too). `urls` may be a string or an array. Only `stun:`, `turn:` and `turns:` URLs are kept, at
     * most [MAX_URLS] in [MAX_ENTRIES] entries; an entry without credentials gets empty strings, exactly like the hub's own STUN
     * entry. Everything dropped is counted in [ParsedIceServers.dropped].
     */
    public fun parseIceServers(body: String): ParsedIceServers? {
        val root = parse(body).obj() ?: return null
        val raw = when (val ice = root["iceServers"]) {
            is JsonArray -> ice.toList()
            is JsonObject -> listOf(ice)
            else -> return null
        }
        var dropped = 0
        var urlCount = 0
        val out = ArrayList<HubIceServerDto>(MAX_ENTRIES)
        for (element in raw) {
            val entry = element.obj()
            if (entry == null || out.size >= MAX_ENTRIES) {
                dropped += (entry?.let { urlsOf(it)?.size } ?: 1).coerceAtLeast(1)
                continue
            }
            val urls = urlsOf(entry)
            if (urls == null) {
                dropped++
                continue
            }
            val kept = ArrayList<String>(urls.size)
            for (url in urls) {
                val good = url.length <= MAX_FIELD_CHARS && SCHEMES.any { url.startsWith(it, ignoreCase = true) }
                if (good && urlCount < MAX_URLS) {
                    kept += url
                    urlCount++
                } else {
                    dropped++
                }
            }
            if (kept.isEmpty()) continue
            val username = entry["username"].str().orEmpty()
            val credential = entry["credential"].str().orEmpty()
            if (username.length > MAX_FIELD_CHARS || credential.length > MAX_FIELD_CHARS) {
                dropped += kept.size
                urlCount -= kept.size
                continue
            }
            out += HubIceServerDto(urls = kept, username = username, credential = credential)
        }
        return ParsedIceServers(out, dropped)
    }

    /** `urls` as a list of strings: a string is a one-item list; anything else (or a non-string item) is null. */
    private fun urlsOf(entry: JsonObject): List<String>? {
        return when (val urls = entry["urls"]) {
            is JsonPrimitive -> urls.str()?.let { listOf(it.trim()) }
            is JsonArray -> urls.map { it.str()?.trim() ?: return null }
            else -> null
        }
    }

    /** `POST .../turn_keys`: `{"success": true, "result": {"uid": ..., "secret": ...}}`. */
    public fun parseCreatedKey(body: String): CreatedTurnKey? {
        val root = parse(body).obj() ?: return null
        if ((root["success"] as? JsonPrimitive)?.content != "true") return null
        val result = root["result"].obj() ?: return null
        val uid = result["uid"].str() ?: return null
        val secret = result["secret"].str() ?: result["key"].str() ?: return null
        if (!CloudflareApi.isSafeId(uid) || !CloudflareApi.isSafeToken(secret)) return null
        return CreatedTurnKey(uid, secret)
    }

    /** `GET .../turn_keys`: `{"success": true, "result": [{"uid", "name", "created"}]}`. An item it cannot read is skipped. */
    public fun parseKeyList(body: String): List<TurnKeyInfo>? {
        val root = parse(body).obj() ?: return null
        if ((root["success"] as? JsonPrimitive)?.content != "true") return null
        val result = root["result"]
        if (result == null || result is JsonNull) return emptyList()
        return result.arr()?.mapNotNull { item ->
            val o = item.obj() ?: return@mapNotNull null
            val uid = o["uid"].str()?.takeIf { CloudflareApi.isSafeId(it) } ?: return@mapNotNull null
            val created = o["created"].str()?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
            TurnKeyInfo(uid, o["name"].str().orEmpty(), created)
        }
    }

    /** The first `errors[].code` of a v4 API answer, for the console's "({code})"; null when there is none. */
    public fun errorCode(body: String): Int? =
        parse(body).obj()?.get("errors").arr()?.firstOrNull().obj()?.get("code")?.let { (it as? JsonPrimitive)?.content?.toIntOrNull() }

    /**
     * A GraphQL answer of `callsTurnUsageAdaptiveGroups` grouped by `keyId`. Null when it cannot be read or carries `errors`
     * (GraphQL reports a refused query, including a token without Account Analytics, as HTTP 200 with `errors`).
     * An account with no traffic answers an empty list.
     */
    public fun parseUsage(body: String): List<KeyUsage>? {
        val root = parse(body).obj() ?: return null
        val errors = root["errors"]
        if (errors != null && errors !is JsonNull && (errors.arr()?.isNotEmpty() != false)) return null
        val accounts = root["data"].obj()?.get("viewer").obj()?.get("accounts").arr() ?: return null
        val out = ArrayList<KeyUsage>()
        for (account in accounts) {
            val groups = account.obj()?.get("callsTurnUsageAdaptiveGroups").arr() ?: return null
            for (group in groups) {
                val g = group.obj() ?: return null
                val keyId = g["dimensions"].obj()?.get("keyId").str() ?: return null
                val sum = g["sum"].obj() ?: return null
                val egress = sum["egressBytes"].bytes() ?: return null
                val ingress = sum["ingressBytes"]?.let { it.bytes() ?: return null } ?: 0L
                out += KeyUsage(keyId, egress, ingress)
            }
        }
        return out
    }

    /** True when a GraphQL answer is readable and has no `errors`: the account-verification query only needs that. */
    public fun isGraphqlOk(body: String): Boolean = parseUsage(body) != null

    /**
     * Parses a Cloudflare SFU GraphQL usage response (dataset `callsUsageAdaptiveGroups` or
     * `accountCallsUsageAdaptiveGroups`, *reported* — no official `/realtime/sfu/analytics/` doc exists as of 2026-12-13).
     * Returns null when unreadable or when GraphQL returned `errors`, so TURN analytics are never disturbed.
     */
    public fun parseSfuUsage(body: String): SfuUsageSummary? {
        val root = parse(body).obj() ?: return null
        val errors = root["errors"]
        if (errors != null && errors !is JsonNull && (errors.arr()?.isNotEmpty() != false)) return null
        val accounts = root["data"].obj()?.get("viewer").obj()?.get("accounts").arr() ?: return null
        var egressTotal = 0L
        var ingressTotal = 0L
        for (account in accounts) {
            val accObj = account.obj() ?: return null
            val groups = (accObj["callsUsageAdaptiveGroups"] ?: accObj["accountCallsUsageAdaptiveGroups"]).arr() ?: return null
            for (group in groups) {
                val sum = group.obj()?.get("sum").obj() ?: return null
                val egress = sum["egressBytes"].bytes() ?: return null
                val ingress = sum["ingressBytes"]?.let { it.bytes() ?: return null } ?: 0L
                egressTotal = if (Long.MAX_VALUE - egressTotal < egress) Long.MAX_VALUE else egressTotal + egress
                ingressTotal = if (Long.MAX_VALUE - ingressTotal < ingress) Long.MAX_VALUE else ingressTotal + ingress
            }
        }
        return SfuUsageSummary(egressBytes = egressTotal, ingressBytes = ingressTotal)
    }
}
