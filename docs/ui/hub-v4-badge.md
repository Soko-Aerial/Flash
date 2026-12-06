# Component Research & Design Document — Hub v4 "Badge" home

**Status:** IMPLEMENTED (2026-12-06). Host-tested and rendered by the desktop fixture; NOT device-verified (`HUBV4-01..08`).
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
