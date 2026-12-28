# Settings (UI-049)

**Status:** IMPLEMENTED on Android and desktop, 2026-12-28. Device review pending (`SET-*` in `../testing/TEST-BACKLOG.md`).
**Decision:** ADR-409. The owner approved the drawing on 2026-12-28.
**Every setting, its store and what reads it:** `settings-map.md`. This file describes the page only.

This replaces the one-page layout of 2026-08-25. The old page was about five screens long, opened most sections by default, and gave every row the same weight.

## Structure

A short list opens small pages. In a window of 840 dp or more, the list stays on the left (300 dp) and the page opens beside it.

| Page | Holds | Value on its row |
| --- | --- | --- |
| (list) | Name, search, the nine pages | |
| Chats | Message text size (own page), chat list, folders (desktop), Enter key, quick reactions (own page), double-tap | |
| Notifications | Show notifications (desktop), blocked notice and sound (Android), messages, message text, incoming calls, transfers, pairing requests, company announcements | On, Off or Some off |
| Calls | Voice first, smaller group video | |
| Transfers and storage | Save location, received files (own page, with Clear), automatic downloads, faster group sharing and its two switches, File Explorer menu (Windows) | Size of received files |
| Nearby and connections | Visible to nearby devices, looking for devices, background, screen off (Android), handheld radio | Visible or Hidden |
| Privacy and security | Trusted devices, how chats are protected, hide my IP address in calls, device ID | |
| Company hub | Hub notice, join request, status, trust, department, role, messages through the hub, approvals, linked groups, leave, join, find | State of the hub |
| Appearance | Theme, colours (own page), wallpaper colours (Android), app icon (own page, Android), interface size (desktop), effects, speed and battery | System, Light or Dark |
| Help and about | Problem report (Android), version, protocol, reset | |

## Rules

- **`FlashSettingId` is the one list of settings.** It gives each one its name, its page and its search words. A row, a search result and the coverage test all read it. A new setting starts there.
- **`FlashSettingsOffers` says what this app can offer.** A setting that is not offered is neither drawn nor found by search.
- **Value on the row, explanation only where the effect is not obvious.** Rows in one group share a card with hairlines. A group's footer explains the whole group.
- **A setting with a few named answers opens a small list.** On or off is a switch. The whole row is the control.
- **Rows that cannot apply stay visible, disabled, with the reason.** For example animations under a low performance mode.
- **Plain names.** Ghost is "Visible to nearby devices" (off). Relay-only calls are "Hide my IP address in calls". Swarm is "Faster group sharing". Search still finds the old names.
- **Risky actions sit apart.** Clearing received files is inside its own page. Reset and Leave are red and last on their pages.
- **Saves stay one field at a time.** The page calls one callback per setting; hosts must not write the whole model.

## Navigation

- `FlashSettingsNavigation` is owned by the host, next to the scroll state, so a tab change keeps the open page. Android's back, desktop's Escape and the arrow all call `back()`.
- Tapping the Settings tab again, or the profile, returns to the list.
- An organisation request opens Company hub directly.
- The radio screen still replaces the whole page and closes first.
- A search result opens the page, scrolls to the row and tints it for a moment.
- A page whose settings are no longer offered falls back to the list.

## Notifications

Each switch silences its own kind (`FlashNotificationSetting`). All start on.

| Switch | Off means |
| --- | --- |
| Show notifications (desktop) | No pop-ups at all |
| Messages | No message, file-in-chat or join-request notices |
| Show message text | The sender is named; the text and file names stay in the app |
| Incoming calls | No ringing and no notice while Flash is closed. The call still shows when Flash is open |
| Transfers | No progress, offer or result notices. An older notice for the same file is taken down |
| Pairing requests | No notice. The request still waits in the app |

Never silenced here: the background service notice, an ongoing call, push-to-talk, screen sharing and the radio, because the system or safety needs them. Android stores the switches in the SharedPreferences file `flash_notification_settings`, because a message can arrive in a process that has just started. Desktop stores them in `settings.properties`.

## Visibility and search effort

`discovery_mode` still holds both, so an older version reads a hidden device as hidden. Beside it each host stores the last visible mode, and the switch, the Android tile and the desktop tray box all go back to that one (`DiscoveryVisibility`, `ERROR-1169`). While the device is hidden the search choices are shown but cannot be changed, and it searches as in Normal.

"Search less to save battery" is not the same work on both hosts. Android stops and starts its search. Desktop reads announcements every 10 s, does not scan the network by itself, and keeps fewer, slower connections (`ERROR-1170`).

## Performance: Automatic

Both hosts use `FlashPerformanceClassifier`. Desktop feeds it installed memory and processor threads only (`DesktopPerformance`, `ERROR-1171`).

## Muted chats

Muting is per chat, not on this page. New messages and files in a muted chat do not alert; calls and requests to join a group do (`ERROR-1172`).

## Files

- `FlashSettingsIndex.kt`: pages, settings, offers, search, navigation.
- `FlashSettingsRows.kt`: groups, rows, switches, choices.
- `FlashSettingsScreen.kt`: the model, the pages, dialogs, the two-pane layout.
- Hosts: `MainActivity.kt`, `DesktopShell.kt`, `DesktopSettingsStore.kt`, `FlashNotificationPrefs.kt`.

## Tests

- `FlashSettingsPagesTest` (`:ui:chat`, JVM) draws every page for a phone, a phone in an organisation and a desktop. It fails if a setting is lost, is on the wrong page, cannot be reached, or calls the wrong action.
- `FlashSettingsSearchResetTest`: old and new search words, hidden settings stay unfindable, reset defaults.
- `FlashSettingsRenderTest` (`:desktop`): set `FLASH_SETTINGS_RENDER_DIR` to write a picture of every page.
- `FlashNotificationSwitchesTest` (Android) and `DesktopNotificationManagerTest`: each switch silences only its own kind.
