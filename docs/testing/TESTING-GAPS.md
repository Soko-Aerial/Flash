# Testing Gaps, Skips, and Risks

Tracks untested (`NONE`) and `WEAK` business rules ranked by risk, documented test skips / `@Ignore` entries, known flakes, tool limits, and hardware/infrastructure needs.

Device and manual tests remain in [`TEST-BACKLOG.md`](TEST-BACKLOG.md); this document links to their IDs without duplicating them.

---

## 1. Risk-Ranked Rule Gaps (updated 2026-12-31)

Rule ids are in [`BUSINESS-RULES.md`](BUSINESS-RULES.md). Across all **276 catalogued rules** (152 P0, 116 P1, 8 P2): **276 `COVERED`**, **0 `AMBIGUOUS`**, **0 `NONE`**, **0 `WEAK`**, **0 `WRITTEN`**.

### P0 — Security or data loss

| Rule | Status | Gap | Proposed / written test |
|---|---|---|---|
| — | — | **No P0 rule gap open** (`MTEN-R-014` closed by `MasterBackupScriptContractTest` + mutation check, 2026-12-13) | — |

### P1 — Wrong state or wrong user message

| Rule | Status | Gap | Proposed / written test |
|---|---|---|---|
| — | — | No P1 rule gap open (`HUB-R-013` and `OJR-R-015` closed by the owner's answers A-2 and A-4, 2026-12-30) | — |

### Added in Stage 4 (2026-12-30 and 31)

- **120 new rules**, each with a deliberate fault its tests caught: hub sign-in, tokens, invites and the admin console (`AUTH`, 18), the app's side of the hub (`HUBC`, 16), connections between devices (`LINK`, 12), formats between versions (`WIRE`, 11), calls (`CALL-R-007` to `017`), push-to-talk (`PTT`, 10), radio (`RADIO-R-007` to `018`), screen logic (`SCRN`, 15), older messages in groups (`GRP-R-016` to `023`), sharing a group file again (`SWM-R-016`), pairing (`TRUST-R-011` and `012`), the proof of a group key (`SEC-R-011`), resuming on a new connection (`XFER-R-017`) and the database after a restart (`PERS-R-009` and `010`).
- **128 older rules have no deliberate fault yet.** Their tests passed, but nobody has seen them fail. Stage 8.
- **Not run on a device:** formats between this build and a released one are pinned by text, not by two real versions talking.
- **Only tested by chance:** what the hub does when it cannot read a device's mailbox for a moment (`RelayFrameRouter.runDrain`). Some runs reach it and some do not, which moves the coverage of `:server:messaging` by up to 0.7 points. It needs a test of its own.
- **Known and small:** the database keeps one cancel per message and group. If two members send a cancel for a file this device does not know yet, the later one replaces the owner's on disk, and after a restart the file could start until another member repeats the owner's cancel. A fix needs a schema step.

### Closed in 2026-12-13 verification & mutation sessions

- **Stage-1 WRITTEN → COVERED (all 8 compiled, passed, mutation-checked):** `SEC-R-001` (was `WEAK`), `SEC-R-002`, `SEC-R-004`, `XFER-R-006` (also caught and fixed real bug `ERROR-1158`), `XFER-R-012`, `HUB-R-006`, `HUB-R-007`, `GRP-R-013`, `PERS-R-006`.
- **Reconciled & locally verified `dev` (`d1350707`) multi-tenant fixes:** `MTEN-R-014` (`MasterBackupScriptContractTest`, mutation-checked), `MTEN-R-015`, `MTEN-R-016`, `MTEN-R-017` (`:server:master:test` 158/0/0), `OJR-R-014` (`:server:identity:test` 73/0/0 + `OrgJoinRoutesTest` 12/0/0), `LOGO-R-005` (`:server:admin:test` 223/0/0).
- **Host-only gaps closed & mutation-checked:** `XFER-R-005` (`SourceIdentityTest` moved to `commonTest`, JVM 186/0/0 + mutation caught), `TRUST-R-009` & `TRUST-R-010` (`GroupProofSessionsTest` moved to `commonTest`, JVM 477/0/0 + Android host 766/0/0 + Android host mutation caught), `XFER-R-004` (`DesktopWholeFileIntegrityTest` in `:desktop:jvmTest`, 2/2 passed + mutation caught).

### P2 — Cosmetic

| Rule | Status | Gap | Proposed test |
|---|---|---|---|
| — | — | No P2 gap open (SWM-R-014 was wrongly WEAK; corrected 2026-12-11) | — |

---

## 2. Skipped / `@Ignore` Tests & Observed Flakes

### Baseline skips (Stage 0 on `7e7c9b9c`, 2026-12-10, Windows 11 Pro)

| Task | Test | Reason / Cause |
|---|---|---|
| `:core:security:jvmTest` | `FileHubSealingKeyStoreTest.theKeyFileIsOwnerOnlyWhereTheFileSystemHasPosixModes[jvm]` | Documented POSIX-only skip on Windows (`AssumptionViolatedException: not a POSIX file system`); **PASSED on Linux (2026-12-13)** |
| `:core:security:jvmTest` | `KeyFileVaultTest.master key file is owner-only on a POSIX file system and holds 32 bytes[jvm]` | Documented POSIX-only skip on Windows (`AssumptionViolatedException: needs POSIX permissions`); **PASSED on Linux (2026-12-13)** |
| `:desktop:jvmTest` | `FlashHubWorkspaceRenderTest.renderKeyChangeInActiveConversation[jvm]` | Opt-in render capture (`Set FLASH_HUB_RENDER_DIR to capture the Hub review matrix`) |
| `:desktop:jvmTest` | `FlashHubWorkspaceRenderTest.renderWorkspaceStates[jvm]` | Opt-in render capture (`Set FLASH_HUB_RENDER_DIR to capture the Hub review matrix`) |
| `:desktop:jvmTest` | `FlashWorkspaceTabsRenderTest.renderTabs[jvm]` | Opt-in render capture (`Set FLASH_TABS_RENDER_DIR for the native review matrix`) |
| `:ui:platform-shims:jvmTest` | `WindowsVideoPlayerTest.packaged Media Foundation decodes seeks and pauses a local video[jvm]` | Opt-in local fixture (`Set FLASH_WINDOWS_VIDEO_FIXTURE to a local Windows H.264 clip of at least four seconds`) |

### Linux workstation skips observed in 2026-12-13 runs

| Task | Test | Reason / Cause |
|---|---|---|
| `:core:security:jvmTest` | `IdentityKeyVaultTest.dpapi round-trips and binds to the current user[jvm]` | Windows-only DPAPI (`AssumptionViolatedException: DPAPI is Windows-only`) |
| `:core:security:jvmTest` | `IdentityKeyVaultTest.dpapi rejects tampered blobs by throwing - never returning garbage[jvm]` | Windows-only DPAPI (`AssumptionViolatedException: DPAPI is Windows-only`) |
| `:core:engine:jvmTest` | `JvmPieceStorageTest.on Windows containment ignores case and accepts a differently spelled partial directory[jvm]` | Windows-only case-insensitive path check (`AssumptionViolatedException`) |
| `:desktop:jvmTest` | `ChatDbKeyStoreTest.windowsDpapiRoundTripsTheKey[jvm]` | Windows-only DPAPI (`AssumptionViolatedException`) |
| `:desktop:jvmTest` | `WindowsContextMenuManagerTest.setContextMenuEnabledCreatesCommandSubkeySuccessfully[jvm]` | Windows-only registry test (`AssumptionViolatedException: registry test runs on Windows only`) |

### Observed flakes (OPEN)

- **`ERROR-1160`:** `:desktop:jvmTest` — `FlashDesktopEngineTest.a close that lands before the server binds does not leave the late bind behind`. Seen once in a full run (2026-12-13), not reproduced in 35 targeted rounds on 2026-12-28. The assertion now names the sockets on the port.

### Fixed flakes

- **`ERROR-1190`** (`SwarmHostLifecycleTest`) showed a real fault: work started in a constructor could run before the class was complete. Fixed 2026-12-31 after it failed on GitHub.
- **`ERROR-1191`** (`BoundedSendQueueTest`, `TransferContinuityTest`, `RelayDeliveryContractTest`) assumed an order nobody promises. Fixed 2026-12-31.
- **`ERROR-1195`** (`RelayDeliveryContractTest`, `RelayHandshakeContractTest`) checked the device in the moment the hub had closed its connection. Fixed 2026-12-31.
- **`ERROR-1177`** (four chat repository test classes on JVM) closed the database while a query was still running. Fixed 2026-12-30 after it failed on GitHub.
- **`ERROR-1178`** (`WsFlashNetworkTest`) showed a real fault: a connection that finished while Flash stopped was kept. Fixed 2026-12-30.
- **`ERROR-1173`** (`E2eRelayContractTest`, the reconnect storm) checked the session from before the storm. Fixed 2026-12-30, with two faults in the app's relay client found on the way.
- **`ERROR-1174`** (three `RealFlashChatRepositoryTest` cases) had stand-in databases that lost updates. Fixed 2026-12-30.
- **`ERROR-1159`** (`ExternalSourcesAndInterceptorTest`) was a lost update in the transfer list of the app itself. Fixed 2026-12-28 with a test that forces the order.

---

## 3. Tooling & Infrastructure Limits

- **Coverage is low in screens and hosts** (31.4% of lines in `:app`, `:desktop` and `:ui:*`, against 80.7% in the core and 92.1% on the server). Numbers per module: `TESTING.md` §6. The largest gap is `:ui:chat`: 29.0% of 45,192 lines.
- **Coverage counts lines that ran**, not lines that were checked. Compose code also has branches the compiler adds, which lowers its branch numbers.
- **Bulk mutation coverage:** all 8 Stage-1 new tests + `MTEN-R-014`, `XFER-R-004` (desktop), `XFER-R-005`, and `TRUST-R-009` (Android host) have verified manual mutation results; older Stage-0 rules remain `Mutation: not run` until Stage 8 (PIT + `mutate.py`).
- **Hardware-bound rules** (radio over the air, calls between phones, background limits) stay in [`TEST-BACKLOG.md`](TEST-BACKLOG.md). Their host tests cover the logic only.

---

## 4. Next Steps

1. **Owner decisions:**
   - **T-2:** coverage targets, proposed in the Stage 3 report of the plan. Until then only the no-regression check applies.
2. **Stage 5**, the rest, then **Stage 6**: state machines, order of events and the flaky-test audit. `ERROR-1160` stays open for it.
