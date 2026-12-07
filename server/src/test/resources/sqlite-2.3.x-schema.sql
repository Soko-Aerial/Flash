-- Flash hub 2.3.x SQLite schema, produced on 2026-12-07 by the pre-M1 code (HubServices.build on an empty data dir).
-- Used only by the migrate-from-sqlite test fixture. Do not edit by hand.

CREATE TABLE admin_audit(idx INTEGER PRIMARY KEY, ts INTEGER NOT NULL, actor TEXT NOT NULL, action TEXT NOT NULL, details TEXT NOT NULL, prev_hash TEXT NOT NULL, hash TEXT NOT NULL, sig TEXT, chain_ver INTEGER NOT NULL DEFAULT 1);

CREATE TABLE admin_console_keys(key_id TEXT PRIMARY KEY, username TEXT NOT NULL, spki TEXT NOT NULL, label TEXT, created_at INTEGER NOT NULL);

CREATE TABLE admin_lockouts(key TEXT PRIMARY KEY, failures INTEGER NOT NULL, locked_until INTEGER NOT NULL, updated_at INTEGER NOT NULL);

CREATE TABLE admin_recovery(code_hash TEXT PRIMARY KEY, username TEXT NOT NULL, created_at INTEGER NOT NULL, used_at INTEGER);

CREATE TABLE admin_sessions(token_hash TEXT PRIMARY KEY, username TEXT NOT NULL, role TEXT NOT NULL, created_at INTEGER NOT NULL, expires_at INTEGER NOT NULL, last_seen INTEGER NOT NULL, csrf_token TEXT NOT NULL, ip TEXT);

CREATE TABLE admin_settings(key TEXT PRIMARY KEY, value TEXT NOT NULL, updated_at INTEGER NOT NULL, updated_by TEXT);

CREATE TABLE admin_user_departments(username TEXT NOT NULL, department_id TEXT NOT NULL, added_by TEXT NOT NULL, added_at INTEGER NOT NULL, PRIMARY KEY(username, department_id));

CREATE TABLE admin_users(username TEXT PRIMARY KEY, password_hash TEXT NOT NULL, totp_secret TEXT NOT NULL, role TEXT NOT NULL, enrolled_device_id TEXT, disabled INTEGER NOT NULL DEFAULT 0, last_totp_step INTEGER NOT NULL DEFAULT -1, created_at INTEGER NOT NULL, created_by TEXT, approver_device_id TEXT, display_name TEXT NOT NULL DEFAULT '', linked_device_id TEXT);

CREATE TABLE announcement (
    id TEXT PRIMARY KEY,
    scope TEXT NOT NULL,
    department_id TEXT,
    title TEXT NOT NULL,
    body TEXT NOT NULL,
    author_kind TEXT NOT NULL,
    author_ref TEXT NOT NULL,
    author_name TEXT NOT NULL,
    author_role TEXT NOT NULL,
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL,
    edited INTEGER NOT NULL DEFAULT 0,
    pinned INTEGER NOT NULL DEFAULT 0,
    pinned_at INTEGER,
    expires_at INTEGER,
    deleted_at INTEGER,
    seq INTEGER NOT NULL,
    kind TEXT NOT NULL DEFAULT 'text',
    flags INTEGER NOT NULL DEFAULT 0
);

CREATE VIRTUAL TABLE announcement_fts USING fts5(
    title,
    body,
    content='announcement',
    content_rowid='rowid'
);

CREATE TABLE announcement_request (
    client_request_id TEXT NOT NULL,
    author_kind TEXT NOT NULL,
    author_ref TEXT NOT NULL,
    scope TEXT NOT NULL,
    department_id TEXT NOT NULL,
    announcement_id TEXT NOT NULL,
    created_at INTEGER NOT NULL,
    PRIMARY KEY (client_request_id, author_kind, author_ref, scope, department_id)
);

CREATE TABLE announcement_state (
    key TEXT PRIMARY KEY,
    value TEXT NOT NULL
);

CREATE TABLE audit_anchors(idx INTEGER PRIMARY KEY, head_hash TEXT NOT NULL, ts INTEGER NOT NULL, sig TEXT);

CREATE TABLE audit_log (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    timestamp INTEGER NOT NULL,
    actor TEXT NOT NULL,
    action TEXT NOT NULL,
    target TEXT NOT NULL,
    details TEXT NOT NULL,
    prev_hash TEXT NOT NULL,
    entry_hash TEXT NOT NULL
);

CREATE TABLE device_registry (
    device_id TEXT PRIMARY KEY,
    friendly_name TEXT NOT NULL,
    role TEXT NOT NULL,
    department TEXT NOT NULL,
    cert_serial INTEGER NOT NULL,
    enrolled_at INTEGER NOT NULL,
    last_seen_at INTEGER NOT NULL
);

CREATE TABLE dir_departments(id TEXT PRIMARY KEY, name TEXT NOT NULL, admin_ids TEXT NOT NULL DEFAULT '', version INTEGER NOT NULL DEFAULT 0, hidden INTEGER NOT NULL DEFAULT 0, external_contact INTEGER NOT NULL DEFAULT 0);

CREATE TABLE dir_group_join_link_uses (
    link_id TEXT NOT NULL,
    device_id TEXT NOT NULL,
    used_at INTEGER NOT NULL,
    PRIMARY KEY (link_id, device_id)
);

CREATE TABLE dir_group_join_links (
    link_id TEXT PRIMARY KEY,
    group_id TEXT NOT NULL,
    link_revision INTEGER NOT NULL,
    issuer_device_id TEXT NOT NULL DEFAULT '',
    created_at INTEGER NOT NULL,
    expires_at INTEGER NOT NULL,
    max_uses INTEGER,
    use_count INTEGER NOT NULL DEFAULT 0,
    revoked_at INTEGER,
    revoked_by TEXT
);

CREATE TABLE dir_group_members(group_id TEXT NOT NULL, device_id TEXT NOT NULL, PRIMARY KEY(group_id, device_id));

CREATE TABLE dir_groups(id TEXT PRIMARY KEY, name TEXT NOT NULL, department_id TEXT NOT NULL DEFAULT '', visibility TEXT NOT NULL, join_mode TEXT NOT NULL, admin_ids TEXT NOT NULL DEFAULT '', created_at INTEGER NOT NULL, version INTEGER NOT NULL DEFAULT 0, join_link_revision INTEGER NOT NULL DEFAULT 0);

CREATE TABLE dir_join_requests(id TEXT PRIMARY KEY, group_id TEXT NOT NULL, device_id TEXT NOT NULL, department_id TEXT, status TEXT NOT NULL, requested_at INTEGER NOT NULL, message TEXT, decided_by TEXT, decided_at INTEGER);

CREATE TABLE dir_members(device_id TEXT PRIMARY KEY, department_id TEXT NOT NULL DEFAULT '', display_name TEXT NOT NULL DEFAULT '', role TEXT NOT NULL, subject_public_key TEXT, version INTEGER NOT NULL DEFAULT 0);

CREATE TABLE dir_preauth(group_id TEXT NOT NULL, device_id TEXT NOT NULL, PRIMARY KEY(group_id, device_id));

CREATE TABLE directory_state(id INTEGER PRIMARY KEY CHECK (id = 1), current_version INTEGER NOT NULL DEFAULT 0, epoch_id TEXT NOT NULL, last_bumped_at_ms INTEGER NOT NULL);

CREATE TABLE directory_tombstone(entity_type TEXT NOT NULL, entity_id TEXT NOT NULL, deleted_at_version INTEGER NOT NULL, deleted_at_ms INTEGER NOT NULL, entity_dept TEXT, entity_hidden INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(entity_type, entity_id));

CREATE TABLE file_blob (
    file_id TEXT PRIMARY KEY,
    sender_device_id TEXT NOT NULL,
    group_id TEXT,
    target_device_id TEXT,
    state TEXT NOT NULL,
    total_bytes INTEGER NOT NULL,
    chunk_size INTEGER NOT NULL,
    chunk_count INTEGER NOT NULL,
    sha256 TEXT NOT NULL,
    name_hint TEXT,
    received_chunks INTEGER NOT NULL DEFAULT 0,
    received_bytes INTEGER NOT NULL DEFAULT 0,
    created_at INTEGER NOT NULL,
    upload_expires_at INTEGER NOT NULL,
    expires_at INTEGER NOT NULL DEFAULT 0,
    completed_at INTEGER
);

CREATE TABLE file_chunk (
    file_id TEXT NOT NULL,
    idx INTEGER NOT NULL,
    bytes INTEGER NOT NULL,
    sha256 TEXT NOT NULL,
    PRIMARY KEY(file_id, idx)
);

CREATE TABLE file_recipient (file_id TEXT NOT NULL, device_id TEXT NOT NULL, PRIMARY KEY(file_id, device_id));

CREATE TABLE hub_cert_history(serial INTEGER PRIMARY KEY, device_id TEXT NOT NULL, issued_at INTEGER NOT NULL, valid_to INTEGER NOT NULL);

CREATE TABLE hub_counters(name TEXT PRIMARY KEY, value INTEGER NOT NULL);

CREATE TABLE hub_device_replacements(old_device_id TEXT PRIMARY KEY, replacement_id TEXT NOT NULL, invite_id TEXT, department TEXT, role TEXT NOT NULL, allowed_groups TEXT NOT NULL DEFAULT '', auto_join_groups TEXT NOT NULL DEFAULT '', ttl_minutes INTEGER NOT NULL, note TEXT, reason TEXT NOT NULL, requested_by TEXT NOT NULL, state TEXT NOT NULL, failure_reason TEXT, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL);

CREATE TABLE hub_devices(device_id TEXT PRIMARY KEY, subject_public_key TEXT NOT NULL, serial INTEGER NOT NULL, name TEXT NOT NULL DEFAULT '', department TEXT, role TEXT NOT NULL, enrolled_at INTEGER NOT NULL, cert_expiry INTEGER NOT NULL, last_seen_at INTEGER, status TEXT NOT NULL, status_changed_at INTEGER NOT NULL, delegation_serial INTEGER NOT NULL DEFAULT 0, invite_id TEXT, name_locked_by_admin INTEGER NOT NULL DEFAULT 0);

CREATE TABLE hub_invites(invite_id TEXT PRIMARY KEY, token_hash TEXT NOT NULL UNIQUE, department TEXT, role TEXT NOT NULL, allowed_groups TEXT NOT NULL DEFAULT '', auto_join_groups TEXT NOT NULL DEFAULT '', created_at INTEGER NOT NULL, expires_at INTEGER NOT NULL, max_uses INTEGER NOT NULL, uses INTEGER NOT NULL DEFAULT 0, revoked_at INTEGER, note TEXT, created_by TEXT);

CREATE TABLE hub_meta(k TEXT PRIMARY KEY, v TEXT NOT NULL);

CREATE TABLE hub_revocation_lists(version INTEGER PRIMARY KEY, body TEXT NOT NULL, signer TEXT NOT NULL, created_at INTEGER NOT NULL);

CREATE TABLE hub_revocations(id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT NOT NULL, subject TEXT NOT NULL, reason TEXT NOT NULL DEFAULT '', revoked_at INTEGER NOT NULL, revoked_by TEXT NOT NULL DEFAULT '', UNIQUE(kind, subject));

CREATE TABLE hub_sealing_keys(device_id TEXT PRIMARY KEY, sealing_public_key TEXT NOT NULL, sealing_signature TEXT NOT NULL, key_fingerprint TEXT NOT NULL, published_at INTEGER NOT NULL, version INTEGER NOT NULL DEFAULT 1);

CREATE TABLE hub_sealing_retired(device_id TEXT NOT NULL, key_fingerprint TEXT NOT NULL, retired_at INTEGER NOT NULL, PRIMARY KEY(device_id, key_fingerprint));

CREATE TABLE mailbox_envelopes (
    seq INTEGER PRIMARY KEY AUTOINCREMENT,
    origin_device_id TEXT NOT NULL,
    target_device_id TEXT NOT NULL,
    msg_id TEXT NOT NULL,
    kind TEXT NOT NULL,
    payload BLOB NOT NULL,
    payload_bytes INTEGER NOT NULL,
    group_id TEXT,
    sent_at INTEGER NOT NULL,
    created_at INTEGER NOT NULL,
    expires_at INTEGER NOT NULL, sealed INTEGER NOT NULL DEFAULT 0, undeliverable_reason TEXT,
    UNIQUE (origin_device_id, msg_id, target_device_id)
);

CREATE TABLE mailbox_totals (k INTEGER PRIMARY KEY CHECK (k = 1), rows INTEGER NOT NULL, bytes INTEGER NOT NULL);

CREATE TABLE org_member_statement(device_id TEXT PRIMARY KEY, statement_serial INTEGER NOT NULL, issued_at_ms INTEGER NOT NULL, statement_bytes BLOB, signature_bytes TEXT NOT NULL, delegation_serial INTEGER NOT NULL, version INTEGER NOT NULL DEFAULT 0);

CREATE TABLE schema_migrations(component TEXT PRIMARY KEY, version INTEGER NOT NULL);

CREATE INDEX file_blob_sender ON file_blob(sender_device_id, state);

CREATE INDEX file_blob_state ON file_blob(state, expires_at);

CREATE INDEX file_recipient_device ON file_recipient(device_id);

CREATE INDEX idx_admin_audit_action ON admin_audit(action);

CREATE INDEX idx_admin_audit_actor ON admin_audit(actor);

CREATE INDEX idx_admin_console_keys_user ON admin_console_keys(username);

CREATE INDEX idx_admin_recovery_user ON admin_recovery(username);

CREATE INDEX idx_admin_sessions_user ON admin_sessions(username);

CREATE INDEX idx_admin_user_departments_dept ON admin_user_departments(department_id);

CREATE INDEX idx_announcement_created ON announcement(created_at DESC);

CREATE INDEX idx_announcement_req_created ON announcement_request(created_at);

CREATE INDEX idx_announcement_scope_seq ON announcement(scope, department_id, seq);

CREATE INDEX idx_dir_group_join_links_group ON dir_group_join_links(group_id, revoked_at);

CREATE INDEX idx_dir_group_members_device ON dir_group_members(device_id);

CREATE INDEX idx_dir_join_group ON dir_join_requests(group_id, status);

CREATE INDEX idx_dir_members_dept_name ON dir_members(department_id, display_name);

CREATE INDEX idx_directory_tombstone_ver ON directory_tombstone(deleted_at_version);

CREATE INDEX idx_hub_cert_history_device ON hub_cert_history(device_id);

CREATE INDEX idx_hub_devices_department_order ON hub_devices(department, enrolled_at DESC, device_id);

CREATE INDEX idx_hub_devices_status ON hub_devices(status);

CREATE INDEX idx_hub_invites_department_order ON hub_invites(department, created_at DESC, invite_id);

CREATE INDEX idx_mailbox_expires ON mailbox_envelopes(expires_at);

CREATE INDEX idx_mailbox_group_target ON mailbox_envelopes(group_id, target_device_id) WHERE group_id IS NOT NULL;

CREATE INDEX idx_mailbox_origin ON mailbox_envelopes(origin_device_id);

CREATE INDEX idx_mailbox_target_deliverable ON mailbox_envelopes(target_device_id, seq) WHERE undeliverable_reason IS NULL;

CREATE INDEX idx_mailbox_target_seq ON mailbox_envelopes(target_device_id, seq);

CREATE TRIGGER mailbox_totals_ad AFTER DELETE ON mailbox_envelopes BEGIN
    UPDATE mailbox_totals SET rows = rows - 1, bytes = bytes - OLD.payload_bytes WHERE k = 1;
END;

CREATE TRIGGER mailbox_totals_ai AFTER INSERT ON mailbox_envelopes BEGIN
    UPDATE mailbox_totals SET rows = rows + 1, bytes = bytes + NEW.payload_bytes WHERE k = 1;
END;

CREATE TRIGGER retire_group_mailbox_membership AFTER DELETE ON dir_group_members BEGIN
  UPDATE mailbox_envelopes SET expires_at = 0, undeliverable_reason = 'group_member_removed' WHERE group_id = OLD.group_id AND target_device_id = OLD.device_id
    AND undeliverable_reason IS NULL;
END;

CREATE TRIGGER trg_announcement_ad AFTER DELETE ON announcement BEGIN
    INSERT INTO announcement_fts(announcement_fts, rowid, title, body) VALUES ('delete', old.rowid, old.title, old.body);
END;

CREATE TRIGGER trg_announcement_ai AFTER INSERT ON announcement BEGIN
    INSERT INTO announcement_fts(rowid, title, body) VALUES (new.rowid, new.title, new.body);
END;

CREATE TRIGGER trg_announcement_au AFTER UPDATE ON announcement BEGIN
    INSERT INTO announcement_fts(announcement_fts, rowid, title, body) VALUES ('delete', old.rowid, old.title, old.body);
    INSERT INTO announcement_fts(rowid, title, body) VALUES (new.rowid, new.title, new.body);
END;

CREATE TRIGGER trg_hub_sealing_on_delete AFTER DELETE ON hub_devices BEGIN DELETE FROM hub_sealing_keys WHERE device_id = OLD.device_id; DELETE FROM hub_sealing_retired WHERE device_id = OLD.device_id; END;

CREATE TRIGGER trg_hub_sealing_on_status AFTER UPDATE OF status ON hub_devices WHEN NEW.status <> 'ACTIVE' BEGIN DELETE FROM hub_sealing_keys WHERE device_id = NEW.device_id; DELETE FROM hub_sealing_retired WHERE device_id = NEW.device_id; END;

-- schema_migrations at the end of 2.3.x:
INSERT INTO schema_migrations(component, version) VALUES('admin', 4);
INSERT INTO schema_migrations(component, version) VALUES('announcements', 2);
INSERT INTO schema_migrations(component, version) VALUES('audit', 2);
INSERT INTO schema_migrations(component, version) VALUES('directory', 6);
INSERT INTO schema_migrations(component, version) VALUES('files', 1);
INSERT INTO schema_migrations(component, version) VALUES('group_join_links', 2);
INSERT INTO schema_migrations(component, version) VALUES('identity', 5);
INSERT INTO schema_migrations(component, version) VALUES('mailbox', 4);
INSERT INTO schema_migrations(component, version) VALUES('mailbox_group_authorization', 1);
