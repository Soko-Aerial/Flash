# Telegram-audit fix stream: appearance / theme (`agent/tg-theme`)

Base `6dbd613a`. Worktree `E:/FlashWork/tg-theme`. Date 2026-12-01.

**Verification status: NOT RUN, OWED.** The owner stopped all Gradle use partway through the stream.

## Gradle commands

| Command | Result |
|---|---|
| `tools\flash-gradle.cmd :ui:chat:jvmTest --tests *BubbleGradient* --tests *ViewportAnchor* --tests *ChatGradientWiring* -q` (FLASH_JDK set to the E: JBR 21) | 12 tests, 2 FAILED, both in `FlashBubbleGradientMathTest` (a stop mixed 0.0; light peak not greater than dark). Root cause: Default light's read tick is 3.05:1 on the plain fill, so the clamp leaves no room. The tests were rewritten to the real constraint (see ERROR-1084). **Not re-run.** |
| `tools\flash-gradle.cmd :ui:theme:jvmTest :ui:chat:jvmTest -q --continue` | Stopped while waiting for the lock, per the owner's instruction. **Not run.** |

Owed before merge: `:ui:theme:jvmTest :ui:chat:jvmTest :ui:chat:testAndroidHostTest :desktop:jvmTest :desktop:compileKotlinJvm :app:compileDebugKotlin :app:testDebugUnitTest`. Nothing in this stream has been compiled since the first run above.

## Commits

- `40f66b8e` perf(chat): shared vertical wash shader + contrast clamp (fixes 1, 2, 6)
- `7a602099` fix(chat): accent text → `textLink` (fix 3)
- `4af6b5cf` fix(chat): accent codec recency, budget and prune (fix 5)
- `3a10e28a` feat(theme): glass preference, honest glass mode, palette crossfade
- `6f9d4fd2` feat(theme): imported-theme library, BOM, built-in re-import, chip previews, Delete, honest dynamic row, bounded desktop read (fixes 4, 7, 8, 9)

## Per-finding status

| # | Finding | Status |
|---|---|---|
| 1 | Per-frame Brush and layoutInfo read in the bubble gradient | FIXED in code. `FlashViewportAnchor` (cached shader) and `flashBubbleWash` (Modifier.Node). `FlashViewportAnchorTest` counts builds: 1 across 120 frames × 30 bubbles. Frame impact is described in the doc, not measured. |
| 2 | Gradient contrast | FIXED in code. `safeMix` checks the whole 0..m range. Tests cover black, white, yellow, blue, red and green accents in light and dark. |
| 3 | About 20 text sites on `accentPrimary` | FIXED: 18 sites plus the bottom-nav label, split from the icon tint. In `FlashFileMessageCard` the outgoing case uses `chatTextOutgoing`, because `textLink` is not tuned for bubbles. Fills and icons are untouched. |
| 4 | UTF-8 BOM breaks import | FIXED in `FlashThemePresetCodec.decode` and `FlashThemeLibrary.decodeImported`, with a test. |
| 5 | Accent codec | FIXED: keeps recency order, evicts the oldest entry, MAX_BYTES 16384 fits 200 × 64-char ids, `with` never drops the new entry, `retainOnly` added with tests. Desktop prunes at engine start. **Android prune NOT wired.** |
| 6 | Diagonal gradient | FIXED: vertical, in window space. |
| 7 | Android dynamic accent shows ON under a preset | UI made honest in the shared screen (`dynamicAccentBlockedBy`, row disabled with the reason). Decision: the preset wins. Desktop passes the field; **Android MainActivity does not pass it yet.** |
| 8 | Unbounded desktop import read | FIXED: a bounded read of MAX_BYTES + 1 bytes, independent of `file.length()`. |
| 9 | An exported built-in cannot be re-imported | FIXED: `ImportResult.SelectBuiltIn`. Desktop is wired; **Android still uses its old inline import path** (no BOM issue, since the codec strips it, but it still refuses the built-in). |
| — | Glass `userEnabled = true` hardcoded | FIXED: `FlashTheme.chromeGlass` and the Settings row. Desktop stores `chrome_glass`. **Android stores nothing yet (defaults on, no row because the callback is null).** |
| — | Blur and Tint, `supportsAgsl`, `cacheKey`, `foregroundRatio` | Collapsed to None/Tint. The AGSL/blur/cacheKey surface is removed. `foregroundRatio` is now internal and used by tests. |
| — | `presetFromCurrent` | Deleted (no caller), along with its test. |
| — | Multiple imported themes | DONE in the library and on desktop; Android not wired. |
| — | Behavioural tests | `FlashThemeLibraryTest`, `FlashViewportAnchorTest` and the codec tests replace inline-logic checks. `DesktopSettingsWiringTest` was updated to the new wiring. |
| — | Polish | DONE: chip previews, spring ring, 350 ms palette crossfade (desktop main window only). **NOT DONE:** wallpaper crossfade, Android `animatePalette`. |

### Notes for the chat agent

- `FlashMessageList.kt`: a one-line change, `FlashViewportAnchor(listState)` → `FlashViewportAnchor()`.
- `FlashMessageAlbum.kt`: only the gradient block was edited.
- The `layoutIndex` parameters of `FlashMessageBubble` and `FlashMessageAlbum` are now unused (suppressed). The list still passes them; remove them when convenient.
- `FlashChatFolderBar.kt` and `FlashChatFoldersSheet.kt`: colour-token swaps only.

## ERROR entries

## ERROR-1083 — Outgoing bubble gradient allocated a Brush per bubble per frame

### Date
2026-12-01
### Area
UI / chat bubbles / performance
### Symptoms
During a scroll, each outgoing bubble read `LazyListState.layoutInfo` and built a new gradient `Brush` in `drawWithCache` on every frame.
### Environment
Code review; no device.
### Error
```text
n/a (performance defect found by audit)
```
### Root cause
The wash was computed per bubble from that bubble's position inside the list viewport, so the cache key changed every frame.
### Failed attempts
None.
### Working fix
One shared window-tall vertical shader (`FlashViewportAnchor`). Each bubble draws it translated through a `Modifier.Node` that caches its path and stores its window top in a plain field.
### Verification
`FlashViewportAnchorTest` written. **Not run.** Frame timing on a device is owed (TGFIX-THEME-01).
### Related files
`ui/chat/.../FlashViewportAnchor.kt`, `FlashMessageBubble.kt`, `FlashMessageAlbum.kt`
### Status
OPEN (fixed in code, unverified)

## ERROR-1084 — Bubble wash could push text and the read tick below WCAG minimums

### Date
2026-12-01
### Area
UI / theme / accessibility
### Symptoms
An imported black or yellow accent could darken or lighten the outgoing fill under its text. The authored light wash took the read tick (pulse500 on a pulse100 bubble) from 3.05:1 to about 2.4:1 at an 18 % mix (computed, Oklab lerp).
### Environment
Computation, no device.
### Error
```text
first test run: "stop 0 lost the wash: mix 0.0"
```
### Root cause
The mix was a fixed fraction with no contrast check. Default light has no contrast headroom for the tick.
### Failed attempts
1. Expecting at least a 4 % wash in light mode: impossible without breaking 3:1 for the tick.
### Working fix
`safeMix` clamps against every foreground (text and timestamp 4.5 + 0.05, tick 3 + 0.05) over the whole mix range. The light Default wash is therefore effectively flat. Options for the owner: accept this, or give the outgoing read tick a darker token.
### Verification
Tests rewritten. **Not run.**
### Related files
`FlashBubbleGradientMath.kt`, `FlashBubbleGradientMathTest.kt`
### Status
OPEN

## ERROR-1085 — Theme import rejected BOM files and exported built-ins

### Date
2026-12-01
### Area
Theme import
### Symptoms
A `.flashtheme` saved by Windows Notepad with a BOM showed "That file is not a Flash theme". Re-importing an exported "Teal" said the name already existed.
### Environment
Code review.
### Error
```text
"That file is not a Flash theme" / "A theme called Teal already exists"
```
### Root cause
The JSON parse saw U+FEFF before the brace. The reserved-name check ignored identical colours.
### Failed attempts
None.
### Working fix
The codec strips the BOM. `FlashThemeLibrary.import` returns `SelectBuiltIn` when the colours match.
### Verification
`FlashThemeLibraryTest`. **Not run.**
### Related files
`FlashThemePreset.kt`, `FlashThemeLibrary.kt`, `DesktopShell.kt`
### Status
OPEN (desktop wired, Android not wired)

## ERROR-1086 — Accent text used a 3:1 token

### Date
2026-12-01
### Area
UI tokens / accessibility
### Symptoms
About 20 text labels drew in `accentPrimary`, which `withAccent` only clamps to 3:1.
### Environment
Code review.
### Error
```text
n/a
```
### Root cause
The icon/indicator token was used for text.
### Failed attempts
None.
### Working fix
Text now uses `textLink` (4.5:1). The bottom-nav label animates its own tint.
### Verification
**Not run.** The visual check is owed (TGFIX-THEME-04).
### Related files
See commit `7a602099`.
### Status
OPEN

## ADR amendments (text for docs/decisions.md; not edited here)

- **ADR-374, amendment 2 (2026-12-01):** imported themes become a library of at most 8, stored as a JSON array in the existing `theme_preset_imported` key; a single-document value still reads. Import decisions move to `FlashThemeLibrary`. A re-imported built-in is selected, a BOM is accepted, and `presetFromCurrent` is removed.
- **ADR-375, amendment (2026-12-01):** the accent map keeps recency order and evicts the oldest entry. MAX_BYTES rises to 16384, so 200 long ids fit, and `with` never drops the new entry. Hosts prune deleted chats with `retainOnly` (desktop at start; Android owed).
- **ADR-377, amendment 2 (2026-12-01):** the wash is one vertical window-space shader shared by every outgoing bubble, clamped by `safeMix` (text 4.5:1, tick 3:1, over the whole range). Light Default is effectively flat because of the tick (ERROR-1084).
- **ADR-380, amendment 2 (2026-12-01):** glass is `None`/`Tint` only, behind the persisted "Translucent chat bars" preference (`chrome_glass`). Blur, AGSL and `cacheKey` are deleted, not deferred, until a backdrop renderer exists.
- **ADR-385 (new, proposed):** `FlashTheme(animatePalette)` crossfades the palette over 350 ms from a single Animatable on the HIGH tier only. A circular reveal was rejected (it needs a screenshot). When a preset is selected, it overrides Dynamic accent, and the switch shows that honestly.

## Device tests (TEST-BACKLOG format; add to docs/testing/TEST-BACKLOG.md)

- **TGFIX-THEME-01:** Scroll a 500-message chat with the outgoing wash on (HIGH tier) on Android and desktop. Pass: no jank compared with the wash off (Perfetto / frame stats), the colour drifts smoothly with no seams between adjacent bubbles, and the first frame does not flash. Source: ERROR-1083. Status: TODO.
- **TGFIX-THEME-02:** Import themes with accents #000000, #FFFFFF, #FFFF00 and #0000FF, in light and dark. Pass: outgoing text, timestamp and read tick are readable at the top and bottom of the window. Source: ERROR-1084. Status: TODO.
- **TGFIX-THEME-03:** On desktop, import a BOM-saved `.flashtheme`, then an exported "Teal", then 9 themes, then delete the selected one. Pass: it imports; Teal is selected with a message; the ninth import says "You can keep 8…"; Delete falls back to Default. Source: ERROR-1085. Status: TODO.
- **TGFIX-THEME-04:** Check every migrated text label (folders, typing, pinned banner, reactions, search scope, pairing code, nav label) with a white and a black imported accent. Pass: every label is legible. Source: ERROR-1086. Status: TODO.
- **TGFIX-THEME-05:** On desktop, change the theme preset and toggle light/dark. Pass: a 350 ms crossfade on HIGH; instant under reduce motion or ECO. Status: TODO.
- **TGFIX-THEME-06:** On desktop, toggle "Translucent chat bars" off and restart. Pass: header and composer are opaque and stay opaque; the row is disabled with a reason under reduce motion. Status: TODO.
- **TGFIX-THEME-07:** On desktop, set accents on 3 chats, delete one chat, restart. Pass: `chat_accents` no longer holds the deleted id. Status: TODO.
