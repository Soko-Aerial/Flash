# Chat customization pack (UI-075..UI-078)

Status: **IMPLEMENTED (unit/host-tested), device acceptance owed** — 2026-11-30, branch
`feature/telegram-audit-p1w2-p2`. Decisions: ADR-374..ADR-378. Device checks: `P1W2-THEME-*`,
`P1W2-ACCENT-*`, `P1W2-FOLDER-*`, `P1W2-WALL-01`, `P1W2-BUBGRAD-01`, `P1W2-ALBUM-*` in
[`docs/testing/TEST-BACKLOG.md`](../testing/TEST-BACKLOG.md).

This is the design record for the four customization components added together. It exists because the
owner asked for a Telegram-like customization layer without turning Flash into a skinable clone: every
component below is opt-in, bounded, and keeps the Flash-owned surfaces (bubbles, body text,
timestamps) out of the user's hands.

## UI-075 — `.flashtheme` presets

- **File:** JSON. `format: "flashtheme"`, `version: 1`, `name`, and a `light`/`dark` object each with
  `accent` and optional `accentSecondary` (`#RRGGBB` only).
- **Why JSON:** the owner asked for a shareable JSON palette. The runtime is already a verified
  dependency; it is used through `JsonElement` so no serialization plugin or `@Serializable` enters
  the module.
- **Validation:** exact format/version, required variants/role, strict hex, 1..40 char name without
  control/bidi/zero-width characters, 4 KiB cap, unknown keys ignored, never throws. An unknown
  version is refused rather than half-read.
- **What a preset may change:** the accent seed only. `apply` routes it through
  `FlashColors.withAccent`, so `accentFill`, `onAccentFill` and `textLink` are re-derived for AA in both
  themes. Surfaces, bubbles, borders, body text and error/success colours stay Flash-owned.
- **Picker:** Settings → Appearance → Theme presets: Pulse / Amber / Teal / one imported theme /
  Default, plus Import (paste a document) and Export (a real `.flashtheme` file). A preset disables the
  OS dynamic-accent override while selected, so the picker and the clamp notice describe the screen.
  An imported name that collides with a built-in is refused. Built-ins do not show the clamp notice.
- **Persistence:** the selected document (`""` = default) in DataStore on Android and
  `DesktopSettings` on Desktop. Both desktop `FlashTheme` call sites (main and toast) apply it.

## UI-076 — Per-conversation accents

- **Where:** the chat title, the incoming group sender name, and the incoming quoted-reply bar/sender.
  Nothing else is tinted; outgoing bubbles, body text, timestamps and status colours keep their meaning.
- **Clamping:** the seed goes through `FlashColors.withAccent` once per conversation; the bar is a
  non-text element (3:1), the sender name is text (4.5:1). The default chat ground and both bubble
  fills are in the clamp sets; a Custom wallpaper is outside Flash's palette and inherits the exposure
  the untinted sender name already had (documented in `FlashConversationAccentMath`).
- **Picker:** the existing per-chat appearance sheet gets a "Conversation colour" grid (Default + five
  fixed hues, 48 dp targets) when the host supplies the callback; otherwise the section is absent.
- **Storage:** a validated `id=#RRGGBB;…` map in the host preference store, capped and sorted. Both
  hosts write read-modify-write against the store's current document, so a save in one pane cannot drop
  another chat's accent.

## UI-077 — Chat folders

- **Built-ins:** All, Unread, Direct, Groups. Custom folders store a name and included conversation ids.
- **Semantics:** Unread keeps muted chats (muted = no ping, not "not unread"); Direct includes
  colleagues; Custom ignores unknown ids; filtering happens after the archive swap and before search;
  body/file search hits are intersected with the active folder so search cannot show or deep-link to an
  excluded chat.
- **UI:** a chip bar as the first list item (hidden while searching or in the archive) with per-filter
  unread counts and an Edit chip; a management sheet with create, choose chats, up/down reorder and
  delete. No drag reorder: it is not headlessly testable and adds pointer-input risk to a hot screen.
  An empty folder shows "No chats in this folder" with a way to choose chats, never the first-run panel.
- **Storage:** a validated, escaped string in the host preference store (no Room). The selected tab is
  screen-local; a deleted selected folder falls back to All.

## UI-078 — Gradient wallpapers, bubble wash, albums

### Wallpapers
- A preset declares one or four stops per theme plus a pattern. The ground stays the first stop
  (Scaffold/overscroll contract), Custom keeps its exact dark lerp, an unknown storage key reads as
  Graphite, and `ultraLowUi` draws the flat ground. Aurora and Ember are the two new four-stop washes.
- The wallpaper is painted on the list's viewport, so the wash and pattern stay anchored while messages
  scroll. Previews and swatches use the same modifier.

### Outgoing bubble wash
- Eligible only for outgoing bubbles on the HIGH tier: `!minimalChrome && !ultraLowUi`. Four opaque
  stops derived from the outgoing fill and a capped accent mix; the viewport fraction is read only
  inside the draw cache (the outline is cached per size), so scrolling invalidates draw, not
  composition. The selection/highlight tint remains a layer on top; the accent mix is capped so message
  and timestamp text keep their contrast. Incoming, minimal-chrome and ultra-low bubbles render exactly
  as before.

### Album rows
- Consecutive same-sender photos within 60 s, with no caption, reply, file, voice note, call event,
  radio note, day separator, failed or pending status, fold into one row of up to four. A fifth starts
  a new row.
- The row key is the **first** member's message id, so DT-05 anchors, paging and jump-to-message keep
  resolving to the row that holds the target; anchor restore and the paging threshold count rows, and
  `jumpToMessage` maps through `FlashAlbumMath.rowIndexForMessage`.
- One timestamp and one reaction dock, attributed to the newest member (the representative), because an
  aggregate has no id to act on. The sender header comes from the first member. The viewer opens with
  every member at the tapped index, so swiping keeps per-photo attribution.
- `FlashMessageUi.sentAtMs` is the trailing defaulted epoch time (0 = unknown, never folds); no wire or
  Room change.

## Gates and evidence

- `:ui:theme` (jvm + Android host), `:ui:chat` (jvm + Android host), `:core:messaging`,
  `:app` and `:desktop` all green before each commit; the final combined gate is recorded in
  `logs/progress.md`.
- Pure tests: codec round-trip/rejection, clamp/contrast, accent codec/contrast, folder
  filter/codec/reorder, wallpaper stops/patterns, gradient gates/stability, album folding/anchor/
  content-type.
- Device-only: import/export dialogs, 320 dp sheets, AMOLED legibility, viewport wash frame cost,
  album scrolling and TalkBack. Those are the `P1W2-*` cases; nothing here is device-verified yet.

## Revision 2 — 2026-12-01 (Telegram-audit fix stream, `agent/tg-theme`)

Status: IMPLEMENTED, NOT BUILT OR TESTED in this stream (the owner stopped Gradle; every check is owed).

- **Bubble wash (UI-078).** It is now a single window-tall vertical shader, cached in `FlashViewportAnchor` and rebuilt only when the window height or the wash tokens change. Each outgoing bubble (`Modifier.flashBubbleWash`, a `Modifier.Node`) draws the shader translated by its own window top. The bubble records its position in `onGloballyPositioned` and invalidates only its own draw when it moves at least 1 px. A scroll frame allocates no `Brush`, `Path` or list, and nothing reads `LazyListState.layoutInfo`. Expected frame impact: one translated path fill per visible outgoing bubble, the same as a plain background plus one canvas translate (not measured).
- **Wash contrast.** `FlashBubbleGradientMath.safeMix` clamps the accent mix so body text and the timestamp keep 4.5:1 and the read tick 3:1 against every colour between the stops. Default light's read tick is already 3.05:1 on the plain fill, so the light Default wash is effectively flat after the clamp. The previous 18 % wash took the tick to about 2.4:1. Dark Default keeps a visible 4–14 % wash. This is a design consequence the owner should judge on a device.
- **Theme library (UI-075).** `FlashThemeLibrary` keeps up to 8 imported themes in the existing `theme_preset_imported` slot, stored as a JSON array; a legacy single document still reads. It strips a UTF-8 BOM, and a re-imported built-in is selected instead of refused. Each chip shows a 30×22 dp mini chat preview, and the selection ring grows on a spring (dampingRatio 0.55, stiffness 500) that snaps under reduced motion and on the low tiers. Delete appears when an imported chip is selected.
- **Palette crossfade.** `FlashTheme(animatePalette = true)` crossfades every `FlashColors` slot over 350 ms (FastOutSlowIn) from a single `Animatable`, starting from the colours currently shown. It switches instantly under reduced motion, `minimalChrome` or `ultraLowUi`. A circular reveal was rejected because it needs a screenshot of the old frame. Only the desktop main window opts in so far. **The wallpaper crossfade was NOT built.**
- **Chrome glass (ADR-380).** There is one honest mode (`None`/`Tint`), switched by the user's "Translucent chat bars" preference (`FlashTheme.chromeGlass`). The row is disabled with a reason when the tier or motion gates force it off.
- **Dynamic accent.** When a preset is selected, the row shows OFF, is disabled, and says "Paused while the X theme is selected".

## C6 — Per-chat wallpaper

**DESIGNED · 2026-12-14** · Android and desktop. Behaviour reference from [customization research](telegram-customization-research.md) — T5 verified, “any 1:1 chat can have its own wallpaper”.

Keep All chats as the default scope and let This chat override it. A reset inherits future changes. Undo restores both opening values and the accent. Use a bounded oldest-first chat_wallpapers map instead of a Room migration or per-chat preference keys. Prune on deletion, use the app default then Graphite on misses and preserve the opaque ADR-403 ground.

| What differs | Why | Who decided | Test |
|---|---|---|---|
| Groups also get local overrides, with no automatic offer | Flash identity and local control | Owner, 2026-12-01 | CUST-06 |

Verify with FlashChatWallpaperCodecTest and CUST-06. Check keyboard, TalkBack, RTL, dark mode, 320 dp and 200% text on both hosts. Physical validation and look approval remain open.

Verified 2026-12-14 — [Compose state](https://developer.android.com/develop/ui/compose/state). Key sheet snapshots by conversation and remember the decoded override outside draw.

## C8 — New theme from a colour

**DESIGNED · 2026-12-14** · Android and desktop. Behaviour reference from [customization research](telegram-customization-research.md) — R2 reported, “Accent colour wheel in theme settings”.

Edit the name and seed inside Settings → Appearance → Themes. Preview both light and dark palettes with the existing mini chat and tell the user when the contrast clamp changes either. Save only a validated v1 document through the eight-slot library. Refuse duplicate names and leave existing themes intact. Export and import need no separate format.

| What differs | Why | Who decided | Test |
|---|---|---|---|
| Flash swatches and a keyboard-friendly hue slider with exact RGB input | Flash identity and local control | Owner, 2026-12-01 | CUST-08 |

Verify with FlashColourThemeTest and CUST-08. Check keyboard, TalkBack, RTL, dark mode, 320 dp and 200% text on both hosts. Physical validation and look approval remain open.

## C9 — Local photo wallpaper

**DESIGNED · 2026-12-14** · Android and desktop. Behaviour reference from [customization research](telegram-customization-research.md) — T3 verified, “JPEG” and “blur”.

Choose a photo in either scope. Sample at import, honour orientation, store bounded JPEGs by content hash and keep paths out of preferences. Use 2048 px normally, 1280 px on LOW and a flat average on ULTRA_LOW. Cache the focused crop and apply the dark-only dim during drawing. Delete orphaned images at startup and exclude the directory from backup. Keep the ADR-403 source opaque.

| What differs | Why | Who decided | Test |
|---|---|---|---|
| No sharing or motion. Q7 uses a lower sampling cap or a flat average | Flash identity and local control | Owner, 2026-12-01 | CUST-09 |

Verify with CUST-09 and CUST-PERF-01. Check keyboard, TalkBack, RTL, dark mode, 320 dp and 200% text on both hosts. Physical validation and look approval remain open.

C9 platform checks, verified 2026-12-14 — [ImageReadParam](https://docs.oracle.com/en/java/javase/21/docs/api/java.desktop/javax/imageio/ImageReadParam.html) supports source subsampling. Desktop uses installed ImageIO readers, reads frame zero and reports unsupported formats including HEIC or WebP when no reader exists. [Compose draw cache](https://developer.android.com/develop/ui/compose/graphics/draw/modifiers) retains crop geometry and scrim until input or size changes. [Drag input](https://developer.android.com/develop/ui/compose/touch-input/pointer-input/drag-composables) has equivalent keyboard sliders.

A local Custom token carries p1, SHA-256, average RGB, dim and two percentages, optional pre-blurred JPEG digest and enabled bit. A blur request generates a separate JPEG once, allowing Undo without source access. Each saved variant is content-addressed. The picker never shares original metadata. Unreferenced imports are eligible for deletion at next startup. Day labels use opaque surfaces, with an outline chosen against the average.

## C10 — Folder icons and desktop side rail

**DESIGNED · 2026-12-14** · Android and desktop. Behaviour reference from [customization research](telegram-customization-research.md) — T8 and T17 verified, “horizontal bar” and optional “emoticon”.

Keep five-field folders readable. Append one optional allow-listed icon to custom folders and show it beside the label on both hosts. Settings → Chats → Folders selects the top bar or side rail on desktop. Use the scrollable rail only at expanded width, outside search and archive. Reuse counts, editing, focus and selection across resize.

| What differs | Why | Who decided | Test |
|---|---|---|---|
| Local Flash icons and an adaptive desktop rail | Flash identity and local control | Owner, 2026-12-01 | CUST-10 |

Verify with CUST-10 and FlashChatFolderCodecTest. Check keyboard, TalkBack, RTL, dark mode, 320 dp and 200% text on both hosts. Physical validation and look approval remain open.

D10 palette — Chat, Group, Pin, Archive, Gallery, Camera, Microphone, Video, Call, Device, Clock, Verified, Encryption, Download, Wifi and Headphones. No icon is the default. The desktop rail uses the navigation rail width and the 840 dp expanded breakpoint. Place counts below ellipsised labels. Arrow keys move focus and Enter selects. The same Edit action and selection survive shrinking back to tabs.

## C11 — Suggest this look

**DESIGNED · 2026-12-14** · Android and desktop. Behaviour reference from [customization research](telegram-customization-research.md) — T3 and T5 verified, “Service message offers it”.

Advertise lk1 on both hosts. Require the capability and mayChat before offering or sending a suggestion. Use a bounded versioned payload in the existing outbox with only a suggestion ID, preset and optional RGB values. Reject malformed data. Never send a photo, path or device detail. Retain the newest offer per chat. Apply writes local overrides once and Keep mine dismisses without changing settings.

| What differs | Why | Who decided | Test |
|---|---|---|---|
| Q5 requires direct chat trust and explicit acceptance | Flash identity and local control | Owner, 2026-12-01 | CUST-11 |

Verify with CUST-11 and codec fuzz tests. Check keyboard, TalkBack, RTL, dark mode, 320 dp and 200% text on both hosts. Physical validation and look approval remain open.
