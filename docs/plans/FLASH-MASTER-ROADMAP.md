# Flash master roadmap: encode once, master organisation list, internet calls

**Status (corrected 2026-12-18, review finding X-02):** PARTLY BUILT, nothing deployed. Stream M: M1 (server on PostgreSQL) is host-verified and not deployed to the test server ([`MASTER-MULTITENANT-PLAN.md`](MASTER-MULTITENANT-PLAN.md) §5.9); `server/master/` holds the master server and tenant runtimes. Stream C: the hub half (`server/calls/`: Cloudflare TURN and the SFU control plane, ADR-398) is in code; the client C3 stack is not wired into either host and `sfu1` is not advertised (see [`INTERNET-CALLS-CLOUDFLARE-PLAN.md`](INTERNET-CALLS-CLOUDFLARE-PLAN.md)). Stream E (encode once, ADR-393) is not built. Written 2026-12-07 from the owner's decisions in chat.

**Read first:** `AGENTS.md`, `logs/handoff.md`, [`IMPLEMENTER-EXPECTATIONS.md`](IMPLEMENTER-EXPECTATIONS.md) (what "done" means here) and `docs/plans/HUB-QUALITY-CONTRACT.md`. Both apply to every phase below. The bar they set is the minimum.

**The three plans this roadmap orders:**

| Stream | Plan | What it delivers |
|---|---|---|
| E | [`ENCODE-ONCE-PLAN.md`](ENCODE-ONCE-PLAN.md) | One hardware video encode per group call on Android, shared by every person watching |
| M | [`MASTER-MULTITENANT-PLAN.md`](MASTER-MULTITENANT-PLAN.md) | Postgres server, one master server hosting many organisations, a public organisation list in the app, request-to-join with admin approval, a simple tenant console |
| C | [`INTERNET-CALLS-CLOUDFLARE-PLAN.md`](INTERNET-CALLS-CLOUDFLARE-PLAN.md) | Cloudflare TURN for internet calls, then (after an owner decision) the Cloudflare group-call server (SFU) |

**Reference spec (owner-supplied, 2026-12-07):** [`reference/video-call-optimization-cloudflare-spec.md`](reference/video-call-optimization-cloudflare-spec.md). It was written without reading this repository. Where it disagrees with the code facts recorded in the plans, the plans win. Section 2 of `ENCODE-ONCE-PLAN.md` lists every such disagreement.

---

## 1. Owner decisions (2026-12-07). Do not re-ask these

| ID | Decision | Owner's words / source |
|---|---|---|
| D-1 | The master server is an **organisation list**. It is **not** an organisation itself. No user is ever a member of "the master". | "the master is and organization list not an org by it self" |
| D-2 | A phone (or desktop install) is in **one organisation at a time**. Joining another organisation requires leaving the current one first. | "one phone can be in one org at a time" |
| D-3 | The hub server uses **PostgreSQL** officially: one master database plus one database per organisation. Self-hosted hubs also run on Postgres, so there is one database engine (see P-5). | "we will be using postgress officialy and we can have multiple dbs abd then a master db"; Q3 "isnt post gress better for such a server" (answered yes, ADR-394) |
| D-4 | **Only the owner** creates organisations, from the master console. There is no public signup. | "only me from master console" |
| D-5 | Tenant (organisation) console login is **email or username plus password**. An authenticator code (TOTP) is **optional** per tenant admin. The **master console requires TOTP**; it cannot be turned off. | "the authenticator code should be optional but the master it isnt optional" |
| D-6 | An organisation appears in the app's organisation list **only when both switches are on**: one in the master console (owner) and one in the organisation's own console (tenant admin). | "there should be a setting to enable in master org and org it self" |
| D-7 | Video: build **"encode once" inside the app (way A, shared encoder)** first. Cloudflare comes after it. | "build a first then we add cloudflare after that" |
| D-8 | Cloudflare is the internet media provider: TURN first, then the SFU (group-call server). The SFU's encryption question is open (OD-2). | same message, plus the 2026-12-07 discussion |
| D-9 | The domain and the production server are **not decided**. Everything is tested first on a test deployment; the owner decides the domain and server afterwards. | "the domain and server it will run on is not decided yet and we have to test before" |
| D-10 | All invite links for master-hosted organisations live under the **master's URL**. Organisations "piggyback" on one deep-link domain. | "bake one deeplink to our master url then the other orgs can piggyback that for their invite links" |
| D-11 | A user who finds an organisation in the list sends a request. The organisation's admin sees the requests in their console and accepts them. Invite links keep working for master-hosted organisations too. | "the tenant should just send invite and see those who found it ... and accept them" |
| D-12 | A **self-hosted** server is never listed. People join it **only with an invite link**, as today. | "if u host ur own server you join using invite link" |
| D-13 | Master organisations get a **simplified console**. Removed: the phone proof (step-up) before big actions, including inviting an admin; the approver phone; mandatory TOTP; recovery codes and key screens. **Self-hosted servers keep today's strict console.** | "remove some feature like the extra verification when inviting an admin and some other security features"; answered by multiple choice on 2026-12-07 (all four removals; "Self-hosted keeps strict mode") |
| D-14 | Forgotten passwords are reset **by email**. The master operator can send a reset email and **change an admin's email**. Organisation admins can also change their own email (confirmed by link). | "i should be able to send forgot password request to their email or even change their email too" |
| D-15 | Push notifications **wait** (OD-1 closed: not now). | "the psuh notification should be on wait now" |
| D-16 | Everything is deployed to the **test server** and tested there before any formal deployment. | "we have to deploy on our test server and test right before doing a formal deployment" |
| D-17 | The master dashboard holds a **pool of Cloudflare accounts**. Each organisation gets a primary and an optional backup, used only on failure. Monthly usage shows per account and per organisation. | "the cloudflare monthly should show in the master dashboard and i should be able to add multiple cloudflare for each org"; option "Pool, one assigned per org" chosen 2026-12-07 |
| D-18 | Organisation admins add their **logo** during onboarding (and later in Settings). It shows in the app's organisation list. | "org logo can be added by org admin in onboarding" |
| D-19 | After M2, the server is **split into Gradle modules** with written dependency rules, so the modules can later be imported to build our own or a customer's backend. The server is **not** ported to Rust now (ADR-400). | "we should decide the server into modules after m2 ... can we import the modules or libraries later to build like our own backend etc or should we port everything now to rust" |

## 2. Design choices this roadmap makes (recommended; the owner may veto any)

Each is recorded as an ADR in `docs/decisions.md` (ADR-393..398). If the owner vetoes one, stop and rewrite the affected phases before coding.

| ID | Choice | Why | ADR |
|---|---|---|---|
| P-1 | Each organisation on the master is a **tenant runtime**: today's `HubServices`, unchanged, running inside the master JVM on loopback ports with its own Postgres database, data directory and keys. A front door in the master forwards `/o/<slug>/...` to it. | It reuses the whole hub server (about 23 500 lines of Kotlin in `server/src/main` on 2026-12-07) that are tested and security-reviewed, without adding a tenant column to every query. Each organisation's data is separated by its database, not by a `WHERE` clause. | ADR-395 |
| P-2 | **Custodial organisation root keys:** the master generates each organisation's P-256 root key, keeps it sealed in the master database under a key-encryption key file, and renews the hub delegation automatically. | It delivers D-4's one-click "create organisation" and ends delegation-expiry outages (ERROR-1136). Trade-off, stated in the ADR: the master operator can act as any organisation. | ADR-395 |
| P-3 | Tenant URLs are **path-based**: `https://<master>/o/<slug>`. There are no subdomains. | One domain, one TLS certificate, one Android App Links verification (D-10). | ADR-395 |
| P-4 | An accepted join request becomes a **one-time enrolment token bound to the requesting device's identity key**. The phone then runs the existing enrolment code unchanged. | The approval flow reuses the whole verified enrolment path, including proof of possession, chain checks and the root pin. | ADR-396 |
| P-5 | Postgres is the only server database for both master and self-hosted hubs. A one-shot `migrate-from-sqlite` command imports an existing 2.3.x hub. | One engine means one test matrix. | ADR-394 |
| P-6 | Tenant admins log in with their **email** (globally unique across the master). A username stays a display name. The master's `/console` page asks for the email and forwards to that organisation's console. | One login page for every organisation, as "simple login" asked. | ADR-397 |
| P-7 | The app ships the master's URL and the master's **listing signing key** (P-256 public key) as build configuration. A listing entry is signed by that key, so the app can pin the organisation's root from the list without a fingerprint comparison. | The app joins safely from the list. TLS alone would let a compromised proxy swap the root. | ADR-396 |
| P-8 | The shared encoder is Android-only. The desktop's `webrtc-java 0.19.0` has no Java encoder-factory hook (checked 2026-12-07: the jar has no `VideoEncoderFactory` class). The desktop keeps one encode per watcher until the SFU (C3) or a library upgrade. | No guessing about a native fork of webrtc-java. | ADR-393 |
| P-9 | Cloudflare TURN is added behind a **provider interface** in `CallIceService`. coturn stays possible. | The owner has not seen the bill yet, so a self-hosted fallback stays one config switch away. | ADR-398 |

## 3. Open decisions (blocking only where stated)

| ID | Question | Blocks | Default until answered |
|---|---|---|---|
| OD-1 | ~~Push notifications~~ **Answered 2026-12-07: wait (D-15).** | — | No push. Incoming hub calls ring only while the relay socket is alive (today's behaviour) |
| OD-2 | ~~Internet **group** calls through the Cloudflare SFU~~ **Answered 2026-12-13:** keep calls **end-to-end encrypted** (FrameCryptor, C3-E2EE required so Cloudflare never sees decrypted media) and keep the online group cap at **8** (matching LAN `MAX_VIDEO_PARTICIPANTS = 8` / `MAX_VOICE_PARTICIPANTS = 12`). | — | E2EE (C3-E2EE) + cap 8 |
| OD-3 | Domain and production server for the master | Phase M9 only | Test deployment only (M8) |
| OD-4 | What happens when a Cloudflare account reaches its monthly allowance: refuse new internet calls, go audio-only, or warn only? Usage is shown in the master dashboard either way (D-17). | Nothing; C2 ships warn-only | Warn-only (banner, audit, email) |
| OD-5 | ~~Organisation logos~~ **Answered 2026-12-07 (D-18):** uploaded by the organisation admin during onboarding. | — | — |
| OD-6 | Which SMTP provider (and sending address) for the master's emails? Any provider with SMTP works. | MAIL-* tests in M8 | Mail disabled; links shown to the operator instead |
| OD-7 | Publish the server modules for outside use (JitPack/Maven), and under which licence terms? | Nothing; M2b only makes them publishable | Not published |

## 4. Order and dependencies

```text
E0 baseline ─► E1 policy ─► E2 Android encoder ─► E3 device gate ─► E4 default on
                                                                    │
M0 inventory ─► M1 Postgres ─► M2 base path ─► M2b modules ─► M3 master ─► M4 listing ─► M5 join requests
                                                     │                          │
                                                     └──► M6 simple console ◄───┘
                                                                    │
                                              M7 app (list, request, first run) ─► M8 TEST-SERVER GATE (D-16) ─► M9 production (OD-3)

C0 Cloudflare account (owner) ─► C1 Cloudflare TURN + account pool ─► C2 usage in master dashboard ─► C3 SFU (OD-2) ─► test-server gate     C4 push: ON HOLD (D-15)
```

- **Streams E and M are independent.** E touches `core/calling` (Android source set) and the settings UI. M touches `server/`, `core/hub-protocol`, `core/enterprise` and new UI. They may run in parallel in separate worktrees (`AGENTS.md` §36: one Gradle build at a time, through the lock script).
- **C1 must wait for E4 (D-7: "after that").** Technically C1 does not depend on M. In master mode its configuration lives on the master (M3), so if M3 already exists when C1 starts, C1 adds the master wiring in the same phase; otherwise C1 wires standalone mode only and M3 picks it up.
- **The order inside each stream is strict.** Do not start a phase before the previous phase's exit criteria are met and recorded.

## 5. Rules for every phase (in addition to the quality contract)

1. **Before code: write the explain-back** (quality contract §2) into the plan's Implementation log. It must list every file you will touch, found by reading the code, not taken from this plan. This plan's file references were checked on 2026-12-07. If one is wrong when you start, record the difference in the log and correct the plan in the same commit.
2. **Gradle only through the lock script**, from the worktree root: `tools\flash-gradle.cmd <args> --no-daemon --max-workers=4`. Exit code 75 means another agent is building: wait.
3. **Devices:** do not touch a connected phone unless the owner named you for a device session. Never uninstall or clear the app. Use `adb install -r` only.
4. **New dependencies are on the stop-and-ask list,** except the ones a phase names explicitly. A named dependency's version must still be the current stable release, checked on the official site on the day, and added to `gradle/libs.versions.toml` **and** `gradle/verification-metadata.xml`. Follow how the last dependency was added: `git log -p -S hikaricp -- gradle/verification-metadata.xml gradle/libs.versions.toml`.
5. **Wire changes:** every new route goes into `docs/protocol-routes.txt` (checked by `RouteTableContractTest`) and `docs/protocol.md`. Every new frame or DTO gets a golden vector test and malformed-input tests.
6. **Strings:** every user-visible sentence is in the plan's string tables. A sentence you need that is missing is added to the table in the same commit (quality contract §5.10).
7. **Probes:** a new log namespace is registered in `docs/testing/PROBES.md` before it is emitted.
8. **Records each phase:** `logs/progress.md`, `logs/handoff.md`, ADR amendments in `docs/decisions.md`, `logs/errors.md` for defects, `logs/experiments.md` for measurements (next free EXP id on 2026-12-07: **EXP-148**), and `docs/testing/TEST-BACKLOG.md` for every test not yet run (section "2026-12-07 — Master roadmap").
9. **Commits:** one focused commit per phase step, Conventional Commits style: `feat(calling): ...`, `feat(server): ...`, `docs(plans): ...`. Never commit `keystore.properties`, signing keys, the master KEK, any `.pk8`, or Cloudflare tokens. Never push unless the owner asks.
10. **Test server before production (D-16):** no server change is formally deployed before it ran on the test server and its tests passed there (IMPLEMENTER-EXPECTATIONS §6).
11. **Shared logs with someone else's uncommitted edits:** stage HEAD plus your own hunks only (`git hash-object -w --no-filters` + `git update-index --cacheinfo`). Never commit another session's hunks.

## 6. Phase index

| Phase | Plan section | One-line goal | Device / manual tests |
|---|---|---|---|
| E0 | ENCODE-ONCE §5 | Measure today's group-call encoders, CPU and heat on real phones | SHENC-01 |
| E1 | ENCODE-ONCE §6 | Pure, JVM-tested policy for sharing an encoder | none (host only) |
| E2 | ENCODE-ONCE §7 | Android shared encoder factory behind a runtime flag (default off) | SHENC-02..05 |
| E3 | ENCODE-ONCE §8 | Device gate: prove fewer encodes, no broken video, lower CPU | SHENC-06..08 |
| E4 | ENCODE-ONCE §9 | Default on; decide on raising send caps; screen share | SHENC-09..10 |
| M0 | MASTER §4 | Inventories (SQL, singletons, URL builders), no product code | none |
| M1 | MASTER §5 | Server on Postgres (standalone), SQLite import | PGSQL-01..04 |
| M2 | MASTER §6 | Hub works under a base path; app path-aware | MTEN-01..03 |
| M2b | MASTER §6b | Split `:server` into 9 modules (foundation, identity, directory, messaging, calls, announcements, files, admin, runtime) with a boundary test; no behaviour change | SRVMOD-01 |
| M3 | MASTER §7 | Master service, tenant runtimes, front door, master console, create organisation | MTEN-04..09 |
| M4 | MASTER §8 | Signed organisation list, the two listing switches | MDIR-01, MDIR-03..04 |
| M5 | MASTER §9 | Request to join, accept or reject, bound enrolment token | OJR-01..08 |
| M6 | MASTER §10 | Simple tenant console (D-13 removals), email reset and email change (D-14), logo upload (D-18) | CONS-01..10, MAIL-01..08, LOGO-01..04 |
| M7 | MASTER §11 | App: first-run chooser, organisation list, request flow, one organisation at a time | MDIR-02, OJR-09..16 |
| M8 | MASTER §12 | **Gate:** deploy on the test server, run every Stream M test there, 50-organisation load, backups, runbook; the owner signs off | MTEN-10..14 + every M test |
| M9 | MASTER §13 | Production domain and server (OD-3) | MTEN-15 |
| C0 | CLOUDFLARE §3 | Owner creates the Cloudflare account and keys | none |
| C1 | CLOUDFLARE §4 | Cloudflare TURN provider; master account pool, one TURN key per organisation, backup failover | CFTURN-01..06, CFACC-01..06 |
| C2 | CLOUDFLARE §5 | Monthly usage from Cloudflare analytics in the master dashboard; warnings | CFTURN-07..08, CFACC-07..08 |
| C3 | CLOUDFLARE §6 | SFU for internet group calls (needs OD-2) | CFSFU-01..10 |
| C4 | CLOUDFLARE §7 | Push wake-up for calls: **on hold** (D-15) | none |

## 7. Implementation log

(Each phase appends its explain-back and its phase report here or in its own plan's log, as the quality contract §7 template says.)
