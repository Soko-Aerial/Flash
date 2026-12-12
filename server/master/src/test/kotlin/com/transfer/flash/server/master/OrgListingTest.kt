package com.transfer.flash.server.master

import com.transfer.flash.core.hubprotocol.certs.EcdsaVerifier
import com.transfer.flash.core.hubprotocol.rest.OrgListingEntryDto
import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.server.auth.generateEcKeyPair
import com.transfer.flash.server.storage.query
import com.transfer.flash.server.storage.immediate
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The signed organisation list (MASTER-MULTITENANT-PLAN §8.1–§8.3 exit, guards 1–4 of the M4 explain-back). */
class OrgListingTest {
    private val db = freshMasterDatabase()
    private val store = MasterStore(db).also { TestMasterRole.reserveOrgIds(db) }
    private val key = FlashCrypto.generateEcKeyPair()
    private var now = 1_800_000_000_000L
    private val listing = OrgListing(db, key.private, "https://flash.test", clock = { now })

    private val jdk = EcdsaVerifier { spki, data, sig ->
        runCatching {
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(spki)))
                update(data)
                verify(sig)
            }
        }.getOrDefault(false)
    }

    @AfterTest
    fun cleanUp() = db.close()

    private fun org(
        slug: String,
        name: String = slug.uppercase(),
        description: String = "",
        status: OrgStatus = OrgStatus.ACTIVE,
        allowed: Boolean = true,
        listed: Boolean = true,
        keyed: Boolean = true,
    ): Long = db.immediate { conn ->
        val id = store.nextOrgId(conn)
        store.insertProvisioning(conn, id, slug, name, 10, "/tmp/$slug")
        if (keyed) store.setRootFingerprint(conn, id, "%064X".format(id))
        store.setDescription(conn, id, description)
        store.setListingAllowed(conn, id, allowed)
        store.setListedByOrg(conn, id, listed)
        if (status != OrgStatus.PROVISIONING) store.setStatus(conn, id, status)
        id
    }

    private fun slugs(q: String? = null) = listing.search(q, null, 50).entries.map { it.slug }

    @Test
    fun onlyAnActiveKeyedOrganisationWithBothSwitchesOnIsListed() {
        org("both-on")
        org("master-off", allowed = false)
        org("org-off", listed = false)
        org("both-off", allowed = false, listed = false)
        org("suspended", status = OrgStatus.SUSPENDED)
        org("deleted", status = OrgStatus.DELETED)
        org("provisioning", status = OrgStatus.PROVISIONING)
        org("unkeyed", keyed = false)

        assertEquals(listOf("both-on"), slugs())
        assertNotNull(listing.entry("both-on"))
        for (hidden in listOf("master-off", "org-off", "both-off", "suspended", "deleted", "provisioning", "unkeyed", "nobody")) {
            assertNull(listing.entry(hidden), hidden)
            assertEquals(emptyList(), slugs(hidden), hidden)
        }
    }

    @Test
    fun everyEntryIsSignedNowUnderTheListingKeyAndPointsAtItsHub() {
        val id = org("acme", name = "Acme Ltd", description = "Builders of things.")
        val entry = assertNotNull(listing.entry("acme"))
        assertEquals(
            OrgListingEntryDto("acme", "Acme Ltd", "Builders of things.", "https://flash.test/o/acme", "%064X".format(id), null, now, entry.signature),
            entry,
        )
        assertTrue(entry.verify(jdk, key.public.encoded))
        now += 1_000
        val later = assertNotNull(listing.entry("acme"))
        assertEquals(now, later.issuedAtMs)
        assertTrue(later.verify(jdk, key.public.encoded))
        assertTrue(listing.search(null, null, null).entries.single().verify(jdk, key.public.encoded))
    }

    @Test
    fun aLogosHashIsSignedIntoItsEntryAndItsBytesAreServedOnlyWhileListed() {
        val id = org("acme")
        val logo = TestLogo()
        db.immediate { conn -> store.setLogo(conn, id, logo.png, logo.sha256) }

        val entry = assertNotNull(listing.entry("acme"))
        assertEquals(logo.sha256, entry.logoSha256)
        assertTrue(entry.verify(jdk, key.public.encoded))
        // The signature covers the hash: an entry pointing at another picture does not verify.
        assertFalse(entry.copy(logoSha256 = TestLogo(0x123456).sha256).verify(jdk, key.public.encoded))
        assertFalse(entry.copy(logoSha256 = null).verify(jdk, key.public.encoded))
        assertEquals(logo.sha256, listing.search(null, null, null).entries.single().logoSha256)
        assertContentEquals(logo.png, assertNotNull(listing.logo("acme")).png)

        db.immediate { conn -> store.setListedByOrg(conn, id, false) }
        assertNull(listing.logo("acme"), "an unlisted organisation's logo looks like no logo")
        db.immediate { conn -> store.setListedByOrg(conn, id, true); store.setStatus(conn, id, OrgStatus.SUSPENDED) }
        assertNull(listing.logo("acme"))
        assertNull(listing.logo("Not A Slug"))
        assertNull(listing.logo("nobody"))
    }

    @Test
    fun searchMatchesNameSlugOrDescriptionCaseInsensitively() {
        org("acme", name = "Acme Ltd", description = "Bridges and tunnels")
        org("bolt", name = "Bolt Works", description = "Fasteners")
        assertEquals(listOf("acme"), slugs("acme"))
        assertEquals(listOf("acme"), slugs("  ACME  "))
        assertEquals(listOf("bolt"), slugs("works"))
        assertEquals(listOf("acme"), slugs("TUNNEL"))
        assertEquals(listOf("acme", "bolt"), slugs(""))
    }

    @Test
    fun percentUnderscoreBackslashAndBangAreMatchedLiterally() {
        org("pct", name = "Fifty % off")
        org("und", name = "snake_case")
        org("bsl", name = "back\\slash")
        org("bng", name = "Hey! there")
        org("plain", name = "Plain abc")
        assertEquals(listOf("pct"), slugs("%"))
        assertEquals(listOf("und"), slugs("_"))
        assertEquals(listOf("bsl"), slugs("\\"))
        assertEquals(listOf("bng"), slugs("!"))
        assertEquals(listOf("und"), slugs("e_c"))
        assertEquals(emptyList(), slugs("pl%c"))
    }

    @Test
    fun badInputIsRefusedByName() {
        assertEquals("q", assertFailsWith<OrgListing.BadQuery> { listing.search("x".repeat(65), null, null) }.field)
        assertEquals("q", assertFailsWith<OrgListing.BadQuery> { listing.search("a\u0000b", null, null) }.field)
        listOf(0, 51, -1).forEach { assertEquals("limit", assertFailsWith<OrgListing.BadQuery> { listing.search(null, null, it) }.field) }
        assertEquals("cursor", assertFailsWith<OrgListing.BadQuery> { listing.search(null, "!!", null) }.field)
        // 64 characters after trimming are allowed.
        listing.search("  " + "x".repeat(64) + "  ", null, null)
        assertNull(listing.entry("NOT A SLUG"))
    }

    @Test
    fun pagingOverFiveThousandOrganisationsReturnsEachExactlyOnceInOrder() {
        // Names collide after lowercasing and contain the cursor's own separators, so only the slug can break the tie.
        db.immediate { conn ->
            for (i in 0 until 5_000) {
                val id = store.nextOrgId(conn)
                val slug = "org-%04d".format(i)
                val name = when (i % 4) { 0 -> "Same | Name"; 1 -> "SAME | name"; 2 -> "a:%d|b".format(i % 7); else -> "Ünïcode %d".format(i % 13) }
                store.insertProvisioning(conn, id, slug, name, 10, "/tmp/$slug")
                store.setRootFingerprint(conn, id, "%064X".format(id))
                store.setListingAllowed(conn, id, true)
                store.setListedByOrg(conn, id, true)
                store.setStatus(conn, id, OrgStatus.ACTIVE)
            }
        }
        // The order every page must follow, straight from the database in one query.
        val reference = db.withConnection { conn ->
            conn.query("SELECT slug FROM master_orgs ORDER BY lower(display_name), slug") { it.getString(1) }
        }
        assertEquals(5_000, reference.size)
        fun walk(pageSize: Int, maxPages: Int): List<String> {
            val seen = ArrayList<String>()
            var cursor: String? = null
            var pages = 0
            do {
                val page = listing.search(null, cursor, pageSize)
                assertTrue(page.entries.size <= pageSize)
                seen += page.entries.map { it.slug }
                cursor = page.nextCursor
            } while (cursor != null && ++pages < maxPages)
            return seen
        }
        assertEquals(reference, walk(50, Int.MAX_VALUE))
        assertEquals(reference, walk(7, Int.MAX_VALUE))
        // One-row pages put the tie-break under the most strain; 600 of them cross several groups of names that collide.
        assertEquals(reference.take(600), walk(1, 600))
        // Paging with a search: every match exactly once.
        val matches = ArrayList<String>()
        var cursor: String? = null
        do {
            val page = listing.search("same | NAME", cursor, 50)
            matches += page.entries.map { it.slug }
            cursor = page.nextCursor
        } while (cursor != null)
        assertEquals(2_500, matches.toSet().size)
        assertEquals(2_500, matches.size)
    }
}
