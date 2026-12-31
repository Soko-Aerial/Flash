# Flash progress | 18 August – 18 December 2026

## 2026-12-31 · Stage 4 of the test plan finished, and a start-up fault found on GitHub

- **GitHub.** Run 52958739484 on `b6801b7f` failed four tests, so lint was skipped. One showed a real fault (`ERROR-1190`): a class could start its background work before all of its fields were set. An unfinished group file could then be missing after a restart, and waiting messages went out five seconds late. The other three were wrong expectations in the tests (`ERROR-1191`).
- **Rules.** The catalogue holds 276, all covered. New since the first part: `HUBC` (16), `CALL-R-007` to `017`, `PTT` (10), `RADIO-R-007` to `018`, `SCRN` (15), `WIRE-R-011`, `LINK-R-012`, `SEC-R-011`, `TRUST-R-012`, `XFER-R-017`, `PERS-R-009` and `010`. Tests of older rules that had never failed were checked with 21 more deliberate faults; all were noticed.
- **Stage 5.** New tests read the encrypted database after a second start, break off a colleague sync at its last step, and take two whole desktop apps through pairing, chat, and a file cut off by a restart. That last one found `ERROR-1192`: Resume failed when the connection had been replaced during the pause. Fixed for Android and desktop.
- **Two more faults, from one test that failed once.** Data that arrived in the instant a wait ended was dropped (`ERROR-1193`), and a radio frame handed over as the link ended could wait for ever (`ERROR-1194`). Both are rare and both are fixed.
- **Stage 6, first part.** Pairing, finding a radio, push-to-talk and the proof of a group key are tested with every event in every state.
- **A run like GitHub's.** Its test command can now be run here on four processors, to find such failures before a push.
- **Verified.** Linux, 2026-12-31: 12,311 tests in 31 modules, 0 failed, 25 skipped (webcam, Windows and picture captures). Coverage is at or above the baseline in every module. The first full run showed `:server:messaging` 0.6 points below its baseline. Two more measurements of the same code were above it: one path there is reached only in some runs (see `TESTING-GAPS.md`). `:app:assembleDebug` builds and lint shows no errors.
- **Remaining.** Stage 5 and later. Device checks: `XRESUME-01` and `GRESTART-01` are new.

## 2026-12-31 · Dropped files in the chat, and the system's file windows on desktop

- **Drop (`ERROR-1187`).** The owner dropped a file into a new chat on the desktop: it was sent, but the desktop chat stayed empty. The window's drop target kept the stand-in for the chats from before the engine was ready. Sending is now `ChatFileSender`, which asks for the chats at every send. With the old behaviour put back, its tests fail for a person and for a group.
- **File windows (ADR-411).** Desktop opened Java's own file window everywhere. It now opens the system's: the XDG portal on Linux, the Explorer window on Windows, Java's as the fallback.
- **Verified.** `:desktop` 473 (12 skipped), `:ui:chat` 1,226, `:ui:platform-shims` 132 (1 skipped), `:server:foundation` 65, no failures. The real KDE window opened, filtered and closed from this code on a hidden screen. `WindowsFileDialogsTest` 6 of 6 in Wine 11.23.
- **Remaining.** `DROP-01`, `DLG-01` and `DLG-02` on real devices. Nothing ran on a real Windows PC.

## 2026-12-31 · Stage 4 of the test plan, first part: 49 rules and the faults they turned up

- **Rules.** `AUTH` (18: hub sign-in, tokens, invites, admin console), `LINK` (11: connections between devices), `WIRE` (10: formats between versions), `GRP-R-016` to `023` (older messages in groups), `SWM-R-016` and `TRUST-R-011` (pairing). The catalogue holds 205. Each new rule has a deliberate fault its tests caught.
- **Formats** (stage 5, first task). The text of chat, group, hub file, pairing, call, push-to-talk, discovery and greeting frames is pinned, and so are the JSON shapes of the hub, admin and master APIs.
- **Found and fixed.** Hub sign-in race (`ERROR-1175`), reconnecting and stopping (`ERROR-1176`, `1178`, `1188`), line breaks (`ERROR-1179`), group file cancels and sharing again (`ERROR-1180`, `1181`), first history request (`ERROR-1184`), long lists in group frames (`ERROR-1185`), a lost tap while pairing (`ERROR-1189`), refusal without a correlation id (`ERROR-1186`). In tests or unused code only: `ERROR-1177`, `1182`, `1183`.
- **GitHub.** Run 52798919949 on `03616f9f` failed two tests (`ERROR-1177`, `1178`), so lint was skipped there.
- **Verified.** Linux, 2026-12-31: 12,122 tests in 31 modules, 0 failed, 25 skipped (webcam, Windows and picture captures). Coverage is at or above the baseline in every module. `:app:assembleDebug` builds and lint shows no errors.
- **Remaining.** Rules for the app's side of the hub, calls, push-to-talk, radio and screen logic. No device checks: `DEVLINK-01`, `PAIRTAP-01`, `HUBAUTH-01`, `LINES-01`, `GHIST-01`, `GJOIN-01`, `GFILE-01`. The server changes need the test server before any deployment (D-16).

## 2026-12-31 · Debug build on the owner's Samsung, and faults left behind by a restart

- **Phone** (SM-G986U1, Android 13). The owner asked for a clean install. Flash 2.2.0 was there only in the Island profile and was signed with another key, so it could not be updated. It was removed with its data and the debug build (2.3.2, code 7, arm64) installed in the main profile only. It starts, and the crash log is empty. No feature check has been done on it.
- **What that build is.** `feature/test-infrastructure` at `03616f9f` plus the uncommitted stage 4 fixes.
- **Restart during a fault run.** The computer restarted overnight and left ten deliberate faults in `:core:enterprise`. They were found before the build and put back from the backup taken just before the run. Nothing with faults was built for the phone, committed or pushed. The fault script now keeps the clean text on disk, puts it back at its next start, and ordinary builds refuse to run until then.

## 2026-12-30 · Owner's answers, coverage for every module, and two relay faults

- **Four rules settled** (T-5). A finished transfer cannot be retried. The admin console answers a fourth pinned announcement with 409; its page reads the code first, so it does not mistake the limit for somebody else's edit. The hub refuses an encoded `?` or `#` in a path. A lost join reply keeps its message. Each rule's tests failed on the old behaviour.
- **Test tools adopted** (T-1, `ADR-410` accepted). Coverage is measured for all 31 modules with tests, only with `-Pcoverage`. Baseline and check: `tools/testing/coverage.py`. Server 92.1% of lines, core 80.7%, screens and hosts 31.4%.
- **Relay client** (`ERROR-1173`). Turning the hub connection off and on twice quickly could close the new session, and an attempt that ended late could leave the app looking connected but unable to send. Found while tracing the CI failure below.
- **Chat tests** (`ERROR-1174`). Three failed on a busy computer because of their stand-in databases, not the app.

**Verification.** Linux, 2026-12-30, in the `ERROR-1150` namespace. Every module's tests: 12,020 run with hardware tests on, 6 failed (four known webcam cases, two of the chat tests above). After the fixes, with `CI=true`, 0 failed. Console Node tests 149 of 149. Without `-Pcoverage` the coverage tasks do not exist, `:app:assembleDebug` builds, and `:app:lintDebug` reports 0 errors and 155 warnings.

**CI.** `dev` at `31edb893` failed on GitHub (run 52781915931): one test of 328 in `:server`, the reconnect storm. The test looked at the session from before the storm. The new test libraries passed dependency verification there. Lint did not run.

**Not done.** No device checks. The two server changes (409 and the refused paths) need the test server before any deployment (D-16).

**Waiting for the owner.** T-2 (coverage targets; proposal in §9 of the plan).

## 2026-12-28 · TQ stage 2: test tools on trial, and a real bug behind a flaky test

- **Trials (`ADR-410`, proposed).** Kotest property tests in `:core:hub-protocol`, Turbine in `:core:enterprise`, Kover in `:core:transfer` and `:server:identity`, PIT in `:server:identity`. All four work. The full report is in §9 of `docs/plans/TESTING-INFRASTRUCTURE-PLAN.md`.
- **`ERROR-1159` was a bug in the app.** Two updates of the transfer list could publish in the wrong order, so a row could keep an old state. Fixed.
- **`ERROR-1160` stays open.** It did not fail in 35 targeted rounds; its message now names what holds the port.
- **New tests** for when a hub sign-in token stops working and for the longest allowed delegation, written for faults that PIT showed no test noticed.

**Verification.** Linux, 2026-12-28. `:core:transfer` 192 + 317, `:core:enterprise` 393 + 262, `:core:hub-protocol` 158 + 150 (JVM + Android host), `:server:identity` 78, `:desktop` 449 (6 skipped): 0 failed. `:app:assembleDebug` builds and `:app:lintDebug` reports 0 errors. GitHub has not built the new libraries yet.

**Waiting for the owner.** T-1 (use the four tools everywhere) and T-5 (A-1 to A-4).

## 2026-12-28 · The four settings that did not fully work

The owner asked to finish the gaps the settings map left open.

- **Hiding keeps the search choice** (`ERROR-1169`). The Settings switch, the Android tile and the desktop tray box all return to the last visible mode, which each host now stores beside the old value.
- **Desktop searches less** (`ERROR-1170`). In that mode it reads announcements every 10 s instead of waking for each one. The power saved is not measured. Android is unchanged.
- **Desktop "Automatic" reads the hardware** (`ERROR-1171`). The installed app also lacked the Java module this needs; it is packaged now.
- **Muted chats are quiet** (`ERROR-1172`) for messages and files on both hosts. Calls and requests to join a group still alert.

**Verification.** Linux, 2026-12-28, in the `ERROR-1150` namespace. 4,794 tests in `:core:discovery`, `:core:persistence`, `:core:messaging`, `:ui:chat` (JVM + Android host), `:desktop` and `:app`: 4,788 passed, 6 skipped, 0 failed. `:app:assembleDebug` builds. Lint must run in its own Gradle call: together with the tests it stops on an undeclared KSP dependency in `:core:persistence`, which is a build-plugin ordering fault and not a lint finding.

**CI.** `dev` at `af152bd4` passed on GitHub (run 52317046572, 16 minutes).

**Not done.** No device checks (`SET-06` to `SET-09`).

## 2026-12-28 · Settings rebuilt as short pages (ADR-409)

The owner approved the drawing, asked for a map of every setting and its connections, then the rebuild, then a second check that nothing was lost.

- **Map.** `docs/ui/settings-map.md` follows 67 settings and 15 dialogs from the control to the code that uses it, on both hosts.
- **Rebuild.** Settings is a short list of nine pages on Android and desktop, with search across all of them and the list beside the page in a wide window. Stored keys and values did not change. Layout and rules: `docs/ui/settings-page.md`.
- **New.** Notification switches for messages, message text, calls, transfers and pairing (`FlashNotificationPrefs` on Android, `settings.properties` on desktop).
- **Fixed on the way.** `ERROR-1165` (a hidden device became visible), `ERROR-1166` (automatic downloads from unpaired devices), `ERROR-1167` (two group sharing switches did nothing), `ERROR-1168` (smaller faults).
- **Second check.** All 67 settings and 15 dialogs are present. `FlashSettingsPagesTest` draws every page and fails if one is lost, unreachable or calls the wrong action.

**Verification.** Linux, 2026-12-28, in the `ERROR-1150` namespace. 3,915 tests in the changed modules: 3,909 passed, 6 skipped, 0 failed (`:app` 266, `:desktop` 440, `:ui:chat` 1,224 + 1,114, `:core:swarm` 195 + 176, `:core:discovery` 108 + 170, `:core:engine` 222; JVM + Android host). `:app:assembleDebug` builds. As a control, one switch was removed and another wired to the wrong action: the coverage test named both, and the change was undone. 36 rendered pictures (phone, dark, large text, 320 dp, in an organisation, desktop) were compared with the approved drawing.

**Not done.** No device checks (`SET-01` to `SET-05` in `docs/testing/TEST-BACKLOG.md`).

**Known gaps, closed the same day.** Desktop search effort (`ERROR-1170`), desktop "Automatic" performance (`ERROR-1171`), the tile and tray box that reset the search choice (`ERROR-1169`) and muted chats that still alerted (`ERROR-1172`). See the entry above.

## 2026-12-28 · Settings page: overlap fixed, redesign proposed

Fixed the theme card overlap (`ERROR-1164`). A UX review of the settings page is done, and a new layout (a short list of pages in place of one long page) is drawn as a proposal on a private design canvas. The owner asked to see the design first: the redesign is **not implemented** and waits for approval. `docs/ui/settings-page.md` still describes the current page. (Superseded the same day: approved and built, see above.)

## 2026-12-28 · Consolidated branch and worktree clean-up

All finished feature work is on `feature/test-infrastructure` (worktree `Flash.worktrees/test-infra`), and local `dev` is fast-forwarded to the same commit. That includes the host hooks, whose own notes asked for the owner before a merge to `dev`; the owner asked for the branches to be brought up to date on 2026-12-28. The owner approved pushing `dev`, and `origin/dev` was fast-forwarded to `0d05281a` the same day. `main` has not moved. CI on that push failed before any test ran (`ERROR-1163`); the workflow fix is on `feature/test-infrastructure`.

**Contains:** the review 2026-12-17 fixes (`fix/review-2026-12-17`), `codex/nearby-linux`, `feature/sigtrack-host-hooks`, `feature/telegram-audit-p1w2-p2` (plan only) and `feature/test-infrastructure`.

**Renumbered on merge (old number to new).** Linux errors 1018, 1019, 1020 to `ERROR-1153`, `1154`, `1155`. Host-hook errors 1100, 1101 to `ERROR-1156`, `1157`. Test-infrastructure errors 1144, 1145, 1146 to `ERROR-1158`, `1159`, `1160`. Meshtastic ADR-401 to `ADR-408`.

**Merge choices.** Nearby keeps `dev`'s multi-address version, which covers the Linux backport. The database recovery lock (`ERROR-1130`) also covers named databases. `flashLibraryVersion` is unchanged: `v2.4.0` is already tagged, so the next number is the owner's (X-01). `tools/build-release.sh` runs Gradle through the project lock.

**Not merged.** `design/register-wip` (marked "not accepted by the owner"). `swarm-batch3-calling-afba35d7` is already on `dev` as `84d1c6a1`.

**Worktrees.** 35 stale registrations pruned (their folders were already gone) and the finished worktrees removed. On the owner's instruction `Flash-kmp` and `session-export-transcript-review` were discarded: their 116 staged files were a separate media-downloader project, identical to a commit on `origin/main`. The `sdk-source` documentation check, a stray debug APK and a voice recording were deleted with the owner's approval. Two worktrees remain: the main folder on `dev`, and `test-infra`. Uncommitted changes from the 35 pruned worktrees are saved only in `~/Projects/FlashWork-saved`, on a USB drive that has dropped out before.

**Branches.** 81 local branches whose work is merged were removed, leaving `main`, `dev`, `feature/test-infrastructure` and `design/register-wip`. Each old tip is kept at `refs/archive/2026-12-28/<branch>`; restore one with `git branch <name> refs/archive/2026-12-28/<name>`. Merged status was judged by patch content, because the 2026-12-16 history rewrite changed every commit id. Remote branches were not touched.

**Verification.** On Linux, 2026-12-28, one Gradle batch at a time in the `ERROR-1150` network namespace. 11,946 Gradle tests across every module with tests: 11,933 passed, 9 skipped, 4 failed. The 4 failures are the `DesktopMediaStackSmokeTest` cases that open this workstation's webcam (`Start video capture for UID usb-0000:02:00.0-1 failed`). They failed the same way on 2026-12-18, the cause is not known, and they have not been confirmed on a machine with a working camera. The console Node tests pass (admin 149, master 34). `:app:assembleDebug` and `:app:lintDebug` pass (0 lint errors, 154 warnings). The Android samples build. `:sample:consumer-desktop` compiles against a throwaway local publication with lenient checksum verification, as in `ERROR-1040`. No device check, release build or deployment was done.

**Found while verifying.** The pairing prompt could show a peer's name from before its rename, a fault in the first SCH-11 fix (`ERROR-1162`, fixed on both hosts). `SwarmInteropTest` timed out although the transfer succeeded, a race in the test (`ERROR-1161`, fixed; six passes in a row alone, then a pass in the full engine suite).

**Next.** Continue the test-infrastructure stream in `Flash.worktrees/test-infra`. Device checks for the merged work are in `docs/testing/TEST-BACKLOG.md` under 2026-12-18 and 2026-12-28.

**Test-infrastructure stream (TQ).** Stage 1 is done (156 rules: 154 covered, 2 ambiguous). Stage 2 waits for owner decisions T-1 (Kover, kotest-property, Turbine, PIT) and T-5 (A-1..A-4 in `docs/testing/BUSINESS-RULES.md`).

## 2026-12-18 · Review 2026-12-17 fixes (branch `fix/review-2026-12-17`)

Branch `fix/review-2026-12-17` from `dev` at `199b9245`. Local only; committed 2026-12-28. No push, deployment or ADB. Works through the 127 findings of the 2026-12-17 review (`/tmp/opencode/flash-review-2026-12-17/CONSOLIDATED.md`) in its suggested order. Decisions are in ADR-407; device checks are `REV-*` in `docs/testing/TEST-BACKLOG.md` (section "2026-12-18 — Review 2026-12-17 fixes").

**Fixed (all ten Highs).** F-01, TP-01 (schema 24→25, `ChunkUnits`), J-01, E1, A-01, F1, CALL-01, CALL-02/X-03 (`sfu1` no longer advertised), TH-01/TH-02, D1/D2.

**Fixed (Mediums and Lows).** F-02..F-05, F-07..F-09, F-11; TP-02, TP-03/ENG-02; J-02..J-05, J-07; SCH-01..SCH-11 (including the SCH-05 ZWNJ rule, SCH-08 IPv6 hosts and SCH-09 malformed org-join text); E2..E4; A-02..A-05, A-07; F2..F7; D3..D11; NET-01; TH-03..TH-06; CALL-03, 04, 06, 07, 09, 10, 11, 13; SRV-01, SRV-02, SRV-04..SRV-08, SRV-03 (visibility before key lookup); M1..M3; L1, L3..L5; MSG-02..MSG-05; ENG-01, ENG-03, ENG-04; SH-01, SH-02; X-02, X-05. A-06 was already gone.

**Not changed, with reason.** F8 and F9 do not apply to the current list code (the entrance check already uses the row's own index; rows read the id set once). F-06 (an async write would race the name loop). D12 (bounds re-resolve per batch already). TH-06's premise was wrong: `isReduceMotionEnabled` is not public in any SDK through 37, so the fix logs the failed lookup once instead of calling it directly.

**Owner decisions.** X-01 release version; C3 ship-or-drop (CALL-02, CALL-05, CALL-08); SRV-09; L7; light-palette visual sign-off; MSG-01 hold policy; TH-07 navigation timing; L8 CSRF across tabs (needs a master migration or a scheme change).

**Deferred pending measurement or devices.** DISC-01 (must keep ERROR-1132 behaviour; `REV-DISC01-01`), ENG-05, L2, SRV-03 pagination (contract change), TP-04/TP-05/L6 (migrations), CALL-12 (desktop visual).

**Build environment.** Flash builds in the `ERROR-1150` namespace could not take the shared Gradle journal lock from another project's idle daemon (`ERROR-1152`). With the owner's authorisation the batch runner now stops that project's daemons only when idle. `DesktopMediaStackSmokeTest` needs the workstation camera and fails when it is busy (environmental).

## 2026-12-16 · Chat customization C6–C12 final clean host check

Branch `feature/chat-customization-c6-c12` based on `dev` at `e3950903`. Last verified code `aadda3c7` (clean cross-module host gate completed 2026-12-14; `0c915cc7` on 2026-12-16 updated only `AGENTS.md`, `logs/handoff.md`, and `logs/progress.md`). Local only. No push, deployment or ADB. The first C6 desktop test discovered a real mobile peer, connected over TLS and exchanged automatic pairing HELLOs. The worker was stopped. No pairing approval or chat or file transfer was observed. See `ERROR-1150` in `logs/errors.md` before running host tests. All later host suites, including this clean pass, used the isolated network described there.

- C6 `d419de41 feat(chat): per-chat wallpaper`
- C7 `700d489d feat(chat-list): comfortable two-line previews`
- C8 `21cdcf6f feat(theme): new theme from a colour`
- C9 `a642dabe feat(chat): local photo wallpaper`
- C10 `b8786824 feat(folders): desktop folder rail and folder icons`
- C11 `20aafa88 feat(chat): suggest this look`
- C12 `aadda3c7 feat(perf): battery-saver effects`

### Final verification

Ran `free -h` before each command and required at least 4 GiB available. One module at a time under the machine lock (`/run/user/1000/flash-gradle.lock`). Each line below follows `./tools/flash-gradle.sh --no-daemon --max-workers=1 -Dkotlin.compiler.execution.strategy=in-process -Pkotlin.compiler.execution.strategy=in-process` in the `ERROR-1150` isolated network namespace.

```text
:core:common:clean :core:common:jvmTest :core:common:testAndroidHostTest
:core:persistence:clean :core:persistence:jvmTest :core:persistence:testAndroidHostTest
:core:messaging:clean :core:messaging:jvmTest :core:messaging:testAndroidHostTest
:core:engine:clean :core:engine:jvmTest :core:engine:testAndroidHostTest
:ui:theme:clean :ui:theme:jvmTest :ui:theme:testAndroidHostTest
:ui:chat:clean :ui:chat:jvmTest :ui:chat:testAndroidHostTest
:desktop:clean :desktop:jvmTest :desktop:compileKotlinJvm
:app:clean :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

Final JUnit XML counts by task in suites/tests/failures/errors/skips order (clean pass on `aadda3c7`; earlier phase runs experienced two intermittent timeouts that passed unchanged on full-suite retries: desktop loopback offer timeout `ERROR-1151` in C9, and `SwarmInteropTest.testSwarmInteropThreeEndpointsOriginDropAndRejoin` tracked in `ERROR-125` during C11):

- `:core:common:jvmTest` 5/22/0/0/0
- `:core:common:testAndroidHostTest` 23/155/0/0/0
- `:core:persistence:jvmTest` 14/95/0/0/0
- `:core:persistence:testAndroidHostTest` 7/79/0/0/0
- `:core:messaging:jvmTest` 51/478/0/0/0
- `:core:messaging:testAndroidHostTest` 59/757/0/0/0
- `:core:engine:jvmTest` 23/197/0/0/1
- `:core:engine:testAndroidHostTest` 14/137/0/0/0
- `:ui:theme:jvmTest` 18/129/0/0/0
- `:ui:theme:testAndroidHostTest` 18/129/0/0/0
- `:ui:chat:jvmTest` 148/1210/0/0/0
- `:ui:chat:testAndroidHostTest` 118/1106/0/0/0
- `:desktop:jvmTest` 68/423/0/0/5
- `:desktop:compileKotlinJvm` BUILD SUCCESSFUL
- `:app:testDebugUnitTest` 36/248/0/0/0
- `:app:assembleDebug` BUILD SUCCESSFUL
- `:app:lintDebug` BUILD SUCCESSFUL
- Total 602/5165/0/0/6, 5159 passed.

Android lint reported 0 errors, 153 warnings and 1 hint. Git diff whitespace check passed (`git diff e3950903..HEAD --check`). No Kotlin or Gradle daemon was left running.

Skipped tests (6 pre-existing environment-gated skips)

- `:core:engine:jvmTest JvmPieceStorageTest.on Windows containment ignores case and accepts a differently spelled partial directory[jvm]`
- `:desktop:jvmTest ChatDbKeyStoreTest.windowsDpapiRoundTripsTheKey[jvm]`
- `:desktop:jvmTest FlashHubWorkspaceRenderTest.renderKeyChangeInActiveConversation[jvm]`
- `:desktop:jvmTest FlashHubWorkspaceRenderTest.renderWorkspaceStates[jvm]`
- `:desktop:jvmTest FlashWorkspaceTabsRenderTest.renderTabs[jvm]`
- `:desktop:jvmTest WindowsContextMenuManagerTest.setContextMenuEnabledCreatesCommandSubkeySuccessfully[jvm]`

### What remains

- This is host verification. `CUST-05`, `CUST-05-TIME`, `CUST-05-SIGNOFF`, `CUST-06` through `CUST-12`, associated visual sign-offs (`CUST-06-SIGNOFF`, `CUST-08-SIGNOFF`, `CUST-09-SIGNOFF`, `CUST-10-SIGNOFF`), and `CUST-PERF-01` remain `Status: TODO` in `docs/testing/TEST-BACKLOG.md`.
- Desktop HEIC/WebP decoding depends on installed ImageIO readers. C9's 50 MP photo heap measurement is a JVM fixture. Android memory and smoothness, OS power/battery observers, physical-device performance, two-device `lk1` suggestion delivery and visual parity remain unverified.
- Next authorized device session should begin with the pending C5 timestamp and visual checks (`CUST-05`, `CUST-05-TIME`, `CUST-05-SIGNOFF`). Use `docs/plans/CHAT-CUSTOMIZATION-PORT.md` §10 for the rest. The default desktop test isolation risk and intermittent loopback timeout are tracked in `ERROR-1150` and `ERROR-1151`.

**Latest code changes · 8 December.** The fixes from four reviews have had source review only. They still need a build and tests. The 11 December entry adds a radio proposal. The most recent public app release recorded here is **v2.3.2**, published on 24 November.

## December 2026

### 11 December · Meshtastic LoRa proposal

Plan L for SigTrack at sea covers positioning, SOS, voice messages and configuration with the SenseCAP MeshTracker X1. ADR-401 is proposed. The ADR-173 amendment allows recorded voice on LoRa mesh only and keeps the KISS restriction.

The plans were uncommitted on `feature/telegram-audit-p1w2-p2`. The proposal has no implementation. Before codec work, resolve licensing question OD-L1 and obtain a build machine. The plan specifies a new branch from `v2.4.0`. Confirm that base before branching. See `docs/plans/MESHTASTIC-LORA-PLAN.md` and checks `MESH-B01..B08`.

### 8 December · Review fixes awaiting verification

The review used HEAD `98232e97`. Source checks covered 27 modified files and one new file. At the owner’s request, no Gradle build or test suite ran. The issues remain open pending verification. The entry reports 19 confirmed defects and lists changes under 20 distinct issue IDs. It does not explain the difference.

| Area | Changes recorded |
| --- | --- |
| Transfers | Corrected stale and replayed notifications, group delivery indicators, Android source identity checks, dismissals and misleading verification badges. |
| Sharing and storage | Bound Android share notes to the selected recipient, clarified batch results and kept failed Windows deletions visible. Added feedback for missing files. |
| Group history | Revised retry accounting, paging, offline deletes, join cutoffs, roster removal, group titles, recipient selection and older-message feedback. |
| Calls and diagnostics | Corrected audio/video timing units, adjusted thermal handling, reduced log noise and changed the WebRTC test fixture. |

**Verification still owed**

- Compile and test `:app`, `:desktop`, `:ui:chat`, `:core:*` and `:webrtc-kmp`. The 5 December audit recorded 15 WebRTC fixture failures and a recurrence of strict SDK verification issue `ERROR-1040`. Earlier passing runs cannot verify the new changes.
- Collect endpoint or system logs for `ERROR-1109`, `ERROR-1111`, `ERROR-1112` and `ERROR-1115`. These four field reports were deliberately left unchanged.
- Track `XFERNOTE-01..04`, `FLOG-02/05/07`, `UXB-02/03/05/06/07/09` and `GSO-01..09`. Update `logs/errors.md` from evidence before closing issues.

### 7 December · Master roadmap

Planning only. Stream E aims to encode outgoing Android video once for all viewers in a group call. Stream M adds a PostgreSQL master server, organisation directory, join requests and a simpler tenant console. Self-hosted deployments retain the stricter console. Stream C starts with Cloudflare TURN and proposes an SFU. Push remains on hold.

- Start with the E0 device baseline (`SHENC-01`) and M0 inventories, which can run independently. M2b splits the server into nine modules after M2. Revisit Rust after the M8 load test. Formal deployment requires a test-server pass.
- Open decisions cover SFU encryption and online capacity (OD-2), domain and server (OD-3), Cloudflare budget (OD-4), SMTP provider (OD-6) and module publication (OD-7). See `docs/plans/FLASH-MASTER-ROADMAP.md` and `docs/plans/IMPLEMENTER-EXPECTATIONS.md`.

### 3–7 December · Product changes

| Date | Recorded outcome | Remaining evidence |
| --- | --- | --- |
| 6–7 Dec | Host checks passed for Hub v4 Badge, the shorter chat folder bar, Save to Downloads and APK installer handling. The home build reached a locked V760. The follow-up screens passed visual review in renders and still need phone testing. | Update in place and check `HUBV4-01..13`, `FOLDERBAR-01` and `FILESAVE-01`. |
| 5 Dec | Host checks passed for desktop pairing and renaming, first-launch database handling, call load controls and interface settings. Hub group naming issue `ERROR-1103` remains partly open. | Check pairing, fresh startup, call load and group titles. Desktop hardware encoding still needs an owner decision. |
| 4 Dec | Seven chat bubble changes and the conversation overflow menu passed host checks. | Run `BUB-01..12` and `BUB-PERF-01`. Five further menu migrations await `PARITY-OVF-SIGNOFF`. |
| 3 Dec | Cross-department relay and device-name synchronisation passed host checks. | Live Hub checks include `XDEPT-01..10` and `NAME-01..10`. |

**Test Hub · 6 December.** Build `15a1fb12` passed health checks. Delegation #2 expires around **4 January 2027**. The log records automatic renewal on restart within two days of expiry. Confirm phone enrolment and desktop reconnection.

**Performance · 5 December.** Host row-construction allocations fell 50.0% for 2,000 standalone messages and 48.7% with 20 albums. On the V760, median initial display took 378.4 ms and full display took 3,762.9 ms. Perfetto lacked the required frame data. A separate run measured 73 janky frames out of 941 (7.76%). Keep compilation reset disabled on the existing installation.

## Earlier milestones

- **November.** Flash released v2.2.0 on 8 November and v2.3.2 on 24 November. All ten published v2.3.2 asset digests matched. Work included the chat redesign, Hub admin console, two-way radio text, desktop restart recovery, media playback and group transfer retries. Late-November changes added history paging, inline replies, themes, folders and motion. Live backdrop blur remained deferred.
- **October.** Android and desktop gained a shared engine, group file distribution, membership controls and Hub services for enrolment, directory sync, messaging and announcements. Server reviews covered access control, mailbox handling and relay limits.
- **September.** Work expanded into Kotlin Multiplatform, desktop chat, adaptive layouts, group calls, push-to-talk, connection recovery and performance tuning.
- **August.** Android work established LAN discovery, peer pairing, WebSocket transfers, pause and resume, modular libraries and the first chat screens.

This condensed log records selected milestones. Consult `docs/testing/TEST-BACKLOG.md` for outstanding checks and the original log for detailed experiments, individual commits and prior decisions.
