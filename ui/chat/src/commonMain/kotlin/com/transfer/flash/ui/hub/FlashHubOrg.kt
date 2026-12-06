package com.transfer.flash.ui.hub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.transfer.flash.core.messaging.model.HubAnnouncementUi
import com.transfer.flash.core.messaging.model.HubDepartmentUi
import com.transfer.flash.core.messaging.model.HubGroupMembership
import com.transfer.flash.core.messaging.model.HubGroupUi
import com.transfer.flash.core.messaging.model.HubPersonUi
import com.transfer.flash.ui.avatar.FlashAvatar
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.settings.FlashHubStatusMath
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.ui.theme.flashAnimateItem

/** The Departments list (Hub v4 screen 5): your department in its own card, then the others. */
internal fun LazyListScope.hubDepartmentItems(
    departments: List<HubDepartmentUi>,
    onOpen: (String) -> Unit,
) {
    if (departments.isEmpty()) {
        item(key = "dept-empty", contentType = "empty") {
            FlashHubEmptyState(icon = FlashIcons.Group, headline = FlashHubCopy.NO_DEPARTMENTS)
        }
        return
    }
    val (mine, others) = departments.partition { it.isMine }
    listOf(FlashHubCopy.DEPT_YOURS to mine, FlashHubCopy.DEPT_OTHERS to others).forEachIndexed { block, (title, list) ->
        if (list.isEmpty()) return@forEachIndexed
        // Without a department of your own there is only one card, and it needs no label.
        if (mine.isNotEmpty()) item(key = "dept-h-$block", contentType = "header") { FlashHubEyebrow(title, top = if (block == 0) 8.dp else 20.dp) }
        else item(key = "dept-top", contentType = "spacer") { Box(Modifier.size(8.dp)) }
        items(list.size, key = { "d:${list[it].id}" }, contentType = { "department" }) { i ->
            val d = list[i]
            FlashHubDepartmentRow(d, hubRowPos(i, list.size), onClick = { onOpen(d.id) }, modifier = flashAnimateItem(FlashTheme.motion))
        }
    }
}

/** One department: its coloured tile, the name, "people · groups · heads" and a chevron. */
@Composable
internal fun FlashHubDepartmentRow(d: HubDepartmentUi, pos: HubRowPos, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FlashHubNavRow(
        title = d.name,
        line = "${FlashHubMath.departmentSummary(d)} · ${FlashHubMath.headsLine(d)}",
        pos = pos,
        onClick = onClick,
        modifier = modifier,
        spoken = FlashHubMath.departmentAccessibility(d),
        leading = { FlashHubInitialsTile(d.name, d.id) },
    )
}

/** A department's own page (Hub v4 screen 6): header, then heads, members (five, then "See all"), groups and news. */
@Composable
internal fun FlashHubDepartmentContent(
    department: HubDepartmentUi,
    members: List<HubPersonUi>,
    groups: List<HubGroupUi>,
    news: List<HubAnnouncementUi>,
    nowMs: Long,
    onBack: (() -> Unit)?,
    onOpenPerson: (String) -> Unit,
    onMessage: (String) -> Unit,
    onOpenAnnouncement: (String) -> Unit,
    onSeeAllPeople: () -> Unit,
    onGroupAction: (HubGroupUi) -> Unit,
    joiningGroupId: String?,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp,
) {
    val colors = FlashTheme.colors
    val shownMembers = members.take(MEMBER_PREVIEW)
    Column(modifier = modifier.fillMaxWidth().padding(bottom = FlashSpacing.space16 + bottomInset)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) FlashHubIconButton(FlashIcons.Back, FlashHubCopy.DEPT_BACK, onBack)
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = HUB_LIST_MARGIN + 4.dp).padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            FlashHubInitialsTile(department.name, department.id, size = 56.dp)
            Column(Modifier.weight(1f)) {
                FlashText(
                    department.name,
                    modifier = Modifier.semantics { heading() },
                    style = FlashTheme.typography.headingLarge.copy(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
                    color = colors.textPrimary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                FlashText(
                    listOfNotNull(FlashHubMath.departmentSummary(department), FlashHubCopy.DEPT_YOURS.takeIf { department.isMine }).joinToString(" · "),
                    style = hubLineStyle(), color = colors.textSecondary,
                )
            }
        }

        FlashHubEyebrow(FlashHubCopy.DEPT_HEADS)
        if (department.headIds.isEmpty()) {
            FlashHubNoteRow(FlashHubCopy.DEPT_NO_HEADS)
        } else {
            department.headIds.forEachIndexed { i, id ->
                val name = department.headNames.getOrNull(i) ?: id.takeLast(4)
                FlashHubNavRow(
                    title = name,
                    pos = hubRowPos(i, department.headIds.size),
                    onClick = { onOpenPerson(id) },
                    chevron = false,
                    leading = { FlashAvatar(FlashHubMath.initials(name), size = 40.dp, seed = id) },
                    trailing = { FlashHubSmallButton(FlashHubCopy.PERSON_MESSAGE, { onMessage(id) }) },
                )
            }
        }

        FlashHubEyebrow(FlashHubCopy.DEPT_MEMBERS)
        if (members.isEmpty()) FlashHubNoteRow(FlashHubCopy.DEPT_NO_MEMBERS)
        val more = members.size > shownMembers.size
        shownMembers.forEachIndexed { i, p ->
            FlashHubPersonRow(p, showDepartment = false, onClick = { onOpenPerson(p.deviceId) },
                pos = hubRowPos(i, shownMembers.size + if (more) 1 else 0))
        }
        if (more) {
            FlashHubNavRow(
                title = FlashHubCopy.deptSeeAll(members.size),
                pos = HubRowPos.LAST,
                onClick = onSeeAllPeople,
                titleColor = colors.textLink,
                leading = {
                    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                        FlashIcon(FlashIcons.Group, contentDescription = null, tint = colors.textLink, size = 20.dp)
                    }
                },
            )
        }

        FlashHubEyebrow(FlashHubCopy.DEPT_GROUPS)
        if (groups.isEmpty()) FlashHubNoteRow(FlashHubCopy.DEPT_NO_GROUPS)
        groups.forEachIndexed { i, g -> FlashHubGroupRow(g, busy = joiningGroupId == g.groupId, onAction = { onGroupAction(g) }, pos = hubRowPos(i, groups.size)) }

        FlashHubEyebrow(FlashHubCopy.DEPT_NEWS)
        val shownNews = news.take(5)
        if (shownNews.isEmpty()) FlashHubNoteRow(FlashHubCopy.DEPT_NO_NEWS)
        shownNews.forEachIndexed { i, a ->
            FlashHubNewsRow(a, FlashHubMath.scopeLabel(a) { department.name }, nowMs, hubRowPos(i, shownNews.size),
                onOpen = { onOpenAnnouncement(a.id) }, onMenu = null)
        }
    }
}

private const val MEMBER_PREVIEW = 5

/**
 * The Groups list (Hub v4 screen 7): yours first, then the groups you can join by department, each a card. Administrators get
 * one "Review group join requests" row; the limitation of group messages is the small print.
 */
internal fun LazyListScope.hubGroupItems(
    groups: List<HubGroupUi>,
    loadError: String?,
    feedback: String?,
    joiningGroupId: String?,
    onAction: (HubGroupUi) -> Unit,
    onRetry: () -> Unit,
    onManage: (() -> Unit)? = null,
) {
    if (feedback != null) {
        item(key = "groups-feedback", contentType = "banner") {
            FlashHubNoteRow(feedback, Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
        }
    }
    if (groups.isEmpty()) {
        item(key = "groups-empty", contentType = "empty") {
            if (loadError != null) {
                FlashHubEmptyState(icon = FlashIcons.Grid, headline = FlashHubCopy.GROUPS_NOT_LOADED, body = loadError,
                    actionLabel = FlashHubCopy.RETRY, onAction = onRetry)
            } else {
                FlashHubEmptyState(icon = FlashIcons.Grid, headline = FlashHubCopy.NO_GROUPS, body = FlashHubCopy.NO_GROUPS_BODY)
            }
        }
        return
    }
    FlashHubMath.groupSections(groups).forEachIndexed { s, section ->
        item(key = "gs:${section.title}", contentType = "header") {
            FlashHubEyebrow(section.title, top = if (s == 0 && feedback == null) 8.dp else 20.dp)
        }
        items(section.groups.size, key = { "g:${section.groups[it].groupId}" }, contentType = { "group" }) { i ->
            val g = section.groups[i]
            FlashHubGroupRow(g, busy = joiningGroupId == g.groupId, onAction = { onAction(g) },
                modifier = flashAnimateItem(FlashTheme.motion), pos = hubRowPos(i, section.groups.size))
        }
    }
    if (onManage != null) {
        item(key = "groups-manage", contentType = "action") {
            val waiting = groups.sumOf { it.pendingRequests ?: 0 }
            FlashHubNavRow(
                title = FlashHubCopy.GROUPS_MANAGE,
                line = if (waiting > 0) FlashHubCopy.groupsRequestsWaiting(waiting) else null,
                pos = HubRowPos.SINGLE,
                onClick = onManage,
                modifier = Modifier.padding(top = 20.dp),
                leading = { FlashHubIconTile(FlashIcons.Group) },
            )
        }
    }
    item(key = "groups-limitation", contentType = "footer") { FlashHubFootnote(FlashHubStatusMath.GROUP_LIMITATION_TEXT) }
}

/** One organisation group: its tile, name and members, and one small button (Open, Join, Request or Waiting). */
@Composable
internal fun FlashHubGroupRow(
    g: HubGroupUi,
    busy: Boolean,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    pos: HubRowPos = HubRowPos.SINGLE,
    margin: Dp = HUB_LIST_MARGIN,
) {
    val colors = FlashTheme.colors
    val label = FlashHubMath.groupButtonLabel(g)
    val meta = FlashHubMath.groupMeta(g)
    val lines = if (androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.3f) Int.MAX_VALUE else 2
    Row(
        modifier = modifier.hubCardRow(pos, margin).heightIn(min = 64.dp)
            .semantics(mergeDescendants = false) { contentDescription = "${g.name}, $meta" }
            .padding(start = 16.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FlashHubInitialsTile(g.name, g.groupId)
        Column(Modifier.weight(1f)) {
            FlashText(g.name, style = hubTitleStyle(), color = colors.textPrimary, maxLines = lines, overflow = TextOverflow.Ellipsis)
            FlashText(meta, style = hubLineStyle(), color = colors.textSecondary, maxLines = lines, overflow = TextOverflow.Ellipsis)
        }
        FlashHubSmallButton(
            label = if (busy) FlashHubCopy.REFRESHING else label,
            onClick = onAction,
            enabled = FlashHubMath.groupButtonEnabled(g, busy),
            kind = if (g.membership == HubGroupMembership.NOT_JOINED) HubSmallButtonKind.PRIMARY else HubSmallButtonKind.QUIET,
        )
    }
}
