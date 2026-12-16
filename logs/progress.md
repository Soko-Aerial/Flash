# Flash progress | 18 August – 11 December 2026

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
