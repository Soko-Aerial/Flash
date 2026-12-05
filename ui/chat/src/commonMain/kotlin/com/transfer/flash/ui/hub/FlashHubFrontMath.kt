@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.ui.hub

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.messaging.model.HubAnnouncementUi
import com.transfer.flash.core.messaging.model.HubGroupMembership
import com.transfer.flash.core.messaging.model.HubGroupUi
import com.transfer.flash.core.messaging.model.HubPersonRole
import com.transfer.flash.core.messaging.model.HubPersonUi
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

/** Pure rules of the Hub v3 front page (`docs/ui/hub-v3-redesign.md`). The lists arrive already sorted by the data layer. */
public object FlashHubFrontMath {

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
