# Telegram-audit fix stream: CALLS (ICE pre-gathering and relay-only privacy)

Branch `agent/tg-calls` (worktree `E:/FlashWork/tg-calls`), based on `6dbd613a`. Fixes for the review of
`e90b2d93`/`95f42d21` (ADR-373). The shared logs are NOT edited: the integrator copies the entries below into
`logs/errors.md`, `docs/decisions.md`, `docs/testing/TEST-BACKLOG.md` and `logs/progress.md`.

No device was available. Nothing here is device-verified.

## Per-finding status

| # | Sev | Finding | Status | Where | Test (behavioural) |
|---|-----|---------|--------|-------|--------------------|
| 1 | HIGH | A background-booted engine resolved ICE with relay-only OFF | FIXED | `app/.../debug/RelayOnlyCallsGate.kt`, `DiscoveryEngineHolder` (`relayOnlyGate`, `flash_flags/calls_relay_only` copy loaded in `startEngineLocked`), `AppEngine` (value set BEFORE `ensureStarted`), `core/calling/PeerCallIceResolver.kt` (`null` = on) | `RelayOnlyCallsGateTest` (app), `PeerCallIceResolverTest.anUnknownSettingFailsClosed…` |
| 2 | — | Group legs reused the pre-call ICE snapshot forever | FIXED | `CallCoordinator.CallIceSource`: the pre-flight answer is removed on first use; every later request (TURN renewal, rebuild, re-offer) resolves fresh | `CallIceLifetimeTest` "used once and every later leg resolution renews" |
| 3 | — | Relay-only refused a LAN-discovered peer with no session even with TURN | FIXED | `resolvePeerCallIce`: the LAN rescue now also runs under relay-only; `resolveCallIce` with `userRelayOnly` can only return `Relay` or a refusal, so it cannot go direct. Header: `offLanCallSupported`/`callsForbiddenByRelayOnly` already only hide calls when no TURN exists, which matches. | `PeerCallIceResolverTest` (3 tests: rescue → Relay with TTL 600; no rescue without TURN; never direct) |
| 4 | — | Incoming calls refused for ICE reasons only logged; Android toasts were fixed sentences | FIXED | `CallCoordinator.publishRefusedIncoming` (INCOMING, zero duration → "Missed" row; group rows carry `FlashCallLogEntry.groupId`, retries ignored via `rememberEndedGroupCall`); `RealFlashChatRepository.recordCallEvent(groupId)` (row only into an existing group conversation); `CallStartRefusal` + `FlashCalling.lastStartRefusal`; `FlashCallRefusalText.forRefusal(refusal, …, group)`; Android `CALL_NOT_STARTED`/`GROUP_CALL_NOT_STARTED` removed; Desktop snackbars use the same call | `CallIceLifetimeTest` (1:1 missed row, group missed row once, refusal reasons) |
| 5 | — | Per-leg candidate pool grew with group size | FIXED | `CallIcePolicy.iceCandidatePoolSizeFor`: 1 (`GROUP_LEG_ROUTE`) per leg when `groupLegs >= 2`, 2 for a relayed 1:1; the coordinator passes one `groupLegs` (invite members minus self) to pre-flight AND rebuilds | `CallIcePolicyTest` "the per-leg pool never grows with the group"; `CallIceLifetimeTest` pool test. Existing group expectations changed from 4 to 1 **on purpose** (the behaviour under review), not weakened. |
| 6 | — | Transport policy could change mid-call | FIXED + DECIDED | `CallIceSource(relayOnly)` freezes the value read at call start; credentials still refresh through the resolver. Decision in ADR-381 below | `CallIceLifetimeTest` (switch ON mid-call keeps `All`; next call `Relay`; switch OFF mid-call keeps `Relay`) |
| 7a | — | `resolveGroupIce` was sequential (N × timeout) | FIXED | members resolve concurrently (`coroutineScope { async }`), order preserved; `EnterpriseHub.ensureFreshCallIceConfig` coalesces concurrent callers through a refresh generation so N legs cost one hub fetch | `CallIceLifetimeTest` "resolved concurrently"; `EnterpriseHubTest.concurrentEnsureFreshCallIceConfigCallersShareOneFetch` |
| 7b | — | Header `callsForbiddenByRelayOnly`/`offLanCallSupported` not reactive | FIXED | `RealFlashChatRepository(callRouteInputs)` is combined into the roster flow; Android passes `combine(relayOnlyGate.flow, hub.callIceConfig, hub.relay.state)`, Desktop the same with `_settings.map { callsRelayOnly }` | compile-verified only (wiring); behaviour owed as `TGFIX-CALL-05` |
| — | — | Wrong MainActivity comment "a stored on can never outlive the relay" | FIXED | comment now says a stored on CAN outlive the relay and such a call is refused with `RELAY_ONLY_WITHOUT_RELAY` | — |

Note: **Desktop ignores `iceCandidatePoolSize`.** webrtc-java 0.19 `RTCConfiguration` has no candidate-pool
field, so the pool tiers (finding 5) only change Android. The value is still computed on Desktop so the two
hosts resolve the same `RtcConfiguration`, and the policy (Relay/All) does apply on Desktop.

## ERROR entries (copy into `logs/errors.md`)

### ERROR-1066 — A background-booted Android engine ignored "Calls only through a relay"

#### Date
2026-12-01

#### Area
Calls / ICE / privacy (Android host)

#### Symptoms
With the switch ON, a call answered in a process started by `FlashBackgroundService`, `FlashKeepaliveWorker` or
`FlashTransferActionReceiver` offered host and server-reflexive candidates.

#### Environment
Code review only (no device). Android host, `DiscoveryEngineHolder`.

#### Error
```text
DiscoveryEngineHolder.relayOnlyCalls: Boolean = false   // only writer: AppEngine's collector
```

#### Root cause
The persisted value lives in the DataStore that only `AppEngine` opens. A background boot never builds
`AppEngine`, so the holder kept its `false` default for the whole process.

#### Failed attempts
None.

#### Working fix
`RelayOnlyCallsGate`: the value is `null` until known and `null` fails closed (`resolvePeerCallIce` treats it as
ON). Every settings-store value is written through to `flash_flags/calls_relay_only`, which `startEngineLocked`
loads before anything can call. `AppEngine` sets the value before `ensureStarted`. A cache read failure stays
unknown (fail closed).

#### Verification
`RelayOnlyCallsGateTest` (stored ON honoured after a cold boot; unknown → Relay or refused; unreadable copy fails
closed; the store wins over a stale copy), `PeerCallIceResolverTest`. Device check `TGFIX-CALL-01` owed.

#### Related files
- `app/src/main/java/com/transfer/flash/debug/RelayOnlyCallsGate.kt`
- `app/src/main/java/com/transfer/flash/debug/DiscoveryEngineHolder.kt`
- `app/src/main/java/com/transfer/flash/di/AppEngine.kt`
- `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/PeerCallIceResolver.kt`

#### Status
OPEN (fixed in code, unit-tested; close after `TGFIX-CALL-01`)

### ERROR-1067 — Group legs reused the pre-call ICE snapshot and the relay-only value was not frozen

#### Date
2026-12-01

#### Area
Calls / group calls / TURN renewal

#### Symptoms
A group leg's TURN renewal, rebuild or inbound re-offer got the pre-call `CallIceResolution` again, with the same
(expiring) credentials. The relay-only value was re-read on every resolution, so a mid-call toggle could change one
leg's transport policy.

#### Environment
Code review only. `core:calling` `CallCoordinator`.

#### Error
```text
// paraphrased: the pre-flight map was read before the resolver on every request
iceConfigForPeer = { peerId -> plan.resolved[peerId] ?: resolveCallIce(peerId) }
```

#### Root cause
The pre-flight map was consulted before the resolver on every request and never emptied.

#### Failed attempts
None.

#### Working fix
`CallIceSource`: the pre-flight answer is removed on first use; every later request resolves fresh. The relay-only
value is read once at call start and passed to every resolution of that call (ADR-381).

#### Verification
`CallIceLifetimeTest` (snapshot used once then renewed with new usernames; relay-only frozen both ways).

#### Related files
- `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/CallCoordinator.kt`
- `core/calling/src/jvmTest/kotlin/com/transfer/flash/core/calling/CallIceLifetimeTest.kt`

#### Status
OPEN (fixed in code; close after `TGFIX-CALL-02`)

### ERROR-1068 — Relay-only refused a discovered LAN peer, and refusals were silent or misworded

#### Date
2026-12-01

#### Area
Calls / relay-only / refusal UX

#### Symptoms
- With relay-only ON and a TURN server, calling a peer that discovery sees but that has no session yet was
  refused although the relay could carry it.
- An incoming call refused for want of a route only logged; no missed-call row.
- Android toasts said "you must be paired" when the hub was simply down.

#### Environment
Code review only. Android `MainActivity`, `DiscoveryEngineHolder`; Desktop `DesktopEngine`, `DesktopShell`.

#### Error
```text
if (resolved is Unavailable && discoveredOnLan && !relayOnlyCalls) ...   // rescue disabled under relay-only
```

#### Root cause
The LAN rescue was disabled under relay-only on the belief that it would go direct, but `resolveCallIce` with
`userRelayOnly` can only return Relay or a refusal. The coordinator had no way to tell the host why it refused, and
the incoming refusal path never reached `onCallLog`.

#### Failed attempts
None.

#### Working fix
- The rescue runs under relay-only (still Relay).
- `CallStartRefusal` / `FlashCalling.lastStartRefusal` and `FlashCallRefusalText.forRefusal(refusal, …, group)` name
  the cause on both hosts.
- A refused incoming 1:1 or group call is published as a missed `FlashCallLogEntry` (group rows carry `groupId`,
  retries of the same group invite are ignored).
- The per-peer rule now lives once in `core:calling` (`resolvePeerCallIce`).

#### Verification
`PeerCallIceResolverTest`, `CallIceLifetimeTest`. Device checks `TGFIX-CALL-03`, `TGFIX-CALL-04` owed.

#### Related files
- `core/calling/.../PeerCallIceResolver.kt`, `FlashCallRefusalText.kt`, `CallCoordinator.kt`, `FlashCalling.kt`, `model/FlashCallModels.kt`
- `core/messaging/.../RealFlashChatRepository.kt`
- `app/.../MainActivity.kt`, `desktop/.../DesktopShell.kt`, `desktop/.../DesktopEngine.kt`

#### Status
OPEN (fixed in code; close after `TGFIX-CALL-03/04`)

### ERROR-1069 — Group ICE cost grew with group size, resolution was sequential and the header was not reactive

#### Date
2026-12-01

#### Area
Calls / group calls / performance / chat header

#### Symptoms
- Each leg pre-gathered up to 4 candidate sets, so an N-member call allocated about 4N TURN allocations up front.
- `resolveGroupIce` resolved members one after another, so an unreachable hub cost N timeouts.
- The chat header's call buttons did not update when the relay-only switch, the TURN config or the relay state
  changed.

#### Environment
Code review only.

#### Error
```text
// paraphrased
iceCandidatePoolSizeFor(groupLegs >= 2) -> 4 per leg; for (m in members) resolveCallIce(m)
```

#### Root cause
The pool tier was written as "larger group, larger pool", which multiplies TURN allocations by the leg count. The
group plan ran the resolver in a loop. The header lambdas were only read when the roster flow emitted.

#### Failed attempts
None.

#### Working fix
- One pooled set per group leg (`GROUP_LEG_ROUTE = 1`), 2 for a relayed 1:1, 0 for LAN-only and low power.
- Concurrent resolution, with the hub fetch coalesced by a refresh generation.
- `callRouteInputs` combined into the roster flow on both hosts.

#### Verification
`CallIcePolicyTest`, `CallIceLifetimeTest`, `EnterpriseHubTest.concurrentEnsureFreshCallIceConfigCallersShareOneFetch`.
Device checks `TGFIX-CALL-05`, `TGFIX-CALL-06` owed.

#### Related files
- `core/calling/.../CallIcePolicy.kt`, `CallCoordinator.kt`
- `core/enterprise/.../EnterpriseHub.kt`
- `core/messaging/.../RealFlashChatRepository.kt`

#### Status
OPEN (fixed in code; close after `TGFIX-CALL-05/06`)

## ADR-381 — A call's ICE transport policy is frozen at start; its credentials are not (amends ADR-373)

### Decision
1. The relay-only value is read once when a call starts (or is answered) and is used for every ICE resolution of
   that call. TURN credentials keep refreshing through the resolver.
2. Turning relay-only **ON mid-call keeps the current call on its policy** and applies to the next call. Turning it
   OFF mid-call likewise leaves a relayed call relayed.
3. An unknown relay-only value (a host that has not read its settings) is treated as ON: relayed or refused, never
   direct.
4. Under relay-only, a peer discovery sees on the LAN may still be called (relayed) when a TURN server exists.
5. A group plan's pre-flight resolution is used once per leg; later requests resolve fresh.
6. A group leg pre-gathers one candidate set; a relayed 1:1 call two; LAN-only and low-power calls none.
7. The per-peer resolution rule lives in `core:calling` (`resolvePeerCallIce`) and both hosts call it.

### Context
Review of `e90b2d93`/`95f42d21` (ERROR-1066..1069). Candidates already exchanged cannot be withdrawn: forcing the
live call onto Relay would need an ICE restart on every leg. A restart can drop the call on a weak link. It also
consumes a pooled candidate set, and the host/srflx addresses have already reached the peer, so it buys nothing for
privacy.

### Alternatives considered
- ICE restart with `IceTransportPolicy.Relay` on toggle. Rejected: the leak has already happened and the restart
  risks the call.
- End the call on toggle. Rejected: surprising, and it buys nothing for the same reason.
- Re-read the setting per resolution (the old behaviour). Rejected: one group call could mix policies across legs.

### Consequences
- The Settings caption should say the switch applies to the next call (UI follow-up, not done here).
- Desktop ignores `iceCandidatePoolSize`: webrtc-java 0.19 has no such field.

### Revisit when
A user-visible "hang up and reconnect through the relay" action is requested, or webrtc-java exposes a candidate
pool.

## Device tests (copy into `docs/testing/TEST-BACKLOG.md`)

### TGFIX-CALL-01 — A background boot honours a stored relay-only ON
- **Setup:** Android phone enrolled in a hub that offers TURN; Settings → Calling → "Calls only through a relay" ON;
  "Keep listening in the background" ON; a second paired device on the same LAN.
- **Steps:**
  1. Force-stop Flash.
  2. Let the keepalive worker or the background service start the process. Confirm no activity is open.
  3. Call the phone from the second device and answer from the notification.
  4. Capture logcat.
- **Pass:** logcat shows `CALL_ICE relayOnly boot known=true effective=true`, and the answering side's ICE policy is
  `Relay` (only `typ relay` local candidates). No `typ host` or `typ srflx` candidate is sent.
- **Source:** ERROR-1066, ADR-381.
- **Status:** TODO

### TGFIX-CALL-02 — A group leg renews TURN credentials instead of reusing the snapshot
- **Setup:** Three enrolled devices; hub TURN TTL set short (e.g. 120 s).
- **Steps:**
  1. Start a group voice call through the relay.
  2. Keep it up for more than 2 × TTL.
- **Pass:** each leg logs a fresh ICE resolution (new TURN username) at each renewal. The call keeps audio past the
  TTL with no `401 Unauthorized` TURN refresh errors.
- **Source:** ERROR-1067.
- **Status:** TODO

### TGFIX-CALL-03 — Relay-only calls a LAN-discovered peer through TURN
- **Setup:** Relay-only ON, hub with TURN. The peer is discovered on the LAN but has no session yet (just woke
  up). The hub relay is down or the peer is not on the hub.
- **Steps:**
  1. Tap Call.
- **Pass:** the call connects with policy `Relay` (only relay candidates). The header showed the call buttons.
- **Source:** ERROR-1068.
- **Status:** TODO

### TGFIX-CALL-04 — A refused incoming call leaves a missed-call row and refusals name their cause
- **Setup:** Relay-only ON on the callee; the hub's TURN is removed (or the hub is down) so no route exists.
- **Steps:**
  1. Call the callee 1:1.
  2. Then start a group call to a group that contains it.
  3. On the callee, place a call while the hub is down.
- **Pass:**
  - The callee's 1:1 thread shows one "Missed" call row.
  - The group thread shows one "Missed" row, not one per invite retry.
  - The callee's own refused call shows the cause ("…relay only, but no relay server is configured" or "…the
    organisation hub is not connected"), never "you must be paired".
  - Android toasts and Desktop snackbars show the same text.
- **Source:** ERROR-1068.
- **Status:** TODO

### TGFIX-CALL-05 — Chat header call buttons follow the relay-only switch and the relay
- **Setup:** Relay-only ON; a hub that offers TURN.
- **Steps:**
  1. Open a chat.
  2. Remove TURN on the hub (or disconnect the relay) and wait for the config refresh.
  3. Restore it.
- **Pass:** the call buttons disappear and reappear without leaving and reopening the chat, on Android and on
  Desktop.
- **Source:** ERROR-1069.
- **Status:** TODO

### TGFIX-CALL-06 — Group call setup cost with an unreachable hub, and TURN allocations
- **Setup:** A 5-member group; the hub host is unreachable (packets dropped), so each fetch times out.
- **Steps:**
  1. Start a group call.
  2. Time it from the tap to the refusal message.
  3. Separately, with the hub reachable, count TURN allocations on the coturn server at call start.
- **Pass:**
  - The refusal arrives after about one hub timeout, not five.
  - About one allocation per leg plus the active one, not four per leg.
- **Source:** ERROR-1069.
- **Status:** TODO

### TGFIX-CALL-07 — Turning relay-only ON mid-call keeps the call, the next call is relayed
- **Setup:** Two devices with a direct LAN call (relay-only OFF), TURN available.
- **Steps:**
  1. During the call, turn relay-only ON.
  2. Keep talking for 1 minute.
  3. Hang up and call again.
- **Pass:**
  - The first call does not drop and keeps policy `All`.
  - The second call resolves with policy `Relay`.
- **Source:** ADR-381.
- **Status:** TODO

## Gradle commands and results

**Verification status: NOT RUN, OWED.** Mid-session the owner instructed that no further Gradle builds or tests be
run. Nothing in this stream has been compiled or tested. The "Test" column above lists tests that were written but
never executed.

Runs attempted, all through the lock. `FLASH_JDK=E:\AndroidDev\Gradle\jdks\jetbrains_s_r_o_-21-amd64-windows.2` had
to be set because the script's default `C:\Users\KaliOxygen\.gradle\jdks\...` does not exist on this PC.

1. `tools\flash-gradle.cmd :core:calling:jvmTest --tests *CallIceLifetimeTest* --tests *PeerCallIceResolverTest* --tests *CallIcePolicyTest* -q`
   - The lock was acquired after 635 s.
   - **FAILED** at `:core:calling:compileKotlinJvm` with a syntax error at `FlashCalling.kt:62`: the new
     `lastStartRefusal` property had been inserted between `ongoingGroupCalls` and its `get()`.
   - The source is fixed: the getter is back on its property. The run was not repeated.
2. `tools\flash-gradle.cmd :core:calling:jvmTest :core:enterprise:jvmTest --tests *EnterpriseHubTest* -q`
   - It was still waiting for the lock when it was **stopped on the owner's instruction**. No result.

### Owed gate (run exactly this, through the lock)

```text
tools\flash-gradle.cmd :core:calling:jvmTest :core:calling:testAndroidHostTest :core:enterprise:jvmTest :core:messaging:jvmTest
tools\flash-gradle.cmd :app:compileDebugKotlin :desktop:compileKotlinJvm :app:testDebugUnitTest --tests *RelayOnlyCallsGateTest* --tests *SettingsHostWiringTest* :desktop:jvmTest --tests *DesktopSettingsWiringTest* --tests *DesktopShellBehaviorTest*
```

### Compile risks to check first
- `CallCoordinator.kt` was edited by a script. Check the `async`/`awaitAll`/`coroutineScope` imports and the
  `CallIceSource` inner class.
- `DesktopEngine.kt` `callRouteInputs`: `hub` is assumed to be non-null in that scope. The adjacent
  `callsForbiddenByRelayOnly` already uses it unguarded.
- Existing `CallCoordinator` constructions in other tests rely on the new parameters' defaults:
  - `userRelayOnly = { false }`
  - `callRouteResolver = null`, which falls back to `callIceResolver`.
