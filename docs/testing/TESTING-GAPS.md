# Testing Gaps, Skips, and Risks

Tracks untested (`NONE`) and `WEAK` business rules ranked by risk, documented test skips / `@Ignore` entries, known flakes, tool limits, and hardware/infrastructure needs.

Device and manual tests remain in [`TEST-BACKLOG.md`](TEST-BACKLOG.md); this document links to their IDs without duplicating them.

---

## 1. Risk-Ranked Rule Gaps (updated 2026-12-13 after full local verification)

Rule ids are in [`BUSINESS-RULES.md`](BUSINESS-RULES.md). Across all **156 catalogued rules**: **154 `COVERED`**, **2 `AMBIGUOUS`** (`A-2`, `A-4`), **0 `NONE`**, **0 `WEAK`**, **0 `WRITTEN`**.

### P0 — Security or data loss

| Rule | Status | Gap | Proposed / written test |
|---|---|---|---|
| — | — | **No P0 rule gap open** (`MTEN-R-014` closed by `MasterBackupScriptContractTest` + mutation check, 2026-12-13) | — |

### P1 — Wrong state or wrong user message

| Rule | Status | Gap | Proposed / written test |
|---|---|---|---|
| HUB-R-013 | AMBIGUOUS (A-2) | Console answers 400 while device API and `docs/protocol.md` say 409 | Console route test once owner answers A-2 |
| OJR-R-015 | AMBIGUOUS (A-4) | `dev` `d1350707` changed `ENROLLED` without credentials from `Expired` to `OrgJoinFailure.ENROLL_LOST` (verified locally in `:core:enterprise:jvmTest` 381/0/0); awaiting owner confirmation of A-4 | Close A-4 once owner confirms `ENROLL_LOST` |

### Closed in 2026-12-13 verification & mutation sessions

- **Stage-1 WRITTEN → COVERED (all 8 compiled, passed, mutation-checked):** `SEC-R-001` (was `WEAK`), `SEC-R-002`, `SEC-R-004`, `XFER-R-006` (also caught and fixed real bug `ERROR-1158`), `XFER-R-012` (A-1 still flagged `_characterised`), `HUB-R-006`, `HUB-R-007` (A-3 still flagged `_characterised`), `GRP-R-013`, `PERS-R-006`.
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

- **`ERROR-1159`:** `:core:transfer:testAndroidHostTest` — `ExternalSourcesAndInterceptorTest.attaching a source again replaces only that source and the old flow stops counting` timed out after 10 s waiting for `activeTransfers.value.size == 2` (passed in isolation in 20 s). Tracked for Stage 6 flaky-test audit.
- **`ERROR-1160`:** `:desktop:jvmTest` — `FlashDesktopEngineTest.a close that lands before the server binds does not leave the late bind behind` failed `the late bind is released by the boot's tail` during full `:desktop:jvmTest` (passed in isolation in 63 s). Tracked for Stage 6 flaky-test audit.

---

## 3. Tooling & Infrastructure Limits

- **Stage 2 dependencies gated on owner decision `T-1`:** no Gradle dependency (Kover, Kotest-property, Turbine, PIT) has been added yet. Stage 2 Task 1 version research is complete (`TESTING.md` §1 / `TESTING-INFRASTRUCTURE-PLAN.md` §9).
- **Bulk mutation coverage:** all 8 Stage-1 new tests + `MTEN-R-014`, `XFER-R-004` (desktop), `XFER-R-005`, and `TRUST-R-009` (Android host) have verified manual mutation results; older Stage-0 rules remain `Mutation: not run` until Stage 8 (PIT + `mutate.py`).
- **Hardware-bound rules** (radio over the air, calls between phones, background limits) stay in [`TEST-BACKLOG.md`](TEST-BACKLOG.md). Their host tests cover the logic only.

---

## 4. Next Steps

1. **Owner decisions:**
   - **T-1:** approve adding Stage 2 pilot dependencies (Kover `0.9.9`, `kotest-property` `5.9.1`/`6.0.x`, Turbine `1.2.1`, PIT `1.19.0+` server-only) under strict `verification-metadata.xml`;
   - **T-5 / A-1..A-4:** answer `BUSINESS-RULES.md` §Ambiguities A-1..A-4 (including confirming whether `dev`'s `ENROLL_LOST` fix closes A-4).
2. **Stage 2 pilots** once `T-1` is approved, then Stage 3 coverage baseline and Stage 4+ rule expansion (UI logic, enterprise client sync, CALL/RADIO rules) + Stage 6 flaky-test audit (`ERROR-1159`, `ERROR-1160`).
