# Android baseline — 2026-11-03 (Infinix X6882B)

**Status:** MEASURED (baseline only; no code changed for this run).
**Build measured:** Flash **2.1.0**, versionCode **4**, installed 2026-11-02 21:37. This is the release build on the phone, **not** the repository HEAD `ba1aea19`.
**Device:** Infinix X6882B, Android 14 (SDK 34), arm64-v8a, 1080×2460 @ 480 dpi.
**Conditions:** 38 % battery, **AC powered** (battery-drain invalid), 41.9 °C battery, 11 GB free of 107 GB, device awake, screen on.
**Tool:** `adb` (`E:\AndroidDev\SDK\platform-tools\adb.exe`), `am start -W`, `dumpsys meminfo`, `dumpsys gfxinfo`, `top`, `logcat`.

## Results

### Startup

| Run | Launch state | TotalTime | WaitTime |
|---|---|---|---|
| cold 1 | COLD | 3 358 ms | 3 434 ms |
| cold 2 | COLD | 3 035 ms | 3 096 ms |
| cold 3 | COLD | 3 603 ms | 3 688 ms |
| cold 4 | COLD | 3 966 ms | 4 004 ms |
| cold 5 | COLD | 3 899 ms | 3 917 ms |
| warm 1 | HOT | 311 ms | 349 ms |
| warm 2 | HOT | 219 ms | 260 ms |
| warm 3 | HOT | 219 ms | 285 ms |
| warm 4 | HOT | 241 ms | 279 ms |
| warm 5 | HOT | 427 ms | 704 ms |

Cold range **3 035–3 966 ms**; warm range **219–427 ms**.

Logcat for one cold start:

```text
22:40:38.480  Start proc 16906:com.transfer.flash ... MainActivity
22:40:40.201  Choreographer: Skipped 80 frames! The application may be doing too much work on its main thread.
22:40:40.579  ActivityTaskManager: Displayed com.transfer.flash/.MainActivity for user 0: +2s127ms
```

So **first frame = +2 127 ms**, with 80 skipped frames. `am start -W` TotalTime is ~1–2 s longer than the first frame, which matches the intentional ink splash (ADR-080, ~3.45 s) continuing after the activity is displayed. The cold-start number is therefore **perceived startup = splash + engine**, not a raw first-frame cost. Warm start is the honest UI cost.

### Memory

Measured with the Chats tab open, after the app had been running:

| Metric | Value |
|---|---|
| TOTAL PSS | **243 837 KB ≈ 238 MB** |
| TOTAL RSS | 359 188 KB ≈ 351 MB |
| Java Heap | 19 128 KB |
| Native Heap | 28 284 KB |
| Code | 60 508 KB |
| Graphics | **102 116 KB ≈ 100 MB** |
| Views | 8 (Compose) |

After five swipes on Settings: PSS 245 298 KB, RSS 362 644 KB (+1.4 MB PSS). No leak signal in this short window; the absolute number is the concern.

### Scroll jank

Settings tab, `gfxinfo reset`, five full-screen swipes (540 px x, 1900→500 px y, 300 ms):

| Metric | Value |
|---|---|
| Total frames | 234 |
| Janky frames | **10 (4.27 %)** |
| Janky frames (legacy) | **33 (14.10 %)** |
| 50th / 90th / 95th / 99th percentile | 15 / 24 / 32 / 53 ms |
| Missed Vsync | 0 |
| Slow UI thread | 0 |
| Slow bitmap uploads | 0 |

The Chats tab has only five conversations and is not scrollable: a first attempt produced `Total frames rendered: 0`, so it is not a valid sample and is not reported as a result.

### Idle CPU and wake locks

While the app was in the background on the home screen, screen on:

```text
top -n 1 -b -o PID,%CPU,ARGS  ->  15481  3.3  com.transfer.flash
```

Same value at the start and end of a 60 s window (3.3 % of one core; on 8 cores ≈ 0.4 % of total). This is a coarse `top` snapshot, not a `batterystats` measurement.

`dumpsys power` showed **no Flash wake lock**. The four held locks belonged to `AudioIn` (audioserver), Snapchat, WhatsApp and `RILJ_ACK_WL`.

### Battery

**NOT MEASURED.** The phone was on AC power the whole session (`dumpsys battery`: `AC powered: true`). A 1 h screen-off drain run needs the phone unplugged, preferably on wireless adb, and is still owed.

## Interpretation

1. **Cold start is splash-dominated.** First frame is 2.1 s; TotalTime is 3.0–4.0 s. The review's item 6 (release the splash at first composition) is a real UX decision, but it is not simply "engine boot is slow": the 2.1 s first frame and 80 skipped frames also need their own budget. Measure T2F and T2I separately from now on.
2. **Warm start is 219–427 ms**, which is the number to compare with NectarLink's 14–30 ms. There is real room here, but it is a different problem from the splash.
3. **PSS ~238 MB with 100 MB Graphics** is high for a chat list with five rows. It should be compared against a post-scroll and post-image-load fixture before calling it a leak.
4. **Settings scroll is under the 5 % jank budget but legacy jank is 14.1 %** and p99 is 53 ms. A second run on a cooler device is needed; 41.9 °C is warm.
5. **No Flash wake lock** while idle is a good sign; the 3.3 % `top` figure needs a `batterystats`/`dumpsys cpuinfo` cross-check before it is trusted.

## Commands used

```powershell
adb shell am force-stop com.transfer.flash
adb shell am start -W -n com.transfer.flash/.MainActivity
adb shell dumpsys meminfo com.transfer.flash
adb shell dumpsys gfxinfo com.transfer.flash reset
adb shell input swipe 540 1900 540 500 300   # five times
adb shell dumpsys gfxinfo com.transfer.flash
adb shell top -n 1 -b -o PID,%CPU,ARGS
adb shell dumpsys power
adb logcat -d -v time
```

## Owed

- Battery: 1 h screen-off, unplugged/wireless adb, one paired peer, no transfers (`MEAS-BAT-01`).
- Transfer: 1 GiB and 4 GiB, 5 GHz, 0 and 2 pauses, wall time + CPU + peak RSS (`MEAS-XFER-01`).
- Desktop: cold start/T2I, tray/open working set, idle CPU, JFR during 1 GB (`MEAS-DESK-01`).
- Re-run this baseline on a cool device (battery < 35 °C) and on the repository HEAD build.
