package com.transfer.flash.server.admin

import com.transfer.flash.core.hubprotocol.HubErrorCodes
import com.transfer.flash.server.http.respondError
import com.transfer.flash.server.http.respondJson
import com.transfer.flash.server.tenancy.MailTemplateId
import com.transfer.flash.server.tenancy.MailUnavailableException
import com.transfer.flash.server.text.ConsoleEmail
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.post
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory

private val log = LoggerFactory.getLogger("com.transfer.flash.server.admin.SimpleConsoleLinks")

/** The sentences of the SIMPLE link and admin routes (§10.5); each is in the plan's table under the id in its comment. */
internal object SimpleLinkText {
    /** `setup_link_used` */
    const val SETUP_LINK_USED: String = "This link was already used or has expired. Ask your Flash contact for a new one."

    /** `reset_link_bad` */
    const val RESET_LINK_BAD: String = "This reset link was already used or has expired. Ask for a new one."

    /** `email_link_bad` */
    const val EMAIL_LINK_BAD: String = "This link was already used or has expired. Change your email again in Settings."

    /** `forgot_sent` */
    const val FORGOT_SENT: String = "If that email has a console account, we sent a reset link. It works for 60 minutes. Check your spam folder too."

    /** `reset_done` */
    const val RESET_DONE: String = "Your password was changed. Sign in with the new one."

    /** `email_change_sent` */
    fun emailChangeSent(email: String): String = "We sent a confirmation link to $email. Your sign-in email changes when you open it."

    /** `email_change_done` */
    fun emailChangeDone(email: String): String = "Your sign-in email is now $email."

    /** `admins_added` */
    fun adminsAdded(email: String): String = "We emailed $email a link to set up their account."

    /** `admins_last_owner` */
    const val LAST_OWNER: String = "An organisation needs at least one organisation admin. Add another one first."

    /** `admins_remove_self` */
    const val REMOVE_SELF: String = "You can't remove yourself. Ask another organisation admin to do it."

    /** `admins_email_taken` */
    const val EMAIL_TAKEN: String = "That email already has a console account in Flash."

    /** `admins_department_needed` */
    const val DEPARTMENT_NEEDED: String = "Choose a department for a department head."

    /** `email_invalid` */
    const val EMAIL_INVALID: String = "Enter an email address like name@example.com."

    /** `mail_unavailable` */
    const val MAIL_UNAVAILABLE: String = "Email isn't set up on this server. Ask your Flash contact for a link."
}

/** A link the console could not use (unknown, used or expired). */
internal const val ERR_LINK = "ERR_LINK"

/** The master has no mail server; the answer carries the link where an administrator may see it (§10.6.1). */
internal const val ERR_MAIL_UNAVAILABLE = "ERR_MAIL_UNAVAILABLE"

@Serializable
data class ForgotPasswordBody(val email: String)

@Serializable
data class LinkPasswordBody(val token: String, val newPassword: String)

@Serializable
data class LinkTokenBody(val token: String)

@Serializable
data class AccountEmailBody(val newEmail: String)

@Serializable
data class SimpleAdminCreateBody(val email: String, val role: String = AdminUser.ROLE_ORG_ADMIN, val departmentId: String? = null)

/** A sentence for the page to show, and the address it is about where there is one. */
@Serializable
data class MessageDto(val message: String, val email: String? = null)

/** `POST /setup/complete-link`: the new session, and whether this is the organisation's first admin (who also sees the logo step). */
@Serializable
data class SetupLinkDoneDto(
    val username: String,
    val role: String,
    val csrfToken: String,
    val expiresAtMs: Long,
    val email: String,
    val firstAdmin: Boolean,
)

/** SIMPLE `POST /admins`: the new administrator; [link] only when mail is off, for the adding admin to pass on (§10.6.1). */
@Serializable
data class AdminInvitedDto(val username: String, val email: String, val mailSent: Boolean, val message: String, val link: String? = null)

/**
 * Queues a notice that only informs (password changed, email changed): the action already happened, so a mail that cannot be
 * queued is logged with its template, never the address or a link, and does not fail the request.
 */
private suspend fun AdminApiDeps.notify(to: String, template: MailTemplateId, params: Map<String, String>) {
    if (!masterHooks.mailEnabled) return
    try {
        masterHooks.queueMail(to, template, params)
    } catch (e: Exception) {
        log.warn("Could not queue {} to {}: {}", template.id, ConsoleEmail.mask(to), e.javaClass.simpleName)
    }
}

/**
 * The SIMPLE console's link routes (MASTER-MULTITENANT-PLAN §10.2, §10.6.3) and its admin management (§10.4). Each one is 404
 * on a FULL hub. The four public ones need no session but pass the listener and CSRF checks; a token travels in the body,
 * never the URL, and is compared as a hash.
 */
internal fun Route.simpleLinkRoutes(d: AdminApiDeps) {
    post("/password/forgot") {
        if (!call.preAuth(d) || !call.simpleOnly(d)) return@post
        val b = call.body<ForgotPasswordBody>() ?: return@post
        if (!d.masterHooks.mailEnabled) {
            return@post call.respondError(HttpStatusCode.ServiceUnavailable, ERR_MAIL_UNAVAILABLE, SimpleLinkText.MAIL_UNAVAILABLE)
        }
        val address = ConsoleEmail.normalize(b.email)
        val ipOk = d.limits.consoleForgotIp.tryAcquire(d.web.clientKey(call))
        val emailOk = d.limits.consoleForgotEmail.tryAcquire("forgot:${address ?: b.email.trim().lowercase()}")
        if (!ipOk || !emailOk) {
            log.info("mail.forgot limited to={}", ConsoleEmail.mask(b.email))
        } else if (address != null) {
            val found = d.accounts.requestReset(address)
            if (found != null) {
                val (admin, link) = found
                d.audit.logUnauthenticated(admin.username, "admin.password.forgot", "")
                d.notify(address, MailTemplateId.PASSWORD_RESET, mapOf("email" to address, "link" to d.accounts.linkUrl(LinkPurpose.RESET, link.token)))
            }
        }
        call.respondJson(MessageDto(SimpleLinkText.FORGOT_SENT), HttpStatusCode.Accepted)
    }

    post("/password/reset") {
        if (!call.preAuth(d) || !call.simpleOnly(d)) return@post
        if (!d.limits.adminLogin.tryAcquire(d.web.clientKey(call))) return@post call.tooMany()
        val b = call.body<LinkPasswordBody>() ?: return@post
        if (!d.admins.acceptsPassword(b.newPassword)) {
            return@post call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, SimpleConsoleText.PASSWORD_RULE)
        }
        val admin = d.accounts.setPasswordByLink(b.token, LinkPurpose.RESET, b.newPassword)
            ?: return@post call.respondError(HttpStatusCode.Gone, ERR_LINK, SimpleLinkText.RESET_LINK_BAD)
        d.audit.logUnauthenticated(admin.username, "admin.password.reset", "by link")
        admin.email?.let { d.notify(it, MailTemplateId.PASSWORD_CHANGED, mapOf("email" to it, "time" to MailTemplateId.time(d.clock()))) }
        call.respondJson(MessageDto(SimpleLinkText.RESET_DONE))
    }

    post("/setup/complete-link") {
        if (!call.preAuth(d) || !call.simpleOnly(d)) return@post
        if (!d.limits.adminLogin.tryAcquire(d.web.clientKey(call))) return@post call.tooMany()
        val b = call.body<LinkPasswordBody>() ?: return@post
        if (!d.admins.acceptsPassword(b.newPassword)) {
            return@post call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, SimpleConsoleText.PASSWORD_RULE)
        }
        val target = d.accounts.peek(b.token, LinkPurpose.SETUP)
        val admin = target?.let { d.accounts.setPasswordByLink(b.token, LinkPurpose.SETUP, b.newPassword) }
            ?: return@post call.respondError(HttpStatusCode.Gone, ERR_LINK, SimpleLinkText.SETUP_LINK_USED)
        val session = d.admins.createSession(admin.username, admin.role, d.web.clientKey(call))
        d.web.setSessionCookie(call, session)
        d.audit.log(admin.username, "admin.setup.link", "from ${d.web.clientIp(call)}")
        call.respondJson(
            SetupLinkDoneDto(
                session.username, session.role, session.csrfToken, session.expiresAtMs, admin.email.orEmpty(),
                firstAdmin = target.createdBy == LINK_BY_MASTER,
            ),
        )
    }

    post("/email/confirm") {
        if (!call.preAuth(d) || !call.simpleOnly(d)) return@post
        if (!d.limits.adminLogin.tryAcquire(d.web.clientKey(call))) return@post call.tooMany()
        val b = call.body<LinkTokenBody>() ?: return@post
        // The master's reconcile job may have dropped the reservation made at the request; hold the address again first.
        val pending = d.accounts.peek(b.token, LinkPurpose.EMAIL_CHANGE)?.newEmail
        if (pending != null && !d.masterHooks.reserveConsoleEmail(pending)) {
            return@post call.respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, SimpleLinkText.EMAIL_TAKEN)
        }
        when (val r = d.accounts.confirmEmail(b.token)) {
            EmailConfirm.LinkBad -> call.respondError(HttpStatusCode.Gone, ERR_LINK, SimpleLinkText.EMAIL_LINK_BAD)
            EmailConfirm.Taken -> call.respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, SimpleLinkText.EMAIL_TAKEN)
            is EmailConfirm.Changed -> {
                d.web.clearSessionCookie(call)
                d.audit.logUnauthenticated(r.username, "admin.email.change", "${ConsoleEmail.mask(r.oldEmail)} -> ${ConsoleEmail.mask(r.newEmail)}")
                d.releaseEmail(r.oldEmail)
                val time = MailTemplateId.time(d.clock())
                d.notify(r.oldEmail, MailTemplateId.EMAIL_CHANGED_OLD, mapOf("new_email_masked" to ConsoleEmail.mask(r.newEmail), "time" to time))
                d.notify(r.newEmail, MailTemplateId.EMAIL_CHANGED_NEW, mapOf("new_email" to r.newEmail))
                call.respondJson(MessageDto(SimpleLinkText.emailChangeDone(r.newEmail), r.newEmail))
            }
        }
    }

    post("/account/email") {
        val session = call.adminSession(d) ?: return@post
        if (!call.simpleOnly(d)) return@post
        val b = call.body<AccountEmailBody>() ?: return@post
        val address = ConsoleEmail.normalize(b.newEmail)
            ?: return@post call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, SimpleLinkText.EMAIL_INVALID)
        val me = d.admins.getAdmin(session.username) ?: return@post call.notFound()
        if (address == me.email) return@post call.respondJson(MessageDto(SimpleLinkText.emailChangeDone(address), address))
        if (!d.masterHooks.mailEnabled) {
            return@post call.respondError(HttpStatusCode.ServiceUnavailable, ERR_MAIL_UNAVAILABLE, SimpleLinkText.MAIL_UNAVAILABLE)
        }
        if (d.admins.loadAdminByEmail(address) != null || !d.masterHooks.reserveConsoleEmail(address)) {
            return@post call.respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, SimpleLinkText.EMAIL_TAKEN)
        }
        var queued = false
        try {
            val link = d.accounts.createLink(session.username, LinkPurpose.EMAIL_CHANGE, address, session.username)
            d.masterHooks.queueMail(address, MailTemplateId.EMAIL_CHANGE_CONFIRM, mapOf("new_email" to address, "link" to d.accounts.linkUrl(LinkPurpose.EMAIL_CHANGE, link.token)))
            queued = true
        } finally {
            if (!queued && d.admins.loadAdminByEmail(address) == null) d.releaseEmail(address)
        }
        d.audit.log(session.username, "admin.email.change.request", "to=${ConsoleEmail.mask(address)}")
        call.respondJson(MessageDto(SimpleLinkText.emailChangeSent(address), address), HttpStatusCode.Accepted)
    }

    delete("/admins/{username}") {
        val session = call.adminSession(d) ?: return@delete
        if (!call.requireOrg(d.scopeOf(session))) return@delete
        if (!call.simpleOnly(d)) return@delete
        val name = call.parameters["username"].orEmpty()
        if (name == session.username) {
            return@delete call.respondError(HttpStatusCode.Forbidden, HubErrorCodes.ERR_FORBIDDEN, SimpleLinkText.REMOVE_SELF)
        }
        when (val r = d.accounts.removeAdmin(name)) {
            AdminRemoval.NotFound -> call.notFound()
            AdminRemoval.LastOwner -> call.respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, SimpleLinkText.LAST_OWNER)
            is AdminRemoval.Removed -> {
                d.audit.log(session.username, "admin.remove", "admin=$name email=${r.email?.let(ConsoleEmail::mask)}")
                r.email?.let { d.releaseEmail(it) }
                call.respondJson(OkDto())
            }
        }
    }
}

/** The username a link carries in `created_by` when the master operator made it (the first admin, §10.2). */
const val LINK_BY_MASTER: String = "master"

/**
 * SIMPLE `POST /admins` (§10.4): adds an administrator by email with no password and sends `admin_invite`, or, with mail off,
 * answers with the setup link for the adding admin to pass on. The address is reserved in the master's index first and
 * released again when this hub does not create the account.
 */
internal suspend fun ApplicationCall.simpleAddAdmin(d: AdminApiDeps, session: AdminSession) {
    val b = body<SimpleAdminCreateBody>() ?: return
    val address = ConsoleEmail.normalize(b.email)
        ?: return respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, SimpleLinkText.EMAIL_INVALID)
    val departments = when (b.role) {
        AdminUser.ROLE_ORG_ADMIN -> emptyList()
        AdminUser.ROLE_DEPT_HEAD -> {
            val id = b.departmentId?.trim().orEmpty()
            if (id.isEmpty() || d.directory.getDepartment(id) == null) {
                return respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, SimpleLinkText.DEPARTMENT_NEEDED)
            }
            listOf(id)
        }
        else -> return respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MSG_BAD_REQUEST)
    }
    if (d.admins.loadAdminByEmail(address) != null || !d.masterHooks.reserveConsoleEmail(address)) {
        return respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, SimpleLinkText.EMAIL_TAKEN)
    }
    var created: CreatedAdmin? = null
    try {
        created = d.accounts.createAdmin(address, b.role, departments, session.username)
    } finally {
        if (created == null && d.admins.loadAdminByEmail(address) == null) d.releaseEmail(address)
    }
    if (created == null) return respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, SimpleLinkText.EMAIL_TAKEN)
    val username = created.admin.username
    d.audit.log(session.username, "admin.create", "admin=$username role=${b.role} email=${ConsoleEmail.mask(address)}")
    val link = d.accounts.linkUrl(LinkPurpose.SETUP, created.link.token)
    val inviter = d.admins.getAdmin(session.username)?.email ?: session.username
    val sent = d.masterHooks.mailEnabled && try {
        d.masterHooks.queueMail(address, MailTemplateId.ADMIN_INVITE, mapOf("inviter" to inviter, "link" to link))
        true
    } catch (e: MailUnavailableException) {
        false
    }
    respondJson(
        if (sent) AdminInvitedDto(username, address, true, SimpleLinkText.adminsAdded(address))
        else AdminInvitedDto(username, address, false, SimpleLinkText.MAIL_UNAVAILABLE, link),
        HttpStatusCode.Created,
    )
}

/** Releases [email] from the master's index; a failure is left for the master's reconcile job (§7.8) and only logged. */
private suspend fun AdminApiDeps.releaseEmail(email: String) {
    try {
        masterHooks.releaseConsoleEmail(email)
    } catch (e: Exception) {
        log.warn("Could not release {} from the master's index: {}", ConsoleEmail.mask(email), e.javaClass.simpleName)
    }
}
