# Chat Customization Port Plan (Telegram-inspired settings, Flash identity)

Status: **IN PROGRESS** — C1 and C2 **BUILT, host-tested, not device-verified** (2026-12-05, `CUST-01`, `CUST-02` owed); C3–C5 host-verified through 2026-12-13, C6–C12 implemented and clean host gate passed (2026-12-14 on `aadda3c7`, finalized 2026-12-16; physical checks and owner visual review open). Owner questions Q1-Q7 **ANSWERED** 2026-12-01 (section 11) and restated by the owner on 2026-12-05 with no change. Authored read-only from the current code.
Source research: `docs/ui/telegram-customization-research.md` (ranked list §5, comparison table §4, skip list §6).
Audience: an implementing agent that may be a **less capable model**. Follow this file literally. Do not skip a step,
do not "simplify", and do not mark anything done without its evidence (section 9).
Also binding: `docs/plans/TELEGRAM-PARITY-STANDARD.md` (behaviour references, deviation register, owner look review).

Owner request (2026-12-01): *"put the customization in a plan too"* — the twelve items ranked in the research: the two
cheap wins (desktop interface size, an Animations row) and items 3-12 (text size, quick reactions, per-chat
wallpaper, "Suggest this look", photo wallpaper, theme from a colour, send with Enter, desktop folder rail, two-line
previews, battery-saver UI).

---------------------------------------------------------------------------------------------------

## 0. Rules for the implementing agent (read first)

1. Read `AGENTS.md` §4, §6-§10, §13, §20, §22, §28, §34, §35, §36 and §37; the research doc above; ADR-355 (wallpaper),
   ADR-374 (`.flashtheme`), ADR-375 (per-chat accent), ADR-376 (folders) and ADR-377 (wash) in `docs/decisions.md`;
   and `docs/migration/ADAPTIVE-UI-PLAN.md` §5 (desktop scale, AD-D1 = B).
2. Every Gradle command goes through `tools\flash-gradle.cmd` (never `gradlew`). On this PC set `FLASH_JDK` first
   (`E:\AndroidDev\Gradle\jdks\jetbrains_s_r_o_-21-amd64-windows.2`).
3. **Each item is its own phase, its own commit and its own backlog tests.** Do them in the order of section 6 unless
   the owner reorders. Never bundle two items in one commit.
4. **All owner questions in section 11 were answered on 2026-12-01** (the owner accepted every recommendation).
   Build to those answers; do not re-ask them. A new question found while building is added there as OPEN, and
   the phase it affects waits for the answer.
5. **Both hosts, one vocabulary.** A setting that exists on Android and the desktop uses the **same persisted token
   and the same value strings** on both (as `chat_accents` already does). Check for an existing key before adding
   one; never rename an existing key (it would silently reset users).
6. **No Telegram code, assets, theme files, pattern images or emoji art** (research header, AGENTS.md §34). Behaviour
   may follow Telegram; values come from Flash tokens; icons come from `FlashIcons`.
7. **Never weaken, delete or skip an existing test to get green.** Changed expectations are listed with reasons in
   the commit message.
8. **Never invent an API.** Every symbol below was checked on 2026-12-01; open the file and confirm before editing.
   Verify Android and Compose APIs against current docs (§13), record the URL and date.
9. **No scope expansion.** The research's skip list (§6) stays skipped. Ideas go under "Proposed follow-ups" in
   `logs/progress.md`.
10. Stuck for more than two attempts: write it in `logs/errors.md` as `Status: OPEN`, then stop and report.
11. Record work per AGENTS.md: `logs/progress.md`, `logs/errors.md`, `docs/decisions.md` (the ADRs and amendments
    named per phase), `docs/testing/TEST-BACKLOG.md` (`CUST-*`), `logs/handoff.md`, `CHANGELOG.md` Unreleased.

---------------------------------------------------------------------------------------------------

## 1. Verified current behaviour (facts, with locations; checked 2026-12-01)

| # | Fact | Where |
|---|------|-------|
| F1 | Desktop UI scale is persisted and clamped to 0.75-1.5 and applied as a density multiplier, but `DesktopEngine.storeUiScale` (:681) has **no caller**, so no UI changes it. | `desktop/.../DesktopSettingsStore.kt:40, :153, :209`; `DesktopMain.kt:344-346, :563-565`; `DesktopEngine.kt:681-682` |
| F2 | Android persists `reduce_motion_override` with three values (system / on / off) and decodes it to `Boolean?` (true = always reduce, false = allow motion, null = follow the platform), but `setReduceMotionOverride` has **no caller** outside its test. The desktop has no such key. | `core/persistence/src/androidMain/.../FlashSettingsDataStore.kt:62, :128-136, :164-169, :320-322`; `FlashSettingsDataStoreTest.kt:162` |
| F3 | Motion resolution: `mode.reduceMotion || (overrideForcesReduce ?: systemReduceMotion)`. So the LOW/ULTRA_LOW tiers always reduce, and an explicit "allow motion" **does** override the OS reduce-motion setting today. | `core/common/.../perf/FlashMotionPolicy.kt:35-39`; `app/.../MainActivity.kt:1046, :1115-1121` |
| F4 | Send key rule is fixed: `FlashComposerMath.shouldSendOnEnterKey(isDesktop, isShiftPressed, isCtrlPressed)`; desktop Enter sends, Android Enter is a new line and Ctrl+Enter sends. Tested in `FlashComposerLogicTest.kt:34-36`. | `ui/chat/.../FlashComposer.kt:90-99, :392` |
| F5 | Quick reactions are a fixed `DEFAULT_QUICK_REACTIONS = listOf("❤️", "👍", "🔥", "😂", "😮", "🙏")`; there is an extended picker. The reaction wire frame carries any emoji string. | `ui/chat/.../FlashMessageContextMenu.kt:238, :257, :559`; `core/messaging/.../protocol/MessageWireFrame.kt:76-82` |
| F6 | Double-tap 👍 is planned in the bubble plan (B5, D6, owner decision 2026-12-01: fixed 👍, not a setting). | `docs/plans/CHAT-BUBBLES-TELEGRAM-UPGRADE.md` |
| F7 | Message text is fixed `FlashTypography.bodyDefault`; the OS `fontScale` is respected. Inline time (bubble B2) will measure the last line of text. | `ui/theme/.../FlashTypography.kt:82` |
| F8 | Wallpaper is one app-wide value (`FlashChatWallpaper`: Graphite, Signal, Blueprint, Draft, Pulse, Aurora, Ember, Custom colour). Patterns are geometry, not bitmaps, and fall back to the flat ground under `ultraLowUi`. | `core/common/.../model/FlashChatWallpaper.kt:11-35`; `ui/chat/.../FlashChatWallpaper.kt:26, :225-276, :231` |
| F9 | Per-chat accent: a capped (200) `id=#RRGGBB` map, key `chat_accents` on both hosts, pruned to existing conversations on the desktop with `retainOnly`. | `ui/chat/.../FlashChatAccentCodec.kt:19`; `FlashSettingsDataStore.kt:97`; `DesktopEngine.kt:2034-2035`; `MainActivity.kt:2300-2307` |
| F10 | The chat appearance sheet has the "Conversation colour" grid and Undo. | `ui/chat/.../FlashChatAppearanceSheet.kt:57, :281` |
| F11 | Theme library: built-ins plus up to `MAX_IMPORTED = 8` imported `.flashtheme` documents (4 KiB each); "You can keep 8 imported themes. Delete one first." `FlashColors.withAccent(accent, secondary)` keeps the contrast clamps. | `ui/theme/.../FlashThemeLibrary.kt:24, :116, :125`; `FlashThemePreset.kt:98`; `FlashColors.kt:79` |
| F12 | Folders: All/Unread/Direct/Groups plus up to 20 custom, rename and show-in-bar; one style, a chip bar at the top; codec `FlashChatFolderCodec`. | `ui/chat/.../FlashChatFolder.kt:34-40, :54`; `FlashChatFolderBar.kt:78`; `FlashChatFolderCodec.kt:24` |
| F13 | Chat list rows show a one-line preview; the only swipe is Archive. | `ui/chat/.../FlashChatListRow.kt:470, :485, :506`; `FlashChatListScreen.kt:528, :624` |
| F14 | Direct actions travel as `FLASH_DACT` text frames; an unknown action decodes to null. Feature tokens are advertised in HELLO (`"gs1"`, `"pr1"`, …). Whether an **older** peer would show an unknown `FLASH_DACT` as raw text is **not verified**. | `core/messaging/.../protocol/DirectMessageActionCodec.kt:9-10, :26`; `desktop/.../DesktopEngine.kt:1420-1425` |
| F15 | Performance tiers ULTRA_LOW/LOW/MEDIUM/HIGH with Auto or a pin; the file header says nothing in the app raises or lowers it in reaction to conditions. No battery trigger exists. | `core/common/.../perf/FlashPerformanceMode.kt:78, :85, :91` |
| F16 | Settings sections and rows live in `FlashSettingsScreen.kt`; search terms per row (`FlashSettingsMath.*RowTerms`) and per-host callbacks (`onXChanged != null` shows the row). | `ui/chat/.../settings/FlashSettingsScreen.kt` (for example :441, :1184-1193) |

Re-verify each row before relying on it.

---------------------------------------------------------------------------------------------------

## 2. Target behaviour (the contract)

| Item | What the user sees | Hosts |
|------|--------------------|-------|
| C1 Interface size | Settings → Appearance → "Interface size": 75 %, 85 %, 100 %, 115 %, 125 %, 150 %, and "Reset to 100 %". Applies to the whole desktop window after release, without restarting. | Desktop |
| C2 Animations | Settings → Appearance → "Animations": System / Reduced / Full. On LOW and ULTRA_LOW the row is disabled and says "Reduced by Performance mode". | Both |
| C3 Send with Enter | Settings → Chats → "Enter key": Platform default / Enter sends / Enter adds a line (Ctrl+Enter sends). | Both |
| C4 Quick reactions | Settings → Chats → "Quick reactions": choose and order the six emoji in the reaction bar; "Double-tap to react 👍" switch (on by default). The double-tap emoji stays 👍 (owner, 2026-12-01). | Both |
| C5 Text size | Settings → Chats → "Message text size" with a live preview of two bubbles: 85 %, 100 %, 115 %, 130 %, 150 %. Scales message text, quotes, captions and link text only. | Both |
| C6 Per-chat wallpaper | The chat appearance sheet gains "This chat / All chats". A chat can have its own wallpaper preset or colour; "All chats" stays the default. | Both |
| C7 Chat list density | Settings → Chats → "Chat list": Compact (one-line preview) / Comfortable (two-line preview). | Both |
| C8 Theme from a colour | Settings → Appearance → Themes → "New theme from a colour": hue/hex picker, name, live preview, Save into the theme library. | Both |
| C9 Photo wallpaper | The appearance sheet gains "Choose a photo": pick, crop position, optional blur, dark-mode dimming. Stored on this device only. | Both |
| C10 Folder rail and icons | Desktop: "Folders: top bar / side rail" for wide windows; each folder may have a Flash icon. Icons also show in the top bar on both hosts. | Rail: desktop. Icons: both |
| C11 Suggest this look | In a 1:1 chat with C6: "Suggest to <name>" sends the chat's preset, colours and accent; the other person sees one service row with **Apply** and **Keep mine**. | Both |
| C12 Battery-saver effects | Settings → Performance → "Save battery on effects": Off / With system battery saver / Below 15 %. Forces reduced motion, no wash, no glass or blur, no palette crossfade. Never changes the media tier. | Both (owner yes, Q6) |

Quality bar for every item:
- Live preview where Telegram has one (text size, theme, wallpaper), and it is honest (the preview uses the same code
  as the chat, not a picture).
- Every new value survives an app restart and a process kill, and a corrupt stored value falls back to the default
  without a crash (codec tests).
- TalkBack names every new control and its current value; keyboard works on the desktop; touch targets ≥ 48 dp.
- RTL, dark mode, font scale 200 % and the 320 dp width render correctly.
- No new allocation per frame in the chat (bubble plan §5.4 and the parity standard §3.8).

---------------------------------------------------------------------------------------------------

## 3. Design decisions

D1. **Persisted tokens (proposed; check for existing keys first, rule 5).** `ui_scale` (desktop, already exists as
    `KEY_UI_SCALE`; confirm its string), `reduce_motion_override` (Android exists; the desktop adds the same token and
    the same three values), `send_by_enter` (`platform` / `enter` / `ctrl_enter`), `double_tap_react` (boolean,
    default true), `quick_reactions` (six emoji, see D5), `chat_text_scale` (`85` / `100` / `115` / `130` / `150`),
    `chat_wallpapers` (map, D7), `chat_list_density` (`compact` / `comfortable`), `folder_layout` (desktop:
    `bar` / `rail`), `power_saver_effects` (`off` / `system` / `below15`). Custom themes go into the existing theme
    library storage; photo wallpapers go into app-private files (D9).
D2. **Every codec is pure, tested and forgiving.** Unknown or corrupt values decode to the default; encoding is
    canonical; caps are enforced on decode **and** encode (as `FlashChatAccentCodec` does).
D3. **C1 applies on release.** Moving between steps previews nothing heavy; the scale is stored and applied when the
    user picks a step, so the window does not relayout on every drag event. The window's minimum size (640 x 480 dp,
    `DesktopMain.kt:563-565`) is recomputed for the new scale.
D4. **C2 keeps today's policy semantics** (F3; owner answer Q2): "Full" (allow motion) overrides
    the OS setting, because the user chose it inside the app; the row then shows "Your system asks for less motion;
    Flash is following your choice here." The tier always wins (LOW/ULTRA_LOW reduce).
D5. **C4 quick reactions** are exactly six distinct emoji, each one grapheme that the bubble plan's
    `FlashEmojiOnly.count` reports as 1 (reuse it; never write a second detector). Reordering works by drag **and** by
    move-up/move-down actions (accessibility). "Reset" restores F5's default. The double-tap switch only turns B5 on or
    off; its emoji stays the constant `FlashQuickReaction.EMOJI` (👍).
D6. **C5 text size** multiplies only the chat-content styles (body, quote, caption, link) inside the conversation.
    Navigation, the chat list and Settings keep the OS `fontScale`. The effective scale is `osFontScale × chatScale`,
    clamped at 2.5; layouts are tested at that maximum. It lands **after bubble B2** (inline time) and reruns the
    album, DT-05 anchor and paging tests.
D7. **C6 per-chat wallpaper reuses the accent pattern** (F9): a `chat_wallpapers` map, capped at 200 entries, pruned
    to existing conversations, with the value encoding a preset key, a custom colour, or a photo reference (C9). The
    lookup order is chat value → app-wide value → default. No Room step (ADR-355 is amended: "app-wide default plus a
    per-chat override in settings storage").
D8. **C8 theme from a colour** builds a light/dark pair through `FlashColors.withAccent` (keeping its clamps), writes
    a normal `.flashtheme` document and saves it through `FlashThemeLibrary` (cap 8, F11). Export works because it is
    a normal document. ADR-374 is amended.
D9. **C9 photo wallpaper does the work once, at import.** The picker is the Android Photo Picker (`PickVisualMedia`,
    verify) and the desktop file chooser. Decode with sampling (never the full image in memory), honour EXIF
    orientation, downscale to the long side 2048 px (1280 px on LOW), optionally blur once, compute the average colour
    (used as the `ultraLowUi` ground and for date-pill contrast), and store a JPEG under app-private files
    `wallpapers/<content-hash>.jpg`. Draw with `drawWithCache` (center crop at the chosen focus point); the dark-mode
    dim is a draw-time scrim (0-60 %, default 30 %). Files no conversation or the app-wide value references are
    deleted at start. Photos are **never** sent (C11 sends no images).
D10. **C10 folder icons** come from a fixed subset of `FlashIcons` (about 16, listed in the design doc). The codec gains
    one optional field; documents without it still decode (test with a stored document from before the change). The
    rail is shown only above the desktop's expanded-width breakpoint (from ADAPTIVE-UI-PLAN). ADR-376 is amended.
D11. **C11 Suggest this look is a new, gated message.** A new HELLO feature token (proposed `lk1`) gates it, so older
    peers never receive it (F14's unknown). The payload is a small versioned frame: preset key, optional custom
    colour or gradient stops, optional accent, and a suggestion id. It queues in the outbox like a message. The
    receiver shows one service row with **Apply** and **Keep mine**; nothing changes without a tap. A newer
    suggestion in the same chat replaces an unanswered older one. Who may suggest follows `PeerTrustPolicy` (Q5).
    Groups are out of scope here. New ADR; `docs/protocol.md` documents the frame.
D12. **C12 changes only UI flags** (reduced motion, no wash, no glass or blur, no palette crossfade, no launch
    animation). It never changes the performance tier, codecs or media. It needs an ADR that amends F15's "does not
    react" rule for UI flags only. The owner said yes (Q6, 2026-12-01): UI flags only, never media.

---------------------------------------------------------------------------------------------------

## 4. Phases

Every phase follows the same pattern: (a) confirm the facts it uses; (b) write the design section in the component
doc it names and mark it **DESIGNED** (AGENTS.md §34); (c) build; (d) tests; (e) the triple check (section 7);
(f) evidence (section 9); (g) backlog tests (section 10).

### Phase C1 - Desktop interface size

Design doc: `docs/migration/ADAPTIVE-UI-PLAN.md` §5 (amend it; it already owns AD-1).
Steps
1. Add the row to the desktop Appearance section: six steps and Reset, the current value marked, search terms
   ("interface", "size", "scale", "zoom").
2. Wire it to `DesktopEngine.storeUiScale` (F1). Apply on selection (D3) and recompute the minimum window size.
3. Keyboard: Ctrl+Plus / Ctrl+Minus / Ctrl+0 step the scale (if Phase 0 of this item finds no conflicting shortcut in
   the desktop; list the existing shortcuts first).
Edge cases: 150 % on a 1366 x 768 screen (the window must still fit or be resizable to fit); a window open at the
minimum size when the scale goes up; multi-monitor with different OS scales; a corrupt stored value; the shortcut
pressed while typing in the composer (must not eat Ctrl+Plus inside text fields if that is a text command).
Tests: step list and clamp math; the row calls `storeUiScale` (wiring); the minimum-size math at each step; the
shortcut handler.

### Phase C2 - Animations row

Design doc: `docs/ui/motion-system.md` or the UI-037 doc (find it in `docs/ui/ui-research-index.md`).
Steps
1. Android: the row writes `setReduceMotionOverride` (F2) with the existing value strings.
2. Desktop: add `reduce_motion_override` with the same values, decode it the same way, and feed the desktop's motion
   resolution (find where the desktop computes reduce motion today and use `FlashMotionPolicy.resolveReduceMotion`).
3. Disabled state on LOW/ULTRA_LOW with the sentence of section 2; the OS note of D4.
Edge cases: switching while a chat animation is running; the OS setting changing while the app is open; the
performance tier changing; process restore.
Tests: the three values round-trip on both stores; the row is disabled with the right sentence per tier; the resolved
value matches `FlashMotionPolicy` for every combination (reuse its tests, add host wiring tests).

### Phase C3 - Send with Enter

Design doc: `docs/ui/composer.md` (UI-011; confirm the file name in the index).
Steps
1. `shouldSendOnEnterKey` takes the preference (`platform` keeps today's rule exactly).
2. Android "Enter sends": the soft keyboard shows a send action (`ImeAction.Send`, verify it works with a multi-line
   field) and a hardware Enter sends; Shift+Enter always adds a line.
3. Desktop "Enter adds a line": Ctrl+Enter sends.
Edge cases: **an input method composing text (CJK, Swahili predictive text) must commit on Enter, never send**
(check the composing state); an empty or whitespace-only message (no send); an attachment staged with no text; Enter
with the emoji picker open; a pasted multi-line text.
Tests: the full truth table (platform × setting × Shift × Ctrl × composing); existing `FlashComposerLogicTest` lines
34-36 unchanged for `platform`.

### Phase C4 - Quick reactions and the double-tap switch (after bubble B5)

Design doc: `docs/ui/reactions.md` (UI-009/UI-010; confirm in the index).
Steps
1. `FlashQuickReactionsCodec` (D5) and the Settings screen: six slots, choose from the existing extended picker, drag
   and move-up/down, Reset.
2. The context menu bar reads the stored list instead of `DEFAULT_QUICK_REACTIONS` (F5).
3. "Double-tap to react 👍": when off, the bubble passes `onDoubleClick = null` (bubble plan D6), so single taps have
   no delay.
Edge cases: a stored emoji that the platform font cannot show (still stored; shows as the fallback glyph); duplicates;
fewer or more than six stored; ZWJ and skin-tone emoji; switching off double-tap while a chat is open.
Tests: codec table; the bar uses the stored list (wiring); the double-tap switch removes `onDoubleClick` (wiring and
behaviour); B5's tests still pass.

### Phase C5 - Message text size (after bubble B2)

Design doc: `docs/ui/message-bubble.md` (new subsection).
Steps
1. `chat_text_scale` and a `FlashChatTextScale` provided through `FlashTheme` (or a composition local in `:ui:chat`),
   applied to body, quote, caption and link styles only (D6).
2. The Settings row with a live preview built from the real bubble composable (two messages, one incoming, one
   outgoing, one with a reply).
3. Rerun and, where intended, update the album math, DT-05 anchor and paging tests, listing each changed value.
Edge cases: OS 200 % × 150 % (the 2.5 clamp); 320 dp width; emoji-only messages (B3) scale with it; inline time (B2)
falls back to a new line at large sizes; the wash (ADR-377) and grouped corners (B1) stay correct; search highlight.
Tests: the clamp math; the styles that scale and the ones that must not (wiring: the chat list and Settings do not
read the chat scale); layout tests at 85 % and 150 %.

### Phase C6 - Per-chat wallpaper

Design doc: `docs/ui/chat-wallpaper.md` or the ADR-355 design doc (find it); amend ADR-355.
Steps
1. `FlashChatWallpaperCodec` (map, cap 200, prune, D7) on both hosts, pruned like accents (F9).
2. The appearance sheet's "This chat / All chats" switch; Undo keeps working.
3. The conversation reads chat value → app-wide → default.
Edge cases: a chat deleted (its entry pruned); 201st chat (oldest dropped, never a crash); a chat whose wallpaper is a
photo that was deleted (falls back to the app-wide value); group chats; switching chats quickly (no flash of the
wrong wallpaper); `ultraLowUi`.
Tests: codec table; lookup order; prune; the sheet's scope switch writes the right key (wiring).

### Phase C7 - Chat list density

Design doc: `docs/ui/chat-list.md` (UI-003).
Steps: the setting; the row shows a two-line preview in Comfortable (sender prefix in groups, ellipsis on the second
line); the default per form factor follows Q4.
Edge cases: drafts, typing indicators, attachments, voice notes and the catch-up label in two lines; RTL; 200 % font;
the folder bar and search results; list scroll performance (no new per-row allocation).
Tests: row height math per density; preview truncation; the setting round-trip; a wiring test that the row reads it.

### Phase C8 - Theme from a colour

Design doc: the ADR-374 theme doc; amend ADR-374.
Steps: the picker (hue ring or slider + hex field + a few suggested swatches from Flash's palette), a name field, a
live preview on the existing mini chat chip, Save into the library, "Full" handling (F11).
Edge cases: a colour too light or too dark (the clamps adjust it; the preview shows the adjusted colour and says so);
an invalid hex; a duplicate name; the library full; export and re-import round-trip.
Tests: the light/dark pair math; contrast of the result ≥ the existing thresholds; the document validates through the
existing import path; library cap.

### Phase C9 - Photo wallpaper (after C6)

Design doc: the C6 doc, new section.
Steps: D9 end to end on both hosts; the dim slider; the blur switch; the focus point (drag in the preview); cleanup of
unreferenced files at start.
Edge cases: a 50-megapixel photo (sampling keeps memory bounded; record the peak); HEIC and WebP; an animated GIF (first
frame); EXIF rotations 90/180/270; a corrupt file (a plain sentence, no crash); the picker cancelled; storage full;
the same photo chosen twice (one file, by hash); `ultraLowUi` (the average colour); LOW tier (1280 px cap); a backup
and restore (follow the existing backup rules; check `data_extraction_rules.xml`); dark-mode switch.
Tests: the sampling and size math; the average colour; the file name by hash; cleanup of unreferenced files; the
draw path allocates nothing per frame (wiring: `drawWithCache`).

### Phase C10 - Desktop folder rail and folder icons

Design doc: the ADR-376 folder doc; amend ADR-376.
Steps: the optional icon field in `FlashChatFolderCodec` (D10); the icon picker in the folder edit sheet; icons in the
chip bar (both hosts); the desktop "Folders: top bar / side rail" setting and the rail itself, with unread counts and
keyboard navigation.
Edge cases: old stored folders without icons; 20 custom folders in the rail (scrolls); a folder renamed to a very long
name; window resized across the breakpoint while the rail is shown; the archive and search modes.
Tests: codec backward compatibility with a stored pre-change document; the rail's breakpoint math; icon subset.

### Phase C11 - Suggest this look (after C6; new wire message)

Design doc: the C6 doc, new section; new ADR; `docs/protocol.md`.
Steps
1. The frame and its codec (D11), with a version byte and strict size limits; the `lk1` HELLO token on both hosts.
2. Sending: the appearance sheet's "Suggest to <name>" appears only when the peer advertised `lk1` and the trust
   policy allows it (Q5); it queues through the outbox.
3. Receiving: a service row with Apply and Keep mine; Apply writes C6's per-chat value for this chat only; the row
   records the answer and cannot be applied twice.
Edge cases: the peer without `lk1` (no button); offline peer (queued); a suggestion for a preset this build does not
know (the row says it cannot be shown and offers Keep mine only); a custom colour that fails the contrast clamp
(adjusted, as C8); a flood of suggestions (one row per chat, the newest wins); a revoked or removed peer; the chat
deleted before delivery.
Tests: codec round-trip, size limits and fuzzing (the frame is untrusted input); token gating; trust gating; the row's
state machine; Apply writes only that chat.

### Phase C12 - Battery-saver effects (owner yes to Q6, 2026-12-01)

Design doc: `docs/ui/performance.md` (new section); new ADR (D12).
Steps: read the OS battery saver (Android `PowerManager.isPowerSaveMode` with its broadcast; Windows
battery saver state; verify both APIs) and the battery level for "Below 15 %"; a pure `FlashEffectsPolicy` that maps
(setting, saver on, level) to the UI flags of D12; feed the flags where the tier gates feed them today.
Edge cases: saver toggled during a call or a transfer (nothing but UI flags change); charging; a desktop without a
battery; flapping around 15 % (hysteresis: on below 15 %, off above 20 %).
Tests: the policy truth table with hysteresis; a wiring test that the media tier is untouched.

---------------------------------------------------------------------------------------------------

## 5. Cross-cutting requirements

### 5.1 Security and privacy
- All settings are local. Only C11 sends anything, and only a preset key, colours and an id; never a photo, a file path
  or a device detail. C11's frame is untrusted input: bounded, versioned, fuzzed.
- Photo wallpapers stay in app-private storage and are never logged by path.

### 5.2 Accessibility
TalkBack names and values for every control; keyboard on the desktop; ≥ 48 dp targets; contrast ≥ 4.5:1 for text and
3:1 for non-text over every new wallpaper (C6/C9 date pills and system rows use the measured average colour).

### 5.3 Compatibility
- No Room schema change in this plan (D7, D9). If one becomes necessary, stop and ask.
- C11 is the only wire change and is gated by `lk1`.
- Every new codec reads values written by the previous build (tests with stored samples).

### 5.4 Performance
- The chat's scroll budget from the bubble plan §5.4 holds with C5 at 150 %, C6, C9 and C7 Comfortable (measure with
  the `:benchmark` seeded-conversation journey; otherwise backlog `CUST-PERF-01`).
- C9 import time and peak memory are recorded for a 12 MP and a 50 MP photo on the slowest phone.

### 5.5 Telegram behaviour references (parity standard)
For each item, the design doc quotes the research's Telegram behaviour with its source label, and lists every
deliberate difference in a deviation register (standard §6). Items with a visible look (C5, C6, C8, C9, C10) get an
owner look review (`CUST-*-SIGNOFF`). Items with motion (none required here) would follow the standard's tolerances.

### 5.6 How UI is tested here
As `docs/plans/CHAT-BUBBLES-TELEGRAM-UPGRADE.md` §5.5: pure codec and math tests in `commonTest`, source-wiring tests
in `jvmTest` (`FlashMotionWiringTest` style), store round-trips in `FlashSettingsDataStoreTest` and
`DesktopSettingsStoreTest`, and Compose UI tests only where a harness runs.

---------------------------------------------------------------------------------------------------

## 6. Implementation order and commits

1. `feat(desktop): interface size control` (C1)
2. `feat(settings): animations row on both hosts` (C2)
3. `feat(composer): send-with-Enter setting` (C3)
4. `feat(chat): choose quick reactions and the double-tap switch` (C4, after bubble B5)
5. `feat(chat): message text size` (C5, after bubble B2)
6. `feat(chat): per-chat wallpaper` (C6)
7. `feat(chat-list): comfortable two-line previews` (C7)
8. `feat(theme): new theme from a colour` (C8)
9. `feat(chat): photo wallpaper` (C9)
10. `feat(folders): desktop folder rail and folder icons` (C10)
11. `feat(chat): suggest this look` (C11)
12. `feat(perf): battery-saver effects` (C12; Q6 answered yes)
13. `docs: customization port results, backlog, handoff` (after each item's own docs, a final pass)

Each commit builds, passes its tests and can be reverted alone. The owner may reorder; C4 and C5 wait for the bubble
plan as written.

---------------------------------------------------------------------------------------------------

## 7. TRIPLE CHECK protocol (mandatory before reporting any phase done)

**Pass 1 - Requirements trace.** For the item's row in section 2, its decisions and its acceptance criteria, write
the test name or `file:line` that proves each. No proof means not done.

**Pass 2 - Adversarial pass.** Go through the phase's edge cases line by line (test or named device check each), then
add **five more** of your own: corrupt stored values, process death mid-change, both hosts, RTL, 200 % font, 320 dp,
dark mode, TalkBack, keyboard only, the LOW and ULTRA_LOW tiers, an upgrade from the previous build's stored values.

**Pass 3 - Independent review.** Re-read `git diff <base>..HEAD` as a stranger's change: same token and values on both
hosts; codecs forgiving and capped; no Room change; no Telegram asset; no allocation per frame in the chat; no
hard-coded colour or dp outside tokens; KDoc on every new public symbol; no TODO/FIXME/stub; no test weakened. Then
have a second agent review the diff with only this document and the diff, and fix what it finds. A "looks fine"
without line references does not count.

Before "done", run the section 8 command set and paste real pass/fail counts into `logs/progress.md`.

---------------------------------------------------------------------------------------------------

## 8. Acceptance criteria (a phase is done only when ALL of its items are true)

### Every phase
- AX.1 The design section is **DESIGNED** before code, with the Telegram reference, the deviation register and the
  tests.
- AX.2 The setting round-trips on every host it exists on, with the same token and values, and a corrupt value
  decodes to the default (tests).
- AX.3 A wiring test proves the UI reads the stored value (so a dropped parameter cannot leave the codec tests green
  and the feature dead).
- AX.4 The phase's edge cases each have a test or a named `CUST-*` device check.
- AX.5 The ADR or amendment named in the phase exists.
- AX.6 Affected gate green with real counts: the touched modules' `jvmTest` / `testAndroidHostTest`,
  `:app:testDebugUnitTest`, `:desktop:jvmTest`, `:app:assembleDebug`, `:desktop:compileKotlinJvm`, and
  `:app:lintDebug` with 0 errors at the end of every second phase and at the end.

### Per item
- C1.1 The row calls `storeUiScale`; the minimum window size follows the scale (tests).
- C2.1 The resolved reduce-motion value matches `FlashMotionPolicy` for every tier × setting × OS combination on both
  hosts (tests); the disabled state shows on LOW/ULTRA_LOW.
- C3.1 The truth table includes the composing state; `platform` keeps the old results exactly.
- C4.1 Exactly six distinct single emoji are always shown; double-tap off removes `onDoubleClick` (tests).
- C5.1 Only chat-content styles scale (wiring); the album, anchor and paging tests pass, with any changed value listed.
- C6.1 Lookup order, cap and pruning are tested; no Room change.
- C7.1 Row height and truncation tested for both densities; scroll budget measured or `CUST-PERF-01` owed.
- C8.1 Generated themes pass the existing contrast thresholds and the import validator.
- C9.1 Sampling keeps peak memory bounded (number recorded); unreferenced files are deleted; the draw path uses
  `drawWithCache`.
- C10.1 A stored pre-change folder document decodes unchanged.
- C11.1 The frame is fuzzed, bounded and gated by `lk1` and the trust policy; Apply changes only that chat.
- C12.1 The media tier is untouched (test); hysteresis tested; the ADR records Q6's limit (UI flags only).

### Global
- G1 No test deleted or weakened; changed tests listed with reasons.
- G2 No TODO/FIXME/stub in new code.
- G3 The triple check is recorded for each phase.
- G4 No Telegram code or assets in the repository.
- G5 Nothing pushed without the owner's instruction.

---------------------------------------------------------------------------------------------------

## 9. Evidence format (in `logs/progress.md`, per phase)

```
Customization C<N> - <title> - <date>
Commits: <hashes>
Commands run: <exact gradle commands>
Results: <suites / tests / failures / skips per command>
Acceptance: AX.1 ... C<N>.1 PASS (test X) (one line per criterion)
Triple check: pass1 <notes>; pass2 <5 extra edge cases + tests>; pass3 <reviewer + findings fixed>
Not verified: <anything not run, honestly>
```

---------------------------------------------------------------------------------------------------

## 10. Device checks for `docs/testing/TEST-BACKLOG.md` (add each when its phase is built; `Status: TODO`)

| ID | Steps | Pass |
|----|-------|------|
| CUST-01 | Desktop: each interface size, then Reset; Ctrl+Plus/Minus/0; a 1366 x 768 screen at 150 %. | Applies without restart; window fits; nothing clipped. |
| CUST-02 | Both hosts: Animations System / Reduced / Full, with the OS setting on and off; LOW tier. | Behaviour matches the row; disabled with the sentence on LOW. |
| CUST-03 | Android soft keyboard, hardware keyboard and a CJK/predictive IME; desktop; each Enter setting. | Sends or adds a line as chosen; composing text is committed, not sent. |
| CUST-04 | Choose and reorder six quick reactions; double-tap switch off and on. | The bar matches; double-tap off has no single-tap delay. |
| CUST-05 | Each text size with OS font 100 % and 200 %; a long message, a reply, an emoji-only message. | Only messages scale; no clipping; time placement correct. |
| CUST-06 | Set a wallpaper for one chat, a different one for All chats; delete the chat. | The right wallpaper per chat; no flash when switching chats. |
| CUST-07 | Comfortable vs Compact on phone and desktop with drafts, typing and voice notes. | Two-line previews correct; scrolling smooth. |
| CUST-08 | Create a theme from a very light and a very dark colour; export and re-import. | Colours adjusted for contrast; round-trip identical. |
| CUST-09 | Pick a 50 MP photo, a HEIC, a rotated photo and a corrupt file; dark mode dim; blur on. | Correct orientation; memory bounded; a sentence for the corrupt file. |
| CUST-10 | Desktop rail with 20 folders and icons; resize across the breakpoint. | Rail scrolls; icons show; layout switches cleanly. |
| CUST-11 | Two devices with `lk1` and one without: suggest a look; Apply; Keep mine; offline peer. | Row appears once; Apply changes only that chat; no button for the old peer. |
| CUST-12 | Turn on the OS battery saver during a chat and a call. | Effects reduce; media quality unchanged. |
| CUST-PERF-01 | Seeded-conversation scroll on the slowest phone with C5 150 %, C6/C9 photo and C7 Comfortable. | Within the bubble plan's budget. |
| CUST-SIGNOFF | Owner reviews C5, C6, C8, C9 and C10 against the Telegram references. | The owner marks PASS per item. |

---------------------------------------------------------------------------------------------------

## 11. Owner questions (all ANSWERED 2026-12-01)

The owner accepted every recommendation on 2026-12-01 ("for the decisions do your recommendation"). These are now
decisions; do not re-ask them. The original question is kept so the reason stays visible (AGENTS.md §27).

- **Q1 (C1) ANSWERED.** Where does "Interface size" sit? **Appearance.**
- **Q2 (C2) ANSWERED.** May "Full" override the OS reduce-motion setting? **Yes: keep today's code** (F3; the user's
  explicit in-app choice wins) and show the D4 note on the row. The tier still wins (LOW/ULTRA_LOW always reduce).
  The research recommended the opposite; this answer supersedes it for this plan.
- **Q3 (C5) ANSWERED.** Text size steps **85/100/115/130/150 %**, applied to **chat content only** (not the chat list,
  navigation or Settings).
- **Q4 (C7) ANSWERED.** Default density: **Comfortable on the desktop and tablets (≥ 600 dp), Compact on phones and on
  ULTRA_LOW.** An explicit user choice wins over the default.
- **Q5 (C11) ANSWERED.** Who may suggest a look: **paired peers and ORG colleagues who may already chat
  (`PeerTrustPolicy.mayChat`); never strangers.** Add a `maySuggestLook` predicate that delegates to `mayChat`, with
  its row in the policy's truth-table test.
- **Q6 (C12) ANSWERED.** May a battery saver change UI effects? **Yes, UI flags only, never the media tier, codecs or
  calls.** The C12 ADR amends F15's rule for UI flags only.
- **Q7 (C9) ANSWERED.** Photo wallpaper on LOW: **yes, at 1280 px; not on ULTRA_LOW** (the flat ground from the average
  colour).

## 12. Known risks

- C5 and C7 change row and bubble heights; scroll anchoring and paging tests will move. Rerun them; never weaken them.
- C9 can exhaust memory on low-end phones if decoding is not sampled. The 50 MP test is the guard.
- C11 is the only wire change. An older peer's handling of an unknown direct action is unverified (F14), so the token
  gate is mandatory, not optional.
- C12 touches a deliberate design rule (F15). Without the owner's yes and an ADR it must not be built.
- Settings creep: twelve new rows. Each must have search terms and sit in the section named here, or Settings becomes
  harder to use; the design docs show where each row goes.

## 13. Implementation log

### 2026-12-05 — C1 (desktop interface size) and C2 (animations row)

- **C1.** Settings → Appearance → "Interface size" (desktop only, Q1): the six steps 75/85/100/115/125/150 % plus
  "Reset to 100 %", applied on selection through `DesktopEngine.storeUiScale` (F1 closed: it finally has callers).
  Ctrl+Plus (also Ctrl+Shift+= and numpad +), Ctrl+Minus and Ctrl+0 step it; none of them is a text command, so
  the composer is unaffected, and they work during a call. A stored value between steps shows on its nearest step.
  `NaN`/`Infinity` in a hand-edited `ui_scale` now reads as 100 % (they passed `coerceIn` before). The window
  minimum follows the scale and is capped to the screen's usable area; building it exposed `ERROR-1102` (the
  minimum was multiplied by the OS display scale twice). Pure math: `FlashInterfaceScale` in
  `ui/chat/.../settings/FlashCustomizationSettings.kt`.
- **C2.** Settings → Appearance → "Animations": System / Reduced / Full on both hosts, stored as
  `reduce_motion_override` with Android's existing values (`system` / `on` / `off`). The desktop now resolves motion
  through `FlashMotionPolicy` for the main and the toast window (`desktopReduceMotion`). Q2: Full overrides the OS
  and the row says "Your system asks for less motion; Flash is following your choice here."; LOW and ULTRA_LOW lock
  the row with "Reduced by Performance mode".
- **Deviation:** the plan's design-doc step (motion-system.md / ADAPTIVE-UI-PLAN §5) is recorded here and in
  `logs/progress.md` rather than as new sections in those docs; both docs carry a one-line pointer.
- **Tests:** `FlashCustomizationSettingsTest` (ui:chat common), `DesktopCustomizationTest`,
  `CustomizationHostWiringTest` (app), `FlashSettingsDataStoreTest` (token pins). Changed expectation:
  `DesktopCompositionOwnershipTest` now pins `desktopReduceMotion(desktopSettings, osReduceMotion)` twice instead of
  the two inline `|| osReduceMotion` expressions (same intent: both windows observe the OS setting).

### 2026-12-13 — C3 explain-back

Keep today's platform shortcuts by default. Both hosts expose a searchable Chats choice and persist
`send_by_enter`. Explicit Enter mode uses plain Enter, Ctrl mode uses Ctrl+Enter. Shift inserts a
line and active IME composition takes priority. Reuse the button's enabled and staged-file rules.
Test all 48 combinations, storage, reset and wiring. Defer physical IME verification to CUST-03.

Host checks passed. See logs/progress.md for the C3 trace, independent review and JUnit counts. CUST-03 deferred. Next implement C4 using reaction-system.md (UI-009).

### 2026-12-13 — C4 explain-back

After C3 (0e064bd5), reuse B3 to validate six distinct emoji and B5 to gate double-tap 👍.
Persist quick_reactions and double_tap_react locally. Offer picker, drag, accessible moves and
Reset on both hosts. Verify malformed input, ordering, defaults and both bubble paths, then CUST-04.

Host checks passed. See logs/progress.md for the C4 trace, independent review and JUnit counts. CUST-04 deferred. Next implement C5, then stop for CUST-05-SIGNOFF.

### 2026-12-13 — C5 explain-back

After C4 (49f1431b), store one of 85/100/115/130/150 under chat_text_scale. Unknown tokens
restore 100%. Use the same scoped typography in two real preview bubbles, the message list and
the focus mirror. Scale message body, links, captions, quoted replies and jumbo emoji only.
Combine with the OS setting up to 2.5. Rerun B2, album, anchor and paging tests. Stop after C5
for the owner's CUST-05-SIGNOFF per §5.5.

Host checks passed. See logs/progress.md for the C5 trace, independent review and JUnit counts. CUST-05 deferred. Stop at CUST-05-SIGNOFF for the owner. C6–C12 untouched. Resume with C6 only after owner review.

### 2026-12-13 — C5 visual feedback after 0cbc7576

The owner flagged excess height from a separate timestamp row. Keep the body scale and B2
single-pass measurement. Let a text bubble use a small part of its gutter for the time, measure
the last paragraph in its own direction and make the clock open actions instead of reserving a
second options control. Preserve a footer if space runs out. Recheck CUST-05-TIME and retain the
owner review hold before C6.

### 2026-12-14 — C6 explain-back · Per-chat wallpaper

Keep All chats as the default scope and let This chat override it. A reset inherits future changes. Undo restores both opening values and the accent. Use a bounded oldest-first chat_wallpapers map instead of a Room migration or per-chat preference keys. Prune on deletion, use the app default then Graphite on misses and preserve the opaque ADR-403 ground.

See [design](../ui/chat-customization-pack.md) and FlashChatWallpaperCodecTest and CUST-06. The owner authorised host implementation through C12 while retaining CUST-05, CUST-05-TIME, CUST-05-SIGNOFF and CUST-PERF-01.

C6 host evidence and review are in logs/progress.md. CUST-06 remains open.

### 2026-12-14 — C7 explain-back · Chat list density

Settings → Chats → Chat list chooses Compact or Comfortable. Only an absent or invalid chat_list_density uses Q4. Default to Compact on phones or ULTRA_LOW and Comfortable on desktop or at 600 dp. Use a taller minimum and second-line ellipsis, not fixed height. Compute sender and draft labels in the list projection so scrolling needs no extra string construction. Keep the same row for search and folders, including the M2 menu and spring.

See [design](../ui/chat-list.md) and FlashChatDensityTest, CUST-07 and CUST-PERF-01. The owner authorised host implementation through C12 while retaining CUST-05, CUST-05-TIME, CUST-05-SIGNOFF and CUST-PERF-01.

C7 host evidence and review are in logs/progress.md. CUST-07 remains open.

### 2026-12-14 — C8 explain-back · New theme from a colour

Edit the name and seed inside Settings → Appearance → Themes. Preview both light and dark palettes with the existing mini chat and tell the user when the contrast clamp changes either. Save only a validated v1 document through the eight-slot library. Refuse duplicate names and leave existing themes intact. Export and import need no separate format.

See [design](../ui/chat-customization-pack.md) and FlashColourThemeTest and CUST-08. The owner authorised host implementation through C12 while retaining CUST-05, CUST-05-TIME, CUST-05-SIGNOFF and CUST-PERF-01.

C8 host evidence and review are in logs/progress.md. CUST-08 remains open.

### 2026-12-14 — C9 explain-back · Local photo wallpaper

Choose a photo in either scope. Sample at import, honour orientation, store bounded JPEGs by content hash and keep paths out of preferences. Use 2048 px normally, 1280 px on LOW and a flat average on ULTRA_LOW. Cache the focused crop and apply the dark-only dim during drawing. Delete orphaned images at startup and exclude the directory from backup. Keep the ADR-403 source opaque.

See [design](../ui/chat-customization-pack.md) and CUST-09 and CUST-PERF-01. The owner authorised host implementation through C12 while retaining CUST-05, CUST-05-TIME, CUST-05-SIGNOFF and CUST-PERF-01.

C9 host evidence and review are in logs/progress.md. CUST-09 remains open.

### 2026-12-14 — C10 explain-back · Folder icons and desktop side rail

Keep five-field folders readable. Append one optional allow-listed icon to custom folders and show it beside the label on both hosts. Settings → Chats → Folders selects the top bar or side rail on desktop. Use the scrollable rail only at expanded width, outside search and archive. Reuse counts, editing, focus and selection across resize.

See [design](../ui/chat-customization-pack.md) and CUST-10 and FlashChatFolderCodecTest. The owner authorised host implementation through C12 while retaining CUST-05, CUST-05-TIME, CUST-05-SIGNOFF and CUST-PERF-01.

C10 host evidence and review are in logs/progress.md. CUST-10 remains open.

### 2026-12-14 — C11 explain-back · Suggest this look

Advertise lk1 on both hosts. Require the capability and mayChat before offering or sending a suggestion. Use a bounded versioned payload in the existing outbox with only a suggestion ID, preset and optional RGB values. Reject malformed data. Never send a photo, path or device detail. Retain the newest offer per chat. Apply writes local overrides once and Keep mine dismisses without changing settings.

See [design](../ui/chat-customization-pack.md) and CUST-11 and codec fuzz tests. The owner authorised host implementation through C12 while retaining CUST-05, CUST-05-TIME, CUST-05-SIGNOFF and CUST-PERF-01.

C11 host evidence and review are in logs/progress.md. CUST-11 remains open.

### 2026-12-14 — C12 explain-back · Battery-saver effects

Settings → Performance → Save battery on effects defaults to Off. Read the system saver or latch below 15% until above 20%. An absent battery cannot trigger the threshold. Force reduced motion and suppress wash, glass, blur, palette crossfade and launch effects. This amends the static policy only for UI flags. Never change the tier, codecs, media, calls or transfers.

See [design](../ui/performance.md) and FlashEffectsPolicyTest and CUST-12. The owner authorised host implementation through C12 while retaining CUST-05, CUST-05-TIME, CUST-05-SIGNOFF and CUST-PERF-01.

C12 host evidence and review are in logs/progress.md. CUST-12 remains open.

### 2026-12-16 — Final host verification

Local C6–C12 commits run from `d419de41` to `aadda3c7` (followed by doc summary commit `0c915cc7` and this final docs pass). Clean cross-module gate (2026-12-14): Total 602/5165/0/0/6, 5159 passed. Counts are suites/tests/failures/errors/skips across distinct tasks in the clean pass. Android lint reported 0 errors, 153 warnings and 1 hint. See [progress](../../logs/progress.md) for exact commands, skipped tests, intermittent retries (`ERROR-1151`, `ERROR-125`), and isolation incident `ERROR-1150`. All device and visual checks remain `Status: TODO`.
