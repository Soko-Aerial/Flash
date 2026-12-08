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
    const val NAME_REQUIRED: String = "Enter the organisation's name."
    const val NAME_TOO_LONG: String = "Use 64 characters or fewer."
    const val MAX_DEVICES_RANGE: String = "Enter a number from 1 to 100000."
    const val MAX_DEVICES_LOW: String = "{org} already has {n} devices."
    const val ORG_RETRY: String = "Setting up {org} stopped at \"{step}\". Retry or discard it."
    const val ORG_DEGRADED: String = "{org} isn't running: {error}"
    const val ERROR_RETRY: String = "That didn't work: {error}. Try again."
    const val ORG_UNAVAILABLE: String = "This organisation is temporarily unavailable."
    const val ORG_SUSPENDED: String = "This organisation is suspended."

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
    )

    /** Fills `{name}` placeholders. */
    fun fill(template: String, vararg values: Pair<String, Any>): String =
        values.fold(template) { text, (name, value) -> text.replace("{$name}", value.toString()) }
}
