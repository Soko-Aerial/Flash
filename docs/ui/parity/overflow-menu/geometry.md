# Overflow Menu Geometry & Source-Derived Motion Baseline (`UI-079` / `M1`)

**Status:** SOURCE-DERIVED PROVISIONAL (`NOT MEASURED` on physical phone/desktop captures yet — see `README.md`)  
**Sources inspected (2026-12-04):**
- Telegram Android (`https://github.com/DrKLO/Telegram`, local checkout `21f7d10`):
  - `TMessagesProj/src/main/java/org/telegram/ui/ActionBar/ActionBarPopupWindow.java`
  - `TMessagesProj/src/main/java/org/telegram/ui/ActionBar/ActionBarMenuSubItem.java`
  - `TMessagesProj/src/main/java/org/telegram/ui/ActionBar/ActionBarMenuItem.java`
  - `TMessagesProj/src/main/java/org/telegram/messenger/AndroidUtilities.java` (`cascade`)
- Telegram Desktop (`https://github.com/telegramdesktop/tdesktop`, local checkout `c2d0ad9`):
  - `Telegram/lib_ui/ui/widgets/widgets.style` (`defaultMenu`, `defaultPopupMenu`)
  - `Telegram/lib_ui/ui/widgets/popup_menu.cpp`
  - `Telegram/lib_ui/ui/effects/panel_animation.cpp`

> Per `TELEGRAM-PARITY-STANDARD.md` §0.3 & §4, values below are **verified source hints** used as initial Flash tokens while device 240 fps captures (`ffmpeg` + attached Android device) and Desktop OBS captures (`PARITY-OVF-01..06`, `PARITY-OVF-DESK`, `PARITY-OVF-SIGNOFF`) remain pending.

## Geometry Tokens (`FlashPopupMenuTokens`)

| Token | Value | Reference Source Hint |
|---|---|---|
| `minWidth` | `196.dp` | `ActionBarMenuItem.java:631` (`dp(196)` item minWidth; Desktop `defaultMenu.widthMin` is `156px` at `widgets.style:981`) |
| `maxWidth` | `300.dp` | `tdesktop/widgets.style:982` (`defaultMenu.widthMax = 300px`); clamped further by `windowWidth - windowEdgeInsetTotal` |
| `windowHorizontalMarginTotal` | `40.dp` | `ActionBarMenuItem.java:1030` (`displaySize.x - dp(40)`) |
| `windowEdgeMargin` | `8.dp` | Minimum safe viewport edge inset matching `bgPaddings` / shadow margin |
| `anchorOffsetY` | `4.dp` | Dropdown vertical gap beneath the `⋮` anchor bounds (flipped above anchor when bottom space is insufficient) |
| `cornerRadius` | `12.dp` | `ActionBarPopupWindow.java:551` (`dp(12)` path clip radius; Desktop `defaultPopupMenu.radius = 8px`) |
| `verticalPadding` | `8.dp` | `ActionBarPopupWindow.java:545` (`inset(dp(8), dp(8))`; Desktop `scrollPadding = 8px`) |
| `itemHeight` | `48.dp` | `ActionBarMenuSubItem.java:61,140` (`itemHeight = 48`; meets Flash `>= 48.dp` touch target) |
| `itemMultilineExtraHeight` | `8.dp` | `ActionBarMenuSubItem.java:142` (`dp(itemHeight + 8)` when text wraps at large font scales) |
| `itemHorizontalPadding` | `18.dp` | `ActionBarMenuSubItem.java:97` (`setPadding(dp(18), 0, dp(18), 0)`) |
| `iconSize` | `24.dp` | Standard `ActionBarMenuSubItem` trailing/leading icon size (24 dp) |
| `iconTextGap` | `19.dp` | `ActionBarMenuSubItem.java:230` (`dp(43)` text start offset with `24.dp` icon = `19.dp` gap) |
| `itemSelectorCornerRadius` | `12.dp` | `ActionBarMenuSubItem.java:57` (`selectorRad = 12`) |
| `separatorHeight` | `6.dp` | `ActionBarPopupWindow.java:234` (`gapEndY = gapStartY + dp(6)` separator gap) |
| `shadowElevation` | `8.dp` | Elevated popup surface shadow matching Flash surface hierarchy |

## Motion & Timing Tokens

| Token | Value | Reference Source Hint |
|---|---|---|
| `openBaseDurationMs` | `150` | `ActionBarPopupWindow.java:898` (`150 + 16 * visibleCount`) |
| `openPerItemDurationMs` | `16` | `ActionBarPopupWindow.java:898` (`16 * visibleCount`, capped at `360` ms max) |
| `openMaxDurationMs` | `360` | Safety cap for abnormally long overflow lists |
| `closeDurationMs` | `150` | `ActionBarPopupWindow.java:69,1065-1070` (`dismissAnimationDuration = 150`; matches Desktop `150` ms) |
| `itemStaggerWaveLength` | `4f` | `ActionBarPopupWindow.java:886` + `AndroidUtilities.java:5308` (`cascade(t, idx, count, 4f)`) |
| `itemEnterOffsetY` | `(-6).dp` | `ActionBarPopupWindow.java:887` (`(1f - at) * dp(-6)` downward settle; flipped `+6.dp` when shown above anchor) |
| `itemReboundStrength` | `5f` | Flash deviation requested by the owner on 2026-12-13. The local item offset is multiplied by `1 − 5t⁴`, giving a single return of at most 1.46 dp on a 6 dp entrance. The panel has no overshoot. |
| `closeExitOffsetY` | `(-5).dp` | `ActionBarPopupWindow.java:1068` (`dp(-5)` upward exit drift; flipped `+5.dp` when shown above anchor) |
| `itemPressedScale` | `0.97f` | Immediate single-frame touch-down micro-feedback preserved across Flash menus |
| `openCurve` | Quadratic Decelerate | `ActionBarPopupWindow.java:66` (`DecelerateInterpolator`: `1 - (1 - t)^2`) |
