# Telegram chat-customization research: what Flash should port next

Status: **RESEARCH** (docs only). Written 2026-12-01 on `feature/telegram-audit-p1w2-p2`. No code was changed, nothing
was built and nothing was device-tested. Every Flash claim below was checked in the source on 2026-12-01 and gives a
`file:line`. Telegram facts were checked on the web the same day and carry a source label.

**Plan:** the ranked items P1-P12 below are planned in `docs/plans/CHAT-CUSTOMIZATION-PORT.md` (phases C1-C12). Behaviour
references and look reviews follow `docs/plans/TELEGRAM-PARITY-STANDARD.md`.

This follows `AGENTS.md` §34. Telegram is the reference here, not a template. Its Android, iOS and desktop apps are
GPL-2.0/GPL-3.0, so **no Telegram code, asset, theme file, pattern image, animated emoji or icon may be copied**. The
open-source links below were read only to confirm how a setting behaves. Flash keeps its own design system (ADR-005,
ADR-355) and its own icons.

Out of scope because they are already planned in `docs/plans/CHAT-BUBBLES-TELEGRAM-UPGRADE.md`: grouped corners (B1),
inline time (B2), large emoji (B3), sender colours (B4), double-tap reaction (B5), links (B6) and reactions inside
the bubble (B7). That plan's §2.3 also lists the edited label, the forwarded header, text entities and link previews
as "future, needs protocol work". In the table these rows say **covered by plan**.

## 1. Source labels

- **verified**: official telegram.org or core.telegram.org pages, or the open-source clients at
  `github.com/DrKLO/Telegram` (Android) and `github.com/telegramdesktop/tdesktop` (desktop).
- **reported**: a credible third-party article or Telegram's public bug tracker.
- **community claim**: a forum post or a third-party client. Not relied on.

All sources were checked on **2026-12-01**.

| Ref | Source | Label |
|---|---|---|
| T1 | https://telegram.org/blog/chat-themes-interactive-emoji-read-receipts (Sep 19, 2021) | verified |
| T2 | https://core.telegram.org/api/themes | verified |
| T3 | https://core.telegram.org/api/wallpapers | verified |
| T4 | https://telegram.org/blog/animated-backgrounds (June 2021) | verified |
| T5 | https://telegram.org/blog/shareable-folders-custom-wallpapers (Apr 21, 2023) | verified |
| T6 | https://telegram.org/blog/reply-revolution (Oct 28, 2023) | verified |
| T7 | https://core.telegram.org/api/colors | verified |
| T8 | https://core.telegram.org/api/folders | verified |
| T9 | https://core.telegram.org/api/reactions | verified |
| T10 | https://telegram.org/blog/reactions-spoilers-translations (Dec 30, 2021) | verified |
| T11 | https://core.telegram.org/api/emoji-status and https://telegram.org/blog/infinite-reactions-statuses (Sep 2022) | verified |
| T12 | https://telegram.org/blog/power-saving (Mar 8, 2023) | verified |
| T13 | `DrKLO/Telegram` `TMessagesProj/src/main/java/org/telegram/messenger/LiteMode.java` (master) | verified |
| T14 | `DrKLO/Telegram` `.../messenger/SharedConfig.java` (master) | verified |
| T15 | `DrKLO/Telegram` `.../ui/ThemeActivity.java` (master) | verified |
| T16 | `DrKLO/Telegram` `.../ui/LauncherIconController.java` (master) | verified |
| T17 | `telegramdesktop/tdesktop` `Telegram/SourceFiles/core/core_settings.h` (dev) | verified |
| T18 | https://core.telegram.org/themes; https://telegram.org/blog/android-themes (Feb 2017) | verified |
| T19 | https://telegram.org/blog/message-effects-and-more (May 31, 2024) | verified |
| T20 | https://telegram.org/blog/new-design-ai-summaries (Jan 3, 2026); https://telegram.org/blog/crafting-android-design-and-more (Feb 9, 2026) | verified |
| R1 | sammobile.com, Apr 25, 2023 (wallpaper sent to the other person) | reported |
| R2 | neowin.net guide to Telegram themes (2021) | reported |
| R3 | techcrunch.com, Mar 9, 2023 (power saving) | reported |
| R4 | bugs.telegram.org threads 1911 (desktop scaling), 12966 (double-tap opt-out), 21211 (auto-night) | reported |
| R5 | omgubuntu.co.uk 2020 (desktop folder sidebar) | reported |
| C1 | Plus Messenger docs on teletype.in (bottom tabs, a third-party fork) | community claim |
| C2 | forum.pine64.org (desktop scale default 90 %) | community claim |

## 2. Telegram behaviour, summarised

- **Chat themes (T1, T2).** In 2021 Telegram added 8 themes for private chats. Each has gradient bubbles, an animated
  background and a pattern, plus day and night versions that follow the app's night-mode setting. Per T1, "Both you and
  your chat partner can choose the theme for both sides". The partner sees it only on a current app version. The API
  calls them emoji themes (`messages.setChatTheme` with `inputChatTheme{emoticon}`) and posts a
  `messageActionSetChatTheme` service message. Since 2025 collectible-gift themes also exist; one is active in one chat
  at a time. Groups and channels can use emoji themes only (T2).
- **Theme editor and cloud themes (T2, T18, R2).** Android and Desktop have an in-app editor that sets any colour key
  and exports `.attheme` / `.tdesktop-theme` files. Cloud themes (`account.createTheme`) are made from a base theme, an
  accent, message colours, an optional animated message gradient and a wallpaper. They are shared by link, and
  `account.updateTheme` pushes edits to everyone who installed them.
- **Accent and name colours (T6, T7).** Premium users pick a message palette (`color`) and a background pattern (a
  recoloured custom emoji). It colours their name in groups, the links they send and the quote bar of replies to them.
  A separate `profile_color` paints the profile page. Without a choice, clients use 7 default colours (red, orange,
  violet, green, cyan, blue, pink), picked once per peer. Channels need boost levels.
- **Wallpapers (T3, T4, T5, R1).**
  - Types: image (JPEG), pattern (PNG/TGV over a fill, `intensity` -100..100), and fill. A fill is a solid colour, a
    2-colour gradient with `rotation` in multiples of 45°, or a 3- or 4-colour freeform gradient that animates on each
    sent message (T4).
  - `blur` downscales to 450×450 and box-blurs at radius 12. `motion` gives tilt parallax.
  - Since April 2023 any 1:1 chat can have its own wallpaper, a photo or a colour combination. Setting one sends the
    partner "a special message" offering to apply it (T5).
  - The API adds `for_both`, which sets it on both sides without confirmation ("if we have Premium"), and `revert`,
    which lets the other person restore their own (T3).
  - T3 has no dark-mode dimming field. On the clients a dimming slider for photos in night mode is a reported
    behaviour, not verified.
- **Message settings (T14, T15).** Text size is a slider from 12 to 30 (default 16, or 18 on tablets). Message corners
  are a slider from 0 to 17 (default 17). T14 also has `useSystemEmoji`. No user-selectable font family was found in
  the Android source.
- **Auto night mode (T15, R4).** The types are `AUTO_NIGHT_TYPE_NONE`, `SCHEDULED` (from/to times, or
  sunset-to-sunrise from location via `SunDate`), `AUTOMATIC` (ambient brightness threshold, label "AutoNightAdaptive")
  and `SYSTEM` (API 29+). Bug reports describe flaky switching back to the light theme (R4).
- **App icons (T16).** The Android icons are DEFAULT, VINTAGE, AQUA, PREMIUM, TURBO and NOX. The last three are flagged
  `premium`, but the controller does not enforce the flag. Switching works through `setComponentEnabledSetting` on
  activity-aliases.
- **Chat list view (T14, T15).** Two-line or three-line rows (`useThreeLinesLayout`) and a configurable chat-list
  swipe action (`swipeGestureRow`).
- **Folder tabs (T8, T17, R5, C1).**
  - Folders sync across a user's devices (`messages.getDialogFilters`). They have an optional `emoticon` icon and a
    `color` (-1..6) for **folder tags** under each chat. Tags need Premium, and turning them on needs Business.
  - Folders can be shared by link (T5).
  - Telegram Desktop has `chatFiltersHorizontal` and `ChatsFiltersTabsMode`, so the folders can be a horizontal bar or
    the left sidebar (T17, R5).
  - No official setting for bottom tabs on mobile was found. Only a fork (C1) has one.
- **Default reaction (T9, T10).** Double-tap sends the default reaction, 👍 at launch. It can be changed in Chat
  Settings → Quick Reaction, and `messages.setDefaultReaction` syncs it across devices. Users have asked for a way to
  turn the double-tap off, and none was found (R4).
- **Emoji status and animated emoji (T11, T19).** Premium users set an emoji (or a collectible) next to their name,
  optionally until a set time. Interactive animated emoji arrived in 2021 (T1). Message effects play in 1:1 chats:
  6 are free and the rest need Premium (T19).
- **Power saving (T12, T13, R3, T20).**
  - `LiteMode` flags cover animated stickers and emoji, chat background animation, spoilers, blur, chat scale,
    particles, the "Thanos" delete effect, liquid glass, call animations, and video/GIF autoplay.
  - The presets are LOW, MEDIUM and HIGH, chosen by device performance class, plus POWER_SAVER = 0.
  - Power saving switches on automatically at a battery threshold: `lite_mode_battery_level`, default 10 %.
  - Each effect also has its own toggle.
  - Since January 2026: "Settings > Power Saving" controls the interface effects, including iOS Liquid Glass (T20).
- **Other Chat Settings rows (T15, T17).**
  - Send by Enter: Android `"send_by_enter"`, desktop `sendSubmitWay`.
  - Chat blur (`chatBlurRow`) and the in-app browser.
  - Desktop: large emoji, replace emoji, corner reaction/reply, loop animated stickers, and a system-dark-mode follow.
  - Desktop "Interface scale" exists according to user reports (R4, C2); the default was not verified.
- **Link previews (T6).** The sender can choose a larger or smaller media size, show the preview above or below the
  text, and pick which link to preview. The previews are generated by the server.

## 3. What Flash has today (verified in code)

- **Theme mode.** System/Light/Dark: `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/settings/FlashSettingsScreen.kt:108`
  and `:240-255`. The desktop reads the OS dark mode with `isSystemInDarkTheme()` (`desktop/.../DesktopMain.kt:328`).
  There is no schedule.
- **`.flashtheme` presets (ADR-374).**
  - Built-ins Pulse/Amber/Teal (`ui/theme/src/commonMain/kotlin/com/transfer/flash/ui/theme/FlashThemePreset.kt:35, :266-276`)
    plus imported themes.
  - The settings fields are at `FlashSettingsScreen.kt:119-134`, and the import hook at `:729` and `:1158`.
  - A preset changes the accent only. There is no in-app colour creator: a theme can only be imported or pasted.
  - The Android store keys are `theme_preset` and `theme_preset_imported`
    (`core/persistence/src/androidMain/.../FlashSettingsDataStore.kt:108, :114`).
- **Palette crossfade.** `FlashTheme(animatePalette)` (`ui/theme/.../FlashTheme.kt:117, :137`). Only the desktop main
  window turns it on (`DesktopMain.kt:368`).
- **Dynamic accent (Material You).** `FlashSettingsScreen.kt:1176`; it pauses while a preset is selected.
- **Per-chat accent (ADR-375).** Five fixed hues plus Default (`ui/chat/.../FlashConversationAccentMath.kt:35, :60-66`).
  It is stored as an `id=#RRGGBB` map capped at 200 entries (`FlashChatAccentCodec.kt:19`; the Android key
  `chat_accents` is at `FlashSettingsDataStore.kt:97`). It tints only the title, group sender names and the incoming
  quote bar. It is local only and never sent to the peer.
- **Wallpaper (ADR-355, ADR-377).**
  - One app-wide value: `core/common/.../model/FlashChatWallpaper.kt:11-35`. The presets are Graphite, Signal, Blueprint,
    Draft, Pulse, Aurora and Ember (the last two are 4-stop gradients), plus a flat Custom colour.
  - Patterns are drawn as geometry, with no bitmaps (`ui/chat/.../FlashChatWallpaper.kt:26, :225-276`), and fall back
    to the flat ground under `ultraLowUi` (`:231`).
  - A custom colour is carried towards the dark surface in dark mode (ADR-355).
  - There is no per-chat wallpaper (no code matches), no photo wallpaper, no blur, no motion, and no user-made gradient.
- **Outgoing bubble wash.** HIGH tier only, ADR-377 (`ui/chat/.../FlashBubbleGradientMath.kt`).
- **Chat appearance sheet.** `ui/chat/.../FlashChatAppearanceSheet.kt:57`, with the "Conversation colour" grid at `:281`.
  It has Undo.
- **Translucent chat bars (ADR-380).** A tint only; the blur is deferred. `FlashSettingsScreen.kt:135-136, :1191`, and
  the gate is in `ui/theme/.../FlashChromeMaterial.kt:80-89`.
- **Message text.** Fixed `FlashTypography.bodyDefault` (`ui/theme/.../FlashTypography.kt:82`). There is no in-app text
  size; the OS `fontScale` is respected (for example `FlashCallControlDock.kt:219`).
- **Bubble corners.** Fixed: `FlashShapes.radius20` / `bubbleGrouped` / `bubbleTailSize = 8.dp`
  (`ui/theme/.../FlashShapes.kt:19, :26, :43`). There is no corner setting, and the scoop tail is part of Flash's
  identity.
- **Desktop UI scale (AD-1).**
  - Persisted between 0.75 and 1.5 (`desktop/.../DesktopSettingsStore.kt:40, :153, :209`) and applied as a density
    multiplier (`DesktopMain.kt:344-346, :563-565`).
  - **No UI can change it.** `DesktopEngine.storeUiScale` (`DesktopEngine.kt:681-682`) has no caller anywhere in the
    repository, so the control that `docs/migration/ADAPTIVE-UI-PLAN.md` §5.1/AD-D1 = B promises does not exist.
- **Reduce motion.**
  - The motion policy is resolved from the tier, a stored override and the OS (`app/.../MainActivity.kt:1116-1121`).
  - **Android already persists an override** (`reduce_motion_override`, `FlashSettingsDataStore.kt:62, :134, :168,
    :320`), but `setReduceMotionOverride` has no caller outside its test, so the user cannot set it. The desktop has no
    such key.
- **Performance tiers.**
  - ULTRA_LOW/LOW/MEDIUM/HIGH with Auto or a user pin (`core/common/.../perf/FlashPerformanceMode.kt:78, :85, :91`;
    `FlashSettingsScreen.kt:189, :2286`). Tiers also control media and codec choices, which Telegram's LiteMode does
    not.
  - There is no battery trigger, by design: "nothing in the app raises or lowers it in reaction to a bad second"
    (same file, header).
- **Launch animation toggle (UI-056).** `FlashSettingsScreen.kt:215, :1205`.
- **Haptics toggle.** `FlashSettingsScreen.kt:137`.
- **Android launcher icons.**
  - Five presets: Default, Midnight, Signal, Amber, Mono (`ui/chat/.../settings/FlashLauncherIcon.kt:24-28, :75`).
  - Switched through `<activity-alias>` (`app/src/main/AndroidManifest.xml:169` onwards) and
    `setComponentEnabledSetting` (`app/.../FlashLauncherIconController.kt:30`).
  - The icon has a monochrome layer for Android 13 themed icons (`app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml:5`).
  - All presets are free. There is no desktop icon choice.
- **Chat folders (ADR-376).**
  - The built-ins are All/Unread/Direct/Groups. Up to 20 custom folders (`ui/chat/.../FlashChatFolder.kt:34-40, :54`),
    each with rename and a show-in-bar switch.
  - The only style is a chip bar at the top (`FlashChatFolderBar.kt:78`). There are no folder icons and no desktop
    sidebar.
- **Chat list rows.** One-line preview (`FlashChatListRow.kt:470, :485, :506`). The only swipe action is a fixed
  Archive/Unarchive (`FlashChatListScreen.kt:528, :624`).
- **Quick reactions.** A fixed 6-emoji bar (`ui/chat/.../FlashMessageContextMenu.kt:238, :257`) and an extended picker
  (`:559`).
  - The reaction wire frame carries any emoji string (`core/messaging/.../protocol/MessageWireFrame.kt:76-82`), so a
    user-chosen quick set needs no protocol change.
  - Double-tap is plan B5, and its emoji is the plan's question Q1.
- **Send key.** A fixed rule (`ui/chat/.../FlashComposer.kt:91-99`): on desktop Enter sends and Shift/Ctrl+Enter makes
  a new line; on Android Enter makes a new line and Ctrl+Enter sends. There is no setting.
- **Name and profile colours.** Avatar colours are a hash of the seed (`ui/theme/.../avatar/FlashAvatar.kt:35`). There
  is no user-chosen colour, profile photo or emoji status (no code matches).
- **Link previews.** None (no code matches); covered by the plan's §2.3.
- **Synchronising across devices.** Flash has no multi-device account. Every appearance setting is stored on one
  device only, in DataStore on Android and in `settings.properties` on the desktop.
- **Hooks for anything "for both sides".**
  - Direct actions travel as `FLASH_DACT` text frames, and an unknown action decodes to null
    (`core/messaging/.../protocol/DirectMessageActionCodec.kt:9-10, :26`).
  - Feature tokens are advertised in HELLO (`desktop/.../DesktopEngine.kt:1420-1425`, `"gs1"`, `"pr1"`, …).
  - Signed group settings already carry a separately signed field, `historyCeilingSig`
    (`core/messaging/.../protocol/GroupSettings.kt:25-37`). That is the precedent for adding a group appearance field
    without changing the existing signature.
  - **Not verified:** whether an older peer would show an unknown `FLASH_DACT` action as raw text. Gate any new frame
    on a feature token so the question never arises.

## 4. Feature comparison table

Columns: **Value** H/M/L. **Effort** S/M/L. **Layer**: UI = UI only; Set = settings persistence; Room = Room schema;
Wire = wire protocol; Hub = Hub server. **X-dev** = whether it must reach the other person.

| Feature | Telegram behaviour (source) | Flash today | Gap | Value | Effort | Layer | X-dev | Recommendation |
|---|---|---|---|---|---|---|---|---|
| Per-chat chat theme (bubbles + wallpaper + day/night) | 8 emoji themes per private chat, applied to both sides, day/night pair (T1, T2) | Per-chat accent tints title/sender/quote bar only (`FlashConversationAccentMath.kt:35`) | No per-chat bundle; bubbles untouched by design | M | M | Set (+Wire for sharing) | Optional | **Adapt**: per-chat *look* = accent + wallpaper preset (items P5/P6). Bubble fills stay Flash-owned (ADR-005). |
| Gift/collectible themes | Gift-backed themes, one chat at a time (T2) | none | — | L | L | Hub/Wire | — | **Skip**: monetisation concept, no server economy. |
| Full theme editor (.attheme) | Edit any colour key; export (T18, R2) | `.flashtheme` = accent only (ADR-374) | Cannot edit surfaces/bubbles | L | L | UI+Set | No | **Skip**: contradicts ADR-005 (Flash owns surfaces for AA contrast). |
| Accent creator inside the app | Accent colour wheel in theme settings (R2) | Import/paste only (`FlashSettingsScreen.kt:729,1158`) | No way to make a theme without a file | M | S | UI (+existing Set) | No | **Port (adapt)**: "New theme from colour" writes a `.flashtheme` through `FlashColors.withAccent`. |
| Cloud themes / share by link | `account.createTheme`, slug links, live updates (T2) | Export file (ADR-374) | No link, no live update | L | M | Hub | No | **Skip** for P2P; optional later: Hub-published org theme (owner decision). |
| User name colour + pattern | Premium; colours name, links, reply quote bar (T6, T7) | Avatar-hash colour (`FlashAvatar.kt:35`) | User cannot choose; sender colours | M | L | Wire (profile/HELLO) | Yes | **Covered by plan** (B4 default sender colours). A user-chosen colour broadcast is **deferred** until B4 ships. |
| Profile colour / background pattern | `profile_color`, recoloured emoji pattern (T7) | none (no profile photo either) | — | L | L | Wire | Yes | **Skip**: no profile page model worth decorating yet. |
| Default 7 peer colours | Red…pink, picked once per peer (T7) | — | — | — | — | — | — | **Covered by plan** (B4). |
| Per-chat wallpaper | Any 1:1 chat, photo or colours (T5) | App-wide only (ADR-355, `FlashChatWallpaper.kt:11`) | No per-chat choice | H | M | Set (map like `chat_accents`) | No (local) | **Port**: reuse the accent-codec pattern; no Room step needed. Amend ADR-355 "Revisit when". |
| Wallpaper "for both" / offer | Service message offers it; Premium `for_both` silent; `revert` (T3, T5, R1) | none | Nothing travels | M | M | Wire (+Set) | **Yes** | **Adapt**: send an *offer* over the chat protocol (feature-token gated); receiver taps Apply / Keep mine. No silent override. |
| Group wallpaper | Channels/supergroups with boosts (T3) | none | — | L | M | Wire (signed GroupSettings field) | Yes | **Later**: admin-signed field like `historyCeilingSig`. |
| Photo wallpaper | JPEG; `blur` 450×450 r12 (T3) | none | No image ground | M | M–L | Set + file storage | No (local first) | **Port (adapt)**: blur and downscale **once at import**, cap resolution, dim in dark, flat ground under `ultraLowUi`. |
| 2-/4-colour gradient, rotation | Fill gradients, 45° steps; freeform 3–4 (T3) | Aurora/Ember fixed 4-stop (ADR-377) | User cannot make one | L | S–M | Set | No | **Adapt** inside the photo/wallpaper editor: custom 2–4 stops via existing stop model. |
| Gradient animates on send | 4-colour freeform animates per message (T4) | Static | — | L | M | UI | No | **Skip** for now: per-send full-screen redraw, conflicts with low-power tiers. |
| Pattern intensity | `intensity` -100..100 (T3) | Fixed patterns (`FlashChatWallpaper.kt:315`) | — | L | S | Set | No | **Skip** (low value); revisit with the editor. |
| Motion / parallax | `motion` tilt parallax (T3) | none | — | L | M | UI (sensors) | No | **Skip**: sensor wakeups + per-frame redraw vs ECO/low-power rules. |
| Dark-mode dimming | Reported client behaviour for photos (unverified) | Custom colour pulled toward dark (ADR-355) | Needed only with photos | M | S | Set | No | **Port with photo wallpaper.** |
| Message text size | Slider 12–30, default 16 (T14, T15) | Fixed `bodyDefault` (`FlashTypography.kt:82`); OS `fontScale` honoured | No chat-only size | H | S–M | UI + Set | No | **Port**: 4–5 step chat-text scale applied to bubble body/quote only. |
| Message corner radius | Slider 0–17 (T14, T15) | Fixed 20 dp + scoop tail (`FlashShapes.kt:19-43`) | — | L | M | UI + Set | No | **Skip/defer**: collides with B1 grouped corners and the scoop identity; revisit after B1. |
| Fonts | No font picker found; `useSystemEmoji` toggle (T14) | Fixed typography | — | L | M | UI | No | **Skip**: identity + licensing. |
| Auto night mode | None / Scheduled (times or sunset) / Adaptive brightness / System (T15) | System/Light/Dark (`FlashSettingsScreen.kt:108`) | No schedule | L | M | Set (+location for sunset) | No | **Skip**: "System" already follows Android 10+/Windows schedules; Telegram's own auto-switch is buggy (R4); sunset needs location permission. |
| App icons | 6 Android icons, 3 marked premium (T16) | 5 free presets + themed monochrome (`FlashLauncherIcon.kt:75`, `ic_launcher.xml:5`) | Desktop has none | L | S | — | No | **Matches/beats** on Android; skip desktop. |
| Chat list view | 2-line / 3-line rows (T14, T15) | 1-line preview (`FlashChatListRow.kt:470-506`) | No density choice | M | S–M | UI + Set | No | **Port (adapt)**: "Compact / Comfortable (2-line preview)". |
| Chat list swipe action | Configurable swipe gesture (T15) | Fixed Archive (`FlashChatListScreen.kt:528`) | — | L | S | UI + Set | No | **Adapt later**: Archive / Pin / Mute / Mark read. |
| Folder tab style | Desktop horizontal bar vs left sidebar (T17, R5); folder `emoticon` icon (T8) | Top chip bar only (`FlashChatFolderBar.kt:78`) | No desktop rail, no icons | M | M | UI + Set (+folder codec field) | No | **Port (adapt)**: wide-window vertical folder rail; optional Flash-icon (not emoji) per folder. |
| Folder tags in list | Coloured tags, Premium/Business (T8) | none | — | L | S–M | UI + Set | No | **Skip** for now (adds row noise; revisit after list density). |
| Shareable folders | Folder links join many chats (T5, T8) | none | — | L | L | Wire/Hub | Yes | **Skip**: server concept; P2P chats cannot be "joined" by link wholesale. |
| Folder sync across devices | Server-synced (T8) | Device-local | — | L | L | Hub | — | **Skip** (no multi-device model). |
| Default (quick) reaction | Double-tap = default, settable, server-synced (T9, T10) | Fixed bar (`FlashMessageContextMenu.kt:238`) | Not settable | M | S | Set | No | **Port**: pick the default + reorder the 6-slot bar; answers plan Q1. Add a double-tap off switch (R4 complaint). |
| Per-chat allowed reactions | Admins choose None/All/Some (T9) | none | — | L | M | Wire (GroupSettings) | Yes | **Skip** (enterprise groups may want it later). |
| Animated / interactive emoji, message effects | Lottie emoji, interactive emoji (T1), effects 6 free (T19) | none | — | L | L | UI + assets | Yes for effects | **Skip**: Telegram assets cannot be used; per-frame cost; large emoji is plan B3. |
| Emoji status | Premium emoji next to name, `until` (T11) | none | — | L | M | Wire (presence) | Yes | **Skip**: no Premium/social layer; a plain "status text" for Hub colleagues would be a separate product question. |
| Power saving: effect toggles | LiteMode flags + presets by device class (T13) | Tiers + Translucent bars + launch animation + haptics; reduce-motion override **stored but unexposed** (`FlashSettingsDataStore.kt:62,320`) | No user animation control | H | S | UI (+desktop Set key) | No | **Port**: expose "Animations: System / Reduced / Full". |
| Power saving: battery threshold | Auto at battery %, default 10 % (T12, T13) | none (tiers deliberately static) | — | M | M | Set + battery receiver | No | **Adapt (owner decision)**: battery saver may force *UI* flags (reduce motion, no wash/glass) only, never the media tier. |
| Chat blur | `chatBlurRow` (T15); iOS Liquid Glass (T20) | Tint-only glass, blur deferred (ADR-380) | Blur missing | L | M | UI | No | **Already adapted**; keep ADR-380 deferral. |
| Send by Enter | Android `send_by_enter`; desktop `sendSubmitWay` (T15, T17) | Fixed rule (`FlashComposer.kt:91-99`) | Not settable | M | S | Set | No | **Port**: both hosts. |
| Desktop interface scale | Interface scale setting (R4, C2) | Persisted + applied, **no UI** (`DesktopEngine.kt:681`, no caller) | Owner-approved AD-D1 = B control missing | H | S | UI (Set exists) | No | **Port first**: cheapest real gap. |
| Large emoji toggle | Desktop `largeEmoji` (T17) | — | — | — | — | — | — | **Covered by plan** (B3); a toggle can ride with it. |
| Link preview options | Size, above/below, which link (T6) | none | No previews at all | — | — | — | — | **Covered by plan** (§2.3, needs fetch/privacy decision). |
| Palette crossfade | (Telegram animates theme switch; not researched) | Desktop only (`DesktopMain.kt:368`) | Android not opted in | L | S | UI | No | **Adapt**: enable on Android HIGH tier after `P1W2-THEME` device check. |

## 5. Port next (ranked)

1. **P1: desktop UI-scale control.** The owner chose AD-D1 = B on 2026-09-15. The value is persisted, clamped and
   applied (`DesktopMain.kt:344-346`), but `storeUiScale` (`DesktopEngine.kt:681`) is never called, so a user cannot
   change it. A desktop-only Settings → Appearance row (75–150 %, Reset to 100 %) closes a promise already in the plan.
   It is UI only, with no new storage, and the screenshot matrix in ADAPTIVE-UI-PLAN §5 already defines the check.
2. **P2: an "Animations" row (System / Reduced / Full).** Android already stores `reduce_motion_override` and the motion
   policy already reads it (`MainActivity.kt:1046, :1116`), but no control writes it. This is Flash's equivalent of
   Telegram's per-effect power-saving toggles, and it fits the low-power rules. The desktop needs the same key in
   `DesktopSettingsStore`. LOW/ULTRA_LOW keep forcing reduced motion, and the row says so, as "Translucent chat bars"
   already does.
3. **P3: message text size.** Telegram's most-used chat setting (12–30) has no Flash equivalent. A few steps (for
   example 90/100/115/130 %) multiply only the bubble body, quote and caption styles inside the conversation, so
   navigation and Settings keep the system `fontScale`. This is UI plus one setting. Land it **after** plan B2 (inline
   time), because that layout measures the last line, and rerun the album and anchor tests.
4. **P4: quick reaction choice.** Let the user set the default (double-tap) reaction and reorder the 6-slot bar. Plan Q1
   already asks which emoji double-tap should use; this makes it a setting. The wire already carries any emoji
   (`MessageWireFrame.kt:76-82`), so it is settings only. Add a "Double-tap to react" off switch, since Telegram users
   still ask for one (R4).
5. **P5: per-chat wallpaper (local).** Telegram's most visible per-chat customization. ADR-355 assumed a Room step, but
   ADR-375 shows a capped, validated `id=value` map in the host store is enough. Reuse `FlashChatAccentCodec`'s pattern
   (`chat_wallpapers`, 200 entries, LRU eviction). The appearance sheet gains "This chat / All chats". The
   `ultraLowUi` fallback and the Scaffold-ground contract stay as they are.
6. **P6: "Suggest this look" to the other person.** This is Flash's version of Telegram's wallpaper offer (T5), without
   the silent Premium `for_both`. A new direct action, or a small text frame, carries a preset key, an optional custom
   colour or stops, and the accent seed. It is gated by a new HELLO feature token so older peers never see it, and it
   queues in the outbox like any message. The receiver sees one service row with **Apply** / **Keep mine**. No image
   travels: a photo wallpaper stays local, or later goes through the normal attachment path. Groups come later, as an
   admin-signed `GroupSettings` field with its own signature, following the precedent of `historyCeilingSig`.
7. **P7: photo wallpaper with dimming.** Telegram users expect to use their own pictures. Do the work once at import:
   downscale to the screen size, an optional blur (Telegram uses 450 px at radius 12), a dark-mode dim, and store the
   result under app storage with the SAF picker. Draw it with `drawWithCache` once per size, so a frame allocates
   nothing. Use the flat ground on `ultraLowUi` and a memory cap on LOW. A custom 2–4-stop gradient can share the same
   editor.
8. **P8: "New theme from a colour".** ADR-374 offers presets, but a user without a `.flashtheme` file cannot make one.
   Add a hue/hex picker that builds a light/dark accent pair, runs it through `FlashColors.withAccent` (which keeps the
   3:1 and 4.5:1 clamps), previews it on the existing mini chat chip and saves it into the theme library (up to 8).
   This needs UI only and keeps Flash's ownership of surfaces.
9. **P9: send-by-Enter setting.** Both Telegram clients have it (T15, T17). Make `FlashComposerMath.shouldSendOnEnterKey`
   take the preference instead of the fixed platform rule. Android hardware-keyboard and Chromebook users and desktop
   users who type multi-line messages benefit. The change is small and fully unit-testable.
10. **P10: desktop folder rail and folder icons.** On wide desktop windows a vertical rail (Telegram Desktop's
    `chatFiltersHorizontal = false` mode) uses the side space that the chip bar wastes. Each folder may pick a **Flash**
    icon from `FlashIcons`, not an emoji. This adds one optional field to `FlashChatFolderCodec`, and older documents
    must still decode.
11. **P11: chat list density.** Offer "Comfortable (2-line preview)" next to today's one-line rows, following
    Telegram's 2-line/3-line choice. It helps on desktop and tablet; keep one line by default on phones and on
    ULTRA_LOW.
12. **P12: battery-saver UI mode (owner decision).** Telegram switches its effects off at 10 % battery (T13). Flash's
    tier deliberately does not react to conditions (`FlashPerformanceMode.kt` header), so the adapted version should
    only force the *UI* flags (reduced motion, no wash, no glass) while the OS battery saver or a threshold is active,
    and never change the media tier.

## 6. Skip list

- **Full theme editor and cloud themes.** They break ADR-005 (Flash owns surfaces and contrast) and need a server.
  Optional alternative: a Hub-published organisation theme, which is an owner decision.
- **Gift themes, emoji status, profile colours and patterns, message effects, paid reactions.** These are Premium or
  monetisation features. Flash has no such layer, and the assets would have to be authored from scratch.
- **Animated and interactive emoji.** Telegram's Lottie assets cannot be used (licence), and they cost frames. Large
  static emoji is plan B3.
- **Parallax/motion wallpaper and a gradient that animates on send.** They mean sensor wakeups and full-screen
  redraws, against the low-power rules.
- **Message corner slider.** Conflicts with plan B1 and the scoop tail. Revisit only after B1 if users ask.
- **Font picker.** Identity and font licensing, for little value.
- **Auto-night schedule, sunset time or brightness.** "System" already follows the OS schedules. The sunset option
  needs a location permission, and Telegram's version is buggy (R4).
- **Folder tags, shareable folders, folder sync.** Tags add noise to the list. Sharing and sync need a server and a
  multi-device account.
- **Per-chat allowed reactions.** No demand yet. If Hub groups need it later, it can be a signed `GroupSettings` field.
- **Desktop app icon choice.** Low value. Android already matches Telegram and has more free choices.
- **Link preview options.** Covered by the plan (§2.3). The fetch and privacy decision comes first.

## 7. Dependencies and owner decisions per item

| Item | Depends on | Owner decision needed |
|---|---|---|
| P1 UI scale | none | Which section the row sits in (Appearance vs Accessibility). |
| P2 Animations | Desktop store key | Whether "Full" may override the OS reduce-motion setting (recommend: no, OS reduce always wins). |
| P3 Text size | Plan B2 landed | Step values; whether it also scales the chat list. |
| P4 Quick reaction | Plan B5 / Q1 | Default emoji; whether double-tap is on by default. |
| P5 Per-chat wallpaper | none (map storage) | Amend ADR-355 (app-wide → app-wide default + per-chat override). |
| P6 Suggest look | P5; new feature token; outbox | New ADR: frame shape, token name, **no silent for-both** (recommended), whether colleagues (ORG tier) may suggest or only paired peers (`PeerTrustPolicy`). |
| P7 Photo wallpaper | P5; SAF picker; storage budget | Max stored resolution; whether it is offered on LOW at all. |
| P8 Theme from colour | ADR-374 library | None beyond the existing ADR (record an amendment). |
| P9 Send by Enter | none | Defaults stay as today. |
| P10 Folder rail and icons | ADR-376 codec version | The rail breakpoint; icon set subset. |
| P11 List density | none | Default per form factor. |
| P12 Battery-saver UI | P2 | **Yes**: this partly reverses the "tiers do not react" rule in `FlashPerformanceMode`. Needs an ADR. |

Every item owes device checks (`docs/testing/TEST-BACKLOG.md` §35) once built. Nothing here is built.

## 8. Facts not verified

- The exact current Telegram wording of chat-theme sharing. T1 says either partner can choose "for both sides", while
  T3 makes `for_both` silent only for Premium users. The UI wording today may differ.
- Dark-mode wallpaper dimming as a user slider. Reported, but there is no field in T3.
- The Telegram Desktop interface-scale default. C2 claims 90 %, and R4 shows the setting exists; neither is
  authoritative.
- A bottom or left folder-tab option on mobile. Not found; only a fork has it (C1).
- Whether the 2026 Android redesign (T20) changed Chat Settings rows. The post does not list them, and
  `ThemeActivity.java` was read from `master`, not from a tagged release.
- Flash: whether an older peer would show an unknown `FLASH_DACT` action as raw text. Gate P6 on a feature token
  regardless.
