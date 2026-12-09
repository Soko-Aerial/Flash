package com.transfer.flash.server.orgjoin

import com.transfer.flash.server.storage.Migration

/**
 * The join requests of one organisation (MASTER-MULTITENANT-PLAN §9.1), in the organisation's own database. Registered with
 * the identity schema on every hub, standalone included, because enrolment marks the request an invite answered.
 */
object OrgJoinSchema {
    const val COMPONENT: String = "orgjoin"

    val MIGRATIONS: List<Migration> = listOf(
        Migration(1, "orgjoin: join requests (MASTER-MULTITENANT-PLAN §9.1)") { conn ->
            conn.createStatement().use { st ->
                st.execute(
                    """
                    CREATE TABLE IF NOT EXISTS org_join_requests (
                      request_id          TEXT   PRIMARY KEY,
                      device_id           TEXT   NOT NULL,
                      subject_public_key  TEXT   NOT NULL,
                      spki_sha256         TEXT   NOT NULL,
                      display_name        TEXT   NOT NULL,
                      note                TEXT   NOT NULL DEFAULT '',
                      status              TEXT   NOT NULL CHECK (status IN ('pending','accepted','rejected','cancelled','expired','enrolled')),
                      poll_token_hash     TEXT   NOT NULL,
                      created_at_ms       BIGINT NOT NULL,
                      proof_created_at_ms BIGINT NOT NULL,
                      expires_at_ms       BIGINT NOT NULL,
                      decided_at_ms       BIGINT,
                      decided_by          TEXT,
                      reject_reason       TEXT,
                      department_id       TEXT,
                      invite_id           TEXT,
                      invite_token_sealed BYTEA,
                      client_ip_hash      TEXT   NOT NULL
                    )
                    """.trimIndent(),
                )
                st.execute("CREATE UNIQUE INDEX IF NOT EXISTS org_join_one_pending ON org_join_requests(device_id) WHERE status = 'pending'")
                st.execute("CREATE INDEX IF NOT EXISTS org_join_status ON org_join_requests(status, created_at_ms)")
                st.execute("CREATE INDEX IF NOT EXISTS org_join_device ON org_join_requests(device_id)")
                st.execute("CREATE INDEX IF NOT EXISTS org_join_invite ON org_join_requests(invite_id)")
            }
        },
    )
}
