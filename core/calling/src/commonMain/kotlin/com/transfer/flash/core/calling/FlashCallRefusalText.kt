package com.transfer.flash.core.calling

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
}
