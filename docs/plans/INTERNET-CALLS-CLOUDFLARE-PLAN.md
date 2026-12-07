# Internet calls through Cloudflare (Stream C)

**Status:** PLANNED, not built.
**Order:** starts only after Stream E reaches E4 (D-7).
**Decisions:** D-8 (Cloudflare is the internet media provider) and P-9 (provider interface, so coturn remains an option). Open: OD-1 (push), OD-2 (SFU encryption and online cap), OD-4 (budget).
**ADR:** ADR-398.
**Owner's source spec:** [`reference/video-call-optimization-cloudflare-spec.md`](reference/video-call-optimization-cloudflare-spec.md). Where the spec and this plan disagree, this plan wins, because it was checked against the code.
**Test IDs:** `CFTURN-01..08`, `CFSFU-01..10`.

---

## 1. What already exists (checked 2026-12-07)

| Fact | Where |
|---|---|
| The hub hands out ICE servers at `GET /api/v1/calls/ice-config` (`HubContract.PATH_CALL_ICE`). It requires a device bearer, refuses revoked devices, and is rate-limited by `limits.directorySync`. | `server/src/main/kotlin/com/transfer/flash/server/relay/CallConfigRoutes.kt:98-118` |
| `CallIceService(stunUrls, turnUrls, turnSharedSecret, ttlSeconds = 3600, mediaPolicy)` issues **coturn REST** credentials: `username = "<expiry>:<deviceId>"`, `credential = base64(HMAC-SHA1(secret, username))`, with the TTL clamped to 60..86 400 s. | `CallConfigRoutes.kt:30-96` |
| Server config comes from `FLASH_TURN_URLS`, `FLASH_TURN_SECRET` and the STUN equivalents. | `server/src/main/kotlin/com/transfer/flash/server/config/ServerConfig.kt:71,269-271` |
| DTOs `HubIceConfigDto(offLanCallingSupported, mediaPolicy, ttlSeconds, iceServers)` and `HubIceServerDto(urls: List<String>, username?, credential?)`. | `core/hub-protocol/.../rest/RestDtos.kt:291` |
| The client fetches the config (`HubSession.kt:412`) and caches it for its TTL (`EnterpriseHub.kt:298-312,417`). Calls renew ICE at **75 % of the TTL** (`FlashCallSession.kt:2060-2084`, `FlashGroupCallSession.kt:1688-1735`). There is a relay-only privacy switch (ADR-373). | `core/enterprise`, `core/calling` |
| Internet group calls today are a **mesh over TURN**: every member encodes for every other member. Stream E reduces this to one encode per group on Android. | ENCODE-ONCE-PLAN §2 |

**Consequence:** Cloudflare TURN is a **server-only change**. Clients already accept any list of ICE servers, use the TTL the server gives, and renew. C1 must not change the client, unless a device test shows that `turns:` URLs on port 443 need client work (record any such finding as an ERROR).

## 2. Rules for this stream

- **Secrets:** The Cloudflare API token, TURN key id, SFU app id and app secret live **only on the server**, in files with the permissions `SecureFiles` checks.
  - Never put them in the APK, the desktop bundle, Gradle, git, logs, URLs or probes.
  - Logs may show the key id's first 6 characters, nothing else.
- **Credentials sent to clients** are short-lived TURN credentials only, the same as today.
- **Check current Cloudflare docs before writing any request code.** Record the URL and the date checked in ADR-398. Mark each fact *verified* or *reported* (the AGENTS.md §13 rule). The endpoint shapes below come from the owner's spec and must be re-checked.
- **Offline and LAN calls never touch Cloudflare.** A test must prove it (CFTURN-05).
- **Monitoring:** the hub's Cloudflare calls go through one `CloudflareApi` class with a timeout, a retry budget and the probe `cf.api op=<op> status=<code> ms=<n>`. Register the probe in `docs/testing/PROBES.md` in the phase that adds it.

---

## 3. Phase C0: account and keys (the owner does this; no code)

1. Create the Cloudflare account and enable **Realtime**.
2. Create a **TURN key**, and record its key id and API token.
3. **Later, for C3 only:** create the **SFU app** (app id and app secret). Use separate apps for testing and production if possible.
4. Put the secrets on the test server only:
   - `~/flash-hub/secrets/cf-turn-key-id`
   - `~/flash-hub/secrets/cf-turn-api-token`
   - Mode 0600, owned by the container user.
5. Tell the implementing AI only the **file paths**, never the values.

**Exit:** the owner confirms the files exist. Nothing is committed.

## 4. Phase C1: Cloudflare TURN provider

### 4.1 Server code

1. Add an interface in `server/.../relay/`:

   ```kotlin
   internal interface TurnCredentialProvider {
       /** Returns ICE servers valid for at least [minTtlSeconds], or null when the provider is down. */
       suspend fun iceServersFor(deviceId: String, ttlSeconds: Long): TurnIssue?
   }
   internal data class TurnIssue(val servers: List<HubIceServerDto>, val ttlSeconds: Long)
   ```

2. **`CoturnProvider`:** today's HMAC code, moved out of `CallIceService` without changing a byte of its output. A golden test pins `username` and `credential` for a fixed clock and secret, before and after the move.
3. **`CloudflareTurnProvider(keyId, apiToken, http, clock)`:**
   - **Request:** `POST https://rtc.live.cloudflare.com/v1/turn/keys/{keyId}/credentials/generate-ice-servers`, headers `Authorization: Bearer <token>` and `Content-Type: application/json`, body `{"ttl": <ttlSeconds>}` (spec §8; **verify on the day**).
   - **Parsing:** read the response's `iceServers` (an array; each entry has `urls`, either a string or an array, plus optional `username`/`credential`) into `HubIceServerDto`, normalising a single string to a one-item list.
   - **Validation:** keep only URLs that start with `stun:`, `turn:` or `turns:`, at most 8 URLs and 4 entries. Drop everything else and log `cf.api op=turn drop=<n>`.
   - **Timeouts:** connect 3 s, total 5 s.
   - **Errors:** a non-2xx response or a parse failure returns `null`, logged with the status code but not the body.
   - **HTTP client:** use the HTTP client the server already has (grep `HttpClient` in `server/src/main`). Add no new dependency.
4. **Caching (required: Cloudflare credentials cost an API call each):**
   - The cache key is `deviceId` and the value is a `TurnIssue`.
   - Reuse a cached issue while more than 50 % of its TTL remains. The issue lifetime is `FLASH_CF_TURN_TTL_SECONDS`, default 7 200, clamped 600..86 400.
   - Keep at most 10 000 entries, evicting the least recently used.
   - Use a single flight per device: concurrent requests share one API call.
5. **`CallIceService` becomes `CallIceService(stunUrls, provider: TurnCredentialProvider?, mediaPolicy, ...)`.** The output rules stay the same:
   - `isSupported` is unchanged.
   - STUN is listed first, except under `RELAY_ONLY`.
   - The TTL returned is the provider's TTL.
6. **When the provider returns null:**
   - If STUN is configured and the policy is not `RELAY_ONLY`, return STUN only with `offLanCallingSupported = true` and log `cf.api op=turn fallback=stun`.
   - Otherwise return `offLanCallingSupported = false`, so the app shows its existing "internet calls unavailable" state instead of a call that can never connect.
7. **The route becomes `suspend`-safe.** The Cloudflare call must not block a Netty thread: use the server's IO dispatcher.

### 4.2 Configuration

| Env | Meaning |
|---|---|
| `FLASH_TURN_PROVIDER` | `coturn` (default when `FLASH_TURN_SECRET` is set), `cloudflare`, or `none` |
| `FLASH_CF_TURN_KEY_ID_FILE` | File with the key id |
| `FLASH_CF_TURN_API_TOKEN_FILE` | File with the API token (permission-checked) |
| `FLASH_CF_TURN_TTL_SECONDS` | Default 7 200 |
| `FLASH_STUN_URLS` | Unchanged. Suggested value for Cloudflare: `stun:stun.cloudflare.com:3478` |

- **Startup refuses** `cloudflare` without both files, naming the missing variable.
- **Master mode (if M3 exists):** the master reads these values once, builds **one** shared `CloudflareTurnProvider`, and passes it to every tenant runtime. Its cache key becomes `<orgId>:<deviceId>`.
- **Deployment docs:** `docs/deploy/HUB-SERVER-DEPLOYMENT.md` gains a "Cloudflare TURN" section.

### 4.3 Tests (`server/src/test`)

- Coturn golden output is unchanged (described above).
- Cloudflare parsing, using a local fake HTTP server, since the server tests already start Ktor test hosts:
  - an array of entries;
  - a string `urls`;
  - unknown schemes dropped;
  - oversize lists cut;
  - a 401 or 500 response returns null;
  - malformed JSON returns null;
  - a slow response (6 s) times out at 5 s.
- Caching:
  - the second call within 50 % of the TTL makes no HTTP request;
  - a call after 50 % makes one;
  - 20 concurrent calls for one device make one request;
  - eviction happens at the cap.
- Fallback: provider down with STUN gives STUN only; provider down under `RELAY_ONLY` gives `offLanCallingSupported = false`.
- No secret in logs: capture the logs during every test above and assert that neither the token nor the full key id appears.

### 4.4 Device tests (owner; the CFTURN items in the backlog)

| ID | Test | Pass |
|---|---|---|
| CFTURN-01 | 1:1 voice call between a phone on mobile data and the desktop on home Wi-Fi | Audio both ways for 5 min. Call stats show the selected candidate pair. Log `cf.api op=turn status=201` (or the verified success code) |
| CFTURN-02 | The same with the relay-only privacy switch on (ADR-373) | Selected candidate type `relay` on both sides; the call works |
| CFTURN-03 | A 1:1 video call lasting longer than the TTL (set `FLASH_CF_TURN_TTL_SECONDS=600` for the test) | No drop across the 450 s renewal; a second `cf.api op=turn` appears |
| CFTURN-04 | A group video call with 3 members on 3 different networks | All tiles live; the Stream E `call.sharedenc` probe shows one encode on the Android sender |
| CFTURN-05 | A LAN call between two devices on one Wi-Fi with the hub reachable | **No** `cf.api` line during the call; the candidate type is `host` |
| CFTURN-06 | Hub configured with a wrong token | The app shows internet calls unavailable (or STUN only); no crash; the hub log shows the status only |

**Exit:** the server gate is green; ADR-398 is ACCEPTED with the verified endpoint URL and date; CFTURN-01..06 are written; progress and handoff are updated.

## 5. Phase C2: usage estimate and budget warnings

Cloudflare bills TURN and the SFU together by egress: 1 000 GB a month included, then $0.05/GB. The owner must confirm current pricing in their dashboard; the spec's figures are *reported*, not *verified*. The hub cannot read Cloudflare's billing without extra API permissions, so C2 **estimates** usage.

1. **Clients report usage.** At the end of every call leg whose selected candidate type was `relay`, the client sends the bytes it sent and received over the relay in a new hub REST call: `POST /api/v1/calls/usage`, with a `CallUsageDto` of `callId`, `legPeerId`, `relayBytesSent`, `relayBytesReceived`, `durationMs` and `endedAtMs`. Read these from WebRTC stats `candidate-pair` (`bytesSent`/`bytesReceived` of the selected pair) where `local-candidate.candidateType == "relay"`.
   - The server clamps each value to 0..50 GB and stores it in a `call_usage` table: `month`, `device_id`, `bytes`, `count`.
   - These are client-reported numbers, so they are **estimates for warnings only**, never for enforcement (spec §10).
2. **Thresholds:** `FLASH_CF_MONTHLY_GB_WARN` (default 800) and `FLASH_CF_MONTHLY_GB_LIMIT` (default unset, which means warn only).
   - The console Overview, or the master console in master mode, shows "Internet calls this month: about <n> GB of <limit>".
   - At the warn level, it shows a banner and audit line `calls.usage.warn`.
3. **At the limit:** what happens depends on **OD-4**. Until it is answered, only warn. Do not build refusal.
4. **Documentation:** add the route to `docs/protocol-routes.txt` and `docs/protocol.md`.
5. **Tests:** clamping; month rollover; warn-once-per-month; the route rejects other devices' call ids. Device tests: `CFTURN-07` (usage appears after a relay call) and `CFTURN-08` (a LAN call adds 0 bytes).

## 6. Phase C3: Cloudflare SFU for internet group calls (blocked on OD-2)

**Do not start until the owner answers OD-2:**

- **(a)** Can Cloudflare see call media in transit?
- **(b)** If not, is frame encryption required?
- **(c)** What is the online participant cap?

The design below assumes answer (a) = "yes, normal SFU" and cap = 8. If the owner chooses end-to-end, add a C3-E2EE phase first: WebRTC frame encryption (insertable streams) with the group key from `GROUP_SEALED_V1`. Verify that the webrtc-sdk Android build exposes `FrameCryptor` before planning it.

### 6.1 Shape

- **Media path:**
  - Each member opens **one** `PeerConnection` to Cloudflare and publishes its camera and microphone once. That is one encode, the same win as Stream E, and on the desktop too.
  - Each member subscribes to the other members' tracks.
- **Hub's role:** the control plane only. It creates Cloudflare sessions, publishes and subscribes tracks on behalf of members, and checks membership on every call. Media never touches the hub.
- **Signalling:** the call itself (invite, accept, end, roster) keeps using today's group call signalling over the relay. Only the media transport changes.
- **Route choice per call:**
  - **LAN:** every member is reachable on the LAN.
  - **SFU:** any member is internet-only, the hub advertises `sfu1`, and every member's build supports it.
  - **Mesh over TURN:** otherwise (today's behaviour).
  - One call uses one route and **never splits** (spec §10). There is no switching mid-call in C3.

### 6.2 Hub routes (hub-protocol, new DTOs; all require bearer + call membership)

| Route | Purpose |
|---|---|
| `POST /api/v1/calls/{callId}/sfu/session` | Creates the member's Cloudflare session (`POST /sessions/new`) and stores `(callId, deviceId, cfSessionId, generation)` |
| `POST /api/v1/calls/{callId}/sfu/publish` | Body: the local SDP offer plus `[{mid, kind}]`. The hub assigns track names `<callId8>-<deviceId8>-<kind>-<gen>` and calls `/sessions/{id}/tracks/new` with `location: local`. It returns the answer |
| `POST /api/v1/calls/{callId}/sfu/subscribe` | Body: `[{publisherDeviceId, kind}]`. The hub resolves the publisher's session and track names **from its own table**, never from the client, and calls `tracks/new` with `location: remote`. It returns the offer if renegotiation is required |
| `PUT /api/v1/calls/{callId}/sfu/renegotiate` | Body: the local answer. Forwards to `/renegotiate` |
| `POST /api/v1/calls/{callId}/sfu/unsubscribe` | Body: the receiver's MIDs. Calls `tracks/close` |
| `POST /api/v1/calls/{callId}/sfu/leave` | Closes all of the member's tracks and marks the row left |

**Rules:**
- **One mutation at a time per Cloudflare session:** a mutex per `cfSessionId`.
- **Limits:** SDP of at most 64 KiB, at most 4 published tracks per member, subscriptions only to current members.
- **Error checks:** check every per-track error in Cloudflare's response.
- **Retention:** rows expire 10 minutes after the call ends.
- **Provider:** reuse `CloudflareApi` from C1.
- **Schemas:** verify every request and response schema against the current docs before coding (spec §7 warns that the old examples are wrong).

### 6.3 Client

- **New `SfuGroupMediaTransport`** in `core/calling`, behind the same seam `FlashGroupCallSession` uses for legs: one PeerConnection instead of N legs, with the visible-tile logic deciding the subscriptions.
- **Grid:** show at most 4 video subscriptions, plus audio from everyone.
- **ICE:** use the C1 ICE config.
- **Failure and reconnect:** if ICE stays `disconnected` for 5 s, restart ICE. If it fails, recreate the session with `generation + 1`, then re-publish and re-subscribe. After 3 failures within 60 s, the call ends with the reason "Internet call lost".
- **Desktop** gets the same transport, which ends its per-watcher encode (P-8).

### 6.4 Tests

- **Server:** membership is enforced on every route; a forged `publisherDeviceId` that is not in the call gets 403; the mutex serialises mutations; per-track partial failure is handled; expiry works.
- **Client:** the subscription set follows the visible tiles; generation increments on recreate; old-generation events are ignored.
- **Device tests `CFSFU-01..10`**, written into the backlog when C3 starts:
  - 3 and 6 members on different networks;
  - CPU against mesh (the Stream E S2 scenario);
  - joining and leaving mid-call;
  - network switch Wi-Fi to mobile;
  - desktop publisher;
  - a mix of old builds (falls back to mesh);
  - the cap reached;
  - a lost SFU.

## 7. Phase C4: push wake-up for calls (blocked on OD-1)

When the app is killed, the relay socket is gone and an incoming hub call cannot ring. Fixing this needs Firebase Cloud Messaging on Android: a new dependency, a Google account, and a privacy change, because the push goes through Google. **Nothing is planned until the owner answers OD-1.** If the answer is yes, write `docs/plans/CALL-PUSH-PLAN.md` first, covering:
- a high-priority data message carrying only an opaque wake id (no names, no call content);
- the app reconnecting the relay and receiving the real invite;
- `CallStyle` full-screen notification rules;
- the Android 14+ `USE_FULL_SCREEN_INTENT` permission, verified against current docs.

## 8. Implementation log

(Empty. Each phase writes its explain-back here before code and its report after.)
