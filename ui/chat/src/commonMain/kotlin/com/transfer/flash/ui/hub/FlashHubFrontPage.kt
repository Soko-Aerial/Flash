@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.ui.hub

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.transfer.flash.core.messaging.model.HubAnnouncementUi
import com.transfer.flash.core.messaging.model.HubPersonUi
import com.transfer.flash.ui.avatar.FlashAvatar
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.icons.FlashIconSpec
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme

/** What the Hub v4 "Badge" home shows, computed once per data change by the screen (`docs/ui/hub-v4-badge.md`). */
internal data class FlashHubFrontContent(
    val badge: FlashHubBadge,
    /** Seed of this device's avatar on the card (its device id), so it matches the People list. */
    val selfSeed: String,
    val line: FlashHubLineState,
    val status: FlashHubLineStatus,
    val attention: FlashHubStrip?,
    val info: String?,
    val newsUnsupported: Boolean,
)

/** Callbacks of the home; every one is an existing action or selection change. */
internal class FlashHubFrontCallbacks(
    val onStatus: () -> Unit,
    val onRefresh: () -> Unit,
    val onWhy: () -> Unit,
    val onOpenAnnouncement: (String) -> Unit,
    val onNews: () -> Unit,
    val onPeople: () -> Unit,
    val onGroups: () -> Unit,
)

/**
 * The Hub v4 home as `LazyColumn` items (`docs/ui/hub-v4-badge.md`, design D "Badge"): the membership card, the three doors
 * (News, People, Groups) and the one latest item. Nothing else lives here; every list is one tap away behind a door.
 */
internal fun LazyListScope.hubFrontItems(
    orgName: String,
    content: FlashHubFrontContent,
    mode: FlashHubMode,
    refreshing: Boolean,
    nowMs: Long,
    departmentName: (String) -> String?,
    margin: Dp,
    callbacks: FlashHubFrontCallbacks,
    notices: (@Composable () -> Unit)? = null,
) {
    item(key = "badge", contentType = "badge") {
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = margin).padding(top = BADGE_TOP)) {
            FlashHubBadgeCard(orgName, content, refreshing, callbacks)
            content.attention?.let { FlashHubAttentionNote(it, callbacks.onWhy) }
            content.info?.let { FlashHubInfoNote(it) }
        }
    }
    if (notices != null) item(key = "notices", contentType = "notices") { Column(Modifier.fillMaxWidth().padding(top = FlashSpacing.space8)) { notices() } }
    when (mode) {
        FlashHubMode.LOADING -> {
            item(key = "loading", contentType = "loading") { FlashHubLoading() }
            return
        }
        FlashHubMode.NEVER_SYNCED_OFFLINE -> {
            item(key = "never", contentType = "empty") {
                FlashHubEmptyState(
                    icon = FlashIcons.Hub,
                    headline = FlashHubCopy.NEVER_SYNCED_TITLE,
                    body = FlashHubCopy.NEVER_SYNCED_BODY,
                    actionLabel = FlashHubCopy.RETRY,
                    onAction = callbacks.onRefresh,
                    actionBusy = refreshing,
                )
            }
            return
        }
        else -> Unit
    }
    item(key = "doors", contentType = "doors") {
        FlashHubDoors(content, callbacks, Modifier.padding(horizontal = margin).padding(top = SECTION_GAP).hubStagger(0, "hub-badge"))
    }
    val latest = content.badge.latest
    if (!content.newsUnsupported && latest != null) {
        item(key = "latest-${latest.id}", contentType = "latest") {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = margin).padding(top = SECTION_GAP).hubStagger(1, "hub-badge"),
                verticalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
            ) {
                FlashText(
                    FlashHubCopy.BADGE_LATEST.uppercase(),
                    modifier = Modifier.padding(horizontal = FlashSpacing.space4).semantics { heading() },
                    style = FlashTheme.typography.eyebrow,
                    color = FlashTheme.colors.textTertiary,
                )
                FlashHubLatestCard(latest, FlashHubMath.scopeLabel(latest, departmentName), nowMs) { callbacks.onOpenAnnouncement(latest.id) }
            }
        }
    }
}

/**
 * The membership card: "MEMBER OF", the organisation, this device with its role, and the connection in words. The status row
 * opens Hub status; when the connection needs a retry the row ends in "Retry" instead of "Details".
 */
@Composable
internal fun FlashHubBadgeCard(orgName: String, content: FlashHubFrontContent, refreshing: Boolean, callbacks: FlashHubFrontCallbacks) {
    val colors = FlashTheme.colors
    val type = FlashTheme.typography
    val dark = colors.backgroundApp.luminance() < 0.5f
    val card = if (dark) lerp(colors.accentFill, colors.backgroundApp, DARK_CARD_MIX) else colors.accentFill
    val onCard = if (dark) colors.textPrimary else colors.onAccentFill
    val onCard2 = onCard.copy(alpha = ON_CARD_SECONDARY)
    val badge = content.badge
    Column(
        Modifier.fillMaxWidth()
            .clip(CARD_SHAPE)
            .background(card)
            .then(if (hubDecorAllowed()) Modifier.hubBadgeCurves(onCard) else Modifier)
            // The status row's 44dp touch height sits inside the card's 20dp bottom padding (design: 12dp above the words,
            // 20dp below them), so the bottom padding here is what is left over.
            .padding(start = CARD_PAD, end = CARD_PAD, top = CARD_PAD, bottom = CARD_PAD - (STATUS_MIN - STATUS_TOP - CAPTION_LINE)),
    ) {
        FlashText(FlashHubCopy.BADGE_MEMBER_OF.uppercase(), style = type.eyebrow, color = onCard2, maxLines = 1)
        FlashText(
            orgName.ifBlank { FlashHubCopy.TAB_LABEL },
            modifier = Modifier.padding(top = 6.dp).semantics { heading() },
            style = orgStyle(type.masthead),
            color = onCard,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            Modifier.padding(top = CARD_GAP).semantics(mergeDescendants = true) { },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FlashAvatar(FlashHubMath.initials(badge.selfName), size = 44.dp, seed = content.selfSeed.ifEmpty { badge.selfName })
            Column(Modifier.weight(1f)) {
                FlashText(badge.selfName, style = type.bodyEmphasis, color = onCard, maxLines = 1, overflow = TextOverflow.Ellipsis)
                FlashText(badge.roleLine, style = caption(type.captionDefault), color = onCard2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(Modifier.padding(top = CARD_GAP).fillMaxWidth().height(1.dp).background(onCard.copy(alpha = DIVIDER_ALPHA)))
        FlashHubBadgeStatus(content, refreshing, onCard, onCard2, callbacks)
    }
}

@Composable
private fun FlashHubBadgeStatus(content: FlashHubFrontContent, refreshing: Boolean, onCard: Color, onCard2: Color, callbacks: FlashHubFrontCallbacks) {
    val type = FlashTheme.typography
    val status = content.status
    val retry = status.trailing == FlashHubLineTrailing.RETRY
    val words = buildAnnotatedString {
        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(status.word) }
        status.detail?.let { append(" · "); append(it) }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Row(
            Modifier.weight(1f).heightIn(min = STATUS_MIN)
                .hubInkClickable(onClick = callbacks.onStatus)
                .semantics(mergeDescendants = true) { contentDescription = "${status.text}. ${FlashHubCopy.STATUS_OPEN}" }
                .padding(top = STATUS_TOP),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
        ) {
            // The dot centres on the first line of words at any text size (the line height is in sp).
            val firstLine = with(LocalDensity.current) { CAPTION_LINE_SP.toDp() }
            Box(Modifier.height(firstLine), contentAlignment = Alignment.Center) { FlashHubBadgeDot(content.line, onCard) }
            FlashText(words, modifier = Modifier.weight(1f), style = caption(type.captionDefault), color = onCard, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!retry) FlashText(FlashHubCopy.BADGE_DETAILS, style = caption(type.captionDefault), color = onCard2, maxLines = 1)
        }
        if (retry) {
            Box(
                Modifier.heightIn(min = STATUS_MIN)
                    .hubInkClickable(enabled = !refreshing, onClick = callbacks.onRefresh)
                    .semantics(mergeDescendants = true) { contentDescription = FlashHubCopy.RETRY }
                    .padding(start = FlashSpacing.space12, top = STATUS_TOP),
                contentAlignment = Alignment.TopEnd,
            ) {
                FlashText(FlashHubCopy.RETRY, style = caption(type.captionDefault).copy(fontWeight = FontWeight.SemiBold), color = onCard, maxLines = 1)
            }
        }
    }
}

/** 8dp dot before the status words. Decoration: the words carry the state. */
@Composable
private fun FlashHubBadgeDot(line: FlashHubLineState, onCard: Color) {
    val (fill, ring) = when (line) {
        FlashHubLineState.CONNECTED, FlashHubLineState.UPDATING -> DOT_CONNECTED to null
        FlashHubLineState.ATTENTION -> DOT_ATTENTION to null
        FlashHubLineState.OFFLINE, FlashHubLineState.REMOVED -> onCard.copy(alpha = 0.55f) to null
        FlashHubLineState.NEVER -> null to onCard.copy(alpha = 0.78f)
    }
    Box(
        Modifier.size(8.dp).clearAndSetSemantics { }.clip(CircleShape)
            .then(if (fill != null) Modifier.background(fill) else Modifier)
            .then(if (ring != null) Modifier.border(1.5.dp, ring, CircleShape) else Modifier),
    )
}

/** The three doors in one surface: News (count pill + headline), People (count + three faces) and Groups. */
@Composable
internal fun FlashHubDoors(content: FlashHubFrontContent, callbacks: FlashHubFrontCallbacks, modifier: Modifier = Modifier) {
    val colors = FlashTheme.colors
    val badge = content.badge
    Column(modifier.fillMaxWidth().clip(HubShapes.card).background(colors.backgroundSurface)) {
        if (!content.newsUnsupported) {
            FlashHubDoor(
                icon = FlashIcons.Announcement,
                title = FlashHubCopy.SEGMENT_NEWS,
                line = badge.newsLine,
                spoken = listOfNotNull(
                    FlashHubCopy.SEGMENT_NEWS,
                    badge.unread.takeIf { it > 0 }?.let(FlashHubCopy::badgeUnreadSpoken),
                    badge.newsLine,
                ).joinToString(", "),
                onClick = callbacks.onNews,
                divider = true,
                pill = badge.unread,
            )
        }
        FlashHubDoor(
            icon = FlashIcons.Group,
            title = FlashHubCopy.SEGMENT_PEOPLE,
            line = badge.peopleLine,
            spoken = "${FlashHubCopy.SEGMENT_PEOPLE}, ${badge.peopleLine}",
            onClick = callbacks.onPeople,
            divider = true,
            faces = badge.faces,
        )
        FlashHubDoor(
            icon = FlashIcons.Grid,
            title = FlashHubCopy.SEGMENT_GROUPS,
            line = badge.groupsLine,
            spoken = "${FlashHubCopy.SEGMENT_GROUPS}, ${badge.groupsLine}",
            onClick = callbacks.onGroups,
            divider = false,
        )
    }
}

@Composable
private fun FlashHubDoor(
    icon: FlashIconSpec,
    title: String,
    line: String,
    spoken: String,
    onClick: () -> Unit,
    divider: Boolean,
    pill: Int = 0,
    faces: List<HubPersonUi> = emptyList(),
) {
    val colors = FlashTheme.colors
    val type = FlashTheme.typography
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth()
                .hubInkClickable(onClick = onClick)
                .semantics(mergeDescendants = true) { contentDescription = spoken }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                Modifier.size(40.dp).clip(HubShapes.control).background(hubWash()),
                contentAlignment = Alignment.Center,
            ) {
                FlashIcon(icon, contentDescription = null, tint = colors.textLink, size = 20.dp)
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8)) {
                    FlashText(title, modifier = Modifier.weight(1f), style = type.bodyEmphasis, color = colors.textPrimary, maxLines = 1)
                    if (pill > 0) FlashHubCountPill(pill)
                }
                FlashText(line, style = caption(type.captionDefault), color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (faces.isNotEmpty()) FlashHubFaceStack(faces)
        }
        if (divider) Box(Modifier.fillMaxWidth().height(1.dp).background(colors.borderSubtle))
    }
}

/** The unread count on the News door: 22dp tall, accent fill. Decoration: the door's label speaks the count. */
@Composable
private fun FlashHubCountPill(count: Int) {
    val colors = FlashTheme.colors
    Box(
        Modifier.heightIn(min = 22.dp).widthIn(min = 34.dp).clip(RoundedCornerShape(11.dp)).background(colors.accentFill)
            .clearAndSetSemantics { }.padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        FlashText(
            if (count > 99) "99+" else count.toString(),
            style = FlashTheme.typography.metadataEmphasis.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
            color = colors.onAccentFill,
            maxLines = 1,
        )
    }
}

/** Up to three 28dp faces, each in a 2dp surface ring, overlapping by 8dp. Decoration only. */
@Composable
private fun FlashHubFaceStack(faces: List<HubPersonUi>) {
    val ring = FlashTheme.colors.backgroundSurface
    val step = FACE_OUTER - FACE_OVERLAP
    Box(Modifier.width(FACE_OUTER + step * (faces.size - 1)).height(FACE_OUTER).clearAndSetSemantics { }) {
        faces.forEachIndexed { i, p ->
            Box(
                Modifier.padding(start = step * i).size(FACE_OUTER).clip(CircleShape).background(ring),
                contentAlignment = Alignment.Center,
            ) {
                FlashAvatar(FlashHubMath.initials(p.displayName), size = FACE, seed = p.deviceId)
            }
        }
    }
}

/** The one item under LATEST: author face, headline, "author · scope · age". */
@Composable
internal fun FlashHubLatestCard(a: HubAnnouncementUi, scope: String, nowMs: Long, onOpen: () -> Unit) {
    val colors = FlashTheme.colors
    val type = FlashTheme.typography
    val age = FlashHubMath.relativeTime(a.createdAtMs, nowMs)
    val meta = "${a.authorName} · $scope · $age"
    Row(
        Modifier.fillMaxWidth().clip(HubShapes.card).background(colors.backgroundSurface)
            .hubInkClickable(onClick = onOpen)
            .semantics(mergeDescendants = true) {
                contentDescription = listOfNotNull(a.title, meta, if (!a.isRead) FlashHubCopy.ANN_UNREAD else null).joinToString(", ")
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FlashAvatar(FlashHubMath.initials(a.authorName), size = 36.dp, seed = a.authorName)
        Column(Modifier.weight(1f)) {
            FlashText(a.title, style = type.bodyEmphasis.copy(fontSize = 15.sp, lineHeight = 21.sp), color = colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            FlashText(meta, style = caption(type.captionDefault), color = colors.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The accent wash behind a door's icon: 10% of the accent on light, 12% on dark. */
@Composable
internal fun hubWash(): Color {
    val colors = FlashTheme.colors
    val dark = colors.backgroundApp.luminance() < 0.5f
    return colors.accentPrimary.copy(alpha = if (dark) 0.12f else 0.10f)
}

/**
 * Two thin curves across the top-right of the membership card at 22% (design D). The paths are the mock's SVG (358 x 200,
 * placed 40dp past the end edge and 20dp above the top) in dp; mirrored in right-to-left layouts. One cached path, drawn once.
 */
@Composable
private fun Modifier.hubBadgeCurves(onCard: Color): Modifier {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    return drawWithCache {
        val u = 1.dp.toPx()
        val left = size.width - (CURVE_W - CURVE_PAST_END) * u
        val top = -CURVE_ABOVE * u
        fun x(v: Float): Float = (left + v * u).let { if (rtl) size.width - it else it }
        fun y(v: Float): Float = top + v * u
        val path = Path().apply {
            moveTo(x(40f), y(190f)); cubicTo(x(120f), y(40f), x(220f), y(160f), x(360f), y(20f))
            moveTo(x(90f), y(200f)); cubicTo(x(170f), y(70f), x(250f), y(180f), x(380f), y(60f))
        }
        val stroke = Stroke(width = 1.5f * u)
        val tint = onCard.copy(alpha = 0.22f)
        onDrawBehind { drawPath(path, tint, style = stroke) }
    }
}

private fun orgStyle(masthead: TextStyle): TextStyle =
    masthead.copy(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp)

/** The design's 13/18 secondary line (between the 14sp caption and the 12sp metadata of the scale). */
private fun caption(base: TextStyle): TextStyle = base.copy(fontSize = 13.sp, lineHeight = 18.sp)

private val CARD_SHAPE = RoundedCornerShape(20.dp)
private val CARD_PAD = 20.dp
private val CARD_GAP = 16.dp
private val BADGE_TOP = 20.dp
private val SECTION_GAP = 20.dp
private val STATUS_MIN = 44.dp
private val STATUS_TOP = 12.dp
private val CAPTION_LINE = 18.dp
private val CAPTION_LINE_SP = 18.sp
private val FACE = 28.dp
private val FACE_OUTER = 32.dp
private val FACE_OVERLAP = 8.dp
private const val ON_CARD_SECONDARY = 0.78f
private const val DIVIDER_ALPHA = 0.22f
private const val DARK_CARD_MIX = 0.5f
private const val CURVE_W = 358f
private const val CURVE_PAST_END = 40f
private const val CURVE_ABOVE = 20f
private val DOT_CONNECTED = Color(0xFF7CF0A8)
private val DOT_ATTENTION = Color(0xFFFFB84D)

/**
 * The top bar of a list pushed from the home: back, the list's title, search, and one optional text action (People offers
 * "Departments"). 56dp, on the page background.
 */
@Composable
internal fun FlashHubListBar(
    title: String,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: () -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = FlashSpacing.space4),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlashHubIconButton(FlashIcons.Back, FlashHubCopy.FRONT_BACK, onBack)
        FlashText(
            title,
            modifier = Modifier.weight(1f).padding(horizontal = FlashSpacing.space4).semantics { heading() },
            style = FlashTheme.typography.headingMedium,
            color = FlashTheme.colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        // At large text the words would squeeze the title to one letter, so the action becomes an icon with the same label.
        if (action != null) {
            if (LocalDensity.current.fontScale >= 1.3f) FlashHubIconButton(FlashIcons.Hub, action, onAction)
            else FlashHubTextAction(action, onAction)
        }
        FlashHubIconButton(FlashIcons.Search, FlashHubCopy.SEARCH, onSearch)
    }
}
