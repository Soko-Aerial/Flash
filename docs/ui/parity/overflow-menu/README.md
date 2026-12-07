# Overflow Menu Parity Evidence Directory (`M1` / `UI-079`)

**Status:** **BUILT, PARITY UNPROVEN** (`A9.10` / `TELEGRAM-PARITY-STANDARD.md` §4 — source hints derived, physical device & Desktop side-by-side captures owed).

## Environment Blocker at Authoring Time (2026-12-04)

- **Physical Android device:** None attached via `adb devices -l`; slow-motion 240 fps reference phone capture + `dumpsys gfxinfo` on `org.telegram.messenger` and Flash not executed yet.
- **Frame extraction tool (`ffmpeg`):** Not installed on host (`TELEGRAM-PARITY-STANDARD.md` §2.2 forbids installing without owner confirmation or inventing frame numbers).
- **Local reference sources inspected:**
  - `Telegram-Android` commit `21f7d10` (`ActionBarPopupWindow.java`, `ActionBarMenuSubItem.java`, `ActionBarMenuItem.java`, `AndroidUtilities.java`)
  - `tdesktop` commit `c2d0ad9` (`popup_menu.cpp`, `widgets.style`, `panel_animation.cpp`)

## Standard §4 Tolerance Matrix (`T1–T12`)

| # | Property | Tolerance | Telegram vs Flash Measurement | Status |
|---|---|---|---|---|
| T1 | Final geometry (`width`, `height`, radius, item height, paddings, icon size) | ±1 dp | Source tokens in `geometry.md`; phone `screencap` owed (`PARITY-OVF-01`) | NOT MEASURED |
| T2 | Anchor position relative to `⋮` button | ±2 dp | Source anchor math in `FlashPopupMenuMath`; `screencap` owed (`PARITY-OVF-01`) | NOT MEASURED |
| T3 | Input latency `t_first` | Flash <= Telegram + 1 frame & <= 2 frames | 240 fps capture owed (`PARITY-OVF-02`) | NOT MEASURED |
| T4 | `t_50` and `t_settle` | ±max(16.7 ms, 8%) | Source duration `150 + 16*n` ms (`246`–`294` ms) / `150` ms close; capture owed (`PARITY-OVF-02`) | NOT MEASURED |
| T5 | Overshoot | ±1.5 pp (`<= 0.5%` if none) | Zero overshoot (`DecelerateInterpolator`); capture owed (`PARITY-OVF-02`) | NOT MEASURED |
| T6 | Curve class & RMS error | Same class; RMS <= 3% | Quadratic decelerate tween; `frames.csv` owed (`PARITY-OVF-02`) | NOT MEASURED |
| T7 | Stagger order & per-item offset | Same order; ±8 ms | Top-down `cascade(..., waveLength = 4f)`; capture owed (`PARITY-OVF-02`) | NOT MEASURED |
| T8 | Exit / dismiss (`G2–G5`) | T3–T7 on close & immediate action dispatch | Verified in unit harness that action fires before exit settles; capture owed (`PARITY-OVF-03`) | NOT MEASURED |
| T9 | Interruption (`G6`) & spam | <= 2% frame step jump | Reversal continuity proven mathematically in `FlashPopupMenuMathTest`; capture owed (`PARITY-OVF-04`) | NOT MEASURED |
| T10 | Frame stability (slowest phone + `:benchmark`) | Jank % <= Telegram; `P90 overrun <= 0` | `:benchmark` journey compiles; device run owed (`PARITY-OVF-05`) | NOT MEASURED |
| T11 | Allocation per animation frame | Zero per-frame allocation | All transforms read inside `graphicsLayer` over reusable holder (`FlashPopupMenuWiringTest`); allocation screenshot owed (`PARITY-OVF-05`) | NOT MEASURED |
| T12 | Owner sign-off (side-by-side 1× & 0.25× videos) | Owner marks `PARITY-OVF-SIGNOFF` PASS | Awaits recordings under `E:\FlashWork\parity\overflow-menu\` | NOT MEASURED |

Raw videos (not tracked in git) will be stored under `E:\FlashWork\parity\overflow-menu\` once captured.
