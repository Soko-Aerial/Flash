# Testing infrastructure and business-rule verification plan (stream TQ)

**Written:** 2026-12-10. The owner pasted a full brief ("Comprehensive Kotlin Testing and Business Logic Verification") and asked
for *"a multi stage plan so i will use a different AI to implement it"*, made *"comprehensive"*, with *"what u expect"*.

**Status (2026-12-31):** Stages 0 to 4 done; 276 rules, all covered. Stage 5 under way: formats, error answers, the database across a restart and two desktop apps end to end are tested. Of stage 6, four state machines are tested in full. The owner accepted T-1 and answered T-5. T-2 (coverage targets) is proposed in the Stage 3 report. CI is unchanged. See §9 for the stage reports.

**Branch:** `feature/test-infrastructure`, in its own worktree `C:\Users\KaliOxygen\Downloads\Flash.worktrees\test-infra`.
- It was created from `feature/master-server` at `634ef279`, which already contains all of `dev`.
- Work only in that worktree. If the owner wants a different base, they will say so.

**Applies together with:**
- `AGENTS.md`: all of it, especially §6–§10, §12, §27, §28, §35 and §36.
- [`IMPLEMENTER-EXPECTATIONS.md`](IMPLEMENTER-EXPECTATIONS.md) and [`HUB-QUALITY-CONTRACT.md`](HUB-QUALITY-CONTRACT.md).
  - They still apply in full.
  - This plan adds rules that are specific to testing (§7, §8) and changes none of theirs.

**The implementer reads, in this order:**
1. This file, from start to end.
2. `AGENTS.md` §1–§12, §27–§36.
3. `logs/handoff.md`.
4. `docs/testing/TEST-BACKLOG.md`: skim the section list.
5. `docs/plans/IMPLEMENTER-EXPECTATIONS.md`.
6. Then the stage being worked on.

---

## 0. How to use this plan

1. **Do one stage at a time, in order.** Each stage ends with a **gate** (its acceptance criteria) and a **stage report** (§9).
   - Do not start the next stage until the gate is met.
   - If a gate cannot be met, stop and write the report as `BLOCKED`, saying exactly what is missing.
2. **Every stage commits its own work** on `feature/test-infrastructure`, as focused commits (`test(...)`, `build(test): ...`,
   `docs(testing): ...`).
   - **Do not push and do not merge.** The owner pushes after reading the stage report.
3. **Stages marked `OWNER DECISION`** need the owner's answer before the part that depends on it.
   - Ask with the exact question.
   - Meanwhile, do the parts that do not depend on the answer.
4. **When this plan and the code disagree, the code is the fact.**
   - Record the disagreement (§4.3), correct this plan in the same commit, and carry on.
   - Never "fix" the code to match a sentence in this plan without an owner decision.

---

## 1. Baseline facts (checked 2026-12-10 on `634ef279`; re-check in Stage 0)

### 1.1 Project shape

| Fact | Value |
|---|---|
| Languages and UI | Kotlin 2.2.10 (frozen, see `gradle/libs.versions.toml`); Kotlin Multiplatform libraries; Jetpack Compose and Compose Multiplatform |
| Hosts | Android app `:app` (AGP 9.3.1); Windows/Linux desktop `:desktop`; hub and master server `:server` + `:server:*` (Ktor, JVM) |
| Library modules | `:core:{common, persistence, security, hub-protocol, discovery, network, enterprise, transfer, messaging, calling, ptt, radio, swarm, engine}`, `:ui:{theme, platform-shims, chat, callui}` |
| Server modules | `:server`, `:server:{foundation, identity, directory, calls, messaging, announcements, files, admin, mail, master}` |
| Other | `:benchmark` (Android macrobenchmark), `:sample:*` (SDK consumers), included build `third_party/webrtc-kmp`, `build-logic` |
| Coroutines | kotlinx-coroutines 1.10.2 and coroutines-test 1.10.2 |
| Dependency verification | **Strict**: `gradle/verification-metadata.xml` has `verify-metadata=true` and about 1,187 components. A new library fails the build until its checksums are added (§6.4). |
| Build lock | Every Gradle command must go through `tools\flash-gradle.cmd` (AGENTS.md §36). Exit 75 means another agent is building: wait. |
| Test JVM policy | `maxParallelForks = 1` everywhere except `:server` and some server modules (root `build.gradle.kts`, ERROR-873). |

### 1.2 Test source sets in use

| Source set | Where | Runs as |
|---|---|---|
| `commonTest` | KMP modules | the `jvmTest` and `testAndroidHostTest` tasks |
| `jvmTest` | KMP modules, `:desktop` | `:<module>:jvmTest` |
| `androidHostTest` | KMP modules | `:<module>:testAndroidHostTest` (Robolectric where needed) |
| `sharedTest` | e.g. `:core:enterprise` | added to both JVM and android-host test sets |
| `src/test` | `:app` (as `testDebugUnitTest`), `:server`, `:server:*` | `:app:testDebugUnitTest`, `:server:test`, `:server:<m>:test` |
| `testFixtures` | e.g. `:server:master` | Gradle test fixtures |
| `androidTest` | `:app` | instrumented, needs a phone, **never run without the owner** |

### 1.3 Existing tests (measured Stage 0 baseline, JUnit XML on `7e7c9b9c`, 2026-12-10)

Executed test counts from JUnit XML (`python tools/testing/junit_summary.py`, 49 Gradle tasks, 1,324 XML files): **11,357** tests, **0** failed, **0** errors, **6** skipped (total XML time 85m 9.7s; combined wall time 1h 49m 1s).

| Module | `jvmTest` / `test` | `testAndroidHostTest` / `testDebugUnitTest` | Module | `jvmTest` / `test` | `testAndroidHostTest` |
|---|---:|---:|---|---:|---:|
| `:core:calling` | 307 | 437 | `:ui:callui` | 117 | 91 |
| `:core:common` | 22 | 155 | `:ui:chat` | 1,147 | 1,068 |
| `:core:discovery` | 108 | 169 | `:ui:platform-shims` | 131 (1 skip) | 98 |
| `:core:engine` | 197 | 137 | `:ui:theme` | 117 | 117 |
| `:core:enterprise` | 379 | 248 | `:desktop` | 390 (3 skips) | — |
| `:core:hub-protocol` | 149 | 141 | `:app` | — | 243 |
| `:core:messaging` | 474 | 750 | `:server` (runtime + e2e) | 327 | — |
| `:core:network` | 350 | 440 | `:server:admin` | 220 | — |
| `:core:persistence` | 94 | 67 | `:server:announcements` | 55 | — |
| `:core:ptt` | 153 | 129 | `:server:calls` | 9 | — |
| `:core:radio` | 278 | 197 | `:server:directory` | 85 | — |
| `:core:security` | 192 (2 skips) | 279 | `:server:files` | 43 | — |
| `:core:swarm` | 192 | 173 | `:server:foundation` | 51 | — |
| `:core:transfer` | 175 | 300 | `:server:identity` | 69 | — |
| | | | `:server:mail` | 21 | — |
| | | | `:server:master` | 147 | — |
| | | | `:server:messaging` | 119 | — |

Note: `:ui:hub-competition-claude` is a JVM-only dev launcher (`jvm()`, no `android()` target) with 0 tests. `:server:test` already depends on `:server:*:test` (`server/build.gradle.kts:80-82`).

### 1.4 Testing tools: what exists and what does not

| Present | Absent |
|---|---|
| JUnit 4.13.2 and `kotlin.test` | Kotest (no imports anywhere) |
| kotlinx-coroutines-test (virtual time) | MockK and Mockito (no imports: the project uses hand-written fakes such as `FakeHubFilesApi` and `FakeHubAnnouncementsApi`) |
| Robolectric 4.16.1 | Turbine |
| Compose `ui-test-junit4` | Any coverage tool (no Kover, no JaCoCo) |
| Ktor `testApplication` in the server modules | Any mutation tool (mutation checks are done by hand: "append `&& false`, run, restore") |
| An embedded PostgreSQL for master tests and `MasterE2e`/`E2eHarness` (`server/src/test/.../e2e/`) | JMH or kotlinx-benchmark |
| Room migration tests (`FlashMigrationsChainTest`, `FlashJvmMigrationsTest`) | |
| Route-table contract test (`RouteTableContractTest` against `docs/protocol-routes.txt`) | |
| Golden vectors, e.g. group invite codec and hub file sealing | |
| Hand-written property and fuzz tests: about 62 test files mention property or fuzz, and 29 use a seeded `Random(n)` | |
| An opt-in load test (`-PincludeLoad`, EXP-150) | |

### 1.5 Existing CI (`.github/workflows/ci.yml`)

- **Trigger:** one job, `build-test`, on Ubuntu, runs on pushes to `main`/`dev` and on pull requests.
- **Steps:** JDK 21, then `./gradlew allTests testDebugUnitTest test assembleDebug --continue`, then `:app:lintDebug`.
- **Reports:** they are uploaded on failure only.
- **Not in CI:** no coverage, no separation of fast and slow tests, no scheduled run.

### 1.6 Known flaky or load-sensitive tests

Read these entries in `logs/errors.md` before touching timing:
- ERROR-873 (two `delay()` syncs in `RealFlashChatRepositoryTest`);
- ERROR-938 (`ORGT-U16` budget);
- ERROR-957/958/959/960 (relay `ERR_EXPIRED`, desktop PTT frames);
- ERROR-974/975 (router fixture race, the PTT 5-second wait);
- ERROR-1064 (combined-gate flake in `:core:messaging`).

They are OPEN on purpose. Never "fix" them by adding retries.

### 1.7 Existing quality documents (reuse them; do not duplicate)

- `docs/testing/TEST-BACKLOG.md` is the list of every device or manual test still owed (AGENTS.md §35).
  - **Device tests stay there.**
  - The new `TESTING-GAPS.md` links to backlog IDs and never copies them.
- `docs/testing/PROBES.md` is the log probe vocabulary.
- `docs/plans/HUB-QUALITY-CONTRACT.md` and `IMPLEMENTER-EXPECTATIONS.md` hold the definition of done, the banned shortcuts and
  the adversarial review.

---

## 2. Framework decisions (proposed; ADR in Stage 2, `OWNER DECISION` T-1)

The brief lists many frameworks and says not to install all of them. These are the proposals. The implementer **verifies each
version's compatibility on the day**:
- Kotlin 2.2.10;
- AGP 9.3.1;
- the KMP android-library plugin;
- coroutines 1.10.2;
- Gradle as pinned in `gradle/wrapper`.

Record each source URL with the date and mark it *verified*, *reported* or *community claim*, as AGENTS.md §13 requires.

| Tool | Decision | Reason | Scope |
|---|---|---|---|
| JUnit 4 + `kotlin.test` | **Keep** | Every existing test, Robolectric and the KMP android-host runner use JUnit 4. A JUnit 5 migration would touch about 7,700 tests and gain nothing for this goal. | everywhere |
| kotlinx-coroutines-test | **Keep, use more** | It already provides virtual time. New async tests must use `runTest` with a `StandardTestDispatcher` and no wall-clock sleeps. | everywhere |
| **Kotest `kotest-property`** (property module only, not the Kotest runner) | **Add** | It provides generators, shrinking and a reproducible `PropertyTesting` seed, and is callable from a JUnit 4 or `kotlin.test` test. The 29 hand-written seeded loops do not shrink. | `commonTest` of codec and maths modules first: `core:hub-protocol`, `core:security`, `core:transfer`, `core:swarm`, `core:radio`, `core:common` |
| **Turbine** | **Add, narrowly** | It asserts Flow, StateFlow and SharedFlow emissions without hand-rolled collector lists. Use it only in new or rewritten Flow tests; never mass-rewrite working tests. | `core:messaging`, `core:engine`, `core:enterprise`, `ui:chat` state holders |
| **Kover** | **Add** (fallback: JaCoCo) | It is aware of Kotlin and KMP and handles inline functions and coroutines. Compatibility with AGP 9.3.1 and the KMP android-library plugin is **unknown**, so Stage 2 is a spike. If Kover cannot instrument the android-host tasks, use it on JVM tasks only and record the gap. | all JVM test tasks; android host if the spike passes |
| **PIT** (`info.solidsoft.pitest` Gradle plugin + JUnit 4) | **Add, server only** | PIT mutates JVM bytecode and works on plain JVM modules. It does not apply cleanly to KMP source sets. The arcmutate Kotlin plugin that filters Kotlin junk mutants is commercial and **not** used, so junk mutants are excluded by configuration and triaged by hand. | `:server:master`, `:server:identity`, `:server:foundation`, `:server:files`, `:server:messaging`, `:server:directory`, `:server:announcements` |
| Scripted manual mutation | **Add (a repo tool)** | KMP modules keep the project's proven method, which is now automated: inject a named mutation, run the named tests, expect failure, restore, verify the restore by checksum. | `tools/testing/mutate.py` |
| MockK | **Do not add** | The codebase uses fakes on purpose, and the brief warns against excessive mocking. A fake that keeps behaviour is better evidence than a verified call. Revisit only if a dependency truly cannot be faked; that needs an ADR. | none |
| Testcontainers | **Do not add now** | The master tests already use an embedded PostgreSQL. Docker is not guaranteed on the owner's PC. Revisit if a real-Postgres-version matrix is needed. | none |
| MockWebServer / WireMock | **Do not add** | Ktor `testApplication` and Ktor `MockEngine` cover the HTTP surfaces. **Check first** whether `ktor-client-mock` is already in the catalog; if it is not, adding it is allowed for client tests in `core:enterprise`. | as needed |
| Espresso / UI Automator | **Do not add** | Instrumented tests need a phone, and the owner runs those (§35). The Compose UI tests that exist stay as they are. | none |
| kotlinx-benchmark (JMH) | **Optional, Stage 10** (`OWNER DECISION` T-6) | It is for pure-JVM hot paths only (codecs, hashing, sealing). Benchmarks never run in the normal test tasks. | separate source set |

---

## 3. Documents this plan creates (paths follow the repo's conventions)

| File | Content | Created in |
|---|---|---|
| `docs/testing/TESTING.md` | Testing architecture, frameworks and why, source-set rules, exact commands per suite, how to write a test (templates), debugging failures, flake policy, CI layout, coverage and mutation how-to, platform requirements | Stage 0 (skeleton), filled by Stage 11 |
| `docs/testing/BUSINESS-RULES.md` | Every identified rule in the §4 format, grouped by area | Stage 1, extended in every stage |
| `docs/testing/TEST-MATRIX.md` | Traceability: rule ID → tests → category → status → last verified result (commit + date) | Stage 1, kept current in every stage |
| `docs/testing/TESTING-GAPS.md` | Untested rules, known risks, tool limits, hardware or infrastructure needs (with links to `TEST-BACKLOG.md` IDs) and next steps | Stage 1, kept current |
| `tools/testing/check_matrix.py` | Checks that every file and test name cited in the matrix exists and every rule ID is unique; exit 1 otherwise | Stage 1 |
| `tools/testing/junit_summary.py` | Sums JUnit XML per module (tests, failures, errors, skipped, time) and writes Markdown | Stage 0 |
| `tools/testing/mutate.py` | Scripted manual mutation (§2) | Stage 8 |
| ADR(s) in `docs/decisions.md` | Framework selection (Stage 2), coverage gate policy (Stage 3/9), CI layout (Stage 9) | as noted |
| `AGENTS.md` new §38 "Testing rules" | The permanent rules of §7.1, as the brief's §21 asks | Stage 11 |

Do **not** create root-level `docs/TESTING.md` and similar. AGENTS.md §5 keeps testing under `docs/testing/`.

---

## 4. Business rules: format, IDs and seed list

### 4.1 Rule format (use exactly this in `BUSINESS-RULES.md`)

```markdown
### XFER-R-003 — A chunk is written only after its SHA-256 matches

- **Area / module:** transfer / `:core:transfer`
- **Source of the requirement:** ADR-014; docs/protocol.md "Chunk framing v2"
- **Enforced at:** `core/transfer/src/commonMain/.../ChunkWriter.kt:88`   (must exist; checked by check_matrix.py)
- **Preconditions:** an accepted incoming transfer with a known chunk table
- **Input:** a chunk frame with index i and payload p
- **Expected output / state change:** p is written at offset i·size; done-set gains i; progress advances
- **Side effects:** checkpoint persisted (TransferEntity)
- **Prohibited:** writing any byte of a chunk whose hash mismatches; marking i done; reporting completion
- **Failure conditions:** mismatch → chunk re-requested (n times) then transfer Failed with reason X on both ends
- **Boundaries:** last (short) chunk; zero-length file; i out of range; duplicate i
- **Tests:** `ChunkWriterTest.mismatchedChunkIsNeverWritten`, ... (category: unit/business, regression ERROR-nnn)
- **Status:** COVERED | WEAK (why) | NONE | AMBIGUOUS (see §Ambiguities)
```

The example above shows the shape only. Its file name, line and test names are **illustrative** and must be replaced with real ones.

### 4.2 ID scheme

`<AREA>-R-<nnn>`, numbered within each area and never reused. When a rule is retired, mark it `OBSOLETE` with the reason (§27).

| Prefix | Area |
|---|---|
| `XFER` | 1:1 file transfer, resume, storage |
| `SWM` | Group swarm |
| `SEC` | Crypto primitives, sealing, key storage |
| `TRUST` | Pairing, trust tiers, capability policy |
| `MSG` | Chat repository, outbox, receipts, read state |
| `GRP` | Groups, roster, membership, secrets |
| `NET` | Transport, session admission, discovery |
| `HUB` | Hub server and hub client |
| `MTEN` | Master server and tenancy |
| `OJR` | Organisation join requests |
| `LOGO` | Logo processing |
| `MAIL` | Mail outbox and links |
| `CALL` | Calls |
| `PTT` | Push-to-talk |
| `RADIO` | Radio gateway |
| `PATH` | Route and path selection |
| `PERS` | Persistence and migrations |
| `UI` | UI state logic, where a rule lives in a `*Math` or state class |

### 4.3 Ambiguities

When the docs and the code disagree, **do not decide**. In `BUSINESS-RULES.md` §Ambiguities, record:
- the rule;
- what each source says (file:line and doc section);
- which behaviour the tests currently pin.

Then put the question to the owner in the stage report.

- Until it is answered, the existing behaviour is kept and labelled **characterised, not approved**.
- A characterisation test is allowed, and its name ends `_characterised`, so a later change knows it is not a requirement.

### 4.4 Seed list: candidate rules to confirm in the code

The ADR and plan references below are where to look. **None of these lines is a verified rule yet.** Stage 1 must locate each one in
the code (file:line) and in its tests, or drop it with a reason. Add every further rule found on the way.

**Transfer and storage (`core:transfer`, `core:engine`, `core:persistence`)**
- Each chunk's SHA-256 is verified before it is written (ADR-014/015); the whole received file is hashed, and a mismatch fails the
  transfer on both ends (FA-1, ADR-068).
- Resume uses the persisted done-set. A changed source (size, mtime, first-64-KiB SHA-256) is refused, its chunks are cleared and
  cancel is sent (ADR-352).
- Received names cannot escape the destination: path traversal, absolute paths, reserved names and name collisions (§19).
- A receive that cannot fit is refused by name (FA-2). An empty file is a visible Failed row (FA-6).
- A cancelled send cannot be retried from its bubble (`FlashFileTransferStatus.Cancelled`, ADR-219).
- `FlashTransfer.canRetry` is the only Retry predicate.
- Late control frames cannot rewrite a finished row (ADR-219, B-03).
- The Android dataSync timeout **pauses** a 1:1 transfer and never cancels it (ADR-219, B-02).
- Positional resume `openAt` reads from the right offset in its three `skipTo` modes (ADR-368).
- A file is never held in RAM whole (§18): this can be tested with a bounded-heap streaming test.

**Swarm (`core:swarm`)**
- Every piece is hashed by the receiver, so trusting a peer's bitfield cannot spread corruption (O08-02).
- Control frames are never dropped by the bounded queue. A fairness yield gives up only a slot.
- The tombstone cap is the codec's 64 (ERROR-963). Origin cancel is propagated by a cryptographic tombstone.
- The master switch defaults to ON, and a stored opt-out wins (O-8).

**Security and trust (`core:security`, `core:network`, `core:messaging`)**
- The pairing v2 code is commit-then-reveal and bound to both TLS identities (ADR-042).
- `PeerTrustPolicy`:
  - PTT is PAIRED only;
  - chat, reactions and ringing are allowed for ORG peers;
  - group creation and administration need pairing (ORGT-U25).
- An unpaired session is admitted (ceiling 24, ADR-057), but none of its frames passes an application gate.
- A revoked pairing gets a negative ack, and the revoked side's queued messages fail (ADR-351). A revocation tombstone is kept
  (ADR-353).
- E2E frame codec: AAD binding, nonce uniqueness, refusal of tampered frames.
- TLS pinning cannot be bypassed. Note that a resumed TLS 1.3 session does not re-run the trust manager (ADR-271 correction): test
  what the code actually guarantees.
- Hub sealing key identity binding survives a restart (ERROR-1105).

**Groups (`core:messaging`, `core:security:group`)**
- A removed or departed member cannot send. A removal rotates the secret atomically with the tombstone. Unrotated tombstones are
  recovered at startup (GM-6).
- Concurrent rotation: the smaller `rotationId` wins, and the loser re-rotates at `newEpoch+1`.
- Group proof sessions:
  - at most one in flight per peer and group;
  - a 20 s timeout;
  - 5 failures in 10 minutes block further attempts;
  - the result is never persisted;
  - it is bound to the TLS session fingerprint.
- Signed group settings: monotonic version, `opId` tie-break, admin signature required (ADR-074).
- Legacy group limits (≤ 6) and v2 limits (≤ 20).

**Messaging (`core:messaging`)**
- Every outbox retry deadline is kept (ADR-059).
- A full send queue is not channel death (Wave 2 N defect).
- A conversation upsert does not reset the read cursor, pin or mute (ADR-062).
- Dedup and order of messages; reply, reaction and edit targets exist.
- Chat path order: LAN → hub when the peer is online → radio → hub mailbox (ADR-229). A permanent radio refusal stops; a temporary
  one falls through.

**Hub (`core:hub-protocol`, `core:enterprise`, `server:*`)**
- Enrolment requires proof of possession. Certificate chain and delegation validity are checked at issue time (B0.5).
- Revoked devices are refused (revocation list v3, ADR-129).
- Relay: exactly once, in order, only to an authorised recipient. An ack batch is at most 100 ids.
- Mailbox quotas. Quarantined rows do not consume quota (ADR-223).
- File quotas:
  - per file 50 MB, per device 500 MB, per hub 5 GB, 50 files;
  - plaintext counted with +16 bytes per chunk;
  - the group roster is re-checked live on every read (ADR-215/217).
- Announcements: `expectedSeq` mismatch answers 409; pin limits are 3 for the organisation and 3 per department; expired rows are
  purged and retained ones are tombstoned with a fresh `seq`.
- Directory sync: monotonic versions; signed member statements; an epoch reset forces a full resync.
- Admin console: step-up, CSRF, session expiry, audit chain v2 integrity, setup token, rate limits, canonical paths.
- Name change: `HubNames.clean`, admin lock and drift heal (ADR-387).
- Every REST route is in `docs/protocol-routes.txt` (this is already contract-tested).

**Master and tenancy (`server:master`, `server:mail`, org join)**
- One organisation's request never reaches another organisation's database.
- Organisation status gates (`provisioning`, `active`, `suspended`, `deleted`). A deleted organisation's slug is freed.
- `master.kek` is required at start. Backups never contain it.
- Delegation renewal: serial+1, valid for 90 days. Debug commands run only in a debug build.
- Join requests:
  - signed by the device key and bound to the organisation;
  - stale or replayed requests are refused;
  - rate limits: 5 per hour per IP, 3 per day per device, 120 polls per hour (the GET and DELETE polls together);
  - at most 500 waiting;
  - a pending request expires after 14 days, and an accepted one after 7 days, when its invite is revoked by the sweep;
  - the rejection reason is cleaned to one line;
  - the poll token is secret.
- Listing needs both the operator switch and the organisation switch.
- Logos: GPS and metadata stripped, output 256 px PNG; GIF, over 1 MB and 8000 px are refused.
- With mail off, links are shown instead of emails.
- `X-Forwarded-For` is honoured only from trusted proxies.

**Calls, PTT and radio (`core:calling`, `core:ptt`, `core:radio`)**
- A group call can always be ended, and ENDED is sticky. Rings, dials and joins have timeouts (ADR-060).
- Relay-only ICE refuses rather than leaks a host candidate (ADR-373).
- A muted mic is never a talker. The encoder floor applies (ADR-066).
- The radio link reports Connected only after the channel is up (ADR-214).
- `isRadioReachable` needs gateway + connected + key (ADR-354).
- ACKs are never dropped (ADR-331).

**Persistence**
- Every Room schema step migrates with real data (chain test).
- Server component migrations are idempotent.
- The desktop database key is wrapped with DPAPI.

### 4.5 Critical workflows (end-to-end candidates, Stage 7)

1. Pair two devices, then send text both ways with receipts.
2. Send a file 1:1 over LAN: interrupt it, resume it, verify the hash, and check the file is complete on disk.
3. Send a group file over the swarm to three members with one offline, which catches up later.
4. Remove a group member: rotation, the removed member cannot send, and the others continue.
5. Enrol in a hub: the directory syncs, a relayed message goes to an offline peer through the mailbox, and is delivered on
   reconnect.
6. Send a hub file 1:1 and to a group: upload, ticket, download on accept, then pause and resume.
7. Master: create an organisation; a device sends a join request; an admin accepts; the device enrols. Then the request expires
   and the sweep runs.
8. Run the delegation renewal while a hub is live; the hub reloads it without a restart.
9. A 1:1 call's signalling state machine with fake media: set up, end and refuse (host-level only; real media stays
   `TEST-BACKLOG`).

Each workflow names which parts can run in-process (host) and which only on devices. The device parts go to `TEST-BACKLOG.md`
with new IDs. They are never faked as passed.

---

## 5. Stages

Every stage lists: **Goal**, **Tasks**, **Deliverables**, **Gate** (all must be true), **Must not** and **Stop if**.

### Stage 0 — Set-up and measured baseline

- **Goal:** know exactly what passes today, from the JUnit XML rather than from claims.
- **Tasks**
  1. Confirm the worktree, branch, clean `git status`, and that `HEAD` contains `634ef279`. Read the files in the reading order.
  2. Write `tools/testing/junit_summary.py`. It reads `**/build/test-results/**/TEST-*.xml` and prints a Markdown table per Gradle
     task: tests, failures, errors, skipped and time.
     - It must skip stale XML older than the run's start time; pass the start time as an argument.
  3. Run the baseline **in groups**, one at a time through the lock script, with `--continue` (commands in §6.1).
     Note: Gradle 9.5 rejects `*` wildcards in project paths (`Cannot locate tasks that match ':core:*:jvmTest'`), so pass explicit module task paths (see `docs/testing/TESTING.md` §3):
     - G1: the 14 `:core:<m>:jvmTest` tasks (`calling`, `common`, `discovery`, `engine`, `enterprise`, `hub-protocol`, `messaging`, `network`, `persistence`, `ptt`, `radio`, `security`, `swarm`, `transfer`)
     - G2: the 14 `:core:<m>:testAndroidHostTest` tasks
     - G3: `:ui:{callui,chat,platform-shims,theme}:{jvmTest,testAndroidHostTest}` (`:ui:hub-competition-claude` has only `jvm()` and 0 tests)
     - G4: `:app:testDebugUnitTest :desktop:jvmTest`
     - G5: `:server:test` + the 10 `:server:<m>:test` tasks (`admin`, `announcements`, `calls`, `directory`, `files`, `foundation`, `identity`, `mail`, `master`, `messaging`; `:server:test` already depends on them in `server/build.gradle.kts:80-82`)

     Use `--rerun-tasks` or `--rerun`, so cached results are not counted as runs.
  4. For each failure, rerun that test class alone once.
     - If it passes alone, it is a known or new flake: link the ERROR entry, or create one.
     - If it fails alone, it is a real pre-existing failure: create an ERROR entry. **Do not fix it in Stage 0.**
  5. Create the `docs/testing/TESTING.md` skeleton with the baseline table (commit, date, machine, wall time per group), plus
     `TESTING-GAPS.md` and `TEST-MATRIX.md` with headers only.
- **Deliverables:** `junit_summary.py`; the baseline table; ERROR entries for any failure; a `logs/progress.md` entry.
- **Gate**
  - [ ] All five groups ran to the end, and their numbers come from the XML.
  - [ ] Every failure and skip is listed with a cause, or "unknown" plus an ERROR ID.
  - [ ] The documented POSIX-only skips are named.
- **Must not:** change any test or source; run `:app:connectedAndroidTest`; touch a phone.
- **Stop if:** the lock is held for more than an hour (report it); memory pressure kills Gradle (report it, do not restart in a
  loop).

### Stage 1 — Business-rule catalogue and traceability (documents and one checker; no product code)

- **Goal:** an executable-spec index. For each critical rule: where it is enforced, which tests prove it, and how strongly.
- **Tasks**
  1. Work through the §4.4 areas in risk order: security/trust → transfer → hub → master/OJR → groups → messaging → swarm →
     calls/PTT/radio → persistence → UI logic.
     - For each candidate, find the enforcing code (file:line) and the tests.
     - **Open each test** and decide COVERED, WEAK or NONE:
       - WEAK means the test would still pass if the rule were broken. Typical causes: it asserts only that no exception was
         thrown; it checks a fake was called; the assertion is tautological.
       - To decide WEAK versus COVERED for a high-risk rule, do a quick manual mutation (break the rule, run the named test,
         restore) and record the result.
  2. Write the rules into `BUSINESS-RULES.md` in the §4.1 format, and the matrix rows into `TEST-MATRIX.md`.
     - Matrix columns: `Rule ID | Rule (short) | Test(s) | Category | Expected behaviour | Status | Last verified (commit, date,
       result)`.
     - Categories: `unit`, `business`, `integration`, `contract`, `state-machine`, `concurrency`, `property`, `security`,
       `resilience`, `e2e`, `regression(ERROR-n)`, `device(TEST-BACKLOG id)`.
  3. Record every ambiguity (§4.3).
  4. Write `tools/testing/check_matrix.py`. It verifies that:
     - every `Enforced at` path exists;
     - the line is within the file;
     - every cited test class and function exists (grep `fun <name>` in that file);
     - rule IDs are unique;
     - every matrix row's rule exists in `BUSINESS-RULES.md`.
  5. In `TESTING-GAPS.md`, rank NONE and WEAK rules by risk: **P0** (security or data loss), **P1** (wrong state or wrong user
     message), **P2** (cosmetic). Each gets a one-line test proposal and the target test file.
- **Size target:** at least **150 rules** across all areas, with at least 15 per critical area (security/trust, transfer, hub,
  master/OJR, groups, messaging).
  - Fewer is acceptable only with a written reason per area (for example "area has only N real rules").
  - Do not pad with trivial rules.
- **Gate**
  - [ ] `python tools/testing/check_matrix.py` exits 0.
  - [ ] Every P0 rule has a status.
  - [ ] Every WEAK verdict for a P0 rule has a recorded mutation result.
  - [ ] Ambiguities are listed with owner questions.
- **Must not:** write or change tests in this stage, except reading them; invent rules the code does not have; mark COVERED
  without opening the test.
- **Stop if:** the owner's answers to ambiguities are needed before P0 gaps can be closed. Continue with the other areas and list
  the questions.

### Stage 2 — Tooling spike and framework ADR (`OWNER DECISION` T-1)

- **Goal:** prove that the selected tools work in this build without changing any existing result.
- **Tasks**
  1. Check versions against the official sources for Kotlin 2.2.10, AGP 9.3.1, Gradle and coroutines 1.10.2. Record the URLs and
     dates.
     - Kover Gradle plugin;
     - `io.kotest:kotest-property`;
     - `app.cash.turbine:turbine`;
     - `info.solidsoft.pitest`, with the PIT version and the JUnit 4 support it brings.
  2. Add them to `gradle/libs.versions.toml`, with one comment each saying why (the style of the existing comments).
  3. Update dependency verification (§6.4). The diff of `verification-metadata.xml` must add components only. Review every new
     group and artifact name.
  4. Pilot each tool:
     - **Kover:** apply it to `:core:transfer` (KMP) and `:server:identity` (JVM).
       - Produce the XML and HTML reports.
       - Check whether the android-host test task is measured.
     - **Kotest property:** in `:core:hub-protocol` `commonTest`, add one property test for a codec round trip with a fixed seed.
       It must run under both `jvmTest` and `testAndroidHostTest`.
     - **Turbine:** add one Flow test in `:core:enterprise` or `:core:messaging` `commonTest`, using `runTest`.
     - **PIT:** apply it to `:server:identity`. Run it with a small `targetClasses`. Make sure it uses JUnit 4 and the module's
       heap settings.
  5. Rerun the affected modules' full test tasks. The counts must equal Stage 0's plus the new tests, with no new failures.
  6. Write the ADR "Testing frameworks" (next free ADR number; grep `docs/decisions.md` first). Include alternatives, versions with
     sources, scope, and when to revisit.
- **Gate**
  - [ ] Each pilot ran, and its output is attached to the report (paths plus summary numbers).
  - [ ] No existing test count changed except by the added tests.
  - [ ] `verification-metadata.xml` diff is additions only.
  - [ ] `:app:assembleDebug` and `:desktop:compileKotlinJvm` still build.
- **Stop if:** Kover breaks the android-host tasks or AGP 9.3.1. Then disable it there, keep JVM-only, and record the gap and
  revisit condition; or fall back to JaCoCo per §2.
- **Owner decision T-1:** "Adopt Kotest-property, Turbine, Kover and PIT (server only), and not MockK, Testcontainers or Espresso,
  as in §2?" Steps 1–4 may proceed before the answer; **do not commit steps 2–3 to more than the pilot modules until it is
  answered**.

### Stage 3 — Coverage baseline (`OWNER DECISION` T-2)

- **Goal:** measured coverage per module, and a "no regression" mechanism. No artificial thresholds yet.
- **Tasks**
  1. Apply Kover to every module with tests through one place: a small convention in `build-logic`, or a root
     `subprojects {}` block, whichever the codebase already favours. Check `build-logic` first.
  2. Exclude only generated code (Room `_Impl`, kotlinx.serialization `$$serializer`, Compose `ComposableSingletons`, `BuildConfig`,
     R), with the reason written next to each filter. **Never exclude hand-written code to raise a number.**
  3. Run the coverage in the same five groups as Stage 0.
     - Record line and branch coverage per module in `TESTING.md`.
     - Record the coverage of the **critical packages** (the packages that enforce the P0 rules) separately.
  4. Add `tools/testing/coverage-baseline.json` (module → line%, branch%), plus a check task or script that fails when a module
     drops more than 0.5 points below its baseline.
- **Gate**
  - [ ] Coverage numbers come from the Kover XML.
  - [ ] The baseline file is committed.
  - [ ] The check script fails on a deliberately lowered baseline and passes on the real one (prove both).
- **Owner decision T-2:** targets. The brief's 90% for critical domain and 80% overall are **aims, not gates**, until the baseline
  is known. Propose per-module targets from the measured numbers; the owner chooses.

### Stage 4 — Close P0 and P1 rule gaps: unit and business tests

- **Goal:** every P0 rule COVERED, then P1, in the `TESTING-GAPS.md` ranking.
- **Method (per rule)**
  1. Write the test against the **rule**: observable outputs, state and side effects. Use the module's existing fakes and fixtures
     before writing new ones. Name it after the rule: `` `XFER-R-003 a mismatched chunk is never written` `` or
     `mismatchedChunkIsNeverWritten_XFER_R_003`, following the module's naming style.
  2. Run it.
     - **It passes:** the code already keeps the rule. Mutation-check it: break the enforcing line and the test must fail.
       Restore and verify the restore with `git diff --exit-code` on that file.
     - **It fails:** you found a **bug**. Stop work on that rule.
       - Open `ERROR-n` with the full §7 format.
       - Keep the failing test and fix the code in the smallest way (AGENTS.md §25).
       - Show red then green in the report.
       - If the fix changes user-visible behaviour or a business requirement, **ask the owner first** (§7.1 rule 11). Meanwhile mark
         the test `@Ignore("ERROR-n: awaiting owner decision")`. This is the **only** allowed use of `@Ignore`, and it is listed in
         `TESTING-GAPS.md`.
  3. Update the matrix row: status, test name, last verified.
- **Kinds of test in scope:** validators, calculations, data transformations, error mapping, permission and authorization predicates
  (`PeerTrustPolicy`, group gate, admin scopes), serialization of domain types, and the `*Math` classes in `ui:chat`.
- **Edge inputs, for every rule:** normal, invalid, empty, boundary (the exact limit, limit ± 1) and unexpected (null-like values,
  Unicode, very long input, negative numbers, overflow).
- **Gate**
  - [ ] All P0 rules COVERED, or BLOCKED with an ERROR and an owner question.
  - [ ] Every new test has a recorded mutation result.
  - [ ] The affected modules' full test tasks are green.
  - [ ] Coverage did not drop.
  - [ ] The matrix is current, and `check_matrix.py` exits 0.

### Stage 5 — Integration and contract tests

- **Goal:** components proven together with real implementations, and wire and API contracts locked.
- **Tasks**
  1. **Wire-contract fixtures.** For every codec and DTO family:
     - relay frames;
     - hub REST DTOs;
     - `FLASH_HUBFILE`;
     - group frames;
     - swarm FSW1;
     - radio wire;
     - E2E frames;
     - pairing messages;
     - invite codecs;
     - org join request bodies.

     Make sure a **golden fixture** of the current encoding exists. Store it as a hex or JSON file under the module's
     `commonTest/resources`, or as constants if resources are not readable in that source set (check first).
     - Tests: decode(fixture) == the expected value; encode(value) == fixture; older-version fixtures still decode (backward
       compatibility).
     - A deliberate format change must update the fixture **and** the protocol version, with an ADR. Say this in the test's KDoc.
  2. **REST contract.** The existing `RouteTableContractTest` stays. Add **error-response shape** tests: the standard error body
     and codes for 400, 401, 403, 404, 409 and 429 on representative routes of each server module, if not already present.
  3. **Persistence integration.**
     - Repository + real in-memory Room/SQLite: insert, then restart (reopen), then read. Use the existing driver helpers.
     - Transaction rollback when a step fails mid-way: for example `applySyncBatch` and the swarm tombstone + rotation.
     - Server component migrations run twice: idempotent.
     - Master: tenant database creation, then a provisioning failure, then cleanup.
  4. **Engine integration.** Two engine instances over loopback WebSocket in one JVM, if a harness exists (look in `core:engine`
     and `desktop` tests). Cover: session up → chat → transfer → session down → resume.
  5. **Hub client ↔ server.** `core:enterprise` clients against a Ktor `testApplication` server where the existing e2e harness does
     not already cover it.
- **Gate**
  - [ ] Every codec family has round-trip and golden tests, and its matrix rows are `contract`.
  - [ ] A deliberate one-byte change to an encoder makes the golden test fail (prove it once per family).
  - [ ] Integration tests use real implementations, with fakes only at process boundaries (network to another host, OS services,
    hardware).

### Stage 6 — State machines, concurrency and property-based tests

- **Goal:** invalid transitions are refused, invariants hold under any order, and codecs survive arbitrary input.
- **Tasks**
  1. **State machines.** For each machine found in Stage 1, write a transition-table test covering **every (state, event) pair**:
     allowed pairs reach the right state; forbidden pairs are refused or ignored as the code documents, and never corrupt the state.
     - The machines:
       - transfer;
       - swarm content;
       - outbox message;
       - call session (1:1 and group leg);
       - PTT session;
       - radio link (`TncLinkState`);
       - organisation status;
       - join request;
       - hub file upload and download;
       - group proof session.
     - Invariants to assert explicitly:
       - a failed operation never reports success;
       - a completed operation never runs twice;
       - ENDED, Cancelled and terminal states are sticky;
       - resources are released on cancel (check that files are closed, sessions removed, jobs cancelled);
       - nothing reports Connected before the underlying channel exists.
  2. **Concurrency.** Use `runTest` + `StandardTestDispatcher`/`advanceTimeBy` for timeouts, retries and backoff (no sleeps).
     - For real thread races (SQLite `BEGIN IMMEDIATE` quotas, single-flight refresh, concurrent rotation), use a bounded
       repeated-stress test: N iterations with a fixed seed, deterministic assertions, and **no timing assertions**. Run it as a
       separate tag or system property if it is slow (§6.3).
     - Cover: cancellation propagation, duplicate execution (idempotency), StateFlow emissions with Turbine, ordering.
  3. **Property-based.** Use Kotest-property with **fixed seeds**, printed on failure:
     - **Round trip:** decode(encode(x)) == x for every codec and DTO.
     - **Robustness:** decode(random bytes) never throws an unexpected exception type and never returns success for invalid input.
       Bounded sizes.
     - **Integrity:** for random files and chunk sizes, the chunker followed by reassembly gives identical bytes and an identical
       hash.
     - **Maths:** quota arithmetic, chunk index ↔ offset, path sanitisation (no output escapes the root, for random names including
       `..`, separators, Unicode, NUL), and text cleaning (`HubNames.clean`, `AnnouncementText.clean`, the rejection-reason one-line
       cleaner).
     - Convert a hand-written seeded loop to Kotest-property **only** if it gains shrinking or coverage. Never delete the old one
       without showing that the new one covers more.
  4. **Flaky-test audit.** List every test that uses `Thread.sleep`, `delay` for synchronisation, or a wall-clock budget. Fix it
     only by making synchronisation deterministic (latches, `advanceUntilIdle`, injected clocks), and never by raising a timeout or
     adding a retry.
     - Update the related ERROR entries. They are RESOLVED only after 10 consecutive green full-group runs, recorded.
- **Gate**
  - [ ] Every listed machine has a full transition-table test, or a written reason why a pair cannot be driven.
  - [ ] The property tests print their seed.
  - [ ] Mutation: removing one terminal-state guard fails a test (prove it for three machines).
  - [ ] The flaky-test audit list is in `TESTING-GAPS.md`.

### Stage 7 — Security, resilience and end-to-end

- **Goal:** the security-sensitive rules and failure behaviour are proven, and the §4.5 workflows run from entry to final state.
- **Tasks**
  1. **Authorization matrix (server).** For every route in `docs/protocol-routes.txt`, a table-driven test runs it under each
     principal:
     - anonymous;
     - a device of org A;
     - a revoked device;
     - a device of org B (master front door);
     - a department head;
     - an admin without step-up;
     - an admin with step-up;
     - the master operator.

     Expected: the documented allow or refuse code. Generate the table from the route file so that **a new route without a row
     fails the test**.
  2. **Input hardening.** Malformed JSON, oversize bodies, wrong content types, Unicode bidi and control characters, path traversal
     in every name field, and integer overflow in sizes and indexes.
  3. **Replay and duplicates.**
     - Join-request replay;
     - relay frame re-delivery;
     - duplicate chunk;
     - duplicate message id;
     - enrolment proof reuse;
     - TOTP code reuse in the console, if the code documents it.
  4. **Sensitive data.** Capture the logs of representative flows and assert that no secret appears: no tokens, poll tokens,
     passwords, keys, full emails or links. Add a log-capture helper if none exists.
  5. **Resilience.** Simulate each of the following in host tests, and assert safe failure and the recovery the code promises:
     - disconnect mid-transfer;
     - a corrupted chunk;
     - disk full (a fake storage that throws);
     - a database exception mid-transaction;
     - a process restart (reopen the stores and resume);
     - a hub restart mid-upload;
     - a delegation file replaced at runtime;
     - the master losing a tenant database role (MTEN-08 is the model).
  6. **End-to-end (host).** Implement the §4.5 workflows that can run in-process, using the server `E2eHarness`/`MasterE2e` and
     engine loopback. Assert both the intermediate states and the final persisted state, and for files the byte equality and hash.
     - Every part that needs radios, cameras, phones or real networks becomes a `TEST-BACKLOG.md` entry with a new ID (§35), linked
       from the matrix as `device(<id>)`.
- **Gate**
  - [ ] The authorization matrix covers 100% of the routes in the route file, and a fake added route fails the test.
  - [ ] The log-secret test fails when a secret is deliberately logged (prove it once).
  - [ ] Each §4.5 workflow is host-COVERED, or split into host-COVERED + device-TODO.

### Stage 8 — Mutation testing

- **Goal:** measure how effective the tests are, not just how much they cover.
- **Tasks**
  1. **PIT on the server modules listed in §2.**
     - Configuration:
       - JUnit 4;
       - `timestampedReports=false`;
       - `mutators = DEFAULTS` first;
       - exclude Kotlin-generated methods (`*$default`, `component*`, `copy*`, `equals`/`hashCode`/`toString` of data classes,
         `$serializer`, the intrinsics null checks) via `excludedMethods` and `avoidCallsTo kotlin.jvm.internal`;
       - threads = 2;
       - heap as in the module.
     - Record the mutation score per module. Triage every surviving mutant in the **critical packages**:
       - add a test;
       - or mark it *equivalent*, with a reason;
       - or mark it *not meaningful*, with a reason.
  2. **`tools/testing/mutate.py` for the KMP modules.** It reads a small YAML or JSON catalogue. Each entry has: file, exact
     original snippet, mutated snippet, test task, test filter and expected result `FAIL`. The tool:
     - checks the original snippet occurs exactly once;
     - applies the mutation;
     - runs the filtered tests through the lock script;
     - **always restores** (try/finally, then a checksum compare);
     - writes a result table.

     Seed the catalogue with at least one mutation per P0 rule outside the server modules.
  3. PIT and `mutate.py` are **not** part of the normal `test` tasks.
- **Gate**
  - [ ] PIT reports for each listed module.
  - [ ] The critical-package survivors are triaged.
  - [ ] `mutate.py` ran the full catalogue with all expected FAILs, or each survivor led to a new test.
  - [ ] The source tree is byte-identical after the run.

### Stage 9 — CI and quality gates (`OWNER DECISION` T-3, T-4)

- **Goal:** fast feedback on every push and PR, slower suites scheduled, and no silent bypass.
- **Proposed layout** (`.github/workflows/ci.yml` and a new `nightly.yml`)

| Job | Trigger | Runs | Notes |
|---|---|---|---|
| `jvm-unit` | push, PR | explicit `:core:<m>:jvmTest`, `:ui:<m>:jvmTest`, `:desktop:jvmTest` (or `jvmTest` unqualified where supported) | fast; JUnit XML uploaded always |
| `android-host` | push, PR | explicit `:core:<m>:testAndroidHostTest`, `:ui:<m>:testAndroidHostTest`, `:app:testDebugUnitTest` | |
| `server` | push, PR | `:server:test` (depends on `:server:*:test`) | needs the embedded Postgres; check the runner works |
| `build-lint` | push, PR | `:app:assembleDebug :desktop:compileKotlinJvm :app:lintDebug` | as today |
| `coverage` | push, PR | Kover XML for all modules, then `coverage-baseline` check | fails on regression; HTML uploaded |
| `matrix` | push, PR | `python tools/testing/check_matrix.py` | the docs cannot rot |
| `nightly` | schedule + manual | PIT, the `mutate.py` catalogue, stress tests, `-PincludeLoad` small run | reports uploaded |

- **Rules**
  - Reports are always uploaded, not only on failure.
  - There is no `continue-on-error` on any test job.
  - `--continue` is kept so that every failure shows.
  - The existing PulseAudio step is kept for `:desktop:jvmTest`.
- **Tasks**
  1. Validate the YAML locally with `actionlint` if available; otherwise review it by hand and say so.
  2. Write the CI ADR.
  3. Branch protection and required status checks are **the owner's action in GitHub**. Write the exact steps in `TESTING.md` and do
     **not** change repository settings.
  4. The workflow can only be seen running after a push. Ask the owner to push (T-4) and read the run; record its URL and result.
- **Gate**
  - [ ] Workflows committed and validated.
  - [ ] Every job's command was run locally through the lock script (or with a reason why not, e.g. the Linux-only PulseAudio
    step).
  - [ ] After the owner's push, the first CI run's results are recorded: green, or each failure has an ERROR.
- **Owner decisions:**
  - **T-3:** the job split and the nightly schedule time.
  - **T-4:** permission to push `feature/test-infrastructure` so that CI runs, and who sets branch protection.

### Stage 10 — Performance baselines (optional, `OWNER DECISION` T-6)

- **Goal:** reproducible micro-benchmarks for pure-JVM hot paths, kept out of correctness tests.
- **Candidates**
  - chunk SHA-256 and the whole-file hash;
  - `HubFileSealing` seal and open per MiB;
  - relay frame codec encode and decode;
  - swarm bitfield operations;
  - `foldForSearch`;
  - the JSON DTO round trip.
- **Tasks**
  - Set up kotlinx-benchmark in a dedicated `benchmark` source set of one or two modules.
  - Write one EXP entry per benchmark with the environment: CPU, JDK, power plan, and the other agents' load.
  - **No targets are invented:** the first run is the baseline.
  - Android device benchmarks stay `TEST-BACKLOG` (`P0-PROF-01`, `MEAS-*`).
- **Gate:** EXP entries with raw numbers and variance (at least 5 forks, or the plugin's equivalent); benchmarks excluded from
  `check`.

### Stage 11 — Documentation, permanent agent rules and final report

- **Tasks**
  1. Complete `TESTING.md`:
     - architecture;
     - frameworks and why (link the ADR);
     - source-set rules;
     - exact commands per suite (§6.1);
     - how to write each kind of test, with templates that point at a real exemplary test in the repo;
     - debugging (the reports' location, `--tests` filters, rerunning one class, reading `junit_summary.py` output);
     - flake policy;
     - the CI layout;
     - coverage and mutation how-to;
     - platform requirements: PulseAudio on Linux; the embedded Postgres; what needs a phone.
  2. Bring `BUSINESS-RULES.md`, `TEST-MATRIX.md` and `TESTING-GAPS.md` up to date, then run the full five groups once more and
     record "last verified" from the XML.
  3. Add **AGENTS.md §38 "Testing rules (owner, 2026-12-10)"** with the rules of §7.1 below. Add a line to AGENTS.md §5's tree for
     the new files and to §32's fast start ("for test work read `docs/testing/TESTING.md`").
  4. Write the final report (§10) in `docs/reports/<date>-testing-infrastructure-report.md`, and update `logs/progress.md`,
     `logs/handoff.md` and the AGENTS.md §29 status.

---

## 6. Constraints for every stage

### 6.1 Running Gradle (AGENTS.md §36; the commands are exact)

From PowerShell, in the worktree root:

```powershell
$env:FLASH_JDK='E:\AndroidDev\Gradle\jdks\jetbrains_s_r_o_-21-amd64-windows.2'
tools\flash-gradle.cmd --no-daemon --no-configuration-cache --max-workers=1 --continue <tasks...> > $env:TEMP\tq-<name>.log 2>&1
```

From Git Bash:

```bash
powershell -NoProfile -Command "\$env:FLASH_JDK='E:\AndroidDev\Gradle\jdks\jetbrains_s_r_o_-21-amd64-windows.2'; tools\flash-gradle.cmd --no-daemon --no-configuration-cache --max-workers=1 --continue <tasks...>; exit \$LASTEXITCODE" > "<log>" 2>&1; echo exit=$?
```

- Read the log with grep (`BUILD SUCCESSFUL|BUILD FAILED|FAILED|tests completed`), then the XML through `junit_summary.py`.
- **Never** run `gradlew` directly. Exit code **75** means the lock is held: do other work and retry later.
- Use a 10-minute tool timeout per call. Run long groups in the background and wait for the notification; never poll in a loop.
- **One build at a time.** Never edit sources while a Gradle build is compiling them.
- If the memory reaper kills a background build, do not restart it on your own. Report it, and restart only when asked.
- Test task names:
  - KMP: `:m:jvmTest`, `:m:testAndroidHostTest`;
  - AGP app: `:app:testDebugUnitTest`;
  - desktop: `:desktop:jvmTest`;
  - JVM server modules: `:server:test`, `:server:<m>:test`.
- A filter: `--tests "com.transfer.flash...ClassName"`. Use `--rerun` to force a run.

### 6.2 Repository rules

- **Do not touch:**
  - the phone (`adb`), unless the owner named you for a device session;
  - `dist/`;
  - `keystore.properties`;
  - any secret;
  - other worktrees' uncommitted files.
- No version bump and no release build.
- No pushes or merges (§0.2). No changes to GitHub settings.
- Edit large docs (`logs/errors.md`, `docs/decisions.md`, `logs/experiments.md`, `TEST-BACKLOG.md`) with a script that preserves
  each file's line endings and encoding (`errors='surrogateescape'`), and check the result with grep. Some older entries carry
  double-encoding damage (ERROR-913): do not "fix" it by accident.
- **Next free numbers:** grep at the time of writing (`ADR-`, `ERROR-`, `EXP-`). EXP-148 and EXP-149 are reserved by
  `ENCODE-ONCE-PLAN.md`.

### 6.3 Slow and stress tests

- A test longer than about 5 s, or a stress loop, runs only when `-PincludeSlow` is set. This follows the existing `-PincludeLoad`
  pattern in `server/build.gradle.kts`: a system property is read by the test, and the test class is excluded by default.
- The nightly CI job sets the property.
- Never `@Ignore` a slow test to hide it.

### 6.4 Adding a dependency under strict verification

1. Add it to `gradle/libs.versions.toml` and the module's `build.gradle.kts`.
2. Run the lock script with `--write-verification-metadata sha256 help` (or the narrowest task that resolves the new
   configuration).
3. Review the diff of `verification-metadata.xml`. It must contain **only** the new library and its transitive dependencies.
   - List every new group in the stage report.
   - Reject any unexpected artifact, such as a different Kotlin stdlib version that would upgrade the frozen 2.2.10: check with
     `dependencyInsight`.
4. Licence: record each new library's licence in the ADR.
   - The test-only libraries are not shipped, so the third-party notices task should not list them. Verify that it does not.

---

## 7. What the owner expects (read before every stage)

### 7.1 Permanent rules (they also go into AGENTS.md §38 in Stage 11)

1. Never remove, disable or weaken an existing test to make a build pass.
2. Never change an expected value to fit wrong behaviour. An expected value changes only when the requirement changed (with owner
   approval) or the test is shown to be wrong (with evidence in the commit message and the matrix).
3. Never add a workaround that bypasses a business rule. That includes test-only flags in production code that switch a check off.
4. Never silently change application behaviour. A behaviour change needs an owner decision, an ADR or ERROR entry, and a test.
5. Never claim tests passed unless they ran in this session. Quote the numbers from the JUnit XML with the commit.
6. Never hide failing, skipped or unexecuted tests. Every skip and `@Ignore` is listed, with its reason, in `TESTING-GAPS.md`.
7. Never replace an integration test with mocks to make it pass.
8. When business logic changes, the rule (`BUSINESS-RULES.md`), its tests and its matrix row change in the same commit.
9. Use only the module's fakes, fixtures and builders; add new ones next to them and reuse them.
10. Document and justify every modification to an existing business-rule test in the commit message.
11. Get owner approval before intentionally changing an established requirement.
12. Run the affected modules' full test tasks before declaring a task done.
13. Keep backward compatibility of wire formats, stored data and APIs unless a breaking change is authorised; the golden fixtures
    enforce this.
14. No unrelated refactoring while writing tests.
15. Never edit CI to bypass a gate: no `continue-on-error`, no removed job, no lowered threshold without owner approval.
16. Flaky tests are fixed by deterministic synchronisation, never by retries, longer timeouts or `@Ignore`.
17. Coverage is never raised by excluding hand-written code or by tests without meaningful assertions.

### 7.2 What "done" means for test work

A new test is done only when **all** of these are true:
- It is named after the behaviour, and the rule ID is in the name or the KDoc.
- It follows Arrange-Act-Assert or Given-When-Then.
- It asserts observable outcomes: return values, persisted state, emitted events or frames, user-facing sentences from the
  strings or plan tables, and error codes.
- It is deterministic: a fixed seed, an injected clock, virtual time, and no reliance on test order.
- **It was seen to fail**: before the fix (a bug) or under a mutation (an existing rule). The evidence is in the stage report.
- It runs in the right source set: `commonTest` when the code is common.
- Its matrix row is updated, and `check_matrix.py` passes.
- The module's full suite is green.

### 7.3 Banned shortcuts (each one found reopens the stage)

- `assertTrue(true)`, an empty test, or a test whose only check is "no exception".
- `try { … } catch (e: Throwable) {}` inside a test, or `runCatching` that swallows the assertion.
- Asserting only that a fake or mock was called, without checking the resulting state or output.
- Copying the production formula into the test to compute the expected value. Use independent known values or properties.
- `Thread.sleep` or `delay` to wait for something, and timing assertions that depend on machine load.
- `@Ignore`, `assumeTrue(false)`, or skipping on CI without a recorded reason (§7.1 rule 6).
- Reformatting or rewriting working tests "while there".
- Snapshotting current behaviour as a requirement without labelling it `_characterised` (§4.3).
- Counting the same shared test twice in "tests added" without saying it runs on two targets.
- Reporting an estimate as a measurement.

### 7.4 Honesty in reports

Clearly separate:
- **verified**: it ran in this session, with numbers from the XML or a tool's output;
- **assumed**: what you believe but did not run;
- **recommended**: what should be done next.

"All tests pass" never means "the application is correct". Say what remains untested.

---

## 8. Owner decisions this plan needs

| ID | Question | Needed by | Default if unanswered |
|---|---|---|---|
| T-1 | Adopt the §2 tool set (Kotest-property, Turbine, Kover, PIT on the server modules; not MockK, Testcontainers or Espresso)? | Stage 2 commit beyond pilots | Pilots only; stop before the full rollout |
| T-2 | Coverage targets per module after the baseline | Stage 9 gate threshold | No-regression check only |
| T-3 | The CI job split and the nightly time | Stage 9 | Do not change CI; prepare the YAML for review only |
| T-4 | Push `feature/test-infrastructure` so CI runs? Who sets branch protection? | Stage 9 gate | No push; CI run recorded as not executed |
| T-5 | For each ambiguity in `BUSINESS-RULES.md` §Ambiguities: which behaviour is the requirement? | Stage 4, for those rules | Keep the behaviour and label it `_characterised` |
| T-6 | Do Stage 10 (micro-benchmarks) now? | Stage 10 | Skip; leave it in `TESTING-GAPS.md` |
| T-7 | Merge target when done (`feature/master-server`, `dev`, or wait) | After Stage 11 | Leave the branch unmerged |

---

## 9. Stage report (write one per stage, in `logs/progress.md` and in the reply to the owner)

```markdown
## <date> — TQ Stage <n>: <title> — PASS | PARTIAL | BLOCKED

### Gate
- [x]/[ ] each gate line, with evidence (file, command, numbers)

### Changed
- files, with one line each on why

### Tests
| Task | Tests | Failed | Errors | Skipped | Time | Source |
(from junit_summary.py, commit <hash>)

### New tests and their proof of failing
| Test | Rule | Red evidence (mutation or bug) |

### Bugs found
- ERROR-n: rule, symptom, fix commit, red→green evidence

### Dependencies added (Stage 2+)
- group:artifact:version — licence — why — verification-metadata entries

### Decisions needed
- exact questions (T-n)

### Not done / limits
- what, why, where it is recorded (TESTING-GAPS, TEST-BACKLOG ids)

### Next
- the first concrete step of the next stage
```

### Stage 1 Gate Report — 2026-12-13 — TQ Stage 1: Business-rule catalogue, traceability, and Stage-1 WRITTEN test verification — PASS

#### Gate
- [x] `python3 tools/testing/check_matrix.py` exits 0 (`rules: 156`, `matrix rows: 156`, `AMBIGUOUS 2, COVERED 154, NONE 0, WEAK 0, WRITTEN 0`, `check_matrix: OK`) and `python3 tools/testing/build_matrix.py --check` exits 0.
- [x] Every P0 rule is `COVERED` (including `MTEN-R-014` via `MasterBackupScriptContractTest`).
- [x] Every `WEAK` verdict for a P0 rule has a recorded mutation result (`SEC-R-001` was the only `WEAK` P0 rule; closed by `E2eFrameCodecTagBindingTest` and mutation-verified `E2eFrameCodec.aad() -> ByteArray(0)` failing 2/5; `0` `WEAK` rules remain). All 8 previously `WRITTEN` Stage-1 test files plus `MasterBackupScriptContractTest`, `SourceIdentityTest`, `GroupProofSessionsTest`, and `DesktopWholeFileIntegrityTest` compiled, passed, and caught their recorded mutations.
- [x] Ambiguities `A-1..A-4` are listed in `docs/testing/BUSINESS-RULES.md` §Ambiguities with owner questions (`T-5`).

#### Tests verified in this session (JUnit XML via `tools/testing/junit_summary.py`, Linux Temurin JDK 21)

| Task | Tests | Failed | Errors | Skipped | Time | Notes |
|---|---:|---:|---:|---:|---:|---|
| `:core:security:jvmTest` | 199 | 0 | 0 | 2 | 9.57s | +5 `E2eFrameCodecTagBindingTest`, +2 `HubFileKeyRedactionTest`; 2 Windows-only DPAPI skips (2 POSIX tests passed on Linux) |
| `:core:security:testAndroidHostTest` | 286 | 0 | 0 | 0 | 0.89s | +7 from `commonTest` |
| `:core:transfer:jvmTest` | 186 | 0 | 0 | 0 | 6.71s | +4 `FlashTransferCanRetryTest`, +7 `SourceIdentityTest` moved to `commonTest` |
| `:core:transfer:testAndroidHostTest` | 304 | 0 | 0 | 0 | 15.51s | +4 `FlashTransferCanRetryTest` (initial run green; post-move rerun hit pre-existing flake `ERROR-1159` in `ExternalSourcesAndInterceptorTest`, which passed alone in 20s) |
| `:core:engine:jvmTest` | 201 | 0 | 0 | 1 | 44.19s | +3 `FlashPathSanitizerPropertyTest`, +1 `ERROR-1158` regression; 1 Windows-only skip |
| `:core:engine:testAndroidHostTest` | 141 | 0 | 0 | 0 | 4.02s | +4 from `commonTest` |
| `:core:messaging:jvmTest` | 477 | 0 | 0 | 0 | 17.20s | +3 `GroupPolicyMemberLimitTest`; `GroupProofSessionsTest` moved to `commonTest` |
| `:core:messaging:testAndroidHostTest` | 766 | 0 | 0 | 0 | 6m 55.7s | +3 `GroupPolicyMemberLimitTest`, +13 `GroupProofSessionsTest` now running on Android host |
| `:core:enterprise:jvmTest` | 381 | 0 | 0 | 0 | 11.49s | Verifies `OrgJoinFlowTest` (`OJR-R-015` / A-4) locally |
| `:server:foundation:test` | 57 | 0 | 0 | 0 | 2.18s | +3 `CanonicalPathPropertyTest`, +3 `ClientAddressPropertyTest` |
| `:server:master:test` | 158 | 0 | 0 | 0 | 40.47s | +2 `MasterBackupScriptContractTest` (`MTEN-R-014`) + verifies `MTEN-R-015..017` locally |
| `:server:identity:test` | 73 | 0 | 0 | 0 | 7.71s | Verifies `OJR-R-014` (`pollDoesNotTakeTheAdvisoryWriteLock`) locally |
| `:server:admin:test` | 223 | 0 | 0 | 0 | 38.22s | Verifies `LOGO-R-005` (`LogoImageTest`) locally |
| `:server:test --tests *OrgJoinRoutesTest*` | 12 | 0 | 0 | 0 | 31.02s | Verifies `OJR-R-014` (`pollingAndCancelAreLimitedPerAddressAcrossDistinctIds`) locally |
| `:app:testDebugUnitTest` | 247 | 0 | 0 | 0 | 11.96s | +4 `BackupExclusionRulesTest` |
| `:desktop:jvmTest` | 392 | 1* | 0 | 5 | 3m 7.0s | +2 `DesktopWholeFileIntegrityTest` (`XFER-R-004`, 2/2 passed); 5 Linux skips; *1 pre-existing timing flake `ERROR-1160` (`FlashDesktopEngineTest`) passed alone in 63s |

#### New/verified tests and their proof of failing (mutation or real bug)

| Test | Rule(s) | Red evidence |
|---|---|---|
| `E2eFrameCodecTagBindingTest` | `SEC-R-001`, `SEC-R-002` | Mutation `E2eFrameCodec.aad() -> ByteArray(0)`: 2/5 failed |
| `HubFileKeyRedactionTest` | `SEC-R-004` | Mutation `HubFileKey.toString() -> encode()`: 2/2 failed |
| `FlashTransferCanRetryTest` | `XFER-R-012` | Mutation drop `state != FlashTransferState.Cancelled &&`: 2/4 failed |
| `FlashPathSanitizerPropertyTest` | `XFER-R-006` | Caught real bug **`ERROR-1158`** (`sanitizing is idempotent` failed on `" ___é_aux"` -> fixed red→green); mutation drop `:` from `ILLEGAL_CHARS_REGEX`: 2/3 failed |
| `GroupPolicyMemberLimitTest` | `GRP-R-013` | Mutation `minMembers..maxMembers` -> `minMembers..(maxMembers + 1)`: 1/3 failed |
| `CanonicalPathPropertyTest` | `HUB-R-007` | Mutation `".." -> out += decoded`: 2/3 failed |
| `ClientAddressPropertyTest` | `HUB-R-006` | Mutation `chain.asReversed()` -> `chain`: 2/3 failed |
| `BackupExclusionRulesTest` | `PERS-R-006` | Mutation delete `<exclude domain="sharedpref" path="." />` from `<device-transfer>`: 1/4 failed |
| `SourceIdentityTest` (`commonTest`) | `XFER-R-005` | Mutation `!storedPrefix.equals(...) -> false`: 1/7 failed on `:core:transfer:jvmTest` |
| `GroupProofSessionsTest` (`commonTest`) | `TRUST-R-009` | Mutation `(current?.failures ?: 0) < maxFailures -> true`: 1/13 failed on `:core:messaging:testAndroidHostTest` |
| `DesktopWholeFileIntegrityTest` | `XFER-R-004` | Mutation `wholeFile == WholeFileCheck.MISMATCH -> false` in `FlashInboundRouter.kt:741`: 1/2 failed |
| `MasterBackupScriptContractTest` | `MTEN-R-014` | Mutation remove `--exclude=./master.kek` from `tools/master-test-server/backup.sh`: 1/2 failed |

#### Bugs / flakes found
- **`ERROR-1158` (RESOLVED):** `FlashPathSanitizer.sanitizeRelativePath` was not idempotent when leading whitespace followed `/` or `..` (e.g. `"/ ___é_aux"`). Fixed by trimming each segment in `FlashPathSanitizer.kt` + regression test in `FlashPathSanitizerTest.kt`.
- **`ERROR-1159` (OPEN flake):** `ExternalSourcesAndInterceptorTest.attaching a source again replaces only that source and the old flow stops counting` timed out after 10 s under load during `:core:transfer:testAndroidHostTest`, then passed alone in 20 s.
- **`ERROR-1160` (OPEN flake):** `FlashDesktopEngineTest.a close that lands before the server binds does not leave the late bind behind` failed `the late bind is released by the boot's tail` during full `:desktop:jvmTest`, then passed alone in 63 s.

#### Dependencies added
- **None.** Stage 2 Task 1 version research is complete (`docs/testing/TESTING.md` §1); **stopped before adding any Gradle dependency pending owner decision `T-1`.**

#### Decisions needed
- **`T-1`:** Approve adding the Stage 2 pilot dependencies under strict `verification-metadata.xml` (Kover `0.9.9`, `io.kotest:kotest-property` `5.9.1` or `6.0.x` with stdlib `<= 2.2.10`, `app.cash.turbine:turbine` `1.2.1`, `info.solidsoft.pitest` `1.19.0+` on server modules only; not MockK, Testcontainers, or Espresso)?
- **`T-5` (`A-1..A-4`):** Owner answers for `BUSINESS-RULES.md` §Ambiguities `A-1` (`canRetry` on finished direct rows), `A-2` (console 400 vs 409 on 4th pin), `A-3` (`%3F`/`%23` in `CanonicalPath`), and `A-4` (confirm `dev`'s `ENROLL_LOST` change for `OJR-R-015`).

#### Not done / limits
- None for Stage 1 or host-only gaps. Stage 2 Gradle dependency pilots await owner decision `T-1`.

#### Next
- After owner approves `T-1`, run Stage 2 pilot spikes under strict `verification-metadata.xml` and write the Testing Frameworks ADR.

### Stage 2 Gate Report — 2026-12-28 — TQ Stage 2: Tooling trials — PARTIAL (T-1 open)

#### Gate
- [x] Each trial ran.
  - Kotest property: `RelayFrameCodecPropertyTest`, 1,000 generated cases per property, on JVM and Android host.
  - Turbine: `HubGroupPolicyMonitorFlowTest`, on JVM and Android host.
  - Kover: `core/transfer/build/reports/kover/report.xml`, lines 84.1% (2,966 of 3,527), branches 68.5%, JVM and Android host together. `server/identity/build/reports/kover/report.xml`, lines 49.1%, branches 31.1%; many of its classes are tested from `:server` and are not counted here.
  - PIT: `server/identity/build/reports/pitest/index.html`. First run 147 faults in 88 s. After tuning and new tests, all 51 faults in tested code are caught, with no false time-outs; 69 faults are in code this module does not test itself, 67 of them in `DelegationManager`.
- [x] No existing test count changed except by the added tests (`:core:enterprise` Android host 260 to 262, `:core:hub-protocol` Android host 148 to 150, `:server:identity` 73 to 78).
- [x] The `verification-metadata.xml` diff is additions only (496 lines, 122 artifacts).
- [x] `:app:assembleDebug` and `:desktop:compileKotlinJvm` build.

#### New tests and their proof of failing
| Test | Evidence |
|---|---|
| `RelayFrameCodecPropertyTest` | Failed when the codec changed one character, and when a piece could be cut inside a character. Both shrank to a short input. |
| `HubGroupPolicyMonitorFlowTest` | Both cases failed when the policy was no longer withdrawn before a new answer. |
| `BearerTokenStoreTest` (5 cases) and the longest-validity case in `DelegationIssuerTest` | Written for faults PIT showed were not caught; PIT now reports them caught. |

#### Bugs found
- `ERROR-1159`: the flaky transfer test had found a real lost update in the app. Fixed, with a test that forces the order.
- `ERROR-1160`: not reproduced in 35 targeted rounds. Still open; the assertion now names the sockets on the port.

#### Dependencies added
See ADR-410 for versions, licences and reasons.

#### Decisions needed
- **T-1:** adopt the four tools beyond the trial modules?
- **T-5:** A-1 to A-4 in `docs/testing/BUSINESS-RULES.md`.

#### Not done / limits
- The rules for sign-in tokens have tests now but no row in `BUSINESS-RULES.md`. That belongs to Stage 4.
- CI has not run with the new libraries yet, so their checksums are proven on this PC only.

#### Next
- After T-1: Stage 3, coverage for every module and a baseline file.

**Update 2026-12-30.** The owner accepted T-1 (all four tools, whole project) and all four proposals of T-5. A-1 to A-4 are closed in `docs/testing/BUSINESS-RULES.md`; 156 of 156 rules are COVERED.

### Stage 3 Gate Report — 2026-12-30 — TQ Stage 3: Coverage baseline — DONE (T-2 open)

#### Gate
- [x] The numbers come from Kover's XML. The script's total equals the total in the merged report: 87,006 of 151,411 lines (57.5%).
- [x] `tools/testing/coverage-baseline.json` is committed: 31 modules, with their own tests and with all tests.
- [x] `tools/testing/coverage.py check` passes on the real baseline. It fails when a baseline number is 0.6 or 1 point above the measurement, when a module is missing from the baseline, when a report is missing (`--all`) and when every report is stale.

#### How it is set up
- One block at the end of the root `build.gradle.kts`, applied only with `-Pcoverage`. An ordinary build does not know the coverage tasks.
- Left out: generated code (Room, serialization, Compose, Android and Hilt, with the reason beside each) and test helpers in `testFixtures`. No hand-written code. The script reports any measured file it cannot match to the repository; there is none.
- Numbers and commands: `docs/testing/TESTING.md` §6.

#### Test runs
- With hardware tests, 12,020 tests: 6 failed, 10 skipped. Four of the failures are the webcam cases known on this computer; two were faults in chat tests (`ERROR-1174`).
- After the fixes, with `CI=true`: 0 failed in every module.

#### Bugs found
- `ERROR-1173`: two faults in the hub relay client, found while tracing a failed CI run. Fixed, each with a test that failed on the old code.
- `ERROR-1174`: three chat tests that failed on a busy computer. Fixed.

#### Decision needed: T-2, coverage targets (proposal)
1. **No module may drop** by more than 0.5 points. This is the check that exists now; running it on GitHub is part of T-3.
2. **90% of lines in the code that keeps P0 rules**, reached during Stage 4. 14 of 28 packages are there and 10 more are above 80%. In the four large mixed packages, count the files that keep the rule and not the whole package.
3. **No percentage for screens.** They are half of the code and mostly drawing. Their behaviour is covered by rules, state tests and device checks.

#### Next
- Stage 4: rules that are not in the catalogue yet (hub sign-in tokens first), then the P0 packages below 90%.

### Stage 4 Gate Report — 2026-12-31 — TQ Stage 4: Rule gaps — DONE

#### Gate
- [x] All 152 P0 rules are COVERED, and so are the 116 P1 and 8 P2 rules.
- [x] Every new test has a recorded deliberate fault. Faults that no test noticed led to a stronger test, which then noticed them.
- [x] Every module's tests are green: 12,311 tests, 0 failed, 25 skipped.
- [x] Coverage did not drop in any module (`coverage.py check`). The first full run showed `:server:messaging` 0.6 points below its baseline. Two more measurements of the same code were above it: one path there is reached only in some runs (see `TESTING-GAPS.md`).
- [x] The matrix is current and `check_matrix.py` exits 0.

#### What was added
- 120 rules on top of 156, for every area that had none: hub sign-in, the app's side of the hub, connections, formats, calls, push-to-talk, radio and screen logic.

#### Bugs found and fixed
- Hub: `ERROR-1175` (a change during sign-in was missed), `ERROR-1186` (an error answer without its id). Both need the test server before any deployment (D-16).
- Connections and pairing: `ERROR-1173`, `1176`, `1178`, `1188`, `1189`.
- Messages and groups: `ERROR-1179`, `1184`, `1185`, `1190`.
- Group files: `ERROR-1180`, `1181`, `1190`.
- Transfers: `ERROR-1192` (Resume failed when the connection had been replaced during the pause).
- Radio and queues: `ERROR-1193` (data that arrived in the instant a wait ended was dropped), `ERROR-1194` (a radio frame handed over as the link ended could wait for ever).
- Tests only: `ERROR-1174`, `1177`, `1183`, `1191`, `1195`.

#### Not done / limits
- 128 older rules still have no deliberate fault (Stage 8).
- Screen rules test the logic behind the screens, not the pictures.
- No device checks; they are in `docs/testing/TEST-BACKLOG.md`.
- T-2 (coverage targets) is open. The proposal of the Stage 3 report stands.

#### Next
- Stage 5: what is left of parts working together. Then Stage 6.

---

## 10. Final report (Stage 11) must contain

- The project architecture assessment, in one page.
- The frameworks selected and rejected, with reasons (link the ADR).
- The files created and modified.
- The number of business rules identified, covered, weak, uncovered and ambiguous, per area.
- The tests added per category, the totals before and after (from the XML), the passed, failed and skipped tests, and those not
  executed (and why).
- Coverage before and after, per module and for the critical packages.
- The PIT mutation score per server module, and the `mutate.py` results.
- The bugs found (ERROR IDs) and the fixes.
- The remaining gaps, and the hardware or infrastructure limits (link the `TEST-BACKLOG` IDs).
- The exact command for every suite (copy of `TESTING.md` §Commands).
- A clear split of verified results, assumptions and recommendations.

## 11. Verifier checklist (for a second AI or the owner to check a stage)

1. Re-run the stage's test commands, and compare the counts with the report. A mismatch reopens the stage.
2. Pick 5 new tests at random:
   - read them against §7.2 and §7.3;
   - apply each one's recorded mutation;
   - confirm it fails;
   - restore the code.
3. Run `check_matrix.py`. Pick 5 matrix rows and confirm that the cited test really asserts the rule.
4. `git diff` the stage's commits for:
   - a removed or `@Ignore`d test;
   - a changed expected value without a reason;
   - a production-code change not tied to an ERROR;
   - a `continue-on-error`;
   - a lowered threshold;
   - an excluded hand-written class.
5. Check the `verification-metadata.xml` diff contains additions only, and that the stdlib is still 2.2.10 (`dependencyInsight`).
6. Confirm the source tree is unchanged after any mutation run (`git status` clean apart from the intended files).

## 12. Risks

| Risk | Mitigation |
|---|---|
| Kover or PIT incompatible with AGP 9.3.1 / KMP | Stage 2 spike; JVM-only fallback; JaCoCo fallback; record the gap |
| New tests make the gates slower and flakier under load | `-PincludeSlow`; no wall-clock assertions; keep `maxParallelForks` policy |
| Strict dependency verification blocks the build | §6.4 procedure; additions-only diff |
| Rules invented from docs that the code never had | Stage 1 requires file:line and opened tests; `check_matrix.py` |
| "Characterised" wrong behaviour hardens into a requirement | `_characterised` naming; owner questions (T-5) |
| Another agent building at the same time | Lock script; work on docs while waiting |
| A huge scope stalls half-done | Stage gates; commit per stage; an honest PARTIAL/BLOCKED is acceptable, a silent gap is not |

---

## 13. Launch prompt for the implementing AI (copy and paste)

> You are implementing `docs/plans/TESTING-INFRASTRUCTURE-PLAN.md` (stream TQ) in the Flash repository.
> - **Worktree:** `C:\Users\KaliOxygen\Downloads\Flash.worktrees\test-infra`
> - **Branch:** `feature/test-infrastructure`
>
> **Before anything else**, read in order:
> 1. that plan, in full;
> 2. `AGENTS.md` §1–§12 and §27–§36;
> 3. `logs/handoff.md`;
> 4. `docs/plans/IMPLEMENTER-EXPECTATIONS.md`.
>
> **How to work:**
> - Work **one stage at a time, starting at Stage 0**, and do not start a stage until the previous gate is met.
> - Run Gradle **only** through `tools\flash-gradle.cmd`, with the exact flags in §6.1, one build at a time.
> - Never touch the phone, `dist/`, secrets or other worktrees.
> - Do not push or merge.
> - Follow §7 exactly. Every new test must be shown to fail (a bug or a mutation) before it counts.
> - Quote test numbers only from the JUnit XML.
>
> **At the end of each stage:**
> - commit;
> - write the §9 stage report in `logs/progress.md`;
> - update `logs/handoff.md`;
> - give me the report and any `T-n` owner questions.
>
> **Then stop and wait for my go-ahead** before the next stage.
>
> If something in the plan is wrong about the code, the code wins: correct the plan in the same commit and tell me.
