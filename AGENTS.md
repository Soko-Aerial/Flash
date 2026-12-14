# AGENTS.md — Android LAN + Wi‑Fi Direct Transfer App

## 1. Purpose of This File

This file is the persistent operating manual and handoff document for AI coding agents working on this project.

The project owner will intentionally switch between different AI coding assistants and different chat sessions. Therefore, **no AI should assume that conversation history is available**.

An AI entering this repository must be able to understand the project by reading this file and the project documentation/logs alone.

### Core rule
**Never rely on chat memory for project state. Record important decisions, progress, errors, fixes, experiments, and unfinished work in the repository.**

The goal is that a new AI can start a fresh chat, inspect the repository, read `AGENTS.md`, `docs/`, and the progress logs, and continue work without repeating previous mistakes.

---

# 2. Project Goal

Build a reliable Android file-transfer application using:

- LAN networking as the primary transport when appropriate.
- Wi‑Fi Direct as an alternative peer-to-peer transport.
- A shared transfer engine independent of the discovery/transport mechanism.
- Reliable large-file transfers.
- Pause/resume.
- Transfer recovery after interruption.
- Progress, speed, ETA, and transfer history.
- File/folder selection.
- Device discovery and pairing.
- Encrypted communication.
- Integrity verification.
- Background transfer support compatible with modern Android restrictions.

The long-term goal is to create a robust transfer protocol/core that can potentially interoperate with a future Windows/Linux client and, where useful, a Rust implementation.

See the main project specification:

`android-lan-wifi-direct-transfer-app-plan.md`

---

# 3. Primary Development Environment

The Android client is developed in **Android Studio**.

Preferred baseline stack:

- Kotlin
- Jetpack Compose
- Android SDK / modern Android APIs
- Room
- Kotlin Coroutines
- Android NSD for LAN service discovery
- `WifiP2pManager` / Wi‑Fi Direct APIs
- TCP initially for the transfer transport
- TLS for encrypted communication
- BLAKE3 or another explicitly documented cryptographic hash for integrity verification
- Foreground Service where background transfer requirements justify it
- Storage Access Framework for user-selected files/directories

Do not introduce extra frameworks or libraries merely because they are fashionable. Every dependency should have a reason and should be documented.

---

# 4. Mandatory First-Run Procedure for Every AI

Before changing code, the AI **must**:

1. Read this `AGENTS.md` completely or at least all sections relevant to the task.
2. Read the main project plan.
3. Inspect the current Git branch and working tree.
4. Inspect recent commits.
5. Read the latest progress log.
6. Read the latest decision log if the task involves architecture or technology choices.
7. Read recent error/fix entries if the task touches an area with known problems.
8. Inspect the actual current implementation before proposing changes.
9. Check current Android documentation for APIs that may have changed since earlier project work.
10. Avoid repeating an approach documented as failed unless there is a clear reason to retest it.

**For premium chat UI work**, also read:

- `docs/ui/flash-premium-chat-ui-implementation.md`
- `docs/ui/ui-research-index.md`
- The specific component doc for the UI-ID being worked on (must be at least **DESIGNED** before implementation)

### Never do this

- Do not assume a file exists because an earlier AI said it existed.
- Do not assume an API works because an older tutorial says it works.
- Do not assume the project builds because a previous AI claimed it built.
- Do not overwrite a working implementation without understanding why it exists.
- Do not erase logs merely to make the repository cleaner.

---

# 5. Repository Documentation Structure

Maintain a structure similar to:

```text
docs/
├── architecture.md
├── architecture/
│   └── public-api.md
├── audit/                       # Feature inventories, 27-module IF reviews, and remediation records
├── protocol.md
├── android-platform-notes.md
├── security.md
├── decisions.md
├── release-build.md
├── install-linux.md
├── developer-guide/             # Consumer guides, per-module docs, scenarios, and examples
├── migration/                   # KMP & adaptive UI phase docs
├── plans/                       # Roadmaps, Hub readiness, radio, and optimization plans
├── testing/
│   ├── TEST-BACKLOG.md          # Every device test still owed (see §35)
│   └── PROBES.md                # Evidence probe vocabulary + log export header (ADR-087)
├── deploy/
│   ├── HUB-SERVER-DEPLOYMENT.md # Deploy the hub to any server (test and production profiles)
│   └── INVITE-LINKS.md          # HTTPS App Links & universal group/enrol invite deployment
└── ui/                          # Premium chat UI — research-first (see §34)
    ├── flash-premium-chat-ui-implementation.md
    ├── ui-research-index.md
    ├── component-doc-template.md
    ├── performance.md
    └── <component>.md           # One research doc per major component

logs/
├── progress.md
├── errors.md
├── experiments.md
└── handoff.md
```

*(Note: `docs/testing.md`, `docs/performance.md`, `docs/known-issues.md`, and `docs/troubleshooting.md` do not exist as top-level files; device testing lives under `docs/testing/`, UI performance under `docs/ui/performance.md`, and known defects/errors in `logs/errors.md`.)*

**Server source layout (M2b, ADR-400).** The hub server is `:server` (runtime: `Main`, `HubServices`, `KeyTool`, engine) in `server/`, plus library modules `server/<name>/` (`foundation`, `identity`, `directory`, `calls`, `messaging`, `announcements`, `files`, `admin`) with unchanged package names. Which module may depend on which is `docs/plans/MASTER-MULTITENANT-PLAN.md` §6b.2, enforced by `ServerModuleGraphTest`. `:server:test` runs every module's tests; the admin console's assets are in `server/admin/src/main/resources/admin-ui/` and its Node tests in `server/admin/admin-ui-tests/`.

Create missing files when needed.

Do not create unnecessary documentation for trivial changes, but **important work must be recorded**.

---

# 6. Progress Logging — REQUIRED

After meaningful work, update:

`logs/progress.md`

Every entry should answer:

- What was worked on?
- What changed?
- Why was it changed?
- What was verified?
- What remains unfinished?
- What should the next AI do?

Use entries like:

```markdown
## 2026-08-18 — LAN Discovery MVP

### Worked on
Implemented Android NSD service registration and discovery.

### Changed
- Added `LanDiscovery.kt`.
- Added device model used by discovery UI.
- Added lifecycle-safe registration/unregistration.

### Verification
- Tested on two Android phones on the same Wi-Fi network.
- Device A discovered Device B in approximately 2 seconds.
- Repeated discovery after leaving/rejoining the network.

### Problems
- Discovery initially failed after network changes because the NSD listener was not recreated.

### Fix
Recreated discovery state when the network became unavailable and restarted discovery.

### Remaining
- Add pairing.
- Connect to discovered service.

### Next AI
Implement the LAN connection handshake without changing the existing discovery API.
```

### Important
If the AI only made a small change, still record it when it materially affects behavior, architecture, debugging, or future work.

---

# 7. Error and Fix Logging — REQUIRED

Every significant error must be recorded in:

`logs/errors.md`

Do not merely write "fixed Gradle error". Record enough information that another AI can diagnose the same problem quickly.

Use this format:

```markdown
## ERROR-001 — Example: Wi-Fi Direct permission failure

### Date
2026-08-18

### Area
Wi-Fi Direct / Android permissions

### Symptoms
`SecurityException` occurred when attempting peer discovery.

### Environment
- Android version:
- Device:
- Android Studio version:
- Compile SDK:
- Target SDK:

### Error
```text
PASTE_RELEVANT_ERROR_HERE
```

### Root cause
Explain the actual cause, not just the visible exception.

### Failed attempts
1. Attempt A — why it failed.
2. Attempt B — why it failed.

### Working fix
Explain exactly what changed.

### Verification
Explain how the fix was tested.

### Related files
- `app/src/...`
- `docs/...`

### Status
RESOLVED
```

If an error remains unresolved, set:

`Status: OPEN`

Do not mark a problem resolved until it has been tested.

---

# 8. Decision Log — REQUIRED FOR ARCHITECTURAL CHANGES

Record important decisions in:

`docs/decisions.md`

Use Architecture Decision Record style when useful.

Example:

```markdown
## ADR-003 — TCP as the initial transfer transport

### Decision
Use TCP for the first production-capable transfer engine.

### Context
The application needs a reliable transport that can operate over both LAN and Wi‑Fi Direct IP connectivity.

### Alternatives considered
- UDP + custom reliability
- QUIC
- HTTP range-based transfer

### Why TCP was selected
- Mature Android support.
- Reliable ordered delivery.
- Works over both intended network paths.
- Easier to debug during MVP development.

### Revisit when
Reconsider after throughput, latency, CPU, and connection-management benchmarks are available.
```

Do not silently change major architecture. Document the change first or immediately after the change.

---

# 9. Experiment Logging

Networking performance is highly device-dependent. Therefore experiments must be recorded in:

`logs/experiments.md`

Record:

- Phones tested.
- Android versions.
- Wi-Fi chipset/device where known.
- Router/access point.
- Frequency band.
- Channel width where known.
- Connection type.
- File size.
- File type.
- Transfer duration.
- Average speed.
- Peak speed.
- CPU usage if measured.
- Battery/thermal observations.
- Number of parallel streams.
- Chunk size.
- Any anomalies.

Example:

```markdown
## EXP-004 — LAN vs Wi‑Fi Direct throughput

### Devices
Phone A: ...
Phone B: ...

### LAN
Average: 82 MB/s
Peak: 94 MB/s

### Wi‑Fi Direct
Average: 61 MB/s
Peak: 69 MB/s

### Conclusion
LAN was faster on this hardware/configuration. No universal preference should be hard-coded.
```

Never turn one device's benchmark into a universal assumption.

---

# 10. Handoff Document

Maintain:

`logs/handoff.md`

This is the **fastest file for a new AI to read after `AGENTS.md`**.

It should always describe the current state of the project.

Use this structure:

```markdown
# Current Handoff

## Current branch
`dev`

## Last verified build
`<commit hash>`

## Current phase
Phase 2 — Transfer Engine

## Working features
- LAN discovery
- LAN connection
- Basic single-file transfer

## In progress
- Resume support

## Broken
- Wi‑Fi Direct reconnect after group owner change

## Last change
Brief description.

## Last test
Exact test performed and result.

## Known blockers
List only real blockers.

## Recommended next task
One concrete next action.

## Files most relevant to next task
- ...
- ...
```

**Update this file at the end of major work sessions.**

---

# 11. Git Rules

Git history is part of the project's memory.

### Branches

Preferred structure:

```text
main      = stable / known-good
   │
   └── dev = active development
```

For risky features, use a short-lived feature branch when appropriate:

```text
feature/wifi-direct
feature/resume-transfer
feature/pairing
feature/performance
```

### Commit rules

Make focused commits.

Good:

```text
feat(lan): add NSD peer discovery
fix(wifi-direct): handle group removal callback
feat(transfer): add resumable chunk state
perf(transfer): benchmark 8 MB chunk size
```

Avoid:

```text
update stuff
changes
final
working now
```

### Before committing

Run the relevant build/tests.

Do not commit known broken code unless the commit explicitly records experimental/broken status and that is intentional.

---

# 12. Build Verification Rules

Before declaring work complete:

1. Build the relevant Android module.
2. Run unit tests affected by the change.
3. Run lint/static analysis where practical.
4. Install/run on an actual Android device for network features.
5. Verify logs for warnings/errors.
6. Record the result in `logs/progress.md`.

For LAN and Wi‑Fi Direct networking, emulator-only testing is insufficient for final verification.

---

# 13. Android Platform Verification Rule

Android networking APIs and restrictions change over time.

When working with:

- Wi‑Fi Direct
- Wi‑Fi/network permissions
- NSD
- foreground services
- background execution
- notifications
- storage permissions
- scoped storage
- TLS/network security

verify the behavior against current **official Android Developers documentation** when the answer could have changed.

Do not blindly trust an old Stack Overflow answer, blog post, or tutorial.

Record important platform discoveries in:

`docs/android-platform-notes.md`

Include:

- Android version.
- API level.
- API/permission involved.
- Official documentation source.
- Actual project implication.

For **desktop / Compose Multiplatform** platform facts, record them in the plan or doc that depends on
them together with the URL and the date checked — `docs/migration/ADAPTIVE-UI-PLAN.md` §1.7 is the
worked example (including the rule that a source must be marked *verified*, *reported* or *community
claim*).

**Search helper (developer tool, not product code):**

```bash
python tools/tavily_search.py "<query>"
python tools/tavily_search.py --domains=kotlinlang.org,developer.android.com "<query>"
```

Key resolution: `TAVILY_API_KEY`, `--key`, or the git-ignored `tools/.tavily_api_key`. Never commit the
key, and never make product code depend on this tool. A search result is context, not evidence about
this app — measure when the two can disagree.

---

# 14. LAN Discovery Rules

Use Android's Network Service Discovery (NSD/mDNS) for the LAN discovery layer unless a documented reason requires another mechanism.

Discovery should not be tightly coupled to the transfer implementation.

Conceptually:

```text
LanDiscovery
    ↓
DiscoveredDevice
    ↓
ConnectionManager
    ↓
TransferSession
```

Do not make the transfer engine depend directly on NSD classes.

---

# 15. Wi‑Fi Direct Rules

Wi‑Fi Direct is a transport/discovery path, not a separate file-transfer engine.

The intended flow is:

```text
WifiP2pManager
      ↓
P2P discovery / connection
      ↓
IP connectivity
      ↓
ConnectionManager
      ↓
Shared Transfer Engine
```

Important:

- Handle Android permission requirements correctly for the target API level.
- Handle location/services requirements where applicable to the OS version/device.
- Handle peer discovery callbacks.
- Handle group creation/removal.
- Handle connection state changes.
- Do not assume the same device always becomes the group owner.
- Do not assume the same IP behavior across every Android version/device.
- Test on physical phones.

Document device-specific behavior in `logs/experiments.md` rather than hard-coding assumptions.

---

# 16. Transport Abstraction

The transfer engine must not care whether the underlying connection came from LAN or Wi‑Fi Direct.

Use an abstraction conceptually similar to:

```kotlin
interface PeerTransport {
    val type: TransportType
    suspend fun connect(peer: Peer): Connection
    suspend fun disconnect()
}
```

Possible transport types:

```text
LAN
WIFI_DIRECT
```

Later additions could include other transports, but do not build them until needed.

---

# 17. Transfer Protocol Rules

The protocol must be explicitly documented in:

`docs/protocol.md`

At minimum document:

- Protocol version.
- Handshake.
- Device identification.
- Pairing/authentication.
- File metadata.
- Transfer IDs.
- Chunk numbering.
- Chunk sizes.
- Resume state.
- Checksums/hashes.
- Error responses.
- Cancellation.
- Completion.
- Compatibility rules.

Do not let the wire protocol emerge accidentally from ad-hoc Kotlin method calls.

---

# 18. Large File and Resume Rules

The application must be designed for transfers larger than normal phone photos/videos.

Never keep an entire large file in RAM.

Use streaming I/O.

Track transfer state persistently.

A transfer should be resumable after:

- App restart.
- Connection loss.
- Wi-Fi switch.
- Temporary peer unavailability.
- Process restart when platform constraints permit recovery.

A resumed transfer must validate that the source/destination file identity still corresponds to the previous transfer.

---

# 19. Security Rules

Security is part of the architecture, not a later cosmetic feature.

Minimum goals:

- Authenticated peer connection.
- Encrypted transfer channel.
- No unauthenticated arbitrary file writes.
- User approval before accepting a new peer.
- Secure handling of trust/pairing state.
- Validation of received metadata.
- Safe destination paths.
- Protection against path traversal.
- File integrity verification.

Never disable TLS or certificate/identity validation permanently just because development is easier without it.

If a development-only bypass is necessary, mark it loudly and track it as a technical debt item.

---

# 20. Storage Rules

Use Android's supported storage APIs.

Do not assume unrestricted filesystem access.

Where the user chooses files or directories, prefer the appropriate Storage Access Framework APIs.

Never hard-code private or device-specific storage paths.

---

# 21. Background Transfer Rules

Do not assume a normal Android Activity/process can safely perform long-running transfers in the background.

Background transfer design must account for modern Android execution limits.

When using foreground services:

- Declare the correct service type.
- Declare required permissions.
- Provide the required notification.
- Handle modern Android foreground-service restrictions.
- Verify behavior on the target Android versions.

Important: Android platform limits can change. Check current official documentation before changing service behavior.

Do not claim "background transfer is fully supported" unless tested on actual supported Android versions.

---

# 22. UI Rules

The UI should remain simple, fast, and understandable.

**Premium messaging UI** follows additional rules in **§34 Premium Chat UI**. When chat UI work conflicts with this section's simplicity guidance, §34 governs chat-specific components; this section still governs transfer/LAN MVP screens until integrated.

Primary flows:

```text
Home
├── Send
├── Receive
├── Nearby Devices
└── Transfers
```

Transfer UI should show:

- File name.
- File count.
- Total size.
- Bytes transferred.
- Percentage.
- Current speed.
- Average speed where useful.
- ETA.
- Connection type.
- Pause/resume state.
- Error/retry state.

Do not put protocol/debug details in the normal user interface.

Technical diagnostics belong in logs/debug screens.

---

# 23. Performance Rules

Do not optimize based on intuition alone.

Measure first.

Benchmark:

- Different file sizes.
- Different chunk sizes.
- One vs multiple streams.
- LAN vs Wi‑Fi Direct.
- 2.4 GHz vs 5 GHz where available.
- Different phones.
- Slow vs fast storage.
- CPU load.
- Thermal throttling.

Always distinguish:

```text
network-limited
storage-limited
CPU-limited
TLS-limited
hashing-limited
protocol-limited
```

Do not assume the network is the bottleneck.

---

# 24. Debug Logging Rules

Use structured logs.

Recommended tags:

```text
DISCOVERY
LAN
WIFI_DIRECT
CONNECTION
PAIRING
TLS
TRANSFER
CHUNK
STORAGE
DATABASE
SERVICE
PERFORMANCE
PROBE        (evidence probes, docs/testing/PROBES.md)
```

Good:

```text
TRANSFER: transferId=1234 chunk=42 bytes=8388608 durationMs=174 speedMbps=385
```

Bad:

```text
it worked
```

Never log:

- Private keys.
- Passwords.
- Authentication secrets.
- Sensitive user data unnecessarily.

---

# 25. When Fixing Bugs

A bug-fix cycle should be:

```text
Observe
   ↓
Reproduce
   ↓
Capture evidence
   ↓
Identify root cause
   ↓
Make smallest reasonable fix
   ↓
Test
   ↓
Record result
   ↓
Commit
```

Do not immediately rewrite an entire subsystem because of one error.

Before changing architecture, determine whether the issue is:

- lifecycle-related
- permission-related
- API misuse
- race condition
- state-management error
- networking problem
- device-specific behavior
- build/dependency issue
- actual architectural limitation

---

# 26. Failed Approaches Must Be Preserved

When an approach fails, document it.

Example:

```markdown
## Failed approach — UDP as the initial transfer transport

### Why attempted
Expected lower overhead.

### Why rejected
Reliable ordering, retransmission, congestion control, and resume behavior significantly increased protocol complexity for the initial implementation.

### Revisit condition
Consider only after the TCP baseline has been thoroughly benchmarked.
```

A future AI must be able to see this and avoid repeating the same experiment without a new reason.

---

# 27. AI Must Not Delete Contextual Documentation

Do not delete:

- old error reports
- previous benchmarks
- failed experiments
- architecture decisions
- handoff notes
- useful debugging information

Instead, mark items as:

```text
RESOLVED
SUPERSEDED
OBSOLETE
```

and explain why.

The project documentation is deliberately a historical memory of the development process.

---

# 28. Session-End Procedure

At the end of a meaningful coding session, the AI should:

1. Verify the project state.
2. Run relevant tests/builds.
3. Update `logs/progress.md`.
4. Update `logs/errors.md` for any new issues.
5. Update `docs/decisions.md` for architectural decisions.
6. Update `logs/experiments.md` for benchmarks/experiments.
7. Update `logs/handoff.md` with the exact stopping point.
8. Add every test this work still owes to `docs/testing/TEST-BACKLOG.md` (§35).
9. Commit the work when appropriate.
10. Record the commit hash in the handoff if available.

The next AI should be able to continue immediately.

---

# 29. Current Project Status

This section must be updated by the AI as implementation progresses.

## Current Phase

**2026-12-14 — C12 — Reduce visual effects with the system battery saver or below 15%** Local host results in logs/handoff.md. CUST-12 and parity remain open.

**2026-12-14 — C11 — Suggest a chat look to a trusted direct peer and choose whether to apply it** Local host results in logs/handoff.md. CUST-11 and parity remain open.

**2026-12-14 — C10 — Choose folder icons on both hosts and a desktop side rail** Local host results in logs/handoff.md. CUST-10 and parity remain open.

**2026-12-14 — C9 — Use a private photo as the wallpaper for one chat or all chats** Local host results in logs/handoff.md. CUST-09 and parity remain open.

**2026-12-14 — C8 — Create a theme from a colour and preview light and dark modes** Local host results in logs/handoff.md. CUST-08 and parity remain open.

**2026-12-14 — C7 — Choose Compact or Comfortable previews in Settings → Chats** Local host results in logs/handoff.md. CUST-07 and parity remain open.

**2026-12-14 — C6 — Choose a wallpaper for one chat or all chats** Local host results in logs/handoff.md. CUST-06 and parity remain open.

**2026-12-13 — UI-079 Phase 10 (M2) implemented on `feature/overflow-menu-m2` (merged into `dev`).**
The owner waived both sequencing gates for implementation. The five remaining menus use FlashPopupMenu.
The shared spring response and popup rebound follow Settings → Appearance → Animations (UI-037/UI-041).
Parity is unproven. See ADR-389, `docs/ui/conversation-overflow-menu.md`, `PARITY-OVF-*`,
`OVF-M2-*` and `OVF-MOTION-01`. The older M2 hold below is historical.

**2026-12-13 — Desktop H4/H5 host-verified on `feature/call-hw-video-desktop` (`352b4269`, ADR-404).**
The owner approved webrtc-java 1.0.2 with GPU-only H.264 encoding. Stock native encoders can silently fall
back to software H.264, so the desktop keeps VP8 and omits `hwv1`. See `docs/plans/CALL-HARDWARE-VIDEO.md`
§5, ERROR-1147 and CALLHW-07..12. A nonempty GPU list alone is insufficient to enable H.264.

**2026-12-13 — Desktop H3 host diagnostics (EXP-151).** Linux 0.19.0 decoded both synthetic H.264 profiles.
The observed Cloudflare TURN certificate validates to GTS Root R4 in both 1.0.2 x86_64 binaries. Desktop stays VP8.
H4/H5 await both owner answers in `docs/plans/CALL-HARDWARE-VIDEO.md` §3. Checks owed are CALLHW-07..09.

**2026-12-13 — Customization C5 visual follow-up (ERROR-1146).** Text bubbles can use up to 32 dp of the gutter for the time. The clock opens message options. See logs/handoff.md for verification. Hold C6 for CUST-05-SIGNOFF.

**2026-12-13 — Customization C5 — Message text size (host verified, CUST-05 pending).** Settings → Chats offers five message sizes from 85% to 150% and shows an incoming bubble and an outgoing reply at your chosen size. Body text, links, captions, quotes and standalone emoji scale. The OS and chat size settings combine up to 2.5×. Stop at CUST-05-SIGNOFF for the owner. C6–C12 untouched. Resume with C6 only after owner review.

**2026-12-13 — Customization C4 — Quick reactions and double-tap (host verified, CUST-04 pending).** Settings → Chats now lets you pick and reorder six quick reactions or turn off double-tap 👍. These choices stay on this device. Next implement C5, then stop for CUST-05-SIGNOFF.

**2026-12-13 — Customization C3 — Enter key (host verified, CUST-03 pending).** Settings → Chats lets you choose whether Enter sends or adds a line. Android and desktop keep their existing keyboard shortcuts by default. Next implement C4 using reaction-system.md (UI-009).

**2026-12-10 — Stream M Phase M8 (host and test-server half) on `feature/master-server`.** `master-debug-renew` (debug server builds only, `-PflashServerDebugCommands=true`), the 50-organisation load harness (`-PincludeLoad`; PC numbers EXP-150: 49 MiB heap and 5.4 threads per organisation, hub info p95 24.7 ms, 200 devices in 63 s), and `backup.sh`/`restore-drill.sh` with a backups runbook. On `myserver`: backup taken, restore drill PASSED (including "refuses without `master.kek`"), master upgraded, smoke 0 failures, live renewal reloaded in 36 s. Report: plan "M8 report". Owed: the device session with the owner; M9 blocked on OD-3 and the M8 sign-off.

**2026-12-10 — Stream M Phase M7 built on `feature/master-server`: the app finds an organisation and asks to join (UI-080).** A device in no organisation sees a first-run chooser, searches the master's signed list (each entry verified: signature, exact `hubUrl`, 24 h freshness, logo hash), and sends a signed join request. The request is kept sealed (Android Keystore, desktop `IdentityKeyVault`) and polled (20 s on screen, 60 s while running, 15 min WorkManager in the Android background); on acceptance the device enrols through the ordinary `EnterpriseHub.enroll`, and acceptance, rejection and expiry are notified. One organisation at a time (D-2); an invite link while a request waits asks first. A build with no `flashMasterUrl` shows no list. Host gate in the plan's "M7 report" (ERROR-1143 fixed before commit); nothing device-verified: OJR-09..18. Next: M8.

**2026-12-09 — Stream M Phase M6 built on `feature/master-server`: the SIMPLE console, mail and logos.** A hub a master runs has the SIMPLE console: email and password, optional authenticator codes, no step-up, approver or key screens (the routes answer 404). It has Home, Join requests, one-click Invite, and Settings (listing, logo, admins, own account). Links (setup, reset, email change) are one-time and come by mail from the master's sealed outbox (`:server:mail`, Angus Mail), or are shown once while mail is off. The master operator adds the first admin, resets, changes email, removes an authenticator, unlocks, and has a Mail page. Self-hosted FULL hubs are unchanged. Host gate half A 1,087/0 and half B 203/0, admin UI Node 141/141, master UI Node 23/23; rendered against a stub API at 1440/768/390 px (ERROR-1141 found and fixed). Report: `docs/plans/MASTER-MULTITENANT-PLAN.md` "M6 report"; owed CONS-01..13, MAIL-01..08, LOGO-01..04. Next: M7 (the app).

**2026-12-09 — Stream M Phase M5 built on `feature/master-server` and deployed to the test master: join requests.** A device can ask to join a listed organisation without an invite (signed with its key, polled with a token that is never a bearer); an organisation administrator accepts into a department or rejects through the console API, and accepting mints a one-use invite bound to that key. The routes exist only on a hub a master runs. `OrgJoinRequestsTest` 21, `OrgJoinRoutesTest` 11, modules 721/0, `:server` 120/0 + 202/0; `myserver` smoke 0 failures with a live request. Report: `docs/plans/MASTER-MULTITENANT-PLAN.md` "M5 report"; owed OJR-01..09. Next: M6 (simple console, mail, logos).

**2026-12-09 — Stream M Phase M4 built on `feature/master-server` and deployed to the test master: the signed organisation list.** The front door answers `GET /api/v1/orgs[/{slug}]`, signed by the master's listing key; an organisation is listed only while active and with both switches on (D-6). The tenant console's Settings has the "Organisation list" card. ERROR-1140 (the Group policy switch never rendered) is fixed. Halves A 804/0 + B 201/0, admin 168/0, master 123/0, Node 110/0; `myserver` smoke 0 failures. Report: `docs/plans/MASTER-MULTITENANT-PLAN.md` "M4 report"; owed MDIR-01/04 (app half), MDIR-05. Next: M5 (join requests).

**2026-12-08 — Stream M Phase M2b built on `feature/master-server`: the hub server is split into Gradle modules (ADR-400), host-verified, not yet run on the test server.** `:server` (in `server/`) is still the runtime and the deploy paths are unchanged. The libraries are `server/{foundation,identity,directory,calls,messaging,announcements,files,admin}`. `ServerModuleGraphTest` enforces the §6b.2 dependency table and was mutation-checked. It is a pure refactor: `:server:test` 835/0 (820 before, plus 15 new tests), and console Node 102/0 at its new path `server/admin/admin-ui-tests/`. Report: `docs/plans/MASTER-MULTITENANT-PLAN.md` "M2b report". Owed: `SRVMOD-01` on the test server; ADR-400 becomes ACCEPTED when it passes. Next: M3 (the master).

**2026-12-08 — Stream M Phase M2 built on `feature/master-server`: a hub can run under a base path (`/o/<slug>`), and the app understands hub paths. Host-verified, not device-verified.** New settings `FLASH_PUBLIC_BASE_PATH` / `FLASH_CONSOLE_BASE_PATH`; a prefixed console gets its own cookie (`__Secure-flash_admin_<slug>`, `Path=<consoleBase>/`); invite links stay at the master root. `:server:test` 820/0, console Node 102/0, client tests and both compiles green. Report: `docs/plans/MASTER-MULTITENANT-PLAN.md` §6.3; owed `MTEN-01..03`. Test hub on Postgres: PGSQL-02/04 PASS, PGSQL-01 PARTIAL, PGSQL-03 TODO. Next: M2b (server modules), when the owner says go.

**2026-12-07 — Stream M Phase M1 built on `feature/master-server`: the hub server runs on PostgreSQL (ADR-394), host-verified, and running on the test hub since 2026-12-07.** `:server:test`: 800 tests, 0 failures, 0 skipped (6 min 56 s). The one-time move of `myserver` imported 141,966 rows in 9 s. The backup is in `~/flash-hub/deployments/pre-m1-20261207T203325Z`; see `logs/handoff.md`. No device has reconnected yet. Report: `docs/plans/MASTER-MULTITENANT-PLAN.md` §5.9; owed: `PGSQL-01..04`.

**2026-12-09 — Master service M3 built on `feature/master-server` (ADR-401), host-verified, not deployed.** `serve-master` runs many organisations as hubs behind `/o/<slug>`, with a loopback master console. The report is in `docs/plans/MASTER-MULTITENANT-PLAN.md` "M3 report". M3-7 deployed it to `myserver` beside the test hub (`~/flash-master`; smoke 24/0; ERROR-1139 fixed). Next: M4.

**2026-12-07 — Master roadmap planned (docs only, nothing built).** Start at `docs/plans/FLASH-MASTER-ROADMAP.md`. It orders three streams:
- E: encode once on Android, `ENCODE-ONCE-PLAN.md`.
- M: a Postgres master server with an organisation list, join requests and a simple tenant console, `MASTER-MULTITENANT-PLAN.md`.
- C: Cloudflare TURN, then the SFU, `INTERNET-CALLS-CLOUDFLARE-PLAN.md`.

The owner's decisions are D-1..D-18. The design choices are ADR-393..399. Open questions: OD-2, OD-3, OD-4, OD-6. Build E first (D-7).

**Read `docs/plans/IMPLEMENTER-EXPECTATIONS.md` before implementing any phase.** Every server change must run on the test server before a formal deployment (D-16).

**2026-12-06 — Hub v4 "Badge" home and rectangular bottom nav (ADR-392), host-verified, not device-verified.** The owner chose design D (`design/hub-v4-options/index.html`) over the cluttered v3 front page. The Hub home is a membership card (organisation, this device, the connection in words), three doors (News, People, Groups) and one latest item; the phone bottom nav is a 64dp bar with 24dp corners and a 72dp chip. The second pass redesigned and wired every screen behind the home in the same language (mock `design/hub-v4-screens/index.html`). Spec `docs/ui/hub-v4-badge.md`; device checks `HUBV4-01..13`.

**2026-12-05 — Compose performance pass on Android and Desktop.** Chats avoids building hidden search results, timeline rows reuse single-message attachments, Transfers classifies items in one pass, Nearby observes column breakpoints, and Hub animations update in draw. `EXP-146` measured 50.0% fewer host JVM allocations for 2,000 standalone rows and 48.7% fewer for the mixed album fixture. The V760 debug update verified app startup, all four regular tabs and basic chat search. See `docs/ui/performance.md`, `ERROR-1133`, `UIPERF-01..03` and `P0-PROF-01` for benchmark and profile follow-up.

**2026-12-05 — Hub v3 front page (Compose port, phases 1–2), host-verified, committed (`9e24ba4b`, `ec5fa1bc`), not pushed.**
The Hub tab now lands on a front page:
- The masthead.
- "The Line", one wire that shows the connection state, with words beside it.
- The lead and latest news.
- Your department as faces.
- Three groups.
- "All …" links to the full lists.

The segment bar and status strip are gone (ADR-391, `docs/ui/hub-v3-redesign.md` "Implementation log").
The owner did not answer the design's open questions, so the mock's defaults are used (`HUBV3-08`).
Not done:
- The reader, list, person and status restyle (note 6).
- The 440dp desktop pane (note 8).
- Device checks `HUBV3-09..16`.

**2026-12-05 — Review fixes ERROR-1103..1106, host-verified, committed (`05617fb5`, `a8443b8c`, `999d4f5e`, `10388841`), not pushed.**
- Link confirmation names the real host (ERROR-1106).
- The hub sealing key's identity binding is persisted, so a restart cannot be used to slip an identity swap past D3 (ERROR-1105).
- Re-enrolment keeps an admin-locked device name (ERROR-1104).
- A hub group never becomes "Unknown device": group rows keep their title, a known group id is rebuilt as a group, and projection repairs damaged rows and applies hub renames (ERROR-1103 fixes 1–3). ERROR-1103 stays OPEN for `HGUNK-01` and fixes 4–6.

Device checks owed: `XDEPT-11`, `NAME-11`, `HGUNK-01..04/06`.

**2026-12-05 — Customization C1/C2 + chat-bar transparency and call video CPU (ADR-390), host-verified, not pushed.** Desktop "Interface size" (+ Ctrl+Plus/Minus/0, `ERROR-1102` window-minimum fix), the "Animations" row on both hosts, solid chat bars when Windows "Transparency effects" is off, and Android `chrome_glass`. Calls: the `hwv1` token makes two phones prefer hardware H.264 (VP8 kept as fallback; desktop legs stay VP8-only), the desktop sends 540p24 unless a tier is pinned, `CallLoadGovernor` steps the camera down on sustained CPU or heat, the desktop renderer skips sizeless tiles and draws small tiles at 15 fps, the preview is unbound while the camera is off, and Android never opens a camera mode larger than requested. Host gate 0 failures (see `logs/handoff.md`). Desktop GPU encoding needs webrtc-java 1.0.2 (`docs/plans/CALL-HARDWARE-VIDEO.md`, owner decision). Device checks `CUST-01/02`, `CHROME-OS-01`, `CHROME-AND-01`, `CALLHW-01..06`.

**2026-12-04 — Overflow Menu Parity (`M1`, `UI-079`, `ADR-389`, `EXP-145`) built & host-verified (`c0b96c99`, `9bfa8a05` + Phase 9 docs commit), not pushed — STATUS: BUILT, PARITY UNPROVEN (`M2` HELD).** Replaced M3 `DropdownMenu` in `FlashConversationMenu` with Flash-owned `FlashPopupMenu` + `FlashPopupMenuMath` + `FlashPopupMenuTokens` derived from verified local `Telegram-Android@21f7d10` and `tdesktop@c2d0ad9` source tokens (`docs/ui/parity/overflow-menu/geometry.md`), while preserving `FlashConversationMenu`'s public signature, `FlashConversationMenuMath`, and `FlashHaptic.Tick`, wiring `LocalFlashPopupAnchorFocusRequester` in `FlashChatHeader.kt`, and adding `StartupBenchmark.conversationOverflowMenu120Hz` (`:benchmark`). Cross-module gate passed (`--no-daemon --max-workers=1`): **363 suites, 2,931 tests (2,928 passed, 0 failed, 3 pre-existing skips)** across `:ui:theme` (`112/112` JVM, `112/112` Android host), `:ui:chat` (`1,083/1,083` JVM, `1,018/1,018` Android host), `:app:testDebugUnitTest` (`236/236`), and `:desktop:jvmTest` (`367/370`, 3 skips), plus `:benchmark:compileDebugKotlin`, `:benchmark:compileBenchmarkKotlin`, `:app:assembleDebug`, `:desktop:compileKotlinJvm`, and `:app:lintDebug` (`0` errors, `190` warnings, `1` hint). Physical captures (`PARITY-OVF-01..06`, `PARITY-OVF-120HZ`, `PARITY-OVF-DESK`, `PARITY-OVF-SIGNOFF`) remain `TODO` in `docs/testing/TEST-BACKLOG.md`; Phase 10 (`M2`) stays held behind `PARITY-OVF-SIGNOFF`.

**2026-12-04 — Chat Bubbles Upgrade (`docs/plans/CHAT-BUBBLES-TELEGRAM-UPGRADE.md`) Phases 0–8 (`B1–B7`, `ADR-388`, `EXP-144`) complete & host-verified (`e7b69f3a`..`914689a7` + Phase 8 docs commit), not pushed.** Implemented all seven bubble features on branch `feature/telegram-audit-p1w2-p2`: `B1` grouped bubble corners (`e9cea055`), `B2` inline timestamp & status via single-pass `Layout` (`dffd3f02`), `B3` large emoji-only messages with translucent meta pill (`874cdb5c`), `B4` group per-sender colors shared with `FlashAvatar` and overridden by per-chat accent per Q2 (`373347a7`), `B5` double-tap `👍` quick reaction (`d4be3c2d`), `B6` confirmed links + IDN Punycode check + contextual `Copy link` (`796535dc`), and `B7` contrast-verified in-bubble reaction chips (`914689a7`). Phase 8 cross-module gate passed (`--no-daemon --max-workers=1`): **357 suites, 2,910 tests (2,907 passed, 0 failed, 3 pre-existing skips)** across `:ui:theme` (`110/110` JVM, `110/110` Android host), `:ui:chat` (`1,075/1,075` JVM, `1,013/1,013` Android host), `:app:testDebugUnitTest` (`236/236`), and `:desktop:jvmTest` (`363/366`, 3 skips), plus `:app:assembleDebug`, `:desktop:compileKotlinJvm`, and `:app:lintDebug` (**0 errors**, `190` warnings, `1` hint). Post-`B1–B7` Compose metrics hold `98.87 %` known-stable arguments (`32,191 / 32,560` in `chat-module.json`) and `FlashStressLogicTest` 2,000-msg generation = `140 ms` JVM / `135 ms` Android host. Physical-device/desktop checks `BUB-01..12` and `BUB-PERF-01` remain `TODO` in `docs/testing/TEST-BACKLOG.md`; `M1`/`M2` overflow menu parity (Phases 9–10) is separate.

**2026-12-03 — Name-Change Integration (`docs/plans/NAME-CHANGE-INTEGRATION.md`) Phases 1–5 complete & A5.2 host-verified (`b9ac975f..f2398366`, plus docs wrap-up), not pushed.** All code phases (Phase 1 `HubNames.clean` `b9ac975f`, Phase 2 `PUT /api/v1/device/name` + `DeviceNameService` + admin lock/unlock + drift heal `7b905cf9`/`ce007158`, Phase 3 core `EnterpriseHub` live provider & offline queue `daafeec3`, Phase 4 messaging `PeerNameDirectory`/`PeerNameRefresher`/`PeerNameDisambiguator` `e30ee7b3`, Phase 3/4 UI strings/dialog `706a0263` & `Flash`/pairing cleanups `fea6996f`, Phase 3/4 Desktop + Android host wiring `9607ddbd`/`dd423cf1`, and A5.2 host verification fixes `f2398366`) and Phase 5 documentation (`ADR-387`, `docs/protocol.md`, `docs/security.md`, `docs/testing/TEST-BACKLOG.md` `NAME-01..10`, `CHANGELOG.md`, `logs/progress.md`, `logs/errors.md`, `logs/handoff.md`) are complete and verified on the host. A5.2 host gate passed after `f2398366`: **97/97** Admin UI Node tests; **745 Gradle suites, 6,915 tests (6,910 passed, 0 failed, 5 pre-existing skips)** across `:server:test` (`88/781`), `:core:hub-protocol` (`16/138` + `14/132`), `:core:security` (`27/190` 2 skips + `35/277`), `:core:enterprise` (`36/322` + `23/191`), `:core:engine` (`23/197` + `14/136`), `:core:messaging` (`50/469` + `57/743`), `:core:calling` (`22/296` + `33/424`), `:ui:chat` (`116/1,039` + `100/984`), `:desktop:jvmTest` (`57/360`, 3 skips), and `:app:testDebugUnitTest` (`34/236`), plus `:desktop:compileKotlinJvm`, `:app:assembleDebug`, and `:app:lintDebug` (**0 errors**, 190 warnings, 1 hint). `ERROR-1101` stays `Status: OPEN` pending physical-device/Hub checks `NAME-01..10`. Next: start `docs/plans/CHAT-BUBBLES-TELEGRAM-UPGRADE.md` (or `C1–C3` of `docs/plans/CHAT-CUSTOMIZATION-PORT.md`) and run `XDEPT-01..10` / `NAME-01..10` on devices.

**2026-12-03 — Cross-Department Relay Fix (`docs/plans/CROSS-DEPARTMENT-RELAY-FIX.md`) complete & A5.2 host-verified (`a25518f1..1a73dcb9`, plus docs wrap-up), not pushed.** All code phases (Phases 0–4A: server re-enrolment cleanup/session kick, client rate-limited targeted refresh including confirmed-miss rate limiting, anchored sealing-key auto-rotation per `ADR-386`, `NOT_VISIBLE` wait/sealing status + `ERROR-1096` Q2b group lookup, `hub.inbound.rejected` probe, and hidden-department `externalContact` policy) and Phase 5 documentation (`ADR-386`, `docs/security.md`, `docs/protocol.md`, `docs/testing/PROBES.md`, `docs/testing/TEST-BACKLOG.md` `XDEPT-01..10`, `CHANGELOG.md`, `logs/progress.md`, `logs/errors.md`, `logs/handoff.md`) are complete. Host A5.2 gate passed after `1a73dcb9`: **630 suites, 5,745 tests (5,740 passed, 0 failed, 5 pre-existing skips)**, `:desktop:compileKotlinJvm`, `:app:assembleDebug`, `:app:lintDebug` (**0 errors**, 187 warnings, 1 hint), and **94/94** Admin UI Node tests. `ERROR-1100` and `ERROR-1096` stay `Status: OPEN` pending `XDEPT-01..10` on devices. Next: `docs/plans/NAME-CHANGE-INTEGRATION.md`.

**2026-11-30 — Audit remediation F4–F7, T8 and T9 complete on `feature/telegram-audit-p1w2-p2` (`bc593b70`..`c031ff26`), verified, not pushed.** Six separately gated commits: progressive Media3 safety (F4), ICE pre-gathering and relay-only privacy (F5), imported themes and per-chat accents (F6), chat folders/wallpaper/album mosaics (F7), viewer/send/reaction motion (T8), and the gated chrome material (T9). The final forced cross-module rerun passed **431 suites / 3,792 tests, 0 failures, 3 pre-existing skips** plus `:app:assembleDebug`; the separate `:app:lintDebug` passed with **0 errors, 175 warnings, 1 hint**. No device or installed-desktop verification was possible: every owed check is in `docs/testing/TEST-BACKLOG.md` (`P1W2-STREAM-01/02`, `P1W2-CALLICE-04/05`, `P1W2-THEME-04/05`, `P1W2-ACCENT-03`, `P1W2-FOLDER-03/04`, `P1W2-BUBGRAD-02`, `P1W2-ALBUM-04/05`, `P1W2-MOTION-01..03`, `P1W2-GLASS-01`; `P1W2-GLASS-02` is BLOCKED on the deferred backdrop renderer). ADRs 371/373–378 were amended; ADR-379 (motion) and ADR-380 (chrome glass, with the AGSL/backdrop deferral) are new. ERROR-1060/1061/1062/1063/1065 are RESOLVED; ERROR-1064 (combined-gate flake in `:core:messaging`) is OPEN and reproduced only under load.

**2026-11-30 — F1–F3 audit remediation checkpoint on `feature/telegram-audit-p1w2-p2`.** Positional resume (`b420ffef`), inline reply and shortcuts (`a8a22fe1`), and Android/Desktop playback (`1d998cdf`) are verified and committed locally. The last gate reported 2,559 tests across 302 suites, four pre-existing skips and zero failures after a standalone Desktop rerun for a settings-test timeout. Separate Android lint reported zero errors, 174 warnings and one hint. Resume at F4, complete F4–F7 in order, then T8 and T9. The full audit gate and native acceptance are pending. See `logs/handoff.md` for the checkpoint and test backlog.

**2026-11-30 - P1 Wave 2 + P2 chat/call polish on `feature/telegram-audit-p1w2-p2` (`629cd167`..`b67dc9b5`), verified, not pushed.** Branched from `dev` at `600483ca` and landed eleven separately verified commits: positional transfer resume (`FileSourceOpener.openAt`, Android `FileChannel`, desktop okio `FileHandle`, three `skipTo` modes; ADR-368), MessagingStyle conversation notifications with an inline `RemoteInput` reply into `sendTextTo` and alias-following conversation shortcuts (ADR-369), Android voice playback on a lazily built ExoPlayer with audio focus and duration-based end detection (ADR-370), progressive playback of a direct 1:1 MP4 receive from the repository's verified hole-free prefix with bounded-wait Media3 `DataSource` and `moov` detection (ADR-371), desktop streaming voice playback with incremental WSOLA (ADR-372), tiered ICE pre-gathering with a per-connection JSEP latch and a persisted relay-only switch that refuses rather than leaks (ADR-373), JSON `.flashtheme` presets validated through `withAccent` (ADR-374), optional per-chat accents (ADR-375), custom chat folders with folder-scoped search (ADR-376), two gradient wallpapers plus a gated viewport-anchored outgoing bubble wash (ADR-377), and album mosaic rows keyed by the first member id with the newest photo as the representative (ADR-378). The final combined gate passed **569 suites / 5,387 tests (0 failed, 4 pre-existing skips)**, `:app:assembleDebug`, `:desktop:compileKotlinJvm`, and `:app:lintDebug` (**0 errors**, 174 warnings). **No device or installed-desktop verification was possible**; every owed check is `P1W2-*` in `docs/testing/TEST-BACKLOG.md`. Tasks 8 (viewer/motion polish) and 9 (AGSL glass) were deliberately not started; Opus is not added because no Opus codec is verified in `gradle/verification-metadata.xml`.

**2026-11-29 - P1 Wave 1 UI & Chat Speed (`615d5875`..`cf93913b`) landed and verified on local `dev`.** Shipped history paging beyond 100 local messages (`loadMoreHistory`, `IncrementalConversationProjector`, `DT-05` prepend + arrival scroll-anchor stability, Android/Desktop host wiring in `MainActivity.kt` & `DesktopShell.kt`), retained root tab slots + `MEDIUM` tier GPU transitions + predictive back + `MainActivity` state de-scoping, Desktop retained tabs + `movableContentOf` pane de-scoping + Linux/macOS reduce-motion, and bubble/voice/layout trims + thumb-first `FlashMediaViewer` + `FlashImageDecoder` dedupe/LRU. Combined cross-module gate passed **391 suites, 3,560 tests (3,556 passed, 0 failed, 4 pre-existing skips)**, `:app:lintDebug` (**0 errors**), `:app:assembleDebug`, and `:desktop:compileKotlinJvm`. Physical/desktop checks tracked in `P1-PAGE-01`, `P1-NAV-01`, `P1-DESK-01`, and `P1-UI-01`.

**2026-11-29 — Telegram Architecture Audit P0 Quick Wins (P0-1..P0-5) implemented and verified on local `dev` (`93221823`..`bd630bbc`).** Wired `ui/chat/compose_compiler_config.conf` across `:ui:theme`, `:ui:chat`, `:ui:callui`, `:app`, and `:desktop` (98.9% known-stable args in `:ui:chat`); wired `androidx.profileinstaller:1.4.0`, `benchmark` buildType, and hardened `:benchmark` journeys (`baseline-prof.txt` generation awaits a physical device under `P0-PROF-01`); added `tcpNoDelay = true` + 1 MiB socket buffers to Android & JVM `WsTransferClient`/`WsTransferServer`; enabled `PRAGMA secure_delete = ON` across Android SQLCipher and JVM `JdbcCipherSQLiteDriver`; and shipped Android App Icon Customization (5 adaptive/API 24+ presets, `<activity-alias>`, `FlashLauncherIconController`, and Settings picker hidden on Desktop). Verified 408 suites / 3,356 tests (3,353 passed, 0 failed, 3 pre-existing desktop skips), `:app:lintDebug` (0 errors), `:app:assembleDebug`, `:app:assembleBenchmark`, and `:benchmark` compilation. Physical checks tracked in `P0-PROF-01`, `P0-ICON-01`, and `P0-STAB-01`.

**2026-11-26 — Group Relayed stickiness, invite IF edge cases, and Desktop invite handoff fixed on local `dev` (`9eadbe2e`..`c2952dbd`).** Added LAN dial-on-demand for groups & ECO invite dialing, authenticated `GsJoinDecision`, persisted pending invite hints (Room schema v24), fixed Desktop `SingleInstanceController` invite handoff & root enroll dialog, fixed Android cold-start join gate & pending-join key collisions, and made Hub `maxUses` resolution idempotent per device. Independent verifier passed 105 suites / 902 tests (0 failures). Device/desktop acceptance tracked in `GRP-RELAY-01`, `GRP-INV-01/02`, and `DESK-INV-01`.

**2026-11-26 — Test Hub on `myserver` updated (`bb2166b6` / `0956d26d`, `ERROR-1054`).** Deployed `2.3.0-beta.1` with the join-link scope & visibility fix; recreated only `flash-hub-hub-1`, preserving the live tunnel and Hub identity. JAR digest, Docker health, and public HTTPS checks passed; rollback backup is in `~/flash-hub/deployments/dev-0956d26d5b8e-ScGnxz`. Test Hub delegation `#1` expires in 9 days. Live `REL23-02` check remains before publishing the Hub beta.

**2026-11-26 — Hub join-link blocker fixed (`ERROR-1054`, `bb2166b6`) and 2.3.2 docs parity committed.** Individual join-link revocation on both `/api/v1/groups/{id}` and `/admin/api/v1/groups/{id}` is bound to the authorised group in SQLite and in-memory stores, and `/api/v1/groups/join-links/resolve` checks caller visibility before consuming limited uses. All 729 `:server:test` tests (77 suites) passed. Live isolated-Hub verification remains in `REL23-02` before publishing the Hub beta.

**2026-11-24 — Flash 2.3.2 published for Android, Windows and Linux.** GitHub marks `v2.3.2` at `c532d1af` as the latest app release. It contains four signed APKs, two Windows installers, two Linux x86-64 packages and two checksum manifests. All ten GitHub asset digests match the staged files. See REL23-LINUX-01 and the existing app backlog for installed-device checks.

**2026-11-24 — Android and Windows 2.3.2 documentation parity.** The release docs, SDK samples and protocol reference were updated against the candidate source and staged installers. The staged APKs use browser handoff for public invite links. The Hub route inventory and all 727 server tests passed. Hub link revocation scope remains open in ERROR-1054. The SDK public artifact check is REL23-01.

**2026-11-23 — Flash 2.3.2 rebuilt with the swarm Retry fix (ERROR-1052).** Commit `d2a5936b` verifies the declared range before publishing and rechecks failed receives on Retry. The affected desktop video was recovered separately. All 693 affected tests passed. The refreshed Windows packages detected the existing 2.3.2 as an upgrade, and the signed arm64 APK installed in place on the V760 and passed the startup check. SWM-RETRY-01 tracks the installed Retry test.

**2026-11-23 — Flash 2.3.2 rebuilt with group audio and Windows reinstall fixes (ERROR-1050/1051).** Commit `54a69dcb` gives each whole-file group send a recipient-specific wire file ID. Commit `2457c0fa` lets the refreshed Windows installers in `dist/2.3.2` replace the earlier 2.3.2 in the same upgrade family. Both packages detected the existing installation. WIN-UPGRADE-02 and GROUP-VOICE-01 track installed acceptance.

**2026-11-23 — Signed Android 2.3.2 installed and verified on V760 (ERROR-1048/1049).** Commit `3289874a` works around invalid R8 output for the conversation screen and `fa1a4118` fixes the visible activity's delayed service timeout. The current arm64 APK in `dist/2.3.2` installed in place over signed Flash and stayed open with the foreground service active for 2 minutes and 55 seconds on Android 13. IFREV-02 tracks the remaining installed release checks.

**2026-11-23 — Flash 2.3.2 release artifacts refreshed (ERROR-1047).** Commit `692ebe5f` generates the group-policy serializer. The debug APK installed in place on the enrolled Android 14 Infinix and stayed open through the next refresh interval. The refreshed Windows installers and signed Android APKs in `dist/2.3.2` contain the fix. Run IFREV-02 on signed Android and installed Windows.

**2026-11-23 — Windows and Android 2.3.2 release candidate (ERROR-1046).** Hub key approval binds to the exact fingerprint, sealing uses a single directory snapshot, and persisted holds survive offline restart. Confirmation advances that peer's retry deadline. Nearby lists all LAN IPv4 endpoints. Android version code is 7 and Windows installers use the existing upgrade family. See the handoff and device backlog for the build and retest evidence.

**2026-11-22 — Hub security-key confirmation banner (ERROR-1045).** Direct chats show the warning next to the composer and prompt for verification when outgoing messages are pending. The dialog compares old and new codes, and the peer can read their own code in Hub connection details. Added to Unreleased. Installed-device verification is tracked by HUBH-02 and HUBH-08/09.

**2026-11-22 — Test Hub updated and desktop relay block diagnosed (ERROR-1045).** The isolated test Hub on `myserver` runs `2.3.0-beta.1` from `6def5ba1`. The live public relay challenge, Hub identity and enrolled reconnects verified. Windows held the reported sends for a pending peer sealing-key change and later sent them over LAN. The owner's key confirmation and relay-only retest remain under HUB-02 and HUBH-02. See `logs/handoff.md` for rollback evidence.

**2026-11-22 — Windows installer recovery (ERROR-1044).** Windows desktop `2.3.1` fixes the same-version installer conflict. The MSI upgraded the owner's installed `2.3.0` in place and preserved the existing state files. Verified installers are in `dist/desktop-2.3.1`. NEARBY-NET-01 and WIN-UPGRADE-01 remain in the test backlog.

**2026-11-22 — Nearby network recovery (ERROR-1043).** The Windows/Linux desktop and Android hosts derive the Nearby status from live LAN addresses. Nearby shows its IP and port before discovery finds peers and permits direct IP entry from the offline panel. The Windows and Android `dist/2.3.0` bundle was rebuilt from `d7efc7a7` and all 10 binaries verified. The Linux packaging backport is on local `codex/nearby-linux`. Physical acceptance is NEARBY-NET-01–04 in the test backlog.

**2026-11-21 — 2.3.0 release preparation (`2.3.0` / Android `versionCode 6`, SDK `v2.3.0-beta.1`, Hub `server-v2.3.0-beta.1`).** Version targets and top-level/architecture/protocol/deploy/migration docs updated atop the verified Batch 1–4 remediation baseline on `dev`. Note that `origin/linux` (`linux` branch) is a permanent branch alongside `dev` and `main` for Linux desktop builds and packages. Signed release artifact builds, physical-device checks (`MODREV-01..07`, `DESK-RESUME-01`, `MEDIA-PLAY-01..04`, `IFREV-01..06`, `INVITE-LINK-01..02`), and live test-Hub verification remain owed in `docs/testing/TEST-BACKLOG.md`.

**2026-11-19 — Feature and module review remediation (Batches 1–4) complete on `dev`.** Landed `11e33e40`, `266a79c2`, `84d1c6a1`, `7f08bb1c`, and `9e2123ba` covering lock-free Hub-to-LAN adoption, crash-safe checkpoints and desktop/Android DB recovery, offline `E2EE_REQUIRED` row retirement, independent `join-links.key` with per-link revocation and limits, per-leg mixed-route call ICE and TURN renewal, PTT disconnect/teardown and radio ACK/reconnect recovery, media viewer rotation restoration, desktop WSOLA 1.5x/2x voice speed, accessibility/RTL/contrast fixes, and Android/Desktop host safety. Full verified gate passed 9,320 Gradle tests (9,315 passed, 5 skips), 89 Admin UI tests, `:app:assembleDebug`, and `:app:lintDebug` (0 errors). See [the remediation record](docs/audit/2026-11-19-feature-module-remediation.md), ADR-367, ERROR-1038, and MODREV-01..07.

**2026-11-19 — Feature and module review remediation.** The latest changes address voice capture pause, transfer handoff, desktop database access, Android service lifecycle, Hub authorization and retry behavior, group creation, and vault recovery. See [the remediation record](docs/audit/2026-11-19-feature-module-remediation.md), ADR-366, and the MODREV device checks in the test backlog.

**2026-11-18 — Hub group audit fixes.** ADR-365 records relay encryption policy enforcement, enrollment-scoped policy refresh, atomic and replay-safe group creation, and Hub directory group invite links. Server, shared JVM and UI tests, Android debug APK assembly and desktop compile passed. IFREV-01..06 track the live Hub and installed app checks.

**2026-11-15 — Windows inline video and media timeline refresh.** ADR-364 and UI-018 document the Media Foundation bridge, the shared timeline, and Android's ten-second double-tap gesture. Installed Windows and physical Android acceptance are tracked by MEDIA-PLAY-03/04.

**2026-11-15 — Desktop direct-transfer restart recovery and unified Android media viewer.** See ADR-362/363 and `logs/handoff.md`. Desktop uses encrypted transfer rows and validated LAN checkpoints. Android shares the preview and playback controls. Device acceptance is DESK-RESUME-01 and MEDIA-PLAY-01/02. The desktop player recommendation is recorded in UI-018.

**2026-11-14 — Cross-screen Android and desktop polish, tray icon and voice recording controls.** See `logs/handoff.md` for the commits and verification. Live acceptance is tracked by UXPOL-18 and UXPOL-19.

**2026-11-14 — Compact Transfers rows, chat header and message timestamps, and attachment deduplication.** See `logs/handoff.md`, ERROR-1024/1025 and UXPOL-16/17 for physical-device acceptance. The branch inventory identified Linux Bluetooth and packaging work on `origin/linux` outside `dev`.

**2026-11-14 — Hub readiness HR6–HR11 integrated into `dev`.**
Resolved all 8 findings (`6 P1 + 2 P2`) from `docs/audit/2026-11-14-hub-completion-review.md` plus all 6 independent re-verifier defects atop `256e140d` in isolated worktree `C:\Users\KaliOxygen\Downloads\Flash.worktrees\hub-readiness`: atomic `hub_device_replacements` + startup/lease crash recovery & `409` pending-grant conflict handling (HR6), `expectedEpoch` feed reset guard (HR7), `FileContinuityCheckpointStore` disk persistence + bidirectional `sendFile`/`resumeTransfer` `LAN <-> Hub` handover (HR8), pre-replay frame validation + proactive ICE config renewal + `suspend iceConfigProvider` on call setup (HR9), bounded epochs + canonical tie-breaking (HR10), and `quarantinedOutstanding` observability (HR11). Verified after final edits (`--rerun` / `--rerun-tasks`): `87` Node Admin UI tests, `76 suites / 703 tests` in `:server:test`, `394 suites / 3,311 tests` (`4` Windows POSIX skips) across client/UI/Desktop/Android + `:app:assembleDebug` (`4,101` total automated tests, `0` failures). Physical/VPS/Chrome/coturn acceptance remains `TODO` in `docs/testing/TEST-BACKLOG.md`; see `logs/handoff.md` and `docs/plans/HUB-READINESS-REMEDIATION.md`.

**2026-11-08 — Flash 2.2.0 published.** App tag `v2.2.0` and Hub prerelease
`server-v2.2.0-beta.1` point to `322a92aa`. The release-wide host gate passed. SDK beta.3
published on JitPack from `13e0fa3f`; beta.2 also has a verified Maven repository ZIP. See
ERROR-1014..1016 for the Linux checksum fixes. Both public consumer checks passed (REL22-04).
The owner authorized publication with remaining manual checks open. See `logs/handoff.md`
and the test backlog for release acceptance.

**2026-11-08 — Release device findings addressed in the `codex/release-2.2.0` working tree.**
ERROR-1010/1011/1012 have code fixes for Nearby pairing consent, Android revoke notices and truthful
transfer status. Device retests are owed; no phones were available in the follow-up. The signed
`dist/2.2.0` APK predates the fixes. See `logs/handoff.md` for the debug APK and acceptance steps.

**2026-11-07 — 2.2.0 release consolidation on `codex/release-2.2.0`.** Nearby and Transfers
owner-approved. Security and scope corrections, version bumps, changelog, consumer and
operator docs are in the release branch. Product commit `1b71d4e0` passed the release test
slices, lint, JDK 17 scratch publication and isolated consumers. Signed app builds and
Windows installers are in `dist/2.2.0`. Hub 2.2.0-beta.1 is healthy on the isolated test host.
The owner will run the phone pass. See `logs/handoff.md` for remaining release acceptance.

**2026-11-07 — Hub remediation HR1–HR5 implemented.** Signed LAN revocation updates persist across restart and gate cached organisation and linked-group trust (ADR-359). Locked HR5 gate 1,035 tests green, APK assembled and desktop compiled. HUBREADY-01..05 remain owed on real hosts. Next HR6 device identity replacement. See `docs/plans/HUB-READINESS-REMEDIATION.md`.

**2026-11-07 — Hub rollout remediation HR1–HR4 implemented locally.** Scoped server queries, database/key restore validation (ADR-357), group mailbox retirement (ADR-358) and console workflows passed the final 118-server/83-Node gate and isolated Chrome verification. Follow `docs/plans/HUB-READINESS-REMEDIATION.md`. Next is HR5 LAN revocation propagation. HUBREADY-01..05 track real Hub and device acceptance separately.

**2026-11-07 — Compact tabs and categorized file storage implemented.** Nearby has 64 dp paired tiles and a three-dot action menu. Transfers and Nearby use tighter spacing and descriptive headers. ADR-356 categorizes completed receives and keeps submitted voice recordings in persistent storage. APK and 83 checks green. See logs/handoff.md for TABREF-04 and RECEIVE-CAT device follow-up. Uncommitted atop Hub `f999b5a5`.

**2026-11-06 — Transfers/Nearby component refinement in review, uncommitted atop Hub `f999b5a5`.** Owner rejected the broad redraw; original compact screens were restored and refined. Paired devices now use lightly rounded tiles and rectangular action buttons per owner steering. Full 102-test/APK/47-render gate and final paired sizing gate (JVM 26 + Android-host 26/APK/native, 3m5s) green. Phone/desktop/320 dp/200% captures checked; owner review next. Current authority: `docs/ui/transfers-nearby-refinement.md`; TABREF-01..03 device checks owed.

**2026-11-06 — Hub workspace redesign implemented.** Organization/role/status header, compact sections and adaptive detail use existing Flash tokens and callbacks. Hub JVM 205 + Android-host 196 tests, APK assembly and desktop native renders green. Design: `docs/ui/hub-workspace-redesign.md`. HUBWORK-01..05 device/interaction checks owed. Next owner scope: minimal professional Transfers and Nearby, especially paired devices.

**2026-11-06 - Chat redesign v2 merged into `dev` as `ca9ada63` from `design/chat-redesign`.** The approved mock and
Compose port are in: app-wide wallpaper + appearance sheet, redesigned header/composer/message-list, all 67 icons
redrawn, and the phone-pass fixes. The branch's decision is **ADR-355** (main already had ADR-354 for the radio path; the
branch errors were renumbered **ERROR-989/990**). Device pass: `CHATUI-13`/`14` PASS, `CHATUI-15` PARTIAL on the Infinix;
`CHATUI-01..12/16` and the desktop checks are owed. Verification on the merged tree: `:ui:chat:jvmTest`,
`:ui:theme:jvmTest`, `:app:testDebugUnitTest`, `:desktop:jvmTest` and app/desktop compile green. Not pushed yet.

**2026-11-05 - Radio path switching merged into `dev` as `bfe2c943`; host-tested, and the core bidirectional text
path is now owner-confirmed on the Infinix + Windows radios.** After setting the phone chat's **Radio fallback** to
**Automatic**, both directions send and acknowledge; the one-way case was `policy=NEVER`, and power-cycling the radios
restored receive. `ERROR-985` is device-confirmed, `ERROR-988` resolved for this session; `RADIO-PATH-01` is PASS for the
core case, while its link-down/Never-banner steps and `RADIO-PROFILE-A-01` remain owed. A two-phone session on
2026-11-05 (Infinix + Samsung, data-preserving reinstall) passed `FGS-01`, `XFER-RETRY-01` (empty-file case) and
`RADIO-PROFILE-A-01` (UI); the remaining radio tests are BLOCKED on physical radio hardware. Not pushed. The phone log's two
defects are fixed: `isRadioReachable` now requires gateway + connected + key (a
key with the link down used to make the host skip the LAN dial, after which the radio refused), the host sink no longer
skips `ensureSession` for a radio key, the per-chat `NEVER` policy is read from the already-loaded conversation row and
named in `radio.path` (`policy`, `pairKey`, `gateway`, `connected`), and a retry of a restored 0-byte transfer no longer
kills the process (ERROR-984). Also fixed: Profile-M refusal is transient and `radio.rx.ack` measures from transmit;
Android FGS promotion now precedes the Transsion keep-alive work. Authority: ADR-354, ERROR-984..986, `logs/progress.md`
2026-11-05 radio path. Owed device checks `RADIO-PATH-01`, `XFER-RETRY-01`, `FGS-01`. The phone was not connected.

**2026-11-05 - Radio gateway redesign v3 is merged into `dev` as `e76edc71` and pushed (dev `d77b8261`).** Branch
`design/radio-gateway-v3` from `E:\FlashWork\radio-ui-v3`, based on the pushed `efc23ae8`; the merge kept the console
audit/port entries and the radio entries. The Compose port, the review page `design/radio-v3/`, the demos and the docs are
in; the wiring (`RadioGatewayController`/`RadioGatewayUiState`) is untouched. Verification: radio JVM 44/44, Android-host
28/28, app/desktop compile. **Device checks `RADUI-DEV02` (phone), `RADUI-DEV03` (Windows) and `RADUI-DEV04` (screen
reader/keyboard transmit) are owed.** The console design merge below was published in the same push.

**2026-11-05 - Hub admin console redesign merged into `dev` as `ec6c3724` and now pushed (dev `d77b8261`).** The owner approved the
alternative console designed in `design/server-console/` and recorded in `docs/ui/hub-admin-console-redesign.md`. The
shipped `server/src/main/resources/admin-ui/` now uses the approved shell, Overview, auth frame and visual system:
`css/redesign.css` plus a rewritten `js/ui/shell.js`, rebuilt `js/views/overview.js`, a real `#/requests` route, and the
same treatment on every existing screen. The real API, CSP-safe DOM, i18n, step-up, error boundaries, print rules and all
existing features are preserved. The review world's fictional “Meridian Works”/“Production” is removed from the product;
the sidebar shows `/overview.hubName`. The relay strip is sampled by the open console because the hub keeps no history.
Verification: console Node tests 83/83; `AdminConsoleWebTest` 15/15; `AdminConsoleApiTest` 10/10; every route rendered in
Chrome at 1440/768/390; sign-in and sign-out exercised. Owner browser checks `CONSOLE-D02..D07` remain. A two-agent
post-merge wiring audit (2026-11-05, `docs/audit/2026-11-05-server-console-wiring-review.md`) found **no P0** and no
broken API calls, but four open P1 product gaps (department-head client scope/provisioning, multi-department paging,
revocation-list installer) and a set of new-Overview/shell regressions (audit-chain verify removed, dead retry, wrong
activity labels, missing `dept_head` role key, display-name refresh, mobile identity, ledger caps, help list). No code was
changed by the audit; fix the port regressions first. The live test hub on `myserver` was updated to the merged build and
reset for first-run setup on 2026-11-05 (`setupOpen:true`; token in `~/flash-hub/.env`; backup `data.bak`; public URL
unchanged). The old
`docs/ui/hub-admin-console.md` is marked SUPERSEDED. Merge conflicts in the two shared logs were resolved by keeping both
sides; the other agent's Wave 2/tombstone entries are intact. Authority: `logs/handoff.md`, `logs/progress.md`.

**2026-11-05 - Wave 1 safety is on `dev` (merged `239f8581`) and pushed; ADR-351 negative ack (`6a307e1d`) and ADR-352
resume identity (Room v23, merged `cc195841`) are also pushed.** The negative ack resends `PAIR_REVOKE` when a
`FLASH_SEC` arrives with no session key and fails the revoked side's queued messages; its two-phone run is `W1-NACK-01`
(owed). Resume identity stores size, modification time and the first-64-KiB SHA-256, refuses a changed file, clears the
sender's chunks and sends cancel; the v22 -> v23 upgrade was device-verified on the Infinix X6882B, while the
changed-source two-phone run is `W1-RESUME-01` (owed). Affected gate: 1,176 tests / 0 failures / 0 errors.
**ADR-353 (revocation tombstone + stable direct-chat title) is merged as `c2acce9c` and pushed; it also fixed
ERROR-983 (a W1 control-escape interaction in the hub file codec).** Affected gate for ADR-353: 2,613 tests / 0 failures /
0 errors; device checks `W1-REVOKE-03` and `W1-TITLE-01` are owed. **Wave 2 host baseline `EXP-141` (200 MB loopback):
64 KiB 72.2 MB/s vs 256 KiB 64.5 MB/s, 253 MB vs 515 MB allocation; no chunk-size change is justified. Device
`W2-XFER-01`/`W2-AND-01` and desktop `W2-DESK-01` are owed.** Remaining partials: old-peer outbox budget. Authority:
`logs/handoff.md`, `logs/progress.md`, ADR-351, ADR-352 and ADR-353.

**Optimization programme Wave 4 merged and being gate-verified (2026-11-02):** both streams are now ON `dev` - desktop E
`b2b61b92` (**merged `c5d825f9`**) and kernel K `22a53994` (**merged `bec221d2`**) - from actual base `baf77753`.
Canonical reviewed records: `f9b1fba0`; the green kernel-gate record is `2e4ab027`. First expanded JVM/compile gate on
`bec221d2` FAILED with one load-sensitive messaging test and
one server test (ERROR-957/958); both pass alone, and the **complete forced rerun PASSED on 2026-11-02**
(`BUILD SUCCESSFUL in 12m 40s`, 259/259 tasks, exit 0, 3 597 tests, 0 failures, 2 documented POSIX-only Windows skips).
Neither flake repeated, so both ERRORs stay OPEN (intermittent, root cause unknown, nothing weakened). The **expanded
Android-host gate 2 also PASSED on `bec221d2`** (`BUILD SUCCESSFUL in 10m 47s`, 218/218 tasks, 2 110 tests, 0 failures,
0 skips: `:core:messaging` 688, `:core:security` 265, `:core:enterprise` 165, `:core:common` 144, `:app` 90,
`:core:persistence` 53, `:ui:chat` 705), so the stale 2026-10-23 common classifier XML was replaced rather than inherited.
Targeted repaired verification PASS: desktop 259 tests, kernel 602, zero failures/errors
(2 documented POSIX-only Windows skips in K). E repaired six caller/lifetime defects; K repaired four and rejected keyed
Cipher/Mac ThreadLocals in favor of Provider selection/fresh operations. No algorithm/key-size/nonce/AAD/pin/wire downgrade
or zeroization guarantee. All numeric headlines withdrawn/NOT MEASURED; gzip/flat/lambda APIs are not broad production
integration. Canonical reviewed records: ADR-300..314/350, ERROR-941..948/951..956, EXP-115..124.
Owed PERF-E01..E08/PERF-K01..K05. **Both expanded gates are GREEN on the merged tree (`c5d825f9` code): gate 1 on the
third run (`BUILD SUCCESSFUL 7m 3s`, 259/259 tasks, exit 0) and gate 2 (`BUILD SUCCESSFUL 8m 53s`, 218/218 tasks, exit 0,
2 110 tests, 0 failures, 0 skips — messaging 688, chat 705, security 265, enterprise 165, common 144, app 90,
persistence 53, summed from JUnit XML). The two earlier gate-1 failures were investigated across seven measured runs rather
than rerun until green: ERROR-959 (relay `ERR_EXPIRED` frame) and ERROR-960 (desktop PTT 0-of-8 frames) are **gate
flakiness** — the unmodified tree passes (2 red / 1 green on a byte-identical tree), E changed no build input and no
`server/`/`core/` code, and the single candidate product fix (reverting E's `limitedParallelism(8)`) was tested, passed its
gate, and was **still discarded** because the unmodified tree passed too. Nothing reverted, nothing weakened.
`origin` already carries `dev` (`2d3920bd`) and local `dev` is 162 ahead/0 behind, so the push is a plain fast-forward.
**PUSHED 2026-11-02: `2d3920bd..7adcf4f5 dev -> dev`, upstream set, verified at 0 ahead / 0 behind after a fresh fetch.**
**Streams S (swarm) and R (radio) started 2026-11-02** from the pushed `7adcf4f5` using the §11.S / §11.R blocks; they
commit only to their own branches and never merge or push. **R is now MERGED**: reviewed tip `3babf39b`, merged `--no-ff`
as **`1fa3a2d1`** (parents `c092c88d` + `3babf39b`). Review kept `O26-01`..`O26-07`, verified the AAD rewrite byte-identical
and the crypto cache to hold only providers/public keys, **reverted the integrator's own `trySend` change** (ADR-331 had
already rejected dropping ACKs; the bounded pause is inside `rxFlow`'s 128-frame buffer and the medium is half-duplex), and
applied one real repair — **ERROR-973**: `BlockingStreamReader.close()` now interrupts the pump thread, because closing the
channel alone left it parked in 3 of 3 host-suite runs. Branch tip: `:core:radio:jvmTest` 273/0/0,
`:core:radio:testAndroidHostTest` 192/0/0 twice. Records: ADR-330/331, ERROR-971..973, EXP-130..133, `PERF-R01..R05` owed
(no radio in the session — **nothing radio-side is device-verified**). **Both expanded gates are GREEN on the merged tree:**
gate 1 on the second run (`BUILD SUCCESSFUL 8m 7s`, 261/261 tasks, exit 0; the first run's `:server:test` failure was two
`RelayDeliveryContractTest` cases on a tree whose `server/`+`core/common` diff is empty — ERROR-959's flaky class, recorded)
and gate 2 (`BUILD SUCCESSFUL 8m 55s`, 218/218 tasks, 2 110 tests, 0 failures, 0 skips). Radio host re-run on the merged
tree: 192/0/0.
**S is now MERGED**: reviewed tip `73431508`, merged `--no-ff` as **`6eff1714`**. **13 of 14 findings delivered; `OPT-O23-07`
REJECTED on measurement** (`RandomAccessFile.seek` 2.1× slower, EXP-128 — nothing changed). Review verified that the receiving
peer still hashes every piece (so `O08-02`'s trust-the-bitfield cannot propagate corruption), that control frames are never
dropped by the bounded queue, that a fairness yield gives up only a slot, and that the tombstone cap is the codec's real 64
(ERROR-963: a group that cancelled 65 files could not send a Summary at all). Stream-caught defects: ERROR-961 (fast scan),
ERROR-964 (load-sensitive timing assertion replaced by a work-count one). Branch gate: swarm 191/0, engine 175/0, chat 730/0,
desktop + app compile. Records: ADR-320..324, ERROR-961..964, EXP-125..128, PERF-S01/S02 owed (**nothing swarm-side is
device-verified**), four probes registered in `docs/testing/PROBES.md`. **Both expanded gates are GREEN on the merged tree:**
gate 1 `BUILD SUCCESSFUL 10m 58s`, 263/263 tasks, 4 101 tests, 0 failures, 2 documented POSIX-only skips (with
`:core:engine:jvmTest` added); gate 2 `BUILD SUCCESSFUL 9m 15s`, 218/218 tasks, 2 110 tests, 0 failures, 0 skips.
**C is now MERGED**: reviewed tip `38a81158`, merged `--no-ff` as **`5e3a1822`**. **9 findings delivered, 1 no longer
reproduces (`O11-07`), 4 honestly BLOCKED** (`O11-01`/`O11-03` need a live camera and two phones, `O11-03` also an ADR because
it touches the `NullVideoDecoder` protection; `O12-06` needs a wire change and airtime). `ERROR-981` fixed. **The `O11-02`
camera fix is INERT** until the webrtc fork is republished (`PERF-C03`): the app resolves the fork from Maven and the version
was deliberately not bumped, so the shipped desktop keeps the old behaviour. Review verified that `O12-02` keeps the PTT
packet byte-identical, `O11-05` changes no wire output, the learned jitter depth is test-isolated and only moves the start
gate, and `O28-03` did **not** invent a probe namespace (`call.quality` is recorded as proposed, not registered). Branch gate:
calling+ptt+callui 494/0, calling androidHost 396/0. **Both expanded gates are GREEN on the merged tree:** gate 1 as the two
forced invocations §6.3.3 allows — 1A `BUILD SUCCESSFUL 3m 52s` (3 569 tests, 0 failures, 2 documented POSIX-only skips),
1B `BUILD SUCCESSFUL 7m 35s` (server 664/0, desktop 259/0) — total 4 492 tests, 0 failures; gate 2 `BUILD SUCCESSFUL 9m 9s`
(2 506 tests, 0 failures, 0 skips, with `:core:calling:testAndroidHostTest` added). The split was the owner's decision after
four monolithic attempts each failed a *different* real-time test in a *different* suite, every one green alone; ERROR-974
(a genuine race in the router test fixture) was found and fixed on the way, ERROR-975 (PTT 5 s real-time wait) stays OPEN.
**Nothing call-side is
device-verified**: `PERF-C01` (nine device steps), `PERF-C02` (`CALL_DIAG` on a degrading link) and `PERF-C03` (fork
republish) are owed. This was the last of the programme's streams.
K's existing classifier correction is needed by newly included common Android-host coverage; no suite may be dropped.
No deploy/device session/presence/Wave 5 implementation. Current authority: `logs/handoff.md`, `logs/progress.md`,
`logs/streams/{desktop,kernel}/INTEGRATOR-REVIEW.md`. Older phase entries below are historical.

**Optimization programme Wave 3 merged: Stream G (Android battery/lifecycle) and Stream H (hub server), both reviewed against the
code, merged into `dev` (`33e82559`, `00f7013b`), NOT device-verified, NOT pushed (2026-11-01).** Gate 1 forced on the merged tree:
**PASS** (`BUILD SUCCESSFUL`, 243 of 243 tasks executed, 6 m 2 s, 3 234 tests across 13 suites, 0 failures, 2 documented POSIX-only
skips). Gate 2 forced on the same tree: **PASS** - `BUILD SUCCESSFUL in 9m 23s`, 212 of 212 tasks executed, 1 701 tests, 0 failures: `:core:messaging` 688, `:core:persistence` 53, `:ui:chat` 705, `:core:enterprise` 165, `:app:testDebugUnitTest` 90. The two `TransfersUiMapperTest` rows the plan's baseline lists as *expected* failures now pass (`432ceb52`, ERROR-935), so gate 2 exits 0 for the first time in this programme.. G: 10 of 12 findings kept (4 of them repaired during review), one needed no change
(`MediaCodecList` was already lazy), one deferred to Stream D — nothing rejected. Three of the repairs were behaviour regressions the
stream's own tests could not see, because each lived in a caller: the bounded wake lock was **released while a peer was still
connected** (the KDoc says it exists so keepalive pings are scheduled, and a suspended AP runs no timer), the keepalive worker's fast
path returned `Result.success()` **regardless of ADR-232's "Keep listening in the background" opt-in**, cancelling the setting from
inside the worker that exists to honour it, and the idle foreground-service stop **could not fire in the case it was written for**
("open Flash with nobody nearby, then leave it") and could not re-arm once it had. H: 16 of 18 kept (4 repaired), **`OPT-O16-03`
rejected and reverted** (`8b622a9b`, ADR-298 — presence has no push channel, and the code did not slow the poll down but
**skipped the fetch entirely** while the relay was up (`else if (!isRelayOnline)`), so `hubOnline` froze for the whole relay
session and `HubFacade` routed on it: Wave 2's `O10-05` failure mode again), one document-only. Two H repairs fixed
invariants the changes themselves broke: a committed `file_chunk` row could **outlive its chunk file** (the rename into place now
happens inside the transaction), and an ack batch of more than 100 ids would have been **rejected whole** by `RelayFrameCodec`,
turning every ack into a permanent redelivery — and `OPT-O16-04` is still **transport-only**, no product path sends a batch.
Two defects neither report mentioned were found on review (`Vary: Accept-Encoding` missing on 304s; the `CachedMailboxStatsTest`
wall-clock flake, repaired test-side) plus a comment that had become a lie. Every numeric headline in both streams is **withdrawn**;
`EXP-105`..`108` and `EXP-110`..`114` are retitled NOT MEASURED and name the `PERF-G*`/`PERF-H*` test that would produce the number,
and `ADR-280`..`286`/`290`..`299` carry the structural claim only. **`OPT-O10-01` is closed**: `setScreenActive` has callers now
(`onScreenOn`/`onScreenOff` plus the transfer-finish re-check). The gate found one thing of its own: `ORGT-U16`'s absolute 25 s budget
failed at 27 192 ms under the gate's CPU saturation and passed at 5 904 ms alone, so the assertion is now
`maxOf(25_000, fixtureMs * 8)` — ERROR-938 — and the other wall-clock assertions in the gated suites are recorded there, unchanged.
Owed: `PERF-G01`..`G08` and `PERF-H01`..`H07` in `docs/testing/TEST-BACKLOG.md`. Authority:
`logs/streams/{android,hub}/INTEGRATOR-REVIEW.md`, `logs/progress.md`.

**Optimization programme Wave 2 merged: Stream U (UI) and Stream N (network/discovery), both reviewed against the code, merged into `dev`
(`b9c2ed60`, `8c331229`), NOT device-verified, NOT pushed (2026-10-31/11-01).** Gate 1 forced on the merged tree: **PASS** (`BUILD
SUCCESSFUL`, 161 of 161 tasks executed, 5 m 5 s, exit 0). **The U branch tip did not compile** — four break classes (the extracted
`FlashMessageBubble` composables lost their `AttachmentUi` imports and copied `onSelectToggle` with the wrong type; `FlashConversationScreen`
used `it.fileName` and `state.title`; `FlashMessageList` used `WindowInsets.isImeVisible` in `commonMain`), so the stream's "verified green"
lines describe a tree that is not this one, and its "698 tests" is this programme's `:ui:chat:testAndroidHostTest` **pre-branch baseline**
(measured 730 jvm / 705 androidHost after repair). 21 of 26 U findings kept, 7 repaired during review (stale per-card closures keyed on
`file.id`; the optimistic echo matched by text alone and folded into the durable list; an in-flight attachment re-enabling send; two
unsynchronised caches), `O24-06` reverted, 4 handed to G/C/M. N: 11 of 15 kept, 6 repaired, **`O10-05` and `O10-07` rejected and reverted**
(the first inverted `CompositeDiscovery`'s documented browse-watchdog invariant for an unmeasured saving; the second's "multicast is healthy"
signal cannot see what it claims, so on a broadcast-only network it suppressed the very fallback that network needs), `O14-03` to D,
`O09-04`/`O09-07` declined per ADR-232. Five N defects the report did not mention were found and fixed — the worst being that a **full send
queue returned `sendFrame == false`, which the dispatcher reads as permanent death of that channel**. Every numeric headline in both streams
is withdrawn and requantified (`EXP-095`..`098`, `EXP-100`..`102`; `ADR-260`..`265`, `ADR-270`/`271` — `ADR-271`'s "pinning 100 % intact" is
**false**: a resumed TLS 1.3 session never re-invokes the trust manager, corrected in `docs/security.md` §7 too). Authority:
`logs/streams/{ui,net}/INTEGRATOR-REVIEW.md`, `logs/progress.md`. Owed: `PERF-U01`..`U06` and `PERF-N01`..`N03` in
`docs/testing/TEST-BACKLOG.md` — including two U **behaviour changes** a device must confirm (the desktop loses swipe-to-archive; opening the
keyboard at the bottom of a chat now scrolls the thread). `OPT-O10-01` was **closed by Wave 3's Stream G**, which wired
`setScreenActive` to the screen receivers. Open handoffs: `OPT-O14-03` (Stream D); `OPT-O03-07`/`O03-09` (still G, not attempted by wave 3),
`O25-05` video half (C), `O05-07` repository half (M); and `ui/chat/compose_compiler_config.conf` (ADR-260) is committed but **wired into no build file**, so it does nothing yet. Also
recorded: `docs/plans/OPTIMIZATION-PARALLEL-PLAN.md` was **entirely double-encoded** by the commit that fixed the T stream
(`5ef86ca5`); it was **repaired losslessly on 2026-11-01** against the pre-corruption revision `6f8fe180` (1 322 lines came back
byte-identical, ASCII skeletons compared equal, every `☑`/`◐`/`☐` recovered), so the earlier "read it as a yes/no column" warning no
longer applies to it. The same damage still sits in **older entries** of `docs/decisions.md` and `logs/progress.md` —
`ERROR-913` in `logs/errors.md` carries the measured scope and the repair recipe.

**Radio page redesign v2 (2026-10-28, visual only): BUILT, unit-tested and seen on screen in the desktop demo, NOT
device-verified, NOT committed.** The owner's "the radio page looks weird" is fixed by replacing eight equal outlined cards with the
Hub tab's language: one station plate (radio name, state dot + sentence, next step, master switch on the same row), two attention
strips that only appear when permission or a candidate needs an answer, then small-caps sections of hairline rows (This link facts +
Forget, readiness steps, Nearby radios with the scan pill in the section header, Security profile and Operational mode as
ring/title/chip/subtitle rows, Radio diagnostics as one row + Send). Colours are `HubTone` tokens (no hardcoded hex left), both
sheets go through `FlashConfirmHost` (no separate native window on Windows), and the layout is one 720 dp centred column at every
size instead of a lopsided two-column desktop split. **Wiring untouched**: same controller calls, same sentences, same
`FlashRadioMath` decisions, both source-scanning tests green; `:ui:chat:jvmTest --tests "*Radio*"` 43/43. Design record:
`docs/ui/radio-gateway.md` "Redesign v2"; device check `RADUI-DEV01`. Next: the `docs/plans/RADIO-DATA-INTEGRATION.md` decisions
(per-chat `radioPolicy` = Room step 21, the attachment-refusal sentence that is still log-only, telemetry/position).

**Radio data round 4, "a mailbox is not a delivery" (2026-10-28, ADR-229): BUILT and unit-tested on both hosts, NOT
device-verified, NOT committed.** The owner's "the delivery works but the desktop cant send" was never Bluetooth: the desktop log
shows `radio.link.up link=COM15_@115200` and texts arriving with ACKs both ways, while the desktop's *own* texts logged
`chat.path path=hub` twice each and never `path=radio`. `HubChatBridge.canCarry` (relay usable + directory lists the peer) was enough
to send through the hub and return, but it also covers the hub's **mailbox**, which is not a delivery. New order: LAN → hub only when
the hub reports the peer online → radio → hub mailbox last (ADR-229); a permanent radio refusal still stops the message, a temporary
one falls through, and a radio-carried message with no ACK is also deposited on the retry so a peer with its radio off is not
stranded. New probes `chat.path path=hub_mailbox`, `hub.ack kind=…`, `hub.online result=/count=`. New doc
`docs/network/RADIO-BLUETOOTH-CHANNELS.md` answers the owner's Android-vs-Windows question: two RFCOMM services exist at once (SPP =
command protocol or KISS per the radio's own menu; vendor = SBC audio), Android opens both sockets itself, Windows opens the
OS-created outgoing COM port for data and a Winsock RFCOMM socket for audio. Device check `RADCHAT-DEV06`.

**Radio data round 3, "Radio only" + no doomed dial (2026-10-28, ADR-228): BUILT and unit-tested on both hosts, NOT
device-verified, NOT committed.** The owner asked for the online/connection proposal to be implemented: a chat header can now read
**"Radio only · texts go over the air"** (ring dot in `accentSecondary`, transport badge "Radio", calm non-blocking banner) when the
peer has no session and no sighting but a radio pairing key exists here and the gateway is connected — a presentation state ranked
last, never a presence source, planner input or trust claim (ADR-227/ADR-228). Both hosts also skip the ~1 s on-demand LAN dial when
the radio can carry the peer and discovery does not see it right now (a live sighting still gets the dial; the LAN is faster). Two of the five proposed hardening items were already true (one dial in flight per peer in
`ConnectionPlanner`; route expiry logging, which needs 5 failures **and** 7 days) and are documented as such so they are not "fixed"
again. Design: `docs/ui/chat-screen.md` UI-004/UI-030; record: `docs/network/PRESENCE-CONNECTIONS-PLAN.md` "Built 2026-10-28"; device
checks `RADCHAT-DEV05` (new) plus the re-run of `RADCHAT-DEV04`/`RADCHAT-DEV03` in `docs/testing/TEST-BACKLOG.md`. Still not built:
the per-chat switch (Room step 21 `conversations.radioPolicy`), the attachment refusal sentence in the UI, telemetry/position.

**Flash Hub tab redesign web mock (2026-10-25, second attempt): BUILT, type-checked, production-built and screenshot-verified
in 12 page/state/viewport combinations, NOT looked at by a person in a browser, NOT committed, not part of Gradle.** The first
attempt (the "Atlas" five-screen prototype) was **REJECTED by the owner**: it ignored the desktop sidebar and the Android
bottom nav, used an invented amber visual language, and had far too much information "where the hub is a simple thing" (see the
SUPERSEDED banner in `docs/ui/hub-web-atlas-prototype.md`). The replacement in `design/hub-web/` is the **Hub tab inside the
real Flash shells on one review page** — Android's hanging bottom-nav capsule (UI-046) and the desktop 68dp rail side by side,
using tokens/type/shapes/icons copied file-by-file from the Compose sources (Pulse teal, `FlashTypography`, `HubShapes`,
`flash_ic_*.xml` path data, the Kotlin avatar hash), with the redesign simplifyings: three segments (News · People · Groups;
departments are filter chips inside People), no hero card (one calm org row), calm rows, withheld presence hidden entirely
(D2), and the same `FlashHubCopy.kt` sentences. States: Fresh, Offline·cached, Never synced (+Retry → skeleton → Fresh),
Removed, Not enrolled (Transfers returns). Details: bottom sheet on the phone, right detail pane on desktop.
Record: `docs/ui/hub-web-redesign-2026-10-25.md`; run: `cd design/hub-web; npm install; npm run dev` → `:5180`.
Next: owner reviews in the browser; only after approval `FlashHubScreen.kt` (UI-058) is restyled to match, copying structure
and geometry (not pixels), then `docs/ui/flash-hub-tab.md` is consolidated. Manual checks `HUBWEB-01..09` in
`docs/testing/TEST-BACKLOG.md`.

**Android screen presenter + pinch-to-zoom (2026-10-24, ADR-102 amendment): BUILT and unit-tested, NOT device-verified, NOT committed.**
Android can finally present: `MediaProjection` consent (API 34+ app-or-screen choice) -> `mediaProjection` foreground service ->
`ScreenCapturerAndroid` through a new `AndroidScreenCapture` in the vendored webrtc fork, behind the existing `ScreenCaptureProvider`; a
revocation (status-bar chip, locked screen) becomes `Check.SOURCE_LOST` and stops the share instead of freezing. Receivers can pinch into a
shared screen (1x-5x, drag to pan, "Fit to screen" chip, UI-050h) — receiver-side only, never on a camera picture, never renegotiating. Design:
`docs/calling/SCREEN-SHARE-DESIGN.md` §8/§10/§11 and `docs/ui/calling-ui.md` UI-050g/UI-050h; platform facts with URLs:
`docs/android-platform-notes.md` (2026-10-24); fork change: `third_party/webrtc-kmp/MODIFICATIONS.md`. Device checks
`SHARE-MOB-01..08` and `SHARE-ZOOM-01..06` in `docs/testing/TEST-BACKLOG.md`; `SHARE-18` is unblocked. Not built on purpose: presenting in a
voice call, picking a single window on Android, `onCapturedContentResize` tracking.

**Radio voice (2026-10-23, ADR-225): hear and talk through the handheld over its vendor audio RFCOMM channel (SBC, as HTCommander does); built and unit-tested, NOT device-verified, NOT committed.** Android only: a Listen switch, level bar and hold-to-talk on the Radio screen; talking is refused while the radio is receiving and goes out as clear audio (the card reminds the operator to give a callsign). Design, wire format and the open hardware questions: `docs/network/RADIO-AUDIO.md`; device checks `RADVOICE-01..08` in `docs/testing/TEST-BACKLOG.md`. ADR-210 / FO-28 are partly superseded. Data-transfer work waits for the first RADVOICE results.

**Brutal code review, round 2 (2026-10-22): F1..F8 verified, six defects fixed on `dev`, unit-tested and mutation-checked, NOT device-verified, NOT deployed.** Record: `docs/audit/2026-10-22-brutal-code-review.md`. Fixed: quarantined mailbox rows no longer consume a device's quota (F1, **ADR-223**; disk totals still count them), the people cursor is length-framed so a `|` in a display name cannot loop the pages (F2), a frame cut short returns its pooled buffer (F3), the client derives its renewal window from the certificate's lifetime like the hub does (F4), `cached = null` happens inside the session lock (F5), and the cached mailbox stats answer `oldestAgeMs(deviceId)` from the snapshot (F6). F7 needed nothing; **F8's diagnosis was wrong** — the WS host ignored the requested port and always bound 45822, so `start(preferredPort)` now exists and the redial test asks for a real new port. Device checks `RVW22-01..04` in `docs/testing/TEST-BACKLOG.md`. Note the 2026-10-21 review uses the same F-numbers for different findings.

**Hub/server internals audit (2026-10-21/22): the whole §11 plan (10 items) is IMPLEMENTED, unit-tested and mutation-checked, NOT deployed, NOT device-verified.** The owner's answers to §8 are **ADR-222** in `docs/decisions.md`; the work is in `dev` as one commit per item (sync body budget and paging, announcement transactions and expiry tri-state, 30-day adjustable device certificates, registry-derived principal, mailbox quarantine, per-device `/auth/verify` limit with a single-flight client refresh, people paging, tombstone hygiene, relay byte budget, cached mailbox stats, bounded client reads, `409` for an early recipient). The per-item log is §12 of `docs/audit/2026-10-21-server-hub-internals-audit.md`; device checks `SRVHUB-01..13` in `docs/testing/TEST-BACKLOG.md`; `docs/protocol.md` describes the new wire behaviour. The audit's other OPEN Low findings are not part of the plan.

**Cancel/error/resume audit (2026-10-20, docs only, branch `agent/A-cancel`): NO code changed, nothing built, nothing device-verified.**
`docs/audit/2026-10-20-cancel-error-resume-notification-audit.md` traces every cancel/decline/pause/resume/timeout path for 1:1, swarm,
hub, calls, PTT and pairing, and records 19 defects (B-01..B-19) with `file:line`, 8 improvements and 8 needed features. The two to
read first: **B-01** the chat bubble folds `Cancelled` into `Failed` on all three hosts and its tap calls `resumeTransfer`, which
relaunches a cancelled send — so tapping a cancelled attachment re-sends the file; **B-02** the Android dataSync timeout **cancels**
1:1 transfers and calls `forgetChunks`, while swarm and hub pause (the app's own "Paused by Android; continues automatically."
sentence therefore can never describe a 1:1 transfer). Also: no terminal-state guard in `onRemoteTransferControl` (B-03), a dead Retry
on hub failures (B-06), a stale ongoing notification when a row becomes Queued (B-07), and no transfer restore/history at all (B-11).
Five owner questions are in the audit's section 7; device checks `CNCL-01..CNCL-14` in `docs/testing/TEST-BACKLOG.md` §4zzzzzzzzzzzzzzzzz.

**Release 2.1.0 (2026-10-20): prepared for the apps only (Android `versionName 2.1.0` / `versionCode 4`, Windows `Flash-2.1.0.msi`/`.exe`);
unit tests and `assembleRelease` green, NOT device-verified, NOT uploaded or tagged.** The hub, the server, the radio gateway and the
JitPack library (`2.1.0-beta.3`, tag `v2.1.0-beta.3`) are experimental and excluded. v2.0.0-beta was debug-signed, so its installs must be uninstalled once.
Release checks `REL-01..REL-07` in `docs/testing/TEST-BACKLOG.md`; steps in `docs/release-build.md`; notes in `CHANGELOG.md`.

**Cancel/error/resume fixes (2026-10-21, ADR-219; branch `agent/A-cancel`, worktree `E:/FlashWork/A-cancel`): unit-tested, NOT device-verified, NOT merged into `dev`.** The audit `docs/audit/2026-10-20-cancel-error-resume-notification-audit.md` (19 defects) is fixed for B-01..B-07, B-09, B-10, B-12, B-16 and part of B-14: a cancelled send cannot be retried from its bubble (`FlashFileTransferStatus.Cancelled` is new), late control frames cannot rewrite a finished row, Android's dataSync timeout pauses a 1:1 transfer instead of cancelling it, a group file's origin has no notification Cancel, `FlashTransfer.canRetry` is the one Retry predicate, `TransferFailureText.displayReason` words the stored control tokens. Not fixed: B-08, B-11/F-01, B-13, B-15, B-19. Device checks `CNCL-01..14` in `docs/testing/TEST-BACKLOG.md`.

**Hub files P4 (2026-10-20, ADR-217): group files through the hub, cancel on delete, pruning and the console Files card; built and
unit-tested, NOT deployed, NOT device-verified.** A file to a **hub-linked group** is uploaded once; every member the direct pipeline
(swarm / whole-file push) could not reach gets a sealed `FLASH_HUBFILE v=1` ticket with optional `groupId` and `groupSig`, and
acknowledges it with a **group** `Receipt` (never the 1:1 receipt, which would retire the whole outbox row). The receiver accepts only
for a hub-linked group, from an active member, with the v2 signature. Deleting the message for everyone (or for oneself while it still
uploads) cancels the hub upload (`onHubFileMessageDeleted` -> `HubFileBinding.cancelOutgoing`). `hub_file` rows are pruned at start
unless a visible message shows them (Room step 19). The admin console has a Files card for the four limits and usage. Not built: LAN
<-> hub hand-over, groups the hub does not know (D21), the group title on the sender's Transfers row (D24). Deviations D21-D28 and the
P4 report: `docs/plans/HUB-FILES-PLAN.md` section 9. Device checks `HUBFILE-G01..G08` in `docs/testing/TEST-BACKLOG.md`.

**Search upgrade (2026-10-20, ADR-218): files are searchable, results are structured, hits deep-link; built and unit-tested on a
separate branch (`agent/search-upgrades`, worktree `E:/FlashWork/S3-search`), NOT device-verified, NOT merged into `dev`.**
`MessageDao.searchMessages` / `searchConversationMessages` match `text OR attachmentName`, and
`FlashChatRepository.searchChats(query)` returns `FlashMessageSearchHitUi` + `FlashFileSearchHitUi` with chat title, sender,
snippet and time (`searchMessageBodies` delegates to it, so old callers are unchanged). Global scopes are All / Chats / Messages /
Files / Media / Links and in-chat All / Messages / Files / Links; a pure `FlashSearchResultMath` arranges the single heterogeneous
result list (3-row sections plus "See all"). A result tap records the query as a recent search, opens the chat and jumps+pulses the
message through the new `FlashBackStackState.targetMessageId` (saved third field; re-targeting the open chat replaces the entry).
The in-chat search bar gained a results drawer, and matching now includes file names, image captions and link text; the
shared-content sheet gained a per-tab search field. `RecentSearchDao` is finally read and written (no schema change: the table
already existed at version 18). FTS5 is deliberately deferred (ADR-218). Design and decisions: `docs/ui/search-ui.md` "Upgrade
2026-10-20". Device checks `SEARCH-01..SEARCH-12` in `docs/testing/TEST-BACKLOG.md` §4zzzzzzzzzzzz.

**Hub files P3 (2026-10-20, ADR-216): 1:1 files go through the hub from chat, on both hosts; built and unit-tested, NOT deployed,
NOT device-verified.** A 1:1 send to a peer with no live session that discovery does not see is taken by `HubFileBinding`
(`:core:engine/hubfiles`, via `RealFlashTransferRepository.sendInterceptor`). It is uploaded sealed (P2), and its key travels only in a
sealed `HUB_FILE` ticket (`FLASH_HUBFILE v=1`, `HubFileFrameCodec`) once the upload and the message both exist. The recipient gets a
normal attachment message plus a `hub_file` row (Room step 18). Download starts on Accept, or by itself only for a **paired** sender with
the per-type auto-download setting. Rows show "Through the hub" in Transfers, without Retry, and the bubble shows the hub's own reason,
never "Waiting for Wi-Fi". Pause, resume and cancel work, the Android FGS timeout only pauses, and everything resumes from disk at start.
A reachable peer keeps the LAN path unchanged; group files keep the swarm path (D14, P4). Not built: LAN ↔ hub hand-over of one
transfer, cancel-on-delete of the message, client pruning of `hub_file` rows. Deviations D14–D20 and the P3 report:
`docs/plans/HUB-FILES-PLAN.md` §9. Device checks `HUBFILE-M01..M10` (and `HUBFILE-C01..C06`, now runnable) in
`docs/testing/TEST-BACKLOG.md`.

**Hub files P2 (2026-10-20, ADR-215): client transport built and unit-tested, NOT deployed, NOT device-verified, not yet
called by the app.** `:core:security` `HubFileSealing` (AES-256-GCM per chunk, index-derived nonce, AAD binds file id,
index, chunk count and length; golden vectors), `:core:enterprise` `HubRestExecutor` (shared with announcements) and
`files/` (`RealHubFilesApi` behind the pinned hub, `FakeHubFilesApi`, `DiskHubFileStorage`, `HubFileStateCodec`, the
resumable engine `HubFileTransfers`). Resume is network-agnostic inside the hub path (Wi-Fi ↔ mobile data, LAN ↔ internet,
app kill, hub restart cost one chunk); LAN-direct ↔ hub hand-over is not designed. The hub now counts the plaintext
against `maxFileBytes` (+16 bytes per chunk). Deviations D8–D13, mutations and findings: `docs/plans/HUB-FILES-PLAN.md` §9.
Next: P3 (file message, key delivery, UI). Device checks `HUBFILE-C01..C06` in `docs/testing/TEST-BACKLOG.md`.

**Hub files P1 (2026-10-20, ADR-215): server built and unit-tested, NOT deployed, NOT device-verified, and no client exists yet.**
The owner's "a ~50 MB file should go through the hub, with an administrator-adjustable limit, sealed so the hub cannot read it" now has
its server half (`docs/plans/HUB-FILES-PLAN.md`, P1 report in §9): `HubContract.PATH_FILES` + `rest/HubFileDtos.kt`, `HubInfo.maxFileBytes`
(the only availability advertisement — the planned `fil1` relay token was deliberately **not** built, deviation D1), and a new
`:server/files` package with `FileStore` (migration component `files` v1, bytes at `<dataDir>/files/<fileId>/<index>.chunk`, `.part` +
atomic move, `BEGIN IMMEDIATE` quotas for per-file 50 MB default / 500 MB device / 5 GB hub / 50 files, 7-day retention, 24 h upload
window, sweeper + startup reconcile) and six routes (`POST /api/v1/files`, `PUT|GET .../{fileId}/chunks/{index}`, `POST .../complete`,
`GET /api/v1/files/{fileId}`, `DELETE`). A group's roster is re-checked live on every read; audit lines carry 8-character ids only; a
missing payload answers 503 rather than an empty body. Admin: the four limits are settings validated with the bound named,
`GET /admin/api/v1/files/stats`. Verified: `:server:test` 566 tests with one documented load flake
(`RelayFrameRouterTest.messagesSentWhileTheRecipientConnectsAreAllDeliveredInOrderExactlyOnce`, green when rerun alone), 33 file tests
green including a 50 MB upload through the real Ktor host and a two-thread quota race, three mutations caught and restored. The
`fil1`/`maxChunkBytes` deviations and the other seven are listed in `docs/plans/HUB-FILES-PLAN.md` §9 — **read them before touching the
file wire shape**; `docs/protocol.md` "Hub files API" is the authority. Next: P2 client transport, then P3 messaging/UI, then P4.
Nothing may claim hub file transfer works until a phone sends a real file through a deployed hub (`HUBFILE-*`, P4).

**Radio link fixes (2026-10-20, ADR-214): committed `9d9a1fac` and pushed, built and unit-tested, NOT device-verified.** The owner's "the radio page pairs but does not
stay connected" had three causes: Android opened the **secure** RFCOMM socket while these handhelds accept only null-auth (and can
advertise a channel the firmware then refuses), the radio appears as **two** Bluetooth devices so pairing by name could bond the audio
endpoint (no serial channel ever), and the driver reported `Connected` the moment the socket opened so a refused channel looked like a
lost radio. Fixes: new `RadioServiceIdentity` (control device = Serial Port Profile or vendor service
`39144315-32fa-40db-85ed-fbfeba2d86e6`; the audio endpoint is ranked last, not hidden), new `AndroidBluetoothCatalog.openRadioLink`
(cached last-good channel, insecure SDP, secure SDP, insecure fixed channels 1..12, secure channel 1, 25 s budget, `radio.link.attempt`
probes), `TncLinkState.Waiting.upMs`, and a new `RadioFailureReason.RADIO_CLOSED_LINK` with its own sentence and next step. The
disabled test-message button now says why (`TEST_MESSAGE_NEEDS_LINK`). Investigation: `docs/audit/2026-10-20-hub-audio-files-and-radio-investigation.md`.
Radio **audio** is still not built (needs an owner decision reversing ADR-210 / FO-28); hub file transfer and hub live calls are
untouched. Device checks `RADFIX-D01`..`D05` in `docs/testing/TEST-BACKLOG.md` §4zzzzzzzzzzz.

**Group swarm ON BY DEFAULT (owner decision O-8, 2026-10-19):** the owner turned the group swarm on by default, ahead of the SW-12
device gate (`SWM-09..15` on three devices including Windows) that the plan and `docs/decisions.md` ADR-070 had set. The master switch
now defaults to **true** on both hosts — Android `FlashSettingsDataStore.groupSwarmEnabled` (and `DiscoveryEngineHolder.groupSwarmEnabled`,
the `AppEngine` fallback and `MainActivity`'s initial state), desktop `DesktopSettings.groupSwarmEnabled` and the `group_swarm_enabled`
read default, and the shared `FlashSettingsModel.swarmEnabled` UI default. An explicit opt-out is stored and wins over the default, so
turning it off keeps it off and restores today's per-member push. Unit-tested (`FlashSettingsDataStoreTest`, `DesktopSettingsStoreTest`,
`FlashSettingsLogicTest`, `FlashSettingsSearchResetTest`); **not device-verified** — new default-on checks `SWM-46`/`SWM-47` in
`docs/testing/TEST-BACKLOG.md` §4w. O-8's answer is recorded in `docs/transfer/GROUP-SWARM-IMPLEMENTATION-PLAN.md` §10.1 and ADR-070
Decision 7 (now amended). A swarm defect now reaches group file sharing on a fresh install; the switch is the escape hatch.

**Server hub end-to-end review (2026-10-19, `docs/audit/2026-10-19-server-hub-end-to-end-review.md`):**
An owner-requested end-to-end review of the hub stack found and fixed three confirmed defects, unit-tested and
mutation-checked, **not device-verified**. FIX-1 (client, security): `RealHubAnnouncementsApi` now enforces
`HubUrlPolicy` like its sibling `EnterpriseDirectoryClient` — it refuses a hub that is not the pinned hub and
refuses cleartext outside the debug opt-in, before attaching the device bearer (`EnterpriseHub` wires
`pinnedHubUrl`/`allowCleartext`). FIX-2 (server, correctness): `AnnouncementStore.purgeExpiredAndOldTombstones`
retires retained announcements as soft-delete tombstones with a fresh `seq` (so clients learn through the delta
feed) instead of hard-deleting them silently; expired rows are still purged for real. FIX-3 (server, hardening):
`GET /announcements/{id}` and `POST /{id}/pin`/`/unpin` now take the per-device announcement limiters. DOC-1:
`docs/protocol.md` pin-limit status corrected to `409 ERR_PIN_LIMIT`. Recorded but deliberately **not** changed
(wire-shape changes needing an owner decision): F-1 search `total` is the page size (no consumer); F-2 the `409`
on `PUT` carries no current item so `Conflict.current` is always null; F-3 `RelaySession.dispose()` is dead code;
F-4 an authoritative full resync with an empty roster offer wipes stored hub group rosters. Device checks
`HUBR-11`, `ANN-14`, `ANN-15` owed.

**Plan A3: Organization Announcements Engine, Console UI, Persistence & Repository (COMPLETE 2026-10-15, `docs/plans/HUB-ANNOUNCEMENTS-PLAN.md`):**
Executed Plan A3 sections 3 (server), 4.1-4.3 (wire library, Room persistence, repository API) and 5 (console UI) adhering strictly to `docs/plans/HUB-QUALITY-CONTRACT.md`:
- Text sanitization (`:server`): `AnnouncementText.clean` with Unicode NFC normalization, bidi override stripping (`\u202A-\u202E`, `\u2066-\u2069`), zero-width stripping, control character removal, and code-point length checks.
- Protocol & Relay (`:core:hub-protocol`): DTOs `AnnouncementItemDto`, `AnnouncementFeedDto`, `PostAnnouncementRequestDto`, `UpdateAnnouncementRequestDto`; capability gating `ann1` in `RelayFrame.Hello` and `AnnouncementEvent` relay frame.
- Server Store & Routes (`:server`): `AnnouncementStore.kt` with SQLite migration 1 (schema `announcement`, FTS5 virtual table `announcement_fts`, triggers, indices), FTS5 with LIKE fallback, `expectedSeq` optimistic locking (HTTP 409 Conflict), pin limits (max 3 org, max 3 dept, HTTP 400 `ERR_PIN_LIMIT`), changes feed `since=<seq>`, soft delete tombstones, and `AnnouncementPurgeJob.kt` retention cleanup. REST endpoints `/api/v1/announcements*` and admin routes `/admin/api/v1/announcements*`. Routes registered in `docs/protocol-routes.txt` and `docs/protocol.md` (verified by `RouteTableContractTest`).
- Admin Console UI (`:server`): `admin-ui/js/views/announcements.js` with pure DOM construction (`textContent` only, zero `innerHTML`), preview drawer, department-head scoping, optimistic concurrency conflict prompt, strings in `strings/en.js`, and Node tests `announcements.test.mjs` (6/6 pass).
- Client Persistence Schema 17 (`:core:persistence`): Room schema step 17 with `HubAnnouncementEntity`, `HubAnnouncementStateEntity`, `HubAnnouncementDao`, migrations 15->16 placeholder and 16->17, and verified migrations in `FlashMigrationsChainTest` and `FlashJvmMigrationsTest`.
- Client API & Repository (`:core:enterprise`, `:core:messaging`): `HubAnnouncementsApi`, `RealHubAnnouncementsApi`, `FakeHubAnnouncementsApi` in `:core:enterprise`. Added announcement methods to `FlashChatRepository` and `RealFlashChatRepository`, wired in `DiscoveryEngineHolder` (Android) and `DesktopEngine` (Desktop), verified in `RealFlashChatRepositoryAnnouncementsTest` (9 integration tests).
- Plaintext on hub (ADR-138): Announcements strictly stored unencrypted on hub with honesty notices in console and repository; threat rows documented in `docs/security.md`.
- Verification & Mutation Checks: 100% test pass on `:server:test` (3m 34s), `node --test announcements.test.mjs` (263ms), `:core:messaging:jvmTest` (1m 23s), `:core:persistence:jvmTest` (10s), `:core:enterprise:jvmTest` (59s), `:desktop:compileKotlinJvm` and `:app:compileDebugKotlin` clean. Both mutation checks proven: `expectedSeq` bypass failed with `AssertionError`; department visibility filter removal failed with `ArrayIndexOutOfBoundsException` / test failure. Owed device tests `ANN-01`..`ANN-11` added to `docs/testing/TEST-BACKLOG.md`.

**Plan B Phase B2: The ORG tier at the application gate: 1:1 chat (COMPLETE 2026-10-14, `docs/plans/HUB-OFFLINE-ORG-TRUST-PLAN.md`):**
Executed Phase B2 adhering strictly to `docs/plans/HUB-QUALITY-CONTRACT.md`:
- B2.1: In-Memory Resolver (`:core:enterprise`): `OrgPeerResolver` and `RealOrgPeerResolver` backed by `OrgDirectoryDao` and `FlashTrustStore`. O(1) synchronous-safe lookup; lease calculation (`Valid`, `Expiring`, `Expired`, `ClockWrong`) with injected clock; TOFU pin replacement under Rule 3.2 emitting `org.pin.replaced` (protecting PAIRED pins); clock backward-jump detection emitting `org.lease.expired`; colleague display name lookup `displayName(deviceId)`. Tested in `OrgPeerResolverTest.kt` (`ORGT-U20`..`U24`, `U32`).
- B2.2: Capability-Based Gate Separation (`:core:messaging`): `PeerTrustPolicy` defining capability predicates: `mayChat`, `mayReact`, `mayRing`, `mayPushToTalk`, `mayCreateGroupWith`, `mayAddGroupMember`, `mayAdministerGroup`, `mayServeSwarm`, `mayVouch`. Proves strict capability separation: PTT is strictly PAIRED only; 1:1 chat, reactions, and ringing are permitted for ORG colleagues; group creation and administration require pairing. Tested with parameterised truth table matrix in `PeerTrustPolicyTest.kt` (`ORGT-U25`).
- B2.3: Colleague Conversations & Repository Integration (`:core:messaging`): Added `isOrgPeer` and `orgPeerResolver` to `RealFlashChatRepository`. Gated 1:1 reactions with `PeerTrustPolicy.mayReact`; gated group creation with `mayCreateGroupWith` and member additions with `mayAddGroupMember`. Implemented `startColleagueConversation(deviceId)` returning exact user-facing sentences (`org_start_self`, `org_trust_never`, `org_start_expired`, `org_start_not_member`, `org_start_removed`). Implemented `orgDialCandidates(nowMs, limit = 8)`. Verified in `RealFlashChatRepositoryColleagueTest.kt` (`ORGT-U26`..`U30`).
- B2.4: Host Engine Wiring (`:app`, `:desktop`, `:core:engine`): In `DiscoveryEngineHolder.kt`, `DesktopEngine.kt`, and `Flash.kt`: instantiated `RealOrgPeerResolver`, refreshed in-memory snapshot on start, passed `isOrgPeer` and `orgPeerResolver` into `RealFlashChatRepository`, wired `peerNameResolver` fallback to `orgPeerResolver.displayName(id)`, and wired `chatImpl.orgDialCandidates()` into `LinkView(contacts = ...)`.
- B2.5: UI Lease Math (`:ui:chat`): Added `OrgTrustState` sealed hierarchy and `orgTrustState(lease, clockOk, hubSupports, nowMs)` in `FlashHubStatusMath.kt`. Tested all 7 states in `FlashHubStatusMathTest.kt`.
- Verification & Mutation Checks: 100% test pass on Desktop JVM and Android host (`:core:messaging:jvmTest` [415], `:core:messaging:testAndroidHostTest` [572], `:core:enterprise:jvmTest` [115], `:core:enterprise:testAndroidHostTest` [41], `:ui:chat:jvmTest` [27], `:ui:chat:testAndroidHostTest` [27], `:app:compileDebugKotlin` and `:desktop:compileKotlinJvm` clean). Mutation checks proven: reaction gate bypass failed with `AssertionError`; group creation bypass failed with `ComparisonFailure`. Section 6 classification table filled for all 17 call sites.

**Plan B Phase B1: Directory Sync, Persistent Snapshot, and Layer 1 Offline Organization Trust (REMEDIATION COMPLETE 2026-10-14, `docs/plans/HUB-OFFLINE-ORG-TRUST-PLAN.md`):**
Executed Phase B1 and completed full remediation addressing all 11 verifier defects adhering strictly to `docs/plans/HUB-QUALITY-CONTRACT.md`:
- B1.1: Signed Wire Contract (`:core:hub-protocol`): Canonical tagged serialization `"flash-org-member-v1"`, delegation validity at statement issue time, future timestamp guard, `verifyWithDelegation`, and `preVerifiedDelegations` cache; DTOs `DepartmentSyncDto`, `DirectoryMemberSyncDto`, `GroupRosterDto`, `DirectorySyncDto` (clean KDoc without banned keywords); `PATH_DIRECTORY_SYNC = /api/v1/directory/sync`; wire specification in `docs/protocol.md`. Tested with 103 unit tests & 1,000 fuzz cycles (`OrgMemberStatementTest`, `DirectorySyncDtoTest`).
- B1.2: Server Endpoints & Monotonic Versioning (`:server`): Schema Migration 2 in `OrganizationDirectory.kt` (`org_member_statement`, `directory_state`, `directory_tombstone`, monotonic version columns); pre-signing statements at mutation time; Base64url cursor pagination `(updated_version, device_id)` on `GET /api/v1/directory/sync`; epoch reset forcing full resync; rate limiting (429 Retry-After). Route presence and constant consistency verified in `OrganizationDirectorySyncTest` and `RouteTableContractTest`.
- B1.3: Client Persistence Schema 14 (`:core:persistence`): Unicode NFD diacritic-insensitive search folding `foldForSearch` in `:core:common`; entities `OrgDirectoryMemberEntity` (indexing uppercase SHA-256 SPKI fingerprint and `displayNameFolded`, storing statement bytes), `OrgDepartmentEntity`, `OrgSyncStateEntity`; DAO `OrgDirectoryDao` with fast fingerprint lookups, diacritic-insensitive prefix search, and atomic transactional `applySyncBatch`. Schema 14 validated on JVM and Android host (`FlashJvmMigrationsTest`, `FlashMigrationsChainTest`, `OrgDirectoryDaoTest`).
- B1.4: Client Sync Engine (`:core:enterprise`): `OrgDirectorySync` single-flight request deduplication via `Mutex` and `Deferred`, multi-page fetch loop with atomic staging (failure atomicity), clock skew detection (|skew| > 5 min), bounded lease timestamping `min(nowMs, serverTimeMs + 5 min)`, hard security lockout on root key mismatch, stale serial protection, Rule 8 conflict resolution (dropping devices with multiple conflicting keys), jittered exponential backoff, and inspectable `isBackedOff`. Probe `org.snapshot.applied` emitted and updated in `docs/testing/PROBES.md`. Shared test harness `src/sharedTest/kotlin` verified across both `:core:enterprise:jvmTest` (140 tests) and `:core:enterprise:testAndroidHostTest` (50 tests).
- B1.5: Verification, Remediation & Benchmarks: All 11 verifier defects (D1-D11) resolved. Both mutation checks (Mutation 1: statement verification bypass with matching delegation failing scope `ORGT-U12b` caught at line 408; Mutation 2: stale serial check `ORGT-U11` caught at line 264) executed and restored. Scale benchmark `EXP-022` updated in `logs/experiments.md`: 5,000-member full sync (11.2s), second conditional sync with 0 updates (3 ms), SQLite footprint (2.82 MB, ~564 B/member), and 20,000-member scale analysis. Phase B1 complete; do not start B2.

**Plan B Phase B0: Offline Organisation Trust Verification Spikes (REMEDIATION ROUND 2026-10-14, `docs/plans/HUB-OFFLINE-ORG-TRUST-PLAN.md`):**
Executed foundational verification spike adhering strictly to `docs/plans/HUB-QUALITY-CONTRACT.md`:
- B0.1: Desktop proven by real TLS socket handshake test (`DesktopEngineTlsBindingTest`) and crypto test (`PersistedFlashCryptoTest`); Android: proven on physical handset (Infinix X6882B, Android 14, API 34) via instrumented test `IdentityKeyBindingInstrumentedTest` and live TLS port 45822 handshake, mutation-checked (test ORGT-B01 PASS; run by an agent session at owner request; owner to confirm).
- B0.2 mapped: Unpaired peers complete TLS handshake and `FLASH_WS_HELLO`; admitted to `SessionRegistry` up to 24 concurrent sessions. Frame isolation enforced at application gates (`RealFlashChatRepository` 17 `isTrustedPeer` sites, `HubChatBridge`, `RosterGroupGate`).
- B0.3 proven: `savePin` stores only raw fingerprints (no persisted source tag); ORG is derived dynamically from verified snapshot at read time. TOFU pins can be authoritatively overwritten by verified statement fingerprints.
- B0.4 verified: Server `device_registry` and `dir_members` already hold all metadata needed for member statements.
- B0.5 resolved: `OrgMemberStatement.verify` validates `delegation.isValidAt(statement.issuedAtMs)`; offline freshness bounded by `offlineGraceDays` (default 30 days) to prevent 90-day delegation expiry lockout.
- B0.6 tested and mutation-checked (`HubChatBridgeTest`): Unpaired cross-department senders receive standing `UNKNOWN` under own-department directory scoping and are rejected as `HubInboundOutcome.REJECTED`. Mutation check confirmed failure when standing check bypassed.
- B0.7 mapped: Candidate dial sets identified in `RememberedRoutes.sightings` and connection planner for ORG budgeting.
- B0.8 confirmed: Next free Room schema is 14; next free server directory migration is 2.
Compilations green on `:app:compileDebugKotlin` and `:desktop:compileKotlinJvm`. Physical device check `ORGT-B01` passed on Infinix X6882B (run by an agent session at owner request; owner to confirm). Phase B0 complete; do not start B1.

**UI polish and feature roadmap implementation (Phases 0, 1, 2, 3 complete 2026-10-06, `docs/ui/UI-POLISH-AND-FEATURE-ROADMAP-PLAN.md`):**
Full cross-platform implementation across 4 polish & feature phases:
- Phase 0: P0 bug fixes & dead UI actions (`FlashCameraCapture` platform integration, themed close icon buttons in Adaptive Detail Panes, whole-card voice message tap playback, unpaired call participant fallback names).
- Phase 1: High-priority ergonomics & screen upgrades (complete redesign of Adaptive Detail Panes with category badges, shimmer progress, SHA-256 verification card, action dock; transfers screen refined with FAILED vs CANCELLED/DECLINED split, clear history, bulk pause/resume; settings screen 5-category expandable cards with search and reset; bottom nav auto-hide on rapid scroll with spring re-entry).
- Phase 2: Micro-interactions & fluid motion polish (reaction chip scale bounce & 4-particle radial puff with Tick haptic and reduceMotion snap; outgoing message spring launch physics; voice recording gesture physics with rubber-band slide-to-trash & morph, drag-up hands-free padlock lock and breathing red dot; transfer progress bar velocity shimmer scaling with throughput; bottom nav tab hop directional ±5° tilt and reselect pulse ring).
- Phase 3: Major feature flows & visual capabilities (native in-app message forwarding sheet with multi-select up to 5, quote preview, search; composer attachment pre-send staging tray carousel with remove, caption input, batch dispatch; per-conversation shared content viewer with 4 tabs Media/Files/Audio/Links; pinned messages banner with smooth scroll and 700ms pulse glow; real-time audio speaking ripple in calling UI modulating avatar glow waves and active speaker border ring in group video grid; swarm transfer block availability piece map canvas matrix).
All unit tests green in `:ui:chat`, `:ui:callui`, `:core:messaging`. Clean compilation on `:app:compileDebugKotlin` and `:desktop:compileKotlinJvm`. Physical device checks owed: `UIP-01`…`UIP-10` in `docs/testing/TEST-BACKLOG.md` §4y.

**Group swarm file transfer (ADR-070 to ADR-075, SW-0 to SW-11 built and unit-tested, SW-12 device checks owed, ON BY DEFAULT since 2026-10-19 by owner decision O-8, not device-verified):**
Pure sans-IO engine (`:core:swarm`), Room persistence (`SwarmContentEntity`, `SwarmTombstoneEntity`, `SwarmDao`, migration 6→7), storage I/O with whole-file SHA-256 validation and name collision avoidance, host driver and binding (`FlashSwarm`, `SwarmDriver`, `SwarmHostBinding`, `GroupGate` GM-5), origin cancel propagation with cryptographic tombstones, delete-for-everyone wiring, Android 15+ timeout suspension without tombstones, retention cleanup, wake-up wiring across hosts, friendly failure sentences in `TransferFailureText`, recovery tests for all 7 wait reasons (`SwarmWaitReasonRecoveryTest`), and full UI-055 availability UI (`FlashSwarmUiMath`, bubble detail lines & safe-to-leave indicators in `FlashFileMessageCard`, `FlashTransfersScreen` status lines, notification origin cancel & detail lines, settings toggles in Android and Desktop hosts). All unit, property, and host lifecycle tests green. The master switch is ON by default since 2026-10-19 (owner decision O-8; an explicit opt-out is stored and wins) — see `Current Phase` above. Device checks owed: `SWM-07`…`SWM-29` and the default-on checks `SWM-46`/`SWM-47` in `docs/testing/TEST-BACKLOG.md` §4w.

**Group membership by group id + secret (Track GM, GM-1 to GM-10 built and verified, GM-11 next):**
Cryptographic primitives in `:core:security:group` (`GroupSecret`, `GroupSecretKdf`, `GroupSecretCommit`, `GroupProof`), Base64Url codec, `GroupInvite` & `GroupInviteCodec` (golden vectors asserted on JVM and Android host tests), Room persistence schema step 7 → 8 → 9 → 10 (`group_secret`, `group_invite`, `group_join_request`, `group_rotation`, `group_settings`, `group_preferences`), `GroupSecretStore` port & `RoomGroupSecretStore` adapter, Auto Backup and Data Extraction database exclusions. `gs1` advertised in `localFeatures` across Android and Desktop engines. Group wire frames (`GsHello`, `GsChallenge`, `GsProof`, `GsResult`, `GsJoinRequest`, `GsJoinDecision`, `GsRosterPreview`, `GsStale`, `GsSecretRequest`, `GsSecret`) with non-throwing `GroupFrameCodec` bounds checking. Live session ephemeral mutual proof state machine `GroupProofSessions` (in-memory `provedGroups`, cleared on session down, never persisted, 20s timeout, 1 in-flight per peer/group, 5 failures / 10 min rate limiter, dummy responder privacy oracle protection, stale epoch handling, TLS session fingerprint binding). Group gate (GM-5) and proof interception in `:core:messaging`. Joining via invite links, proofs, join requests, manual approval, auto-approval under policy "open", non-admin request forwarding, refusal with secret cleanup and vouch revocation, and charter invite trust root seam (GM-4). Member removal with atomic tombstone + secret rotation (GINV-4, GM-6), startup recovery of unrotated tombstones (`recoverUnrotatedTombstones`), live secret handover under `allows(CHAT)` and `removedIds` exclusion (SW-0, security 10.2), concurrent admin rotation resolution (smaller `rotationId` wins; loser re-rotates at `newEpoch + 1` with its removals and broadcasts via `GsStale`), and "Change group code" (`reason = MANUAL`). Voluntary leave does not rotate secrets by default (ADR-076). Pre-GM v2 group upgrade to epoch 1 with notice (`reason = UPGRADE`, `prevEpoch = 0`) on admin open/startup or invite creation; secret spreads by handover; concurrent admin upgrades resolve by tie-breaker; legacy `g-` groups never upgraded; pre-GM member on older build unaffected; verified in `GroupUpgradeTest` (`GMB-09`). Finding members via address hints and discovery fallback (GM-8): invite's address hints dialed in strict order; 30 s deadline fallback to discovery showing M-03 ("Waiting for a member of <group> to be nearby."); Table 8.3 user-facing sentences in `GroupMembershipStatusText`; proof with any discovered member advertising `gs1` over unnamed session without TOFU trap; host hint dial hooks across Android and Desktop engines. Signed group settings and device-local preferences (GM-9, ADR-074): `GroupSettings` with canonical domain `flash-gset-v1`, monotonic versioning, `opId` tie-breaking, Room schema step 9→10 (`group_settings`, `group_preferences`), `GroupSettingsDao`, `GroupPreferencesDao`, `GroupLocalPreferences` (device-local, never on wire). Transported via `GroupWireFrame.Bundle` with forward-compatible codec. Admin signature verification, `isGroupJoinOpen`, `inviteSharers` restriction, `GroupGate` (`FILE_SERVE` checks `settings.swarmServing && prefs.serveToGroup`), `addMembers` (`membersMayAdd` permission checked on issuance and `GroupSignatureRules.checkCert`), and `maxMembers` capacity bounds. Membership UI (GM-10, UI-053, UI-054): `FlashGroupSettingsSheet` for signed rules + device preferences, `FlashGroupInviteSheet` for `flash://g/1/...` invite sharing, `FlashJoinGroupDialog` for pasting and deep link confirmation (`flash://g/*` Android intent filter), `FlashInlineInviteCard` (O-14), `FlashJoinRequestRow` with applicant badge and Approve/Decline in members sheet, and per-group collapsed notifications in `FlashNotificationManager` and `DesktopNotificationManager`. All unit, property, and Android host tests green (`GroupSettingsTest`, `GroupDiscoveryTest`, `GroupMembershipStatusTextTest`, `GroupUpgradeTest`, `GroupRotationTest`, `GroupJoinTest`, `GroupSignatureRulesTest`, `GroupProofSessionsTest`, `GroupFrameCodecTest`, `SignedGroupsTest`, `FlashGroupSettingsMathTest`, `FlashGroupInviteJoinMathTest`, Room migrations 7→8→9→10). Physical checks tracked in `docs/testing/TEST-BACKLOG.md` §4x (`GSET-01`…`GSET-04`, `GMB-01`…`GMB-14`).

**Group trust, discovery resilience and the member-removal ripple: built and unit-tested 2026-09-29/30, none of it device-verified.**
ADR-044 V0–V2 (signed v2 groups, vouched introductions so a group of up to 20 needs each member paired with the owner only, the owner's
Remove action, and the removal-ripple fixes: a device removed while offline is told when a member reconnects, a removed or left device
cannot send and sees a notice instead of the composer, and the call gate needs an active roster row), ADR-057 (session ceiling 24) and
ADR-047 DR1–DR3 + DR5 are implemented. Every device check they owe is listed in `docs/testing/TEST-BACKLOG.md` (GT-01…GT-03, SC-01/02,
DR-01…DR-04, MIG-01/02, MEAS-*, older CALL-/GRP-/PC-/OLD- items). **Postponed by the owner** (ADR-056, `docs/FUTURE-OPTIMIZATION.md`,
do not start unasked): DR4 QR, DR6 BLE, DR7 Wi-Fi Direct, FO-04 group attachment fan-out, the scale measurement (PC6 / MEAS-02, ADR-044
V3) and group size 32.

**Chat and group sync audit implemented 2026-09-30 (ADR-059, ERROR-084): desktop session-up edges, every outbox retry deadline kept,
group read ticks, catch-up receipts to the author, catch-up labels for attachments, desktop rename propagation, Message Info
sheet (UI-051) and the catch-up banner (UI-052). Unit-tested and mutation-checked, none device-verified: `CGS-01`...`CGS-07`,
`DNAME-01`/`DNAME-02` in `docs/testing/TEST-BACKLOG.md` section 4g.**

**Group call end fixed in code 2026-09-30 (ADR-060, ERROR-086, still OPEN): a group call can always be closed.** The owner's report (a call that
needed a force-stop on Windows and some phones) was the 30 s solo timer cancelling its own teardown. `endSession` now publishes ENDED and
calls `onEnded` before any native work, ENDED is sticky, the coordinator drops an ended session, and rings / dials / joins have timeouts; legs
that never answer are pruned, the connection-mode `busy` set holds the participants (`FlashCallUiState.busyPeerIds`), and the planner
keeps every endpoint of a device (ERROR-085 follow-up). Unit-tested and mutation-checked, none device-verified: `GCALL-01`...`GCALL-07` in
`docs/testing/TEST-BACKLOG.md` section 4i. Not done: group call log rows. Committed on 2026-10-01 in one commit with the ERROR-087/088 work
and the edits of another session that shared files with it (see `logs/handoff.md`).

**Desktop push-to-talk (ADR-058, built and unit-tested 2026-09-30, not device-verified):** `:core:ptt` is Kotlin Multiplatform (Android + JVM)
behind an audio-device seam, so the Windows app runs the same PTT engine as the phones and shares the session card (`:ui:callui`). Device
checks: `PTTD-01`…`PTTD-07` in `docs/testing/TEST-BACKLOG.md`. This was the owner's chosen first step toward future iOS and Linux support; the
larger refactors (NET-1, ENG-1, MSG-2, APP-2) stay rejected or deferred, and D1 = Option B stands.

**Adaptive UI — phone → tablet → desktop:** AD-1…AD-6 implemented (fully or in part) on 2026-09-18; AD-7 partial; AD-8 not started; none
device-verified (status re-checked against the code 2026-09-24; per-phase detail in `docs/migration/ADAPTIVE-UI-PLAN.md` §2.3). Premium
chat UI components UI-001–UI-050 are implemented except the UI-045 quality gate (it runs after device verification). Authoritative live
status: `logs/handoff.md` + `docs/ui/ui-research-index.md`; authoritative plan for sizing/resize/pane/layout work:
`docs/migration/ADAPTIVE-UI-PLAN.md` (AD-D1's desktop-scale decision is recorded in its §5.1: OS scale baseline + a desktop-only UI-scale,
Android's look preserved or improved).

**Before any layout, sizing, density, resize or pane work, read `docs/migration/ADAPTIVE-UI-PLAN.md`.** It recorded three defects on 2026-09-15 (the desktop conversation rendered in the list pane; no desktop sizing policy existed, so everything looked phone-sized; Android had no adaptive layout). All three have code fixes since 2026-09-18 (AD-3, AD-1, AD-6) that still await owner device checks.

## Stable Features

"Stable" here means implemented and unit-tested; it is called device-verified only where a source says so.

- Architecture: modular Kotlin Multiplatform libraries (`core:*`, `ui:*`) hosted by the Android app and a Windows desktop app that share one
  engine, one chat repository and one UI (ADR-008, ADR-036; `docs/migration/`).
- Transport and identity: a WebSocket mesh over TLS with pinned device identities; NSD/mDNS discovery plus the DR1–DR3/DR5 resilience
  sources; one connection planner with ECO / STANDARD / BOOST modes (ADR-016, ADR-035, ADR-040, ADR-045, ADR-047, ADR-048, ADR-057).
  Chat and chunked file transfers both ride that WebSocket mesh (ADR-016), not the raw TCP sketched in §3.
- Pairing v2: commit-then-reveal code bound to both TLS identities (ADR-042). **Pairing, chat, calls, transfers and upgrading an install
  with v1 pairings were device-verified by the owner on 2026-09-23** (`logs/handoff.md`).
- Chunked transfer: framing v2, each chunk's SHA-256 verified before it is written, resume from the persisted done-set (`TransferEntity`),
  multi-stream dispatch, pause / resume / retry (ADR-014, 015, 018, 019, 021). BLAKE3 was deferred on purpose (ADR-010): SHA-256 is the
  documented hash. Pause intent does not survive process death (ADR-021 "revisit").
- Chat and groups: text, replies, reactions, typing, drafts, file / image / video / voice attachments, a durable outbox; legacy groups
  (≤ 6) and v2 signed groups (≤ 20: owner-signed roster, vouched members, owner remove); 1:1 and group voice / video calls; push-to-talk
  (ADR-025, 030, 031, 032, 044; on Windows desktop too since ADR-058, unit-tested only).
- Premium chat UI (`docs/ui/`, UI-001–UI-050 except UI-045) with the `Flash*` design system.
- Documentation, logging and the device-test backlog strategy (§5–§10, §35).

## In Progress

- **Owner device checks** of everything above (`docs/testing/TEST-BACKLOG.md`, including `PTTD-01`…`PTTD-07`), then the UI-045 quality gate.
- Open audit items (`docs/audit/2026-09-28-architectural-audit-and-tasks.md`): §3.2, S6, §3.11. §3.6, §3.4, §3.7 and the Linux CI vault
  were fixed and unit-tested 2026-09-30 (device checks `AUD-01`...`AUD-03`; ERROR-073 stays OPEN until `AUD-01`).
- **Fixed in code 2026-10-01, unit-tested and mutation-checked, NOT device-verified (both ERRORs stay OPEN):** ERROR-087 / ADR-062 (a chat
  showed unread after it was opened: the repository's full-row conversation upsert reset the read cursor, pin and mute; it now refreshes
  the stored row inside the insert's transaction, a close flushes the acknowledgement, system back closes the chat, a new message
  unarchives) and ERROR-088 / ADR-061 (a group call from a member not paired with the others did not reach them: a call's members now come
  from the roster, announcements dial the member first and apply the live-key gate per frame, undelivered invites are re-offered, members
  without a leg hear the presence tick so they see the banner and can Join, the caller sees "Not reachable yet"). Still open there:
  `onStop` with a chat open, a member nobody can reach, hosts ignore a refused start (UNREAD-05, GCALL-10). Device checks `UNREAD-01`...`05`,
  `GCALL-08`...`10` in `docs/testing/TEST-BACKLOG.md` section 4j. Committed together with ERROR-086/085 and the other session's edits on 2026-10-01 (see `logs/handoff.md`).
- **Fixed in code 2026-10-03, unit-tested and mutation-checked, NOT device-verified (ERROR-098 / ADR-068 and ERROR-099 / ADR-069 stay OPEN):** feature-completeness audit
  fixes FA-1 (every host checks the whole received file; a mismatch fails the transfer on both ends), FA-2 (a receive that cannot fit is refused by name), FA-3
  (failures are worded for people) and FA-6 (an empty file is a visible Failed row). Device checks `FA-01`, `FA-02`, `FA-03`, `FA-06`. FA-4 (persist transfer identity)
  and FA-5 (multi-file / folder picker) are not done.
- **Chat edge-case audit 2026-10-01 (docs only, nothing run, nothing fixed):** `docs/audit/2026-10-01-chat-edge-case-audit.md` (190 cases:
  26 gaps, 63 not checked), ERROR-089...094 (all OPEN) and device tests `EDGE-01`...`EDGE-18` (backlog section 4k). Answers the owner's
  "what if the group creator is gone": the group keeps chatting but its roster is frozen; **the fix path (D, then A) is the owner's decision, so
  write no ownership code until it is made**.
- **Fixed in code 2026-10-01, unit-tested and mutation-checked, NOT device-verified (ERROR-095 stays OPEN):** ERROR-095 / ADR-064 (a group call
  from a caller not paired with every member left them out silently: a legacy group has no trust path to them, and creation silently
  made legacy groups while members were offline. Creation now refuses an offline invitee by name, the call screen shows "Not paired with
  you", Android toasts a call that cannot be placed, and an ended group session no longer answers invites "busy"). An existing legacy
  group stays limited: make a new group. Device checks `GCALL-11`...`GCALL-14` in `docs/testing/TEST-BACKLOG.md` section 4l.
- **Fixed in code 2026-10-01, unit-tested and mutation-checked, NOT device-verified (ERROR-096 stays OPEN):** ERROR-096 / ADR-065 (a group
  call member that joined late was never connected to an earlier joiner when the inviter's one relayed `GroupJoin` did not reach it: the
  higher-id device never offered and the lower-id leg waited CONNECTING for the whole call. Accepting now tells every other invited
  member directly, a presence adopts a missing leg, and an answerer that gets no offer nudges its peer 3 times). Two causes are **not
  proven** (why the relay was missing; why the Android sent no presence in the captured window): capture from before the accept on
  every device. Device checks `GCALL-15`...`GCALL-17` in `docs/testing/TEST-BACKLOG.md` section 4m.
- **Fixed in code 2026-10-01, unit-tested and mutation-checked, NOT device-verified (ERROR-097 stays OPEN):** ERROR-097 / ADR-066 (another AI's
  group-video audit checked claim by claim: 9 real defects fixed, the rest wrong, by design or deliberately not applied. Camera off stops
  current watchers, a lost video request is asked again after 5 s, a departed peer's late request adds no watcher, a denied pin in compact
  mode asks nobody else, a muted mic is never a talker, the encoder floor fits the copy and drops on every voice-priority rung, every group
  leg has its own voice-priority governor, a tile composes a native surface only while it has a picture, and a leg `Disconnected` for 10 s is
  rebuilt). Not changed on purpose: the CPU threshold, LOW-tier capacity, legacy-peer compatibility. Device checks `GVID-01`...`GVID-07`
  in `docs/testing/TEST-BACKLOG.md` section 4n; measurement `MEAS-09` added.
- **Fixed in code 2026-10-06, unit-tested and mutation-checked in part, NOT device-verified (ERROR-105 stays OPEN):** ERROR-105 / ADR-078 / ADR-079 (the five open call items of ERROR-104: a busy or refused microphone has its own end reason, a refused camera answers audio-only with a notice, a stopped camera or failed flip shows a banner with Try again, data saver / Show fewer tiles say why, and a 1:1 voice call can add a camera mid-call through the `cv1` HELLO token and `Status.vu`, the caller offering). Group voice-to-video is NOT built. Device checks `CALLMEDIA-01`...`05`, `GVID-09`, `VUP-01`...`04` in `docs/testing/TEST-BACKLOG.md` section 4y3. `:desktop:jvmTest` has one unrelated failure (ERROR-106, OPEN).
- **Ink launch splash, built 2026-10-06, unit-tested, NOT device-verified (UI-056 / ADR-080, `docs/ui/launch-splash.md`):** on Android and desktop the pen writes "Flash" in Hershey Script 1-stroke, then the bolt. It plays only on a cold start (one gate per process / application) and always to the end (about 3.45 s, 6 s ceiling). It is skipped for call-answer and PTT launches, and Settings → "Launch animation" turns it off. The font licence acknowledgement is in `NOTICE` and the third-party notices. Device checks `SPLASH-01`...`08` in `docs/testing/TEST-BACKLOG.md` section 4za.
- **Adaptive UI upgrade** (`docs/migration/ADAPTIVE-UI-PLAN.md`): code exists for AD-1 (UI-scale density multiplier, persisted), AD-2 (automatic list-pane width + a 640×480 dp minimum window; **no draggable splitter**, AD-D3 still open), AD-3 (conversation in the detail pane on both hosts), AD-4 (keyboard shortcuts only; pointer idioms and AD-D5 selection not done), AD-5 (580 dp bubble cap), AD-6 (Android navigation rail ≥ 600 dp and two-pane layout; width measured manually, no fold-posture support; AD-D4 not formally answered) and part of AD-7 (desktop keeps the open conversation across tab switches). None of it is device-verified.

- **Fixed in code 2026-10-06, unit-tested, NOT device-verified (ERROR-112, ERROR-113, ERROR-114 stay OPEN):** joining a group by invite and members-may-add (a device added by a plain member never got its cert, the invite proof raced with itself when the inviter was already connected, the UI opened a chat titled with the group id; ADR-082). The desktop approval that never completed at 09:34 is not proven. Device checks `GJOIN-01`...`GJOIN-03` in `docs/testing/TEST-BACKLOG.md` section 4zf.
- **Fixed in code 2026-10-06, unit-tested, NOT device-verified (ERROR-115 stays OPEN):** invite follow-ups (ADR-083): a stale or rejected invite link says so instead of waiting for ever, the join dialog names a known inviter, and the admin's join request row marks an unpaired requester. Device checks `GJOIN-04`...`GJOIN-06` in `docs/testing/TEST-BACKLOG.md` section 4zf. Open owner decisions on link expiry and a pending-join row are in `logs/handoff.md`.
- **Group swarm + group membership by id + secret (docs only, 2026-10-04, nothing built):** plan `docs/transfer/GROUP-SWARM-IMPLEMENTATION-PLAN.md` (tracks SW-0..SW-12 and GM-1..GM-11). SW-0 wrote ADR-070..ADR-075 (all **PROPOSED**, awaiting the owner), `docs/protocol.md` "Group swarm wire FSW1 v1" / "Group membership v1" and `docs/security.md` section 10. The owner decided every member receives group files whether or not it is paired (O-5 replaced) and reversed ADR-044's group-secret rejection (D1). **No swarm or membership code before the ADRs are accepted;** the first code phase is GM-5 (the group gate).
- **Built 2026-10-09 by three parallel agents, unit-tested, NOT device-verified, NOT committed** (summary: `docs/reports/2026-10-09-overnight-report.md`):
  group history sync (ADR-100, UI-057, ERROR-126/127, Room schema 13, tests `GSY-01`...`GSY-12`), the radio / Bluetooth serial link groundwork
  (ADR-101 PROPOSED, `docs/network/RADIO-WIRE-FORMAT.md`, BT-00 tool `:desktop:radioLinkTest`, tests `BT-00`, `BT-09`...`BT-17`; pairing-key
  adapter and `FlashTransportType.BLUETOOTH` not built) and screen share in calls (ADR-102, desktop presenter, all receivers; Android presenter NOT
  built; tests `SHARE-01`...`SHARE-14`, EXP-024).
- **Fix round 2026-10-09, unit-tested, NOT device-verified, NOT committed:** every finding of the three audits (`docs/reports/2026-10-09-review-overnight-code.md`,
  `-sweep-modules.md`, `-release-readiness.md`) was fixed or explicitly deferred by three agents (`-fix-calling-radio.md`, `-fix-messaging-transfer.md`,
  `-fix-library-release.md`; ERROR-138...167, ADR-103/105/106). Library prepared as **2.1.0-beta** (versionCode 3, desktop 2.1.0): the vendored
  webrtc-kmp fork is now published under `com.transfer.flash` (ADR-103) so core-calling / ui-callui resolve. A release signing key exists outside
  the repo (`~/.flash-signing/flash-release.jks`, config in the git-ignored `keystore.properties`); back both up. Deferred: G8 re-pull, R-19 wire version,
  Android presenter, `Rejected` handlers need `WRITE_FAILED` in three hosts.
- **Enterprise hub contract, built 2026-10-12 (Phase 1 of the server-hub audit fixes, ADR-107..110, ERROR-170..175), unit and contract tested, NOT device-verified:** new KMP module `:core:hub-protocol` is the single definition of the hub wire (relay wire v2 handshake, REST bearer, enrolment proof of possession, certificate chain rules, revocation list v2); the server and clients depend on it. Spec: `docs/protocol.md` "Hub relay wire v2 and hub REST contract v1". Wire v1 is gone. Later phases (server hardening, client, admin UI) are marked `// PHASE-N:` in the code and listed in `logs/handoff.md`. Device checks `HUB-01`...`HUB-12` in `docs/testing/TEST-BACKLOG.md` section 4zw.
- **Hub second-pass review fixes REV-01..REV-16, built and unit/e2e tested 2026-10-13, NOT device-verified, NOT committed (ADR-127, ERROR-380..395):** relay and limiter use one client-address resolver with trusted proxies and IPv6 /64, canonical request paths, data at rest (owner-only files, sealed TOTP seeds), delegation revocation (`keytool revoke`, console install), session expiry, constant join-request answer, setup token at begin, mailbox ack by sender, signer replacement by recovery code, log hygiene, audit chain v2, root pin and delegation serial persistence. `docs/protocol-routes.txt` is the checked list of every REST route (`RouteTableContractTest`). Open owner decisions are ADR-127 P-1..P-6. Device checks `HUBR-01`...`HUBR-08` in `docs/testing/TEST-BACKLOG.md` section 4zzzzzz.
- **Hub client extracted into `:core:enterprise` (ADR-128, 2026-10-13), unit-tested, NOT device-verified:** moved from `:core:network`, packages renamed to `com.transfer.flash.core.enterprise[.relay]`, no behaviour change; plan `docs/plans/CORE-ENTERPRISE-EXTRACTION-PLAN.md`; device check `EXTR-01`.
- **Flash Hub integration, DESIGNED AND PLANNED ONLY 2026-10-14 (nothing built, nothing verified; ADR-133..138):** Hub tab for enrolled devices that replaces Transfers (UI-058, `docs/ui/flash-hub-tab.md`), offline organisation trust on the LAN (Plan B), department heads with scoped console logins and invite roles, directory privacy option C (hidden departments), plaintext announcements. Start at `docs/plans/FLASH-HUB-INTEGRATION-ROADMAP.md`; build order Plan B first. ADR-135 (hub-signed roster statement) was ACCEPTED by the owner on 2026-10-14 and every roadmap question is answered (D9-D11, "all recommended"); nothing is built. Every phase must satisfy `docs/plans/HUB-QUALITY-CONTRACT.md` (the minimum is a failure); prompts for the implementer and a verifier are in `docs/plans/HUB-PLANS-PROMPTS.md`; group message encryption is parked as FO-27. FO-18 (multi-org) and FO-19..26 are parked. Device checks `ORGT-`, `DEPH-`, `PRIV-`, `ANN-`, `HUBT-` in `docs/testing/TEST-BACKLOG.md` section 4zzzzzzzzz.
- **Hub hardening round, built 2026-10-14, unit-tested, NOT device-verified, NOT committed unless `logs/handoff.md` says so (ADR-129..132):** FO-13 hashed revocation list v3 (older clients ignore it, update hub and clients together), FO-15a mailbox payloads sealed with `data.key` (back it up; FO-15b whole-database encryption still deferred), FO-14 approver phone that co-signs delegation install, admin creation, signer replacement and approver change (server, console card, hub client, Settings dialog "Approve admin requests"; no QR yet; fail closed when the phone is revoked, recovery code removes it), and the desktop chat DB key wrapped with Windows DPAPI. Device checks `RVH-01`...`03`, `MBX-01`/`02`, `CDK-01`/`02`, `APPR-01`...`08` in `docs/testing/TEST-BACKLOG.md` section 4zzzzzzzz.

## Not Yet Implemented

- **Wi‑Fi Direct transport.** No `WifiP2pManager` code exists (verified 2026-09-24); postponed (ADR-056, FO-03). The concept and the transport
  abstraction only.
- **Adaptive layout remainder:** fold posture (AD-6 / AD-D4), full resize state continuity across breakpoints (AD-7), and the physical-device adaptive quality gate (AD-8). (Desktop draggable splitter `AD-2` in `DesktopAdaptive.kt` and desktop pointer/context-menu idioms are implemented in code; see `docs/migration/ADAPTIVE-UI-PLAN.md`.)
- **Device verification** (not missing code): the groups / discovery-resilience / removal work above, the adaptive UI, Hub readiness (`HR6`–`HR11` / `IFREV-*`), desktop resume / inline video (`DESK-RESUME-01`, `MEDIA-PLAY-*`), Batch 1–4 remediation (`MODREV-01..07`), and the premium UI quality gate UI-045.
- **Performance benchmarking on devices:** EXP-001…EXP-017 are individual findings, not the benchmark matrix of §23; the MEAS-* tests
  (chunk size, streams, LAN vs hotspot, thermals) and the UI-042/UI-043 device numbers are owed, and the scale measurement is postponed.
- **Background transfer as a supported claim:** a foreground service (`connectedDevice|dataSync`) and a 15-minute WorkManager wake-up
  exist (ADR-041), but background liveness differs by handset (EXP-002: Samsung 90 %, Infinix 4 %; Transsion's freezer), so do not claim
  it is fully supported.
- **Group gaps, accepted or open:** Hub-linked groups support end-to-end encryption (`GROUP_SEALED_V1` / `GROUP_KEY_DIST_V1` with epoch rotation on membership change, HR10), whereas direct/LAN `g2-` and legacy groups do not use per-sender keys (so a removed LAN member keeps what it already received and can read what a member that has not yet heard of the removal sends); a lying owner can vouch a key it controls; vouched members get no files (FO-04); a call leg already established is not re-checked after a removal; a non-owner in a v2 group still sees "Add members" and it fails silently; legacy groups keep the forgeable membership of ERROR-082 by the owner's decision.
- **Persisted pause intent** for transfers, and BLAKE3 (deferred until a benchmark asks for it).
- **Platform media & key rotation gaps:** `E2eFrameCodec` static per-pairing key rotation (~2^32 GCM nonce cap), Linux/macOS native inline video playback, and OS mic-mute detection on Desktop / Android API `<29` remain open (`docs/audit/2026-11-19-feature-module-remediation.md`).

## Known Risks

- Android version differences in Wi‑Fi Direct behavior.
- Permission changes across API levels.
- Background execution restrictions.
- Device-specific Wi-Fi behavior.
- Storage performance becoming the bottleneck.
- Wi‑Fi Direct not always being faster than LAN.

---

# 30. Definition of Done

A feature is not considered complete merely because the code compiles.

A feature is considered complete when:

- Implementation exists.
- Relevant tests exist or testing is explicitly documented as not practical.
- Build succeeds.
- Physical-device behavior is verified when networking is involved.
- Errors are handled.
- Important limitations are documented.
- Progress is logged.
- Handoff state is updated.
- Commit is made where appropriate.

---

# 31. Golden Rules for Every AI

1. **Read before editing.**
2. **Verify assumptions against current Android documentation.**
3. **Do not trust chat history to preserve project state.**
4. **Write important knowledge into the repository.**
5. **Log errors and their real fixes.**
6. **Record failed approaches so they are not repeated.**
7. **Use small, understandable changes.**
8. **Test on physical Android devices for networking features.**
9. **Measure performance instead of guessing.**
10. **Never silently change architecture.**
11. **Keep LAN and Wi‑Fi Direct behind a shared transport abstraction.**
12. **Protect user files and connection credentials.**
13. **Leave the project in a state another AI can immediately continue.**

---

# 32. Fast Start for a New AI Chat

When a new AI begins work, the first response/action sequence should effectively be:

```text
1. Read AGENTS.md
2. Read logs/handoff.md
3. Read logs/progress.md (latest entries first)
4. Read relevant docs (for UI: docs/ui/flash-premium-chat-ui-implementation.md + ui-research-index.md)
5. Inspect git status + recent commits
6. Inspect the implementation
7. State the current project state internally
8. Make the requested change
9. Test it
10. Log the result — and add any test not done yet to docs/testing/TEST-BACKLOG.md (§35)
11. Update handoff.md
```

The project owner's expectation is **continuity across AI systems**.

A new AI should feel as though it is joining an ongoing engineering team, not starting a project from zero.

---

# 33. Owner Preference: Transparent Engineering Memory

The project owner specifically wants extensive documentation because different AI systems may be used during development.

Therefore, when in doubt about whether something is worth recording, prefer recording it when it could help another developer/AI understand:

- why something was implemented,
- why another approach was rejected,
- what failed,
- how it was fixed,
- what was tested,
- what remains,
- or what the next step should be.

The repository should serve as the project's long-term engineering memory.

---

# 34. Premium Chat UI — Research-First Rules

Flash messaging UI is a **separate, high-quality track** from the LAN MVP home screen. Networking stays independent of UI.

### Authoritative documents

| Document | Role |
|---|---|
| [`docs/ui/flash-premium-chat-ui-implementation.md`](docs/ui/flash-premium-chat-ui-implementation.md) | Master plan: all UI-001–UI-045 requirements |
| [`docs/ui/ui-research-index.md`](docs/ui/ui-research-index.md) | Component order, status, dependencies |
| [`docs/ui/component-doc-template.md`](docs/ui/component-doc-template.md) | Required sections per component |
| [`docs/ui/<component>.md`](docs/ui/) | Per-component research + design specs |

### Core rule

```text
Research → compare → design → document → implement → test → polish → approve → next component
```

**Do not implement a major chat UI component until its `docs/ui/*.md` file is at least DESIGNED.**

### Non-negotiable prohibitions

- No generic Material 3 chat app as the end state
- No default `TextField` / `OutlinedTextField` as the **final** composer
- No default Material message bubbles or `TopAppBar` as finished chat UI
- No stock Material Icons as the final visible icon system (system-mandatory exceptions only)
- No blind cloning of Telegram, WhatsApp, Signal, Slack, or Stream
- No Stream (or other proprietary chat) SDK/source incorporation (see ADR-003)
- No whole-screen implementation before component research

### Technology

- Kotlin + Jetpack Compose
- Material 3 / M3 Expressive as **infrastructure only** (semantics, a11y, layout, adaptive APIs)
- Centralized `FlashTheme`, `FlashColors`, `FlashTypography`, `FlashShapes`, `FlashSpacing`, `FlashMotion`, `FlashIcons`
- Verify current Android/Compose APIs before choosing animation or gesture approaches
- Document every new UI dependency (version, license, alternatives) before adding

### Component sequence (summary)

Implement in order tracked by [`ui-research-index.md`](docs/ui/ui-research-index.md):

1. **UI-001** Visual identity / design system  
2. **UI-037** Motion system (with UI-001)  
3. **UI-002** Icon system  
4. **UI-003** Chat list → **UI-004** Header → **UI-005** Bubbles → animations, selection, menus, reactions, replies  
5. **UI-011** Composer + **UI-012** Attachment + **UI-013** Send  
6. Media, voice, scrolling, search, states, group, P2P status, pairing, navigation, adaptive, dark/dynamic color  
7. **UI-042–UI-045** Performance, stress test, network UI simulation, quality gate  

Full requirements for each ID are in the master implementation doc.

### AI procedure for UI tasks

1. Read §34 documents and `logs/handoff.md`  
2. Identify next component from `ui-research-index.md` (owner may reprioritize)  
3. Fill component research doc (≥3 approaches where practical)  
4. Mark DESIGNED → implement **only that component**  
5. Build, preview, physical-device test, profile if needed  
6. Update component doc, `logs/progress.md`, `logs/handoff.md`, `docs/decisions.md` for architectural choices  
7. Do not start the next component until current one is verified or explicitly deferred  

### Provisional code warning

Exploratory UI under `app/.../ui/design/` and `app/.../ui/chat/` is **not accepted premium UI**. Re-evaluate or replace as each UI-00X component completes research.

### Completion definition (chat UI)

Chat UI is complete only when every major component has research + design docs, the visual/motion/icon/interaction languages are coherent, accessibility and dark mode work, performance is tested on real devices, and UI-045 quality gate passes. **Compiling is not sufficient.**

### Long-term quality target

Telegram-level fluidity + Signal-level clarity + familiar messaging patterns + **Flash-specific identity** + native performance + **P2P-aware UX** — without becoming a visual clone.

---

# 35. Test Backlog — REQUIRED (owner, 2026-09-29)

The owner develops **feature-first** and runs device tests, measurements and optimisation later, one by one, in
spare time. Untested work must therefore never be forgotten when the conversation moves on.

**File:** [`docs/testing/TEST-BACKLOG.md`](docs/testing/TEST-BACKLOG.md), the single list of every test owed.

### Rules

1. **Log before moving on.** Whenever work ends without its device/manual test (the usual case: the owner brings
   in another topic), add a test case to the backlog **in the same session**, before starting the new topic. Do
   not wait to be asked. The owner switching topics is exactly when this rule applies.
2. **Each test case has:** an ID in its section's series (`CALL-`, `GRP-`, `PC-`, `OLD-`, `MEAS-`, or a new prefix
   for a new area), setup, steps, a concrete **Pass** condition (log lines or numbers to look for), the source
   (ERROR/ADR/plan section), and `Status: TODO`.
3. **Recording results.** When the owner reports a test result, update the test's Status (`PASS` / `FAIL` /
   `BLOCKED` / `OBSOLETE`, with date, commit and devices), add an entry to the backlog's **Results log**, and update
   the source (ERROR entry status, plan's implementation log, component doc checklist). A FAIL gets a new
   `ERROR-NNN` in `logs/errors.md`.
4. **Never delete a test** (§27). Mark it instead.
5. **Measurements go last** (backlog §5, owner decision P8). Don't block feature work on them, and don't treat an
   estimate marked *(measure)* as measured.
6. Keep an existing plan's own "pending device check" lines too. The backlog collects them in one place; it doesn't
   replace them.

---

# 36. Parallel agents: one build at a time (owner, 2026-10-14)

Several AI CLIs (Antigravity, OpenCode, Claude Code) may work on this PC at the same time. The PC cannot run two Gradle builds at once
(8 CPUs, about 20 GB RAM, 2 GB per daemon), so **every Gradle command must go through the lock script**, run from your own worktree root:

```text
tools\flash-gradle.cmd <gradle args>          (cmd, Git Bash, OpenCode, Antigravity terminal)
powershell -File tools\flash-gradle.ps1 <gradle args>
```

- Never run `gradlew` / `gradlew.bat` directly. Exit code 75 means another agent is still building: wait, do other work, try again.
- Do not touch the connected phone unless the owner named you for a device session; never uninstall or clear the app.
- Details, streams, reserved numbers and log-fragment rules: `docs/plans/HUB-PARALLEL-AGENTS-PROTOCOL.md` (PROPOSED until the owner answers section 9).
- The cloud (remote) agent builds in its own sandbox and does not use this lock; it must not be asked to touch this PC's phone or files.

# 37. When generating or refactoring frontend code:
1. Consult @taste-skill for visual hierarchy, typography, and palette.
2. Run @impeccable critique to evaluate UX contrast and layout balance.
3. Apply @animate (Emil Kowalski guidelines) for all interactive states and easing curves.
