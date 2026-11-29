package com.transfer.flash.ui.navigation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.zIndex
import com.transfer.flash.core.common.perf.UiScrollGovernor
import com.transfer.flash.ui.theme.FlashMotion
import com.transfer.flash.ui.theme.FlashTheme

/** Top-level destinations of the Flash showcase app (UI-033). */
enum class FlashDestination(val title: String) {
    ChatList("Chats"),
    Conversation("Conversation"),
    Transfers("Transfers"),
    NearbyDevices("Nearby devices"),
    Settings("Settings"),

    /**
     * UI-058: the organisation tab. A tab root ONLY while the device is enrolled
     * ([FlashNavigationMath.tabOrder]); it takes Transfers' slot, and Transfers becomes a pushed
     * destination. Appended last: the saver persists names, but keep any ordinal user safe.
     */
    Hub("Hub"),
}

/**
 * Immutable snapshot of one back-stack entry (UI-033).
 *
 * [isValid] enforces that a [FlashDestination.Conversation] entry always carries
 * a non-blank [conversationId] and that other destinations carry none.
 */
data class FlashBackStackState(
    val destination: FlashDestination = FlashDestination.ChatList,
    val conversationId: String? = null,
    /**
     * UI-024 upgrade: the message to open the conversation at, set when a global search result is
     * tapped. Only meaningful on [FlashDestination.Conversation]; it is part of the state (rather
     * than a one-shot event) so it survives the rotation that can happen while the thread loads.
     */
    val targetMessageId: String? = null,
    /**
     * Bumped when the SAME search hit is tapped again while its chat is already open, so the screen jumps again (it jumps once per
     * (target, nonce)). Transient: never saved, because a restored stack must not replay a jump.
     */
    val targetNonce: Int = 0,
) {
    fun isValid(): Boolean = when (destination) {
        FlashDestination.Conversation -> !conversationId.isNullOrBlank()
        else -> conversationId == null && targetMessageId == null
    }
}

/**
 * Direction of a screen change, derived from the two back-stack entries alone
 * ([FlashNavigationMath.transitionFor]) so no direction bookkeeping is needed in the
 * state holder. Drives which UI-037 token pair [FlashAnimatedScreen] plays.
 */
enum class FlashScreenTransition { None, Push, Pop, TabForward, TabBackward }

/** Pure helpers backing the navigation logic so it can be unit tested without Compose. */
object FlashNavigationMath {

    /** Maximum retained entries including the root; older entries drop off the bottom. */
    const val MAX_STACK_DEPTH = 10

    /**
     * UI-046: bottom-nav display order. Membership defines [isTabRoot] and the index defines
     * lateral transition direction, so this list MUST stay in sync with the host's
     * `bottomNavTabs` (see `MainActivity`).
     */
    val TabOrder = listOf(
        FlashDestination.ChatList,
        FlashDestination.Transfers,
        FlashDestination.NearbyDevices,
        FlashDestination.Settings,
    )

    /** UI-058: the tab set of an enrolled device: Hub takes Transfers' slot. */
    val TabOrderEnrolled = listOf(
        FlashDestination.ChatList,
        FlashDestination.Hub,
        FlashDestination.NearbyDevices,
        FlashDestination.Settings,
    )

    /**
     * The tab set as a function of enrolment (UI-058, ADR-133). `tabOrder(false)` IS [TabOrder], so
     * an unenrolled device sees exactly the four tabs it always had.
     */
    fun tabOrder(hubEnrolled: Boolean): List<FlashDestination> =
        if (hubEnrolled) TabOrderEnrolled else TabOrder

    /** The tab system back falls through to before letting the system exit the app. */
    val HOME_TAB = FlashDestination.ChatList

    /** Position of [destination] in the shell bar, or -1 when it is not a tab root. */
    fun tabIndex(destination: FlashDestination, hubEnrolled: Boolean = false): Int =
        tabOrder(hubEnrolled).indexOf(destination)

    /**
     * UI-046: destinations that are shell tab roots (bottom-nav surfaces). When [hubEnrolled],
     * Transfers is NOT a tab root (it is pushed from the chat-list top bar) and Hub is.
     */
    fun isTabRoot(destination: FlashDestination, hubEnrolled: Boolean = false): Boolean =
        tabIndex(destination, hubEnrolled) >= 0

    /**
     * Whether the phone's bottom bar is on screen. The Hub is a tab only for an enrolled device, so the enrolment flag must
     * reach this decision: without it the bar vanished the moment the Hub opened (ERROR-409).
     */
    fun showsBottomBar(destination: FlashDestination, hubEnrolled: Boolean, railMode: Boolean): Boolean =
        !railMode && (isTabRoot(destination, hubEnrolled) || keepsBarWhenPushed(destination, hubEnrolled))

    /**
     * Transfers is pushed (not a tab) for an enrolled device, but it is still a place the person navigates from, so the bar stays:
     * opening it from the top-bar indicator must not take the navigation away (owner report 2026-10-16). The bar then highlights
     * the tab underneath ([shellTab]) and tapping a tab leaves Transfers.
     */
    fun keepsBarWhenPushed(destination: FlashDestination, hubEnrolled: Boolean): Boolean =
        hubEnrolled && destination == FlashDestination.Transfers

    /**
     * Stack size after an operation: pushing adds one entry capped at [MAX_STACK_DEPTH],
     * any other operation keeps the current size.
     */
    fun nextStackSize(currentSize: Int, pushing: Boolean): Int =
        if (pushing) minOf(currentSize + 1, MAX_STACK_DEPTH) else currentSize

    /**
     * True when a push must be ignored because it repeats the current entry,
     * including re-pushing the exact same conversation. A different [newTargetMessageId] is a
     * *different* entry on purpose: tapping a search result for a message in the chat that is
     * already open must still jump to that message instead of being swallowed as a duplicate.
     */
    fun shouldIgnorePush(
        currentDestination: FlashDestination,
        currentConversationId: String?,
        newDestination: FlashDestination,
        newConversationId: String?,
        currentTargetMessageId: String? = null,
        newTargetMessageId: String? = null,
    ): Boolean = currentDestination == newDestination &&
        currentConversationId == newConversationId &&
        currentTargetMessageId == newTargetMessageId

    /** Title shown for a destination; a loaded conversation name wins over the enum title. */
    fun resolveConversationTitle(
        destination: FlashDestination,
        conversationName: String? = null,
    ): String = conversationName?.takeIf { it.isNotBlank() } ?: destination.title

    /**
     * Result of pushing [next] onto [entries]. Returns [entries] **identically** (same instance)
     * when the push must be ignored, so assigning the result to snapshot state is a no-op and
     * costs no recomposition. Invalid entries are rejected, exact duplicates of the current top
     * are ignored, and overflow past [MAX_STACK_DEPTH] drops the oldest entry *above* the root —
     * the root itself always survives.
     */
    fun pushed(
        entries: List<FlashBackStackState>,
        next: FlashBackStackState,
    ): List<FlashBackStackState> {
        if (!next.isValid()) return entries
        val current = entries.lastOrNull() ?: return listOf(next)
        if (shouldIgnorePush(
                current.destination, current.conversationId, next.destination, next.conversationId,
                current.targetMessageId, next.targetMessageId,
            )
        ) {
            // The same search hit tapped again in the chat that is open: keep the entry but ask the screen to jump once more.
            if (current.destination == FlashDestination.Conversation && next.targetMessageId != null) {
                return entries.dropLast(1) + current.copy(targetNonce = current.targetNonce + 1)
            }
            return entries
        }
        // Same conversation, new target (a second search hit inside the chat already open):
        // REPLACE the top entry instead of stacking a second copy of the same screen, so back
        // does not walk through every message that was searched.
        if (current.destination == FlashDestination.Conversation &&
            next.destination == FlashDestination.Conversation &&
            current.conversationId == next.conversationId
        ) {
            return entries.dropLast(1) + next
        }
        val grown = entries + next
        if (grown.size <= MAX_STACK_DEPTH || grown.size <= 1) return grown
        return buildList(grown.size - 1) {
            add(grown.first())
            addAll(grown.subList(2, grown.size))
        }
    }

    /** Result of popping the top entry; the root is never popped. */
    fun popped(entries: List<FlashBackStackState>): List<FlashBackStackState> =
        if (entries.size > 1) entries.dropLast(1) else entries

    /**
     * Which transition a `from → to` screen change should play. Fully derivable because
     * [FlashDestination.Conversation] is the only non-tab-root destination: entering it is a
     * push, leaving it is a pop, and tab-root → tab-root is a lateral hop whose direction is
     * the sign of the [tabIndex] delta.
     */
    fun transitionFor(
        from: FlashBackStackState,
        to: FlashBackStackState,
        hubEnrolled: Boolean = false,
    ): FlashScreenTransition = when {
        from == to -> FlashScreenTransition.None
        // Re-targeting the SAME conversation (a search hit inside the chat already open) is not a
        // push: the screen stays put and only scrolls. Replaying the push animation would look like
        // a navigation that did not happen.
        from.destination == to.destination && from.conversationId == to.conversationId ->
            FlashScreenTransition.None
        !isTabRoot(to.destination, hubEnrolled) -> FlashScreenTransition.Push
        !isTabRoot(from.destination, hubEnrolled) -> FlashScreenTransition.Pop
        tabIndex(to.destination, hubEnrolled) > tabIndex(from.destination, hubEnrolled) ->
            FlashScreenTransition.TabForward
        else -> FlashScreenTransition.TabBackward
    }

    /**
     * True when the top of [entries] is a conversation that was reached from the Hub tab (open-items tracker H-16): walking down
     * through any conversations stacked on each other, the first other entry is [FlashDestination.Hub]. Two-pane hosts then keep
     * the Hub as the list pane next to the chat, so opening a colleague does not swap the Hub for the chat list, and Back lands on
     * the Hub exactly as it was.
     */
    fun conversationOpenedFromHub(entries: List<FlashBackStackState>, hubEnrolled: Boolean): Boolean {
        if (!hubEnrolled || entries.lastOrNull()?.destination != FlashDestination.Conversation) return false
        return entries.lastOrNull { it.destination != FlashDestination.Conversation }?.destination == FlashDestination.Hub
    }

    /**
     * Which tab the shell bar / rail / sidebar highlights for [entries]. A tab root highlights
     * itself; a conversation highlights Chats (unchanged behaviour); any other pushed destination
     * (Transfers while enrolled) highlights the nearest tab root beneath it, else Chats.
     */
    fun shellTab(entries: List<FlashBackStackState>, hubEnrolled: Boolean): FlashDestination {
        val top = entries.lastOrNull()?.destination ?: return HOME_TAB
        return when {
            top == FlashDestination.Conversation ->
                if (conversationOpenedFromHub(entries, hubEnrolled)) FlashDestination.Hub else FlashDestination.ChatList
            isTabRoot(top, hubEnrolled) -> top
            else -> entries.lastOrNull { isTabRoot(it.destination, hubEnrolled) }?.destination ?: HOME_TAB
        }
    }

    /**
     * Rewrites a stack so it is valid for the CURRENT enrolment (UI-058). Total: never throws,
     * never returns an empty list, never returns an invalid entry, never exceeds [MAX_STACK_DEPTH],
     * idempotent, and returns [entries] itself when nothing had to change.
     *
     * - Invalid entries are dropped (as the saver always did).
     * - Not enrolled: every [FlashDestination.Hub] entry is removed; if Hub was the root, Chats
     *   becomes the root so the stack still starts at a tab.
     * - Enrolled: Transfers is no longer a tab root, so a stack that STARTS with it becomes
     *   Chats + Transfers (the user stays on Transfers; back returns to Chats).
     * - Consecutive duplicates created by the above collapse into one entry.
     */
    fun normalised(
        entries: List<FlashBackStackState>,
        hubEnrolled: Boolean,
    ): List<FlashBackStackState> {
        var result = entries.filter { it.isValid() }
        val chatsRoot = FlashBackStackState(FlashDestination.ChatList)
        if (hubEnrolled) {
            if (result.firstOrNull()?.destination == FlashDestination.Transfers) {
                result = listOf(chatsRoot) + result
            }
        } else {
            val rootWasHub = result.firstOrNull()?.destination == FlashDestination.Hub
            result = result.filter { it.destination != FlashDestination.Hub }
            if (rootWasHub) result = listOf(chatsRoot) + result
        }
        result = result.filterIndexed { index, entry -> index == 0 || entry != result[index - 1] }
        if (result.isEmpty()) result = listOf(chatsRoot)
        if (result.size > MAX_STACK_DEPTH) {
            result = listOf(result.first()) + result.takeLast(MAX_STACK_DEPTH - 1)
        }
        return if (result == entries) entries else result
    }

    /**
     * UI-034 / AD-3: In two-pane mode, system back / Escape clears the detail selection
     * (the list stays, the detail returns to placeholder) rather than popping the whole navigation stack.
     * In single-pane mode, back pops to the chat list.
     */
    fun shouldClearSelectionOnBack(
        currentDestination: FlashDestination,
        isTwoPane: Boolean,
    ): Boolean = isTwoPane && currentDestination == FlashDestination.Conversation
}

/**
 * Navigation state holder (UI-033).
 *
 * The stack is ONE immutable list held in [mutableStateOf], so every operation is a single
 * atomic snapshot write that Compose can observe. This is load-bearing: while the stack lived
 * in a plain `mutableListOf`, `navigate`/`back`/`selectTab` mutated invisibly — chat rows and
 * bottom-nav taps changed the stack but never recomposed, and `BackHandler(enabled = canGoBack)`
 * latched its first value forever. All decision logic still lives in the pure
 * [FlashNavigationMath] helpers, so it stays unit-testable without Compose.
 */
class FlashNavigationState internal constructor(
    initialEntries: List<FlashBackStackState>,
    initialHubEnrolled: Boolean = false,
) {

    constructor(initial: FlashDestination = FlashDestination.ChatList) :
        this(listOf(FlashBackStackState(initial)), false)

    /**
     * UI-058: whether the shell shows the Hub tab (in Transfers' slot). Only the host sets it, and
     * only once enrolment is KNOWN (the engine is ready); see [updateHubEnrolled].
     */
    var hubEnrolled: Boolean by mutableStateOf(initialHubEnrolled)
        private set

    /** The whole stack, root first. Read by tests and by the saver; mutated only in here. */
    var entries: List<FlashBackStackState> by mutableStateOf(
        FlashNavigationMath.normalised(initialEntries, initialHubEnrolled),
    )
        private set

    /** Current top-of-stack entry; never empty (root survives all operations). */
    val current: FlashBackStackState
        get() = entries.last()

    /** Number of retained entries, root included. */
    val stackSize: Int
        get() = entries.size

    /** The tab the shell bar / rail / sidebar highlights now (see [FlashNavigationMath.shellTab]). */
    val shellTab: FlashDestination
        get() = FlashNavigationMath.shellTab(entries, hubEnrolled)

    /** The open conversation was reached from the Hub (see [FlashNavigationMath.conversationOpenedFromHub]). */
    val conversationOpenedFromHub: Boolean
        get() = FlashNavigationMath.conversationOpenedFromHub(entries, hubEnrolled)

    /**
     * True when [back] will consume the press: either an entry sits above the root, or we are
     * parked on a non-home tab and back should return to [FlashNavigationMath.HOME_TAB].
     */
    val canGoBack: Boolean
        get() = entries.size > 1 || current.destination != FlashNavigationMath.HOME_TAB

    /** Pushes [destination]; see [FlashNavigationMath.pushed] for the guards. Hub is ignored when not enrolled. */
    fun navigate(
        destination: FlashDestination,
        conversationId: String? = null,
        targetMessageId: String? = null,
    ) {
        if (destination == FlashDestination.Hub && !hubEnrolled) return
        val target = targetMessageId?.takeIf {
            destination == FlashDestination.Conversation && it.isNotBlank()
        }
        entries = FlashNavigationMath.pushed(
            entries,
            FlashBackStackState(destination, conversationId, target),
        )
    }

    /**
     * Opens the transfers list from any entry point (notification, shortcut, share, top-bar icon).
     * Not enrolled: Transfers is a tab, so this selects it. Enrolled: it is pushed on the current
     * stack (a repeat while already open is ignored by the push guard).
     */
    fun openTransfers() {
        if (hubEnrolled) navigate(FlashDestination.Transfers) else selectTab(FlashDestination.Transfers)
    }

    /**
     * Applies a changed enrolment: rewrites the stack so it is valid for the new tab set (Hub
     * entries vanish on un-enrol, a Transfers root becomes Chats + Transfers on enrol). No-op when
     * unchanged. Hosts call this only once enrolment is known, never from a not-yet-ready default.
     */
    fun updateHubEnrolled(enrolled: Boolean) {
        if (enrolled == hubEnrolled) return
        hubEnrolled = enrolled
        entries = FlashNavigationMath.normalised(entries, enrolled)
    }

    /**
     * Resolves back in three steps: pop a pushed entry, else fall back to the home tab, else
     * return false so the host does not consume the press and the system exits the app.
     */
    fun back(): Boolean {
        if (entries.size > 1) {
            entries = FlashNavigationMath.popped(entries)
            return true
        }
        if (current.destination != FlashNavigationMath.HOME_TAB) {
            selectTab(FlashNavigationMath.HOME_TAB)
            return true
        }
        return false
    }

    /**
     * UI-046: switches the active shell tab by REPLACING the whole stack with a single
     * root entry — tabs are shell-level state, not pushed destinations (docs/ui-page-plan.md).
     * Non-tab destinations are ignored; re-selecting the current tab writes a structurally equal
     * list, which snapshot state treats as no change.
     */
    fun selectTab(destination: FlashDestination) {
        if (!FlashNavigationMath.isTabRoot(destination, hubEnrolled)) return
        entries = listOf(FlashBackStackState(destination))
    }

    /**
     * Two-pane hosts: taps on the Chats tab, optionally restoring the chat that was open in the detail pane. The stack is
     * REPLACED with Chats (+ that conversation), never pushed onto the current tab: pushing a conversation on top of the Hub
     * made [conversationOpenedFromHub] true, so the Hub stayed in the list pane and highlighted while the user was asking for
     * Chats.
     */
    fun selectChatsTab(restoreConversationId: String? = null) {
        val root = FlashBackStackState(FlashDestination.ChatList)
        entries = if (restoreConversationId.isNullOrBlank()) {
            listOf(root)
        } else {
            listOf(root, FlashBackStackState(FlashDestination.Conversation, restoreConversationId))
        }
    }
}

private const val ENTRY_SEPARATOR = '|'

/** Saver marker entry carrying the enrolment the saved stack was valid for (no destination name starts with '@'). */
internal const val HUB_MARKER_PREFIX = "@hubEnrolled|"

/**
 * Survives rotation and process death by encoding each entry as
 * `DestinationName|conversationId|targetMessageId` (the target is empty for ordinary entries).
 * Unknown or invalid entries are dropped on restore rather than crashing the shell, and a
 * two-field entry saved by an older build still restores (empty target).
 */
val FlashNavigationStateSaver: Saver<FlashNavigationState, Any> =
    listSaver<FlashNavigationState, String>(
        save = { state ->
            listOf("$HUB_MARKER_PREFIX${if (state.hubEnrolled) "1" else "0"}") +
                state.entries.map {
                    "${it.destination.name}$ENTRY_SEPARATOR${it.conversationId ?: ""}$ENTRY_SEPARATOR${it.targetMessageId ?: ""}"
                }
        },
        restore = { encoded ->
            val enrolled = encoded.firstOrNull { it.startsWith(HUB_MARKER_PREFIX) }
                ?.removePrefix(HUB_MARKER_PREFIX) == "1"
            FlashNavigationState(
                encoded.filterNot { it.startsWith(HUB_MARKER_PREFIX) }.mapNotNull(::decodeNavigationEntry),
                enrolled,
            )
        },
    )

internal fun decodeNavigationEntry(raw: String): FlashBackStackState? {
    val separator = raw.indexOf(ENTRY_SEPARATOR)
    if (separator <= 0) return null
    val destination = FlashDestination.entries
        .firstOrNull { it.name == raw.substring(0, separator) }
        ?: return null
    val rest = raw.substring(separator + 1).split(ENTRY_SEPARATOR, limit = 2)
    val conversationId = rest.getOrNull(0)?.takeIf { it.isNotBlank() }
    val targetMessageId = rest.getOrNull(1)?.takeIf { it.isNotBlank() }
    return FlashBackStackState(destination, conversationId, targetMessageId).takeIf { it.isValid() }
}

/** Remembers a [FlashNavigationState] across recomposition, rotation and process death. */
@Composable
fun rememberFlashNavigationState(): FlashNavigationState =
    rememberSaveable(saver = FlashNavigationStateSaver) { FlashNavigationState() }

/**
 * Bounded LRU key tracker for retaining recent conversation state (such as `LazyListState` inside
 * a `SaveableStateHolder`) without unbounded memory growth.
 */
class FlashRecentKeyCache(
    val maxEntries: Int = DEFAULT_MAX_RECENT_CONVERSATIONS,
) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
    }

    private val order = ArrayDeque<String>()

    /**
     * Marks [key] as most-recently used and returns the oldest evicted key when capacity is
     * exceeded, or null otherwise.
     */
    fun touch(key: String): String? {
        order.remove(key)
        order.addLast(key)
        return if (order.size > maxEntries) order.removeFirst() else null
    }

    /** Removes [key] if present (e.g., when a conversation is deleted). */
    fun remove(key: String): Boolean = order.remove(key)

    /** Ordered oldest-to-newest snapshot for diagnostics and testing. */
    fun snapshot(): List<String> = order.toList()

    companion object {
        const val DEFAULT_MAX_RECENT_CONVERSATIONS = 8
    }
}

/** GPU-composited layer transform produced by [FlashScreenTransitionMath]. */
data class FlashLayerTransform(
    val translationXFraction: Float = 0f,
    val alpha: Float = 1f,
    val zIndex: Float = 0f,
)

/** Pure transition geometry and alpha math for [FlashAnimatedScreen] (unit-testable without Compose). */
object FlashScreenTransitionMath {

    fun layerTransform(
        transition: FlashScreenTransition,
        fraction: Float,
        isIncoming: Boolean,
        isRtl: Boolean,
        reduceMotion: Boolean,
    ): FlashLayerTransform {
        val p = fraction.coerceIn(0f, 1f)
        if (reduceMotion || transition == FlashScreenTransition.None) {
            return if (isIncoming) {
                FlashLayerTransform(translationXFraction = 0f, alpha = 1f, zIndex = 1f)
            } else {
                FlashLayerTransform(translationXFraction = 0f, alpha = 0f, zIndex = 0f)
            }
        }
        val rtlSign = if (isRtl) -1f else 1f
        return when (transition) {
            FlashScreenTransition.Push -> {
                if (isIncoming) {
                    val easedSlide = FlashMotion.Standard.transform(p)
                    val easedFade = FlashMotion.Decelerate.transform(p)
                    FlashLayerTransform(
                        translationXFraction = FlashMotion.ScreenSlide * rtlSign * (1f - easedSlide),
                        alpha = easedFade,
                        zIndex = 1f,
                    )
                } else {
                    val easedExit = FlashMotion.Accelerate.transform(p)
                    FlashLayerTransform(
                        translationXFraction = -FlashMotion.ScreenSlide * rtlSign * easedExit,
                        alpha = 1f - easedExit,
                        zIndex = 0f,
                    )
                }
            }
            FlashScreenTransition.Pop -> {
                if (isIncoming) {
                    val easedSlide = FlashMotion.Standard.transform(p)
                    val easedFade = FlashMotion.Decelerate.transform(p)
                    FlashLayerTransform(
                        translationXFraction = -FlashMotion.ScreenSlide * rtlSign * (1f - easedSlide),
                        alpha = easedFade,
                        zIndex = 0f,
                    )
                } else {
                    val easedExit = FlashMotion.Accelerate.transform(p)
                    FlashLayerTransform(
                        translationXFraction = FlashMotion.ScreenSlide * rtlSign * easedExit,
                        alpha = 1f - easedExit,
                        zIndex = 1f,
                    )
                }
            }
            FlashScreenTransition.TabForward, FlashScreenTransition.TabBackward -> {
                val dir = if (transition == FlashScreenTransition.TabForward) 1f else -1f
                if (isIncoming) {
                    val easedSlide = FlashMotion.Standard.transform(p)
                    val easedFade = FlashMotion.Decelerate.transform(p)
                    FlashLayerTransform(
                        translationXFraction = FlashMotion.TabSlide * dir * rtlSign * (1f - easedSlide),
                        alpha = easedFade,
                        zIndex = 1f,
                    )
                } else {
                    val easedSlide = FlashMotion.Accelerate.transform(p)
                    val fadeP = (p / 0.67f).coerceIn(0f, 1f)
                    val easedFade = FlashMotion.Accelerate.transform(fadeP)
                    FlashLayerTransform(
                        translationXFraction = -FlashMotion.TabSlide * dir * rtlSign * easedSlide,
                        alpha = 1f - easedFade,
                        zIndex = 0f,
                    )
                }
            }
            FlashScreenTransition.None -> FlashLayerTransform(0f, if (isIncoming) 1f else 0f, 0f)
        }
    }

    fun predictiveBackTransform(
        backProgress: Float,
        isForeground: Boolean,
        isRtl: Boolean,
        reduceMotion: Boolean,
    ): FlashLayerTransform {
        val p = backProgress.coerceIn(0f, 1f)
        if (reduceMotion || p <= 0f) {
            return if (isForeground) {
                FlashLayerTransform(translationXFraction = 0f, alpha = 1f, zIndex = 1f)
            } else {
                FlashLayerTransform(translationXFraction = 0f, alpha = 0f, zIndex = 0f)
            }
        }
        val rtlSign = if (isRtl) -1f else 1f
        return if (isForeground) {
            FlashLayerTransform(
                translationXFraction = FlashMotion.ScreenSlide * rtlSign * p,
                alpha = (1f - 0.18f * p).coerceIn(0f, 1f),
                zIndex = 1f,
            )
        } else {
            FlashLayerTransform(
                translationXFraction = -FlashMotion.ScreenSlide * 0.4f * rtlSign * (1f - p),
                alpha = (0.75f + 0.25f * p).coerceIn(0f, 1f),
                zIndex = 0f,
            )
        }
    }
}

private fun Modifier.flashScreenLayer(
    ultraLowUi: Boolean,
    transformProvider: () -> FlashLayerTransform,
): Modifier = if (ultraLowUi) {
    this
} else {
    this.graphicsLayer {
        val t = transformProvider()
        translationX = size.width * t.translationXFraction
        alpha = t.alpha
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }
}

private fun Modifier.flashInactiveIsolation(isolated: Boolean): Modifier =
    if (!isolated) {
        this
    } else {
        this
            .semantics { hideFromAccessibility() }
            .focusProperties { canFocus = false }
    }

/**
 * Screen-level transition host (UI-033 / P1-2) that keeps visited root tabs alive in memory
 * instead of tearing down outgoing tabs on every switch, while playing GPU-composited slide/fade
 * transitions driven by UI-037 motion tokens and [FlashNavigationMath.transitionFor].
 *
 * - Visited root tabs stay mounted in retained slots with [SaveableStateProvider], lifecycle
 *   pausing when inactive ([FlashRetainedSlotLifecycle]), zero layout/draw cost when settled off
 *   screen, and accessibility/focus isolation (`hideFromAccessibility` + `canFocus = false`).
 * - Non-tab pushed screens (e.g. Conversation) ride above the tab layer without disposing the
 *   underlying tabs and support optional interactive [predictiveBackProgress] previewing
 *   [backPreviewState].
 */
@Composable
fun FlashAnimatedScreen(
    targetState: FlashBackStackState,
    modifier: Modifier = Modifier,
    hubEnrolled: Boolean = false,
    backPreviewState: FlashBackStackState? = null,
    predictiveBackProgress: Float = 0f,
    content: @Composable (FlashBackStackState) -> Unit,
) {
    val motion = FlashTheme.motion
    val ultraLowUi = FlashTheme.ultraLowUi
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val saveableStateHolder = rememberSaveableStateHolder()

    var previousTarget by remember { mutableStateOf(targetState) }
    var animatingTarget by remember { mutableStateOf(targetState) }
    val progress = remember { Animatable(1f) }
    var lastDragProgress by remember { mutableFloatStateOf(0f) }

    val clampedDrag = predictiveBackProgress.coerceIn(0f, 1f)
    SideEffect {
        if (clampedDrag > 0f && !motion.reduceMotion) {
            lastDragProgress = clampedDrag
        }
    }

    val pendingTransition = remember(previousTarget, targetState, hubEnrolled) {
        FlashNavigationMath.transitionFor(previousTarget, targetState, hubEnrolled)
    }
    val hasActiveTransition = previousTarget != targetState &&
        !motion.reduceMotion &&
        pendingTransition != FlashScreenTransition.None

    val startPForPending = remember(targetState, pendingTransition) {
        if (pendingTransition == FlashScreenTransition.Pop && lastDragProgress > 0f) {
            lastDragProgress.coerceIn(0f, 0.95f)
        } else {
            0f
        }
    }

    LaunchedEffect(targetState, hubEnrolled, motion.reduceMotion) {
        if (targetState == previousTarget) return@LaunchedEffect
        val transition = FlashNavigationMath.transitionFor(previousTarget, targetState, hubEnrolled)
        if (motion.reduceMotion || transition == FlashScreenTransition.None) {
            previousTarget = targetState
            animatingTarget = targetState
            lastDragProgress = 0f
            progress.snapTo(1f)
            UiScrollGovernor.onTransitionChanged(false)
            return@LaunchedEffect
        }
        val startP = startPForPending
        lastDragProgress = 0f
        val remainingDuration = ((1f - startP) * motion.slowMillis).toInt().coerceAtLeast(1)
        UiScrollGovernor.onTransitionChanged(true)
        try {
            progress.snapTo(startP)
            animatingTarget = targetState
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = remainingDuration, easing = LinearEasing),
            )
            previousTarget = targetState
        } finally {
            previousTarget = targetState
            animatingTarget = targetState
            UiScrollGovernor.onTransitionChanged(false)
        }
    }

    val draggingBack = !hasActiveTransition &&
        clampedDrag > 0f &&
        !motion.reduceMotion &&
        backPreviewState != null &&
        backPreviewState != targetState

    LaunchedEffect(draggingBack, hasActiveTransition, clampedDrag) {
        if (draggingBack) {
            UiScrollGovernor.onTransitionChanged(true)
        } else if (!hasActiveTransition) {
            UiScrollGovernor.onTransitionChanged(false)
            if (clampedDrag == 0f) {
                lastDragProgress = 0f
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose { UiScrollGovernor.onTransitionChanged(false) }
    }

    val tabOrder = remember(hubEnrolled) { FlashNavigationMath.tabOrder(hubEnrolled) }
    val tabSet = remember(tabOrder) { tabOrder.toSet() }

    var retainedTabs by remember {
        mutableStateOf(
            if (targetState.destination in tabSet) setOf(targetState.destination) else emptySet(),
        )
    }

    val outgoingState = if (hasActiveTransition) previousTarget else null
    val previewEntry = if (draggingBack) backPreviewState else null

    val effectiveRetainedTabs = remember(
        retainedTabs,
        tabSet,
        targetState.destination,
        outgoingState?.destination,
        previewEntry?.destination,
    ) {
        buildSet {
            addAll(retainedTabs.intersect(tabSet))
            if (targetState.destination in tabSet) add(targetState.destination)
            outgoingState?.destination?.let { if (it in tabSet) add(it) }
            previewEntry?.destination?.let { if (it in tabSet) add(it) }
        }
    }
    SideEffect {
        if (retainedTabs != effectiveRetainedTabs) {
            retainedTabs = effectiveRetainedTabs
        }
    }

    fun currentFraction(): Float =
        if (animatingTarget == targetState) progress.value else startPForPending

    Box(modifier = modifier) {
        // 1. Retained root tab slots — stay alive in composition memory across switches and pushes.
        tabOrder.forEach { tab ->
            if (tab !in effectiveRetainedTabs) return@forEach
            key(tab) {
                val isIncoming = targetState.destination == tab
                val isOutgoing = outgoingState?.destination == tab
                val isBackPreview = previewEntry?.destination == tab
                val isVisible = isIncoming || isOutgoing || isBackPreview
                val isActiveTarget = isIncoming && !hasActiveTransition && !draggingBack

                val slotEntry = when {
                    isIncoming -> targetState
                    isOutgoing -> outgoingState!!
                    isBackPreview -> previewEntry!!
                    else -> FlashBackStackState(tab)
                }

                val slotZIndex = when {
                    isVisible && hasActiveTransition -> FlashScreenTransitionMath.layerTransform(
                        transition = pendingTransition,
                        fraction = currentFraction(),
                        isIncoming = isIncoming,
                        isRtl = isRtl,
                        reduceMotion = motion.reduceMotion,
                    ).zIndex
                    isVisible && draggingBack -> FlashScreenTransitionMath.predictiveBackTransform(
                        backProgress = clampedDrag,
                        isForeground = isIncoming,
                        isRtl = isRtl,
                        reduceMotion = motion.reduceMotion,
                    ).zIndex
                    isIncoming -> 1f
                    else -> 0f
                }

                val slotModifier = Modifier
                    .zIndex(slotZIndex)
                    .then(
                        if (!isVisible) {
                            Modifier.layout { _, _ -> layout(0, 0) {} }
                        } else if (hasActiveTransition) {
                            Modifier
                                .fillMaxSize()
                                .flashScreenLayer(ultraLowUi) {
                                    FlashScreenTransitionMath.layerTransform(
                                        transition = pendingTransition,
                                        fraction = currentFraction(),
                                        isIncoming = isIncoming,
                                        isRtl = isRtl,
                                        reduceMotion = motion.reduceMotion,
                                    )
                                }
                        } else if (draggingBack) {
                            Modifier
                                .fillMaxSize()
                                .flashScreenLayer(ultraLowUi) {
                                    FlashScreenTransitionMath.predictiveBackTransform(
                                        backProgress = clampedDrag,
                                        isForeground = isIncoming,
                                        isRtl = isRtl,
                                        reduceMotion = motion.reduceMotion,
                                    )
                                }
                        } else {
                            Modifier.fillMaxSize()
                        },
                    )
                    .flashInactiveIsolation(isolated = !isActiveTarget)

                Box(modifier = slotModifier) {
                    FlashRetainedSlotLifecycle(active = isIncoming) {
                        saveableStateHolder.SaveableStateProvider(tab.name) {
                            content(slotEntry)
                        }
                    }
                }
            }
        }

        // 2. Non-tab pushed screens (e.g. Conversation, or Transfers when enrolled).
        val pushedEntries = remember(targetState, outgoingState, previewEntry, tabSet) {
            buildList {
                if (outgoingState != null && outgoingState.destination !in tabSet) {
                    add(outgoingState to false)
                }
                if (previewEntry != null && previewEntry.destination !in tabSet && previewEntry != targetState) {
                    add(previewEntry to false)
                }
                if (targetState.destination !in tabSet) {
                    add(targetState to true)
                }
            }
        }

        pushedEntries.forEach { (entry, isTarget) ->
            val slotKey = "${entry.destination.name}|${entry.conversationId ?: ""}"
            key(slotKey) {
                val isIncoming = isTarget
                val isActiveTarget = isIncoming && !hasActiveTransition && !draggingBack
                val slotZIndex = when {
                    hasActiveTransition -> FlashScreenTransitionMath.layerTransform(
                        transition = pendingTransition,
                        fraction = currentFraction(),
                        isIncoming = isIncoming,
                        isRtl = isRtl,
                        reduceMotion = motion.reduceMotion,
                    ).zIndex
                    draggingBack -> FlashScreenTransitionMath.predictiveBackTransform(
                        backProgress = clampedDrag,
                        isForeground = isIncoming,
                        isRtl = isRtl,
                        reduceMotion = motion.reduceMotion,
                    ).zIndex
                    isIncoming -> 1f
                    else -> 0f
                }

                val pushedModifier = Modifier
                    .fillMaxSize()
                    .zIndex(slotZIndex)
                    .then(
                        if (hasActiveTransition) {
                            Modifier.flashScreenLayer(ultraLowUi) {
                                FlashScreenTransitionMath.layerTransform(
                                    transition = pendingTransition,
                                    fraction = currentFraction(),
                                    isIncoming = isIncoming,
                                    isRtl = isRtl,
                                    reduceMotion = motion.reduceMotion,
                                )
                            }
                        } else if (draggingBack) {
                            Modifier.flashScreenLayer(ultraLowUi) {
                                FlashScreenTransitionMath.predictiveBackTransform(
                                    backProgress = clampedDrag,
                                    isForeground = isIncoming,
                                    isRtl = isRtl,
                                    reduceMotion = motion.reduceMotion,
                                )
                            }
                        } else {
                            Modifier
                        },
                    )
                    .flashInactiveIsolation(isolated = !isActiveTarget)

                Box(modifier = pushedModifier) {
                    FlashRetainedSlotLifecycle(active = isIncoming) {
                        content(entry)
                    }
                }
            }
        }
    }
}

