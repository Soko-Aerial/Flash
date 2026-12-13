package com.transfer.flash.server.calls

import java.util.concurrent.ConcurrentHashMap

/**
 * What the relay asks before and after it forwards a call signal (HR9, M2b §6b.2). The relay keeps the forwarding itself
 * (decoding, TTL and clock checks, revoked and offline recipients, the send queue), because a signal rides the same socket
 * as every other frame. Only the bookkeeping of which calls are in progress lives here.
 *
 * A signal that the directory's contact policy refuses is still forwarded when it belongs to a call the two devices are
 * already in (a hangup must reach the other side even after a department change). An invite never qualifies: starting a
 * call always needs the contact policy.
 */
interface CallSignalPolicy {
    /**
     * True when the signal with [action] (null when the payload names none) belongs to call [callId], which [from] and
     * [to] are already in. Always false for an invite.
     */
    fun mayForward(callId: String, from: String, to: String, action: String?, now: Long): Boolean

    /** Records that the signal was handed to [to]'s session: a hangup, reject or busy ends the call, anything else keeps it. */
    fun onForwarded(callId: String, from: String, to: String, action: String?, now: Long)

    /** True when [deviceId] participates in any non-expired active pair of [callId] (used by SFU authorization when no groupId is bound). */
    fun isParticipant(callId: String, deviceId: String, now: Long): Boolean = false

    companion object {
        /** The `action=` word of a call-signal payload, lower-cased, or null when there is none. */
        fun actionOf(payload: String): String? =
            payload.split(' ').firstOrNull { it.startsWith("action=") }?.removePrefix("action=")?.lowercase()

        /** The hub's policy: calls tracked in memory for this process. */
        fun inMemory(): CallSignalPolicy = ActiveCallTracker()
    }
}

/**
 * Calls in progress, keyed by call id and the two devices in either order. An entry lasts [ACTIVE_CALL_TTL_MS] after its
 * last forwarded signal, and at most [MAX_ACTIVE_CALLS] entries are kept (expired ones are dropped first; when every entry
 * is still live the whole table is cleared rather than grown).
 */
internal class ActiveCallTracker : CallSignalPolicy {
    private data class ActiveCallKey(val callId: String, val peerA: String, val peerB: String)

    private val activeCalls = ConcurrentHashMap<ActiveCallKey, Long>()

    /** Entries currently held, expired or not (for tests). */
    internal val size: Int get() = activeCalls.size

    override fun mayForward(callId: String, from: String, to: String, action: String?, now: Long): Boolean =
        action != "invite" && isActiveCall(callId, from, to, now)

    override fun isParticipant(callId: String, deviceId: String, now: Long): Boolean {
        for ((key, lastAt) in activeCalls.entries) {
            if (key.callId != callId) continue
            if (now - lastAt > ACTIVE_CALL_TTL_MS) {
                activeCalls.remove(key, lastAt)
                continue
            }
            if (key.peerA == deviceId || key.peerB == deviceId) return true
        }
        return false
    }

    override fun onForwarded(callId: String, from: String, to: String, action: String?, now: Long) {
        val key = activeCallKey(callId, from, to)
        if (action == "hangup" || action == "reject" || action == "busy") {
            activeCalls.remove(key)
            return
        }
        if (activeCalls.size >= MAX_ACTIVE_CALLS) {
            val cutoff = now - ACTIVE_CALL_TTL_MS
            activeCalls.entries.removeIf { it.value < cutoff }
            if (activeCalls.size >= MAX_ACTIVE_CALLS) activeCalls.clear()
        }
        activeCalls[key] = now
    }

    private fun activeCallKey(callId: String, a: String, b: String): ActiveCallKey =
        if (a <= b) ActiveCallKey(callId, a, b) else ActiveCallKey(callId, b, a)

    private fun isActiveCall(callId: String, sender: String, recipient: String, now: Long): Boolean {
        val key = activeCallKey(callId, sender, recipient)
        val lastAt = activeCalls[key] ?: return false
        if (now - lastAt > ACTIVE_CALL_TTL_MS) {
            activeCalls.remove(key, lastAt)
            return false
        }
        return true
    }

    internal companion object {
        const val ACTIVE_CALL_TTL_MS: Long = 12L * 60L * 60L * 1000L
        const val MAX_ACTIVE_CALLS: Int = 10_000
    }
}
