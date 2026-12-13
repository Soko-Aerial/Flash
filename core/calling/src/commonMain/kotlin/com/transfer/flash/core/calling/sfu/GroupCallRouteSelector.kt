package com.transfer.flash.core.calling.sfu

/**
 * Single media transport route chosen for one group call (INTERNET-CALLS-CLOUDFLARE-PLAN §6.1, ADR-398).
 *
 * One call uses exactly one route and never splits or switches mid-call in Phase C3.
 */
public enum class GroupCallRoute {
    /** Every participant is reachable directly on the LAN (never touches Cloudflare TURN or SFU). */
    LAN_MESH,

    /** Internet group call over Cloudflare Realtime SFU with mandatory C3-E2EE frame encryption. */
    CLOUDFLARE_SFU,

    /** Fallback mesh over TURN (mixed builds lacking `sfu1`, hub without `sfu1`, or missing group E2EE key). */
    TURN_MESH,
}

/**
 * Deterministic route selector implementing INTERNET-CALLS-CLOUDFLARE-PLAN §6.1 and OD-2:
 * - **LAN:** every member is directly reachable on the LAN and user relay-only privacy mode is off.
 * - **SFU:** at least one member is internet-only (or user relay-only is on), the hub advertises `sfu1`,
 *   every member's build advertises `sfu1`, **and** a `GROUP_SEALED_V1` epoch key is available (fail-closed E2EE).
 * - **Mesh over TURN:** otherwise (including mixed old/new builds).
 */
public object GroupCallRouteSelector {
    public fun selectOutgoingRoute(
        allLanReachable: Boolean,
        userRelayOnly: Boolean,
        hubSupportsSfu: Boolean,
        allMembersSupportSfu: Boolean,
        hasGroupMediaKey: Boolean,
    ): GroupCallRoute = when {
        allLanReachable && !userRelayOnly -> GroupCallRoute.LAN_MESH
        hubSupportsSfu && allMembersSupportSfu && hasGroupMediaKey -> GroupCallRoute.CLOUDFLARE_SFU
        else -> GroupCallRoute.TURN_MESH
    }

    /**
     * Resolves an inbound group invite's route without ever splitting the room:
     * - If the invite did not select SFU (`inviteRequestsSfu == false`), returns [GroupCallRoute.TURN_MESH]
     *   (existing per-leg mesh, where LAN legs still gather host-only).
     * - If the invite selected SFU (`inviteRequestsSfu == true`), returns [GroupCallRoute.CLOUDFLARE_SFU]
     *   only when this host has SFU support, the hub advertises `sfu1`, and a group E2EE key exists;
     *   returns `null` otherwise (decline rather than split).
     */
    public fun resolveInboundRoute(
        inviteRequestsSfu: Boolean,
        localSupportsSfu: Boolean,
        hubSupportsSfu: Boolean,
        hasGroupMediaKey: Boolean,
    ): GroupCallRoute? = when {
        !inviteRequestsSfu -> GroupCallRoute.TURN_MESH
        localSupportsSfu && hubSupportsSfu && hasGroupMediaKey -> GroupCallRoute.CLOUDFLARE_SFU
        else -> null
    }
}
