package com.transfer.flash.server.announcements

import com.transfer.flash.server.storage.ServerDatabase
import com.transfer.flash.server.testing.PostgresTestDatabase
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * M1 (ADR-394): announcement search moved from SQLite FTS5 to a PostgreSQL `tsvector`. These pin the 2.3.x behaviour the
 * port keeps: prefix words, every word must match (AND), punctuation is a word break, Latin accents are ignored, the
 * operator words of FTS5 are plain words, and a query with no word finds nothing instead of failing.
 */
class AnnouncementSearchTest {

    private lateinit var db: ServerDatabase
    private lateinit var store: AnnouncementStore
    private var now = 1_000_000L

    @BeforeTest
    fun setUp() {
        db = PostgresTestDatabase.fresh()
        store = AnnouncementStore.open(db) { now }
        post("a1", "Quarterly results", "The Quantum team ships on Friday; see example.org/notes for details.")
        post("a2", "Café opening", "The new café on floor 3 opens Monday. Señor Muñoz runs it.")
        post("a3", "Parking", "The north car park closes for repairs AND resurfacing.")
    }

    @AfterTest
    fun tearDown() = db.close()

    private fun post(id: String, title: String, body: String) {
        now += 1
        store.createAnnouncement(id, "org", null, title, body, "device", "dev-$id", "Author", "admin")
    }

    private fun titles(query: String): List<String> =
        store.searchAnnouncements(query = query, scope = null, departmentId = null, before = null, callerDeptId = null, isOrgAdmin = true)
            .items.map { it.title }.sorted()

    @Test
    fun aWordPrefixMatchesAndCaseIsIgnored() {
        assertEquals(listOf("Quarterly results"), titles("quan"))
        assertEquals(listOf("Quarterly results"), titles("QUANTUM"))
        assertEquals(listOf("Parking"), titles("resurf"))
    }

    @Test
    fun everyWordMustMatch() {
        assertEquals(listOf("Quarterly results"), titles("quantum friday"))
        assertEquals(emptyList(), titles("quantum monday"))
    }

    @Test
    fun punctuationSplitsWordsLikeTheUnicode61Tokenizer() {
        assertEquals(listOf("Quarterly results"), titles("org"), "example.org is the two words example and org")
        assertEquals(listOf("Quarterly results"), titles("notes"))
        assertEquals(listOf("Quarterly results"), titles("example.org/notes"))
    }

    @Test
    fun latinAccentsAreIgnoredOnBothSides() {
        assertEquals(listOf("Café opening"), titles("cafe"))
        assertEquals(listOf("Café opening"), titles("café"))
        assertEquals(listOf("Café opening"), titles("munoz"))
        assertEquals(listOf("Café opening"), titles("SEÑOR"))
    }

    @Test
    fun ftsOperatorWordsAreIgnoredUnlessTheyAreTheWholeQuery() {
        assertEquals(listOf("Parking"), titles("park AND repairs"))
        assertEquals(listOf("Parking"), titles("park NOT repairs"), "NOT is a word, not negation, as in 2.3.x")
        assertEquals(listOf("Parking"), titles("AND"), "a query of only operator words searches for them")
    }

    @Test
    fun aQueryWithNoWordFindsNothingAndDoesNotFail() {
        assertEquals(emptyList(), titles("!!! --- ***"))
        assertEquals(emptyList(), titles("\"'&|:()"))
    }

    @Test
    fun anEditedAnnouncementIsFoundByItsNewTextOnly() {
        val id = store.searchAnnouncements(query = "parking", scope = null, departmentId = null, before = null, callerDeptId = null, isOrgAdmin = true)
            .items.single().id
        db.withTransaction { c ->
            c.prepareStatement("UPDATE announcement SET body = 'Garage reopens' WHERE id = ?").use { it.setString(1, id); it.executeUpdate() }
        }
        assertEquals(emptyList(), titles("resurfacing"))
        assertEquals(listOf("Parking"), titles("garage"))
    }

    @Test
    fun fiveThousandAnnouncementsAreSearchedFastThroughTheIndex() {
        db.withTransaction { c ->
            c.prepareStatement(
                "INSERT INTO announcement(id, scope, department_id, title, body, author_kind, author_ref, author_name, author_role, " +
                    "created_at, updated_at, seq) VALUES(?, 'org', NULL, ?, ?, 'device', 'd', 'A', 'admin', ?, ?, ?)",
            ).use { st ->
                for (i in 0 until 5_000) {
                    st.setString(1, "bulk-$i")
                    st.setString(2, "Notice $i")
                    st.setString(3, "Routine maintenance window number $i for building ${i % 40}")
                    st.setLong(4, 2_000_000L + i)
                    st.setLong(5, 2_000_000L + i)
                    st.setLong(6, 10_000L + i)
                    st.addBatch()
                }
                st.executeBatch()
            }
            c.createStatement().use { it.execute("ANALYZE announcement") }
        }
        titles("maintenance") // warm up the plan and the pool
        val start = System.nanoTime()
        val hits = store.searchAnnouncements(query = "quantum", scope = null, departmentId = null, before = null, callerDeptId = null, isOrgAdmin = true)
        val ms = (System.nanoTime() - start) / 1_000_000
        assertEquals(listOf("Quarterly results"), hits.items.map { it.title })
        assertTrue(ms < 200, "a rare word among 5,003 announcements took $ms ms (budget 200 ms)")
        val page = store.searchAnnouncements(query = "maintenance", scope = null, departmentId = null, before = null, callerDeptId = null, isOrgAdmin = true)
        assertEquals(50, page.items.size, "a common word returns one page")
    }
}
