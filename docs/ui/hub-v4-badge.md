# Component Research & Design Document — Hub v4 "Badge" home

**Status:** IMPLEMENTED (2026-12-06), home and every screen behind it ("Other screens" below). Host-tested and rendered by the desktop fixture; NOT device-verified (`HUBV4-01..13`).
**Component ID:** UI-058 (Hub tab), v4 home; UI-046 (bottom navigation) restyle
**Supersedes:** the front page of [`hub-v3-redesign.md`](hub-v3-redesign.md) (masthead, the Line, lead story, faces strip, groups rows).
The v3 navigation model (HOME + pushed lists, ADR-391) is kept.
**Mock:** [`design/hub-v4-options/index.html`](../../design/hub-v4-options/index.html), option **D "Badge"** (open the file directly in a
browser; light/dark toggle at the top). Source canvas: `Launcher.dc.html` (scratch, not in the repository); every measurement below is
copied from it.

---

## Purpose

The owner looked at the v3 front page on the phone after being invited to the test Hub and said, 2026-12-06: *"I don't like it still"*,
asked for design options only, picked **D**, and asked for it to be implemented *"pixel perfect"*. The reason given: v3 *"looked cluttered,
a lot of things and not giving easy UI"*. The owner also liked D's bottom nav, which is *"a little rectangular on mobile"*.

So the home does three things and stops:

1. Says which organisation this device belongs to and whether the link is healthy (the membership card).
2. Opens the three lists (News, People, Groups) with one summary line each (the doors).
3. Shows one latest announcement.

Everything else (search, compose, departments, group actions, faces strip, honesty footer) lives one tap away inside the lists.

## Options considered (2026-12-06)

| Option | Idea | Why not chosen |
|---|---|---|
| A "Main" | A calmer v3: title, status line, three summary cards | Still a page of sections; owner wanted fewer things |
| B "Channel" | News as a chat-like channel, people and groups as chips | Makes News the whole tab; colleagues and groups hide |
| C "Directory" | People first, news as a single strip | Good for finding colleagues, weak for news |
| **D "Badge"** | Membership card + three doors + one latest item | **Chosen.** Fewest elements, every list one tap away |

## Layout (design D, 390 × 844 phone)

| Element | Specification |
|---|---|
| Page | `backgroundApp`; first item padded 20dp below the status bar; side margin 16dp (28dp at ≥ the wide-pane width); 20dp between sections |
| **Membership card** | Radius 20dp, padding 20dp. Fill: `accentFill` on light; on dark `accentFill` mixed 50% into `backgroundApp` (≈ `#135F58`, mock `#085F58`). Text `onAccentFill` (light) / `textPrimary` (dark); secondary text the same at 78% |
| Card curves | Two 1.5dp strokes at 22% of the card text colour, the mock's SVG paths in dp (358 × 200, 40dp past the end edge, 20dp above the top), mirrored in RTL; skipped under minimal chrome / ultra-low UI |
| Eyebrow | "MEMBER OF", `eyebrow` (12/16 SemiBold, 0.7sp) |
| Organisation | 26/32 Bold, −0.4sp, 6dp under the eyebrow, two lines max |
| Self row | 16dp below; 44dp avatar (device-id seed, same colours as People), name 16/22 SemiBold, role line 13/18 |
| Divider | 16dp below; 1dp, card text at 22% |
| Status row | One button opening Hub status, ≥ 44dp tall with the words 12dp under the divider and 20dp of card below them. 8dp dot, **word** in SemiBold + " · detail", "Details" at the end (78%). When the status asks for a retry the end is a separate "Retry" button instead |
| Dot | Connected / updating `#7CF0A8`; attention `#FFB84D`; offline / removed card text at 55%; never synced a 1.5dp ring. Decoration only: the words carry the state |
| Notes | The v3 attention note ("Why?") and info note sit under the card when present |
| **Doors** | One `backgroundSurface` card, radius 16dp; rows padded 14 × 16dp, 14dp gap, 1dp `borderSubtle` dividers |
| Door icon | 40dp tile, radius 12dp, accent wash (10% light / 12% dark), 20dp icon in `textLink`: Announcement, Group, Grid (new `flash_ic_grid`) |
| Door text | Title 16/22 SemiBold; line 13/18 `textSecondary`, one line, ellipsis |
| News door | Unread pill: ≥ 22dp tall, ≥ 34dp wide, radius 11dp, `accentFill` / `onAccentFill`, 12sp Bold tabular; line = "Pinned: <title>", the newest title, or "No news yet". Hidden when the hub has no announcements API |
| People door | "41 colleagues · 2 reachable now" (reachable = LAN or hub); up to three 28dp faces in 32dp `backgroundSurface` rings, overlapping 8dp, heads first |
| Groups door | "3 joined · 4 you can join", "No groups yet", "Requests waiting for approval", or the load error |
| **LATEST** | Eyebrow in `textTertiary` padded 4dp, 8dp above a surface card (radius 16dp, padding 12 × 16dp, 12dp gap): 36dp author avatar, title 15/21 SemiBold (two lines), "author · scope · age" 13/18 `textTertiary`. The item is never the News door's headline; one item alone stays in the door |

Copy and rules live in `FlashHubFrontMath.badge` / `peopleLine` / `groupsLine` and `FlashHubCopy.BADGE_*` (unit-tested in
`FlashHubFrontMathTest`). The composables only lay it out (`FlashHubFrontPage.kt`).

### States

| Mode | Home |
|---|---|
| Fresh / offline / attention | Card + notes + doors + latest |
| First load | Card ("Updating…") + the loading skeleton |
| Never synced and offline | Card ("Not loaded yet", Retry) + the existing empty state with Retry |
| Removed by the organisation | Unchanged: the screen's removed state replaces the home |

## Bottom navigation (UI-046 restyle)

Design D's bar replaces the full capsule on phones:

| Property | Before | Now |
|---|---|---|
| Bar | 60dp, full capsule, hairline border + shadow | **64dp, 24dp corners**, shadow only (hairline only under minimal chrome) |
| Margins | 16dp sides, 12dp bottom | 16dp sides, **16dp bottom** (`contentInset` 88dp) |
| Selected chip | tab width − 8dp, 44dp, full capsule, accent 16% | **≤ 72dp wide, 52dp tall, 16dp corners**, accent wash 10% light / 12% dark |
| Icon | 24dp, `accentPrimary` when selected | **22dp**, `textLink` when selected (as the label) |
| Label | 14sp caption | **12sp** metadata, 3dp under the icon |

The sliding chip, squash-and-stretch, icon motions, reselect ring and badges are unchanged.

## Other screens (second pass, 2026-12-06)

The owner liked the home and asked for "the other screens" to be designed the same way and wired. Mock:
[`design/hub-v4-screens/index.html`](../../design/hub-v4-screens/index.html) (nine phones, light/dark toggle). Every screen behind the home
now uses one language:

| Part | Specification |
|---|---|
| Page | `backgroundApp`, the 56dp list bar (back, title, optional text action, search), side margin 16dp |
| Section label | `eyebrow` (12/16 SemiBold, 0.7sp) in `textTertiary`, 4dp inset, 20dp above (8dp for the first) and 8dp above its card. People letters use `textLink` and stick |
| Card | 16dp corners, `backgroundSurface` (`backgroundSurfaceSubtle` inside a sheet); rows are separate LazyColumn items that take the corners of their position (`HubRowPos`), with a 1dp `borderSubtle` hairline under every row but the last |
| Row | 16dp horizontal padding, 40dp face (circle) or tile (12dp corners, initials on the avatar colour, or an icon on the accent wash), title 16/22 SemiBold, line 13/18 `textSecondary`, chevron when it opens something |
| Small button | 32dp visual in a 44dp target, 10dp corners: filled (Join, Ask to join), accent wash (Open, Message), disabled (Waiting) |
| Wide button | 48dp, 12dp corners: filled for the main action, accent wash for the others |
| Small print | 12/16 `textTertiary` under the last card |

| Screen | What changed |
|---|---|
| News | "New announcement" row (posters only), PINNED and LATEST cards of announcement rows: 36dp author face, title 15/21 (SemiBold + accent dot while unread, Medium once read), two lines of the body, "author · scope · age" with a pin glyph. The "More" button is gone: long press (and the screen-reader action "More actions") opens Copy / Edit / Pin / Delete. Read-on-view marking unchanged |
| Announcement | Full text on the page: "SCOPE · PINNED" accent line, title 24/30 Bold, author face with "role · age · edited", hairline, body at `bodyReading` (16/26), then one card of the allowed actions (Copy text, Pin/Unpin, Edit, Delete in the error colour), plain-text notice |
| People | Filter pills (32dp, 8dp corners, accent fill when selected), sticky letters, one card per letter; role as a wash badge, "Paired" as quiet text, presence dot ringed in the card colour only when known. At large text "Departments" becomes a building icon with the same label, and badges move under the name |
| Colleague | Sheet (or wide pane with Close): 72dp face, name 22/28 Bold, department, Head/Paired badges, one card with reachability (tone tile) and "ID ending …" (+ "Verified by your company server"), Message (filled) and Call (wash), Pair, pairing notes as small print |
| Departments | YOUR DEPARTMENT and OTHER DEPARTMENTS cards (no label without a department of your own); row line "people · groups · heads" |
| Department | Back, 56dp tile + name 24/30 + counts, HEADS (row opens the person, Message button), MEMBERS (five, then "See all N people" opening People filtered to it), GROUPS, NEWS |
| Groups | YOURS then one card per department, small button per row, "Review group join requests" row with the waiting count, limitation small print |
| Hub status | HUB STATUS eyebrow, dot + state word 22/28 Bold + detail, the four rows in one card (icon tile in the row's tone), the trust explanation, Refresh (wash) |
| Search | 44dp field on the surface colour, results as PEOPLE (+ "See all people"), DEPARTMENTS, NEWS and GROUPS cards |

Wiring: every action is the existing one (`FlashHubActions`, selection changes in `FlashHubScreen`); nothing new reaches the repository.
The new copy is `ANN_MORE_ACTIONS`, `PERSON_VERIFIED`, `DEPT_OTHERS`, `deptSeeAll`, `groupsRequestsWaiting`. Parts live in
`FlashHubListParts.kt`; `hubInkClickable` gained an optional `onLongClick`.

## Accessibility

- The organisation name is a heading; the status row speaks "word, detail. Open hub status".
- Each door is one button whose label carries its line (and "N unread items" for News). The pill and faces are cleared from semantics.
- The latest card speaks title, meta and "Unread".
- Large text: the dot centres on the first line at any font scale (line height in sp); the pill grows with its text. Rendered at 2×.
- Contrast: card text on `accentFill` is the existing on-fill pair; selected nav icon and label use `textLink` (4.5:1).

## Performance

The home is five `LazyColumn` items at most (`badge`, `notices`, `doors`, `latest-<id>`, or the loading/empty item). The badge is computed
once per data change (`remember` keyed on state, link, minute, news, people, groups). The curves are one cached path. No looping animation.

## Implementation log

- **2026-12-06** — Implemented on `feature/telegram-audit-p1w2-p2`: `FlashHubFrontMath.badge` (+ 4 tests), `FlashHubCopy.BADGE_*`,
  `FlashIcons.Grid`, `FlashHubFrontPage.kt` rewritten (v3 masthead, Line, lead, latest rows, faces strip, section heads and search field
  removed; `FlashHubListBar` kept), `FlashHubScreen.kt` wiring (People door opens everyone), `FlashBottomNav.kt` restyle. The Line
  composable in `FlashHubLine.kt` is no longer used on the home (its state rule still drives the dot). ADR-392.
  Verified: `:ui:chat:jvmTest` hub + shell (214 tests, 0 failures), `:app:assembleDebug`, `:desktop:compileKotlinJvm`, render fixture
  (`phone-front*`, `phone-large-text`, `phone-loading`, `phone-offline`, new `phone-front-latest[-dark]`) inspected against the mock.
  The debug APK installed in place on the V760, but the phone was locked so it was not looked at. Device checks `HUBV4-01..08`.
- **2026-12-06 (second pass)** — The other screens (News, announcement, People, colleague, Departments, department, Groups, Hub status,
  search) redesigned to the same language (mock `design/hub-v4-screens/index.html`) and wired to the existing actions. Department page
  members preview 25 → 5. Verified: `:ui:chat:jvmTest` hub + shell (14 suites, 214 tests, 0 failures), `:app:assembleDebug`, desktop render
  fixture `v4-*` (light, dark, 200 % text) inspected against the mock; two large-text defects (People title squeezed by "Departments",
  group lines cut) fixed and re-rendered. The phone was not connected, so nothing was installed. Device checks `HUBV4-09..13`.
