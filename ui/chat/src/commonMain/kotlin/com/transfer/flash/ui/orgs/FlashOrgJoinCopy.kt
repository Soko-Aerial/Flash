package com.transfer.flash.ui.orgs

/**
 * Every sentence of the organisation onboarding screens (UI-080), exactly as MASTER-MULTITENANT-PLAN §11.4 writes it.
 * `FlashOrgJoinCopyTest` compares [BY_ID] with that table, so a sentence changes in the plan and here together.
 *
 * Placeholders are `{org}`, `{query}`, `{time}`, `{reason}`, `{current}`, `{count}`, `{name}` and `{description}`; [fill]
 * replaces them, and the named helpers below say which ones each sentence takes.
 */
public object FlashOrgJoinCopy {
    public const val ORGCHOOSER_TITLE: String = "Do you belong to an organisation?"
    public const val ORGCHOOSER_BODY: String = "Join it to message and call colleagues over the internet. You can still use Flash nearby without one."
    public const val ORGCHOOSER_FIND: String = "Find my organisation"
    public const val ORGCHOOSER_INVITE: String = "I have an invite link"
    public const val ORGCHOOSER_LATER: String = "Not now"
    public const val ORGLIST_TITLE: String = "Find your organisation"
    public const val ORGLIST_SEARCH: String = "Search organisations"
    public const val ORGLIST_EMPTY: String = "No organisations match \"{query}\"."
    public const val ORGLIST_NONE: String = "No organisations are listed yet."
    public const val ORGLIST_OFFLINE: String = "Can't reach the organisation list. Check your internet connection."
    public const val ORGLIST_RETRY: String = "Try again"
    public const val OJR_NAME_LABEL: String = "Your name"
    public const val OJR_NOTE_LABEL: String = "Note for the admin (optional)"
    public const val OJR_REQUEST: String = "Request to join"
    public const val OJR_FOOTER: String = "{org}'s admin will see your name and this device. You join when they accept."
    public const val OJR_PENDING_TITLE: String = "Waiting for {org} to accept you"
    public const val OJR_PENDING_SINCE: String = "Sent {time}"
    public const val OJR_CANCEL: String = "Cancel request"
    public const val OJR_ACCEPTED: String = "You're in {org}"
    public const val OJR_ACCEPTED_BODY: String = "Your request was accepted."
    public const val OJR_REJECTED: String = "{org} didn't accept your request."
    public const val OJR_REJECTED_REASON: String = "Reason: {reason}"
    public const val OJR_EXPIRED: String = "Your request to join {org} expired. You can send a new one."
    public const val OJR_ALREADY_MEMBER: String = "This device is already in {org}."
    public const val OJR_ALREADY_WAITING: String = "A request from this device is already waiting."
    public const val OJR_NOT_LISTED: String = "{org} is no longer taking requests."
    public const val OJR_TOO_MANY: String = "Too many requests. Try again in a few minutes."
    public const val OJR_SEND_FAILED: String = "Couldn't send your request. Check your connection and try again."
    public const val OJR_ALREADY_IN_ORG: String = "You're in {current}. To join another organisation, leave {current} first."
    public const val OJR_LEAVE: String = "Leave {current}"
    public const val OJR_PENDING_VS_INVITE: String = "You have a request waiting at {org}. Using this invite link cancels it."
    public const val OJR_USE_INVITE: String = "Use invite link"
    public const val OJR_KEEP_WAITING: String = "Keep waiting"
    public const val OJR_REFUSED: String = "{org} couldn't accept this request. Check that this device's date and time are right, then try again."
    public const val OJR_STORAGE_FAILED: String = "Couldn't save your request on this device. Try again."
    public const val OJR_ENROLL_FAILED: String = "{org} accepted you, but joining didn't finish. Flash will try again."
    public const val OJR_ENROLL_LOST: String = "You were let in, but this device did not finish joining. Ask your admin to remove this device and accept you again."
    public const val OJR_CANCEL_FAILED: String = "Couldn't cancel your request. Check your connection and try again."
    public const val OJR_SENDING: String = "Sending…"
    public const val OJR_DISMISS: String = "Dismiss"
    public const val OJR_NAME_INVALID: String = "Enter a name of 1 to 64 characters."
    public const val OJR_NOTE_COUNTER: String = "{count}/200"
    public const val OJR_NOTE_COUNTER_SPOKEN: String = "{count} of 200 characters"
    public const val OJR_BANNER_OPEN: String = "Show request"
    public const val ORGLIST_LOADING: String = "Loading organisations…"
    public const val ORGLIST_BACK: String = "Back"
    public const val ORGLIST_CLEAR: String = "Clear search"
    public const val ORGLIST_ROW_SPOKEN: String = "{name}, {description}"
    public const val SETTINGS_FIND_ORG: String = "Find an organisation"
    public const val SETTINGS_FIND_ORG_SUB: String = "Search the organisation list and ask to join"
    public const val SETTINGS_MASTER_SERVER: String = "Organisation list server"
    public const val SETTINGS_MASTER_BUILTIN: String = "Built-in"
    public const val SETTINGS_MASTER_URL: String = "Server address"
    public const val SETTINGS_MASTER_KEY: String = "Listing key (Base64)"
    public const val SETTINGS_MASTER_SAVE: String = "Save"
    public const val SETTINGS_MASTER_RESET: String = "Reset to built-in"
    public const val SETTINGS_MASTER_INVALID: String = "Enter an https address with no path, and a P-256 listing key."
    public const val SETTINGS_MASTER_NOTE: String = "Debug builds only. Used the next time Flash starts."
    public const val NOTIF_CHANNEL_ORG: String = "Organisation"
    public const val NOTIF_CHANNEL_ORG_DESC: String = "Answers to your requests to join an organisation"

    /** The §11.4 table: id to sentence, with its placeholders. */
    public val BY_ID: Map<String, String> = linkedMapOf(
        "orgchooser_title" to ORGCHOOSER_TITLE,
        "orgchooser_body" to ORGCHOOSER_BODY,
        "orgchooser_find" to ORGCHOOSER_FIND,
        "orgchooser_invite" to ORGCHOOSER_INVITE,
        "orgchooser_later" to ORGCHOOSER_LATER,
        "orglist_title" to ORGLIST_TITLE,
        "orglist_search" to ORGLIST_SEARCH,
        "orglist_empty" to ORGLIST_EMPTY,
        "orglist_none" to ORGLIST_NONE,
        "orglist_offline" to ORGLIST_OFFLINE,
        "orglist_retry" to ORGLIST_RETRY,
        "ojr_name_label" to OJR_NAME_LABEL,
        "ojr_note_label" to OJR_NOTE_LABEL,
        "ojr_request" to OJR_REQUEST,
        "ojr_footer" to OJR_FOOTER,
        "ojr_pending_title" to OJR_PENDING_TITLE,
        "ojr_pending_since" to OJR_PENDING_SINCE,
        "ojr_cancel" to OJR_CANCEL,
        "ojr_accepted" to OJR_ACCEPTED,
        "ojr_accepted_body" to OJR_ACCEPTED_BODY,
        "ojr_rejected" to OJR_REJECTED,
        "ojr_rejected_reason" to OJR_REJECTED_REASON,
        "ojr_expired" to OJR_EXPIRED,
        "ojr_already_member" to OJR_ALREADY_MEMBER,
        "ojr_already_waiting" to OJR_ALREADY_WAITING,
        "ojr_not_listed" to OJR_NOT_LISTED,
        "ojr_too_many" to OJR_TOO_MANY,
        "ojr_send_failed" to OJR_SEND_FAILED,
        "ojr_already_in_org" to OJR_ALREADY_IN_ORG,
        "ojr_leave" to OJR_LEAVE,
        "ojr_pending_vs_invite" to OJR_PENDING_VS_INVITE,
        "ojr_use_invite" to OJR_USE_INVITE,
        "ojr_keep_waiting" to OJR_KEEP_WAITING,
        "ojr_refused" to OJR_REFUSED,
        "ojr_storage_failed" to OJR_STORAGE_FAILED,
        "ojr_enroll_failed" to OJR_ENROLL_FAILED,
        "ojr_enroll_lost" to OJR_ENROLL_LOST,
        "ojr_cancel_failed" to OJR_CANCEL_FAILED,
        "ojr_sending" to OJR_SENDING,
        "ojr_dismiss" to OJR_DISMISS,
        "ojr_name_invalid" to OJR_NAME_INVALID,
        "ojr_note_counter" to OJR_NOTE_COUNTER,
        "ojr_note_counter_spoken" to OJR_NOTE_COUNTER_SPOKEN,
        "ojr_banner_open" to OJR_BANNER_OPEN,
        "orglist_loading" to ORGLIST_LOADING,
        "orglist_back" to ORGLIST_BACK,
        "orglist_clear" to ORGLIST_CLEAR,
        "orglist_row_spoken" to ORGLIST_ROW_SPOKEN,
        "settings_find_org" to SETTINGS_FIND_ORG,
        "settings_find_org_sub" to SETTINGS_FIND_ORG_SUB,
        "settings_master_server" to SETTINGS_MASTER_SERVER,
        "settings_master_builtin" to SETTINGS_MASTER_BUILTIN,
        "settings_master_url" to SETTINGS_MASTER_URL,
        "settings_master_key" to SETTINGS_MASTER_KEY,
        "settings_master_save" to SETTINGS_MASTER_SAVE,
        "settings_master_reset" to SETTINGS_MASTER_RESET,
        "settings_master_invalid" to SETTINGS_MASTER_INVALID,
        "settings_master_note" to SETTINGS_MASTER_NOTE,
        "notif_channel_org" to NOTIF_CHANNEL_ORG,
        "notif_channel_org_desc" to NOTIF_CHANNEL_ORG_DESC,
    )

    /** [template] with each `{key}` replaced by its value. */
    public fun fill(template: String, vararg values: Pair<String, String>): String =
        values.fold(template) { text, (key, value) -> text.replace("{$key}", value) }

    public fun withOrg(template: String, org: String): String = fill(template, "org" to org)

    public fun empty(query: String): String = fill(ORGLIST_EMPTY, "query" to query)

    public fun alreadyInOrg(current: String): String = fill(OJR_ALREADY_IN_ORG, "current" to current)

    public fun leave(current: String): String = fill(OJR_LEAVE, "current" to current)

    public fun rejectedReason(reason: String): String = fill(OJR_REJECTED_REASON, "reason" to reason)

    public fun sentAgo(relativeTime: String): String = fill(OJR_PENDING_SINCE, "time" to relativeTime)

    public fun noteCounter(count: Int): String = fill(OJR_NOTE_COUNTER, "count" to count.toString())

    public fun noteCounterSpoken(count: Int): String = fill(OJR_NOTE_COUNTER_SPOKEN, "count" to count.toString())

    public fun rowSpoken(name: String, description: String): String =
        if (description.isBlank()) name else fill(ORGLIST_ROW_SPOKEN, "name" to name, "description" to description)
}
