# Flash Testing Architecture and Guide

> **Status:** Skeleton created in Stage 0 (stream TQ, `docs/plans/TESTING-INFRASTRUCTURE-PLAN.md`). Sections beyond the measured baseline will be filled as Stages 1–11 complete.

## 1. Architecture & Frameworks (Stage 2 Task 1 research done 2026-12-13; no new deps added pending `T-1`)

- Test runner: JUnit 4 (`4.13.2`) + `kotlin.test`
- Coroutines: `kotlinx-coroutines-test` (`1.10.2`)
- Android host tests: Robolectric (`4.16.1`)
- Server integration: Ktor `testApplication` + embedded PostgreSQL (`18.7.0`)
- Candidate Stage 2 additions (researched 2026-12-13 for Kotlin `2.2.10`, AGP `9.3.1`, Gradle `9.5.0`, coroutines `1.10.2`; **not added yet, awaiting `T-1`**):
  - Kover Gradle plugin `0.9.9` (`org.jetbrains.kotlinx.kover`, *reported* compatible with Gradle 9 + AGP 9 + Android multiplatform library plugin; source: `https://github.com/Kotlin/kotlinx-kover/releases`, checked 2026-12-13)
  - Kotest Property `5.9.1` (Kotlin 1.9–2.1 metadata, safe below frozen `2.2.10`) or `6.0.x` (requires `kotlin-stdlib >= 2.2.0`; verify exact patch stdlib `<= 2.2.10` before adding; source: `https://github.com/kotest/kotest/releases`, checked 2026-12-13, *reported*)
  - Turbine `1.2.1` (`app.cash.turbine:turbine`, Apache-2.0, KMP + coroutines 1.10; source: `https://github.com/cashapp/turbine/releases`, checked 2026-12-13, *reported*)
  - PIT Gradle plugin `1.19.0+` (`info.solidsoft.pitest`, Gradle 9 + Java 17+ + built-in JUnit 4 support; server JVM modules only; source: `https://github.com/szpak/gradle-pitest-plugin/releases`, checked 2026-12-13, *reported*)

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
