package com.transfer.flash.core.messaging.hub

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.security.crypto.FlashFingerprint

/**
 * Details of an auto-accepted colleague sealing-key rotation (D3), delivered once per accepted
 * rotation so the chat repository can record a quiet non-blocking system line.
 */
@FlashInternalApi
public data class HubKeyRotationEvent(
    public val deviceId: String,
    public val peerName: String?,
    public val oldFingerprint: String,
    public val newFingerprint: String,
)

/**
 * Pure policy for deciding whether a changed colleague sealing key may be auto-accepted without
 * interrupting the user (D3 of `docs/plans/CROSS-DEPARTMENT-RELAY-FIX.md`).
 *
 * A Hub serves both identity keys and sealing keys, so an unanchored directory row cannot vouch
 * for its own rotation. Auto-acceptance is allowed ONLY when all of these hold:
 * 1. [identityKeyBytes] is non-empty and anchored outside the Hub directory's say-so:
 *    - if [pairedFingerprint] is present, the identity key's SHA-256 fingerprint MUST match it
 *      (a pairing mismatch is never overridden even by an org statement);
 *    - otherwise [orgStatementVerified] MUST be true (valid, non-expired, non-revoked
 *      `OrgMemberStatement` under the trusted org root).
 * 2. [oldBindingVerified] is true (the previously pinned sealing key was bound to this same identity key).
 * 3. [newBindingVerified] is true (the new sealing key's binding signature verifies against this same identity key).
 */
@FlashInternalApi
public object HubSealingRotationPolicy {

    /**
     * Evaluates D3 over plain values. Pure: no I/O, no clock, no mutable state.
     */
    public fun mayAutoAccept(
        identityKeyBytes: ByteArray?,
        pairedFingerprint: String?,
        orgStatementVerified: Boolean,
        oldBindingVerified: Boolean,
        newBindingVerified: Boolean,
    ): Boolean {
        if (identityKeyBytes == null || identityKeyBytes.isEmpty()) return false
        if (!oldBindingVerified || !newBindingVerified) return false
        val identityFp = sha256Hex(identityKeyBytes)
        val normalizedPaired = pairedFingerprint?.normalisedHex()?.takeIf { it.isNotEmpty() }
        if (normalizedPaired != null) {
            return identityFp == normalizedPaired
        }
        return orgStatementVerified
    }

    internal fun sha256Hex(bytes: ByteArray): String =
        FlashFingerprint.fingerprint(bytes)
            .joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
            .uppercase()

    internal fun String.normalisedHex(): String = filter { it.isLetterOrDigit() }.uppercase()
}
