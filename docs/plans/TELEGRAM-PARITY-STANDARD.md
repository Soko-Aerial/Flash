# Telegram Parity Standard (how to port or replicate without shoddy work)

Status: **ACTIVE STANDARD** (written 2026-12-01). It is a rulebook, not a feature plan. Nothing is built by it.
Applies to: every plan item marked **PARITY** (Telegram-matched size, motion or responsiveness), and every
"port from Telegram" item in `docs/plans/CHAT-BUBBLES-TELEGRAM-UPGRADE.md`, `docs/plans/CHAT-CUSTOMIZATION-PORT.md`
and `docs/plans/CHROME-BACKDROP-BLUR.md`.
Audience: an implementing agent that may be a **less capable model**. Follow this literally. "It looks the same to
me" is never evidence.

Owner request (2026-12-01): *"add an acceptance criteria so when they port or copy from Telegram they don't do
shoddy work, so we can get the responsiveness and beautiful UI like Telegram."*

---------------------------------------------------------------------------------------------------

## 0. What "parity" means here, and what it never means

1. **Parity = the same feel, measured.** Size, geometry, timing, curve, stagger, interruption, latency and frame
   stability match Telegram within the tolerances of section 4, on the same device, proven by recordings.
2. **Parity never means copying code or assets.** Telegram's clients are GPL-2.0 (Android) and GPL-3.0 (desktop).
   You may **read** their source to understand a mechanism or to find which numbers to measure. You may not copy:
   code, class structure, drawables, 9-patches, icons, animated emoji, sounds, strings, colour palettes or theme
   files. AGENTS.md §34 still applies: Flash's colours, icons, typography and shapes outside the measured item stay
   Flash's own.
3. **Numbers are facts, the measurement is the authority.** A duration, a dp size or a spring stiffness is not
   copyrightable expression. A value read in Telegram's source is only a **hint** that the measurement must confirm.
   The value written into Flash is the **measured** one, expressed as a Flash token, with a KDoc line
   `Parity: measured in EXP-NNN (docs/ui/parity/<item>/)`. Never write "copied from Telegram file X".
4. **Owner exception to "no exact values" (2026-12-01).** Plans that say "write every value from Flash tokens, no
   exact values copied" (for example the bubble plan's rule 4) do **not** apply to items marked PARITY. For PARITY
   items the measured values are the target. For everything else the older rule stands.
5. **Flash rules win over parity** where they conflict. These are deliberate, recorded deviations (section 6):
   reduced motion, the `ultraLowUi`/`minimalChrome` paths, the performance tiers, accessibility (contrast, TalkBack,
   keyboard), and the security exclusions. A deviation is never silent.

---------------------------------------------------------------------------------------------------

## 1. The reference: what to compare against

- **Telegram Android**, the current Play Store release, installed on the **same physical phone** as Flash. Record the
  version name, the phone model, the Android version and the display refresh rate in every evidence entry.
- **Telegram Desktop**, current release, on the same Windows PC, for desktop items.
- Use Telegram's **default** theme and settings (Power Saving off, animations on), unless an item says otherwise.
  Flash runs on the **HIGH** tier for parity captures, with reduce motion off.
- Source reading (hints only): `https://github.com/DrKLO/Telegram` (`TMessagesProj/src/main/java/org/telegram/ui/
  ActionBar/`, `.../ui/Cells/`, `.../ui/Components/`) and `https://github.com/telegramdesktop/tdesktop`. Record the
  file path, branch or commit and the date read. Label each fact **verified** (read in source or official docs and
  confirmed by measurement), **reported** (credible article) or **community claim** (forum, fork). Only verified
  facts may set a target.

---------------------------------------------------------------------------------------------------

## 2. Capture method (mandatory for every PARITY item)

### 2.1 Recordings
1. **Timing capture.** A second phone records the screen in slow motion at **≥ 240 fps**, fixed focus, in a
   steady mount, with the "Show taps" developer option on (so the touch-down frame is visible). Record Telegram and
   Flash with the same mount and lighting. At least **5 repetitions** per app per gesture.
2. **Geometry capture.** `adb shell screencap -p` (still) at the settled state, and `adb shell screenrecord` for a
   pixel-exact pass. Do not use the slow-motion camera for sizes; perspective distorts it.
3. **Desktop.** A screen recorder at the monitor's refresh rate (OBS or the Windows Game Bar), plus screenshots at
   100 % OS scale, then again at 150 %.
4. Raw videos are large binaries: **do not commit them.** Store them under `E:\FlashWork\parity\<item>\` (or another
   owner-approved location) and record each file's path and SHA-256 in the evidence. Commit only the small derived
   data: `docs/ui/parity/<item>/` holds `frames.csv`, `geometry.md` and three to six key-frame PNGs ≤ 200 KB each.

### 2.2 Frame extraction and measurement
1. Check the tools: `ffmpeg -version`. If ffmpeg is missing, ask the owner before installing anything (AGENTS.md
   §3 spirit); do not invent numbers.
2. Extract frames: `ffmpeg -i <rec>.mp4 -vsync 0 frames/%05d.png`. Find frame 0 = the first frame where the tap
   indicator appears (touch-down).
3. For each frame until the element is still for 10 frames, measure the property that moves (visible width and
   height in px, alpha, translation of the first and last item). A script may do it (put it under `tools/parity/`
   as a developer tool, never product code) or it may be done by hand. Write `frames.csv` with
   `ms_since_touch, width_px, height_px, alpha_est, item1_y, itemN_y` (add columns as needed).
4. Derive, as the **median of 5 repetitions**:
   - **t_first**: touch-down to the first changed frame (input latency);
   - **t_50**: touch-down to 50 % of travel;
   - **t_settle**: touch-down to within 1 % of the final value, staying there;
   - **overshoot**: peak beyond the final value in % (0 if none);
   - **curve class**: spring (overshoot or exponential settle) or eased tween (fixed end time, no overshoot). If it
     is a spring, fit damping ratio and stiffness. If it is a tween, fit duration and a cubic-bezier. Record the fit
     error.
   - **stagger**: per-item start offset in ms, and the order (top-down, bottom-up, from the anchor).
5. Never assume a spring. If Telegram uses an eased tween, Flash uses an eased tween with the measured curve. If the
   owner said "springs", the parity target is still **what is measured**, and the evidence says which it is.

### 2.3 Frame-stability capture
1. **Telegram:** `adb shell dumpsys gfxinfo org.telegram.messenger reset`, perform the gesture 20 times, then
   `adb shell dumpsys gfxinfo org.telegram.messenger`. Record "Janky frames" and the 50th/90th/99th percentiles. If
   the command refuses for a release app on this phone, record that and use a Perfetto trace
   (`adb shell perfetto ... -t 20s sched gfx view`) instead.
2. **Flash:** the same `dumpsys gfxinfo com.transfer.flash`, **and** a Macrobenchmark journey in `:benchmark`
   (`FlashBenchmarkJourneys.kt`) with `FrameTimingMetric`: P50/P90/P99 `frameDurationCpuMs` and `frameOverrunMs`.
3. Run on the **slowest owned phone** (the low-end Infinix) **and** a 90/120 Hz phone if one is available. If no
   high-refresh phone is available, record "120 Hz not measured" and add a `PARITY-<ITEM>-120HZ` backlog test.

---------------------------------------------------------------------------------------------------

## 3. Implementation rules for parity work (what "not shoddy" means in code)

1. **No Material default as the end state.** Do not "tweak" an M3 component (`DropdownMenu`, `ModalBottomSheet`,
   `TopAppBar`) to approximate Telegram. M3 owns its animation and its sizing; you cannot reach parity through it.
   Build a Flash component that owns its geometry and motion (§34).
2. **Animate in the draw or layer phase, never through recomposition.** Read animated values only inside
   `Modifier.graphicsLayer { }`, `drawWithContent { }` or `Modifier.layout { }` lambdas. A frame of the animation
   must not recompose the item content. Prove it with a recomposition counter in a test or with the Layout
   Inspector, and record which.
3. **One clock per gesture.** Drive one element's motion from one `Animatable` (or one `Transition`). Derive the
   per-item stagger from that one progress value with a pure function; do not launch one coroutine per item.
4. **Transforms, not layout.** Animate `scaleX/scaleY/alpha/translation/clip`, not `Modifier.size` or padding. A
   size change that re-measures every frame is a failed phase.
5. **Correct transform origin.** The scale origin is the anchor corner (for example the overflow button's corner),
   mirrored in RTL. Measure it from the recordings; do not guess the centre.
6. **Interruptible.** A second tap during the open animation reverses from the **current** value with the current
   velocity (`Animatable.animateTo` keeps velocity). It never jumps to the end and never restarts from zero.
7. **The action never waits for the animation.** When the user picks an item, dispatch the action in the same
   frame as the release; the exit animation runs alongside it.
8. **Zero allocation per frame.** No new `Path`, `Shape`, `Brush`, `AnnotatedString`, list or lambda inside draw or
   layer lambdas. Cache with `remember` or `drawWithCache`. A pure-math helper that fills a reusable holder (as
   `FlashMediaHeroMath.fill(frame, …)` does) is the pattern to follow.
9. **Press feedback within one frame.** The pressed state appears in the frame after touch-down. No ripple that
   waits for a tap to be confirmed.
10. **All values are tokens.** New numbers go into `FlashMotion` / `FlashShapes` / `FlashSpacing` (or a parity
    object inside `:ui:theme`), each with its `Parity: measured in EXP-NNN` KDoc. No literal dp or ms in the
    composable.
11. **Reduced motion and the low tiers have their own path**, tested (section 6).
12. **Both hosts.** Android and desktop each get the parity capture, unless the item is single-host. Desktop adds
    pointer hover, keyboard (Esc, arrow keys, Enter) and the 100 % and 150 % OS scales.

---------------------------------------------------------------------------------------------------

## 4. Tolerances (a PARITY item passes only when every applicable row passes)

All comparisons use the median of 5 repetitions, on the same device, Telegram vs Flash.

| # | Property | Tolerance |
|---|----------|-----------|
| T1 | Final geometry: width, height, corner radius, item height, paddings, icon size, text baseline | ±1 dp (±2 px at xxhdpi) |
| T2 | Anchor position: the popup or element corner relative to its anchor | ±2 dp |
| T3 | Input latency `t_first` | Flash ≤ Telegram + 1 display frame, **and** ≤ 2 display frames absolute |
| T4 | `t_50` and `t_settle` | within ±max(16.7 ms, 8 %) of Telegram |
| T5 | Overshoot | within ±1.5 percentage points; if Telegram has none, Flash ≤ 0.5 % |
| T6 | Curve class | the same class (spring vs tween); fit error of Flash's curve against Telegram's frames ≤ 3 % of travel (RMS) |
| T7 | Stagger | the same order; each item's start offset within ±8 ms |
| T8 | Exit (dismiss) | T3–T7 also apply to the close animation and to each dismiss path |
| T9 | Interruption | reversing mid-animation shows no jump > 2 % of travel between two consecutive frames |
| T10 | Frame stability | 20 cycles on the slowest phone: Flash's janky-frame % ≤ Telegram's, and Macrobenchmark P90 `frameOverrunMs` ≤ 0 during the gesture |
| T11 | Allocation | zero allocation per animation frame (section 3.8), proven by a test or by the allocation tracker with a screenshot of the result |
| T12 | Owner sign-off | the side-by-side video (section 5) is shown to the owner and they mark `PARITY-<ITEM>-SIGNOFF` PASS |

A row that could not be measured is **NOT MEASURED**, never PASS. The item is then "built, parity unproven", and
the backlog test stays TODO.

---------------------------------------------------------------------------------------------------

## 5. Side-by-side evidence (what the owner reviews)

1. One video per gesture: Telegram on the left and Flash on the right, both cut to start at their own touch-down
   frame, played at the same speed, at normal speed and then again at 0.25×. Render it with ffmpeg `hstack`.
2. A still image of both settled states at the same scale, with T1 measurements annotated.
3. The tolerance table filled with numbers and PASS / FAIL / NOT MEASURED per row.
4. The deviation register (section 6) for this item.

Store the videos with the raw recordings (not in git) and record the paths and SHA-256 in `docs/ui/parity/<item>/
README.md`.

---------------------------------------------------------------------------------------------------

## 6. Deviation register (every intentional difference, written down)

Each PARITY item's design doc has a table: **What differs | Why | Who decided | Test that pins it**. Allowed
reasons only:

- **Identity:** Flash colours, icons (`FlashIcons`), typography and the item list itself.
- **Reduced motion:** the open is a fade within `FlashMotion`'s reduced durations, or an instant snap; no scale and
  no stagger. Tested.
- **`ultraLowUi` / LOW tier / `minimalChrome`:** a simpler path named in the plan. Tested.
- **Accessibility:** contrast ≥ 4.5:1 for text and 3:1 for non-text, TalkBack order and roles, keyboard access, font
  scale 200 %, and touch targets ≥ 48 dp. If Telegram is smaller, Flash wins.
- **Security:** a surface that must stay opaque or must not be captured.
- **Owner decision**, with the date.

"It was easier" is not a reason.

---------------------------------------------------------------------------------------------------

## 7. Anti-patterns that fail review immediately

- A tweaked M3 `DropdownMenu`, `DropdownMenuItem` or `ModalBottomSheet` claimed as parity.
- Values "eyeballed", "about the same" or taken from memory.
- A tween used where Telegram springs, or a spring where Telegram tweens.
- A scale from the centre when Telegram grows from the anchor.
- Text that stretches because the whole popup is scaled, when Telegram reveals the background and fades the items
  (or the reverse). Measure which one it is.
- Stagger done with `delay()` in N coroutines.
- `animateDpAsState` on a size, or recomposition every frame.
- An exit animation that blocks the action.
- No interruption handling (spam-tap opens and closes it 10 times and it stutters or jumps).
- "Verified on emulator." Parity is a physical-device claim.
- Parity claimed without the T12 sign-off.

---------------------------------------------------------------------------------------------------

## 8. Required tests for any PARITY item (in addition to the plan's own)

1. **Pure motion math test** (`commonTest`): the progress → per-item alpha/translation/scale function at 0, 0.25,
   0.5, 1 and an overshoot (1.08) and an undershoot (-0.05) value; monotone where it must be, clamped where it must
   be (see `FlashMediaHeroMathTest` for the style).
2. **Geometry test:** the measured tokens equal the values written in `docs/ui/parity/<item>/geometry.md` (one
   assertion per token, so a later "small tweak" fails loudly).
3. **Wiring test** (`jvmTest`, `FlashMotionWiringTest` style): the composable calls the math and reads the progress
   inside `graphicsLayer`/draw lambdas, and the item does not use the M3 component it replaced.
4. **Reduced-motion test:** with reduced motion the open uses the reduced spec (no scale, no stagger).
5. **Interruption test:** the math is continuous when the target flips mid-flight (no step > 2 % between samples).
6. **Macrobenchmark journey** for the gesture (`:benchmark`), compiled; its device run is a backlog test if no
   device is available.

---------------------------------------------------------------------------------------------------

## 9. Evidence block (paste into `logs/progress.md` for every PARITY item)

```
PARITY <item> - <date>
Reference: Telegram <version> on <phone>, Android <n>, <Hz> Hz; Telegram Desktop <version> (if desktop)
Flash: <commit>, tier HIGH, reduce motion off
Recordings: <paths + SHA-256>, 5 reps each, capture fps <n>
Derived: docs/ui/parity/<item>/frames.csv, geometry.md
T1 ... T12: <number vs number, PASS/FAIL/NOT MEASURED> (one line each)
Curve: Telegram <spring d/s | tween ms + bezier>, Flash <same>, fit error <n %>
Deviations: <table reference>
Not verified: <honest list>
```

---------------------------------------------------------------------------------------------------

## 10. Backlog naming

For each PARITY item, add to `docs/testing/TEST-BACKLOG.md`:
`PARITY-<ITEM>-01` (geometry), `-02` (open motion), `-03` (close and each dismiss path), `-04` (interruption and
spam), `-05` (frame stability, low-end phone), `-120HZ` (if not measured), `-DESK` (desktop), and
`-SIGNOFF` (owner review of the side-by-side video). Each has Setup, Steps, Pass (the tolerance rows) and
`Status: TODO`.
