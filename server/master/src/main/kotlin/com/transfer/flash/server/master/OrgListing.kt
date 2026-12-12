package com.transfer.flash.server.master

import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.core.hubprotocol.rest.OrgListingEntryDto
import com.transfer.flash.core.hubprotocol.rest.OrgListingPageDto
import com.transfer.flash.server.auth.sign
import com.transfer.flash.server.http.KeysetCursor
import com.transfer.flash.server.storage.ServerDatabase
import com.transfer.flash.server.storage.query
import com.transfer.flash.server.storage.queryOne
import com.transfer.flash.server.tenancy.LogoBlob
import java.security.PrivateKey
import java.sql.ResultSet

/**
 * The signed organisation list (MASTER-MULTITENANT-PLAN §8, D-6). An organisation is in it only while it is active, has its
 * root key, and both switches are on; anything else is indistinguishable from an unknown slug. Each entry is signed at
 * response time with the master's listing key, so the app can trust it whatever path delivered it (§11.2).
 */
class OrgListing(
    private val db: ServerDatabase,
    private val listingKey: PrivateKey,
    private val publicUrl: String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Why [search] refused its input; the route answers 400. */
    class BadQuery(val field: String) : IllegalArgumentException("bad $field")

    /**
     * One page ordered by `lower(display_name), slug`. [q] (0..64 characters after trimming) matches the name, slug or
     * description literally, case-insensitively; `%`, `_` and `\` are not wildcards. [cursor] comes from the previous page.
     */
    fun search(q: String?, cursor: String?, limit: Int?): OrgListingPageDto {
        val needle = q?.trim().orEmpty()
        if (needle.length > MAX_QUERY_CHARS || needle.any { it.code < 0x20 || it.code == 0x7F }) throw BadQuery("q")
        val size = limit ?: DEFAULT_LIMIT
        if (size !in 1..MAX_LIMIT) throw BadQuery("limit")
        val after = if (cursor.isNullOrEmpty()) null else KeysetCursor.decode(cursor) ?: throw BadQuery("cursor")

        val where = StringBuilder(VISIBLE)
        val params = mutableListOf<Any?>(OrgStatus.ACTIVE.db)
        if (needle.isNotEmpty()) {
            where.append(" AND (display_name ILIKE ? ESCAPE '!' OR slug ILIKE ? ESCAPE '!' OR description ILIKE ? ESCAPE '!')")
            val pattern = "%" + escapeLike(needle) + "%"
            repeat(3) { params += pattern }
        }
        if (after != null) {
            where.append(" AND (lower(display_name), slug) > (?, ?)")
            params += after.key
            params += after.tieBreak
        }
        params += size + 1
        val rows = db.withConnection { conn ->
            conn.query(
                SELECT +
                    "WHERE $where ORDER BY lower(display_name), slug LIMIT ?",
                *params.toTypedArray(),
                map = ::row,
            )
        }
        val page = rows.take(size)
        val next = if (rows.size > size) page.last().let { KeysetCursor.encode(it.sortKey, it.slug) } else null
        val now = clock()
        return OrgListingPageDto(page.map { sign(it, now) }, next)
    }

    /** The entry of [slug], or null when it is not listed (or does not exist: the two look the same). */
    fun entry(slug: String): OrgListingEntryDto? {
        if (!OrgRules.SLUG.matches(slug)) return null
        val row = db.withConnection { conn ->
            conn.queryOne(
                SELECT +
                    "WHERE $VISIBLE AND slug = ?",
                OrgStatus.ACTIVE.db, slug, map = ::row,
            )
        } ?: return null
        return sign(row, clock())
    }

    /** The logo of [slug] while it is listed (`GET /api/v1/orgs/{slug}/logo`, §8.2), or null. */
    fun logo(slug: String): LogoBlob? {
        if (!OrgRules.SLUG.matches(slug)) return null
        return db.withConnection { conn ->
            conn.queryOne(
                "SELECT l.png, l.sha256 FROM master_orgs JOIN master_org_logos l ON l.org_id = master_orgs.org_id WHERE $VISIBLE AND slug = ?",
                OrgStatus.ACTIVE.db, slug,
            ) { LogoBlob(it.getBytes(1), it.getString(2)) }
        }
    }

    private class Row(
        val slug: String,
        val name: String,
        val description: String,
        val rootFingerprint: String,
        val logoSha256: String?,
        val sortKey: String,
    )

    private fun row(rs: ResultSet) = Row(
        slug = rs.getString("slug"),
        name = rs.getString("display_name"),
        description = rs.getString("description"),
        rootFingerprint = rs.getString("root_fingerprint"),
        logoSha256 = rs.getString("logo_sha256"),
        sortKey = rs.getString("sort_key"),
    )

    private fun sign(row: Row, now: Long): OrgListingEntryDto {
        val unsigned = OrgListingEntryDto(
            slug = row.slug,
            name = row.name,
            description = row.description,
            hubUrl = "$publicUrl/o/${row.slug}",
            rootFingerprint = row.rootFingerprint,
            logoSha256 = row.logoSha256,
            issuedAtMs = now,
        )
        return unsigned.copy(signature = FlashCrypto.sign(listingKey, unsigned.canonicalBytes()))
    }

    companion object {
        const val MAX_QUERY_CHARS: Int = 64
        const val DEFAULT_LIMIT: Int = 20
        const val MAX_LIMIT: Int = 50

        /** D-6: active, keyed, allowed by the operator and listed by the organisation. The status is the first parameter. */
        private const val VISIBLE =
            "status = ? AND root_fingerprint IS NOT NULL AND listing_allowed_by_master = 1 AND listed_by_org = 1"

        /** An entry's columns, with its logo's hash when it has one (§10.7). */
        private const val SELECT =
            "SELECT slug, display_name, description, root_fingerprint, l.sha256 AS logo_sha256, lower(display_name) AS sort_key " +
                "FROM master_orgs LEFT JOIN master_org_logos l ON l.org_id = master_orgs.org_id "

        /** `!` is the LIKE escape: it and the two wildcards are matched literally. */
        private fun escapeLike(text: String): String =
            text.replace("!", "!!").replace("%", "!%").replace("_", "!_")
    }
}
