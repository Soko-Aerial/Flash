package com.transfer.flash.server.text

/**
 * An organisation's description in the organisation list (MASTER-MULTITENANT-PLAN §8.3): one line of plain text, 0 to
 * [MAX_CODE_POINTS] code points, shown in the app's list row and signed into the listing entry. Cleaned by [OneLineText].
 */
object OrgDescription {
    const val MAX_CODE_POINTS: Int = 280

    /** The cleaned description, or null when it is longer than [MAX_CODE_POINTS] code points after cleaning. */
    fun clean(raw: String): String? = OneLineText.clean(raw, MAX_CODE_POINTS)
}
