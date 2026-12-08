package com.transfer.flash.server.storage

/**
 * The schema versions a 2.3.x SQLite hub database (`flash-hub.db`) has when `migrate-from-sqlite` can import it
 * (MASTER-MULTITENANT-PLAN §5.5/§5.7, M0 inventory). Since M1 every component has ONE Postgres baseline at version 1;
 * these numbers exist only to recognise the source file. A source at any other version is refused by name: an older
 * hub must first be upgraded to 2.3.x, and a newer one is not a 2.3.x database.
 */
object SqliteImportVersions {
    /** Component name to the `schema_migrations.version` a 2.3.x database holds. */
    val EXPECTED: Map<String, Int> = linkedMapOf(
        "legacy" to 0, // device_registry and audit_log existed outside the component registry before M1
        "identity" to 5,
        "directory" to 6,
        "group_join_links" to 2,
        "admin" to 4,
        "audit" to 2,
        "announcements" to 2,
        "files" to 1,
        "mailbox" to 4,
        "mailbox_group_authorization" to 1,
    )
}
