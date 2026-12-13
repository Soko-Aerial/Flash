package com.transfer.flash.server.calls

import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.ConcurrentHashMap

/**
 * The credential cache of INTERNET-CALLS-CLOUDFLARE-PLAN §4.1 step 4. Cloudflare credentials cost an API request each, so:
 * - an issue is reused while more than half of its lifetime is left (the lifetime is measured from when it was stored);
 * - at most [maxEntries] issues are kept, the least recently used is evicted first;
 * - one flight per key: concurrent misses for one key share one fetch.
 *
 * The key is chosen by the caller: the device id for one standalone key ([CachedTurnProvider]), `<key uid>:<device id>` in a
 * master's pool ([PooledTurnProvider]), whose cache belongs to one organisation, so the §4.5 key `<orgId>:<deviceId>` holds.
 */
public class TurnIssueCache(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private class Entry(val issue: TurnIssue, val storedAtMs: Long)

    private val lock = Any()
    private val entries = object : LinkedHashMap<String, Entry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean = size > maxEntries
    }
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<TurnIssue?>>()

    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
    }

    /** Issues held now (tests). */
    public val size: Int get() = synchronized(lock) { entries.size }

    /**
     * The cached issue of [key] while more than half of its lifetime is left, otherwise the result of [fetch] (stored when not
     * null). A caller that joins a flight already running gets that flight's result. If the fetching caller fails or is
     * cancelled, the others get null (the caller falls back) and the failure goes to the fetching caller only.
     */
    public suspend fun getOrFetch(key: String, fetch: suspend () -> TurnIssue?): TurnIssue? {
        fresh(key)?.let { return it }
        val mine = CompletableDeferred<TurnIssue?>()
        val running = inFlight.putIfAbsent(key, mine)
        if (running != null) return running.await()
        try {
            // A flight that ended between the first look and putIfAbsent stored its issue already.
            val issue = fresh(key) ?: fetch()
            if (issue != null) synchronized(lock) { entries[key] = Entry(issue, clockMs()) }
            mine.complete(issue)
            return issue
        } catch (t: Throwable) {
            mine.complete(null)
            throw t
        } finally {
            inFlight.remove(key, mine)
        }
    }

    private fun fresh(key: String): TurnIssue? {
        synchronized(lock) {
            val entry = entries[key] ?: return null
            val lifetime = entry.issue.expiresAtMs - entry.storedAtMs
            val remaining = entry.issue.expiresAtMs - clockMs()
            if (lifetime > 0 && remaining * 2 > lifetime) return entry.issue
            entries.remove(key)
            return null
        }
    }

    public companion object {
        public const val DEFAULT_MAX_ENTRIES: Int = 10_000
    }
}

/** [delegate] behind a [TurnIssueCache] keyed by device id: the standalone Cloudflare provider (§4.1 step 4). */
public class CachedTurnProvider(
    private val delegate: TurnCredentialProvider,
    private val cache: TurnIssueCache = TurnIssueCache(),
) : TurnCredentialProvider {
    override suspend fun iceServersFor(deviceId: String, ttlSeconds: Long): TurnIssue? =
        cache.getOrFetch(deviceId) { delegate.iceServersFor(deviceId, ttlSeconds) }

    override fun toString(): String = "CachedTurnProvider($delegate)"
}
