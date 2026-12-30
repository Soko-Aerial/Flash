# Flash Testing Architecture and Guide

> **Status:** Skeleton created in Stage 0 (stream TQ, `docs/plans/TESTING-INFRASTRUCTURE-PLAN.md`). Sections beyond the measured baseline will be filled as Stages 1–11 complete.

## 1. Architecture & Frameworks

- Test runner: JUnit 4 (`4.13.2`) + `kotlin.test`
- Coroutines: `kotlinx-coroutines-test` (`1.10.2`)
- Android host tests: Robolectric (`4.16.1`)
- Server integration: Ktor `testApplication` + embedded PostgreSQL (`18.7.0`)
- Adopted for the whole project on 2026-12-30 (`ADR-410`, owner decision `T-1`). Add them to a module when a test there needs them:
  - **Property tests** (`kotest-property` 6.0.5, `libs.kotest.property`): for codecs, parsers and validators. Give `PropTestConfig` a fixed seed. Example: `RelayFrameCodecPropertyTest` in `:core:hub-protocol`.
  - **Flow tests** (Turbine 1.2.1, `libs.turbine`): for new or rewritten Flow tests. Example: `HubGroupPolicyMonitorFlowTest` in `:core:enterprise`.
  - **Coverage** (Kover 0.9.11): every module with tests, only when asked for. See §6.
  - **Mutation testing** (PIT), by hand, on the plain JVM server modules: `:server:identity:pitest`, then open `server/identity/build/reports/pitest/index.html`. It sees only the tests of its own module.

## 2. Source-Set Rules (to be filled in Stage 11)

- `commonTest`: KMP shared tests (run by both `jvmTest` and `testAndroidHostTest`)
- `jvmTest`: pure-JVM / desktop tests
- `androidHostTest`: Android host tests (Robolectric where needed)
- `sharedTest`: shared between JVM and Android host (e.g., `:core:enterprise`)
- `src/test`: `:app:testDebugUnitTest`, `:server:test`, `:server:<module>:test`

## 3. Running Tests (`tools\flash-gradle.cmd` / `tools/flash-gradle.sh`)

Every Gradle invocation must go through the machine-wide build lock (`AGENTS.md` §36):

On Windows (PowerShell):

```powershell
$env:FLASH_JDK='E:\AndroidDev\Gradle\jdks\jetbrains_s_r_o_-21-amd64-windows.2'
tools\flash-gradle.cmd --no-daemon --no-configuration-cache --max-workers=1 --continue <tasks...>
```

On Linux (check `free -h` first and require >= 4.0 GiB available RAM; run one module at a time):

```bash
./tools/flash-gradle.sh --no-daemon --max-workers=1 -Dkotlin.compiler.execution.strategy=in-process <task> --rerun
```

Gradle 9.5 does not expand wildcard project paths such as `:core:*:jvmTest`; invoke explicit module task paths:

- **G1 (`:core:*:jvmTest`, 14 tasks):** `:core:calling:jvmTest`, `:core:common:jvmTest`, `:core:discovery:jvmTest`, `:core:engine:jvmTest`, `:core:enterprise:jvmTest`, `:core:hub-protocol:jvmTest`, `:core:messaging:jvmTest`, `:core:network:jvmTest`, `:core:persistence:jvmTest`, `:core:ptt:jvmTest`, `:core:radio:jvmTest`, `:core:security:jvmTest`, `:core:swarm:jvmTest`, `:core:transfer:jvmTest`
- **G2 (`:core:*:testAndroidHostTest`, 14 tasks):** same 14 `:core:*` modules with `:testAndroidHostTest`
- **G3 (`:ui:*`, 8 test tasks with suites; `:ui:hub-competition-claude` has only `jvm()` and 0 tests):** `:ui:callui:jvmTest`, `:ui:chat:jvmTest`, `:ui:platform-shims:jvmTest`, `:ui:theme:jvmTest`, `:ui:callui:testAndroidHostTest`, `:ui:chat:testAndroidHostTest`, `:ui:platform-shims:testAndroidHostTest`, `:ui:theme:testAndroidHostTest`
- **G4 (apps, 2 tasks):** `:app:testDebugUnitTest`, `:desktop:jvmTest`
- **G5 (server, 11 tasks):** `:server:test` (which already `dependsOn` `:server:{admin,announcements,calls,directory,files,foundation,identity,mail,master,messaging}:test`)

Summarize fresh JUnit XMLs without counting stale runs:

```powershell
python tools/testing/junit_summary.py --since <unix_epoch_or_iso8601> --details
```

## 4. Measured Baseline (Stage 0)

- **Commit:** `7e7c9b9c` (descendant of `feature/master-server` `634ef279`)
- **Date:** 2026-12-10
- **Machine:** Microsoft Windows 11 Pro | Intel(R) Core(TM) i5-8350U CPU @ 1.70GHz (8 logical CPUs) | 19.9 GB RAM | JDK: `jetbrains_s_r_o_-21-amd64-windows.2`
- **Flags:** `--no-daemon --no-configuration-cache --max-workers=1 --continue` with `--rerun` on every test task

| Group | Scope | Gradle Wall Time | Test Time (XML) | Tasks | XML Files | Tests | Failed | Errors | Skipped |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|
| G1 | `:core:*:jvmTest` | 13m 49s | 6m 42.0s | 14 | 375 | 3,070 | 0 | 0 | 2 |
| G2 | `:core:*:testAndroidHostTest` | 20m 15s | 13m 17.0s | 14 | 382 | 3,622 | 0 | 0 | 0 |
| G3 | `:ui:*:jvmTest` + `testAndroidHostTest` | 4m 40s | 41.07s | 8 (+1 NO-SOURCE) | 331 | 2,886 | 0 | 0 | 1 |
| G4 | `:app:testDebugUnitTest` + `:desktop:jvmTest` | 6m 8s | 4m 6.4s | 2 | 98 | 633 | 0 | 0 | 3 |
| G5 | `:server:test` + `:server:*:test` | 1h 4m 9s | 60m 23.2s | 11 | 138 | 1,146 | 0 | 0 | 0 |
| **Total** | **G1–G5** | **1h 49m 1s** | **85m 9.7s** | **49** | **1,324** | **11,357** | **0** | **0** | **6** |

### Per-Task JUnit XML Breakdown (Stage 0)

| Task | Tests | Failed | Errors | Skipped | Time |
|---|---:|---:|---:|---:|---:|
| `:app:testDebugUnitTest` | 243 | 0 | 0 | 0 | 22.76s |
| `:core:calling:jvmTest` | 307 | 0 | 0 | 0 | 51.86s |
| `:core:calling:testAndroidHostTest` | 437 | 0 | 0 | 0 | 2m 13.3s |
| `:core:common:jvmTest` | 22 | 0 | 0 | 0 | 0.35s |
| `:core:common:testAndroidHostTest` | 155 | 0 | 0 | 0 | 1.94s |
| `:core:discovery:jvmTest` | 108 | 0 | 0 | 0 | 4.09s |
| `:core:discovery:testAndroidHostTest` | 169 | 0 | 0 | 0 | 2.36s |
| `:core:engine:jvmTest` | 197 | 0 | 0 | 0 | 1m 14.5s |
| `:core:engine:testAndroidHostTest` | 137 | 0 | 0 | 0 | 14.74s |
| `:core:enterprise:jvmTest` | 379 | 0 | 0 | 0 | 38.98s |
| `:core:enterprise:testAndroidHostTest` | 248 | 0 | 0 | 0 | 24.89s |
| `:core:hub-protocol:jvmTest` | 149 | 0 | 0 | 0 | 4.36s |
| `:core:hub-protocol:testAndroidHostTest` | 141 | 0 | 0 | 0 | 1.82s |
| `:core:messaging:jvmTest` | 474 | 0 | 0 | 0 | 50.48s |
| `:core:messaging:testAndroidHostTest` | 750 | 0 | 0 | 0 | 7m 6.9s |
| `:core:network:jvmTest` | 350 | 0 | 0 | 0 | 13.63s |
| `:core:network:testAndroidHostTest` | 440 | 0 | 0 | 0 | 1m 49.7s |
| `:core:persistence:jvmTest` | 94 | 0 | 0 | 0 | 14.20s |
| `:core:persistence:testAndroidHostTest` | 67 | 0 | 0 | 0 | 20.40s |
| `:core:ptt:jvmTest` | 153 | 0 | 0 | 0 | 9.78s |
| `:core:ptt:testAndroidHostTest` | 129 | 0 | 0 | 0 | 8.97s |
| `:core:radio:jvmTest` | 278 | 0 | 0 | 0 | 21.90s |
| `:core:radio:testAndroidHostTest` | 197 | 0 | 0 | 0 | 4.38s |
| `:core:security:jvmTest` | 192 | 0 | 0 | 2 | 14.00s |
| `:core:security:testAndroidHostTest` | 279 | 0 | 0 | 0 | 2.54s |
| `:core:swarm:jvmTest` | 192 | 0 | 0 | 0 | 47.53s |
| `:core:swarm:testAndroidHostTest` | 173 | 0 | 0 | 0 | 25.10s |
| `:core:transfer:jvmTest` | 175 | 0 | 0 | 0 | 56.34s |
| `:core:transfer:testAndroidHostTest` | 300 | 0 | 0 | 0 | 19.90s |
| `:desktop:jvmTest` | 390 | 0 | 0 | 3 | 3m 43.7s |
| `:server:admin:test` | 220 | 0 | 0 | 0 | 5m 56.7s |
| `:server:announcements:test` | 55 | 0 | 0 | 0 | 1m 5.0s |
| `:server:calls:test` | 9 | 0 | 0 | 0 | 0.20s |
| `:server:directory:test` | 85 | 0 | 0 | 0 | 2m 2.1s |
| `:server:files:test` | 43 | 0 | 0 | 0 | 1m 30.0s |
| `:server:foundation:test` | 51 | 0 | 0 | 0 | 23.94s |
| `:server:identity:test` | 69 | 0 | 0 | 0 | 1m 14.7s |
| `:server:mail:test` | 21 | 0 | 0 | 0 | 45.79s |
| `:server:master:test` | 147 | 0 | 0 | 0 | 4m 7.7s |
| `:server:messaging:test` | 119 | 0 | 0 | 0 | 2m 8.8s |
| `:server:test` | 327 | 0 | 0 | 0 | 41m 8.3s |
| `:ui:callui:jvmTest` | 117 | 0 | 0 | 0 | 9.80s |
| `:ui:callui:testAndroidHostTest` | 91 | 0 | 0 | 0 | 0.99s |
| `:ui:chat:jvmTest` | 1,147 | 0 | 0 | 0 | 8.91s |
| `:ui:chat:testAndroidHostTest` | 1,068 | 0 | 0 | 0 | 3.46s |
| `:ui:platform-shims:jvmTest` | 131 | 0 | 0 | 1 | 7.41s |
| `:ui:platform-shims:testAndroidHostTest` | 98 | 0 | 0 | 0 | 8.25s |
| `:ui:theme:jvmTest` | 117 | 0 | 0 | 0 | 0.94s |
| `:ui:theme:testAndroidHostTest` | 117 | 0 | 0 | 0 | 1.30s |

### Documented Baseline Skips (6 total on Windows)

1. `:core:security:jvmTest` — `FileHubSealingKeyStoreTest.theKeyFileIsOwnerOnlyWhereTheFileSystemHasPosixModes[jvm]` (`not a POSIX file system`; POSIX-only check on Windows)
2. `:core:security:jvmTest` — `KeyFileVaultTest.master key file is owner-only on a POSIX file system and holds 32 bytes[jvm]` (`needs POSIX permissions`; POSIX-only check on Windows)
3. `:desktop:jvmTest` — `FlashHubWorkspaceRenderTest.renderKeyChangeInActiveConversation[jvm]` (`Set FLASH_HUB_RENDER_DIR to capture the Hub review matrix`; opt-in screenshot capture)
4. `:desktop:jvmTest` — `FlashHubWorkspaceRenderTest.renderWorkspaceStates[jvm]` (`Set FLASH_HUB_RENDER_DIR to capture the Hub review matrix`; opt-in screenshot capture)
5. `:desktop:jvmTest` — `FlashWorkspaceTabsRenderTest.renderTabs[jvm]` (`Set FLASH_TABS_RENDER_DIR for the native review matrix`; opt-in screenshot capture)
6. `:ui:platform-shims:jvmTest` — `WindowsVideoPlayerTest.packaged Media Foundation decodes seeks and pauses a local video[jvm]` (`Set FLASH_WINDOWS_VIDEO_FIXTURE to a local Windows H.264 clip of at least four seconds`; opt-in local video fixture)

## 5. Business-Rule Catalogue and Traceability (Stage 1)

- [`BUSINESS-RULES.md`](BUSINESS-RULES.md): every rule, with `AREA-R-nnn` id, where it is enforced (`path:line`), the tests
  that prove it (`path#function`), and a Status. §Ambiguities holds the open questions for the owner.
- [`TEST-MATRIX.md`](TEST-MATRIX.md): one row per rule. **Generated** — never edit the table by hand:

  ```text
  python tools/testing/build_matrix.py            # rewrite the table from BUSINESS-RULES.md
  python tools/testing/build_matrix.py --check    # fail if the table is out of date
  python tools/testing/check_matrix.py            # validate every reference
  ```

- `check_matrix.py` fails when:
  - a rule id is duplicated;
  - an `Enforced at` file is missing or its line is past the end of the file;
  - a cited test function is not declared in its file;
  - a `TEST-BACKLOG:<ID>` does not exist;
  - a matrix row and a rule do not match;
  - a Status is not one of COVERED, WEAK, NONE, AMBIGUOUS, WRITTEN, OBSOLETE.

  It checks that references exist, not that tests pass.
- **WRITTEN** means a test was written in a session that could not build. It is not evidence. A build session must run it,
  mutation-check it, and only then change it to COVERED, recording the commit and date in "Last verified".
- When you change a rule's code, update its `Enforced at` line and rerun both scripts.

## 6. Coverage (Stage 3)

Coverage is measured only with `-Pcoverage`. Without it the plugin is not applied at all, so ordinary builds and CI are unchanged.
The setup is one block at the end of the root `build.gradle.kts`; it lists the modules without tests and the generated code that is left out.

```bash
./tools/flash-gradle.sh --no-daemon -Pcoverage :core:transfer:koverXmlReport     # one module, its own tests
./tools/flash-gradle.sh --no-daemon -Pcoverage :core:transfer:koverHtmlReport    # the same as pages: which lines are not covered
./tools/flash-gradle.sh --no-daemon -Pcoverage :koverXmlReport                   # every module together; runs every test
python tools/testing/coverage.py table      # numbers per module
python tools/testing/coverage.py critical   # packages that enforce a P0 rule
python tools/testing/coverage.py check      # fails when a module dropped more than 0.5 points below the baseline
python tools/testing/coverage.py write      # new baseline, tools/testing/coverage-baseline.json
```

- **Own tests** is what a module's own test tasks cover. **All tests** adds the tests of every other module. The server modules differ most: much of `:server:identity` is tested from `:server`.
- Set `CI=true` for these runs. Tests that need a camera or sound hardware then skip themselves, as they do on GitHub, so the numbers do not depend on the computer. One failed test leaves its module, and the merged report, without a number.
- `check` compares whatever has been measured. `check --all` also fails when a number in the baseline was not measured.
- Raise the baseline in the same commit as the tests that raised it. Lower it only with the reason in that commit. Never leave out hand-written code to raise a number.
- A covered line was run by a test, not necessarily checked by one. `BUSINESS-RULES.md` and mutation testing answer that second question.

### Measured 2026-12-30 (Linux, `CI=true`, Kover 0.9.11)

| Module | Lines of code | Lines, own tests | Branches, own tests | Lines, all tests | Branches, all tests |
|---|---:|---:|---:|---:|---:|
| `:app` | 12,282 | 18.5% | 13.4% | 18.5% | 13.4% |
| `:core:calling` | 6,828 | 65.3% | 47.6% | 65.4% | 47.9% |
| `:core:common` | 1,311 | 75.0% | 58.1% | 90.3% | 73.4% |
| `:core:discovery` | 2,520 | 66.9% | 51.8% | 71.0% | 55.0% |
| `:core:engine` | 4,325 | 61.3% | 47.1% | 65.1% | 50.0% |
| `:core:enterprise` | 5,709 | 78.6% | 60.7% | 87.0% | 67.8% |
| `:core:hub-protocol` | 1,576 | 79.9% | 43.9% | 96.2% | 60.6% |
| `:core:messaging` | 12,033 | 86.7% | 65.5% | 87.5% | 66.2% |
| `:core:network` | 5,034 | 77.1% | 58.8% | 79.6% | 61.6% |
| `:core:persistence` | 1,419 | 70.1% | 57.1% | 79.2% | 60.2% |
| `:core:ptt` | 1,583 | 80.2% | 66.7% | 80.3% | 66.8% |
| `:core:radio` | 5,352 | 72.0% | 58.8% | 73.1% | 59.1% |
| `:core:security` | 2,952 | 85.3% | 64.7% | 88.1% | 66.9% |
| `:core:swarm` | 4,121 | 86.1% | 68.7% | 90.3% | 72.7% |
| `:core:transfer` | 3,528 | 84.1% | 68.5% | 89.5% | 74.1% |
| `:desktop` | 10,283 | 39.2% | 26.7% | 39.2% | 26.7% |
| `:server` | 1,524 | 87.1% | 65.2% | 87.1% | 65.2% |
| `:server:admin` | 3,654 | 90.0% | 61.7% | 92.3% | 63.3% |
| `:server:announcements` | 861 | 86.2% | 72.3% | 87.1% | 75.0% |
| `:server:calls` | 982 | 88.1% | 60.3% | 90.9% | 62.5% |
| `:server:directory` | 1,904 | 83.1% | 60.4% | 92.9% | 71.0% |
| `:server:files` | 663 | 84.9% | 60.7% | 91.7% | 66.2% |
| `:server:foundation` | 1,607 | 38.8% | 40.2% | 91.5% | 72.6% |
| `:server:identity` | 2,127 | 49.3% | 31.5% | 94.5% | 77.2% |
| `:server:mail` | 290 | 84.1% | 71.1% | 93.8% | 74.1% |
| `:server:master` | 2,576 | 91.1% | 61.4% | 94.8% | 62.3% |
| `:server:messaging` | 1,432 | 80.4% | 63.9% | 92.0% | 74.9% |
| `:ui:callui` | 2,917 | 40.7% | 36.1% | 40.7% | 36.1% |
| `:ui:chat` | 45,192 | 20.1% | 23.3% | 29.0% | 30.3% |
| `:ui:platform-shims` | 2,553 | 56.4% | 40.9% | 57.6% | 41.2% |
| `:ui:theme` | 2,273 | 54.1% | 40.3% | 73.1% | 58.6% |
| **Total** | 151,411 | | | 57.5% | 47.7% |

Together: server 92.1% of lines (17,620), core 80.7% (58,291), screens and hosts (`:app`, `:desktop`, `:ui:*`) 31.4% (75,500).

### Packages that enforce a P0 rule, all tests

Four of these are large packages where only a few files keep the rule: `com.transfer.flash.debug`, `core.calling`, `core.engine` and `persistence.db.dao`.

| Module | Package | P0 rules | Lines | Branches |
|---|---|---:|---:|---:|
| `:app` | `com.transfer.flash.debug` | 1 | 12.1% | 8.4% |
| `:core:calling` | `com.transfer.flash.core.calling` | 2 | 59.5% | 44.4% |
| `:core:engine` | `com.transfer.flash.core.engine` | 1 | 44.4% | 40.5% |
| `:core:enterprise` | `com.transfer.flash.core.enterprise` | 3 | 84.2% | 67.1% |
| `:core:messaging` | `com.transfer.flash.core.messaging` | 7 | 85.3% | 64.1% |
| `:core:messaging` | `com.transfer.flash.core.messaging.group` | 3 | 86.5% | 55.0% |
| `:core:messaging` | `com.transfer.flash.core.messaging.protocol` | 6 | 95.4% | 72.9% |
| `:core:persistence` | `com.transfer.flash.core.persistence.db` | 3 | 81.6% | 55.4% |
| `:core:persistence` | `com.transfer.flash.core.persistence.db.dao` | 1 | 54.2% | 84.2% |
| `:core:radio` | `com.transfer.flash.core.radio.wire` | 3 | 96.4% | 72.4% |
| `:core:security` | `com.transfer.flash.core.security.crypto` | 2 | 80.3% | 61.2% |
| `:core:security` | `com.transfer.flash.core.security.enterprise` | 3 | 86.5% | 63.6% |
| `:core:security` | `com.transfer.flash.core.security.group` | 2 | 91.9% | 64.5% |
| `:core:security` | `com.transfer.flash.core.security.identity` | 1 | 91.7% | 75.0% |
| `:core:security` | `com.transfer.flash.core.security.pairing` | 3 | 93.9% | 69.6% |
| `:core:swarm` | `com.transfer.flash.core.swarm.codec` | 1 | 87.4% | 59.7% |
| `:core:swarm` | `com.transfer.flash.core.swarm.driver` | 2 | 82.1% | 64.0% |
| `:core:swarm` | `com.transfer.flash.core.swarm.engine` | 6 | 95.0% | 82.1% |
| `:core:transfer` | `com.transfer.flash.core.transfer` | 2 | 87.0% | 71.7% |
| `:core:transfer` | `com.transfer.flash.core.transfer.chunked` | 4 | 94.1% | 75.5% |
| `:server:admin` | `com.transfer.flash.server.admin` | 5 | 92.3% | 63.3% |
| `:server:files` | `com.transfer.flash.server.files` | 2 | 91.7% | 66.2% |
| `:server:foundation` | `com.transfer.flash.server.http` | 3 | 95.3% | 75.8% |
| `:server:foundation` | `com.transfer.flash.server.security` | 1 | 82.7% | 69.4% |
| `:server:identity` | `com.transfer.flash.server.orgjoin` | 7 | 99.3% | 90.7% |
| `:server:master` | `com.transfer.flash.server.master` | 8 | 94.8% | 62.3% |
| `:server:messaging` | `com.transfer.flash.server.mailbox` | 2 | 92.7% | 76.2% |
| `:server:messaging` | `com.transfer.flash.server.relay` | 2 | 91.5% | 74.3% |
