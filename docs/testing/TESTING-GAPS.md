# Testing Gaps, Skips, and Risks

Tracks untested (`NONE`) and `WEAK` business rules ranked by risk, documented test skips / `@Ignore` entries, tool limits, and hardware/infrastructure needs.

Device and manual tests remain in [`TEST-BACKLOG.md`](TEST-BACKLOG.md); this document links to their IDs without duplicating them.

---

## 1. Risk-Ranked Rule Gaps (Stage 1, 2026-12-10/11)

Rule ids are in [`BUSINESS-RULES.md`](BUSINESS-RULES.md). **WRITTEN** means a new test exists but has never been compiled or
run: the PC had about 4 GB of free RAM, so no Gradle ran. Treat WRITTEN as a gap until a build session runs the test and does
its mutation check.

### P0 — Security or data loss

| Rule | Status | Gap | Proposed / written test |
|---|---|---|---|
| MTEN-R-014 | NONE | Backups hold delegate keys, the listing key and hub sealing keys in plaintext; the script says they are useless without `master.kek` | Host test that lists `data.tar.gz` and fails on any file the master seals; owner decision first |
| SEC-R-001 | WEAK → WRITTEN | AAD binding of E2E frames (`flash-e2e-v2`) had no test | `E2eFrameCodecTagBindingTest` |
| SEC-R-002 | WRITTEN | Tamper / wrong-key / wire form fail closed | `E2eFrameCodecTagBindingTest` |
| SEC-R-004 | WRITTEN | Hub file key redaction in `toString` | `HubFileKeyRedactionTest` |
| XFER-R-006 | WRITTEN | Path sanitizer had example tests only | `FlashPathSanitizerPropertyTest` (2,000 seeded hostile names) |
| HUB-R-006 | WRITTEN | X-Forwarded-For had example tests only | `ClientAddressPropertyTest` |
| HUB-R-007 | WRITTEN | Canonical path invariants | `CanonicalPathPropertyTest` (+ A-3) |
| PERS-R-006 | WRITTEN | Nothing guarded the backup exclusion XML | `BackupExclusionRulesTest` |

### P1 — Wrong state or wrong user message

| Rule | Status | Gap | Proposed / written test |
|---|---|---|---|
| MTEN-R-015 | NONE | A reused org id after a master restore adopts an existing tenant database | Embedded-Postgres test: pre-create `flash_org_N`, provision id N, expect refusal |
| MTEN-R-016 | NONE | "Change email" to a same-org admin's address releases that admin's console email | `OrgAdmins` test with a fake hub answering taken |
| MTEN-R-017 | NONE | Renewal can carry a stale device limit | `DelegationRenewer` test that changes the limit between `orgs()` and `renew` |
| OJR-R-014 | NONE | Poll/cancel limiter keyed only by request id; poll takes the write lock | Route test: 200 random ids from one address → 429; a poll while a write holds the lock does not wait |
| LOGO-R-005 | NONE | Decoded pixel memory unbounded below 4096 px | `LogoImage` test with a 16-bit 4096² PNG; expect refusal before full decode |
| OJR-R-015 | AMBIGUOUS | ENROLLED without credentials shows Expired (A-4) | Owner answer first |
| HUB-R-013 | AMBIGUOUS | Console answers 400, device API 409 (A-2) | Console route test once the owner answers |
| XFER-R-012 | WRITTEN | `canRetry` true for finished direct rows (A-1) | `FlashTransferCanRetryTest` |
| GRP-R-013 | WRITTEN | v2 limit of 20 had no boundary test | `GroupPolicyMemberLimitTest` |
| XFER-R-005 | COVERED (host only) | `SourceIdentityTest` runs only in androidHostTest though the code is common | Move or copy to commonTest so the desktop runs it |
| TRUST-R-009 | COVERED (JVM only) | Group proof sessions tested only in jvmTest | Same, for Android host |
| XFER-R-004 | COVERED (Android path) | The desktop has no whole-file integrity test of its own | Desktop receive test with a corrupted final chunk |

### P2 — Cosmetic

| Rule | Status | Gap | Proposed test |
|---|---|---|---|
| SWM-R-014 | WEAK | The desktop's swarm default (ON) has no test; Android's has | One case in `DesktopSettingsStoreTest` |

---

## 2. Skipped / `@Ignore` Tests

Baseline measured on `7e7c9b9c` (2026-12-10, Windows 11 Pro):

| Task | Test | Reason / Cause |
|---|---|---|
| `:core:security:jvmTest` | `FileHubSealingKeyStoreTest.theKeyFileIsOwnerOnlyWhereTheFileSystemHasPosixModes[jvm]` | Documented POSIX-only skip on Windows (`AssumptionViolatedException: not a POSIX file system`) |
| `:core:security:jvmTest` | `KeyFileVaultTest.master key file is owner-only on a POSIX file system and holds 32 bytes[jvm]` | Documented POSIX-only skip on Windows (`AssumptionViolatedException: needs POSIX permissions`) |
| `:desktop:jvmTest` | `FlashHubWorkspaceRenderTest.renderKeyChangeInActiveConversation[jvm]` | Opt-in render capture (`Set FLASH_HUB_RENDER_DIR to capture the Hub review matrix`) |
| `:desktop:jvmTest` | `FlashHubWorkspaceRenderTest.renderWorkspaceStates[jvm]` | Opt-in render capture (`Set FLASH_HUB_RENDER_DIR to capture the Hub review matrix`) |
| `:desktop:jvmTest` | `FlashWorkspaceTabsRenderTest.renderTabs[jvm]` | Opt-in render capture (`Set FLASH_TABS_RENDER_DIR for the native review matrix`) |
| `:ui:platform-shims:jvmTest` | `WindowsVideoPlayerTest.packaged Media Foundation decodes seeks and pauses a local video[jvm]` | Opt-in local fixture (`Set FLASH_WINDOWS_VIDEO_FIXTURE to a local Windows H.264 clip of at least four seconds`) |

---

## 3. Tooling & Infrastructure Limits

- **No build in the Stage 1/4 session (2026-12-10/11).** The PC had about 4 GB of free RAM, so no Gradle task ran (plan §7.1
  rule: Gradle only through `tools\flash-gradle.cmd`, and only when the PC can take it). Every test added in that session
  is WRITTEN: not compiled, not run, not mutation-checked. Compile errors are possible.
- **No mutation run.** Every COVERED verdict comes from reading the test against the rule. Each rule says
  `Mutation: not run`. PIT is still owner decision T-1.
- **Kotest not adopted** (T-1). The new property tests use a seeded `kotlin.random.Random` and a fixed case count instead.
- **Review findings are not reproduced.** The six NONE rules from the 2026-12-10 multi-tenant review come from reading the code;
  none has a failing test yet.
- **Hardware-bound rules** (radio over the air, calls between phones, background limits) stay in
  [`TEST-BACKLOG.md`](TEST-BACKLOG.md). Their host tests cover the logic only.

---

## 4. Next Steps

1. **Build session (needs RAM):** compile and run the eight new test files (listed in `logs/progress.md`, TQ Stage 1). Fix compile errors without weakening a test.
   Mutation-check each one (the mutation is named in its KDoc), then change WRITTEN to COVERED in `BUSINESS-RULES.md`.
   Run `python tools/testing/build_matrix.py` and `python tools/testing/check_matrix.py`.
2. **Owner answers A-1..A-4** (`BUSINESS-RULES.md` §Ambiguities) and **MTEN-R-014** (seal the backup keys or change the promise).
3. **Write failing tests for the five P1 NONE review findings** before fixing them, on `feature/master-server`.
4. **Move host-only tests to common** (XFER-R-005, TRUST-R-009) so both hosts run them.
5. **Continue the catalogue:** UI logic, enterprise client sync (Plan B), discovery and connection planner; CALL and RADIO
   have only 6 rules each.
