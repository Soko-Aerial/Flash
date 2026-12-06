@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.ui.hub

import com.transfer.flash.core.messaging.model.HubAnnouncementUi
import com.transfer.flash.core.messaging.model.HubGroupMembership
import com.transfer.flash.core.messaging.model.HubGroupUi
import com.transfer.flash.core.messaging.model.HubPersonRole
import com.transfer.flash.core.messaging.model.HubPersonUi
import com.transfer.flash.core.messaging.model.HubReachability
import com.transfer.flash.core.messaging.model.HubUiState
import com.transfer.flash.core.messaging.util.FlashLocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Rules of the Hub v3 front page (`docs/ui/hub-v3-redesign.md`): date eyebrow, news, faces, groups. */
class FlashHubFrontMathTest {

    private fun ann(id: String, pinned: Boolean = false) = HubAnnouncementUi(
        id = id, scope = "org", title = "T$id", body = "B", authorName = "Owen Price", authorRole = "admin",
        createdAtMs = 1L, updatedAtMs = 1L, edited = false, pinned = pinned, seq = 1L, isRead = false,
    )

    private fun person(id: String, dept: String = "eng", role: HubPersonRole = HubPersonRole.PERSON, online: Boolean? = null, self: Boolean = false) =
        HubPersonUi(
            deviceId = id, displayName = "Name $id", departmentId = dept, departmentName = "Engineering", role = role,
            online = online, reachability = HubReachability.UNKNOWN, paired = false, orgVerified = false, isSelf = self,
        )

    private fun group(id: String, m: HubGroupMembership) = HubGroupUi(id, "G$id", "eng", 3, null, false, m, null)

    @Test fun theDateEyebrowNamesWeekdayDayAndMonth() {
        // 2026-12-05 is epoch day 20_792 and a Saturday; 1970-01-01 (day 0) was a Thursday.
        assertEquals("Saturday 5 December", FlashHubFrontMath.dateEyebrow(FlashLocalDate(2026, 12, 5, 20_792L)))
        assertEquals("Thursday 1 January", FlashHubFrontMath.dateEyebrow(FlashLocalDate(1970, 1, 1, 0L)))
        assertEquals("Wednesday 31 December", FlashHubFrontMath.dateEyebrow(FlashLocalDate(1969, 12, 31, -1L)))
    }

    @Test fun theLeadIsThePinnedItemAndTheLatestIsTheNextUnpinnedOne() {
        val n = FlashHubFrontMath.frontNews(listOf(ann("p", pinned = true), ann("p2", pinned = true), ann("a"), ann("b")))
        assertEquals("p", n.lead?.id)
        assertEquals("a", n.latest?.id)
        val plain = FlashHubFrontMath.frontNews(listOf(ann("a"), ann("b")))
        assertEquals("a", plain.lead?.id)
        assertEquals("b", plain.latest?.id)
        val onlyPinned = FlashHubFrontMath.frontNews(listOf(ann("p", true), ann("q", true)))
        assertEquals("q", onlyPinned.latest?.id)
        val one = FlashHubFrontMath.frontNews(listOf(ann("a")))
        assertNull(one.latest)
        assertNull(FlashHubFrontMath.frontNews(emptyList()).lead)
    }

    @Test fun facesAreMyDepartmentWithoutMeHeadsFirstThenOnline() {
        val state = HubUiState(enrolled = true, loaded = true, myDeviceId = "me", myDepartmentId = "eng")
        val people = listOf(
            person("a"), person("b", online = true), person("me", self = true), person("h", role = HubPersonRole.HEAD),
            person("x", dept = "ops"),
        )
        val f = FlashHubFrontMath.faces(people, state, "Engineering")
        assertEquals(listOf("h", "b", "a"), f.people.map { it.deviceId })
        assertEquals(3, f.total)
        assertEquals("Engineering", f.title)
        assertEquals("eng", f.departmentId)
    }

    @Test fun facesAreCappedButTheTotalIsNot() {
        val state = HubUiState(enrolled = true, myDeviceId = "me", myDepartmentId = "eng")
        val f = FlashHubFrontMath.faces((1..20).map { person("p$it") }, state, null)
        assertEquals(FlashHubFrontMath.HOME_FACES, f.people.size)
        assertEquals(20, f.total)
        assertEquals(FlashHubCopy.DEPT_YOURS, f.title)
    }

    @Test fun anAdministratorWithoutADepartmentSeesTheHeads() {
        val state = HubUiState(enrolled = true, myDeviceId = "me", myRole = HubPersonRole.ADMIN)
        val f = FlashHubFrontMath.faces(listOf(person("a"), person("h1", role = HubPersonRole.HEAD), person("h2", "ops", HubPersonRole.HEAD)), state, null)
        assertEquals(listOf("h1", "h2"), f.people.map { it.deviceId })
        assertEquals(FlashHubCopy.FRONT_HEADS, f.title)
        assertNull(f.departmentId)
    }

    @Test fun groupsShowMineFirstAndThreeAtMost() {
        val groups = listOf(
            group("1", HubGroupMembership.NOT_JOINED), group("2", HubGroupMembership.JOINED), group("3", HubGroupMembership.PENDING),
            group("4", HubGroupMembership.JOINED), group("5", HubGroupMembership.NOT_JOINED),
        )
        val g = FlashHubFrontMath.homeGroups(groups)
        assertEquals(listOf("2", "4", "1"), g.groups.map { it.groupId })
        assertEquals(5, g.total)
        assertEquals(FlashHubCopy.FRONT_YOUR_GROUPS, g.title)
        assertEquals(FlashHubCopy.SEGMENT_GROUPS, FlashHubFrontMath.homeGroups(listOf(group("1", HubGroupMembership.NOT_JOINED))).title)
    }

    @Test fun namesAndLabels() {
        assertEquals("Priya", FlashHubFrontMath.firstName("  Priya Raman "))
        assertEquals("Cher", FlashHubFrontMath.firstName("Cher"))
        assertEquals("All news · 12", FlashHubFrontMath.allLink(FlashHubCopy.FRONT_ALL_NEWS, 12))
        assertEquals("All news", FlashHubFrontMath.allLink(FlashHubCopy.FRONT_ALL_NEWS, 0))
        assertEquals("Everyone", FlashHubFrontMath.allLink(FlashHubCopy.FRONT_EVERYONE, null))
    }

    @Test fun theBadgeNamesThisDeviceAndItsRole() {
        val state = HubUiState(enrolled = true, myDeviceId = "me", myDepartmentId = "eng", peopleCount = 5)
        val b = FlashHubFrontMath.badge(state, emptyList(), listOf(person("me", self = true), person("a")), emptyList(), null, "Engineering")
        assertEquals("Name me", b.selfName)
        assertEquals("Member · Engineering", b.roleLine)
        val unknown = FlashHubFrontMath.badge(state, emptyList(), listOf(person("a")), emptyList(), null, "Engineering")
        assertEquals(FlashHubCopy.BADGE_THIS_DEVICE, unknown.selfName)
    }

    @Test fun theNewsDoorShowsThePinnedHeadlineAndLatestIsTheNextItem() {
        val state = HubUiState(enrolled = true, myDeviceId = "me")
        val news = listOf(ann("a"), ann("p", pinned = true), ann("b").copy(isRead = true))
        val b = FlashHubFrontMath.badge(state, news, emptyList(), emptyList(), null, null)
        assertEquals("${FlashHubCopy.ANN_PINNED}: Tp", b.newsLine)
        assertEquals("a", b.latest?.id, "latest is never the door's headline")
        assertEquals(2, b.unread)
        val plain = FlashHubFrontMath.badge(state, listOf(ann("a")), emptyList(), emptyList(), null, null)
        assertEquals("Ta", plain.newsLine)
        assertNull(plain.latest, "one item lives in the door alone")
        assertEquals(FlashHubCopy.BADGE_NEWS_EMPTY, FlashHubFrontMath.badge(state, emptyList(), emptyList(), emptyList(), null, null).newsLine)
    }

    @Test fun thePeopleDoorCountsColleaguesWithoutMeAndOnlyReachableOnes() {
        val state = HubUiState(enrolled = true, myDeviceId = "me", myDepartmentId = "eng", peopleCount = 42)
        val people = listOf(
            person("me", self = true),
            person("a").copy(reachability = HubReachability.LAN),
            person("b").copy(reachability = HubReachability.HUB),
            person("c").copy(reachability = HubReachability.OFFLINE),
            person("h", role = HubPersonRole.HEAD),
        )
        val b = FlashHubFrontMath.badge(state, emptyList(), people, emptyList(), null, "Engineering")
        assertEquals("41 colleagues · 2 reachable now", b.peopleLine)
        assertEquals("h", b.faces.first().deviceId, "heads lead the stack")
        assertTrue(b.faces.size <= FlashHubFrontMath.DOOR_FACES)
        assertEquals("1 colleague", FlashHubFrontMath.peopleLine(1, 0))
        assertEquals(FlashHubCopy.BADGE_PEOPLE_EMPTY, FlashHubFrontMath.peopleLine(0, 0))
    }

    @Test fun theGroupsDoorSaysJoinedAndJoinableOrWhyNot() {
        assertEquals("3 joined · 4 you can join", FlashHubFrontMath.groupsLine(3, 4, none = false, loadError = null))
        assertEquals("2 joined", FlashHubFrontMath.groupsLine(2, 0, none = false, loadError = null))
        assertEquals(FlashHubCopy.BADGE_GROUPS_PENDING, FlashHubFrontMath.groupsLine(0, 0, none = false, loadError = null))
        assertEquals(FlashHubCopy.BADGE_GROUPS_EMPTY, FlashHubFrontMath.groupsLine(0, 0, none = true, loadError = null))
        assertEquals("Could not load", FlashHubFrontMath.groupsLine(0, 0, none = true, loadError = "Could not load"))
        val groups = listOf(group("1", HubGroupMembership.JOINED), group("2", HubGroupMembership.NOT_JOINED), group("3", HubGroupMembership.PENDING))
        assertEquals("1 joined · 1 you can join", FlashHubFrontMath.badge(HubUiState(), emptyList(), emptyList(), groups, null, null).groupsLine)
    }

    @Test fun aFaceSpeaksItsNameRoleAndPresenceNotADot() {
        assertEquals("Name h, head of Engineering, Online", FlashHubFrontMath.faceAccessibility(person("h", role = HubPersonRole.HEAD, online = true)))
        val plain = FlashHubFrontMath.faceAccessibility(person("a"))
        assertEquals("Name a", plain)
        assertTrue(!plain.contains("Offline"), "withheld presence says nothing")
    }
}
