package com.transfer.flash.server.calls

import com.transfer.flash.server.http.TokenBucketLimiter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.slf4j.LoggerFactory
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.time.Duration

/**
 * Every request the server makes to Cloudflare goes through this class (INTERNET-CALLS-CLOUDFLARE-PLAN §2, ADR-398): one shared
 * JDK [HttpClient] (connect timeout 3 s), a per-request timeout (5 s), a retry budget, and one probe line per attempt:
 *
 * `cf.api op=<op> status=<code> ms=<n> [key=<first 6 characters of the key id>]`
 *
 * `status=0` is a request that got no HTTP answer (`error=timeout` or `error=io`). The probe never carries a URL (the TURN key id
 * is in the path), a header, a body or an exception message: a token cannot reach the log through here.
 *
 * Endpoints (checked 2026-12-10 against developers.cloudflare.com, recorded in ADR-398):
 * - `POST https://rtc.live.cloudflare.com/v1/turn/keys/{keyId}/credentials/generate-ice-servers`, bearer = the TURN key's API
 *   token, body `{"ttl": <seconds>}`, success `201` with `{"iceServers": [...]}` (*verified*, Realtime TURN "Generate credentials").
 * - `POST /client/v4/accounts/{account_id}/calls/turn_keys`, body `{"name": ...}`, success `201`, `result.uid` (32 characters)
 *   and `result.secret` (64 characters, the key's bearer token) (*verified*, API reference "Create a TURN key"; an SDK summary
 *   calls the secret `key`, so [CloudflareJson.parseCreatedKey] accepts both).
 * - `GET /client/v4/accounts/{account_id}/calls/turn_keys`, success `200`, `result: [{uid, name, created, modified}]`
 *   (*verified*; pagination is not documented for the raw API, *unverified*: a pool account holds a few keys).
 * - `DELETE /client/v4/accounts/{account_id}/calls/turn_keys/{key_id}`, success `200` (*verified*).
 * - `POST /client/v4/graphql`, body `{"query": "...", "variables": {...}}` (*verified*, GraphQL API "Querying basics").
 *
 * Only idempotent calls are retried, at most [maxAttempts] in all, and only while [retryBudget] has a token: a Cloudflare outage
 * costs one extra request per call at most, never a storm. Creating a TURN key is never retried (a lost answer would leave a
 * second key; the daily reconcile removes an orphan, §4.5).
 */
public class CloudflareApi(
    private val http: HttpClient = sharedClient,
    private val rtcBase: String = RTC_BASE,
    private val apiBase: String = API_BASE,
    private val requestTimeout: Duration = REQUEST_TIMEOUT,
    private val maxAttempts: Int = 2,
    private val retryBudget: TokenBucketLimiter = TokenBucketLimiter(capacity = 10, refillPerSecond = 10.0 / 60.0),
) {
    /** One answer: [status] is the HTTP status, or 0 with [error] `timeout` or `io` when no answer came. */
    public class Response(public val status: Int, public val body: String, public val error: String? = null) {
        public val ok: Boolean get() = status in 200..299

        /** What the console and the account row show: the HTTP status, or the transport error. Never a body. */
        public val code: String get() = if (status == 0) (error ?: "io") else status.toString()

        override fun toString(): String = "Response(status=$code)"
    }

    /** `generate-ice-servers` for one TURN key ([keyId] and its API token [keyToken]). Retried once on a timeout or a 5xx. */
    public suspend fun generateIceServers(keyId: String, keyToken: String, ttlSeconds: Long): Response {
        if (!isSafeId(keyId) || !isSafeToken(keyToken)) return refusedLocally("turn")
        val body = buildJsonObject { put("ttl", ttlSeconds) }.toString()
        val request = post("$rtcBase/v1/turn/keys/$keyId/credentials/generate-ice-servers", keyToken, body)
        return send("turn", request, retry = true, keyHint = keyId.take(6))
    }

    /** Creates a TURN key named [name] in [accountId]. Never retried. */
    public suspend fun createTurnKey(accountId: String, token: String, name: String): Response {
        if (!isAccountId(accountId) || !isSafeToken(token)) return refusedLocally("turn_key.create")
        val body = buildJsonObject { put("name", name) }.toString()
        return send("turn_key.create", post("$apiBase/accounts/$accountId/calls/turn_keys", token, body), retry = false)
    }

    public suspend fun deleteTurnKey(accountId: String, token: String, uid: String): Response {
        if (!isAccountId(accountId) || !isSafeToken(token) || !isSafeId(uid)) return refusedLocally("turn_key.delete")
        val request = builder("$apiBase/accounts/$accountId/calls/turn_keys/$uid", token).DELETE().build()
        return send("turn_key.delete", request, retry = true, keyHint = uid.take(6))
    }

    public suspend fun listTurnKeys(accountId: String, token: String): Response {
        if (!isAccountId(accountId) || !isSafeToken(token)) return refusedLocally("turn_key.list")
        val request = builder("$apiBase/accounts/$accountId/calls/turn_keys", token).GET().build()
        return send("turn_key.list", request, retry = true)
    }

    /** One GraphQL Analytics query. Read-only, so it is retried once like the other reads. */
    public suspend fun graphql(token: String, query: String, variables: JsonObject): Response {
        if (!isSafeToken(token)) return refusedLocally("graphql")
        val body = buildJsonObject {
            put("query", query)
            put("variables", variables)
        }.toString()
        return send("graphql", post("$apiBase/graphql", token, body), retry = true)
    }

    // ---- Realtime SFU Connection API (C3, ADR-398; verified 2026-12-13 against realtime-api-2024-05-21.yaml) ----

    /**
     * `POST /v1/apps/{appId}/sessions/new` with NO request body (verified against OpenAPI schema 2026-12-13).
     * Never retried: repeating creates a second session even when `correlationId` is supplied.
     */
    public suspend fun sfuCreateSession(appId: String, appSecret: String, correlationId: String? = null): Response {
        if (!isSafeId(appId) || !isSafeToken(appSecret)) return refusedLocally("sfu.session.new")
        val suffix = correlationId?.takeIf { isSafeId(it) }?.let { "?correlationId=$it" }.orEmpty()
        val request = builder("$rtcBase/v1/apps/$appId/sessions/new$suffix", appSecret)
            .POST(HttpRequest.BodyPublishers.noBody())
            .build()
        return send("sfu.session.new", request, retry = false, keyHint = appId.take(6))
    }

    /** `POST /v1/apps/{appId}/sessions/{sessionId}/tracks/new` (local publish or remote subscribe). Never retried. */
    public suspend fun sfuTracksNew(appId: String, appSecret: String, sessionId: String, bodyJson: String): Response {
        if (!isSafeId(appId) || !isSafeToken(appSecret) || !isSafeSfuSessionId(sessionId)) return refusedLocally("sfu.tracks.new")
        val request = post("$rtcBase/v1/apps/$appId/sessions/$sessionId/tracks/new", appSecret, bodyJson)
        return send("sfu.tracks.new", request, retry = false, keyHint = appId.take(6))
    }

    /** `PUT /v1/apps/{appId}/sessions/{sessionId}/renegotiate` (submit local SDP answer). Never retried. */
    public suspend fun sfuRenegotiate(appId: String, appSecret: String, sessionId: String, bodyJson: String): Response {
        if (!isSafeId(appId) || !isSafeToken(appSecret) || !isSafeSfuSessionId(sessionId)) return refusedLocally("sfu.renegotiate")
        val request = put("$rtcBase/v1/apps/$appId/sessions/$sessionId/renegotiate", appSecret, bodyJson)
        return send("sfu.renegotiate", request, retry = false, keyHint = appId.take(6))
    }

    /** `PUT /v1/apps/{appId}/sessions/{sessionId}/tracks/close` (close tracks by mid). Never retried. */
    public suspend fun sfuTracksClose(appId: String, appSecret: String, sessionId: String, bodyJson: String): Response {
        if (!isSafeId(appId) || !isSafeToken(appSecret) || !isSafeSfuSessionId(sessionId)) return refusedLocally("sfu.tracks.close")
        val request = put("$rtcBase/v1/apps/$appId/sessions/$sessionId/tracks/close", appSecret, bodyJson)
        return send("sfu.tracks.close", request, retry = false, keyHint = appId.take(6))
    }

    /** `GET /v1/apps/{appId}/sessions/{sessionId}` (read-only session state inspection). */
    public suspend fun sfuGetSession(appId: String, appSecret: String, sessionId: String): Response {
        if (!isSafeId(appId) || !isSafeToken(appSecret) || !isSafeSfuSessionId(sessionId)) return refusedLocally("sfu.session.get")
        val request = builder("$rtcBase/v1/apps/$appId/sessions/$sessionId", appSecret).GET().build()
        return send("sfu.session.get", request, retry = true, keyHint = appId.take(6))
    }

    private fun builder(url: String, bearer: String): HttpRequest.Builder =
        HttpRequest.newBuilder(URI.create(url))
            .timeout(requestTimeout)
            .header("Authorization", "Bearer $bearer")
            .header("Accept", "application/json")

    private fun post(url: String, bearer: String, json: String): HttpRequest =
        builder(url, bearer).header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json)).build()

    private fun put(url: String, bearer: String, json: String): HttpRequest =
        builder(url, bearer).header("Content-Type", "application/json").PUT(HttpRequest.BodyPublishers.ofString(json)).build()

    private suspend fun send(op: String, request: HttpRequest, retry: Boolean, keyHint: String? = null): Response = withContext(Dispatchers.IO) {
        var attempt = 0
        var result: Response
        do {
            attempt++
            val started = System.nanoTime()
            result = try {
                val answer = http.send(request, HttpResponse.BodyHandlers.ofString())
                val text = answer.body().orEmpty()
                Response(answer.statusCode(), if (text.length > MAX_BODY_CHARS) "" else text)
            } catch (_: HttpTimeoutException) {
                Response(0, "", "timeout")
            } catch (_: IOException) {
                Response(0, "", "io")
            }
            val ms = (System.nanoTime() - started) / 1_000_000L
            val extra = buildString {
                if (result.status == 0) append(" error=").append(result.error)
                if (keyHint != null) append(" key=").append(keyHint)
                if (attempt > 1) append(" attempt=").append(attempt)
            }
            if (result.ok) log.info("cf.api op={} status={} ms={}{}", op, result.status, ms, extra)
            else log.warn("cf.api op={} status={} ms={}{}", op, result.status, ms, extra)
            // A request refused before it was sent ("invalid") is never retried; it would fail the same way.
            val transient = (result.status == 0 && result.error != "invalid") || result.status == 429 || result.status in 500..599
            val again = retry && transient && attempt < maxAttempts && retryBudget.tryAcquire(BUDGET_KEY)
        } while (again)
        result
    }

    private fun refusedLocally(op: String): Response {
        // A malformed id or token never leaves the process: it would build a wrong URL or a header the JDK refuses.
        log.warn("cf.api op={} status=0 error=invalid", op)
        return Response(0, "", "invalid")
    }

    public companion object {
        public const val RTC_BASE: String = "https://rtc.live.cloudflare.com"
        public const val API_BASE: String = "https://api.cloudflare.com/client/v4"
        public val CONNECT_TIMEOUT: Duration = Duration.ofSeconds(3)
        public val REQUEST_TIMEOUT: Duration = Duration.ofSeconds(5)

        /** No Cloudflare answer this server reads is anywhere near this; a longer one is treated as unreadable. */
        public const val MAX_BODY_CHARS: Int = 1_048_576
        private const val BUDGET_KEY = "cloudflare"
        private val log = LoggerFactory.getLogger(CloudflareApi::class.java)

        /** The one client of the process (§4.1 step 3): HTTP/1.1 or 2 as negotiated, redirects never followed. */
        public val sharedClient: HttpClient by lazy {
            HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).followRedirects(HttpClient.Redirect.NEVER).build()
        }

        private val SAFE_ID = Regex("^[A-Za-z0-9_-]{1,64}$")
        private val SAFE_SFU_SESSION_ID = Regex("^[A-Za-z0-9_-]{1,128}$")
        private val ACCOUNT_ID = Regex("^[0-9a-f]{32}$")
        private val SAFE_TOKEN = Regex("^[\\x21-\\x7E]{8,512}$")

        /** A TURN key id, SFU app id, or uid that is safe in a URL path. */
        public fun isSafeId(id: String): Boolean = SAFE_ID.matches(id)

        /** A Cloudflare Realtime SFU session id that is safe in a URL path. */
        public fun isSafeSfuSessionId(id: String): Boolean = SAFE_SFU_SESSION_ID.matches(id)

        /** A Cloudflare account id: 32 lower-case hex characters. */
        public fun isAccountId(id: String): Boolean = ACCOUNT_ID.matches(id)

        /** A bearer token: 8..512 visible ASCII characters, no spaces (anything else would break the header). */
        public fun isSafeToken(token: String): Boolean = SAFE_TOKEN.matches(token)
    }
}
