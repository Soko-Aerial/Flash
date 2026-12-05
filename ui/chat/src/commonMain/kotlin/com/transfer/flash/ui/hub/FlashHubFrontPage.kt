@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.ui.hub

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.transfer.flash.core.messaging.model.HubAnnouncementUi
import com.transfer.flash.core.messaging.model.HubGroupUi
import com.transfer.flash.core.messaging.model.HubPersonRole
import com.transfer.flash.core.messaging.model.HubPersonUi
import com.transfer.flash.core.messaging.model.HubPostingRights
import com.transfer.flash.ui.avatar.FlashAvatar
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme

/** What the front page shows, computed once per data change by the screen (no logic in the item lambdas). */
internal data class FlashHubFrontContent(
    val dateEyebrow: String,
    val roleLine: String?,
    val line: FlashHubLineState,
    val status: FlashHubLineStatus,
    val attention: FlashHubStrip?,
    val info: String?,
    val news: FlashHubFrontNews,
    val newsCount: Int,
    val newsUnsupported: Boolean,
    val faces: FlashHubFaces,
    val groups: FlashHubHomeGroups,
    val groupsLoadError: String?,
)

/** Callbacks of the front page; every one is an existing action or selection change. */
internal class FlashHubFrontCallbacks(
    val onStatus: () -> Unit,
    val onRefresh: () -> Unit,
    val onWhy: () -> Unit,
    val onSearch: () -> Unit,
    val onOpenAnnouncement: (String) -> Unit,
    val onAllNews: () -> Unit,
    val onCompose: () -> Unit,
    val onOpenPerson: (String) -> Unit,
    val onEveryone: () -> Unit,
    val onAllGroups: () -> Unit,
    val onGroup: (HubGroupUi) -> Unit,
    val onRetryGroups: () -> Unit,
)

/**
 * The Hub v3 front page as `LazyColumn` items with the design's stable keys (`docs/ui/hub-v3-redesign.md`, "Performance"):
 * masthead and Line, the lead and latest news, your department's faces, up to three groups and the honesty footer.
 */
internal fun LazyListScope.hubFrontItems(
    orgName: String,
    content: FlashHubFrontContent,
    mode: FlashHubMode,
    posting: HubPostingRights,
    refreshing: Boolean,
    nowMs: Long,
    departmentName: (String) -> String?,
    joiningGroupId: String?,
    margin: Dp,
    callbacks: FlashHubFrontCallbacks,
    notices: (@Composable () -> Unit)? = null,
) {
    item(key = "mast", contentType = "mast") {
        FlashHubMasthead(orgName, content, refreshing, firstLoad = mode == FlashHubMode.LOADING, margin = margin, callbacks = callbacks)
    }
    if (notices != null) item(key = "notices", contentType = "notices") { Column(Modifier.fillMaxWidth()) { notices() } }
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
    var section = 0
    if (!content.newsUnsupported) {
        val index = section++
        item(key = "news-head", contentType = "section") {
            FlashHubSectionHead(
                FlashHubCopy.SEGMENT_NEWS,
                FlashHubFrontMath.allLink(FlashHubCopy.FRONT_ALL_NEWS, content.newsCount),
                callbacks.onAllNews,
                margin,
                Modifier.hubStagger(index, "hub-front"),
            )
        }
        val lead = content.news.lead
        val latest = content.news.latest
        if (lead != null) item(key = "news-lead-${lead.id}", contentType = "lead") {
            FlashHubLeadStory(lead, FlashHubMath.scopeLabel(lead, departmentName), nowMs, { callbacks.onOpenAnnouncement(lead.id) }, margin)
        }
        if (latest != null) item(key = "news-${latest.id}", contentType = "latest") {
            FlashHubLatestRow(latest, FlashHubMath.scopeLabel(latest, departmentName), nowMs, { callbacks.onOpenAnnouncement(latest.id) }, margin)
        }
        val canPost = FlashHubMath.canPost(posting)
        if (lead == null) item(key = "news-none", contentType = "note") {
            FlashText(
                if (canPost) FlashHubCopy.ANN_EMPTY_POSTER else FlashHubCopy.ANN_EMPTY_MEMBER,
                modifier = Modifier.padding(horizontal = margin, vertical = FlashSpacing.space8),
                style = FlashTheme.typography.bodyDefault,
                color = FlashTheme.colors.textSecondary,
            )
        }
        if (canPost) item(key = "news-compose", contentType = "action") {
            FlashHubTextAction(FlashHubCopy.ANN_COMPOSE_TITLE, callbacks.onCompose, Modifier.padding(horizontal = margin - FlashSpacing.space12))
        }
    }
    val faces = content.faces
    if (faces.total > 0) {
        val index = section++
        item(key = "faces-head", contentType = "section") {
            FlashHubSectionHead(
                faces.title,
                FlashHubFrontMath.allLink(FlashHubCopy.FRONT_EVERYONE, null),
                callbacks.onEveryone,
                margin,
                Modifier.hubStagger(index, "hub-front"),
            )
        }
        item(key = "faces", contentType = "faces") { FlashHubFaces(faces, callbacks.onOpenPerson, callbacks.onEveryone, margin) }
    }
    val groups = content.groups
    if (groups.groups.isNotEmpty() || content.groupsLoadError != null) {
        val index = section++
        item(key = "groups-head", contentType = "section") {
            FlashHubSectionHead(
                groups.title,
                FlashHubFrontMath.allLink(FlashHubCopy.FRONT_ALL_GROUPS, groups.total),
                callbacks.onAllGroups,
                margin,
                Modifier.hubStagger(index, "hub-front"),
            )
        }
        if (groups.groups.isEmpty()) item(key = "groups-error", contentType = "note") {
            Row(Modifier.fillMaxWidth().padding(horizontal = margin), verticalAlignment = Alignment.CenterVertically) {
                FlashText(content.groupsLoadError.orEmpty(), Modifier.weight(1f), style = FlashTheme.typography.bodyDefault, color = FlashTheme.colors.textSecondary)
                FlashHubTextAction(FlashHubCopy.RETRY, callbacks.onRetryGroups)
            }
        }
        groups.groups.forEach { g ->
            item(key = "group-${g.groupId}", contentType = "group") {
                FlashHubGroupRow(g, busy = joiningGroupId == g.groupId, onAction = { callbacks.onGroup(g) }, modifier = Modifier.padding(horizontal = margin - FlashSpacing.space16))
            }
        }
    }
    item(key = "foot", contentType = "footer") {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = margin).padding(top = FlashSpacing.space24, bottom = FlashSpacing.space12),
            horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
        ) {
            FlashIcon(FlashIcons.Encryption, contentDescription = null, tint = FlashTheme.colors.textTertiary, size = 14.dp)
            FlashText(FlashHubCopy.ANN_HONESTY, style = FlashTheme.typography.metadataDefault, color = FlashTheme.colors.textTertiary)
        }
    }
}

/** Date eyebrow, organisation name, role line, the Line with its words, the attention note and the search field. */
@Composable
internal fun FlashHubMasthead(
    orgName: String,
    content: FlashHubFrontContent,
    refreshing: Boolean,
    firstLoad: Boolean,
    margin: Dp,
    callbacks: FlashHubFrontCallbacks,
) {
    val colors = FlashTheme.colors
    val type = FlashTheme.typography
    Column(
        Modifier.fillMaxWidth()
            .then(if (hubDecorAllowed()) Modifier.hubMastheadCurves(colors.accentPrimary) else Modifier)
            .statusBarsPadding()
            .padding(horizontal = margin)
            .padding(top = FlashSpacing.space24),
    ) {
        FlashText(content.dateEyebrow.uppercase(), style = type.eyebrow, color = colors.textTertiary, maxLines = 1)
        FlashText(
            orgName.ifBlank { FlashHubCopy.TAB_LABEL },
            modifier = Modifier.padding(top = FlashSpacing.space4).semantics { heading() },
            style = type.masthead,
            color = colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        content.roleLine?.let {
            FlashText(it, modifier = Modifier.padding(top = FlashSpacing.space2), style = type.captionDefault, color = colors.textSecondary)
        }
        FlashHubLine(content.line, Modifier.padding(top = 14.dp))
        FlashHubStatusRow(content.status, refreshing, callbacks.onStatus, callbacks.onRefresh, firstLoad = firstLoad)
        content.attention?.let { FlashHubAttentionNote(it, callbacks.onWhy) }
        content.info?.let { FlashHubInfoNote(it) }
        FlashHubSearchField(callbacks.onSearch, Modifier.padding(top = FlashSpacing.space16, bottom = FlashSpacing.space8))
    }
}

/** A field that opens the search; not a pill (design "Search field"). */
@Composable
internal fun FlashHubSearchField(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = FlashTheme.colors
    Row(
        modifier.fillMaxWidth().heightIn(min = 46.dp)
            .clip(HubShapes.control)
            .background(colors.backgroundSurface)
            .border(1.dp, colors.borderSubtle, HubShapes.control)
            .hubInkClickable(onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = FlashHubCopy.SEARCH_HINT }
            .padding(horizontal = FlashSpacing.space12),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
    ) {
        FlashIcon(FlashIcons.Search, contentDescription = null, tint = colors.textTertiary, size = 20.dp)
        FlashText(FlashHubCopy.SEARCH_HINT, Modifier.weight(1f), style = FlashTheme.typography.bodyDefault, color = colors.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A hairline, a small-caps eyebrow on the left and "All … · N →" on the right. */
@Composable
internal fun FlashHubSectionHead(title: String, link: String?, onLink: () -> Unit, margin: Dp, modifier: Modifier = Modifier) {
    val colors = FlashTheme.colors
    val arrow = if (LocalLayoutDirection.current == LayoutDirection.Rtl) "←" else "→"
    Column(modifier.fillMaxWidth().padding(horizontal = margin).padding(top = 20.dp)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.borderDefault))
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            FlashText(
                title.uppercase(),
                modifier = Modifier.weight(1f).semantics { heading() },
                style = FlashTheme.typography.eyebrow,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (link != null) {
                Box(
                    Modifier.heightIn(min = 44.dp).hubInkClickable(onClick = onLink)
                        .semantics(mergeDescendants = true) { contentDescription = link }
                        .padding(horizontal = FlashSpacing.space8),
                    contentAlignment = Alignment.Center,
                ) {
                    FlashText("$link $arrow", style = FlashTheme.typography.captionEmphasis.copy(fontFeatureSettings = "tnum"), color = colors.textLink)
                }
            }
        }
    }
}

/** The lead story: kicker, a 24sp headline, a two-line excerpt and a byline. No card. */
@Composable
internal fun FlashHubLeadStory(a: HubAnnouncementUi, scope: String, nowMs: Long, onOpen: () -> Unit, margin: Dp) {
    val colors = FlashTheme.colors
    val type = FlashTheme.typography
    val kicker = (if (a.pinned) "${FlashHubCopy.ANN_PINNED} · $scope" else scope).uppercase()
    val spoken = buildList {
        if (a.pinned) add(FlashHubCopy.ANN_PINNED)
        add(scope)
        add(a.title)
        add(a.authorName)
        add(FlashHubMath.relativeTime(a.createdAtMs, nowMs))
        if (!a.isRead) add(FlashHubCopy.ANN_UNREAD)
    }.joinToString(", ")
    Column(
        Modifier.fillMaxWidth().padding(horizontal = margin - FlashSpacing.space8)
            .hubInkClickable(onClick = onOpen)
            .semantics(mergeDescendants = true) { contentDescription = spoken }
            .padding(horizontal = FlashSpacing.space8, vertical = FlashSpacing.space8),
        verticalArrangement = Arrangement.spacedBy(FlashSpacing.space4),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space4)) {
            if (a.pinned) FlashIcon(FlashIcons.Pin, contentDescription = null, tint = colors.textLink, size = 14.dp)
            FlashText(kicker, style = type.eyebrow, color = colors.textLink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        FlashText(a.title, style = type.display, color = colors.textPrimary, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (a.body.isNotBlank()) FlashText(a.body, style = type.bodyDefault, color = colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(Modifier.padding(top = FlashSpacing.space4), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8)) {
            FlashAvatar(FlashHubMath.initials(a.authorName), size = 24.dp, seed = a.authorName)
            FlashText(
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = type.metadataEmphasis.fontWeight, color = colors.textSecondary)) { append(a.authorName) }
                    FlashHubMath.authorRoleChip(a.authorRole)?.let { append(" · "); append(it) }
                    append(" · ")
                    append(FlashHubMath.relativeTime(a.createdAtMs, nowMs))
                },
                modifier = Modifier.weight(1f),
                style = type.metadataDefault,
                color = colors.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            FlashHubUnreadDot(!a.isRead)
        }
    }
}

/** One quieter item under the lead: unread dot column, title, scope and age. */
@Composable
internal fun FlashHubLatestRow(a: HubAnnouncementUi, scope: String, nowMs: Long, onOpen: () -> Unit, margin: Dp) {
    val colors = FlashTheme.colors
    val type = FlashTheme.typography
    val age = FlashHubMath.relativeTime(a.createdAtMs, nowMs)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = margin - FlashSpacing.space8)
            .hubInkClickable(onClick = onOpen)
            .semantics(mergeDescendants = true) {
                contentDescription = listOfNotNull(a.title, scope, age, if (!a.isRead) FlashHubCopy.ANN_UNREAD else null).joinToString(", ")
            }
            .padding(horizontal = FlashSpacing.space8, vertical = FlashSpacing.space8),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
    ) {
        Box(Modifier.padding(top = 7.dp)) { FlashHubUnreadDot(!a.isRead) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FlashSpacing.space2)) {
            FlashText(a.title, style = if (a.isRead) type.bodyDefault else type.bodyEmphasis, color = colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            FlashText("$scope · $age", style = type.metadataDefault, color = colors.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 8dp accent dot that scales away when the item is read (FastMillis, reduce motion snaps). Decoration: unread is spoken. */
@Composable
internal fun FlashHubUnreadDot(unread: Boolean) {
    val motion = FlashTheme.motion
    val scale by animateFloatAsState(if (unread) 1f else 0f, tween(motion.fastMillis), label = "hubUnread")
    val color = FlashTheme.colors.accentPrimary
    Box(
        Modifier.size(8.dp).clearAndSetSemantics { }.drawBehind {
            val radius = size.minDimension * scale / 2f
            if (radius > 0f) drawCircle(color, radius)
        },
    )
}

/** Your department as faces: 56dp avatars with first names, then "All N". Scrolls sideways without stealing vertical drags. */
@Composable
internal fun FlashHubFaces(faces: FlashHubFaces, onOpenPerson: (String) -> Unit, onAll: () -> Unit, margin: Dp) {
    LazyRow(
        Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = margin - FlashSpacing.space4),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(faces.people, key = { it.deviceId }, contentType = { "face" }) { p -> FlashHubFace(p) { onOpenPerson(p.deviceId) } }
        item(key = "faces-all", contentType = "all") { FlashHubFacesAll(faces.total, onAll) }
    }
}

@Composable
private fun FlashHubFace(person: HubPersonUi, onClick: () -> Unit) {
    val colors = FlashTheme.colors
    Column(
        Modifier.width(FACE_CELL).hubInkClickable(onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = FlashHubFrontMath.faceAccessibility(person) }
            .padding(vertical = FlashSpacing.space4),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(FlashSpacing.space4),
    ) {
        Box(Modifier.size(FACE)) {
            FlashAvatar(FlashHubMath.initials(person.displayName), size = FACE, seed = person.deviceId)
            FlashHubPresenceDot(person.online, Modifier.align(Alignment.BottomEnd))
        }
        FlashText(
            FlashHubFrontMath.firstName(person.displayName),
            style = FlashTheme.typography.metadataDefault,
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (person.role == HubPersonRole.HEAD) {
            FlashText(FlashHubCopy.ROLE_HEAD, style = FlashTheme.typography.metadataEmphasis.copy(fontSize = 11.sp, lineHeight = 14.sp), color = colors.textLink, maxLines = 1)
        }
    }
}

@Composable
private fun FlashHubFacesAll(total: Int, onClick: () -> Unit) {
    val colors = FlashTheme.colors
    val arrow = if (LocalLayoutDirection.current == LayoutDirection.Rtl) "←" else "→"
    Column(
        Modifier.width(FACE_CELL).hubInkClickable(onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = FlashHubCopy.frontAllFacesSpoken(total) }
            .padding(vertical = FlashSpacing.space4),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(FlashSpacing.space4),
    ) {
        val ring = colors.borderStrong
        Box(
            Modifier.size(FACE).drawWithCache {
                val stroke = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
                onDrawBehind { drawCircle(ring, radius = size.minDimension / 2f - stroke.width / 2f, style = stroke) }
            },
            contentAlignment = Alignment.Center,
        ) {
            FlashText(arrow, style = FlashTheme.typography.headingSmall, color = colors.textSecondary)
        }
        FlashText(FlashHubCopy.frontAllFaces(total), style = FlashTheme.typography.metadataDefault, color = colors.textSecondary, maxLines = 1)
    }
}

/**
 * Three thin accent curves top-right behind the masthead, fading out downward (the chat wallpaper's curve language, static).
 * One cached path, drawn once; callers skip it under minimal chrome and ultra-low UI.
 */
internal fun Modifier.hubMastheadCurves(accent: Color): Modifier = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithCache {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = 1.5.dp.toPx())
        val paths = (0 until 3).map { i ->
            val inset = i * 22.dp.toPx()
            Path().apply {
                moveTo(w * 0.52f + inset, -4f)
                cubicTo(w * 0.70f + inset, h * 0.18f, w * 0.86f, h * 0.10f + inset * 0.6f, w + 8f, h * 0.34f + inset)
            }
        }
        val fade = Brush.verticalGradient(0f to Color.Black, 0.75f to Color.Transparent)
        val tint = accent.copy(alpha = 0.24f)
        onDrawBehind {
            paths.forEach { drawPath(it, tint, style = stroke) }
            drawRect(fade, blendMode = BlendMode.DstIn)
        }
    }

private val FACE = 56.dp
private val FACE_CELL = 70.dp

/**
 * The top bar of a list pushed from the front page: back, the list's title, search, and one optional text action (People offers
 * "Departments"). 56dp, on the page background like the masthead.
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
        if (action != null) FlashHubTextAction(action, onAction)
        FlashHubIconButton(FlashIcons.Search, FlashHubCopy.SEARCH, onSearch)
    }
}
