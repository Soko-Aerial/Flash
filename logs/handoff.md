# Flash handoff | 11 December 2026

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
