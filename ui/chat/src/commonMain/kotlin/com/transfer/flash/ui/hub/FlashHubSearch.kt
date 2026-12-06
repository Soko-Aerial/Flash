package com.transfer.flash.ui.hub

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.transfer.flash.core.messaging.model.HubAnnouncementUi
import com.transfer.flash.core.messaging.model.HubDepartmentUi
import com.transfer.flash.core.messaging.model.HubGroupUi
import com.transfer.flash.core.messaging.model.HubPersonUi
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.theme.FlashTheme

/**
 * Results of the search (Hub v4 screen 9): people, departments, news and groups, each a labelled card in the same rows as the
 * lists, with "See all people" closing the people card when there are more.
 */
internal fun LazyListScope.hubSearchItems(
    query: String,
    people: List<HubPersonUi>,
    departments: List<HubDepartmentUi>,
    news: List<HubAnnouncementUi>,
    groups: List<HubGroupUi>,
    nowMs: Long,
    deptName: (String) -> String?,
    onOpenPerson: (String) -> Unit,
    onOpenDepartment: (String) -> Unit,
    onOpenNews: (String) -> Unit,
    onSeeAllPeople: () -> Unit,
    onGroup: (HubGroupUi) -> Unit,
    joiningGroupId: String?,
    searchLoading: Boolean = false,
) {
    if (people.isEmpty() && departments.isEmpty() && news.isEmpty() && groups.isEmpty()) {
        item(key = "search-empty", contentType = "empty") {
            FlashHubEmptyState(icon = FlashIcons.Search, headline = if (searchLoading) FlashHubCopy.SEARCHING else FlashHubCopy.searchNothing(query))
        }
        return
    }
    var block = 0
    fun top(): androidx.compose.ui.unit.Dp = if (block++ == 0) 8.dp else 20.dp
    if (people.isNotEmpty()) {
        val t = top()
        item(key = "search-h-people", contentType = "header") { FlashHubEyebrow(FlashHubCopy.SEARCH_PEOPLE_TITLE, top = t) }
        val shown = people.take(FlashHubMath.SEARCH_PEOPLE_PREVIEW)
        val more = people.size > shown.size
        val rows = shown.size + if (more) 1 else 0
        items(shown.size, key = { "sp:${shown[it].deviceId}" }, contentType = { "person" }) { i ->
            val p = shown[i]
            FlashHubPersonRow(p, showDepartment = true, onClick = { onOpenPerson(p.deviceId) }, pos = hubRowPos(i, rows))
        }
        if (more) {
            item(key = "search-see-all", contentType = "action") {
                FlashHubNavRow(
                    title = FlashHubCopy.SEARCH_SEE_ALL_PEOPLE,
                    pos = HubRowPos.LAST,
                    onClick = onSeeAllPeople,
                    titleColor = FlashTheme.colors.textLink,
                    leading = {
                        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                            FlashIcon(FlashIcons.Group, contentDescription = null, tint = FlashTheme.colors.textLink, size = 20.dp)
                        }
                    },
                )
            }
        }
    }
    if (departments.isNotEmpty()) {
        val t = top()
        item(key = "search-h-departments", contentType = "header") { FlashHubEyebrow(FlashHubCopy.SEARCH_DEPARTMENTS_TITLE, top = t) }
        items(departments.size, key = { "sd:${departments[it].id}" }, contentType = { "department" }) { i ->
            val d = departments[i]
            FlashHubDepartmentRow(d, hubRowPos(i, departments.size), onClick = { onOpenDepartment(d.id) })
        }
    }
    if (news.isNotEmpty()) {
        val t = top()
        item(key = "search-h-news", contentType = "header") { FlashHubEyebrow(FlashHubCopy.SEARCH_NEWS_TITLE, top = t) }
        items(news.size, key = { "sn:${news[it].id}" }, contentType = { "news" }) { i ->
            val a = news[i]
            FlashHubNewsRow(a, FlashHubMath.scopeLabel(a, deptName), nowMs, hubRowPos(i, news.size), onOpen = { onOpenNews(a.id) }, onMenu = null)
        }
    }
    if (groups.isNotEmpty()) {
        val t = top()
        item(key = "search-h-groups", contentType = "header") { FlashHubEyebrow(FlashHubCopy.SEARCH_GROUPS_TITLE, top = t) }
        items(groups.size, key = { "sg:${groups[it].groupId}" }, contentType = { "group" }) { i ->
            val g = groups[i]
            FlashHubGroupRow(g, busy = joiningGroupId == g.groupId, onAction = { onGroup(g) }, pos = hubRowPos(i, groups.size))
        }
    }
}
