@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.ui.hub

import com.transfer.flash.core.enterprise.ExpiredReason
import com.transfer.flash.core.enterprise.HubLinkState
import com.transfer.flash.core.enterprise.OrgLease
import com.transfer.flash.core.messaging.model.HubSyncStatus
import com.transfer.flash.core.messaging.model.HubUiState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Line of the Hub v3 front page (`docs/ui/hub-v3-redesign.md`, implementation note 2). */
class FlashHubLineStateTest {

    private val now = 10_000_000_000L
    private val day = 86_400_000L

    private fun state(block: HubUiState.() -> HubUiState = { this }) = HubUiState(
        enrolled = true, loaded = true, orgName = "Acme", myDeviceId = "me", syncStatus = HubSyncStatus.OK,
        lastSyncedAtMs = now - 120_000, lease = OrgLease.Valid(now + 20 * day), peopleCount = 12,
    ).block()

    private val never: HubUiState.() -> HubUiState = { copy(syncStatus = HubSyncStatus.NEVER, lastSyncedAtMs = null, peopleCount = 0) }

    private fun line(s: HubUiState, link: HubLinkState = HubLinkState.ONLINE) = FlashHubLineMath.lineState(s, link, now)
    private fun status(s: HubUiState, link: HubLinkState = HubLinkState.ONLINE) = FlashHubLineMath.status(s, link, now)

    @Test fun connectedAndFreshIsASolidLineWithTheUpdateAge() {
        assertEquals(FlashHubLineState.CONNECTED, line(state()))
        assertEquals(FlashHubLineStatus("Connected", "updated 2 minutes ago", FlashHubLineTrailing.REFRESH), status(state()))
        assertEquals("Connected · updated 2 minutes ago", status(state()).text)
        assertEquals(FlashHubLineState.CONNECTED, line(state(), HubLinkState.CERT_EXPIRING))
    }

    @Test fun aRunningRefreshOrReconnectIsUpdating() {
        assertEquals(FlashHubLineState.UPDATING, line(state { copy(isRefreshing = true) }))
        assertEquals("Updating…", status(state { copy(isRefreshing = true) }).word)
        assertEquals(FlashHubLineState.UPDATING, line(state(), HubLinkState.CONNECTING))
        assertEquals("Connecting…", status(state(), HubLinkState.CONNECTING).word)
        assertEquals("Signing in…", status(state(), HubLinkState.AUTHENTICATING).word)
        assertEquals("showing information from 2 minutes ago", status(state(), HubLinkState.CONNECTING).detail)
    }

    @Test fun offlineWithCachedInformationIsDottedWithRetry() {
        for (link in listOf(HubLinkState.OFFLINE, HubLinkState.DISCONNECTED)) {
            assertEquals(FlashHubLineState.OFFLINE, line(state(), link))
            assertEquals(FlashHubLineStatus("Offline", "showing information from 2 minutes ago", FlashHubLineTrailing.RETRY), status(state(), link))
        }
        assertEquals(FlashHubLineState.OFFLINE, line(state { copy(syncStatus = HubSyncStatus.FAILED_OFFLINE) }))
    }

    @Test fun aFailedUpdateWhileConnectedSaysSo() {
        val s = state { copy(syncStatus = HubSyncStatus.FAILED_OTHER) }
        assertEquals(FlashHubLineState.OFFLINE, line(s))
        assertEquals("Could not update", status(s).word)
        assertEquals(FlashHubLineTrailing.RETRY, status(s).trailing)
        assertEquals("Offline", status(s, HubLinkState.OFFLINE).word)
    }

    @Test fun neverLoadedIsFaintUnlessTheFirstLoadIsRunning() {
        assertEquals(FlashHubLineState.NEVER, line(state(never), HubLinkState.OFFLINE))
        assertEquals(FlashHubLineStatus("Not loaded yet", null, FlashHubLineTrailing.RETRY), status(state(never), HubLinkState.OFFLINE))
        assertEquals(FlashHubLineState.NEVER, line(state { never().copy(syncStatus = HubSyncStatus.FAILED_OFFLINE) }))
        // Connected and waiting for the first sync: FlashHubMode says LOADING, so the Line shows a load running.
        assertEquals(FlashHubLineState.UPDATING, line(state(never)))
        assertEquals(FlashHubLineState.UPDATING, line(state { never().copy(isRefreshing = true) }, HubLinkState.OFFLINE))
    }

    @Test fun removedIsBrokenAndOffersNothing() {
        for (s in listOf(state(), state(never), state { copy(clockWrong = true) })) {
            assertEquals(FlashHubLineState.REMOVED, line(s, HubLinkState.REVOKED))
            assertEquals(FlashHubLineStatus("Access removed", null, FlashHubLineTrailing.NONE), status(s, HubLinkState.REVOKED))
            assertNull(FlashHubLineMath.attentionNote(s, HubLinkState.REVOKED, now))
        }
    }

    @Test fun trustClockAndIdentityNeedAttentionWithTheirSentence() {
        val cases = mapOf(
            state { copy(clockWrong = true) } to FlashHubCopy.STRIP_CLOCK_WRONG,
            state { copy(identityMismatch = true) } to "Your device identity changed. Rejoin your organisation to chat with colleagues again.",
            state { copy(lease = OrgLease.Expired(now - day, ExpiredReason.TIME)) } to FlashHubCopy.STRIP_LEASE_EXPIRED,
            state { copy(lease = OrgLease.Valid(now + 2 * day)) } to
                "Connect to the company network within 2 days to keep chatting with colleagues offline.",
        )
        for ((s, sentence) in cases) {
            assertEquals(FlashHubLineState.ATTENTION, line(s), sentence)
            assertEquals(sentence, FlashHubLineMath.attentionNote(s, HubLinkState.ONLINE, now)?.text)
            assertEquals("Connected", status(s).word, "the status row still describes the connection")
        }
    }

    @Test fun anAttentionNoteIsNotHiddenWhileOffline() {
        // The old strip let "Offline" outrank "trust ends in 2 days"; an amber Line must always come with its reason.
        val s = state { copy(lease = OrgLease.Valid(now + 2 * day)) }
        assertEquals(FlashHubLineState.ATTENTION, line(s, HubLinkState.OFFLINE))
        assertNotNull(FlashHubLineMath.attentionNote(s, HubLinkState.OFFLINE, now))
        assertEquals(FlashHubLineStatus("Offline", "showing information from 2 minutes ago", FlashHubLineTrailing.RETRY), status(s, HubLinkState.OFFLINE))
    }

    @Test fun anExpiredLeaseBeforeAnySyncIsNotAnAttention() {
        val s = state { never().copy(lease = OrgLease.Expired(now - day, ExpiredReason.TIME)) }
        assertNull(FlashHubLineMath.attentionNote(s, HubLinkState.OFFLINE, now))
        assertEquals(FlashHubLineState.NEVER, line(s, HubLinkState.OFFLINE))
    }

    @Test fun signInProblemsNeedAttentionAndSayWhatIsWrong() {
        assertEquals(FlashHubLineState.ATTENTION, line(state(), HubLinkState.CERT_EXPIRED))
        assertEquals(FlashHubLineStatus("Sign-in expired", "showing information from 2 minutes ago", FlashHubLineTrailing.RETRY), status(state(), HubLinkState.CERT_EXPIRED))
        assertEquals(FlashHubLineState.ATTENTION, line(state(), HubLinkState.SERVER_MISMATCH))
        assertEquals("Connection needs attention", status(state(), HubLinkState.SERVER_MISMATCH).word)
    }

    @Test fun anOlderServerKeepsItsInformationSentence() {
        val s = state { copy(syncStatus = HubSyncStatus.UNSUPPORTED) }
        assertEquals(FlashHubLineState.CONNECTED, line(s))
        assertEquals(FlashHubCopy.STRIP_UNSUPPORTED, FlashHubLineMath.infoNote(s, HubLinkState.ONLINE))
        assertNull(FlashHubLineMath.infoNote(state(), HubLinkState.ONLINE))
    }

    @Test fun everyLinkAndSyncCombinationHasWordsAndAConsistentControl() {
        val variants = listOf(state(), state(never), state { copy(isRefreshing = true) }, state { copy(clockWrong = true) })
        for (base in variants) for (sync in HubSyncStatus.entries) for (link in HubLinkState.entries) {
            val s = if (base.syncStatus == HubSyncStatus.NEVER && sync != HubSyncStatus.NEVER) base else base.copy(syncStatus = sync)
            val l = line(s, link)
            val st = status(s, link)
            val where = "$link/$sync/${s.isRefreshing}/${s.clockWrong}/${s.lastSyncedAtMs}"
            assertTrue(st.word.isNotBlank(), where)
            assertEquals(l == FlashHubLineState.REMOVED, link == HubLinkState.REVOKED, where)
            if (l == FlashHubLineState.REMOVED) assertEquals(FlashHubLineTrailing.NONE, st.trailing, where)
            if (link != HubLinkState.NOT_ENROLLED && (l == FlashHubLineState.OFFLINE || l == FlashHubLineState.NEVER)) assertEquals(FlashHubLineTrailing.RETRY, st.trailing, where)
            if (l == FlashHubLineState.ATTENTION) {
                val explained = FlashHubLineMath.attentionNote(s, link, now) != null ||
                    link == HubLinkState.CERT_EXPIRED || link == HubLinkState.SERVER_MISMATCH
                assertTrue(explained, "an attention Line always has its reason in words: $where")
            }
        }
    }

    @Test fun anUnenrolledDeviceDrawsNoConnection() {
        val s = HubUiState()
        assertEquals(FlashHubLineState.NEVER, line(s, HubLinkState.NOT_ENROLLED))
        assertEquals(FlashHubLineStatus("Not connected to an organisation", null, FlashHubLineTrailing.NONE), status(s, HubLinkState.NOT_ENROLLED))
    }
}
