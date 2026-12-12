package com.transfer.flash.server.admin

import com.transfer.flash.core.hubprotocol.HubErrorCodes
import com.transfer.flash.server.http.QrCodeGenerator
import com.transfer.flash.server.http.respondError
import com.transfer.flash.server.http.respondJson
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.response.header
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import io.ktor.server.routing.route

/**
 * The sentences the SIMPLE console's routes answer with (MASTER-MULTITENANT-PLAN §10.5). The page shows the server's message,
 * so these are the plan's exact texts; each one is listed in the plan's table under the id in its comment.
 */
internal object SimpleConsoleText {
    /** `console_login_failed` */
    const val LOGIN_FAILED: String = "Email or password is wrong."

    /** `console_locked` */
    const val LOCKED: String = "Too many attempts. Try again in 15 minutes."

    /** `console_login_code_needed` */
    const val CODE_NEEDED: String = "Enter the code from your authenticator app."

    /** `console_login_code_wrong` */
    const val CODE_WRONG: String = "That code is not right. Enter the newest code from your authenticator app."

    /** `setup_password_rule` */
    const val PASSWORD_RULE: String = "At least 12 characters."

    /** `account_password_wrong` */
    const val CURRENT_PASSWORD_WRONG: String = "The current password is not right."

    /** `account_totp_already_on` */
    const val TOTP_ALREADY_ON: String = "Authenticator codes are already on."
}

/** The error code the console uses to show the authenticator code field (§10.1: codes are optional, asked only when on). */
internal const val ERR_TOTP_REQUIRED = "ERR_TOTP_REQUIRED"

/** SIMPLE `POST /login` (§10.1): email, password, and a code only when the administrator turned codes on. */
internal suspend fun ApplicationCall.simpleLogin(d: AdminApiDeps, ip: String, ipKey: String) {
    val b = body<EmailLoginBody>() ?: return
    val who = com.transfer.flash.server.text.ConsoleEmail.mask(b.email)
    when (val r = d.admins.authenticateByEmail(b.email, b.password, b.code, ipKey)) {
        is AuthResult.Success -> {
            d.web.setSessionCookie(this, r.session)
            d.audit.log(r.session.username, "admin.login", "from $ip")
            respondJson(LoginDto(r.session.username, r.session.role, r.session.csrfToken, r.session.expiresAtMs))
        }
        is AuthResult.Locked -> {
            d.audit.logUnauthenticated(who, "admin.login.locked", "locked for ${r.remainingSeconds}s from $ip")
            response.header("Retry-After", r.remainingSeconds.coerceAtLeast(1).toString())
            respondError(HttpStatusCode.TooManyRequests, HubErrorCodes.ERR_RATE_LIMIT, SimpleConsoleText.LOCKED)
        }
        is AuthResult.CodeRequired -> respondError(HttpStatusCode.Unauthorized, ERR_TOTP_REQUIRED, SimpleConsoleText.CODE_NEEDED)
        is AuthResult.CodeWrong -> {
            d.audit.logUnauthenticated(who, "admin.login.failed", "wrong code from $ip")
            respondError(HttpStatusCode.Unauthorized, ERR_TOTP_REQUIRED, SimpleConsoleText.CODE_WRONG)
        }
        is AuthResult.InvalidCredentials, is AuthResult.SetupRequired -> {
            d.audit.logUnauthenticated(who, "admin.login.failed", "from $ip")
            respondError(HttpStatusCode.Unauthorized, HubErrorCodes.ERR_AUTH, SimpleConsoleText.LOGIN_FAILED)
        }
    }
}

/**
 * SIMPLE self-service routes (§10.1a), each for the signed-in administrator only and 404 on a FULL hub:
 * `POST /account/password` and `POST /account/totp/enable|confirm|disable`. Changing the password ends every session.
 */
internal fun Route.simpleAccountRoutes(d: AdminApiDeps) {
    route("/account") {
        post("/password") {
            val session = call.adminSession(d) ?: return@post
            if (!call.simpleOnly(d)) return@post
            val b = call.body<AccountPasswordBody>() ?: return@post
            if (!d.admins.acceptsPassword(b.new)) {
                return@post call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, SimpleConsoleText.PASSWORD_RULE)
            }
            when (val r = d.admins.changeOwnPasswordLimited(session.username, b.current, b.new)) {
                is AdminAuthService.PasswordChange.Locked -> {
                    d.audit.logUnauthenticated(session.username, "admin.password.change.locked", "locked for ${r.remainingSeconds}s")
                    call.response.header("Retry-After", r.remainingSeconds.coerceAtLeast(1).toString())
                    return@post call.respondError(HttpStatusCode.TooManyRequests, HubErrorCodes.ERR_RATE_LIMIT, SimpleConsoleText.LOCKED)
                }
                AdminAuthService.PasswordChange.Wrong -> {
                    d.audit.logUnauthenticated(session.username, "admin.password.change.refused", "wrong current password")
                    return@post call.respondError(HttpStatusCode.Forbidden, HubErrorCodes.ERR_FORBIDDEN, SimpleConsoleText.CURRENT_PASSWORD_WRONG)
                }
                AdminAuthService.PasswordChange.Changed -> Unit
            }
            d.admins.revokeAllSessions(session.username)
            d.web.clearSessionCookie(call)
            d.audit.log(session.username, "admin.password.change", "")
            call.respondJson(OkDto())
        }

        post("/totp/enable") {
            val session = call.adminSession(d) ?: return@post
            if (!call.simpleOnly(d)) return@post
            val enrolment = d.admins.beginTotp(session.username)
                ?: return@post call.respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, SimpleConsoleText.TOTP_ALREADY_ON)
            call.respondJson(TotpEnrolmentDto(enrolment.secret, enrolment.otpAuthUri, QrCodeGenerator.generateSvg(enrolment.otpAuthUri)))
        }

        post("/totp/confirm") {
            val session = call.adminSession(d) ?: return@post
            if (!call.simpleOnly(d)) return@post
            val b = call.body<FreshCodeBody>() ?: return@post
            if (!d.admins.confirmTotp(session.username, b.code)) {
                return@post call.respondError(HttpStatusCode.BadRequest, ERR_TOTP_REQUIRED, SimpleConsoleText.CODE_WRONG)
            }
            d.audit.log(session.username, "admin.totp.enable", "")
            call.respondJson(OkDto())
        }

        post("/totp/disable") {
            val session = call.adminSession(d) ?: return@post
            if (!call.simpleOnly(d)) return@post
            val b = call.body<FreshCodeBody>() ?: return@post
            if (!d.admins.disableTotp(session.username, b.code)) {
                d.audit.logUnauthenticated(session.username, "admin.totp.disable.refused", "wrong code")
                return@post call.respondError(HttpStatusCode.BadRequest, ERR_TOTP_REQUIRED, SimpleConsoleText.CODE_WRONG)
            }
            d.audit.log(session.username, "admin.totp.disable", "")
            call.respondJson(OkDto())
        }
    }
}
