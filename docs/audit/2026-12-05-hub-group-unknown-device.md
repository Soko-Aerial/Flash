# 2026-12-05: a hub group became "Unknown device"

Status: **investigation only.** No product code was changed. Nothing was built or run, and no device was used.
Branch `feature/telegram-audit-p1w2-p2` at `81cbf4dd`. The installed build in the log is `2.3.2`. Tag `v2.3.2`
contains every code path below that is marked *in 2.3.2*.

Labels: **proven** means the log and the code agree. **likely** means the code path fits but the log does not show it.
**unknown** means neither settles it.

---

## 1. Summary

The owner reported that "a hub group became unknown device". The literal text "Unknown device" exists in one place,
`UNKNOWN_DEVICE_TITLE` (`core/messaging/.../RealFlashChatRepository.kt:249`). It is the placeholder for a **direct**
chat whose peer has no known name (ADR-353). The code has two ways to put that text on a hub group.

| | Mechanism | What the user sees | Label |
|---|---|---|---|
| **A** | Every group send, group call log row and group file calls `touchConversationInTransaction`. That function rewrites the title of **any** existing row, group or not. A group whose stored title equals its id gets "Unknown device". The Hub console creates group ids by slugifying the group name, so a group named `test` has id `test` and title `test`. | The group stays a group in the list, but its title becomes "Unknown device". Members, messages and calls still work. | **likely** root cause. The code is certain, and the log neither shows nor contradicts the rewrite. |
| **B** | A hub group id with no conversation row is opened from the Hub tab or receives a group file or call row. Text sent there is stored as a **direct** chat: `isGroup=false`, title "Unknown device". Nothing ever repairs the row afterwards. | The group reads as a 1:1 chat with an "Unknown device". Sends go into an outbox addressed to a "peer" whose id is the group id. | **likely** as a second path. Needs a deleted or never-projected group chat. |

The log is from the enrolled Android phone `adb2d87d` (Infinix X6882B, Android 14, build 2.3.2). It covers
12-01 17:43 to 12-05 09:42 UTC and does **not** contain the moment of the change. The phone sent and received no
hub-group message in that window: there is no `group.msg.out` or `group.msg.in` line, and no `chat.path` line addresses
a group id. No probe exists for a title rewrite either. The export snapshot still lists all three hub groups as groups,
so mechanism B had not happened on this phone at export. The log also proves an unrelated startup race: hub roster offers
are dropped as `not_org_peer` before the organisation lease loads (§2.3).

---

## 2. What the log shows

### 2.1 Source and coverage

- Header: `app=android build=2.3.2 os=14 api=34 device=INFINIX_Infinix_X6882B local=adb2d87d tzOffsetMin=0 processUptimeMs=252819`.
  `exportAtMs=1796463726144` is **2026-12-05 09:42:06 UTC**. The process had started about 4 minutes 13 seconds
  earlier, at `09:37:53.633 Registered PowerManager thermal listener`.
- 46,296 lines. Lines per day: 12-01 2,626; 12-02 15,005; 12-03 15,352; 12-04 6,021; 12-05 7,022. There are gaps,
  for example 12-03 15:26 to 17:39. The process restarted 156 times, often every ~10 minutes. That pattern belongs to
  the existing background wake-up behaviour and is not part of this bug.
- Export snapshot, at the top of the file (`app/.../debug/FlashLogContext.kt:66-99`). It lists `snapshot.groups count=7`:
  - LAN v2 groups: `g2-7f64b`, `g2-8fd10`, `g2-791f1`, `g2-78bbd`.
  - Hub groups, ids from the console slug: `data-gro`, `test` and `test-1`. The probe shortens ids to 8 characters.
    ERROR-1096 shows the full id of the first one is `data-group`.
  - `snapshot.group group=test proto=legacy me=Member members=3`. The two members besides this phone are `e98fd0a2` and
    `69cfeed8`.
  - `snapshot.group group=test-1 proto=legacy me=- members=0`. The row is a group with **no active member rows**, not
    even this device.
  - `snapshot.group group=data-gro proto=legacy me=Member members=3`. The members are `fe91abce` and `f2229c17`.
  - The snapshot builds `proto=legacy` from `group.id.startsWith("g2-")` (`FlashLogContext.kt:74`). Hub groups are
    therefore mislabelled "legacy", and the snapshot cannot tell a hub group apart. It also prints no titles.
  - The snapshot lists only items with `isGroup` (`FlashLogContext.kt:65`). All three hub-group rows were still
    `isGroup = true` at export, so **mechanism B had not happened on this phone at export**.

### 2.2 Timeline (UTC; the device offset is 0)

| Time | Log line(s) | Meaning |
|---|---|---|
| 12-01 17:47:11 to 12-05 09:37:58 | `org.sync.ok version=23 members=0 fullResync=false`, repeated ~265 times | The directory never changed in the window. `members=0` counts the **delta** (`OrgDirectorySync.kt:528-536`, `membersToUpsert.size`), not the snapshot size. ERROR-1096 read it as "an empty snapshot"; that reading is wrong. |
| whole window | no `org.roster.projected`, no `org.roster.conversation` | No hub roster changed and no hub group chat was created or recreated (`RealFlashChatRepository.kt:6841`, `:6877`). |
| 12-01 18:39 onward | `org.roster.offer group=data-gro outcome=STALE` (~31 times) | Peers offer the `data-group` roster. The phone already holds the same or a newer version. |
| 12-01 19:09:08.382 to 19:09:12.755 | `Registered PowerManager...` at 08.382, then `session.up peer=f2229c17` at 10.082, `org.roster.offer.drop group=data-gro reason=not_org_peer` at 10.158, and `org.lease.state state=VALID` at 12.755 | A roster offer from a group member is dropped before the org resolver has loaded. See §2.3. |
| 12-02 22:02:42 | `W/CHAT: Transport send timed out ... b69e247c -> fe91abce` | A direct send to member `fe91abce` timed out. |
| 12-03 09:08:40 to 09:11:40 | `hub.ack peer=fe91abce message=grr-data kind=EXPIRED` (×8) and direct ids `EXPIRED` | Read receipts for `data-group` (`grr-` = `GroupWireFrame.Read`, `RealFlashChatRepository.kt:9007`) and direct messages to `fe91abce` expired in the hub mailbox: the recipient stayed away past retention. |
| 12-04 10:11 to 20:56 | 14 × `org.roster.offer.drop ... not_org_peer` | All 14 drops fall in the same startup window, before `org.lease.state`. |
| 12-05 09:37:53 to 09:37:58 | process start, `sealing key published`, `org.snapshot.applied ... version=23` | The last start before the export. |
| **12-05 09:41:24.721 to .763** | `hub.ack peer=e98fd0a2 message=gk-test- kind=HELD`, `hub.ack peer=e98fd0a2 message=grr-test kind=HELD`, and the same pair for `69cfeed8` | The phone sent the group `test` a read receipt (`grr-test-...`). `gk-test-...` is the `GROUP_KEY_DIST_V1` that `HubChatBridge.sendGroup` sends ahead of a sealed group frame (`HubChatBridge.kt:647`). Both were held for offline recipients. **The user had group `test` open at 09:41:24, 42 s before the export.** That is probably when they saw the problem. A read receipt does not call `touchConversation`, so the title rewrite happened earlier. |
| 12-05 09:42:06 | export | |

What is **not** in the log:

- `group.msg.out`, emitted for every queued group text at `RealFlashChatRepository.kt:3693-3700`.
- `group.msg.in`, emitted at `:4549`.
- `hubfile.*` and any group call line.

So the phone wrote nothing in this window that could rewrite a group title. The rewrite (**A**) must have happened
before 12-01 17:43, or on another device (the desktop or another member). **unknown**: which group the owner meant, and
on which device.

### 2.3 Proven side finding: roster offers dropped during start-up

On a process start, `RealOrgPeerResolver` has an empty `snapshotIndex` until `refreshFromSnapshot()` runs. That call
emits `org.lease.state` (`core/enterprise/.../OrgPeerResolver.kt:176`, `:368`). Until then
`effectiveIsOrgPeer(...)` (`RealFlashChatRepository.kt`, `private fun effectiveIsOrgPeer`) is false for every colleague.
`handleInboundHubRosterOffer` therefore drops the offer (`:6721-6727`). Every one of the 17 `org.roster.offer.drop` lines
comes 1.5 to 16 s after a process start and before that start's `org.lease.state state=VALID`. Example: 12-04 12:35
`session.up f2229c17` at 20.765, `drop` at 20.812, `VALID` at 21.998.

The same gate, `isHubGroupMemberPeer` (`:6699-6706`), checks **LAN** hub-group text and reads from colleagues who are not
paired. Those frames are also refused in that window (`group.msg.drop reason=not_active_member`). The sender retries, so
this is a delay, not data loss. It does not cause "Unknown device".

---

## 3. Root cause

### 3.1 Mechanism A: group title rewritten to "Unknown device" (likely root cause; the code is certain)

`touchConversationInTransaction` (`RealFlashChatRepository.kt:7957-7987`, in 2.3.2 at `:7305-7319`):

```kotlin
val resolved = (directFallbackTitle ?: peerNameResolver(conversationId))
    ?.let(HubNames::clean)?.takeIf { it != conversationId }
val existing = conversationDao.get(conversationId)
if (existing != null) {
    val stored = existing.title.let(HubNames::clean)?.takeIf { it != conversationId }
    val title = resolved ?: stored ?: UNKNOWN_DEVICE_TITLE
    conversationDao.upsert(existing.copy(title = title, sortOrder = now, archived = false))
    return
}
```

- The function never checks `existing.isGroup`. For a group, `peerNameResolver(groupId)` is null
  (`PeerNameDirectory.kt:57-63`: no peer has that id). The stored title is then thrown away whenever it equals the
  conversation id, and the group is renamed **"Unknown device"**. It keeps `isGroup = true`. The list shows the group
  title as stored (`:1594-1596`), so the placeholder appears in the list and in the header.
- The KDoc directly above still says "A group row therefore updates `sortOrder` only" (`:7937-7944`, F1). The code before
  ADR-353 did exactly that: `existing.copy(sortOrder = now, archived = false)` at `af1e42e7^`, line 7037. Commit
  **`af1e42e7` (2026-11-05, ADR-353)** added the title rewrite for direct chats and applied it to groups by accident.
  `e30ee7b3` swapped `trim()` for `HubNames::clean` and kept the behaviour. `af1e42e7` is in `v2.3.2`.
- Callers that pass a group id:
  - `:3651` `enqueueGroupTextInTransaction`, on **every group text sent**.
  - `:4176` group media.
  - `:4282` group call log row.
  - `:4788`, `:4876` and `:4898` group files.
  - `:706` → `HubFileMessages.kt:284-285`, hub group file tickets.
- Why a hub group's title can equal its id:
  - The Hub console creates group ids from the name: `createWithUniqueId(... slugify(displayName))`
    (`server/src/main/resources/admin-ui/js/views/organization.js:352-364`, `:431`; `slugify` at `js/format.js:103-114`).
    A group named `test` gets id `test`; a name such as `test-1` gets id `test-1`.
  - The roster statement carries the name (`server/.../OrganizationDirectory.kt:1689-1698`). The client creates the chat
    with `title = roster.groupName.ifBlank { groupId }` (`RealFlashChatRepository.kt:6833-6841`).
  - Title and id are then identical, so the first send, call or file in that group renames it.
  - A roster statement with no name (`GroupRosterStatement.groupName` defaults to `""`, `core/hub-protocol/.../GroupRosterStatement.kt:22`)
    gives the same result through `ifBlank { groupId }`.
  - Groups created in the app use a UUID id (`:9048`) and a separate name, so they are affected only through the blank-name path.
- Fit with the evidence. The owner's groups have slug ids (`test`, `test-1`, `data-group`). `test` is the group the user
  opened at 09:41:24. Its title equals its id only if the console name was exactly `test` (a name like `Test` gives a
  different title). The owner or the Hub console can confirm this.

### 3.2 Mechanism B: a hub group turned into a 1:1 "Unknown device" chat (likely second path)

1. **The conversation row is missing while the group is still "joined".**
   - `deleteConversations` (`:8131-8148`) deletes messages and the row. It keeps `group_members` and the hub link.
   - `HubFacade.groups` shows a group as `JOINED` whenever the link exists (`HubFacade.kt:207-208`), whether or not a row exists.
   - A device that is removed from, or not named in, the roster keeps its link, and projection creates no row for it
     (`:6830-6831`). `test-1` (`me=-`, `members=0`) is in a state close to this; how it got there is **unknown**.
2. **The Hub tab opens it as a chat.**
   - `FlashHubScreen.kt:371` → `onOpenGroup` → `chatRepository.openConversation(groupId)` (`MainActivity.kt:3604-3608`;
     desktop `DesktopShell.kt:1199`, `:1620`).
   - With no `groupTitleCache` entry, `openConversation` seeds a **direct** header titled "Unknown device" (`:1909-1925`).
   - The collector treats it as direct, because `conversationDao.get(id)?.isGroup == true` is false (`:1941`).
3. **The user types.**
   - `sendText` → `enqueueText` (`:3724-3733`, `:3683-3690`). A missing row is not a group, so the text goes to
     `enqueueDirectTextInTransaction`.
   - That function creates `ConversationEntity(isGroup = false, title = "Unknown device")` (`:3847-3874` → `:7994-8020`)
     and queues an outbox row addressed to the group id. Then `maybeAutoPairColleague(groupId)` runs (`:3710-3713`).
   - The composer uses `sendText`, which does not require an existing row (`MainActivity.kt:1823`, `:5148`).
   - Only the notification reply uses `requireExistingConversation = true` (`:3741`).
4. **Or something arrives.**
   - A group file, group media or a group call row reaches the same missing row through `touchConversation(groupId)`.
   - The new-row branch (`:7974-7984`) creates the same direct row.
5. **It never heals.**
   - `projectHubRosters` creates a row only when `conversationDao.get(groupId) == null` (`:6830`). It never fixes `isGroup`
     or the title of an existing row.
   - Later inbound group texts are stored under `conversationId = groupId` (`:4536-4547`) and appear inside the "direct"
     chat.

---

## 4. End-to-end flow and where identity can slip

### 4.1 Server

| Step | Code | Effect on chat identity |
|---|---|---|
| Group create (console) | `organization.js:409-431`, `format.js:104-114` → `OrganizationDirectory.createGroup` `:807-878` | id = slug of the name; a clash adds a 4-character suffix. **Title == id is common** (§3.1). |
| Group create (app) | `RealFlashChatRepository.createAndCacheHubGroup` `:9059-9150` → `EnterpriseDirectoryClient.createHubGroupWithMembers` | UUID id and a separate name. The row is created at once, and `groupTitleCache` is set (`:9150`). |
| Rename on the Hub | `OrganizationDirectory.updateGroup` `:892+` bumps the version. The new roster statement carries the new `groupName` (`:1689-1698`). | **The client never applies it to an existing row.** `projectHubRosters` writes the title only on creation (`:6836`). The local title stays old for ever. |
| Roster statements in sync | `OrganizationDirectory` `:1675-1702` (`MAX_ROSTERS_PER_SYNC`, truncation flag) → client `OrgDirectorySync.verifiedRosters` `:506-516` | Truncated pages keep the stored rosters. A failed check keeps the stored rosters (`:511-515`). |
| Relay / mailbox | `HubChatBridge.sendGroup` `:612-661` (per-member `GROUP_SEALED_V1`, `gk-` key distribution first); mailbox ack kinds `HELD`/`EXPIRED` | The ids are per-recipient. The group id travels inside the sealed metadata (`GroupRelaySealing.peekMetadata`). Nothing here can turn a group into a direct chat. |
| Directory visibility (ADR-386) | `HubChatBridge.process` `:816-850`: Q2b exempts active group mates from hidden-department blocking; `NOT_VISIBLE` status (ERROR-1096 fix) | Can delay or refuse a member. Does not rename or reclassify a chat. |
| Name change (ADR-387) | `PeerNameRefresher.refreshPeerNameIfChanged` `:82-90` with `ConversationDao.updateDirectTitle` (`... AND isGroup = 0`, `ConversationDao.kt:47-49`) | Correctly never touches a group title. Member labels are updated only for rows without `certSig` (`:137-149`). |

### 4.2 Client (Room)

| Step | Code | Identity risk |
|---|---|---|
| Directory sync → rosters | `refreshHubGroupRosters` `:6782-6789` → `projectHubRosters` `:6823-6880` | Creates a group row only if none exists. Member `displayName` falls back to the **raw device id** (`:6863-6865`; also `:9126-9128`) when the resolver does not know the member (hidden department, startup race). |
| Join from the Hub tab | `joinEnterpriseGroup` `:9220-9269` → `upsertLegacyGroupConversation` | Correct group row. |
| Open | `openConversation` `:1877-1945` | Without `groupTitleCache` it seeds a direct "Unknown device" header and decides group or direct from the row (`:1941`). |
| Send | `enqueueText` `:3683-3690` | A missing row is treated as direct (B). |
| Bump recency | `touchConversationInTransaction` `:7957-7987` | Renames groups (A) and creates direct rows for group ids (B). |
| Inbound LAN/hub group text | `:4504-4570` | Needs an active member row and `isGroupPeerTrusted` (`:6683-6686`). Stores under the group id without touching the conversation row. The sender name falls back through `cleanInboundSenderName` (`:3577-3584`) to the member row, which may be a raw id. |
| Inbound hub file ticket | `onInboundHubFile` `:6978-7004` → `HubFileMessages.accept` `:284-285` | The `isGroupLinkedToHub` and active-member gate does not require a conversation row, so `touchGroup` can create a direct row (B). |
| Hub key auto-rotation (ADR-386) | `recordHubSealingAutoRotated` `:834-870` | Uses the device id. It can create a direct row for a colleague, never for a group. |
| Chat list title | `:1594-1600` | Group: `entity.title.ifBlank { id }`. Direct: `directChatTitle` (`:2308-2317`), which never shows the raw id and uses "Unknown device" instead. |

---

## 5. Edge cases

| # | Case | Handled? | Where | Risk |
|---|---|---|---|---|
| 1 | Console group whose name equals its slug (`test`) | **No** | `touchConversationInTransaction` `:7962-7971` | **High.** The title becomes "Unknown device" on the first send, call or file (A). |
| 2 | Roster statement without a group name | **No** | `:6836` `ifBlank { groupId }` then `:7969` | High. Same as #1. |
| 3 | Hub group chat deleted locally, then opened from the Hub tab and a message sent | **No** | `HubFacade.kt:207-208`, `:1909-1925`, `:3683-3690`, `:7994-8020` | **High.** A permanent direct "Unknown device" row (B), and an outbox addressed to a group id. |
| 4 | Group file, media or call row arrives while the group row is missing | **No** | `:7974-7984` via `:4176`, `:4282`, `:4788`, `:4876`, `:4898`, `HubFileMessages.kt:285` | High. Direct row (B). |
| 5 | Group message arrives before the roster or directory sync | Partly | LAN: dropped `not_active_member`, sender retries. Hub: `RETRY_LATER` when the sender is not yet a member (`HubChatBridge.kt:917-922`) or the group is not linked (`:915`). | Low. Delayed, not misfiled. |
| 6 | Startup race: frames before `org.lease.state VALID` | **No** | `:6724-6727`, `:6699-6706`; `OrgPeerResolver.kt:176` | Medium. **Proven in the log** (§2.3). Roster offers dropped, LAN hub-group text delayed. |
| 7 | Member re-enrolls with a new device id | Partly | The server removes the old id from the roster on the next version. The old member row is deactivated by projection (`:6869-6872`). | Medium. History keeps the old id. Sender labels can fall back to the raw id until the name resolves. |
| 8 | Sender in a hidden department | Yes for delivery (Q2b, `HubChatBridge.kt:820-828`) / **No** for the name | The member `displayName` falls back to the raw id (`:6863-6865`) | Medium. The sender shows as a raw id. |
| 9 | Removed member | Yes | `isActiveGroupMember` `:6893-6897`; composer notice | Low |
| 10 | Revoked device | Yes | `isRevokedForHubGroup` `:6688-6690`; `PeerNameDirectory.trustStoreName` | Low |
| 11 | Offline device returns after an epoch rotation | Yes | `GroupOpenResult.MissingEpochKey` → `RETRY_LATER` (`HubChatBridge.kt:939`); key distribution `DEFERRED_ROSTER` | Low. The mailbox TTL can expire it (`hub.ack ... EXPIRED`, seen 12-03). |
| 12 | Group created on the LAN, later hub-linked | Yes | `linkGroupToHub` `:9012-9033` requires an existing row with `isGroup` | Low. A `g2-` id with a name, so not affected by #1. |
| 13 | Org invite accepted on a second device | Partly | The second device gets rows only through roster projection. Its title comes from `groupName`. | Medium if the name is blank or equals the slug (#1, #2). |
| 14 | App cleared or reinstalled | Partly | Projection recreates the rows. Titles follow #1 and #2. | Medium |
| 15 | Rename racing a sync | Yes for direct chats (`updateDirectTitle ... isGroup = 0`) | **No for a hub-side group rename** (`:6836` runs on creation only) | Medium. The group title goes stale. |
| 16 | Desktop and phone of the same user | Yes | Separate device ids; both run the same `RealFlashChatRepository` | Both hosts carry A and B. |
| 17 | Directory paging gap or truncated rosters | Yes | `OrgDirectorySync.kt:506-516` keeps the stored rosters | Low |
| 18 | Sealing-key rotation (ADR-386 anchored rotation) | Yes | `recordHubSealingAutoRotated` `:834-870`, keyed by device id | Low. Can create a *direct* colleague chat, never a group one. |
| 19 | `NOT_VISIBLE` member | Yes | ERROR-1096 fix; `hubNoticeFor` `:1324-1346` | Low. Affects sending, not identity. |
| 20 | Announcement or system message mistaken for a chat | Yes | Announcements live in their own tables (Room 17). The system lines use `HUB_SYSTEM_SENDER_ID`. | Low |
| 21 | `test-1`: group row with zero active members (`me=-`) | **unknown** | No `org.roster.projected` in the log | Medium. The Hub tab may still show `JOINED` (#3). |
| 22 | Log export cannot show this class of bug | **No** | `FlashLogContext.kt:74` labels hub groups `legacy` and prints no title, kind or `isGroup`. There is no title-rewrite probe. | Diagnostic gap |

---

## 6. Recommended fixes, ranked

1. **Stop `touchConversationInTransaction` from renaming groups (A).**
   - Change: when `existing.isGroup`, write only `sortOrder` and `archived`, as before ADR-353 and as the F1 KDoc says.
   - Also make `upsertDirectConversation` (`:7994`) a no-op on an `isGroup` row (defence in depth).
   - Proving test (`:core:messaging` JVM + Android host): a hub group row with `id = "test"` and `title = "test"`.
     1. Send a group text.
     2. Record a group call log row.
     3. Accept a hub group file ticket.

     Assert after each: `title == "test"` and `isGroup == true`. Keep the existing ADR-353 direct-chat tests green.
     Mutation check: remove the guard and the test fails.
2. **Never create a direct row for a known group id (B).**
   - The group callers of `touchConversation` (`:4176`, `:4282`, `:4788`, `:4876`, `:4898`, `HubFileMessages` `touchGroup`)
     get a `touchGroupConversation`. When the row is missing, it recreates the group row from the hub roster (or does
     nothing). It never inserts `isGroup = false`.
   - In `enqueueText`, a missing row whose id is a hub roster group (`hubGroupRosters.isHubGroup`), is linked to the hub,
     or has `group_members` rows must not go down the direct path.
   - `openConversation` on such an id first rebuilds the group row (run `projectHubRosters` for that id) or seeds a
     group header.
   - Proving tests:
     - Delete a hub group chat, open it by id and call `sendText`. Assert: no `isGroup = false` row, and no outbox row
       addressed to the group id.
     - Deliver a group file ticket after deletion. Assert: no direct row.
3. **Repair rows that are already damaged, and apply hub renames.**
   - In `projectHubRosters`, for a hub roster group whose row exists, rewrite the row when either holds:
     - `isGroup == false`;
     - the title is blank, equals the group id, or equals `UNKNOWN_DEVICE_TITLE`.

     The rewrite sets `isGroup = true` and title = `roster.groupName` (or the id), and keeps the read cursor, pin and mute.
   - Also update the title when `roster.version` rose and the stored title equals the previous roster's name.
   - Proving test: seed each damaged state and run `refreshHubGroupRosters`. Assert the repair, and assert that a
     user-local title choice (if one is ever added) is untouched.
4. **Close the startup race (§2.3).**
   - Keep a roster offer (and a LAN hub-group frame) that arrives before the first `refreshFromSnapshot`, and evaluate it
     after the lease loads.
   - Or answer `offerHubRostersTo` again on the first `org.lease.state VALID`.
   - Proving test: a fake resolver whose lease loads 2 s after a session starts. The offer is adopted, or answered as
     STALE, with no `drop`.
5. **Do not store raw ids as member names.**
   - Projection writes `displayName = null` or a neutral "Member" placeholder instead of `id` (`:6863-6865`, `:9126-9128`).
   - Rendering resolves the name through `PeerNameDirectory`, and the row is refreshed when the member becomes visible.
   - Test: project a roster with a member unknown to the resolver. No row's `displayName` equals the device id.
6. **Make the next report diagnosable.**
   - In `FlashLogContext`, print `kind=hub|v2|legacy` and `titleKind=name|id|placeholder` (never the title text).
   - Add a probe `conv.title.placeholder conv=<8> isGroup=<bool> caller=<site>` whenever a write stores
     `UNKNOWN_DEVICE_TITLE`, and `conv.direct.create kind=group_id` if B is ever attempted.
   - Register both in `docs/testing/PROBES.md`.
7. **Optional, server or console.** Give console groups a prefixed id (for example `hg-<slug>`) so an id can never equal a
   display name. This is not needed once fix 1 lands. Owner decision, because existing ids stay as they are.

---

## 7. Device checks needed (propose IDs `HGUNK-01..06` for `docs/testing/TEST-BACKLOG.md`)

1. **HGUNK-01 (settles the root cause now, no code change).** On the device where the group showed "Unknown device":
   - Report whether the row sits among the groups (members sheet, group header) or looks like a 1:1 chat.
   - Report the group's exact console name: `test`, `Test` or other.

   A group in place means A; a 1:1 means B. Also export the log from that device: if it is the desktop, use its log
   export.
2. **HGUNK-02.** After fix 1:
   1. Create a console group named exactly `test` with two members.
   2. Send text, place a call and send a file.

   Pass: the title stays `test` on Android and desktop. No `conv.title.placeholder` line appears.
3. **HGUNK-03.** After fix 2:
   1. Delete the hub group chat on the phone.
   2. Tap the group in the Hub tab and send a text.

   Pass: the chat reappears as the group, and the message reaches the members (`group.msg.out recipients>=1`). No
   direct row.
4. **HGUNK-04.** After fix 3: install over a build with a damaged row, then sync. Pass: the row becomes the named group
   again with its history.
5. **HGUNK-05.** After fix 4:
   1. Cold-start the phone with a paired colleague's session coming up at once.
   2. Watch the log for `org.roster.offer.drop reason=not_org_peer`.

   Pass: no such line, or a later adoption.
6. **HGUNK-06.** Rename the group in the console. Pass: both hosts show the new name after the next sync.

Related open items: ERROR-1096, ERROR-1100 and ERROR-1101 (all still OPEN pending `XDEPT-*` / `NAME-*`). This report
does not change their status. One note for ERROR-1096: its "membersCount=0" observation is a delta count, not an empty
snapshot (§2.2).
