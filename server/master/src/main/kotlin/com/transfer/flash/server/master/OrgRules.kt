package com.transfer.flash.server.master

import com.transfer.flash.core.hubprotocol.HubNames
import com.transfer.flash.server.auth.DelegationIssuer

/**
 * The input rules of the master console's organisation form (MASTER-MULTITENANT-PLAN §2 and §7.5). Pure, so each rule is
 * tested on its own. Every refusal is a sentence from the plan's string table (§10.5a); the form shows it next to the field.
 */
object OrgRules {
    /** §2: 3-32 characters, lowercase letters, digits and '-', starting and ending with a letter or digit. */
    val SLUG: Regex = Regex("^[a-z0-9](?:[a-z0-9-]{1,30}[a-z0-9])$")

    /** §2: names the front door or the app already uses at the top level. */
    val RESERVED_SLUGS: Set<String> = setOf(
        "admin", "api", "console", "master", "o", "health", "metrics", "well-known", "invite", "static", "assets", "www",
        "flash", "flash-relay", "enroll-assets",
    )

    const val MAX_NAME_CODE_POINTS: Int = 64
    const val MAX_DEVICES: Int = DelegationIssuer.MAX_DEVICES

    /** The first and last org id whose two loopback ports (§7.6) fit below 65 536. */
    const val PORT_BASE: Int = 20_000
    const val MAX_ORG_ID: Long = (65_535L - PORT_BASE - 1) / 2

    fun publicPort(orgId: Long): Int = (PORT_BASE + 2 * orgId).toInt()
    fun adminPort(orgId: Long): Int = (PORT_BASE + 2 * orgId + 1).toInt()
    fun databaseName(orgId: Long): String = "flash_org_$orgId"

    sealed interface Result<out T> {
        data class Ok<T>(val value: T) : Result<T>
        data class Refused(val field: String, val message: String) : Result<Nothing>
    }

    fun slug(raw: String): Result<String> {
        val slug = raw.trim()
        return when {
            !SLUG.matches(slug) -> Result.Refused("slug", MasterStrings.SLUG_FORMAT)
            slug in RESERVED_SLUGS -> Result.Refused("slug", MasterStrings.SLUG_RESERVED)
            else -> Result.Ok(slug)
        }
    }

    fun displayName(raw: String): Result<String> {
        val cleaned = HubNames.clean(raw) ?: return Result.Refused("name", MasterStrings.NAME_REQUIRED)
        return if (cleaned.codePointCount(0, cleaned.length) > MAX_NAME_CODE_POINTS) {
            Result.Refused("name", MasterStrings.NAME_TOO_LONG)
        } else {
            Result.Ok(cleaned)
        }
    }

    fun maxDevices(raw: Long): Result<Int> =
        if (raw in 1..MAX_DEVICES) Result.Ok(raw.toInt()) else Result.Refused("maxDevices", MasterStrings.MAX_DEVICES_RANGE)
}
