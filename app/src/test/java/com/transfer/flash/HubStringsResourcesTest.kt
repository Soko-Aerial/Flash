package com.transfer.flash

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies Phase 4 / §2.5 Android string resources and host wiring for [DirectoryHubSealing]
 * Q2b group-member lookups (`A4.1`, `A4.4`).
 */
class HubStringsResourcesTest {

    private fun repoFile(relativePath: String): File {
        val base = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .first { File(it, relativePath).isFile }
        return File(base, relativePath)
    }

    private fun androidStringValues(): Map<String, String> {
        val xml = repoFile("app/src/main/res/values/strings.xml")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml)
        val nodes = doc.getElementsByTagName("string")
        val out = LinkedHashMap<String, String>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i)
            val name = el.attributes.getNamedItem("name").nodeValue
            // Android XML escapes apostrophes with \'
            out[name] = el.textContent.replace("\\'", "'")
        }
        return out
    }

    @Test
    fun androidStringsXmlContainsNotVisibleDirectAndGroupCopy() {
        val strings = androidStringValues()
        assertEquals(
            "This colleague can't be reached through the Hub. Their department may be hidden or closed to other departments.",
            strings["hub_peer_not_visible_body"],
        )
        assertEquals("Colleague not reachable through the Hub", strings["hub_peer_not_visible_title"])
        assertEquals("%d member can't be reached through the Hub", strings["hub_group_members_not_visible_one"])
        assertEquals("%d members can't be reached through the Hub", strings["hub_group_members_not_visible_other"])
    }

    @Test
    fun discoveryEngineHolderWiresGroupAwareSealingLookupAndRefresh() {
        val holder = repoFile("app/src/main/java/com/transfer/flash/debug/DiscoveryEngineHolder.kt").readText()
        assertTrue(holder.contains("groupMemberLookup = { groupId, deviceId -> hub.peers.lookupGroupMember(groupId, deviceId) }"))
        assertTrue(holder.contains("groupMemberRefresh = { groupId, deviceId -> hub.peers.refreshGroupMember(groupId, deviceId) }"))
    }
}
