package com.transfer.flash.core.messaging

import com.transfer.flash.core.messaging.model.FlashNetworkTransport
import com.transfer.flash.core.messaging.model.FlashSelfMembership

/**
 * Whether a chat header should offer its call buttons.
 *
 * Split out of [RealFlashChatRepository] so the rule is exercised by a plain unit test: the
 * interesting cases are exactly the ones a header screenshot cannot tell apart from a bug.
 *
 * The one absolute veto is the user's relay-only switch with no TURN server configured
 * ([forbiddenByRelayOnly]): `CallRouteCapabilities.resolveCallIce` refuses **every** path in that
 * state, LAN included, so offering the button would be a dead tap that looks like a broken call.
 */
internal fun directCallActionsVisible(
    transport: FlashNetworkTransport,
    isColleaguePeer: Boolean,
    offLanCallSupported: Boolean,
    forbiddenByRelayOnly: Boolean,
): Boolean {
    if (forbiddenByRelayOnly) return false
    return when (transport) {
        FlashNetworkTransport.Lan -> true
        FlashNetworkTransport.Relay -> offLanCallSupported
        else -> if (isColleaguePeer) offLanCallSupported else true
    }
}

/** The group variant: an active membership plus the same relay-only veto. */
internal fun groupCallActionsVisible(
    selfMembership: FlashSelfMembership,
    forbiddenByRelayOnly: Boolean,
): Boolean = selfMembership == FlashSelfMembership.Active && !forbiddenByRelayOnly
