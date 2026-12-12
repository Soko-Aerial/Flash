package com.transfer.flash.server.master

import org.slf4j.LoggerFactory

/**
 * Renews delegations before they run out (MASTER-MULTITENANT-PLAN §7.5): at master start and once a day, every organisation
 * whose delegation ends within 30 days gets serial + 1, valid 90 days, with the same device limit. Suspended organisations
 * are renewed too, so a resumed one is not refused for an expired delegation; organisations still being set up are not
 * (their first delegation comes from the provisioner).
 *
 * One organisation's failure is logged and audited and does not stop the others; the next run tries it again, and the hub
 * keeps its old delegation meanwhile (the file is only replaced by a complete new one).
 */
class DelegationRenewer(
    private val store: MasterStore,
    private val audit: MasterAudit,
    private val delegations: OrgDelegations,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val log = LoggerFactory.getLogger(DelegationRenewer::class.java)

    /** Renews what is due. Returns the ids renewed. */
    fun renewDue(): List<Long> {
        val renewed = ArrayList<Long>()
        for (org in store.orgs()) {
            if (org.status != OrgStatus.ACTIVE && org.status != OrgStatus.SUSPENDED) continue
            val now = clock()
            val validTo = store.secrets(org.orgId)?.delegationValidToMs ?: continue
            if (validTo - now >= OrgDelegations.RENEW_BEFORE_DAYS * OrgDelegations.DAY_MS) continue
            try {
                renew(org, ACTOR)
                renewed += org.orgId
            } catch (e: Exception) {
                val reason = (e.message ?: e.javaClass.simpleName).take(200)
                log.warn("master.delegation.renew org={} result=failed error={}", org.orgId, reason)
                audit.record(ACTOR, "org.delegation.renew_failed", "org:${org.orgId}", reason)
            }
        }
        return renewed
    }

    /**
     * Renews [org]'s delegation now, whatever its end date: serial + 1, valid [OrgDelegations.VALID_DAYS] days, the same
     * device limit, audited as `org.delegation.renew` by [actor]. The daily run uses it for each organisation that is due;
     * `master-debug-renew` uses it for one. Throws when the organisation has no root key or its hub key cannot be read.
     */
    fun renew(org: OrgRecord, actor: String): com.transfer.flash.core.hubprotocol.certs.DelegationCert {
        val cert = delegations.issue(
            org, delegations.hubPublicKey(org), maxDevices = null,
            validToMs = clock() + OrgDelegations.VALID_DAYS * OrgDelegations.DAY_MS,
            actor = actor, action = "org.delegation.renew",
        )
        log.info("master.delegation.renew org={} serial={} result=done", org.orgId, cert.serial)
        return cert
    }

    companion object {
        const val ACTOR: String = "master"
    }
}
