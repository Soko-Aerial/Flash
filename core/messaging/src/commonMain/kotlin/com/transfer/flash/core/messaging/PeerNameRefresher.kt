@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.messaging

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.logging.FlashLog
import com.transfer.flash.core.common.model.FlashDeviceId
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.enterprise.OrgLease
import com.transfer.flash.core.enterprise.OrgPeerResolver
import com.transfer.flash.core.hubprotocol.HubNames
import com.transfer.flash.core.persistence.db.dao.ConversationDao
import com.transfer.flash.core.persistence.db.dao.GroupMemberDao
import com.transfer.flash.core.security.trust.FlashTrustStore

private const val NAME_REFRESH_TAG: String = "NAME_REFRESH"

/**
 * Shared suspend helper for updating a peer's display name across [trustStore], [conversationDao],
 * and [groupMemberDao] when a live session or Hub directory sync reports a change (Phase 4 steps 3–4, D8).
 *
 * Guarantees:
 * - Cleans [rawNewName] with [HubNames.clean]; ignores `null`/blank/hostile-only names.
 * - Never renames a revoked device ([FlashTrustStore.isRevoked] or [OrgPeerResolver.isRevokedColleague]).
 * - Never renames an untrusted device unless it is a known ORG colleague under a valid lease (or
 *   [fromHubDirectory] is `true` for a verified directory sync update); unpaired ORG colleagues never
 *   receive a [FlashTrustStore.trustPeer] entry.
 * - When [fromHubDirectory] is `false` and [orgPeerResolver] holds an authoritative Hub directory name
 *   for [peerId] under a valid lease, the Hub name wins (D8 conflict reconciliation) so the trust
 *   store and chat rows converge to the directory name rather than a stale LAN hello.
 * - Compares against existing values in [trustStore], [conversationDao], and [groupMemberDao] before
 *   writing, so repeated emissions with the same name trigger zero writes.
 * - Invokes [onTitleChanged] with `(peerId, cleanedName)` only when at least one store/DB row changed.
 *
 * @return `true` if any stored record was updated, `false` otherwise.
 */
@FlashInternalApi
public suspend fun refreshPeerNameIfChanged(
    peerId: String,
    rawNewName: String,
    trustStore: FlashTrustStore,
    conversationDao: ConversationDao,
    groupMemberDao: GroupMemberDao? = null,
    orgPeerResolver: OrgPeerResolver? = null,
    fromHubDirectory: Boolean = false,
    onTitleChanged: (peerId: String, cleanedName: String) -> Unit = { _, _ -> },
): Boolean {
    if (peerId.isBlank()) return false
    val cleanedIncoming = HubNames.clean(rawNewName) ?: return false

    val deviceId = FlashDeviceId(peerId)
    if (trustStore.isRevoked(deviceId) || orgPeerResolver?.isRevokedColleague(peerId) == true) {
        return false
    }

    val isTrusted = trustStore.isTrusted(deviceId)
    val isOrgValid = isActiveOrgColleague(peerId, orgPeerResolver)
    if (!isTrusted && !isOrgValid && !fromHubDirectory) {
        return false
    }

    val targetName = if (fromHubDirectory) {
        cleanedIncoming
    } else {
        orgDirectoryName(peerId, orgPeerResolver) ?: cleanedIncoming
    }

    var anyChanged = false

    if (isTrusted) {
        val existingTrustName = trustStore.getTrustedPeers()[deviceId]
        if (existingTrustName != targetName) {
            when (val result = trustStore.trustPeer(deviceId, targetName)) {
                is FlashResult.Success -> anyChanged = true
                is FlashResult.Failure -> {
                    FlashLog.w(NAME_REFRESH_TAG, "trustPeer rename failed for ${peerId.take(8)}: ${result.error}")
                }
            }
        }
    }

    val existingConversation = conversationDao.get(peerId)
    if (existingConversation != null && !existingConversation.isGroup && existingConversation.title != targetName) {
        conversationDao.updateDirectTitle(peerId, targetName)
        anyChanged = true
    }

    if (groupMemberDao != null && needsLegacyGroupMemberRename(groupMemberDao, peerId, targetName)) {
        groupMemberDao.updateMemberDisplayName(peerId, targetName)
        anyChanged = true
    }

    if (anyChanged) {
        onTitleChanged(peerId, targetName)
    }
    return anyChanged
}

/**
 * Reconciles a D8 conflict by updating [trustStore], [conversationDao], and [groupMemberDao] to
 * match [orgPeerResolver]'s current Hub directory name for [peerId], when [orgPeerResolver] has a
 * valid lease and knows [peerId].
 */
@FlashInternalApi
public suspend fun reconcilePeerNameFromDirectory(
    peerId: String,
    trustStore: FlashTrustStore,
    conversationDao: ConversationDao,
    groupMemberDao: GroupMemberDao? = null,
    orgPeerResolver: OrgPeerResolver,
    onTitleChanged: (peerId: String, cleanedName: String) -> Unit = { _, _ -> },
): Boolean {
    val dirName = orgDirectoryName(peerId, orgPeerResolver) ?: return false
    return refreshPeerNameIfChanged(
        peerId = peerId,
        rawNewName = dirName,
        trustStore = trustStore,
        conversationDao = conversationDao,
        groupMemberDao = groupMemberDao,
        orgPeerResolver = orgPeerResolver,
        fromHubDirectory = true,
        onTitleChanged = onTitleChanged,
    )
}

private fun isActiveOrgColleague(peerId: String, orgPeerResolver: OrgPeerResolver?): Boolean {
    val resolver = orgPeerResolver ?: return false
    if (resolver.lease.value !is OrgLease.Valid) return false
    return resolver.isKnownColleague(peerId)
}

private fun orgDirectoryName(peerId: String, orgPeerResolver: OrgPeerResolver?): String? {
    if (!isActiveOrgColleague(peerId, orgPeerResolver)) return null
    return orgPeerResolver?.displayName(peerId)?.let(HubNames::clean)
}

private suspend fun needsLegacyGroupMemberRename(
    groupMemberDao: GroupMemberDao,
    peerId: String,
    targetName: String,
): Boolean {
    val groupIds = groupMemberDao.activeGroupIdsFor(peerId)
    for (groupId in groupIds) {
        val member = groupMemberDao.member(groupId, peerId) ?: continue
        if (member.certSig == null && member.displayName != targetName) {
            return true
        }
    }
    return false
}
