@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.messaging.hub

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.logging.FlashLog
import com.transfer.flash.core.common.logging.FlashProbe
import com.transfer.flash.core.common.protocol.Base64
import com.transfer.flash.core.enterprise.EnterpriseDirectoryMember
import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.core.security.enterprise.HubSealing
import com.transfer.flash.core.security.enterprise.HubSealingFingerprint
import com.transfer.flash.core.security.enterprise.HubSealingKeyPair
import com.transfer.flash.core.security.enterprise.HubKeyVerdict
import com.transfer.flash.core.security.enterprise.HubSealingPin
import com.transfer.flash.core.security.enterprise.HubSealingPins
import com.transfer.flash.core.security.enterprise.HubSealingPinsUnavailableException
import com.transfer.flash.core.security.enterprise.UnsealedPayload
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlin.concurrent.Volatile

/**
 * [HubSealingPort] backed by the hub directory (ADR-121, ADR-126). A recipient's sealing key is accepted only when the
 * identity key the hub certified for that device signed it ([HubSealingKeyPair.verifyBinding]); the hub itself cannot
 * mint a key the sender would trust.
 *
 * With [pins] the first key seen for a colleague is remembered; a different one later is [HubSealingStatus.KEY_CHANGED]
 * unless [HubSealingRotationPolicy.mayAutoAccept] (D3) holds (the colleague's identity is anchored by pairing or a
 * valid, non-expired `OrgMemberStatement` under the trusted org root, and both old and new sealing keys bind to that
 * same unchanged identity key). Otherwise nothing is sealed or sent to them until [confirmKeyChange]. A pending change
 * is remembered even while the directory cannot be read, so a missing answer never downgrades to a plain message.
 *
 * Until a colleague publishes a key ([EnterpriseDirectoryMember.sealingPublicKey] is null) the status is
 * [HubSealingStatus.NOT_PUBLISHED] and the bridge follows the user's content-via-hub choice. When the directory
 * lookup finds no visible record at all (`null`), the status is [HubSealingStatus.NOT_VISIBLE] (D6/D7, ERROR-1096).
 *
 * @param ownKey this device's own sealing key for opening messages (loaded from the key store on demand); null when
 *   the device has none yet.
 * [pairedIdentityFingerprint] (ADR-164b) is the identity-key fingerprint this device saved when it PAIRED with a colleague
 * directly, without the hub. When the directory serves a different identity key for a paired colleague, the status is
 * [HubSealingStatus.IDENTITY_MISMATCH]: nothing is sealed, sent or opened for them, and the user cannot click it away,
 * because the directory (the hub) is contradicting what the phone saw with its own eyes.
 *
 * @param orgStatementIdentityFingerprint returns the SHA-256 identity-key fingerprint certified by a verified,
 *   non-expired, non-revoked `OrgMemberStatement` under the trusted org root, or null when unverified/expired/absent.
 * @param refresh targeted single-peer refresh invoked before reporting [HubSealingStatus.KEY_CHANGED] (D2a) or on an
 *   envelope open failure (D2b). Defaults to [lookup] when null.
 * @param onAutoRotated optional callback invoked once per auto-accepted sealing key rotation (D3).
 * @param groupMemberLookup group-aware member lookup (`/api/v1/directory/members?deviceId=` / `?groupId=`) for
 *   hub-linked groups (Q2b, ERROR-1096) so hidden-department group mates still resolve their sealing and identity keys.
 * @param groupMemberRefresh targeted refresh for a group member when [groupMemberLookup] misses or suspects a key change.
 * @param lookup the directory entry of a device (cached by the caller).
 */
@FlashInternalApi
public class DirectoryHubSealing(
    private val crypto: FlashCrypto,
    private val localDeviceId: String,
    private val ownKey: suspend () -> HubSealingKeyPair?,
    private val pins: HubSealingPins? = null,
    private val pairedIdentityFingerprint: (deviceId: String) -> String? = { null },
    private val orgStatementIdentityFingerprint: (deviceId: String) -> String? = { null },
    private val refresh: (suspend (deviceId: String) -> EnterpriseDirectoryMember?)? = null,
    private val onAutoRotated: (suspend (HubKeyRotationEvent) -> Unit)? = null,
    private val groupMemberLookup: (suspend (groupId: String, deviceId: String) -> EnterpriseDirectoryMember?)? = null,
    private val groupMemberRefresh: (suspend (groupId: String, deviceId: String) -> EnterpriseDirectoryMember?)? = null,
    private val lookup: suspend (deviceId: String) -> EnterpriseDirectoryMember?,
) : HubSealingPort {

    private val effectiveRefresh: suspend (deviceId: String) -> EnterpriseDirectoryMember? = refresh ?: lookup

    @Volatile
    private var autoRotationListener: (suspend (HubKeyRotationEvent) -> Unit)? = null

    override fun setAutoRotationListener(listener: (suspend (HubKeyRotationEvent) -> Unit)?) {
        autoRotationListener = listener
    }

    private fun verifiedSealingKey(deviceId: String, member: EnterpriseDirectoryMember?, identity: ByteArray?): ByteArray? {
        if (member == null || identity == null) return null
        val sealing = member.sealingPublicKey?.let { runCatching { Base64.decode(it) }.getOrNull() } ?: return null
        val signature = member.sealingSignature ?: return null
        if (!HubSealingKeyPair.verifyBinding(identity, deviceId, sealing, signature)) return null
        return sealing
    }

    private fun EnterpriseDirectoryMember.identityKey(): ByteArray? =
        subjectPublicKey?.let { runCatching { Base64.decode(it) }.getOrNull() }

    /** True when the directory's identity key for a directly paired colleague differs from the key saved at pairing. */
    private fun identityMismatch(deviceId: String, identity: ByteArray?): Boolean {
        val saved = pairedIdentityFingerprint(deviceId)?.normalisedFingerprint() ?: return false
        return identity != null && identity.sha256Hex() != saved
    }

    private suspend fun sealingStatus(
        deviceId: String,
        member: EnterpriseDirectoryMember?,
        identity: ByteArray?,
        key: ByteArray?,
    ): HubSealingStatus {
        if (key != null) {
            val pinStore = pins ?: return HubSealingStatus.AVAILABLE
            val servedFp = HubSealingFingerprint.of(key)
            val currentIdentityFp = identity?.sha256Hex()
            val existingPin = pinStore.pinOf(deviceId)
            if (existingPin == null || existingPin.pinned == servedFp) {
                val verdict = pinStore.check(deviceId, servedFp)
                if (verdict != HubKeyVerdict.CHANGED && currentIdentityFp != null) {
                    // ERROR-1105: the identity that signed the pinned key is stored with the pin, so the D3
                    // "same identity" check below still holds after a restart.
                    pinStore.bindIdentity(deviceId, currentIdentityFp)
                }
                return if (verdict == HubKeyVerdict.CHANGED) HubSealingStatus.KEY_CHANGED else HubSealingStatus.AVAILABLE
            }
            val pairedFp = pairedIdentityFingerprint(deviceId)
            val orgFp = orgStatementIdentityFingerprint(deviceId)?.normalisedFingerprint()?.takeIf { it.isNotEmpty() }
            val orgVerified = orgFp != null && currentIdentityFp != null && currentIdentityFp == orgFp
            // ERROR-1105: the old key counts as bound to this identity only when that identity was recorded with
            // the pin (or saved at pairing). With no record, nothing proves the identity is unchanged, so the
            // change is shown to the user instead of being accepted.
            val recordedOldIdentityFp = existingPin.identity?.normalisedFingerprint()?.takeIf { it.isNotEmpty() }
                ?: pairedFp?.normalisedFingerprint()?.takeIf { it.isNotEmpty() }
            val oldBindingVerified = recordedOldIdentityFp != null &&
                currentIdentityFp != null && recordedOldIdentityFp == currentIdentityFp
            val autoAccept = HubSealingRotationPolicy.mayAutoAccept(
                identityKeyBytes = identity,
                pairedFingerprint = pairedFp,
                orgStatementVerified = orgVerified,
                oldBindingVerified = oldBindingVerified,
                newBindingVerified = true,
            )
            if (autoAccept) {
                val rotated = pinStore.rotate(
                    deviceId = deviceId,
                    expectedOld = existingPin.pinned,
                    newFingerprint = servedFp,
                    newIdentity = currentIdentityFp,
                )
                if (rotated) {
                    FlashProbe.emit(
                        "hub.sealing.rotated",
                        "peer", FlashProbe.short(deviceId),
                        "auto", true,
                        "oldFp", existingPin.pinned.take(16),
                        "newFp", servedFp.take(16),
                    )
                    notifyAutoRotation(
                        HubKeyRotationEvent(
                            deviceId = deviceId,
                            peerName = member?.friendlyName,
                            oldFingerprint = existingPin.pinned,
                            newFingerprint = servedFp,
                        ),
                    )
                    return HubSealingStatus.AVAILABLE
                }
            }
            val verdict = pinStore.check(deviceId, servedFp)
            return if (verdict == HubKeyVerdict.CHANGED) HubSealingStatus.KEY_CHANGED else HubSealingStatus.AVAILABLE
        }
        if (member == null) {
            return if (hasPendingKeyChange(deviceId)) HubSealingStatus.KEY_CHANGED else HubSealingStatus.NOT_VISIBLE
        }
        // Even when the directory gave a member row without a sealing key, a pending key change keeps holding.
        return if (hasPendingKeyChange(deviceId)) HubSealingStatus.KEY_CHANGED else HubSealingStatus.NOT_PUBLISHED
    }

    private suspend fun notifyAutoRotation(event: HubKeyRotationEvent) {
        onAutoRotated?.let { cb ->
            try {
                cb(event)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                FlashLog.w("HUB", "auto-rotation listener failed peer=${FlashProbe.short(event.deviceId)}: ${t::class.simpleName}")
            }
        }
        autoRotationListener?.let { listener ->
            try {
                listener(event)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                FlashLog.w("HUB", "auto-rotation repository listener failed peer=${FlashProbe.short(event.deviceId)}: ${t::class.simpleName}")
            }
        }
    }

    private suspend fun isSuspectedKeyChange(deviceId: String, key: ByteArray?): Boolean {
        val pinStore = pins ?: return false
        if (key != null) {
            val current = pinStore.pinOf(deviceId)
            return current != null && current.pinned != HubSealingFingerprint.of(key)
        }
        return pinStore.isBlocked(deviceId)
    }

    /** SCH-02: while the pins cannot be read nothing is sealed or accepted as a first use; the bridge holds. */
    private inline fun guardPins(block: () -> Pair<HubSealingStatus, ByteArray?>): Pair<HubSealingStatus, ByteArray?> = try {
        block()
    } catch (e: HubSealingPinsUnavailableException) {
        FlashLog.w("HUB", "key pins unreadable, holding hub sends: ${e.message}")
        HubSealingStatus.PINS_UNAVAILABLE to null
    }

    private suspend fun resolveStatusAndKey(deviceId: String): Pair<HubSealingStatus, ByteArray?> =
        guardPins { resolveStatusAndKeyUnguarded(deviceId) }

    private suspend fun resolveGroupMemberStatusAndKey(groupId: String, deviceId: String): Pair<HubSealingStatus, ByteArray?> =
        guardPins { resolveGroupMemberStatusAndKeyUnguarded(groupId, deviceId) }

    private suspend fun resolveStatusAndKeyUnguarded(deviceId: String): Pair<HubSealingStatus, ByteArray?> {
        val member = lookup(deviceId)
        val identity = member?.identityKey()
        if (identityMismatch(deviceId, identity)) return HubSealingStatus.IDENTITY_MISMATCH to null
        val key = verifiedSealingKey(deviceId, member, identity)
        if (isSuspectedKeyChange(deviceId, key)) {
            // D2(a): before reporting KEY_CHANGED, perform one targeted refresh and re-evaluate so a stale
            // cached directory row never masquerades as a key change, and seal() uses the refreshed key.
            val refreshedMember = effectiveRefresh(deviceId)
            val refreshedIdentity = refreshedMember?.identityKey()
            if (identityMismatch(deviceId, refreshedIdentity)) return HubSealingStatus.IDENTITY_MISMATCH to null
            val refreshedKey = verifiedSealingKey(deviceId, refreshedMember, refreshedIdentity)
            return sealingStatus(deviceId, refreshedMember, refreshedIdentity, refreshedKey) to refreshedKey
        }
        return sealingStatus(deviceId, member, identity, key) to key
    }

    private suspend fun resolveGroupMemberStatusAndKeyUnguarded(groupId: String, deviceId: String): Pair<HubSealingStatus, ByteArray?> {
        val primary = lookup(deviceId)
        val member = primary ?: groupMemberLookup?.invoke(groupId, deviceId)
        if (member != null) {
            val identity = member.identityKey()
            if (identityMismatch(deviceId, identity)) return HubSealingStatus.IDENTITY_MISMATCH to null
            val key = verifiedSealingKey(deviceId, member, identity)
            if (isSuspectedKeyChange(deviceId, key)) {
                val refreshedMember = groupMemberRefresh?.invoke(groupId, deviceId) ?: effectiveRefresh(deviceId)
                val refreshedIdentity = refreshedMember?.identityKey()
                if (identityMismatch(deviceId, refreshedIdentity)) return HubSealingStatus.IDENTITY_MISMATCH to null
                val refreshedKey = verifiedSealingKey(deviceId, refreshedMember, refreshedIdentity)
                return sealingStatus(deviceId, refreshedMember, refreshedIdentity, refreshedKey) to refreshedKey
            }
            return sealingStatus(deviceId, member, identity, key) to key
        }
        if (hasPendingKeyChange(deviceId)) {
            return HubSealingStatus.KEY_CHANGED to null
        }
        val refreshedMember = when {
            groupMemberRefresh != null -> groupMemberRefresh.invoke(groupId, deviceId)
            refresh != null -> refresh.invoke(deviceId)
            else -> null
        } ?: return HubSealingStatus.NOT_VISIBLE to null
        val refreshedIdentity = refreshedMember.identityKey()
        if (identityMismatch(deviceId, refreshedIdentity)) return HubSealingStatus.IDENTITY_MISMATCH to null
        val refreshedKey = verifiedSealingKey(deviceId, refreshedMember, refreshedIdentity)
        return sealingStatus(deviceId, refreshedMember, refreshedIdentity, refreshedKey) to refreshedKey
    }

    override suspend fun statusFor(recipientDeviceId: String): HubSealingStatus =
        resolveStatusAndKey(recipientDeviceId).first

    override suspend fun groupMemberStatusFor(groupId: String, recipientDeviceId: String): HubSealingStatus =
        resolveGroupMemberStatusAndKey(groupId, recipientDeviceId).first

    override val pendingKeyChanges: StateFlow<Map<String, HubSealingPin>>
        get() = pins?.blocked ?: super.pendingKeyChanges

    override suspend fun canSealFor(recipientDeviceId: String): Boolean = statusFor(recipientDeviceId) == HubSealingStatus.AVAILABLE

    override suspend fun hasPendingKeyChange(recipientDeviceId: String): Boolean = try {
        pins?.isBlocked(recipientDeviceId) == true
    } catch (_: HubSealingPinsUnavailableException) {
        false
    }

    override suspend fun confirmKeyChange(recipientDeviceId: String, expectedFingerprint: String): Boolean = try {
        pins?.confirm(recipientDeviceId, expectedFingerprint) == true
    } catch (_: HubSealingPinsUnavailableException) {
        false
    }

    override suspend fun seal(recipientDeviceId: String, msgId: String, sentAt: Long, innerType: String, body: String): String? {
        val (status, recipient) = resolveStatusAndKey(recipientDeviceId)
        if (status != HubSealingStatus.AVAILABLE || recipient == null) return null
        // A published key can be unusable even though its binding signature verifies (the signature covers the
        // bytes, it does not validate them as a P-256 point), so this null means "cannot seal now" and the bridge
        // keeps the message queued rather than sending it readable (F65 of the 2026-10-22 review).
        return HubSealing.seal(crypto, localDeviceId, recipientDeviceId, recipient, msgId, sentAt, innerType, body)
    }

    override suspend fun sealForGroupMember(
        groupId: String,
        recipientDeviceId: String,
        msgId: String,
        sentAt: Long,
        innerType: String,
        body: String,
    ): String? {
        val (status, recipient) = resolveGroupMemberStatusAndKey(groupId, recipientDeviceId)
        if (status != HubSealingStatus.AVAILABLE || recipient == null) return null
        return HubSealing.seal(crypto, localDeviceId, recipientDeviceId, recipient, msgId, sentAt, innerType, body)
    }

    override suspend fun open(senderDeviceId: String, msgId: String, sentAt: Long, payload: String): UnsealedPayload? {
        val key = ownKey() ?: return null
        val sender = identityPublicKeyEncoded(senderDeviceId)
            ?: groupMemberLookup?.invoke("", senderDeviceId)?.identityKey()?.takeUnless { identityMismatch(senderDeviceId, it) }
        if (sender != null) {
            val opened = HubSealing.open(key, sender, senderDeviceId, localDeviceId, msgId, sentAt, payload)
            if (opened != null) return opened
        }
        // D2(b): open failed (missing or stale sender identity). Trigger one targeted refresh (rate-limited by
        // D1's per-id interval) and retry once if a different verified identity arrived.
        val refreshedMember = effectiveRefresh(senderDeviceId)
            ?: groupMemberRefresh?.invoke("", senderDeviceId)
        val refreshedSender = refreshedMember?.identityKey()?.takeUnless { identityMismatch(senderDeviceId, it) }
            ?: return null
        if (sender != null && refreshedSender.contentEquals(sender)) return null
        return HubSealing.open(key, refreshedSender, senderDeviceId, localDeviceId, msgId, sentAt, payload)
    }

    override suspend fun openFailureMayClear(senderDeviceId: String): Boolean =
        runCatching { ownKey() == null || lookup(senderDeviceId)?.subjectPublicKey == null }.getOrDefault(true)

    override suspend fun identityPublicKeyEncoded(deviceId: String): ByteArray? {
        val identity = lookup(deviceId)?.identityKey()
        return identity?.takeUnless { identityMismatch(deviceId, it) }
    }

    override suspend fun groupMemberIdentityPublicKeyEncoded(groupId: String, deviceId: String): ByteArray? {
        val member = lookup(deviceId) ?: groupMemberLookup?.invoke(groupId, deviceId)
        val identity = member?.identityKey()
        if (identity != null) return identity.takeUnless { identityMismatch(deviceId, it) }
        val refreshed = groupMemberRefresh?.invoke(groupId, deviceId)
            ?: refresh?.invoke(deviceId)
        return refreshed?.identityKey()?.takeUnless { identityMismatch(deviceId, it) }
    }
}

private fun String.normalisedFingerprint(): String = filter { it.isLetterOrDigit() }.uppercase()

private fun ByteArray.sha256Hex(): String =
    com.transfer.flash.core.security.crypto.FlashFingerprint.fingerprint(this)
        .joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
        .uppercase()
