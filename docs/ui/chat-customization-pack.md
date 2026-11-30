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
