@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.ui.hub

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.messaging.model.HubAnnouncementUi
import com.transfer.flash.core.messaging.model.HubGroupMembership
import com.transfer.flash.core.messaging.model.HubGroupUi
import com.transfer.flash.core.messaging.model.HubPersonRole
import com.transfer.flash.core.messaging.model.HubPersonUi
import com.transfer.flash.core.messaging.model.HubReachability
import com.transfer.flash.core.messaging.model.HubUiState
import com.transfer.flash.core.messaging.util.FlashLocalDate

/** The front page's news: one lead story and one latest item at most (design "Restraint"). */
public data class FlashHubFrontNews(public val lead: HubAnnouncementUi?, public val latest: HubAnnouncementUi?)

/** The faces strip: who it shows and what its "All …" link opens. */
public data class FlashHubFaces(
    public val people: List<HubPersonUi>,
    /** How many colleagues the "All N" item stands for. */
    public val total: Int,
    /** The section eyebrow: the department name, or "Department heads" for an administrator without a department. */
    public val title: String,
    /** The department the "Everyone" link filters People by; null opens everyone. */
    public val departmentId: String?,
)

/** The groups section: at most [FlashHubFrontMath.HOME_GROUPS] rows, the caller's own first. */
public data class FlashHubHomeGroups(public val title: String, public val groups: List<HubGroupUi>, public val total: Int)

/**
 * What the Hub v4 "Badge" home shows (`docs/ui/hub-v4-badge.md`): the membership card, the three doors and the one latest item.
 * Every string is final copy; the composables only lay it out.
 */
public data class FlashHubBadge(
    /** This device's name in the directory, or the generic "This device". */
    public val selfName: String,
    /** "Member · Engineering" under the name on the card. */
    public val roleLine: String,
    /** Unread announcements: the News door's count pill; 0 hides it. */
    public val unread: Int,
    /** The News door's second line: the pinned (or newest) headline, or the empty sentence. */
    public val newsLine: String,
    /** "42 colleagues · 5 reachable now". */
    public val peopleLine: String,
    /** Up to three faces stacked at the end of the People door. */
    public val faces: List<HubPersonUi>,
    /** "3 joined · 4 you can join", the empty sentence, or the load error. */
    public val groupsLine: String,
    /** The one item under LATEST: the newest one that is not already the News door's headline; null hides the section. */
    public val latest: HubAnnouncementUi?,
)

/** Pure rules of the Hub v3 front page (`docs/ui/hub-v3-redesign.md`). The lists arrive already sorted by the data layer. */
public object FlashHubFrontMath {

    /** Faces stacked on the People door (design D). */
    public const val DOOR_FACES: Int = 3

    /**
     * The Hub v4 home (`docs/ui/hub-v4-badge.md`). [people] is the directory page the screen holds (it may be a page of a larger
     * directory, so the total comes from [HubUiState.peopleCount] when that is larger).
     */
    public fun badge(
        state: HubUiState,
        news: List<HubAnnouncementUi>,
        people: List<HubPersonUi>,
        groups: List<HubGroupUi>,
        groupsLoadError: String?,
        departmentName: String?,
    ): FlashHubBadge {
        val self = people.firstOrNull { it.isSelf || (state.myDeviceId.isNotEmpty() && it.deviceId == state.myDeviceId) }
        val front = frontNews(news)
        val lead = front.lead
        val newsLine = when {
            lead == null -> FlashHubCopy.BADGE_NEWS_EMPTY
            lead.pinned -> "${FlashHubCopy.ANN_PINNED}: ${lead.title}"
            else -> lead.title
        }
        val colleagues = people.filterNot { it.isSelf || (state.myDeviceId.isNotEmpty() && it.deviceId == state.myDeviceId) }
        val total = maxOf(state.peopleCount - (if (self != null && state.peopleCount > colleagues.size) 1 else 0), colleagues.size)
        val reachable = colleagues.count { it.reachability == HubReachability.LAN || it.reachability == HubReachability.HUB }
        val joined = groups.count { it.membership == HubGroupMembership.JOINED }
        val joinable = groups.count { it.membership == HubGroupMembership.NOT_JOINED }
        return FlashHubBadge(
            selfName = self?.displayName?.takeIf { it.isNotBlank() } ?: FlashHubCopy.BADGE_THIS_DEVICE,
            roleLine = FlashHubMath.overviewRoleLine(state.myRole, departmentName),
            unread = news.count { !it.isRead },
            newsLine = newsLine,
            peopleLine = peopleLine(total, reachable),
            faces = faces(people, state, departmentName).people.take(DOOR_FACES),
            groupsLine = groupsLine(joined, joinable, groups.isEmpty(), groupsLoadError),
            latest = front.latest,
        )
    }

    /** "42 colleagues · 5 reachable now"; the reachable part is left out at zero, and no one at all says so. */
    public fun peopleLine(total: Int, reachable: Int): String = when {
        total <= 0 -> FlashHubCopy.BADGE_PEOPLE_EMPTY
        reachable <= 0 -> FlashHubCopy.plural(total, "colleague", "colleagues")
        else -> "${FlashHubCopy.plural(total, "colleague", "colleagues")} · $reachable ${FlashHubCopy.BADGE_REACHABLE}"
    }

    /** "3 joined · 4 you can join"; a failed load with nothing cached shows the error, no groups shows the empty sentence. */
    public fun groupsLine(joined: Int, joinable: Int, none: Boolean, loadError: String?): String = when {
        none && loadError != null -> loadError
        none -> FlashHubCopy.BADGE_GROUPS_EMPTY
        else -> buildList {
            if (joined > 0) add("$joined ${FlashHubCopy.BADGE_JOINED}")
            if (joinable > 0) add("$joinable ${FlashHubCopy.BADGE_CAN_JOIN}")
        }.joinToString(" · ").ifEmpty { FlashHubCopy.BADGE_GROUPS_PENDING }
    }

    public const val HOME_FACES: Int = 8
    public const val HOME_GROUPS: Int = 3

    private val WEEKDAYS = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
    private val MONTHS = listOf(
        "January", "February", "March", "April", "May", "June",
        "July", "August", "September", "October", "November", "December",
    )

    /** "Friday 5 December". The caller uppercases it for the eyebrow; the rest of the Hub copy is English as well. */
    public fun dateEyebrow(date: FlashLocalDate): String {
        // Epoch day 0 (1 January 1970) was a Thursday; Monday is index 0.
        val weekday = WEEKDAYS[(((date.epochDay + 3L) % 7L + 7L) % 7L).toInt()]
        val month = MONTHS.getOrElse(date.month - 1) { "" }
        return "$weekday ${date.dayOfMonth} $month".trim()
    }

    /** The lead is the first pinned item, otherwise the newest; the latest item is the next one that is not the lead. */
    public fun frontNews(ordered: List<HubAnnouncementUi>): FlashHubFrontNews {
        val lead = ordered.firstOrNull { it.pinned } ?: ordered.firstOrNull()
        val latest = ordered.firstOrNull { it.id != lead?.id && !it.pinned } ?: ordered.firstOrNull { it.id != lead?.id }
        return FlashHubFrontNews(lead, latest)
    }

    /**
     * Your department's colleagues (owner default for open question 2); an administrator without a department sees the department
     * heads. Self is never a face. Heads first, then people known to be online, then the data layer's order.
     */
    public fun faces(people: List<HubPersonUi>, state: HubUiState, departmentName: String?): FlashHubFaces {
        val dept = state.myDepartmentId
        val pool = if (dept != null) {
            people.filter { it.departmentId == dept && !it.isSelf && it.deviceId != state.myDeviceId }
        } else {
            people.filter { it.role == HubPersonRole.HEAD && !it.isSelf && it.deviceId != state.myDeviceId }
        }
        val ordered = pool.withIndex().sortedWith(
            compareBy<IndexedValue<HubPersonUi>> { if (it.value.role == HubPersonRole.HEAD) 0 else 1 }
                .thenBy { if (it.value.online == true) 0 else 1 }
                .thenBy { it.index },
        ).map { it.value }
        val title = when {
            dept != null -> departmentName?.takeIf { it.isNotBlank() } ?: FlashHubCopy.DEPT_YOURS
            else -> FlashHubCopy.FRONT_HEADS
        }
        return FlashHubFaces(ordered.take(HOME_FACES), ordered.size, title, dept)
    }

    /** Your groups first, then the others; three at most. The eyebrow says "Your groups" only when one of them is yours. */
    public fun homeGroups(groups: List<HubGroupUi>): FlashHubHomeGroups {
        val mine = groups.filter { it.membership == HubGroupMembership.JOINED }
        val ordered = mine + groups.filter { it.membership != HubGroupMembership.JOINED }
        val title = if (mine.isNotEmpty()) FlashHubCopy.FRONT_YOUR_GROUPS else FlashHubCopy.SEGMENT_GROUPS
        return FlashHubHomeGroups(title, ordered.take(HOME_GROUPS), groups.size)
    }

    /** The first word of a display name for the faces strip; the whole name when it has one word. */
    public fun firstName(name: String): String = name.trim().split(' ', '\t').firstOrNull { it.isNotBlank() } ?: name.trim()

    /** "Priya Raman, head of Engineering" — one button label per face (design "Accessibility"). */
    public fun faceAccessibility(person: HubPersonUi): String = buildList {
        add(person.displayName)
        when (person.role) {
            HubPersonRole.HEAD -> add(
                if (person.departmentName.isNotBlank()) "head of ${person.departmentName}" else FlashHubCopy.ROLE_HEAD,
            )
            HubPersonRole.ADMIN -> add(FlashHubCopy.ROLE_ADMIN)
            HubPersonRole.PERSON -> Unit
        }
        FlashHubMath.onlineWord(person.online)?.let { add(it) }
    }.joinToString(", ")

    /** "All news · 12", "Everyone · 42", "All groups · 7"; the count is left out when it is unknown or zero. */
    public fun allLink(label: String, count: Int?): String = if (count == null || count <= 0) label else "$label · $count"
}
