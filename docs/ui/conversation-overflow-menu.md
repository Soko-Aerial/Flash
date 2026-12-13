# Conversation Overflow Menu (`FlashPopupMenu` / `FlashConversationMenu`)

**Status:** IMPLEMENTED (2026-12-04 — **built, parity unproven** under `A9.10`: `M1` code + unit/Desktop tests shipped in `9bfa8a05`; physical 240 fps Android + Desktop 60 Hz captures per `TELEGRAM-PARITY-STANDARD.md` remain `NOT MEASURED` / `TODO`)  
**Component ID:** UI-079  
**Last updated:** 2026-12-13<br>
**Owner phase:** `CHAT-BUBBLES-TELEGRAM-UPGRADE.md` Phase 9 (`M1`) + Phase 10 (`M2`, implementation waiver 2026-12-13)<br>
**ADR:** **ADR-389** in [decisions.md](../decisions.md)  
**Parity baseline:** [geometry.md](parity/overflow-menu/geometry.md) · [README](parity/overflow-menu/README.md) · `EXP-145` (`logs/experiments.md`)

---

## Component

`FlashPopupMenu` (generic anchored popup menu + `FlashPopupMenuItem` + `FlashPopupMenuSeparator` in `:ui:chat`), `FlashPopupMenuMath` (pure placement/clip/reveal/stagger math), `FlashPopupMenuTokens` (`:ui:theme`), and the refactored `FlashConversationMenu` consumer (conversation top-bar `⋮` overflow).

## Purpose

Replace Material 3 `DropdownMenu` in `FlashConversationMenu.kt` (previously fixed `252.dp` width with generic M3 fade/expand transitions owned by Material) with a Flash-owned Compose `Popup` whose dimensions, anchor placement, vertical clip-reveal, quadratic decelerate curve, top-down item cascade, immediate action dispatch, and keyboard/hover handling mirror Telegram Android & Telegram Desktop patterns using Flash colors, typography, icons, and accessibility guarantees.

## Research sources (checked 2026-12-04)

| Reference | Source Inspected | Key Findings & Labels | Date |
|---|---|---|---|
| Telegram Android | `ActionBarPopupWindow.java`, `ActionBarMenuSubItem.java`, `ActionBarMenuItem.java`, `AndroidUtilities.java` (local commit `21f7d10`) | Container scales/clips vertically (`backScaleY: 0 -> 1`, `backAlpha: 0 -> 255`) from the anchor corner over `150 + 16 * visibleCount` ms using `DecelerateInterpolator`, cascading children top-down via `cascade(t, idx, count, 4f)` with `6 dp` vertical settle (`dp(-6) -> 0`); closes in `150 ms` translating `-5 dp` + fading out; `196 dp` item min width, `48 dp` row height (`+8 dp` multiline), `18 dp` horizontal pad, `12 dp` container & selector radius, `6 dp` `GapView` section divider; click fires action immediately while closing popup. **verified in source (capture NOT MEASURED yet)** | 2026-12-04 |
| Telegram Desktop | `widgets.style` (`defaultMenu`, `defaultPopupMenu`), `popup_menu.cpp`, `panel_animation.cpp` (local commit `c2d0ad9`) | `156px..300px` menu width cap, `8px` corner radius, `8px` vertical scroll pad, `200 ms` show (`easeOutCirc` reveal from `PanelAnimation::Origin`), `150 ms` close, hover highlight, arrow keys, Enter, Esc dismiss, focus restoration to anchor. **verified in source (capture NOT MEASURED yet)** | 2026-12-04 |
| Jetpack Compose docs | `androidx.compose.ui.window.Popup`, `PopupPositionProvider`, `graphicsLayer { clip = true }` (`developer.android.com`) | Custom `PopupPositionProvider` receives exact `anchorBounds` and `windowSize` in window px to compute RTL-mirrored anchoring, flip above anchor when bottom space runs short, clamp inside safe margins, and report resolved origin (`shownAbove`) back cleanly. Keep `Popup` composed until exit animation settles so exit fade/slide runs to completion without clipping prematurely. **verified** | 2026-12-04 |

## Existing approaches studied

1. **Approach A — Customize Material 3 `DropdownMenu` / `DropdownMenuItem`:**
   - **Verdict:** **Rejected (`D10`, Parity Standard §7).** Material 3 owns `DropdownMenu`'s internal `MutableTransitionState`, fixed 8–10 dp popup transition curve, `DropdownMenuContent` sizing, and ripple scheduling. Cannot reach source-derived stagger, clip-reveal, or immediate-action dispatch cadence.
2. **Approach B — Flash `Popup` + custom `PopupPositionProvider` + single `Animatable(0f)` driving container clip-reveal and item cascade (Selected):**
   - **Verdict:** **Selected.** Renders in a real popup window (doesn't steal layout from the header, handles outside clicks and Back/Esc natively on Android & Desktop), computes RTL/flipped position cleanly in pure `FlashPopupMenuMath`, reads animation progress exclusively inside `graphicsLayer { }` and custom `clip` / `layout` (zero per-frame recomposition), and remains interruptible (`animateTo` preserves velocity).
3. **Approach C — In-screen scrim overlay box in `FlashConversationScreen` root (`FlashMessageFocusOverlay` style):**
   - **Verdict:** **Rejected for header overflow.** Forces parent-coordinate plumb-through at every host screen and would add dimming/scrim or block reuse across anchored `⋮` buttons in `M2` (`FlashChatListTopBar`, `FlashChatListSelectionBar`, etc.).

## Visual specification

All numeric values live in `FlashPopupMenuTokens` (`ui/theme/.../FlashPopupMenuTokens.kt`) and mirror [geometry.md](parity/overflow-menu/geometry.md):
- **Surface:** `colors.backgroundSurface`, `shape = RoundedCornerShape(FlashPopupMenuTokens.cornerRadius)` (`12.dp`), `1.dp` hairline border `colors.borderSubtle`, opaque container, `shadowElevation = FlashPopupMenuTokens.shadowElevation` (`8.dp`).
- **Width:** `max(minWidth = 196.dp, min(widestItem + padding, min(maxWidth = 300.dp, windowWidth - windowHorizontalMarginTotal)))`.
- **Items:** height `>= 48.dp`, `18.dp` horizontal padding, `24.dp` icon (`colors.textSecondary`, or `colors.textError` for destructive), `19.dp` icon-to-text gap, `FlashTheme.typography.bodyDefault` (`colors.textPrimary` / `colors.textError`), press/hover fill inside `RoundedCornerShape(12.dp)` selector.
- **Destructive divider:** `6.dp` separator slot with `1.dp` `colors.borderSubtle` centered horizontally (`12.dp` inset) before the destructive item group (`Revoke trust`, `Clear conversation`, `Leave group`).

## Motion & interaction specification

- **Single clock (`Animatable(0f)`):**
  - Open: `0f -> 1f` over `min(360, 150 + 16 * itemCount)` ms using quadratic decelerate (`1 - (1 - t)^2`).
  - Container draws a vertical clip reveal (`0..1` height factor from top in normal drop, bottom when flipped above anchor) + fade (`0..1`), with **zero text stretching**.
  - Items cascade via `cascade(t, index, count, waveLength = 4f)` with `alpha = at` and `translationY = (1 - at) * (1 - 5 * at⁴) * (-6.dp)` (reversed order & `+6.dp` when shown above anchor).
  - Close (G2–G5): `1f -> 0f` over `150 ms` quadratic decelerate, fading alpha to `0` while translating container `-5.dp` (`+5.dp` if shown above anchor). Popup remains composed until `progress == 0f` settles.
  - Interruption (G6): flipping `expanded` mid-flight immediately calls `animateTo(target)` on the single `Animatable`, preserving velocity cleanly without jumps (`max delta <= 2%`).
  - Immediate action dispatch: tapping an item fires `haptics(FlashHaptic.Tick)` and `onItemSelected(item)` synchronously in the same click frame while triggering `onDismiss()` (`action never waits for close animation`).
- **Desktop navigation:** hover background tint, `Key.DirectionDown`/`DirectionUp`/`Home`/`End` focus/highlight traversal, `Enter`/`Space` activate, `Escape` closes, focus returns cleanly to anchor when dismissed.

## Deviation register (`TELEGRAM-PARITY-STANDARD.md` §6)

| What differs | Why | Decided by | Test / Guard |
|---|---|---|---|
| Flash colors, `FlashIcons`, `FlashTheme.typography`, and item list (`FlashConversationMenuItem`) | Brand **Identity** (`Standard` §6) | Owner / `AGENTS.md` §34 | `FlashConversationMenuMathTest`, visual inspection |
| `FlashHaptic.Tick` kept on menu item tap | **Owner decision Q5** (2026-12-01) | Owner | `FlashPopupMenuWiringTest` |
| Touch target `>= 48.dp` minimum height, high contrast, singleTalkBack node per row (`Role.Button`), TalkBack pane title | **Accessibility** (`Standard` §6) | `Standard` §6 | `FlashPopupMenuTokensTest`, `PARITY-OVF-06` |
| Reduced motion snaps. Otherwise `ultraLowUi` and `minimalChrome` use the 80 ms fade without stagger. | **Reduced motion & low tiers** (`Standard` §6) | `Standard` §6 + `ADR-388` | `FlashPopupMenuMathTest` (`reducedMotion` cases) |
| Menu container stays opaque (`colors.backgroundSurface`), no live blur | **Deferred backdrop blur** (`CHROME-BACKDROP-BLUR.md`) | `CHAT-BUBBLES-TELEGRAM-UPGRADE.md` §D10 | `FlashPopupMenu` |
| Source-derived tokens used provisionally prior to 240 fps phone captures | Missing `ffmpeg` & unattached Android device at implementation time (`EXP-145`) | Owner (2026-12-04 Q-approval) | `PARITY-OVF-01..06`, `PARITY-OVF-DESK`, `PARITY-OVF-SIGNOFF` |
| Item labels and icons settle up to 1.46 dp past rest on the existing cascade clock. The panel keeps its original clip and easing. | Subtle bounce on interaction | Owner, 2026-12-13 | `FlashPopupMenuMathTest.cascadeReboundsOnceWithinOneAndAHalfDpAndNeverMovesInFadeOnlyMode`, `OVF-MOTION-01` |

## Phase 10 M2 menu inventory (F22, A10.1)

Reviewed against `d1350707` on 2026-12-13. The four buttons can reuse M1 positioning.
The row is a context interaction under Q4 even though the current implementation ignores the pointer coordinates.
On 2026-12-13 the owner explicitly waived both implementation gates for all five sites. The measurements and sign-off remain outstanding.

| Site | Trigger | Behavior to preserve | Device check |
|---|---|---|---|
| `FlashChatListRow.kt:176` | **Context**. Secondary press when enabled and outside selection mode. The offset is fixed at (16, 0) dp relative to the row. | Optional Pin/Unpin and Mute/Unmute, Mark as read only for unread chats with a handler, archive using the supplied swipe label and row ID, Select via the long-click callback, then optional separated destructive Delete. Long-press still selects. Restore focus to the row. | `OVF-M2-ROW` |
| `FlashChatListSelectionBar.kt:159` | **Anchored**. More selection actions below 408 dp. | Mark as read, then Archive or Unarchive for the current view. Keep Delete outside the menu and the wide bar's inline actions intact. | `OVF-M2-SELECT` |
| `FlashChatListTopBar.kt:159` | **Anchored**. New button only when an action exists. | New chat (fall back to LAN), New group, Join with link, Department groups. Omit unavailable callbacks without leaving gaps. | `OVF-M2-NEW` |
| `FlashGroupMembersSheet.kt:552` | **Anchored**. Actions for the named member only when allowed. | Keep Verify for introduced peers, owner-only Make admin or Dismiss admin, and destructive Remove under the existing role rules. Preserve the selected member and confirmation flow. | `OVF-M2-MEMBER` |
| `FlashNearbyScreen.kt:1192` | **Anchored**. More actions for the named trusted peer. | Optional Device details, Copy device ID, optional Verify pairing for unverified devices with “Confirm 6-digit code again”, then separated destructive Unpair device. Keep state keyed by peer ID and Chat separate. | `OVF-M2-PEER` |

**Implementation constraints.** Keep the popup composed through exit, with a named pane, one button per action,
the original icons and callback gates, and consecutive indices counting only visible actions. Tick once on
activation, close and dispatch synchronously. Attach a focus requester to each trigger for Escape or cancellation.
Use the existing motion policy and test each file for removal of Material menu imports when it migrates.

### Context menu addendum (Phase 10 step 3, provisional)

Retain the existing 16 dp start inset and zero vertical gap on the whole row, mirror the inset for RTL,
flip above the row when necessary and clamp to the viewport. The secondary press identifies the row.
It supplies no placement coordinate. Keep selection and swipe gestures independent. This is the Flash
baseline only. `OVF-M2-ROW` still owes the Telegram comparison, including whether placement should follow
the pointer. The owner waived that capture as a prerequisite to implementation on 2026-12-13.

Nearby keeps supporting text inside the same accessible item. Verify uses the shared Tick once.
Unpair plays Tick on menu selection and Confirm when the confirmation button is pressed.
The desktop sheet forwards the host haptic provider across its dialog layer.

## Implementation targets & Verification checklist

- [x] Five F22 callers use the shared popup with named panes, explicit trigger focus, sparse action lists and a single activation guard.
- [ ] Compare the row gestures against Telegram and run the five `OVF-M2-*` checks plus `OVF-MOTION-01`.

- [x] `docs/ui/parity/overflow-menu/geometry.md` & `README.md` (source tokens + T1–T12 tracker)
- [x] `ui/theme/.../FlashPopupMenuTokens.kt` (`Parity: source-derived in EXP-145`; physical captures `PARITY-OVF-01..05` pending)
- [x] `ui/chat/.../FlashPopupMenuMath.kt`
- [x] `ui/chat/.../FlashPopupMenu.kt`
- [x] `ui/chat/.../FlashConversationMenu.kt` (removed M3 `DropdownMenu`, `DropdownMenuItem`, `HorizontalDivider`, and `252.dp`)
- [x] `benchmark/.../FlashBenchmarkJourneys.kt` + `StartupBenchmark.kt` overflow 20-cycle journey (`compileDebugKotlin` & `compileBenchmarkKotlin` green)
- [x] Unit, token, wiring, recomposition-count, immediate-dispatch, and desktop keyboard tests (`363` suites, `2,928` passed across cross-module gate)
- [ ] Physical device captures & side-by-side owner sign-off (`PARITY-OVF-01..06`, `PARITY-OVF-120HZ`, `PARITY-OVF-DESK`, `PARITY-OVF-SIGNOFF` — implementation hold waived 2026-12-13)
