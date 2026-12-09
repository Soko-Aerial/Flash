package com.transfer.flash.server.master

import com.transfer.flash.server.storage.immediate
import com.transfer.flash.server.text.ConsoleEmail
import org.slf4j.LoggerFactory

/**
 * Keeps `master_console_logins` equal to the organisations' own administrators (MASTER-MULTITENANT-PLAN §7.8). The hubs are
 * the source of truth; the index serves the front door's `/console` page and keeps an address in one organisation. A crash
 * between a reservation and the hub's write, or a release that failed, leaves the index wrong; this job, at master start and
 * every hour, rewrites each running organisation's rows from its hub's list. An organisation still being set up keeps the
 * first administrator's address reserved at create. An address two organisations both use is left with the one that holds
 * it and logged, never moved.
 */
class ConsoleLoginReconciler(
    private val store: MasterStore,
    private val audit: MasterAudit,
    private val runtimes: TenantRuntimes,
) {
    private val log = LoggerFactory.getLogger(ConsoleLoginReconciler::class.java)

    /** Reconciles every running active or suspended organisation; returns how many rows changed. */
    suspend fun reconcile(): Int {
        var changed = 0
        for (org in store.orgs()) {
            if (org.status != OrgStatus.ACTIVE && org.status != OrgStatus.SUSPENDED) continue
            val admins = runtimes.running(org.orgId)?.admins ?: continue
            val emails = try {
                admins.listAdmins().mapNotNull { it.email }.toSet()
            } catch (e: Exception) {
                log.warn("master.console.reconcile org={} result=failed error={}", org.orgId, e.javaClass.simpleName)
                continue
            }
            val sync = store.db.immediate { conn ->
                store.syncConsoleLogins(conn, org.orgId, emails).also {
                    if (it.added + it.removed > 0 || it.conflicts.isNotEmpty()) {
                        audit.record(
                            conn, "master", "console.email.reconcile", "org:${org.orgId}",
                            "added=${it.added} removed=${it.removed} conflicts=${it.conflicts.joinToString(",") { e -> ConsoleEmail.mask(e) }}",
                        )
                    }
                }
            }
            for (email in sync.conflicts) {
                log.warn("master.console.reconcile org={} email={} result=conflict", org.orgId, ConsoleEmail.mask(email))
            }
            changed += sync.added + sync.removed
        }
        return changed
    }
}
