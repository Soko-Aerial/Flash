# Internet calls through Cloudflare (Stream C)

**Status (corrected 2026-12-18, review findings X-02, CALL-02):** HUB SIDE BUILT, CLIENT NOT WIRED, nothing deployed. The hub serves Cloudflare TURN and the `/api/v1/calls/{callId}/sfu/...` control plane (`server/calls/`, `HubServices.kt` `sfuSupported`). The client SFU transport, route selector, subscription planner and frame cryptor exist in `core/calling`, but neither host passes an `SfuSignalingClient` or `GroupMediaKeyProvider` to `CallCoordinator`, no `GROUP_SEALED_V1` media-key provider exists, and no client advertises `sfu1` (removed from the relay HELLO on 2026-12-18), so every group call runs LAN or TURN mesh. C3 cannot pass its checks (CFSFU-01..10) until that wiring lands.
**Order:** starts only after Stream E reaches E4 (D-7).
**Decisions:**
- D-8: Cloudflare is the internet media provider.
- P-9: a provider interface, so coturn remains an option.
- D-15: push waits.
- D-16: test-server gate.
- D-17: a pool of Cloudflare accounts in the master dashboard, one assigned per organisation plus an optional backup, with monthly usage shown there.

**Open:** OD-4 (budget). **OD-2 answered 2026-12-13:** end-to-end encrypted (FrameCryptor / C3-E2EE required) and keep the online group cap at **8** (matching LAN).

**Required reading:** [`IMPLEMENTER-EXPECTATIONS.md`](IMPLEMENTER-EXPECTATIONS.md).
**ADR:** ADR-398.
**Owner's source spec:** [`reference/video-call-optimization-cloudflare-spec.md`](reference/video-call-optimization-cloudflare-spec.md). Where the spec and this plan disagree, this plan wins, because it was checked against the code.
**Test IDs:** `CFTURN-01..08`, `CFACC-01..08`, `CFSFU-01..10`.

---

## 1. What already exists (checked 2026-12-07)

| Fact | Where |
|---|---|
| The hub hands out ICE servers at `GET /api/v1/calls/ice-config` (`HubContract.PATH_CALL_ICE`). It requires a device bearer, refuses revoked devices, and is rate-limited by `limits.directorySync`. | `server/src/main/kotlin/com/transfer/flash/server/relay/CallConfigRoutes.kt:98-118` |
| `CallIceService(stunUrls, turnUrls, turnSharedSecret, ttlSeconds = 3600, mediaPolicy)` issues **coturn REST** credentials: `username = "<expiry>:<deviceId>"`, `credential = base64(HMAC-SHA1(secret, username))`, with the TTL clamped to 60..86 400 s. | `CallConfigRoutes.kt:30-96` |
| Server config comes from `FLASH_TURN_URLS`, `FLASH_TURN_SECRET` and the STUN equivalents. | `server/src/main/kotlin/com/transfer/flash/server/config/ServerConfig.kt:71,269-271` |
| DTOs `HubIceConfigDto(offLanCallingSupported, mediaPolicy, ttlSeconds, iceServers)` and `HubIceServerDto(urls: List<String>, username: String = "", credential: String = "")`. | `core/hub-protocol/.../rest/RestDtos.kt:291` |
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
   - `~/flash-secrets/cloudflare/cf-turn-key-id`
   - `~/flash-secrets/cloudflare/cf-turn-api-token`
   - Outside `~/flash-hub` on purpose: that folder is the test Hub's data and backup tree, and its backups must not carry the token.
   - Mode 0600, owned by the container user.
5. Tell the implementing AI only the **file paths**, never the values.

**Exit:** the owner confirms the files exist. Nothing is committed.

## 4. Phase C1: Cloudflare TURN provider

### 4.1 Server code

1. Add an interface in the **`:server:calls`** module (created in M2b, MASTER-MULTITENANT §6b). If C1 starts before M2b exists, put it in `server/.../relay/` next to `CallIceService`, and M2b moves it:

   ```kotlin
   // Public: :server:calls defines it, and the host (and later :server:master) creates the providers.
   interface TurnCredentialProvider {
       /** Returns ICE servers valid for at least [ttlSeconds], or null when the provider is down. */
       suspend fun iceServersFor(deviceId: String, ttlSeconds: Long): TurnIssue?
   }
   /** [expiresAtMs] is absolute; the service returns the *remaining* lifetime, never the original one. */
   data class TurnIssue(val servers: List<HubIceServerDto>, val expiresAtMs: Long)
   ```

2. **`CoturnProvider`:** today's HMAC code, moved out of `CallIceService` without changing a byte of its output. A golden test pins `username` and `credential` for a fixed clock and secret, before and after the move.
3. **`CloudflareTurnProvider(keyId, apiToken, http, clock)`:**
   - **Request:** `POST https://rtc.live.cloudflare.com/v1/turn/keys/{keyId}/credentials/generate-ice-servers`, headers `Authorization: Bearer <token>` and `Content-Type: application/json`, body `{"ttl": <ttlSeconds>}` (spec §8; **verify on the day**).
   - **Parsing:** read the response's `iceServers` (an array; each entry has `urls`, either a string or an array, plus optional `username`/`credential`) into `HubIceServerDto`, normalising a single string to a one-item list. An entry with no credentials gets **empty strings**, not null, exactly as `CallIceService` encodes its STUN entries today (the DTO defaults are `""`, `RestDtos.kt:291`; a test compares the two encodings).
   - **Validation:** keep only URLs that start with `stun:`, `turn:` or `turns:`, at most 8 URLs and 4 entries. Drop everything else and log `cf.api op=turn drop=<n>`.
   - **Timeouts:** connect 3 s, total 5 s.
   - **Errors:** a non-2xx response or a parse failure returns `null`, logged with the status code but not the body.
   - **HTTP client:** the JDK's `java.net.http.HttpClient` (the server has no HTTP client library; the reviewer checked). Add no new dependency. One shared client, `connectTimeout(3 s)`, a per-request `timeout(5 s)`.
4. **Caching (required: Cloudflare credentials cost an API call each):**
   - The cache key is `deviceId` and the value is a `TurnIssue`.
   - Reuse a cached issue while more than 50 % of its lifetime remains. The lifetime is the one TTL setting `FLASH_CALL_ICE_TTL_SECONDS` (today's `ttlSeconds`, default 3 600; with Cloudflare suggested 7 200; clamped 600..86 400 for Cloudflare). There is **no** separate `FLASH_CF_TURN_TTL_SECONDS`.
   - Keep at most 10 000 entries, evicting the least recently used.
   - Use a single flight per device: concurrent requests share one API call.
5. **`CallIceService` becomes `CallIceService(stunUrls, provider: TurnCredentialProvider?, mediaPolicy, ...)`.** `HubServices.build` gains a `turnProvider: TurnCredentialProvider?` parameter (standalone: built from §4.2; master: from §4.5), so the route code does not know which provider it has. The output rules stay the same:
   - `isSupported` is unchanged.
   - STUN is listed first, except under `RELAY_ONLY`.
   - Under `RELAY_ONLY`, every URL that is not `turn:` or `turns:` is removed, including Cloudflare's own `stun:` entries (test: a Cloudflare response with STUN and TURN under `RELAY_ONLY` returns only the TURN URLs).
   - The TTL returned is the **remaining** lifetime, `(expiresAtMs - now) / 1000`, so a client given a cached issue renews at 75 % of what is really left, not of the original TTL (test with a fake clock: an issue cached 40 minutes ago returns the lifetime minus 2 400 s).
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
| `FLASH_CALL_ICE_TTL_SECONDS` | Existing ICE TTL setting, used for both providers (suggest 7 200 with Cloudflare) |
| `FLASH_STUN_URLS` | Unchanged. Suggested value for Cloudflare: `stun:stun.cloudflare.com:3478` |

- **Startup refuses** `cloudflare` without both files, naming the missing variable.
- **Master mode:** these env variables are **not** used. The master uses the account pool of §4.5 (one TURN key per organisation per account). If C1 is built before M3, build §4.1–§4.4 for standalone first; §4.5 is built as soon as M3 exists, in the same stream, before C1 counts as done in master mode.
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
- Remaining TTL from a cached issue; `RELAY_ONLY` URL filtering; empty-string credentials on STUN entries.
- **Rate limit:** the ICE route gets its own bucket `callIce` in `HubRateLimits` (default 30 per minute per device) instead of sharing `limits.directorySync`, because each miss now costs a Cloudflare API call. Test: the 31st request in a minute gets 429 and makes no Cloudflare call.
- No secret in logs: capture the logs during every test above and assert that neither the token nor the full key id appears.

### 4.4 Device tests (owner; the CFTURN items in the backlog)

| ID | Test | Pass |
|---|---|---|
| CFTURN-01 | 1:1 voice call between a phone on mobile data and the desktop on home Wi-Fi | Audio both ways for 5 min. Call stats show the selected candidate pair. Log `cf.api op=turn status=201` (or the verified success code) |
| CFTURN-02 | The same with the relay-only privacy switch on (ADR-373) | Selected candidate type `relay` on both sides; the call works |
| CFTURN-03 | A 1:1 video call lasting longer than the TTL (set `FLASH_CALL_ICE_TTL_SECONDS=600` for the test) | No drop across the 450 s renewal; a second `cf.api op=turn` appears |
| CFTURN-04 | A group video call with 3 members on 3 different networks | All tiles live; the Stream E `call.sharedenc` probe shows one encode on the Android sender |
| CFTURN-05 | A LAN call between two devices on one Wi-Fi with the hub reachable | **No** `cf.api` line during the call; the candidate type is `host` |
| CFTURN-06 | Hub configured with a wrong token | The app shows internet calls unavailable (or STUN only); no crash; the hub log shows the status only |

**Exit:** the server gate is green; ADR-398 is ACCEPTED with the verified endpoint URL and date; CFTURN-01..06 are written; progress and handoff are updated.

### 4.5 Master mode: a pool of Cloudflare accounts, one per organisation (D-17)

**The owner (2026-12-07):** *"the cloudflare monthly should show in the master dashboard and i should be able to add multiple cloudflare for each org in master dashboard"*. They chose: several accounts in a pool, one assigned to each organisation, plus an optional backup **used only when the primary fails**. A backup is never used to stretch a free allowance; that could break Cloudflare's terms.

**Facts** (checked 2026-12-07; *reported* from Cloudflare docs; **re-verify and record in ADR-398 when building**):
- `POST /client/v4/accounts/{account_id}/calls/turn_keys` creates a TURN key: optional `name`; the response holds `uid` and `key`, a long-term secret. Up to 1 000 keys per account. Source: https://developers.cloudflare.com/api/resources/calls/subresources/turn/methods/create/
- TURN usage is available only through the GraphQL Analytics API, dataset `callsTurnUsageAdaptiveGroups`. It has egress bytes, ingress bytes and concurrent connections, and can be grouped by key id and by time. Data appears about 30 s after use and **may be sampled**; for billing, Cloudflare advises one summed query per customer per period. Sources: https://developers.cloudflare.com/realtime/turn/analytics/ and https://developers.cloudflare.com/realtime/turn/replacing-existing/
- So **one TURN key per organisation per account** gives exact per-organisation usage, even when organisations share an account.

**Tables** (master DB, migration component `master_cf` v1):

```sql
CREATE TABLE IF NOT EXISTS master_cf_accounts (
  cf_id               BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
  label               TEXT   NOT NULL UNIQUE,      -- operator's name for it, 1..64 chars
  account_id          TEXT   NOT NULL UNIQUE,      -- 32 lower-hex (Cloudflare account id)
  api_token_sealed    BYTEA  NOT NULL,             -- AES-GCM(KEK), AAD "flash-master-cf-token-v1|" || cf_id
  included_gb         BIGINT NOT NULL DEFAULT 1000,-- operator-editable; what this account's plan includes per month
  warn_percent        BIGINT NOT NULL DEFAULT 80,  -- 1..100
  status              TEXT   NOT NULL CHECK (status IN ('active','disabled')),
  last_check_at_ms    BIGINT, last_check_error TEXT,
  created_at_ms       BIGINT NOT NULL
);
CREATE TABLE IF NOT EXISTS master_org_cloudflare (
  org_id              BIGINT NOT NULL REFERENCES master_orgs(org_id),
  cf_id               BIGINT NOT NULL REFERENCES master_cf_accounts(cf_id),
  role                TEXT   NOT NULL CHECK (role IN ('primary','backup')),
  turn_key_uid        TEXT   NOT NULL,             -- Cloudflare's uid of the TURN key made for this org
  turn_key_sealed     BYTEA  NOT NULL,             -- AAD "flash-master-cf-turnkey-v1|" || org_id || "|" || cf_id
  created_at_ms       BIGINT NOT NULL,
  PRIMARY KEY (org_id, role)
);
CREATE TABLE IF NOT EXISTS master_cf_usage (       -- one row per account+org+month, refreshed hourly
  cf_id BIGINT NOT NULL, org_id BIGINT NOT NULL, month TEXT NOT NULL,  -- 'YYYY-MM' (UTC)
  egress_bytes BIGINT NOT NULL, ingress_bytes BIGINT NOT NULL, fetched_at_ms BIGINT NOT NULL,
  PRIMARY KEY (cf_id, org_id, month)
);
```

**API token permissions.** The operator creates an **account API token**, never the Global API Key, with:
- Realtime/Calls **write**, to create and delete TURN keys and to generate credentials;
- Account Analytics **read**.

Read the exact current permission names from the Cloudflare dashboard and write them into the master console's help text and `MASTER-SERVER-DEPLOYMENT.md`.

**Master console → Cloudflare page:**
- **Accounts list:**
  - label and account id (first 8 characters);
  - status and last check;
  - **this month:** egress GB, ingress GB, `included_gb`, and the percentage of the allowance used (egress, as billed);
  - estimated cost: `max(0, egressGB − included_gb) × 0.05` USD, labelled "estimate: Cloudflare's invoice is the truth";
  - the organisations assigned to the account.
- **Add account:** label, account id, API token (a password field, never shown again), included GB.
  - On save, **verify**: create a throwaway TURN key named `flash-verify-<random>` and delete it again, then run one GraphQL usage query.
  - On any failure the account is not saved, and the screen shows the Cloudflare error code (never the token): "This token can't create TURN keys" / "This token can't read analytics".
- **Edit account:** label, included GB, warn percent, replace token (verified the same way), disable.
  - Disabling an account that is some organisation's primary is refused with "Move {n} organisations to another account first."
- **Organisation detail → Cloudflare:**
  - **primary** and **backup** dropdowns of active accounts (the backup must differ);
  - **this organisation's** usage this month and the last 6 months (from `master_cf_usage`).
  - Saving creates, through the API, a TURN key named `flash-org-<slug>` in each newly chosen account. The key is sealed and stored. Then the key in the replaced account is deleted.
  - Order: create new, store, switch, delete old. A crash between steps leaves at most one orphaned key. A reconcile job lists the account's keys (`GET .../turn_keys`) daily and deletes `flash-org-*` keys that no row references.
- **Overview tile:** "Internet calls this month", the sum over accounts, plus a warning badge when any account passes its warn percent.

**Credential issuing in master mode:** `CloudflareTurnProvider` is created per organisation per account from that organisation's TURN key.
- **Cache key:** `<orgId>:<deviceId>`.
- **Failover:** a primary failure (timeout, 5xx, 401/403, or a parse failure) makes the same request use the **backup**. The probe logs `cf.api op=turn failover=backup org=<slug>`.
- **Return to primary:** the next request after 5 minutes tries the primary again.
- **No usable account:** with no primary assigned, or with both accounts failing, the §4.1 fallback applies (STUN only or calls unavailable).

**Device and console tests for the pool (part of C1 in master mode):**

| ID | Test | Pass |
|---|---|---|
| CFACC-01 | Add an account with a valid token | Saved; the throwaway key was deleted again (check the Cloudflare dashboard) |
| CFACC-02 | Add an account with a token lacking analytics read | Refused with "This token can't read analytics"; nothing saved |
| CFACC-03 | Assign org A to account 1 and org B to account 2; calls in both | Each org's calls use its own TURN key (Cloudflare dashboard); usage rows follow in C2 |
| CFACC-04 | Two orgs on one account | Two keys in that account, one per org |
| CFACC-05 | Move an org to another account | A new key is created, the old one deleted; calls keep working |
| CFACC-06 | Break the primary's token while a backup is set | Calls still connect; `failover=backup` in the log; the console shows the primary's error |

CFACC-07 and CFACC-08 (usage warnings, restart) belong to C2 (§5).

**Standalone (self-hosted) hubs** keep the single-account env configuration of §4.2. They have no pool and no dashboard. Their console shows nothing about Cloudflare usage in this plan.

## 5. Phase C2: monthly usage from Cloudflare, warnings in the master dashboard

There are no client-reported numbers: Cloudflare's own analytics are the source (§4.5).

1. **Usage job** on the master, hourly plus at start. For each active account, run **one** GraphQL query against `https://api.cloudflare.com/client/v4/graphql` for the current UTC month: `callsTurnUsageAdaptiveGroups` filtered to the account, summing egress and ingress bytes, grouped by key id.
   - **Mapping:** map key id → org through `master_org_cloudflare.turn_key_uid`. Usage on a key no row references is shown as "Other keys in this account".
   - **Writes:** upsert `master_cf_usage`.
   - **Previous month:** on the 1st, also refresh the previous month once more, because sampled data settles late.
   - **Query text:** write it from the current schema (GraphQL introspection or the docs' example queries) and paste it into this plan's implementation log. Do not guess field names.
   - **Fixture:** the response parser is tested against a recorded response, with the token removed, saved as a fixture.
2. **Errors:** a failed query keeps the last numbers and sets `last_check_error`. The page shows "Usage last updated {time}. Cloudflare didn't answer the last check ({code})."
3. **Warnings:**
   - When an account passes `warn_percent` of `included_gb` (egress), the master console shows a banner, the audit gets `cf.usage.warn` once per account per month, and the `cf_usage_warning` email goes to the master admins' addresses (if mail is configured; add the template to MASTER-MULTITENANT §10.6.2 text: "Cloudflare account {label} has used {percent}% of its {included} GB this month ({used} GB).").
   - Each tenant console's Home shows nothing about Cloudflare. Costs are the operator's business.
4. **At the limit:** what happens depends on **OD-4**. Until the owner answers, the system only warns. Do not build refusal.
5. **SFU usage** (C3) gets the same treatment from its own dataset when C3 is built. Verify the dataset name then.
6. **Tests:**
   - the parser on the fixture: 0 keys, 1 key, many keys, an unknown key;
   - month boundary (UTC, Dec→Jan);
   - warn once per month;
   - a failed query keeps the old numbers;
   - token absent from every log line (log capture);
   - key create/delete ordering with a crash between steps, then the reconcile job removing the orphan;
   - disable refused while the account is someone's primary;
   - failover to backup and return to primary after 5 minutes (fake clock).

   Device and dashboard tests:

   | ID | Test | Pass |
   |---|---|---|
   | CFTURN-07 | A 10-min relay call in an org, then wait 2 hours | The org's row and the account's row grow by about what the call stats show (± sampling); the timestamp updates |
   | CFTURN-08 | A LAN call | No change in usage |
   | CFACC-07 | Set `warn_percent` to 1 on a test account and make a call | Banner, audit entry and email, once |
   | CFACC-08 | Restart the master | Accounts, assignments and usage history are intact |

## 6. Phase C3: Cloudflare SFU for internet group calls (OD-2 answered 2026-12-13: E2EE + cap 8)

### 6.0 What end-to-end encryption would cost (answer to the owner's question, 2026-12-07)

Every call is **already encrypted**: WebRTC always uses DTLS-SRTP. On the LAN and in today's mesh over TURN, that encryption runs device to device, so it is already end to end; TURN only forwards encrypted packets. The question only matters for the **SFU**: there, DTLS ends at Cloudflare, which could see the media unless each video frame is encrypted again with a key only the members hold.

| Cost | How much | Why |
|---|---|---|
| **CPU** | Very small: well under 1 % of a phone core | It is AES-GCM over the encoded frame. A 1.5 Mbit/s video is about 190 KB per second, and phones encrypt hundreds of MB per second with the CPU's AES instructions. Video **encoding** costs far more, by orders of magnitude. With the SFU, a sender encrypts each frame once, because there is one sender connection, so it fits "encode once". |
| **Network** | Video: about 1 % more. Audio: about a third more (the audio stream is small) | Each frame carries a small trailer: about 16 bytes of auth tag, 12 bytes of IV and 2 bytes of key index (the WebRTC FrameCryptor format; *reported*, verify in the library source). **Video:** at 30 fps that is about 7 kbit/s against roughly 500–1 500 kbit/s, so 0.5–1.5 %. **Audio:** Opus sends 50 frames a second, so about 12 kbit/s against about 32 kbit/s of voice, roughly **37 %** of the audio stream. An audio-only call therefore grows by about a third; a video call by about 2–3 % in total, because the audio is a small part of it. |
| **Engineering** | The real cost | The group key must be shared and rotated when someone joins or leaves. Hub groups already have this (`GROUP_SEALED_V1`, epochs), so it is reused, not invented. The desktop needs its own frame encryption code (below). Key-change moments need careful testing, because a receiver with the wrong key sees frozen or garbled video until the next key frame. |

**Library support (checked 2026-12-07 with `javap`):**
- **Android:** the `io.github.webrtc-sdk:android:125.6422.05` AAR contains `org.webrtc.FrameCryptor`, `FrameCryptorFactory` (`createFrameCryptorForRtpSender/Receiver`), `FrameCryptorKeyProvider` and `FrameCryptorAlgorithm.AES_GCM`. Ready to use.
- **Desktop:** `dev.onvoid.webrtc:webrtc-java:0.19.0` has `RTCRtpSender.setTransform(RTCEncodedFrameTransformer)` and the same on `RTCRtpReceiver`. That is a hook where our own Java code sees each encoded frame. So the desktop can do it, but **we** must write the frame format so that it matches Android's FrameCryptor byte for byte, including which header bytes stay unencrypted for VP8 and H.264. That needs golden-vector tests between both hosts. Each frame also crosses from native code to Java and back, which costs the desktop a little more CPU than Android (measure it).

**Recommendation for OD-2:** end-to-end, because the CPU and network cost is small. It adds one phase (C3-E2EE) before the SFU goes live. The owner still decides.

**OD-2 answered by owner (2026-12-13):**
- **(a)/(b) End-to-end encrypted (E2EE required):** Cloudflare must never see decrypted call media. Add **C3-E2EE** (WebRTC frame encryption using `FrameCryptor` on Android + matching `RTCEncodedFrameTransformer` frame format on desktop, keyed from `GROUP_SEALED_V1` epochs with cross-platform golden-vector tests) before/with the SFU.
- **(c) Online participant cap:** keep at **8** (matching LAN `FlashGroupCallLimits`: 8 video / 12 voice).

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

## 7. Phase C4: push wake-up for calls (ON HOLD by the owner, D-15)

The owner (2026-12-07): *"the push notification should be on wait now"*. Nothing here is planned or built. Without push, an incoming hub call rings only while the relay socket is alive (today's behaviour). Do not add Firebase or any push dependency. If the owner reopens it, write `docs/plans/CALL-PUSH-PLAN.md` first.

## 7a. Test-server gate (D-16)

Every server part of C1–C3 is deployed to the test server (`myserver`, the `~/flash-master` project from MASTER-MULTITENANT §12 once it exists, otherwise the test Hub after a backup), and the CFTURN, CFACC and CFSFU tests run there **before** any formal deployment. The rules are the same as M8: no secret in the repo, a rollback written first, and the existing test Hub undisturbed.

## 8. Implementation log

(Each phase writes its explain-back here before code and its report after.)

### Plan review 2026-12-07 (independent reviewer; fixed in this plan)
- The returned TTL is the remaining lifetime of a cached issue, not the original (§4.1 step 5).
- One TTL setting `FLASH_CALL_ICE_TTL_SECONDS`; `FLASH_CF_TURN_TTL_SECONDS` dropped.
- `HubServices.build(turnProvider = …)`; `TurnCredentialProvider` is public (used across modules).
- `RELAY_ONLY` removes every non-`turn:`/`turns:` URL, including Cloudflare's STUN.
- Credential-less entries use empty strings like today's encoding.
- JDK `HttpClient` (no client library exists in the server).
- Own `callIce` rate bucket.
- Secrets under `~/flash-secrets/cloudflare/`, out of the Hub backup tree.
- E2EE network cost stated per media type (audio about +37 %).
- CFACC-01..06 moved to C1 (§4.5); CFACC-07..08 stay in C2.

### C1/C2 explain-back 2026-12-11 (before code)
- C1 standalone (§4.1–§4.4) and C1 master (§4.5) together, then C2 (§5), in one stream on `feature/internet-calls` (from
  `feature/master-server` `03a406fe`, so M3 exists and §4.5 is built at once). C3 is blocked on OD-2; C4 is on hold (D-15); C0 is
  the owner's.
- Constraint of this session: **no build of any kind** (the PC had about 4 GB free). Every test is written and none is run;
  every API used was checked by reading its declaration; the Cloudflare endpoints were read from the official docs first.

### C1/C2 report 2026-12-11 — written without a build: not compiled, not run
**Commits** (`feature/internet-calls`, local, not pushed): `2b022bbe` providers and `CloudflareApi`; `d4232450` host tests;
`d73c5eab` master pool, usage and warnings; `06ea9c02` master and isolation tests; `706cadb8` master console page, strings and
the `master → calls` module edge; then the docs commit.

**Files.**
- `:server:calls`: `TurnCredentialProvider.kt` (`TurnIssue`), `CoturnProvider.kt`, `CloudflareApi.kt`, `CloudflareJson.kt`,
  `CloudflareTurnProvider.kt`, `TurnIssueCache.kt` (`CachedTurnProvider`), `PooledTurnProvider.kt` (`TurnAccount`, `TurnRole`),
  `TurnProviders.kt` (standalone selection, master fallback), `CallConfigRoutes.kt` (`CallIceService(provider)`, `configFor` is
  `suspend`, the `callIce` bucket).
- `:server:foundation`: `ServerConfig` (`turnProvider`, `cfTurnKeyIdFile`, `cfTurnApiTokenFile`, `effectiveTurnProvider`),
  `HubRateLimits.callIce`, `MailTemplateId.CF_USAGE_WARNING`.
- `:server`: `HubServices.build(turnProvider = …)` (standalone refuses to start on a bad Cloudflare setup), `FlashServerEngine`,
  `HubTenantRuntimeFactory.turnProviderFor`, `MasterCli` (warns that `cloudflare` is ignored on a master).
- `:server:master`: `CloudflareStore.kt` (migration component `master_cf` v1), `CloudflarePool.kt`, `CloudflareUsage.kt`,
  `MasterKek` seal contexts, `MasterConfig.alertEmails` (`FLASH_MASTER_ALERT_EMAILS`), `TenantSpec.turnAccounts`,
  `TenantRuntimeManager(turnAccountsFor)`, `MasterServer` wiring (usage hourly from start, reconcile daily), console DTOs and
  routes, `MasterStrings`, master UI `views/cloudflare.js`, the org card in `views/org.js`, the tile in `views/orgs.js`, route and nav.
- `:server:mail`: `cf_usage_warning.txt` / `.html`.

**The GraphQL query** (one per active account per month; the previous month again on the 1st, UTC):
```graphql
query FlashTurnUsage($accountTag: string, $start: Date, $end: Date) {
  viewer { accounts(filter: { accountTag: $accountTag }) {
    callsTurnUsageAdaptiveGroups(filter: { date_geq: $start, date_leq: $end } limit: 1000) {
      dimensions { keyId } sum { egressBytes ingressBytes } } } }
}
```
A `keyId` that is one of the account's organisation keys counts for that organisation; every other key counts under "Other keys in
this account" (`org_id = 0`). A failed query keeps the last numbers and records the status on the account.

**Tests written, none run:** `CoturnProviderGoldenTest`, `CloudflareTurnProviderTest`, `CloudflareJsonTest` (+ the docs-example
fixture `server/calls/src/test/resources/cloudflare/`), `TurnIssueCacheTest`, `CallIceServiceProviderTest`,
`IceConfigRateLimitTest`, `PooledTurnProviderTest`, `TurnProvidersTest`, `CloudflareIsolationTest` (CFTURN-05 server half),
`LanCallNeverTouchesTurnTest` (`:core:calling`, CFTURN-05 client half), `CloudflarePoolTest`, `CloudflareUsageTest`, the changed
`CallSignalingAndIceConfigTest`, `MailTemplatesTest` and `ServerModuleGraphTest`, and the node test
`server/master/master-ui-tests/cloudflare.test.mjs`.

**Deviations** are listed in ADR-398 "Built 2026-12-11". The most visible: the warning email goes to `FLASH_MASTER_ALERT_EMAILS`;
a replaced key's usage counts as "Other keys"; a broken primary key shows in the log, not in the console; with both pool accounts
failing a tenant gets no TURN rather than coturn; the GraphQL usage response is matched against the docs' example, not a recorded
live answer (record one in CFTURN-07).

**Next:** a build session runs the tasks in `logs/handoff.md`, fixes what does not compile, then the test-server gate (§7a, D-16).

### C1/C2 host build verification 2026-12-12
- Compiled with **0 Kotlin compile errors** across all Stream C modules on the first build (Linux host, Temurin 21, Gradle 9.5.0, EmbeddedPostgres 18.7).
- Fixed one Node UI test mock (`proto.remove` in `server/master/master-ui-tests/cloudflare.test.mjs`).
- Verified:
  - Node UI: Master **33/33**, Admin **146/146**.
  - All 11 server Gradle test tasks (`:server:calls`, `:server:foundation`, `:server:mail`, `:server:messaging`, `:server:identity`, `:server:directory`, `:server:announcements`, `:server:files`, `:server:admin`, `:server:master`, `:server`): **149 suites, 1,205/1,205 tests passed** (`OperationsAndRolloutDrillsTest` passed 4/4 isolated with `--max-workers=1` after a parallel-load timeout under `--max-workers=4`).
  - `:core:calling:testAndroidHostTest`: **36 suites, 439/439 passed** (`LanCallNeverTouchesTurnTest` 2/2).
  - `:core:calling:jvmTest`: **24 suites, 305/309 passed** (`LanCallNeverTouchesTurnTest[jvm]` 2/2); the 4 failures are pre-existing Linux V4L2 camera capture failures in `DesktopMediaStackSmokeTest` (`VideoDeviceSource.start`), unrelated to Stream C.
- **Next:** test-server gate (§7a, D-16) once C0 Cloudflare credentials are ready (and align with `feature/master-server` audit fixes `7a41fb6a` before deploying).

### C3-E2EE + C3 explain-back 2026-12-13 (before code)
- **Owner decision OD-2 (2026-12-13, `0fdf391a`):** E2EE is mandatory on the SFU (Cloudflare must never see decrypted media), and the online group participant cap stays at **8** video / **12** voice (`FlashGroupCallLimits`).
- **Cloudflare Realtime SFU API verified on 2026-12-13** against `https://developers.cloudflare.com/realtime/sfu/api/`, `https://developers.cloudflare.com/realtime/static/realtime-api-2024-05-21.yaml` (dateModified `2026-12-09`), and `https://developers.cloudflare.com/realtime/sfu/get-started/connection-patterns/` (dateModified `2026-11-13`):
  - Base URL: `https://rtc.live.cloudflare.com/v1/apps/{appId}` with `Authorization: Bearer <APP_SECRET>`.
  - `POST /sessions/new` (no request body, optional `?correlationId=`) → `201` `{"sessionId": "..."}` (*verified*).
  - `POST /sessions/{sessionId}/tracks/new` → local publish sends `{"sessionDescription": {"type":"offer","sdp":"..."}, "tracks": [{"location":"local","mid":"...","trackName":"..."}]}`; remote subscribe sends `{"tracks": [{"location":"remote","sessionId":"<pubSessionId>","trackName":"<pubTrackName>"}]}` → `200` `{"requiresImmediateRenegotiation": bool, "sessionDescription": {...}, "tracks": [{"mid","trackName","sessionId","errorCode"?,"errorDescription"?}]}` (*verified*).
  - `PUT /sessions/{sessionId}/renegotiate` → `{"sessionDescription": {"type":"answer","sdp":"..."}}` → `200` `{}` (*verified*).
  - `PUT /sessions/{sessionId}/tracks/close` → `{"tracks":[{"mid":"..."}], "force": true}` (or `"force": false` + `"sessionDescription": offer`) → `200` with per-track `errorCode`/`errorDescription` (`close_track_error` = absent/already closed) (*verified*).
  - `GET /sessions/{sessionId}` → `200` `{"tracks":[...], "dataChannels":[...]}` (*verified*).
  - SFU GraphQL analytics: no official `developers.cloudflare.com/realtime/sfu/` analytics page exists yet; third-party schema trackers report `callsUsageAdaptiveGroups` / `accountCallsUsageAdaptiveGroups` (*reported*, unverified against live introspection). We add a non-breaking optional parser/fixture (`CloudflareJson.parseSfuUsage`) without disturbing live TURN `callsTurnUsageAdaptiveGroups` polling.
- **C3-E2EE wire format verified on 2026-12-13** against `webrtc-sdk/webrtc` `m125_release/api/crypto/frame_crypto_transformer.cc` (matching `io.github.webrtc-sdk:android:125.6422.05` inspected with `javap`) and `dev.onvoid.webrtc:webrtc-java:0.19.0`:
  - Key derivation: from `GROUP_SEALED_V1` `(groupId, epoch, keyBytes)` + `callId`, derive 32-byte call media material via `HMAC-SHA256(keyBytes, "flash-sfu-e2ee-v1|groupId|epoch|callId")`; install into key ring slot `keyIndex = floorMod(epoch, 16)` with fixed salt `"FlashSfuE2eeSaltV1"`, `ratchetWindowSize = 0`, `discardFrameWhenCryptorNotReady = true`, `uncryptedMagicBytes = []` (strict fail-closed). Inside libwebrtc `ParticipantKeyHandler`, PBKDF2-HMAC-SHA256 (100,000 iterations) derives the 16-byte AES-128-GCM key; desktop runs the exact same byte-array PBKDF2-HMAC-SHA256.
  - Frame layout: `unencryptedHeader || ciphertext || gcmTag(16) || iv(12) || 0x0C || keyIndex` with `AAD = unencryptedHeader`, `iv = uint32_be(ssrc) || uint32_be(ts) || uint32_be(ts - (sendCount % 0xFFFF))`. Unencrypted prefix: Opus = `1`, VP8 = `10` (keyframe) / `3` (delta), H.264 = `first(IDR|Slice).payloadStartOffset + 2` (with `H264::WriteRbsp` / `ParseRbsp` emulation-prevention escaping on `ciphertext || tag || iv || trailer`), AV1 = `0`.
  - Minimal vendored fork change: expose `WebRtc.peerConnectionFactory` (currently `internal val`) in `third_party/webrtc-kmp/webrtc-kmp/src/androidMain/kotlin/com/shepeliev/webrtckmp/WebRtc.kt` (recorded in `MODIFICATIONS.md`) so Android `FrameCryptorFactory` can create sender/receiver cryptors without upgrading `webrtc-java`.
- **Commit plan (4 focused local commits, no push, no deploy):**
  1. **C3-E2EE**: `SfuMediaKeyDerivation`, `FrameCryptorWireCodec` (PBKDF2-HMAC-SHA256 + AES-128-GCM + VP8/H.264/Opus + H.264 RBSP), `PlatformFrameCryptorSession` (`androidMain` `FrameCryptor`, `jvmMain` `RTCEncodedFrameTransformer`), golden-vector & key-rotation tests.
  2. **C3 server**: `:core:hub-protocol` SFU DTOs + `sfu1` feature + `sfuSupported` on `HubInfo`/`HubIceConfigDto`; `docs/protocol-routes.txt`; `:server:foundation` SFU secret file config + `callSfu` rate limiter; `:server:calls` `CloudflareApi` SFU methods, `CallSfuService` (per-`cfSessionId` mutex, membership/forged-publisher 403 checks, 64 KiB SDP limit, 4-track cap, cap 8/12, 10-min expiry, per-track error handling), `CallSfuRoutes`, `SfuProviders`, SFU usage parser/fixture; `:server` wiring + `RouteTableContractTest`/`ServerModuleGraphTest`.
  3. **C3 client**: `FEATURE_CALL_SFU = "sfu1"`, `sfu`/`sg` wire fields on group call frames, `GroupCallRouteSelector` (LAN vs SFU vs TURN mesh fallback; single route per call; E2EE fail-closed), `SfuSubscriptionPlanner` (all-audio + max-4 visible-tile video), `SfuGroupMediaTransport` (single PC, E2EE mandatory, 5 s disconnected ICE restart, `generation + 1` recreate, ignore stale generation, 3 failures in 60 s -> `FlashCallEndReason.INTERNET_CALL_LOST` `"Internet call lost"`), `:core:enterprise` `HubSfuCallClient`, `FlashGroupCallSession` & `CallCoordinator` integration, `:ui:callui` end-reason string, unit tests.
  4. **Docs**: ADR-398, `docs/protocol.md`, `docs/testing/PROBES.md`, `docs/testing/TEST-BACKLOG.md` (`CFSFU-01..10` TODO), `logs/progress.md`, `logs/handoff.md`.

### C3-E2EE + C3 report 2026-12-13 (host-verified, local, NOT pushed, NOT deployed)
- **Commits on `feature/internet-calls`:**
  - `676c5ad3` — `feat(calling,webrtc-kmp): implement C3-E2EE FrameCryptor key derivation, wire codec, and Android/Desktop hooks`
  - `58b68b92` — `feat(hub-protocol,server): add C3 Cloudflare SFU DTOs, routes, service, and usage parser`
  - `e8b78781` — `feat(calling,enterprise,callui): add C3 SfuGroupMediaTransport, sfu1 route selection, and client SFU wiring`
- **Host verification (exact JUnit XML counts, `--no-daemon --max-workers=1 -Dkotlin.compiler.execution.strategy=in-process`, 0 failures, 0 skips):**
  - `:core:hub-protocol:jvmTest`: **20 suites, 153 tests, 153 passed, 0 failed, 0 skipped**
  - `:server:calls:test`: **13 suites, 61 tests, 61 passed, 0 failed, 0 skipped**
  - `:server:foundation:test`: **10 suites, 51 tests, 51 passed, 0 failed, 0 skipped**
  - `:server:identity:test`: **12 suites, 73 tests, 73 passed, 0 failed, 0 skipped**
  - `:server:test`: **48 suites, 328 tests, 328 passed, 0 failed, 0 skipped** (includes `RouteTableContractTest` and `ServerModuleGraphTest`)
  - `:core:calling:testAndroidHostTest`: **40 suites, 466 tests, 466 passed, 0 failed, 0 skipped**
  - `:core:calling:jvmTest` (targeted `*Sfu*`, `*FrameCryptor*`, `*GroupCallRoute*`, `*CallFrameCodec*`, `*LanCallNeverTouchesTurnTest*`): **6 suites, 60 tests, 60 passed, 0 failed, 0 skipped**
  - `:core:enterprise:jvmTest`: **44 suites, 381 tests, 381 passed, 0 failed, 0 skipped**
  - `:ui:callui:jvmTest`: **16 suites, 117 tests, 117 passed, 0 failed, 0 skipped**
- **Remaining before production/device gate:**
  - Wire Android (`DiscoveryEngineHolder.kt`) and Desktop (`DesktopEngine.kt`) host adapters connecting `CallCoordinator` to `EnterpriseHub` SFU REST methods + `HubGroupE2eeCoordinator` epoch keys and advertising `sfu1`.
  - Confirm SFU GraphQL analytics dataset name (`callsUsageAdaptiveGroups` vs `accountCallsUsageAdaptiveGroups`) via live Cloudflare GraphQL introspection once SFU credentials are provisioned.
  - Execute `CFSFU-01..10` (`docs/testing/TEST-BACKLOG.md`, all currently `Status: TODO`) on `myserver` + Android/Desktop devices.
