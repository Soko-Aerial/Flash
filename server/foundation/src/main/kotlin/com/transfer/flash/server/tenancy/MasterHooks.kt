package com.transfer.flash.server.tenancy

/**
 * What a hub may ask of the master that runs it (MASTER-MULTITENANT-PLAN §7.8). The master runs each organisation as a hub in
 * its own JVM, so the two sides talk through this interface, never over HTTP. `:server:master` implements it per
 * organisation, and a standalone hub gets [None].
 *
 * M3 added the D-6 listing switches, M4 the description, M6 the mail and console-email calls; the logo calls follow in M6
 * with their callers (§15, M3 explain-back decision 4).
 *
 * Every call is `suspend`, never holds a transaction of the hub's database open, and is audited by the master.
 */
interface MasterHooks {
    /** The master's id of this organisation; null for a standalone hub. */
    val orgId: Long?

    /** The two listing switches and whether the organisation is active (§8.3 and §9.2 gate on all three). */
    suspend fun listingState(): ListingState

    /** The organisation admin's switch (D-6 switch 2). Refused on a standalone hub. */
    suspend fun setListedByOrg(listed: Boolean)

    /**
     * The organisation's line in the list (§8.3), cleaned by `OrgDescription` (0..280 code points). Throws
     * [IllegalArgumentException] for a longer text, and [NotATenantException] on a standalone hub.
     */
    suspend fun setDescription(text: String)

    /** Whether the master can send email (§10.6.1). When false, every flow that would email shows its link instead. */
    val mailEnabled: Boolean

    /**
     * Queues [template] to [to] with [params]; the master adds `org` itself. Throws [MailUnavailableException] when
     * [mailEnabled] is false, [IllegalArgumentException] for a bad address or parameters, and [NotATenantException] on a
     * standalone hub.
     */
    suspend fun queueMail(to: String, template: MailTemplateId, params: Map<String, String>)

    /**
     * Reserves the normalised [email] as a console sign-in of this organisation in the master's index (§7.8), which keeps every
     * console email unique across organisations and serves the `/console` page. True when it is now this organisation's (also
     * when it already was), false when another organisation has it. A hub reserves before it writes an address and releases
     * the reservation when its own write fails.
     */
    suspend fun reserveConsoleEmail(email: String): Boolean

    /** Drops [email] from the master's index if it is this organisation's. */
    suspend fun releaseConsoleEmail(email: String)

    /**
     * Stores this organisation's logo (§10.7): [png] is the normalised 256×256 PNG the hub made from the upload, [sha256] its
     * 64 lower-hex SHA-256. It replaces an older logo and shows in the organisation list and on enrolled devices.
     */
    suspend fun setLogo(png: ByteArray, sha256: String)

    /** Removes this organisation's logo; false when it had none. */
    suspend fun removeLogo(): Boolean

    /** This organisation's logo, or null (always null for a standalone hub, which has none in this plan). */
    suspend fun logo(): LogoBlob?

    /**
     * The hash of [logo] without its bytes, for `GET /api/v1/hub`, which devices ask often. An implementation that delegates
     * (`by`) and overrides [logo] must override this too: the delegate would answer from its own logo.
     */
    suspend fun logoSha256(): String? = logo()?.sha256

    companion object {
        /** A standalone hub: it is never listed, and every change is refused with [NotATenantException]. */
        val None: MasterHooks = object : MasterHooks {
            override val orgId: Long? = null
            override suspend fun listingState(): ListingState = ListingState(allowedByMaster = false, listedByOrg = false, active = false)
            override suspend fun setListedByOrg(listed: Boolean): Unit = throw NotATenantException()
            override suspend fun setDescription(text: String): Unit = throw NotATenantException()
            override val mailEnabled: Boolean = false
            override suspend fun queueMail(to: String, template: MailTemplateId, params: Map<String, String>): Unit = throw NotATenantException()
            override suspend fun reserveConsoleEmail(email: String): Boolean = throw NotATenantException()
            override suspend fun releaseConsoleEmail(email: String): Unit = throw NotATenantException()
            override suspend fun setLogo(png: ByteArray, sha256: String): Unit = throw NotATenantException()
            override suspend fun removeLogo(): Boolean = throw NotATenantException()
            override suspend fun logo(): LogoBlob? = null
        }
    }
}

/** An organisation's logo: the normalised PNG and the 64 lower-hex SHA-256 the organisation list signs (§8.2, §10.7). */
class LogoBlob(val png: ByteArray, val sha256: String)

/** The D-6 switches of one organisation and its [description]. It appears in the organisation list only when [visible]. */
data class ListingState(val allowedByMaster: Boolean, val listedByOrg: Boolean, val active: Boolean, val description: String = "") {
    val visible: Boolean get() = allowedByMaster && listedByOrg && active
}

/** A master-only call was made on a standalone hub. */
class NotATenantException : IllegalStateException("This hub does not run under a master.")
