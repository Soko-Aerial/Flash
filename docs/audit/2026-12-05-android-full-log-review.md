# Android export review — 1–5 December 2026

Reviewed `flash-log-1796463726143.txt` from Flash 2.3.2 on an Infinix X6882B running Android 14 (API 34). The log spans **1 Dec 17:43:24.349 to 5 Dec 09:42:06.148 UTC**. The export header identifies the version but carries no Git commit. Code references were checked on `feature/telegram-audit-p1w2-p2` at `bb12b9b5`. References such as **L3768** identify lines in the original attachment.

## Findings

### P1 — Three LAN send attempts failed after the WebSocket stalled or closed (ERROR-1109)

The phone reported **nine send attempts over seven transfer IDs**, all on 2 Dec. Six completed. Two of the three failed attempts later completed under the same IDs. The remaining failed transfer was cancelled from the peer. The three failures coincided with six binary WebSocket send-queue timeouts. Two also had a socket close or reset. The middle failure recorded no session close around the timeout, so the transfer failed while the session was still advertised locally.

| Transfer | Start (UTC) | Result and evidence |
| --- | --- | --- |
| T1, first and second attempts | 07:22:09 and 07:22:44 | Mid-frame close and one five-second queue timeout (L3767–3769). ACK drain ran out with **5,129 chunks unconfirmed** (L3804–3805), with 23.965 s reported wire stall. Retry completed at 07:23:01 (L3820). |
| T2 | 07:25:59 | Completed in 23.184 s (L3935). |
| T3 | 07:41:58 | Four five-second queue timeouts together (L4206–4209). ACK drain ran out with **5,649 unconfirmed** (L4210–4211). Peer cancelled at 07:42:19 (L4215). |
| T4, first and second attempts | 07:42:27 and 07:43:59 | Reset, queue timeout and broken pipe (L4223–4228). **All channels failed** (L4248–4249). Retry completed at 07:44:18 (L4310). |
| T5, T6, T7 | 08:04:27 | All three concurrent attempts completed at 08:05:14–21 (L4728, L4751, L4753). They took 47.642–54.340 s and reported 15.340–18.361 s of wire stall each. |

The branch's WebSocket queue returns failure after a five-second bounded wait. The transfer dispatcher eventually reports an ACK-drain or all-channels failure. These logs establish the immediate failure path. They cannot distinguish a remote reader stall, a local writer stall, a link interruption, or the trigger for selecting the WebSocket file route on those attempts. Some Android route-choice traces use platform `Log` and are outside this export. The remote `resume` frames commonly follow the initial offer and can mean the receiver accepted, so they are not counted as interruptions. [WebSocket queue](../../core/network/src/androidMain/kotlin/com/transfer/flash/core/network/ws/WsConnection.kt#L395) · [Transfer dispatcher](../../core/transfer/src/commonMain/kotlin/com/transfer/flash/core/transfer/multistream/MultiStreamDispatcher.kt#L530) · [Android route selection](../../app/src/main/java/com/transfer/flash/debug/DiscoveryEngineHolder.kt#L1264).

### P1 — The installed Android app's LAN sender lacks the source identity provider (ERROR-1110)

All **nine** attempts emitted `source identity unavailable … resume is unverified` (L3660–4660). The current app host builds a `RealFlashTransferRepository` with a Room store and seekable opener but omits `sourceIdentityProvider`. The public Android engine wires that provider. In the app host the repository therefore takes the missing-identity branch, skips the persisted source identity comparison, and withholds the positional opener. The whole-file integrity path is separate. The export contains no changed-source test or evidence that a corrupt file was delivered.

This is a concrete app wiring gap that affects resumed sends regardless of the intermittent socket failures. Wire the existing Android source identity calculation through the app host and test an unchanged source, a modified source, and a legacy row with confirmed chunks. [App repository wiring](../../app/src/main/java/com/transfer/flash/debug/DiscoveryEngineHolder.kt#L1378) · [Android engine wiring](../../core/engine/src/androidMain/kotlin/com/transfer/flash/core/engine/Flash.kt#L407) · [Identity gate and fallback](../../core/transfer/src/commonMain/kotlin/com/transfer/flash/core/transfer/RealFlashTransferRepository.kt#L693) · [ADR-352](../decisions.md#adr-352---a-resume-verifies-the-source-identity-a-changed-file-is-refused-not-restarted-in-place).

### P1 — Heavy connection churn and aborted LAN handshakes (ERROR-1111)

- **15,769** outbound dial records across 32 address-and-port targets. One target accounted for **5,747** attempts. The route mix is 8,736 on-link, 6,785 routed fallback, and 248 on-link via an unmanaged interface. The highest single minute had 27 attempts. These are attempts rather than individual confirmed failures. The export separately shows 127 admitted sessions (114 inbound and 13 outbound, seven adopted) and 120 closes.
- Inbound: **345** rejected handshakes, comprising 163 broken pipes, 99 closed connections and 83 TLS record errors, plus **95** pre-handshake cap refusals. The TLS entries include both `BAD_PACKET_LENGTH` and `DECRYPTION_FAILED_OR_BAD_RECORD_MAC`. Treat those two continuation lines per entry as detail about the same failure. Most refusals and rejections came from one source. On 1 Dec at 22:54, 29 admissions were refused in one minute (near L2620). The admission cap is functioning. The combination of clustered failures and subsequent sessions warrants testing link transitions and retry pacing with both ends logged. TLS errors here show that handshakes were rejected.
- Session closes: 68 from explicit `Network stopped`, 34 connection errors, seven superseded by a new or richer path, four link-change probe failures, four inbound inactivity timeouts, and three normal peer closes. Discovery forced 483 rebinds, announced or bound interfaces successfully many times, and recorded 28 multicast announce failures (26 hotspot interface and two Wi-Fi interface). At 07:31 and 08:06–08:12 on 2 Dec, repeated hotspot announce failures coincided with lease expiry. Socket runtime and system link events are needed to establish whether the interface disappeared or rejected broadcasts while present.

Measure per-peer retry outcomes, active interface changes, and session recovery before changing admission caps or reconnect timers. [Dial logging](../../core/network/src/androidMain/kotlin/com/transfer/flash/core/network/ws/WsTransferClient.kt#L49) · [Handshake admission and rejection](../../core/network/src/androidMain/kotlin/com/transfer/flash/core/network/ws/WsTransferServer.kt#L127) · [Multicast announce](../../core/discovery/src/commonMain/kotlin/com/transfer/flash/core/discovery/multicast/MulticastTransport.kt#L418).

### P2 — Frequent engine starts and short reachability windows (ERROR-1112)

**216** WebSocket server starts each have a corresponding data server and transfer restore. The preferred WS port was used 185 times and an alternate port 31 times. The export logs **156** thermal registrations, emitted from app startup on the current wiring. That is distinct from an engine restart within a live process. Of the 215 intervals between WS starts, 71 round to ten minutes and 51 to sixteen minutes. The latest process started around 09:37:53 (header and L46218–46231). The explicit `Network stopped` entries show orderly network teardown for those sessions. One example is three consecutive closes at 12:35:32 on 4 Dec (L36997–36999), followed by another engine start at 12:50:41 (L37001–37010).

The keepalive worker deliberately stops an engine it started if the UI/service has not adopted it. It can also boot when the outbox or a transfer is pending. The export omits the worker/service owner's reason lines and prior process exit reasons. It does not establish how many starts came from WorkManager, the UI, the service, or system process restarts. WorkManager has a 15-minute minimum periodic interval, so the ten-minute clusters need other evidence. The 31 port fallbacks have no recorded bind error. Capture worker, service and app lifecycle alongside Android's historical process exit reasons and track a foreground transfer while reproducing. [App startup](../../app/src/main/java/com/transfer/flash/di/FlashApplication.kt#L23) · [Keepalive worker](../../app/src/main/java/com/transfer/flash/debug/FlashKeepaliveWorker.kt#L59) · [Engine shutdown](../../app/src/main/java/com/transfer/flash/debug/DiscoveryEngineHolder.kt#L3935) · [Android ApplicationExitInfo](https://developer.android.com/reference/android/app/ApplicationExitInfo#getReason()) · [WorkManager periodic work](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work#schedule-periodic-work).

### P2 — Hub directory and sync outage, delayed delivery, and a known roster race (ERROR-1115, ERROR-1103)

- Directory presence returned a readable response in **10,584** polls and an unreadable result in **121**. One outage lasted about **25 minutes** on 3 Dec, from 10:54:44 to the next readable poll at 11:19:41 (L29341–29629). It accounted for 95 consecutive unreadable polls. Four organization sync attempts reported `unreachable`, two in that interval. The local lease logged `VALID` in all 481 lease events. An unreadable response is a failed presence lookup. The count can reflect cached presence while that lookup fails. [Presence poll source](../../core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/EnterpriseHub.kt#L453).
- The Hub sent **15 expiry records** on 3 Dec at 09:08–09:11 (L27669–27706). Seven refer to group read-receipt IDs and eight have non-descriptive short IDs. Those eight cannot be mapped to UI message types or unique user messages from the export. The four `HELD` records on 5 Dec at 09:41:24 were two group key envelopes and two group read receipts. The hub accepted them into its mailbox. No recipient delivery receipt for those four is visible (L46279–46282). The only chat transport timeout was 10 seconds on 1 Dec at 22:02:42 (L2412). Seven later chat path logs say `lan`. The export has no matching final outcome for the timed-out message. [ACK semantics](../testing/PROBES.md#event-vocabulary).
- **17** `not_org_peer` roster drops reproduce the known startup trust-loading race already tracked by **ERROR-1103 / HGUNK-05**. The 31 roster offers with outcome `STALE` are distinct from those drops. They show offers that did not advance the stored roster. The 562 catch-up requests (528 session, 34 bootstrap) record attempts to solicit missing history, and the 34 group proofs and 34 join-review records show those stages ran. The capture provides no matching catch-up response probe or confirmed roster adoption for the refused offers. This is the same export previously used for the group title investigation. The snapshot supplies no titles and the new repair probes are absent. [Earlier group investigation](2026-12-05-hub-group-unknown-device.md) · [Roster receiver](../../core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepository.kt#L6739).

### P2 — Confirmed thermal policy oscillation and a known A/V diagnostic bug (ERROR-1113, ERROR-1092)

- There are 70 PowerManager `NONE → SEVERE` changes, 73 reversals, and 11 battery-based escalations at 45.0–46.7 °C. **36** immediately consecutive thermal-event pairs returned from `NONE` to `SEVERE` within 15 seconds of a recovery. At L45110–45111 the OS drops to `NONE` and a battery sample raises the app back to `SEVERE` **466 ms later**. The Android governor writes both sources into one status. The OS listener can clear the status directly even while the battery runs hot. That bypasses the battery source's dwell/cooling rule and can send contradictory signals to swarm and calls. Track source readings separately and test their arbitration. [Thermal governor](../../core/common/src/androidMain/kotlin/com/transfer/flash/core/common/perf/AndroidThermalGovernor.kt#L36) · [Android thermal status API](https://developer.android.com/reference/android/os/PowerManager#addThermalStatusListener(android.os.PowerManager.OnThermalStatusChangedListener)).
- One actual 1:1 video call ran on 4 Dec at 10:13:30–10:14:03 (L34251–34322). It reached Connected in about 0.60 s from media start and ended normally. Media was host-to-host with RTT 3–12 ms. VP8 software encode (`libvpx`) reported 28.8–47.8 ms per frame, process CPU 19–26% across eight cores, and output shifted from 720p to 540p while the camera continued at 1080p. Receive stats show 18 cumulative dropped frames, one freeze and no reported packet loss in sampled diagnostics. The last three samples report outbound audio at 0 kbps. Without the remote audio track/mute state or a user symptom, silence versus an audio failure is unresolved.
- Five A/V drift readings (`-103000`, `-27000`, `13000`, `76000`, `81000` ms) repeat **ERROR-1092**. The active code multiplies a difference already in milliseconds by 1,000. The corresponding estimates are −103, −27, +13, +76 and +81 ms. Thirty near-per-second stats lines describe one call rather than 30 calls. The current branch has a 10-second steady-state logging interval. The export cannot validate that later change or hardware H.264 behavior. [Call drift calculation](../../core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/CallQualityMath.kt#L56) · [WebRTC stats specification](https://www.w3.org/TR/webrtc-stats/#dom-rtcinboundrtpstreamstats-estimatedplayouttimestamp).

### P3 — The log is dominated by low-value warnings, and omits the notification evidence (ERROR-1114)

**13,294 of 13,349 warning events** are database callback gaps. Median is **9.012 s**, with a maximum of **3 h 20 m 4.341 s** (L2760). This is elapsed time between callbacks on one thread, including app idleness and scheduling gaps. The DB events include 322 successful configuration reports, no SQLite exceptions, and 32 query families represented by the idle-gap warnings. Independently, **10,705** Hub presence records are emitted per poll (median 15.785 s between them). Along with WS dial attempts these streams crowd a rotating app log. Rate-limit or summarize routine records and keep actionable errors timestamped. [Room telemetry source](../../core/persistence/src/androidMain/kotlin/com/transfer/flash/core/persistence/db/FlashDatabaseOpener.kt#L240) · [Hub poll](../../core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/EnterpriseHub.kt#L453).

**Notification follow-up (ERROR-1108).** This export contains no Android `NotificationService` or rate-limit `Shedding` records, no foreground-service or notification transition events, and no matching Transfers-row snapshot. Export uses Flash's own rotating file sink, so it cannot answer whether Android dropped or re-posted a card. The observed send failures are real and should not be conflated with a stale 100% card. Swarm is enabled in the export snapshot, but all 215 swarm restore summaries say zero contents, groups and tombstones, and 76 further swarm records are peer-up events. There is no swarm transfer progress, finalization, or notification replay event in the capture. Windows was outside this Android export. [Export code](../../app/src/main/java/com/transfer/flash/MainActivity.kt#L754) · [Notification review](2026-12-05-transfer-notification-review.md).

## Coverage and normal events

- The attachment is **4,833,539 bytes**, SHA-256 `b3de764ba4d46eeea35e51930fbb0fd364f5d602cb5a0e91f877de593bda208c`. Every physical line was parsed into one of four buckets: **46,026** timestamped events (32,677 info, 13,349 warning, zero error/fatal level), **242** exception continuations (166 TLS detail lines, four socket exception headers and 72 stack frames), **24** export metadata lines, and **four** blank separators. Timestamped events were in order. Seventeen timestamp/tag/message duplicates were retained because separate events can share a timestamp. Flash's app export alone does not establish whether the OS logged a crash or ANR.
- Timestamped event counts by day were 2,626 on 1 Dec, 15,005 on 2 Dec, 15,352 on 3 Dec, 6,021 on 4 Dec and 7,022 on 5 Dec. The export snapshot reports zero live direct sessions, 11 paired peers, seven groups and swarm enabled. Direct sessions and the Hub's online-directory count represent separate views. The snapshot still labels hub groups as legacy, a diagnostic limitation already recorded in the group review.
- One pairing progressed from request through nonce exchange, both decisions and Confirmed (L3596–3615). The other pairing entries are UI state reads. One call is described above. WebRTC-configured lines are engine setup. Data server-listening lines, database configuration, successful TLS establishments, regular beacons, lease expirations, resumed sender controls, and successful syncs are accounted for separately in the event inventory. The 265 successful organization syncs consistently reported v23 and zero changed members, which describes sync results rather than proving the organization's roster is empty.
- Verification was offline against the attachment, current code and official sources. Device reproduction is tracked in `FLOG-01..07` under [the test backlog](../testing/TEST-BACKLOG.md). Product code was outside this investigation's scope.

## Host follow-up — 2026-12-05

The owner chose a host-only run. The branch was `feature/telegram-audit-p1w2-p2` at `bb12b9b5`. The main gate passed **267 tests in 19 suites** plus `:app:assembleDebug`. The Hub acknowledgement and mailbox gate passed **61 tests in two suites**. Neither run had failures or skips. Physical acceptance remains open. ADB listed a V760, which was untouched.

| Check | Host result | Physical evidence still owed |
| --- | --- | --- |
| FLOG-01 | Passed the bounded WebSocket queue and dispatcher tests. The suite exercises all streams failing, paused ACK drain, surviving channels, resumed coverage, and two simultaneous transfers. | Three real concurrent sends and two-ended Wi-Fi interruption or receiver stall, including final file verification. |
| FLOG-02 | **Reproduced on the host.** Using the actual repository JVM classes with a stored identity and one confirmed chunk, a provider reporting the changed identity rejected before opening any channel. With the provider omitted (the app's current wiring) or returning null, the repository attempted to open a channel. The fixture stops at that attempt. | Installed chat-file UI with a real content provider, unchanged and modified bytes, and a preexisting confirmed checkpoint. |
| FLOG-03 | Passed admission-cap, WebSocket network/keepalive and multicast/rebind tests. | Infinix hotspot and screen-off recovery on both peers. |
| FLOG-04 | Passed Transsion keepalive policy tests and checked the worker ownership branch. The existing predicate includes persisted `Paused` transfers among pending work, which is one possible wake trigger. The app export carries no worker ownership or process-exit signal for the observed starts. | Background listening on/off with real worker and process-exit evidence. |
| FLOG-05 | **Reproduced on the host.** A standalone harness compiled the unchanged production thermal governor with controllable Android callbacks. With a steady 45.1 °C battery, the app emitted `SEVERE` at 1000 ms, `NONE` at 2000 ms, and `SEVERE` at 2466 ms. Existing swarm step-down tests passed. | Repeat on the Infinix through genuine cooling and observe call/swarm policy. |
| FLOG-06 | Passed the fake-Hub tests for successful presence, single and consecutive unreadable responses, recovery, and sync backoff. Passed 29 client Hub acknowledgement tests and 32 server mailbox tests, including held acknowledgements and expired-row retry. | Enrolled phone and peer through a test-Hub outage with matching server and recipient events. |
| FLOG-07 | Passed rotating log and Android notification host tests. Source checks confirm export copies only Flash's file log, and percentage changes bypass the progress update interval. The supplied export still shows high routine volume. | App and system log correlation during a live transfer and shade transition. |

## Event inventory

The inventory below accounts for every timestamped event. It groups repeats by tag, severity and message template, with counts and first/last source line to locate each family. Time windows and semantically important values such as outcomes were checked before collapsing the repeated messages. The 242 continuation lines were assigned to their preceding TLS or socket event.

**137 families · 14 tags · 46,026 timestamped events**

| Tag | Info | Warning | Total |
| --- | ---: | ---: | ---: |
| WS | 16,493 | 14 | 16,507 |
| DATABASE | 322 | 13,294 | 13,616 |
| PROBE | 12,882 | 0 | 12,882 |
| MulticastTransport | 1,211 | 28 | 1,239 |
| PERFORMANCE | 310 | 0 | 310 |
| SWARM | 291 | 0 | 291 |
| TRANSFER | 225 | 12 | 237 |
| FLASH_PAIRING | 230 | 0 | 230 |
| DATA | 216 | 0 | 216 |
| HUB | 213 | 0 | 213 |
| CALL | 202 | 0 | 202 |
| GROUP | 68 | 0 | 68 |
| CALL_DIAG | 14 | 0 | 14 |
| CHAT | 0 | 1 | 1 |
| **Total** | **32,677** | **13,349** | **46,026** |

<details>
<summary>CALL · 202 timestamped events</summary>

| Level | Count | Event family | Attachment lines |
| --- | ---: | --- | --- |
| I | 156 | WebRTC engine configured: lowLatencyPlayout=&lt;v&gt; ADM, source=&lt;v&gt; hwAec=&lt;v&gt; hwNs=&lt;v&gt; localNet=&lt;v&gt; | L1129–L46222 |
| I | 30 | stats flow bytesIn=&lt;v&gt; bytesOut=&lt;v&gt; audioLevel=&lt;v&gt; audioEnergy=&lt;v&gt; audioDurationS=&lt;v&gt; | L34268–L34321 |
| I | 2 | active video codecs: remote inbound=&lt;v&gt;, local outbound=&lt;v&gt; | L34266–L34269 |
| I | 2 | peer connection state=&lt;v&gt; call=&lt;v&gt; | L34261–L34262 |
| I | 1 | audio sender tuned applied=&lt;v&gt; max=&lt;v&gt; networkPriority=&lt;v&gt; bitratePriority=&lt;v&gt; | L34252 |
| I | 1 | call ended reason=&lt;v&gt; notifyPeer=&lt;v&gt; call=&lt;v&gt; | L34322 |
| I | 1 | local Offer (tuned) sdp len=&lt;v&gt; empty=&lt;v&gt; first=&lt;v&gt; | L34255 |
| I | 1 | local Offer (tuned) video SDP: m=&lt;v&gt; &lt;n&gt; UDP/TLS/RTP/SAVPF &lt;n&gt; &#124; a=&lt;v&gt; VP8/&lt;n&gt; &#124; a=&lt;v&gt; goog-remb &#124; a=&lt;v&gt; transport-cc &#124; a=&lt;v&gt; ccm fir &#124; a=&lt;v&gt; nack &#124; a=&lt;v&gt; nack pli | L34256 |
| I | 1 | media ready audio=&lt;v&gt; video=&lt;v&gt; | L34254 |
| I | 1 | remote Answer (tuned) sdp len=&lt;v&gt; empty=&lt;v&gt; first=&lt;v&gt; | L34258 |
| I | 1 | remote Answer (tuned) video SDP: m=&lt;v&gt; &lt;n&gt; UDP/TLS/RTP/SAVPF &lt;n&gt; &#124; a=&lt;v&gt; VP8/&lt;n&gt; &#124; a=&lt;v&gt; goog-remb &#124; a=&lt;v&gt; transport-cc &#124; a=&lt;v&gt; ccm fir &#124; a=&lt;v&gt; nack &#124; a=&lt;v&gt; nack pli | L34260 |
| I | 1 | remote audio track id=&lt;v&gt; call=&lt;v&gt; | L34257 |
| I | 1 | remote video track id=&lt;v&gt; call=&lt;v&gt; | L34259 |
| I | 1 | startMedia video=&lt;v&gt; tier=&lt;v&gt; capture=&lt;v&gt; call=&lt;v&gt; | L34251 |
| I | 1 | stats field shape and initial byte counters | L34265 |
| I | 1 | video sender tuned applied=&lt;v&gt; max=&lt;v&gt; fps=&lt;v&gt; degradation=&lt;v&gt; voiceFirst=&lt;v&gt; | L34253 |

</details>

<details>
<summary>CALL_DIAG · 14 timestamped events</summary>

| Level | Count | Event family | Attachment lines |
| --- | ---: | --- | --- |
| I | 7 | per-leg media sample (RTT, path, codecs, rates, frames, jitter, playout) | L34263–L34319 |
| I | 7 | process CPU, heap, native memory and thread sample | L34264–L34320 |

</details>

<details>
<summary>CHAT · 1 timestamped events</summary>

| Level | Count | Event family | Attachment lines |
| --- | ---: | --- | --- |
| W | 1 | Transport send timed out after &lt;n&gt;ms: &lt;id&gt;-&lt;n&gt;ffa-&lt;n&gt;-&lt;n&gt;f-&lt;id&gt; -&gt; &lt;id&gt;-&lt;n&gt;e17-&lt;n&gt;d-a888-&lt;id&gt; | L2412 |

</details>

<details>
<summary>DATA · 216 timestamped events</summary>

| Level | Count | Event family | Attachment lines |
| --- | ---: | --- | --- |
| I | 216 | DataChannelServer listening on port &lt;n&gt; | L1127–L46220 |

</details>

<details>
<summary>DATABASE · 13,616 timestamped events</summary>

| Level | Count | Event family | Attachment lines |
| --- | ---: | --- | --- |
| I | 322 | Configured SQLite pragmas (secure_delete = ON, cache_size = -&lt;n&gt; KiB, synchronous = NORMAL, temp_store = MEMORY, wal_autocheckpoint = &lt;n&gt;, journal_size_limit = &lt;n&gt;) for mode high | L1133–L46223 |
| W | 5,069 | database idle gap &lt;n&gt;ms before: SELECT * FROM group_members WHERE groupId = ? AND isActive = &lt;n&gt; ORDER BY joinedAt, deviceId | L25–L46296 |
| W | 3,747 | database idle gap &lt;n&gt;ms before: SELECT * FROM outbox WHERE nextAttemptAt &lt;= ? ORDER BY nextAttemptAt ASC LIMIT ? | L29–L46295 |
| W | 2,583 | database idle gap &lt;n&gt;ms before: SELECT * FROM messages WHERE localId = ? LIMIT &lt;n&gt; | L28–L46283 |
| W | 644 | database idle gap &lt;n&gt;ms before: END TRANSACTION | L95–L46286 |
| W | 228 | database idle gap &lt;n&gt;ms before: SELECT * FROM org_sync_state WHERE id = &lt;n&gt; | L579–L46234 |
| W | 208 | database idle gap &lt;n&gt;ms before: SELECT * FROM conversations WHERE id = ? LIMIT &lt;n&gt; | L3627–L34750 |
| W | 175 | database idle gap &lt;n&gt;ms before: SELECT * FROM group_members WHERE groupId = ? AND deviceId = ? LIMIT &lt;n&gt; | L129–L32197 |
| W | 168 | database idle gap &lt;n&gt;ms before: SELECT * FROM group_members WHERE groupId = ? ORDER BY joinedAt, deviceId | L100–L46243 |
| W | 83 | database idle gap &lt;n&gt;ms before: SELECT * FROM group_members WHERE isActive = &lt;n&gt; | L83–L45990 |
| W | 72 | database idle gap &lt;n&gt;ms before: SELECT * FROM hub_announcement_state WHERE id = &lt;n&gt; | L92–L44464 |
| W | 68 | database idle gap &lt;n&gt;ms before: SELECT * FROM group_settings WHERE groupId = ? | L3867–L44460 |
| W | 67 | database idle gap &lt;n&gt;ms before: SELECT * FROM swarm_content ORDER BY createdAtMs DESC | L149–L44436 |
| W | 57 | database idle gap &lt;n&gt;ms before: BEGIN IMMEDIATE TRANSACTION | L1965–L45980 |
| W | 28 | database idle gap &lt;n&gt;ms before: SELECT DISTINCT groupId FROM group_members WHERE deviceId = ? AND isActive = &lt;n&gt; | L13588–L39175 |
| W | 18 | database idle gap &lt;n&gt;ms before: SELECT * FROM hub_announcement ORDER BY pinned DESC, createdAtMs DESC | L3571–L46276 |
| W | 16 | database idle gap &lt;n&gt;ms before: SELECT * FROM group_sync_watermark WHERE groupId = ? | L34649–L39384 |
| W | 14 | database idle gap &lt;n&gt;ms before: SELECT EXISTS(SELECT &lt;n&gt; FROM messages WHERE attachmentTransferId = ?) | L3823–L45082 |
| W | 13 | database idle gap &lt;n&gt;ms before: SELECT * FROM recent_searches ORDER BY usedAt DESC LIMIT ? | L3576–L38644 |
| W | 8 | database idle gap &lt;n&gt;ms before: SELECT * FROM group_invite | L2480–L37928 |
| W | 5 | database idle gap &lt;n&gt;ms before: SELECT * FROM hub_file ORDER BY createdAtMs DESC LIMIT ? | L9346–L35849 |
| W | 4 | database idle gap &lt;n&gt;ms before: SELECT * FROM conversations ORDER BY pinned DESC, sortOrder DESC | L2013–L44597 |
| W | 4 | database idle gap &lt;n&gt;ms before: SELECT COUNT(*) FROM outbox | L2163–L37269 |
| W | 3 | database idle gap &lt;n&gt;ms before: SELECT * FROM hub_file WHERE state IN (?) AND paused = &lt;n&gt; | L4194–L34350 |
| W | 2 | database idle gap &lt;n&gt;ms before: SELECT * FROM group_invite WHERE state = ? ORDER BY acceptedAtMs DESC | L28213–L29834 |
| W | 2 | database idle gap &lt;n&gt;ms before: SELECT conversationId AS conversationId, text AS previewText, MAX(sentAt) AS sentAt FROM messages WHERE deletedAt IS NULL GROUP BY conversationId | L7653–L17606 |
| W | 2 | database idle gap &lt;n&gt;ms before: SELECT m.conversationId AS conversationId, COUNT(*) AS unread FROM conversations c LEFT JOIN messages cur ON cur.localId = c.lastReadCursor JOIN messages m ON m.conversationId = c. | L19911–L34199 |
| W | 1 | database idle gap &lt;n&gt;ms before: INSERT INTO &#96;hub_announcement_state&#96; (&#96;id&#96;,&#96;epoch&#96;,&#96;seq&#96;,&#96;lastSyncAtMs&#96;) VALUES (?,?,?,?) | L24566 |
| W | 1 | database idle gap &lt;n&gt;ms before: SELECT * FROM group_history_state WHERE groupId = ? | L1968 |
| W | 1 | database idle gap &lt;n&gt;ms before: SELECT * FROM group_secret WHERE groupId = ? ORDER BY epoch DESC LIMIT &lt;n&gt; | L36104 |
| W | 1 | database idle gap &lt;n&gt;ms before: SELECT * FROM hub_file WHERE messageId = ? LIMIT &lt;n&gt; | L29053 |
| W | 1 | database idle gap &lt;n&gt;ms before: SELECT * FROM hub_group_roster | L26429 |
| W | 1 | database idle gap &lt;n&gt;ms before: SELECT * FROM transfers WHERE direction != &#x27;&#x27; AND dismissed = &lt;n&gt; AND updatedAtMs &gt;= ? ORDER BY updatedAtMs DESC | L32946 |

</details>

<details>
<summary>FLASH_PAIRING · 230 timestamped events</summary>

| Level | Count | Event family | Attachment lines |
| --- | ---: | --- | --- |
| I | 221 | pairing UI state tick | L1128–L46221 |
| I | 1 | acceptLocal initiator=&lt;v&gt; phase=&lt;v&gt; req=&lt;v&gt; | L3609 |
| I | 1 | beginPair (existing and observed pin available) | L3596 |
| I | 1 | beginRequest peer=&lt;v&gt; v=&lt;v&gt; ok=&lt;v&gt; phase=&lt;v&gt; | L3598 |
| I | 1 | event.confirmed req=&lt;v&gt; | L3614 |
| I | 1 | event.peerAccepted req=&lt;v&gt; phase=&lt;v&gt; | L3611 |
| I | 1 | reset phase=&lt;v&gt; req=&lt;v&gt; | L3615 |
| I | 1 | rx PairAccept req=&lt;v&gt; phase=&lt;v&gt; | L3607 |
| I | 1 | rx PairNonce req=&lt;v&gt; phase=&lt;v&gt; | L3601 |
| I | 1 | rx Paired req=&lt;v&gt; phase=&lt;v&gt; | L3613 |

</details>

<details>
<summary>GROUP · 68 timestamped events</summary>

| Level | Count | Event family | Attachment lines |
| --- | ---: | --- | --- |
| I | 34 | Join request accepted for review: group=&lt;v&gt; subject=&lt;v&gt; direct=&lt;v&gt; via=&lt;v&gt; | L569–L38186 |
| I | 34 | Peer proved group=&lt;v&gt; epoch=&lt;v&gt; peer=&lt;v&gt; | L568–L38184 |

</details>

<details>
<summary>HUB · 213 timestamped events</summary>

| Level | Count | Event family | Attachment lines |
| --- | ---: | --- | --- |
| I | 213 | sealing key published | L1134–L46225 |

</details>

<details>
<summary>MulticastTransport · 1,239 timestamped events</summary>

| Level | Count | Event family | Attachment lines |
| --- | ---: | --- | --- |
| I | 483 | Forcing multicast rebind | L108–L46189 |
| I | 253 | Broadcast beacon to wlan0=&lt;v&gt; (port &lt;n&gt;) | L537–L44334 |
| I | 253 | Multicast bound on wlan0 (&lt;ip&gt;:&lt;n&gt;) | L536–L44333 |
| I | 71 | Found &lt;peer&gt; at &lt;ip&gt;:&lt;n&gt; via wlan0 | L601–L44212 |
| I | 45 | Multicast lease expired for &lt;peer&gt; id=&lt;v&gt; | L53–L43814 |
| I | 43 | Broadcast beacon to ap0=&lt;v&gt; (port &lt;n&gt;) | L3443–L37750 |
| I | 43 | Multicast bound on ap0 (&lt;ip&gt;:&lt;n&gt;) | L3442–L37749 |
| I | 6 | Broadcast beacon to ap0=&lt;v&gt;, wlan0=&lt;v&gt; (port &lt;n&gt;) | L27992–L28212 |
| I | 6 | Multicast bound on ap0, wlan0 (&lt;ip&gt;:&lt;n&gt;) | L27991–L28211 |
| I | 5 | Multicast interface became usable after a degraded start | L535–L27398 |
| I | 3 | Found &lt;peer&gt; at &lt;ip&gt;:&lt;n&gt; via ap0 | L3553–L4193 |
| W | 26 | Announce failed on ap0 | L4027–L28982 |
| W | 2 | Announce failed on wlan0 | L21558–L28086 |

</details>

<details>
<summary>PERFORMANCE · 310 timestamped events</summary>

| Level | Count | Event family | Attachment lines |
| --- | ---: | --- | --- |
| I | 154 | Registered PowerManager thermal listener (initial: NONE) | L1122–L46218 |
| I | 73 | Thermal status transition: SEVERE -&gt; NONE | L1350–L45118 |
| I | 70 | Thermal status transition: NONE -&gt; SEVERE | L1348–L37448 |
| I | 11 | Battery temperature raised app thermal state to SEVERE | L33808–L45210 |
| I | 2 | Registered PowerManager thermal listener (initial: SEVERE) | L6436–L37102 |

</details>

<details>
<summary>PROBE · 12,882 timestamped events</summary>

| Level | Count | Event family | Attachment lines |
| --- | ---: | --- | --- |
| I | 10,584 | hub.online result=read | L27–L46293 |
| I | 528 | group.catchup.request why=session | L561–L44459 |
| I | 481 | org.lease.state state=VALID | L98–L46237 |
| I | 270 | org.sync.start since=&lt;v&gt; force=&lt;v&gt; | L93–L46233 |
| I | 265 | org.snapshot.applied org=&lt;v&gt; version=&lt;v&gt; membersCount=&lt;v&gt; revocationsCount=&lt;v&gt; signer=&lt;v&gt; | L96–L46235 |
| I | 265 | org.sync.ok version=&lt;v&gt; members=&lt;v&gt; fullResync=&lt;v&gt; | L97–L46236 |
| I | 121 | hub.online result=unreadable | L84–L44451 |
| I | 81 | session.up peer=&lt;v&gt; dir=&lt;v&gt; features=&lt;v&gt;,gs1,hrs1,pr1,rvg1,sw1 adopted=&lt;v&gt; | L557–L44412 |
| I | 68 | session.down reason=Network_stopped | L32312–L38596 |
| I | 46 | session.up peer=&lt;v&gt; dir=&lt;v&gt; features=&lt;v&gt;,cv1,gs1,hrs1,pr1,rvg1 adopted=&lt;v&gt; | L24593–L44420 |
| I | 34 | group.catchup.request why=bootstrap | L562–L38182 |
| I | 31 | org.roster.offer outcome=STALE | L560–L38181 |
| I | 31 | session.down reason=Connection_error:_Software_caused_connection_abort | L1182–L43697 |
| I | 17 | org.roster.offer.drop reason=not_org_peer | L1132–L38158 |
| I | 15 | hub.ack kind=EXPIRED | L27669–L27706 |
| I | 7 | chat.path path=lan | L3628–L34233 |
| I | 6 | session.down reason=Superseded_by_a_newer_connection | L37664–L37682 |
| I | 6 | transfer.summary result=completed | L3820–L4753 |
| I | 4 | hub.ack kind=HELD | L46279–L46282 |
| I | 4 | org.sync.fail reason=unreachable | L19212–L38012 |
| I | 4 | session.down reason=Link_change:_unanswered_probe | L44377–L44444 |
| I | 4 | session.down reason=No_inbound_traffic_for_&lt;ms&gt; | L28262–L35820 |
| I | 3 | session.down reason=Peer_closed_connection_(1000) | L77–L24591 |
| I | 2 | session.down reason=Connection_error:_Stream_closed_mid-frame | L3769–L38684 |
| I | 1 | session.down reason=Connection_error:_Connection_reset | L4225 |
| I | 1 | session.down reason=Superseded_by_richer_path | L24595 |
| I | 1 | transfer.summary result=failed reason=ack_drain_timeout:_5129_chunk(s)_unconfirmed_after_all_streams_exited | L3804 |
| I | 1 | transfer.summary result=failed reason=ack_drain_timeout:_5649_chunk(s)_unconfirmed_after_all_streams_exited | L4210 |
| I | 1 | transfer.summary result=failed reason=all_channels_failed | L4248 |

</details>

<details>
<summary>SWARM · 291 timestamped events</summary>

| Level | Count | Event family | Attachment lines |
| --- | ---: | --- | --- |
| I | 215 | restore done contents=&lt;v&gt; groups=&lt;v&gt; tombstones=&lt;v&gt; | L1139–L46230 |
| I | 76 | peer up peer=&lt;v&gt; deniedGroups=&lt;v&gt; | L559–L44410 |

</details>

<details>
<summary>TRANSFER · 237 timestamped events</summary>

| Level | Count | Event family | Attachment lines |
| --- | ---: | --- | --- |
| I | 216 | restored &lt;n&gt; stored transfer(s) | L1148–L46231 |
| I | 9 | remote control action=&lt;v&gt; transferId=&lt;v&gt; | L3667–L4674 |
| W | 9 | source identity unavailable transferId=&lt;v&gt;; resume is unverified | L3660–L4660 |
| W | 2 | transfer failed — ACK drain timeout | L3805–L4211 |
| W | 1 | transfer failed — all channels failed | L4249 |

</details>

<details>
<summary>WS · 16,507 timestamped events</summary>

| Level | Count | Event family | Attachment lines |
| --- | ---: | --- | --- |
| I | 8,736 | WS outbound dial via on-link | L26–L44453 |
| I | 6,785 | WS outbound dial via routed-fallback | L80–L46292 |
| I | 248 | WS outbound dial via on-link-unmanaged-interface | L3556–L37778 |
| I | 216 | WS transfer server listening on port &lt;n&gt; tls=&lt;v&gt; | L1123–L46219 |
| I | 163 | WS handshake rejected from=&lt;v&gt; (Broken pipe) | L2072–L34943 |
| I | 99 | WS handshake rejected from=&lt;v&gt; (connection closed) | L3580–L44395 |
| I | 95 | WS handshake refused from=&lt;v&gt; too many sockets are still handshaking | L2309–L34917 |
| I | 83 | WS handshake rejected from=&lt;v&gt; (Read error: ssl=&lt;v&gt; Failure in SSL library, usually a protocol error | L2075–L35048 |
| I | 32 | WS read loop ended remote=&lt;v&gt; (Software caused connection abort) | L1181–L43695 |
| I | 13 | TLS established cipher=&lt;v&gt; | L3561–L28493 |
| I | 12 | Link change: probing &lt;n&gt; session(s), window=&lt;v&gt; | L610–L44438 |
| I | 7 | [session] local=&lt;v&gt; ADOPTED peer=&lt;v&gt; candidate(dir=&lt;v&gt; origin=&lt;v&gt; over incumbent(dir=&lt;v&gt; origin=&lt;v&gt; | L24594–L37681 |
| I | 3 | WS read loop ended remote=&lt;v&gt; (Stream closed mid-frame) | L3767–L44401 |
| I | 1 | WS read loop ended remote=&lt;v&gt; (Connection reset) | L4223 |
| W | 6 | WS send queue full for &lt;n&gt;ms remote=&lt;v&gt; opcode=&lt;v&gt;; failing this frame | L3768–L4224 |
| W | 4 | Link change: peer=&lt;v&gt; did not answer probe; reaping | L44376–L44443 |
| W | 4 | WS write failed remote=&lt;v&gt; | L3770–L35013 |

</details>

