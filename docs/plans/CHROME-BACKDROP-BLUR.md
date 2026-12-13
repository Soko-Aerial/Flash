# Chrome Backdrop Blur Plan (live blur behind the chat header and composer)

Status: **BUILT & HOST-VERIFIED (Phases 0–4 & 6 on `feature/chrome-backdrop-blur`, 2026-12-13; NOT device-verified; Phase 5 vibrancy skipped pending `BLUR-SIGNOFF`)** (written 2026-12-01). Two owner-answer pieces that do not need the blur were built ahead of Phase 1 on 2026-12-05: Android's `chrome_glass` switch (D9 / Q2) and solid bars when Windows "Transparency effects" is off (Q5). Phases 0–4 and 6 are now implemented and host-verified; physical Android & GPU Desktop checks (`BLUR-01..10`, `BLUR-SIGNOFF`, `P1W2-GLASS-02`) are `Status: TODO` in `docs/testing/TEST-BACKLOG.md`.
Unblocks: `P1W2-GLASS-02` (BLOCKED on "the deferred backdrop renderer") and closes the deferral in ADR-380.
Audience: an implementing agent that may be a **less capable model**. Follow this file literally. Do not skip a step,
do not "simplify", and do not mark anything done without its evidence (section 9).
Also binding: `docs/plans/TELEGRAM-PARITY-STANDARD.md` for the look and the frame-stability rows (section 4.6 here).

Owner request (2026-12-01): *"we should plan for this too"* — the live backdrop blur / AGSL material that ADR-380 and
the 2026-12-01 amendment deferred. Messages scrolling under the header and composer should look frosted, like
Telegram's chat blur, without costing frames or battery.

---------------------------------------------------------------------------------------------------

## 0. Rules for the implementing agent (read first)

1. Read `AGENTS.md` §3, §4, §6-§10, §12, §13, §23, §28, §34, §36 and §37; `docs/ui/performance.md`; ADR-377 (viewport
   wash), ADR-379 (motion) and ADR-380 (chrome glass) in `docs/decisions.md`; and this repository's chrome-glass
   design doc (find it with `git grep -ln "ADR-380" docs/ui`).
2. Every Gradle command goes through `tools\flash-gradle.cmd` (never `gradlew`). On this PC set `FLASH_JDK` first
   (`E:\AndroidDev\Gradle\jdks\jetbrains_s_r_o_-21-amd64-windows.2`).
3. **No new dependency without the owner's yes.** Section 3 D1 says when one may be proposed. A dependency also needs
   an entry in `gradle/verification-metadata.xml`, a version at least two weeks old, a licence check and a line in the
   ADR (AGENTS.md §3: "every dependency should have a reason").
4. **Verify every API against current docs before using it (§13).** Compose Multiplatform 1.9.3 graphics layers,
   `RenderEffect`/`BlurEffect`, Android `RenderEffect` (API 31) and `RuntimeShader` (API 33), and Skiko's render API.
   Record each fact with its URL, the date checked and a label (verified / reported / community claim), as
   `docs/migration/ADAPTIVE-UI-PLAN.md` §1.7 does.
5. **Spike code is never merged.** Phase 0's experiments run in a scratch worktree (for example
   `E:\FlashWork\blur-spike`). Only the numbers and the conclusions come back, into `logs/experiments.md`.
6. **Performance is correctness.** A blur that costs frames on the slowest owned phone is a failed phase, even if it
   is beautiful. The budget is in section 5.4.
7. **Never weaken, delete or skip an existing test to get green.** `FlashChromeGlassPolicyTest` and
   `FlashChromeGlassWiringTest` change because the policy gains a mode; every changed assertion is listed with its
   reason in the commit message.
8. **No scope expansion.** Only the header and the composer may blur (D10). Menus, sheets, bubbles and floating
   controls stay as they are. Ideas go under "Proposed follow-ups" in `logs/progress.md`.
9. Stuck for more than two attempts on one problem: write it in `logs/errors.md` as `Status: OPEN` with the exact
   error and what you tried, then stop and report.
10. Record work per AGENTS.md: `logs/progress.md`, `logs/errors.md`, `logs/experiments.md`, `docs/decisions.md`
    (amend ADR-380 and write a new ADR), `docs/testing/TEST-BACKLOG.md` (`BLUR-*`), `logs/handoff.md`.

---------------------------------------------------------------------------------------------------

## 1. Verified current behaviour (facts, with locations; checked 2026-12-01)

| # | Fact | Where |
|---|------|-------|
| F1 | `FlashChromeGlassMode { None, Tint }`. The KDoc says a `Blur` mode existed until 2026-12-01 but drew exactly like Tint, so it was removed "rather than left to imply a blur". | `ui/theme/.../FlashChromeMaterial.kt:59-67` |
| F2 | `FlashChromeGlassPolicy.mode(minimalChrome, ultraLowUi, reduceMotion, userEnabled)` returns `None` if any gate is on or the user turned it off, otherwise `Tint`. `available(...)` (:88) drives the Settings row. `foregroundRatio(tokens, surface, ground, foreground)` (:92) is the WCAG check used by the policy test. | `FlashChromeMaterial.kt:75-101` |
| F3 | Role tokens (surface / rim / hairline alpha): Header 0.88/0.10/0.55, Composer 0.92/0.08/0.45, FloatingControl 0.86/0.12/0.50. | `FlashChromeMaterial.kt:32-56` |
| F4 | `Modifier.flashChromeGlass(role, fallback)` draws `background(fallback.copy(alpha))` plus a 1 px top rim and a bottom hairline in `drawWithCache`. It is applied to exactly `FlashChatHeader` (:113) and `FlashComposer` (:248). Its KDoc says the blur is not shipped because "it would need the content captured into a layer every frame". | `ui/chat/.../FlashChromeGlass.kt:20-52` |
| F5 | Tests: `ui/theme/src/commonTest/.../FlashChromeGlassPolicyTest.kt` and `ui/chat/src/jvmTest/.../FlashChromeGlassWiringTest.kt` (pins the two call sites and keeps security sheets opaque). | as named |
| F6 | Desktop preference: `KEY_CHROME_GLASS = "chrome_glass"`, default `true` (`DesktopSettingsStore.kt:168`), plumbed at `DesktopMain.kt:366` and `DesktopShell.kt:4720, :4855`; `DesktopSettingsWiringTest.kt:74` pins it. | `desktop/src/jvmMain/...` |
| F7 | **RESOLVED 2026-12-05** (Android now stores `chrome_glass` and shows the row; see the ADR-380 amendment). Was: **Android has no stored preference and no Settings row.** `FlashTheme(chromeGlass = true)` is the default (`FlashTheme.kt:116, :150`), and the Settings row only shows when `onChromeGlassChanged != null` (`FlashSettingsScreen.kt:1184-1193`); only the desktop passes it. This is ADR-380's deferral point 2. | `ui/theme/.../FlashTheme.kt`, `ui/chat/.../settings/FlashSettingsScreen.kt` |
| F8 | **ADR-380's main text is stale.** It still describes a `Blur` mode for API 31+ and `supportsAgsl(apiLevel)` for API 33+; the code removed both in `3a10e28a` (2026-12-01) and the ADR was not amended. | `docs/decisions.md:8959-8968` |
| F9 | Messages already scroll **under** the chrome: the content `Box` fills the screen (`FlashConversationScreen.kt:1342-1346`) and the Scaffold's padding reaches the list as `chromePadding` (:1372), used as `contentPadding` (`FlashMessageList.kt:120, :405`). The Scaffold's container colour is the wallpaper ground (:851); the wallpaper pattern is passed to the list (~:1491). | `ui/chat/.../FlashConversationScreen.kt`, `FlashMessageList.kt` |
| F10 | No code anywhere uses `rememberGraphicsLayer`, `RenderEffect`, `BlurEffect` or `RuntimeShader`, and nothing reads Skiko's render API. This is greenfield. | `git grep` on 2026-12-01 |
| F11 | Versions: Kotlin 2.2.10, Compose Multiplatform 1.9.3, Compose BOM 2025.12.00 (Jetpack Compose 1.10.0 on Android), `minSdk = 24`. | `gradle/libs.versions.toml:11, :12, :75`; `app/build.gradle.kts:36` |
| F12 | `gradle/verification-metadata.xml` lists `androidx.graphics:graphics-path` (:1500) but **not** `androidx.graphics:graphics-core` and no blur library. | `gradle/verification-metadata.xml` |
| F13 | Precedents: `FlashMediaHeroMath.fill(frame, …)` fills a reusable holder (allocation-free); ADR-377's outgoing wash is one viewport-anchored shader for the whole list (`FlashBubbleGradientMath`). | `ui/chat/...` |
| F14 | `:benchmark` has a seeded-conversation scroll journey (`FlashBenchmarkJourneys.openAndScrollSeededConversationIfConfigured`). | `benchmark/src/main/java/.../FlashBenchmarkJourneys.kt:68` |
| F15 | Telegram has a chat blur setting (`chatBlurRow`) and a `LiteMode` blur flag that power saving turns off (research T13-T15). | `docs/ui/telegram-customization-research.md` §2 |

Re-verify each row before relying on it.

---------------------------------------------------------------------------------------------------

## 2. Target behaviour (the contract)

1. With "Translucent chat bars" on and a capable device (D5), the chat header and the composer show the messages and
   wallpaper behind them **blurred and tinted**, updating as the list scrolls.
2. On a device that cannot blur cheaply, the same switch gives today's **Tint**. With the switch off, or under reduced
   motion, minimal chrome or the ultra-low tier, the chrome is **opaque** (today's `None`).
3. Text and icons on the chrome stay readable: 4.5:1 for text and 3:1 for icons over **any** backdrop (D6).
4. An idle chat costs nothing extra: no re-recording and no re-blurring while nothing under the chrome changes (D3).
5. Scrolling with the blur on stays within the frame budget of section 5.4 on the slowest owned phone.
6. Password, security and enrolment sheets, menus, bubbles and floating controls never blur and are never captured.
7. Android and desktop both get it, with a desktop software-renderer fallback to Tint.
8. The Settings row exists on **both** hosts, is persisted under the same token `chrome_glass`, and says what this
   device does ("Blurred" / "Tinted on this device" / why it is off).

---------------------------------------------------------------------------------------------------

## 3. Design decisions

D1. **Approach is chosen by measurement in Phase 0, with a preference order.**
    - **A (preferred): no dependency.** Record the content into a Compose `GraphicsLayer` (CMP 1.9.3
      `rememberGraphicsLayer()` / `GraphicsLayer.record { }` / `drawLayer`, verify the names), and draw a second,
      downsampled layer with `renderEffect = BlurEffect(...)` clipped to each chrome's bounds.
    - **B: a maintained KMP backdrop-blur library** (for example Haze, Apache-2.0; verify the licence, its CMP 1.9.3
      compatibility and that it supports both Android and desktop). Allowed only if A fails the section 5.4 budget
      or cannot be made correct, **and** the library's own measurement passes that budget (Q3, answered). It then
      needs F12's verification entry and an ADR with both sets of numbers.
    - **C: platform renderers behind `expect/actual`** (Android `RenderNode` + `android.graphics.RenderEffect`;
      desktop Skia `ImageFilter`). Only if A cannot express something the measurement needs.
    - **D: AGSL / SkSL runtime shader** (Android 33+ `RuntimeShader`, desktop Skia `RuntimeEffect`). Never the base
      blur; only the optional Phase 5 "vibrancy" pass.
    - **E: blur only the wallpaper** (a static pre-blurred ground). Rejected as the product: it is not a backdrop blur.
      Recorded so nobody "solves" the task this way.
D2. **What is captured.** Only the conversation content `Box` (F9): the wallpaper pattern and the message list.
    Nothing drawn after it (the message context menu, reaction flights, send morph, snackbars, sheets, dialogs) is in
    the source. The chrome draws only the part of the blurred copy under its own bounds, sampled with a margin equal
    to the blur radius so the edges do not darken.
D3. **Zero idle cost.** Recording happens inside the content's own draw pass, so it re-records only when the content
    redraws. The blurred copy lives in its **own** layer, separate from the header's animated content, so a typing
    indicator, a presence dot or the composer cursor redraws its own node without re-running the blur. Phase 2 must
    prove this with a counter (section 5.4).
D4. **Downsample before blurring.** Blur a copy scaled to 1/2 or 1/4 (Phase 0 measures which) with the radius scaled
    to match, then scale it back up. Layer memory is bounded by the downsample (record it).
D5. **The policy gains `Blur` back, honestly.**
    `FlashChromeGlassMode { None, Tint, Blur }` and
    `mode(minimalChrome, ultraLowUi, reduceMotion, userEnabled, capability: FlashBlurCapability)`.
    - `None`: exactly today's gates.
    - `Blur`: all of: the user enabled it; the tier is **HIGH** (Q1, answered: MEDIUM is added later only if Phase 4
      measures it inside budget and the owner signs that off); `capability.canBlur` (Android API ≥ 31; desktop on a GPU renderer, not Skiko's software
      renderer; on Windows, "Transparency effects" is on; when it is off the bars are **opaque**, Q5, answered); and no UI power-saver flag is active (if
      `docs/plans/CHAT-CUSTOMIZATION-PORT.md` C12 has landed).
    - Otherwise `Tint`.
    - `FlashBlurCapability` is a plain data class built by each host, so the policy stays pure and testable.
    - The removed-`Blur` KDoc of F1 is replaced, not deleted silently: the new KDoc says why it is back.
D6. **Contrast holds over any backdrop.** A new token per role, `blurSurfaceAlpha`, may be lower than `surfaceAlpha`
    only if `foregroundRatio` still gives ≥ 4.5:1 (text) and ≥ 3:1 (icons) with the ground set to white, black and
    every wallpaper preset's lightest and darkest colour, in light and dark. Blurring cannot lower the worst case,
    so the worst-case ground is the honest test.
D7. **Security.** The capture is in-process and never leaves the app. Security, password and enrolment sheets are
    separate surfaces drawn above the content and are never in the source (D2); the wiring test pins it. A screen
    that sets `FLAG_SECURE` is unaffected.
D8. **Video and other surfaces that a layer cannot capture.** If inline video draws through a `SurfaceView` or
    another surface outside the Compose layer tree, the capture shows a hole (often black) where the video is.
    Phase 0 checks how inline video and the call preview are drawn on each host. If any of them cannot be captured,
    the chrome uses **Tint** while such a surface intersects the chrome's sampling area (a pure function decides
    this from the reported bounds).
D9. **One switch.** The existing "Translucent chat bars" switch covers both Tint and Blur (Q2, answered). Android gains the
    persisted `chrome_glass` key (same token as the desktop) and the Settings row. The subtitle names the result on
    this device.
D10. **Only the header and the composer** (F4). `FloatingControl`, menus (including the M1 overflow menu) and sheets
    stay opaque in this plan.
D11. **ADR-380 is amended** to match the code (F8) and to point to the new ADR for the blur.

---------------------------------------------------------------------------------------------------

## 4. Phases

### Phase 0 - Research, spike and baseline (docs and scratch only)

Steps
1. Verify the APIs (rule 4) and write the facts with URLs and labels into the design doc: the CMP 1.9.3 graphics
   layer API and whether `BlurEffect` works on the desktop (Skiko) and on Android 31+; what happens below API 31;
   Android `RuntimeShader` (33+); how a desktop app knows whether Skiko uses a GPU or the software renderer; how to
   read the Windows "Transparency effects" setting.
2. Check how inline video, voice waveforms and any live camera preview in the chat are drawn on each host (D8).
3. Telegram reference (parity standard §1-§2): with Telegram's chat blur on, capture stills of its header and input
   bar over high-contrast messages and a bright wallpaper; estimate the blur's spread in px, the tint's alpha (sample
   pixels over known colours) and any saturation boost. Capture `dumpsys gfxinfo` while scrolling a long chat with
   blur on and off. Label everything.
4. Baseline Flash with Tint: the seeded-conversation scroll journey (F14) and `dumpsys gfxinfo` on the slowest owned
   phone, and the same scroll on the desktop. Record as `EXP-NNN`.
5. Spike approach A in the scratch worktree: radii 16, 24 and 32 dp at downsample 1/2 and 1/4. For each, measure
   frame time while scrolling, GPU time if available, layer memory, and the record count while idle. Repeat on the
   desktop. Try B only if A fails, and only to measure (rule 3).
6. Write the design section in the chrome-glass design doc ("Backdrop blur 2026-12"), with the chosen approach, the
   numbers, the radius and downsample, the tokens, the deviation register (parity standard §6) and the tests. Mark it
   **DESIGNED**. Amend ADR-380 (D11) and write the new ADR (next free number; check `docs/decisions.md` and
   `logs/streams/*/`, since ADR-381..385 were used on 2026-12-01).

Acceptance: A0.* in section 8.

### Phase 1 - Policy, capability and the preference (no rendering yet)

Steps
1. `FlashChromeMaterial.kt`: add `Blur` with the new KDoc (D5), `FlashBlurCapability`, the new `mode(...)` signature,
   and `blurSurfaceAlpha` per role (D6). Until Phase 3 lands, `flashChromeGlass` treats `Blur` exactly as `Tint`
   **and the policy must not return `Blur` yet**: gate it behind a `const val BLUR_RENDERER_SHIPPED = false` that Phase 3
   flips, with a test pinning the value per phase. This prevents a second "Blur that draws like Tint".
2. Hosts build `FlashBlurCapability`: Android from `Build.VERSION.SDK_INT`; the desktop from the render API and the
   Windows setting found in Phase 0. Pass it through `FlashTheme` like `chromeGlass`.
3. Android: add `chrome_glass` to `FlashSettingsDataStore` (default `true`, same token as desktop), plumb it to
   `FlashTheme(chromeGlass = ...)` in `MainActivity`, and pass `onChromeGlassChanged` so the Settings row shows.
4. `FlashSettingsMath.chromeGlassSubtitle(...)` gains the "Blurred" / "Tinted on this device" / off-reason wording.

Tests
- `FlashChromeGlassPolicyTest`: the full truth table (every gate × capability × tier × preference), including
  "never `Blur` while `BLUR_RENDERER_SHIPPED` is false".
- Contrast: `blurSurfaceAlpha` passes D6's worst-case grounds for every role, light and dark.
- `FlashSettingsDataStoreTest`: `chrome_glass` round-trips and defaults to true.
- A wiring test proves `MainActivity` passes `onChromeGlassChanged` and the stored value into `FlashTheme`.
- Subtitle strings for each state.

Acceptance: A1.* in section 8.

### Phase 2 - Backdrop source and renderer

Steps
1. `ui/chat/.../FlashBackdrop.kt`:
   - `class FlashBackdrop` (remembered per conversation screen) that owns the recorded layer, its size and a debug-only
     record counter.
   - `Modifier.flashBackdropSource(backdrop)`: records the content into the layer inside its own draw pass and then
     draws it normally (D2, D3).
   - `Modifier.flashBackdropBlur(backdrop, radius, downsample)`: draws the region of the blurred, downsampled copy
     under this node's bounds, with the margin of D2.
2. `ui/chat/.../FlashBackdropMath.kt` (pure): `sourceRect(chromeBounds, contentBounds, radiusPx, out)`,
   `downsampledSize(size, factor)`, `scaledRadius(radiusPx, factor)`, and `videoIntersects(chromeBounds, videoBounds)`
   for D8. Fill reusable holders; allocate nothing per frame.
3. Desktop and Android both use the same common code if Phase 0 proved A works on both; otherwise `expect/actual`
   per D1 C, recorded.

Tests
- `FlashBackdropMathTest`: source rect at the top and bottom edges, with insets, at radius 0, with a downsample of 1,
  2 and 4, after a resize, and holder reuse.
- A record-count test (Compose test harness if one runs here; otherwise a device check `BLUR-03` is mandatory):
  after the list settles, 120 frames of a blinking cursor and a typing indicator add **zero** records and zero blur
  passes.

Acceptance: A2.* in section 8.

### Phase 3 - Wire it to the header and composer

Steps
1. `FlashConversationScreen.kt`: create one `FlashBackdrop` per conversation; apply `flashBackdropSource` to the
   content `Box` (F9) and nothing else.
2. `flashChromeGlass(role, fallback, backdrop)`: for `Blur`, draw `flashBackdropBlur` under the `blurSurfaceAlpha`
   tint, then the rim and the hairline as today. `Tint` and `None` are unchanged.
3. Flip `BLUR_RENDERER_SHIPPED` to true and update its test.
4. D8: while a non-capturable surface intersects a chrome's sampling area, that chrome draws `Tint`.

Tests
- Wiring: `flashBackdropSource` is applied exactly once, to the content `Box`; `flashBackdropBlur` is reached only
  through `flashChromeGlass`; `flashChromeGlass` is still called only from `FlashChatHeader` and `FlashComposer`; no
  `BlurEffect`/`renderEffect` appears in any sheet, menu, bubble or security file (extend
  `FlashChromeGlassWiringTest`).
- The D8 switch is tested with the math.

Acceptance: A3.* in section 8.

### Phase 4 - Performance gate and the look review

Steps
1. Add a `:benchmark` journey: the seeded conversation, blur on, scroll down and up for 20 s; and an idle journey
   (chat open, nothing moving, 20 s).
2. Run on the slowest owned phone, a second phone if available, and the desktop: compare with the Phase 0 baseline.
3. Capture Telegram and Flash stills over the same kind of content (parity standard §2) and prepare the side-by-side
   for the owner (`BLUR-SIGNOFF`).

Acceptance: A4.* in section 8.

### Phase 5 - Optional vibrancy pass (only if the Phase 4 sign-off finds the plain blur flat; Q4, answered)

An AGSL (`RuntimeShader`, Android 33+) and SkSL (desktop) pass that adds a slight saturation and noise over the blur,
if Phase 0 showed Telegram does something similar. Same budget, same tests, its own capability flag, `Blur` without
it on API 31-32.

### Phase 6 - Documentation, backlog, release notes

The design doc status, `docs/ui/performance.md` (baseline and after), ADR-380's amendment and the new ADR,
`docs/testing/TEST-BACKLOG.md` (`BLUR-*`, and `P1W2-GLASS-02` changed from BLOCKED to TODO with a pointer here),
`logs/progress.md`, `logs/handoff.md`, `CHANGELOG.md` Unreleased.

---------------------------------------------------------------------------------------------------

## 5. Cross-cutting requirements

### 5.1 Security
D7 and D10. No captured content is written to disk, logged, sent or kept after the screen leaves composition. The
layer is released in `onDispose`.

### 5.2 Accessibility
D6 contrast. TalkBack and keyboard focus are unchanged. Reduced motion keeps `None` (today's rule; not changed here).

### 5.3 Compatibility
UI only. No Room, wire or protocol change. The new Android key defaults to the current behaviour (on).

### 5.4 Performance (measure, do not assume; AGENTS.md §23)
- Scrolling with Blur: P90 frame time and janky-frame % no worse than the Tint baseline + 10 % on the slowest owned
  phone, and Macrobenchmark P90 `frameOverrunMs` ≤ 0. If that fails, the default tier for Blur becomes "none"
  (Tint everywhere) until fixed. Do not ship a slower chat.
- Idle: zero records and zero blur passes after the list settles (Phase 2 test or `BLUR-03`).
- No allocation per frame (parity standard §3.8). Layer memory recorded per device.
- Opening a chat: the time to first frame must not grow by more than 1 frame (measure with the existing startup or
  journey tooling).

### 5.5 How UI is tested here
As `docs/plans/CHAT-BUBBLES-TELEGRAM-UPGRADE.md` §5.5: pure math tests in `commonTest`, source-wiring tests in
`jvmTest` (`FlashMotionWiringTest` style), and Compose UI tests only if the repository has a harness that runs.

### 5.6 Parity (standard rows that apply)
T10 (frame stability), T11 (allocation) and T12 (owner sign-off of the look) apply. T1-T9 do not, because the blur has
no geometry or timing of its own.

---------------------------------------------------------------------------------------------------

## 6. Implementation order and commits

1. `docs(ui): backdrop blur research, spike results and design` (Phase 0, with the ADR-380 amendment)
2. `feat(theme): blur capability, policy mode and Android chat-bar preference` (Phase 1)
3. `feat(ui): backdrop source and blur renderer` (Phase 2)
4. `feat(ui): blur the chat header and composer over the conversation` (Phase 3)
5. `perf(ui): backdrop blur benchmarks` (Phase 4)
6. `feat(ui): vibrancy pass for the chat chrome` (Phase 5, only if approved)
7. `docs: backdrop blur results, backlog, handoff` (Phase 6)

Each commit builds, passes its tests and can be reverted alone.

---------------------------------------------------------------------------------------------------

## 7. TRIPLE CHECK protocol (mandatory before reporting any phase done)

**Pass 1 - Requirements trace.** For each item of section 2 and each decision the phase uses, write the test or
`file:line` that proves it. No proof means not done.

**Pass 2 - Adversarial pass.** Cover these with a test or a named device check, then add **five more** of your own:
fast fling; keyboard opening (the composer moves); search bar or selection bar replacing the header; the message
context menu open; a reaction flight crossing the header; an inline video under the header (D8); a voice message
playing; Aurora/Ember wallpapers and a custom colour; light/dark switch during the palette crossfade; the desktop
window resized, minimised and restored; Android split screen; a chat with 2,000 messages; process restore; the
preference toggled while the chat is open; Windows transparency effects off; the software renderer on the desktop.

**Pass 3 - Independent review.** Re-read `git diff <base>..HEAD` as a stranger's change: `remember` keys; no
allocation in draw lambdas; the layer is released; no captured content escapes; only the two chrome call sites; no
dependency added without the owner's yes; no test weakened; no TODO/FIXME/stub. Then have a second agent review the
diff with only this document and the diff, and fix what it finds. A "looks fine" without line references does not
count.

Before "done", run the section 8 command set and paste the real pass/fail counts into `logs/progress.md`.

---------------------------------------------------------------------------------------------------

## 8. Acceptance criteria (a phase is done only when ALL of its items are true)

### Phase 0
- A0.1 Every API fact has a URL, a date and a label.
- A0.2 The video/surface question (D8) is answered per host.
- A0.3 Baseline and spike numbers are in `EXP-NNN` (radius × downsample × device), including idle record counts.
- A0.4 The chosen approach has its reason; B is proposed only with numbers showing A fails.
- A0.5 The design section is **DESIGNED**; ADR-380 is amended (D11); the new ADR exists.
- A0.6 No product code changed; the spike worktree is not merged.

### Phase 1
- A1.1 The truth table test covers every input combination, including "never `Blur` while the renderer is not
  shipped".
- A1.2 The contrast test passes for every role over the D6 grounds.
- A1.3 Android persists `chrome_glass`, shows the row and feeds `FlashTheme` (tests).
- A1.4 The removed-Blur KDoc is replaced with an honest one.

### Phase 2
- A2.1 `FlashBackdropMathTest` passes the full table, including holder reuse.
- A2.2 Idle record and blur counts are zero after settling (test or `BLUR-03`).
- A2.3 The layer is released on dispose (test or review note with `file:line`).

### Phase 3
- A3.1 The wiring tests of Phase 3 pass; security sheets and bubbles have no blur (test).
- A3.2 D8's switch to Tint is tested.
- A3.3 `BLUR_RENDERER_SHIPPED` is true and pinned.

### Phase 4
- A4.1 Section 5.4 numbers recorded for each device, Blur vs Tint baseline, with PASS/FAIL.
- A4.2 If a device fails the budget, the policy keeps that tier on Tint, and the reason is in the ADR.
- A4.3 The side-by-side stills are ready for `BLUR-SIGNOFF`.

### Phase 6
- A6.1 Docs updated; `BLUR-*` in the backlog; `P1W2-GLASS-02` moved from BLOCKED to TODO with a pointer.
- A6.2 Final forced gate: `:ui:theme:jvmTest`, `:ui:theme:testAndroidHostTest`, `:ui:chat:jvmTest`,
  `:ui:chat:testAndroidHostTest`, `:core:persistence:testAndroidHostTest`, `:app:testDebugUnitTest`,
  `:desktop:jvmTest`, `:app:assembleDebug`, `:desktop:compileKotlinJvm`, `:benchmark` compile and `:app:lintDebug`
  with 0 errors. Counts recorded.

### Global
- G1 No test deleted or weakened; changed assertions listed with reasons.
- G2 No TODO/FIXME/stub in new code.
- G3 The triple check is recorded for each phase.
- G4 No dependency added without the owner's recorded yes.
- G5 Section 5.4 met, or the tier falls back to Tint with the reason recorded.
- G6 Nothing pushed without the owner's instruction.

---------------------------------------------------------------------------------------------------

## 9. Evidence format (in `logs/progress.md`, per phase)

```
Backdrop blur Phase N - <title> - <date>
Commits: <hashes>
Commands run: <exact gradle commands>
Results: <suites / tests / failures / skips per command>
Acceptance: A<N>.1 PASS (test X) ... (one line per criterion)
Triple check: pass1 <notes>; pass2 <5 extra edge cases + tests>; pass3 <reviewer + findings fixed>
Performance: <baseline vs after per device, or "not measured: BLUR-0x">
Not verified: <anything not run, honestly>
```

---------------------------------------------------------------------------------------------------

## 10. Device checks for `docs/testing/TEST-BACKLOG.md` (all `Status: TODO` once built)

| ID | Steps | Pass |
|----|-------|------|
| BLUR-01 | Android 31+ phone, HIGH tier, switch on: scroll a chat with images and text under the header and composer, light and dark. | Frosted blur visible and following the scroll; text on the chrome readable. |
| BLUR-02 | Same on the slowest owned phone: `dumpsys gfxinfo` and the Macrobenchmark scroll journey, Blur vs Tint. | Section 5.4 budget met, or the tier falls back to Tint. |
| BLUR-03 | Chat idle for 20 s with a typing indicator and a blinking cursor; read the debug record counter (or a GPU profile). | Zero records and zero blur passes after settling. |
| BLUR-04 | Android 29 or 30 phone (or an emulator image for the policy only, plus a physical check when available). | Tint, no blur, no crash; the Settings subtitle says "Tinted on this device". |
| BLUR-05 | Inline video and a voice message under the header. | No black hole; the chrome switches to Tint over a non-capturable surface (D8). |
| BLUR-06 | Desktop with a GPU: resize, minimise and restore; 100 % and 150 % OS scale. | Blur follows; no stale frame; no stutter on resize. |
| BLUR-07 | Desktop on the software renderer (or a forced software Skiko mode), and Windows "Transparency effects" off. | Software renderer: Tint. Transparency effects off: opaque bars (Q5). The subtitle explains why. |
| BLUR-08 | Open a security, password or enrolment sheet over a chat. | The sheet is opaque; nothing in it is blurred or shown in the chrome. |
| BLUR-09 | Toggle the switch with the chat open; reduced motion on; ultra-low tier. | None / Tint / Blur as the policy says, immediately. |
| BLUR-10 | Wallpapers Aurora, Ember and a custom colour, light and dark. | Contrast holds; no banding visible at the chosen downsample. |
| BLUR-SIGNOFF | The owner compares the Telegram and Flash stills and a short scroll video. | The owner marks PASS. |

---------------------------------------------------------------------------------------------------

## 11. Owner questions (all ANSWERED 2026-12-01)

The owner accepted every recommendation on 2026-12-01 ("for the decisions do your recommendation"). These are now
decisions; do not re-ask them. The questions are kept so the reasons stay visible (AGENTS.md §27).

- **Q1 ANSWERED.** Blur on MEDIUM too? **HIGH only.** MEDIUM is reconsidered only after Phase 4 measures it inside the
  section 5.4 budget, and then needs the owner's sign-off.
- **Q2 ANSWERED.** One switch or two? **One switch** ("Translucent chat bars"); the device decides Blur vs Tint and the
  subtitle names the result.
- **Q3 ANSWERED.** May a blur library be added? **Prefer no dependency. A library is allowed only if Phase 0 shows
  approach A fails the budget or cannot be made correct, and the library passes the same budget;** both sets of
  numbers go into the ADR and the library into `gradle/verification-metadata.xml`.
- **Q4 ANSWERED.** Vibrancy pass (Phase 5)? **Only if the Phase 4 sign-off finds the plain blur flat compared with
  Telegram.** Otherwise Phase 5 is skipped and recorded as not needed.
- **Q5 ANSWERED.** Windows "Transparency effects" off? **Follow the OS: the chat bars are opaque** (the `None` look),
  not tinted, and the subtitle says why.

## 12. Known risks

- A full-screen recording every scroll frame may cost more than the budget on low-end phones. The downsample and the
  HIGH-only default are the guard; Phase 4 may conclude "Tint only" on some devices, and that is an acceptable result.
- `SurfaceView`-based video cannot be captured (D8). The Tint fallback avoids a black hole but changes the look over
  video.
- The desktop software renderer can make a blur very slow. Detection must be reliable; if it is not, default the
  desktop to Tint and record why.
- ADR-380's text and the code already disagree once (F8). Amend the ADR in the same commit as each policy change.

## 13. Implementation log

### 2026-12-05 — Q2/D9 and Q5 built before Phase 0

- `FlashChromeGlassPolicy.mode/available` gained `systemTransparency` (default true). False gives `None` and the row
  subtitle "Solid while Windows transparency effects are off" (Q5: solid, not tinted).
- The desktop reads `HKCU\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize\EnableTransparency`
  (`DesktopOsTransparency`, polled every 5 s, failures read as on). Label: *reported* (the documented API is WinRT
  `UISettings.AdvancedEffectsEnabled`), *observed* on this PC on 2026-12-05 (`reg query` gave `0x1`). Phase 0 step 1
  should still confirm it against Microsoft's documentation and with the switch toggled (`CHROME-OS-01`).
- Android: `FlashSettingsDataStore.Keys.chromeGlass` (`chrome_glass`, default true), passed to
  `FlashTheme(chromeGlass = ...)`, with the Settings row (Phase 1 step 3 done).
- Not done: `Blur`, `FlashBlurCapability`, `blurSurfaceAlpha` and the "Blurred / Tinted on this device" wording
  (they wait for Phase 0's numbers). Device checks: `CHROME-OS-01`, `CHROME-AND-01`.

## 14. Backdrop blur 2026-12 — Phase 0 results and design (status: **DESIGNED**, 2026-12-13)

Spike numbers: `logs/experiments.md` EXP-148. Decision: ADR-403. ADR-380 is amended (D11).

### 14.1 Verified API facts (rule 4)

| # | Fact | Label | Source / date |
|---|------|-------|---------------|
| V1 | CMP 1.9.3 desktop (`ui-graphics-desktop-1.9.3.jar`) has `GraphicsLayer.record(Density, LayoutDirection, IntSize, block)`, `renderEffect`, `compositingStrategy`, `isReleased`, `DrawScope.drawLayer(layer)`, `rememberGraphicsLayer()` and `LocalGraphicsContext` (`createGraphicsLayer`/`releaseGraphicsLayer`). | **verified** (`javap` on the jars in the Gradle cache) | 2026-12-13 |
| V2 | The Android artefact in the cache (`ui-graphics-android`) exposes the same `GraphicsLayer` surface and `BlurEffect` backed by `android.graphics.RenderEffect`. The app resolves Jetpack Compose 1.10.0 (BOM 2025.12.00). | **verified** (`javap`, cached 1.7.8 AAR; the surface is the same in 1.10) | 2026-12-13 |
| V3 | On desktop `BlurEffect` creates a Skia `ImageFilter.makeBlur(sigmaX, sigmaY, tileMode)`; radius is converted to sigma by `BlurEffect.convertRadiusToSigma`. | **verified** (bytecode) | 2026-12-13 |
| V4 | `android.graphics.RenderEffect.createBlurEffect` is API 31+; `RuntimeShader` / AGSL is API 33+. | **reported** (`https://developer.android.com/reference/android/graphics/RenderEffect`, `https://developer.android.com/develop/ui/views/graphics/agsl`; confirm again before Phase 5) | 2026-12-13 |
| V5 | Below API 31 `BlurEffect` has no platform `RenderEffect` implementation. The policy must not choose `Blur` there (the capability gate does). | **reported** (`https://developer.android.com/reference/kotlin/androidx/compose/ui/graphics/BlurEffect`) | 2026-12-13 |
| V6 | Skiko exposes the active renderer: `ComposeWindow.getRenderApi()` and `SkiaLayer.getRenderApi()` return `org.jetbrains.skiko.GraphicsApi` (`UNKNOWN`, `SOFTWARE_FAST`, `SOFTWARE_COMPAT`, `OPENGL`, `DIRECT3D`, `VULKAN`, `METAL`). Software = `SOFTWARE_*`; `UNKNOWN` is treated as not GPU. | **verified** (`javap` on `ui-desktop-1.9.3.jar` and `skiko-awt-0.9.22.2.jar`) | 2026-12-13 |
| V7 | Windows "Transparency effects" is `Windows.UI.ViewManagement.UISettings.AdvancedEffectsEnabled` (Windows 10 1703+), with an `AdvancedEffectsEnabledChanged` event; the registry value `EnableTransparency` is what the app reads (already built, Q5). | **reported** (`https://learn.microsoft.com/en-us/uwp/api/windows.ui.viewmanagement.uisettings.advancedeffectsenabled`); registry value *observed* 2026-12-05 | 2026-12-13 |
| V8 | A record in a `drawWithContent` modifier re-runs whenever the layer that contains it is re-drawn. A node not wrapped in its own `graphicsLayer` is part of the root layer, so any sibling invalidation (a cursor, a typing dot) re-runs it. | **measured** (EXP-148 finding 1) | 2026-12-13 |

### 14.2 D8 — non-capturable surfaces, per host

- Android chat: inline videos are thumbnails (images). Playback is the full-screen `FlashMediaViewer` over everything (a `TextureView` through `AndroidView` in `ui/platform-shims`), never under the chat header/composer. The call preview is a separate screen (`SurfaceViewRenderer`). **No non-capturable surface is under the chrome today.**
- Desktop chat: `FlashVideoSurface.jvm.kt` draws decoded frames as an `ImageBitmap` with `drawBehind`, so it is capturable anyway.
- Consequence: Phase 3 ships the pure `videoIntersects` rule and tests it, and passes an empty list of non-capturable bounds from the conversation screen. If a future change puts a `SurfaceView` under the chrome it must register its bounds.

### 14.3 Chosen approach and parameters

- **Approach A, common code** in `:ui:chat` (no `expect/actual`, no dependency). `FlashBackdrop` owns the source `GraphicsLayer` and a generation counter; each chrome owns a small blur `GraphicsLayer` (a "slot") re-recorded **only** when the source generation, the sampled rect, the radius or the downsample change.
- **Radius 16 dp, downsample 1/4.** Design point from EXP-148; larger radii only cost more.
- The source `Box` and each chrome bar are separate `graphicsLayer { }` boundaries (V8). The conversation `Box` is therefore wrapped once; the bars wrap themselves inside `flashChromeGlass`.
- Blur needs a GPU renderer: Android API ≥ 31, or a desktop with `GraphicsApi` in `{OPENGL, DIRECT3D, VULKAN, METAL}`. Otherwise `Tint`.

### 14.4 Tokens and contrast (D6)

New `blurSurfaceAlpha`: **Header 0.84, Composer 0.88, FloatingControl unchanged (0.86, never blurred)**. Worst-case grounds: pure black and white plus the existing set. Computed WCAG (worst ground): textSecondary light 5.92 / dark 4.75; textPrimary > 9; `textTertiary` icons light 4.28 / dark 3.71 (≥ 3). The policy test is extended to assert text ≥ 4.5 and icons ≥ 3 at `blurSurfaceAlpha`.
Known preexisting deviation (not changed here): `textLink` on the light header over a pure-black ground is 3.58–3.95:1; real content never reaches pure black under a 0.84–0.88 tint, so this is recorded rather than blocking (`BLUR-10` re-checks on device).

### 14.5 Deviation register

| Deviation from Telegram | Reason |
|---|---|
| No saturation boost / noise | Phase 5 only if `BLUR-SIGNOFF` finds the blur flat (Q4). |
| Tint, not blur, below API 31 and on software renderers | Budget (EXP-148). |
| Telegram stills, device `gfxinfo` and the slowest-phone baseline | **Not captured** (no device allowed in this session). Owed: `BLUR-01..10`, `BLUR-SIGNOFF`. |

### 14.6 Tests planned
`FlashChromeGlassPolicyTest` (truth table), `FlashBackdropMathTest`, `FlashChromeGlassWiringTest` (extended), `FlashBackdropRenderTest` (desktop `ImageComposeScene`: tint vs blur pixels, no darkening at edges, record count after a cursor tick), settings subtitle and host wiring tests.
