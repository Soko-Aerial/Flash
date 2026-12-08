package com.transfer.flash.server.identity

import com.transfer.flash.server.testing.PostgresTestDatabase
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * M1 (ADR-394): `countInvitesByState` groups by a CASE alias whose expression holds a bound parameter (`expires_at < ?`).
 * SQLite accepted that shape loosely; this pins that PostgreSQL computes every state, with and without the department
 * filter that adds more parameters after it.
 */
class InviteStateCountTest {

    @Test
    fun everyStateIsCountedAndTheDepartmentFilterApplies() {
        PostgresTestDatabase.fresh().use { db ->
            val store = IdentityStore.open(db)
            val now = 1_000_000L
            fun invite(token: String, dept: String, expiresAt: Long, maxUses: Int = 1) =
                store.createInvite(token, dept, "member", emptySet(), emptySet(), expiresAt, maxUses, now - 10)

            invite("pending-sales-1", "sales", now + 1_000)
            invite("pending-sales-2", "sales", now + 1_000)
            invite("pending-eng", "eng", now + 1_000)
            invite("expired-sales", "sales", now - 1)
            invite("used-eng", "eng", now + 1_000, maxUses = 0)
            val revoked = invite("revoked-sales", "sales", now + 1_000)
            store.revokeInvite(revoked.inviteId, now)

            assertEquals(
                mapOf(InviteState.PENDING to 3, InviteState.EXPIRED to 1, InviteState.USED to 1, InviteState.REVOKED to 1),
                store.countInvitesByState(now, null),
            )
            assertEquals(
                mapOf(InviteState.PENDING to 2, InviteState.EXPIRED to 1, InviteState.REVOKED to 1),
                store.countInvitesByState(now, setOf("sales")),
            )
            assertEquals(mapOf(InviteState.PENDING to 1, InviteState.USED to 1), store.countInvitesByState(now, setOf("eng", "nobody")))
            assertEquals(emptyMap(), store.countInvitesByState(now, emptySet()))
        }
    }

    @Test
    fun devicesWithTheSameEnrolmentTimeAreListedInByteOrderAsOnSqlite() {
        // SQLite compared TEXT bytewise; a PostgreSQL database may sort with a linguistic collation that ignores case and
        // punctuation. The listing pins COLLATE "C" (M0 S-X1), so admin paging does not reorder after the move.
        PostgresTestDatabase.fresh().use { db ->
            val store = IdentityStore.open(db)
            val ids = listOf("dev_a", "dev-a", "Dev-b", "dev-B", "dev.a")
            db.withTransaction { c ->
                for (id in ids) {
                    c.prepareStatement(
                        "INSERT INTO hub_devices(device_id, subject_public_key, serial, name, department, role, enrolled_at, cert_expiry, " +
                            "status, status_changed_at) VALUES(?, 'AAAA', ?, 'n', 'eng', 'member', 5, 9, 'ACTIVE', 5)",
                    ).use { st -> st.setString(1, id); st.setLong(2, (ids.indexOf(id) + 1).toLong()); st.executeUpdate() }
                }
            }
            assertEquals(ids.sorted(), store.listDevices().map { it.deviceId })
            assertEquals(ids.sorted().drop(2).take(2), store.listDevices(limit = 2, offset = 2).map { it.deviceId })
        }
    }
}
