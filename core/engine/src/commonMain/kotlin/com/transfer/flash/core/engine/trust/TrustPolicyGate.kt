package com.transfer.flash.core.engine.trust

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.logging.FlashLog
import com.transfer.flash.core.common.model.FlashDeviceId
import com.transfer.flash.core.engine.FlashTrustPolicy
import com.transfer.flash.core.security.crypto.FlashFingerprint
import com.transfer.flash.core.security.trust.FlashTrustStore

/**
 * The device ids a [FlashTrustPolicy] trusted, persisted beside the trust store, so the engine knows
 * which trust it may later take back (never a pairing the user made by hand).
 */
@FlashInternalApi
public interface PolicyTrustLedger {
    public fun contains(deviceId: String): Boolean
    public fun add(deviceId: String)
    public fun remove(deviceId: String)
    public fun all(): Set<String>
}

/** In-memory [PolicyTrustLedger] for tests and hosts with no persistent store. */
@FlashInternalApi
public class InMemoryPolicyTrustLedger : PolicyTrustLedger {
    private val lock = com.transfer.flash.core.engine.concurrent.PlatformLock()
    private val ids = LinkedHashSet<String>()
    override fun contains(deviceId: String): Boolean = lock.withLock { deviceId in ids }
    override fun add(deviceId: String) { lock.withLock { ids.add(deviceId) } }
    override fun remove(deviceId: String) { lock.withLock { ids.remove(deviceId) } }
    override fun all(): Set<String> = lock.withLock { ids.toSet() }
}

/**
 * Applies a host [FlashTrustPolicy] to live sessions (see that interface for the rules). Pure logic
 * over the trust store, so both the Android and the desktop engine share it and it is unit-tested
 * without a network.
 *
 * @param grant trusts and marks verified (the pairing coordinator's one-tap colleague pairing).
 * @param onRemoved called after the policy took a peer's trust back: refresh UI state and close the
 *   peer's session.
 */
@FlashInternalApi
public class TrustPolicyGate(
    private val policy: FlashTrustPolicy,
    private val trustStore: FlashTrustStore,
    private val ledger: PolicyTrustLedger,
    private val grant: (peerId: String, name: String) -> Boolean,
    private val onRemoved: (peerId: String) -> Unit,
) {
    public enum class Outcome { TRUSTED, REMOVED, KEPT, DECLINED, SKIPPED_REVOKED, SKIPPED_KEY_CHANGED, SKIPPED_MANUAL, SKIPPED_NO_KEY }

    private val lock = com.transfer.flash.core.engine.concurrent.PlatformLock()

    /**
     * A session with [peerId] is up. [identityKey] is the public key the peer proved in the TLS
     * handshake (SubjectPublicKeyInfo DER), or null when the transport could not read it.
     */
    public fun onSessionUp(peerId: String, name: String, identityKey: ByteArray?): Outcome = lock.withLock {
        val id = FlashDeviceId(peerId)
        if (trustStore.isRevoked(id)) {
            ledger.remove(peerId) // the user's revoke replaces any policy trust
            return@withLock Outcome.SKIPPED_REVOKED
        }
        val trusted = trustStore.isTrusted(id)
        val byPolicy = ledger.contains(peerId)
        if (trusted && !byPolicy) return@withLock Outcome.SKIPPED_MANUAL
        val key = identityKey ?: return@withLock Outcome.SKIPPED_NO_KEY
        val fingerprint = fingerprintHex(key)
        val pin = trustStore.getPin(id)
        if (pin != null && !pin.equals(fingerprint, ignoreCase = true)) return@withLock Outcome.SKIPPED_KEY_CHANGED

        val allowed = ask(peerId, fingerprint)
        when {
            trusted && allowed -> Outcome.KEPT
            trusted -> {
                remove(peerId)
                Outcome.REMOVED
            }
            !allowed -> Outcome.DECLINED
            else -> {
                // Pin first: trust is keyed by id, so a trusted id with no pin would let anyone who
                // later connected inbound under that id inherit it (TOFU records no inbound pin).
                trustStore.savePin(id, fingerprint)
                if (!trustStore.getPin(id).equals(fingerprint, ignoreCase = true)) {
                    Outcome.SKIPPED_REVOKED // savePin refuses a revoked device
                } else if (grant(peerId, name)) {
                    ledger.add(peerId)
                    FlashLog.i(TAG, "Peer $peerId trusted by host policy")
                    Outcome.TRUSTED
                } else {
                    Outcome.DECLINED
                }
            }
        }
    }

    /**
     * Asks the policy again about every peer it trusted, by the pinned key, so this works with the
     * peer offline. Returns the peers whose trust was taken back.
     */
    public fun reevaluate(): Set<String> = lock.withLock {
        val removed = LinkedHashSet<String>()
        for (peerId in ledger.all()) {
            val id = FlashDeviceId(peerId)
            if (trustStore.isRevoked(id) || !trustStore.isTrusted(id)) {
                ledger.remove(peerId) // revoked or unpaired by hand meanwhile: no longer ours
                continue
            }
            val pin = trustStore.getPin(id)
            if (pin == null || !ask(peerId, pin.uppercase())) {
                remove(peerId)
                removed += peerId
            }
        }
        removed
    }

    private fun ask(peerId: String, fingerprint: String): Boolean =
        runCatching { policy.isTrusted(peerId, fingerprint) }
            .onFailure { FlashLog.w(TAG, "Trust policy failed for $peerId; treated as no", it) }
            .getOrDefault(false)

    private fun remove(peerId: String) {
        val id = FlashDeviceId(peerId)
        // revokeTrust drops the trust, pin, session key and verified mark; clearing the tombstone it
        // writes keeps this a policy decision, not the user's, so a later yes can trust the peer again.
        trustStore.revokeTrust(id)
        trustStore.clearRevocation(id)
        ledger.remove(peerId)
        FlashLog.i(TAG, "Peer $peerId no longer trusted by host policy")
        runCatching { onRemoved(peerId) }
    }

    public companion object {
        private const val TAG = "TrustPolicy"

        /** SHA-256 of [publicKeyEncoded] as upper-case hex: the stored pin's form. */
        public fun fingerprintHex(publicKeyEncoded: ByteArray): String {
            val digest = FlashFingerprint.fingerprint(publicKeyEncoded)
            val out = StringBuilder(digest.size * 2)
            for (b in digest) {
                val v = b.toInt() and 0xFF
                out.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
            }
            return out.toString()
        }

        private const val HEX = "0123456789ABCDEF"
    }
}
