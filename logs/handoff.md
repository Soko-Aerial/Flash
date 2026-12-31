# Flash handoff | 18 December 2026

## 2026-12-31 · Test plan stage 4 done, and two desktop fixes

- **State.** Branch `feature/test-infrastructure`. `dev` on GitHub is at `b6801b7f`, whose build failed (`ERROR-1190`, `1191`); the fixes, and those for `ERROR-1192` to `1194`, are committed here and wait for the owner's approval to push. Stage 4 is done: 276 rules, all covered; 278 since. The hub fix `ERROR-1196` changes the server, so it joins the changes that need the test server first (D-16). Report: §9 of the plan.
- **Desktop.** Dropped files appear in the chat (`ERROR-1187`) and the system's own file windows open (ADR-411). The owner tries both with the Samsung: `DROP-01`, `DLG-01`. `DLG-02` needs a real Windows computer.
- **Server.** `ERROR-1175` and `ERROR-1186` change the hub. Run them on the test server before any deployment (D-16).
- **Verification.** Linux, 2026-12-31: 12,311 tests in 31 modules, 0 failed, 25 skipped (webcam, Windows and picture captures). Coverage is at or above the baseline in every module. `:app:assembleDebug` builds and lint shows no errors.
- **Next.** What is left of stage 5, then stage 6 (state machines, order of events, flaky tests).
- **Open for the owner.** T-2 (coverage targets), T-3, T-4, T-6, T-7, the release number, server-based group calls and the light theme colours.

## 2026-12-28 · Settings rebuilt as short pages (ADR-409)

The owner approved the drawing, asked for a map of every setting and its connections, then the rebuild, then a second check that nothing was lost.

- **Map.** `docs/ui/settings-map.md` follows 67 settings and 15 dialogs from the control to the code that uses it, on both hosts.
- **Rebuild.** Settings is a short list of nine pages on Android and desktop, with search across all of them and the list beside the page in a wide window. Stored keys and values did not change. Layout and rules: `docs/ui/settings-page.md`.
- **New.** Notification switches for messages, message text, calls, transfers and pairing (`FlashNotificationPrefs` on Android, `settings.properties` on desktop).
- **Fixed on the way.** `ERROR-1165` (a hidden device became visible), `ERROR-1166` (automatic downloads from unpaired devices), `ERROR-1167` (two group sharing switches did nothing), `ERROR-1168` (smaller faults).
- **Second check.** All 67 settings and 15 dialogs are present. `FlashSettingsPagesTest` draws every page and fails if one is lost, unreachable or calls the wrong action.

**Verification.** Linux, 2026-12-28, in the `ERROR-1150` namespace. 3,915 tests in the changed modules: 3,909 passed, 6 skipped, 0 failed (`:app` 266, `:desktop` 440, `:ui:chat` 1,224 + 1,114, `:core:swarm` 195 + 176, `:core:discovery` 108 + 170, `:core:engine` 222; JVM + Android host). `:app:assembleDebug` builds. As a control, one switch was removed and another wired to the wrong action: the coverage test named both, and the change was undone. 36 rendered pictures (phone, dark, large text, 320 dp, in an organisation, desktop) were compared with the approved drawing.

**Not done.** No device checks (`SET-01` to `SET-09` in `docs/testing/TEST-BACKLOG.md`).

**Known gaps, closed the same day.** Desktop search effort (`ERROR-1170`), desktop "Automatic" performance (`ERROR-1171`), the tile and tray box that reset the search choice (`ERROR-1169`) and muted chats that still alerted (`ERROR-1172`). See `logs/progress.md`.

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

**Test-infrastructure stream (TQ), updated 2026-12-30.** Stages 0 to 3 are done: 156 of 156 rules covered, tools adopted (`ADR-410`), coverage measured for every module with a baseline and a check (`docs/testing/TESTING.md` §6). T-1 and T-5 are answered. T-2 (coverage targets) waits for the owner. Next is Stage 4, starting with rules for hub sign-in tokens. The machine restarted on 2026-12-29 and cleared `/tmp`; the batch runner for the `ERROR-1150` namespace now lives in `~/.cache/flash-batch/run-batch.sh`.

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

**The next engineering check is the 8 December fix batch.** The team reviewed the source changes but skipped builds and tests at the owner’s request. Earlier passing results cover earlier code. The latest entry, on 11 December, adds a separate LoRa proposal.

Flash now spans local and Hub-based messaging, group sync, resumable file transfers, calls, media playback and an admin console. Recent work covers Android and desktop.

## Where to resume

1. **Check the working tree.** December reviews name `feature/telegram-audit-p1w2-p2`. Confirm the branch, local edits and unpublished commits before resuming. The handoff does not establish the current HEAD.
2. **Verify the fixes when builds are permitted.** Compile and run host tests for `:app`, `:desktop`, `:ui:chat`, `:core:*` and `:webrtc-kmp`. The changes cover transfer notifications, Android field-log findings, everyday use across modules, and group/offline sync. The recorded issues are ERROR-1108 (findings 1–5, including XFERNOTE-04), 1110, 1113, 1114, 1116–1129, 834 and 1092. Close only verified fixes and commit the verified changes when authorised.
3. **Collect missing evidence.** ERROR-1109, 1111, 1112 and 1115 were deliberately left untouched. They need captures from both endpoints or the system. The 5 December audit also reported 15 WebRTC test fixture failures. Recheck strict SDK verification because that audit cited ERROR-1040 again after a November run marked it resolved.

## Test Hub and device checks

The test Hub was updated to `15a1fb12` on 6 December. Delegation #2 replaced the expired one. **Restart the test Hub before 4 January 2027** according to the handoff. Enrol the V760 with a fresh invite and restart or re-enrol the desktops (`HUBDLG-01`).

| Area | Recorded result and follow-up |
| --- | --- |
| Hub v4 | The owner selected the Badge design. The home and related screens passed host checks. Only the earlier home build was installed on the locked V760. Install the updated build in place for `HUBV4-01..13`. |
| Files and chat | Save to Downloads, APK installer opening, the compact folder bar and seven bubble changes passed host checks. Run `FILESAVE-01`, `FOLDERBAR-01`, `BUB-01..12` and `BUB-PERF-01`. |
| Messaging and calls | Name changes, cross-department relay and call CPU adjustments passed host checks. Live checks include `NAME-01..10`, `XDEPT-01..10` and `CALLHW-01..06`. |
| Desktop and startup | Pairing prompts, stale device names and the first-launch database race have host-tested fixes. Follow up with `DPAIR-01`, `DNAME-FLIP-01` and `DBRACE-01`. |
| Overflow menu | The first menu passed host checks. Migration of five more menus remains on hold until `PARITY-OVF-SIGNOFF`. This hold concerns the menu work only. |

Other follow-ups include the remaining Hub group naming fixes (ERROR-1103), interface size and animation settings, and desktop OpenH264 and GPU encoding decisions.

The 5 December V760 session verified basic search and four tabs. The reported 50.0% and 48.7% reductions concern allocated bytes in two host benchmarks. Phone frame measurements still showed 7.76% janky frames. Keep automatic compilation reset disabled on the V760 to preserve its install and data. See `docs/testing/TEST-BACKLOG.md` for the full list.

## Planned work

- **Master roadmap, 7 December.** Android encode-once video (E), a PostgreSQL master server (M) and Cloudflare TURN followed by an SFU (C) were documented only. E0 (`SHENC-01`) needs a device session. M0 inventories can proceed without one. The server split is planned for M2b after server phase M2, with no Rust port planned now. The roadmap lists “push” as on hold. Server changes require test-server validation before formal deployment. Open questions are OD-2, OD-3, OD-4, OD-6 and OD-7. See `docs/plans/FLASH-MASTER-ROADMAP.md` and `docs/plans/IMPLEMENTER-EXPECTATIONS.md`.
- **Meshtastic LoRa, 11 December.** Plan L for SigTrack at sea with a SenseCAP MeshTracker X1 is an uncommitted proposal. The owner can run `MESH-B01..B08` using the stock app. Before coding, resolve OD-L1 on the Meshtastic protocol files and Flash’s licence, obtain a build machine and confirm the planned `v2.4.0` base for a new branch. See `docs/plans/MESHTASTIC-LORA-PLAN.md`.

**Release evidence.** The last public app release explicitly documented here is `v2.3.2` on 24 November. The LoRa branch reference alone does not confirm a public 2.4.0 release.

*Source check · Original handoff lines 3–11, 13–36, 38–68, 82–91, 114 and 152. This summary reflects the supplied record. Live code, devices, deployments and releases were not independently inspected.*
