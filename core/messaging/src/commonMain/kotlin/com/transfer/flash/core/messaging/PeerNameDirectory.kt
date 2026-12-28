@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.messaging

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.model.FlashDeviceId
import com.transfer.flash.core.enterprise.OrgLease
import com.transfer.flash.core.enterprise.OrgPeerResolver
import com.transfer.flash.core.hubprotocol.HubNames
import com.transfer.flash.core.security.trust.FlashTrustStore

/**
 * Single source of truth for resolving a remote peer's display name (D8).
 *
 * Precedence order:
 * 1. Local alias set by this user for the peer (hook; unused today).
 * 2. Hub directory name ([OrgPeerResolver.displayName]) when the peer is an ORG member and the lease is valid.
 * 3. Trust-store name ([FlashTrustStore.getTrustedPeers]).
 * 4. Name announced in the current live session.
 * 5. NSD / discovered name.
 * 6. Device ID fallback (returned by [nameOrId]; [nameOf] returns `null` when levels 1–5 are unknown).
 */
@FlashInternalApi
public interface PeerNameDirectory {
    /**
     * Resolves the cleaned display name for peer [id] across levels 1–5, or `null` when nothing is known.
     */
    public fun nameOf(id: String): String?

    /**
     * Resolves the cleaned display name for peer [id] via [nameOf], falling back to [id] itself (level 6).
     */
    public fun nameOrId(id: String): String = nameOf(id) ?: id
}

/**
 * Default D8 implementation of [PeerNameDirectory].
 *
 * Every candidate name is normalised and stripped through [HubNames.clean] before being returned.
 * If a higher-priority source yields `null` (for instance blank or stripped down to empty), resolution
 * falls through to the next level.
 *
 * When both the Hub directory (level 2) and the trust store (level 3) have names and they differ,
 * [nameOf] returns the Hub directory name (level 2), and [conflictingDirectoryName] surfaces the
 * mismatch so callers can reconcile the trust store and persisted chat rows via
 * [reconcilePeerNameFromDirectory].
 */
@FlashInternalApi
public class DefaultPeerNameDirectory(
    private val trustStore: FlashTrustStore? = null,
    private val orgPeerResolver: OrgPeerResolver? = null,
    private val localAlias: (String) -> String? = { null },
    private val sessionName: (String) -> String? = { null },
    private val discoveredName: (String) -> String? = { null },
) : PeerNameDirectory {

    override fun nameOf(id: String): String? {
        if (id.isBlank()) return null
        return verifiedNameOf(id)
            ?: liveSessionName(id)
            ?: nsdDiscoveredName(id)
    }

    /**
     * Levels 1-3 only: names this device can vouch for (alias, Hub directory, stored at pairing). Levels 4-5 are what the
     * peer said about itself earlier, so a pairing prompt must not prefer them to the name in the request (SCH-11).
     */
    public fun verifiedNameOf(id: String): String? {
        if (id.isBlank()) return null
        return localAliasName(id) ?: orgDirectoryName(id) ?: trustStoreName(id)
    }

    /**
     * Returns the cleaned Hub directory name (level 2) if [id] is an active ORG member under a
     * valid lease and its Hub directory name differs from the trust-store name (level 3), or `null`
     * when there is no conflict.
     */
    public fun conflictingDirectoryName(id: String): String? {
        if (id.isBlank()) return null
        val dirName = orgDirectoryName(id) ?: return null
        val trustedName = trustStoreName(id) ?: return null
        return if (dirName != trustedName) dirName else null
    }

    private fun localAliasName(id: String): String? =
        localAlias(id)?.let(HubNames::clean)

    private fun orgDirectoryName(id: String): String? {
        val resolver = orgPeerResolver ?: return null
        if (resolver.lease.value !is OrgLease.Valid) return null
        if (!resolver.isKnownColleague(id)) return null
        return resolver.displayName(id)?.let(HubNames::clean)
    }

    private fun trustStoreName(id: String): String? {
        val store = trustStore ?: return null
        val deviceId = FlashDeviceId(id)
        if (store.isRevoked(deviceId)) return null
        return store.getTrustedPeers()[deviceId]?.let(HubNames::clean)
    }

    private fun liveSessionName(id: String): String? =
        sessionName(id)?.let(HubNames::clean)

    private fun nsdDiscoveredName(id: String): String? =
        discoveredName(id)?.let(HubNames::clean)
}
