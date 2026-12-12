@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.ui.orgs

import com.transfer.flash.core.enterprise.orgs.OrgJoinEvent
import com.transfer.flash.core.enterprise.orgs.OrgJoinFailure
import com.transfer.flash.core.enterprise.orgs.OrgJoinState
import com.transfer.flash.core.enterprise.orgs.PendingOrgJoin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlashOrgJoinMathTest {
    private val now = 1_800_000_000_000L
    private val join = PendingOrgJoin(
        "https://flash.example", "acme", "Acme", "https://flash.example/o/acme", "F".repeat(64),
        "REQUESTREQUESTREQUEST1", "poll", now - 5 * 60_000, now + 14 * 86_400_000L, "a".repeat(64),
    )

    @Test
    fun theChooserShowsOnlyOnceAfterTheSplashToADeviceWithNothingYet() {
        assertTrue(FlashOrgJoinMath.shouldShowChooser(true, false, false, false, true))
        assertFalse(FlashOrgJoinMath.shouldShowChooser(false, false, false, false, true), "no master in this build")
        assertFalse(FlashOrgJoinMath.shouldShowChooser(true, true, false, false, true), "already answered")
        assertFalse(FlashOrgJoinMath.shouldShowChooser(true, false, true, false, true), "already in an organisation")
        assertFalse(FlashOrgJoinMath.shouldShowChooser(true, false, false, true, true), "a request is waiting")
        assertFalse(FlashOrgJoinMath.shouldShowChooser(true, false, false, false, false), "the splash is still playing")
    }

    @Test
    fun theNameAndNoteRulesAreTheClientsLimits() {
        assertNull(FlashOrgJoinMath.nameError("", touched = false), "an untouched empty field is not an error")
        assertEquals(FlashOrgJoinCopy.OJR_NAME_INVALID, FlashOrgJoinMath.nameError("  ", touched = true))
        assertNull(FlashOrgJoinMath.nameError(" Ada ", touched = true))
        assertNull(FlashOrgJoinMath.nameError("😀".repeat(64), touched = true), "64 code points, 128 chars")
        assertEquals(FlashOrgJoinCopy.OJR_NAME_INVALID, FlashOrgJoinMath.nameError("x".repeat(65), touched = false))
        assertEquals(200, FlashOrgJoinMath.noteCount("  " + "😀".repeat(200) + " "))
        assertFalse(FlashOrgJoinMath.noteTooLong("n".repeat(200)))
        assertTrue(FlashOrgJoinMath.noteTooLong("n".repeat(201)))
    }

    @Test
    fun requestIsEnabledOnlyForAValidFormWhileIdleAndOutsideAnOrganisation() {
        assertTrue(FlashOrgJoinMath.canSubmit(" Ada ", "", sending = false, currentOrg = null))
        assertFalse(FlashOrgJoinMath.canSubmit("Ada", "", sending = true, currentOrg = null))
        assertFalse(FlashOrgJoinMath.canSubmit("Ada", "", sending = false, currentOrg = "Beta"))
        assertFalse(FlashOrgJoinMath.canSubmit(" ", "", sending = false, currentOrg = null))
        assertFalse(FlashOrgJoinMath.canSubmit("Ada", "n".repeat(201), sending = false, currentOrg = null))
    }

    @Test
    fun everyFailureHasItsSentence() {
        val expected = mapOf(
            OrgJoinFailure.SEND_FAILED to FlashOrgJoinCopy.OJR_SEND_FAILED,
            OrgJoinFailure.REFUSED to "Acme couldn't accept this request. Check that this device's date and time are right, then try again.",
            OrgJoinFailure.ALREADY_MEMBER to "This device is already in Acme.",
            OrgJoinFailure.ALREADY_WAITING to FlashOrgJoinCopy.OJR_ALREADY_WAITING,
            OrgJoinFailure.NOT_LISTED to "Acme is no longer taking requests.",
            OrgJoinFailure.TOO_MANY to FlashOrgJoinCopy.OJR_TOO_MANY,
            OrgJoinFailure.ALREADY_IN_ORG to "You're in Beta. To join another organisation, leave Beta first.",
            OrgJoinFailure.ENROLL_FAILED to "Acme accepted you, but joining didn't finish. Flash will try again.",
            OrgJoinFailure.ENROLL_LOST to FlashOrgJoinCopy.OJR_ENROLL_LOST,
            OrgJoinFailure.STORAGE_FAILED to FlashOrgJoinCopy.OJR_STORAGE_FAILED,
        )
        assertEquals(OrgJoinFailure.entries.toSet(), expected.keys)
        for ((failure, text) in expected) assertEquals(text, FlashOrgJoinMath.failureText(failure, "Acme", "Beta"), failure.name)
        for (failure in OrgJoinFailure.entries) assertFalse(FlashOrgJoinMath.failureText(failure, "Acme", null).contains('{'), failure.name)
    }

    @Test
    fun theCardFollowsTheRequest() {
        val waiting = FlashOrgCardUi(
            FlashOrgCardUi.Kind.WAITING, "Waiting for Acme to accept you", "Sent 5 minutes ago", "acme", "a".repeat(64), FlashOrgJoinCopy.OJR_CANCEL,
        )
        assertEquals(waiting, FlashOrgJoinMath.card(OrgJoinState.Pending(join), now))
        assertEquals(waiting.copy(actionLabel = null), FlashOrgJoinMath.card(OrgJoinState.Enrolling(join), now), "no cancel while enrolling")
        assertEquals(waiting, FlashOrgJoinMath.card(OrgJoinState.Failed(OrgJoinFailure.ALREADY_WAITING, join), now), "a refused second request shows the first")
        assertEquals(
            FlashOrgCardUi(FlashOrgCardUi.Kind.WAITING, "Acme accepted you, but joining didn't finish. Flash will try again.", null, "acme", "a".repeat(64), FlashOrgJoinCopy.OJR_CANCEL),
            FlashOrgJoinMath.card(OrgJoinState.Failed(OrgJoinFailure.ENROLL_FAILED, join), now),
        )
        assertEquals(
            FlashOrgCardUi(FlashOrgCardUi.Kind.OUTCOME, "Acme didn't accept your request.", "Reason: Not staff", "", null, FlashOrgJoinCopy.OJR_DISMISS),
            FlashOrgJoinMath.card(OrgJoinState.Rejected("Acme", "Not staff"), now),
        )
        assertNull(FlashOrgJoinMath.card(OrgJoinState.Rejected("Acme", null), now)!!.line)
        assertEquals("Your request to join Acme expired. You can send a new one.", FlashOrgJoinMath.card(OrgJoinState.Expired("Acme"), now)!!.title)
        assertEquals(
            FlashOrgCardUi(FlashOrgCardUi.Kind.OUTCOME, FlashOrgJoinCopy.OJR_ENROLL_LOST, null, "", null, FlashOrgJoinCopy.OJR_DISMISS),
            FlashOrgJoinMath.card(OrgJoinState.Failed(OrgJoinFailure.ENROLL_LOST, null), now),
        )
        for (none in listOf(OrgJoinState.Idle, OrgJoinState.Enrolled("Acme"), OrgJoinState.Cancelled("Acme"), OrgJoinState.Failed(OrgJoinFailure.SEND_FAILED, null))) {
            assertNull(FlashOrgJoinMath.card(none, now), none.toString())
        }
    }

    @Test
    fun notificationsNameTheOrganisation() {
        assertEquals("You're in Acme" to "Your request was accepted.", FlashOrgJoinMath.notification(OrgJoinEvent.Accepted("Acme")))
        assertEquals("Acme didn't accept your request." to "Reason: Late", FlashOrgJoinMath.notification(OrgJoinEvent.Rejected("Acme", "Late")))
        assertEquals("Acme didn't accept your request." to null, FlashOrgJoinMath.notification(OrgJoinEvent.Rejected("Acme", null)))
        assertEquals("Your request to join Acme expired. You can send a new one." to null, FlashOrgJoinMath.notification(OrgJoinEvent.Expired("Acme")))
    }

    @Test
    fun theNextPageLoadsNearTheEndAndOnlyOnce() {
        assertTrue(FlashOrgJoinMath.shouldLoadMore(lastVisibleIndex = 15, rowCount = 20, hasMore = true, loading = false))
        assertFalse(FlashOrgJoinMath.shouldLoadMore(14, 20, true, false), "six rows left")
        assertFalse(FlashOrgJoinMath.shouldLoadMore(19, 20, false, false), "no more pages")
        assertFalse(FlashOrgJoinMath.shouldLoadMore(19, 20, true, true), "one page at a time")
        assertFalse(FlashOrgJoinMath.shouldLoadMore(-1, 0, true, false))
    }

    @Test
    fun theTileLetterIsTheFirstLetterOrDigit() {
        assertEquals("A", FlashOrgJoinMath.initial("  acme"))
        assertEquals("7", FlashOrgJoinMath.initial("(7) Seas"))
        assertEquals("É", FlashOrgJoinMath.initial("école"))
        assertEquals("?", FlashOrgJoinMath.initial(" -- "))
    }
}
