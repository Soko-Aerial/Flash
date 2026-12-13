package com.transfer.flash.server.tenancy

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * The emails the master sends (MASTER-MULTITENANT-PLAN §10.6.2), with the parameters each one needs. `:server:mail` renders
 * them from `mail/<id>.txt` and `.html`; a hub names one through [MasterHooks.queueMail]. `org` is always filled in by the
 * master from its own record of the organisation, never by the hub.
 */
enum class MailTemplateId(val id: String, val params: Set<String>) {
    ADMIN_WELCOME("admin_welcome", setOf("org", "link")),
    ADMIN_INVITE("admin_invite", setOf("inviter", "org", "link")),
    PASSWORD_RESET("password_reset", setOf("org", "email", "link")),
    PASSWORD_CHANGED("password_changed", setOf("org", "email", "time")),
    EMAIL_CHANGE_CONFIRM("email_change_confirm", setOf("org", "new_email", "link")),
    EMAIL_CHANGED_OLD("email_changed_old", setOf("org", "new_email_masked", "time")),
    EMAIL_CHANGED_NEW("email_changed_new", setOf("org", "new_email")),
    TOTP_REMOVED("totp_removed", setOf("org", "email")),
    MASTER_TEST("master_test", setOf("time")),
    /** INTERNET-CALLS-CLOUDFLARE-PLAN §5.3: a pool account passed its warn percent; to `FLASH_MASTER_ALERT_EMAILS`. */
    CF_USAGE_WARNING("cf_usage_warning", setOf("label", "percent", "included", "used")),
    ;

    companion object {
        private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneOffset.UTC)

        fun of(id: String): MailTemplateId? = entries.firstOrNull { it.id == id }

        /** A `{time}` parameter: minutes in UTC, as the templates say "(UTC)". */
        fun time(ms: Long): String = TIME.format(Instant.ofEpochMilli(ms))
    }
}

/** The master has no SMTP server configured (`FLASH_SMTP_HOST` unset, §10.6.1): the caller shows the link instead. */
class MailUnavailableException : IllegalStateException("The master has no mail server configured.")
