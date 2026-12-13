package com.transfer.flash.server.master

import com.sun.net.httpserver.HttpServer
import com.transfer.flash.server.calls.CloudflareApi
import java.net.InetSocketAddress
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * A stateful stand-in for the parts of Cloudflare's v4 API the pool uses (INTERNET-CALLS-CLOUDFLARE-PLAN §4.5, §5), on the JDK's
 * `com.sun.net.httpserver`: TURN keys per account (create, list, delete), GraphQL usage, and `generate-ice-servers`. The
 * answer shapes are those of the Cloudflare documentation (ADR-398), not recorded live responses.
 *
 * Written without a build, not compiled or run.
 */
class FakeCloudflareAccounts(private val clockMs: () -> Long) : AutoCloseable {
    class Key(val account: String, val uid: String, val name: String, val secret: String, val createdAtMs: Long)
    class Call(val method: String, val path: String, val authorization: String?, val body: String)

    val keys: MutableMap<String, Key> = ConcurrentHashMap()
    val calls: MutableList<Call> = CopyOnWriteArrayList()

    /** Tokens that may create/delete/list TURN keys, and tokens that may read analytics. */
    val turnTokens: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val analyticsTokens: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Key names whose creation answers 500 (a crash or an outage at the worst moment). */
    val failCreateFor: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** GraphQL answer per account id; the default is an empty usage list. */
    val usage: MutableMap<String, Pair<Int, String>> = ConcurrentHashMap()

    private val counter = AtomicInteger()
    private val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "fake-cloudflare-accounts").apply { isDaemon = true } }

    init {
        server.createContext("/") { ex ->
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            val auth = ex.requestHeaders.getFirst("Authorization")
            val path = ex.requestURI.path
            calls += Call(ex.requestMethod, path, auth, body)
            val token = auth?.removePrefix("Bearer ").orEmpty()
            val (status, answer) = route(ex.requestMethod, path, token, body)
            val bytes = answer.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) ex.responseBody.use { it.write(bytes) }
            ex.close()
        }
        server.executor = pool
        server.start()
    }

    private fun route(method: String, path: String, token: String, body: String): Pair<Int, String> {
        val keyPath = Regex("^/client/v4/accounts/([0-9a-f]{32})/calls/turn_keys(?:/([A-Za-z0-9_-]+))?$").find(path)
        if (keyPath != null) {
            if (token !in turnTokens) return 403 to """{"success":false,"errors":[{"code":10000,"message":"Authentication error"}],"result":null}"""
            val account = keyPath.groupValues[1]
            val uid = keyPath.groupValues[2]
            return when {
                method == "POST" && uid.isEmpty() -> {
                    val name = Regex("\"name\"\\s*:\\s*\"([^\"]*)\"").find(body)?.groupValues?.get(1).orEmpty()
                    if (name in failCreateFor) return 500 to """{"success":false,"errors":[{"code":1001,"message":"x"}]}"""
                    val n = counter.incrementAndGet()
                    val key = Key(account, "%032x".format(n), name, "secret-${n}-0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUV", clockMs())
                    keys[key.uid] = key
                    201 to """{"success":true,"errors":[],"messages":[],"result":{"created":"${Instant.ofEpochMilli(key.createdAtMs)}","modified":"${Instant.ofEpochMilli(key.createdAtMs)}","name":"$name","secret":"${key.secret}","uid":"${key.uid}"}}"""
                }
                method == "GET" && uid.isEmpty() -> {
                    val items = keys.values.filter { it.account == account }.joinToString(",") {
                        """{"created":"${Instant.ofEpochMilli(it.createdAtMs)}","modified":"${Instant.ofEpochMilli(it.createdAtMs)}","name":"${it.name}","uid":"${it.uid}"}"""
                    }
                    200 to """{"success":true,"errors":[],"messages":[],"result":[$items]}"""
                }
                method == "DELETE" && uid.isNotEmpty() -> {
                    val removed = keys[uid]?.takeIf { it.account == account }?.also { keys.remove(uid) }
                    if (removed == null) 404 to """{"success":false,"errors":[{"code":10404,"message":"not found"}]}"""
                    else 200 to """{"success":true,"errors":[],"messages":[],"result":{"uid":"$uid"}}"""
                }
                else -> 405 to "{}"
            }
        }
        if (path == "/client/v4/graphql" && method == "POST") {
            if (token !in analyticsTokens) {
                return 200 to """{"data":null,"errors":[{"message":"not authorized for that account","path":["viewer","accounts"]}]}"""
            }
            val account = Regex("\"accountTag\"\\s*:\\s*\"([0-9a-f]{32})\"").find(body)?.groupValues?.get(1).orEmpty()
            return usage[account] ?: (200 to usageBody())
        }
        val turn = Regex("^/v1/turn/keys/([A-Za-z0-9_-]+)/credentials/generate-ice-servers$").find(path)
        if (turn != null && method == "POST") {
            val key = keys[turn.groupValues[1]]
            if (key == null || token != key.secret) return 401 to "{}"
            return 201 to """{"iceServers":[{"urls":["stun:stun.cloudflare.com:3478"]},{"urls":["turn:turn.cloudflare.com:3478?transport=udp"],"username":"u-${key.uid.takeLast(4)}","credential":"c"}]}"""
        }
        return 404 to "{}"
    }

    fun api(): CloudflareApi = CloudflareApi(
        rtcBase = "http://127.0.0.1:${server.address.port}",
        apiBase = "http://127.0.0.1:${server.address.port}/client/v4",
        requestTimeout = Duration.ofSeconds(2),
        maxAttempts = 1,
    )

    /** Adds a key as if created earlier (the crash cases of §4.5). */
    fun addKey(account: String, name: String, createdAtMs: Long): Key {
        val n = counter.incrementAndGet()
        return Key(account, "%032x".format(n), name, "secret-$n-0123456789abcdefghijklmnopqrstuvwxyz", createdAtMs).also { keys[it.uid] = it }
    }

    override fun close() {
        server.stop(0)
        pool.shutdownNow()
    }

    companion object {
        const val ACCOUNT_1 = "0123456789abcdef0123456789abcdef"
        const val ACCOUNT_2 = "fedcba9876543210fedcba9876543210"
        const val TOKEN_1 = "cf-token-one-0123456789abcdefghijklmnopqrstuvwxyzABCD"
        const val TOKEN_2 = "cf-token-two-0123456789abcdefghijklmnopqrstuvwxyzABCD"

        /** `callsTurnUsageAdaptiveGroups` grouped by key id, in the shape of the docs' "Top TURN keys by egress" example. */
        fun usageBody(vararg rows: Triple<String, Long, Long>): String {
            val groups = rows.joinToString(",") { (key, egress, ingress) ->
                """{"dimensions":{"keyId":"$key"},"sum":{"egressBytes":$egress,"ingressBytes":$ingress}}"""
            }
            return """{"data":{"viewer":{"accounts":[{"callsTurnUsageAdaptiveGroups":[$groups]}]}},"errors":null}"""
        }
    }
}
