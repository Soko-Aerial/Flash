package com.transfer.flash.core.security.enterprise

import com.transfer.flash.core.common.annotation.FlashInternalApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * What this device remembers about one colleague's sealing key (ADR-126, minimal "key changed" detection).
 *
 * [pinned] is the fingerprint of the key messages are sealed to. [pending] is a DIFFERENT fingerprint the directory
 * served later: while it is set nothing is sent to that colleague through the hub until the user confirms it.
 *
 * [identity] is the SHA-256 fingerprint (uppercase hex) of the identity key that signed [pinned] when it was last
 * checked, or null until one is recorded. ADR-386 D3 auto-accepts a new sealing key only when it is bound to this same
 * identity, so it is persisted with the pin and survives a restart (ERROR-1105).
 */
@FlashInternalApi
public data class HubSealingPin(
    public val pinned: String,
    public val pending: String? = null,
    public val identity: String? = null,
) {
    /** True while a changed key waits for the user's confirmation. */
    public val blocked: Boolean get() = pending != null
}

/** What [HubSealingPinMath.evaluate] concluded about a key the directory just served. */
@FlashInternalApi
public enum class HubKeyVerdict {
    /** First time this device sees a key for the colleague: it is remembered. */
    FIRST_USE,

    /** The same key as before. */
    SAME,

    /** A different key than the remembered one: blocked until confirmed. */
    CHANGED,
}

/** Pure rules of the pin; no storage, no clock. */
@FlashInternalApi
public object HubSealingPinMath {

    public class Result(public val verdict: HubKeyVerdict, public val next: HubSealingPin)

    /** [current] is what is remembered (null on first use); [served] is the fingerprint the directory serves now. */
    public fun evaluate(current: HubSealingPin?, served: String): Result {
        if (current == null) return Result(HubKeyVerdict.FIRST_USE, HubSealingPin(served))
        if (served == current.pinned) return Result(HubKeyVerdict.SAME, current.copy(pending = null))
        return Result(HubKeyVerdict.CHANGED, current.copy(pending = served))
    }

    /**
     * The pin after the user confirmed the change; unchanged when nothing was waiting. The recorded identity is
     * dropped: the user accepted a key without an identity anchor, so the next check records the identity again.
     */
    public fun confirm(current: HubSealingPin): HubSealingPin =
        current.pending?.let { HubSealingPin(it) } ?: current
}

/**
 * The pins exist but cannot be read now (SCH-02): a read error, or stored text that does not decode. Distinct from
 * "no pins", because treating it as empty would accept every colleague's next key as a first use.
 */
@FlashInternalApi
public class HubSealingPinsUnavailableException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

/** Persistence of the pins (the whole map is rewritten on each change; there are few and they are small). */
@FlashInternalApi
public interface HubSealingPinStore {
    /**
     * The stored pins; empty only when none were ever stored. Throws [HubSealingPinsUnavailableException] when pins
     * are stored but cannot be read or decoded (SCH-02).
     */
    public suspend fun load(): Map<String, HubSealingPin>

    /** Replaces the stored pins. Throws when the write fails. */
    public suspend fun save(pins: Map<String, HubSealingPin>)
}

/** In-memory [HubSealingPinStore]. */
@FlashInternalApi
public class MemoryHubSealingPinStore(initial: Map<String, HubSealingPin> = emptyMap()) : HubSealingPinStore {
    private var pins: Map<String, HubSealingPin> = initial
    public var failSaves: Boolean = false

    override suspend fun load(): Map<String, HubSealingPin> = pins

    override suspend fun save(pins: Map<String, HubSealingPin>) {
        check(!failSaves) { "storage unavailable" }
        this.pins = pins
    }
}

/**
 * Text form used by the platform pin stores: one line per colleague, `deviceId TAB pinned [TAB pending [TAB identity]]`.
 * An empty pending field is written when only the identity is set. Lines from before ERROR-1105 (two or three fields)
 * still decode, with no identity. A build from before ERROR-1105 skips four-field lines, so a downgrade forgets those
 * pins and treats the next key as a first use.
 */
@FlashInternalApi
public object HubSealingPinCodec {
    public fun encode(pins: Map<String, HubSealingPin>): String = pins.entries
        .filter { (id, _) -> id.isNotBlank() && '\t' !in id && '\n' !in id }
        .joinToString("\n") { (id, pin) ->
            if (pin.identity != null) {
                listOf(id, pin.pinned, pin.pending.orEmpty(), pin.identity)
            } else {
                listOfNotNull(id, pin.pinned, pin.pending)
            }.joinToString("\t")
        }

    /**
     * Strict decode for loading (SCH-02): null when any non-blank line is damaged, so a damaged store is never mistaken
     * for one with fewer pins. Fields after the fourth are ignored, for a newer build's lines.
     */
    public fun decodeOrNull(text: String?): Map<String, HubSealingPin>? {
        if (text.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, HubSealingPin>()
        for (line in text.split('\n')) {
            if (line.isBlank()) continue
            val bits = line.split('\t')
            if (bits.size < 2 || bits[0].isBlank() || bits[1].isBlank()) return null
            out[bits[0]] = HubSealingPin(
                pinned = bits[1],
                pending = bits.getOrNull(2)?.takeIf { it.isNotBlank() },
                identity = bits.getOrNull(3)?.takeIf { it.isNotBlank() },
            )
        }
        return out
    }

    /** Lenient decode: damaged lines are skipped. Use [decodeOrNull] where a damaged store must not look smaller. */
    public fun decode(text: String?): Map<String, HubSealingPin> {
        if (text.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, HubSealingPin>()
        for (line in text.split('\n')) {
            val bits = line.split('\t')
            if (bits.size !in 2..4 || bits[0].isBlank() || bits[1].isBlank()) continue
            out[bits[0]] = HubSealingPin(
                pinned = bits[1],
                pending = bits.getOrNull(2)?.takeIf { it.isNotBlank() },
                identity = bits.getOrNull(3)?.takeIf { it.isNotBlank() },
            )
        }
        return out
    }
}

/**
 * The live pins of this device (ADR-126): the first key served for a colleague is remembered, a different one later
 * blocks sending to that colleague through the hub until [confirm]. Persisted through [store].
 */
@FlashInternalApi
public class HubSealingPins(private val store: HubSealingPinStore) {
    private val lock = Mutex()
    private var loaded = false
    private var pins: Map<String, HubSealingPin> = emptyMap()
    private val _blocked = MutableStateFlow<Map<String, HubSealingPin>>(emptyMap())

    /** The colleagues whose key changed and waits for confirmation (device id to pin). Empty until [load] ran. */
    public val blocked: StateFlow<Map<String, HubSealingPin>> = _blocked.asStateFlow()

    /**
     * Reads the stored pins so [blocked] is correct from the start. Safe to call twice. Throws
     * [HubSealingPinsUnavailableException] while the store cannot be read; every other call does too, and retries.
     */
    public suspend fun load(): Unit = lock.withLock { ensureLoaded() }

    /**
     * Checks the key the directory serves for [deviceId] (its fingerprint) against the pin and remembers the result.
     * A write failure is not fatal: the in-memory pin still protects this run.
     */
    public suspend fun check(deviceId: String, servedFingerprint: String): HubKeyVerdict = lock.withLock {
        ensureLoaded()
        val result = HubSealingPinMath.evaluate(pins[deviceId], servedFingerprint)
        if (pins[deviceId] != result.next) put(deviceId, result.next)
        result.verdict
    }

    /** True when sending to [deviceId] must wait for the user's confirmation. */
    public suspend fun isBlocked(deviceId: String): Boolean = lock.withLock {
        ensureLoaded()
        pins[deviceId]?.blocked == true
    }

    /** Accepts only the pending key that was shown to the user. */
    public suspend fun confirm(deviceId: String, expectedFingerprint: String): Boolean = lock.withLock {
        ensureLoaded()
        val current = pins[deviceId] ?: return@withLock false
        if (current.pending != expectedFingerprint) return@withLock false
        put(deviceId, HubSealingPinMath.confirm(current))
        true
    }

    /**
     * Records [identityFingerprint] as the identity bound to [deviceId]'s pinned key when none is recorded yet and no
     * change is pending (ERROR-1105). A recorded identity is never overwritten here: only [rotate] or [confirm] move it.
     */
    public suspend fun bindIdentity(deviceId: String, identityFingerprint: String): Unit = lock.withLock {
        ensureLoaded()
        val current = pins[deviceId] ?: return@withLock
        if (current.identity != null || current.blocked || identityFingerprint.isBlank()) return@withLock
        put(deviceId, current.copy(identity = identityFingerprint))
    }

    /**
     * Atomically rotates [deviceId]'s pinned key from [expectedOld] to [newFingerprint] and clears any pending
     * unconfirmed change (D3). [newIdentity] is the identity the new key is bound to; null records none. SCH-06 (review
     * 2026-12-17): keeping the old identity claimed a binding nobody verified for the new key.
     * Returns true only for the caller that performed the transition, false if [deviceId] had no pin, its pinned key
     * no longer matches [expectedOld], or it was already [newFingerprint].
     */
    public suspend fun rotate(
        deviceId: String,
        expectedOld: String,
        newFingerprint: String,
        newIdentity: String? = null,
    ): Boolean = lock.withLock {
        ensureLoaded()
        val current = pins[deviceId] ?: return@withLock false
        if (current.pinned != expectedOld || current.pinned == newFingerprint) return@withLock false
        put(deviceId, HubSealingPin(pinned = newFingerprint, pending = null, identity = newIdentity))
        true
    }

    /** What is remembered for [deviceId], or null. */
    public suspend fun pinOf(deviceId: String): HubSealingPin? = lock.withLock {
        ensureLoaded()
        pins[deviceId]
    }

    /**
     * SCH-02: an unreadable store is not "no pins". Nothing is latched, so the next call reads again, and until then
     * every decision throws [HubSealingPinsUnavailableException] so callers hold instead of accepting a first use.
     */
    private suspend fun ensureLoaded() {
        if (loaded) return
        pins = try {
            store.load()
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: HubSealingPinsUnavailableException) {
            throw e
        } catch (e: Exception) {
            throw HubSealingPinsUnavailableException("the key pins cannot be read", e)
        }
        loaded = true
        publish()
    }

    private suspend fun put(deviceId: String, pin: HubSealingPin) {
        pins = pins + (deviceId to pin)
        publish()
        runCatching { store.save(pins) }
    }

    private fun publish() {
        _blocked.value = pins.filterValues { it.blocked }
    }
}
