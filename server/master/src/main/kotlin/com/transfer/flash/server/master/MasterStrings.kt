package com.transfer.flash.server.master

/**
 * The sentences the master's server side sends (API refusals and the front door), exactly as in MASTER-MULTITENANT-PLAN
 * §10.5a. The console's own labels live in `master-ui/js/strings/en.js`. `MasterStringsTest` checks both against the plan's
 * table, so a sentence cannot drift from the plan.
 */
object MasterStrings {
    const val LOGIN_FAILED: String = "Wrong username, password or code."
    const val LOGIN_LOCKED: String = "Too many tries. Try again in {minutes} minutes."
    const val SESSION_ENDED: String = "Your session ended. Sign in again."
    const val SLUG_FORMAT: String = "Use 3 to 32 lowercase letters, digits or hyphens, starting and ending with a letter or digit."
    const val SLUG_RESERVED: String = "That address is reserved. Choose another."
    const val SLUG_TAKEN: String = "Another organisation already uses that address."
    const val MASTER_FULL: String = "This server has no room for another organisation. Add another master server to create more."
    const val NAME_REQUIRED: String = "Enter the organisation's name."
    const val NAME_TOO_LONG: String = "Use 64 characters or fewer."
    const val MAX_DEVICES_RANGE: String = "Enter a number from 1 to 100000."
    const val MAX_DEVICES_LOW: String = "{org} already has {n} devices."
    const val ORG_RETRY: String = "Setting up {org} stopped at \"{step}\". Retry or discard it."
    const val ORG_DEGRADED: String = "{org} isn't running: {error}"
    const val ERROR_RETRY: String = "That didn't work: {error}. Try again."
    const val ORG_UNAVAILABLE: String = "This organisation is temporarily unavailable."
    const val ORG_SUSPENDED: String = "This organisation is suspended."
    const val EMAIL_INVALID: String = "Enter an email address like name@example.com."
    const val EMAIL_TAKEN: String = "That email already has a console account in Flash."
    const val ORG_HAS_ADMIN: String = "{org} already has an administrator."
    const val MAIL_OFF: String = "Email isn't set up. Links are shown here instead."
    const val MAIL_TEST_SENT: String = "Test email sent to {email}."
    const val CONSOLE_ENTRY_TITLE: String = "Sign in to your organisation console"
    const val CONSOLE_ENTRY_EMAIL: String = "Work email"
    const val CONSOLE_ENTRY_NEXT: String = "Continue"
    const val CONSOLE_EMAIL_UNKNOWN: String = "We don't have a console account for that email. Ask your Flash contact for a setup link."

    // Stream C, Cloudflare pool (INTERNET-CALLS-CLOUDFLARE-PLAN §4.5); the plan's "Added in C1/C2" table.
    const val CF_LABEL_INVALID: String = "Use 1 to 64 characters for the account's name."
    const val CF_LABEL_TAKEN: String = "Another account already has that name."
    const val CF_ACCOUNT_ID_INVALID: String = "A Cloudflare account ID is 32 characters, 0-9 and a-f."
    const val CF_ACCOUNT_TAKEN: String = "That Cloudflare account is already in the pool."
    const val CF_TOKEN_INVALID: String = "Paste the API token exactly as Cloudflare showed it."
    const val CF_INCLUDED_INVALID: String = "Enter a number of GB from 0 to 1000000."
    const val CF_WARN_INVALID: String = "Enter a percentage from 1 to 100."
    const val CF_TOKEN_NO_TURN: String = "This token can't create TURN keys (Cloudflare answered {code})."
    const val CF_TOKEN_NO_ANALYTICS: String = "This token can't read analytics (Cloudflare answered {code})."
    const val CF_ACCOUNT_REFUSED: String = "Cloudflare didn't accept this account ({code})."
    const val CF_MOVE_FIRST: String = "Move {n} organisations to another account first."
    const val CF_BACKUP_SAME: String = "Choose a different account for the backup."
    const val CF_BACKUP_NEEDS_PRIMARY: String = "Choose a primary account before a backup."
    const val CF_ACCOUNT_INACTIVE: String = "That account is disabled. Choose an active one."
    const val CF_KEY_FAILED: String = "Cloudflare didn't create the TURN key ({code}). Nothing was changed."

    /** Plan id → sentence, for the test and for nothing else. */
    val BY_ID: Map<String, String> = mapOf(
        "m_login_failed" to LOGIN_FAILED,
        "m_login_locked" to LOGIN_LOCKED,
        "m_session_ended" to SESSION_ENDED,
        "m_slug_format" to SLUG_FORMAT,
        "m_slug_reserved" to SLUG_RESERVED,
        "m_slug_taken" to SLUG_TAKEN,
        "m_name_required" to NAME_REQUIRED,
        "m_name_too_long" to NAME_TOO_LONG,
        "m_max_devices_range" to MAX_DEVICES_RANGE,
        "m_max_devices_low" to MAX_DEVICES_LOW,
        "m_org_retry" to ORG_RETRY,
        "m_org_degraded" to ORG_DEGRADED,
        "m_error_retry" to ERROR_RETRY,
        "org_unavailable" to ORG_UNAVAILABLE,
        "org_suspended" to ORG_SUSPENDED,
        "email_invalid" to EMAIL_INVALID,
        "admins_email_taken" to EMAIL_TAKEN,
        "m_org_has_admin" to ORG_HAS_ADMIN,
        "m_mail_off" to MAIL_OFF,
        "m_mail_test_sent" to MAIL_TEST_SENT,
        "console_entry_title" to CONSOLE_ENTRY_TITLE,
        "console_entry_email" to CONSOLE_ENTRY_EMAIL,
        "console_entry_next" to CONSOLE_ENTRY_NEXT,
        "console_email_unknown" to CONSOLE_EMAIL_UNKNOWN,
        "m_cf_label_invalid" to CF_LABEL_INVALID,
        "m_cf_label_taken" to CF_LABEL_TAKEN,
        "m_cf_account_id_invalid" to CF_ACCOUNT_ID_INVALID,
        "m_cf_account_taken" to CF_ACCOUNT_TAKEN,
        "m_cf_token_invalid" to CF_TOKEN_INVALID,
        "m_cf_included_invalid" to CF_INCLUDED_INVALID,
        "m_cf_warn_invalid" to CF_WARN_INVALID,
        "m_cf_token_no_turn" to CF_TOKEN_NO_TURN,
        "m_cf_token_no_analytics" to CF_TOKEN_NO_ANALYTICS,
        "m_cf_account_refused" to CF_ACCOUNT_REFUSED,
        "m_cf_move_first" to CF_MOVE_FIRST,
        "m_cf_backup_same" to CF_BACKUP_SAME,
        "m_cf_backup_needs_primary" to CF_BACKUP_NEEDS_PRIMARY,
        "m_cf_account_inactive" to CF_ACCOUNT_INACTIVE,
        "m_cf_key_failed" to CF_KEY_FAILED,
    )

    /** Fills `{name}` placeholders. */
    fun fill(template: String, vararg values: Pair<String, Any>): String =
        values.fold(template) { text, (name, value) -> text.replace("{$name}", value.toString()) }
}
