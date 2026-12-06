# Component Research & Design Document — Hub v3 "Front Page"

> **SUPERSEDED 2026-12-06 (front page only):** the owner found this front page cluttered and chose design D "Badge" — see
> [`hub-v4-badge.md`](hub-v4-badge.md) and ADR-392. The HOME + pushed-lists navigation below (ADR-391) is still current.

**Status:** IMPLEMENTED IN PART (2026-12-05) — front page, the Line, HOME navigation (`9e24ba4b`, `ec5fa1bc`); unit-tested and rendered by the
desktop fixture, NOT device-verified. The list, reader, person and status restyle (note 6) and the 440dp desktop pane (note 8) are not done.
See "Implementation log".

**Component ID:** UI-058 (Hub tab), v3 redesign
**Last updated:** 2026-12-05
**Owner phase:** Hub integration — visual redesign. Port to Compose only after the owner approves the mock (`HUBV3-01..08`).

**Mock:** [`design/hub-v3/index.html`](../../design/hub-v3/index.html). Open it directly in a browser (no server, no build step).
Screenshots: `design/hub-v3/shots/` (regenerate with `node design/hub-v3/shots.mjs` from the repository root; it reuses the Playwright
installed for `design/hub-web/`).

---

## Component

`FlashHubScreen` / `FlashHubWorkspace` (UI-058): the Hub tab shown to devices enrolled in an organisation's Flash Hub, inside the Android
bottom navigation (UI-046) and the desktop navigation rail.

## Purpose

The owner, 2026-12-05: *"redesign hub screen because I look at it and I don't like it — it doesn't resonate — and don't take design
inspiration from the current design."*

The Hub has to do four small jobs: show what the organisation said (announcements), help you find a colleague and message them (directory,
departments), get you into organisation groups, and say honestly whether the link to the company hub is healthy. It is a **secondary**
surface in a LAN-first, privacy-minded P2P app. The owner has said repeatedly that "the hub is a simple thing".

### Why the current screen does not resonate (diagnosis, not a template)

Read from `docs/ui/hub-workspace-renders/` (the 2026-11-06 implementation):

- It is a **generic tabbed directory**: building icon + name, a connection chip with a chevron, a "Refresh now" text button, four
  underline tabs, then a section heading that repeats the tab name ("People · 5") and a help sentence. Every screen has the same
  administrative skeleton, so nothing has a voice.
- **Hierarchy is flat**: org name 18sp, section title 18sp, row names 16sp. Nothing leads.
- **Connection truth is scattered** over an icon, a label, a chevron, a strip and tinted boxes.
- **No people in sight**: the default view is a list of text rows; faces are small rounded squares that look like file icons.
- The history adds two constraints: 2026-10-20 was "too roundy", the ledger pass "too boxy", Atlas "too much information" and "an invented
  visual language". So the answer cannot be more cards, more chips, a new palette or more data.

## Research sources

Checked 2026-12-05. *verified* = read from the vendor's own page; *reported* = search-result summary of the vendor page; *observed* =
the reviewer's knowledge of the shipping product, not cited.

| Source | What it says / shows | Grade |
|---|---|---|
| Slack, "An overview of Slack's new design" — https://slack.com/help/articles/16764236868755-An-overview-of-Slacks-new-design | Home / DMs / Activity as a few top-level views; search beside the views; narrow windows fold views into "More". | reported |
| Slack, "A simpler, more organized Slack on your phone" — https://slack.com/blog/productivity/simpler-more-organized-slack-mobile-app | Earlier design had inconsistent entry points and complex menus; the most important screens belong at the top level. | reported |
| Linear, "How we redesigned the Linear UI" — https://linear.app/now/how-we-redesigned-the-linear-ui and changelog https://linear.app/changelog/2024-03-20-new-linear-ui | Rework of hierarchy, balance and density; Inbox notifications "emphasize the faces of your teammates"; simplified headers and filters. | reported |
| Linear changelog 2026-03-12 UI refresh — https://linear.app/changelog/2026-03-12-ui-refresh | "Calmer, more consistent interface", easier to scan. | reported |
| Microsoft Teams, "Designing activity feed notifications" — https://learn.microsoft.com/en-us/microsoftteams/platform/concepts/design/activity-feed-notifications | Feed item anatomy: avatar of who acted, a line for where it happened, a truncated preview. | reported |
| Apple HIG, Lists and tables — https://developer.apple.com/design/human-interface-guidelines/lists-and-tables | Inset grouped lists for settings-like content; the grouped style suits regular widths better than compact ones. | reported |
| Telegram channels (pinned bar, broadcast posts in the chat surface) | A broadcast feels like a conversation; the pinned bar keeps one notice on top. | observed |
| Signal (contacts, Stories off) | Very little chrome; type and spacing carry everything; no decoration that does not do work. | observed |
| Flash's own approved surfaces: chat redesign v2 (ADR-355; wallpaper curves, `docs/ui/chat-wallpaper-*.png`), radio v2 (small-caps section labels over hairline rows, `docs/ui/radio-gateway.md`), Nearby/Transfers refinement | What "the same app" means today. | verified in repo |
| Prior Hub records: `flash-hub-tab.md`, `hub-review-and-redesign-2026-10-20.md`, `hub-web-atlas-prototype.md` (SUPERSEDED), `hub-web-redesign-2026-10-25.md`, `hub-workspace-redesign.md` | Content, states, rejections. Read for **what not to repeat**, not for the look. | verified in repo |

## Existing approaches studied

1. **Workspace home with views (Slack).** A few top-level views; the most important things at the top level. Good for a primary work tool;
   for Flash it would turn a secondary tab into a second app shell.
2. **Inbox with faces (Linear, Teams activity).** Items led by the person who acted, type and source on a second line, density and
   contrast tuned so the list scans. Fits announcements; on its own it ignores the directory.
3. **Broadcast channel (Telegram).** The organisation talks to you in the chat surface, with one pinned bar. Very familiar, very
   "messaging app"; it hides the directory and a quiet organisation looks like a dead chat.
4. **Plain roster (Signal, Apple Contacts / inset grouped).** Search first, then people. Fast and calm; little emotional pull, and
   announcements lose their weight.
5. **Editorial front page (newspapers, Apple News' "Top stories" rhythm — observed).** A masthead, one lead story, short items, rules
   between sections. Hierarchy comes from typography and rhythm instead of boxes.

## What worked

- **One lead, then short items** (editorial) creates hierarchy without containers, which avoids both "too roundy" (cards) and "too boxy"
  (ledger cells).
- **Faces** (Linear) make an organisation feel like people, not records.
- **Few entry points, the important ones on top** (Slack): one home, with "All …" links to the full lists.
- **Search as a calm field near the top** (Signal, Slack): the directory's main task is one tap away.
- **Flash's own vocabulary**: radio v2's small-caps section labels over hairlines, the chat wallpaper's curves, Pulse teal only on things
  that are live or tappable.

## What did not work

- Segmented tabs as the top-level structure (current, 2026-10-20 and 2026-10-25): every section looks the same and the tab bar is chrome.
- Hero cards, stat tiles, count-ups, rings (2026-10-15/20): decoration with numbers nobody asked for.
- Card per announcement / per department (2026-10-20 "too roundy"); bordered table cells (ledger, "too boxy").
- A separate colour language (Atlas amber); five screens (Atlas).
- Repeating the tab name as a section heading with a help sentence (2026-11-06): administrative, not expressive.

## Chosen approach

### Concepts compared

| | **A — Front Page (recommended)** | B — Channel | C — Roster |
|---|---|---|---|
| Idea | The Hub reads like the front page of your organisation: masthead, the Line, one lead story, your department's faces, your groups. "All …" links open the full lists. | The organisation is a broadcast channel in the chat's own visual language (header, pinned bar, wallpaper, posts); People and Groups behind two buttons. | Directory first: large "People" title, search, one news line, your department's rows. |
| Main task (find + message a colleague) | 1 tap (faces) or search on screen | 2 taps, hidden behind a button | 1 tap |
| Announcements | Strong: lead story + latest | Strongest | Weak: a single line |
| Emotional pull | Masthead typography, the Line, faces | Familiar, alive when busy, dead when quiet | Low: closest to what the owner dislikes |
| Same app as Chats/Nearby/Transfers | Yes: Pulse teal, graphite, Flash type, chat wallpaper curves, radio v2 eyebrows | Yes (it *is* the chat look) | Yes |
| Risk | Home becomes a dashboard if sections grow → hard caps | Telegram clone; buries the directory | Flat again |

### Decision: A — "Front Page"

```
Phone (inside the UI-046 bottom nav)          Desktop (rail | Hub pane 440dp | detail pane)
┌──────────────────────────────────┐          ┌──┬──────────────────────┬──────────────────────────────┐
│ FRIDAY 5 DECEMBER        (curves)│          │⚡│ FRIDAY 5 DECEMBER     │                         [×]  │
│ Saltmarsh Engineering    28sp    │          │💬│ Saltmarsh Engineering │ PINNED · WHOLE COMPANY       │
│ Member · Engineering             │          │🏢│ Member · Engineering  │ The workshop closes early    │
│ ●━━━━━━━━━━━━━━━━━━━━━━━━━━━━━○  │ the Line │🧭│ ●━━━━━━━━━━━━━━━━━━○  │ on Friday 19 December  28sp  │
│ Connected · updated 2 min ago  ⟳ │          │⚙ │ Connected · …       ⟳ │ (OP) Owen Price · Admin · 1h │
│ [ 🔍 Search the organisation   ] │          │  │ [🔍 Search …        ] │                              │
│ ──────────────────────────────── │          │  │ NEWS     All news·12 →│ Body 16/26, 62ch measure     │
│ NEWS                All news·12 →│          │  │ lead + 1 latest       │ …                            │
│ 📌 PINNED · WHOLE COMPANY        │          │  │ ENGINEERING Everyone→ │ ─────────────────────────    │
│ The workshop closes early   24sp │          │  │ (PR)(KM)(ES)(YD)(MR)  │ 🔒 plain-text honesty line   │
│ on Friday 19 December            │          │  │ YOUR GROUPS  All → 7  │                              │
│ 2-line excerpt…                  │          │  │ …                     │                              │
│ (OP) Owen Price · Admin · 1h   • │          │(H)│                       │                              │
│ • Test rig B is back in service  │          └──┴──────────────────────┴──────────────────────────────┘
│ ──────────────────────────────── │
│ ENGINEERING       Everyone · 42 →│
│ (PR) (KM) (ES) (YD) (MR) (→)     │   faces 56dp, first names, "Head" in teal
│ ──────────────────────────────── │
│ YOUR GROUPS       All groups · 7 →│
│ [▣] Engineering all-hands        │
│ 🔒 Announcements are stored as … │
│  ( Chats | Hub² | Nearby | Settings )  ← UI-046 capsule
└──────────────────────────────────┘
```

**What makes it feel different from the current screen**

1. **A masthead, not a toolbar.** The organisation's name is the largest type on the screen (28sp, the only new size), on the page
   background, with no icon, no white header block and no tab bar. A date eyebrow above it makes the page "today's" page.
2. **The Line.** One 2dp line from a filled node (this device) to an open node (the company hub) carries every connection state:
   solid = connected, a travelling light = updating, dotted = offline/cached, amber dotted = trust needs renewal, faint with a dashed
   hub node = never loaded, broken in the middle = access removed. The words beside it always say the same thing (never colour alone).
   It replaces the current icon + label + chevron + strip combination with one quiet, recognisable signature.
3. **Typography and rules instead of boxes.** Sections are a hairline, a small-caps eyebrow (the radio v2 idiom) and content. The pinned
   announcement is a 24sp headline with a two-line excerpt and a byline: no card, no edge colour, no chips.
4. **Faces.** Your department appears as 56dp round avatars (the real `FlashAvatar` palette) with first names; presence dots only when
   known (D2). The organisation reads as people.
5. **Restraint.** The home shows at most: 1 lead, 1 latest item, ~6 faces, 3 groups. Everything else is one "All …" tap away.

## Why it was chosen

- It answers "doesn't resonate" with hierarchy, rhythm and a signature (the Line) rather than with more information, which is the
  failure mode of Atlas and the 2026-10-20 hero.
- It keeps every feature reachable (announcements, people, departments, groups, status, posting) with fewer controls than today: the
  segmented tabs, the section headings and help sentences, the status chip and chevron and the Refresh text button all go.
- Its look is made only from approved Flash material: Pulse teal and graphite slots, Flash type, the chat wallpaper's curves, radio v2's
  eyebrows, `FlashAvatar`, `FlashIcons`, the UI-046 nav and the desktop rail. No new hue.
- B is the strongest emotionally but hides the directory and risks a Telegram clone; C is the fastest but the least distinctive. A takes
  B's "the organisation speaks" (the lead story) and C's "search and people up front" (field + faces).

No ADR: no architecture, transport or data contract changes. Navigation inside the tab changes (segments → home + pushed lists); see
"What changes for Compose".

## Visual specification

Every value is a `FlashTheme` token unless marked **PROPOSED**.

| Element | Spec |
|---|---|
| Page | `backgroundApp` edge to edge, including behind the status bar. No surface header block. |
| Masthead curves | Three thin curves drawn with `accentPrimary` at ~24 % alpha, top-right, fading out downward (mask). The chat wallpaper's curve language, static. Off under `minimalChrome` / `ultraLowUi` (mock: Chrome = Minimal). |
| Date eyebrow | **PROPOSED `FlashTypography.eyebrow`** = `metadataEmphasis` (12/16 SemiBold) + 0.7sp tracking, uppercase at the call site; `textTertiary`. Locale-formatted weekday + day + month. |
| Organisation name | **PROPOSED `FlashTypography.masthead`** = 28/34 SemiBold, −0.4sp tracking; `textPrimary`; wraps to 2 lines max, then ellipsis. |
| Role line | `captionDefault` 14/20, `textSecondary`; `FlashHubMath.overviewRoleLine` (unchanged). |
| The Line | 14dp tall row, 14dp below the role line. Nodes 10dp: device = filled, hub = 2dp ring on `backgroundApp`. Wire 2dp, 4dp gaps from nodes. Colours by state below. |
| Status row | Under the Line; `metadataDefault` with the state word in `metadataEmphasis` `textPrimary`; whole row is one 40dp+ button opening Hub status. Trailing: refresh icon (44dp target, `textSecondary`) or a `Retry` text action (`textLink`, captionEmphasis) when offline/attention. |
| Attention note | Only for trust/clock/identity: `captionDefault` `textSecondary`, 2dp `attn` rule on the start edge, 12dp inset, the existing `FlashHubCopy` sentence + `Why?` link. |
| Search field | 46dp tall, `FlashShapes.button` (12dp radius), `backgroundSurface` fill, 1dp `borderSubtle`; search icon 20dp + `SEARCH_HINT` in `bodyDefault` `textTertiary`. Not a pill. |
| Section | 20dp horizontal margin (28dp in the desktop pane), 20dp gap, 1dp `borderDefault` rule, 40dp label row: eyebrow `textSecondary` left, "All … · N →" `captionEmphasis` `textLink` right (tabular numerals). |
| Lead story | Kicker eyebrow in `textLink` (pin glyph 14dp when pinned · scope). Headline `display` 24/32. Excerpt `bodyDefault` `textSecondary`, 2 lines. Byline: 24dp avatar + `metadataDefault` `textTertiary` with the author in SemiBold `textSecondary`; unread = 8dp `accentPrimary` dot at the end. Whole block one tap target, press = 6 % ink wash, 12dp radius (only visible while pressed). |
| Latest row | 8dp unread-dot column, title `bodyEmphasis` (unread) / `bodyDefault` (read), meta line `metadataDefault` `textTertiary`. |
| Faces | `LazyRow`, 56dp circle `FlashAvatar`, 14dp gap, first name `metadataDefault` `textSecondary` (ellipsis), "Head" in `textLink` 11sp SemiBold. Presence dot 14dp with a 2.5dp ring of `backgroundApp`, only when `online != null`. Last item: "All N" with a dashed `borderStrong` circle and arrow. |
| Group row | 44dp tile (14dp radius, avatar palette pair by name, group glyph), name `bodyEmphasis`, "12 members · 5 online" `metadataDefault` `textTertiary`; Join / Request in `textLink`, Pending in `textTertiary`. |
| Footer | `ANN_HONESTY` with the lock glyph, `metadataDefault` `textTertiary`. |
| Reader | Kicker, title in `masthead` 28/34, byline with 32dp avatar, body **PROPOSED `FlashTypography.bodyReading`** 16/26 at ≤ 62ch, honesty line under a hairline. |
| Person (sheet / detail) | 72dp (sheet) / 96dp (pane) avatar, name in `masthead`, role line, reach sentence with icon (Wi-Fi `statusOnline`, relay `accentPrimary`, unknown/offline `textTertiary`), Message = `accentFill`/`onAccentFill` 48dp button 12dp radius, Call (LAN only) `backgroundSurfaceStrong`, "Pair with this colleague" text button, honesty/unpaired footer. |
| Pushed lists | 56dp top bar with back + `headingMedium` title; People has the search field, department chips (8dp radius, selected = inverted `textPrimary` fill) and letter eyebrows; rows 44dp avatar, no dividers. |

Line colours: connected/updating `accentPrimary`; offline `statusOffline` dotted (4dp dash / 5dp gap); attention `attn` dotted;
never `borderStrong` 2dp dots + dashed hub ring; removed `textTertiary`, broken across the middle 12 %. `attn` = `accentSecondary` in dark
(spark400) but **spark700 in light**, because light `accentSecondary` #E8950A is 2.22:1 on `backgroundApp` and fails the 3:1 non-text
minimum (see contrast table). This is a call-site choice, not a new token; if the port wants a token, add `FlashColors.attention`.

## Interaction specification

- Status row tap → Hub status sheet (phone) / detail pane (desktop) — existing `FlashHubStatus` content, restyled as rows.
- Refresh icon → `actions.onRefresh`; disabled with "Updating…" spoken label while refreshing. Retry text in offline/attention.
  Pull-to-refresh stays on the phone list.
- Lead / latest row → reader (phone push) or detail pane (desktop); marks read (existing `onMarkRead`).
- Face / person row → person sheet (phone) or detail pane (desktop).
- "All news / Everyone / All groups" → pushed list in the Hub pane; back returns to the front page at its scroll position.
  People top bar has a "Departments" action; a department row selects that department's filter in People (see open question 4).
- Reselecting the Hub nav item: on a pushed list → back to front page; on the front page → scroll to top (replaces
  `FlashHubMath.ReselectResult.JUMP_TO_NEWS`).
- Posting (heads/admins, `HubPostingRights`): "Share an update" text action under the news section and in the News list; existing composer.
- Keyboard (desktop): `/` or Ctrl+F focuses search; Tab order masthead status → refresh → search → sections; Esc closes the detail pane.

## Animation specification

`FlashMotion` tokens throughout; every animation has a `reduceMotion` end state.

| Trigger | Motion | Spec |
|---|---|---|
| First composition per Hub visit (not on every recomposition, not on back from a list) | Sections fade + rise 8dp | `NormalMillis` 200 + `Decelerate`, stagger `StaggerStepMillis` 24, max `MaxStaggerSteps` 6. Reduced: none. |
| Refresh running | A 64dp soft light travels along the wire from the hub node to the device node | 1400ms `Standard` easing, repeat while refreshing; one `rememberInfiniteTransition` only while UPDATING. Reduced: no light; the word "Updating…" carries it. |
| Line state change | Wire style crossfade | `FastMillis` 120. |
| Announcement read | Unread dot scales to 0 | `FastMillis` 120 `Accelerate`. |
| Press on any row | Ink wash 6 % | `PressMillis` 65 / `ReleaseMillis` 280 (existing `hubClickable` press scale removed: rows should not shrink). |
| Push to a list / reader (phone) | Existing `screenPushEnter/PopExit` | unchanged. |
| Person / status sheet | Existing `FlashSheetHost` spring | unchanged. |
| Desktop detail change | Crossfade | `FastMillis` 120. |

No looping decoration anywhere else (no breathing dots, no shimmer except the existing first-load skeleton rows).

## Gesture specification

Pull-to-refresh on the phone front page and lists (existing indicator). Faces row scrolls horizontally; it must not steal vertical
drags (Compose `LazyRow` default). Sheets dismiss by drag. RTL: the Line mirrors (device node at the start edge, light travels end →
start), faces and the "→" arrows mirror via `LayoutDirection`.

## Accessibility requirements

Contrast computed 2026-12-05 with the WCAG formula (script `node` one-off; values are the `FlashColors` slots used by this design):

| Text / mark | Light on `backgroundApp` #F5F6F8 / on `backgroundSurface` #FFF | Dark on `backgroundApp` #07080A / on `backgroundSurface` #181C26 | Needs |
|---|---|---|---|
| `textPrimary` (org name, titles) | 16.09 / 17.39 | 18.53 / 15.75 | 4.5 |
| `textSecondary` (role, excerpt, eyebrows) | 7.95 / 8.60 | 9.19 / 7.82 | 4.5 |
| `textTertiary` (date eyebrow, meta, footer) | 5.76 / 6.23 | 7.18 / 6.10 | 4.5 |
| `textLink` (kicker, "All …", Retry) | 4.82 / 5.21 | 10.21 / 8.68 | 4.5 |
| `accentPrimary` Line + unread dot (non-text) | 3.46 / 3.74 | 8.08 / 6.87 | 3.0 |
| attention mark: light spark700 / dark spark400 | 4.71 / 5.10 | 11.65 / 9.91 | 3.0 (also passes 4.5 as text) |
| light `accentSecondary` spark500 — **rejected** | 2.22 / 2.40 | — | 3.0 |
| `statusOffline` dotted Line, grey presence dot | 4.16 / 4.50 | 4.45 / 3.79 | 3.0 |
| `statusOnline` presence dot | 3.32 / 3.59 | 11.50 / 9.77 | 3.0 |
| `onAccentFill` on `accentFill` (Message, Retry button) | 5.21 | 5.85 | 4.5 |
| nav badge white on light `textError` #B32626 | 6.52 | (existing `badgeColors` picks the dark ink) | 4.5 |
| `borderStrong` dotted "never" Line | 2.02 | 2.33 | decorative; the words "Not loaded yet" carry the state |

- The Line is `contentDescription`-less decoration; the status row button speaks "Connected, updated 2 minutes ago. Open hub status"
  (existing `hubWorkspaceConnection` + `STATUS_OPEN`), with a polite live region.
- Headings: org name, each eyebrow and the reader title carry `heading()`.
- Faces: each is one button named "Priya Raman, head of Engineering"; presence via the existing reachability phrase, not the dot.
- Unread is spoken ("…, unread"), never only the dot.
- Large text (200 %): masthead wraps to 2 lines then ellipsis; faces names ellipsize; the status row wraps; the refresh control stays
  an icon with a label. Touch targets ≥ 48dp (44dp visual icon buttons sit in 48dp hit areas).
- Reduced motion: see the animation table.

## Responsive behavior

| Width | Layout |
|---|---|
| Phone < 600dp | Single column, 20dp margins, bottom nav overlays (content padded by `hubContentPadding(bottomInset)`). Reader pushes; person/status are sheets. |
| Tablet / unfolded 600–840dp | Navigation rail (AD-6). Front page in a centered 560dp column; reader/person open in a detail pane only after a selection (no permanent empty pane). |
| Desktop / expanded ≥ 840dp | Rail · Hub pane (440dp default, resizable with the existing splitter, 28dp margins) · detail pane. Detail shows reader / person / Hub status; opening a chat from Hub uses the existing conversation pane behaviour (2026-11-18). Reading measure ≤ 62ch, centered in the detail pane. |

## Dark-mode behavior

Same slots, deliberately not inverted: the page is `void` #07080A so the masthead and the Line sit on near-black, avatars use the dark
palette pairs (light text on deep fills), the masthead curves stay at the same alpha (they read slightly stronger on void, which is
intended), the attention colour switches to spark400. Verified visually in `shots/02,04,07,09,12,14`.

## Performance considerations

One `LazyColumn` with stable keys (`"mast"`, `"news-lead-$id"`, `"news-$id"`, `"faces"`, `"group-$id"`, `"foot"`); faces in one
`LazyRow` keyed by device id. The Line is one `Canvas`; its infinite transition exists only while refreshing and not under reduce
motion. The masthead curves are a single cached `Path` drawn once (`drawWithCache`). No count-ups, no per-row infinite animations.
Home caps (1 lead, 1 latest, 8 faces, 3 groups) keep the first frame small regardless of organisation size.

## Implementation notes — what changes for Compose

**Target files** (`ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/hub/` unless noted). No dependency, no repository, wire,
schema or `FlashHubActions` change.

1. **Tokens (`:ui:theme`)** — add `FlashTypography.masthead` (28/34 SemiBold −0.4sp), `eyebrow` (12/16 SemiBold +0.7sp) and
   `bodyReading` (16/26). No colour tokens (optional `attention` slot only if the port prefers a token to the call-site choice).
2. **`FlashHubMath`** — add `lineState(state: HubUiState, link: HubLinkState): FlashHubLineState`
   (`CONNECTED, UPDATING, OFFLINE, ATTENTION, NEVER, REMOVED`) derived from the same inputs as `strip()`; keep `strip()` for the
   attention note text. Unit-test every `HubLinkState × HubSyncStatus × lease/clock/identity` combination.
3. **`FlashHubLine.kt` (new)** — the Canvas Line + status row + attention note; replaces `FlashHubWorkspaceHeader`'s connection row
   and the status strip.
4. **`FlashHubFrontPage.kt` (new)** — masthead (date eyebrow, name, role, curves gated by `hubDecorAllowed`), search field, news lead +
   latest, faces `LazyRow`, groups, footer, empty/never/removed statements. Faces source: the caller's department members from the
   existing data (`departmentMembers` for `myDepartmentId`); admins without a department see department heads (open question 2).
5. **Navigation inside the tab** — replace `FlashHubSegment` tabs with `FlashHubView { HOME, NEWS, PEOPLE, DEPARTMENTS, GROUPS }` in
   `FlashHubSelection`; bump `FlashHubSelectionCodec` (old saved segment → HOME; keep decoding old values). Deep links
   (`FlashHubMath.Route`) open the reader/person over HOME. `ReselectResult` becomes `POP_TO_HOME` / `SCROLL_TOP`.
   The route still drives repository queries per view (People filter, department members) exactly as segments do today.
6. **Restyle existing parts, do not rewrite logic** — `FlashHubNews.kt` (list rows + reader), `FlashHubPeople.kt` (rows, chips, person
   sheet), `FlashHubOrg.kt` (department rows), groups, `FlashHubStatus.kt` (rows). Remove card containers, edge colours, chip badges,
   `HubShapes` squircle avatars (use `FlashAvatar`), and `hubClickable`'s press scale.
7. **Remove** `FlashHubWorkspaceSection`, the segment bar, the "Refresh now" text button and the header chevron (status row replaces
   them). Keep `FlashHubCopy` sentences; add only `Everyone`, `All news`, `All groups`, `Your groups` labels (new copy, owner to confirm).
8. **Desktop** — Hub pane default width 440dp (existing splitter), detail pane routing per "Responsive behavior".
9. **Previews and render fixture** — update `FlashHubPreviews.kt` and `desktop/.../FlashHubWorkspaceRenderTest.kt` to capture the
   front page in the mock's states (fresh/offline/trust/never/no-news/removed, light/dark, 200 % font, desktop with reader).
10. **Tests** — update `FlashHubNavigationTest`, `FlashHubWorkspaceTest`, `FlashHubNoDeadActionsTest`, `FlashHubScaleTest`,
    `FlashHubSituationsTest`, selection-codec tests; add `FlashHubLineStateTest`.
11. **Gate** (through the lock script only): `tools/flash-gradle.cmd :ui:theme:jvmTest :ui:chat:jvmTest --tests '*FlashHub*'
    :ui:chat:testAndroidHostTest --tests '*FlashHub*' :app:assembleDebug :desktop:compileKotlinJvm`, then the render fixture with
    `FLASH_HUB_RENDER_DIR`, then `HUBWORK-*` / new device checks.

## Testing checklist

- [x] Web mock: light, dark, member/admin, full/reduced motion, full/minimal chrome, 8 states — 15 state shots + 2 full-page shots,
      headless Chrome, zero console errors (`design/hub-v3/shots/`).
- [ ] Owner review of the mock (`HUBV3-01..08`); the owner asked for the port on 2026-12-05 without answering the open questions
- [x] Compose preview and desktop render fixture (2026-12-05: front page fresh, refreshing, trust, no news, never loaded; light/dark; 200 %)
- [ ] Physical device (Android) and installed desktop
- [ ] Dark mode
- [ ] Large font / display size
- [ ] RTL
- [ ] Reduced motion
- [ ] Performance spot-check (refresh light on a MEDIUM-tier phone)

## Implementation log

### 2026-12-05 — Phases 1 and 2 (`9e24ba4b`, `ec5fa1bc`)

The owner asked for the port to start without answering "Open questions". The port uses the mock's defaults: keep the date eyebrow;
faces = your department, with department heads for an administrator without a department; desktop person tap opens the profile in the
detail pane; a department row still opens the department page, and People has a "Departments" action; keep the curves. `HUBV3-08`
records that the answers are still owed.

**Built**

| Note | What | Where |
|---|---|---|
| 1 | `FlashTypography.masthead` 28/34 −0.4sp, `eyebrow` 12/16 +0.7sp, `bodyReading` 16/26 | `:ui:theme` `FlashTypography.kt`, `FlashHubTypographyTokensTest` |
| 2 | `FlashHubLineMath.lineState/status/attentionNote/infoNote` | `FlashHubLineMath.kt`, `FlashHubLineStateTest` (13, all link × sync combinations) |
| 3 | The Line (Canvas), status row, attention note | `FlashHubLine.kt` |
| 4 | Front page items with the design's keys; masthead curves; faces; lead/latest; groups; footer | `FlashHubFrontPage.kt`, `FlashHubFrontMath.kt`, `FlashHubFrontMathTest` (8) |
| 5 | `HOME` view, pushed lists with a back bar, reselect `SCROLL_TOP`/`POP_TO_HOME`, back to HOME, codec v3 | `FlashHubScreen.kt`, `FlashHubRoute.kt`, `FlashHubMath.kt` |
| 7 | Removed the workspace header and section, segment bar, status strip view | `FlashHubWorkspace.kt`, `FlashHubParts.kt` |
| 9 | Previews (front page in 5 states) and render cases (`phone-front*`, `desktop-front-reader`) | `FlashHubPreviews.kt`, `FlashHubWorkspaceRenderTest.kt` |

**Deviations from the notes**

- The view type keeps its name `FlashHubSegment` (now `HOME, NEWS, PEOPLE, DEPARTMENTS, GROUPS`) instead of `FlashHubView`: hosts, previews
  and saved state use it.
- `lineState` takes `nowMs` (the lease needs it).
- The attention note is not hidden while offline. The old strip let "Offline" outrank "trust ends in 2 days", which would leave an amber
  Line without its reason.
- The attention colour uses `FlashColors.statusTransfer`. It is exactly spark700 in light and spark400 in dark, so no new token was added.
- Opening an announcement now marks it read: the front page shows only two lines, so reading means opening.
- The front page always lands on HOME. `FlashHubMath.defaultSegment` ("News first when unread") is removed; the lead story carries the news.
  The last view is still written to `FlashHubUiPrefs` but not read.
- The date eyebrow is English ("Saturday 5 December"), like the rest of the Hub copy, computed from the platform calendar's local date.
- New copy, owner to confirm: "All news", "Everyone", "All groups", "Your groups", "Department heads", "Back to the front page", "All N".

**Verified (host only)**

`:ui:theme:jvmTest` 117/117, `:ui:chat:jvmTest --tests '*FlashHub*'` 236/236, `:ui:chat:testAndroidHostTest --tests '*FlashHub*'`
226/226, `:app:assembleDebug`, `:desktop:compileKotlinJvm`, `:desktop:compileTestKotlinJvm`. The render fixture produced every
front-page case; they were looked at. Mutation checks: the offline rule of the Line (2 tests failed) and "you are never a face"
(1 test failed), both restored.

**Not done (next)**

- Note 6: restyle News rows, the reader (masthead title, `bodyReading`, 62ch), People rows and chips, the person sheet/pane, department
  rows, group rows (44dp tile, text actions) and the status sheet. They still use the v2 cards, chips and squircles.
- Note 8: the desktop Hub pane is not 440dp by default. It still uses the adaptive two-pane width.
- First-composition stagger per Hub visit applies only to the section heads, not every block.
- Device checks `HUBV3-09..16`.

## Known limitations

- The mock is HTML: fonts are Roboto/Segoe UI as installed; Compose text metrics will differ slightly. Geometry and hierarchy are the
  contract, not pixels.
- Search results, the composer, group join flows and the department page are not mocked; they keep their current behaviour, restyled.
- "Everyone · 42" and "All news · 12" counts: news total needs the repository's count of live announcements (the UI currently receives
  the list; counting it is enough — no new query).
- The date eyebrow is new information (small); see open question 1.

## Future improvements

- If the organisation posts often, a second lead (latest unpinned) could join the pinned one — only after real usage shows it.
- Group tiles could show the group's own avatar once groups have one.

## Open questions for the owner

1. **Date eyebrow** ("FRIDAY 5 DECEMBER") — keep it as the front-page cue, or remove it?
2. **Faces strip** — your department (mock) or "people you talk to most"? For admins without a department: department heads?
3. **Desktop person tap** — show the profile in the detail pane (mock), or open the conversation directly in the conversation pane?
4. **Department page** — today a department opens a page with heads, members, groups and news. In v3 a department row filters People.
   Is the filter enough, or should the department page stay?
5. **Masthead curves** — keep the chat-wallpaper curves behind the name, or flat?

## What makes this Flash?

The Line is the app's own idea made visible: a device and the thing it talks to, joined or not, said in words. Everything else is
Flash's existing material arranged with more conviction — Pulse teal only where something is live or tappable, graphite surfaces, the
chat wallpaper's curves, the radio page's small-caps labels, the same avatars as Chats — so the Hub stops looking like an admin form and
starts reading like the front page of the people you work with, without becoming a second app or a dashboard.
