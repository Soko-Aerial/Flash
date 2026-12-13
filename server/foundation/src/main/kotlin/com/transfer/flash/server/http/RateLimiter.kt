package com.transfer.flash.server.http

import java.util.concurrent.ConcurrentHashMap

/**
 * Token-bucket rate limiter keyed by an arbitrary string (client IP, principal, admin username), for the endpoints an
 * unauthenticated caller can reach (SEC-09: the auth routes, the enrol routes, admin login).
 *
 * The map is BOUNDED: idle buckets expire after [idleTtlMs] and, if the map is still full, new keys share one
 * `overflow` bucket instead of growing memory (an attacker rotating keys therefore gets throttled together, not
 * unlimited service). [clock] is injectable so tests do not sleep.
 */
class TokenBucketLimiter(
    private val capacity: Int,
    private val refillPerSecond: Double,
    private val maxKeys: Int = 10_000,
    private val idleTtlMs: Long = 10 * 60 * 1000L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    init {
        require(capacity > 0) { "capacity must be positive" }
        require(refillPerSecond > 0.0) { "refill rate must be positive" }
    }

    private class Bucket(var tokens: Double, var updatedAt: Long)

    private val buckets = ConcurrentHashMap<String, Bucket>()

    /** True when one more request from [key] is allowed (and consumes a token). */
    fun tryAcquire(key: String, cost: Int = 1): Boolean {
        val now = clock()
        val bucket = bucketFor(key, now)
        synchronized(bucket) {
            refill(bucket, now)
            if (bucket.tokens >= cost) {
                bucket.tokens -= cost
                return true
            }
            return false
        }
    }

    /** Seconds until [key] has a token again (at least 1), for the `Retry-After` header. */
    fun retryAfterSeconds(key: String): Long {
        val now = clock()
        val bucket = buckets[key] ?: return 1L
        synchronized(bucket) {
            refill(bucket, now)
            val missing = 1.0 - bucket.tokens
            return if (missing <= 0.0) 1L else kotlin.math.ceil(missing / refillPerSecond).toLong().coerceAtLeast(1L)
        }
    }

    /** Removes idle buckets. Called by a timer and opportunistically when the map is full. */
    fun sweep() {
        val now = clock()
        buckets.entries.removeIf { now - it.value.updatedAt > idleTtlMs }
    }

    val size: Int get() = buckets.size

    private fun bucketFor(key: String, now: Long): Bucket {
        buckets[key]?.let { return it }
        if (buckets.size >= maxKeys) sweep()
        val effective = if (buckets.size >= maxKeys) OVERFLOW_KEY else key
        return buckets.computeIfAbsent(effective) { Bucket(capacity.toDouble(), now) }
    }

    private fun refill(bucket: Bucket, now: Long) {
        val elapsed = (now - bucket.updatedAt).coerceAtLeast(0L)
        if (elapsed > 0) {
            bucket.tokens = minOf(capacity.toDouble(), bucket.tokens + elapsed / 1000.0 * refillPerSecond)
            bucket.updatedAt = now
        }
    }

    private companion object {
        const val OVERFLOW_KEY = "\u0000overflow"
    }
}

/**
 * The named limiters of the hub with their default budgets, so a route asks one object (`limits.enroll.tryAcquire(ip)`)
 * and a test can replace the whole set.
 */
class HubRateLimits(
    clock: () -> Long = System::currentTimeMillis,
    /** Per client IP on `/auth/challenge` and `GET /api/v1/hub`: a burst of 30, then 1 per second. */
    val auth: TokenBucketLimiter = TokenBucketLimiter(30, 1.0, clock = clock),
    /**
     * Per device id on `/auth/verify` (AUTH-01, ADR-222): burst 5, then 1 per 5 s. A verify must present a nonce only `/challenge` can mint, so
     * it is not the anonymous surface the per-IP bucket protects; keying it by device removes the thundering herd of a hub restart behind one
     * office address (about 200 devices) without widening the brute-force surface. A body with no parsable device id falls back to the IP.
     */
    val verify: TokenBucketLimiter = TokenBucketLimiter(5, 1.0 / 5.0, clock = clock),
    /**
     * Per client IP on `/auth/verify`, a generous ceiling over [verify]: burst 600, then 20 per second. It holds a campus-sized building
     * re-authenticating at once and still stops one address from burning signature checks with an endless stream of made-up device ids.
     */
    val verifyIp: TokenBucketLimiter = TokenBucketLimiter(600, 20.0, clock = clock),
    /** Per client IP on `/enroll`, `/enroll/renew` and the landing page: burst 10, then 1 every 6 s. */
    val enroll: TokenBucketLimiter = TokenBucketLimiter(10, 1.0 / 6.0, clock = clock),
    /** Per client IP on admin login / setup: burst 8, then 1 every 15 s. */
    val adminLogin: TokenBucketLimiter = TokenBucketLimiter(8, 1.0 / 15.0, clock = clock),
    /** Per authenticated principal on directory and device routes: burst 120, then 10 per second. */
    val principal: TokenBucketLimiter = TokenBucketLimiter(120, 10.0, clock = clock),
    /** Per client IP for requests that carry no valid bearer token on protected routes: burst 20, then 1 per second. */
    val unauthenticated: TokenBucketLimiter = TokenBucketLimiter(20, 1.0, clock = clock),
    /** Per device on `PUT|DELETE /device/sealing-key`: burst 5, then 1 every 30 s (a key changes rarely; ADR-124). */
    val sealingKey: TokenBucketLimiter = TokenBucketLimiter(5, 1.0 / 30.0, clock = clock),
    /**
     * Per authenticated device on `GET /api/v1/directory/sync`: burst 60, then 1 per second. A full sync of 20,000 members is
     * 40 pages of 500, and a rejected page restarts the whole sync (the client stages all pages first), so the burst must
     * hold one complete sync (verifier defect 3, ORGT-U56). Steady-state polling is still bounded to 60 pages a minute.
     */
    val directorySync: TokenBucketLimiter = TokenBucketLimiter(60, 1.0, clock = clock),
    /** Per authenticated device on `GET /api/v1/directory/people*`: burst 30, then 1 per 2 s (30/min, A2 §3.3). */
    val directoryPeople: TokenBucketLimiter = TokenBucketLimiter(30, 0.5, clock = clock),
    /** Per poster on POST/PUT /api/v1/announcements and on pin/unpin: burst 5, then 5 per minute (Plan A3 §3.3). */
    val announcementPost: TokenBucketLimiter = TokenBucketLimiter(5, 5.0 / 60.0, clock = clock),
    /** Per authenticated device on `GET /api/v1/announcements` (feed/search/single item): burst 60, then 1 per second. */
    val announcementRead: TokenBucketLimiter = TokenBucketLimiter(60, 1.0, clock = clock),
    /**
     * Per device on `POST /api/v1/files`, chunk PUTs, complete and cancel: burst 120, then 20 per second (ADR-215). At a
     * 1 MiB chunk that is ~20 MiB/s, comfortably above a phone's uplink while still stopping a runaway loop.
     */
    val fileWrite: TokenBucketLimiter = TokenBucketLimiter(120, 20.0, clock = clock),
    /** Per device on `GET /api/v1/files...`: burst 240, then 40 per second (a 50 MB file is 50 chunk reads). */
    val fileRead: TokenBucketLimiter = TokenBucketLimiter(240, 40.0, clock = clock),
    /** Per authenticated device on `POST /api/v1/groups/join-links*`: burst 20, then 1 every 3 s. */
    val joinLinks: TokenBucketLimiter = TokenBucketLimiter(20, 1.0 / 3.0, clock = clock),
    /** Per authenticated device on `PUT /api/v1/device/name`: burst 10, then 10 per minute. */
    val deviceName: TokenBucketLimiter = TokenBucketLimiter(10, 10.0 / 60.0, clock = clock),
    /**
     * Join requests (MASTER-MULTITENANT-PLAN §9.2), per client address on `POST /api/v1/org-join-requests`: 5 per hour. The slow
     * buckets below keep an idle key until it has fully refilled, so the sweep never hands back a budget early.
     */
    val orgJoinCreateIp: TokenBucketLimiter = TokenBucketLimiter(5, 5.0 / HOUR_S, idleTtlMs = HOUR_MS, clock = clock),
    /** Per `deviceId` on the same route: 3 per day. */
    val orgJoinCreateDevice: TokenBucketLimiter = TokenBucketLimiter(3, 3.0 / DAY_S, idleTtlMs = DAY_MS, clock = clock),
    /** Per request id on `GET /api/v1/org-join-requests/{id}`: 120 per hour. */
    val orgJoinPoll: TokenBucketLimiter = TokenBucketLimiter(120, 120.0 / HOUR_S, idleTtlMs = HOUR_MS, clock = clock),
    /** Per request id on `DELETE /api/v1/org-join-requests/{id}`: 30 per hour, separate so polling cannot starve Cancel. */
    val orgJoinCancel: TokenBucketLimiter = TokenBucketLimiter(30, 30.0 / HOUR_S, idleTtlMs = HOUR_MS, clock = clock),
    /** Per client IP on `GET|DELETE /api/v1/org-join-requests/{id}`: 600 per hour, stopping random-id floods. */
    val orgJoinPollIp: TokenBucketLimiter = TokenBucketLimiter(600, 600.0 / HOUR_S, idleTtlMs = HOUR_MS, clock = clock),
    /**
     * Per lower-cased address on `POST /admin/api/v1/password/forgot` (MASTER-MULTITENANT-PLAN §10.6.3): 3 per hour, counted for
     * addresses with no account too, so the bucket says nothing about whether one exists.
     */
    val consoleForgotEmail: TokenBucketLimiter = TokenBucketLimiter(3, 3.0 / HOUR_S, idleTtlMs = HOUR_MS, clock = clock),
    /** Per client IP on the same route: 10 per hour. */
    val consoleForgotIp: TokenBucketLimiter = TokenBucketLimiter(10, 10.0 / HOUR_S, idleTtlMs = HOUR_MS, clock = clock),
    /**
     * Per authenticated device on `GET /api/v1/calls/ice-config` (INTERNET-CALLS-CLOUDFLARE-PLAN §4.3): burst 30, then 1 every 2 s.
     * A cache miss there can cost a Cloudflare request, so a looping client is refused before it reaches Cloudflare.
     */
    val callIce: TokenBucketLimiter = TokenBucketLimiter(30, 0.5, clock = clock),
    /**
     * Per authenticated device on `/api/v1/calls/{callId}/sfu/...` (INTERNET-CALLS-CLOUDFLARE-PLAN §6.2): burst 120, then 4/s.
     * Covers group call setup, visible-tile subscription swaps, and reconnects while throttling abuse before Cloudflare.
     */
    val callSfu: TokenBucketLimiter = TokenBucketLimiter(120, 4.0, clock = clock),
) {
    fun sweepAll() {
        auth.sweep(); verify.sweep(); verifyIp.sweep(); enroll.sweep(); adminLogin.sweep(); principal.sweep(); unauthenticated.sweep(); sealingKey.sweep(); directorySync.sweep(); directoryPeople.sweep(); announcementPost.sweep(); announcementRead.sweep(); fileWrite.sweep(); fileRead.sweep(); joinLinks.sweep(); deviceName.sweep()
        orgJoinCreateIp.sweep(); orgJoinCreateDevice.sweep(); orgJoinPoll.sweep(); orgJoinCancel.sweep(); orgJoinPollIp.sweep(); consoleForgotEmail.sweep(); consoleForgotIp.sweep(); callIce.sweep(); callSfu.sweep()
    }

    companion object {
        private const val HOUR_S = 3_600.0
        private const val DAY_S = 86_400.0
        private const val HOUR_MS = 3_600_000L
        private const val DAY_MS = 86_400_000L

        /** Effectively unlimited, for tests that are not about rate limiting. */
        fun unlimited(): HubRateLimits {
            fun big() = TokenBucketLimiter(1_000_000, 1_000_000.0)
            return HubRateLimits(
                auth = big(),
                verify = big(),
                verifyIp = big(),
                enroll = big(),
                adminLogin = big(),
                principal = big(),
                unauthenticated = big(),
                sealingKey = big(),
                directorySync = big(),
                directoryPeople = big(),
                announcementPost = big(),
                announcementRead = big(),
                fileWrite = big(),
                fileRead = big(),
                joinLinks = big(),
                deviceName = big(),
                orgJoinCreateIp = big(),
                orgJoinCreateDevice = big(),
                orgJoinPoll = big(),
                orgJoinCancel = big(),
                orgJoinPollIp = big(),
                consoleForgotEmail = big(),
                consoleForgotIp = big(),
                callIce = big(),
                callSfu = big(),
            )
        }
    }
}
