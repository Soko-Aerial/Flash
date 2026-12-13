# Testing Gaps, Skips, and Risks

Tracks untested (`NONE`) and `WEAK` business rules ranked by risk, documented test skips / `@Ignore` entries, known flakes, tool limits, and hardware/infrastructure needs.

Device and manual tests remain in [`TEST-BACKLOG.md`](TEST-BACKLOG.md); this document links to their IDs without duplicating them.

---

## 1. Risk-Ranked Rule Gaps (updated 2026-12-13 after merging `dev` `d1350707`)

Rule ids are in [`BUSINESS-RULES.md`](BUSINESS-RULES.md). All 8 previously `WRITTEN` tests from 2026-12-10/11 have now been compiled, verified green, and mutation-checked (`0` `WRITTEN`, `0` `WEAK` remain).

### P0 — Security or data loss

| Rule | Status | Gap | Proposed / written test |
|---|---|---|---|
| MTEN-R-014 | NONE (fixed in code & live-drilled on `myserver`, `dev` `d1350707`) | Finding J1 fixed `tools/master-test-server/backup.sh` (`data.tar.gz.enc` encrypted with `master.kek`, `--exclude=./master.kek`) and `restore-drill.sh` (live drill `backups/20261212T095102Z` PASSED), but no automated Gradle host contract test guards those scripts yet (deferred because available RAM fell below 4.0 GiB) | Add `MasterBackupScriptContractTest` in `:server:master:test`, run `:server:master:test`, and mutation-check once available RAM >= 4.0 GiB |

### P1 — Wrong state or wrong user message

| Rule | Status | Gap | Proposed / written test |
|---|---|---|---|
| HUB-R-013 | AMBIGUOUS (A-2) | Console answers 400 while device API and `docs/protocol.md` say 409 | Console route test once owner answers A-2 |
| OJR-R-015 | AMBIGUOUS (A-4) | `dev` `d1350707` changed `ENROLLED` without credentials from `Expired` to `OrgJoinFailure.ENROLL_LOST` (covered by `OrgJoinFlowTest#aLostEnrolmentAnswerFinishesAsEnrollLostInsteadOfExpired`); awaiting owner confirmation of A-4 | Confirm A-4 with owner; re-run `:core:enterprise:jvmTest` locally once RAM >= 4.0 GiB |
| XFER-R-004 | COVERED (desktop partial verification) | `DesktopWholeFileIntegrityTest` added in `desktop/src/jvmTest` and passed 2/2 in isolation, but full `:desktop:jvmTest` and mutation check were deferred when available RAM dropped below 4.0 GiB | Run full `:desktop:jvmTest` + mutation-check `DesktopWholeFileIntegrityTest` once available RAM >= 4.0 GiB |
| MTEN-R-015..017, OJR-R-014, LOGO-R-005 | COVERED (inherited from `dev` `d1350707`) | Fixed and tested on `dev` (`8c8e8f4d`, 2026-12-12, 2,693/2,693 passed); references verified by `check_matrix.py`, not yet re-executed in `test-infra` because available RAM fell below 4.0 GiB | Re-run `:server:master:test`, `:server:identity:test`, `:server:admin:test`, `:server:test --tests *OrgJoinRoutesTest*` once available RAM >= 4.0 GiB |

### Closed in 2026-12-13 build & mutation session

- **Stage-1 WRITTEN → COVERED (all 8 compiled, passed, mutation-checked):** `SEC-R-001` (was `WEAK`), `SEC-R-002`, `SEC-R-004`, `XFER-R-006` (also caught and fixed real bug `ERROR-1144`), `XFER-R-012` (A-1 still flagged `_characterised`), `HUB-R-006`, `HUB-R-007` (A-3 still flagged `_characterised`), `GRP-R-013`, `PERS-R-006`.
- **Host-only gaps closed:** `XFER-R-005` (`SourceIdentityTest` moved to `commonTest`, verified on JVM 186/0/0 + mutation-checked on JVM), `TRUST-R-009` & `TRUST-R-010` (`GroupProofSessionsTest` moved to `commonTest`, verified on JVM 477/0/0 + Android host 766/0/0).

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

### Observed flakes (OPEN)

- **`ERROR-1145`:** `:core:transfer:testAndroidHostTest` — `ExternalSourcesAndInterceptorTest.attaching a source again replaces only that source and the old flow stops counting` timed out after 10 s waiting for `activeTransfers.value.size == 2` (passed in isolation in 20 s). Tracked for Stage 6 flaky-test audit.

---

## 3. Tooling & Infrastructure Limits

- **RAM constraint on Linux workstation (2026-12-13):** available RAM dropped to 3.1–3.2 GiB while an external idle Java/Kotlin daemon held ~4.6 GiB RSS, stopping Gradle runs after the 8 Stage-1 tests, `SourceIdentityTest`, `GroupProofSessionsTest`, and isolated `DesktopWholeFileIntegrityTest` completed. Remaining server re-runs and `MTEN-R-014` contract test wait until available RAM >= 4.0 GiB.
- **Stage 2 dependencies gated on owner decision `T-1`:** no Gradle dependency (Kover, Kotest-property, Turbine, PIT) has been added yet. Stage 2 Task 1 version research is complete (`TESTING.md` §1 / `TESTING-INFRASTRUCTURE-PLAN.md` §9).
- **Bulk mutation coverage:** all 8 Stage-1 new tests + `XFER-R-005` have verified manual mutation results; older Stage-0 rules remain `Mutation: not run` until Stage 8 (PIT + `mutate.py`).
- **Hardware-bound rules** (radio over the air, calls between phones, background limits) stay in [`TEST-BACKLOG.md`](TEST-BACKLOG.md). Their host tests cover the logic only.

---

## 4. Next Steps

1. **Once available RAM >= 4.0 GiB:**
   - Add and mutation-check `MasterBackupScriptContractTest` (`MTEN-R-014`) in `:server:master:test`;
   - Run full `:desktop:jvmTest` and mutation-check `DesktopWholeFileIntegrityTest` (`XFER-R-004`);
   - Re-run `:server:master:test`, `:server:identity:test`, `:server:admin:test`, `:server:test --tests "*OrgJoinRoutesTest*"`, and `:core:enterprise:jvmTest --tests "*OrgJoinFlowTest*"` locally on `feature/test-infrastructure` to upgrade inherited `dev` verification entries to local runs.
2. **Owner decisions:**
   - **T-1:** approve adding Stage 2 pilot dependencies (Kover `0.9.9`, `kotest-property` `5.9.1`/`6.0.x`, Turbine `1.2.1`, PIT `1.19.0+`) under strict dependency verification;
   - **T-5 / A-1..A-4:** answer `BUSINESS-RULES.md` §Ambiguities A-1..A-4 (including confirming whether `dev`'s `ENROLL_LOST` fix closes A-4).
3. **Continue Stage 2 pilots** once T-1 is approved, then Stage 3 coverage baseline and Stage 4+ rule expansion (UI logic, enterprise client sync, CALL/RADIO rules).
