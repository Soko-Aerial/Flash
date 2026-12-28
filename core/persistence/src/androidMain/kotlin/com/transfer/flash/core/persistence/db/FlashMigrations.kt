package com.transfer.flash.core.persistence.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Explicit schema migrations for [FlashDatabase]. From v2 onward destructive fallback is
 * FORBIDDEN in the production (encrypted) open path (C1.7): every version bump ships a
 * [Migration] here so no user data is ever silently wiped on upgrade.
 *
 * The SQL itself lives in `FlashSchemaSteps` (commonMain) and is shared with the desktop JVM's
 * `FlashJvmMigrations`; this object only wraps each step in a `SupportSQLiteDatabase` migration.
 * To add a version, append a step there — see that file's checklist.
 *
 * Pass [ALL] to [FlashDatabaseOpener.openEncrypted].
 */
public object FlashMigrations {

    /** v1 → v2: [MessageEntity] gained inline-attachment columns. */
    public val MIGRATION_1_2: Migration = SupportSqlMigration(FlashSchemaSteps.STEP_1_2)

    /** v2 → v3: [MessageEntity] gained reply/quote columns. */
    public val MIGRATION_2_3: Migration = SupportSqlMigration(FlashSchemaSteps.STEP_2_3)

    /** v3 → v4: group membership/delivery state plus immutable group provenance. */
    public val MIGRATION_3_4: Migration = SupportSqlMigration(FlashSchemaSteps.STEP_3_4)

    /** v4 -> v5: DR1's `remembered_endpoints` table (ADR-047). */
    public val MIGRATION_4_5: Migration = SupportSqlMigration(FlashSchemaSteps.STEP_4_5)

    /** v5 -> v6: v2-group columns (ADR-044 V1). */
    public val MIGRATION_5_6: Migration = SupportSqlMigration(FlashSchemaSteps.STEP_5_6)

    /** v6 -> v7: group swarm content and tombstones (ADR-070, SW-6). */
    public val MIGRATION_6_7: Migration = SupportSqlMigration(FlashSchemaSteps.STEP_6_7)

    /** v7 -> v8: group membership by shared secret, invites, and join requests (ADR-044, ADR-073, GM-2). */
    public val MIGRATION_7_8: Migration = SupportSqlMigration(FlashSchemaSteps.STEP_7_8)

    /** v8 -> v9: group rotation notices (ADR-044, ADR-073, GM-6). */
    public val MIGRATION_8_9: Migration = SupportSqlMigration(FlashSchemaSteps.STEP_8_9)

    /** v9 -> v10: group settings and local preferences (ADR-074, GM-9). */
    public val MIGRATION_9_10: Migration = SupportSqlMigration(FlashSchemaSteps.STEP_9_10)

    /** v10 -> v11: the swarm offer of a group file message (ERROR-108). */
    public val MIGRATION_10_11: Migration = SupportSqlMigration(FlashSchemaSteps.STEP_10_11)

    /** v11 -> v12: device-local pinned messages (UI roadmap 3.4). */
    public val MIGRATION_11_12: Migration = SupportSqlMigration(FlashSchemaSteps.STEP_11_12)

    /** v12 -> v13: group history sync, the signed ceiling column and two device-local tables (ADR-100). */
    public val MIGRATION_12_13: Migration = SupportSqlMigration(FlashSchemaSteps.STEP_12_13)

    /** v13 -> v14: offline organization directory trust (Plan B, ADR-134). */
    public val MIGRATION_13_14: Migration = SupportSqlMigration(FlashSchemaSteps.STEP_13_14)

    /** v14 -> v15: bound snapshot to organization root and record error kind (Plan B §B1.3/B1.4). */
    public val MIGRATION_14_15: Migration = SupportSqlMigration(FlashSchemaSteps.STEP_14_15)

    /** v15 -> v16: hub-signed group roster statements (Plan B Phase B4). */
    public val MIGRATION_15_16: Migration = SupportSqlMigration(FlashSchemaSteps.STEP_15_16)

    /** v16 -> v17: organization announcements (Plan A3, ADR-138). */
    public val MIGRATION_16_17: Migration = SupportSqlMigration(FlashSchemaSteps.STEP_16_17)

    /** v17 -> v18: files sent and received through the organisation hub (ADR-215, ADR-216). */
    public val MIGRATION_17_18: Migration = SupportSqlMigration(FlashSchemaSteps.STEP_17_18)

    /** v18 -> v19: a hub file can belong to a group (ADR-217). */
    public val MIGRATION_18_19: Migration = SupportSqlMigration(FlashSchemaSteps.STEP_18_19)

    /** v19 -> v20: a 1:1 transfer row keeps its identity (C-09). */
    public val MIGRATION_19_20: Migration = SupportSqlMigration(FlashSchemaSteps.STEP_19_20)

    /** v20 -> v21: direct-chat outbound radio consent. */
    public val MIGRATION_20_21: Migration = SupportSqlMigration(FlashSchemaSteps.STEP_20_21)

    /** v21 -> v22: missing secondary indexes on top DAO queries (OPT-O06-05). */
    public val MIGRATION_21_22: Migration = SupportSqlMigration(FlashSchemaSteps.STEP_21_22)

    /** v22 -> v23: source identity for a verified resume (ADR-352). */
    public val MIGRATION_22_23: Migration = SupportSqlMigration(FlashSchemaSteps.STEP_22_23)

    /** v23 -> v24: persist invite group name and dial hints across restarts (L-IF-35). */
    public val MIGRATION_23_24: Migration = SupportSqlMigration(FlashSchemaSteps.STEP_23_24)

    /** v24 -> v25: the chunk size a done-set was recorded with (TP-01, ADR-407). */
    public val MIGRATION_24_25: Migration = SupportSqlMigration(FlashSchemaSteps.STEP_24_25)

    /** Every migration, in order, for the open path. */
    public val ALL: Array<Migration> = FlashSchemaSteps.ALL.map { SupportSqlMigration(it) }.toTypedArray()
}

private class SupportSqlMigration(private val step: FlashSchemaStep) : Migration(step.from, step.to) {
    override fun migrate(db: SupportSQLiteDatabase) {
        step.statements.forEach { db.execSQL(it) }
    }
}
