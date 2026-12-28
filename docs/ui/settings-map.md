# Settings map

This map lists every setting, row, button, dialog and read-only value on the Flash settings page. It follows each one from the control to the code that uses it, on Android and on desktop. It was the checklist for the rebuild from one long page into nine pages.

- Traced in code at commit `afd2387e` (branch `feature/test-infrastructure`), 2026-12-28.
- Nothing here is a device test. "WORKS" means the chain was followed in code to a real effect.
- Line numbers are correct for that commit only.
- `settings-page.md` describes the new layout.

## After the rebuild (2026-12-28, ADR-409)

The tables below describe the old page and are kept as the record of what had to survive. The rebuild is finished: all 67 settings and all 15 dialogs are in the new pages. The checklist at the end says where each one is now.

| Verdict | Android | Desktop |
| --- | --- | --- |
| WORKS | 64 | 58 |
| PARTIAL | 0 | 2 |
| NOT CONNECTED | 0 | 0 |
| NOT SHOWN | 3 | 7 |

- **Fixed:** S-13, S-32, S-40 (Android), S-46, S-47, S-64, S-66 (`ERROR-1165` to `ERROR-1168`). Desktop no longer shows S-13, which could never do anything there.
- **Fixed the same day, after this map:** S-40 and S-42 on desktop (`ERROR-1170`, `ERROR-1171`), the tile and tray box that lost the search choice (`ERROR-1169`), and muting a chat, which silenced nothing (`ERROR-1172`). The tables and sections B and C below still describe the code as it was mapped.
- **New:** the notification switches (messages, message text, calls, transfers, pairing, and all pop-ups on desktop).

**How it was checked.** `FlashSettingsPagesTest` draws every page and fails if a setting is missing, unreachable or calls the wrong action. Dialogs, hosts and stores were followed in code. Nothing here was run on a device yet: see `SET-01` to `SET-05` in `../testing/TEST-BACKLOG.md`.

## How to read the tables

**Verdicts**

| Verdict | Meaning |
| --- | --- |
| WORKS | The chain was followed to code that changes behaviour, or a read-only value shows the right thing. |
| PARTIAL | It has an effect, but not in every case the row promises. The reason is given. |
| NOT CONNECTED | The value is stored and shown, but nothing reads it to change behaviour. |
| NOT SHOWN | That host does not show the row. |

**Columns.** "Callback / field" is the parameter of `FlashSettingsScreen` and the field of `FlashSettingsModel`. "Reset" says if "Reset to defaults" covers it. "Search" lists the words that find the row. A search for a section's title or subtitle shows every available row of that section (`FlashSettingsScreen.kt:792-793`).

**Stores**

| Short name | What it is |
| --- | --- |
| DataStore | Android Preferences DataStore, file `flash_settings.preferences_pb` in the app's private files. Class `FlashSettingsDataStore`, built at `AppEngine.kt:186-191`. |
| Android prefs | Android SharedPreferences. The file name is given in each row. |
| properties | Desktop `~/.flash/settings.properties`. Class `DesktopSettingsStore`, keys at 356-410. Changed through `DesktopEngine.updateSettings` (345-356), which updates memory at once and writes the file on a background thread. |

**How a value travels on Android.** The page calls back into `MainActivity`. Most rows go through `onSettingsChange` (3511) to `persistSettingsChange` (4740-4822), which writes only the changed field. `AppEngine.start()` (241-338) copies engine settings from DataStore into `DiscoveryEngineHolder`. The calling, network and messaging modules read them through lambdas.

**How a value travels on desktop.** `DesktopSettingsDestination` in `DesktopShell.kt` (4841-5370) builds the model (4975-5039) and calls the page (5096-5369).

**File key**

| Name used here | Path |
| --- | --- |
| Settings page files (`FlashSettingsScreen.kt`, `FlashCustomizationSettings.kt`, `FlashColourEditor.kt`, `FlashQuickReactionEditor.kt`, `FlashMessageTextPreview.kt`, `FlashStorageMath.kt`, `FlashHubStatusMath.kt`, `FlashHubCard.kt`, `FlashEnrollDialog.kt`, `FlashApprovalsDialog.kt`, `FlashDisplayNameDialog.kt`, `FlashLauncherIcon.kt`) | `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/settings/` |
| Chat UI files (`FlashConversationScreen.kt`, `FlashComposer.kt`, `FlashMessageList.kt`, `FlashMessageBubble.kt`, `FlashMessageAlbum.kt`, `FlashMessageContextMenu.kt`, `FlashChatTextScale.kt`, `FlashChatDensity.kt`, `FlashChatFolder.kt`, `FlashChromeGlass.kt`, `FlashChatListRow.kt`, `FlashGroupSettingsSheet.kt`, `FlashEncryptionIndicators.kt`) | `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/` |
| `FlashOrgOnboardingController.kt`, `FlashOrgPendingCard.kt`, `FlashMasterOverrideDialog.kt` | `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/orgs/` |
| `FlashRadioGatewayScreen.kt` | `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/radio/` |
| Theme files (`FlashTheme.kt`, `FlashEffectsPolicy.kt`, `FlashChromeMaterial.kt`, `FlashFeedback.kt`, `FlashLaunchSplash.kt`, `FlashSounds.kt`) | `ui/theme/src/commonMain/kotlin/com/transfer/flash/ui/theme/` |
| `FlashTheme.android.kt`, `FlashSounds.android.kt` | `ui/theme/src/androidMain/kotlin/com/transfer/flash/ui/theme/` |
| `FlashTheme.jvm.kt` | `ui/theme/src/jvmMain/kotlin/com/transfer/flash/ui/theme/` |
| `MainActivity.kt`, `AndroidPowerEffects.kt`, `FlashLauncherIconController.kt`, `HubUiPrefs.kt` | `app/src/main/java/com/transfer/flash/` |
| `AppEngine.kt` | `app/src/main/java/com/transfer/flash/di/` |
| `DiscoveryEngineHolder.kt` (called **holder** below), `FlashBackgroundService.kt` | `app/src/main/java/com/transfer/flash/debug/` |
| `FlashNotificationManager.kt` | `app/src/main/java/com/transfer/flash/notifications/` |
| `FlashCallService.kt`, `FlashCallRinger.kt`, `FlashScreenCaptureService.kt` | `app/src/main/java/com/transfer/flash/calling/` |
| `FlashTileService.kt` | `app/src/main/java/com/transfer/flash/quicksettings/` |
| `AndroidRadioGatewayController.kt` | `app/src/main/java/com/transfer/flash/radio/` |
| `RadioLinkService.kt` | `app/src/main/java/com/transfer/flash/service/` |
| `PttSessionService.kt` | `app/src/main/java/com/transfer/flash/ptt/` |
| `FlashSettingsDataStore.kt`, `DiscoveryModeSetting.kt` | `core/persistence/src/androidMain/kotlin/com/transfer/flash/core/persistence/settings/` |
| `DesktopShell.kt`, `DesktopMain.kt`, `DesktopEngine.kt`, `DesktopSettingsStore.kt`, `DesktopHelpers.kt`, `DesktopNotificationManager.kt`, `DesktopPowerEffects.kt`, `DesktopDiscoveryActivity.kt`, `DesktopAutoStartManager.kt`, `WindowsContextMenuManager.kt` | `desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/` |
| `DesktopRadioGatewayController.kt` | `desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/radio/` |
| `FlashDiscoveryMode.kt`, `DiscoveryModePolicy.kt`, `CompositeDiscovery.kt` | `core/discovery/src/commonMain/kotlin/com/transfer/flash/core/discovery/core/` |
| `MulticastTransport.kt` | `core/discovery/src/commonMain/kotlin/com/transfer/flash/core/discovery/multicast/` |
| `NsdTransport.kt` | `core/discovery/src/androidMain/kotlin/com/transfer/flash/core/discovery/nsd/` |
| `JmdnsTransport.kt` | `core/discovery/src/jvmMain/kotlin/com/transfer/flash/core/discovery/jmdns/` |
| `ConnectionModePolicy.kt` | `core/network/src/commonMain/kotlin/com/transfer/flash/core/network/mode/` |
| `PresenceState.kt` | `core/network/src/commonMain/kotlin/com/transfer/flash/core/network/presence/` |
| Calling files (`FlashCallSession.kt`, `FlashGroupCallSession.kt`, `GroupVideoRouter.kt`, `CallCoordinator.kt`, `PeerCallIceResolver.kt`, `HubOffLanCalling.kt`) | `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/` |
| `FlashPerformanceMode.kt`, `FlashMotionPolicy.kt` | `core/common/src/commonMain/kotlin/com/transfer/flash/core/common/perf/` |
| `FlashProtocol.kt` | `core/common/src/commonMain/kotlin/com/transfer/flash/core/common/protocol/` |
| `RealFlashChatRepository.kt` | `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/` |
| `HubChatBridge.kt`, `HubNotice.kt` | `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/hub/` |
| `RosterGroupGate.kt` | `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/group/` |
| `EnterpriseHub.kt` | `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/` |

## Verdict summary

There are 67 settings, rows, buttons and values (S-01 to S-67). There are 15 dialogs, sheets and in-place screens (DLG-01 to DLG-15).

| Verdict | Android | Desktop |
| --- | --- | --- |
| WORKS | 59 | 54 |
| PARTIAL | 3 | 4 |
| NOT CONNECTED | 2 | 3 |
| NOT SHOWN | 3 | 6 |
| Total | 67 | 67 |

Two WORKS entries hold only on part of a host: S-33 on Windows only (NOT SHOWN on Linux and macOS), and S-63 in Android debug builds only (NOT SHOWN in release builds).

Rows that do not fully work:

| Id | Setting | Android | Desktop | Why |
| --- | --- | --- | --- | --- |
| S-13 | Dynamic accent | PARTIAL | NOT CONNECTED | Android: with a theme preset selected the switch still reads ON but is ignored. Below Android 12 it does nothing. Desktop: there is no wallpaper palette, so it never does anything. |
| S-32 | Background switch | WORKS | PARTIAL | Desktop "Close to tray" does nothing where the system has no tray, and the row does not say so. |
| S-40 | Discovery mode | PARTIAL | PARTIAL | Android: Ghost becomes visible when the screen turns off and during any call. Desktop: Eco does not slow down scanning. |
| S-42 | Performance mode | WORKS | PARTIAL | Desktop: "Ultra Low" is lost at restart. "Auto" never looks at the hardware. |
| S-46 | Help share group files | NOT CONNECTED | NOT CONNECTED | Stored and shown only. |
| S-47 | Keep finished files available for others | NOT CONNECTED | NOT CONNECTED | Stored and shown only. |
| S-64 | Reset to defaults | WORKS | PARTIAL | Desktop: Reset turns "Close to tray" off, but its real default is on. |
| S-66 | Protocol | PARTIAL | WORKS | Android shows a fixed text with version 1. The real protocol version is 2. |

## 0. Page header and identity

| Id | Control | Shown when / disabled when | Callback / field | Android wiring and store | Desktop wiring and store | Consumer | Takes effect | Reset / search | Android | Desktop |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| S-01 | **Search settings.** Text field with a clear button. Default empty. `FlashSettingsScreen.kt:1336`, field at 3186. Shows "No settings match ..." at 1930-1938. | Always. | None. Internal state. | None. Not stored. | None. Not stored. | `rowVisible` 792-793 and `sectionVisible` 675-789 in the same file. While searching, all sections open and "Reset to defaults" hides. | At once. | Not covered. Not searchable. | WORKS | WORKS |
| S-02 | **Display name.** Tappable row that opens the name editor. Default "Flash device". 1339-1349, row at 2104. | Always. Not tappable, with a lock icon, when `deviceNameSyncStatus` is `ADMIN_LOCKED`. | `onEditDisplayName` / `displayName` | 3679 opens the dialog (host at 5281-5314). Saves to DataStore `display_name`, to the identity store, and to the engine. | `DesktopShell.kt:5098` opens the dialog (1596-1609). `engine.renameLocalDevice` saves to the identity store. | Android: holder `updateFriendlyName` 938-983. Desktop: `DesktopEngine.renameLocalDevice` 1097-1156. Both update discovery, pairing, chat and the hub (`EnterpriseHub.onLocalNameChanged` 845-874). | At once for new announcements. Desktop peers that are already connected see it after they reconnect. | Not covered. Search: Display name, Name, the name itself, the subtitle, the status text (294-303). | WORKS | WORKS |
| S-03 | **Name sync status.** Read-only line under the name. Values: idle (no line), queued, locked by an administrator. 2104 onward, enum at 123. | Only when queued or locked. | none / `deviceNameSyncStatus` | Model line 3452, from the hub's name state. | Model line 4977. | It blocks editing in both hosts and in `persistSettingsChange` (4781-4783). | At once. | Not covered. Searchable by its text. | WORKS | WORKS |

## 1. Appearance & Feedback

Section subtitle: "Theme, accent, and launch animation". Open by default. Rows at `FlashSettingsScreen.kt:1352-1467`.

| Id | Control | Shown when / disabled when | Callback / field | Android wiring and store | Desktop wiring and store | Consumer | Takes effect | Reset / search | Android | Desktop |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| S-04 | **Theme.** Segmented: System, Light, Dark. Default System. 1361-1366. | Always. | `onThemeModeSelected` / `themeMode` | 3558. DataStore `theme_mode`. | 5105. properties `theme_mode`. | Android: `MainActivity.kt:1139-1142`. Desktop: `DesktopMain.kt:353-418`. | At once. | Covered. Search: Theme, System, Light, Dark, Appearance. | WORKS | WORKS |
| S-05 | **Theme presets.** Chips with small previews, "Default" first. Default: none selected. 1367-1384, card at 2273. | `onSelectThemePreset` is not null. Both hosts pass it. | `onSelectThemePreset` / `selectedThemePreset`, `themePresets`, `themePresetCatalog` | 3611. DataStore `theme_preset`. Imported themes in `theme_preset_imported`. | 5117. properties `theme_preset` and `theme_preset_imported`. | Android: `MainActivity.kt:1146-1150`. Desktop: `DesktopMain.kt:353-418`. | At once. | Selection covered (back to Default). The imported library stays. Search: Theme presets, Theme preset, .flashtheme, Import theme, Export theme, New theme from a colour, hex, hue, swatches. | WORKS | WORKS |
| S-06 | **Import theme.** Button in the preset card. Opens DLG-04 (paste text or pick a file). 1377-1381, dialog at 2459. | `onImportThemePreset` is not null. The "pick file" button needs `onPickThemeFile`. | `onImportThemePreset`, `onPickThemeFile` | 3617 and 3628. System file picker 3540-3555. | 5123 and 5164-5205. File chooser with a size limit. | `FlashThemeLibrary.import`, saved and selected (`MainActivity.kt:3522-3538`; same on desktop). | At once. | Not covered. Search as S-05. | WORKS | WORKS |
| S-07 | **Export theme.** Button in the preset card. 1382. | `onExportThemePreset` is not null. With no preset selected it shows "Choose a preset to export first". | `onExportThemePreset` | 3631-3671. Share sheet with a temporary file. | 5206-5239. Save dialog. | Writes a `.flashtheme` file. | At once. | Not covered. Search as S-05. | WORKS | WORKS |
| S-08 | **Delete theme.** Button in the preset card. 1373-1376. | `onDeleteThemePreset` is not null, and the selected preset is in `deletableThemePresets` (imported or made here). | `onDeleteThemePreset` / `deletableThemePresets` | 3619-3627. | 5125-5138. | Removes it from the library. If it was in use, the theme returns to Default. | At once. No question is asked first. | Not covered. Search as S-05. | WORKS | WORKS |
| S-09 | **New theme from a colour.** Editor with name, swatches, hue slider 0-360, hex field, light and dark preview, Cancel and Save. 1385-1387, `FlashColourEditor.kt`. | `onCreateThemePreset` is not null. It is inside the preset card, so it also needs `onSelectThemePreset`. | `onCreateThemePreset` | 3618, then `saveThemeDocument(it, true)`. | 5124. | `FlashColourTheme.insert`, saved and selected. | At once. | Not covered. Search as S-05. | WORKS | WORKS |
| S-10 | **Contrast notice.** Read-only line in the preset card. 1383. | `themePresetNotice` is not null (the theme's accent was adjusted to stay readable). | `themePresetNotice` | 3445 and 3672. | 5240. | `FlashThemeLibrary.clampNotice`. | At once. | Not covered. | WORKS | WORKS |
| S-11 | **App icon.** Picker: default, midnight, signal, amber, mono. 1390-1396, picker at 2548. | `appIcons` is not empty and `onSelectAppIcon` is not null. | `onSelectAppIcon` / parameters `appIcons`, `selectedAppIconId` | 3748-3750 and 1119-1137. No stored key. Android's enabled launcher alias is the store. | Not passed. | `FlashLauncherIconController.selectIcon` through `FlashNotificationManager.changeLauncherIcon`. | At once, with a toast. | Covered where shown. Search: App icon, Launcher icon, Home screen icon, the icon names. | WORKS | NOT SHOWN |
| S-12 | **Interface size.** Steps 75, 85, 100, 115, 125, 150 %, and "Reset to 100 %" when not 100. Default 100 %. 1397-1402. | `onUiScaleSelected` is not null. | `onUiScaleSelected` / `uiScale` | Not passed. | 5143. properties `ui_scale`. Also Ctrl+Plus, Ctrl+Minus, Ctrl+0 (`DesktopShell.kt:1574-1582`). | `DesktopMain.kt:387-392` (density) and 304-319 (smallest window size). | At once. | Covered. Search: Interface size, Interface, Size, Scale, Zoom. | NOT SHOWN | WORKS |
| S-13 | **Dynamic accent.** Switch. Default off. 1403-1411. | Always. Disabled and shown off when `dynamicAccentBlockedBy` is not null. | `onDynamicAccentChanged` / `dynamicAccent`, `dynamicAccentBlockedBy` | 3561. DataStore `dynamic_accent`. `dynamicAccentBlockedBy` is **not passed** (model at 3447-3510). | 5114 and 4989. properties `dynamic_accent`. | Android: `MainActivity.kt:1162` and 1167, only when no preset is selected. `FlashTheme.android.kt:16` needs Android 12 or later. Desktop: `FlashTheme.jvm.kt:12` always returns null. | At once on Android. Never on desktop. | Covered. Search: Dynamic accent, wallpaper wording. | PARTIAL | NOT CONNECTED |
| S-14 | **Animations.** System, Reduced, Full. Default System. 1412-1427. | `onMotionPreferenceSelected` is not null. Disabled when the performance tier is Low or Ultra Low. | `onMotionPreferenceSelected` / `motionPreference`, `systemReduceMotion` | 3579. DataStore `reduce_motion_override` (system, on, off). | 5161. properties `reduce_motion_override`. | `FlashMotionPolicy.kt:35-39`. Android: `MainActivity.kt:1156-1171`. Desktop: `DesktopMain.kt:747-753`. | At once. | Covered. Search: Animations, Motion, Reduce motion, Reduced, Full. | WORKS | WORKS |
| S-15 | **Translucent chat bars.** Switch. Default on. 1428-1452. | `onChromeGlassChanged` is not null. Disabled and shown off in low performance tiers, with reduced motion, or when system transparency is off. | `onChromeGlassChanged` / `chromeGlass` | 3570. DataStore `chrome_glass`. | 5139. properties `chrome_glass`. | `FlashChromeMaterial.kt:106-158`, `FlashChromeGlass.kt:45`, `FlashConversationScreen.kt:886-895`. | At once. | Covered. Search: Translucent chat bars, Glass, Header, Composer, Transparency. | WORKS | WORKS |
| S-16 | **Haptics.** Switch. Default on. 1453-1458. | `showHapticsToggle` is true and `onHapticsChanged` is not null. | `onHapticsChanged`, `showHapticsToggle` / `hapticsEnabled` | 3564. DataStore `haptics_enabled`. | 5101-5102 pass null and false. | `MainActivity.kt:1168`, then `FlashFeedback.kt` 65, 79, 87. | At once. | Covered where shown. Search: Haptics, Vibration. | WORKS | NOT SHOWN |
| S-17 | **Launch animation.** Switch. Default on. 1459-1464. | Always. | `onLaunchAnimationChanged` / `launchAnimation` | 3567. DataStore `launch_animation`. | 5280. properties `launch_animation`. | Android: `MainActivity.kt:443-456`. Desktop: `DesktopMain.kt:139-152`. | Next start of Flash. | Covered. Search: Launch animation, Splash. | WORKS | WORKS |

## 2. Chats

Section subtitle: "Message preferences". Open by default. Rows at `FlashSettingsScreen.kt:1469-1543`. The section hides if no row is available.

| Id | Control | Shown when / disabled when | Callback / field | Android wiring and store | Desktop wiring and store | Consumer | Takes effect | Reset / search | Android | Desktop |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| S-18 | **Folders.** Top bar or side rail. Default bar. 1478. | `onFolderLayoutChanged` is not null. | `onFolderLayoutChanged` / `folderLayout` | Not passed. | 5144. properties `folder_layout`. | `DesktopShell.kt:2902-2905` and 2964. `FlashChatFolder.kt:33`: the rail needs a wide window. | At once. | Covered. Search: Folders, top bar, side rail. | NOT SHOWN | WORKS |
| S-19 | **Chat list.** Compact or Comfortable. Default: follows the device (empty value). 1490. | `onChatDensityChanged` is not null. | `onChatDensityChanged` / `chatListDensity`, `defaultChatDensity` | 3574. DataStore `chat_list_density`. | 5146. properties `chat_list_density`. | `FlashChatDensity.resolve`. Android: `MainActivity.kt:3878`. Desktop: `DesktopShell.kt:2907`. | At once. | Covered. Only Reset returns to "follow the device". Search: Chat list, density, compact, comfortable, two-line preview. | WORKS | WORKS |
| S-20 | **Enter key.** Platform default, Enter sends, Enter adds a line. Default: platform. 1502. | `onSendByEnterChanged` is not null. | `onSendByEnterChanged` / `sendByEnter` | 3575. DataStore `send_by_enter` (platform, enter, ctrl_enter). | 5149. properties `send_by_enter`. | `FlashComposer.kt:97-111` and 174. Android host 1323-1324. Desktop host 3281. | At once. | Covered. Search: Enter key, keyboard, Ctrl+Enter, send, new line, platform default. | WORKS | WORKS |
| S-21 | **Quick reactions.** Six slots. Tap to change, drag or use arrows to reorder. Own "Reset" button. 1514, `FlashQuickReactionEditor.kt`. | `onQuickReactionsChanged` is not null. | `onQuickReactionsChanged` / `quickReactions` | 3576. DataStore `quick_reactions`. | 5152. properties `quick_reactions`. | `FlashMessageContextMenu.kt` 178, 193, 309. Android host 1329-1330. Desktop host 3284. | At once. | Covered. Search: Quick reactions, emoji, reorder. | WORKS | WORKS |
| S-22 | **Double-tap to react** (the title ends with a thumbs-up emoji). Switch. Default on. 1519. | `onDoubleTapReactChanged` is not null. | `onDoubleTapReactChanged` / `doubleTapReact` | 3577. DataStore `double_tap_react`. | 5155. properties `double_tap_react`. | `FlashConversationScreen.kt` 385-391 and 1218, `FlashMessageList.kt:457`. Android host 1328. Desktop host 3287. | At once. | Covered. Search: the title, double tap, thumbs up. | WORKS | WORKS |
| S-23 | **Message text size.** 85, 100, 115, 130, 150 %. Default 100 %. 1527. | `onChatTextScaleChanged` is not null. | `onChatTextScaleChanged` / `chatTextScale` | 3578. DataStore `chat_text_scale`. | 5158. properties `chat_text_scale`. | `FlashChatTextScale.kt` (total size is capped together with the system font size). Android host 1326-1327. Desktop host 3290. | At once. | Covered. Search: Message text size, font, bubbles, zoom text. | WORKS | WORKS |
| S-24 | **Message text preview.** Read-only sample under S-23. 1539, `FlashMessageTextPreview.kt`. | Same as S-23. | none / `chatTextScale` | Model line 3487. | Model line 4993. | Draws the sample at the chosen size. | At once. | Not needed. | WORKS | WORKS |

## 3. Storage & Downloads

Section subtitle: "Received files and auto-download rules". Open by default. Rows at `FlashSettingsScreen.kt:1546-1594`.

| Id | Control | Shown when / disabled when | Callback / field | Android wiring and store | Desktop wiring and store | Consumer | Takes effect | Reset / search | Android | Desktop |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| S-25 | **Save location.** Value row. 1556. | `showSaveLocation` is true (default). Tappable only when `onPickSaveLocation` is not null. | `onPickSaveLocation`, `showSaveLocation` / `saveLocationLabel` | 3683 passes null (ADR-356). Fixed label "App storage / FlashReceived" at 3474. Read-only. The label matches the real folder (holder 201 and 624). | 5283-5300, folder chooser. properties `save_location`. | Desktop: `DesktopEngine.updateSettings` 352-355 changes the receive folder. | Desktop: next received file. | Not covered. Search: Save location, Choose where received files go, Folder, the path. | WORKS (read-only) | WORKS |
| S-26 | **Received files, with Refresh.** Size and a button. Loads when the card appears. 1563, card at 3061. | Always. "Refresh" is disabled while loading or clearing. | `onRefreshStorageUsage` / `receivedFilesBytes`, `storageUsageLoading`, `storageUsageError` | 3688, scan at 740-756. | 5301, scan at `DesktopHelpers.kt:384-387`. The loading and error fields are not passed, so desktop shows no progress and shows a failed scan as empty. | Text from `FlashStorageMath.usageSummary`. | At once. | Not covered. Search: Received files, Clear received files, Storage usage, Refresh, Delete files, Cache. | WORKS | WORKS |
| S-27 | **Clear received files.** Button that opens DLG-02. Dialog at 3151. | Enabled only for a finished scan with more than 0 bytes and no clear running (`FlashStorageMath.canClearReceivedFiles`, 46-52). | `onClearReceivedFiles` / `clearingReceivedFiles` | 3689, code at 819-874. Deletes only inside Flash's own folder. | 5308-5319, `DesktopHelpers.kt:346-369`. Deletes only files Flash recorded. Reports files that are open in another app. | The files are deleted. | At once. | Not covered. Search as S-26. | WORKS | WORKS |
| S-28 | **Auto-download voice.** Switch. Default on. 1568. | Always. | `onAutoDownloadVoiceChanged` / `autoDownloadVoice` | 3588. DataStore `auto_download_voice`, copied at `AppEngine.kt:290-292`. | 5241. properties `auto_download_voice`. | Android: holder 2581-2596 (nearby) and 2800-2808 (hub). Desktop: `DesktopEngine.kt` 2965-2979 (nearby) and 2296-2308 (hub). | Next incoming file. | Covered. Search: title and subtitle. | WORKS | WORKS |
| S-29 | **Auto-download images.** Switch. Default on. 1574. | Always. | `onAutoDownloadImageChanged` / `autoDownloadImage` | 3591. DataStore `auto_download_image`. | 5244. properties `auto_download_image`. | As S-28. | Next incoming file. | Covered. Search: title and subtitle. | WORKS | WORKS |
| S-30 | **Auto-download videos.** Switch. Default off. 1580. | Always. | `onAutoDownloadVideoChanged` / `autoDownloadVideo` | 3594. DataStore `auto_download_video`. | 5247. properties `auto_download_video`. | As S-28. | Next incoming file. | Covered. Search: title and subtitle. | WORKS | WORKS |
| S-31 | **Auto-download files.** Switch. Default off. 1586. Covers every other file type. | Always. | `onAutoDownloadFileChanged` / `autoDownloadFile` | 3597. DataStore `auto_download_file`. | 5250. properties `auto_download_file`. | As S-28. | Next incoming file. | Covered. Search: title and subtitle. | WORKS | WORKS |

Note on S-28 to S-31: desktop also requires a paired device before it accepts a nearby file by itself (`DesktopEngine.kt:2965-2979`). The Android rule for nearby files (holder 2581-2596) is written differently. Compare the two hosts before changing these rows.

## 4. Network & Background

Section subtitle: "Background behaviour and system controls". Open by default. Rows at `FlashSettingsScreen.kt:1597-1631`.

| Id | Control | Shown when / disabled when | Callback / field | Android wiring and store | Desktop wiring and store | Consumer | Takes effect | Reset / search | Android | Desktop |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| S-32 | **Background switch.** The host gives the title. Android: "Keep listening in the background", default off. Desktop: "Close to tray", default on. 1610. | Always. | `onBackgroundTransfersChanged`, `backgroundListenTitle`, `backgroundListenSubtitle` / `backgroundTransfers` | 3582-3587. DataStore `background_transfers`, plus a copy in Android prefs `flash_flags`, key `keep_listening_in_background`. Turning it on also asks for the battery exemption (S-34). | 5266-5270. properties `close_to_tray`. | Android: `FlashBackgroundService.kt:305-335` keeps the service running when idle. Desktop: `DesktopMain.kt:291` hides the window instead of quitting, only if `SystemTray.isSupported()`. | At once. | Covered, but wrong on desktop (see S-64). Search: the host's title and subtitle, Background transfers. | WORKS | PARTIAL |
| S-33 | **File Explorer context menu.** Switch. Default on. 1616. | `model.showWindowsContextMenu`. Desktop passes `WindowsContextMenuManager.isSupported`, so Windows only. | `onWindowsContextMenuChanged` / `windowsContextMenu`, `showWindowsContextMenu` | Not passed. | 5111 and 5003-5004. properties `windows_context_menu`. | `DesktopSettingsStore.kt:323-331` and `DesktopMain.kt:247-252` write or remove the per-user registry entry. | At once. | Covered where shown. Search: File Explorer context menu and the subtitle. | NOT SHOWN | WORKS (Windows only) |
| S-34 | **Unrestricted battery.** Value row: Allowed or Restricted. 1622. | `showBatteryOptimization` is true and `onOpenBatterySettings` is not null. | `onOpenBatterySettings`, `showBatteryOptimization` / `ignoringBatteryOptimizations` | 3687, code at 885-907. Android's own battery setting is the store. State is read at 914-920. | 5103-5104 pass null and false. | Opens the system request, or the phone maker's page. | When the user agrees in the system dialog. | Not covered. Search: Unrestricted battery, Battery optimization, the subtitle. | WORKS | NOT SHOWN |

## 5. Calling & Video

Section subtitle: "Bandwidth prioritization, group video resolution, and call privacy". Open by default. Rows at `FlashSettingsScreen.kt:1634-1669`.

| Id | Control | Shown when / disabled when | Callback / field | Android wiring and store | Desktop wiring and store | Consumer | Takes effect | Reset / search | Android | Desktop |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| S-35 | **Prioritise voice quality.** Switch. Default on. 1643. | Always. | `onPrioritiseVoiceQualityChanged` / `prioritiseVoiceQuality` | 3600. DataStore `prioritise_voice_quality`, copied at `AppEngine.kt:304-308`. | 5253. properties `prioritise_voice_quality`. | `FlashCallSession.kt` 941, 1648-1652, 1696-1704. Holder 2347. `DesktopEngine.kt:2379`. | During a call. | Covered. Search: the title in both spellings, Video quality drops first. | WORKS | WORKS |
| S-36 | **Send smaller video in groups.** Switch. Default off. 1649. | Always. | `onSmallerVideoForManyChanged` / `smallerVideoForMany` | 3603. DataStore `smaller_video_for_many`, copied at `AppEngine.kt:309-313`. The call screen can also turn it on, on both hosts (`MainActivity.kt:5783`, `DesktopShell.kt:4408-4410`). | 5256. properties `smaller_video_for_many`.  | `GroupVideoRouter.kt:246`, `FlashGroupCallSession.kt` 1935-1945 and 3342-3357. Holder 2348. `DesktopEngine.kt:2380`. | During a call. | Covered. Search: the title, 360p, 540p, Group call. | WORKS | WORKS |
| S-37 | **Calls only through a relay.** Switch. Default off. 1655. The subtitle depends on the state (398-407). | `onCallsRelayOnlyChanged` is not null. Enabled only when `relayAvailable` or already on. | `onCallsRelayOnlyChanged` / `callsRelayOnly`, `relayAvailable` | 3606. DataStore `calls_relay_only`, plus a copy in Android prefs `flash_flags`, key `calls_relay_only`. Saved as on only when a relay exists (4769-4777). | 5259. properties `calls_relay_only`. | `PeerCallIceResolver.kt:30-76`, `HubOffLanCalling.kt:223-260`, `CallCoordinator.kt` 410, 454-479, 539. Holder 537-552 and 2126-2145. `DesktopEngine.kt` 2229-2240 and 2391. With no relay the call is refused. It never goes direct. | Next call. | Covered when the callback exists. Search: the title, Relay, IP address, privacy, TURN. | WORKS | WORKS |

## 6. Security & Trusted Devices

Section subtitle: "Cryptographic protection and verified peers". Open by default. Rows at `FlashSettingsScreen.kt:1672-1697`. The section hides if neither row is available.

| Id | Control | Shown when / disabled when | Callback / field | Android wiring and store | Desktop wiring and store | Consumer | Takes effect | Reset / search | Android | Desktop |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| S-38 | **Encryption.** Row that opens a sheet. 1681. | `showEncryption` is true and `onOpenEncryption` is not null. | `onOpenEncryption`, `showEncryption` | 3680, sheet at 5316-5334. | 5099, sheet at 1610-1625. | `FlashEncryptionSheet`, `FlashEncryptionIndicators.kt:244`. Explains and links to security codes. It changes nothing by itself. | At once. | Not covered. Search: Encryption, How Flash protects your transfers. | WORKS | WORKS |
| S-39 | **Trusted peers.** Row with a count. 1688. | `showTrustedPeers` is true. | `onOpenTrustedPeers`, `showTrustedPeers` / `trustedPeerCount` | 3681, opens the Nearby tab. Count at 3473. | 5100, opens the Nearby screen. Count at 4982. | Navigation. The count is the number of paired devices, verified or not, but the subtitle says "verified". | At once. | Not covered. Search: Trusted peers, Verified devices, devices verified, No verified devices yet. | WORKS | WORKS |

## 7. Advanced & Power

Section subtitle: "Discovery mode, performance, and group file sharing". **Closed by default** (1706). Rows at `FlashSettingsScreen.kt:1700-1781`.

| Id | Control | Shown when / disabled when | Callback / field | Android wiring and store | Desktop wiring and store | Consumer | Takes effect | Reset / search | Android | Desktop |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| S-40 | **Discovery mode.** Standard, Ghost, Eco, Boost. Default Standard. 1709, options at 2721. | Always. | `onDiscoveryModeChanged` / `discoveryMode` | 3676, saved at 4754-4758. Android prefs `flash_discovery_mode`, key `mode` (holder 859-898). The quick settings tile writes the same value. | 5106. properties `discovery_mode`. The tray menu writes the same value (`DesktopMain.kt:558-578`). | See section C. `CompositeDiscovery.kt:445-460`, `ConnectionModePolicy.kt:26-89`, presence, address sweep, group file serving. | At once. | Covered. Search: Discovery mode, Standard, Ghost, Eco, Boost, Presence mode, Discoverable, Browse only, Battery saver. | PARTIAL | PARTIAL |
| S-41 | **Radio gateway (beta).** Row with On or Off that opens DLG-13. Default off. 1715. | `FlashRadioMath.isGatewayEntryAvailable`: a controller or `onOpenRadioGateway` is passed. | `onOpenRadioGateway`, `radioGatewayController` / `radioGatewayEnabled` | 3747 passes the controller, so the screen opens in place of the page. Android prefs `flash_radio_settings`, key `gateway_enabled`. | 5364-5365. Own file `radio-gateway.properties`, key `gateway.enabled`. | Android: `AndroidRadioGatewayController.kt` 78-87, 148-156, 210-220. Desktop: `DesktopRadioGatewayController.kt` 112-120 and 186-222. | At once, and again at each start. | Not covered. Search: Radio, Gateway, the title and subtitle. | WORKS | WORKS |
| S-42 | **Performance mode.** Auto, Ultra Low, Low, Medium, High. Default Auto. 1724. | Always. | `onPerformanceModeSelected` / `performanceMode`, `detectedPerformanceMode` | 3673. DataStore `performance_mode`. Auto uses the hardware check (`AppEngine.kt:207-233`). | 5263. properties `performance_mode`. `detectedPerformanceMode` is not passed, so Auto is always High, except that calls then use Medium video (`DesktopEngine.kt:3528-3529`). The row's text says High for video too. "Ultra Low" is saved by name (`DesktopSettingsStore.kt:316-317`) but not read back (432-437), so it becomes Auto after a restart. | Look: `FlashPerformanceMode.kt` 78, 85, 91, `MainActivity.kt:1156-1175`, `DesktopMain.kt:367`. Calls: `CallCoordinator.kt` 308 and 959-961, `FlashGroupCallSession.kt:1935-1945`. Network: holder 1442, `DesktopEngine.kt:1689`. Push-to-talk: holder 2881, `DesktopEngine.kt:2448`. | At once for the look and network. Next call for calls. Android reads the low-delay audio choice once per process (holder 2317). | Covered. Search: Performance mode, Performance tuning, Auto, the four tiers, Hardware capability. | WORKS | PARTIAL |
| S-43 | **Save battery on effects.** Off, With system battery saver, Below 15%. Default Off. 1731. | `onPowerEffectsChanged` is not null. | `onPowerEffectsChanged` / `powerSaverEffects` | 3573. DataStore `power_saver_effects`. | 5145. properties `power_saver_effects`. | `FlashEffectsPolicy.kt`, `FlashTheme.kt:161-197`. Android: `AndroidPowerEffects.kt`, `MainActivity.kt:1154-1176`. Desktop: `DesktopPowerEffects.kt` (Windows, Linux, macOS, checked every 15 s). | When the battery state changes. The 15% rule stays on until the battery passes 20%. | Covered. Search: Save battery on effects, system battery saver, Below 15%, power saving. | WORKS | WORKS |
| S-44 | **Group file sharing (swarm, experimental).** Switch. Default on. 1747. | Always. | `onSwarmEnabledChanged` / `swarmEnabled` | 3698. DataStore `group_swarm_enabled`, read once at `AppEngine.kt:266-267`. | 5277. properties `group_swarm_enabled`, read once at `DesktopEngine.kt:2539`. | Android: holder 2764-2766 and 1135. Desktop: `DesktopEngine.kt` 640-659 and 2539. | After a restart of Flash. Android offers to restart (S-45). Desktop only says so in the text. | Covered. Search: the title, Group file sharing, Swarm, Cooperative transfers. | WORKS | WORKS |
| S-45 | **Restart prompt after S-44.** Opens DLG-03. 1753, dialog at 3315. | `onRestartApp` is not null. | `onRestartApp` | 3690, code at 763-778. | Not passed. | Restarts the app. | At once. | Reset also opens it when it changes S-44 (1110). | WORKS | NOT SHOWN |
| S-46 | **Help share group files.** Switch. Default on. 1756. | Always. Disabled when S-44 is off. | `onSwarmHelpShareChanged` / `swarmHelpShare` | 3692. DataStore `swarm_help_share`. | 5271. properties `swarm_help_share`. | **None.** Only the store, the two hosts and this page name it. The swarm is built with default options (holder 604). | Never. | Covered. Search: Help share group files, Share received file pieces. | NOT CONNECTED | NOT CONNECTED |
| S-47 | **Keep finished files available for others.** Switch. Default on. 1764. | Always. Disabled when S-44 is off. | `onSwarmKeepFinishedFilesChanged` / `swarmKeepFinishedFiles` | 3695. DataStore `swarm_keep_finished_files`. | 5274. properties `swarm_keep_finished_files`. | **None**, as S-46. | Never. | Covered. Search: the title, Keep completed group files. | NOT CONNECTED | NOT CONNECTED |
| S-48 | **Export logs.** Row. 1772. | `onExportLogs` is not null. | `onExportLogs` | 3691, code at 781-817. Share sheet. | Not passed. | Shares Flash's recent log. | At once. | Not covered. Search: Export logs, Diagnostics, the subtitle. | WORKS | NOT SHOWN |

## 8. Enterprise & Organization

Section subtitle: "Corporate hub relay and account". **Closed by default** (1790). Rows at `FlashSettingsScreen.kt:1784-1926`. "Enrolled" means `model.isEnterpriseEnrolled`.

| Id | Control | Shown when / disabled when | Callback / field | Android wiring and store | Desktop wiring and store | Consumer | Takes effect | Reset / search | Android | Desktop |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| S-49 | **Hub notice card.** Title, text, one main button (Retry now, Enrol again, or Dismiss) and a close button. 1793-1809. | `FlashHubStatusMath.banner(hubStatus)` gives a notice, or else `orgTrustBanner(orgTrustState)` does (1210-1211). It does **not** need enrolment: a removed device still sees it. | `onRetryHub`, `onDismissHubRevoked` / `hubStatus`, `orgTrustState` | 3732-3733. | 5348-5349. | `EnterpriseHub.kt` 723-732 (retry) and 735 (dismiss). "Enrol again" also opens DLG-05. | At once. | Not covered. Search: the card's title and text. | WORKS | WORKS |
| S-50 | **Request to join: status card.** Cancel while waiting, else dismiss. 1810-1820. | `orgJoin.card`, `onOrgCardAction` and `orgLogoFiles` are all not null. Busy while a request runs. | `orgJoin`, `onOrgCardAction`, `orgLogoFiles` | 3702-3709. | 5321-5328. | `FlashOrgOnboardingController.kt:123-137`. | At once. | Not covered. Search: the card's title and line. | WORKS | WORKS |
| S-51 | **Organization hub (enrolled).** Status row that opens DLG-06. A plain row with the address when `hubStatus` is null. 1822-1840. | Enrolled. | none / `hubStatus`, `enterpriseHubUrl`, `enterpriseRootFingerprint`, `hubSealing` | Model lines 3493-3506. | Model lines 5022-5035. | Read-only. Live hub state, last contact, fingerprint, security code and dropped-message counts. | Live. | Not covered. Search: Organization hub, Organisation hub, Status, Connection, Root fingerprint, Organisation key, hub name, address, fingerprint. | WORKS | WORKS |
| S-52 | **Colleague trust.** Read-only row. 1841-1843. | Enrolled and `orgTrustState` is not null. | none / `orgTrustState` | Model line 3508. | Model line 5037. | `FlashHubStatusMath.orgTrustState` 351. | Live. | Not covered. Search: Colleague trust. | WORKS | WORKS |
| S-53 | **Restore linked groups.** Button in the offer card. 1844-1846. | Enrolled, `hubRelinkableGroups` above 0, and both `onRestoreHubGroups` and `onForgetHubGroups` not null (1212). | `onRestoreHubGroups` / `hubRelinkableGroups` | 3736-3743. | 5352-5360. | `EnterpriseHub.relinkPreviousGroups` 747. Same organisation only (740). | At once. | Not covered. Search: Restore, Linked groups. | WORKS | WORKS |
| S-54 | **Forget linked groups.** Second button in the same card. 1845. | As S-53. | `onForgetHubGroups` | 3744. | 5361. | `EnterpriseHub.forgetPreviousGroups` 755. | At once. No question is asked first. | Not covered. Search as S-53. | WORKS | WORKS |
| S-55 | **Messages through the hub.** Switch. Default off. 1847-1858. Turning on opens DLG-07 first. The switch moves only after the setting really changed. | Enrolled and `onSetHubContentViaHub` is not null. | `onSetHubContentViaHub` / `hubContentViaHub` | 3734, `AppEngine.kt:112-115`. Android prefs `flash_hub_settings`, key `content_via_hub`. | 5350. properties `hub_content_via_hub`. | `HubChatBridge.kt` 491, 543, 732 (send) and 964 (receive), `HubNotice.kt:70`. Holder 2099. `DesktopEngine.kt:2202`. It only matters for content that cannot be sealed. Sealed content travels anyway. | At once. | **Not covered.** Search: Messages through the hub. | WORKS | WORKS |
| S-56 | **Announcement notifications.** Switch. Default on. 1859-1864. | Enrolled and `onAnnouncementNotificationsChanged` is not null. | `onAnnouncementNotificationsChanged` / `announcementNotifications` | 3735, `AppEngine.kt:118-121`. Android prefs `flash_hub_settings`, key `announcement_notifications`. | 5351. properties `announcement_notifications`. | Android: holder 2000-2011. Desktop: `DesktopNotificationManager.kt:339`. | Next announcement. | **Not covered.** Search: Announcement notifications, System notifications, Mute. | WORKS | WORKS |
| S-57 | **Department.** Read-only. 1865-1872. | Enrolled. | none / `enterpriseDepartment` | Model line 3494. | Model line 5023. | From the enrolment data. Both hosts send an empty text instead of null, so the fallback "None" never shows and the value is blank. | Live. | Not covered. Search: Department, Directory, the subtitle, the value. | WORKS | WORKS |
| S-58 | **Role.** Read-only. Fallback "Member". 1873-1880. | Enrolled. | none / `enterpriseRole` | Model line 3495. | Model line 5024. | From the enrolment data. | Live. | Not covered. Search: Role, the subtitle, the value. | WORKS | WORKS |
| S-59 | **Approve admin requests.** Row that opens DLG-08. 1881-1889. | Enrolled, and both `onLoadApprovals` and `onApprove` are not null. | `onLoadApprovals`, `onApprove` | 3726-3731. | 5342-5347. | `EnterpriseHub.pendingApprovals` 1069 and `approve` 1079-1084, signed with the device key. The list refreshes every 3 s. | At once. | Not covered. Search: Approve admin requests, Approver. | WORKS | WORKS |
| S-60 | **Disconnect from Organization.** Destructive row that opens DLG-09. 1890-1897. | Enrolled. The dialog needs `onDisconnectEnterprise`. If that were null the row would do nothing. | `onDisconnectEnterprise` | 3712-3725. | 5332-5341. | `EnterpriseHub.unenrol` 682-720: tells the hub, removes the credentials and the sealing key, stops the relay. | At once. | Not covered. Search: the title, Disconnect, the subtitle. | WORKS | WORKS |
| S-61 | **Organization hub, "Enrol" (not enrolled).** Row that opens DLG-05. 1899-1906. | Not enrolled. | `onEnrollDevice`, `isEnrollingDevice`, `enrollDeviceError` | 3701 and 3745-3746, code at 1504-1540. | 5320 and 5362-5363, code at 5042-5071. | `EnterpriseHub.enroll` 639-675. If a join request waits, Flash asks first (`admitInvite`). | At once. | Not covered. Search: Organization hub, Organisation hub, Enrol, Enrolment, Enrollment, Invitation link, flash://enroll. | WORKS | WORKS |
| S-62 | **Find an organisation.** Row that opens DLG-14. 1907-1913. | Not enrolled, `orgJoin.canFind` is true, `onFindOrganisation` is not null (1277). `canFind` is false while a request waits. | `onFindOrganisation` / parameter `orgJoin` | 3708. | 5327. | `FlashOrgOnboardingController.openList` 77. | At once. | Not covered. Search: Find an organisation, the subtitle, Organisation list, Join. | WORKS | WORKS |
| S-63 | **Organisation list server.** Row that opens DLG-10. Value is the address or "Built-in". 1915-1923. | `masterOverride` and `onEditMasterOverride` are both not null. Shown enrolled or not. **Android debug builds only.** | `masterOverride`, `onEditMasterOverride` | 3710-3711. Android prefs `flash_hub_settings`, keys `master_override_url` and `master_override_key`. | 5330-5331 pass null. | Holder 798-809 and 1608-1614. | Next start of Flash. | Not covered. Search: Organisation list server and the note. | WORKS (debug builds) | NOT SHOWN |

## 9. Footer

| Id | Control | Shown when / disabled when | Callback / field | Android wiring and store | Desktop wiring and store | Consumer | Takes effect | Reset / search | Android | Desktop |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| S-64 | **Reset to defaults.** Row that opens DLG-01. 1940-1954, row at 3266, code at 1062-1115. | Hidden while searching. Disabled when everything is at its default (`isAtDefaults`, 800-837). | Calls the other callbacks, only for values that differ. | All callbacks above. | All callbacks above. | See "What Reset covers". | At once, except S-17, S-37 and S-44. | No search words. | WORKS | PARTIAL |
| S-65 | **Version.** Read-only. 1955, card at 3345. | Always. | none / `appVersion` | 3475, from the package. | 4979. | Text. | n/a | Search: About, Version, the value. | WORKS | WORKS |
| S-66 | **Protocol.** Read-only. Same card. | Always. | none / `protocolVersion` | Not passed, so the default "FLASH_XFER/1" shows. | 4980, `DesktopEngine.kt:1172`, built from the real version. | Text. The real version is 2 (`FlashProtocol.kt:49`). | n/a | Search: Protocol, the value. | PARTIAL | WORKS |
| S-67 | **Device id.** Read-only, first 8 characters. Same card. Ends with "Flash keeps your files on your network — no cloud, no accounts." | Always. | none / `deviceIdShort` | 3476. | 4978. | Text. | n/a | Search: Device id, the value. | WORKS | WORKS |

Note on the closing sentence: "no cloud, no accounts" is not quite true for a device that is enrolled in an organisation hub. Consider the wording in the rebuild.

### What Reset covers

- **Covered:** S-04, S-05 (selection only), S-11, S-12, S-13, S-14, S-15, S-16, S-17, S-18, S-19, S-20, S-21, S-22, S-23, S-28 to S-31, S-32, S-33, S-35, S-36, S-37, S-40, S-42, S-43, S-44, S-46, S-47.
- **Not covered:** S-02, S-25, S-34, S-39, S-41, S-55, S-56, the imported theme library, wallpapers, chat colours, chat folders, all organisation rows.
- **Dialog text (3299).** It names appearance, downloads, network, calling, performance and group sharing. It does not mention the Chats options or the app icon, but they are reset too.
- **Desktop fault.** The page compares against `FlashSettingsModel()`, where `backgroundTransfers` is false (155). Desktop puts `closeToTray` there, and its default is true (`DesktopSettingsStore.kt:43`). So on a new install Reset is already enabled, and it turns "Close to tray" off.

## Dialogs, sheets and in-place screens

| Id | Dialog | Opens from | Condition | What it does | Android | Desktop |
| --- | --- | --- | --- | --- | --- | --- |
| DLG-01 | Reset to defaults, 3285 | S-64 | Always | Confirm, then reset | Yes | Yes |
| DLG-02 | Clear received files, 3151 | S-27 | Always | Shows the size, then deletes for good | Yes | Yes |
| DLG-03 | Restart Flash, 3315 | S-44, S-45, and Reset when it changes S-44 | `onRestartApp` not null | Restart now or later | Yes | No |
| DLG-04 | Import theme, 2459 | S-06 | `onImportThemePreset` not null | Paste text or pick a file | Yes | Yes |
| DLG-05 | Enrol with a link, 1128-1141, `FlashEnrollDialog.kt` | S-61, S-49 "Enrol again", or `pendingEnrollmentLink` | None | Enrols. Shows progress and errors | Yes | Yes |
| DLG-06 | Hub details, 1154-1156, `FlashHubCard.kt:191` | S-51 | `hubStatus` not null | Read-only details and the security code | Yes | Yes |
| DLG-07 | Hub content notice, 1157-1165, `FlashHubCard.kt:216` | S-55 turning on | None | Confirms before readable messages may use the hub. **Keep it.** | Yes | Yes |
| DLG-08 | Approvals, 1167-1169, `FlashApprovalsDialog.kt` | S-59 | Both callbacks not null | Lists requests with a 6-digit code, approves one | Yes | Yes |
| DLG-09 | Disconnect, 1171-1208 | S-60 | `onDisconnectEnterprise` not null | Confirm, then leave the organisation | Yes | Yes |
| DLG-10 | Organisation list server, `FlashMasterOverrideDialog.kt` | S-63 | Debug builds only. Host dialog, `MainActivity.kt:4510-4526` | Address and key for testing | Yes (debug) | No |
| DLG-11 | Edit name, `FlashDisplayNameDialog.kt` | S-02 | Host dialog. Save is disabled for a blank or locked name | Changes the name | Yes | Yes |
| DLG-12 | Encryption sheet, `FlashEncryptionIndicators.kt:244` | S-38 | Host sheet | Explains, and links to security codes | Yes | Yes |
| DLG-13 | Radio gateway screen, `FlashRadioGatewayScreen.kt` | S-41 | Replaces the page in place (1014-1021 on Android, `DesktopShell.kt:4867-4874` on desktop). Has its own back handler (93) | All radio options | Yes | Yes |
| DLG-14 | Organisation list and join, `MainActivity.kt:4488-4509`, `DesktopShell.kt:5408` | S-62, S-50 | Host layer | Search, ask to join, "invite while waiting" question | Yes | Yes |
| DLG-15 | Battery exemption request, `MainActivity.kt:885-907` | S-34, and S-32 turning on | System or phone maker's screen | Asks Android to leave Flash running | Yes | No |

## Connections between settings

1. **Performance mode (S-42) and animations (S-14).** Low and Ultra Low force reduced motion and disable the Animations row (`FlashMotionPolicy.kt:35-39`, page 1425).
2. **Performance mode and translucent bars (S-15).** `minimalChrome` (every tier below High) or `ultraLowUi` makes the bars solid and disables the row (page 1430-1451). Only High gets the full effect (`MainActivity.kt:1175`).
3. **Animations and translucent bars.** Reduced motion, from S-14, from the system or from a low tier, also disables S-15.
4. **System transparency and translucent bars.** Windows "Transparency effects" off keeps the bars solid (`DesktopMain.kt:240`).
5. **Performance mode and calls.** The tier sets video size, group video limits, audio packets and connection timing. S-36 can only make group video smaller.
6. **Performance mode and chat list density (S-19).** With no stored choice, Ultra Low changes the default density (`FlashChatDensity.resolve`, `MainActivity.kt:3450`).
7. **Save battery on effects (S-43) and the battery.** While the battery rule is active, Flash forces reduced motion and turns off glass and blur (`FlashTheme.kt:181-194`). The stored values of S-14 and S-15 do not change. But the S-15 row shows off and disabled meanwhile, because it reads the motion in force (page 1430-1451).
8. **Theme preset (S-05) and dynamic accent (S-13).** A preset wins. Desktop disables the switch and says why. Android ignores the switch but still shows it ON. Fix: pass `dynamicAccentBlockedBy` in `MainActivity.kt:3447-3510`.
9. **Theme mode (S-04) and presets.** The preset is drawn in a light or dark version. The contrast notice (S-10) depends on both.
10. **Interface size (S-12), message text size (S-23) and the system font size.** They multiply. The chat text has a cap on the total (`FlashChatTextScale.kt`).
11. **Folders (S-18) and window width.** The side rail falls back to the top bar in a narrow window (`FlashChatFolder.kt:33`). A larger S-12 makes the window count as narrower.
12. **Background switch (S-32) and battery (S-34) on Android.** Turning S-32 on also opens the battery request (`MainActivity.kt:3585`). Without the exemption Android may still stop Flash.
13. **Organisation hub and the background service on Android.** A live hub connection also keeps the service running, even with S-32 off (`FlashBackgroundService.kt:324`).
14. **Close to tray and discovery on desktop.** A hidden or minimised window lowers discovery to Eco, unless Ghost is chosen or a transfer, call or push-to-talk runs (`DesktopDiscoveryActivity.kt:6-13`).
15. **Discovery mode (S-40) holds two choices in one value.** Visibility (Ghost) and effort (Eco, Boost) cannot be combined. See section C.
16. **Discovery mode, the Android tile and the desktop tray.** The tile and the tray's "Discoverable" box write Standard or Ghost. A stored Eco or Boost is lost (`FlashTileService.kt:43-53`, `DesktopMain.kt:558-566`).
17. **Discovery mode and calls on Android.** Any call switches discovery to Eco, then back (holder 3100-3114). This also makes a Ghost device visible.
18. **Discovery mode and group file sharing (S-44).** Eco stops this device from serving group files (holder 639, `DesktopEngine.kt:658`). It also pauses the address sweep.
19. **Group file sharing and its two sub-switches.** S-46 and S-47 are disabled when S-44 is off. They have no effect in any case.
20. **Group file sharing and each group's own switch.** A group can stop serving on its own (`RealFlashChatRepository.kt:1311-1314`, `RosterGroupGate.kt:46`).
21. **Relay-only calls (S-37) and the hub relay.** The switch can be turned on only while the hub offers a TURN relay. If the relay goes away later, the switch stays on and calls are refused. Turning it off is always allowed.
22. **Relay-only calls and enrolment.** Leaving the organisation (S-60) removes the relay, so calls are refused until S-37 is turned off.
23. **Prioritise voice (S-35) and smaller video (S-36).** Both limit video. S-35 lowers it when the network is weak. S-36 sets a fixed smaller size.
24. **Call screen and smaller video (S-36).** The call screen's "send smaller video" action turns this same stored switch on, and it stays on after the call (`MainActivity.kt:5783`, `DesktopShell.kt:4408-4410`).
25. **Messages through the hub (S-55) and sealing.** The switch matters only for content that cannot be sealed, or for colleagues with an older version.
26. **Announcement notifications (S-56) and the desktop switch without a control.** On desktop, `show_notifications` off also hides announcements.
27. **Display name (S-02) and the organisation.** An administrator can lock the name. A name changed while offline waits as "queued".
28. **Join request and rows S-50, S-61, S-62.** While a request waits, "Find an organisation" hides and an invitation link asks first.
29. **Join request and the Settings tab.** Both hosts check the request more often while the Settings tab or the chat list is on screen (`MainActivity.kt:1491-1496`, `DesktopShell.kt:4866`). Move this to the sub-page that shows the card.
30. **Save location (S-25) and received files (S-26, S-27) on desktop.** Size and clearing follow the chosen folder. In a folder that Flash does not own, only files recorded by Flash are counted and deleted (`DesktopHelpers.kt:336-342`).
31. **Reset (S-64) and restart (S-45).** If Reset changes S-44, Android also shows the restart question.
32. **App icon (S-11) and chat shortcuts.** Changing the icon also publishes the chat shortcuts again, because Android ties them to the launcher alias (`FlashNotificationManager.kt:1435-1440`).

## A. Settings with no control on this page

### Stored, used, and with no control anywhere

| Setting | Where | Effect |
| --- | --- | --- |
| Desktop: show notifications | properties `show_notifications`, default on. `DesktopSettingsStore.kt:44`. `storeShowNotifications` (`DesktopEngine.kt:771`) has no caller. | A real switch for every desktop notification (section B). It can be changed only by editing the file. |
| Desktop: start with the computer | properties `auto_start_on_boot`, default off. `DesktopSettingsStore.kt:45` and 323-331, `DesktopAutoStartManager.kt`. | Real. It adds or removes the start entry. Users may expect this row. |
| Desktop: include virtual network adapters | properties `include_virtual_adapters`, default off. `DesktopEngine.kt` 1601, 1610, 2624. | Real. Left without a row on purpose (`DesktopSettingsStore.kt:48-54`). |

### Stored but never used

| Setting | Where |
| --- | --- |
| Android: sounds | DataStore `sounds_enabled`, `FlashSettingsDataStore.kt` 71, 226, 403. The sound player has its own flag in memory (`FlashSounds.kt:148`, read at `FlashSounds.android.kt:41`), and nothing writes it. |
| Android: accept from trusted devices by itself | DataStore `auto_accept_trusted`, 72, 229, 407. |
| Android: save folder | DataStore `save_location_uri`, 89, 293, 449. |
| Android: keep messages for N days | DataStore `retention_days`, default 365, 90, 297, 454. Nothing deletes old messages because of it. |
| Android: second copy of the discovery mode | `DiscoveryModeSetting.kt:35`. Only its own test uses it. |
| Group options: Wi-Fi only, battery limit, days to keep, automatic size limit | Shown in the group settings sheet (`FlashGroupSettingsSheet.kt` 97-101 and 346-387), saved at `RealFlashChatRepository.kt:3585-3600`, and read by nothing else. |

### Set on another screen

| Setting | Where it is set |
| --- | --- |
| Chat wallpaper, own colour, wallpaper per chat, accent colour per chat | In the chat. Keys `chat_wallpaper`, `chat_wallpaper_custom`, `chat_wallpapers`, `chat_accents`. |
| Look suggestions from a contact | In the chat. Key `look_inbox`. |
| Chat folders | Chat list. Key `chat_folders`. |
| Mute a chat | Chat list and chat menu. It changes only how the row looks (section B). |
| Radio rule per chat | Chat. `RealFlashChatRepository.kt:8592`. |
| Serve files to this group | Group settings sheet. This one works. |
| All radio gateway options | Radio gateway screen. |
| Notification permission notice | Android prefs `flash_permission_prefs`. The banner in the chat list. |
| Organisation question at first start | Key `org_chooser_seen`. |
| Hub tab: last segment, "Transfers moved" tip, unsent announcement drafts | Android prefs `flash_hub_ui` (`HubUiPrefs.kt`) and a desktop copy. |
| Desktop: width of the chat list | `layout.properties`. |

## B. Notifications

**Today.** Android has one Flash preference for notifications: announcements (S-56). Everything else is controlled only by Android's own channel settings. Desktop has `show_notifications` (no control) for everything, plus announcements. The page does not show that Android itself has blocked notifications or one channel.

**Android channels** (`FlashNotificationManager.kt:190-272`): `flash_messages`, `flash_transfers`, `flash_ptt`, `flash_pairing`, `flash_calls_v2`, `flash_discovery_bg`, `flash_announcements`, `flash_organisation`. Two more belong to services: `flash_screen_share` and `flash_radio_gateway_channel`.

**Desktop.** Flash draws its own small window for notifications. `DesktopMain.kt:195` passes `sendNotification = null`, so neither the system tray balloon nor `LinuxNotifier` is used. Desktop has no ringtone.

| New switch | What posts it on Android | What posts it on desktop | Preference today | Where the check goes |
| --- | --- | --- | --- | --- |
| Messages | `showMessage` 274 and `showAttachment` 310, called at holder 1981-1999. Join requests and refused groups use the same channel (352 and 367, called at holder 2153-2163). | `handleInboundMessage` 209, `handleInboundAttachment` 245, `handleJoinRequest` 285, `handleGroupOfferRefused` 317. | None on Android. `show_notifications` on desktop. | Android: holder 1981-1999. Desktop: `DesktopNotificationManager.kt` 218 and 257. Decide if join requests follow this switch. |
| Show message text | Same functions. The text goes into the notification at 286-292 and 321-327, and through `postNotice` 948. | The text is built at 220-229, the file name at 259-263. | None. **The full text is always shown today.** On the Android lock screen the public version says only "Flash / New message" (1072). | Android: inside `showMessage` and `showAttachment`, before the text is added to the history. Desktop: 220-229 and 259-263. |
| Incoming calls | `FlashCallService.kt:150-185`. Started at holder 3071-3075 **and** at `MainActivity.kt:5698-5702`. The ringer is separate: holder 3072, `FlashCallRinger.kt`. | `handleCallUpdate` 557-587, check at 564. | None on Android. | Android needs two places: holder 3071-3075 and `MainActivity.kt:5701`, for `RINGING` only. Once answered, the service must still start. Decide if "off" also silences the ringer. Desktop: 564. |
| Transfers | `FlashBackgroundService.kt:372-511` calls `showTransferProgress`, `Completed`, `Failed`, `Offered`, `Paused` (511-742). | 373-555, checks at 401, 412, 433, 439. | None on Android. | Android: once at the top of the posting part of `handleTransfersChanged`, or in the five functions. Desktop: the four checks. |
| Pairing requests | `showPairingRequest` 896, called at holder 2816-2825, only when the app is not in front. | `handlePairingUpdate` 589-612, check at 594. | None on Android. | Android: holder 2819. Desktop: 594. |
| Company announcements | `showAnnouncement` 376, title only. | `handleAnnouncement` 334. | **Yes, S-56, on both.** | Already there: holder 2000-2011 and desktop 339. Move the row, keep the keys. |
| Row: Android's own notification settings | `MainActivity.openAppNotificationSettings` 949-961 already exists. It opens the app's notification page, or the app details page if that fails. Only the permission banner uses it (4127). | Not needed. | n/a | Pass it to the page as a new callback. |

**Not in the new list.** Decide where these belong: push-to-talk pings and "tap to talk" (`flash_ptt`), and the answer to a request to join an organisation (`flash_organisation`, holder 1635, desktop 356).

**Must never be switched off**

- The background service notification: `flash_discovery_bg`, id 41, `FlashBackgroundService.kt` 200-247 and 513-552. Android requires it.
- The notification of a running call (`FlashCallService.kt:197-235`). Android requires it, and it holds "Hang up".
- The running push-to-talk session (`PttSessionService.kt:213`), screen sharing (`FlashScreenCaptureService.kt:49`), and the radio gateway (`RadioLinkService.kt:51`).

**Points to watch**

- Hiding transfer offers removes the only way to accept a file while Flash is in the background, because the offer notification carries Accept and Decline.
- A pairing request has no other alert in the background. A call still rings on Android, because the ringer is separate. On desktop the notification is the only alert.
- Turning a switch off should also remove notifications that are already showing.
- **Muting a chat does not silence it today.** `muted` is saved at `RealFlashChatRepository.kt:8577-8580` and read only at 1730, to draw the row. No notification code checks it. A Notifications page makes this more visible.

## C. Discovery mode

**Is it one enum everywhere?** Yes. `FlashDiscoveryMode` (`FlashDiscoveryMode.kt:10-29`): `STANDARD`, `GHOST`, `BOOST`, `ECO`, `RECEIVE_KIOSK`. Both hosts store its name as text. An unknown name becomes `STANDARD` (holder 891-892, `DesktopSettingsStore.kt:439-441`). No screen offers `RECEIVE_KIOSK`. If it were stored, the page would show no option as selected and the text for Standard.

**What each value changes** (`DiscoveryModePolicy.kt:28-81`, `ConnectionModePolicy.kt:26-89`)

| Value | Visible to others | Scanning | Connections | Other |
| --- | --- | --- | --- | --- |
| STANDARD | Yes | All the time | Normal timing | None |
| GHOST | **No** | All the time | Normal timing | Sends no presence reports (`PresenceState.kt:249-284`, holder 1473, `DesktopEngine.kt:1711`) |
| ECO | Yes | Android: 20 s on, 100 s off (`NsdTransport.kt:1499-1515`). Desktop: **no change**, neither `JmdnsTransport.kt:358-372` nor `MulticastTransport.kt:267-284` reads the timing. | Ping 30 s, timeout 75 s, reconnect 2-30 s, fewer sessions | No address sweep. Does not serve group files. |
| BOOST | Yes | All the time. Faster retry after an error (250 ms, not 1000 ms). | Ping 5 s, timeout 15 s, reconnect 0.25-5 s | None |
| RECEIVE_KIOSK | Yes, with a "kiosk" mark | All the time | Normal timing | No screen offers it |

**Ghost leaks on Android.** Two places replace the whole mode with Eco, and Eco is visible:

1. Screen off with nothing running: holder 3143-3157, then `CompositeDiscovery.kt:421-431`. Both transports then start to announce again (`NsdTransport.kt:1396-1398`, `MulticastTransport.kt:276-282`).
2. Any call: holder 3100-3114.

The row says "Browse only — other devices cannot see this phone". That is not true in these two cases. Desktop has a guard for the hidden window and does not change the mode for calls, so no leak was found there. This was read in code, not seen on a device.

**What a split needs**

1. A policy built from two values: visible (yes or no) and effort (normal, save battery, search harder). `DiscoveryModePolicy` and `ConnectionModePolicy` then use only the part they need.
2. A second stored value for effort on each host. Keep the old key.
3. Reading old values: `GHOST` is hidden and normal. `ECO`, `BOOST` and `STANDARD` are visible with that effort. `RECEIVE_KIOSK` is visible, normal, with the mark.
4. Keep writing the old key. Write `GHOST` whenever hidden, whatever the effort. An older version of Flash then stays hidden. If a new name were written, an older version would read it as `STANDARD` and become visible.
5. Screen off, hidden window and calls must lower the effort only, and never touch visibility. This also closes the Ghost leak.
6. Update every reader of the enum: the presence checks (holder 1473, `DesktopEngine.kt:1711`, `core/engine/src/androidMain/kotlin/com/transfer/flash/core/engine/Flash.kt:515`), group file serving (holder 639, `DesktopEngine.kt:658`, `Flash.kt:1229`), the tile (`FlashTileService.kt` 43-53, 95-118), the tray (`DesktopMain.kt:558-578`), the background notification text (`FlashBackgroundService.kt:633-660`), `DesktopDiscoveryActivity.kt`, and the labels on this page (839-851).
7. The tile and the tray box should then change visibility only, so they no longer erase Eco or Boost.
8. `Flash.kt` is a public entry point for other apps. Keep `setMode(FlashDiscoveryMode)` working there.

The change is contained, but it touches discovery, network, both hosts and their tests. It is not only a page change. If it is out of scope, the page can show two rows only by limiting the choice: when hidden, the effort row must be disabled.

## D. Tests that touch this page

### Tests that read production source as text

These fail when code moves, even if nothing is broken.

| Test | What it asserts |
| --- | --- |
| `ui/chat/src/jvmTest/.../settings/FlashAppIconPickerEntryTest.kt` | `FlashSettingsScreen.kt` contains the exact `appIcons` and `onSelectAppIcon` parameters, `if (showAppIconRow && FlashSettingsMath.rowVisible(`, `AppIconPicker(`. The code between `private fun AppIconPicker(` and `private fun AppIconPreviewBadge(` has radio-button semantics. |
| `ui/chat/src/jvmTest/.../settings/FlashThemePresetSettingsWiringTest.kt` | The code between `if (showResetConfirmation) {` and `if (showClearStorageConfirmation)` resets the preset. The file contains `ThemePresetCard(`, `ThemeImportDialog(`, `showThemeImportDialog = true`, `onImportThemePreset?.invoke(text)`, `onExportThemePreset`, `ThemePresetChip(`, `presets = model.themePresets`, `selected = model.selectedThemePreset`, `notice = themePresetNotice`, `FlashColourEditor(model.themePresetCatalog, onCreateThemePreset)`. |
| `ui/chat/src/jvmTest/.../radio/FlashRadioSettingsEntryTest.kt` | The file contains `if (radioGatewayAvailable && FlashSettingsMath.rowVisible(` and no fake controller. |
| `ui/chat/src/jvmTest/.../chat/FlashCustomizationWiringTest.kt` | The file contains the exact lines for Enter key, quick reactions, double tap, text size and preview. It must not contain `LocalFlashChatTextScale` or `.chatContentStyle()`. |
| `ui/chat/src/jvmTest/.../chat/FlashHotScreenLayoutRegressionTest.kt` | The file has no `BoxWithConstraints` and no `IntrinsicSize.Min`. It has the two `minTouchPx.coerceAtMost(...)` lines. |
| `ui/chat/src/jvmTest/.../chat/FlashPortWiringTest.kt` | Exact lines in `FlashColourEditor.kt`. Both hosts pass create, delete and power effects. Android must **not** contain `onFolderLayoutChanged` or `folderRail =`. |
| `ui/chat/src/jvmTest/.../chat/FlashChromeGlassWiringTest.kt` | The path of `FlashEnrollDialog.kt` is fixed, and it uses no glass. |
| `app/src/test/.../SettingsHostWiringTest.kt` | `MainActivity.kt` between `FlashSettingsScreen(` and `val hubPendingJoins` contains the exact lines for encryption, trusted peers, `onPickSaveLocation = null`, app icons, relay-only and theme presets. Also the save location label and lines in `persistSettingsChange`. |
| `app/src/test/.../CustomizationHostWiringTest.kt` | `settings.copy(...)` lines, and the block from `val settings = FlashSettingsModel(` to `val onSettingsChange`. |
| `app/src/test/.../NameChangeHostWiringTest.kt` | `deviceNameSyncStatus = deviceNameSyncStatus`, the admin lock, `HubNames::clean`. |
| `app/src/test/.../OrgJoinHostWiringTest.kt` | The exact `masterOverride` and `onEditMasterOverride` lines, one `hub.enroll(invite)`, and the faster request check while Settings is on screen. |
| `app/src/test/.../MainActivityNavScopingTest.kt` | Uses `val settingsScreenContent:` as a marker. |
| `app/src/test/.../AndroidEntryShellWiringTest.kt` | `FlashDestination.Settings -> settingsScreenContent()`. |
| `desktop/src/jvmTest/.../DesktopSettingsWiringTest.kt` | The text after `private fun DesktopSettingsDestination(` passes null and false for haptics and battery, and has the lines for encryption, peers, save location, relay-only, presets and `dynamicAccentBlockedBy = themePreset?.name`. |
| `desktop/src/jvmTest/.../DesktopCustomizationTest.kt` | Exact host lines for interface size, animations, Enter key, reactions, double tap, text size. |
| `desktop/src/jvmTest/.../DesktopOrgJoinWiringTest.kt` | `masterOverride = null,`, `onEditMasterOverride = null,`, exactly two `hub.enroll(invite)`. |
| `desktop/src/jvmTest/.../DesktopCompositionOwnershipTest.kt` | The settings block does not create a radio controller, and it collects its state. |
| `desktop/src/jvmTest/.../DesktopNameRefreshTest.kt` | `deviceNameSyncStatus = deviceNameSyncStatus` and related lines. |

### Tests on section names, search and labels

| Test (all in `ui/chat/src/commonTest/.../settings/`) | What it asserts |
| --- | --- |
| `FlashSettingsSearchResetTest.kt` | Which `Section` a search word opens. For example "battery" gives NETWORK and ADVANCED, "Unrestricted battery" only NETWORK, relay-only only CALLING, radio only ADVANCED, "Clear received files" only STORAGE, Ghost, Eco and Boost only ADVANCED. A section title shows all its rows. Also `isAtDefaults`. **Moving a row to another sub-page breaks this test.** |
| `FlashSettingsLogicTest.kt` | Labels and subtitles, the model's defaults, theme words only in `Section.APPEARANCE`, name status words. |
| `FlashCustomizationSettingsTest.kt` | Motion and size steps, words in APPEARANCE and CHATS, translucent bar texts, the Enter key table, `isAtDefaults`. |
| `FlashLauncherIconSettingsTest.kt` | Five icons, when the picker shows, words in APPEARANCE, `isAtDefaults` with an icon. |
| `FlashHubStatusMathTest.kt` | Hub status and notice texts. Not re-read in full for this map. |

### Tests that draw the page or walk through it

| Test | What it asserts |
| --- | --- |
| `desktop/src/jvmTest/.../FlashSettingsRenderTest.kt` | Draws `FlashSettingsScreen` with named parameters. `newThemeRowHasItsOwnSpace` (66-81) says the "new theme" row makes the **main page** at least 48 px taller. It fails if the preset card moves to a sub-page. |
| `desktop/src/jvmTest/.../DesktopShellBehaviorTest.kt` | The Settings tab, full width, the tray item "Settings", the radio screen's title and back, the title "Settings / Device profile". |
| `desktop/src/jvmTest/.../DesktopChatTextScaleTest.kt` | Heights of the message preview. |
| `benchmark/src/main/java/com/transfer/flash/benchmark/FlashBenchmarkJourneys.kt:52-63` | The Settings tab must have a **scrollable** list. A short page with nine rows may not scroll, and the benchmark would then fail. |

### Store and logic tests that should pass unchanged

`SettingsKeysTest`, `FlashLauncherIconControllerTest`, `RelayOnlyCallsGateTest`, `FlashTileServiceTest`, `FlashBackgroundServiceNotificationTest`, `DiscoveryModeSettingTest`, `DesktopSettingsStoreTest`, `DesktopSettingsSyncAndRevealTest`, `DesktopReceivedStorageTest`, `DesktopNotificationManagerTest`, `DesktopOsReduceMotionTest`, `DesktopDiscoveryDownscaleTest`, `DesktopRadioGatewayControllerTest`. The names and purpose were checked. Not all of them were read line by line. `DesktopSettingsStoreTest` tests Low, Medium and High, but not Ultra Low, so it does not catch the fault in S-42.

## Risks for the rebuild

1. **Search must work across sub-pages.** Today it filters one page. It must find rows on all nine pages, and hidden rows must stay unfindable.
2. **Back button.** The radio screen replaces the page in place and has its own back handler. With sub-pages there are three levels.
3. **Scroll state.** `listState` and `bottomInset` are shared with the shell, which hides the bottom bar on scroll (`MainActivity.kt` 1585, 1592, 4950-5003). Each sub-page needs its own list state.
4. **Ways into Settings.** The profile, the organisation request (`MainActivity.kt:4000`, `DesktopShell.kt:1175`), the tray and the keyboard shortcut open the main page today. The organisation request should open the organisation page.
5. **State inside the page.** Dialog flags are kept in the page. If they move to a sub-page, check that a dialog still opens from Reset and from the hub notice.
6. **Hub notice (S-49).** It shows inside a closed section today, so it is easy to miss. Consider showing it on the main page.
7. **Save functions copy the whole model.** Android uses `settings.copy(x = it)` and writes only the changed field. Keep this, so two quick changes do not undo each other.
8. **Dead parameters.** `pendingEnrollmentLink` and `onEnrollmentLinkHandled` are passed by neither host. Both hosts open their own dialog for enrolment links. They can be removed on purpose, but not lost by accident.
9. **Copy.** "this phone" appears on desktop too (page 847, 850, 1886).

## Smaller faults found on the way

- **Ultra Low is treated like High in three places**, because the code tests only for `LOW`. Push-to-talk uses 16 kHz instead of 8 kHz (holder 2881, `DesktopEngine.kt:2448`). Android call sound uses the low-delay mode that the code comment says weak phones cannot keep up with (holder 2311-2318). Boost uses the shorter timeout (`ConnectionModePolicy.kt:78`). The row itself promises only video, voice and animations, and those follow the tier, so S-42 stays WORKS on Android.
- Tapping the selected chat list density does nothing. Only Reset returns to "follow the device".
- Desktop shows a failed size scan as "No received files" (`DesktopHelpers.kt:384-387`).

## Coverage check: parameters and fields

Checked by a script against the source: all 80 parameters (lines 856-1004) and all 62 fields (lines 127-273). None is missing from the map.

### Parameters of `FlashSettingsScreen` (80)

| Parameter | Row |
| --- | --- |
| `model` | The whole model. Every field is listed below. |
| `onThemeModeSelected` | S-04 |
| `onDynamicAccentChanged` | S-13 |
| `onHapticsChanged` | S-16 |
| `onLaunchAnimationChanged` | S-17 |
| `onBackgroundTransfersChanged` | S-32 |
| `onAutoDownloadVoiceChanged` | S-28 |
| `onAutoDownloadImageChanged` | S-29 |
| `onAutoDownloadVideoChanged` | S-30 |
| `onAutoDownloadFileChanged` | S-31 |
| `onPrioritiseVoiceQualityChanged` | S-35 |
| `onSmallerVideoForManyChanged` | S-36 |
| `onCallsRelayOnlyChanged` | S-37 |
| `onSelectThemePreset` | S-05, S-09 |
| `onImportThemePreset` | S-06 |
| `onCreateThemePreset` | S-09 |
| `onPickThemeFile` | S-06 |
| `onExportThemePreset` | S-07 |
| `themePresetNotice` | S-10 |
| `onDeleteThemePreset` | S-08 |
| `onChromeGlassChanged` | S-15 |
| `onUiScaleSelected` | S-12 |
| `onMotionPreferenceSelected` | S-14 |
| `onChatTextScaleChanged` | S-23 |
| `onDoubleTapReactChanged` | S-22 |
| `onQuickReactionsChanged` | S-21 |
| `onSendByEnterChanged` | S-20 |
| `onFolderLayoutChanged` | S-18 |
| `onPowerEffectsChanged` | S-43 |
| `onChatDensityChanged` | S-19 |
| `onPerformanceModeSelected` | S-42 |
| `onDiscoveryModeChanged` | S-40 |
| `onWindowsContextMenuChanged` | S-33 |
| `onSwarmHelpShareChanged` | S-46 |
| `onSwarmKeepFinishedFilesChanged` | S-47 |
| `onSwarmEnabledChanged` | S-44 |
| `modifier` | Layout only. |
| `listState` | Scroll state shared with the shell. See risk 3. |
| `bottomInset` | Space for the bottom bar. See risk 3. |
| `onEditDisplayName` | S-02 |
| `onOpenEncryption` | S-38 |
| `onOpenTrustedPeers` | S-39 |
| `onPickSaveLocation` | S-25 |
| `onRefreshStorageUsage` | S-26 |
| `onClearReceivedFiles` | S-27 |
| `onOpenBatterySettings` | S-34 |
| `onRestartApp` | S-45 |
| `onExportLogs` | S-48 |
| `onEnrollDevice` | S-61 |
| `onDisconnectEnterprise` | S-60 |
| `orgJoin` | S-50, S-62 |
| `onOrgCardAction` | S-50 |
| `onFindOrganisation` | S-62 |
| `orgLogoFiles` | S-50 |
| `masterOverride` | S-63 |
| `onEditMasterOverride` | S-63 |
| `onLoadApprovals` | S-59 |
| `onApprove` | S-59 |
| `onRetryHub` | S-49 |
| `onDismissHubRevoked` | S-49 |
| `onSetHubContentViaHub` | S-55 |
| `onAnnouncementNotificationsChanged` | S-56 |
| `onRestoreHubGroups` | S-53 |
| `onForgetHubGroups` | S-53, S-54 |
| `isEnrollingDevice` | S-61 |
| `enrollDeviceError` | S-61 |
| `pendingEnrollmentLink` | DLG-05. Passed by neither host. See risk 8. |
| `onEnrollmentLinkHandled` | DLG-05. Passed by neither host. See risk 8. |
| `onOpenRadioGateway` | S-41 |
| `radioGatewayController` | S-41 |
| `backgroundListenTitle` | S-32 |
| `backgroundListenSubtitle` | S-32 |
| `showHapticsToggle` | S-16 |
| `showBatteryOptimization` | S-34 |
| `showSaveLocation` | S-25 |
| `showEncryption` | S-38 |
| `showTrustedPeers` | S-39 |
| `appIcons` | S-11 |
| `selectedAppIconId` | S-11 |
| `onSelectAppIcon` | S-11 |

### Fields of `FlashSettingsModel` (62)

| Field | Row |
| --- | --- |
| `displayName` | S-02 |
| `deviceNameSyncStatus` | S-02, S-03 |
| `themeMode` | S-04 |
| `dynamicAccent` | S-13 |
| `themePresets` | S-05 |
| `selectedThemePreset` | S-05 |
| `themePresetCatalog` | S-05 |
| `deletableThemePresets` | S-08 |
| `dynamicAccentBlockedBy` | S-13 |
| `chromeGlass` | S-15 |
| `hapticsEnabled` | S-16 |
| `backgroundTransfers` | S-32 |
| `discoveryMode` | S-40 |
| `windowsContextMenu` | S-33 |
| `showWindowsContextMenu` | S-33 |
| `autoDownloadVoice` | S-28 |
| `autoDownloadImage` | S-29 |
| `autoDownloadVideo` | S-30 |
| `autoDownloadFile` | S-31 |
| `ignoringBatteryOptimizations` | S-34 |
| `prioritiseVoiceQuality` | S-35 |
| `smallerVideoForMany` | S-36 |
| `callsRelayOnly` | S-37 |
| `relayAvailable` | S-37 |
| `performanceMode` | S-42 |
| `detectedPerformanceMode` | S-42 |
| `trustedPeerCount` | S-39 |
| `saveLocationLabel` | S-25 |
| `receivedFilesBytes` | S-26 |
| `storageUsageLoading` | S-26 |
| `storageUsageError` | S-26 |
| `clearingReceivedFiles` | S-27 |
| `appVersion` | S-65 |
| `protocolVersion` | S-66 |
| `deviceIdShort` | S-67 |
| `swarmHelpShare` | S-46 |
| `swarmKeepFinishedFiles` | S-47 |
| `swarmEnabled` | S-44 |
| `launchAnimation` | S-17 |
| `uiScale` | S-12 |
| `motionPreference` | S-14 |
| `chatTextScale` | S-23, S-24 |
| `doubleTapReact` | S-22 |
| `quickReactions` | S-21 |
| `sendByEnter` | S-20 |
| `powerSaverEffects` | S-43 |
| `chatListDensity` | S-19 |
| `folderLayout` | S-18 |
| `defaultChatDensity` | S-19 |
| `systemReduceMotion` | S-14 |
| `isEnterpriseEnrolled` | The condition "Enrolled" of S-51 to S-62 |
| `enterpriseHubUrl` | S-51 |
| `enterpriseDepartment` | S-57 |
| `enterpriseRole` | S-58 |
| `enterpriseRootFingerprint` | S-51 |
| `hubStatus` | S-49, S-51 |
| `hubContentViaHub` | S-55 |
| `announcementNotifications` | S-56 |
| `hubSealing` | S-51 |
| `hubRelinkableGroups` | S-53 |
| `orgTrustState` | S-49, S-52 |
| `radioGatewayEnabled` | S-41 |

## Checklist for the rebuild

Tick a line when the new page shows the row, under the same condition, on the right hosts, and its callback still reaches the host.

1. [x] **S-01 Search settings** (Both). Always. **Now:** List, top.
2. [x] **S-02 Display name** (Both). Always. Not tappable, with a lock icon, when `deviceNameSyncStatus` is `ADMIN_LOCKED`. **Now:** List.
3. [x] **S-03 Name sync status** (Both). Only when queued or locked. **Now:** List, under the name.
4. [x] **S-04 Theme** (Both). Always. **Now:** Appearance.
5. [x] **S-05 Theme presets** (Both). `onSelectThemePreset` is not null. Both hosts pass it. **Now:** Appearance > Colours.
6. [x] **S-06 Import theme** (Both). `onImportThemePreset` is not null. The "pick file" button needs `onPickThemeFile`. **Now:** Appearance > Colours.
7. [x] **S-07 Export theme** (Both). `onExportThemePreset` is not null. With no preset selected it shows "Choose a preset to export first". **Now:** Appearance > Colours.
8. [x] **S-08 Delete theme** (Both). `onDeleteThemePreset` is not null, and the selected preset is in `deletableThemePresets` (imported or made here). **Now:** Appearance > Colours.
9. [x] **S-09 New theme from a colour** (Both). `onCreateThemePreset` is not null. It is inside the preset card, so it also needs `onSelectThemePreset`. **Now:** Appearance > Colours.
10. [x] **S-10 Contrast notice** (Both). `themePresetNotice` is not null (the theme's accent was adjusted to stay readable). **Now:** Appearance > Colours.
11. [x] **S-11 App icon** (Android only). `appIcons` is not empty and `onSelectAppIcon` is not null. **Now:** Appearance > App icon.
12. [x] **S-12 Interface size** (Desktop only). `onUiScaleSelected` is not null. **Now:** Appearance.
13. [x] **S-13 Dynamic accent** (Both). Always. Disabled and shown off when `dynamicAccentBlockedBy` is not null. **Now:** Appearance, "Use wallpaper colours".
14. [x] **S-14 Animations** (Both). `onMotionPreferenceSelected` is not null. Disabled when the performance tier is Low or Ultra Low. **Now:** Appearance.
15. [x] **S-15 Translucent chat bars** (Both). `onChromeGlassChanged` is not null. Disabled and shown off in low performance tiers, with reduced motion, or when system transparency is off. **Now:** Appearance, "See-through chat bars".
16. [x] **S-16 Haptics** (Android only). `showHapticsToggle` is true and `onHapticsChanged` is not null. **Now:** Appearance, "Vibrate on actions".
17. [x] **S-17 Launch animation** (Both). Always. **Now:** Appearance.
18. [x] **S-18 Folders** (Desktop only). `onFolderLayoutChanged` is not null. **Now:** Chats.
19. [x] **S-19 Chat list** (Both). `onChatDensityChanged` is not null. **Now:** Chats.
20. [x] **S-20 Enter key** (Both). `onSendByEnterChanged` is not null. **Now:** Chats.
21. [x] **S-21 Quick reactions** (Both). `onQuickReactionsChanged` is not null. **Now:** Chats > Quick reactions.
22. [x] **S-22 Double-tap to react** (Both). `onDoubleTapReactChanged` is not null. **Now:** Chats, "Double-tap for thumbs up".
23. [x] **S-23 Message text size** (Both). `onChatTextScaleChanged` is not null. **Now:** Chats > Message text size.
24. [x] **S-24 Message text preview** (Both). Same as S-23. **Now:** Chats > Message text size.
25. [x] **S-25 Save location** (Both). `showSaveLocation` is true (default). Tappable only when `onPickSaveLocation` is not null. **Now:** Transfers and storage.
26. [x] **S-26 Received files, with Refresh** (Both). Always. "Refresh" is disabled while loading or clearing. **Now:** Transfers and storage > Received files, "Check again".
27. [x] **S-27 Clear received files** (Both). Enabled only for a finished scan with more than 0 bytes and no clear running (`FlashStorageMath.canClearReceivedFiles`, 46-52). **Now:** Transfers and storage > Received files.
28. [x] **S-28 Auto-download voice** (Both). Always. **Now:** Transfers and storage.
29. [x] **S-29 Auto-download images** (Both). Always. **Now:** Transfers and storage.
30. [x] **S-30 Auto-download videos** (Both). Always. **Now:** Transfers and storage.
31. [x] **S-31 Auto-download files** (Both). Always. **Now:** Transfers and storage.
32. [x] **S-32 Background switch** (Both). Always. **Now:** Nearby and connections.
33. [x] **S-33 File Explorer context menu** (Desktop only). `model.showWindowsContextMenu`. Desktop passes `WindowsContextMenuManager.isSupported`, so Windows only. **Now:** Transfers and storage.
34. [x] **S-34 Unrestricted battery** (Android only). `showBatteryOptimization` is true and `onOpenBatterySettings` is not null. **Now:** Nearby and connections, "Run with the screen off".
35. [x] **S-35 Prioritise voice quality** (Both). Always. **Now:** Calls.
36. [x] **S-36 Send smaller video in groups** (Both). Always. **Now:** Calls.
37. [x] **S-37 Calls only through a relay** (Both). `onCallsRelayOnlyChanged` is not null. Enabled only when `relayAvailable` or already on. **Now:** Privacy and security, "Hide my IP address in calls".
38. [x] **S-38 Encryption** (Both). `showEncryption` is true and `onOpenEncryption` is not null. **Now:** Privacy and security, "How Flash protects your chats".
39. [x] **S-39 Trusted peers** (Both). `showTrustedPeers` is true. **Now:** Privacy and security, "Trusted devices".
40. [x] **S-40 Discovery mode** (Both). Always. **Now:** Nearby and connections, "Visible to nearby devices" and "Looking for devices".
41. [x] **S-41 Radio gateway (beta)** (Both). `FlashRadioMath.isGatewayEntryAvailable`: a controller or `onOpenRadioGateway` is passed. **Now:** Nearby and connections, "Handheld radio".
42. [x] **S-42 Performance mode** (Both). Always. **Now:** Appearance.
43. [x] **S-43 Save battery on effects** (Both). `onPowerEffectsChanged` is not null. **Now:** Appearance, "Reduce effects to save battery".
44. [x] **S-44 Group file sharing (swarm, experimental)** (Both). Always. **Now:** Transfers and storage, "Faster group sharing".
45. [x] **S-45 Restart prompt after S-44** (Android only). `onRestartApp` is not null. **Now:** After changing S-44.
46. [x] **S-46 Help share group files** (Both). Always. Disabled when S-44 is off. **Now:** Transfers and storage.
47. [x] **S-47 Keep finished files available for others** (Both). Always. Disabled when S-44 is off. **Now:** Transfers and storage.
48. [x] **S-48 Export logs** (Android only). `onExportLogs` is not null. **Now:** Help and about, "Share a problem report".
49. [x] **S-49 Hub notice card** (Both). `FlashHubStatusMath.banner(hubStatus)` gives a notice, or else `orgTrustBanner(orgTrustState)` does (1210-1211). It does **not** need enrolment: a removed device still sees it. **Now:** Company hub, top.
50. [x] **S-50 Request to join: status card** (Both). `orgJoin.card`, `onOrgCardAction` and `orgLogoFiles` are all not null. Busy while a request runs. **Now:** Company hub.
51. [x] **S-51 Organization hub (enrolled)** (Both). Enrolled. **Now:** Company hub, with "Connection details".
52. [x] **S-52 Colleague trust** (Both). Enrolled and `orgTrustState` is not null. **Now:** Company hub.
53. [x] **S-53 Restore linked groups** (Both). Enrolled, `hubRelinkableGroups` above 0, and both `onRestoreHubGroups` and `onForgetHubGroups` not null (1212). **Now:** Company hub.
54. [x] **S-54 Forget linked groups** (Both). As S-53. **Now:** Company hub, "No thanks".
55. [x] **S-55 Messages through the hub** (Both). Enrolled and `onSetHubContentViaHub` is not null. **Now:** Company hub, "Send messages through the hub".
56. [x] **S-56 Announcement notifications** (Both). Enrolled and `onAnnouncementNotificationsChanged` is not null. **Now:** Notifications, "Company announcements".
57. [x] **S-57 Department** (Both). Enrolled. **Now:** Company hub.
58. [x] **S-58 Role** (Both). Enrolled. **Now:** Company hub.
59. [x] **S-59 Approve admin requests** (Both). Enrolled, and both `onLoadApprovals` and `onApprove` are not null. **Now:** Company hub.
60. [x] **S-60 Disconnect from Organization** (Both). Enrolled. The dialog needs `onDisconnectEnterprise`. If that were null the row would do nothing. **Now:** Company hub, "Leave ...".
61. [x] **S-61 Organization hub, "Enrol" (not enrolled)** (Both). Not enrolled. **Now:** Company hub, "Join with an invitation link".
62. [x] **S-62 Find an organisation** (Both). Not enrolled, `orgJoin.canFind` is true, `onFindOrganisation` is not null (1277). `canFind` is false while a request waits. **Now:** Company hub.
63. [x] **S-63 Organisation list server** (Android only). `masterOverride` and `onEditMasterOverride` are both not null. Shown enrolled or not. **Android debug builds only.** **Now:** Company hub.
64. [x] **S-64 Reset to defaults** (Both). Hidden while searching. Disabled when everything is at its default (`isAtDefaults`, 800-837). **Now:** Help and about, "Reset settings".
65. [x] **S-65 Version** (Both). Always. **Now:** Help and about.
66. [x] **S-66 Protocol** (Both). Always. **Now:** Help and about.
67. [x] **S-67 Device id** (Both). Always. **Now:** Privacy and security.
68. [x] **DLG-01 Reset to defaults**. Opens from: S-64. Condition: Always. **Now opens from:** "Reset settings".
69. [x] **DLG-02 Clear received files**. Opens from: S-27. Condition: Always. **Now opens from:** "Clear received files".
70. [x] **DLG-03 Restart Flash**. Opens from: S-44, S-45, and Reset when it changes S-44. Condition: `onRestartApp` not null. **Now opens from:** after "Faster group sharing" or a reset that changes it.
71. [x] **DLG-04 Import theme**. Opens from: S-06. Condition: `onImportThemePreset` not null. **Now opens from:** Colours, "Import".
72. [x] **DLG-05 Enrol with a link**. Opens from: S-61, S-49 "Enrol again", or `pendingEnrollmentLink`. Condition: None. **Now opens from:** "Join with an invitation link" and "Re-enrol".
73. [x] **DLG-06 Hub details**. Opens from: S-51. Condition: `hubStatus` not null. **Now opens from:** "Connection details".
74. [x] **DLG-07 Hub content notice**. Opens from: S-55 turning on. Condition: None. **Now opens from:** turning on "Send messages through the hub".
75. [x] **DLG-08 Approvals**. Opens from: S-59. Condition: Both callbacks not null. **Now opens from:** "Approve admin requests".
76. [x] **DLG-09 Disconnect**. Opens from: S-60. Condition: `onDisconnectEnterprise` not null. **Now opens from:** "Leave ...".
77. [x] **DLG-10 Organisation list server**. Opens from: S-63. Condition: Debug builds only. Host dialog, `MainActivity.kt:4510-4526`. **Now opens from:** "Organisation list server".
78. [x] **DLG-11 Edit name**. Opens from: S-02. Condition: Host dialog. Save is disabled for a blank or locked name. **Now opens from:** the name row.
79. [x] **DLG-12 Encryption sheet**. Opens from: S-38. Condition: Host sheet. **Now opens from:** "How Flash protects your chats".
80. [x] **DLG-13 Radio gateway screen**. Opens from: S-41. Condition: Replaces the page in place (1014-1021 on Android, `DesktopShell.kt:4867-4874` on desktop). Has its own back handler (93). **Now opens from:** "Handheld radio".
81. [x] **DLG-14 Organisation list and join**. Opens from: S-62, S-50. Condition: Host layer. **Now opens from:** "Find an organisation" and the request card.
82. [x] **DLG-15 Battery exemption request**. Opens from: S-34, and S-32 turning on. Condition: System or phone maker's screen. **Now opens from:** "Run with the screen off", and turning on "Keep running in the background".
83. [x] Reset covers the same list as "What Reset covers", plus the notification switches and company announcements. The desktop fault is fixed.
84. [x] Search finds every row above on every sub-page, with the same words.
85. [x] Search never shows a row that its condition hides.
86. [x] Every item in "Connections between settings" still holds, except those fixed: 8 (Android now disables wallpaper colours), 17 (a hidden device stays hidden) and 19 (the two sub-switches work). "Keep finished files available" now also needs "Help share group files".
87. [x] Every way into Settings still lands in the right place (risk 4). The organisation request now opens Company hub.
