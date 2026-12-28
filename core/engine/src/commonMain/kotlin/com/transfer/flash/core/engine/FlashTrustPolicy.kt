package com.transfer.flash.core.engine

/**
 * Host-defined automatic trust (opt-in, [FlashConfig.trustPolicy]).
 *
 * When a session comes up with a peer that is not yet trusted, the engine asks the host whether
 * the key that peer **proved in the TLS handshake** belongs to someone it vouches for, for example a
 * member of the same team. A yes trusts the peer as a one-tap colleague pairing would: the proven
 * key is pinned first, then the peer is trusted and marked verified. No code is shown to the user.
 *
 * Rules the engine keeps whatever the host answers:
 * - A peer the user revoked by hand is never trusted again automatically.
 * - A peer whose pinned key differs from the key it now presents is never trusted automatically.
 * - A peer the user paired by hand is never removed by the policy.
 * - A peer trusted by the policy is asked about again on every session and on
 *   [FlashEngine.reevaluateTrust]; a no removes that trust (without a revocation tombstone, so a
 *   later yes can trust it again) and closes its session.
 *
 * Called off the network threads. Keep it fast and free of network I/O: answer from a local copy of
 * the host's roster. An exception counts as no.
 */
public fun interface FlashTrustPolicy {
    /**
     * @param deviceId the peer's Flash device id.
     * @param keyFingerprintHex SHA-256 of the peer's identity public key (SubjectPublicKeyInfo DER), as
     *   upper-case hex with no separators: the same form as a stored pin.
     */
    public fun isTrusted(deviceId: String, keyFingerprintHex: String): Boolean
}
