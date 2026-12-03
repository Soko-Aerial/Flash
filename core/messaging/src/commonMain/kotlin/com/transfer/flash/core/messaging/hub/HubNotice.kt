@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.messaging.hub

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.messaging.model.FlashHubNoticeKind
import com.transfer.flash.core.messaging.model.FlashHubNoticeUi
import com.transfer.flash.core.security.enterprise.HubSealingFingerprint
import com.transfer.flash.core.security.enterprise.HubSealingPin

/** Hub messages this device dropped instead of storing (ADR-126): shown as plain counts in the connection details. */
@FlashInternalApi
public data class HubDropCounts(
    /** Sealed messages that did not verify (changed on the way, wrong recipient, unknown sender key). */
    public val unverified: Int = 0,
    /** Readable hub messages refused because "Messages through the hub" is off. */
    public val readableOff: Int = 0,
    /** Deliveries refused as older than the hub's retention: a replay of an envelope this device no longer knew (SEC-D15-02). */
    public val stale: Int = 0,
)

/**
 * Decides which one inline notice, if any, a conversation shows about the hub path (ADR-126). Pure: the repository feeds
 * it the bridge's state, the UI renders the result.
 *
 * - A changed sealing key of the colleague always shows (it is a security notice), whether or not they are online.
 * - "Waiting for X to update the app" shows only while X is not reachable another way: when they are online the message
 *   goes directly and the hub path is irrelevant.
 * - A group linked to the hub always says truthfully how its messages travel through the server (they are never sealed).
 */
@FlashInternalApi
public object HubNoticeMath {

    public fun notice(
        conversationId: String,
        isGroup: Boolean,
        groupLinkedToHub: Boolean,
        contentViaHub: Boolean,
        peerName: String,
        peerOnline: Boolean,
        waiting: HubWaitReason?,
        changedKey: HubSealingPin?,
        groupE2eeEnabled: Boolean = false,
        groupE2eeStatus: GroupE2eeCompatStatus? = null,
        groupNotVisibleCount: Int = 0,
    ): FlashHubNoticeUi? {
        if (isGroup) {
            if (!groupLinkedToHub) return null
            if (groupE2eeEnabled) {
                if (groupE2eeStatus == GroupE2eeCompatStatus.NOT_VISIBLE) {
                    return FlashHubNoticeUi(
                        kind = FlashHubNoticeKind.GROUP_PARTIAL_NOT_VISIBLE,
                        peerId = conversationId,
                        peerName = "",
                        notVisibleCount = groupNotVisibleCount.coerceAtLeast(1),
                    )
                }
                val kind = when (groupE2eeStatus) {
                    GroupE2eeCompatStatus.LEGACY_MEMBERS_PRESENT,
                    GroupE2eeCompatStatus.BLOCKED_KEY_CHANGED,
                    GroupE2eeCompatStatus.BLOCKED_IDENTITY_MISMATCH,
                    -> FlashHubNoticeKind.GROUP_E2EE_BLOCKED
                    GroupE2eeCompatStatus.NOT_VISIBLE -> FlashHubNoticeKind.GROUP_PARTIAL_NOT_VISIBLE
                    GroupE2eeCompatStatus.ENCRYPTED,
                    GroupE2eeCompatStatus.NOT_ENROLLED_OR_UNAVAILABLE,
                    null -> FlashHubNoticeKind.GROUP_ENCRYPTED
                }
                return FlashHubNoticeUi(kind, peerId = conversationId, peerName = "")
            }
            val kind = if (contentViaHub) FlashHubNoticeKind.GROUP_READABLE else FlashHubNoticeKind.GROUP_HUB_OFF
            return FlashHubNoticeUi(kind, peerId = conversationId, peerName = "")
        }
        val pendingFingerprint = changedKey?.pending
        if (changedKey != null && pendingFingerprint != null) {
            return FlashHubNoticeUi(
                kind = FlashHubNoticeKind.KEY_CHANGED,
                peerId = conversationId,
                peerName = peerName,
                newCode = HubSealingFingerprint.short(pendingFingerprint),
                oldCode = HubSealingFingerprint.short(changedKey.pinned),
                pendingFingerprint = pendingFingerprint,
            )
        }
        if (peerOnline) return null
        return when (waiting) {
            HubWaitReason.NEEDS_UPDATE -> FlashHubNoticeUi(FlashHubNoticeKind.PEER_NEEDS_UPDATE, conversationId, peerName)
            HubWaitReason.SWITCHED_OFF -> FlashHubNoticeUi(FlashHubNoticeKind.HUB_SWITCHED_OFF, conversationId, peerName)
            HubWaitReason.IDENTITY_MISMATCH -> FlashHubNoticeUi(FlashHubNoticeKind.IDENTITY_MISMATCH, conversationId, peerName)
            HubWaitReason.NOT_VISIBLE -> FlashHubNoticeUi(FlashHubNoticeKind.PEER_NOT_VISIBLE, conversationId, peerName)
            HubWaitReason.KEY_CHANGED, null -> null
        }
    }
}
