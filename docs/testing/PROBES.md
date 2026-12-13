# Evidence probes and the log export header

Status: step 1 + first probe set built 2026-10-06 (ADR-087). Unit-tested; not yet read against a real device log.

## Why

The owner develops feature-first and tests later (AGENTS.md section 35). A device test is only useful if the log of the run can
answer "did it pass, and if not, why". ERROR-117 could not be settled from four real logs because they did not say which peers
were paired, which advertised `sw1`, how far the clocks were apart, or what kind of message a drop was. Probes make those facts
part of every log, so a log taken during normal use is evidence for the tests in `TEST-BACKLOG.md`.

## What a probe is

One log line under the tag `PROBE`, written by `FlashProbe.emit(name, "key" to value, ...)` (`core:common`, `logging` package):

```text
12-09 14:03:11.482 I/PROBE: group.msg.in group=g2-ab12c from=dev-b signed=true skewMs=2917 stored=true
```

Rules (AGENTS.md section 24 applies in full):

- Emitted when state **changes** (a session comes up, a frame is accepted or refused, a file is fanned out). Never per chunk,
  per frame or per tick.
- Values are ids shortened with `FlashProbe.short` (first 8 chars), counts, booleans, enums and **reason codes**. Never a key,
  secret, fingerprint, invite link, file name, file path or message text. `FlashProbe.sanitize` keeps a value on one line, no
  spaces, at most 80 characters; the file sink's `redact()` is a second line of defence, not permission.
- A refusal always carries `reason=<code>` from the table below, so "dropped" is never ambiguous.
- `skewMs` = the author's `sentAt` minus this device's clock at receipt. Positive: the author's clock is ahead.
- `FlashProbe.emit` never throws.

## Wave 4 API and snapshot contract — reviewed 2026-11-01 (ADR-310/311)

The existing vararg `emit(name, "key" to value, ...)` API and event vocabulary remain. Flat overloads for zero through
eight fields avoid Pair/vararg-array construction only at callers using those overloads. Direct append preserves field
spelling/order and sanitizer output: null/empty becomes `-`, whitespace/ISO controls become `_`, and a value is bounded
to 80 UTF-16 characters. Builders, output Strings, boxing and arbitrary `toString()` may still allocate. The original
sanitizer was already a character loop, not a regex. No broad production caller migration or FPS benefit is established.

`setHeaderFields` copies list membership; an export captures one reference and cannot mix replaced lists mid-format
(ERROR-955). Values are not deep-copied. `FlashLog` keeps eager String overloads and adds INFO-default process-wide
filtering plus inline lambdas: disabled bodies are not evaluated, but eager arguments remain eager. The optional tag
parameter does not implement per-tag filtering. Never change event names/fields to make tests pass.

Ordinary file-log calls can enqueue raw bounded records; redaction before persistence is defence in depth, not permission
to log secrets. Explicit flush/crash/export may block. Flush accounts for already-dequeued entries (ERROR-956); queue
overflow/storage failure/forced termination still preclude durable delivery. Gzip is a developer API with no app caller;
normal Android Share logs remains text/plain `.txt`. `PERF-K01`/`PERF-K03` are TODO; host tests verify byte/snapshot/
flush contracts, not device logging latency, compression, wear or frame rate.

## Session header and snapshot (export)

**Android:** Settings, "Export logs" writes, after the first `Flash log export; ...` line, a block built by
`FlashLogContext` (`app/.../debug/FlashLogContext.kt`) at the moment of export:

| Line | Fields |
|---|---|
| `session.header` | `exportAtMs` (device clock, pins the log timestamps), `app`, `build`, `os`, `api`, `device`, `local` (this device's short id), `tzOffsetMin`, `processUptimeMs`, `swarm` (the switch) |
| `snapshot.sessions` | `count` of live sessions, `paired` count of paired peers |
| `snapshot.session` | one per live session: `peer`, `paired`, `features` (comma list, `-` when none advertised) |
| `snapshot.groups` | `count` |
| `snapshot.group` | `group`, `proto` (`v2` / `legacy`), `me` (this device's role), `members`, `online`, `vouched` |
| `snapshot.member` | one per other member: `group`, `member`, `role`, `paired`, `vouched`, `online`, `session` (a live session exists) |
| `session.snapshot.failed` | `error`; the snapshot threw, the header above it is still valid |

**Desktop:** the log is `~/.flash/desktop.log` (overwritten each launch). It gets `session.header` (`app=desktop`, `os`, `java`,
`local`, `tzOffsetMin`) when the engine starts. No snapshot on desktop yet (no export action exists there).

## Event vocabulary

| Probe | Emitted by | When | Fields |
|---|---|---|---|
| `session.up` | `WsFlashNetwork`, `JvmWsFlashNetwork` | a session is admitted to the registry | `peer`, `dir` (`in`/`out`), `features`, `adopted` (it replaced a glare incumbent) |
| `session.down` | same | a session ended | `peer`, `dir`, `reason` (the close reason text) |
| `group.msg.out` | `RealFlashChatRepository.sendGroupText` | a group text was stored and queued | `group`, `recipients`, `signed` |
| `group.msg.not_sent` | same | nothing was queued | `group`, `reason=no_other_active_member` |
| `group.msg.in` | `...handleGroupFrame` Message | a live group message was accepted | `group`, `from`, `signed`, `skewMs`, `stored` (false = duplicate) |
| `group.msg.drop` | same | a live group message was refused | `group`, `from`, `reason`, `skewMs` |
| `group.media.out` | `beginGroupAttachment` | a group file row was created | `group`, `swarm`, `recipients`, `activeMembers`, `notAnnounced`, `signed` |
| `group.media.in` | GroupMedia | a whole-file offer was parked for the transfer layer | `group`, `from`, `kind` (`whole_file` or `swarm_offer_unusable_parked_as_file`), `skewMs` |
| `group.media.drop` | GroupMedia | a file offer was refused | `group`, `from`, `reason`, `swarm`, `skewMs` |
| `swarm.offer.in` | GroupMedia | a verified swarm offer was accepted | `group`, `from`, `via=live`, `paired`, `skewMs` |
| `swarm.offer.ignored` | GroupMedia | an unpaired sender's offer could not be used | `group`, `from`, `via=live`, `reason` |
| `swarm.piece.timeout` | `TransferScheduler.checkTimeouts` | a requested piece was not answered before its timeout (it used to vanish from the in-flight map without a trace) | `transfer`, `peer`, `piece`, `elapsedMs`, `speedBps` |
| `swarm.sched.stall` | `TransferScheduler` | the request window stayed full past the probe interval, so the scheduler had nothing to ask for | `transfer`, `reason=window_full`, `inFlightBytes`, `budgetBytes`, `piecesDone`, `totalPieces`, `peers` |
| `swarm.recv.wasted` | `TransferScheduler` | a piece arrived that was already held and had to be discarded (duplicate bytes on the air) | `transfer`, `peer`, `piece`, `wastedBytes`, `receivedBytes` |
| `swarm.send.dropped` | `SwarmDriver.enqueueSend` | a **piece** frame was dropped because a peer's bounded queue was full (emitted on the first drop and every 50th; control frames are never dropped) | `peer`, `type=piece`, `dropped`, `deferred` |
| `group.file.fanout` | `GroupFileSender.send` | once per file sent to a group | `group`, `members`, `swarmable`, `swarmOffers`, `wholeFiles`, `notReached`, `noFeatures` |
| `group.sync.in` | `handleSyncPush` | a catch-up message was accepted | `group`, `relay`, `author`, `kind` (`text`, `swarm_offer`, `offer_kept_swarm_off_here`, `offer_unused_unsigned`), `signed`, `skewMs` |
| `group.sync.drop` | `handleSyncPush` | a catch-up message was refused | `group`, `from` (the relay), `reason`, `skewMs`, optional `author`, `hasOffer` |
| `group.catchup.request` | `requestGroupCatchUp` | a bootstrap catch-up request went out | `group`, `to` (members asked), `why` |
| `swarm.offer.shown` | `SwarmRowProbes` (swarm driver) | a group file offer became a row on a receiver | `transfer`, `bytes` |
| `swarm.accepted` | same | the receiver's row left the offer state (a person tapped Accept, or auto-accept) | `transfer`, `afterOfferMs` (how long the offer waited for a person) |
| `swarm.first_byte` | same | the first byte of an accepted file arrived | `transfer`, `sinceAcceptMs` (the start delay the app itself adds) |
| `swarm.recv.done` | same | a receiver finished and verified the file | `transfer`, `bytes`, `sinceAcceptMs`, `avgKBps` |
| `swarm.member.first` | same | sender side: a member's holding first grew | `transfer`, `member`, `sinceSendMs` |
| `swarm.member.done` | same | sender side: a member announced the whole file | `transfer`, `member`, `sinceSendMs`, `done` (members done so far), `seen` (members listed) |
| `hubfile.upload` | `HubFileTransfers` (`:core:enterprise`, hub files P2) | an upload run starts, resumes, restarts after the hub lost it, is cancelled, and when it ends | `step` (`start`, `resume`, `restart`, `cancel`, `done`, `interrupted`, `failed`), `id` (first 8 characters of the file id), `chunks` (`done/total`), `reason` (the `HubFileError` name, never a sentence or a key) |
| `hubfile.download` | same | a download run starts, resumes, re-fetches after a failed whole-file check, is discarded, and when it ends | `step` (`start`, `resume`, `refetch`, `discard`, `done`, `interrupted`, `failed`), `id`, `chunks`, `reason` |
| `hubfile.send.claimed` | `HubFileBinding` (`:core:engine`, hub files P3) | a 1:1 send with no direct path is taken by the hub path | `id` (first 8 characters of the file id, the same `id` as `hubfile.upload`), `peer` (8), `bytes`, `outcome` (`upload`, or `refused` when the row starts Failed: no sealing key, too large, an older hub) |
| `hubfile.ticket.queued` | `HubFileMessages` (`:core:messaging`) | the upload finished and the message exists: the sealed ticket goes into the outbox (exactly once per file) | `id` |
| `hubfile.ticket.in` | same | a sealed ticket from its author is stored as a received file | `id`, `from` (8), `fresh` (false for a duplicate), `expired` (true when the file had already left the hub) |
| `hubfile.ticket.dropped` | same | an outgoing file's ticket is given up: the upload failed or was cancelled, the ticket cannot be built, the file expired on the hub, or the 8-day hub outbox budget ran out | `id`, `reason` (the row state in lower case: `failed`, `cancelled`, `queued`, …) |
| `hubfile.group.drop` | `RealFlashChatRepository` (`:core:messaging`, hub files P4) | a group file ticket is refused before it is stored | `group` (8), `from` (8), `reason` (`not_linked`, `sender_not_allowed`, `bad_signature`), `skewMs` |
| `hubfile.rows.pruned` | `HubFileBinding` | at start, finished rows nothing shows any more (and tickets whose file left the hub) were removed | `count` |
| `hubfile.receive.done` | `HubFileBinding` | a received file is verified and moved to the received folder | `id`, `bytes` |
| `hubfile.cancel` | same | the person cancelled a hub file (either direction) | `id`, `direction` (`out`, `in`) |
| `radio.link.up` | `KissTncDriver` (`:core:network`, radio spike, BT-00) | the byte link to the TNC opened | `link` (port or RFCOMM description, no key material), `attempt` |
| `radio.link.down` | same | the link ended or failed | `reason`, `kissOk` (frames decoded so far), `garbage`, `badEscape`, `oversize` (KISS decoder counters) |
| `radio.tnc.params` | same | KISS parameters were sent after connect (only when configured) | `txDelayMs`, `p`, `slotMs`, `tailMs`, `fullDuplex` |
| `radio.tx.text` | `RadioChatEngine` (`:core:radio`, radio data, ADR-227) | a chat text was keyed and the driver confirmed the transmit | `peer` (8), `segments`, `bytes`, `lane` (`text`, `emergency`), `retry` (`true` when the outbox re-sent a message the radio already keyed, so the same counters went back on the air, ERROR-869) |
| `radio.tx.ack` | same | the cryptographic acknowledgement for a received text was keyed and confirmed | `peer` (8) |
| `radio.tx.fail` | same | a text could not be transmitted | `peer` (8), `reason` (`link_down`, `queue_full`) |
| `radio.rx.text` | same | a chat text was received, authenticated and reassembled (emitted before dedup so a repeat is visible) | `peer` (8), `bytes`, `duplicate`, `signed` |
| `radio.rx.ack` | same | a cryptographic acknowledgement matched an outstanding message | `peer` (8), `message` (8), `rttMs` (from transmitter completion, ADR-354), `ageMs` (from message composition) |
| `radio.rx.dropped` | same | an inbound frame was decoded but not accepted (the design is zero response on air, so this line is the only trace) | `reason` (`NOT_FLASH`, `UNKNOWN_SENDER`, `AUTH_FAILED`, `REPLAY`, `TOO_OLD`, `SIGNED_NOT_ENABLED`, `MALFORMED`, `BAD_SEGMENT`) |
| `radio.path` | `RealFlashChatRepository` (`:core:messaging`, ERROR-869, ADR-354) | a 1:1 text reached the radio step of the send path - the LAN, and the hub's immediate path, did not take it. Emitted on every such attempt, including the ones that never key the transmitter, which is how a silent "nothing happened" is told apart from a transmit | `peer` (8), `message` (8), `result` (`sent`, `refused`, `no_bridge`, `not_reachable`), `policy` (`AUTO`, `NEVER`), `pairKey` (true when a 32-byte key exists), `gateway`, `connected` (all four only for a bridge; `not_reachable` is now disambiguated by `policy`/`pairKey`/`connected`, not read as "no key") |
| `radio.send.fail` | `RadioChatBridge` (`:core:messaging`, ERROR-869) | the radio step ran and did not key the transmitter; says why, which `radio.path result=refused` cannot | `message` (8), `reason` (`gateway_off`, `not_connected`, `too_long`, `attachment`, `authorisation`, `unreachable`, `failed`), `attempt` |
| `chat.path` | `RealFlashChatRepository` (`:core:messaging`, ERROR-869) | one 1:1 text finished the send path: which path carried it, or that none did. One line per attempt, so a message that never leaves the device is visible at all | `peer` (8), `message` (8), `path` (`lan`, `hub`, `radio`, `radio_refused`, `hub_mailbox`, `none`) |
| `hub.online` | `EnterpriseHub.pollHubPresence` (`:core:enterprise`, ADR-229) | the hub's presence poll answered (or could not be read), which is what decides whether a hub send is a delivery or a mailbox deposit | `result` (`read`, `unreadable`), `count` |
| `hub.ack` | `RealFlashChatRepository.onHubAck` (`:core:messaging`, ADR-229) | the hub's own verdict on a message it took; before this "held in a mailbox" and "delivered" looked identical in a log | `peer` (8), `message` (8), `kind` (`DELIVERED`, `HELD`, `UNDELIVERABLE`, `QUOTA`, `REFUSED`, `EXPIRED`, `DROPPED`) |
| `hub.carry` | `HubChatBridge.canCarry` (`:core:messaging`) | `canCarry` refuses a 1:1 peer, emitted once per peer per change of reason (reset when carried or key change confirmed) | `peer` (8), `result=refused`, `reason` (`KEY_CHANGED`, `IDENTITY_MISMATCH`, `NEEDS_UPDATE`, `SWITCHED_OFF`, `NOT_VISIBLE`, `STANDING_UNKNOWN`, `STANDING_UNAVAILABLE`, `NOT_USABLE`) |
| `hub.sealing.rotated` | `DirectoryHubSealing` (`:core:messaging`, ADR-386) | a sealing-key change is auto-accepted under D3 (anchored identity + verified binding) and `HubSealingPins.rotate` succeeds (emitted once per transition) | `peer` (8), `auto` (`true`), `oldFp` (16), `newFp` (16) |
| `hub.inbound.rejected` | `HubChatBridge.process` (`:core:messaging`, ADR-386) | an inbound 1:1 hub message is rejected because the sender is neither paired nor a visible directory member | `peer` (8), `reason=unknown_sender` |
| `conv.group.restored` | `RealFlashChatRepository.groupConversationRowInTransaction` (`:core:messaging`, ERROR-1103) | a group's chat row was missing or stored as a direct chat and was rebuilt as a group, on a send, an open, or a group file, media or call row | `group` (8), `from` (`missing`, `direct`) |
| `org.roster.title` | `RealFlashChatRepository.repairHubGroupConversation` (`:core:messaging`, ERROR-1103) | projection rewrote an existing hub group row: it was a direct chat, its title was blank, the id or "Unknown device", or the hub renamed the group. The title text itself is never logged | `group` (8), `reason` (`direct`, `placeholder`, `rename`) |

### Offline Organization Trust probes (Plan B)

| Probe | Emitted by (Phase) | When | Fields | Example Line | Status |
|---|---|---|---|---|---|
| `org.b01` | `IdentityKeyBindingInstrumentedTest` (Phase B0 / ORGT-B01) | Device probe verifying Keystore identity key binding to self-signed TLS leaf cert | `identFp`, `certFp`, `equal`, `fullPubKeySha256`, `insideSecureHardware`, `notAfter`, `notAfterCalYear` | `I/PROBE: org.b01 identFp=F5ACB0C2AC578DE8 certFp=F5ACB0C2AC578DE8 equal=true` | Emitted (ORGT-B01 device test) |
| `org.gate.allow` | `OrgTrustGate` / `HubChatBridge` / `PeerTrustPolicy` (Phase B2) | Inbound frame or connection from an org member passes the org trust gate | `peer`, `org`, `dept`, `source`, `standing` | `I/PROBE: org.gate.allow peer=dev-a1b2 org=org-xyz dept=eng source=snapshot standing=ACTIVE` | Emitted (Phase B2) |
| `org.gate.deny` | `OrgTrustGate` / `HubChatBridge` / `PeerTrustPolicy` (Phase B2) | Inbound frame or connection from an unpaired/untrusted peer fails the org trust gate | `peer`, `reason`, `org`, `dept` | `I/PROBE: org.gate.deny peer=dev-c3d4 reason=cross_dept_unscoped org=org-xyz dept=sales` | Emitted (Phase B2) |
| `org.lease.expired` | Freshness & lease manager / `OrgPeerResolver` (Phase B2) | Org member statement or delegation passes validity window + offline grace period | `member`, `org`, `issuedAtMs`, `expiredAtMs`, `graceDays` | `I/PROBE: org.lease.expired member=dev-a1b2 org=org-xyz issuedAtMs=1730000000000 expiredAtMs=1732592000000 graceDays=30` | Emitted (Phase B2) |
| `org.pin.replaced` | Trust store / pin manager / `OrgPeerResolver` (Phase B2) | A verified org member statement replaces an existing TOFU pin in the trust store | `peer`, `prevFp`, `newFp`, `source` | `I/PROBE: org.pin.replaced peer=dev-a1b2 prevFp=A1B2... newFp=C3D4... source=org_statement` | Emitted (Phase B2) |
| `org.revocation.applied` | `HubRevocationCache` (HR5) | A newer verified list was durably saved | `version` | `I/PROBE: org.revocation.applied version=4` | Emitted (HR5) |
| `org.revocation.lan` | `HubRevocationGossip` (HR5) | An expected signed-list response consumed its exchange slot | `result` (`APPLIED`, `STALE`, `INVALID`, `OUT_OF_SCOPE`, `STORAGE_FAILED`), `version` | `I/PROBE: org.revocation.lan result=APPLIED version=4` | Emitted (HR5) |
| `org.revocation.storage` | `HubRevocationCache`, `HubRevocationGossip` (HR5) | Offline revocation state could not be loaded, saved or projected into chat rows | `operation` (`load`, `write`, `project`) | `I/PROBE: org.revocation.storage operation=load` | Emitted (HR5) |
| `org.snapshot.applied` | `OrgDirectorySync` (Phase B1) | A verified signed organization directory snapshot is applied to local storage | `org`, `version`, `membersCount`, `revocationsCount`, `signer` | `I/PROBE: org.snapshot.applied org=org-xyz version=12 membersCount=45 revocationsCount=1 signer=hub-root` | Emitted (Phase B1) |
| `org.gossip.accepted` | Gossip / peer exchange (Phase B4) | A peer-exchanged member statement or snapshot piece is verified and incorporated | `fromPeer`, `targetMember`, `org`, `version` | `I/PROBE: org.gossip.accepted fromPeer=dev-b5e6 targetMember=dev-f7a8 org=org-xyz version=12` | PLANNED, not emitted yet |
| `org.gossip.ignored` | Gossip / peer exchange (Phase B4) | A gossiped frame is rejected or ignored | `fromPeer`, `reason` | `I/PROBE: org.gossip.ignored fromPeer=dev-b5e6 reason=older_version` | PLANNED, not emitted yet |

A row first seen already finished (receiver) or with members already holding (sender) was restored after a restart; it produces no `swarm.*` line (ERROR-121), so every `swarm.*` line describes the current run.

### Reason codes

| Reason | Meaning |
|---|---|
| `not_active_member` | the sender has no active roster row in this group on this device |
| `too_long` | text longer than `GroupPolicy.MAX_MESSAGE_TEXT_LENGTH` |
| `bad_signature` | a v2 message / file offer / catch-up copy did not verify against the author's roster key |
| `bad_offer_signature` | the catch-up message verified but its swarm announcement did not |
| `removed_here` | this device was removed from the group |
| `sender_not_allowed` | file offer: the sender is not allowed (whole-file push needs a paired sender; a swarm offer needs an active trusted member) |
| `no_matching_request` | a catch-up push that answers no request this device sent |
| `no_other_active_member` | the group has nobody else to send to |
| `not_a_swarm_offer` / `incomplete_offer` / `swarm_off_here` / `bad_announcement_signature` | why a swarm offer from an unpaired sender was unusable (`swarm.offer.ignored`) |
| `unknown_member` | peer is not listed in verified org directory snapshot or member statement (`org.gate.deny`) |
| `expired_statement` | member statement timestamp exceeds validity window + offline grace period (`org.gate.deny`) |
| `delegation_revoked` | signing delegation key was revoked in current CRL / directory (`org.gate.deny`) |
| `cross_dept_unscoped` | peer belongs to a different department and directory scoping does not permit access (`org.gate.deny`) |
| `identity_mismatch` | peer TLS public key does not match the statement's subject public key (`org.gate.deny`) |
| `older_version` / `stale_statement` | gossiped statement or directory snapshot is older than local version (`org.gossip.ignored`) |

## Reading a log (what the probes settle)

- "Why did the download take long to start?" On the receiver: `swarm.accepted afterOfferMs` is the time the offer waited for a
  person; `swarm.first_byte sinceAcceptMs` is what the app added after the tap (ERROR-119 aims at a few hundred ms on a LAN, not
  yet measured). On the sender: `swarm.member.first sinceSendMs` per member and `swarm.member.done` when each has the whole file.
- "Did the admin get a swarm offer or a whole file?" `group.file.fanout` on the sender: `swarmOffers` vs `wholeFiles`, and
  `noFeatures` > 0 means that peer's features were not known at send time (not connected, or no `caps` advertised);
  `snapshot.session ... features=` shows what it advertises now.
- "Was it the clock?" `group.msg.drop ... reason=bad_signature skewMs=N` and `group.sync.in ... skewMs=N` next to the
  `session.header ... tzOffsetMin` and `exportAtMs`. A signed message is kept as signed within 5 minutes (ADR-086); beyond that
  it is clamped and cannot be relayed.
- "Who was a member and how were they trusted?" `snapshot.member` (`paired` / `vouched` / `session`).

## Adding a probe

1. Emit it at a state change, with reason codes, no content. Use `FlashProbe.short(id)` for every id.
2. Add it to the table above in the same change. A probe not in this table does not exist for the analyzer.
3. Add a test that captures `FlashLog` (see `SignedGroupsTest` "evidence probes say why ...", `FlashProbeTest`).
4. When a backlog test depends on it, name the probe in that test's Pass line.

## Not built yet (offered, not asked for)

- A mapping file from backlog test ids to the probes that decide them (step 3), and an analyzer script that reads one or two
  exports and proposes PASS / FAIL / NOT-EXERCISED per test (step 4). The analyzer would only propose; results are still
  recorded by the owner (section 35 rule 3).
- A "mark this moment" note for tests only a person can judge (animation smoothness).
- Probes for calls, pairing, discovery and transfer (this first set covers sessions, group messages, group files, swarm offers
  and catch-up only).
- A separate evidence stream with longer retention than the 5 x 1 MB rotating log.
- A desktop export action and a desktop snapshot.


<!-- folded 2026-10-15 from logs/streams/S2-server/probes-additions.md; ADR numbers kept as written there -->
## Folded from stream S2-server (probes-additions)

# S2-server probes additions (fragment; integrator folds into `docs/testing/PROBES.md`)

No new `dir.*` probe names are registered in this phase. Observable evidence for
device tests uses the existing server audit vocabulary (ids shortened, no
names, no secrets):

- `directory.people.list rows=<n>` — a people listing was served (count only).
- `directory.lookup.hit hit=1` — a known-id lookup resolved.
- `directory.lookup.missburst misses>=10/min` — lookup miss burst throttled.
- `directory.department.hidden department=<id> hidden=<bool>` — flag changed
  (epoch bumped; clients resync).

A device test passes PRIV-03 when the sender side logs `directory.lookup.hit`
and the message is accepted; PRIV-04 when a listing after refresh no longer
contains the hidden rows.

## Master server probes (M6, MASTER-MULTITENANT-PLAN §10.6)

Server log lines (slf4j; `mail.send` from logger `com.transfer.flash.server.mail.MailWorker`, one per send attempt). They name no address,
parameter, link or token; `MailOutboxTest` captures the log and checks that.

| Probe | Emitted by | When | Fields |
|---|---|---|---|
| `mail.send` | `MailWorker` | an outbox email was tried | `template` (§10.6.2 id), `status` (`sent`, `retry` or `failed`), `code` (the SMTP reply code; 250 when sent, 0 for a network, TLS or parameter failure) |
| `master.console.reconcile` | `ConsoleLoginReconciler`, `MasterServer` | the hourly console-email reconcile changed rows, met a conflict, or failed | `changed` (rows added plus removed), or `org` with `email` (masked) and `result=conflict`, or `result=failed` with `error` (exception class) |
| `master.mail.queue` | `OrgAdmins` | an operator action could not queue its email (the link is still shown) | `template`, `to` (masked), `result=failed`, `error` (exception class) |

## Organisation join probes (M7, MASTER-MULTITENANT-PLAN §11)

App log lines (`FlashProbe`, both hosts). Request ids are cut to 8 characters; no poll token, note, name or address is logged.

| Probe | Emitted by | When | Fields |
|---|---|---|---|
| `master.list.reject` | `MasterDirectoryClient` | a list entry was dropped before it could be shown | `reason` (`field`, `hub_url`, `stale`, `signature` or `logo_hash`), `slug` (cut to 32) |
| `org.join` | `OrgJoinFlow` | a request moved | `step=created` with `request`; `step=poll` with `status` (`pending`, `accepted`, `rejected`, `expired`, `cancelled`, `enrolled`); `step=enrolled`, `rejected`, `expired`, `cancelled` or `used` with `request`; `step=enroll_failed` with `reason` (the enrolment failure); `step=backoff` with `seconds` (after a 429); `step=abandoned_for_invite`; `step=failed` with `reason` (`OrgJoinFailure`); `step=store_failed` / `clear_failed` with `error` (exception class) |
| `org.join` | `AndroidPendingOrgJoinStore`, `FilePendingOrgJoinStore` | the sealed pending record could not be opened (another account or machine, damaged) and was removed | `step=store`, `result=unreadable` |

## Cloudflare probes (Stream C, INTERNET-CALLS-CLOUDFLARE-PLAN §2, §4, §5)

Server log lines (slf4j, `:server:calls` and `:server:master`). None carries a token, a TURN credential, a full key id (6
characters at most) or a request body. Written 2026-12-11 without a build; `CloudflareTurnProviderTest`, `TurnProvidersTest` and
`CloudflareUsageTest` capture the log and check it.

| Probe | Emitted by | When | Fields |
|---|---|---|---|
| `cf.api` | `CloudflareApi` | every Cloudflare request, once per attempt | `op` (`turn`, `turn_key.create`, `turn_key.delete`, `turn_key.list`, `graphql`, `sfu.session.new`, `sfu.tracks.new`, `sfu.renegotiate`, `sfu.tracks.close`, `sfu.session.get`), `status` (HTTP status, 0 for no answer), `ms`; `attempt` on a retry; `error` (`timeout`, `io`, ...) without an answer; `key` (6 characters) for `turn` and `turn_key.delete`. `status=0 error=invalid` (no `ms`): a malformed id or token refused before any request |
| `cf.api` | `CallIceService` | the provider gave nothing and STUN is served | `op=turn fallback=stun` (under `RELAY_ONLY` the answer is `offLanCallingSupported = false` and the `cf.api` line of the failed request is the only one) |
| `cf.api` | `CloudflareTurnProvider` | an answer could not be used | `op=turn parse=failed`, `parse=empty`, or `drop=<n>` (entries with an unknown scheme or too long) |
| `cf.api` | `PooledTurnProvider` | a primary failed and the backup was asked | `op=turn failover=backup org=<slug>`; `accounts=failed` when the master could not read the keys |
| `cf.sfu` | `CallSfuService` (server), `SfuGroupMediaTransport` (client) | SFU session create/publish/subscribe/leave, authorization denial, ICE restart, failure, or generation ready | Server: `op` (`session`, `publish`, `subscribe`, `leave`, `auth`), `call` (8 chars), `device` (8 chars), optional `pub` (8 chars), `gen`, `active`, `tracks`, `errors`, `reneg`, `closedTracks`, `result=denied reason=...`, `errorCode`. Client: `call` (8 chars), `op` (`ice_restart`, `failure`, `gen_ready`), `gen`, optional `reason`, `count`. Never logs SDP, tokens, or keys |
| `call.e2ee` | `PlatformFrameCryptorSession` (Android & Desktop) | E2EE epoch key installed or FrameCryptor state/decrypt error changes | `call` (8 chars), `op` (`key_installed`, `state`), `epoch` / `slot` (`keyIndex`), `platform` (`android`, `desktop`), or `state`/`peer` (8 chars). Never logs key material or frame bytes |
| `cf.verify` | `CloudflarePool` | the throwaway key of "Add account" could not be deleted | `delete=failed status key` (6 characters); the daily reconcile removes it |
| `cf.usage` | `CloudflareUsage`, `MasterServer` | a usage query failed, or the hourly refresh threw | `account` (the pool id), `month`, `result=failed`, `code` (HTTP status, `graphql`, `token`) or `error` (exception class) |
| `cf.usage.warn` | `CloudflareUsage` | an account passed its warn percent (once per account per month) | `account`, `month`, `percent` |
| `cf.reconcile` | `CloudflarePool`, `MasterServer` | the daily orphan reconcile | `account` with `deleted=<n>` or `status=<code>`; `result=failed error=<class>` |
| `cf.key.delete` | `CloudflarePool` | a replaced key could not be deleted | `result=failed status account key` (6 characters) |

## Proposed namespaces (not registered, not emitted)

- **`call.quality`** — proposed by stream C for `OPT-O28-03`, **not registered and not emitted**. The `call.*` namespace
  does not exist, and plan §4.3 rule 2 makes creating one an owner/integrator decision, so the stream put the same data on
  the existing `CALL_DIAG` line instead (`jb`, `plc`, `avDrift`, each omitted when its counters are absent — never rendered
  as 0 for missing data). Proposed shape if it is ever registered:
  `PROBE: call.quality peer=<8> role=<in|out> rtt=<ms> jbDelayMs=<ms> plcPct=<n.n> avDriftMs=<ms> lossPct=<n.n> tier=<HIGH|MEDIUM|LOW|ULTRA_LOW>`,
  emitted once per `CALL_DIAG` period (5 s), never per frame, ids shortened, no media content. A `PERF-C02` device run could
  then assert `plcPct > 5` or `|avDriftMs| > 50` without parsing prose.

## HR6–HR11 evidence hooks (2026-11-14)

HR6–HR11 extend `hubfile.*` with cross-route handover probes alongside existing registered probes, structured non-secret logs, and operational metrics:

- **HR6 (Device replacement):** Server audit chain (`device.replace`), `org.revocation.applied`, and `org.revocation.lan` record the revocation version pushed to peers and offline LAN sync without secrets.
- **HR8 (Cross-route LAN ↔ Hub continuity):** Emits `hubfile.handover.lan_to_hub` (`id` shortened 8-char fileId, `bytes` verified) and `hubfile.handover.hub_to_lan` (`id` shortened 8-char fileId), alongside existing `hubfile.*` probes (`hubfile.upload`, `hubfile.download`, `hubfile.receive.done`, `hubfile.cancel`) and structured continuity logs in `TransferContinuityCoordinator`.
- **HR7 / HR9 / HR10:** Surface structured `FlashLog` diagnostics (e.g., dropped unsealed group frame counters in `HubChatBridge` and call revocation teardown in `CallCoordinator`/`FlashGroupCallSession`) without logging message bodies, titles, or key material.
- **HR11 (Operations):** Server monitoring exposes `GET /health/detail` (`mailbox.quarantinedTotal`, `mailbox.quarantinedOutstanding`, `mailbox.oldestAgeSeconds`, `disk`, `delegationDaysRemaining`, `tlsDaysRemaining`, `alerts[]`) and Prometheus `GET /metrics` (`flash_mailbox_quarantined_total`, `flash_mailbox_quarantined_outstanding`, `flash_alert_*`).
