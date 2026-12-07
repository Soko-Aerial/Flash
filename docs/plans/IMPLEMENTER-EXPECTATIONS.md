# What the owner expects from whoever implements these plans

**Written:** 2026-12-07, at the owner's request: *"create a md for expectations so the implementers dont do a half baked work"*.

**Applies to:**
- [`FLASH-MASTER-ROADMAP.md`](FLASH-MASTER-ROADMAP.md) and its three plans: [`ENCODE-ONCE-PLAN.md`](ENCODE-ONCE-PLAN.md), [`MASTER-MULTITENANT-PLAN.md`](MASTER-MULTITENANT-PLAN.md) and [`INTERNET-CALLS-CLOUDFLARE-PLAN.md`](INTERNET-CALLS-CLOUDFLARE-PLAN.md);
- every later plan that links here.

**Relation to the quality contract:** [`HUB-QUALITY-CONTRACT.md`](HUB-QUALITY-CONTRACT.md) still applies in full: explain-back, the 12 categories, evidence rules, banned shortcuts, adversarial review and phase report. This file adds what "finished" means **for a feature a person will use**. Where the two differ, the stricter one wins.

Read this file **before** the first line of code of every phase, and again before you write the phase report.

---

## 1. The one rule

> **A feature is done when a real person can use it from start to finish, on every surface it belongs to, including when things go wrong. It must have been tested on the test server and recorded so the next person can continue.**

Anything less is *half-baked*. Half-baked work is worse than no work: it looks finished, so nobody fixes it. If you cannot finish, **stop and say exactly what is missing** (§8). An honest "not done" is always accepted; a hidden gap never is.

## 2. "Done" for each kind of work

| Kind of work | Done means **all** of these |
|---|---|
| **A server route** | <ul><li>It exists, is validated, authorised and rate-limited.</li><li>Errors use the standard error body.</li><li>It is listed in `docs/protocol-routes.txt` and `docs/protocol.md`.</li><li>Its tests cover success, boundary, failure, hostile input and wrong role.</li><li>**The UI that calls it exists and is wired.** A route nobody can reach from a screen is not a feature.</li></ul> |
| **A console screen** (master or tenant) | <ul><li>Every button calls a real route and handles its errors with the plan's sentences.</li><li>It has loading, empty and error states, and the stale state where data can be old.</li><li>It works at 1440, 768 and 390 px, in light and dark.</li><li>It is keyboard usable and labelled for screen readers.</li><li>It has Node tests in the existing style.</li><li>Screenshots are in `docs/testing/measurements/<date>-<area>/`.</li><li>No "coming soon", no disabled placeholders, no fake numbers.</li></ul> |
| **An app screen** | <ul><li>It works on **Android and desktop**, because shared UI goes in `:ui:chat`.</li><li>It follows §34 of `AGENTS.md`: a component doc at DESIGNED before code.</li><li>Every state (loading, empty, offline, error, stale, success) has the plan's sentence.</li><li>It meets the 48 dp touch target, works with TalkBack/Narrator labels and at 200 % font, in dark mode, with reduced motion, and with long names.</li><li>Process death in the middle of the flow resumes correctly.</li><li>Host tests pass, and the device tests are in the backlog.</li></ul> |
| **A setting or switch** | <ul><li>Its server-side effect is enforced on the server, not only hidden in the UI.</li><li>It is persisted, and survives a restart (tested).</li><li>Its help text says what it does and what the risk is.</li><li>Changing it is audited.</li></ul> |
| **An email** | <ul><li>It is sent through the outbox, with retry, real SMTP and its template.</li><li>The masked address is in the log; the link never is.</li><li>The disabled-mail path shows the link to the operator.</li><li>A real email was received on the test server (owner's mailbox) and its screenshot is attached to the report.</li></ul> |
| **A removal** (D-13) | <ul><li>Removed for the profile it applies to, **on the server** (routes answer 404 or are skipped), in the UI, in the strings, in the docs and in help text.</li><li>Tests prove both that it is gone in SIMPLE **and** still works unchanged in FULL.</li><li>Nothing dead is left reachable.</li></ul> |
| **A database change** | <ul><li>Migrations are idempotent.</li><li>Upgrade from the previous version with real data is tested.</li><li>Every new query has an index or a written reason why not.</li><li>Backup and restore still work (M8 drill).</li></ul> |
| **An integration with an outside service** (Cloudflare, SMTP) | <ul><li>The request and response shapes were verified against the provider's current docs on the day. The URL and date are recorded in the ADR.</li><li>The parser is tested against a recorded real response, stored as a fixture with secrets removed.</li><li>Every failure (timeout, 4xx, 5xx, malformed response) has a defined, visible result.</li><li>The secret is never in the repo, the logs, the probes or an error message (log-capture test).</li></ul> |
| **A video or call change** | <ul><li>Host tests pass.</li><li>The flag defaults stay as the plan says.</li><li>Before and after numbers are measured on real phones (EXP entry), not estimated.</li><li>No quality was lowered to make a number look better.</li></ul> |
| **A deployment** | <ul><li>Runbook steps were written first and then followed exactly. The runbook was corrected wherever reality differed.</li><li>A rollback exists and was tried once.</li><li>A health check passed, and the tests of §6 passed on the test server.</li></ul> |

## 3. What counts as half-baked (each one found is a defect, reopen the phase)

These are the shortcuts the owner has seen before. The verifier looks for every one of them.

1. **Server without UI, or UI without server.** For example, a join-request route with no Requests page, or a logo upload box that saves nowhere.
2. **One host only.** It works on Android, but the desktop shows nothing or crashes. Or it works in master mode, but standalone is broken (or the reverse).
3. **Happy path only.** No handling for SMTP down, Cloudflare 401, Postgres restart, a phone offline at the moment of acceptance, a duplicate request, an expired link, or a second admin editing at the same time.
4. **Silent failure.** An error is swallowed, a spinner turns forever, a button does nothing, a toast says "Error" with no reason, or the log says "failed" with no code.
5. **Placeholders:** "Coming soon", lorem ipsum, mock or sample data in production code, a hard-coded test URL, a fake usage number, a TODO comment, a stub returning `true`.
6. **Flags left wrong:** a debug override reachable in release, a feature flag left on "for testing", a FULL-only protection disabled in FULL by mistake.
7. **Tests that prove nothing:** tests that would still pass if the feature were deleted, assert only "not null", or are skipped, ignored or weakened to go green. A test changed to match buggy output.
8. **Wrong or invented facts:**
   - a Cloudflare field name, an Android API, a library method or a permission name taken from memory instead of read from the source or the docs;
   - a number in a report that nobody measured.
9. **Partial removals:** step-up removed from the route but the console still asks for the phone, or the approver page still in the menu.
10. **Strings invented on the spot,** not from the plan's tables (add them to the table in the same commit if one is missing).
11. **Docs and logs skipped:** protocol, routes, security (with residual risk), ADR status, progress, handoff, backlog, probes and AGENTS §29 are part of the work, not a follow-up.
12. **"Works on my machine":** a feature declared done without running on the test server (§6).
13. **Leftovers:** debug logging of bodies or tokens, temporary files, unused classes, commented-out code, a dependency added and no longer used.
14. **Unasked scope:** an unrelated refactor, a redesign the plan did not ask for, or a new dependency not named by the plan.

## 4. Completion checklists per stream

A stream is not finished until every line is ticked **with evidence**: a path, a test name, pasted output or a screenshot.

### Stream E (encode once)

- [ ] EXP-148 baseline exists with real device numbers.
- [ ] Policy tests (19) and Android host tests (11) are green on both test tasks.
- [ ] Flag default off until E3. The probe `call.sharedenc` is registered.
- [ ] E3 gate table filled with measured numbers. EXP-149 written. ADR-393 status set.
- [ ] Every fallback tested: weak leg, simulcast, init failure, a codec not offered, 20 join/leave cycles with no leaked encoder.
- [ ] The desktop is not regressed: its calls were tested in the same sessions.

### Stream M (master)

- [ ] `:server:test` green on Postgres with no skipped test, run time recorded. `migrate-from-sqlite` tested on a copy of real data.
- [ ] Two organisations run on one master, each with:
  - its own database role (cross-access refused);
  - enrolment, relay, chat, calls, announcements and files working **through the front door**.
- [ ] Master console: create (with Retry/Discard), suspend, resume, restart, the listing switch, admins (reset email, change email, remove authenticator, unlock), mail outbox, audit. All of it works.
- [ ] Tenant SIMPLE console:
  - the four D-13 removals are enforced on the server, with FULL unchanged (tests both ways);
  - forgot password, email change and add/remove admin all work **by real email**;
  - logo upload works with every rejection case;
  - join requests can be accepted and rejected.
- [ ] App, on Android **and** desktop:
  - first-run chooser and organisation list with logos;
  - request, pending, accept → enrolled automatically, reject with a reason, expiry, cancel;
  - the one-organisation rule;
  - invite link vs pending request;
  - process death while pending;
  - the background poll on Android.
- [ ] Signed list: a tampered entry is dropped (tested). A tampered logo is not shown (tested).
- [ ] M8 gate (§6) passed and signed off by the owner. Backup **restore** drill done once.

### Stream C (Cloudflare)

- [ ] Endpoint shapes, token permission names and the GraphQL query text are verified against the current docs and recorded in ADR-398.
- [ ] Coturn output byte-identical (golden test). Cloudflare parser tested on recorded fixtures.
- [ ] Account pool:
  - add (verified with a throwaway key), edit, disable rules;
  - one TURN key per organisation, with create-new-then-delete-old order and the orphan reconcile job;
  - backup failover and return to primary.
- [ ] Usage per account and per organisation shown in the master dashboard from Cloudflare's analytics. Warning once per month (banner, audit, email).
- [ ] CFTURN and CFACC tests passed on the test server with real calls on mobile data.
- [ ] No token in any log line (log-capture tests).

## 5. Evidence the report must contain

- **Test commands:** every one run, with its last lines: number of tests, 0 failures. Use the lock script (`tools\flash-gradle.cmd`).
- **Screenshots:** every new or changed screen, Android and desktop, light and dark. Every console page at the three widths.
- **Device and test-server results:** recorded in `docs/testing/TEST-BACKLOG.md` with date, commit and devices. Only the owner marks a device test PASS; you record what you observed.
- **Mutation checks:** for every security rule, what you broke and which test failed (quality contract §4).
- **The adversarial review:** at least ten specific findings (quality contract §6).
- **"Not done":** a list, or a justified "none". This must match the handoff and the backlog.

## 6. The test-server rule (owner decision D-16)

The owner: *"we have to deploy on our test server and test right before doing a formal deployment"*.

1. **Every server change is deployed to the test server before it counts as done.** The test server is `myserver`; see `logs/handoff.md` for access and state.
2. **Never disturb what already runs there.** The existing test Hub (`~/flash-hub`) serves enrolled devices.
   - New services get their own compose project, network, volumes, ports and tunnel.
   - Before touching anything that exists, take a backup and write its path in the handoff.
3. **Write the deploy steps and the rollback in the deployment doc first.** Then follow them exactly, and correct the doc where reality differed.
4. **Deployment checks:** the health check passes and the log shows no errors on start. Then run the plan's device and console tests there with the owner. Record each result.
5. **A FAIL** gets an `ERROR-NNN` entry, a fix, a redeploy, and a rerun of that test **and** its area's other tests.
6. **Formal (production) deployment happens only after** the owner signs off on the test-server results, and only once OD-3 (domain and server) is answered.
7. **Secrets** (KEK, listing key, database password, SMTP password, Cloudflare tokens) are created on the server and never copied into the repo, the logs or a chat message. The handoff names paths only.

## 7. Stop and ask the owner (do not decide these alone)

- A new dependency the plan does not name.
- Any change to FULL (self-hosted) console behaviour.
- Any further removal of a security feature beyond D-13's four.
- Anything that changes the wire format for existing clients, or breaks old clients.
- A measured result that misses a plan target (report the number; do not lower quality to hit it).
- Spending money: a paid Cloudflare plan, a paid SMTP plan, a new server.
- Touching the production master, or any server other than the test server.
- The open decisions: OD-2 (SFU encryption and cap), OD-3 (domain/server), OD-4 (behaviour at the Cloudflare limit), OD-6 (SMTP provider).

Ask once, clearly, with the options and your recommendation. Meanwhile, keep working on what is not blocked.

## 8. When you cannot finish in this session

You may stop mid-phase. You may not **pretend** you didn't. Before you stop:

1. Commit only code that builds and whose tests pass. Unfinished code stays on a branch with a clear name, never merged.
2. Write in the plan's Implementation log exactly where you stopped: what works, what is half-built, and the next three concrete steps.
3. Update `logs/handoff.md` and `logs/progress.md`, and add every owed test to the backlog.
4. Never write "done", "complete" or "working" for something with a known gap. Write "built, not wired to X" or "server side only; console page missing".

## 9. How the owner will judge the work

The owner will:
- open the console and the app and **use** the feature like a customer would;
- turn the network off halfway, enter wrong data, use a second device, restart the server;
- read the report against this file.

A second AI will re-run your commands, grep for §3's patterns and the quality contract's banned shortcuts, and spot-check claims against the code. Write every sentence of your report as if it will be checked, because it will be.
