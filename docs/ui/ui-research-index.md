# Flash Premium Chat UI — Research Index

Master plan: [`flash-premium-chat-ui-implementation.md`](flash-premium-chat-ui-implementation.md)

Per-component docs use [`component-doc-template.md`](component-doc-template.md).

**Rule:** Research → compare → design → document → implement → test → polish → approve → next component.  
**Do not implement UI components until the component doc reaches at least DESIGNED status.**

---

## Legend

| Status | Meaning |
|---|---|
| NOT STARTED | No research doc filled in |
| IN RESEARCH | Sources being studied |
| DESIGNED | Spec written, not coded |
| IMPLEMENTED | Code exists, not verified |
| VERIFIED | Built + device tested |
| ACCEPTED | Owner approved |

---

## Foundation (must precede feature components)

| ID | Component / doc | File | Status | Depends on |
|---|---|---|---|---|
| UI-001 | Visual identity & design system | [design-system.md](design-system.md) | IMPLEMENTED | — |
| UI-037 | Motion design system | [motion-system.md](motion-system.md) | IMPLEMENTED | UI-001 |
| UI-002 | Custom icon system | [icon-system.md](icon-system.md) | IMPLEMENTED | UI-001 |
| — | Cross-cutting accessibility | [accessibility.md](accessibility.md) | NOT STARTED | UI-001, UI-037 |
| — | Responsive / adaptive layout | [responsive-layout.md](responsive-layout.md) | PARTIAL — math IMPLEMENTED/VERIFIED; two-pane arrangement + desktop sizing IN PROGRESS under [`../migration/ADAPTIVE-UI-PLAN.md`](../migration/ADAPTIVE-UI-PLAN.md) (AD-1…AD-8) | UI-001 |
| — | UI performance gates | [performance.md](performance.md) | NOT STARTED | — |

---

## Component sequence (implementation order)

| ID | Component | File | Status | Blocked by |
|---|---|---|---|---|
| UI-003 | Chat list | [chat-list.md](chat-list.md) | IMPLEMENTED | UI-001, UI-002, UI-037 |
| UI-004 | Chat header | [chat-screen.md](chat-screen.md) (header section) | VERIFIED + live backdrop blur (ADR-380, ADR-403, host-verified 2026-12-13; `P1W2-GLASS-01..02`, `BLUR-01..10`, `BLUR-SIGNOFF` owed) | UI-001, UI-002 |
| UI-005 | Message bubble system | [message-bubble.md](message-bubble.md) | IMPLEMENTED (incl. Upgrade 2026-12 `B1–B7`, `ADR-388`, host-verified `2026-12-04`; `BUB-01..12` & `BUB-PERF-01` owed) | UI-001, UI-037 |
| UI-006 | Message insertion animation | [message-bubble.md](message-bubble.md) | IMPLEMENTED | UI-005 |
| UI-007 | Message press & selection | [selection-mode.md](selection-mode.md) | IMPLEMENTED | UI-005 |
| UI-008 | Context menu & focus overlay | [context-menu.md](context-menu.md) | IMPLEMENTED | UI-005, UI-007 |
| UI-009 | Reaction system | [reaction-system.md](reaction-system.md) | IMPLEMENTED | UI-005, UI-008 |
| UI-010 | Reply system | [reply-system.md](reply-system.md) | IMPLEMENTED | UI-005, UI-011 |
| UI-011 | Custom message composer | [composer.md](composer.md) | IMPLEMENTED + live backdrop blur (ADR-380, ADR-403, host-verified 2026-12-13; `P1W2-GLASS-01..02`, `BLUR-01..10`, `BLUR-SIGNOFF` owed) | UI-001, UI-002, UI-037 |
| UI-012 | Custom attachment button | [attachment-button.md](attachment-button.md) | IMPLEMENTED | UI-011, UI-037 |
| UI-013 | Custom send button | [composer.md](composer.md) | IMPLEMENTED | UI-011, UI-037 |
| UI-014 | Typing indicator | [typing-indicator.md](typing-indicator.md) | IMPLEMENTED | UI-001, UI-037 |
| UI-015 | Delivery / read states | [delivery-status.md](delivery-status.md) | IMPLEMENTED | UI-005, UI-002 |
| UI-016 | File message card | [file-card.md](file-card.md) | IMPLEMENTED | UI-005 |
| UI-017 | Image message | [image-grid.md](image-grid.md) | IMPLEMENTED | UI-005 |
| UI-018 | Media viewer | [media-viewer.md](media-viewer.md) | Unified preview and playback IMPLEMENTED 2026-11-15. Shared-bounds hero open/close (T8, ADR-379; P1W2-MOTION-01 owed). Android acceptance MEDIA-PLAY-01/02 owed. | UI-017 |
| UI-019 | Voice message playback | [voice-message.md](voice-message.md) | IMPLEMENTED (F3 host verified, P1W2-VOICE-01..04 owed) | UI-005 |
| UI-020 | Voice recording interface | [voice-message.md](voice-message.md) | IMPLEMENTED | UI-011, UI-019 |
| UI-021 | Chat scrolling | [chat-screen.md](chat-screen.md) | IMPLEMENTED | UI-005, UI-006 |
| UI-022 | Jump to latest | [chat-screen.md](chat-screen.md) | IMPLEMENTED | UI-021 |
| UI-024 | Global / chat-list search | [search-ui.md](search-ui.md) | IMPLEMENTED | UI-003 |
| UI-031 | Encryption indicators | [chat-screen.md](chat-screen.md) | IMPLEMENTED | UI-030 |
| UI-025 | Empty states | [empty-states.md](empty-states.md) | IMPLEMENTED | UI-001 |
| UI-026 | Loading states | [loading-states.md](loading-states.md) | IMPLEMENTED | UI-001 |
| UI-027 | Error states | [error-states.md](error-states.md) | IMPLEMENTED | UI-001 |
| UI-028 | Group chat header | [group-ui.md](group-ui.md) | IMPLEMENTED | UI-004 |
| UI-029 | Group member presentation | [group-ui.md](group-ui.md) | IMPLEMENTED | UI-028 |
| UI-030 | Device / network status UI | [chat-screen.md](chat-screen.md) | IMPLEMENTED | UI-001 |
| UI-030b | Presence states Connected / Online / Offline (PC3) | [chat-screen.md](chat-screen.md) | IMPLEMENTED (not device-verified); + **Radio only** (ADR-228, 2026-10-28, `RADCHAT-DEV05` owed) | UI-030, UI-003, UI-004 |
| UI-031 | Encryption indicators | [chat-screen.md](chat-screen.md) | IMPLEMENTED (see L63) | UI-030 |
| UI-032 | Device pairing flow UI | [profile-ui.md](profile-ui.md) | IMPLEMENTED | UI-001, UI-037 |
| UI-033 | Navigation | [navigation.md](navigation.md) | IMPLEMENTED (snapshot-state stack + saver + direction-aware transitions, 2026-08-25; device verification pending) | UI-001 |
| UI-034 | Adaptive layouts | [responsive-layout.md](responsive-layout.md) | IMPLEMENTED | UI-033 |
| UI-035 | Dark theme | [design-system.md](design-system.md) | IMPLEMENTED | UI-001 |
| UI-036 | Dynamic color | [design-system.md](design-system.md) | IMPLEMENTED | UI-001, UI-035 |
| UI-038 | Reduced motion / a11y | [accessibility.md](accessibility.md) | IMPLEMENTED | UI-037 |
| UI-039 | Haptics | [motion-system.md](motion-system.md) | IMPLEMENTED | UI-037 |
| UI-040 | Sound feedback | [motion-system.md](motion-system.md) | IMPLEMENTED (opt-in, default off — D6 approved 2026-08-22; device QA pending) | UI-037 |
| UI-041 | Micro-interactions | [motion-system.md](motion-system.md) | IMPLEMENTED | UI-037 |
| UI-042 | Performance research | [performance.md](performance.md) | IMPLEMENTED (code-level; device numbers pending) | Implemented components |
| UI-043 | Large conversation stress test | [performance.md](performance.md) | IMPLEMENTED (harness; device runs pending) | UI-021, UI-005 |
| UI-044 | Network-state simulation UI | [error-states.md](error-states.md) | IMPLEMENTED | UI-030 |
| UI-045 | Design-system quality gate | [flash-premium-chat-ui-implementation.md](flash-premium-chat-ui-implementation.md) | NOT STARTED | All above |
| UI-046 | Bottom navigation bar (Phase 8 shell) | [bottom-nav.md](bottom-nav.md) | IMPLEMENTED v2 hanging capsule + host wiring: reselect-to-top, scroll-under-capsule (device verification pending) | UI-001, UI-002, UI-037, UI-039, UI-033 |
| UI-047 | Transfers page (P3 tab) | [transfers-page.md](transfers-page.md), [component refinement](transfers-nearby-refinement.md) | ACCEPTED for 2.2.0 (2026-11-07) | UI-046, UI-016 language, UI-025 |
| UI-048 | Nearby page (P4 tab) | [nearby-page.md](nearby-page.md), [component refinement](transfers-nearby-refinement.md) | ACCEPTED for 2.2.0 (2026-11-07) | UI-046, UI-030, UI-032 |
| UI-049 | Settings page (P5 tab) | [settings-page.md](settings-page.md) | IMPLEMENTED (demo state; C1.4 wiring pending) | UI-046, UI-035/036, UI-039 |
| UI-050 | Calling UI (voice/video call screen) | [calling-ui.md](calling-ui.md) | IMPLEMENTED as `:ui:callui` (`FlashCallScreen` over `:core:calling`, ADR-025; device QA pending) | UI-001, UI-002, UI-033, UI-037, UI-038 |
| UI-050b | Group video grid (G1) | [calling-ui.md](calling-ui.md) | IMPLEMENTED (not device-verified) | UI-050 |
| UI-050c | Group video focus: compact main tile + strip, tap to pin (G5) | [calling-ui.md](calling-ui.md) | IMPLEMENTED (2026-09-29; not device-verified) | UI-050b |
| UI-050d | Group video health banner and "Show fewer" (G6) | [calling-ui.md](calling-ui.md) | IMPLEMENTED (2026-09-29; not device-verified) | UI-050c |
| UI-050e | In-call control dock: state-aware icons, labels, tier-aware motion | [calling-ui.md](calling-ui.md) | IMPLEMENTED (2026-10-02; unit-tested + Skia render; device checks CALLDOCK-01..05 owed) | UI-050, UI-002, UI-037 |
| UI-050f | In-call extras: audio output list, More panel, reactions, raise hand, data saver, badges, PiP, link / verified chip | [calling-ui.md](calling-ui.md) | IMPLEMENTED (2026-10-02; unit-tested; device checks CALLX-01..12 owed; ADR-067) | UI-050e |
| UI-050g | Screen share in calls (More-panel picker, presenter indicator, letterboxed receiver picture, take-over, notices) | [calling-ui.md](calling-ui.md) | IMPLEMENTED 2026-10-09 desktop presenter + all receivers; Android presenter added 2026-10-24 (ADR-102; unit-tested; device checks SHARE-01..19, SHARE-MOB-01..08 owed) | UI-050f, UI-050h |
| UI-050h | Pinch-to-zoom and pan of a shared screen (receiver-side magnifier, 1x–5x, "Fit to screen" chip; never on a camera picture) | [calling-ui.md](calling-ui.md) | IMPLEMENTED 2026-10-24 (ADR-102; unit-tested `FlashVideoZoomMathTest`; device checks SHARE-ZOOM-01..06 owed) | UI-050g, UI-037 |
| UI-051 | Message Info sheet (who has read / received / is waiting) | [message-info.md](message-info.md) | IMPLEMENTED 2026-09-30, unit-tested, device check CGS-06 owed (chat/group sync audit, TASK-MSG-INFO-1/2) | UI-015, UI-029, UI-008 |
| UI-052 | Group catch-up progress banner | [group-ui.md](group-ui.md) (UI-052 section) | IMPLEMENTED 2026-09-30, unit-tested, device check CGS-07 owed (TASK-GRP-SYNC-2) | UI-030, UI-029 |
| UI-053 | Group settings sheet (signed group settings + this device's preferences, invite entry point) | [group-settings.md](group-settings.md) | IMPLEMENTED 2026-10-05 (ADR-074, GM-10; unit-tested; device checks GSET-01..03 owed) | UI-029, UI-001, UI-002 |
| UI-054 | Group invite and join flow (invite creation/sharing, join dialog, pending status, admin join requests banner/sheet) | [group-invite-join.md](group-invite-join.md) | IMPLEMENTED 2026-10-05 (ADR-074, ADR-076, GM-10; unit-tested; device checks GMB-04, GMB-14 owed) | UI-053, UI-029, UI-001 |
| UI-055 | Group file availability (swarm row states, wait reasons, "Delivered to k of n", "You can go offline now", Cancel for everyone) | [group-file-availability.md](group-file-availability.md) | IMPLEMENTED 2026-10-05 (ADR-072, SW-11) | UI-016, UI-047, UI-027 |
| UI-056 | Launch splash "Ink" (the name written by hand in Hershey Script 1-stroke, then the bolt; cold start only, plays to the end, setting to turn it off; Android + desktop) | [launch-splash.md](launch-splash.md) | IMPLEMENTED 2026-10-06 (ADR-080; unit-tested; device checks SPLASH-01..08 owed) | UI-001, UI-037, UI-049 |
| UI-057 | Group history join card (new member picks how much earlier history to receive, clamped to the signed ceiling; "Load older messages"; admin ceiling control) | [group-history-join-card.md](group-history-join-card.md) | IMPLEMENTED on Android and desktop (ADR-100; GSY device checks owed) | UI-052, UI-053, UI-029 |
| UI-058 | Flash Hub tab (enrolled devices only; replaces Transfers; News / People / Departments / Groups; Transfers moves to the chat-list top bar) | [flash-hub-tab.md](flash-hub-tab.md), [workspace redesign](hub-workspace-redesign.md), [v3 front page](hub-v3-redesign.md), [v4 Badge home](hub-v4-badge.md) | **v4 "Badge" home and all screens behind it IMPLEMENTED 2026-12-06** (design D; ADR-392; supersedes the v3 front page; bottom nav restyled; HUBV4-01..08 owed). v3 front page IMPLEMENTED IN PART 2026-12-05 (front page, the Line, HOME navigation; ADR-391; note 6 restyle and note 8 desktop pane open; HUBV3-09..16 owed). Workspace redesign IMPLEMENTED 2026-11-06 (401 Hub host tests; Android APK/desktop compile; native renders; HUBWORK-01..05 owed). Original: IMPLEMENTED 2026-10-15 (H0-H10; unit-tested, NOT device-verified; ADR-133; plan `docs/plans/HUB-TAB-IMPLEMENTATION-PLAN.md`; device checks HUBT-01..32) | UI-046, UI-003, UI-002, UI-053 |
| UI-075 | `.flashtheme` presets (JSON palette file, WCAG-clamped through `withAccent`, Settings picker + import/export) | [chat-customization-pack.md](chat-customization-pack.md) | IMPLEMENTED 2026-11-30 (ADR-374; unit/host-tested; device checks P1W2-THEME-01..03 owed) | UI-001, UI-049 |
| UI-076 | Per-conversation accent colours (title, group sender name, incoming quote bar; clamped in light/dark) | [chat-customization-pack.md](chat-customization-pack.md) | IMPLEMENTED 2026-11-30 (ADR-375; unit/host-tested; device checks P1W2-ACCENT-01/02 owed) | UI-004, UI-005, UI-001 |
| UI-077 | Chat folders / filter tabs (All, Unread, Direct, Groups, custom include lists, up/down reorder) | [chat-customization-pack.md](chat-customization-pack.md) | IMPLEMENTED 2026-11-30 (ADR-376; unit/host-tested; device checks P1W2-FOLDER-01/02 owed) | UI-003, UI-001 |
| UI-078 | Gradient wallpapers, gated outgoing bubble wash, and grouped media album mosaics | [chat-customization-pack.md](chat-customization-pack.md) | IMPLEMENTED 2026-11-30 (ADR-377/ADR-378; unit/host-tested; device checks P1W2-WALL-01, P1W2-BUBGRAD-01, P1W2-ALBUM-01..03 owed) | UI-001, UI-005, UI-010, UI-030 |
| UI-079 | Conversation overflow (M1) and five shared menus (M2) | [conversation-overflow-menu.md](conversation-overflow-menu.md) | IMPLEMENTED 2026-12-13 (ADR-389, EXP-145). Owner waived both M2 implementation gates. **Parity unproven** pending `PARITY-OVF-*` and `OVF-M2-*`. | UI-001, UI-006 |
| UI-080 | Organisation onboarding: first-run chooser, signed organisation list, join sheet, pending request card and chat-list banner | [org-onboarding.md](org-onboarding.md) | IMPLEMENTED 2026-12-10, host-verified (M7 of MASTER-MULTITENANT-PLAN; device checks OJR-09..18 owed) | UI-001, UI-003, UI-058 |

> UI-046–UI-049 were added under Phase 8 App-Shell authority (`docs/ui-page-plan.md`, owner-approved plan).
> All four research docs reached DESIGNED before their implementation per the research-first rule.

> **Shell wiring + motion pass (2026-08-25).** `FlashNavigationState` now holds its back stack as ONE
> immutable list in `mutableStateOf` (it was a plain `MutableList`, which produced no snapshot write —
> the single defect behind the dead chat rows, dead header/system back, dead bottom nav, and the Dev
> Console "close dumps me on Chats" report), plus `rememberSaveable` restoration and direction-aware
> push/pop/tab transitions. `MainActivity` hosts both gated `BackHandler`s, the Dev Console as a sibling
> overlay layer (never an early `return`, which discarded every `remember` below it), four hoisted
> per-tab `LazyListState`s, and a constant `bottomInset` handed to each page so content scrolls under
> the hanging capsule. All four tab pages crossfade on a **branch enum** rather than their whole UI
> state, stagger their first paint through `graphicsLayer`, and use `flashPressScale` for press feel.
> Affected docs: [navigation.md](navigation.md), [bottom-nav.md](bottom-nav.md),
> [chat-list.md](chat-list.md), [transfers-page.md](transfers-page.md), [nearby-page.md](nearby-page.md),
> [settings-page.md](settings-page.md). Device verification of the shell is still pending.

---

## Chat customization C6–C12 · 2026-12-16

Host implementation and verification recorded in [the plan](../plans/CHAT-CUSTOMIZATION-PORT.md). [Chat customization](chat-customization-pack.md) covers per-chat and photo backgrounds, colour themes, folder navigation and direct suggestions. [Chat list](chat-list.md) covers density and [performance](performance.md) covers presentation-only battery savings. Device, performance and visual acceptance remain open.

## Shared systems (cross-cutting docs)

| Doc | Scope |
|---|---|
| [avatar-system.md](avatar-system.md) | Avatars, presence, palettes |
| [notification-ui.md](notification-ui.md) | In-app + system notification presentation |
| [chat-screen.md](chat-screen.md) | Full conversation screen assembly |

---

## Current codebase note (2026-08-19)

Exploratory clean-room conversation UI exists under `app/.../ui/design/` and `app/.../ui/chat/`.  
It is **provisional** and must be **re-evaluated or replaced** as each UI-00X component completes research-first design.  
Do not treat it as accepted premium UI.

---

**Redesign v2 (2026-10-28):** UI-070..UI-074 now use the Hub tab's visual language - a station plate, attention strips that only appear when something needs an answer, small-caps sections of hairline rows, a 720 dp centred column at every window size, HubTone colours instead of hardcoded hex, and FlashConfirmHost instead of AlertDialog (no separate native window on desktop). Wiring untouched; 43 radio unit tests green; design record in `docs/ui/radio-gateway.md` 'Redesign v2' and device check `RADUI-DEV01`.

## Radio gateway (added 2026-10-16, stream R-ui; implemented against a fake controller, host wiring pending in stream R-wire)

| ID | Component | Status | Doc | Owner Phase | Description |
|---|---|---|---|---|---|
| **UI-070** | Radio gateway settings entry & overview | IMPLEMENTED, redesign v2 2026-10-28 (`RADUI-DEV01` owed) | `docs/ui/radio-gateway.md` | Plan R §6 | Master toggle, readiness checklist, remembered radio, candidate confirmation ("Use <name>?") |
| **UI-071** | Find my radio: discovery scan & pairing | IMPLEMENTED, redesign v2 2026-10-28 (`RADUI-DEV01` owed) | `docs/ui/radio-gateway.md` | Plan R §6 | Live Bluetooth device scan, ranking badges (VR-N76 / UV-Pro), in-app pairing button, 12s timeout |
| **UI-072** | Security profile & authorisation sheet | IMPLEMENTED, redesign v2 2026-10-28 (`RADUI-DEV01` owed) | `docs/ui/radio-gateway.md` | Plan R §8 | Profile M (military encrypted, default) vs Profile A (civilian signed), one-time statutory authorisation modal |
| **UI-073** | Connection status chip and details | IMPLEMENTED, redesign v2 2026-10-28 (`RADUI-DEV01` owed) | `docs/ui/radio-gateway.md` | Plan R §6 | Real-time link state chip, plain-English status sentence and actionable next step |
| **UI-074** | Operational mode selector | IMPLEMENTED, redesign v2 2026-10-28 (`RADUI-DEV01` owed) | `docs/ui/radio-gateway.md` | Plan R §5 | Modes 1 (Field Companion), 2 (Relay), 4 (Tactical Radar), 5 (All-in-One); unbuilt modes marked "Coming later" without dead actions |

---

## Next action for AI

1. Read [`flash-premium-chat-ui-implementation.md`](flash-premium-chat-ui-implementation.md).
2. **ALL UI-001–045 IDs are now IMPLEMENTED except UI-045** (quality gate — runs after device verification). UI-040 implemented 2026-08-22 (opt-in sounds, default off).
3. Device verification is now the critical path. See `logs/handoff.md` testing backlog.
