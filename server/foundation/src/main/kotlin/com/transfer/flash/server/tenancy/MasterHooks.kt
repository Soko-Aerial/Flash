package com.transfer.flash.server.tenancy

/**
 * What a hub may ask of the master that runs it (MASTER-MULTITENANT-PLAN §7.8). The master runs each organisation as a hub in
 * its own JVM, so the two sides talk through this interface, never over HTTP. `:server:master` implements it per
 * organisation, and a standalone hub gets [None].
 *
 * M3 added the D-6 listing switches and M4 the description; the logo, mail and console-email calls are added in M6 with
 * their callers (§15, M3 explain-back decision 4).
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

    companion object {
        /** A standalone hub: it is never listed, and every change is refused with [NotATenantException]. */
        val None: MasterHooks = object : MasterHooks {
            override val orgId: Long? = null
            override suspend fun listingState(): ListingState = ListingState(allowedByMaster = false, listedByOrg = false, active = false)
            override suspend fun setListedByOrg(listed: Boolean): Unit = throw NotATenantException()
            override suspend fun setDescription(text: String): Unit = throw NotATenantException()
        }
    }
}

/** The D-6 switches of one organisation and its [description]. It appears in the organisation list only when [visible]. */
data class ListingState(val allowedByMaster: Boolean, val listedByOrg: Boolean, val active: Boolean, val description: String = "") {
    val visible: Boolean get() = allowedByMaster && listedByOrg && active
}

/** A master-only call was made on a standalone hub. */
class NotATenantException : IllegalStateException("This hub does not run under a master.")
