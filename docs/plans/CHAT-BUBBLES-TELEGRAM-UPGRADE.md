# Chat Bubbles and Overflow Menu Upgrade Plan (Telegram-level polish, Flash identity)

Status: **PLANNED** (written 2026-12-01, nothing implemented). Authored read-only from the current code.
The comparison with Telegram in this file comes **from memory and is unverified**. Phase 0 must verify it
against Telegram's source before any design is final (AGENTS.md §34).
Audience: an implementing agent that may be a **less capable model**. Follow this file literally. Do not
skip a step, do not "simplify", do not mark anything done without its evidence (section 9).

Owner request (2026-12-01): *"I want us to copy or improve our chat bubbles like Telegram."*
Second owner request (2026-12-01): *"a perfect replication of the Telegram chat screen's three dots at the top for more
options: size, the way it springs, animation and motion."* That is item **M1** (Phases 9-10). It is a **PARITY** item:
it follows `docs/plans/TELEGRAM-PARITY-STANDARD.md` in full, including the measured tolerances and the owner sign-off.
"Copy" here means **match the quality and the behaviour**, not clone the look. AGENTS.md §34 forbids blind
cloning of Telegram and any use of its source code or assets. Flash keeps its own identity: shapes, palette,
motion tokens, icons.

---------------------------------------------------------------------------------------------------

## 0. Rules for the implementing agent (read first)

1. Read `AGENTS.md` §4, §6-§10, §22, §28, §34, §36 and §37. Also read
   `docs/ui/flash-premium-chat-ui-implementation.md`, `docs/ui/ui-research-index.md`,
   `docs/ui/message-bubble.md`, `docs/ui/performance.md`, and ADR-377 (viewport wash) and ADR-379 (motion) in
   `docs/decisions.md`.
2. Every Gradle command goes through `tools\flash-gradle.cmd` (never `gradlew`). On this PC set `FLASH_JDK` first
   (`E:\AndroidDev\Gradle\jdks\jetbrains_s_r_o_-21-amd64-windows.2`).
3. **Research before design, design before code (§34).** Phase 0 is mandatory. No bubble code changes until
   `docs/ui/message-bubble.md` has the new section marked **DESIGNED**.
4. **No Telegram code, assets or exact values copied.** You may read Telegram's open source to learn *what* it does
   and *why*. Write every Flash value from Flash tokens and record the reason. Telegram's apps are GPL-2.0; copying
   code would make Flash a derivative work.
   **Exception, owner 2026-12-01: PARITY items (M1).** For M1 the *measured* geometry and motion values are the
   target, recorded as Flash tokens with `Parity: measured in EXP-NNN`, exactly as
   `docs/plans/TELEGRAM-PARITY-STANDARD.md` §0 says. Code and assets are still never copied.
5. **Work phase by phase, in order.** Do not start phase N+1 until phase N passes its acceptance criteria (section 8)
   and the triple check (section 7). Each phase is one commit and can be reverted on its own.
6. **Never weaken, delete or skip an existing test to get green.** Bubble height changes will move layout tests
   (album math, DT-05 scroll anchor). If one fails, find out why. Only update an expected value when the new value
   is intended and explained, and name the test in the commit message.
7. **Never invent an API.** Every symbol named here was checked on 2026-12-01, but code moves. Open the file and
   confirm before editing. Check current Compose API docs for anything touching `Layout`, `TextLayoutResult`,
   `combinedClickable` or `Shape` (§13).
8. **Performance is part of correctness.** Every phase obeys section 5.4. A change that makes scrolling janky is a
   failed phase, even if it looks better.
9. **No scope expansion.** Items 8-10 in section 2.3 are out of scope. If you think something else is needed, write
   it under "Proposed follow-ups" in `logs/progress.md`. Do not build it.
10. If you are stuck for more than two attempts on one problem, stop. Write it in `logs/errors.md` as
    `Status: OPEN` with the exact error text and what you tried, then report. Do not guess.
11. Record work per AGENTS.md: `logs/progress.md`, `logs/errors.md`, `docs/decisions.md` (one ADR for the bubble
    upgrade, amended per phase), `docs/testing/TEST-BACKLOG.md` (`BUB-*`), `logs/handoff.md`.

---------------------------------------------------------------------------------------------------

## 1. Verified current behaviour (facts, with locations)

| # | Fact | Where |
|---|------|-------|
| F1 | `FlashMessageBubble.kt` is about 1,260 lines and holds the bubble, its text body, timestamp row, failed-retry row and radio delivery line. | `ui/chat/src/commonMain/.../FlashMessageBubble.kt` |
| F2 | `bubbleShapeFor(...)` (~1226): with `minimalChrome` every bubble uses `bubbleGrouped`. Otherwise `SINGLE` and `BOTTOM` use the tailed shape and `TOP`/`MIDDLE` use `bubbleGrouped`. All grouped corners are the **same** 20 dp radius, so a run of bubbles does not visually merge. | `FlashMessageBubble.kt` ~1226 |
| F3 | `FlashShapes`: radii 2/4/8/12/16/20/22/24 dp; `bubbleGrouped = RoundedCornerShape(radius20)`; the tailed shapes are `FlashBubbleShape(outgoing)`, a custom `Shape` that draws a concave cubic tail and mirrors in RTL; `bubbleTailSize = 8.dp`. | `ui/theme/src/commonMain/.../FlashShapes.kt` |
| F4 | `FlashBubbleShape` returns `Outline.Generic`, which clips with a path (slower). `RoundedCornerShape` returns `Outline.Rounded`, which takes the fast clip path. | `FlashShapes.kt` |
| F5 | The text body (~818-840) is `FlashText(message.text, typography.bodyDefault, bodyColor)`, or a highlighted string from `buildHighlightedMessageText` while searching. An invite card is added when `FlashGroupInviteJoinMath.extractInviteUrl` finds a link. There is no other link handling. | `FlashMessageBubble.kt` ~818-840 |
| F6 | The timestamp row is a separate line under the text: `FlashMessageTimestampRow(Modifier.align(Alignment.End).padding(top = FlashSpacing.space2), ...)` (~953). A short message therefore costs a full extra line of height. The ultra-low variant is `FlashMessageTimestampRowUltraLow` (~517). | `FlashMessageBubble.kt` ~840-960, ~517 |
| F7 | The bubble's width is constrained without `SubcomposeLayout` on purpose (comment ~112-131). Keep it that way. | `FlashMessageBubble.kt` ~112-131 |
| F8 | Gestures: `combinedClickable` (~698). `onClick` toggles selection only in selection mode. `onLongClick` runs `haptics(FlashHaptic.Confirm)` then `onOpenActions()`. A desktop `pointerInput` (right-click) follows. A second `combinedClickable` is at ~389. There is **no** double-tap on bubbles; the only double-tap in the chat UI is in `FlashMediaViewer.kt:1211`. | `FlashMessageBubble.kt` ~389, ~698 |
| F9 | Group sender header (~935-950): `FlashAvatar(seed = message.senderName)` and the name coloured `accent ?: colors.chatTextUsername`, so every sender's name is the same colour. | `FlashMessageBubble.kt` ~935-950 |
| F10 | The avatar colour is chosen by `abs(seed.hashCode().toLong()) % colors.avatarPaletteBackgrounds.size`, with matching `avatarPaletteForegrounds`. | `ui/theme/.../avatar/FlashAvatar.kt:35` |
| F11 | `FlashQuotedReplyCard(quotedReply, isParentOutgoing, onJumpToMessage, modifier, accentBar: Color? = null, accentSender: Color? = null)` already accepts per-sender colours, and today nobody passes them per sender. | `ui/chat/.../FlashQuotedReplyCard.kt:82` |
| F12 | Reactions are drawn below the bubble by `FlashReactionsDock` (~323). | `FlashMessageBubble.kt` ~323 |
| F13 | `FlashMessageGroupPosition` (`SINGLE`/`TOP`/`MIDDLE`/`BOTTOM`) is computed in the list; the day separator is `FlashDaySeparator` (~657). | core messaging models; `ui/chat/.../FlashMessageList.kt` ~469, ~657 |
| F14 | Outgoing bubbles can carry the shared viewport wash (ADR-377). It is drawn by one shader for the whole list; the bubble shape is its clip. | ADR-377; `FlashBubbleGradientMath` |
| F15 | `FlashMessageUi` has no `isEdited`, `forwardedFrom` or link-preview field. | core messaging UI model |
| F16 | `FlashPalette` is internal to `:ui:theme`; colours reach `:ui:chat` only through `FlashColors`. | `FlashConversationAccentMath.kt:54` note |
| F17 | The conversation ⋮ menu is Material3 `DropdownMenu` + `DropdownMenuItem` (imports :14-15, call :118): fixed `widthIn(min = 252.dp, max = 252.dp)` (:122), `RoundedCornerShape(FlashShapes.radius16)` (:116), `offset = DpOffset(0.dp, FlashSpacing.space4)` (:129), `tonalElevation = 4.dp`, `shadowElevation = 8.dp` (:132-133), a `HorizontalDivider` before the first destructive item (:137-138), press scale 0.97 with `springSnappySpec()` (:151) and `haptics(FlashHaptic.Tick)` on select (:172). The open/close animation is M3's built-in one; Flash controls none of it. This violates AGENTS.md §34 ("no default Material ... as finished chat UI"). | `ui/chat/.../FlashConversationMenu.kt` (190 lines) |
| F18 | Items and their order come from `FlashConversationMenuMath.directItems` / `groupItems` and the enum `FlashConversationMenuItem(label, icon, isDestructive)` (destructive: Revoke trust :89, Clear conversation :91, Leave group :97). M1 does not change which items exist. | `FlashConversationMenu.kt` |
| F19 | Call site: `FlashConversationMenu(...)` at `FlashConversationScreen.kt:991`, inside `FlashChatHeader(onMenuClick = ..., menuContent = ...)`. The header draws the ⋮ button with `FlashHeaderIconButton(onClick = onMenuClick, description = "Conversation menu")` and calls `menuContent()` right after it. | `FlashChatHeader.kt:73, :88, :387-390` |
| F20 | Precedent for a Flash-owned popup: `FlashMessageContextMenu` renders **in-screen** as the last child of the conversation (not a `Dialog`) with a staggered spring entrance (`animateFloatAsState` + `springSnappySpec()`). | `FlashMessageContextMenu.kt:82-127, :243-300` |
| F21 | Motion tokens: Snappy spring damping 0.85 / stiffness 600, Default 0.90 / 400, Gentle 1.00 / 280. None of them is a measured Telegram value. | `ui/theme/.../FlashMotion.kt:455-460` |
| F22 | Five other M3 `DropdownMenu` users exist: `FlashChatListRow.kt:176`, `FlashChatListSelectionBar.kt:159`, `FlashChatListTopBar.kt:159`, `FlashGroupMembersSheet.kt:552`, `FlashNearbyScreen.kt:1188`. Only Phase 10 (M2) may touch them. | `ui/chat/...` |
| F23 | `:benchmark` has Macrobenchmark journeys (`FlashBenchmarkJourneys.kt`: shell ready, tab scroll, seeded conversation scroll). There is no menu journey. | `benchmark/src/main/java/.../benchmark/` |

Re-verify each row before relying on it (rule 7).

---------------------------------------------------------------------------------------------------

## 2. Target behaviour (the contract)

### 2.1 In scope (this plan)

| Item | What the user sees |
|------|--------------------|
| B1 Grouped corners | A run of messages from one sender reads as one block: the corners **between** bubbles on the sender's side are small, the outer corners stay large, and only the last bubble of the run has the tail. Mirrored for outgoing and RTL. |
| B2 Inline time | The time and delivery ticks sit on the **last line of text** when that line leaves room, instead of on their own line. Otherwise they go on a new line, right-aligned, as today. |
| B3 Large emoji | A message of 1-3 emoji and nothing else renders larger, with **no bubble background**, and its time on a small pill. |
| B4 Sender colours | In groups, each sender's name, and the bar of any reply quoting them, gets a stable colour from the avatar palette, readable in light and dark. |
| B5 Double-tap reaction | Double-tapping a bubble adds (or removes) the quick reaction, with the existing reaction feedback. Single tap and long-press behave as today. |
| B6 Links | URLs, e-mail addresses and phone numbers in text are styled as links and open on tap. Long-press on a link offers Copy. |
| B7 Reactions inside | When a bubble's reactions fit, they are drawn **inside** the bubble, before the time; otherwise they stay docked below as today. |
| M1 Overflow menu (PARITY) | Tapping ⋮ in the chat header opens a Flash-owned popup whose size, position, open and close motion, item stagger, press feedback, dismiss behaviour and responsiveness match Telegram Android's chat-header menu within the tolerances of `TELEGRAM-PARITY-STANDARD.md` §4. Same on desktop against Telegram Desktop. Flash's own colours, icons and items. |
| M2 Other menus (optional) | The five other ⋮-style menus (F22) use the M1 component, only after M1's owner sign-off (Q4 answered yes for anchored menus). |

### 2.2 Quality bar

- Scrolling a 2,000-message mixed chat stays smooth on the low-end test phone (section 5.4 numbers).
- `minimalChrome` and `ultraLowUi` keep working, with the simpler path described per phase.
- Accessibility: TalkBack reads the message, then the sender (groups), then the time and status; links are focusable
  actions; double-tap is not the only way to react.
- RTL, font scale 200 %, dark mode and the outgoing wash all render correctly.

### 2.3 Out of scope (do NOT build; they need data model or wire changes)

8. "Edited" label (needs an edit protocol), 9. forwarded-from header (needs `forwardedFrom` on the wire), 10. text
entities, markdown and spoilers (needs an entity format), plus link previews (need a fetch and privacy decision).
List them in the ADR as "future, needs protocol work".

Telegram customization features beyond bubbles are researched separately in
`docs/ui/telegram-customization-research.md`. Anything chosen from that research gets its own plan, not a phase here.

---------------------------------------------------------------------------------------------------

## 3. Design decisions

D1. **Research decides values; this plan decides structure.** The values below (6 dp, 1-3 emoji, sizes) are
    starting points. Phase 0 may change a value with a written reason. It may not change a decision without
    asking the owner.
D2. **Grouped corners use `RoundedCornerShape` with four radii** (fast `Outline.Rounded`). Only the bubble that
    carries the tail uses `FlashBubbleShape`. Add a `cornerRadius` parameter to the tailed shape for its own inner
    corner so a tailed `BOTTOM` bubble's top-side inner corner matches the small radius.
    Proposed: outer radius `radius20`, inner radius `FlashShapes.bubbleInnerRadius` (new token, starting value 6 dp).
D3. **Inline time uses one custom `Layout`** around the text and the meta row, measured from
    `TextLayoutResult` (`lineCount`, `getLineRight(last)`, and the paragraph direction for RTL). No
    `SubcomposeLayout` (F7). The text is measured once per constraint.
D4. **Emoji detection is a pure, tested function** `FlashEmojiOnly.count(text): Int?` that returns 1-3 for
    emoji-only text, otherwise null. It must handle ZWJ sequences, skin-tone modifiers, flags (regional indicator
    pairs), keycaps and variation selectors, and must treat digits, `#`, `*` and plain symbols as text. If no
    library is used, the grapheme splitting is written for these cases and tested; do not add a dependency without
    §3 justification.
D5. **Sender colour = avatar hash.** Reuse the exact `FlashAvatar` index formula through a new public function in
    `:ui:theme` (`FlashColors.senderColor(seed, isDark)`), never a copy, so the name, avatar and reply bar always
    agree. Clamp contrast against the incoming bubble colour to **at least 4.5:1** for the name text and 3:1 for
    the bar. The seed must be the **sender device id** if the model has it, otherwise the name (check what
    `FlashAvatar` is seeded with across the chat and use the same).
    **Owner decision 2026-12-01: a per-chat accent (ADR-375) takes precedence over sender colours.** In a chat with an
    accent, every sender name and reply bar uses the accent, with the same contrast clamp. Sender colours apply only
    in chats without an accent. Changing or clearing the accent updates visible names immediately.
D6. **Double-tap uses `combinedClickable(onDoubleClick = ...)`** only when the bubble is not in selection mode.
    Known cost: with `onDoubleClick` set, a single tap waits for the double-tap timeout. Today a single tap does
    nothing outside selection mode, so the delay is invisible there. In selection mode, `onDoubleClick` must be
    `null` so selection stays instant. **The quick reaction is 👍 (owner decision 2026-12-01).** Define it once as a
    constant (`FlashQuickReaction.EMOJI`); it is not a setting.
    - Double-tap toggles 👍 through the same repository call the picker uses: it adds 👍, or removes it if this user's
      reaction on the message is already 👍.
    - If the user already has a different reaction, follow the repository's existing rule for one or many reactions,
      exactly as the picker would for 👍. Read that rule; do not invent a new one.
    - Respect `PeerTrustPolicy.mayReact`.
D7. **Links via `LinkAnnotation`** (Compose `buildAnnotatedString` with `LinkAnnotation.Url`/`Clickable`), detected
    by a pure `FlashLinkify.find(text): List<Span>`. Opening goes through the existing platform URL opener used by
    the invite card. Only `http`, `https`, `mailto` and `tel` are opened. Anything else is styled but not opened.
    Search highlighting and links must combine in one `AnnotatedString`.
    **Every link tap asks first (owner decision 2026-12-01).**
    - Use `LinkAnnotation.Clickable`, not `LinkAnnotation.Url`, because `.Url` opens without asking.
    - Show a confirmation through the existing `FlashConfirmHost`. Title: "Open this link?". Body: the full target, with
      the scheme and host emphasised. Actions: Open, Copy and Cancel.
    - If the host contains non-ASCII characters, show both the Unicode form and the punycode (`xn--`) form, so a
      look-alike domain is visible.
    - `mailto:` and `tel:` links ask too. There is no "don't ask again" option.
    - Flash's own group invite links keep their in-app join dialog, which is already a confirmation, and do not show
      this sheet.
D8. **Reactions inside only when they fit.** The layout decides with measured widths: if the reaction chips plus the
    meta fit in the bubble's last row, draw them inside, otherwise use the dock. Never both.
D9. **Simpler paths.** `ultraLowUi`: B1 uses plain rounded corners, B2 keeps the separate time line, B3 renders
    emoji at normal size inside a bubble, B4 keeps the single username colour, B7 always docks. `minimalChrome`: B1
    and B4 apply, B3 applies without the pill, B7 docks. M1: under reduced motion, `ultraLowUi` or the LOW tier the
    popup fades in and out on `FlashMotion`'s reduced spec with no scale, no reveal and no stagger; its geometry is
    unchanged.
D10. **M1 is a Flash component, never a tuned `DropdownMenu`.** Build `FlashPopupMenu` (generic, in `:ui:chat`) with
    pure `FlashPopupMenuMath` (placement and motion) and measured tokens `FlashPopupMenuTokens` (in `:ui:theme`).
    `FlashConversationMenu` keeps its public signature (`expanded`, `items`, `onItemSelected`, `onDismiss`,
    `modifier`) so the call site (F19) does not change, and swaps its body to `FlashPopupMenu`.
    - **Presentation.** Default: Compose `Popup` with a custom `PopupPositionProvider` and
      `PopupProperties(focusable = true)`, so the back key, Esc and outside taps dismiss it, and it draws above the
      translucent header. The popup stays composed until its exit animation settles. Phase 9 step 1 may choose an
      in-screen overlay like F20 instead **only** if measured input latency (standard T3) is better, and records the
      numbers. Tweaking M3 `DropdownMenu` was considered and is **rejected** (standard §7).
    - **Motion model is measured, not assumed.** Telegram may reveal the background (clip or scale of the background
      only) and fade/slide the items, or it may scale the whole popup. It may spring or it may use an eased tween.
      Phase 9 step 1 measures which, and Flash reproduces exactly that model.
    - **One clock.** One `Animatable<Float>` progress drives the container and, through
      `FlashPopupMenuMath.itemProgress(progress, index, count)`, every item. All of it is read in `graphicsLayer`
      lambdas; no recomposition per frame (standard §3).
    - **Width** follows the measured rule (Telegram sizes to its widest item within a minimum and a maximum, if that
      is what is measured), never the fixed 252 dp of F17.
    - **The action is dispatched on release**, in the same frame; the close animation runs alongside it (standard
      §3.7).

---------------------------------------------------------------------------------------------------

## 4. Phases

### Phase 0 - Research and design (mandatory, docs only)

Steps
1. Read Telegram's open-source Android client for the bubble layout and record, with URLs and the date checked,
   what it does for each of B1-B7. Mark each fact **verified** (you read it in source or official docs),
   **reported** (a credible article) or **community claim**. Starting points:
   - `https://github.com/DrKLO/Telegram`. Look for the message cell
     (`ChatMessageCell.java`), the bubble drawable (`Theme.java`, `MessageDrawable`), emoji-only handling, the
     time layout and the double-tap reaction.
   - Telegram Desktop (`https://github.com/telegramdesktop/tdesktop`) for the desktop behaviour.
   Record **behaviour and reasons only**, no code.
2. Compare with at least two other apps' documented behaviour (e.g. Signal, which is open source; WhatsApp from
   public screenshots marked **reported**), per §34 "≥3 approaches".
3. Write a new section "Upgrade 2026-12 (B1-B7)" in `docs/ui/message-bubble.md` with, for each item: research
   summary, chosen design with Flash token values, accessibility notes, `ultraLowUi`/`minimalChrome` behaviour,
   performance budget and the tests that will prove it. Mark it **DESIGNED**.
4. Update `docs/ui/ui-research-index.md` (the message-bubble row) and write the ADR with D1-D9 and the out-of-scope
   list.
5. Measure the **baseline** (section 5.4) on the current code, before any change, and record it in
   `logs/experiments.md` as EXP-NNN.

Acceptance: A0.* in section 8.

### Phase 1 - B1 Grouped corners

Files: `FlashShapes.kt` (new token, tailed-shape inner radius), `FlashMessageBubble.kt` (`bubbleShapeFor`).

Steps
1. Add `bubbleInnerRadius`. Add a pure function `FlashBubbleCorners.radii(position, outgoing, rtl, minimalChrome,
   ultraLowUi): Corners` returning the four radii and `hasTail`. Unit-test the full table.
2. `bubbleShapeFor` builds `RoundedCornerShape(topStart, topEnd, bottomEnd, bottomStart)` from it, caching the
   (at most 16) shape instances so no shape is allocated per recomposition.
3. Tailed shape: give `FlashBubbleShape` the inner radius for the corner on the tail side's top when the bubble is a
   `BOTTOM`.
4. Check the outgoing wash still clips correctly (ADR-377) and the selection highlight follows the new shape.

Edge cases: a run broken by a day separator, an unread divider, a system message or a time gap (the list's
existing rule decides the position; do not change it, just render it); a run of one (`SINGLE`); a reply or media
bubble inside a run; RTL; the first message in the chat; `minimalChrome` (no tail at all).

Tests: `FlashBubbleCornersTest` (every position x direction x RTL x mode); a shape-cache test (same instance on
repeat); a screenshot/preview check if the module has one (see section 5.5); existing bubble tests green.

### Phase 2 - B2 Inline time and status

Files: `FlashMessageBubble.kt` (text body + timestamp row).

Steps
1. Write `FlashInlineMetaMath.place(lastLineRight, lastLineWidthLimit, metaWidth, gap, rtl): Placement` (pure:
   returns `INLINE` or `NEW_LINE` and the bubble width to use). Unit-test it.
2. Replace the `Column(text, timestamp)` with one `Layout` that measures the text (with the bubble's max width),
   reads its `TextLayoutResult` through `onTextLayout`, measures the meta row, and places it with `place(...)`.
   The bubble's width becomes `max(textWidth, lastLineRight + gap + metaWidth)` when inline.
3. The failed-retry row and the radio delivery line stay below, unchanged.
4. Keep the `FlashMessageTimestampRow` composable; only its placement changes.

Edge cases: the last line is RTL in an LTR bubble and the reverse (use the paragraph direction at the last line);
the text ends with a newline; the text is one very long word that wraps; emoji at the end; font scale 200 %; search
highlighting on; a message with an invite card (meta goes after the card, new line); `ultraLowUi` (unchanged path).

Tests: `FlashInlineMetaMathTest` (every branch including RTL and exact-fit boundaries: fits with 0 px to spare,
1 px short); a layout test if the module supports Compose UI tests on JVM (see 5.5); rerun **FlashAlbumMath** and
the **DT-05** scroll-anchor tests and the paging tests. A changed expected height is allowed only with a reason in
the commit.

### Phase 3 - B3 Large emoji

Files: new `FlashEmojiOnly.kt` (pure), `FlashMessageBubble.kt`.

Steps
1. Implement and test D4. The test table must include at least: `"😀"`, `"😀😀😀"`, `"😀😀😀😀"` (null),
   `"👍🏽"`, `"👨‍👩‍👧‍👦"`, `"🇹🇿"`, `"1️⃣"`, `"❤️"`, `"1"` (null), `"#"` (null), `"😀 "` (trailing space: decide
   and document), `"a😀"` (null), `""` (null), a lone ZWJ (null), a lone regional indicator.
2. When it returns a count and the message has no reply, no attachment and is not a forward, render the emoji at the
   size for that count (sizes from Phase 0), with no bubble background and the time in a small translucent pill.
3. The tap/long-press/double-tap and selection behave as for a normal bubble. Selection must still be visible
   (draw the selection highlight behind the emoji).

Edge cases: emoji-only with a reply (normal bubble); emoji the platform font cannot draw (tofu) are still counted;
`ultraLowUi`; wash (none, there is no bubble); TalkBack reads the emoji description.

Tests: `FlashEmojiOnlyTest` (the full table), a bubble test that an emoji-only message skips the background.

### Phase 4 - B4 Sender colours

Files: `ui/theme` (`FlashColors.senderColor`, contrast helper), `FlashAvatar.kt` (use the shared function),
`FlashMessageBubble.kt` (name), `FlashQuotedReplyCard` call sites (bar and name).

Steps
1. Move the index formula into one public function and make `FlashAvatar` call it (behaviour unchanged; a test
   proves the same index for 1,000 random seeds).
2. `senderColor` picks the palette foreground and, if contrast against the incoming bubble colour is below the
   threshold, steps lightness toward readable until it passes. Pure and tested in light and dark.
3. Use it for the group sender name and pass it as `accentBar`/`accentSender` to the reply card when the quoted
   sender is someone else in a group. 1:1 chats keep today's colours. A chat with a per-chat accent uses the accent
   for every name and bar instead (D5).

Edge cases: the sender has no name (fallback seed); the same person under two device ids (they get two colours;
documented); a per-chat accent (ADR-375) is set (the accent wins, D5, and changing or clearing it updates every
visible name and bar); high-contrast mode.

Tests: index-equality test; a contrast test over every palette entry x light/dark showing ≥4.5:1; the bubble uses
the sender colour (test the mapping function, not pixels).

### Phase 5 - B5 Double-tap quick reaction

Files: `FlashMessageBubble.kt` (both `combinedClickable` sites, ~389 and ~698), the reaction callback wiring in
`FlashMessageList`/`FlashConversationScreen`.

Steps
1. Add an `onQuickReact: (() -> Unit)?` parameter and wire it in the conversation screen to the same path the
   reaction picker uses (toggle: if the user already reacted with that emoji, remove it).
2. Pass `onDoubleClick = onQuickReact.takeIf { !selectionMode && reactionsAllowed }`.
3. Use the existing reaction feedback (chip bounce and haptic). If the reaction-flight animation needs a source
   point, use the tap position; otherwise skip the flight for double-tap.
4. Accessibility: add a custom semantics action "React with <emoji>" so the feature is reachable without double-tap.
5. Desktop: double-click does the same; it must not also select text.

Edge cases: a double-tap on a link (link wins on single tap; double-tap still reacts: decide and document); a
double-tap on media (the media viewer opens on single tap today; make sure the double-tap does not open the
viewer twice); a pending/failed message (no reaction allowed: no-op, no haptic); a peer that may not react
(`mayReact` false); a fast triple tap (one toggle, not two).

Tests: a pure test of the enable rule (`selectionMode`, `reactionsAllowed`, message state); a repository-level test
that quick-react toggles; the semantics action exists.

### Phase 6 - B6 Links

Files: new `FlashLinkify.kt` (pure), `FlashMessageBubble.kt` text body, the URL opener used by the invite card.

Steps
1. Implement `FlashLinkify.find`. Test: `https://a.b/c?d=e#f`, `www.example.com`, a URL followed by `.`, `)`, `,`
   (trailing punctuation excluded), a URL inside parentheses, `user@example.com`, `+255 712 345 678`, an IP with a
   port, `ftp://x` (styled, not opened), `javascript:alert(1)` (not a link), very long URLs, non-Latin domains,
   and 10,000 characters of text (time-bounded).
2. Build one `AnnotatedString` that merges the links with the search highlight.
3. The invite card keeps working (the invite URL is also a link; tapping it opens the join flow as today).
4. Long-press on a link opens the message action menu with an extra "Copy link" item; do not add a new menu.
5. Tap shows the confirmation (D7). First write and test the pure `FlashLinkConfirmMath.describe(url)`, which returns
   the scheme label, the host, whether the host is non-ASCII and its punycode form. Then wire the sheet through
   `FlashConfirmHost`. Test cases: an ASCII host; a Cyrillic look-alike host; `mailto:`; `tel:`; a Flash invite link,
   which must skip the sheet.

Edge cases: a message that is only a link; RTL text with an LTR URL; the outgoing wash colour (link colour must
pass 4.5:1 on the wash's worst stop); links in quoted reply previews (not clickable there).

Tests: `FlashLinkifyTest` (the table above), a scheme allow-list test, a test that merging with search highlight
keeps both spans.

### Phase 7 - B7 Reactions inside the bubble

Files: `FlashMessageBubble.kt` (the Phase 2 `Layout` and `FlashReactionsDock`).

Steps
1. Extend the Phase 2 placement math with the reactions' measured width: `INLINE_WITH_REACTIONS`, `REACTIONS_ROW`
   (reactions on their own row inside the bubble, meta on the right) or `DOCKED` (today). Pure and tested.
2. Media bubbles, emoji-only messages and `ultraLowUi` always dock.
3. The reaction chips inside the bubble use colours that pass 3:1 on both bubble colours and on the wash.

Edge cases: many reactions (more than fit: dock); a reaction added while the bubble is on screen (height change must
not jump the scroll position: run the DT-05 anchor test with a reaction added to the last visible bubble); a
reaction removed; RTL.

Tests: placement table test; the DT-05 test above.

### Phase 8 - Documentation, backlog, release notes

`docs/ui/message-bubble.md` status per item (IMPLEMENTED, device check owed), `docs/ui/ui-research-index.md`, the
ADR final state, `docs/ui/performance.md` with the Phase 0 baseline and the after numbers, `docs/testing/TEST-BACKLOG.md`
(`BUB-01..12`), `logs/progress.md`, `logs/handoff.md`, `CHANGELOG.md` Unreleased.
Phase 8 closes B1-B7. M1 and M2 (Phases 9-10) record their own docs in their own steps and add `PARITY-OVF-*`.

### Phase 9 - M1 Conversation overflow menu (PARITY with Telegram)

M1 does not depend on B1-B7. It may be built before them, after Phase 0's rules have been read. It follows
`docs/plans/TELEGRAM-PARITY-STANDARD.md` in full; where this section and the standard disagree, the stricter one wins.

Step 1 - Research and capture (docs only; no product code)
1. Install current Telegram (Android) on the slowest owned phone, and Telegram Desktop on the Windows PC. Record the
   versions, phone and refresh rate (standard §1).
2. Capture each of these gestures, 5 repetitions each, in a 1:1 chat **and** in a group (the item counts differ),
   using standard §2.1 (240 fps slow motion with "Show taps", plus `screencap`/`screenrecord`):
   - G1 tap ⋮ -> open, then leave it settled for 1 s;
   - G2 tap an item;
   - G3 tap outside the popup; G4 the back key (Android) / Esc (desktop); G5 tap ⋮ again while open;
   - G6 tap ⋮ and tap it again **during** the open animation (interruption);
   - G7 press ⋮, slide the finger onto an item and release there. Record whether Telegram selects the item this
     way. If it does, this is in scope (D10) and Flash must do the same; if it does not, Flash must not;
   - G8 open the menu with the keyboard up (does Telegram hide the IME? does the popup move?);
   - G9 rotate the phone, or resize the desktop window, while it is open (does it close, stay or move?);
   - G10 open at font scale 200 % and in an RTL system language.
3. Measure from the captures (standard §2.2) and write `docs/ui/parity/overflow-menu/geometry.md` and `frames.csv`:
   - **Geometry:** width rule (fixed, wrap with min/max, or rounded to a grid), item height, top and bottom inner
     padding, icon size and its start inset, text start inset and end padding, text size and weight, corner radius,
     the shadow's visible extent, the gap between ⋮ and the popup, whether the popup covers ⋮, the window-edge margin,
     and how the destructive group is separated (divider, gap or colour only).
   - **Motion:** the model (whole-popup scale vs background reveal + per-item motion), the transform origin, the curve
     class and fitted values, per-item stagger offsets and order, per-item alpha and translation, the shadow's
     behaviour during the open, and the close animation for G2-G5 separately (they may differ).
   - **Responsiveness:** `t_first` for open and for each dismiss path, press-highlight latency, whether an item is
     tappable before it has faded in, and whether the action starts before the popup has gone.
   - **Frame stability:** `dumpsys gfxinfo` for 20 open/close cycles (standard §2.3).
4. Read the hints in Telegram's source and label them (standard §1): `TMessagesProj/.../ui/ActionBar/
   ActionBarMenuItem.java` (how the header item opens its popup), `.../ActionBar/ActionBarPopupWindow.java` (the
   popup's open animation and layout), `.../ActionBar/ActionBarMenuSubItem.java` (item size and paddings), and
   `.../ui/Components/PopupSwipeBackLayout.java` (submenus). For the desktop, find Telegram Desktop's popup menu
   widget in `tdesktop` (its `lib_ui` submodule, `ui/widgets/menu/` and the popup menu source, at the commit you
   read). **Hints only:** a number found there becomes a target only after the capture confirms it.
5. Write the component doc `docs/ui/conversation-overflow-menu.md` from `docs/ui/component-doc-template.md`, with
   the next free UI-ID from `docs/ui/ui-research-index.md` (after UI-074 at the time of writing; check again). It
   must contain: the research with labels; at least three approaches compared (A: tune M3 `DropdownMenu`, rejected
   with the reason; B: Compose `Popup` + Flash layout; C: in-screen overlay like F20); the chosen design with the
   measured tokens; the deviation register (standard §6); accessibility; reduced-motion and low-tier paths; the
   performance budget; and the tests. Mark it **DESIGNED**. Add the row to `ui-research-index.md`.
6. Record the capture as `EXP-NNN` in `logs/experiments.md` (next free number; EXP-143 was the last on 2026-12-01).
   Write or amend the ADR for this plan with D10 (check `docs/decisions.md` and `logs/streams/*/` for the next free
   ADR number; ADR-381..385 were already used on 2026-12-01).

Step 2 - Build the component
1. `ui/theme/.../FlashPopupMenuTokens.kt`: every measured geometry and motion value, each with
   `Parity: measured in EXP-NNN (docs/ui/parity/overflow-menu/)` KDoc. No literal dp or ms elsewhere (standard §3.10).
2. `ui/chat/.../FlashPopupMenuMath.kt` (pure, no Compose runtime state):
   - `place(anchor, popupSize, window, insets, layoutDirection)`: the measured anchor relation; clamped inside the
     window minus the measured margin and the system-bar and cutout insets; mirrored in RTL; if the popup does not
     fit below, apply the measured fallback (shift, flip, or cap the height and scroll inside), never off-screen;
   - `width(widestItemPx, minPx, maxPx, windowPx)`;
   - `container(progress, out)`: fills a reusable holder with the container's scale, clip and alpha for the measured
     model (allocation-free, like `FlashMediaHeroMath.fill`);
   - `itemProgress(progress, index, count)` and the item alpha and translation derived from it, with the measured
     order and offsets;
   - `transformOrigin(layoutDirection)`: the measured anchor corner.
3. `ui/chat/.../FlashPopupMenu.kt`: `FlashPopupMenu(expanded, onDismiss, modifier, content)` plus
   `FlashPopupMenuItem(text, icon, destructive, onClick)` and `FlashPopupMenuSeparator()`.
   - One `Animatable(0f)`; `expanded` true -> animate to 1, false -> animate to 0, then remove the popup. A reversal
     keeps the current velocity (standard §3.6).
   - The container and every item read the progress only inside `Modifier.graphicsLayer { }` (standard §3.2).
   - Press highlight on touch-down, in the shape measured from Telegram (for example a full-width rectangle that is
     rounded where it meets the container's corners, if that is what is measured), in Flash colours.
   - If G7 is in scope: one pointer-input handler tracks a drag that started on the anchor, highlights the item under
     the finger and selects it on release.
   - Desktop: hover highlight, arrow keys move the highlight, Enter selects, Esc closes, and focus returns to the ⋮
     button after closing.
   - Accessibility: the popup has a pane title ("Conversation menu"), each item is one focusable node with
     `Role.Button` and its label, TalkBack focus moves to the first item on open, the back gesture closes it, and every
     touch target is ≥ 48 dp even if Telegram's is smaller (a recorded deviation).
   - The menu container is **opaque**. If the capture shows Telegram blurring the popup, record it; blur is a
     follow-up for `docs/plans/CHROME-BACKDROP-BLUR.md`, not M1.
4. `FlashConversationMenu.kt`: replace the M3 body with `FlashPopupMenu`. Keep the public signature, the enum, the
   `FlashConversationMenuMath` item lists and the destructive colours. Remove the `material3.DropdownMenu`,
   `DropdownMenuItem` and `HorizontalDivider` imports and the fixed 252 dp. Haptics follow the capture: if Telegram
   gives no haptic on an item, Flash keeps `FlashHaptic.Tick` as a recorded identity deviation unless the owner says
   otherwise (Q5, answered: keep the Tick).
5. `:benchmark`: add a journey that opens the seeded conversation and opens and closes the ⋮ menu 20 times, measured
   with `FrameTimingMetric` (standard §2.3).

Step 3 - Tests (all required; standard §8 is the minimum)
1. `FlashPopupMenuMathTest` (commonTest): placement table (LTR, RTL; anchor near the right edge, the left edge and
   the bottom; a 640 x 480 dp window; status-bar and cutout insets; font scale 200 % making it wider than the window;
   a popup taller than the window); width min, max and wrap; container and item progress at 0, 0.25, 0.5, 1, 1.08 and
   -0.05; monotone where the model is monotone; continuity when the target flips mid-flight (no step > 2 %); the
   reduced-motion path (no scale, no stagger); the holder is reused (`assertSame`).
2. `FlashPopupMenuTokensTest`: each token equals the value in `geometry.md` (one assertion per token).
3. Wiring test (jvmTest, `FlashMotionWiringTest` style): `FlashConversationMenu.kt` contains no `DropdownMenu` and no
   `252.dp`; `FlashPopupMenu.kt` calls `FlashPopupMenuMath.container(`, `itemProgress(` and `place(`, and reads them
   inside `graphicsLayer`; the call site in `FlashConversationScreen.kt` is unchanged.
4. Behaviour tests with the repository's Compose test harness (find it first, §5.5): each dismiss path (outside tap,
   back/Esc, ⋮ again, item tap); `onItemSelected` is called before the close animation finishes (test clock); an item
   list changing while open updates the text without restarting the animation; the popup is removed after the close
   settles; item content does not recompose during the open animation (recomposition counter). If the repository has
   no Compose UI test harness that runs here, write the strongest math and wiring tests you can, record the gap in
   `logs/progress.md`, and make the matching device checks mandatory.
5. The existing `FlashConversationMenuMath` tests stay unchanged and green.

Step 4 - Parity proof
Capture Flash exactly as in step 1 (same phone, same gestures, 5 repetitions), fill T1-T12 of the standard in
`docs/ui/parity/overflow-menu/README.md`, render the side-by-side videos (standard §5), and write the evidence block
(standard §9). T12 (owner sign-off) is a backlog test. The phase is **built** when T1-T11 pass or are honestly NOT
MEASURED with backlog tests, and **parity proven** only when T12 passes.

Edge cases (each needs a test or a named device check)
1. ⋮ tapped twice quickly: opens, then closes from the current value without a jump.
2. Outside tap during the open animation.
3. An item tapped during the open animation: behaves as measured in Telegram (tappable or not) and never fires twice.
4. Back / Esc: closes; focus returns to ⋮; a second back leaves the chat as before.
5. IME open when ⋮ is tapped: the measured G8 behaviour.
6. RTL: origin, placement and stagger mirror.
7. Font scale 200 %: wider up to the window cap; no clipped text (two lines only if Telegram also wraps; otherwise
   ellipsis plus a TalkBack label with the full text).
8. 640 x 480 dp desktop window and phone landscape: the popup stays on screen and scrolls inside if needed.
9. Rotation or resize while open: the measured G9 behaviour.
10. Header content changes while open (typing indicator, presence, a new message): the popup stays anchored and does
    not re-run its open animation.
11. Items change while open (mute toggled elsewhere): the text updates in place.
12. A destructive item opens its confirmation sheet: the menu's close and the sheet's entrance do not flash or overlap
    badly (device check).
13. Selection mode or the search bar replaces the header while open: the popup closes (its anchor left composition).
14. Process death and restore: the menu comes back closed.
15. Reduced motion, `ultraLowUi`, LOW tier and `minimalChrome`: fade-only path, same geometry.
16. Desktop: hover; a click on the title bar or another pane closes it; Esc; arrow keys; Enter.
17. TalkBack: focus enters the menu, swipes through the items in order, double-tap activates, back closes.
18. Spam: ten open/close cycles in two seconds end in the right state with no stutter (T9, T10).
19. Dark mode and the translucent header (ADR-380): the popup is opaque and readable over both.

Acceptance: A9.* in section 8.

### Phase 10 - M2 Other ⋮ menus

**2026-12-13 amendment to Q4 and A10.3.** The owner authorized all five migrations now, explicitly
waiving the M1 sign-off and row capture prerequisites for implementation. The original order below is
superseded. UI-079 records the provisional row behavior. The evidence and owner approval remain due
under `PARITY-OVF-*` and `OVF-M2-ROW`. See ADR-389.

1. Classify each user in F22 as **anchored overflow** (opens from a button, like M1) or **context menu** (opens at a
   touch or click point, such as a long-pressed chat-list row or a desktop right-click).
2. Anchored overflow menus switch to `FlashPopupMenu` with no new research, because M1's measurements apply. Their
   item logic does not change.
3. Context menus need their own Telegram capture (Telegram's chat-list long-press is a different interaction from the
   ⋮ popup). Write a parity addendum in the component doc first, then switch them.
4. One commit per menu; each keeps its existing tests green and gains a wiring test like Phase 9 step 3.3.

Acceptance: A10.* in section 8.

---------------------------------------------------------------------------------------------------

## 5. Cross-cutting requirements

### 5.1 Identity and licensing
- No Telegram code, drawables, colours, sounds or exact pixel values copied (rule 4).
- All values come from `FlashShapes`, `FlashSpacing`, `FlashColors`, `FlashTypography`, `FlashMotion`.

### 5.2 Accessibility
- One merged semantics node per bubble with a content description built in this order: sender (groups), text, time,
  status, reactions.
- Links are separate focusable children with a role of link.
- A "React" custom action exists (B5).
- Text contrast ≥ 4.5:1 and non-text ≥ 3:1 in light, dark and on the wash.
- Font scale 200 %: nothing is clipped; B2 falls back to a new line correctly.

### 5.3 Compatibility
UI only. No Room, wire or repository schema change. Older peers see nothing different.

### 5.4 Performance (measure, do not assume; AGENTS.md §23)
- No allocation per frame or per recomposition in the bubble: shapes cached (B1), `AnnotatedString` built in
  `remember(text, query)` (B6), emoji count in `remember(text)` (B3), sender colour in `remember(seed, isDark)`
  (B4).
- Text measured once per constraint change (B2). No `SubcomposeLayout`.
- Compose stability: new parameters must be stable types (check against `ui/chat/compose_compiler_config.conf`
  and the compiler report the repo already generates).
- Budget, measured on the slowest owned phone and on desktop with the same 2,000-message chat as Phase 0: frame time
  P90 and janky-frame percentage must be **no worse than the baseline + 5 %**. If the device cannot be measured by
  the agent, record the method and add `BUB-PERF-01` to the backlog; do not claim the budget is met.

### 5.5 How UI is tested in this repo
Before writing tests, find the existing patterns: pure math tests in `ui/chat/src/commonTest`, source-wiring tests
like `FlashMotionWiringTest` in `ui/chat/src/jvmTest` (they `contains(...)` check that the composable calls the
math), and any Compose UI or screenshot tests (`git grep -n "createComposeRule\|runComposeUiTest\|Paparazzi\|Roborazzi" -- '*.kt' '*.kts'`).
For every phase add (a) a pure math test and (b) a wiring test in the `FlashMotionWiringTest` style proving the
bubble calls that math, so a dropped call cannot leave the math tests green and the feature dead.

---------------------------------------------------------------------------------------------------

## 6. Implementation order and commits

1. `docs(ui): bubble upgrade research, design and ADR (B1-B7)` (Phase 0)
2. `feat(ui): grouped bubble corners` (Phase 1)
3. `feat(ui): inline message time and status` (Phase 2)
4. `feat(ui): large emoji-only messages` (Phase 3)
5. `feat(ui): per-sender colours in groups` (Phase 4)
6. `feat(ui): double-tap quick reaction` (Phase 5)
7. `feat(ui): tappable links in messages` (Phase 6)
8. `feat(ui): reactions inside the bubble when they fit` (Phase 7)
9. `docs: bubble upgrade results, backlog, handoff` (Phase 8)
10. `docs(ui): overflow menu parity capture and design` (Phase 9 step 1)
11. `feat(ui): Flash popup menu with measured Telegram-parity motion` (Phase 9 steps 2-3)
12. `docs(ui): overflow menu parity evidence` (Phase 9 step 4)
13. One `refactor(ui): <menu> uses FlashPopupMenu` commit per menu (Phase 10, optional)

Each commit builds, passes its tests, and can be reverted alone.

---------------------------------------------------------------------------------------------------

## 7. TRIPLE CHECK protocol (mandatory before reporting any phase done)

Write the result of each pass in `logs/progress.md`.

**Pass 1 - Requirements trace.** For every row of section 2.1 the phase touches, every decision it uses and every
acceptance criterion of the phase, write the test name or file:line that proves it. No proof means not done.

**Pass 2 - Adversarial pass.** Go through the phase's edge-case list line by line: point at the covering test or
write one. Then add **five more** of your own and cover them. Think about:
- RTL and mixed-direction text;
- font scale 200 % and the narrowest phone width (320 dp);
- dark mode, the wash and high contrast;
- `minimalChrome` and `ultraLowUi`;
- selection mode, search mode and the context menu open;
- a message changing state (sending -> failed -> sent) while visible;
- 2,000 messages, rapid scroll, process restore;
- desktop mouse and keyboard;
- TalkBack.

**Pass 3 - Independent review.** Re-read the complete diff (`git diff <base>..HEAD`) as a stranger's change.
Check:
- every new `remember` has the right keys;
- no allocation in draw or layout lambdas;
- no `SubcomposeLayout`;
- no hard-coded colour or dp outside the tokens;
- every new public symbol has KDoc;
- no TODO, FIXME or stubs;
- no test weakened;
- nothing copied from Telegram.

Then ask a second agent or model to review the diff with only this document and the diff, and fix what it finds.
A reviewer's "looks fine" without line references does not count.

Before "done": run the section 8 command set and paste real pass/fail counts into `logs/progress.md`. "Should pass"
is not a result.

---------------------------------------------------------------------------------------------------

## 8. Acceptance criteria (a phase is done only when ALL of its items are true)

### Phase 0
- A0.1 `docs/ui/message-bubble.md` has the B1-B7 section, marked **DESIGNED**, with sources, each labelled
  verified/reported/community claim, URL and date.
- A0.2 At least three approaches compared per item where practical (§34).
- A0.3 The ADR exists with D1-D9 and the out-of-scope list.
- A0.4 The performance baseline is recorded (EXP-NNN), or the reason it could not be measured and the backlog item.
- A0.5 No product code changed.

### Phase 1
- A1.1 `FlashBubbleCornersTest` covers 4 positions x 2 directions x 2 layout directions x 3 modes.
- A1.2 Only bubbles with a tail use `FlashBubbleShape`; all others are `RoundedCornerShape` (wiring test).
- A1.3 Shape instances are cached (test).
- A1.4 The wash and the selection highlight follow the new shapes (owner screenshot or device check `BUB-01`).

### Phase 2
- A2.1 `FlashInlineMetaMathTest` covers inline, new line, exact fit, 1 px short and RTL.
- A2.2 A one-line short message is one line tall (the time is inline): a layout or wiring test proves the `Layout`
  uses the math.
- A2.3 The album math, DT-05 and paging tests pass; any changed expected value is listed with its reason.
- A2.4 `ultraLowUi` still uses the separate time line.

### Phase 3
- A3.1 `FlashEmojiOnlyTest` passes the full table in Phase 3 step 1.
- A3.2 Emoji-only messages have no bubble background and keep selection, gestures and TalkBack.

### Phase 4
- A4.1 The avatar and the sender name use the same index for 1,000 seeds (test).
- A4.2 Every palette colour passes 4.5:1 against the incoming bubble in light and dark after clamping (test).
- A4.3 Reply bars quoting another group member use that member's colour.
- A4.4 In a chat with an accent, names and reply bars use the accent, and clearing it restores sender colours (test).

### Phase 5
- A5.1 Double-tap toggles the quick reaction; selection mode has no double-tap delay (`onDoubleClick` null, tested).
- A5.2 A custom accessibility action reacts without a double-tap.
- A5.3 A message that may not be reacted to does nothing on double-tap (no haptic).
- A5.4 Double-tap sends 👍 from the single `FlashQuickReaction.EMOJI` constant (test).

### Phase 6
- A6.1 `FlashLinkifyTest` passes the table, including `javascript:` refused and trailing punctuation excluded.
- A6.2 Links and search highlight coexist (test).
- A6.3 Only http(s), mailto and tel are opened (test).
- A6.4 The invite card still works (existing invite tests green).
- A6.5 Every link tap shows the confirmation before anything opens; Cancel opens nothing; a non-ASCII host shows its
  punycode form (tests).

### Phase 7
- A7.1 The placement table test covers inline-with-reactions, reactions row and docked.
- A7.2 Adding a reaction to the last visible bubble does not move the scroll anchor (DT-05 style test).

### Phase 8
- A8.1 All docs in Phase 8 updated; `BUB-01..12` in the backlog.
- A8.2 Final forced gate: `:ui:theme:jvmTest`, `:ui:theme:testAndroidHostTest`, `:ui:chat:jvmTest`,
  `:ui:chat:testAndroidHostTest`, `:app:testDebugUnitTest`, `:desktop:jvmTest`, `:app:assembleDebug`,
  `:desktop:compileKotlinJvm` and `:app:lintDebug` with 0 errors. Counts recorded.

### Phase 9 (M1, PARITY)
- A9.1 `docs/ui/conversation-overflow-menu.md` is **DESIGNED** with labelled research, three approaches, the measured
  geometry and motion tables and the deviation register; `docs/ui/parity/overflow-menu/` holds `geometry.md`,
  `frames.csv` and the key frames; `EXP-NNN` records the capture.
- A9.2 `FlashConversationMenu.kt` imports no `androidx.compose.material3.DropdownMenu`/`DropdownMenuItem` and has no
  `252.dp` (wiring test); its public signature and the `FlashConversationMenuMath` tests are unchanged.
- A9.3 Every token equals `geometry.md` (`FlashPopupMenuTokensTest`).
- A9.4 `FlashPopupMenuMathTest` covers the full placement table, the progress values, continuity on reversal, the
  reduced-motion path and holder reuse.
- A9.5 Item content does not recompose during the open animation (test), and the progress is read only in
  `graphicsLayer`/draw lambdas (wiring test).
- A9.6 `onItemSelected` fires before the close animation ends (test with a test clock).
- A9.7 Each dismiss path (outside, back/Esc, ⋮ again, item) is tested; desktop arrow keys, Enter and Esc are tested.
- A9.8 The Macrobenchmark journey compiles; its device run result is recorded, or `PARITY-OVF-05` stays TODO.
- A9.9 Standard T1-T11 are each PASS, or NOT MEASURED with a named backlog test; none is "about the same".
- A9.10 The phase is reported as **built, parity unproven** until `PARITY-OVF-SIGNOFF` passes. It is never reported as
  "identical to Telegram" before that.

### Phase 10 (M2, optional)
- A10.1 Each F22 menu is classified (anchored or context) in the component doc.
- A10.2 Each migrated menu has no `material3.DropdownMenu` (wiring test) and its existing tests are green.
- A10.3 Context menus have a parity addendum with their own capture before they are migrated.

### Global
- G1 No test deleted or weakened; any changed test is listed with the reason.
- G2 No TODO/FIXME/stub in new code.
- G3 The triple check is recorded for each phase.
- G4 No Telegram code or assets in the repository (pass 3 confirms).
- G5 The section 5.4 performance budget is met, or explicitly marked unmeasured with `BUB-PERF-01` owed.
- G6 Nothing pushed without the owner's instruction.

---------------------------------------------------------------------------------------------------

## 9. Evidence format (in `logs/progress.md`, per phase)

```
Phase N - <title> - <date>
Commits: <hashes>
Commands run: <exact gradle commands>
Results: <suites / tests / failures / skips per command>
Acceptance: A<N>.1 PASS (test X) ... (one line per criterion)
Triple check: pass1 <notes>; pass2 <5 extra edge cases + tests>; pass3 <reviewer + findings fixed>
Performance: <baseline vs after, or "not measured: BUB-PERF-01">
Not verified: <anything not run, honestly>
```

---------------------------------------------------------------------------------------------------

## 10. Device checks for `docs/testing/TEST-BACKLOG.md` (all `Status: TODO`)

| ID | Steps | Pass |
|----|-------|------|
| BUB-01 | Group chat: 5 messages in a row from one sender, then one from another; light and dark; with the wash on. | The run reads as one block; only the last has the tail; the wash clips to the shapes. |
| BUB-02 | Same in an Arabic/Hebrew (RTL) system language. | Corners and tails mirror. |
| BUB-03 | Send "ok", a 3-line message and a message whose last line is full. | "ok" is one line tall with the time inline; the full line puts the time on a new line. |
| BUB-04 | Send 😀, 😀😀😀, 😀😀😀😀, 👨‍👩‍👧‍👦 and 🇹🇿. | 1-3 are large with no bubble; 4 is a normal bubble. |
| BUB-05 | Group of 4 senders; then set a chat accent; then clear it. | Each name has its own readable colour, matching the avatar, and replies to them use that colour; with the accent set, every name uses the accent; clearing it restores the sender colours. |
| BUB-06 | Double-tap a message, then again. | 👍 added, then removed; one haptic each time. |
| BUB-07 | Select mode: tap messages quickly. | No delay in selection. |
| BUB-08 | TalkBack on a bubble. | Reads sender, text, time, status; "React" action available. |
| BUB-09 | Send a URL, an e-mail address, a phone number and a look-alike domain; tap each, then Cancel once and Open once; long-press one. | A confirmation shows the full target first; Cancel opens nothing; Open opens the right app; the look-alike domain shows its `xn--` form; long-press offers Copy link. |
| BUB-10 | Add 1, then 8 different reactions to a short message. | One fits inside; eight dock below; no scroll jump. |
| BUB-11 | Font size 200 %, 320 dp wide window (desktop), `ultraLowUi` and `minimalChrome`. | Nothing clipped; simple paths used. |
| BUB-12 | Desktop: double-click, right-click and link click. | Same behaviour as Android; double-click does not select text. |
| BUB-PERF-01 | Scroll the 2,000-message chat on the slowest phone; capture frame stats. | P90 frame time and jank within baseline + 5 %. |
| PARITY-OVF-01 | Same phone, Telegram and Flash: screenshot the settled ⋮ menu in a 1:1 chat and a group. | Standard T1-T2 within tolerance (numbers recorded). |
| PARITY-OVF-02 | 240 fps capture of the open (G1), 5 repetitions per app. | T3-T7 within tolerance; same curve class. |
| PARITY-OVF-03 | Capture each dismiss path (G2-G5). | T8 within tolerance for each path; the action starts before the popup is gone. |
| PARITY-OVF-04 | Interruption (G6) and spam (10 cycles in 2 s). | T9: no jump > 2 %; ends in the right state; no stutter. |
| PARITY-OVF-05 | 20 open/close cycles on the slowest phone: `dumpsys gfxinfo` for both apps plus the Macrobenchmark journey. | T10: Flash's jank % ≤ Telegram's; P90 `frameOverrunMs` ≤ 0. |
| PARITY-OVF-120HZ | Repeat 02 and 05 on a 90/120 Hz phone. | Same tolerances at the higher rate. |
| PARITY-OVF-DESK | Telegram Desktop vs Flash desktop at 100 % and 150 % OS scale; mouse, hover, Esc, arrow keys, Enter. | T1-T9 within tolerance; the keyboard works. |
| PARITY-OVF-06 | TalkBack, font scale 200 %, RTL, phone landscape, 640 x 480 desktop window. | Edge cases 6-8 and 17 behave as written; nothing clipped or off-screen. |
| PARITY-OVF-SIGNOFF | The owner watches the side-by-side videos (normal and 0.25×) and the filled tolerance table. | The owner marks PASS. Only then may M1 be called "parity proven". |

---------------------------------------------------------------------------------------------------

## 11. Open questions for the owner (ask before building the affected part)

All five were answered by the owner on 2026-12-01 (Q4 and Q5 by accepting the recommendations). Do not re-ask them.

- **Q1 (ANSWERED).** Double-tap sends 👍 (D6).
- **Q2 (ANSWERED).** A per-chat accent takes precedence over sender name colours (D5).
- **Q3 (ANSWERED).** Every link tap asks before opening (D7).
- **Q4 (ANSWERED 2026-12-01).** Move the other five menus (F22) to the same component? **Yes, after
  `PARITY-OVF-SIGNOFF`: anchored menus move directly; context menus only after their own Telegram capture and parity
  addendum** (Phase 10 step 3).
- **Q5 (ANSWERED 2026-12-01).** If Telegram gives no haptic on a menu item, does Flash keep its Tick? **Yes, keep it**
  as a recorded identity deviation (the Haptics setting already turns it off).

## 12. Known risks

- The inline-time `Layout` (Phase 2) changes the height of most bubbles. It touches scroll anchoring, paging and
  album math. Phase 2 must rerun those tests and the owner must check BUB-03 on a phone.
- Emoji detection without a grapheme library is easy to get subtly wrong. The test table is the guard; expand it,
  never shrink it.
- Double-tap adds a single-tap delay wherever single tap does something. Today single tap only acts in selection
  mode, which D6 excludes. If a later change gives single tap a meaning (for example, opening details), revisit D6.
- The Telegram comparison in this plan is from memory until Phase 0 verifies it.
- M1's parity depends on measuring Telegram correctly. A capture at the wrong frame rate, or a guessed transform
  origin, produces a confident wrong result. The standard's 240 fps capture and median of 5 are the guard; do not
  shorten them.
- Telegram changes its UI (the 2026 Android redesign, T20 in the research doc). Record the version captured. Parity is
  against that version; a later Telegram change is a new capture, not a silent edit.
- A Compose `Popup` is a separate window on Android. If its first frame is late (standard T3), Phase 9 step 1 allows
  the in-screen overlay instead; do not ship a slow open to keep the default.
