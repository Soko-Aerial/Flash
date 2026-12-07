@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.transfer.flash.ui.hub

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected as semanticsSelected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.transfer.flash.core.messaging.model.HubDepartmentUi
import com.transfer.flash.core.messaging.model.HubPersonUi
import com.transfer.flash.core.messaging.model.HubReachability
import com.transfer.flash.ui.avatar.FlashAvatar
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.ui.theme.flashAnimateItem

/**
 * The People list (Hub v4 screen 3): filter pills, then A–Z where each letter is a sticky accent label over one card of
 * colleagues. Items are built off the main thread by the screen.
 */
internal fun LazyListScope.hubPeopleItems(
    items: List<FlashHubPeopleItem>,
    filter: FlashHubPeopleFilter,
    onFilter: (FlashHubPeopleFilter) -> Unit,
    departments: List<HubDepartmentUi>,
    myDepartmentId: String?,
    query: String,
    onOpenPerson: (String) -> Unit,
) {
    item(key = "people-filters", contentType = "filters") {
        FlashHubPeopleFilterRow(filter, onFilter, departments, myDepartmentId)
    }
    if (items.isEmpty()) {
        item(key = "people-empty", contentType = "empty") {
            FlashHubEmptyState(icon = FlashIcons.Group, headline = FlashHubMath.peopleEmptyText(query, filter))
        }
        return
    }
    items.forEachIndexed { i, entry ->
        when (entry) {
            is FlashHubPeopleItem.Header -> stickyHeader(key = entry.key, contentType = "header") { FlashHubLetterHeader(entry.letter) }
            is FlashHubPeopleItem.Person -> {
                val first = i == 0 || items[i - 1] is FlashHubPeopleItem.Header
                val last = i == items.lastIndex || items[i + 1] is FlashHubPeopleItem.Header
                item(key = entry.key, contentType = "person") {
                    FlashHubPersonRow(
                        entry.person, entry.showDepartment, onClick = { onOpenPerson(entry.person.deviceId) },
                        modifier = flashAnimateItem(FlashTheme.motion), pos = hubRowPos(first, last),
                    )
                }
            }
        }
    }
}

/** A letter of the A–Z: the accent eyebrow on the page colour, so it stays readable while it sticks. */
@Composable
internal fun FlashHubLetterHeader(letter: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().background(FlashTheme.colors.backgroundApp)) {
        FlashHubEyebrow(letter, color = FlashTheme.colors.textLink, top = 16.dp)
    }
}

@Composable
internal fun FlashHubPeopleFilterRow(
    filter: FlashHubPeopleFilter,
    onFilter: (FlashHubPeopleFilter) -> Unit,
    departments: List<HubDepartmentUi>,
    myDepartmentId: String?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = HUB_LIST_MARGIN),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FlashHubFilterChip(FlashHubCopy.PEOPLE_FILTER_ALL, filter == FlashHubPeopleFilter.All) { onFilter(FlashHubPeopleFilter.All) }
        if (myDepartmentId != null) {
            FlashHubFilterChip(FlashHubCopy.PEOPLE_FILTER_MINE, filter == FlashHubPeopleFilter.Mine) { onFilter(FlashHubPeopleFilter.Mine) }
        }
        departments.filter { it.id != myDepartmentId }.forEach { d ->
            val selected = filter is FlashHubPeopleFilter.Department && filter.id == d.id
            FlashHubFilterChip(d.name, selected) { onFilter(FlashHubPeopleFilter.Department(d.id)) }
        }
    }
}

/** A filter pill: 32dp, corners 8dp, filled with the accent when selected; the touch target is the full 44dp. */
@Composable
internal fun FlashHubFilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = FlashTheme.colors
    val motion = FlashTheme.motion
    val bg by animateColorAsState(if (selected) colors.accentFill else colors.backgroundSurface, motion.tweenFastSpec(), label = "hubPillBg")
    val edge by animateColorAsState(if (selected) colors.accentFill else colors.borderSubtle, motion.tweenFastSpec(), label = "hubPillEdge")
    Box(
        modifier = Modifier
            .heightIn(min = FlashDimensions.minTouchTarget)
            .hubClickable(role = Role.RadioButton, onClick = onClick)
            .semantics { semanticsSelected = selected },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.heightIn(min = 32.dp).clip(PILL).background(bg).border(FlashDimensions.borderHairline, edge, PILL)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            FlashText(
                label,
                style = FlashTheme.typography.captionDefault.copy(
                    fontSize = 13.sp, lineHeight = 18.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                ),
                color = if (selected) colors.onAccentFill else colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val PILL = RoundedCornerShape(8.dp)

/**
 * One colleague as a card row: a 40dp face with the presence dot (only when known), the name and department, a role badge
 * and a quiet "Paired". At large text the badges move under the name. The spoken sentence has everything.
 */
@Composable
internal fun FlashHubPersonRow(
    person: HubPersonUi,
    showDepartment: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    pos: HubRowPos = HubRowPos.SINGLE,
    margin: Dp = HUB_LIST_MARGIN,
) {
    val colors = FlashTheme.colors
    val largeText = LocalDensity.current.fontScale >= 1.3f
    val spoken = FlashHubMath.personAccessibility(person, includeDepartment = showDepartment)
    val role = FlashHubMath.roleBadge(person.role)
    val paired = person.paired && !person.isSelf
    Row(
        modifier = modifier
            .hubCardRow(pos, margin)
            .heightIn(min = 64.dp)
            .hubInkClickable(onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = spoken }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box {
            FlashAvatar(FlashHubMath.initials(person.displayName), size = 40.dp, seed = person.deviceId)
            FlashHubFaceDot(person.online, colors.backgroundSurface, Modifier.align(Alignment.BottomEnd).padding(start = 0.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            FlashText(
                text = if (person.isSelf) "${person.displayName} · ${FlashHubCopy.PEOPLE_YOU}" else person.displayName,
                style = hubTitleStyle(),
                color = colors.textPrimary,
                maxLines = if (largeText) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (showDepartment && person.departmentName.isNotBlank()) {
                FlashText(person.departmentName, style = hubLineStyle(), color = colors.textSecondary,
                    maxLines = if (largeText) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis)
            }
            if (largeText) {
                val badges = listOfNotNull(role, FlashHubCopy.PEOPLE_PAIRED.takeIf { paired })
                if (badges.isNotEmpty()) FlashText(badges.joinToString(" · "), style = hubLineStyle(), color = colors.textSecondary)
            }
        }
        if (!largeText) {
            role?.let { FlashHubBadgeLabel(it) }
            if (paired) FlashText(FlashHubCopy.PEOPLE_PAIRED, style = FlashTheme.typography.metadataDefault, color = colors.textTertiary, maxLines = 1)
        }
    }
}

/** What the person sheet / detail pane needs from the screen. */
internal data class FlashHubPersonPaneState(
    val busy: Boolean = false,
    val note: String? = null,
    val callAllowed: Boolean = false,
    val pairAvailable: Boolean = false,
)

/**
 * A colleague (Hub v4 screen 4), in the bottom sheet (compact) or the detail pane (wide, with [onClose]): the face, name and
 * department centred; reachability and the ID in one card; Message first, Call beside it; pairing notes small at the end.
 * Never shows keys.
 */
@Composable
internal fun FlashHubPersonContent(
    person: HubPersonUi,
    pane: FlashHubPersonPaneState,
    onMessage: () -> Unit,
    onCall: () -> Unit,
    onPair: () -> Unit,
    onClose: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = FlashTheme.colors
    val type = FlashTheme.typography
    val sheet = FlashHubMath.personSheet(person, pane.callAllowed, pane.pairAvailable)
    val inSheet = onClose == null
    val surround = if (inSheet) colors.sheetSurface else colors.backgroundApp
    val cardColor = if (inSheet) colors.backgroundSurfaceSubtle else colors.backgroundSurface
    val (reachIcon, reachTone) = when (person.reachability) {
        HubReachability.LAN -> FlashIcons.Wifi to HubTone.SUCCESS
        HubReachability.HUB -> FlashIcons.Relay to HubTone.ACCENT
        HubReachability.OFFLINE -> FlashIcons.Clock to HubTone.NEUTRAL
        HubReachability.UNKNOWN -> FlashIcons.Connection to HubTone.NEUTRAL
    }
    val reachTint = reachTone.color()
    Column(
        modifier = modifier.fillMaxWidth().padding(bottom = 24.dp),
    ) {
        if (onClose != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.End) {
                FlashHubIconButton(FlashIcons.Close, FlashHubCopy.PERSON_CLOSE, onClose)
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = HUB_LIST_MARGIN).padding(top = 8.dp).hubStagger(0, person.deviceId),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box {
                FlashAvatar(FlashHubMath.initials(person.displayName), size = 72.dp, seed = person.deviceId)
                FlashHubFaceDot(person.online, surround, Modifier.align(Alignment.BottomEnd), size = 14.dp)
            }
            FlashText(
                sheet.title,
                modifier = Modifier.padding(top = 8.dp).semantics { heading() },
                style = type.headingMedium.copy(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold),
                color = colors.textPrimary,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            FlashText(sheet.departmentLine, style = type.bodyDefault, color = colors.textSecondary, textAlign = TextAlign.Center,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (sheet.roleBadge != null || sheet.pairedBadge) {
                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    sheet.roleBadge?.let { FlashHubBadgeLabel(it) }
                    if (sheet.pairedBadge) FlashHubBadgeLabel(FlashHubCopy.PEOPLE_PAIRED, quiet = true, icon = FlashIcons.Check)
                }
            }
        }
        Column(Modifier.padding(top = 16.dp).hubStagger(1, person.deviceId)) {
            HubInfoRow(
                pos = HubRowPos.FIRST, cardColor = cardColor,
                leading = { FlashHubIconTile(reachIcon, size = 36.dp, tint = reachTint, wash = reachTint.copy(alpha = 0.12f)) },
                title = sheet.reachabilityLine,
                spoken = FlashHubCopy.reachabilityAccessibility(sheet.reachabilityLine),
            )
            HubInfoRow(
                pos = HubRowPos.LAST, cardColor = cardColor,
                leading = { FlashHubIconTile(FlashIcons.Verified, size = 36.dp) },
                title = sheet.idLine,
                line = FlashHubCopy.PERSON_VERIFIED.takeIf { person.orgVerified && !person.isSelf },
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = HUB_LIST_MARGIN).padding(top = 16.dp).hubStagger(2, person.deviceId),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FlashHubWideButton(
                label = if (pane.busy) FlashHubCopy.PERSON_MESSAGING else sheet.messageLabel,
                onClick = onMessage,
                enabled = sheet.messageEnabled && !pane.busy,
                icon = FlashIcons.Chat,
                modifier = Modifier.weight(1f),
            )
            if (sheet.showCall) FlashHubWideButton(FlashHubCopy.PERSON_CALL, onCall, icon = FlashIcons.Call, primary = false, modifier = Modifier.weight(1f))
        }
        if (sheet.showPair) {
            FlashHubWideButton(
                FlashHubCopy.PERSON_PAIR, onPair, icon = FlashIcons.Connection, primary = false,
                modifier = Modifier.fillMaxWidth().padding(horizontal = HUB_LIST_MARGIN).padding(top = 8.dp),
            )
        }
        AnimatedVisibility(visible = pane.note != null, enter = FlashTheme.motion.composerExpandEnter()) {
            pane.note?.let {
                FlashText(
                    it,
                    modifier = Modifier.padding(horizontal = HUB_LIST_MARGIN + 4.dp).padding(top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    style = type.bodyDefault,
                    color = colors.textError,
                )
            }
        }
        sheet.footer?.let { FlashHubFootnote(it) }
        sheet.honesty?.let { FlashHubFootnote(it) }
    }
}

/** A row of facts (not a button) inside the person card. */
@Composable
private fun HubInfoRow(
    pos: HubRowPos,
    cardColor: Color,
    leading: @Composable () -> Unit,
    title: String,
    line: String? = null,
    spoken: String? = null,
) {
    val colors = FlashTheme.colors
    Row(
        Modifier.hubCardRow(pos, HUB_LIST_MARGIN, cardColor)
            .heightIn(min = 56.dp)
            .semantics(mergeDescendants = true) { contentDescription = spoken ?: listOfNotNull(title, line).joinToString(", ") }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        leading()
        Column(Modifier.weight(1f)) {
            FlashText(title, style = hubTitleStyle(), color = colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (line != null) FlashText(line, style = hubLineStyle(), color = colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
