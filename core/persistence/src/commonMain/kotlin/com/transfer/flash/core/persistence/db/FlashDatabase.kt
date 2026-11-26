package com.transfer.flash.core.persistence.db

import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import com.transfer.flash.core.persistence.db.dao.ConversationDao
import com.transfer.flash.core.persistence.db.dao.DraftDao
import com.transfer.flash.core.persistence.db.dao.MessagePinDao
import com.transfer.flash.core.persistence.db.dao.OrgDirectoryDao
import com.transfer.flash.core.persistence.db.dao.GroupDeliveryDao
import com.transfer.flash.core.persistence.db.dao.GroupMemberDao
import com.transfer.flash.core.persistence.db.dao.MessageDao
import com.transfer.flash.core.persistence.db.dao.OutboxDao
import com.transfer.flash.core.persistence.db.dao.ReadCursorDao
import com.transfer.flash.core.persistence.db.dao.RememberedEndpointDao
import com.transfer.flash.core.persistence.db.dao.SwarmDao
import com.transfer.flash.core.persistence.db.dao.GroupHistoryDao
import com.transfer.flash.core.persistence.db.dao.GroupInviteDao
import com.transfer.flash.core.persistence.db.dao.GroupJoinRequestDao
import com.transfer.flash.core.persistence.db.dao.GroupPreferencesDao
import com.transfer.flash.core.persistence.db.dao.GroupRotationDao
import com.transfer.flash.core.persistence.db.dao.GroupSecretDao
import com.transfer.flash.core.persistence.db.dao.GroupSettingsDao
import com.transfer.flash.core.persistence.db.dao.ReceiptDao
import com.transfer.flash.core.persistence.db.dao.RecentSearchDao
import com.transfer.flash.core.persistence.db.dao.ReactionDao
import com.transfer.flash.core.persistence.db.dao.TransferChunkDao
import com.transfer.flash.core.persistence.db.dao.TransferDao
import com.transfer.flash.core.persistence.db.dao.TrustedPeerDao
import com.transfer.flash.core.persistence.db.entity.ConversationEntity
import com.transfer.flash.core.persistence.db.entity.DraftEntity
import com.transfer.flash.core.persistence.db.entity.MessagePinEntity
import com.transfer.flash.core.persistence.db.entity.GroupDeliveryEntity
import com.transfer.flash.core.persistence.db.entity.GroupHistoryStateEntity
import com.transfer.flash.core.persistence.db.entity.GroupInviteEntity
import com.transfer.flash.core.persistence.db.entity.GroupJoinRequestEntity
import com.transfer.flash.core.persistence.db.entity.GroupMemberEntity
import com.transfer.flash.core.persistence.db.entity.GroupPreferencesEntity
import com.transfer.flash.core.persistence.db.entity.GroupRotationEntity
import com.transfer.flash.core.persistence.db.entity.GroupSecretEntity
import com.transfer.flash.core.persistence.db.entity.GroupSettingsEntity
import com.transfer.flash.core.persistence.db.entity.GroupSyncWatermarkEntity
import com.transfer.flash.core.persistence.db.entity.MessageEntity
import com.transfer.flash.core.persistence.db.entity.OutboxEntity
import com.transfer.flash.core.persistence.db.entity.ReadCursorEntity
import com.transfer.flash.core.persistence.db.entity.RememberedEndpointEntity
import com.transfer.flash.core.persistence.db.entity.SwarmContentEntity
import com.transfer.flash.core.persistence.db.entity.SwarmTombstoneEntity
import com.transfer.flash.core.persistence.db.entity.ReceiptEntity
import com.transfer.flash.core.persistence.db.entity.RecentSearchEntity
import com.transfer.flash.core.persistence.db.entity.ReactionEntity
import com.transfer.flash.core.persistence.db.entity.TransferChunkEntity
import com.transfer.flash.core.persistence.db.entity.TransferEntity
import com.transfer.flash.core.persistence.db.entity.TrustedPeerEntity
import com.transfer.flash.core.persistence.db.dao.HubAnnouncementDao
import com.transfer.flash.core.persistence.db.dao.HubFileDao
import com.transfer.flash.core.persistence.db.entity.HubFileEntity
import com.transfer.flash.core.persistence.db.entity.HubAnnouncementEntity
import com.transfer.flash.core.persistence.db.entity.HubAnnouncementStateEntity
import com.transfer.flash.core.persistence.db.entity.HubGroupRosterEntity
import com.transfer.flash.core.persistence.db.entity.OrgDirectoryMemberEntity
import com.transfer.flash.core.persistence.db.entity.OrgDepartmentEntity
import com.transfer.flash.core.persistence.db.entity.OrgSyncStateEntity

/**
 * Room 2.x database (androidx.room / SupportSQLite stack — NOT androidx.room3).
 *
 * Schema evolution rules (C1.7): `exportSchema = true`; schemas are versioned in-repo under
 * `core/persistence/schemas/`. From version 2 onward destructive migration is forbidden in the
 * production open path; every bump ships an explicit [androidx.room.migration.Migration]. The SQL
 * is written once in `FlashSchemaSteps` and reaches both Android and the desktop JVM from there.
 *
 * Phase 09B-1 moved this file to `commonMain` and added exactly one line, `@ConstructedBy`. That is
 * a narrow, sanctioned R8 exception (PHASE-09B Obstacle B): Room's reflective builder is
 * Android-only, so every non-Android target needs the generated-constructor route, and the
 * annotation is how the processor is told which object to emit. It adds no column, no index and no
 * SQL; it does not change [DATABASE_VERSION], the entity list, or `exportSchema`. The exported
 * schema JSON under `core/persistence/schemas/` must be byte-identical afterwards — that is the
 * gate that discharges the exception.
 */
@Database(
    entities = [
        MessageEntity::class,
        ConversationEntity::class,
        ReceiptEntity::class,
        OutboxEntity::class,
        TransferEntity::class,
        TransferChunkEntity::class,
        RecentSearchEntity::class,
        TrustedPeerEntity::class,
        ReactionEntity::class,
        DraftEntity::class,
        ReadCursorEntity::class,
        GroupMemberEntity::class,
        GroupDeliveryEntity::class,
        RememberedEndpointEntity::class,
        SwarmContentEntity::class,
        SwarmTombstoneEntity::class,
        GroupSecretEntity::class,
        GroupInviteEntity::class,
        GroupJoinRequestEntity::class,
        GroupRotationEntity::class,
        GroupSettingsEntity::class,
        GroupPreferencesEntity::class,
        MessagePinEntity::class,
        GroupHistoryStateEntity::class,
        GroupSyncWatermarkEntity::class,
        OrgDirectoryMemberEntity::class,
        OrgDepartmentEntity::class,
        OrgSyncStateEntity::class,
        HubGroupRosterEntity::class,
        HubAnnouncementEntity::class,
        HubAnnouncementStateEntity::class,
        HubFileEntity::class,
    ],
    version = FlashDatabase.DATABASE_VERSION,
    exportSchema = true,
)
@ConstructedBy(FlashDatabaseConstructor::class)
public abstract class FlashDatabase : RoomDatabase() {

    public var trimRegistration: AutoCloseable? = null

    public var queryCallbackRegistration: AutoCloseable? = null

    /** Closes the database, unregisters any active memory-trim listener, and shuts down query callbacks. */
    public fun closeWithTrim() {
        trimRegistration?.close()
        trimRegistration = null
        close()
        queryCallbackRegistration?.close()
        queryCallbackRegistration = null
    }

    public abstract fun messageDao(): MessageDao

    public abstract fun conversationDao(): ConversationDao

    public abstract fun receiptDao(): ReceiptDao

    public abstract fun outboxDao(): OutboxDao

    public abstract fun transferDao(): TransferDao

    public abstract fun transferChunkDao(): TransferChunkDao

    public abstract fun recentSearchDao(): RecentSearchDao

    public abstract fun trustedPeerDao(): TrustedPeerDao

    public abstract fun reactionDao(): ReactionDao

    public abstract fun draftDao(): DraftDao

    public abstract fun readCursorDao(): ReadCursorDao

    public abstract fun groupMemberDao(): GroupMemberDao

    public abstract fun groupDeliveryDao(): GroupDeliveryDao

    public abstract fun rememberedEndpointDao(): RememberedEndpointDao

    public abstract fun swarmDao(): SwarmDao

    public abstract fun groupSecretDao(): GroupSecretDao

    public abstract fun groupInviteDao(): GroupInviteDao

    public abstract fun groupJoinRequestDao(): GroupJoinRequestDao

    public abstract fun groupRotationDao(): GroupRotationDao

    public abstract fun groupSettingsDao(): GroupSettingsDao

    public abstract fun groupPreferencesDao(): GroupPreferencesDao

    public abstract fun messagePinDao(): MessagePinDao

    public abstract fun groupHistoryDao(): GroupHistoryDao

    public abstract fun orgDirectoryDao(): OrgDirectoryDao

    public abstract fun hubAnnouncementDao(): HubAnnouncementDao

    public abstract fun hubFileDao(): HubFileDao

    public companion object {
        public const val DATABASE_NAME: String = "flash.db"
        // v2: MessageEntity gained attachment columns (attachmentTransferId/Name/Mime/Size/Path).
        // v3: MessageEntity gained reply columns (replyToId/replyToPreview).
        // v4: group membership/delivery tables and conversation group provenance.
        // v5: remembered_endpoints, the DR1 dial hints for paired peers (ADR-047).
        // v6: signed group membership and messages, the nullable v2-group columns (ADR-044 V1).
        // v7: swarm_content and swarm_tombstone for group swarm transfers (ADR-072, SW-6).
        // v8: group_secret, group_invite, group_join_request for group membership by secret (ADR-044, ADR-073, GM-2).
        // v9: group_rotation for group rotation notices (ADR-044, ADR-073, GM-6).
        // v10: group_settings and group_preferences for signed settings and local prefs (ADR-074, GM-9).
        // v11: MessageEntity gained the swarm offer columns (swarmRoot/swarmPieceSize/swarmRootSig) so a catch-up can relay a file (ERROR-108).
        // v12: message_pins, the device-local pinned messages of a conversation (UI roadmap 3.4).
        // v13: group_settings.historyCeiling, group_history_state and group_sync_watermark (ADR-100, group history sync).
        // v14: org_directory_member, org_department and org_sync_state for offline organisation trust (Plan B, ADR-134).
        // v15: org_sync_state.orgRootFingerprint and org_sync_state.lastErrorKind (Plan B §B1.3/B1.4).
        // v16: hub_group_roster for hub-signed group roster statements (Plan B §10, Phase B4).
        // v17: hub_announcement and hub_announcement_state for organization announcements (Plan A3, ADR-138).
        // v18: hub_file for files sent and received through the organisation hub (ADR-215, ADR-216).
        // v19: hub_file.groupId and hub_file.recipients for group hub files (ADR-217).
        // v20: transfer entity identity persistence across process kills (C-09).
        // v21: conversation radioPolicy for direct-chat radio fallback consent.
        // v22: indexes on outbox(nextAttemptAt), hub_file(createdAtMs), conversations(pinned, sortOrder),
        //      transfers(updatedAtMs), swarm_content(createdAtMs) (OPT-O06-05).
        // v23: source identity columns on transfers for verified resume (ADR-352).
        // v24: group_invite.groupName and addressHintsJson for restart persistence (L-IF-35).
        public const val DATABASE_VERSION: Int = 24
    }
}
