# Component Research & Design Document — Organisation onboarding (chooser, list, join sheet, pending card)

**Status:** IMPLEMENTED, host-verified (designed and built 2026-12-10; device checks OJR-09..18 owed)
**Component ID:** UI-080
**Last updated:** 2026-12-10
**Owner phase:** M7 of [`docs/plans/MASTER-MULTITENANT-PLAN.md`](../plans/MASTER-MULTITENANT-PLAN.md) §11 (explain-back in §15)

---

## Component

- `FlashOrgChooserScreen`: the first-run question.
- `FlashOrgListScreen`: search and browse the master's signed list.
- `FlashOrgJoinSheet`: one organisation and the request form.
- `FlashOrgPendingCard`: the waiting request. It appears in Settings, and in a slim variant as a chat-list banner.
- `FlashOrgLogo`: a 40dp tile with 10dp corners.
- `FlashOrgJoinMath` and `FlashOrgJoinCopy`: the pure decisions and the §11.4 strings.

Package `com.transfer.flash.ui.orgs` in `:ui:chat` (commonMain), shared by Android and desktop.

## Purpose

Today a device joins an organisation only through an invite link that an administrator sends it. The master server
(M3–M6) now publishes a signed list of organisations that chose to be listed, and accepts a "request to join" that the
organisation's admin answers in the console. These screens let a person:

1. say on first run whether they belong to an organisation (or skip it);
2. find theirs by name;
3. send a request with their name and an optional note;
4. see that the request is waiting, cancel it, and learn the outcome;
5. still use an invite link, which stays the faster path.

An organisation the device is already in, and the nearby (LAN) use of Flash without any organisation, are never blocked.

## Research sources

- The owner's decisions D-2 (one organisation at a time), D-6 (two listing switches), D-12 (standalone hubs unlisted) in
  `docs/plans/FLASH-MASTER-ROADMAP.md`.
- Plan §8 (signed list), §9 (join requests), §11 (this phase) and the §11.4 string table.
- Flash's own Hub v4 "Badge" language (`docs/ui/hub-v4-badge.md`): surface cards of hairline rows, 40dp tiles, 48dp wide
  buttons, designed empty states. The new screens reuse those parts (`FlashHubListParts.kt`, `FlashHubParts.kt`).
- Patterns studied (descriptions only, no code or assets): Slack's "Find your workspace" (email-first), Microsoft Teams'
  "Join a team" (search plus code), Discord's server discovery (browse a public directory), Zoom's SSO domain field.

## Existing approaches studied

| Approach | Idea | Fit for Flash |
|---|---|---|
| Email-first (Slack) | Type a work email; the service lists workspaces for that domain | Needs accounts and email verification, which Flash devices do not have; leaks membership by domain |
| Code or domain field (Teams, Zoom SSO) | Type a team code or a company domain | Works, but it is an invite link in another form: no discovery |
| Public directory (Discord discovery) | Browse and search listed communities, request or join | **Matches the signed list:** organisations choose to be listed (D-6), the device asks, an admin answers |
| First-run onboarding carousel | Several pages that explain the product before use | Rejected: Flash works without any organisation; one question is enough |

## What worked

- One question on first run with three plain answers, and "Not now" as an equal choice, not a hidden link.
- A directory with search, where each row has a logo or initial, the name and one line of description.
- A form that says exactly what the admin will see ("{org}'s admin will see your name and this device").
- A waiting state that stays visible (Settings card and a slim banner) and can be cancelled.

## What did not work

- Email-first discovery: no accounts to verify, and it reveals who works where.
- Joining without approval: the plan requires an admin decision (§9), so there is no "Join" button, only "Request to join".
- A modal that blocks the app while waiting: the request can take days; the app must stay fully usable.
- Showing protocol words (signature, fingerprint, hub URL) in the normal UI (AGENTS §22). Verification happens silently;
  an entry that fails it is never shown.

## Chosen approach

The directory pattern, in the Hub v4 visual language:

1. **Chooser.** A full-screen page after the launch splash, shown once:
   - an icon tile;
   - the title `orgchooser_title` and the body `orgchooser_body`;
   - three 48dp wide buttons: **Find my organisation** (primary), **I have an invite link**, **Not now**.
2. **List.** A pushed page:
   - a top bar with Back and the title `orglist_title`;
   - an always-visible search field (`orglist_search`, 300 ms debounce);
   - one surface card of rows, each with a logo tile, the name (one line) and the description (one line, ellipsis);
   - more rows load near the end;
   - loading, empty (`orglist_empty` / `orglist_none`) and offline (`orglist_offline` + `orglist_retry`) states.
3. **Join sheet.** A `FlashConfirmHost` sheet:
   - the logo, name and full description;
   - the "Your name" field (pre-filled with the device name, 1–64);
   - the "Note for the admin (optional)" field (0–200, with a counter);
   - **Request to join**, then the footer `ojr_footer`.

   When the device is already in an organisation (D-2), the fields are replaced by `ojr_already_in_org` and a
   **Leave <org>** button, which runs the existing unenrol confirmation.
4. **Pending card.**
   - In Settings → Enterprise & Organization: the logo, `ojr_pending_title`, `ojr_pending_since` and **Cancel request**.
   - On the chat list: a slim one-row banner with the same text, which opens Settings → Enterprise.
   - After an outcome, the card shows `ojr_rejected` (+ `ojr_rejected_reason`) or `ojr_expired` with a Dismiss action
     until dismissed. Accepted needs no card: the Hub tab appears.
5. **Invite link while pending.** A `FlashConfirmHost` with `ojr_pending_vs_invite`, **Use invite link** (cancels, then
   enrols) and **Keep waiting**.

## Why it was chosen

- It is the only approach that uses the signed list as designed (D-6) without adding accounts.
- It keeps "Not now" one tap away.
- It reuses the Hub v4 parts, so the new pages look like the Hub the device will join.

The architectural decisions are in the plan's M7 explain-back.

## Visual specification

All values are `FlashTheme` tokens or the Hub v4 constants they already use.

| Element | Specification |
|---|---|
| Page | `backgroundApp`; content column max 640dp (`FlashHubContentMaxWidth`), centred; side margin 16dp (`HUB_LIST_MARGIN`) |
| Chooser | Vertically centred. 56dp icon tile (`FlashHubIconTile`, Hub icon, accent wash). Title `headingLarge` `textPrimary`, 24dp below; body `bodyDefault` `textSecondary`, 8dp below; buttons 32dp below, 12dp apart, full column width, `FlashHubWideButton` (first primary, the others wash) |
| List top bar | `FlashDimensions.headerHeight`; Back icon button (48dp target); title `headingMedium` |
| Search field | 16dp margin; `HubShapes.control` corners; `backgroundSurface` with a hairline `borderSubtle`; search icon `textTertiary`; placeholder `textTertiary`; clear button when not empty |
| Rows | `FlashHubNavRow` in one `hubCardRow` card: logo tile 40dp, title `bodyEmphasis` one line, line 13/18 `textSecondary` one line, chevron |
| Logo tile | 40dp, `RoundedCornerShape(10.dp)`. The verified PNG fills it (`ContentScale.Crop`). Without one: the first letter of the name, `bodyEmphasis` at 0.36 × size, on `flashAvatarColorsFor(slug)` |
| Sheet | `FlashConfirmHost`, `backgroundSurface`. Logo 56dp (corners 14dp) beside the name (`headingMedium`); description `bodyDefault` `textSecondary` up to 6 lines; fields as `FlashEnrollDialog` (`OutlinedTextField`, `FlashShapes.attachment`, `composerInputBackground`); counter `metadataDefault` `textTertiary` at the end, `textError` above 200; error line `bodyDefault` `textError`; footer `metadataDefault` `textTertiary` |
| Pending card | `hubCardRow(SINGLE)`; logo 40dp; title `bodyEmphasis`; since-line 13/18 `textSecondary`; **Cancel request** as `FlashHubSmallButton` |
| Chat-list banner | 16dp margin, `HubShapes.control`, `backgroundSurfaceSubtle`; 8dp dot `accentFill`; one line `ojr_pending_title` `bodyDefault`; whole row a button, min 48dp |

## Interaction specification

- **Chooser.**
  - **Find** opens the list.
  - **Invite** opens the existing `FlashEnrollDialog`.
  - **Not now** closes the chooser.

  Each of the three sets `org_chooser_seen`. System Back on the chooser counts as **Not now**.
- **List.**
  - Typing restarts the 300 ms debounce, and a new query replaces the results.
  - A tap opens the sheet.
  - Back closes the list: to the chooser when it came from there, otherwise to Settings.
  - The next page loads when the last 5 rows come into view. Only one page loads at a time.
- **Sheet.**
  - **Request to join** is enabled when the name is 1–64 characters after trim, the note is at most 200, nothing is
    sending, and the device is in no organisation.
  - While sending, the button reads "Sending…" and the sheet cannot be dismissed by a tap outside.
  - On success the sheet and the list close and the pending card appears.
  - On a refusal, the error line shows the §11.4 sentence (`ojr_already_member`, `ojr_already_waiting`,
    `ojr_not_listed`, `ojr_too_many`, `ojr_send_failed`) and the form keeps its values.
- **Pending card.** **Cancel request** asks nothing, because the request can be sent again; while the cancel is in
  flight the button is disabled.
- **Keyboard (desktop).**
  - Tab order: search, rows, sheet fields, buttons.
  - Enter in the name or note field submits when the button is enabled.
  - Escape closes the sheet, then the list.

## Animation specification

- The pages use the shell's existing push and pop transitions; the chooser fades in over `FlashMotion` `statusCrossfade`
  after the splash settles.
- A row press uses the Hub ink (`hubInkClickable`).
- The pending banner enters and exits with `expandVertically` + fade (`FlashTheme.motion` standard).
- Reduced motion (`FlashTheme.motion` reduced) snaps everything; no motion carries meaning.

## Gesture specification

- No custom gestures.
- The list scrolls; the sheet uses `FlashConfirmHost`'s own scroll, so long descriptions scroll inside it.
- RTL mirrors the chevron and the layout (Hub parts already do).

## Accessibility requirements

- **Chooser.** The title is a heading.
- **List rows** are one merged node read as "<name>, <description>". The logo is decoration
  (`clearAndSetSemantics`).
- **Search field** has the content description `orglist_search`. The empty, offline and loading states are live regions
  (polite).
- **Sheet fields** have their labels as content descriptions, and the counter is read as "<n> of 200". The error line is
  a polite live region.
- **Touch targets** are 48dp minimum everywhere, including the banner.
- **Large text:** the rows' text keeps max lines but scales; the chooser body wraps freely.
- **Contrast:** only theme tokens, already WCAG-checked in both themes.

## Responsive behavior

- **Phone:** full-width pages, 16dp margin.
- **Tablet and desktop (≥ 600dp):** the column is centred at max 640dp. The list and the sheet stay the same (the sheet is
  `FlashConfirmHost`, centred on wide screens). The chooser is centred in the window.
- **Desktop window minimum (640 × 480):** the chooser content scrolls when it does not fit.

## Dark-mode behavior

Every colour is a theme token, so dark mode is the theme's deliberate dark palette. The initial-letter tile uses the
avatar palette, already tuned for both. A PNG logo with transparency shows `backgroundSurfaceSubtle` behind it in both
themes, so a dark logo stays visible on dark.

## Performance considerations

- Rows are `LazyColumn` items keyed by slug. The row model is the client's `OrgListing` (all `String` fields), declared
  stable in `ui/chat/compose_compiler_config.conf` rather than copied into a UI model.
- Logos are decoded once per hash, off the main thread, and kept in a small in-memory map; on disk at most 200 files (LRU).
- The debounce prevents a request per keystroke. The list API is limited to 60/min per IP on the server, and the client
  never retries a 429 before its backoff.
- Polling never runs more than once per 20 s, and only while a request exists.

## Implementation notes

- **UI:** `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/orgs/`
  - `FlashOrgJoinCopy.kt`
  - `FlashOrgJoinMath.kt`
  - `FlashOrgLogo.kt`
  - `FlashOrgChooserScreen.kt`
  - `FlashOrgListScreen.kt`
  - `FlashOrgJoinSheet.kt`
  - `FlashOrgPendingCard.kt` (the card, the slim banner and the invite-or-wait dialog)
  - `FlashMasterOverrideDialog.kt` (Android debug builds only)
  - `FlashOrgListController.kt` (search, debounce, paging, retry) and `FlashOrgOnboardingController.kt` (which page is open,
    the sheet, cancel, the held invite link, `rememberFlashOrgSettings`)
  - `FlashOrgOnboardingLayer.kt`: the chooser, list, sheet and dialog over each host's shell, so both hosts draw one layer.
- **Where the waiting card is (as built, 2026-12-10):** at the top of Settings → Enterprise & Organization (inside the section,
  no own margin), and the slim banner under the chat list's top bar, hidden in Archived, search and selection. The banner
  opens Settings.
- **Client:** `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/orgs/` (the plan's M7 explain-back).
- **Hosts:**
  - Android: `MainActivity.kt` (`FlashShell`), `DiscoveryEngineHolder` (builds `OrgOnboarding`, the 20/60 s poll, the
    notifications, the override stored in the `flash_hub_settings` preferences), and the new `OrgJoinPollWorker`;
  - desktop: `DesktopShell.kt`, `DesktopMain.kt` (passes `splashSettled`), `DesktopEngine` and `DesktopMasterConfig`, with the
    answers shown as desktop toasts by `DesktopNotificationManager`.
- **No new dependency.** PNG decoding uses the existing platform image decoder of `:ui:platform-shims`.

## Testing checklist

- [ ] Compose preview (desktop opt-in render test, like `FlashHubWorkspaceRenderTest`)
- [ ] Physical device: OJR-09..16
- [ ] Dark mode
- [ ] Large font / display size
- [ ] RTL
- [ ] Reduced motion
- [ ] Performance spot-check (list of 50 rows with logos)

## Known limitations

- One organisation at a time (D-2): joining another means leaving the current one first.
- The list shows only organisations that chose to be listed and that the master allows. A private organisation is
  reachable only by invite link.
- Desktop has no override for the list server (no debug build type); a test build is configured at build time.

## Future improvements

- A QR invite scanner on the chooser.
- An "Organisations near you" hint from LAN-visible enrolled peers (needs an owner decision; privacy).

## What makes this Flash?

The pages speak the same visual language as the Hub that a device joins, so the step from "nobody" to "member" feels
continuous. Verification is complete but invisible: a forged or stale entry never reaches the screen. "Not now" is a
first-class answer, because Flash's nearby features work with no organisation at all.
