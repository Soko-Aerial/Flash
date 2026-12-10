@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.desktop

import com.transfer.flash.core.enterprise.orgs.MasterEndpoint
import java.util.Properties

/**
 * The organisation-list server built into this desktop app (MASTER-MULTITENANT-PLAN M7 decision 1), from the
 * `flash-master.properties` resource the Gradle build generates (`FlashMasterConfig`). Desktop has no debug build type,
 * so there is no override: a test build passes `-PflashMasterUrl` and `-PflashMasterListingSpki`.
 */
internal object DesktopMasterConfig {
    private const val RESOURCE = "/flash-master.properties"

    /** The built-in master, or null when this build has none (every list entry point is then hidden). */
    fun endpoint(): MasterEndpoint? {
        val props = Properties()
        val stream = DesktopMasterConfig::class.java.getResourceAsStream(RESOURCE) ?: return null
        stream.use { props.load(it) }
        return parse(props)
    }

    internal fun parse(props: Properties): MasterEndpoint? = MasterEndpoint.resolve(
        builtInUrl = props.getProperty("url").orEmpty(),
        builtInKey = props.getProperty("listingSpki").orEmpty(),
        overrideUrl = null,
        overrideKey = null,
        allowOverride = false,
    )
}
