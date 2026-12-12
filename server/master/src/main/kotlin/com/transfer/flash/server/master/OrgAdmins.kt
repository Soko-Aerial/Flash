package com.transfer.flash.server.master

import com.transfer.flash.server.tenancy.AdminEmailChange
import com.transfer.flash.server.tenancy.AdminLink
import com.transfer.flash.server.tenancy.AdminLinkPurpose
import com.transfer.flash.server.tenancy.MailTemplateId
import com.transfer.flash.server.tenancy.MasterHooks
import com.transfer.flash.server.tenancy.TenantAdminPort
import com.transfer.flash.server.text.ConsoleEmail
import org.slf4j.LoggerFactory

/** A link the operator sees once, and whether it was also emailed (§7.5 step `ADMIN`, §7.7). */
data class OperatorLink(val link: AdminLink, val mailSent: Boolean)

/** The result of one of the master's actions on an organisation's administrators. */
sealed interface AdminAction {
    /** Done. [link] is set for the actions that make one (first admin, reset). */
    data class Done(val link: OperatorLink? = null) : AdminAction

    /** The request was refused with [message] (a §10.5a sentence); [invalid] when the address itself is malformed. */
    data class Refused(val message: String, val invalid: Boolean = false) : AdminAction

    /** The organisation's hub is not running, or the administrator does not exist. */
    data object Unavailable : AdminAction
    data object NotFound : AdminAction
}

/**
 * The master operator's actions on an organisation's console administrators (MASTER-MULTITENANT-PLAN §7.7, M6): add the first
 * administrator, send a password reset, change an email, remove an authenticator. Each one goes through the organisation's
 * [TenantAdminPort], is audited in `master_audit` with masked addresses, and mails the administrator through the
 * organisation's own [MasterHooks], so the mail carries the organisation's name. A link is also shown once to the operator,
 * because mail may be off or land in spam.
 *
 * The master's email index is kept the way §7.8 says: reserve first, then change the hub, then release in a `finally` what
 * did not happen; the reconcile job repairs a crash between the two.
 */
class OrgAdmins(
    private val store: MasterStore,
    private val audit: MasterAudit,
    private val runtimes: TenantRuntimes,
    private val hooksFor: (Long) -> MasterHooks,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private fun port(org: OrgRecord): TenantAdminPort? = runtimes.running(org.orgId)?.admins

    /** For an active organisation that has no administrator yet (both M3 test organisations, §15 M6 decision 7). */
    suspend fun addFirstAdmin(org: OrgRecord, email: String, actor: String): AdminAction {
        val address = ConsoleEmail.normalize(email) ?: return AdminAction.Refused(MasterStrings.EMAIL_INVALID, invalid = true)
        val port = port(org) ?: return AdminAction.Unavailable
        if (port.listAdmins().isNotEmpty()) return AdminAction.Refused(MasterStrings.fill(MasterStrings.ORG_HAS_ADMIN, "org" to org.displayName))
        val hooks = hooksFor(org.orgId)
        if (!hooks.reserveConsoleEmail(address)) return AdminAction.Refused(MasterStrings.EMAIL_TAKEN)
        var link: AdminLink? = null
        try {
            link = port.createFirstAdmin(address)
        } finally {
            if (link == null) hooks.releaseConsoleEmail(address)
        }
        val created = link ?: return AdminAction.Refused(MasterStrings.fill(MasterStrings.ORG_HAS_ADMIN, "org" to org.displayName))
        audit.record(actor, "org.admin.first", "org:${org.orgId}", "admin=${created.username} email=${ConsoleEmail.mask(address)}")
        return AdminAction.Done(OperatorLink(created, welcome(hooks, created)))
    }

    /** §7.7 "Send password reset email": a 60-minute reset link, emailed and shown once. */
    suspend fun sendReset(org: OrgRecord, username: String, actor: String): AdminAction {
        val port = port(org) ?: return AdminAction.Unavailable
        val link = port.createLink(username, AdminLinkPurpose.RESET) ?: return AdminAction.NotFound
        audit.record(actor, "master.admin.reset", "org:${org.orgId}", "admin=${link.username} email=${ConsoleEmail.mask(link.email)}")
        val sent = mail(hooksFor(org.orgId), link.email, MailTemplateId.PASSWORD_RESET, mapOf("email" to link.email, "link" to link.link))
        return AdminAction.Done(OperatorLink(link, sent))
    }

    /** §7.7 "Change email": reserve the new address, move it on the hub (ending that admin's sessions), tell both addresses. */
    suspend fun changeEmail(org: OrgRecord, username: String, newEmail: String, actor: String): AdminAction {
        val address = ConsoleEmail.normalize(newEmail) ?: return AdminAction.Refused(MasterStrings.EMAIL_INVALID, invalid = true)
        val port = port(org) ?: return AdminAction.Unavailable
        val admins = port.listAdmins()
        val admin = admins.firstOrNull { it.username == username } ?: return AdminAction.NotFound
        if (admin.email == address) return AdminAction.Done()
        if (admins.any { it.username != username && it.email == address }) return AdminAction.Refused(MasterStrings.EMAIL_TAKEN)
        val hooks = hooksFor(org.orgId)
        if (!hooks.reserveConsoleEmail(address)) return AdminAction.Refused(MasterStrings.EMAIL_TAKEN)
        var result: AdminEmailChange? = null
        try {
            result = port.changeEmail(username, address)
        } finally {
            // Taken means another administrator of this same organisation already holds the address; never drop their index row.
            if (result !is AdminEmailChange.Changed && result != AdminEmailChange.Taken) hooks.releaseConsoleEmail(address)
        }
        return when (result) {
            AdminEmailChange.NotFound -> AdminAction.NotFound
            AdminEmailChange.Taken -> AdminAction.Refused(MasterStrings.EMAIL_TAKEN)
            is AdminEmailChange.Changed -> {
                val old = result.oldEmail
                if (old != null && old != address) hooks.releaseConsoleEmail(old)
                audit.record(
                    actor, "master.admin.email", "org:${org.orgId}",
                    "admin=$username from=${old?.let(ConsoleEmail::mask)} to=${ConsoleEmail.mask(address)}",
                )
                val time = MailTemplateId.time(clock())
                if (old != null) mail(hooks, old, MailTemplateId.EMAIL_CHANGED_OLD, mapOf("new_email_masked" to ConsoleEmail.mask(address), "time" to time))
                mail(hooks, address, MailTemplateId.EMAIL_CHANGED_NEW, mapOf("new_email" to address))
                AdminAction.Done()
            }
        }
    }

    /** §7.7 "Remove authenticator": the only way to recover a lost one. The administrator is told. */
    suspend fun removeTotp(org: OrgRecord, username: String, actor: String): AdminAction {
        val port = port(org) ?: return AdminAction.Unavailable
        val admin = port.removeTotp(username) ?: return AdminAction.NotFound
        audit.record(actor, "master.admin.totp.remove", "org:${org.orgId}", "admin=${admin.username}")
        admin.email?.let { mail(hooksFor(org.orgId), it, MailTemplateId.TOTP_REMOVED, mapOf("email" to it)) }
        return AdminAction.Done()
    }

    companion object {
        private val log = LoggerFactory.getLogger(OrgAdmins::class.java)
        /** Queues `admin_welcome` with the first admin's setup link; false when mail is off or the queue refused it. */
        suspend fun welcome(hooks: MasterHooks, link: AdminLink): Boolean =
            mail(hooks, link.email, MailTemplateId.ADMIN_WELCOME, mapOf("link" to link.link))

        /**
         * Queues one email through the organisation's hooks. False when mail is off or the queue refused: the operator then
         * passes the link on by hand. The failure is logged by template and masked address, never with the link.
         */
        suspend fun mail(hooks: MasterHooks, to: String, template: MailTemplateId, params: Map<String, String>): Boolean {
            if (!hooks.mailEnabled) return false
            return try {
                hooks.queueMail(to, template, params)
                true
            } catch (e: Exception) {
                log.warn("master.mail.queue template={} to={} result=failed error={}", template.id, ConsoleEmail.mask(to), e.javaClass.simpleName)
                false
            }
        }
    }
}
