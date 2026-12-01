package com.transfer.flash.core.calling

/**
 * Why the coordinator refused to start (or join) a call, read by the host right after
 * `startCall`/`startGroupCall`/`joinGroupCall` returned false ([FlashCalling.lastStartRefusal]).
 *
 * It exists so a host names the real cause instead of guessing: Android used to tell a user whose
 * hub was simply down that they "must be paired" with the group's members.
 */
public sealed interface CallStartRefusal {
    /** Another call is already running on this device. */
    public data object Busy : CallStartRefusal

    /** The peer (1:1) or every group member is not one this device may call (not paired / not introduced). */
    public data object NotCallable : CallStartRefusal

    /** No usable ICE route: [reason] is the first resolver refusal (for a group, the first member's). */
    public data class NoRoute(
        public val reason: OffLanCallEligibility.Unavailable.Reason,
    ) : CallStartRefusal
}

/**
 * The sentence a host shows when a call could not be started.
 *
 * Shared so Android and Desktop cannot drift, and so the relay-only case names the actual cause
 * instead of "make sure the peer is reachable": the peer may be perfectly reachable while the
 * user's own privacy switch forbids every available path.
 */
public object FlashCallRefusalText {

    /** The user's relay-only switch is on but no TURN server is configured. */
    public const val RELAY_ONLY_WITHOUT_RELAY: String =
        "Calls are set to go through a relay only, but no relay server is configured."

    /** Anything else: no route, no session, or a refusal from the coordinator. */
    public const val GENERIC: String =
        "Couldn't start the call. Make sure the peer is reachable, then try again."

    /** The video variant of [GENERIC]. */
    public const val GENERIC_VIDEO: String =
        "Couldn't start the video call. Make sure the peer is reachable, then try again."

    /** [CallStartRefusal.Busy]. */
    public const val BUSY: String = "Couldn't start the call: another call is already running."

    /** [CallStartRefusal.NotCallable] for a 1:1 call. */
    public const val NOT_CALLABLE: String =
        "Couldn't start the call: this device is no longer paired with it."

    /** [CallStartRefusal.NotCallable] for a group call (ERROR-095). */
    public const val GROUP_NOT_CALLABLE: String =
        "Couldn't start the group call: none of its members can be called from this device " +
            "(you must be paired with them)."

    /** [OffLanCallEligibility.Unavailable.Reason.HUB_DISCONNECTED]. */
    public const val HUB_DISCONNECTED: String =
        "Couldn't start the call: it isn't on this network and the organisation hub is not connected."

    /** [OffLanCallEligibility.Unavailable.Reason.HUB_CALLING_UNSUPPORTED]. */
    public const val HUB_CALLING_UNSUPPORTED: String =
        "Couldn't start the call: it isn't on this network and the organisation hub doesn't carry calls."

    /** [OffLanCallEligibility.Unavailable.Reason.PEER_NOT_ENROLLED_FOR_HUB]. */
    public const val PEER_NOT_ON_HUB: String =
        "Couldn't start the call: it isn't on this network and can't be reached through the organisation hub."

    /** [OffLanCallEligibility.Unavailable.Reason.PEER_REVOKED]. */
    public const val PEER_REVOKED: String =
        "Couldn't start the call: this device's access has been revoked."

    /**
     * The sentence to show for a refusal.
     *
     * @param relayOnly Settings → Calling → "Calls only through a relay" is on.
     * @param relayAvailable at least one `turn:`/`turns:` server is configured.
     */
    public fun forRefusal(
        relayOnly: Boolean,
        relayAvailable: Boolean,
        video: Boolean = false,
    ): String = when {
        relayOnly && !relayAvailable -> RELAY_ONLY_WITHOUT_RELAY
        video -> GENERIC_VIDEO
        else -> GENERIC
    }

    /**
     * The sentence for a refusal whose cause the coordinator reported ([CallStartRefusal]).
     *
     * The relay-only-without-relay case still wins: it is the user's own setting and the one cause
     * they can fix from Settings. A null [refusal] (a host that refused before reaching the
     * coordinator) falls back to the generic sentence.
     */
    public fun forRefusal(
        refusal: CallStartRefusal?,
        relayOnly: Boolean,
        relayAvailable: Boolean,
        video: Boolean = false,
        group: Boolean = false,
    ): String {
        if (relayOnly && !relayAvailable) return RELAY_ONLY_WITHOUT_RELAY
        return when (refusal) {
            CallStartRefusal.Busy -> BUSY
            CallStartRefusal.NotCallable -> if (group) GROUP_NOT_CALLABLE else NOT_CALLABLE
            is CallStartRefusal.NoRoute -> when (refusal.reason) {
                OffLanCallEligibility.Unavailable.Reason.HUB_DISCONNECTED -> HUB_DISCONNECTED
                OffLanCallEligibility.Unavailable.Reason.HUB_CALLING_UNSUPPORTED -> HUB_CALLING_UNSUPPORTED
                OffLanCallEligibility.Unavailable.Reason.PEER_NOT_ENROLLED_FOR_HUB -> PEER_NOT_ON_HUB
                OffLanCallEligibility.Unavailable.Reason.PEER_REVOKED -> PEER_REVOKED
                OffLanCallEligibility.Unavailable.Reason.NO_COMPATIBLE_ROUTE ->
                    forRefusal(relayOnly, relayAvailable, video)
            }
            null -> forRefusal(relayOnly, relayAvailable, video)
        }
    }
}
